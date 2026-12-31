package com.thunderfighter.assist

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.provider.Settings as SystemSettings

class MainActivity : Activity() {
    private lateinit var state: TextView
    private lateinit var capture: Button
    private var returnToGame = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = Settings(this)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun text(value: String, size: Float) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.WHITE)
            setPadding(0, pad / 2, 0, pad / 2)
            column.addView(this)
        }
        fun button(label: String, run: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { run() }
            column.addView(this)
        }
        text("雷霆輔助器", 24f)
        state = text("", 14f)
        button("1. 開啟懸浮控制器（無障礙設定）") {
            val control = Engine.control
            if (control == null) startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS))
            else control.showPanel()
            refresh()
        }
        capture = button("") {
            if (Engine.capturing) {
                stopService(Intent(this, CaptureService::class.java))
                capture.postDelayed({ refresh() }, 300)
            } else askCapture()
        }
        button("3. 離線練習場") { startActivity(Intent(this, ArenaActivity::class.java)) }
        @Suppress("UseSwitchCompatOrMaterialCode")
        fun switch(label: String, on: Boolean, change: (Boolean) -> Unit) = column.addView(
            Switch(this).apply {
                text = label
                setTextColor(Color.WHITE)
                setPadding(0, pad / 2, 0, pad / 2)
                isChecked = on
                setOnCheckedChangeListener { _, v -> change(v) }
            },
        )
        switch("自動瞄準敵機", settings.attack) { settings.attack = it }
        switch("自動撿道具", settings.collect) { settings.collect = it }
        switch("執行時同時錄影（存到相簿 ThunderAssist）", settings.record) { settings.record = it }
        text(
            "遊戲的子彈、敵機、道具和戰機已內建辨識，不必先校正。第一次使用請先進入戰鬥，按懸浮窗的「辨識檢查」確認有框對；換了戰機或關卡而認不準時，也在那裡修正。\n\n" +
                "執行中按懸浮窗的「停止」就會停手；手指碰螢幕則會暫停約 1 秒。\n\n" +
                "注意：官方禁止第三方輔助軟體，曾公告封停帳號 60 天。請勿用於排行榜、活動或對戰。",
            13f,
        )
        setContentView(
            ScrollView(this).apply {
                fitsSystemWindows = true
                addView(column)
            },
        )
        if (savedInstanceState == null) captureIfAsked(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureIfAsked(intent)
    }

    /** The panel asks for this when the screen is no longer being read. */
    private fun captureIfAsked(from: Intent) {
        if (!from.getBooleanExtra("capture", false)) return
        from.removeExtra("capture")
        if (Engine.capturing) return
        returnToGame = true
        askCapture()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val control = Engine.control
        state.text = "懸浮控制器：" + (if (control == null) "未開啟" else if (control.panelVisible) "已開啟" else "已關閉") +
            "\n讀取畫面：" + (if (Engine.capturing) "進行中" else "未開始") +
            "\n自訂修正顏色：${Settings(this).samples.size} 個"
        capture.text = if (Engine.capturing) "2. 停止讀取畫面" else "2. 開始讀取畫面"
    }

    private fun askCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34)
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        else manager.createScreenCaptureIntent()
        @Suppress("DEPRECATION")
        startActivityForResult(intent, 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val back = returnToGame
        returnToGame = false
        if (requestCode != 1 || resultCode != RESULT_OK || data == null) return
        startForegroundService(Intent(this, CaptureService::class.java).putExtra("data", data))
        capture.postDelayed({ refresh() }, 500)
        if (back) moveTaskToBack(true)
    }
}