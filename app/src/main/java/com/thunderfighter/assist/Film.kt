package com.thunderfighter.assist

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLUtils
import android.view.Surface

/** Draws the pictures of a [Mirror] onto a video. Belongs to the thread that made it, and may wait for the encoder. */
class Film(mirror: Mirror, to: Surface, private val width: Int, private val height: Int, private val pictureHeight: Int) {
    private val display = mirror.display

    // Sees the textures of the mirror, and keeps them alive until it ends itself.
    private val context = EGL14.eglCreateContext(display, mirror.config, mirror.context, Mirror.VERSION, 0)
    private val window = EGL14.eglCreateWindowSurface(display, mirror.config, to, intArrayOf(EGL14.EGL_NONE), 0)
    private val painter: Painter
    private val text = IntArray(1)

    init {
        check(window != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, window, window, context)) { "no video surface" }
        EGL14.eglSwapInterval(display, 0)
        painter = Painter(false)
        GLES20.glGenTextures(1, text, 0)
        smooth(GLES20.GL_TEXTURE_2D, text[0])
    }

    /** Adds the picture unchanged, with [caption] below it. */
    fun add(shot: Shot, caption: Bitmap) {
        GLES30.glWaitSync(shot.fence, 0, GLES30.GL_TIMEOUT_IGNORED)
        GLES30.glDeleteSync(shot.fence)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val top = height - pictureHeight
        painter.draw(shot.texture, Painter.IDENTITY, 0, top, width, pictureHeight, false)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, text[0])
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, caption, 0)
        painter.draw(text[0], Painter.IDENTITY, 0, 0, width, top, true)
        EGLExt.eglPresentationTimeANDROID(display, window, shot.nanos)
        check(EGL14.eglSwapBuffers(display, window)) { "video surface lost" }
        // The copy is overwritten next, so it must have been read by then.
        GLES20.glFinish()
    }

    fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, window)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }
}
