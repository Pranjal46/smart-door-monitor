package com.smartdoormonitor.player

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Off-screen SurfaceTexture + EGL14 pbuffer frame grabber for background RTSP motion detection.
 *
 * Binds ExoPlayer to a real Surface backed by a SurfaceTexture(320x180) so hardware H.264
 * decoders on OnePlus 9 / Snapdragon 888 keep delivering frames even while IdleScreen or
 * Night Mode OLED blackout covers the display. Renders each incoming frame into a tiny 64x36
 * pbuffer via GLES20 and extracts top-down luminance values matching MotionZoneScreen coordinates.
 */
class OffscreenSurfaceFrameGrabber(
    private val bufferWidth: Int = 320,
    private val bufferHeight: Int = 180,
    private val sampleWidth: Int = FrameMotionDetector.SAMPLE_WIDTH,
    private val sampleHeight: Int = FrameMotionDetector.SAMPLE_HEIGHT
) {
    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var programId: Int = 0
    private var oesTextureId: Int = 0
    private var aPosLoc: Int = -1
    private var aTexLoc: Int = -1
    private var uTexMatrixLoc: Int = -1
    private var uTexLoc: Int = -1

    private var surfaceTexture: SurfaceTexture? = null
    @Volatile
    var surface: Surface? = null
        private set

    private val frameAvailable = AtomicBoolean(false)
    private var hasReceivedAnyFrame = false
    private val texMatrix = FloatArray(16)
    private var rgbaBuffer: ByteBuffer = ByteBuffer.allocateDirect(sampleWidth * sampleHeight * 4)
        .order(ByteOrder.nativeOrder())

    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    private val texCoordBuffer: FloatBuffer = ByteBuffer.allocateDirect(TEX_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(TEX_COORDS)
            position(0)
        }

    @Volatile
    private var isReleased = false

    suspend fun initAndGetSurface(): Surface? {
        if (isReleased) return null
        surface?.let { if (it.isValid) return it }

        val handler = ensureThread()
        return suspendCancellableCoroutine { continuation ->
            val posted = handler.post {
                val created = runCatching { initGlLocked() }
                    .onFailure { Log.e(TAG, "Failed to initialize off-screen EGL/SurfaceTexture", it) }
                    .getOrNull()
                if (continuation.isActive) {
                    continuation.resume(created)
                }
            }
            if (!posted && continuation.isActive) {
                continuation.resume(null)
            }
        }
    }

    /**
     * Reads the newest decoded frame from the off-screen SurfaceTexture as a top-down
     * 64x36 luminance array. Returns null if no new video frame has arrived yet.
     */
    suspend fun grabNewFrameLuma(): IntArray? {
        if (isReleased) return null
        val handler = glHandler ?: return null
        if (surfaceTexture == null) return null

        return suspendCancellableCoroutine { continuation ->
            val posted = handler.post {
                val luma = if (isReleased) {
                    null
                } else {
                    runCatching { drawAndReadLumaLocked() }
                        .onFailure { Log.w(TAG, "Off-screen frame grab error: ${it.localizedMessage}") }
                        .getOrNull()
                }
                if (continuation.isActive) {
                    continuation.resume(luma)
                }
            }
            if (!posted && continuation.isActive) {
                continuation.resume(null)
            }
        }
    }

    /**
     * Detaches the Surface from [player] synchronously on caller thread, then asynchronously
     * tears down SurfaceTexture, GL resources, EGL context, and HandlerThread.
     */
    fun release(player: ExoPlayer? = null) {
        if (isReleased) return
        isReleased = true

        val currentSurface = surface
        if (player != null && currentSurface != null) {
            runCatching { player.clearVideoSurface(currentSurface) }
        }
        surface = null

        val handler = glHandler
        val thread = glThread
        glHandler = null
        glThread = null

        if (handler != null && thread != null) {
            handler.post {
                runCatching { releaseGlLocked(currentSurface) }
                runCatching { thread.quitSafely() }
            }
        } else {
            runCatching { currentSurface?.release() }
        }
    }

    private fun ensureThread(): Handler {
        glHandler?.let { return it }
        val thread = HandlerThread("MotionSurfaceGL").apply { start() }
        glThread = thread
        return Handler(thread.looper).also { glHandler = it }
    }

    private fun initGlLocked(): Surface? {
        if (isReleased) return null
        surface?.let { if (it.isValid) return it }

        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "EGL_NO_DISPLAY" }

        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
        eglDisplay = display

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) && numConfigs[0] > 0) {
            "eglChooseConfig failed"
        }
        val config = configs[0] ?: error("EGLConfig was null")

        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        eglContext = context

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH, sampleWidth,
            EGL14.EGL_HEIGHT, sampleHeight,
            EGL14.EGL_NONE
        )
        val pbuffer = EGL14.eglCreatePbufferSurface(display, config, pbufferAttribs, 0)
        check(pbuffer != EGL14.EGL_NO_SURFACE) { "eglCreatePbufferSurface failed" }
        eglSurface = pbuffer

        check(EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context)) { "eglMakeCurrent failed" }

        programId = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPosLoc = GLES20.glGetAttribLocation(programId, "aPos")
        aTexLoc = GLES20.glGetAttribLocation(programId, "aTex")
        uTexMatrixLoc = GLES20.glGetUniformLocation(programId, "uTexMatrix")
        uTexLoc = GLES20.glGetUniformLocation(programId, "sTex")

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        oesTextureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(oesTextureId).apply {
            setDefaultBufferSize(bufferWidth, bufferHeight)
            setOnFrameAvailableListener({ frameAvailable.set(true) }, glHandler)
        }
        surfaceTexture = st

        val outSurface = Surface(st)
        surface = outSurface
        return outSurface
    }

    private fun drawAndReadLumaLocked(): IntArray? {
        val st = surfaceTexture ?: return null
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return null

        val hasNew = frameAvailable.getAndSet(false)
        if (!hasNew && !hasReceivedAnyFrame) {
            return null
        }

        if (!hasNew) {
            // Skip duplicate frame so static stalls do not falsely erode the leaky dwell timer.
            return null
        }

        if (EGL14.eglGetCurrentContext() != eglContext) {
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        }

        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        hasReceivedAnyFrame = true

        GLES20.glViewport(0, 0, sampleWidth, sampleHeight)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(uTexLoc, 0)
        GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aPosLoc)
        GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        texCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aTexLoc)
        GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPosLoc)
        GLES20.glDisableVertexAttribArray(aTexLoc)

        rgbaBuffer.position(0)
        GLES20.glReadPixels(
            0,
            0,
            sampleWidth,
            sampleHeight,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            rgbaBuffer
        )

        // Flip bottom-up GL rows into top-down luma layout matching normalized ROI coordinates.
        val luma = IntArray(sampleWidth * sampleHeight)
        val stride = sampleWidth * 4
        for (glRow in 0 until sampleHeight) {
            val dstRowOffset = (sampleHeight - 1 - glRow) * sampleWidth
            val srcRowOffset = glRow * stride
            for (x in 0 until sampleWidth) {
                val p = srcRowOffset + x * 4
                val r = rgbaBuffer.get(p).toInt() and 0xFF
                val g = rgbaBuffer.get(p + 1).toInt() and 0xFF
                val b = rgbaBuffer.get(p + 2).toInt() and 0xFF
                luma[dstRowOffset + x] = (r * 77 + g * 150 + b * 29) shr 8
            }
        }
        return luma
    }

    private fun releaseGlLocked(detachedSurface: Surface?) {
        runCatching { detachedSurface?.release() }
        runCatching {
            surfaceTexture?.setOnFrameAvailableListener(null)
            surfaceTexture?.release()
        }
        surfaceTexture = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                if (oesTextureId != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
                    oesTextureId = 0
                }
                if (programId != 0) {
                    GLES20.glDeleteProgram(programId)
                    programId = 0
                }
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                }
                EGL14.eglTerminate(eglDisplay)
            }
        }
        eglSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES20.glCreateProgram()
        check(program != 0) { "glCreateProgram failed" }
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            error("Program link failed: $log")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        check(shader != 0) { "glCreateShader failed for type=$type" }
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("Shader compile failed: $log")
        }
        return shader
    }

    companion object {
        private const val TAG = "MotionSurfaceGL"

        private val QUAD_COORDS = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )

        private val TEX_COORDS = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )

        private const val VERTEX_SHADER = """
            attribute vec4 aPos;
            attribute vec2 aTex;
            uniform mat4 uTexMatrix;
            varying vec2 vTex;
            void main() {
                gl_Position = aPos;
                vTex = (uTexMatrix * vec4(aTex, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTex;
            uniform samplerExternalOES sTex;
            void main() {
                gl_FragColor = texture2D(sTex, vTex);
            }
        """
    }
}
