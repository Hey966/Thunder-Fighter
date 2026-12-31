package com.thunderfighter.assist

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.View
import com.thunderfighter.assist.core.ArenaSim

/** Offline practice game, for trying the controller without touching a real account. */
class ArenaActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(ArenaView(this))
    }

    override fun onResume() {
        super.onResume()
        Engine.arenaVisible = true
    }

    override fun onPause() {
        Engine.arenaVisible = false
        Engine.control?.stop(null)
        super.onPause()
    }
}

private class ArenaView(context: Context) : View(context) {
    private val paint = Paint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB0B8C8.toInt()
        textSize = 14 * resources.displayMetrics.scaledDensity
    }
    private var sim: ArenaSim? = null
    private var last = 0L
    private var logged = 0
    private var fromX = 0f
    private var fromY = 0f

    override fun onDraw(canvas: Canvas) {
        val k = width / 240f
        val s = sim ?: ArenaSim(240f, height / k, System.nanoTime().toInt()).also { sim = it }
        val now = System.nanoTime()
        if (last != 0L) s.step(((now - last) / 1e9f).coerceAtMost(0.05f))
        last = now
        canvas.drawColor(ArenaSim.BACKGROUND)
        s.draw { x, y, hw, hh, c ->
            paint.color = c
            canvas.drawRect((x - hw) * k, (y - hh) * k, (x + hw) * k, (y + hh) * k, paint)
        }
        val line = "時間 ${s.time.toInt()}　被擊中 ${s.hits}　擊落 ${s.kills}　道具 ${s.collected}/${s.itemsSpawned}"
        canvas.drawText(line, 16f, height - 60f, text)
        if (s.time.toInt() / 10 > logged) {
            logged = s.time.toInt() / 10
            Log.i("Assist", "arena t=${s.time.toInt()} hits=${s.hits} kills=${s.kills} items=${s.collected}/${s.itemsSpawned}")
        }
        postInvalidateOnAnimation()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_MOVE) {
            val k = width / 240f
            sim?.drag((e.x - fromX) / k, (e.y - fromY) / k)
        }
        fromX = e.x
        fromY = e.y
        return true
    }
}