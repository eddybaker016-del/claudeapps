package com.example.dashcam

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class RecState(
    val recording: Boolean = false,
    val startedAt: Long = 0L,
    /** Which camera is filming (Both falls back to the back camera on some phones). */
    val mode: CameraMode = CameraMode.BACK,
    /** Size of each camera's picture while recording, for the live preview. */
    val previews: Map<Facing, Size> = emptyMap(),
    /** Name tags of the clips being written ("back", "front" or "both"). */
    val recordingTags: Set<String> = emptySet(),
    /** Last problem or notice to show the user. */
    val message: String? = null,
    /** Counts up whenever clips are added or removed, so the list refreshes. */
    val clipsVersion: Int = 0,
)

/**
 * Films in the background. It runs as a foreground service (with a "Recording" notification),
 * so it keeps filming when the screen turns off or the app is closed, until you press Stop.
 */
class RecorderService : Service() {
    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        /** Optional camera mode for this recording only (the widget sends its own choice). */
        const val EXTRA_MODE = "mode"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION_ID = 1
        private const val STOPPED_CHANNEL = "stopped"
        private const val STOPPED_ID = 2
        private const val HOUSEKEEPING_MS = 20_000L

        private val _state = MutableStateFlow(RecState())
        val state: StateFlow<RecState> = _state

        @Volatile
        private var instance: RecorderService? = null

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, RecorderService::class.java).setAction(ACTION_START))
        }

        fun stop(ctx: Context) {
            if (instance != null) ctx.startService(Intent(ctx, RecorderService::class.java).setAction(ACTION_STOP))
        }

        fun clearMessage() = _state.update { it.copy(message = null) }
        fun clipsChanged() = _state.update { it.copy(clipsVersion = it.clipsVersion + 1) }

        /** The screen hands over (or takes back) a surface for the live picture. Call on the main thread. */
        fun setPreview(facing: Facing, surface: Surface?) {
            instance?.attachPreview(facing, surface)
        }
    }

    private lateinit var camThread: HandlerThread
    private lateinit var cam: Handler
    private val main = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    // Only touched on the camera thread.
    private val rigs = mutableListOf<CameraRig>()
    /** Set while Both is being recorded as one combined video. */
    private var composer: DualComposer? = null
    private val previewSurfaces = mutableMapOf<Facing, Surface?>()
    private var settings: RecordSettings? = null
    @Volatile
    private var stopping = false
    private val nextClipTask = Runnable { nextClip() }
    private val housekeepingTask = Runnable { housekeeping() }

    override fun onBind(intent: Intent?): IBinder? = null

    @Volatile
    private var deviceDegrees = 0
    private var orientation: OrientationEventListener? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        camThread = HandlerThread("camera").apply { start() }
        cam = Handler(camThread.looper)
        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees != ORIENTATION_UNKNOWN) deviceDegrees = ((degrees + 45) / 90 * 90) % 360
            }
        }.apply { if (canDetectOrientation()) enable() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> begin(intent.getStringExtra(EXTRA_MODE)?.let { m -> runCatching { CameraMode.valueOf(m) }.getOrNull() })
            ACTION_STOP -> finish(null)
            null -> wasKilled()
            else -> stopSelf()
        }
        // While filming, Android starts the service again if it ever kills it, so it can say that filming ended.
        return if (_state.value.recording) START_STICKY else START_NOT_STICKY
    }

    /**
     * Android killed the app while it was filming. Filming can't go on from the background (the camera is not
     * allowed there), but the widget must not keep showing a running timer, and somebody has to be told.
     */
    private fun wasKilled() {
        val why = "Android closed the Dashcam while it was filming. Press the red button to film again."
        _state.update { it.copy(message = why) }
        DashcamWidget.updateAll(this)
        tellStopped(why)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app away keeps recording; only Stop ends it.
    }

    override fun onDestroy() {
        instance = null
        orientation?.disable()
        val done = CountDownLatch(1)
        cam.post {
            closeRigs()
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
        camThread.quitSafely()
        releaseWakeLock()
        _state.update { it.copy(recording = false, previews = emptyMap(), recordingTags = emptySet(), clipsVersion = it.clipsVersion + 1) }
        super.onDestroy()
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun begin(modeOverride: CameraMode? = null) {
        if (_state.value.recording) return
        val s = Prefs.load(this).let { if (modeOverride != null) it.copy(mode = modeOverride) else it }
        val withSound = s.sound && granted(Manifest.permission.RECORD_AUDIO)
        val startedAt = System.currentTimeMillis()
        try {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (withSound) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(s, startedAt), type)
        } catch (e: Exception) {
            _state.update { it.copy(message = "Android didn't allow recording: ${e.message}") }
            stopSelf()
            return
        }
        if (!granted(Manifest.permission.CAMERA)) {
            finish("Allow camera access to record")
            return
        }
        getSystemService(NotificationManager::class.java).cancel(STOPPED_ID)
        settings = s
        stopping = false
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Dashcam:recording")
            .apply { acquire() }
        _state.update { it.copy(recording = true, startedAt = startedAt, mode = s.mode, message = null) }
        DashcamWidget.updateAll(this)
        cam.post { openCameras(s, withSound) }
    }

    /** Runs on the camera thread. */
    private fun openCameras(s: RecordSettings, withSound: Boolean) {
        val cm = getSystemService(CameraManager::class.java)
        var notice: String? = null
        val wanted = when (s.mode) {
            CameraMode.BACK -> listOf(Facing.BACK)
            CameraMode.FRONT -> listOf(Facing.FRONT)
            CameraMode.DUAL -> listOf(Facing.BACK, Facing.FRONT)
        }
        var found = wanted.mapNotNull { f -> CameraPicker.findId(cm, f)?.let { f to it } }
        if (found.isEmpty()) {
            main.post { finish("Couldn't find the ${wanted.first().tag} camera on this phone") }
            return
        }
        if (s.mode == CameraMode.DUAL) {
            if (found.size < 2) {
                notice = "This phone has only one camera, recording with it alone"
            } else if (CameraPicker.canRunTogether(cm, found[0].second, found[1].second) == false) {
                notice = "This phone can't film with both cameras at once, recording with the back camera only"
                found = found.take(1)
            }
            if (found.size == 1) {
                val left = if (found[0].first == Facing.FRONT) CameraMode.FRONT else CameraMode.BACK
                _state.update { it.copy(mode = left) }
                DashcamWidget.updateAll(this)
            }
        }
        val dual = found.size == 2
        val q = s.quality
        if (dual) {
            // Both cameras go into ONE video (road big, face in the corner).
            val error = openCombined(s, withSound, found, cm)
            if (error == null) return
            // This phone couldn't combine them: fall back to two separate videos.
            notice = "Couldn't combine the cameras on this phone ($error), saving them as two videos"
        }
        // Two cameras at once are only guaranteed to work at 720p each.
        val maxW = if (dual) minOf(q.width, 1280) else q.width
        val maxH = if (dual) minOf(q.height, 720) else q.height
        val now = Date()
        val rotation = displayRotation()
        for ((i, pair) in found.withIndex()) {
            val (facing, id) = pair
            try {
                val chars = cm.getCameraCharacteristics(id)
                val size = CameraPicker.pickSize(chars, maxW, maxH)
                val hevc = Codecs.hevcSupported(size.width, size.height)
                val scale = (size.width.toDouble() * size.height / (q.width * q.height)).coerceAtMost(1.0)
                val rig = CameraRig(
                    ctx = this,
                    facing = facing,
                    cameraId = id,
                    sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                    videoSize = size,
                    fpsRange = CameraPicker.pickFps(chars, q.fps),
                    hevcBitrate = (q.hevcBitrate * scale).toInt().coerceAtLeast(800_000),
                    avcBitrate = (q.avcBitrate * scale).toInt().coerceAtLeast(1_200_000),
                    hevc = hevc,
                    // One microphone track is enough; with two cameras it goes with the first.
                    audioBitrate = if (withSound && i == 0) q.audioBitrate else null,
                    // Steadier picture in Balanced and High; Eco skips it to save battery.
                    stabilize = q != Quality.ECO && CameraPicker.canStabilize(chars),
                    handler = cam,
                    onError = ::onRigError,
                )
                rigs += rig
                rig.open(Clips.newFile(this, facing, now), rotation)
                previewSurfaces[facing]?.let { surface -> rig.setPreview(surface) {} }
            } catch (e: Exception) {
                notice = "Couldn't use the ${facing.tag} camera: ${e.message}"
            }
        }
        if (rigs.isEmpty()) {
            main.post { finish(notice ?: "Couldn't start the camera") }
            return
        }
        val sizes = rigs.associate { it.facing to it.videoSize }
        _state.update { it.copy(previews = sizes, recordingTags = rigs.map { r -> r.facing.tag }.toSet(), message = notice) }
        cam.postDelayed(nextClipTask, s.segmentMinutes * 60_000L)
        cam.postDelayed(housekeepingTask, 3_000L)
    }

    /**
     * Camera thread: records Both as one combined video. Returns null when it started, or why
     * it couldn't (nothing is left running then).
     */
    private fun openCombined(s: RecordSettings, withSound: Boolean, found: List<Pair<Facing, String>>, cm: CameraManager): String? {
        val q = s.quality
        val (backId, frontId) = found.first { it.first == Facing.BACK }.second to found.first { it.first == Facing.FRONT }.second
        return try {
            val backChars = cm.getCameraCharacteristics(backId)
            val frontChars = cm.getCameraCharacteristics(frontId)
            // Two cameras at once are only guaranteed to work at 720p each.
            val backSize = CameraPicker.pickSize(backChars, minOf(q.width, 1280), minOf(q.height, 720))
            val frontSize = CameraPicker.pickSize(frontChars, minOf(q.width, 1280), minOf(q.height, 720))
            val hevc = Codecs.hevcSupported(backSize.width, backSize.height)
            val scale = (backSize.width.toDouble() * backSize.height / (q.width * q.height)).coerceAtMost(1.0)
            val backFps = CameraPicker.pickFps(backChars, q.fps)
            val c = DualComposer(
                ctx = this,
                size = backSize,
                backSize = backSize,
                frontSize = frontSize,
                hevcBitrate = (q.hevcBitrate * scale).toInt().coerceAtLeast(800_000),
                avcBitrate = (q.avcBitrate * scale).toInt().coerceAtLeast(1_200_000),
                hevc = hevc,
                audioBitrate = if (withSound) q.audioBitrate else null,
                fps = backFps?.upper ?: 30,
                onError = { msg -> main.post { finish(msg) } },
            )
            composer = c
            fun rig(facing: Facing, id: String, chars: CameraCharacteristics, size: Size, feed: android.view.Surface) = CameraRig(
                ctx = this,
                facing = facing,
                cameraId = id,
                sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                videoSize = size,
                fpsRange = CameraPicker.pickFps(chars, q.fps),
                hevcBitrate = 0,
                avcBitrate = 0,
                hevc = false,
                audioBitrate = null,
                stabilize = q != Quality.ECO && CameraPicker.canStabilize(chars),
                handler = cam,
                onError = ::onRigError,
                feed = feed,
            )
            val back = rig(Facing.BACK, backId, backChars, backSize, c.backFeed)
            val front = rig(Facing.FRONT, frontId, frontChars, frontSize, c.frontFeed)
            rigs += back
            rigs += front
            c.start(Clips.newFile(this, Clips.BOTH, Date()), displayRotation())
            back.open(null, 0)
            front.open(null, 0)
            previewSurfaces[Facing.BACK]?.let { surface -> c.setPreview(surface) {} }
            _state.update {
                it.copy(previews = mapOf(Facing.BACK to c.size), recordingTags = setOf(Clips.BOTH), message = null)
            }
            cam.postDelayed(nextClipTask, s.segmentMinutes * 60_000L)
            cam.postDelayed(housekeepingTask, 3_000L)
            null
        } catch (e: Exception) {
            rigs.forEach { it.close() }
            rigs.clear()
            composer?.let { runCatching { it.close() } }
            composer = null
            e.message ?: e.javaClass.simpleName
        }
    }

    /** Camera thread: a camera failed. Keep going with the other one if there is one. */
    private fun onRigError(rig: CameraRig, message: String) {
        if (stopping) return
        if (composer != null) {
            // The combined video needs both cameras.
            main.post { finish(message) }
            return
        }
        rig.close()
        rigs.remove(rig)
        previewSurfaces.remove(rig.facing)
        clipsChanged()
        if (rigs.isEmpty()) {
            main.post { finish(message) }
        } else {
            _state.update { st -> st.copy(message = message, previews = rigs.associate { it.facing to it.videoSize }) }
        }
    }

    /** Camera thread: loop recording starts a new clip every few minutes. */
    private fun nextClip() {
        val s = settings ?: return
        if (stopping) return
        val now = Date()
        val rotation = displayRotation()
        rigs.toList().forEach { it.roll(Clips.newFile(this, it.facing, now), rotation) }
        composer?.roll(Clips.newFile(this, Clips.BOTH, now), rotation)
        clipsChanged()
        housekeeping()
        cam.postDelayed(nextClipTask, s.segmentMinutes * 60_000L)
    }

    /** Camera thread: deletes the oldest clips when over the limit, and stops if the phone is full. */
    private fun housekeeping() {
        val s = settings ?: return
        if (stopping) return
        cam.removeCallbacks(housekeepingTask)
        val busy = (rigs.mapNotNull { it.currentFile } + listOfNotNull(composer?.currentFile)).toSet()
        val limit = if (s.loop) s.limitGb.toLong() * 1024 * 1024 * 1024 else null
        val ok = Clips.makeRoom(this, limit, busy)
        if (!ok) {
            main.post {
                finish(
                    if (s.loop) "Phone storage is full, and all older clips are locked. Recording stopped."
                    else "Phone storage is full. Recording stopped. Turn on loop recording to replace old clips.",
                )
            }
            return
        }
        cam.postDelayed(housekeepingTask, HOUSEKEEPING_MS)
    }

    /** Main thread. */
    private fun attachPreview(facing: Facing, surface: Surface?) {
        val done = CountDownLatch(1)
        cam.post {
            previewSurfaces[facing] = surface
            val c = composer
            val rig = rigs.firstOrNull { it.facing == facing }
            when {
                // The combined picture shows in the big (back) preview.
                c != null -> if (facing == Facing.BACK) c.setPreview(surface) { done.countDown() } else done.countDown()
                rig == null -> done.countDown()
                else -> rig.setPreview(surface) { done.countDown() }
            }
        }
        // When the screen's surface goes away, wait until the camera has stopped drawing into it.
        if (surface == null) done.await(1500, TimeUnit.MILLISECONDS)
    }

    /** Camera thread. */
    private fun closeRigs() {
        stopping = true
        cam.removeCallbacksAndMessages(null)
        rigs.forEach { it.close() }
        rigs.clear()
        composer?.let { runCatching { it.close() } }
        composer = null
        previewSurfaces.clear()
    }

    /** Main thread: stops filming, keeps what was recorded. */
    private fun finish(message: String?) {
        val filmed = _state.value.recording
        val done = CountDownLatch(1)
        cam.post {
            closeRigs()
            done.countDown()
        }
        done.await(3, TimeUnit.SECONDS)
        releaseWakeLock()
        _state.update {
            it.copy(recording = false, previews = emptyMap(), recordingTags = emptySet(), message = message, clipsVersion = it.clipsVersion + 1)
        }
        if (filmed && message == null) DashcamWidget.showSaved(this) else DashcamWidget.updateAll(this)
        if (message != null) tellStopped(message)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Recording ended by itself: say so with a sound, because nobody may be looking at the app. */
    private fun tellStopped(why: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(STOPPED_CHANNEL, "Recording stopped by itself", NotificationManager.IMPORTANCE_HIGH),
        )
        nm.notify(
            STOPPED_ID,
            NotificationCompat.Builder(this, STOPPED_CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_rec)
                .setContentTitle("The dashcam stopped recording")
                .setContentText(why)
                .setStyle(NotificationCompat.BigTextStyle().bigText(why))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    /** How the phone is held right now (0, 90, 180 or 270), from the motion sensor, so it works with the screen off. */
    private fun displayRotation(): Int = deviceDegrees

    private fun notification(s: RecordSettings, startedAt: Long): android.app.Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while the dashcam is filming"
                setShowBadge(false)
            },
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_rec)
            .setContentTitle("Recording")
            .setContentText(
                when (s.mode) {
                    CameraMode.BACK -> "Back camera"
                    CameraMode.FRONT -> "Front camera"
                    CameraMode.DUAL -> "Both cameras"
                } + " · ${s.quality.label}" + (if (s.loop) " · loop" else "") + " · tap Stop to end",
            )
            .setOngoing(true)
            .setWhen(startedAt)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setContentIntent(openApp())
            .addAction(0, "Stop", stop)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
