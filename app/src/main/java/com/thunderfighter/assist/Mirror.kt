package com.thunderfighter.assist

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Receives the screen at full size once, and hands out both the small picture for the assistant and the
 * untouched one for the recording. Everything except [surface] belongs to the thread of [handler].
 */
class Mirror(
    private val width: Int, private val height: Int,
    private val smallWidth: Int, private val smallHeight: Int,
    private val handler: Handler, private val onFrame: () -> Unit,
) {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext
    private val small: EGLSurface
    private val screenProgram: Int
    private val textProgram: Int
    private val screenTexture: Int
    private val textTexture: Int
    private val texture: SurfaceTexture
    val surface: Surface

    private val matrix = FloatArray(16)
    private val pending = AtomicInteger()
    private val bytes = ByteBuffer.allocateDirect(smallWidth * smallHeight * 4).order(ByteOrder.LITTLE_ENDIAN)
    private val ints = bytes.asIntBuffer()
    private val corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)).position(0)
    }
    private var target: Surface? = null
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "no EGL" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT or EGL14.EGL_WINDOW_BIT,
            EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
        )
        EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, IntArray(1), 0)
        config = configs[0] ?: error("no EGL config")
        context = EGL14.eglCreateContext(
            display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        small = EGL14.eglCreatePbufferSurface(
            display, config, intArrayOf(EGL14.EGL_WIDTH, smallWidth, EGL14.EGL_HEIGHT, smallHeight, EGL14.EGL_NONE), 0,
        )
        check(EGL14.eglMakeCurrent(display, small, small, context)) { "no EGL surface" }
        screenProgram = program("#extension GL_OES_EGL_image_external : require\n", "samplerExternalOES")
        textProgram = program("", "sampler2D")
        val names = IntArray(2)
        GLES20.glGenTextures(2, names, 0)
        screenTexture = names[0]
        textTexture = names[1]
        smooth(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, screenTexture)
        smooth(GLES20.GL_TEXTURE_2D, textTexture)
        texture = SurfaceTexture(screenTexture)
        texture.setDefaultBufferSize(width, height)
        surface = Surface(texture)
        val run = Runnable {
            var n = pending.getAndSet(0)
            if (n == 0) return@Runnable
            EGL14.eglMakeCurrent(display, small, small, context)
            while (n-- > 0) texture.updateTexImage()
            texture.getTransformMatrix(matrix)
            onFrame()
        }
        texture.setOnFrameAvailableListener({
            pending.incrementAndGet()
            handler.removeCallbacks(run)
            handler.post(run)
        }, handler)
    }

    /** Scales the current picture down into [pixels]. */
    fun read(pixels: IntArray) {
        EGL14.eglMakeCurrent(display, small, small, context)
        // Read from the bottom up, so draw it upside down.
        draw(screenProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, screenTexture, matrix, 0, 0, smallWidth, smallHeight, true)
        bytes.position(0)
        GLES20.glReadPixels(0, 0, smallWidth, smallHeight, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        ints.position(0)
        ints.get(pixels, 0, smallWidth * smallHeight)
        for (i in pixels.indices) {
            val c = pixels[i]
            pixels[i] = (0xFF shl 24) or ((c and 0xFF) shl 16) or (c and 0xFF00) or ((c shr 16) and 0xFF)
        }
    }

    /** Draws the current picture unchanged onto a video of the same width, with [caption] below it. */
    fun drawTo(to: Surface, videoWidth: Int, videoHeight: Int, pictureHeight: Int, caption: Bitmap) {
        if (to !== target) {
            detach()
            window = EGL14.eglCreateWindowSurface(display, config, to, intArrayOf(EGL14.EGL_NONE), 0)
            check(window != EGL14.EGL_NO_SURFACE) { "no video surface" }
            target = to
        }
        check(EGL14.eglMakeCurrent(display, window, window, context)) { "video surface lost" }
        EGL14.eglSwapInterval(display, 0)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val top = videoHeight - pictureHeight
        draw(screenProgram, GLES11Ext.GL_TEXTURE_EXTERNAL_OES, screenTexture, matrix, 0, top, videoWidth, pictureHeight, false)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textTexture)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, caption, 0)
        draw(textProgram, GLES20.GL_TEXTURE_2D, textTexture, IDENTITY, 0, 0, videoWidth, top, true)
        EGLExt.eglPresentationTimeANDROID(display, window, System.nanoTime())
        EGL14.eglSwapBuffers(display, window)
    }

    /** Lets go of the video surface. */
    fun detach() {
        if (window != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, small, small, context)
            EGL14.eglDestroySurface(display, window)
        }
        window = EGL14.EGL_NO_SURFACE
        target = null
    }

    fun release() {
        texture.setOnFrameAvailableListener(null)
        detach()
        surface.release()
        texture.release()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, small)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }

    private fun draw(
        program: Int, kind: Int, name: Int, transform: FloatArray, x: Int, y: Int, w: Int, h: Int, flip: Boolean,
    ) {
        GLES20.glViewport(x, y, w, h)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(kind, name)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, transform, 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "flip"), if (flip) 1f else 0f)
        val p = GLES20.glGetAttribLocation(program, "p")
        GLES20.glEnableVertexAttribArray(p)
        GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, corners)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun smooth(kind: Int, name: Int) {
        GLES20.glBindTexture(kind, name)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(kind, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun program(header: String, sampler: String): Int {
        val program = GLES20.glCreateProgram()
        for ((type, code) in listOf(
            GLES20.GL_VERTEX_SHADER to VERTEX,
            GLES20.GL_FRAGMENT_SHADER to header + FRAGMENT.replace("SAMPLER", sampler),
        )) {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, code)
            GLES20.glCompileShader(shader)
            GLES20.glAttachShader(program, shader)
        }
        GLES20.glLinkProgram(program)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetProgramInfoLog(program) }
        return program
    }

    private companion object {
        val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        const val VERTEX = "attribute vec2 p; uniform mat4 m; uniform float flip; varying vec2 t; void main() {" +
            " gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);" +
            " t = (m * vec4(p.x, mix(p.y, 1.0 - p.y, flip), 0.0, 1.0)).xy; }"
        const val FRAGMENT = "precision mediump float; varying highp vec2 t; uniform SAMPLER s;" +
            " void main() { gl_FragColor = texture2D(s, t); }"
    }
}