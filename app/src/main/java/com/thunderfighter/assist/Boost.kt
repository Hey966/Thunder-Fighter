package com.thunderfighter.assist

import android.os.Build
import android.os.PerformanceHintManager
import android.os.Process
import android.util.Log
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Keeps the threads that watch the screen from starving while the game keeps the phone busy. At a quarter of the
 * usual speed, dodging was seen to fail several times a minute.
 */
object Boost {
    private const val TARGET_NANOS = 10_000_000L
    private val threads = CopyOnWriteArraySet<Int>()
    private var session: PerformanceHintManager.Session? = null
    private var known = 0

    /** Call on each of those threads once. */
    fun enter() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        threads += Process.myTid()
    }

    /** Tells Android how long a picture took, so that it picks fast enough processors. On the capture thread. */
    fun worked(nanos: Long, manager: PerformanceHintManager?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager == null || nanos <= 0) return
        try {
            if (threads.size != known) {
                known = threads.size
                session?.close()
                session = manager.createHintSession(threads.toIntArray(), TARGET_NANOS)
                Log.i("Assist", "performance hints for $known threads: ${session != null}")
            }
            session?.reportActualWorkDuration(nanos)
        } catch (e: RuntimeException) {
            // Only a hint; some phones do not take any.
            Log.w("Assist", "no performance hints", e)
            session = null
        }
    }

    /** On the capture thread, when it ends. */
    fun leave() {
        threads -= Process.myTid()
        known = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) session?.close()
        session = null
    }
}
