package app.msgr.android.attachments

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * The encoder side of [VideoScaler] (MSGR-31.19-ANDROID): an EGL context whose window surface is the encoder's input
 * [surface] (EGL_RECORDABLE_ANDROID), current on the calling thread from construction until [close]. Everything drawn
 * and [swap]ped here becomes one encoder input frame — pixels only, in GPU memory, never a file.
 */
internal class EncoderInputSurface(
    private val surface: Surface,
) : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: android.opengl.EGLContext
    private val window: android.opengl.EGLSurface

    init {
        check(display != EGL14.EGL_NO_DISPLAY) { "no EGL display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize" }
        val config = chooseConfig()
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, CONTEXT_ATTRIBS, 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        window = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface" }
        check(EGL14.eglMakeCurrent(display, window, window, context)) { "eglMakeCurrent" }
    }

    private fun chooseConfig(): EGLConfig {
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, CONFIG_ATTRIBS, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "no recordable EGL config"
        }
        return checkNotNull(configs[0])
    }

    /** Hands the frame just drawn to the encoder, stamped [presentationUs]. */
    fun swap(presentationUs: Long) {
        EGLExt.eglPresentationTimeANDROID(display, window, presentationUs * NANOS_PER_MICRO)
        check(EGL14.eglSwapBuffers(display, window)) { "eglSwapBuffers" }
    }

    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, window)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display)
        surface.release()
    }

    private companion object {
        const val NANOS_PER_MICRO = 1_000L
        const val CHANNEL_BITS = 8

        /** RGB888, GLES2, recordable (the encoder's input surface accepts it); key/value pairs, then EGL_NONE. */
        val CONFIG_ATTRIBS =
            listOf(
                EGL14.EGL_RED_SIZE to CHANNEL_BITS,
                EGL14.EGL_GREEN_SIZE to CHANNEL_BITS,
                EGL14.EGL_BLUE_SIZE to CHANNEL_BITS,
                EGL14.EGL_RENDERABLE_TYPE to EGL14.EGL_OPENGL_ES2_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID to 1,
            ).flatMap { (key, value) -> listOf(key, value) }.toIntArray() + EGL14.EGL_NONE
        val CONTEXT_ATTRIBS = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
    }
}

/**
 * The decoder side of [VideoScaler]: a [SurfaceTexture] the decoder renders each frame into (GPU memory only) and the
 * one draw that scales that frame onto the current EGL surface at the viewport's size. Construct it while an
 * [EncoderInputSurface] is current. Frame-available callbacks arrive on its own thread, so the codec loop's thread
 * needs no Looper; [awaitFrame] is bounded and fails loudly rather than hanging a send.
 */
internal class DecoderOutputSurface(
    private val width: Int,
    private val height: Int,
) : AutoCloseable {
    private val callbacks = HandlerThread("msgr-video-scale").apply { start() }
    private val frames = Semaphore(0)
    private val texture = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
    private val frameTexture = SurfaceTexture(texture)
    private val program = buildProgram()
    private val transform = FloatArray(MATRIX_SIZE)
    private val quad: FloatBuffer =
        ByteBuffer.allocateDirect(QUAD.size * FLOAT_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer().put(QUAD)

    /** Where the decoder renders. */
    val surface = Surface(frameTexture)

    init {
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        frameTexture.setOnFrameAvailableListener({ frames.release() }, Handler(callbacks.looper))
    }

    /** Waits for the frame the decoder was just told to render, then latches it into the texture. */
    fun awaitFrame() {
        if (!frames.tryAcquire(FRAME_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            throw IOException("no decoded frame within $FRAME_TIMEOUT_MS ms")
        }
        frameTexture.updateTexImage()
    }

    /** Draws the latched frame scaled to fill [width] x [height]. */
    fun draw() {
        frameTexture.getTransformMatrix(transform)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        bind("aPosition", 0)
        bind("aTextureCoord", COORDS)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uSTMatrix"), 1, false, transform, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, VERTICES)
        check(GLES20.glGetError() == GLES20.GL_NO_ERROR) { "GL draw failed" }
    }

    private fun bind(
        name: String,
        offset: Int,
    ) {
        val location = GLES20.glGetAttribLocation(program, name)
        quad.position(offset)
        GLES20.glVertexAttribPointer(location, COORDS, GLES20.GL_FLOAT, false, STRIDE, quad)
        GLES20.glEnableVertexAttribArray(location)
    }

    override fun close() {
        surface.release()
        frameTexture.release()
        GLES20.glDeleteProgram(program)
        GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
        callbacks.quitSafely()
    }

    private companion object {
        const val FRAME_TIMEOUT_MS = 5_000L
        const val MATRIX_SIZE = 16
        const val FLOAT_BYTES = 4
        const val COORDS = 2
        const val VERTICES = 4
        const val STRIDE = COORDS * 2 * FLOAT_BYTES

        /** A full-viewport triangle strip: x, y, then u, v per vertex. */
        val QUAD = floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)

        const val VERTEX_SHADER =
            "uniform mat4 uSTMatrix;\n" +
                "attribute vec4 aPosition;\n" +
                "attribute vec4 aTextureCoord;\n" +
                "varying vec2 vTextureCoord;\n" +
                "void main() {\n" +
                "  gl_Position = aPosition;\n" +
                "  vTextureCoord = (uSTMatrix * aTextureCoord).xy;\n" +
                "}\n"

        const val FRAGMENT_SHADER =
            "#extension GL_OES_EGL_image_external : require\n" +
                "precision mediump float;\n" +
                "varying vec2 vTextureCoord;\n" +
                "uniform samplerExternalOES sTexture;\n" +
                "void main() {\n" +
                "  gl_FragColor = texture2D(sTexture, vTextureCoord);\n" +
                "}\n"

        fun buildProgram(): Int {
            val program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER))
            GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER))
            GLES20.glLinkProgram(program)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] == GLES20.GL_TRUE) { "GL program did not link" }
            return program
        }

        fun shader(
            type: Int,
            source: String,
        ): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val compiled = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
            check(compiled[0] == GLES20.GL_TRUE) { "GL shader did not compile" }
            return shader
        }
    }
}
