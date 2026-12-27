// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.GridOff
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** The layout being edited with its undo / redo steps. Edits in a row with the same [key] (one slider drag) are one step. */
class EditHistory(
    val now: TouchLayout, private val undo: List<TouchLayout> = emptyList(), private val redo: List<TouchLayout> = emptyList(), private val key: String? = null
) {
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun edit(l: TouchLayout, key: String? = null) = when {
        l == now -> this
        key != null && key == this.key -> EditHistory(l, undo, emptyList(), key)
        else -> EditHistory(l, (undo + now).takeLast(MAX), emptyList(), key)
    }

    /** The slider was let go: the next edit is a new step. */
    fun seal() = EditHistory(now, undo, redo)
    fun undo() = if (canUndo) EditHistory(undo.last(), undo.dropLast(1), redo + now) else this
    fun redo() = if (canRedo) EditHistory(redo.last(), undo + now, redo.dropLast(1)) else this

    companion object { const val MAX = 50 }
}

/** What the Add dialog offers: (group, (name, control)). */
object TouchPresets {
    private val round = ButtonControl.create()
    private val pill = round.copy(w = 56f, h = 40f, shape = "pill")
    private const val RED = 0xFFF87171.toInt()
    private val faces = mapOf("A" to 0xFF4ADE80.toInt(), "B" to RED, "X" to 0xFF60A5FA.toInt(), "Y" to 0xFFFACC15.toInt())

    private fun key(b: String) = (if (ControllerKeys.letter(b) == null) pill else round.copy(w = 50f, h = 50f)).copy(bind = listOf(b))

    val groups: List<Pair<String, List<Pair<String, TouchControl>>>> get() = listOf(
        Lang.s(R.string.touch_group_basic) to ControlTypes.all.map { Lang.s(it.title) to it.create() },
        Lang.s(R.string.touch_group_buttons) to CONTROL_ROWS.map { id ->
            controlName(id) to (if (id in faces) round.copy(color = faces[id]!!) else if (id == "L3" || id == "R3" || id.startsWith("DPAD")) round.copy(w = 48f, h = 48f)
                else if (id.length == 2) pill.copy(w = 70f, h = 50f) else pill).copy(bind = listOf("in:$id"))
        },
        Lang.s(R.string.touch_group_sticks) to listOf(
            Lang.s(R.string.pad_left_stick) to StickControl.create(),
            Lang.s(R.string.pad_right_stick) to StickControl.create().copy(bind = listOf("in:RS")),
            Lang.s(R.string.touch_floating_left) to StickControl.create().copy(w = 220f, h = 180f, floating = true),
            Lang.s(R.string.touch_wasd_stick) to StickControl.create().copy(bind = listOf("w", "s", "a", "d")),
            Lang.s(R.string.touch_mouse_stick) to StickControl.create().copy(bind = listOf("mouse:y-", "mouse:y+", "mouse:x-", "mouse:x+")),
            Lang.s(R.string.touch_pad_dpad) to DpadControl.create(),
            Lang.s(R.string.touch_arrow_keys) to DpadControl.create().copy(bind = listOf("Up", "Down", "Left", "Right")),
            Lang.s(R.string.touch_analog_lt) to TriggerControl.create().copy(bind = listOf("in:LT")),
            Lang.s(R.string.touch_analog_rt) to TriggerControl.create()
        ),
        Lang.s(R.string.type_keyboard) to listOf("space", "Shift_L", "Control_L", "Alt_L", "Tab", "Escape", "Return", "e", "f", "r", "q", "c", "v", "g", "i", "m", "1", "2", "3", "4")
            .map { ControllerKeys.describe(it) to key(it) },
        Lang.s(R.string.type_mouse) to listOf("mouse:left" to "mouse-left", "mouse:right" to "mouse-right", "mouse:middle" to "mouse", "mouse:wheelup" to "wheel-up", "mouse:wheeldown" to "wheel-down")
            .map { (b, icon) -> ControllerKeys.describe(b) to round.copy(bind = listOf(b), icon = icon) },
        "PanPlay" to listOf(TouchTargets.describe(TouchTargets.MENU) to round.copy(w = 30f, h = 30f, bind = listOf(TouchTargets.MENU), icon = "menu", opacity = 0.6f))
    )
}

/** Binding choices of touch controls: those of a controller config, plus "in:" and "app:". */
private object TouchTargets {
    const val MENU = "app:menu"
    val TYPES get() = listOf(
        "in" to Lang.s(R.string.type_controller), "keyboard" to Lang.s(R.string.type_keyboard), "mouse" to Lang.s(R.string.type_mouse),
        "gamepad" to Lang.s(R.string.type_xbox_pad), "none" to Lang.s(R.string.type_none)
    )
    val APP_TYPES get() = TYPES + ("app" to "PanPlay")

    fun type(b: String) = if (b.startsWith("in:")) "in" else if (b.startsWith("app:")) "app" else ControllerKeys.type(b)
    fun defaultFor(type: String) = when (type) { "in" -> "in:A"; "app" -> MENU; "gamepad" -> "pad:A"; else -> ControllerKeys.defaultFor(type) }
    fun options(type: String): List<Pair<String, List<String>>> = when (type) {
        "in" -> listOf("" to CONTROL_ROWS.map { "in:$it" })
        "app" -> listOf("" to listOf(MENU))
        "gamepad" -> ControllerKeys.options(type).drop(1) // not "same input": a touch control has none
        else -> ControllerKeys.options(type)
    }
    fun describe(b: String) = when {
        b == MENU -> Lang.s(R.string.touch_menu)
        b.startsWith("in:") -> controlName(b.substring(3))
        else -> ControllerKeys.describe(b)
    }

    /** "Button: Space", "Stick: WASD keys, Move". */
    fun name(c: TouchControl): String {
        val type = Lang.s(ControlTypes[c.type]!!.title)
        val sends = VECTORS.firstOrNull { it.second == c.bind }?.let { Lang.s(it.first) } ?: Lang.line(c.bind.map(::describe), " + ")
        val name = if (sends.isEmpty()) Lang.s(R.string.touch_sends_nothing, type) else Lang.s(R.string.common_label_value, type, sends)
        return if (c.label.isEmpty()) name else Lang.line(listOf(name, c.label), Lang.s(R.string.common_comma))
    }

    /** What a stick or d-pad can send at once. The value of the dropdown is the place in this list. */
    val VECTORS = listOf(
        R.string.pad_left_stick to listOf("in:LS"), R.string.pad_right_stick to listOf("in:RS"), R.string.pad_dpad to listOf("in:DPAD"),
        R.string.touch_wasd_keys to listOf("w", "s", "a", "d"), R.string.touch_arrow_keys to listOf("Up", "Down", "Left", "Right"),
        R.string.touch_mouse_movement to listOf("mouse:y-", "mouse:y+", "mouse:x-", "mouse:x+")
    )
}

private val SWATCHES = listOf(
    R.string.colour_white to 0xFFFFFF, R.string.colour_grey to 0x94A3B8, R.string.colour_red to 0xF87171, R.string.colour_orange to 0xFB923C, R.string.colour_yellow to 0xFACC15, R.string.colour_lime to 0xA3E635,
    R.string.colour_green to 0x4ADE80, R.string.colour_teal to 0x2DD4BF, R.string.colour_blue to 0x60A5FA, R.string.colour_indigo to 0x818CF8, R.string.colour_purple to 0xC084FC, R.string.colour_pink to 0xF472B6
)

/**
 * Edits one touch layout on the whole screen, with the same view, size and insets as in a game, so it looks here as it
 * will there. A template is saved as a new user layout. Opaque: a translucent activity could not force landscape.
 */
@OptIn(ExperimentalLayoutApi::class)
class TouchLayoutActivity : ComponentActivity() {
    private lateinit var overlay: TouchOverlayView
    private lateinit var initial: TouchLayout
    private val ref by lazy { intent.getStringExtra(REF) ?: TouchLayouts.autoRef(this, null) }
    private val shared by lazy { TouchLayouts.shared(this, ref, intent.getStringExtra(GAME)) }
    private var history by mutableStateOf(EditHistory(TouchLayout.FALLBACK))
    private var selected by mutableStateOf(-1)
    private var snap by mutableStateOf(true)
    private var settings by mutableStateOf(false)
    private var adding by mutableStateOf(false)
    private var leaving by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = Lang.s(R.string.menu_layout_edit)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        initial = TouchLayouts.load(this, ref) ?: TouchLayout.FALLBACK
        val unsaved = savedInstanceState?.getString(REF)?.let { try { TouchLayout.fromJson(JSONObject(it)) } catch (_: Exception) { null } }
        history = EditHistory(initial).let { if (unsaved != null) it.edit(unsaved) else it }
        overlay = TouchOverlayView(this).apply {
            edit = history.now
            onSelect = { this@TouchLayoutActivity.selected = it; if (it >= 0) settings = false } // plain "selected" is the view's
            onEdited = { history = history.edit(it) }
        }
        val root = FrameLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR } // the tools in it follow PanvkTheme
        root.setBackgroundColor(0xFF1B202B.toInt())
        intent.getStringExtra(BACKDROP)?.let { path ->
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 2 })?.let { b ->
                root.addView(ImageView(this).apply { setImageBitmap(b); scaleType = ImageView.ScaleType.FIT_XY; alpha = 0.7f }, FrameLayout.LayoutParams(-1, -1))
            }
            File(path).delete()
        }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        // Touches that miss the toolbar and the panel fall through to the overlay.
        val tools = ComposeView(this).apply {
            setContent { PanvkTheme(mode = UiPrefs.theme(this@TouchLayoutActivity), dynamic = UiPrefs.dynamic(this@TouchLayoutActivity)) { Editor() } }
        }
        root.addView(tools, FrameLayout.LayoutParams(-1, -1))
        // A control can be dragged to where the panel or the toolbar is. Invisible keeps their state and takes no touches.
        overlay.onDragging = { tools.visibility = if (it) View.INVISIBLE else View.VISIBLE }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this) { close() }
        // Opened from the menu of a running game: does not stay over its exit page. Asks first when there is something to save.
        if (intent.getBooleanExtra(ASSIGN, false)) lifecycleScope.launch { SessionFlow.awaitEnd(); close() }
        hideSystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(REF, history.now.toJson().toString())
    }

    private fun close() { if (history.now != initial) leaving = true else finish() }

    private fun save() {
        val l = overlay.edited(initial) ?: return
        try {
            val user = ref.startsWith("lib:")
            val saved = TouchLayouts.save(this, ref, if (!user && l.name == initial.name) l.copy(name = TouchLayouts.copyName(this, l.name)) else l)
            if (intent.getBooleanExtra(ASSIGN, false) && saved != ref) TouchLayouts.assign(this, intent.getStringExtra(GAME), saved)
            finish()
        } catch (e: IOException) {
            Toast.makeText(this, Lang.s(R.string.touch_not_saved, e.message), Toast.LENGTH_LONG).show()
        }
    }

    private fun setControls(l: List<TouchControl>, key: String? = null) { history = history.edit(history.now.copy(controls = l), key) }

    private fun add(c: TouchControl) {
        if (history.now.controls.size >= TouchLayout.MAX_CONTROLS) return
        setControls(history.now.controls + c)
        selected = history.now.controls.lastIndex; settings = false
    }

    /** Undo / redo / reset may leave [selected] on another control. */
    private fun step(h: EditHistory) { if (h.now.controls.size != history.now.controls.size) selected = -1; history = h }

    @Composable
    private fun Editor() {
        val l = history.now
        val c = l.controls.getOrNull(selected)
        val i = if (c == null) -1 else selected; val grid = snap
        SideEffect {
            if (overlay.edit != l) overlay.edit = l
            if (overlay.selected != i) overlay.selected = i
            if (overlay.snap != grid) overlay.snap = grid
        }
        // On the other side than the control. The row begins at the right in a right-to-left language.
        val panelFirst = c != null && (c.ax == 2 || c.ax == 1 && c.x > 0f) != Lang.rtl
        Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(8.dp)) {
            if (panelFirst) Panel { ControlPanel(selected, c) }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val density = LocalDensity.current
                var drag by remember { mutableStateOf(Offset(0f, with(density) { 56.dp.toPx() })) } // under the top row, over the empty middle
                var bar by remember { mutableStateOf(IntSize.Zero) }
                val mx = maxOf(0f, (constraints.maxWidth - bar.width) / 2f); val my = maxOf(0f, (constraints.maxHeight - bar.height).toFloat())
                Surface(
                    shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
                    contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 6.dp,
                    modifier = Modifier.align(Alignment.TopCenter)
                        .absoluteOffset { IntOffset(drag.x.coerceIn(-mx, mx).roundToInt(), drag.y.coerceIn(0f, my).roundToInt()) }
                        .onSizeChanged { bar = it }
                ) {
                    Column {
                        FlowRow(Modifier.padding(4.dp)) {
                            Icon(Icons.Rounded.DragIndicator, Lang.s(R.string.touch_drag_toolbar), Modifier.size(48.dp).pointerInput(mx, my) {
                                detectDragGestures { _, d -> drag = Offset((drag.x + d.x).coerceIn(-mx, mx), (drag.y + d.y).coerceIn(0f, my)) }
                            }.padding(12.dp))
                            Tool(Icons.Rounded.Close, Lang.s(R.string.config_close)) { close() }
                            Tool(Icons.AutoMirrored.Rounded.Undo, Lang.s(R.string.touch_undo), history.canUndo) { step(history.undo()) }
                            Tool(Icons.AutoMirrored.Rounded.Redo, Lang.s(R.string.touch_redo), history.canRedo) { step(history.redo()) }
                            Tool(Icons.Rounded.Add, Lang.s(R.string.touch_add), l.controls.size < TouchLayout.MAX_CONTROLS) { adding = true }
                            Tool(Icons.Rounded.ContentCopy, Lang.s(R.string.touch_duplicate), c != null && l.controls.size < TouchLayout.MAX_CONTROLS) {
                                fun d(a: Int) = if (a == 2) -20f else 20f // away from the edge
                                c?.let { add(it.copy(x = it.x + d(it.ax), y = it.y + d(it.ay))) }
                            }
                            Tool(Icons.Rounded.DeleteOutline, Lang.s(R.string.touch_delete), c != null) { setControls(l.controls.filterIndexed { n, _ -> n != i }); selected = -1 }
                            Tool(if (snap) Icons.Rounded.GridOn else Icons.Rounded.GridOff, Lang.s(if (snap) R.string.touch_grid_on else R.string.touch_grid_off)) { snap = !snap }
                            Tool(Icons.Rounded.Tune, Lang.s(R.string.touch_settings)) { settings = !settings; selected = -1 }
                            Tool(Icons.Rounded.RestartAlt, Lang.s(R.string.touch_undo_all), l != initial) { step(history.edit(initial)) }
                            Tool(Icons.Rounded.Save, Lang.s(R.string.touch_save)) { save() }
                        }
                        if (shared) Hint(Lang.s(R.string.touch_shared))
                        if (l.controls.none { "app:menu" in it.bind }) Hint(Lang.s(R.string.touch_no_menu))
                    }
                }
            }
            if (c != null && !panelFirst) Panel { ControlPanel(selected, c) }
            if (c == null && settings) Panel { LayoutPanel(l) }
        }
        if (adding) AddDialog()
        if (leaving) AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(Lang.s(R.string.touch_save_title)) },
            text = { Text(Lang.s(R.string.touch_unsaved, l.name)) },
            confirmButton = { TextButton(onClick = { leaving = false; save() }) { Text(Lang.s(R.string.common_save)) } },
            dismissButton = {
                TextButton(onClick = { leaving = false }) { Text(Lang.s(R.string.touch_keep_editing)) }
                TextButton(onClick = { finish() }) { Text(Lang.s(R.string.touch_discard)) }
            }
        )
    }

    @Composable
    private fun Hint(text: String) =
        Text(text, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    @Composable
    private fun Tool(icon: ImageVector, desc: String, enabled: Boolean = true, onClick: () -> Unit) =
        IconButton(onClick, Modifier.size(48.dp), enabled) { Icon(icon, contentDescription = desc) }

    @Composable
    private fun Panel(content: @Composable ColumnScope.() -> Unit) = Surface(
        shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
        contentColor = MaterialTheme.colorScheme.onSurface, shadowElevation = 6.dp,
        modifier = Modifier.width(300.dp).fillMaxHeight()
    ) { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }

    @Composable
    private fun PanelTitle(text: String, onClose: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onClose) { Icon(Icons.Rounded.Close, contentDescription = Lang.s(R.string.touch_close_panel)) }
    }

    /** Opens a dialog to type a value; [clean] returns null while the text is not valid. A dialog, so the keyboard does not resize the layout behind it. */
    @Composable
    private fun TextRow(label: String, value: String, clean: (String) -> String?, shown: String = Lang.s(R.string.common_label_value, label, value), onChange: (String) -> Unit) {
        var open by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(shown, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (open) {
            var text by remember { mutableStateOf(value) }
            val v = clean(text)
            AlertDialog(
                onDismissRequest = { open = false },
                text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true, isError = v == null) },
                confirmButton = { TextButton(enabled = v != null, onClick = { open = false; onChange(v!!) }) { Text(Lang.s(R.string.common_ok)) } },
                dismissButton = { TextButton(onClick = { open = false }) { Text(Lang.s(R.string.common_cancel)) } }
            )
        }
    }

    @Composable
    private fun Chips(options: List<Pair<String, String>>, value: String, onChange: (String) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, t) -> FilterChip(v == value, { onChange(v) }, { Text(t) }, Modifier.heightIn(min = 48.dp)) }
    }

    @Composable
    private fun SizeSlider(label: String, value: Float, onChange: (Float) -> Unit) =
        StepperSlider(label, value, TouchControl.SIZE_MIN..360f, 2f, "${value.roundToInt()}", false, ::seal, onChange)

    @Composable
    private fun OpacitySlider(value: Float, onChange: (Float) -> Unit) =
        StepperSlider(Lang.s(R.string.controls_opacity), value, 0.1f..1f, 0.05f, Lang.s(R.string.unit_percent, (value * 100).roundToInt()), false, ::seal, onChange)

    private fun seal() { history = history.seal() }

    @Composable
    private fun LayoutPanel(l: TouchLayout) {
        PanelTitle(Lang.s(R.string.touch_settings)) { settings = false }
        TextRow(Lang.s(R.string.games_name), l.name, { it.trim().take(60).ifEmpty { null } }) { history = history.edit(l.copy(name = it)) }
        StepperSlider(Lang.s(R.string.touch_scale), l.scale, TouchLayout.SCALE_MIN..TouchLayout.SCALE_MAX, 0.05f, Lang.s(R.string.unit_percent, (l.scale * 100).roundToInt()), false, ::seal) {
            history = history.edit(l.copy(scale = it), "scale")
        }
        OpacitySlider(l.opacity) { history = history.edit(l.copy(opacity = it), "opacity") }
        Text(Lang.s(R.string.touch_settings_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // The canvas is one view, so this list is how a screen reader (or a hidden control) gets selected.
        Text(Lang.s(R.string.touch_controls), style = MaterialTheme.typography.labelLarge)
        l.controls.forEachIndexed { n, c ->
            TextButton(onClick = { selected = n; settings = false }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(TouchTargets.name(c), Modifier.fillMaxWidth(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    @Composable
    private fun ControlPanel(i: Int, c: TouchControl) = key(i) {
        fun set(n: TouchControl, key: String? = null) = setControls(history.now.controls.toMutableList().also { it[i] = n }, key?.let { "$i $it" })
        val vector = c.type == "stick" || c.type == "dpad"
        val app = c.bind.singleOrNull()?.startsWith("app:") == true
        PanelTitle(Lang.s(ControlTypes[c.type]!!.title)) { selected = -1 }

        Text(Lang.s(R.string.touch_sends), style = MaterialTheme.typography.labelLarge)
        if (vector) VectorBinding(c) { set(c.copy(bind = it)) }
        else {
            c.bind.forEachIndexed { n, b ->
                TargetPicker(
                    b, false, Lang.s(R.string.touch_input, n + 1), if (c.type == "button" && c.bind.size == 1) TouchTargets.APP_TYPES else TouchTargets.TYPES, TouchTargets.type(b),
                    TouchTargets::defaultFor, TouchTargets::options, TouchTargets::describe, stacked = true
                ) { v -> set(c.copy(bind = c.bind.toMutableList().also { it[n] = v })) }
                if (c.bind.size > 1) TextButton(onClick = { set(c.copy(bind = c.bind.filterIndexed { k, _ -> k != n })) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(Lang.s(R.string.touch_remove_input, TouchTargets.describe(b)))
                }
            }
            if (!app && c.bind.size < 4) TextButton(onClick = { set(c.copy(bind = c.bind + "space")) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(Lang.s(if (c.bind.isEmpty()) R.string.touch_add_input else R.string.touch_add_another))
            }
        }
        if (c.type == "button" && !app) {
            Text(Lang.s(R.string.touch_when_tapped), style = MaterialTheme.typography.labelLarge)
            Chips(listOf("hold" to Lang.s(R.string.touch_hold), "toggle" to Lang.s(R.string.touch_toggle), "turbo" to Lang.s(R.string.touch_turbo)), c.mode) { set(c.copy(mode = it)) }
        }
        if (c.type == "stick") Toggle(Lang.s(R.string.touch_floating), c.floating, false) { set(c.copy(floating = it).let { n -> if (n.square) n.copy(w = minOf(n.w, n.h), h = minOf(n.w, n.h)) else n }) }

        if (c.type != "dpad") {
            val label = Lang.s(R.string.touch_label)
            TextRow(label, c.label, { it.trim().take(16) }, if (c.label.isEmpty()) Lang.s(R.string.touch_label_automatic) else Lang.s(R.string.common_label_value, label, c.label)) { set(c.copy(label = it)) }
            IconRow(c.icon) { set(c.copy(icon = it)) }
        }
        Text(Lang.s(R.string.touch_colour), style = MaterialTheme.typography.labelLarge)
        FlowRow {
            SWATCHES.forEach { (name, rgb) ->
                val on = c.color and 0xFFFFFF == rgb
                Box(
                    Modifier.size(48.dp).selectable(on, role = Role.RadioButton) { set(c.copy(color = rgb or (0xFF shl 24))) }.semantics { contentDescription = Lang.s(name) },
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(32.dp).background(Color(rgb or (0xFF shl 24)), CircleShape)
                        .border(if (on) 4.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape))
                }
            }
        }
        val hex = "#%06X".format(c.color and 0xFFFFFF)
        TextRow(Lang.s(R.string.touch_colour_code), hex, { t -> t.trim().removePrefix("#").takeIf { it.matches(Regex("[0-9A-Fa-f]{6}")) } }) { set(c.copy(color = it.toInt(16) or (0xFF shl 24))) }

        if (!vector) {
            Text(Lang.s(R.string.touch_shape), style = MaterialTheme.typography.labelLarge)
            Chips(listOf("round" to Lang.s(R.string.touch_round), "pill" to Lang.s(R.string.touch_pill), "rect" to Lang.s(R.string.touch_square)), c.shape) {
                set(c.copy(shape = it).let { n -> if (n.square) n.copy(w = maxOf(n.w, n.h), h = maxOf(n.w, n.h)) else n })
            }
        }
        if (c.square) SizeSlider(Lang.s(R.string.touch_size), c.w) { set(c.copy(w = it, h = it), "size") }
        else {
            SizeSlider(Lang.s(R.string.ui_resolution_width), c.w) { set(c.copy(w = it), "w") }
            SizeSlider(Lang.s(R.string.ui_resolution_height), c.h) { set(c.copy(h = it), "h") }
        }
        OpacitySlider(c.opacity) { set(c.copy(opacity = it), "opacity") }
        Toggle(Lang.s(R.string.touch_haptic), c.haptic, false) { set(c.copy(haptic = it)) }
    }

    @Composable
    private fun VectorBinding(c: TouchControl, onChange: (List<String>) -> Unit) {
        val known = TouchTargets.VECTORS.indexOfFirst { it.second == c.bind } // -1: four separate inputs
        DropdownField(Lang.s(R.string.touch_sends), TouchTargets.VECTORS.mapIndexed { n, (title, _) -> "$n" to Lang.s(title) } + ("-1" to Lang.s(R.string.touch_four_inputs)), "$known", { v ->
            if (v != "$known") onChange(TouchTargets.VECTORS.getOrNull(v.toInt())?.second ?: List(4) { "none" })
        })
        if (known < 0) listOf(R.string.touch_up, R.string.touch_down, R.string.touch_left, R.string.touch_right).forEachIndexed { n, id ->
            val dir = Lang.s(id)
            Text(dir, style = MaterialTheme.typography.labelLarge)
            TargetPicker(c.bind[n], false, dir, TouchTargets.TYPES, TouchTargets.type(c.bind[n]), TouchTargets::defaultFor, TouchTargets::options, TouchTargets::describe, stacked = true) { v ->
                onChange(c.bind.toMutableList().also { it[n] = v })
            }
        }
    }

    @Composable
    private fun IconRow(value: String, onChange: (String) -> Unit) {
        var open by remember { mutableStateOf(false) }
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            TouchIcons.vector(value)?.let { Icon(it, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
            Text(if (value.isEmpty()) Lang.s(R.string.touch_icon_none) else Lang.s(R.string.touch_icon_named, TouchIcons.title(value)))
        }
        if (open) AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(Lang.s(R.string.touch_icon)) },
            text = {
                FlowRow(Modifier.verticalScroll(rememberScrollState())) {
                    (listOf("") + TouchIcons.names).forEach { n ->
                        val on = n == value
                        Box(
                            Modifier.size(56.dp).selectable(on, role = Role.RadioButton) { onChange(n); open = false }
                                .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) { Icon(TouchIcons.vector(n) ?: Icons.Rounded.Block, contentDescription = if (n.isEmpty()) Lang.s(R.string.touch_no_icon) else TouchIcons.title(n)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }

    @Composable
    private fun AddDialog() = AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text(Lang.s(R.string.touch_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TouchPresets.groups.forEach { (group, items) ->
                    SectionTitle(group)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.forEach { (name, c) -> AssistChip({ adding = false; add(c) }, { Text(name) }, Modifier.heightIn(min = 48.dp)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { adding = false }) { Text(Lang.s(R.string.common_cancel)) } }
    )

    companion object {
        private const val REF = "layout"; private const val ASSIGN = "assign"; private const val GAME = "game"; private const val BACKDROP = "backdrop"

        /**
         * [assign]: if saving makes a new layout, use it for [shortcutId], or for all games if that is null.
         * [backdrop]: a PNG in the cache dir to show behind the controls; deleted once read.
         */
        fun intent(ctx: Context, ref: String, assign: Boolean = false, shortcutId: String? = null, backdrop: String? = null): Intent =
            Intent(ctx, TouchLayoutActivity::class.java).putExtra(REF, ref).putExtra(ASSIGN, assign).putExtra(GAME, shortcutId).putExtra(BACKDROP, backdrop)
    }
}
