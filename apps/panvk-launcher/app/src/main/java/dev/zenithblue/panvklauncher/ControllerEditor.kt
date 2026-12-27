// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/** Overlay controls in editor order. */
internal val CONTROL_ROWS = listOf(
    "A", "B", "X", "Y", "LB", "RB", "LT", "RT", "BACK", "START", "GUIDE", "L3", "R3", "DPAD_UP", "DPAD_DOWN", "DPAD_LEFT", "DPAD_RIGHT"
)

/** The name of one of [CONTROL_ROWS] in the editors. */
internal fun controlName(id: String) = when (id) {
    "GUIDE" -> Lang.s(R.string.pad_guide_home)
    "L3" -> Lang.s(R.string.pad_l3)
    "R3" -> Lang.s(R.string.pad_r3)
    else -> ControllerKeys.padName(id)
}

/**
 * Full-screen controller config editor (also shown over a running game): live overlay preview (tap a control to
 * remap it), then one list in controller order, every button and both sticks, each with Type / Key dropdowns.
 * [readOnly] = template: everything is shown, [onClone] makes an editable copy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControllerEditorScreen(
    initial: ControllerConfig,
    readOnly: Boolean,
    subtitle: String,
    onDismiss: () -> Unit,
    onSave: (ControllerConfig) -> Unit,
    onClone: (() -> Unit)? = null
) {
    var name by remember { mutableStateOf(initial.name) }
    var output by remember { mutableStateOf(initial.output) }
    val bind = remember { mutableStateMapOf<String, String>().apply { putAll(initial.bindings) } }
    // Legacy stick modes are shown (and saved) as the equivalent four half-axis bindings.
    var left by remember { mutableStateOf(initial.leftStick.asDirs()) }
    var right by remember { mutableStateOf(initial.rightStick.asDirs()) }
    var picking by remember { mutableStateOf<String?>(null) }
    var openStick by remember { mutableStateOf<String?>(null) }
    val current = initial.with(bind.toMap(), left, right, output, name.trim().ifEmpty { Lang.s(R.string.config_unnamed) })

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.surface,
                topBar = {
                    TopAppBar(
                        title = {
                            Column {
                                Text(Lang.s(if (readOnly) R.string.config_title_template else R.string.config_title), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    autoSize = TextAutoSize.StepBased(14.sp, MaterialTheme.typography.titleLarge.fontSize))
                                Text(Lang.line(listOf(current.name, subtitle), " · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = Lang.s(R.string.config_close)) } },
                        actions = {
                            if (readOnly) {
                                if (onClone != null) FilledTonalButton(onClick = onClone, modifier = Modifier.padding(end = 8.dp)) {
                                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.config_clone_to_edit))
                                }
                            } else {
                                Button(onClick = { onSave(current) }, modifier = Modifier.padding(end = 8.dp)) { Text(Lang.s(R.string.common_save)) }
                            }
                        }
                    )
                }
            ) { inner ->
                // One centred column in every orientation, no side panels.
                Box(Modifier.padding(inner).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            OverlayPreview(current) { id ->
                                if (readOnly) return@OverlayPreview
                                if (id == "LS" || id == "RS") openStick = id else picking = id
                            }
                        }
                        Text(
                            Lang.s(if (readOnly) R.string.config_read_only else R.string.config_hint),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            name, { name = it }, label = { Text(Lang.s(R.string.games_name)) }, singleLine = true, readOnly = readOnly,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            Lang.s(R.string.config_about),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !readOnly) { output = if (output == "both") "keyboard" else "both" },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text(Lang.s(R.string.config_also_pad), Modifier.weight(1f))
                            Switch(checked = output == "both", onCheckedChange = null, enabled = !readOnly)
                        }
                        SectionTitle(Lang.s(R.string.settings_tab_controller))
                        Text(
                            Lang.s(R.string.config_triggers_about),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        CONTROL_ROWS.forEach { id ->
                            ButtonRow(id, controlName(id), bind[id] ?: "none", readOnly) { bind[id] = it }
                        }
                        StickRow(Lang.s(R.string.pad_left_stick), "LS", left, openStick == "LS", readOnly, { openStick = if (openStick == "LS") null else "LS" }) { left = it }
                        StickRow(Lang.s(R.string.pad_right_stick), "RS", right, openStick == "RS", readOnly, { openStick = if (openStick == "RS") null else "RS" }) { right = it }
                    }
                }
            }
        }
        picking?.let { id ->
            AlertDialog(
                onDismissRequest = { picking = null },
                title = { Text(controlName(id)) },
                text = { TargetPicker(bind[id] ?: "none", id, false, id) { bind[id] = it } },
                confirmButton = { TextButton(onClick = { picking = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_done)) } }
            )
        }
    }
}

/** The real overlay view in preview mode, laid out for this device's landscape screen and scaled to fit. */
@Composable
private fun OverlayPreview(cfg: ControllerConfig, onTap: (String) -> Unit) {
    val dm = LocalContext.current.resources.displayMetrics
    val w = maxOf(dm.widthPixels, dm.heightPixels); val h = minOf(dm.widthPixels, dm.heightPixels)
    Surface(
        color = androidx.compose.ui.graphics.Color(0xFF2B3140), shape = RoundedCornerShape(16.dp),
        // Capped width: in landscape a full-width preview would fill the whole screen height.
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().aspectRatio(w / h.toFloat()).semantics { contentDescription = Lang.s(R.string.config_preview_spoken) }
    ) {
        AndroidView(
            factory = { c -> TouchOverlayView(c).apply { previewW = w; previewH = h; preview = cfg; onPreviewTap = onTap } },
            update = { v -> v.preview = cfg; v.onPreviewTap = onTap },
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun Badge(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(10.dp), modifier = Modifier.size(44.dp)) {
        Box(contentAlignment = Alignment.Center) { Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, maxLines = 1) }
    }
}

@Composable
private fun ButtonRow(id: String, title: String, binding: String, readOnly: Boolean, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Badge(
            when (id) {
                "BACK" -> "SEL"; "START" -> "STA"; "GUIDE" -> "HOM"
                else -> id.removePrefix("DPAD_").let { if (it.length > 3) it.take(1) else it }.let { if (id.startsWith("DPAD_")) "D·$it" else it }
            }
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            TargetPicker(binding, id, readOnly, title, onChange)
        }
    }
}

/** Type (None / Keyboard / Mouse / Gamepad) and Key dropdowns for one binding; [same] = pad input "Same" means. */
@Composable
private fun TargetPicker(binding: String, same: String, readOnly: Boolean, desc: String, onChange: (String) -> Unit) =
    TargetPicker(binding, readOnly, desc, ControllerKeys.TYPES, ControllerKeys.type(binding), ControllerKeys::defaultFor, ControllerKeys::options,
        { ControllerKeys.describe(it, same) }, onChange = onChange)

/** The same with other binding [types] (id, name); [type] = the one [binding] has. [stacked]: always one below the other, else only where it is narrow. */
@Composable
internal fun TargetPicker(
    binding: String, readOnly: Boolean, desc: String, types: List<Pair<String, String>>, type: String,
    defaultFor: (String) -> String, options: (String) -> List<Pair<String, List<String>>>, describe: (String) -> String, stacked: Boolean = false, onChange: (String) -> Unit
) {
    val typeName = types.first { it.first == type }.second
    val typeField: @Composable (Modifier) -> Unit = { m ->
        Dropdown(Lang.s(R.string.config_type), typeName, readOnly, Lang.s(R.string.config_type_spoken, desc), m) { close ->
            types.forEach { (t, l) ->
                MenuItem(l, t == type) { close(); if (t != type) onChange(defaultFor(t)) }
            }
        }
    }
    val keyField: @Composable (Modifier) -> Unit = { m ->
        Dropdown(Lang.s(if (type == "keyboard") R.string.config_key else if (type == "mouse") R.string.config_action else R.string.config_input), describe(binding),
            readOnly, Lang.s(R.string.config_input_spoken, desc, typeName), m) { close ->
            options(type).forEach { (g, ks) ->
                if (g.isNotEmpty()) Text(g, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
                ks.forEach { k -> MenuItem(describe(k), k == binding) { close(); onChange(k) } }
            }
        }
    }
    BoxWithConstraints {
        if (stacked || maxWidth < 440.dp) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { // side by side, the type has room for 14 characters from there on
            typeField(Modifier.fillMaxWidth())
            if (type != "none") keyField(Modifier.fillMaxWidth())
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            typeField(Modifier.weight(0.42f))
            if (type == "none") Spacer(Modifier.weight(0.58f)) else keyField(Modifier.weight(0.58f))
        }
    }
}

@Composable
private fun MenuItem(text: String, selected: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = onClick,
    trailingIcon = if (selected) { { Icon(Icons.Rounded.Check, contentDescription = Lang.s(R.string.config_selected), tint = MaterialTheme.colorScheme.primary) } } else null,
    modifier = Modifier.heightIn(min = 48.dp)
)

/** Read-only text field that opens a menu; Enter / D-pad centre / A opens it too (physical controller focus). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dropdown(label: String, value: String, readOnly: Boolean, desc: String, modifier: Modifier, items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { if (!readOnly) open = it }, modifier = modifier) {
        OutlinedTextField(
            value, {}, readOnly = true, enabled = !readOnly, singleLine = true, label = { Text(label, maxLines = 1) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = !readOnly).fillMaxWidth()
                .onPreviewKeyEvent {
                    val ok = it.key == Key.DirectionCenter || it.key == Key.Enter || it.key == Key.NumPadEnter || it.key == Key.ButtonA
                    if (ok && !readOnly && it.type == KeyEventType.KeyUp) open = true
                    ok && !readOnly
                }
                .semantics { contentDescription = Lang.s(R.string.common_label_value, desc, value) }
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) { items { open = false } }
    }
}

/** "W / S / A / D", "Mouse look", "Gamepad (same stick)", "Off". */
private fun stickSummary(s: StickConfig): String {
    val d = s.asDirs().dirs
    return when {
        d.all { it == "none" } -> Lang.s(R.string.common_off)
        d.all { it == "gamepad" } -> Lang.s(R.string.config_same_stick)
        d.all { it.startsWith("mouse:") } -> Lang.s(R.string.config_mouse_look)
        else -> Lang.line(d.map { ControllerKeys.short(it).ifEmpty { if (it == "gamepad") "PAD" else "—" } }, " / ")
    }
}

/** A stick in the controller list; expands inline to presets, its four half-axes, tuning. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StickRow(title: String, prefix: String, s: StickConfig, expanded: Boolean, readOnly: Boolean, onToggle: () -> Unit, onChange: (StickConfig) -> Unit) {
    fun tune(sens: Float = s.sensitivity, dz: Float = s.deadzone, invY: Boolean = s.invertY, invX: Boolean = s.invertX) =
        StickConfig(s.mode, s.up, s.down, s.left, s.right, sens, dz, invY, s.x, s.y, invX)
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onToggle).padding(vertical = 4.dp)
                .semantics { contentDescription = Lang.s(if (expanded) R.string.config_stick_collapse else R.string.config_stick_expand, title, stickSummary(s)) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Badge(prefix)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(stickSummary(s), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
        }
        if (!expanded) return@Column
        Column(Modifier.padding(start = 54.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!readOnly) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "WASD" to listOf("w", "s", "a", "d"), Lang.s(R.string.config_arrows) to listOf("Up", "Down", "Left", "Right"),
                    Lang.s(R.string.config_mouse_look) to listOf("mouse:y-", "mouse:y+", "mouse:x-", "mouse:x+"),
                    Lang.s(R.string.type_gamepad) to List(4) { "gamepad" }, Lang.s(R.string.common_off) to List(4) { "none" }
                ).forEach { (n, k) ->
                    AssistChip(onClick = { onChange(s.withDirs(k[0], k[1], k[2], k[3])) }, label = { Text(n) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            listOf(R.string.config_axis_up to "UP", R.string.config_axis_down to "DOWN", R.string.config_axis_left to "LEFT", R.string.config_axis_right to "RIGHT").forEachIndexed { i, (labelId, dir) ->
                val label = Lang.s(labelId)
                Text(label, style = MaterialTheme.typography.labelLarge)
                TargetPicker(s.dirs[i], "${prefix}_$dir", readOnly, Lang.s(R.string.menu_slider_spoken, title, label)) { t ->
                    val d = s.dirs.toMutableList().also { it[i] = t }
                    onChange(s.withDirs(d[0], d[1], d[2], d[3]))
                }
            }
            Text(
                Lang.s(R.string.config_stick_about),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StepperSlider(Lang.s(R.string.config_sensitivity), s.sensitivity, 0.25f..4f, 0.05f, Lang.number("%.2fx", s.sensitivity.toDouble()), readOnly) { onChange(tune(sens = it)) }
            StepperSlider(Lang.s(R.string.config_deadzone), s.deadzone, 0.02f..0.9f, 0.01f, Lang.s(R.string.unit_percent, (s.deadzone * 100).roundToInt()), readOnly) { onChange(tune(dz = it)) }
            Toggle(Lang.s(R.string.config_invert_x), s.invertX, readOnly) { onChange(tune(invX = it)) }
            Toggle(Lang.s(R.string.config_invert_y), s.invertY, readOnly) { onChange(tune(invY = it)) }
        }
    }
}

@Composable
internal fun Toggle(label: String, on: Boolean, readOnly: Boolean, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !readOnly) { set(!on) },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
) {
    Text(label, Modifier.weight(1f))
    Switch(checked = on, onCheckedChange = null, enabled = !readOnly)
}

/** Slider with − / + buttons of one [step] each, for precise tuning on touch; values snap to [step]. */
@Composable
internal fun StepperSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, step: Float, shown: String, readOnly: Boolean,
    onDone: (() -> Unit)? = null, onChange: (Float) -> Unit
) {
    fun set(v: Float) = onChange(((v / step).roundToInt() * step).coerceIn(range))
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            IconButton(onClick = { set(value - step) }, enabled = !readOnly && value > range.start) { Icon(Icons.Rounded.Remove, contentDescription = Lang.s(R.string.config_decrease, label)) }
            Text(shown, style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 48.dp), maxLines = 1)
            IconButton(onClick = { set(value + step) }, enabled = !readOnly && value < range.endInclusive) { Icon(Icons.Rounded.Add, contentDescription = Lang.s(R.string.config_increase, label)) }
        }
        Slider(value = value.coerceIn(range), onValueChange = ::set, valueRange = range, enabled = !readOnly, onValueChangeFinished = onDone,
            modifier = Modifier.semantics { contentDescription = Lang.s(R.string.menu_slider_spoken, label, shown) })
    }
}

/** What the controls of the pad send. */
@get:StringRes
val ControllerConfig.outputText: Int get() {
    val pads = ControllerConfig.IDS.count { ControllerKeys.isPad(bindings[it] ?: "") }
    return when {
        output == "both" -> R.string.config_out_both
        pads == ControllerConfig.IDS.size -> R.string.config_out_pad
        pads > 0 -> R.string.config_out_mixed
        else -> R.string.config_out_keys
    }
}

/** Short description for lists: "Left: WASD · Right: mouse look · keys + mouse". */
fun ControllerConfig.summary(): String {
    fun st(s: StickConfig, left: Boolean): String {
        val d = s.asDirs().dirs
        return when {
            d.all { it == "none" } -> Lang.s(if (left) R.string.config_left_off else R.string.config_right_off)
            d.all(ControllerKeys::isPad) -> Lang.s(if (left) R.string.config_left_pad else R.string.config_right_pad)
            d.all { it.startsWith("mouse:") } -> Lang.s(if (left) R.string.config_left_mouse else R.string.config_right_mouse)
            else -> Lang.s(if (left) R.string.config_left_keys else R.string.config_right_keys,
                stickCaption(left).ifEmpty { listOf(d[0], d[2], d[1], d[3]).joinToString("/") { ControllerKeys.short(it) } })
        }
    }
    return Lang.line(listOf(st(leftStick, true), st(rightStick, false), Lang.s(outputText)), " · ")
}

/**
 * Editor for the config a game uses: its own file / a library config are edited in place; a template (or the
 * automatic default) opens read-only and "Clone to edit" makes a library copy assigned to this game.
 */
@Composable
fun GameControllerEditor(shortcutId: String, gameName: String, exePath: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var cfg by remember { mutableStateOf(ControllerConfig.resolve(ctx, shortcutId, exePath)) }
    // resolve() may have just attached an exe template, so read the assignment after it.
    var effective by remember { mutableStateOf(ControllerLibrary.assignment(ctx, shortcutId)) }
    val template = effective == "" || effective.startsWith("preset:")
    key(effective) {
        ControllerEditorScreen(
            initial = cfg,
            readOnly = template,
            subtitle = Lang.s(R.string.common_for_game, gameName),
            onDismiss = onDismiss,
            onSave = { c ->
                if (effective == "own") ControllerConfig.save(ctx, shortcutId, c) else ControllerLibrary.save(ctx, effective, c)
                onDismiss()
            },
            onClone = {
                // Copy becomes this game's config and opens editable.
                val copy = cfg.with(name = ControllerLibrary.copyName(ctx, gameName))
                val newRef = ControllerLibrary.save(ctx, null, copy)
                ControllerLibrary.assign(ctx, shortcutId, newRef)
                cfg = copy; effective = newRef
            }
        )
    }
}
