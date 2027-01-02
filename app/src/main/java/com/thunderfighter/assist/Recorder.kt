package com.thunderfighter.assist

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodecList
import android.media.MediaFormat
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

/**
 * Saves the screen exactly as it was, floating panel included, as a video in Movies/ThunderAssist. What the
 * assistant made of it is written on a strip below the picture. Android allows one mirror per permission,
 * so [Mirror] provides the picture.
 */
class Recorder(private val context: Context, width: Int, height: Int) {
    private val thread = HandlerThread("record").apply { start() }
    private val handler = Handler(thread.looper)

    // Full size if the phone can encode it, otherwise smaller in the same proportions.
    private val scale = floatArrayOf(1f, 0.75f, 2f / 3f, 0.5f).firstOrNull { supported(size(width, it), total(height, it)) } ?: 0.5f
    private val videoWidth = size(width, scale)
    private val pictureHeight = size(height, scale)
    private val videoHeight = total(height, scale)
    private val caption = Bitmap.createBitmap(videoWidth, videoHeight - pictureHeight, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(caption)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = videoWidth / 28f
    }
    private var film: Film? = null

    /** Whether the next picture is wanted. */
    @Volatile private var ready = false
    private var recorder: MediaRecorder? = null
    private var surface: Surface? = null
    private var file: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var startedAt = 0L
    private var next = 0L
    @Volatile private var copying = 0L
    private var frames = 0
    private var spent = 0L
    private var saved = false

    init {
        handler.post {
            try {
                open()
                ready = true
            } catch (e: Exception) {
                Log.e("Assist", "recording failed", e)
                close()
            }
        }
    }

    private fun size(length: Int, k: Float) = (length * k).toInt() / 2 * 2
    private fun total(height: Int, k: Float) = (size(height, k) + (STRIP * k).toInt() + 15) / 16 * 16

    private fun supported(w: Int, h: Int) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any {
        it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes &&
            it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities?.isSizeSupported(w, h) == true
    }

    /**
     * Adds what [mirror] shows right now. Called on the capture thread, after the assistant has decided; all but
     * the copying is done on a thread of its own. Skips pictures rather than make anyone wait, and most of them
     * while the phone is [slow], as dodging comes first.
     */
    fun add(mirror: Mirror, slow: Boolean, first: String, second: String) {
        val now = SystemClock.uptimeMillis()
        if (!ready || now < next) return
        ready = false
        next = now + if (slow) 150L else 30L
        val shot = mirror.copy(videoWidth, pictureHeight)
        copying += SystemClock.uptimeMillis() - now
        handler.post {
            try {
                draw(mirror, shot, first, second)
            } catch (e: RuntimeException) {
                Log.e("Assist", "recording failed", e)
                close()
            }
        }
    }

    private fun draw(mirror: Mirror, shot: Shot, first: String, second: String) {
        val target = surface ?: return
        val now = SystemClock.uptimeMillis()
        if (now - startedAt > LIMIT_MS) {
            close()
            return
        }
        canvas.drawColor(Color.BLACK)
        canvas.drawText(first, 12f, paint.textSize * 1.15f, paint)
        canvas.drawText(second, 12f, paint.textSize * 2.4f, paint)
        val f = film ?: Film(mirror, target, videoWidth, videoHeight, pictureHeight).also { film = it }
        f.add(shot, caption)
        frames++
        spent += SystemClock.uptimeMillis() - now
        ready = true
    }

    /** Finishes the file; [done] is told on the main thread whether it was saved. */
    fun finish(done: (Boolean) -> Unit) {
        handler.post {
            val saved = close()
            Handler(Looper.getMainLooper()).post { done(saved) }
            thread.quitSafely()
        }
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
        r.setVideoSize(videoWidth, videoHeight)
        r.setVideoFrameRate(30)
        r.setVideoEncodingBitRate(8_000_000)
        r.setOutputFile(output.fileDescriptor)
        r.prepare()
        surface = r.surface
        r.start()
        startedAt = SystemClock.uptimeMillis()
    }

    private fun close(): Boolean {
        val target = uri ?: return saved
        uri = null
        surface = null
        ready = false
        film?.close()
        film = null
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
        Log.i("Assist", "recording saved=$saved frames=$frames ${videoWidth}x$videoHeight cost=${spent / maxOf(1, frames)}ms copying=${copying / maxOf(1, frames)}ms")
        return saved
    }

    private companion object {
        const val STRIP = 104
        const val LIMIT_MS = 10 * 60 * 1000L
    }
}