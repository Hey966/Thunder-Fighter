package com.thunderfighter.assist

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager
import com.thunderfighter.assist.core.ArenaSim
import com.thunderfighter.assist.core.ColourEyes
import com.thunderfighter.assist.core.Eyes
import com.thunderfighter.assist.core.GameEyes
import com.thunderfighter.assist.core.Kind
import com.thunderfighter.assist.core.Options
import com.thunderfighter.assist.core.Sample

/** One captured picture, scaled down to [Engine.FRAME_WIDTH]. */
class Frame(val pixels: IntArray, val width: Int, val height: Int)

/** State shared by the screens and the two services, which all live in one process. */
object Engine {
    const val FRAME_WIDTH = 240

    /** Receives every frame, on the capture thread. The array is reused afterwards. */
    @Volatile var onFrame: ((IntArray, Int, Int, Mirror) -> Unit)? = null
    @Volatile var onCaptureStopped: (() -> Unit)? = null
    @Volatile var capturing = false
    @Volatile var wantSnapshot = false
    @Volatile var snapshot: Frame? = null
    @Volatile var arenaVisible = false
    @Volatile var control: ControlService? = null

    fun displaySize(context: Context): DisplayMetrics {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        return metrics
    }
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var attack: Boolean
        get() = prefs.getBoolean("attack", true)
        set(v) = prefs.edit().putBoolean("attack", v).apply()
    var collect: Boolean
        get() = prefs.getBoolean("collect", true)
        set(v) = prefs.edit().putBoolean("collect", v).apply()
    var record: Boolean
        get() = prefs.getBoolean("record", true)
        set(v) = prefs.edit().putBoolean("record", v).apply()
    var tolerance: Int
        get() = prefs.getInt("tolerance", 45)
        set(v) = prefs.edit().putInt("tolerance", v).apply()
    var samples: List<Sample>
        get() = prefs.getString("samples", "").orEmpty().split(",").filter { it.isNotEmpty() }.map {
            val (kind, rgb) = it.split(":")
            Sample(Kind.valueOf(kind), rgb.toInt(16))
        }
        set(v) = prefs.edit()
            .putString("samples", v.joinToString(",") { "${it.kind.name}:${Integer.toHexString(it.rgb and 0xFFFFFF)}" })
            .apply()

    fun options() = Options(attack = attack, collect = collect)
    fun eyes(): Eyes = if (Engine.arenaVisible) ColourEyes(ArenaSim.palette) else GameEyes(samples, tolerance)
}