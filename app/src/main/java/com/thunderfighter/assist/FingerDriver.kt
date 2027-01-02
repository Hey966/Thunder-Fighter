package com.thunderfighter.assist

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlin.math.hypot
import kotlin.math.min

/**
 * Keeps one simulated finger on the screen and slides it in short linked strokes.
 * Runs on the main thread; distances are in frame pixels, [scale] converts to the screen.
 */
class FingerDriver(
    private val service: AccessibilityService,
    private val scale: Float,
    private val width: Int,
    private val height: Int,
    private val maxSpeed: Float,
) {
    @Volatile var travelX = 0f
        private set
    @Volatile var travelY = 0f
        private set
    private val handler = Handler(Looper.getMainLooper())
    private var goalX = 0f
    private var goalY = 0f
    private var playerX = width / 2f
    private var playerY = height * 0.78f
    private var stroke: GestureDescription.StrokeDescription? = null
    private var x = 0f
    private var y = 0f
    private var active = false
    private var busy = false
    private var lastSend = 0L
    private var firstAim = 0L
    private var worked = false
    private var tremble = 1f
    private var lastTap = 0L
    private var lift = false

    /** The service can be connected while no drag ever takes effect; seen on a freshly started emulator. */
    val stuck get() = !worked && firstAim != 0L && SystemClock.uptimeMillis() - firstAim > 3000

    /** Measured time from one stroke to the next. Longer than a stroke, because each needs a round trip. */
    var cycle = SEGMENT.toFloat()
        private set

    /** Whether a new touch may begin. Off when the fighter is out of sight, as it might press a menu button. */
    var mayTouch = true

    /**
     * Drag until the travel is ([toX], [toY]), with the fighter expected at ([px], [py]). Not by a distance from
     * here: the finger went on while that was being worked out, and would go too far by as much.
     */
    fun aim(toX: Float, toY: Float, px: Float, py: Float) {
        goalX = toX
        goalY = toY
        playerX = px
        playerY = py
        if (firstAim == 0L) firstAim = SystemClock.uptimeMillis()
        if (!active || (stroke == null && !busy)) {
            active = true
            next()
        }
    }

    /** Lifts the finger and puts it down again, as the game sometimes ignores a touch for as long as it lasts. */
    fun regrab() {
        if (stroke != null) lift = true
    }

    /** Lifts the finger once the running stroke ends. */
    fun release() {
        active = false
    }

    /** Taps an empty spot low on the screen, again and again, to get through a dialogue. */
    fun skip() {
        // The running stroke lifts the finger by itself once it ends.
        active = false
        val now = SystemClock.uptimeMillis()
        if (busy || stroke != null || now - lastTap < TAP_EVERY) return
        lastTap = now
        Log.i("Assist", "tap to skip the dialogue")
        // Between the skill buttons in the corners, and above the navigation bar.
        val path = at(width * 0.5f, height * 0.92f)
        send(GestureDescription.StrokeDescription(path, 0, 40), null, x, y)
        lastSend = 0L
    }

    private fun next() {
        if (busy) return
        val previous = stroke
        if (!active) {
            if (previous != null) send(previous.continueStroke(at(x, y), 0, 10, false), null, x, y)
            return
        }
        if (lift && previous != null) {
            lift = false
            send(previous.continueStroke(at(x, y), 0, 10, false), null, x, y)
            return
        }
        if (previous == null) {
            if (!mayTouch) return
            // Keep clear of the skill buttons in the lower corners.
            x = playerX.coerceIn(width * 0.25f, width * 0.75f)
            y = playerY.coerceIn(height * 0.40f, height * 0.85f)
            val first = GestureDescription.StrokeDescription(at(x, y), 0, 20, true)
            send(first, first, x, y)
            return
        }
        val dx = goalX - travelX
        val dy = goalY - travelY
        val length = hypot(dx, dy)
        val k = if (length < 0.5f) 0f else min(1f, maxSpeed * cycle / 1000f / length)
        // Android cancels a continued stroke that does not move at all, so tremble by one screen pixel.
        if (k == 0f) tremble = -tremble
        val stepX = if (k == 0f) tremble / scale else dx * k
        val stepY = dy * k
        val nx = x + stepX
        val ny = y + stepY
        if (nx < width * 0.03f || nx > width * 0.97f || ny < height * 0.10f || ny > height * 0.95f) {
            // Out of room: lift, then grab again next to the fighter.
            send(previous.continueStroke(at(x, y), 0, 10, false), null, x, y)
            return
        }
        val path = at(x, y)
        path.lineTo(nx * scale, ny * scale)
        val s = previous.continueStroke(path, 0, SEGMENT, true)
        if (send(s, s, nx, ny)) {
            travelX += stepX
            travelY += stepY
        }
    }

    private fun at(px: Float, py: Float) = Path().apply { moveTo(px * scale, py * scale) }

    private fun send(
        s: GestureDescription.StrokeDescription, keep: GestureDescription.StrokeDescription?,
        nx: Float, ny: Float,
    ): Boolean {
        busy = true
        val now = SystemClock.uptimeMillis()
        if (lastSend != 0L) cycle += ((now - lastSend).toFloat().coerceIn(SEGMENT.toFloat(), 90f) - cycle) * 0.1f
        lastSend = now
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) {
                busy = false
                worked = true
                if (active || stroke != null) next()
            }

            override fun onCancelled(d: GestureDescription?) = interrupted()
        }
        stroke = keep
        x = nx
        y = ny
        val sent = service.dispatchGesture(GestureDescription.Builder().addStroke(s).build(), callback, null)
        if (!sent) interrupted()
        return sent
    }

    /** How often a drag was cut off, usually by a real touch. */
    @Volatile var interruptions = 0
        private set

    /** The user touched the screen: let them play, then take over again. */
    private fun interrupted() {
        interruptions++
        stroke = null
        lastSend = 0L
        handler.postDelayed({
            busy = false
            if (active) next()
        }, 1000)
    }

    private companion object {
        const val SEGMENT = 32L
        const val TAP_EVERY = 250L
    }
}