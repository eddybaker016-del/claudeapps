package com.example.roadtrace

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.FileWriter

/** What the screen shows while a drive is recording. */
data class LiveDrive(
    val id: String,
    val startedAt: Long,
    val points: Int,
    val km: Double,
    val lastFixAt: Long,
    val accuracy: Float,
    val revision: Int,
)

object Recorder {
    private val _live = MutableStateFlow<LiveDrive?>(null)
    /** The drive being recorded right now; null while parked or paused. */
    val live: StateFlow<LiveDrive?> = _live

    /** The current drive's line, [lat, lon], for the map. */
    val line = ArrayList<DoubleArray>()

    internal fun set(v: LiveDrive?) {
        _live.value = v
    }

    /** Recording runs all the time unless Eddy pauses it from the menu. */
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("always_on", true)
    fun setEnabled(ctx: Context, on: Boolean) {
        val e = prefs(ctx).edit().putBoolean("always_on", on).putLong("resume_at", 0L)
        // After a pause the car may have gone anywhere: don't draw a line from the old parking spot.
        if (on) e.remove("park_lat").remove("park_lon")
        e.apply()
        if (on) {
            androidx.work.WorkManager.getInstance(ctx).cancelUniqueWork("resume")
            start(ctx)
        } else {
            stop(ctx)
        }
    }

    /** When a timed pause ends (ms), or 0 for none. */
    fun resumeAt(ctx: Context) = prefs(ctx).getLong("resume_at", 0L)

    /** Pause for some hours, then recording starts again by itself. */
    fun pauseFor(ctx: Context, hours: Int) {
        markPaused(ctx, hours)
        stop(ctx)
    }

    internal fun markPaused(ctx: Context, hours: Int) {
        prefs(ctx).edit().putBoolean("always_on", false)
            .putLong("resume_at", System.currentTimeMillis() + hours * 3_600_000L).apply()
        val req = androidx.work.OneTimeWorkRequestBuilder<ResumeWorker>()
            .setInitialDelay(hours.toLong(), java.util.concurrent.TimeUnit.HOURS)
            .build()
        androidx.work.WorkManager.getInstance(ctx)
            .enqueueUniqueWork("resume", androidx.work.ExistingWorkPolicy.REPLACE, req)
    }

    /** Catches a timed pause that ended while the phone was asleep or off. */
    fun resumeIfDue(ctx: Context) {
        val at = resumeAt(ctx)
        if (!enabled(ctx) && at > 0 && System.currentTimeMillis() >= at) setEnabled(ctx, true)
    }

    /** Fine location granted, and on Android 10+ also "Allow all the time". */
    fun canRunAlways(ctx: Context): Boolean {
        val fine = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val bg = Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        return fine && bg
    }

    /** The phone's own Location switch: when it's off, no app gets a position. */
    fun locationOn(ctx: Context): Boolean {
        val lm = ctx.getSystemService(LocationManager::class.java)
        return if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled else lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
    }

    /** One notification each time trips can't be recorded, so days don't go missing silently. */
    fun warnIfBlind(ctx: Context, appOpen: Boolean = false) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val on = locationOn(ctx)
        if (!enabled(ctx) || (on && canRunAlways(ctx))) {
            if (prefs(ctx).getBoolean("warned", false)) {
                prefs(ctx).edit().remove("warned").apply()
                nm.cancel(PROBLEM_ID)
            }
            return
        }
        if (appOpen || prefs(ctx).getBoolean("warned", false)) return // the open app shows "Finish setup" instead
        prefs(ctx).edit().putBoolean("warned", true).apply()
        val why = if (on) "RoadTrace isn't allowed to use your location all the time." else "Location is off on this phone."
        RecorderLog.add(ctx, why)
        nm.createNotificationChannel(NotificationChannel("problem", "Trips not recorded", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(
            PROBLEM_ID,
            Notification.Builder(ctx, "problem")
                .setContentTitle("Your trips aren't being recorded")
                .setContentText("$why Tap to fix it.")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private const val PROBLEM_ID = 8

    fun start(ctx: Context) {
        if (!enabled(ctx)) return
        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val i = Intent(ctx, RecordService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        } catch (e: Exception) {
            // Android refused a background start (no "Allow all the time"); the app starts it next time it opens.
        }
    }

    /** Every hour: starts the recorder again if Android killed it, instead of waiting for the app to be opened. */
    fun keepAlive(ctx: Context) {
        resumeIfDue(ctx)
        warnIfBlind(ctx)
        if (RecordService.running || !enabled(ctx) || !canRunAlways(ctx)) return
        RecorderLog.add(ctx, "The recorder had stopped; starting it again")
        start(ctx)
    }

    fun stop(ctx: Context) {
        try {
            ctx.startService(Intent(ctx, RecordService::class.java).setAction(RecordService.ACTION_STOP))
        } catch (e: Exception) {
        }
    }

    // Where the last drive ended, so the next one can start from there with no gap.
    internal fun prefs(ctx: Context) = ctx.getSharedPreferences("recorder", Context.MODE_PRIVATE)
}

/** Starts recording again after the phone restarts or the app updates. */
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Recorder.resumeIfDue(ctx)
        if (Recorder.enabled(ctx) && Recorder.canRunAlways(ctx)) Recorder.start(ctx)
    }
}

/** Ends a timed pause (1, 3, 5 or 8 hours). */
class ResumeWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.Worker(ctx, params) {
    override fun doWork(): Result {
        Recorder.resumeIfDue(applicationContext)
        return Result.success()
    }
}

/**
 * Always on. While parked the GPS is off: the phone's motion sensor and a cheap
 * network location every minute watch for the car moving. As soon as it moves,
 * GPS goes to once a second and a new drive starts, joined to where the last
 * one parked so there's no gap. After 10 minutes without moving (or without
 * GPS, like an underground garage), the drive ends and uploads.
 * Each fix is written to the drive's file straight away, so nothing is lost if
 * the phone dies mid-drive, and drives of many hours are fine.
 */
class RecordService : Service(), LocationListener {
    private var writer: BufferedWriter? = null
    private var id: String? = null
    private var startedAt = 0L
    private var points = 0
    private var km = 0.0
    private var maxSpeed = 0f
    private var last: Location? = null
    private var wake: PowerManager.WakeLock? = null
    private var sinceFlush = 0
    private var started = false

    // Movement check while driving: the drive ends after PARK_MS within ANCHOR_M of one spot.
    private var anchor: Location? = null
    private var anchorAt = 0L
    private var wokeAt = 0L
    private var joinPending = false
    private var origin: Location? = null
    private var maxAway = 0f
    private var lastFast: Location? = null
    private var parkAt: Location? = null
    private var shownDriving = false
    private var falseStarts = 0
    private var quietUntil = 0L // SystemClock.elapsedRealtime, which keeps counting while the phone sleeps

    private val handler = android.os.Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            checkParked()
            handler.postDelayed(this, 30_000L)
        }
    }

    // While parked: cheap network fixes, to notice the car has moved even if the motion sensor misses it.
    private val parkedListener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            val p = parkSpot() ?: return
            // In the countryside cell-tower fixes are rough (often 500 m to 2 km): accept them,
            // but only count a move bigger than how rough the fix is.
            val acc = if (loc.hasAccuracy()) loc.accuracy else 0f
            if (acc > 3000f) return
            val d = FloatArray(1)
            Location.distanceBetween(p[0], p[1], loc.latitude, loc.longitude, d)
            if (d[0] > maxOf(400f, acc + 300f)) startDrive()
        }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }
    private var motion: android.hardware.TriggerEventListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || intent?.action == ACTION_PAUSE) {
            if (intent.action == ACTION_PAUSE) Recorder.markPaused(this, 1)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            if (!goForeground()) return START_NOT_STICKY
            started = true
            running = true
            RecorderLog.add(this, "Recorder started")
            val app = applicationContext
            Thread {
                Storage.recoverUnfinished(app, null)
                Events.changed()
                // We don't know if the car is moving: look with GPS for a moment, it parks again if not.
                handler.post { if (started) startDrive() }
            }.start()
        }
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "RoadTrace running", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
        nm.deleteNotificationChannel("drive") // the old louder channel
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification(false), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification(false))
            }
            true
        } catch (e: Exception) {
            RecorderLog.add(this, "Android didn't let the recorder start (${e.javaClass.simpleName})")
            stopSelf()
            false
        }
    }

    private fun notification(driving: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val pause = PendingIntent.getService(
            this, 1, Intent(this, RecordService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setContentTitle(if (driving) "RoadTrace: recording" else "RoadTrace: standing still")
            .setContentText(if (driving) "Saved every second." else "Starts recording by itself when you move.")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(null, "Pause 1 hour", pause).build())
            .build()
    }

    private fun showState(driving: Boolean) {
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(driving))
        } catch (e: Exception) {
        }
    }

    private fun parkSpot(): DoubleArray? {
        val p = Recorder.prefs(this)
        if (!p.contains("park_lat")) return null
        return doubleArrayOf(p.getFloat("park_lat", 0f).toDouble(), p.getFloat("park_lon", 0f).toDouble())
    }

    // ---- Driving ----

    @SuppressLint("MissingPermission")
    private fun startDrive() {
        if (id != null) return
        stopWatchingParked()
        val newId = Storage.newDriveId()
        id = newId
        startedAt = System.currentTimeMillis()
        wokeAt = startedAt
        points = 0
        km = 0.0
        maxSpeed = 0f
        last = null
        origin = null
        maxAway = 0f
        lastFast = null
        parkAt = null
        anchor = null
        anchorAt = startedAt
        joinPending = parkSpot() != null
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RoadTrace:drive").apply { acquire(24 * 60 * 60 * 1000L) }
        writer = try { BufferedWriter(FileWriter(Storage.liveFile(this, newId), true)) } catch (e: Exception) { null }
        synchronized(Recorder.line) { Recorder.line.clear() }
        publish()
        try {
            getSystemService(LocationManager::class.java)
                .requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        } catch (e: Exception) {
        }
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 30_000L)
    }

    override fun onLocationChanged(loc: Location) {
        val w = writer ?: return
        if (joinPending && (!loc.hasAccuracy() || loc.accuracy <= 50f)) {
            joinPending = false
            // Start the line where the car was parked, so the first metres aren't missing.
            val p = parkSpot()
            if (p != null) {
                val d = FloatArray(1)
                Location.distanceBetween(p[0], p[1], loc.latitude, loc.longitude, d)
                // Up to 30 km: the phone sometimes notices the car moving only a few km after it left.
                if (d[0] in 15f..MAX_JOIN_M) {
                    write(w, JSONObject().put("t", minOf(wokeAt, loc.time - 1000)).put("lat", p[0]).put("lon", p[1]).put("park", true))
                    synchronized(Recorder.line) { Recorder.line.add(doubleArrayOf(p[0], p[1])) }
                }
            }
        }
        val o = JSONObject()
            .put("t", loc.time)
            .put("lat", loc.latitude)
            .put("lon", loc.longitude)
        if (loc.hasAccuracy()) o.put("acc", round1(loc.accuracy))
        if (loc.hasSpeed()) o.put("spd", round1(loc.speed))
        if (loc.hasBearing()) o.put("brg", round1(loc.bearing))
        if (loc.hasAltitude()) o.put("alt", round1(loc.altitude.toFloat()))
        if (!write(w, o)) return
        last?.let { km += it.distanceTo(loc) / 1000.0 }
        last = loc
        points++
        val good = !loc.hasAccuracy() || loc.accuracy <= 30f
        if (loc.hasSpeed() && good) {
            maxSpeed = maxOf(maxSpeed, loc.speed)
            if (loc.speed >= DRIVING_SPEED) lastFast = loc
        }
        if (good) {
            val o0 = origin
            if (o0 == null) origin = loc else maxAway = maxOf(maxAway, o0.distanceTo(loc))
        }
        // Where the car stopped: the last fix within a minute and a half of last moving at driving speed.
        val lf = lastFast
        if (lf != null && loc.time <= lf.time + TAIL_MS) parkAt = loc
        if (maxAway >= MIN_TRIP_M && !shownDriving) {
            shownDriving = true
            showState(true)
        }
        val a = anchor
        if (a == null || a.distanceTo(loc) > ANCHOR_M) {
            anchor = loc
            anchorAt = System.currentTimeMillis()
        }
        synchronized(Recorder.line) { Recorder.line.add(doubleArrayOf(loc.latitude, loc.longitude)) }
        publish(loc.accuracy)
    }

    private fun write(w: BufferedWriter, o: JSONObject): Boolean = try {
        w.write(o.toString())
        w.write("\n")
        if (++sinceFlush >= 5) { // at most 5 seconds of driving can be lost
            w.flush()
            sinceFlush = 0
        }
        true
    } catch (e: Exception) {
        false
    }

    /** Ends the drive after 10 minutes in one spot (or with no GPS at all), or sooner if it was a false start. */
    private fun checkParked() {
        if (id == null) return
        val now = System.currentTimeMillis()
        val stillFor = now - anchorAt
        val falseStart = MotionRules.isFalseStart(now - wokeAt, maxAway, gpsFound = origin != null, falseStarts)
        if (stillFor >= PARK_MS || falseStart) endDrive()
    }

    private fun endDrive() {
        val finished = id ?: return
        handler.removeCallbacks(tick)
        try {
            getSystemService(LocationManager::class.java).removeUpdates(this)
        } catch (e: Exception) {
        }
        try {
            writer?.close()
        } catch (e: Exception) {
        }
        writer = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        id = null
        Recorder.set(null)
        // Eddy wants everything, walks too: any trip that went somewhere counts.
        val wasDrive = maxAway >= MIN_TRIP_M
        // Walking around the house keeps waking the motion sensor: rest a little after each false start.
        falseStarts = if (wasDrive) 0 else falseStarts + 1
        quietUntil = android.os.SystemClock.elapsedRealtime() + MotionRules.quietMs(falseStarts)
        RecorderLog.add(
            this,
            when {
                wasDrive -> "Trip saved"
                origin == null -> "Movement noticed, but no good GPS (probably indoors)"
                else -> "Movement noticed, but stayed within 150 m"
            },
        )
        val until = Long.MAX_VALUE
        last?.let {
            Recorder.prefs(this).edit()
                .putFloat("park_lat", it.latitude.toFloat()).putFloat("park_lon", it.longitude.toFloat()).apply()
        }
        val app = applicationContext
        Thread {
            if (wasDrive) {
                Storage.finish(app, finished, until)
                Events.changed()
                SyncWorker.soon(app) // uploads now, or whenever the phone is back online
            } else {
                Storage.liveFile(app, finished).delete() // never left the spot (moving around the house): not a trip
            }
        }.start()
        if (started) {
            shownDriving = false
            showState(false)
            watchParked()
        }
    }

    // ---- Parked ----

    @SuppressLint("MissingPermission")
    private fun watchParked() {
        val sm = getSystemService(android.hardware.SensorManager::class.java)
        val sensor = sm?.getDefaultSensor(android.hardware.Sensor.TYPE_SIGNIFICANT_MOTION)
        if (sm != null && sensor != null) {
            val l = object : android.hardware.TriggerEventListener() {
                override fun onTrigger(event: android.hardware.TriggerEvent?) {
                    if (motion !== this) return
                    if (android.os.SystemClock.elapsedRealtime() < quietUntil) {
                        // Too soon after a false start: keep listening. Not a timer, because
                        // timers stand still while the phone sleeps and the sensor would stay off.
                        sm.requestTriggerSensor(this, sensor)
                        return
                    }
                    motion = null
                    startDrive()
                }
            }
            motion = l
            sm.requestTriggerSensor(l, sensor)
        }
        try {
            val lm = getSystemService(LocationManager::class.java)
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 60_000L, 100f, parkedListener, Looper.getMainLooper())
            }
        } catch (e: Exception) {
        }
    }

    private fun stopWatchingParked() {
        motion?.let { l ->
            try {
                val sm = getSystemService(android.hardware.SensorManager::class.java)
                sm?.getDefaultSensor(android.hardware.Sensor.TYPE_SIGNIFICANT_MOTION)?.let { sm.cancelTriggerSensor(l, it) }
            } catch (e: Exception) {
            }
        }
        motion = null
        try {
            getSystemService(LocationManager::class.java).removeUpdates(parkedListener)
        } catch (e: Exception) {
        }
    }

    private fun publish(accuracy: Float = 0f) {
        val i = id ?: return
        Recorder.set(LiveDrive(i, startedAt, points, km, last?.time ?: 0L, accuracy, points))
    }

    override fun onDestroy() {
        started = false
        running = false
        endDrive()
        stopWatchingParked()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // Older Android versions call these; nothing to do.
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun round1(v: Float) = Math.round(v * 10) / 10.0

    companion object {
        /** True while the recorder runs in this process. */
        @Volatile var running = false
            private set

        const val ACTION_STOP = "com.example.roadtrace.STOP"
        const val ACTION_PAUSE = "com.example.roadtrace.PAUSE"
        private const val CHANNEL = "always"
        private const val NOTIFICATION_ID = 7
        private const val PARK_MS = 10 * 60_000L
        private const val ANCHOR_M = 100f
        private const val TAIL_MS = 90_000L
        internal const val MIN_TRIP_M = 150f
        private const val MAX_JOIN_M = 30_000f
        private const val DRIVING_SPEED = 4.5f // m/s, about 16 km/h: faster than walking or running
    }
}

/** When a wake-up was only someone moving around the house, and how long to rest after it. */
internal object MotionRules {
    private const val FALSE_START_MS = 4 * 60_000L
    private const val NO_GPS_MS = 90_000L

    /**
     * Not a trip: 4 minutes without getting anywhere. After an earlier false start, 90 seconds
     * without any good GPS (so probably indoors) is enough, to save battery.
     */
    fun isFalseStart(awakeMs: Long, maxAway: Float, gpsFound: Boolean, falseStarts: Int): Boolean =
        maxAway < RecordService.MIN_TRIP_M &&
            (awakeMs >= FALSE_START_MS || (falseStarts > 0 && !gpsFound && awakeMs >= NO_GPS_MS))

    /** At most 3 minutes: a walk to a nearby shop must not fit in the time nobody is watching. */
    fun quietMs(falseStarts: Int): Long = falseStarts.coerceIn(0, 3) * 60_000L
}

/** Tells the screen to reload drives after something changed in the background. */
object Events {
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision
    fun changed() {
        _revision.value = _revision.value + 1
    }
}
