package com.thunderfighter.assist

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log

/** Mirrors the screen into small frames. Frames stay in memory and are never stored or sent. */
class CaptureService : Service() {
    private val thread = HandlerThread("capture").apply { start() }
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("capture", "畫面辨識", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, "capture")
            .setSmallIcon(R.drawable.ic_fighter)
            .setContentTitle("雷霆輔助器正在讀取畫面")
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        if (data == null || projection != null) return START_NOT_STICKY
        begin(data)
        return START_NOT_STICKY
    }

    private fun begin(data: Intent) {
        val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, data)
        if (p == null) {
            stopSelf()
            return
        }
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() = stopSelf()
        }, main)

        val size = Engine.displaySize(this)
        val w = Engine.FRAME_WIDTH
        val h = w * size.heightPixels / size.widthPixels
        val pixels = IntArray(w * h)
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        reader = r
        r.setOnImageAvailableListener({ source ->
            val image = source.acquireLatestImage() ?: return@setOnImageAvailableListener
            image.use {
                val plane = it.planes[0]
                val buffer = plane.buffer
                val row = ByteArray(w * 4)
                for (y in 0 until h) {
                    buffer.position(y * plane.rowStride)
                    buffer.get(row, 0, row.size)
                    for (x in 0 until w) {
                        val i = x * 4
                        pixels[y * w + x] = (0xFF shl 24) or ((row[i].toInt() and 255) shl 16) or
                            ((row[i + 1].toInt() and 255) shl 8) or (row[i + 2].toInt() and 255)
                    }
                }
            }
            if (Engine.wantSnapshot) {
                Engine.wantSnapshot = false
                Engine.snapshot = Frame(pixels.clone(), w, h)
            }
            Engine.onFrame?.invoke(pixels, w, h)
        }, Handler(thread.looper))
        display = p.createVirtualDisplay(
            "assist", w, h, size.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null,
        )
        Engine.capturing = true
        Log.i("Assist", "capture ${w}x$h on API ${Build.VERSION.SDK_INT}")
    }

    override fun onDestroy() {
        Engine.capturing = false
        Engine.onCaptureStopped?.invoke()
        display?.release()
        projection?.stop()
        reader?.setOnImageAvailableListener(null, null)
        thread.quitSafely()
        super.onDestroy()
    }
}