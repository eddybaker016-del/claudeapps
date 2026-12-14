package com.example.dashcam

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.media.MediaCodec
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
        return cm.cameraIdList.firstOrNull { id ->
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
 * One camera filming into a chain of MP4 files. The camera writes into a "persistent" encoder
 * surface, so switching to the next loop clip only swaps the MediaRecorder: the camera keeps
 * running and the gap between clips stays tiny. Every method must run on [handler]'s thread.
 */
class CameraRig(
    private val ctx: Context,
    val facing: Facing,
    private val cameraId: String,
    private val sensorOrientation: Int,
    val videoSize: Size,
    private val fpsRange: Range<Int>?,
    private val bitrate: Int,
    private val hevc: Boolean,
    /** Audio bitrate, or null to film without sound. */
    private val audioBitrate: Int?,
    private val stabilize: Boolean,
    private val handler: Handler,
    private val onError: (CameraRig, String) -> Unit,
) {
    private val recorderSurface = MediaCodec.createPersistentInputSurface()
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var recorder: MediaRecorder? = null
    private var preview: android.view.Surface? = null
    private var closed = false

    /** The clip being written right now. Loop recording must not delete it. */
    var currentFile: File? = null
        private set

    private var pendingFile: File? = null
    private var pendingRotation = 0

    @SuppressLint("MissingPermission")
    fun open(firstFile: File, deviceDegrees: Int) {
        pendingFile = firstFile
        pendingRotation = deviceDegrees
        try {
            // An encoder surface has to be set up once by a recorder before the camera can use it.
            val warmup = File(ctx.cacheDir, "warmup-${facing.tag}.mp4")
            buildRecorder(warmup, 0).release()
            warmup.delete()
            val cm = ctx.getSystemService(CameraManager::class.java)
            cm.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) {
                        camera.close()
                        return
                    }
                    device = camera
                    configure(null)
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
        if (preview == surface) {
            done()
            return
        }
        preview = surface
        if (device == null || closed) {
            done()
            return
        }
        configure(done)
    }

    /** Ends the current clip and starts the next one, without stopping the camera. */
    fun roll(next: File, deviceDegrees: Int) {
        if (closed || recorder == null) return
        val s = session ?: return
        try {
            // Briefly send frames only to the preview while the recorders are swapped.
            val p = preview
            if (p != null) s.setRepeatingRequest(request(listOf(p)), null, handler) else s.stopRepeating()
        } catch (e: Exception) {
            // The session may be switching; the recorder swap below still works.
        }
        stopRecorder()
        try {
            startRecorder(next, deviceDegrees)
            repeat()
        } catch (e: Exception) {
            fail("Couldn't start the next ${facing.tag} clip: ${e.message}")
        }
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            session?.stopRepeating()
        } catch (e: Exception) {
        }
        stopRecorder()
        runCatching { session?.close() }
        runCatching { device?.close() }
        session = null
        device = null
        recorderSurface.release()
    }

    private fun configure(done: (() -> Unit)?) {
        val camera = device
        if (camera == null) {
            done?.invoke()
            return
        }
        val outputs = listOfNotNull(recorderSurface, preview)
        try {
            @Suppress("DEPRECATION")
            camera.createCaptureSession(outputs, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (closed) {
                        s.close()
                        done?.invoke()
                        return
                    }
                    session = s
                    try {
                        val first = pendingFile
                        if (first != null) {
                            pendingFile = null
                            startRecorder(first, pendingRotation)
                        }
                        repeat()
                    } catch (e: Exception) {
                        fail("Couldn't start filming with the ${facing.tag} camera: ${e.message}")
                    }
                    done?.invoke()
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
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

    private fun repeat() {
        val s = session ?: return
        val targets = listOfNotNull(if (recorder != null) recorderSurface else null, preview)
        if (targets.isEmpty()) return
        s.setRepeatingRequest(request(targets), null, handler)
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

    private fun startRecorder(file: File, deviceDegrees: Int) {
        val r = buildRecorder(file, orientationHint(deviceDegrees))
        r.setOnErrorListener { _, what, extra -> handler.post { fail("The ${facing.tag} recorder stopped (error $what/$extra)") } }
        r.start()
        recorder = r
        currentFile = file
    }

    private fun stopRecorder() {
        val r = recorder ?: return
        val file = currentFile
        recorder = null
        currentFile = null
        try {
            r.stop()
        } catch (e: RuntimeException) {
            // No frames arrived (for example the camera was cut off): the file is unusable.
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
            r.setVideoEncoder(if (hevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            r.setVideoEncodingBitRate(bitrate)
            r.setVideoFrameRate(fpsRange?.upper ?: 30)
            r.setVideoSize(videoSize.width, videoSize.height)
            if (audioBitrate != null) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(audioBitrate)
                r.setAudioSamplingRate(44100)
                r.setAudioChannels(1)
            }
            r.setOrientationHint(hint)
            r.setInputSurface(recorderSurface)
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
