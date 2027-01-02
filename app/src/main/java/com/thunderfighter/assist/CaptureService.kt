package com.thunderfighter.assist

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.thunderfighter.assist.core.Helpers

/** Mirrors the screen. The pictures are never sent; only [Recorder] stores them. */
class CaptureService : Service() {
    private val thread = HandlerThread("capture").apply { start() }
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    @Volatile private var mirror: Mirror? = null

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
        val worker = Handler(thread.looper)
        worker.post {
            Helpers.onStart = Boost::enter
            Boost.enter()
            val m = Mirror(size.widthPixels, size.heightPixels, w, h, worker) { frame(pixels, w, h) }
            mirror = m
            main.post {
                if (projection === p) display = p.createVirtualDisplay(
                    "assist", size.widthPixels, size.heightPixels, size.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, m.surface, null, null,
                )
            }
        }
        Engine.capturing = true
        Log.i("Assist", "capture ${w}x$h on API ${Build.VERSION.SDK_INT}")
    }

    private fun frame(pixels: IntArray, w: Int, h: Int) {
        val m = mirror ?: return
        m.read(pixels)
        if (Engine.wantSnapshot) {
            Engine.wantSnapshot = false
            Engine.snapshot = Frame(pixels.clone(), w, h)
        }
        val listener = Engine.onFrame
        listener?.invoke(pixels, w, h, m)
    }

    override fun onDestroy() {
        Engine.capturing = false
        Engine.onCaptureStopped?.invoke()
        display?.release()
        projection?.stop()
        projection = null
        Handler(thread.looper).post {
            mirror?.release()
            mirror = null
            Boost.leave()
        }
        thread.quitSafely()
        super.onDestroy()
    }
}