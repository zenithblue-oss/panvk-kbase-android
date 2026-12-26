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
import android.util.TypedValue
import android.view.View
import androidx.annotation.StringRes
import com.winlator.renderer.FrameGen
import com.winlator.xserver.FramePacer
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Width of the graph in dp. */
private const val GRAPH = 40

/** [side]: 0 left, 0.5 middle, 1 right. */
enum class OverlaySpot(@param:StringRes private val text: Int, val side: Float, val bottom: Boolean) {
    TOP_LEFT(R.string.overlay_top_left, 0f, false), TOP(R.string.overlay_top, 0.5f, false), TOP_RIGHT(R.string.overlay_top_right, 1f, false),
    BOTTOM_RIGHT(R.string.overlay_bottom_right, 1f, true), BOTTOM(R.string.overlay_bottom, 0.5f, true), BOTTOM_LEFT(R.string.overlay_bottom_left, 0f, true);

    val label get() = Lang.s(text)
}

/** The performance overlay of the app, for all games; "launcher" prefs. The overlay follows a change at once. */
object FpsOverlayPrefs {
    internal const val ON = "fps_overlay"
    internal const val SPOT = "fps_overlay_spot"
    internal fun p(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun on(c: Context) = p(c).getBoolean(ON, false)
    fun setOn(c: Context, v: Boolean) = p(c).edit().putBoolean(ON, v).apply()
    fun spot(c: Context) = p(c).getString(SPOT, null).let { s -> OverlaySpot.entries.firstOrNull { it.name == s } } ?: OverlaySpot.BOTTOM
    fun setSpot(c: Context, v: OverlaySpot) = p(c).edit().putString(SPOT, v.name).apply()
}

/** The parts of the row in their order. [widest]: the place for the value, so that the row does not jump. */
internal enum class OverlayPart(@param:StringRes private val text: Int?, private val wide: () -> String) {
    FPS(R.string.overlay_fps, { "888" }), FG(R.string.overlay_fg, { "888" }), CPU(R.string.overlay_cpu, { percent(888) }), GPU(R.string.overlay_gpu, { percent(888) }),
    RAM(R.string.overlay_ram, { gb(8.8) }), SWAP(R.string.overlay_swap, { gb(8.8) }), BATTERY(R.string.overlay_battery, { celsius(88) }), GRAPH(null, { "" });

    val label get() = text?.let { Lang.s(it) }.orEmpty()
    val widest get() = wide()
}

private fun percent(n: Int) = Lang.s(R.string.unit_percent, n)
private fun celsius(n: Int) = Lang.s(R.string.unit_celsius, n)
private fun gb(n: Double) = Lang.s(R.string.unit_gb, Lang.number(if (n < 9.95) "%.1f" else "%.0f", n))
private fun gb(kb: Long) = gb(kb / 1048576.0)

/**
 * [fps]: null while no picture comes. [tenths]: battery temperature in 0.1 °C, 0 if unknown. [cpu]: percent of all cores, NaN if not
 * known yet. [gpu]: from [gpuLoad], null: not in the row. [ramKb]: 0 if unknown. [fg]: pictures on the screen with frame generation, NaN: none
 * comes, null: it is off. [swap]: from [swapKb], null: not in the row.
 */
internal fun overlayValues(fps: Double?, tenths: Int, cpu: Double, gpu: String?, ramKb: Long, fg: Double? = null,
    swap: Pair<Long, Long>? = null): Map<OverlayPart, String> = listOfNotNull(
    OverlayPart.FPS to (fps?.roundToInt()?.toString() ?: "–"),
    fg?.let { OverlayPart.FG to if (it.isNaN()) "–" else "${it.roundToInt()}" },
    OverlayPart.CPU to if (cpu.isNaN()) "–" else percent(cpu.roundToInt().coerceAtMost(100)),
    gpu?.let { OverlayPart.GPU to it },
    OverlayPart.RAM to if (ramKb == 0L) "–" else gb(ramKb),
    swap?.let { OverlayPart.SWAP to gb(it.first) },
    if (tenths > 0) OverlayPart.BATTERY to celsius((tenths / 10f).roundToInt()) else null,
    OverlayPart.GRAPH to ""
).toMap()

/** The pictures of the last second with frame generation, real and generated. NaN: none, null: it is off. */
internal fun shownFps(now: Long = System.nanoTime()): Double? =
    if (FrameGen.on()) PerfMath.frames(FrameGen.shown.times(now - 1_000_000_000L))?.avgFps ?: Double.NaN else null

/** What of [parts] fits into [max], each with [gap] after it: the graph goes first, then the temperature, then the swap. */
internal fun fitting(parts: Set<OverlayPart>, max: Float, gap: Float, width: (OverlayPart) -> Float): Set<OverlayPart> {
    var row = parts
    for (p in listOf(OverlayPart.GRAPH, OverlayPart.BATTERY, OverlayPart.SWAP)) if (row.sumOf { (width(it) + gap).toDouble() } - gap > max) row = row - p
    return row
}

private val LOAD = Regex("load=(\\d+)")

/** [stats]: what the driver wrote [age] ms ago, about twice a second while the game draws. Null: this driver does not tell the load. */
internal fun gpuLoad(stats: String?, age: Long): String? {
    val load = LOAD.find(stats ?: return null)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    return if (age > 3000) "–" else percent(load.coerceAtMost(100))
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

/** The widest free place for a row of height [h] at the edge of [spot]. */
internal fun edgeRoom(spot: OverlaySpot, h: Float, area: Box, controls: List<Box>): Float {
    val y = if (spot.bottom) area.b - h else area.t
    var from = area.l
    var room = 0f
    for (c in controls.filter { it.t < y + h && it.b > y }.sortedBy { it.l }) {
        room = maxOf(room, c.l - from)
        from = maxOf(from, c.r)
    }
    return maxOf(room, area.r - from)
}

/**
 * Where a row of [w] x [h] goes in [area]: to its spot, or along the edge to the nearest place beside [controls], or past them
 * towards the middle.
 */
internal fun overlayPlace(spot: OverlaySpot, w: Float, h: Float, area: Box, controls: List<Box>): Pair<Float, Float> {
    val start = area.l + (area.r - area.l - w) * spot.side
    val edge = if (spot.bottom) area.b - h else area.t
    var y = edge
    while (y >= area.t && y + h <= area.b) {
        val near = controls.filter { it.t < y + h && it.b > y }
        (listOf(start) + near.flatMap { listOf(it.r, it.l - w) })
            .filter { x -> x >= area.l && x + w <= area.r + 0.5f && near.none { it.l + 0.5f < x + w && it.r - 0.5f > x } } // half a pixel: rounding
            .minByOrNull { abs(it - start) }?.let { return it to y }
        if (near.isEmpty()) break // wider than the area
        y = if (spot.bottom) near.maxOf { it.t } - h else near.minOf { it.b }
    }
    return start to edge // no free place
}

/**
 * One low row over the game: the FPS that the menu shows too ([FramePacer]), the CPU of the game with Wine, the GPU load, the RAM of the
 * game with Wine, the swap of the phone, the battery temperature and a graph of the FPS. Takes no touches, and the game is not drawn again for it. While it is
 * off, it has no thread and no receiver. [controls]: the touch controls on screen, px.
 */
@SuppressLint("ViewConstructor")
class FpsOverlay(context: Context, private val controls: () -> List<Box>) : View(context), SharedPreferences.OnSharedPreferenceChangeListener {
    private val dp = resources.displayMetrics.density
    private var tenths = 0
    private var battery: BroadcastReceiver? = null
    private var reader: Thread? = null
    private var values = overlayValues(null, 0, Double.NaN, null, 0)
    private var shown = emptySet<OverlayPart>()
    private val seconds = ArrayDeque<Float>()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(11f)
        fontFeatureSettings = "tnum"
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF80D5C3.toInt(); strokeWidth = 1.5f * dp; strokeCap = Paint.Cap.ROUND }
    private val side = 5 * dp
    private val gap = 6 * dp

    init {
        setBackgroundColor(0x99000000.toInt())
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        applyPrefs()
    }

    private fun widthOf(p: OverlayPart) = if (p == OverlayPart.GRAPH) GRAPH * dp else ink.measureText(p.label) + 3 * dp + ink.measureText(p.widest)

    private fun sp(size: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics)
    private fun rowWidth(row: Set<OverlayPart>) = 2 * side + row.sumOf { (widthOf(it) + gap).toDouble() }.toFloat() - gap
    private var room = 0f // of the last place()

    // The corners of phone screens are round: more space at the sides.
    private fun area(w: Int, h: Int): Box {
        val cut = rootWindowInsets?.displayCutout
        return Box((cut?.safeInsetLeft ?: 0) + 16 * dp, 4 * dp, w - (cut?.safeInsetRight ?: 0) - 16 * dp, h - 4 * dp)
    }
    private fun boxes() = (6 * dp).let { m -> controls().map { Box(it.l - m, it.t, it.r + m, it.b) } }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val area = area(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
        ink.textSize = sp(11f)
        val h = ceil(ink.fontSpacing + 6 * dp)
        val free = edgeRoom(FpsOverlayPrefs.spot(context), h, area, boxes())
        // Between the touch controls at the edge if that is possible, or else over the game with everything.
        val slim = values.keys - OverlayPart.GRAPH
        shown = listOf(11f to values.keys, 11f to slim, 10f to slim, 9f to slim).firstOrNull { (size, row) -> ink.textSize = sp(size); ceil(rowWidth(row)) <= free }?.second
            ?: run { ink.textSize = sp(11f); fitting(values.keys, area.r - area.l - 2 * side, gap, ::widthOf) }
        setMeasuredDimension(ceil(rowWidth(shown)).toInt(), h.toInt())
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
                val fg = shownFps()
                val swap = swapKb(meminfo())
                post { if (reader === own) show(fps, overlayValues(fps, tenths, load.cores / cores * 100, gpu, load.rssKb, fg, swap)) }
                Thread.sleep(1000)
            }
        } catch (_: InterruptedException) {}
    }

    private fun show(fps: Double?, new: Map<OverlayPart, String>) {
        seconds.addSecond(fps?.toFloat() ?: 0f)
        if (new.keys != values.keys) requestLayout()
        values = new
        invalidate()
        place() // the touch controls may have changed
    }

    override fun onDraw(canvas: Canvas) {
        val base = (height - ink.ascent() - ink.descent()) / 2
        var x = side
        for (p in shown) {
            val end = x + widthOf(p)
            if (p == OverlayPart.GRAPH) {
                val h = height - 8 * dp
                canvas.save()
                canvas.translate(x, 4 * dp)
                ink.color = 0x4DFFFFFF
                canvas.drawLine(0f, h, GRAPH * dp, h, ink)
                canvas.drawLines(graphLines(seconds, graphTop(seconds), GRAPH * dp, h), line)
                canvas.restore()
            } else {
                val value = values[p].orEmpty()
                ink.color = 0xCCFFFFFF.toInt()
                canvas.drawText(p.label, x, base, ink)
                ink.color = Color.WHITE
                canvas.drawText(value, x + ink.measureText(p.label) + 3 * dp, base, ink)
            }
            x = end + gap
        }
    }

    private fun place() {
        val screen = parent as? View ?: return
        if (width == 0) return
        val area = area(screen.width, screen.height)
        val spot = FpsOverlayPrefs.spot(context)
        val now = edgeRoom(spot, height.toFloat(), area, boxes())
        if (now != room) { room = now; post { requestLayout() } } // other touch controls
        val (px, py) = overlayPlace(spot, width.toFloat(), height.toFloat(), area, boxes())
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
        if (key == FpsOverlayPrefs.ON || key == FpsOverlayPrefs.SPOT) applyPrefs()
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
