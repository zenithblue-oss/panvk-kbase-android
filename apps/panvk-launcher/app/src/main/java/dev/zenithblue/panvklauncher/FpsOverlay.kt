// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.BatteryManager
import android.os.Process
import android.view.View
import android.widget.TextView
import com.winlator.xserver.FramePacer
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt

/** Height of the graph in dp. */
private const val GRAPH = 22

enum class OverlayCorner(val label: String, val right: Boolean, val bottom: Boolean) {
    TOP_LEFT("Top left", false, false), TOP_RIGHT("Top right", true, false),
    BOTTOM_RIGHT("Bottom right", true, true), BOTTOM_LEFT("Bottom left", false, true);

    val next get() = entries[(ordinal + 1) % entries.size]
}

/** The performance overlay of the app, for all games; "launcher" prefs. The overlay follows a change at once. */
object FpsOverlayPrefs {
    internal const val ON = "fps_overlay"
    internal const val CORNER = "fps_overlay_corner"
    internal fun p(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun on(c: Context) = p(c).getBoolean(ON, false)
    fun setOn(c: Context, v: Boolean) = p(c).edit().putBoolean(ON, v).apply()
    fun corner(c: Context) = p(c).getString(CORNER, null).let { s -> OverlayCorner.entries.firstOrNull { it.name == s } } ?: OverlayCorner.TOP_LEFT
    fun setCorner(c: Context, v: OverlayCorner) = p(c).edit().putString(CORNER, v.name).apply()
}

/**
 * Two values in a line: "58 FPS  34 °C", "CPU 12 %  GPU 88 %", "RAM 1.4 GB". [fps]: null while no picture comes. [tenths]: battery
 * temperature in 0.1 °C, 0 if unknown. [cpu]: percent of all cores, NaN if not known yet. [gpu]: from [gpuLoad]. [ramKb]: 0 if unknown.
 */
internal fun overlayText(fps: Double?, tenths: Int, cpu: Double, gpu: String?, ramKb: Long) = listOfNotNull(
    "${fps?.roundToInt() ?: "–"} FPS",
    if (tenths > 0) "${(tenths / 10f).roundToInt()} °C" else null,
    "CPU " + if (cpu.isNaN()) "–" else "${cpu.roundToInt().coerceAtMost(100)} %",
    gpu?.let { "GPU $it" },
    "RAM " + if (ramKb == 0L) "–" else String.format(Locale.US, "%.1f GB", ramKb / 1048576.0)
).chunked(2).joinToString("\n") { it.joinToString("  ") }

private val LOAD = Regex("load=(\\d+)")

/** [stats]: what the driver wrote [age] ms ago, about twice a second while the game draws. Null: this driver does not tell the load. */
internal fun gpuLoad(stats: String?, age: Long): String? {
    val load = LOAD.find(stats ?: return null)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    return if (age > 3000) "–" else "${load.coerceAtMost(100)} %"
}

/** Seconds in the graph. */
internal const val GRAPH_SECONDS = 60

/** Adds the value of a second and drops the one that is too old. */
internal fun ArrayDeque<Float>.addSecond(fps: Float) { if (size == GRAPH_SECONDS) removeFirst(); addLast(fps) }

/** The FPS at the upper edge of the graph: steps, so that the scale does not change all the time. */
internal fun graphTop(fps: List<Float>) = listOf(30, 60, 120).firstOrNull { (fps.maxOrNull() ?: 0f) <= it * 1.05f } ?: 240

/** Lines for Canvas.drawLines in a graph of [w] x [h]: the newest value is at the right edge. */
internal fun graphLines(fps: List<Float>, top: Int, w: Float, h: Float): FloatArray {
    fun x(i: Int) = w - (fps.size - 1 - i) * w / (GRAPH_SECONDS - 1)
    fun y(i: Int) = h * (1 - (fps[i] / top).coerceAtMost(1f))
    return (1 until fps.size).flatMap { listOf(x(it - 1), y(it - 1), x(it), y(it)) }.toFloatArray()
}

/** Where a panel of [w] x [h] goes in [area]: into the corner, or along the edge to the first place beside [controls]. */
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
 * A small panel over the game: the FPS that the menu shows too ([FramePacer]) with a graph, the battery temperature, the GPU load, and
 * the CPU and RAM of the game with Wine. Takes no touches, and the game is not drawn again for it. While it is off, it has no thread
 * and no receiver. [controls]: the touch controls on screen, px.
 */
@SuppressLint("ViewConstructor")
class FpsOverlay(context: Context, private val controls: () -> List<Box>) : TextView(context), SharedPreferences.OnSharedPreferenceChangeListener {
    private val dp = resources.displayMetrics.density
    private var tenths = 0
    private var battery: BroadcastReceiver? = null
    private var reader: Thread? = null
    private val seconds = ArrayDeque<Float>()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF80D5C3.toInt(); strokeWidth = 1.5f * dp; strokeCap = Paint.Cap.ROUND }
    private val scale = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 9 * dp }

    init {
        textSize = 12f
        fontFeatureSettings = "tnum"
        setTextColor(Color.WHITE)
        setBackgroundColor(0x99000000.toInt())
        setPadding((5 * dp).toInt(), (2 * dp).toInt(), (5 * dp).toInt(), ((GRAPH + 7) * dp).toInt())
        minWidth = paint.measureText("CPU 100 %  GPU 100 %").toInt() + paddingLeft + paddingRight // the width does not change with each value
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        applyPrefs()
    }

    private fun applyPrefs() {
        visibility = if (FpsOverlayPrefs.on(context) && !GameLoop.active) View.VISIBLE else View.GONE
        place()
    }

    /** Once a second, on a thread of its own. */
    private fun read() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        val own = Thread.currentThread()
        val procs = GameProcs()
        val cores = Runtime.getRuntime().availableProcessors()
        try {
            while (true) {
                val load = procs.read()
                val gpu = MangoHudSettings.live?.gpuStats?.takeIf { it.isFile }?.let { f ->
                    gpuLoad(try { f.readText() } catch (_: IOException) { null }, System.currentTimeMillis() - f.lastModified())
                }
                val fps = PerfMath.frames(FramePacer.frameTimes(System.nanoTime() - 1_000_000_000L))?.avgFps
                post { if (reader === own) show(fps, overlayText(fps, tenths, load.cores / cores * 100, gpu, load.rssKb)) }
                Thread.sleep(1000)
            }
        } catch (_: InterruptedException) {}
    }

    private fun show(fps: Double?, s: String) {
        seconds.addSecond(fps?.toFloat() ?: 0f)
        if (s != text.toString()) text = s
        invalidate()
        place() // the touch controls may have changed
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val top = graphTop(seconds)
        val w = width - paddingLeft - paddingRight - scale.measureText("240") - 3 * dp
        canvas.save()
        canvas.translate(paddingLeft.toFloat(), height - (GRAPH + 3) * dp)
        scale.alpha = 0xCC
        canvas.drawText("$top", w + 3 * dp, 4 * dp, scale)
        scale.alpha = 0x4D
        canvas.drawLine(0f, 0f, w, 0f, scale)
        canvas.drawLines(graphLines(seconds, top, w, GRAPH * dp), line)
        canvas.restore()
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
        reader?.interrupt()
        reader = null
        battery?.let { context.unregisterReceiver(it) }
        battery = null
        if (!isVisible) return
        battery = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { tenths = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) }
        }.also { r -> context.registerReceiver(r, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { r.onReceive(context, it) } }
        seconds.clear()
        reader = Thread({ read() }, "overlay").apply { isDaemon = true; start() }
    }
}
