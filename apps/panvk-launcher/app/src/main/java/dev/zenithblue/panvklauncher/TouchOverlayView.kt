// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import com.winlator.widget.TouchpadView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Overlay look + feel for all layouts, "launcher" prefs. */
object OverlayPrefs {
    private fun p(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    /** User size multiplier limits, on top of the layout's own scale. */
    const val SIZE_MIN = 0.6f
    const val SIZE_MAX = 1.5f
    fun opacity(c: Context) = p(c).getFloat("overlay_opacity", 0.7f).coerceIn(0.2f, 1f)
    fun setOpacity(c: Context, v: Float) = p(c).edit().putFloat("overlay_opacity", v.coerceIn(0.2f, 1f)).apply()
    // Clamped on read too, so out-of-range values saved by older builds are fixed.
    fun size(c: Context) = p(c).getFloat("overlay_size", 1f).coerceIn(SIZE_MIN, SIZE_MAX)
    fun setSize(c: Context, v: Float) = p(c).edit().putFloat("overlay_size", v.coerceIn(SIZE_MIN, SIZE_MAX)).apply()
    /** off | light | strong */
    fun haptics(c: Context) = p(c).getString("overlay_haptics", "light") ?: "light"
    /** The stored values with their texts. */
    val hapticLevels get() = listOf("off" to Lang.s(R.string.common_off), "light" to Lang.s(R.string.controls_haptics_light), "strong" to Lang.s(R.string.controls_haptics_strong))
    fun setHaptics(c: Context, v: String) = p(c).edit().putString("overlay_haptics", v).apply()
    /** Vibration the game asks for (XInput rumble). */
    fun gameRumble(c: Context) = p(c).getBoolean("game_rumble", true)
    fun setGameRumble(c: Context, v: Boolean) = p(c).edit().putBoolean("game_rumble", v).apply()
}

/**
 * Draws the touch controls of [ControllerInput.layout] over the game and feeds [GamepadBridge]. Fingers that miss every
 * control go to [touchpad]: Android sends all fingers of a gesture to this view, so looking around with one finger while
 * another holds a stick works only because they are passed on.
 *
 * Preview mode ([preview] set): draws the bundled pad with [preview]'s captions for a virtual screen of [previewW] x
 * [previewH] px scaled into the view, sends nothing, and reports taps as controller config ids via [onPreviewTap].
 *
 * Edit mode ([edit] set): drag a control to move it, drag the handle of the [selected] one to resize it. Sends nothing.
 */
class TouchOverlayView(context: Context) : View(context), TouchEngine.Host {
    private val dp = resources.displayMetrics.density
    private val engine = TouchEngine(this)
    private val painter = ControlPainter(dp)
    private var opacity = 0f
    private var userScale = 1f
    private var hapticLevel = ""
    private var insets = Edges()
    private var layout = ControllerInput.layout
    private var unit = 1f

    /** Gets the fingers that miss the controls. */
    var touchpad: TouchpadView? = null
    /** Menu icon tapped: open the in-game menu. */
    var onMenu: (() -> Unit)? = null

    var preview: ControllerConfig? = null
        set(v) { field = v; rebuild() }
    var previewW = 0
    var previewH = 0
    var onPreviewTap: ((String) -> Unit)? = null
    private val pad by lazy { TouchLayouts.pad(context) } // read once, the preview is rebuilt on every change
    private val previewing get() = preview != null && previewW > 0 && previewH > 0
    private val previewScale get() = if (previewing) minOf(width / previewW.toFloat(), height / previewH.toFloat()) else 1f

    /** Hide everything except the menu icon. */
    var hidden: Boolean
        get() = engine.hidden
        set(v) { engine.hidden = v; invalidate() }
    /** Where the controls are now, px. */
    val shownBoxes get() = if (hidden) emptyList() else engine.lives.map { it.box }

    init { loadPrefs() }

    private fun loadPrefs() { opacity = OverlayPrefs.opacity(context); userScale = OverlayPrefs.size(context); hapticLevel = OverlayPrefs.haptics(context) }

    /** Layout, controller config or overlay settings changed: read them again. */
    fun reload() { loadPrefs(); rebuild() }

    fun releaseAll() { engine.releaseAll(); refresh() }

    private fun rebuild() {
        val w = (if (previewing) previewW else width).toFloat(); val h = (if (previewing) previewH else height).toFloat()
        val e = if (previewing) Edges() else insets
        val edited = edit
        layout = edited ?: if (previewing) pad else ControllerInput.layout
        if (w - e.l - e.r <= 0f || h - e.t - e.b <= 0f) { engine.lives = emptyList(); return }
        if (edited != null) {
            // The fit is found once, so controls do not all resize while one is dragged over another.
            if (editFit == 0f) editFit = TouchPlacement.fit(edited, w, h, dp, e, userScale)
            unit = TouchPlacement.unit(w, h, dp, edited.scale * userScale) * editFit
            engine.lives = edited.controls.map { Live(it, TouchPlacement.box(it, w, h, e, unit), unit) }
        } else {
            val p = TouchPlacement.place(layout, w, h, dp, e, if (previewing) 1f else userScale)
            unit = p.unit
            engine.lives = layout.controls.mapIndexed { i, c -> Live(c, p.boxes[i], unit) }
        }
        captions()
        invalidate()
    }

    private fun captions() {
        val cfg = preview ?: ControllerSlots.config(ControllerSlots.touchSlot())
        for (l in engine.lives) { l.caption = ControlTypes.caption(l.c, cfg); l.letters = ControlTypes.letters(l.c, l.caption); l.icon = TouchIcons.path(l.c.icon) }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { editFit = 0f; rebuild() }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        @Suppress("DEPRECATION")
        val e = insets.displayCutout.let { c ->
            Edges(maxOf(insets.systemWindowInsetLeft, c?.safeInsetLeft ?: 0).toFloat(), maxOf(insets.systemWindowInsetTop, c?.safeInsetTop ?: 0).toFloat(),
                maxOf(insets.systemWindowInsetRight, c?.safeInsetRight ?: 0).toFloat(), maxOf(insets.systemWindowInsetBottom, c?.safeInsetBottom ?: 0).toFloat())
        }
        if (e != this.insets) { this.insets = e; editFit = 0f; rebuild() }
        return insets
    }

    override fun onDetachedFromWindow() { engine.releaseAll(); super.onDetachedFromWindow() }

    // ---- TouchEngine.Host ----
    override fun output(s: PadState) = GamepadBridge.setVirtual(s)

    override fun app(action: String, down: Boolean) {
        // Posted: it releases everything, which must not happen inside the touch that caused it.
        if (action == "app:menu" && down) post { onMenu?.invoke() }
    }

    // press = click, release = light tick, stick/dpad direction change = tick
    private var lastTickAt = 0L
    private val vibrator: Vibrator? by lazy { context.getSystemService(Vibrator::class.java) }

    override fun feedback(kind: Int) {
        if (hapticLevel == "off") return
        if (kind == Feel.TICK) { // no spam while a stick wobbles across a border
            val now = SystemClock.uptimeMillis()
            if (now - lastTickAt < 40) return
            lastTickAt = now
        }
        if (hapticLevel == "strong" && Build.VERSION.SDK_INT >= 29) {
            val v = vibrator ?: return
            if (!v.hasVibrator()) return
            val e = when (kind) {
                Feel.PRESS -> VibrationEffect.EFFECT_HEAVY_CLICK
                Feel.TICK -> VibrationEffect.EFFECT_CLICK
                else -> VibrationEffect.EFFECT_TICK
            }
            try { v.vibrate(VibrationEffect.createPredefined(e)) } catch (_: SecurityException) {}
            return
        }
        performHapticFeedback(when (kind) {
            Feel.PRESS -> HapticFeedbackConstants.VIRTUAL_KEY
            Feel.RELEASE -> HapticFeedbackConstants.VIRTUAL_KEY_RELEASE
            else -> HapticFeedbackConstants.CLOCK_TICK
        })
    }

    // ---- touch ----
    private val turboRun = object : Runnable {
        override fun run() {
            if (!engine.turbo) return
            engine.tick(SystemClock.uptimeMillis())
            postDelayed(this, ButtonControl.TURBO_MS)
        }
    }

    /** Redraws only if a control looks different now. */
    private fun refresh() { if (engine.dirty) { engine.dirty = false; invalidate() } }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (previewing) return previewTouch(e)
        if (edit != null) return editTouch(e)
        val now = e.eventTime; val i = e.actionIndex; val id = e.getPointerId(i)
        var used = true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (engine.down(id, e.getX(i), e.getY(i), now)) {
                    if (engine.turbo) { removeCallbacks(turboRun); postDelayed(turboRun, ButtonControl.TURBO_MS) }
                } else if (e.isFromSource(InputDevice.SOURCE_MOUSE) || touchpad == null) used = false // a mouse goes straight to the view below
                else touchpad?.fingerDown(id, e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> for (n in 0 until e.pointerCount) {
                val pid = e.getPointerId(n)
                if (!engine.move(pid, e.getX(n), e.getY(n), now)) touchpad?.fingerMove(pid, e.getX(n), e.getY(n))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
                if (!engine.up(id, now)) touchpad?.fingerUp(id, e.getX(i), e.getY(i))
            MotionEvent.ACTION_CANCEL -> { engine.releaseAll(); touchpad?.cancelFingers() }
        }
        refresh()
        return used
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun previewTouch(e: MotionEvent): Boolean {
        if (e.actionMasked != MotionEvent.ACTION_UP) return true
        val s = previewScale; val x = e.x / s; val y = e.y / s
        val l = engine.lives.lastOrNull { it.type.hit(it, x, y) } ?: return true
        val b = l.c.bind.singleOrNull()?.takeIf { it.startsWith("in:") }?.substring(3) ?: return true
        val dx = x - l.box.cx; val dy = y - l.box.cy
        val id = if (b != "DPAD") b else "DPAD_" + if (abs(dx) > abs(dy)) (if (dx > 0) "RIGHT" else "LEFT") else (if (dy > 0) "DOWN" else "UP")
        performClick(); onPreviewTap?.invoke(id)
        return true
    }

    // ---- edit mode ----
    private var editFit = 0f
    /** Layout being edited; null = normal use. Set it again after changing it elsewhere (properties, scale). */
    var edit: TouchLayout? = null
        set(v) {
            if (field == null || v == null) editFit = 0f
            field = v
            if (selected >= (v?.controls?.size ?: 0)) selected = -1
            rebuild()
        }
    /** Index of the control with the outline and resize handle, -1 = none. */
    var selected = -1
        set(v) { field = v; invalidate() }
    /** Align moved controls to a grid and sizes to its steps. */
    var snap = true
        set(v) { field = v; invalidate() }
    var onSelect: ((Int) -> Unit)? = null
    /** After a drag, with the changed layout ([edit] already holds it). */
    var onEdited: ((TouchLayout) -> Unit)? = null
    /** true when a drag or resize begins (not on a tap), false when it ends or is cancelled. */
    var onDragging: ((Boolean) -> Unit)? = null

    /** [edit], which was [opened], ready to save. */
    fun edited(opened: TouchLayout): TouchLayout? =
        edit?.let { if (editFit > 0f) TouchPlacement.saved(opened, it, width.toFloat(), height.toFloat(), dp, insets, userScale, editFit) else it }

    private var dragX = 0f; private var dragY = 0f // finger to control centre, px
    private var downX = 0f; private var downY = 0f
    private var sizeX = 0f; private var sizeY = 0f // centre when resizing began: growing at an edge moves the control inward
    private var resizing = false; private var dragging = false
    private val handle = 24 * dp

    private fun editTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; dragging = false
                val s = engine.lives.getOrNull(selected)
                resizing = s != null && hypot(e.x - s.box.r, e.y - s.box.b) <= minOf(handle, hypot(s.box.w, s.box.h) / 4) // leaves room to drag a small one
                if (s != null) { sizeX = s.box.cx; sizeY = s.box.cy }
                if (!resizing) {
                    // The selected one first: it may lie under another.
                    val hit = if (s != null && inside(s, e.x, e.y)) selected else engine.lives.indexOfLast { inside(it, e.x, e.y) }
                    if (hit != selected) { selected = hit; onSelect?.invoke(hit) }
                    engine.lives.getOrNull(hit)?.let { dragX = it.box.cx - e.x; dragY = it.box.cy - e.y }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (selected < 0 || e.getPointerId(0) != 0) return true
                if (!dragging && hypot(e.x - downX, e.y - downY) < ViewConfiguration.get(context).scaledTouchSlop) return true
                if (!dragging) { dragging = true; onDragging?.invoke(true) }
                val l = edit ?: return true
                val old = l.controls[selected]
                val n = if (resizing) resized(old, e.x, e.y) else moved(old, e.x + dragX, e.y + dragY)
                if (n != old) edit = l.copy(controls = l.controls.toMutableList().also { it[selected] = n })
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) { edit?.let { onEdited?.invoke(it) }; onDragging?.invoke(false) } else performClick()
                dragging = false
            }
        }
        return true
    }

    private fun inside(l: Live, x: Float, y: Float) = x >= l.box.l && x <= l.box.r && y >= l.box.t && y <= l.box.b

    private fun moved(c: TouchControl, x: Float, y: Float): TouchControl {
        val g = GRID * unit // counted from the middle of the safe area, so controls at both edges line up
        val mx = (insets.l + width - insets.r) / 2; val my = (insets.t + height - insets.b) / 2
        fun s(v: Float, m: Float) = if (snap) m + ((v - m) / g).roundToInt() * g else v
        return TouchPlacement.anchored(c, s(x, mx), s(y, my), width.toFloat(), height.toFloat(), insets, unit)
    }

    /** Sized so that the corner is under the finger; the centre stays. Sticks and round controls stay square. */
    private fun resized(c: TouchControl, x: Float, y: Float): TouchControl {
        fun s(v: Float) = (if (snap) (v / GRID).roundToInt() * GRID else v).coerceIn(TouchControl.SIZE_MIN, 360f)
        val w = s(2 * (x - sizeX) / unit); val h = s(2 * (y - sizeY) / unit)
        val n = if (c.square) c.copy(w = maxOf(w, h), h = maxOf(w, h)) else c.copy(w = w, h = h)
        return TouchPlacement.anchored(n, sizeX, sizeY, width.toFloat(), height.toFloat(), insets, unit)
    }

    private fun drawEdit(canvas: Canvas) {
        val p = painter
        p.opacity = 1f
        p.line(Color.WHITE, 230)
        engine.lives.getOrNull(selected)?.box?.let { b ->
            canvas.drawRect(b.l, b.t, b.r, b.b, p.line)
            p.fill(Color.WHITE, 255); canvas.drawCircle(b.r, b.b, 8 * dp, p.fill)
        }
    }

    private fun drawGrid(canvas: Canvas) {
        val g = GRID * unit
        val mx = (insets.l + width - insets.r) / 2; val my = (insets.t + height - insets.b) / 2
        painter.opacity = 1f; painter.line(Color.WHITE, 28)
        var x = mx % g; while (x < width) { canvas.drawLine(x, 0f, x, height.toFloat(), painter.line); x += g }
        var y = my % g; while (y < height) { canvas.drawLine(0f, y, width.toFloat(), y, painter.line); y += g }
    }

    private var lastFrame = 0L

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val step = if (lastFrame == 0L) 1f else ((now - lastFrame) / 70f).coerceIn(0f, 1f) // ~70 ms press animation
        lastFrame = now
        val p = painter
        var animating = false
        if (previewing) { canvas.save(); val s = previewScale; canvas.scale(s, s) }
        if (edit != null && snap) drawGrid(canvas)
        for (l in engine.lives) {
            if (!engine.visible(l)) continue
            val target = if (l.pressed) 1f else 0f
            l.anim += (target - l.anim) * step
            if (abs(target - l.anim) > 0.01f) animating = true else l.anim = target
            p.opacity = opacity * layout.opacity * l.c.opacity
            l.type.draw(canvas, l, p)
        }
        if (previewing) canvas.restore()
        if (edit != null) drawEdit(canvas)
        if (animating) postInvalidateOnAnimation() else lastFrame = 0L
    }

    companion object { const val GRID = 10f /* layout units */ }
}
