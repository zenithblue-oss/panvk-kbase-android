// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.annotation.StringRes
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Haptic feedback kinds. */
object Feel { const val NONE = -1; const val PRESS = 0; const val RELEASE = 1; const val TICK = 2 }

/** A placed control and its touch state. */
class Live(val c: TouchControl, val box: Box, val unit: Float) {
    val type = ControlTypes[c.type]!!
    var pid = -1
    var latched = false // toggle buttons
    var downAt = 0L
    /** Stick / d-pad vector -1..1 (down positive); trigger travel 0..1 in [y]. */
    var x = 0f; var y = 0f
    /** Stick centre, moves with the finger when floating. */
    var cx = box.cx; var cy = box.cy
    var dir = -1 // stick octant past the haptic deadzone, -1 = centred
    var anim = 0f // 0 = up, 1 = fully pressed (animated)
    var caption = ""
    /** [caption] is one letter for each direction of a stick: up, left, down, right. */
    var letters = false
    var icon: Path? = null
    val pressed get() = pid >= 0 || latched
    /** "app:menu" for the menu button, else null. */
    val app = c.bind.singleOrNull()?.takeIf { it.startsWith("app:") }
}

/** Collects what all live controls press into one pad state; the same target from two controls stays held until both let go. */
class TouchOut {
    private val sticks = FloatArray(4)
    private var lt = 0f; private var rt = 0f; private var btn = 0; private var hat = 0
    private val direct = HashMap<String, Float>()

    /** [v] 0..1; keys, mouse buttons and pad buttons press past half. */
    fun add(target: String, v: Float) {
        if (v <= 0f || target == "none") return
        if (!target.startsWith("in:")) { direct[target] = maxOf(direct[target] ?: 0f, v); return }
        val id = target.substring(3)
        val b = GamepadBridge.BTN_IDS.indexOf(id)
        when {
            id == "LT" -> lt = maxOf(lt, v)
            id == "RT" -> rt = maxOf(rt, v)
            v <= 0.5f -> {}
            b >= 0 -> btn = btn or (1 shl b)
            else -> hat = hat or (GamepadBridge.HAT_IDS.firstOrNull { it.second == id }?.first ?: 0)
        }
    }

    /** A stick or d-pad vector to its one "in:" target or its four per-direction targets. */
    fun vector(bind: List<String>, x: Float, y: Float) {
        val m = hypot(x, y)
        if (m == 0f) return
        when (bind[0].takeIf { bind.size == 1 }) {
            "in:LS", "in:RS" -> {
                val o = if (bind[0] == "in:LS") 0 else 2
                if (m > hypot(sticks[o], sticks[o + 1])) { sticks[o] = x; sticks[o + 1] = y }
            }
            "in:DPAD" -> hat = hat or hat(x, y)
            else -> for (i in 0..3) {
                val v = when (i) { 0 -> -y; 1 -> y; 2 -> -x; else -> x }
                if (v <= 0f) continue
                val t = bind[i]
                when {
                    t in ControllerKeys.MOUSE_AXES -> if (m > 0.1f) add(t, v * sqrt(m)) // m^1.5 response along the vector
                    ControllerKeys.isPad(t) -> add(t, v)
                    v > 0.35f -> add(t, 1f)
                }
            }
        }
    }

    fun state() = PadState(sticks[0], sticks[1], sticks[2], sticks[3], lt, rt, btn, hat, direct)

    companion object {
        /** 8-way HAT_* bits of a vector, 0 near the centre. */
        fun hat(x: Float, y: Float): Int {
            val m = hypot(x, y)
            if (m < 0.24f) return 0
            var h = 0
            if (x / m > 0.38f) h = h or GamepadBridge.HAT_RIGHT else if (x / m < -0.38f) h = h or GamepadBridge.HAT_LEFT
            if (y / m > 0.38f) h = h or GamepadBridge.HAT_DOWN else if (y / m < -0.38f) h = h or GamepadBridge.HAT_UP
            return h
        }
    }
}

/**
 * A kind of control: how it reacts to its finger, what it sends and how it looks. A new kind = one object here and one
 * entry in [ControlTypes].
 */
abstract class ControlType(val id: String, @param:StringRes val title: Int) {
    /** A new control of this kind, screen centre. */
    abstract fun create(): TouchControl
    abstract fun accepts(bind: List<String>): Boolean

    open fun hit(l: Live, x: Float, y: Float): Boolean {
        val b = l.box
        return if (l.c.shape == "round") hypot((x - b.cx) / (b.w / 2), (y - b.cy) / (b.h / 2)) <= 1f
        else x >= b.l && x <= b.r && y >= b.t && y <= b.b
    }

    // Finger down / moved / lifted; each returns the haptic feedback to give ([Feel]).
    open fun down(l: Live, x: Float, y: Float): Int = move(l, x, y)
    open fun move(l: Live, x: Float, y: Float): Int = Feel.NONE
    open fun up(l: Live): Int = Feel.NONE

    /** Adds what a pressed control sends. */
    abstract fun emit(l: Live, out: TouchOut, now: Long)
    abstract fun draw(canvas: Canvas, l: Live, p: ControlPainter)
}

object ControlTypes {
    val all: List<ControlType> = listOf(ButtonControl, StickControl, DpadControl, TriggerControl)
    operator fun get(id: String) = all.firstOrNull { it.id == id }

    /** A single target (not "app:"). */
    fun target(b: String) = b == "none" || (if (b.startsWith("in:")) b.substring(3) in ControllerConfig.IDS
        else if (b.startsWith("pad:")) b.substring(4) in ControllerKeys.PAD
        else b in ControllerKeys.MOUSE_AXES || ControllerKeys.mouse(b) != null || ControllerKeys.key(b) != null)

    fun vectorTargets(b: List<String>) = b.size == 1 && b[0] in listOf("in:LS", "in:RS", "in:DPAD") || b.size == 4 && b.all(::target)

    private val names = mapOf("BACK" to "SELECT", "DPAD_UP" to "↑", "DPAD_DOWN" to "↓", "DPAD_LEFT" to "←", "DPAD_RIGHT" to "→")

    /** [caption] of a stick is the letters of its keys, and not its label or the word for the mouse, which can have four letters too. */
    fun letters(c: TouchControl, caption: String) = c.label.isEmpty() && caption.length == 4 && caption != Lang.s(R.string.mouse_short)

    /** Text on a control: its own label, else what it sends, as mapped by [cfg]. */
    fun caption(c: TouchControl, cfg: ControllerConfig): String {
        if (c.label.isNotEmpty()) return c.label
        return when {
            c.type == "dpad" -> ""
            c.bind == listOf("in:DPAD") -> ""
            c.bind == listOf("in:LS") -> cfg.stickCaption(true)
            c.bind == listOf("in:RS") -> cfg.stickCaption(false)
            c.type == "stick" -> cfg.with(leftStick = StickConfig("keys", c.bind[0], c.bind[1], c.bind[2], c.bind[3])).stickCaption(true)
            else -> c.bind.joinToString("+") { b ->
                if (b.startsWith("in:")) b.substring(3).let { id -> cfg.caption(id).ifEmpty { names[id] ?: id } }
                else if (b.startsWith("app:")) Lang.s(R.string.touch_short_menu)
                else ControllerKeys.short(b)
            }
        }
    }
}

object ButtonControl : ControlType("button", R.string.touch_button) {
    const val TURBO_MS = 60L // half period: about 8 presses a second, each at least 3 frames at 60 fps
    override fun create() = TouchControl(id, 1, 1, 0f, 0f, 60f, 60f, listOf("space"))
    override fun accepts(bind: List<String>) = bind.size <= 4 && bind.all(ControlTypes::target) || bind == listOf("app:menu")
    override fun down(l: Live, x: Float, y: Float): Int { if (l.c.mode == "toggle" && l.app == null) l.latched = !l.latched; return Feel.PRESS }
    override fun up(l: Live) = Feel.RELEASE
    override fun emit(l: Live, out: TouchOut, now: Long) {
        if (l.app != null || l.c.mode == "toggle" && !l.latched) return
        if (l.c.mode == "turbo" && (now - l.downAt) / TURBO_MS % 2 != 0L) return
        for (b in l.c.bind) out.add(b, 1f)
    }

    override fun draw(canvas: Canvas, l: Live, p: ControlPainter) {
        val b = l.box; val a = l.anim
        canvas.save()
        val sc = 1f - 0.06f * a // pressed: shrink a little + fill with the accent colour
        canvas.scale(sc, sc, b.cx, b.cy)
        p.base(canvas, l)
        if (a > 0f) { p.fill(l.c.color, (230 * a).toInt()); p.shape(canvas, l, p.fill) }
        p.caption(canvas, l, l.caption, b.cx, b.cy, b.w * 0.8f)
        canvas.restore()
    }
}

object StickControl : ControlType("stick", R.string.touch_stick) {
    override fun create() = TouchControl(id, 1, 1, 0f, 0f, 130f, 130f, listOf("in:LS"))
    override fun accepts(bind: List<String>) = ControlTypes.vectorTargets(bind)
    /** A floating stick's box is only the area it can start in, so its travel has a limit of its own. */
    private fun radius(l: Live) = minOf(l.box.w, l.box.h).div(2).let { if (l.c.floating) minOf(it, 65f * l.unit) else it }

    override fun down(l: Live, x: Float, y: Float): Int { if (l.c.floating) { l.cx = x; l.cy = y }; return move(l, x, y) }
    override fun move(l: Live, x: Float, y: Float): Int {
        val r = radius(l)
        val dx = (x - l.cx) / r; val dy = (y - l.cy) / r
        val k = maxOf(hypot(dx, dy), 1f)
        l.x = dx / k; l.y = dy / k
        // Haptic only when the stick leaves the centre or changes octant, never per move event.
        val dir = if (hypot(l.x, l.y) < 0.35f) -1 else ((atan2(l.y, l.x) / (Math.PI / 4)).roundToInt() + 8) % 8
        val tick = dir != l.dir && dir >= 0
        l.dir = dir
        return if (tick) Feel.TICK else Feel.NONE
    }
    override fun up(l: Live): Int { l.x = 0f; l.y = 0f; l.dir = -1; l.cx = l.box.cx; l.cy = l.box.cy; return Feel.NONE }
    override fun emit(l: Live, out: TouchOut, now: Long) = out.vector(l.c.bind, l.x, l.y)

    override fun draw(canvas: Canvas, l: Live, p: ControlPainter) {
        val r = radius(l); val a = l.anim
        p.fill(ControlPainter.BASE, 130); canvas.drawCircle(l.cx, l.cy, r, p.fill)
        p.line(l.c.color, (60 + 90 * a).toInt()); canvas.drawCircle(l.cx, l.cy, r, p.line)
        val s = l.caption
        if (l.icon != null || s.isNotEmpty() && !l.letters) p.caption(canvas, l, s, l.cx, l.cy - r * 0.72f, r * 1.1f, 0.4f)
        else for (i in 0..3) { // up, left, down, right: the keys' letters, else small arrows
            val ux = if (i == 1) -1f else if (i == 3) 1f else 0f; val uy = if (i == 0) -1f else if (i == 2) 1f else 0f
            val x = l.cx + ux * r * 0.78f; val y = l.cy + uy * r * 0.78f
            val on = l.x * ux + l.y * uy > 0.35f
            if (s.isEmpty()) p.arrow(canvas, x, y, ux, uy, r * 0.09f, l.c.color, if (on) 330 else 130)
            else p.letter(canvas, s, i, x, y, r * 0.24f, l.c.color, if (on) 330 else 170)
        }
        p.fill(l.c.color, (120 + 110 * a).toInt()); canvas.drawCircle(l.cx + l.x * r * 0.62f, l.cy + l.y * r * 0.62f, r * 0.38f, p.fill)
    }
}

object DpadControl : ControlType("dpad", R.string.pad_dpad) {
    override fun create() = TouchControl(id, 1, 1, 0f, 0f, 140f, 140f, listOf("in:DPAD"), "rect")
    override fun accepts(bind: List<String>) = ControlTypes.vectorTargets(bind)
    override fun move(l: Live, x: Float, y: Float): Int {
        val h = TouchOut.hat((x - l.box.cx) / (l.box.w / 2), (y - l.box.cy) / (l.box.h / 2))
        val was = l.dir // the HAT_* bits; -1 / 0 = none
        if (h == maxOf(was, 0)) return Feel.NONE
        l.dir = h
        val dx = (if (h and GamepadBridge.HAT_RIGHT != 0) 1 else 0) - (if (h and GamepadBridge.HAT_LEFT != 0) 1 else 0)
        val dy = (if (h and GamepadBridge.HAT_DOWN != 0) 1 else 0) - (if (h and GamepadBridge.HAT_UP != 0) 1 else 0)
        val k = if (dx != 0 && dy != 0) 0.7071f else 1f
        l.x = dx * k; l.y = dy * k
        return if (h == 0) Feel.NONE else if (was <= 0) Feel.PRESS else Feel.TICK
    }
    override fun up(l: Live): Int { l.x = 0f; l.y = 0f; l.dir = -1; return Feel.NONE }
    override fun emit(l: Live, out: TouchOut, now: Long) = out.vector(l.c.bind, l.x, l.y)

    override fun draw(canvas: Canvas, l: Live, p: ControlPainter) {
        val b = l.box; val w = b.w / 6; val h = b.h / 6
        val q = p.path; q.rewind() // one cross
        q.moveTo(b.cx - w, b.t); q.lineTo(b.cx + w, b.t); q.lineTo(b.cx + w, b.cy - h); q.lineTo(b.r, b.cy - h); q.lineTo(b.r, b.cy + h); q.lineTo(b.cx + w, b.cy + h)
        q.lineTo(b.cx + w, b.b); q.lineTo(b.cx - w, b.b); q.lineTo(b.cx - w, b.cy + h); q.lineTo(b.l, b.cy + h); q.lineTo(b.l, b.cy - h); q.lineTo(b.cx - w, b.cy - h); q.close()
        p.fill(ControlPainter.BASE, 160); p.line(l.c.color, 60)
        p.rounded(w * 0.55f); canvas.drawPath(q, p.fill); canvas.drawPath(q, p.line); p.rounded(0f)
        for (i in 0..3) {
            val ux = if (i == 1) -1f else if (i == 3) 1f else 0f; val uy = if (i == 0) -1f else if (i == 2) 1f else 0f
            val on = l.x * ux + l.y * uy > 0f
            val x = b.cx + ux * w * 1.95f; val y = b.cy + uy * h * 1.95f
            if (on) {
                p.fill(l.c.color, 230); val g = w * 0.8f
                canvas.drawRoundRect(x - g, y - g, x + g, y + g, g * 0.5f, g * 0.5f, p.fill)
            }
            p.arrow(canvas, x, y, ux, uy, w * 0.34f, if (on) ControlPainter.BASE else l.c.color, if (on) 330 else 230)
        }
    }
}

/** Analog: the further down the finger is, the further it is pulled. */
object TriggerControl : ControlType("trigger", R.string.touch_trigger) {
    override fun create() = TouchControl(id, 1, 1, 0f, 0f, 64f, 120f, listOf("in:RT"), "rect")
    override fun accepts(bind: List<String>) = bind.size <= 4 && bind.all(ControlTypes::target)
    override fun down(l: Live, x: Float, y: Float): Int { move(l, x, y); return Feel.PRESS }
    override fun move(l: Live, x: Float, y: Float): Int { l.y = ((y - l.box.t) / (l.box.h * 0.8f)).coerceIn(0.05f, 1f); return Feel.NONE }
    override fun up(l: Live): Int { l.y = 0f; return Feel.RELEASE }
    override fun emit(l: Live, out: TouchOut, now: Long) { for (b in l.c.bind) out.add(b, l.y) }

    override fun draw(canvas: Canvas, l: Live, p: ControlPainter) {
        val b = l.box
        p.base(canvas, l)
        if (l.y > 0f) {
            canvas.save(); canvas.clipRect(b.l, b.t, b.r, b.t + b.h * l.y)
            p.fill(l.c.color, 200); p.shape(canvas, l, p.fill); canvas.restore()
        }
        p.caption(canvas, l, l.caption, b.cx, b.cy, b.w * 0.84f)
    }
}

/** Paints and shared looks: dark glass, hairline edge, white marks, the control's colour as accent. Nothing is allocated while drawing. */
class ControlPainter(private val dp: Float) {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = maxOf(1f, dp) }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(1.5f * dp, 0f, 0.5f * dp, 0x80000000.toInt()) // readable on bright games
    }
    val path = Path()
    var opacity = 1f // of the control being drawn

    private fun alpha(a: Int) = (opacity * a).toInt().coerceAtMost(255)
    fun fill(color: Int, a: Int) { fill.color = color; fill.alpha = alpha(a) }
    fun line(color: Int, a: Int) { line.color = color; line.alpha = alpha(a) }

    private var corner = 0f; private var effect: CornerPathEffect? = null
    /** Rounds the corners of paths drawn with [fill] and [line] by [r] px until it is 0 again. */
    fun rounded(r: Float) {
        if (r > 0f && r != corner) { corner = r; effect = CornerPathEffect(r) }
        val e = if (r > 0f) effect else null
        fill.pathEffect = e; line.pathEffect = e
    }

    fun shape(canvas: Canvas, l: Live, paint: Paint) {
        val b = l.box
        if (l.c.shape == "round") return canvas.drawOval(b.l, b.t, b.r, b.b, paint)
        val r = minOf(b.w, b.h) / if (l.c.shape == "pill") 2 else 4
        canvas.drawRoundRect(b.l, b.t, b.r, b.b, r, r, paint)
    }

    /** An idle control without its mark. */
    fun base(canvas: Canvas, l: Live) {
        fill(BASE, 160); shape(canvas, l, fill)
        if (l.c.color != Color.WHITE) { fill(l.c.color, 45); shape(canvas, l, fill) }
        line(l.c.color, 60); shape(canvas, l, line)
    }

    /** A triangle pointing to ([ux], [uy]). */
    fun arrow(canvas: Canvas, x: Float, y: Float, ux: Float, uy: Float, a: Float, color: Int, alpha: Int) {
        val k = a * 0.6f
        path.rewind()
        path.moveTo(x + ux * a, y + uy * a); path.lineTo(x - ux * k + uy * a, y - uy * k + ux * a); path.lineTo(x - ux * k - uy * a, y - uy * k - ux * a); path.close()
        fill(color, alpha); canvas.drawPath(path, fill)
    }

    fun letter(canvas: Canvas, s: String, i: Int, x: Float, y: Float, size: Float, color: Int, a: Int) {
        mark.color = color; mark.alpha = alpha(a); mark.textSize = size
        canvas.drawText(s, i, i + 1, x, y + size * 0.35f, mark)
    }

    /** The control's icon, else [s], centred at (x, y), shrunk to fit [maxW]. [k] scales the size. */
    fun caption(canvas: Canvas, l: Live, s: String, x: Float, y: Float, maxW: Float, k: Float = 1f) {
        val size = minOf(l.box.w, l.box.h) * k
        // On the accent fill of a pressed control the mark turns dark, or stays white on a dark accent.
        mark.color = if (l.anim <= 0.5f || l.type == StickControl) l.c.color else if (Color.luminance(l.c.color) > 0.25f) BASE else Color.WHITE
        mark.alpha = alpha(MARK)
        val icon = l.icon
        if (icon != null) {
            val d = size * 0.5f / TouchIcons.VIEWPORT
            canvas.save(); canvas.translate(x, y); canvas.scale(d, d); canvas.translate(-TouchIcons.VIEWPORT / 2, -TouchIcons.VIEWPORT / 2)
            canvas.drawPath(icon, mark); canvas.restore()
            return
        }
        mark.textSize = maxOf(size * if (s.length == 1) 0.4f else 0.3f, 10f * dp)
        val w = mark.measureText(s)
        if (w > maxW) mark.textSize *= maxW / w
        canvas.drawText(s, x, y + mark.textSize * 0.35f, mark)
    }

    companion object {
        const val BASE = 0xFF14161C.toInt()
        const val MARK = 330 // near opaque at the default overlay opacity of 0.7
    }
}

/**
 * Fingers to controls to one [PadState]. No Android UI in here, so it runs in plain JVM tests. The state is always built
 * from all pressed controls and sent only when it changed: nothing can stay held once its control is released.
 */
class TouchEngine(private val host: Host) {
    interface Host {
        fun output(s: PadState)
        /** The "app:menu" button went down or up. */
        fun app(action: String, down: Boolean)
        fun feedback(kind: Int)
    }

    var lives: List<Live> = emptyList()
        set(v) { releaseAll(); field = v }
    /** Only the menu button reacts (and is drawn). */
    var hidden = false
        set(v) { releaseAll(); field = v }
    /** Something drawn changed since the owner last cleared this. */
    var dirty = false
    private var last = PadState.REST

    fun visible(l: Live) = !hidden || l.app != null
    private fun owner(id: Int): Live? { for (l in lives) if (l.pid == id) return l; return null }

    /** Small controls also take a finger that just missed them and hit nothing else. */
    private fun near(x: Float, y: Float): Live? {
        var best: Live? = null; var d = 0f
        for (l in lives) {
            val b = l.box; val s = SLOP * l.unit - hypot(maxOf(abs(x - b.cx) - b.w / 2, 0f), maxOf(abs(y - b.cy) - b.h / 2, 0f))
            if (s > d && l.pid < 0 && visible(l) && minOf(b.w, b.h) <= SMALL * l.unit) { best = l; d = s }
        }
        return best
    }

    /** True if the finger landed on a free control, which then owns it until [up]. The topmost wins, floating sticks last. */
    fun down(id: Int, x: Float, y: Float, now: Long): Boolean {
        fun free(floating: Boolean) = lives.lastOrNull { it.c.floating == floating && it.pid < 0 && visible(it) && it.type.hit(it, x, y) }
        val l = free(false) ?: free(true) ?: near(x, y) ?: return false
        l.pid = id; l.downAt = now
        feel(l, l.type.down(l, x, y))
        l.app?.let { host.app(it, true) }
        dirty = true
        emit(now)
        return true
    }

    /** False if no control owns the finger. */
    fun move(id: Int, x: Float, y: Float, now: Long): Boolean {
        val l = owner(id) ?: return false
        val ox = l.x; val oy = l.y
        feel(l, l.type.move(l, x, y))
        if (ox != l.x || oy != l.y) { dirty = true; emit(now) }
        return true
    }

    fun up(id: Int, now: Long): Boolean {
        val l = owner(id) ?: return false
        feel(l, letGo(l))
        emit(now)
        return true
    }

    /** Lets go of everything, toggles included. */
    fun releaseAll() {
        for (l in lives) { if (l.pid >= 0) letGo(l); if (l.latched) { l.latched = false; dirty = true } }
        emit(0)
    }

    /** A turbo button is held: call [tick] every [ButtonControl.TURBO_MS]. */
    val turbo get() = lives.any { it.pid >= 0 && it.c.mode == "turbo" }
    fun tick(now: Long) = emit(now)

    private fun letGo(l: Live): Int {
        val f = l.type.up(l)
        l.pid = -1; dirty = true
        l.app?.let { host.app(it, false) }
        return f
    }

    private fun feel(l: Live, kind: Int) { if (kind != Feel.NONE && l.c.haptic) host.feedback(kind) }

    private fun emit(now: Long) {
        val out = TouchOut()
        for (l in lives) if (l.pressed) l.type.emit(l, out, now)
        val s = out.state()
        if (s != last) { last = s; host.output(s) }
    }

    private companion object { const val SLOP = 8f; const val SMALL = 48f /* layout units */ }
}
