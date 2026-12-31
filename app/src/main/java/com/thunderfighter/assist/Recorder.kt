package com.thunderfighter.assist

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaRecorder
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Saves the frames the assistant works with as a video in Movies/ThunderAssist, with its decisions written
 * below the picture. Android allows one mirror per permission, so this cannot be a second screen recording.
 */
class Recorder(private val context: Context, private val width: Int, private val height: Int) {
    private val thread = HandlerThread("record", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    private val handler = Handler(thread.looper)
    private val busy = AtomicBoolean(false)
    private val pixels = IntArray(width * height)
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    // Doubled, because video stores colour at half the resolution.
    private val picture = Rect(0, 0, width * 2, height * 2)
    private val totalHeight = (height * 2 + STRIP + 15) / 16 * 16
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 17f
    }
    private var recorder: MediaRecorder? = null
    private var surface: Surface? = null
    private var file: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var last = 0L
    private var frames = 0

    init {
        handler.post { guard { open() } }
    }

    /** Copies the frame and returns at once. Skips it when the last one is still being written. */
    fun add(frame: IntArray, first: String, second: String) {
        if (frame.size != pixels.size) return
        val now = SystemClock.uptimeMillis()
        if (now - last < 1000 / 31 || !busy.compareAndSet(false, true)) return
        last = now
        frame.copyInto(pixels)
        val posted = handler.post {
            guard { draw(first, second) }
            busy.set(false)
        }
        if (!posted) busy.set(false)
    }

    /** Finishes the file; [done] is told on the main thread whether it was saved. */
    fun finish(done: (Boolean) -> Unit) {
        handler.post {
            val saved = close()
            Handler(Looper.getMainLooper()).post { done(saved) }
            thread.quitSafely()
        }
    }

    private fun guard(work: () -> Unit) = try {
        work()
    } catch (e: Exception) {
        Log.e("Assist", "recording failed", e)
        close()
        Unit
    }

    private fun open() {
        val name = "assist_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val target = context.contentResolver.insert(
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/ThunderAssist")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            },
        ) ?: error("no media entry")
        uri = target
        val output = context.contentResolver.openFileDescriptor(target, "rw") ?: error("no file")
        file = output
        @Suppress("DEPRECATION")
        val r = MediaRecorder()
        recorder = r
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        r.setVideoSize(width * 2, totalHeight)
        r.setVideoFrameRate(30)
        r.setVideoEncodingBitRate(3_000_000)
        r.setOutputFile(output.fileDescriptor)
        r.prepare()
        surface = r.surface
        r.start()
        startedAt = SystemClock.uptimeMillis()
    }

    private var startedAt = 0L

    private fun draw(first: String, second: String) {
        val target = surface ?: return
        if (SystemClock.uptimeMillis() - startedAt > LIMIT_MS) {
            close()
            return
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        val canvas = target.lockHardwareCanvas()
        try {
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(bitmap, null, picture, null)
            canvas.drawText(first, 6f, height * 2 + 20f, paint)
            canvas.drawText(second, 6f, height * 2 + 42f, paint)
        } finally {
            target.unlockCanvasAndPost(canvas)
        }
        frames++
    }

    private var saved = false

    private fun close(): Boolean {
        val target = uri ?: return saved
        uri = null
        surface = null
        saved = try {
            recorder?.stop()
            frames > 0
        } catch (e: RuntimeException) {
            Log.e("Assist", "recording not finished", e)
            false
        }
        recorder?.release()
        recorder = null
        file?.close()
        file = null
        if (saved) context.contentResolver.update(
            target, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null,
        ) else context.contentResolver.delete(target, null, null)
        Log.i("Assist", "recording saved=$saved frames=$frames")
        return saved
    }

    private companion object {
        const val STRIP = 50
        const val LIMIT_MS = 10 * 60 * 1000L
    }
}