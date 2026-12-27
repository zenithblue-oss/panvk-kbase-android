// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * One on-screen control, plain data. [x] / [y] = centre offset from the anchor [ax] / [ay] (0 left / top, 1 centre,
 * 2 right / bottom of the safe area), [w] / [h] = size. All in layout units, see [TouchPlacement.unit]: about 1 dp on a
 * phone, a bit more on a tablet, where thumbs reach no further. Edge controls keep their edge at every aspect.
 *
 * [bind]: buttons and triggers list targets pressed together; sticks and d-pads have one of "in:LS" / "in:RS" /
 * "in:DPAD", or four targets (up, down, left, right). A target is "in:<id>" (a pad input of [ControllerConfig.IDS],
 * mapped by the game's controller config), a direct [ControllerKeys] binding ("w", "mouse:left", "mouse:x+", "pad:B"),
 * "none", or, alone on a button, "app:menu".
 */
data class TouchControl(
    val type: String, val ax: Int, val ay: Int, val x: Float, val y: Float, val w: Float, val h: Float,
    val bind: List<String>,
    val shape: String = "round", // round | pill | rect
    val color: Int = -1, val label: String = "", val icon: String = "", val opacity: Float = 1f,
    val mode: String = "hold", // buttons: hold | toggle | turbo
    val floating: Boolean = false, // sticks: the centre is where the finger lands
    val haptic: Boolean = true
) {
    /** Width and height are kept equal by the editor. */
    val square get() = !floating && (shape == "round" || type == "dpad" || type == "stick")

    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type); put("ax", ax); put("ay", ay)
        put("x", x.json()); put("y", y.json()); put("w", w.json()); put("h", h.json())
        put("bind", JSONArray(bind)); put("shape", shape); put("color", "#%06X".format(color and 0xFFFFFF))
        put("label", label); put("icon", icon); put("opacity", opacity.json()); put("mode", mode)
        put("floating", floating); put("haptic", haptic)
    }

    companion object {
        const val SIZE_MIN = 24f
        const val SIZE_MAX = 800f
        val SHAPES = listOf("round", "pill", "rect")
        val MODES = listOf("hold", "toggle", "turbo")

        /** null = unknown type or bindings this type cannot use. */
        fun fromJson(j: JSONObject): TouchControl? {
            val type = ControlTypes[j.optString("type")] ?: return null
            val a = j.optJSONArray("bind") ?: return null
            if (a.length() > 4) return null
            val bind = (0 until a.length()).map { a.optString(it) }
            if (!type.accepts(bind)) return null
            return TouchControl(
                type.id, j.optInt("ax", 1).coerceIn(0, 2), j.optInt("ay", 1).coerceIn(0, 2),
                j.num("x", 0f, -4000f, 4000f), j.num("y", 0f, -4000f, 4000f),
                j.num("w", 60f, SIZE_MIN, SIZE_MAX), j.num("h", 60f, SIZE_MIN, SIZE_MAX), bind,
                j.optString("shape").takeIf { it in SHAPES } ?: "round",
                (j.optString("color").removePrefix("#").toIntOrNull(16) ?: 0xFFFFFF) or (0xFF shl 24),
                j.optString("label").take(16), j.optString("icon").take(32), j.num("opacity", 1f, 0.1f, 1f),
                j.optString("mode").takeIf { it in MODES } ?: "hold",
                j.optBoolean("floating", false), j.optBoolean("haptic", true)
            )
        }
    }
}

/** A named set of controls. [madeW] x [madeH] = safe area it was made on, in layout units, see [TouchPlacement.place]. */
data class TouchLayout(
    val name: String, val controls: List<TouchControl>, val scale: Float = 1f, val opacity: Float = 1f,
    val madeW: Float = 640f, val madeH: Float = 360f
) {
    /** A control sends to the virtual Xbox pad whatever the game's controller config says. */
    val usesPad get() = controls.any { c -> c.bind.any { it.startsWith("pad:") } }

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1); put("name", name); put("scale", scale.json()); put("opacity", opacity.json()); put("madeW", madeW.json()); put("madeH", madeH.json())
        put("controls", JSONArray(controls.map { it.toJson() }))
    }

    companion object {
        const val MAX_CONTROLS = 64
        const val SCALE_MIN = 0.3f // a layout shrunk to 0.5 to fit, made at the biggest size setting (1.5)
        const val SCALE_MAX = 2f

        /** Untrusted input (imported files): drops bad controls, limits every value; throws if it is no layout at all. */
        fun fromJson(j: JSONObject): TouchLayout {
            val a = j.getJSONArray("controls")
            return TouchLayout(
                j.optString("name").trim().take(60).ifEmpty { Lang.s(R.string.touch_unnamed) },
                (0 until a.length()).asSequence().mapNotNull { a.optJSONObject(it)?.let(TouchControl::fromJson) }.take(MAX_CONTROLS).toList(),
                j.num("scale", 1f, SCALE_MIN, SCALE_MAX), j.num("opacity", 1f, 0.1f, 1f),
                j.num("madeW", 640f, 50f, 10000f), j.num("madeH", 360f, 50f, 10000f)
            )
        }

        /** Used only if the bundled layouts cannot be read. */
        val FALLBACK = TouchLayout("Basic", listOf(
            TouchControl("stick", 0, 2, 81f, -73f, 130f, 130f, listOf("in:LS")),
            TouchControl("button", 2, 2, -48f, -86f, 60f, 60f, listOf("in:A")),
            TouchControl("button", 2, 2, -112f, -48f, 60f, 60f, listOf("in:B")),
            TouchControl("button", 1, 0, 0f, 22f, 30f, 30f, listOf("app:menu"), icon = "menu", opacity = 0.6f)
        ))
    }
}

// Through the decimal text, so 0.7f is written as 0.7 and not 0.699999988.
private fun Float.json() = toString().toDouble()
private fun JSONObject.num(k: String, d: Float, lo: Float, hi: Float) =
    optDouble(k, d.toDouble()).toFloat().let { if (it.isFinite()) it.coerceIn(lo, hi) else d }

/** Pixel rectangle. */
data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l
    val h get() = b - t
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
}

/** Safe-area insets, px. */
data class Edges(val l: Float = 0f, val t: Float = 0f, val r: Float = 0f, val b: Float = 0f)

/** Layout units to pixels and back. */
object TouchPlacement {
    class Placed(val unit: Float, val boxes: List<Box>)

    private const val MIN_SCALE = 0.5f

    /** Pixels per layout unit on a [w] x [h] px screen of density [dp]: 1 dp at 360 dp height, growing with its square root above. */
    fun unit(w: Float, h: Float, dp: Float, scale: Float): Float {
        val s = minOf(w, h) / dp / 360f
        return (if (s > 1f) sqrt(s) else s) * dp * scale
    }

    private fun anchor(a: Int, lo: Float, hi: Float) = lo + (hi - lo) * a / 2f

    /** Centre [c] of something [size] long, moved so that it stays between [lo] and [hi]. */
    private fun clamp(c: Float, size: Float, lo: Float, hi: Float) =
        if (size >= hi - lo) (lo + hi) / 2 else c.coerceIn(lo + size / 2, hi - size / 2)

    fun box(c: TouchControl, w: Float, h: Float, e: Edges, unit: Float): Box {
        val bw = minOf(c.w * unit, w - e.l - e.r); val bh = minOf(c.h * unit, h - e.t - e.b)
        val cx = clamp(anchor(c.ax, e.l, w - e.r) + c.x * unit, bw, e.l, w - e.r)
        val cy = clamp(anchor(c.ay, e.t, h - e.b) + c.y * unit, bh, e.t, h - e.b)
        return Box(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2)
    }

    private fun overlap(a: TouchControl, p: Box, b: TouchControl, q: Box): Boolean {
        val slack = 0.5f // px, rounding
        return if (a.shape == "round" && b.shape == "round")
            hypot(p.cx - q.cx, p.cy - q.cy) < (maxOf(p.w, p.h) + maxOf(q.w, q.h)) / 2 - slack
        else p.l < q.r - slack && q.l < p.r - slack && p.t < q.b - slack && q.t < p.b - slack
    }

    /** Index pairs (i * size + j) of overlapping controls. */
    fun overlaps(l: List<TouchControl>, boxes: List<Box>): Set<Int> {
        val out = HashSet<Int>()
        for (i in l.indices) for (j in i + 1 until l.size) if (overlap(l[i], boxes[i], l[j], boxes[j])) out += i * l.size + j
        return out
    }

    /**
     * Places [l] on a [w] x [h] px screen at its own scale times [userScale]. If controls that are apart on the safe area the
     * layout was made on would now overlap (narrower screen, bigger user scale), the whole layout shrinks until they do not.
     */
    fun place(l: TouchLayout, w: Float, h: Float, dp: Float, e: Edges, userScale: Float): Placed {
        fun boxes(w: Float, h: Float, e: Edges, unit: Float) = l.controls.map { box(it, w, h, e, unit) }
        var s = l.scale * userScale
        val u0 = unit(w, h, dp, s)
        val meant = overlaps(l.controls, boxes(l.madeW * u0, l.madeH * u0, Edges(), u0))
        while (true) {
            val u = unit(w, h, dp, s)
            val p = boxes(w, h, e, u)
            if (s <= MIN_SCALE || meant.containsAll(overlaps(l.controls, p))) return Placed(u, p)
            s = maxOf(s - 0.05f, MIN_SCALE)
        }
    }

    /** Part of the wanted scale that [place] can use, 1 = all of it. */
    fun fit(l: TouchLayout, w: Float, h: Float, dp: Float, e: Edges, userScale: Float) = place(l, w, h, dp, e, userScale).unit / unit(w, h, dp, l.scale * userScale)

    /**
     * [l], edited from [opened] and shown on this screen shrunk by [fit], as it is to be saved: at the scale shown, made for
     * this safe area, so a game shows what the editor did. If nothing moved, [opened]'s scale and size stay as they are.
     */
    fun saved(opened: TouchLayout, l: TouchLayout, w: Float, h: Float, dp: Float, e: Edges, userScale: Float, fit: Float): TouchLayout {
        fun geometry(c: TouchControl) = c.copy(bind = emptyList(), color = 0, label = "", icon = "", opacity = 1f, mode = "", haptic = true)
        if (l.scale == opened.scale && l.controls.map(::geometry) == opened.controls.map(::geometry)) return l.copy(madeW = opened.madeW, madeH = opened.madeH)
        val u = unit(w, h, dp, l.scale * userScale) * fit
        return l.copy(scale = (l.scale * fit).coerceIn(TouchLayout.SCALE_MIN, TouchLayout.SCALE_MAX), madeW = (w - e.l - e.r) / u, madeH = (h - e.t - e.b) / u)
    }

    /** [c] with its centre at pixel ([cx], [cy]), kept inside the safe area and anchored to the nearest third of it. */
    fun anchored(c: TouchControl, cx: Float, cy: Float, w: Float, h: Float, e: Edges, unit: Float): TouchControl {
        fun axis(p: Float, size: Float, lo: Float, hi: Float): Pair<Int, Float> {
            val v = clamp(p, size, lo, hi)
            val a = ((v - lo) / (hi - lo) * 3).toInt().coerceIn(0, 2)
            return a to (v - anchor(a, lo, hi)) / unit
        }
        val (ax, x) = axis(cx, c.w * unit, e.l, w - e.r)
        val (ay, y) = axis(cy, c.h * unit, e.t, h - e.b)
        return c.copy(ax = ax, ay = ay, x = x, y = y)
    }
}
