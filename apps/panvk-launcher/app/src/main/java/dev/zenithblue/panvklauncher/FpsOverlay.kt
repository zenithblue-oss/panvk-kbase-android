// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Color
import android.os.BatteryManager
import android.view.View
import android.widget.TextView
import com.winlator.xserver.FramePacer
import kotlin.math.roundToInt

enum class OverlayCorner(val label: String, val right: Boolean, val bottom: Boolean) {
    TOP_LEFT("Top left", false, false), TOP_RIGHT("Top right", true, false),
    BOTTOM_RIGHT("Bottom right", true, true), BOTTOM_LEFT("Bottom left", false, true);

    val next get() = entries[(ordinal + 1) % entries.size]
}

/** The FPS overlay of the app, for all games; "launcher" prefs. The overlay follows a change at once. */
object FpsOverlayPrefs {
    internal const val ON = "fps_overlay"
    internal const val CORNER = "fps_overlay_corner"
    internal fun p(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun on(c: Context) = p(c).getBoolean(ON, false)
    fun setOn(c: Context, v: Boolean) = p(c).edit().putBoolean(ON, v).apply()
    fun corner(c: Context) = p(c).getString(CORNER, null).let { s -> OverlayCorner.entries.firstOrNull { it.name == s } } ?: OverlayCorner.TOP_LEFT
    fun setCorner(c: Context, v: OverlayCorner) = p(c).edit().putString(CORNER, v.name).apply()
}

/** "58 FPS  34 °C". [fps]: null while no picture comes. [tenths]: battery temperature in 0.1 °C, 0 if unknown. */
internal fun overlayText(fps: Double?, tenths: Int) =
    "${fps?.roundToInt() ?: "–"} FPS" + if (tenths > 0) "  ${(tenths / 10f).roundToInt()} °C" else ""

/** Where a text of [w] x [h] goes in [area]: into the corner, or along the edge to the first place beside [controls]. */
internal fun overlayPlace(corner: OverlayCorner, w: Float, h: Float, area: Box, controls: List<Box>): Pair<Float, Float> {
    val y = if (corner.bottom) area.b - h else area.t
    val start = if (corner.right) area.r - w else area.l
    var x = start
    while (true) {
        val hit = controls.firstOrNull { it.l < x + w && it.r > x && it.t < y + h && it.b > y } ?: return x to y
        x = if (corner.right) hit.l - w else hit.r
        if (x < area.l || x + w > area.r) return start to y // no free place
    }
}

/**
 * One line over the game: the FPS that the menu shows too ([FramePacer]), and the battery temperature. Takes no touches, and
 * the game is not drawn again for it. While it is off, it has no timer and no receiver. [controls]: the touch controls on screen, px.
 */
@SuppressLint("ViewConstructor")
class FpsOverlay(context: Context, private val controls: () -> List<Box>) : TextView(context), SharedPreferences.OnSharedPreferenceChangeListener {
    private val dp = resources.displayMetrics.density
    private var tenths = 0
    private var battery: BroadcastReceiver? = null
    private val tick = object : Runnable {
        override fun run() { update(); postDelayed(this, 1000) }
    }

    init {
        textSize = 12f
        fontFeatureSettings = "tnum"
        setTextColor(Color.WHITE)
        setBackgroundColor(0x80000000.toInt())
        setPadding((5 * dp).toInt(), 0, (5 * dp).toInt(), 0)
        maxLines = 1
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        applyPrefs()
    }

    private fun applyPrefs() {
        visibility = if (FpsOverlayPrefs.on(context) && !GameLoop.active) View.VISIBLE else View.GONE
        place()
    }

    private fun update() {
        val s = overlayText(PerfMath.frames(FramePacer.frameTimes(System.nanoTime() - 1_000_000_000L))?.avgFps, tenths)
        if (s != text.toString()) text = s
        place() // the touch controls may have changed
    }

    private fun place() {
        val screen = parent as? View ?: return
        if (width == 0) return
        val cut = rootWindowInsets?.displayCutout
        // The corners of phone screens are round: more space at the sides.
        val area = Box((cut?.safeInsetLeft ?: 0) + 16 * dp, 4 * dp, screen.width - (cut?.safeInsetRight ?: 0) - 16 * dp, screen.height - 4 * dp)
        val gap = 6 * dp
        val (px, py) = overlayPlace(FpsOverlayPrefs.corner(context), width.toFloat(), height.toFloat(), area, controls().map { Box(it.l - gap, it.t, it.r + gap, it.b) })
        x = px; y = py
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        place()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        FpsOverlayPrefs.p(context).registerOnSharedPreferenceChangeListener(this)
    }

    override fun onDetachedFromWindow() {
        FpsOverlayPrefs.p(context).unregisterOnSharedPreferenceChangeListener(this)
        super.onDetachedFromWindow()
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences, key: String?) {
        if (key == FpsOverlayPrefs.ON || key == FpsOverlayPrefs.CORNER) applyPrefs()
    }

    /** Also when the screen goes off or another app comes to the front. */
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        removeCallbacks(tick)
        battery?.let { context.unregisterReceiver(it) }
        battery = null
        if (!isVisible) return
        battery = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { tenths = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) }
        }.also { r -> context.registerReceiver(r, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { r.onReceive(context, it) } }
        tick.run()
    }
}
