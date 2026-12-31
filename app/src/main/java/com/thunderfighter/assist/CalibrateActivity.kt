package com.thunderfighter.assist

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.thunderfighter.assist.core.Blob
import com.thunderfighter.assist.core.GameEyes
import com.thunderfighter.assist.core.Kind
import com.thunderfighter.assist.core.Sample

/** Shows what is recognised in a captured picture; tapping it corrects the colours. */
class CalibrateActivity : Activity() {
    private lateinit var settings: Settings
    private lateinit var picture: PictureView
    private lateinit var info: TextView
    private var kind = Kind.PLAYER

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val frame = Engine.snapshot ?: return finish()
        settings = Settings(this)
        info = TextView(this).apply {
            setTextColor(Color.WHITE)
            setPadding(24, 8, 24, 8)
        }
        val kinds = LinearLayout(this)
        val buttons = listOf(Kind.PLAYER, Kind.BULLET, Kind.ENEMY, Kind.ITEM, Kind.BACKGROUND).map { k ->
            Button(this).apply {
                text = k.label
                textSize = 11f
                setPadding(0, 0, 0, 0)
                tag = k
                kinds.addView(this, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        fun select(k: Kind) {
            kind = k
            buttons.forEach { it.setTextColor(if (it.tag == k) color(k) else Color.LTGRAY) }
        }
        buttons.forEach { b -> b.setOnClickListener { select(b.tag as Kind) } }
        picture = PictureView(this, frame) { x, y ->
            val rgb = frame.pixels[y * frame.width + x] and 0xFFFFFF
            settings.samples = settings.samples.filter { it.rgb != rgb } + Sample(kind, rgb)
            refresh(frame)
        }
        val tolerance = SeekBar(this).apply {
            max = 80
            progress = settings.tolerance - 15
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, value: Int, user: Boolean) {
                    settings.tolerance = value + 15
                    refresh(frame)
                }

                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = Unit
            })
        }
        val actions = LinearLayout(this)
        fun action(label: String, run: () -> Unit) = actions.addView(
            Button(this).apply {
                text = label
                setOnClickListener { run() }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
        action("復原") {
            settings.samples = settings.samples.dropLast(1)
            refresh(frame)
        }
        action("清除此類") {
            settings.samples = settings.samples.filter { it.kind != kind }
            refresh(frame)
        }
        action("完成") { finish() }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                fitsSystemWindows = true
                addView(kinds)
                addView(info)
                addView(picture, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(tolerance)
                addView(actions)
            },
        )
        select(Kind.PLAYER)
        refresh(frame)
    }

    override fun onStart() {
        super.onStart()
        Engine.control?.setPanelShown(false)
    }

    override fun onStop() {
        Engine.control?.setPanelShown(true)
        super.onStop()
    }

    private fun refresh(frame: Frame) {
        val samples = settings.samples
        val sight = GameEyes(samples, settings.tolerance)
            .look(frame.pixels, frame.width, frame.height, null, frame.width / 2f, frame.height * 0.78f)
        val x = sight.x
        val y = sight.y
        picture.blobs = if (x == null || y == null) sight.blobs
        else sight.blobs + Blob(Kind.PLAYER, x, y, 14f, 16f, 1)
        picture.invalidate()
        val counts = listOf(Kind.PLAYER, Kind.BULLET, Kind.ENEMY, Kind.ITEM).joinToString("　") { k ->
            "${k.label} ${picture.blobs.count { it.kind == k }}"
        }
        info.text = "框對了就不用改。漏掉的：選類別再點圖上的顏色；誤認的：選「背景」去點。已修正 ${samples.size} 色，色差容許 ${settings.tolerance}\n找到：$counts"
    }

    companion object {
        fun color(kind: Kind) = when (kind) {
            Kind.PLAYER -> Color.CYAN
            Kind.BULLET -> Color.RED
            Kind.ENEMY -> Color.YELLOW
            Kind.ITEM -> Color.GREEN
            Kind.BACKGROUND -> Color.WHITE
        }
    }
}

@SuppressLint("ViewConstructor")
private class PictureView(
    context: Context, private val frame: Frame, private val pick: (Int, Int) -> Unit,
) : View(context) {
    var blobs: List<Blob> = emptyList()
    private val bitmap = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
    private val area = RectF()
    private val line = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    override fun onDraw(canvas: Canvas) {
        val k = minOf(width / frame.width.toFloat(), height / frame.height.toFloat())
        val left = (width - frame.width * k) / 2
        area.set(left, 0f, left + frame.width * k, frame.height * k)
        canvas.drawBitmap(bitmap, null, area, null)
        for (b in blobs) {
            line.color = CalibrateActivity.color(b.kind)
            canvas.drawRect(
                left + (b.x - b.halfW) * k, (b.y - b.halfH) * k,
                left + (b.x + b.halfW) * k, (b.y + b.halfH) * k, line,
            )
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP && area.contains(e.x, e.y)) {
            val x = ((e.x - area.left) / area.width() * frame.width).toInt().coerceIn(0, frame.width - 1)
            val y = ((e.y - area.top) / area.height() * frame.height).toInt().coerceIn(0, frame.height - 1)
            pick(x, y)
        }
        return true
    }
}