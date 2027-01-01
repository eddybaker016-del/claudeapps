package com.example.dashcam

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaRecorder
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Records Both as ONE video: the back camera fills the picture and the front camera (your face)
 * sits small in the bottom-right corner. Both cameras send their frames here (as OpenGL
 * textures); every back-camera frame is drawn, with the face on top, into a single recorder,
 * and also onto the live preview. Loop clips only swap the recorder, so the cameras keep running.
 *
 * The cameras deliver their picture upright for a phone held upright (portrait). The video is
 * stored landscape ([size], what every encoder supports) with the picture turned a quarter turn,
 * and a rotation flag in the file turns it back when played.
 */
class DualComposer(
    private val ctx: Context,
    /** Stored video size, landscape (for example 1280x720). */
    val size: Size,
    backSize: Size,
    frontSize: Size,
    private val hevcBitrate: Int,
    private val avcBitrate: Int,
    hevc: Boolean,
    private val audioBitrate: Int?,
    private val fps: Int,
    private val onError: (String) -> Unit,
) {
    private val thread = HandlerThread("combine").apply { start() }
    private val gl = Handler(thread.looper)

    private var useHevc = hevc
    private lateinit var display: EGLDisplay
    private lateinit var config: EGLConfig
    private lateinit var context: EGLContext
    private var idle: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var backTexId = 0
    private var frontTexId = 0
    private lateinit var backTex: SurfaceTexture
    private lateinit var frontTex: SurfaceTexture
    private val backMatrix = FloatArray(16)
    private val frontMatrix = FloatArray(16)
    @Volatile private var frontPending = false
    private var frontSeen = false

    private var recorder: MediaRecorder? = null
    private var recorderStarted = false
    private var lastDegrees = 0
    @Volatile private var closed = false

    /** Surfaces the two cameras film into. */
    lateinit var backFeed: Surface
        private set
    lateinit var frontFeed: Surface
        private set

    /** The clip being written right now. Loop recording must not delete it. */
    @Volatile
    var currentFile: File? = null
        private set

    init {
        runOnGl {
            setUpGl()
            val ids = IntArray(2)
            GLES20.glGenTextures(2, ids, 0)
            backTexId = ids[0]
            frontTexId = ids[1]
            for (id in ids) {
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            }
            backTex = SurfaceTexture(backTexId).apply {
                setDefaultBufferSize(backSize.width, backSize.height)
                // Every road frame draws one frame of the video.
                setOnFrameAvailableListener({ drawFrame() }, gl)
            }
            frontTex = SurfaceTexture(frontTexId).apply {
                setDefaultBufferSize(frontSize.width, frontSize.height)
                setOnFrameAvailableListener({ frontPending = true }, gl)
            }
            backFeed = Surface(backTex)
            frontFeed = Surface(frontTex)
        }
    }

    /** Starts writing [file]. */
    fun start(file: File, deviceDegrees: Int) = gl.post { startClip(file, deviceDegrees) }

    /** Ends the current clip and starts the next one; the cameras keep running. */
    fun roll(next: File, deviceDegrees: Int) = gl.post {
        if (closed) return@post
        stopClip()
        startClip(next, deviceDegrees)
    }

    /** Shows the live combined picture on [surface] (or stops, when null). [done] runs once switched. */
    fun setPreview(surface: Surface?, done: () -> Unit) {
        gl.post {
            try {
                if (previewSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(display, idle, idle, context)
                    EGL14.eglDestroySurface(display, previewSurface)
                    previewSurface = EGL14.EGL_NO_SURFACE
                }
                if (surface != null && surface.isValid && !closed) {
                    previewSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
                }
            } catch (e: Exception) {
                previewSurface = EGL14.EGL_NO_SURFACE
            }
            done()
        }
    }

    /** Stops filming; the clip so far is kept. Call after the cameras are closed. */
    fun close() {
        runOnGl {
            if (closed) return@runOnGl
            closed = true
            stopClip()
            runCatching {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (previewSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, previewSurface)
                EGL14.eglDestroySurface(display, idle)
                backTex.release()
                frontTex.release()
                backFeed.release()
                frontFeed.release()
                EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
        thread.quitSafely()
    }

    // ------------------------------------------------------------------ recorder

    private fun startClip(file: File, deviceDegrees: Int) {
        if (closed) return
        lastDegrees = deviceDegrees
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            if (audioBitrate != null) r.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setOutputFile(file.absolutePath)
            r.setVideoEncoder(if (useHevc) MediaRecorder.VideoEncoder.HEVC else MediaRecorder.VideoEncoder.H264)
            r.setVideoEncodingBitRate(if (useHevc) hevcBitrate else avcBitrate)
            r.setVideoFrameRate(fps)
            r.setVideoSize(size.width, size.height)
            if (audioBitrate != null) {
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioEncodingBitRate(audioBitrate)
                r.setAudioSamplingRate(44100)
                r.setAudioChannels(1)
            }
            // The picture is stored a quarter turn round (see the class notes); this turns it
            // back, plus however the phone is held.
            r.setOrientationHint((90 + deviceDegrees) % 360)
            r.setOnErrorListener { _, what, extra -> gl.post { onRecorderError(what, extra) } }
            r.prepare()
            encoderSurface = EGL14.eglCreateWindowSurface(display, config, r.surface, intArrayOf(EGL14.EGL_NONE), 0)
            r.start()
            recorder = r
            recorderStarted = true
            currentFile = file
            RecorderService.clipsChanged()
        } catch (e: Exception) {
            destroyEncoderSurface()
            runCatching { r.release() }
            file.delete()
            if (useHevc) {
                useHevc = false
                startClip(file, deviceDegrees)
            } else {
                onError("Couldn't start recording both cameras: ${e.message}")
            }
        }
    }

    private fun stopClip() {
        destroyEncoderSurface()
        val r = recorder ?: return
        val file = currentFile
        val started = recorderStarted
        recorder = null
        recorderStarted = false
        currentFile = null
        try {
            if (!started) throw IllegalStateException("never started")
            r.stop()
        } catch (e: RuntimeException) {
            file?.delete()
        } finally {
            r.release()
        }
    }

    private fun destroyEncoderSurface() {
        if (encoderSurface == EGL14.EGL_NO_SURFACE) return
        runCatching {
            EGL14.eglMakeCurrent(display, idle, idle, context)
            EGL14.eglDestroySurface(display, encoderSurface)
        }
        encoderSurface = EGL14.EGL_NO_SURFACE
    }

    private fun onRecorderError(what: Int, extra: Int) {
        if (closed) return
        val file = currentFile
        stopClip()
        if (useHevc) {
            useHevc = false
            if (file != null && file.length() < 512 * 1024) file.delete()
            startClip(Clips.newFile(ctx, Clips.BOTH, java.util.Date()), lastDegrees)
        } else {
            onError("The recorder stopped (error $what/$extra)")
        }
    }

    // ------------------------------------------------------------------ drawing

    private fun drawFrame() {
        if (closed) return
        try {
            EGL14.eglMakeCurrent(display, idle, idle, context)
            backTex.updateTexImage()
            backTex.getTransformMatrix(backMatrix)
            if (frontPending) {
                frontPending = false
                frontTex.updateTexImage()
                frontTex.getTransformMatrix(frontMatrix)
                frontSeen = true
            }
            if (encoderSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(display, encoderSurface, encoderSurface, context)
                render(size.width, size.height, stored = true)
                EGLExt.eglPresentationTimeANDROID(display, encoderSurface, System.nanoTime())
                EGL14.eglSwapBuffers(display, encoderSurface)
            }
            if (previewSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(display, previewSurface, previewSurface, context)
                val w = IntArray(1)
                val h = IntArray(1)
                EGL14.eglQuerySurface(display, previewSurface, EGL14.EGL_WIDTH, w, 0)
                EGL14.eglQuerySurface(display, previewSurface, EGL14.EGL_HEIGHT, h, 0)
                render(w[0], h[0], stored = false)
                if (!EGL14.eglSwapBuffers(display, previewSurface)) {
                    // The screen's surface went away; keep recording without it.
                    EGL14.eglMakeCurrent(display, idle, idle, context)
                    EGL14.eglDestroySurface(display, previewSurface)
                    previewSurface = EGL14.EGL_NO_SURFACE
                }
            }
        } catch (e: Exception) {
            if (!closed) onError("Couldn't combine the two cameras: ${e.message}")
        }
    }

    /**
     * Draws the road full size and the face in the bottom-right corner. In the stored video
     * ([stored]) the picture is laid a quarter turn round; on screen it is upright.
     */
    private fun render(w: Int, h: Int, stored: Boolean) {
        GLES20.glViewport(0, 0, w, h)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        drawTexture(backTexId, backMatrix, stored)
        if (!frontSeen) return

        // Face box in upright-picture fractions: 30% of the width, 9:16, near the bottom-right.
        // The upright picture is portrait: its width is the shorter side of the stored video.
        val uprightW = minOf(size.width, size.height).toFloat()
        val uprightH = maxOf(size.width, size.height).toFloat()
        val fw = 0.30f
        val fh = fw * uprightW * 16f / 9f / uprightH
        val mx = 0.04f
        val my = mx * uprightW / uprightH
        val left = 1f - mx - fw
        val bottom = my
        // Convert to this surface's pixels (x right, y up).
        val (x, y, rw, rh) = if (stored) {
            // Stored a quarter turn: upright (u, v) sits at surface (1 - v, u).
            listOf((1f - (bottom + fh)) * w, left * h, fh * w, fw * h)
        } else {
            listOf(left * w, bottom * h, fw * w, fh * h)
        }
        val border = 3
        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        GLES20.glScissor(x.toInt() - border, y.toInt() - border, rw.toInt() + 2 * border, rh.toInt() + 2 * border)
        GLES20.glClearColor(1f, 1f, 1f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        GLES20.glViewport(x.toInt(), y.toInt(), rw.toInt(), rh.toInt())
        drawTexture(frontTexId, frontMatrix, stored)
    }

    private fun drawTexture(tex: Int, texMatrix: FloatArray, stored: Boolean) {
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTex"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTexMatrix"), 1, false, texMatrix, 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTurn"), 1, false, if (stored) QUARTER_TURN else IDENTITY, 0)
        val pos = GLES20.glGetAttribLocation(program, "aPos")
        val uv = GLES20.glGetAttribLocation(program, "aUv")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, QUAD)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, UV)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(uv)
    }

    // ------------------------------------------------------------------ setup

    private fun setUpGl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "No OpenGL" }
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0) && count[0] > 0) { "No video config" }
        config = configs[0]!!
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        idle = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, idle, idle, context)) { "Couldn't start OpenGL" }
        program = buildProgram()
    }

    private fun buildProgram(): Int {
        fun shader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { GLES20.glGetShaderInfoLog(s) }
            return s
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetProgramInfoLog(p) }
        return p
    }

    private fun runOnGl(block: () -> Unit) {
        val done = CountDownLatch(1)
        var error: Throwable? = null
        gl.post {
            try {
                block()
            } catch (t: Throwable) {
                error = t
            } finally {
                done.countDown()
            }
        }
        done.await(5, TimeUnit.SECONDS)
        error?.let { throw it }
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142

        const val VERTEX = """
            attribute vec4 aPos;
            attribute vec4 aUv;
            uniform mat4 uTexMatrix;
            uniform mat4 uTurn;
            varying vec2 vUv;
            void main() {
                gl_Position = aPos;
                vUv = (uTexMatrix * (uTurn * aUv)).xy;
            }
        """
        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTex;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uTex, vUv);
            }
        """

        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

        /** Surface point (x, y) shows the upright picture's point (y, 1 - x). Column-major. */
        val QUARTER_TURN = floatArrayOf(0f, -1f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)

        fun buffer(vararg v: Float): FloatBuffer =
            ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(v)
                position(0)
            }

        val QUAD = buffer(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val UV = buffer(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    }
}
