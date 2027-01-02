package com.thunderfighter.assist

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.thunderfighter.assist.core.Box
import com.thunderfighter.assist.core.Brain

/** Shows the floating controller and drags the fighter while it is switched on. */
class ControlService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var windows: WindowManager
    private var panel: LinearLayout? = null
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var toggle: TextView
    private lateinit var status: TextView
    private lateinit var extras: List<View>
    private var driver: FingerDriver? = null
    private var foreground: String? = null
    private var startedIn: String? = null
    private var recorder: Recorder? = null
    @Volatile private var away = false

    /** Seconds from receiving a picture to acting on it. */
    @Volatile private var think = 0.02f
    private val calm = Runnable { if (driver == null) status.text = "待命" }
    @Volatile private var panelBox: Box? = null

    val panelVisible get() = panel != null

    override fun onServiceConnected() {
        windows = getSystemService(WindowManager::class.java)
        Engine.control = this
        Engine.onCaptureStopped = { main.post { stop("畫面擷取已停止") } }
        showPanel()
    }

    override fun onDestroy() {
        stop(null)
        hidePanel()
        Engine.control = null
        super.onDestroy()
    }

    override fun onInterrupt() = stop(null)

    /** Volume down is an emergency stop, but only while dragging. */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || driver == null) return false
        main.post { stop("已用音量鍵停止") }
        return true
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        stop("畫面方向改變，已停止")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val name = event.packageName?.toString() ?: return
        if (name == packageName || name == "com.android.systemui") return
        foreground = name
        if (driver == null) return
        if (startedIn == null) startedIn = name
        // Game tools and hints also open windows over the game, so only the home screen counts at once.
        if (name == home()) stop("已離開遊戲，自動停止") else away = name != startedIn
    }

    private fun home() = packageManager.resolveActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0,
    )?.activityInfo?.packageName

    @SuppressLint("ClickableViewAccessibility")
    fun showPanel() {
        if (panel != null) return
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        fun button(text: String, action: () -> Unit) = TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(13), dp(14), dp(13))
            setOnClickListener { action() }
            // A plain click is dropped when the finger slides a little, which happens a lot in a fight.
            setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_DOWN) v.alpha = 0.5f
                if (e.action == MotionEvent.ACTION_UP || e.action == MotionEvent.ACTION_CANCEL) v.alpha = 1f
                if (e.action == MotionEvent.ACTION_UP) v.performClick()
                true
            }
        }
        val handle = button("⠿ 雷霆輔助器") {}
        toggle = button("▶ 開始") { if (driver == null) start() else stop(null) }
        status = button("待命") {}.apply {
            textSize = 11f
            maxWidth = dp(150)
        }
        val shoot = button("辨識檢查") { snapshot() }
        val close = button("關閉") {
            stop(null)
            hidePanel()
        }
        extras = listOf(handle, shoot, close)
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xE0182040.toInt())
                cornerRadius = 12 * density
            }
            for (v in listOf(handle, toggle, shoot, status, close)) addView(v)
        }
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(28)
            y = dp(90)
        }
        var fromX = 0f
        var fromY = 0f
        handle.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) {
                fromX = e.rawX - params.x
                fromY = e.rawY - params.y
            } else if (e.action == MotionEvent.ACTION_MOVE) {
                val size = Engine.displaySize(this)
                params.x = (e.rawX - fromX).toInt().coerceIn(0, size.widthPixels - view.width)
                // The simulated finger works in the lower part, so the panel stays above it.
                params.y = (e.rawY - fromY).toInt().coerceIn(0, size.heightPixels * 3 / 10)
                windows.updateViewLayout(view, params)
            }
            true
        }
        view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            // Near the edge, the system would take touches for its back gesture.
            v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
            val at = IntArray(2)
            v.getLocationOnScreen(at)
            val k = Engine.FRAME_WIDTH.toFloat() / Engine.displaySize(this).widthPixels
            panelBox = Box(
                (at[0] * k).toInt() - 1, (at[1] * k).toInt() - 1,
                ((at[0] + v.width) * k).toInt() + 2, ((at[1] + v.height) * k).toInt() + 2,
            )
        }
        windows.addView(view, params)
        panel = view
    }

    private fun hidePanel() {
        panel?.let { windows.removeView(it) }
        panel = null
        panelBox = null
    }

    /** Moves the panel out of the way without closing it. */
    fun setPanelShown(shown: Boolean) {
        panel?.visibility = if (shown) View.VISIBLE else View.INVISIBLE
    }

    /** Also shown on the panel, since Android may hide messages of apps without notifications. */
    private fun say(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        if (panel == null) return
        status.text = text
        main.removeCallbacks(calm)
        main.postDelayed(calm, 6000)
    }

    private fun askCapture() {
        say("需要讀取畫面，請按同意")
        startActivity(
            Intent(this, MainActivity::class.java).putExtra("capture", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun snapshot() {
        if (!Engine.capturing) return askCapture()
        Engine.snapshot = null
        panel?.visibility = View.INVISIBLE
        // Wait until the panel has left the picture.
        main.postDelayed({ Engine.wantSnapshot = true }, 150)
        main.postDelayed({
            if (Engine.snapshot == null) {
                setPanelShown(true)
                say("沒有取得畫面，請在畫面有變化時再試")
            } else startActivity(
                Intent(this, CalibrateActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }, 500)
    }

    private fun slowHint(): String {
        val saving = getSystemService(PowerManager::class.java).isPowerSaveMode
        return if (saving) "手機太慢\n請關省電" else "手機太慢\n請先降溫"
    }

    private fun start() {
        if (!Engine.capturing) return askCapture()
        val settings = Settings(this)
        val options = settings.options()
        val size = Engine.displaySize(this)
        val frameHeight = Engine.FRAME_WIDTH * size.heightPixels / size.widthPixels
        val finger = FingerDriver(
            this, size.widthPixels.toFloat() / Engine.FRAME_WIDTH, Engine.FRAME_WIDTH, frameHeight, options.maxSpeed,
        )
        val brain = Brain(settings.eyes(), options)
        driver = finger
        startedIn = foreground
        away = false
        main.removeCallbacks(calm)
        status.text = "啟動中"
        val video = if (settings.record) Recorder(this, size.widthPixels, size.heightPixels) else null
        recorder = video
        val zero = SystemClock.elapsedRealtime()
        toggle.text = "■ 停止"
        extras.forEach { it.visibility = View.GONE }

        var lastSeen = SystemClock.elapsedRealtime()
        var lastStatus = 0L
        var frames = 0
        var work = 0L
        var talking = false
        val hints = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) getSystemService(PerformanceHintManager::class.java) else null
        think = 0.02f
        // Milliseconds from one picture to the next.
        var pace = 33f
        var before = 0L
        var slow = false
        Engine.onFrame = { pixels, w, h, mirror ->
            val now = SystemClock.elapsedRealtime()
            val began = System.nanoTime()
            val fromX = finger.travelX
            val fromY = finger.travelY
            val d = brain.onFrame(pixels, w, h, now / 1000.0, fromX, fromY, panelBox, think)
            val cost = System.nanoTime() - began
            work += cost
            Boost.worked(cost, hints)
            if (before != 0L) pace += ((now - before).coerceAtMost(500L) - pace) * 0.05f
            before = now
            frames++
            if (d.playerSeen) lastSeen = now
            val lost = now - lastSeen > 1000
            // A dialogue can darken everything, so once begun it need not show the fighter. Menus never did.
            talking = d.talk && (!lost || talking)
            val talk = talking
            main.post {
                if (driver === finger) {
                    if (lost && away) return@post stop("已離開遊戲，自動停止")
                    finger.mayTouch = d.playerSeen
                    // Without a fighter this is probably a menu, so keep the finger off the screen.
                    if (talk) finger.skip() else if (lost) finger.release() else {
                        finger.aim(fromX + d.dx, fromY + d.dy, d.playerX, d.playerY)
                        think += ((SystemClock.elapsedRealtime() - now) / 1000f - think).coerceIn(-0.2f, 0.2f) * 0.1f
                        if (d.stuck) finger.regrab()
                    }
                    if (finger.stuck) stop("系統沒有執行拖曳，請到無障礙設定把「雷霆輔助器」關閉再開啟")
                }
            }
            // After the decision, so that recording never delays a move.
            video?.add(
                mirror, pace > SLOW_MS,
                "%.2fs %s 機%.0f,%.0f 移%.0f,%.0f 算%.0f 隔%.0f 應%.0f".format(
                    (now - zero) / 1000f, if (talk) "話" else if (d.playerSeen) "見" else if (lost) "丟" else "漏", d.playerX, d.playerY, d.dx, d.dy,
                    cost / 1e6, pace, think * 1000,
                ),
                "彈%d 線%d 敵%d 道%d 手%.0f,%.0f 斷%d 延%.2f 週%.0f".format(
                    d.bullets, d.lines, d.enemies, d.items, finger.travelX, finger.travelY, finger.interruptions,
                    brain.delaySeconds, finger.cycle,
                ),
            )
            if (now - lastStatus > 1000) {
                val rate = frames * 1000 / (now - lastStatus).coerceAtLeast(1)
                val average = work / 1e6 / frames
                // Shots cannot be dodged with so few pictures; better that the player knows.
                slow = pace > SLOW_MS && now - zero > 5000
                if (lastStatus != 0L) Log.i(
                    "Assist", "fps=$rate ms=%.1f b=${d.bullets} e=${d.enemies} i=${d.items} lost=$lost delay=%.2f cycle=%.0f think=%.3f".format(average, brain.delaySeconds, finger.cycle, think),
                )
                lastStatus = now
                frames = 0
                work = 0
                main.post {
                    if (driver === finger) status.text =
                        if (talk) "跳過對話" else if (lost) "找不到戰機" else if (slow) slowHint() else "彈${d.bullets} 敵${d.enemies} 道${d.items}"
                }
            }
        }
    }

    fun stop(reason: String?) {
        val finger = driver ?: return
        driver = null
        Engine.onFrame = null
        finger.release()
        toggle.text = "▶ 開始"
        status.text = "待命"
        extras.forEach { it.visibility = View.VISIBLE }
        if (reason != null) say(reason)
        recorder?.finish { saved ->
            val result = if (saved) "錄影已存到相簿 ThunderAssist" else "錄影沒有存成功"
            if (driver == null) say(if (reason == null) result else "$reason。$result")
        }
        recorder = null
    }

    private companion object {
        /** With longer pauses between pictures than this, shots get too close before they are seen. */
        const val SLOW_MS = 70f
    }
}
