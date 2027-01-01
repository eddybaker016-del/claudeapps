package com.example.dashcam

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.util.Range
import android.util.Size
import java.io.File

/** Finds cameras and the best settings each one supports. */
object CameraPicker {
    fun findId(cm: CameraManager, facing: Facing): String? {
        val want = if (facing == Facing.BACK) CameraMetadata.LENS_FACING_BACK else CameraMetadata.LENS_FACING_FRONT
        // Asking for the list can fail while the camera service is restarting.
        return runCatching { cm.cameraIdList }.getOrDefault(emptyArray()).firstOrNull { id ->
            runCatching { cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == want }.getOrDefault(false)
        }
    }

    /** Largest 16:9 size that fits in maxW x maxH, or the largest that fits at all. */
    fun pickSize(chars: CameraCharacteristics, maxW: Int, maxH: Int): Size {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        val sizes = map.getOutputSizes(MediaRecorder::class.java).orEmpty().toList()
        val fits = sizes.filter { it.width <= maxW && it.height <= maxH }
        return fits.filter { it.width * 9 == it.height * 16 }.maxByOrNull { it.width * it.height }
            ?: fits.maxByOrNull { it.width * it.height }
            ?: sizes.minBy { it.width * it.height }
    }

    /** A steady frame rate range: exactly [fps] if possible, otherwise one that tops out at [fps], else 30. */
    fun pickFps(chars: CameraCharacteristics, fps: Int): Range<Int>? {
        val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        return ranges.firstOrNull { it.lower == fps && it.upper == fps }
            ?: ranges.filter { it.upper == fps }.minByOrNull { it.lower }
            ?: ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
            ?: ranges.filter { it.upper == 30 }.minByOrNull { it.lower }
    }

    /** Android 11+ can tell whether two cameras can run at the same time. */
    fun canRunTogether(cm: CameraManager, a: String, b: String): Boolean? {
        if (Build.VERSION.SDK_INT < 30) return null
        return try {
            cm.concurrentCameraIds.any { a in it && b in it }
        } catch (e: Exception) {
            null
        }
    }

    fun canStabilize(chars: CameraCharacteristics): Boolean =
        chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
}

/**
 * One camera filming into a chain of MP4 files. Each clip gets its own MediaRecorder and the
 * camera session is rebuilt around it, which every phone supports (the gap between loop clips
 * is well under a second). If the phone's encoder fails, it retries with safer settings by itself.
 * Every method must run on [handler]'s thread.
 */
class CameraRig(
    private val ctx: Context,
    val facing: Facing,
    private val cameraId: String,
    private val sensorOrientation: Int,
    val videoSize: Size,
    private var fpsRange: Range<Int>?,
    private val hevcBitrate: Int,
    private val avcBitrate: Int,
    hevc: Boolean,
    /** Audio bitrate, or null to film without sound. */
    private val audioBitrate: Int?,
    private val stabilize: Boolean,
    private val handler: Handler,
    private val onError: (CameraRig, String) -> Unit,
    /**
     * With Both recorded as one video, the camera sends its picture to this surface (the
     * combiner) instead of to its own recorder.
     */
    private val feed: android.view.Surface? = null,
) {
    private var useHevc = hevc
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var recorder: MediaRecorder? = null
    private var recorderSurface: android.view.Surface? = null
    private var recorderStarted = false
    private var preview: android.view.Surface? = null
    private var closed = false
    private var lastDegrees = 0
    /** Counts session setups, so a late answer from an old setup is ignored. */
    private var generation = 0

    /** The clip being written right now. Loop recording must not delete it. */
    var currentFile: File? = null
        private set

    private var pendingFile: File? = null

    @SuppressLint("MissingPermission")
    fun open(firstFile: File?, deviceDegrees: Int) {
        pendingFile = firstFile
        lastDegrees = deviceDegrees
        try {
            val cm = ctx.getSystemService(CameraManager::class.java)
            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) {
                        camera.close()
                        return
                    }
                    device = camera
                    if (feed != null) {
                        configureFeed()
                        return
                    }
                    val first = pendingFile ?: return
                    pendingFile = null
                    startClip(first, lastDegrees)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    device = null
                    fail("The ${facing.tag} camera was taken by another app")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    device = null
                    fail(
                        when (error) {
                            ERROR_MAX_CAMERAS_IN_USE, ERROR_CAMERA_IN_USE -> "The ${facing.tag} camera is busy (the phone may not allow two cameras at once)"
                            ERROR_CAMERA_DISABLED -> "The camera is disabled on this phone"
                            else -> "The ${facing.tag} camera stopped working (error $error)"
                        },
                    )
                }
            }, handler)
        } catch (e: Exception) {
            fail("Couldn't open the ${facing.tag} camera: ${e.message}")
        }
    }

    /** Shows the live picture on [surface], or stops showing it when null. [done] runs once the camera has switched. */
    fun setPreview(surface: android.view.Surface?, done: () -> Unit) {
        if (feed != null) {
            done()
            return
        }
        if (preview == surface) {
            done()
            return
        }
        preview = surface
        if (device == null || closed || recorderSurface == null) {
            done()
            return
        }
        configure(done = done)
    }

    /** Ends the current clip and starts the next one. */
    fun roll(next: File, deviceDegrees: Int) {
        if (feed != null) return
        if (closed || device == null) return
        stopCapture()
        stopRecorder()
        startClip(next, deviceDegrees)
    }

    fun close() {
        if (closed) return
        closed = true
        stopCapture()
        stopRecorder()
        runCatching { session?.close() }
        runCatching { device?.close() }
        session = null
        device = null
    }

    private fun startClip(file: File, deviceDegrees: Int) {
        lastDegrees = deviceDegrees
        try {
            val r = buildRecorder(file, orientationHint(deviceDegrees))
            recorder = r
            recorderStarted = false
            recorderSurface = r.surface
            currentFile = file
            RecorderService.clipsChanged()
            configure(done = null)
        } catch (e: Exception) {
            stopRecorder()
            if (!retrySafer(file)) fail("Couldn't start filming with the ${facing.tag} camera: ${e.message}")
        }
    }

    /** Feed mode: the camera runs into the combiner's surface until closed. */
    private fun configureFeed() {
        val camera = device ?: return
        val target = feed ?: return
        try {
            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(target), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (closed) {
                        s.close()
                        return
                    }
                    session = s
                    try {
                        s.setRepeatingRequest(request(listOf(target)), null, handler)
                    } catch (e: Exception) {
                        fail("Couldn't start the ${facing.tag} camera: ${e.message}")
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    fail("The ${facing.tag} camera can't film at ${videoSize.width}x${videoSize.height} on this phone")
                }
            }, handler)
        } catch (e: Exception) {
            fail("Couldn't set up the ${facing.tag} camera: ${e.message}")
        }
    }

    /** Builds a camera session that feeds the recorder (and the live picture, if shown). */
    private fun configure(done: (() -> Unit)?) {
        val camera = device
        val target = recorderSurface
        if (camera == null || target == null) {
            done?.invoke()
            return
        }
        val gen = ++generation
        val outputs = listOfNotNull(target, preview)
        try {
            @Suppress("DEPRECATION")
            camera.createCaptureSession(outputs, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (closed || gen != generation) {
                        s.close()
                        done?.invoke()
                        return
                    }
                    session = s
                    try {
                        s.setRepeatingRequest(request(outputs), null, handler)
                        // Start the clip's recorder with whichever session comes up first. (A newer
                        // setup, for example when the live picture appears, replaces older ones.)
                        val r = recorder
                        if (r != null && !recorderStarted) {
                            r.start()
                            recorderStarted = true
                        }
                    } catch (e: Exception) {
                        val file = currentFile
                        stopRecorder()
                        if (file != null && retrySafer(file)) {
                            done?.invoke()
                            return
                        }
                        fail("Couldn't start filming with the ${facing.tag} camera: ${e.message}")
                    }
                    done?.invoke()
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (gen != generation) {
                        done?.invoke()
                        return
                    }
                    done?.invoke()
                    if (preview != null) {
                        // Try again without the live picture; filming matters more.
                        preview = null
                        configure(null)
                    } else {
                        fail("The ${facing.tag} camera can't film at ${videoSize.width}x${videoSize.height} on this phone")
                    }
                }
            }, handler)
        } catch (e: Exception) {
            done?.invoke()
            fail("Couldn't set up the ${facing.tag} camera: ${e.message}")
        }
    }

    /**
     * Some phones list settings they then can't film with. Start the clip again with safer
     * settings: first H.264 instead of H.265, then the camera's own frame rate.
     * Returns false when there is nothing safer left to try.
     */
    private fun retrySafer(file: File): Boolean {
        if (closed) return false
        when {
            useHevc -> useHevc = false
            fpsRange != null -> fpsRange = null
            else -> return false
        }
        // Keep footage already filmed; only an empty or broken start is thrown away.
        if (file.length() < 512 * 1024) file.delete()
        startClip(Clips.newFile(ctx, facing, java.util.Date()), lastDegrees)
        return true
    }

    private fun onRecorderError(what: Int, extra: Int) {
        if (closed) return
        val file = currentFile
        stopCapture()
        stopRecorder()
        if (file != null && retrySafer(file)) return
        fail("The ${facing.tag} recorder stopped (error $what/$extra)")
    }

    private fun stopCapture() {
        try {
            session?.stopRepeating()
            session?.abortCaptures()
        } catch (e: Exception) {
        }
    }

    private fun request(targets: List<android.view.Surface>): CaptureRequest {
        val b = device!!.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
        targets.forEach { b.addTarget(it) }
        fpsRange?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        if (stabilize) {
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)
        }
        return b.build()
    }

    private fun stopRecorder() {
        val r = recorder ?: return
        val file = currentFile
        val started = recorderStarted
        recorder = null
        recorderStarted = false
        recorderSurface = null
        currentFile = null
        try {
            if (!started) throw IllegalStateException("never started")
            r.stop()
        } catch (e: RuntimeException) {
            // Never started, or no frames arrived: the file is unusable.
            file?.delete()
        } finally {
            r.release()
        }
    }

    private fun buildRecorder(file: File, hint: Int): MediaRecorder {
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            if (audioBitrate != null) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setOutputFile(file.absolutePath)
            r.setVideoEncoder(if (useHevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            r.setVideoEncodingBitRate(if (useHevc) hevcBitrate else avcBitrate)
            r.setVideoFrameRate(fpsRange?.upper ?: 30)
            r.setVideoSize(videoSize.width, videoSize.height)
            if (audioBitrate != null) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(audioBitrate)
                r.setAudioSamplingRate(44100)
                r.setAudioChannels(1)
            }
            r.setOrientationHint(hint)
            r.setOnErrorListener { _, what, extra -> handler.post { onRecorderError(what, extra) } }
            r.prepare()
        } catch (e: Exception) {
            r.release()
            throw e
        }
        return r
    }

    /** Makes the clip play upright for the way the phone is held ([deviceDegrees] from the motion sensor). */
    private fun orientationHint(deviceDegrees: Int): Int =
        if (facing == Facing.FRONT) (sensorOrientation - deviceDegrees + 360) % 360
        else (sensorOrientation + deviceDegrees) % 360

    private fun fail(message: String) {
        if (closed) return
        onError(this, message)
    }
}
