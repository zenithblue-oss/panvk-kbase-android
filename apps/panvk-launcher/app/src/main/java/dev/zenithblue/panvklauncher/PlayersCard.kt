// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.os.SystemClock
import android.os.VibrationEffect
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The four players of [ControllerSlots]. */
@Composable
fun PlayersCard() {
    val ctx = LocalContext.current
    remember { ControllerSlots.init(ctx) }
    var editing by remember { mutableStateOf<Int?>(null) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    SettingsCard {
        Text(Lang.s(R.string.settings_players_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            Lang.s(R.string.players_about),
            style = MaterialTheme.typography.bodySmall, color = dim
        )
        BoxWithConstraints {
            val width = maxWidth / LocalDensity.current.fontScale
            val columns = if (width >= 560.dp) 4 else if (width >= 260.dp) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (0 until PLAYERS).chunked(columns).forEach { row ->
                    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { s -> SlotTile(s, Modifier.weight(1f).fillMaxHeight()) { editing = s } }
                    }
                }
            }
        }
        val waiting = ControllerSlots.waiting()
        if (waiting.isNotEmpty()) Text(Lang.s(R.string.players_waiting, waiting.map { it.name }), style = MaterialTheme.typography.bodySmall, color = dim)
        Text(
            Lang.s(R.string.players_more),
            style = MaterialTheme.typography.bodySmall, color = dim
        )
        if (ControllerSlots.custom) OutlinedButton({ ControllerSlots.reset() }, Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.players_reset)) }
    }
    editing?.let { SlotDialog(it) { editing = null } }
}

@Composable
private fun SlotTile(s: Int, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val slot = ControllerSlots.slot(s)
    val id = ControllerSlots.liveId(s)
    val about by produceState("", id) {
        value = ""
        // Android does not report a change of the battery. Not on the main thread: a Bluetooth controller that does not answer blocks this for 10 s.
        if (id != null) while (true) { value = withContext(Dispatchers.IO) { ControllerSlots.about(id) }; delay(5000) }
    }
    var lit by remember { mutableStateOf(false) }
    val press = id?.let { ControllerSlots.presses[it] }
    LaunchedEffect(press) {
        lit = press != null && SystemClock.uptimeMillis() - press < 400
        if (lit) { delay(400); lit = false }
    }
    val light by animateColorAsState(if (lit) cs.primary else cs.outlineVariant)
    Surface(onClick, modifier, shape = MaterialTheme.shapes.medium, color = cs.surfaceContainerHighest) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Lang.s(R.string.common_player, s + 1), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                if (id != null) Box(Modifier.size(12.dp).background(light, CircleShape))
            }
            Text(
                slot.owner?.name ?: Lang.s(R.string.players_empty_connect), style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (slot.connected) FontWeight.SemiBold else null, color = if (slot.connected) cs.onSurface else cs.onSurfaceVariant,
                maxLines = 3, overflow = TextOverflow.Ellipsis
            )
            val state = if (slot.owner != null && !slot.connected) Lang.s(R.string.players_not_connected) else about
            if (state.isNotEmpty()) Text(state, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun SlotDialog(s: Int, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val configs = remember(Lang.tag) { listOf("" to Lang.s(R.string.players_config_game)) + ControllerLibrary.all(ctx).map { it.ref to it.config.name } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(Lang.s(R.string.common_player, s + 1)) },
        confirmButton = { TextButton(onClose) { Text(Lang.s(R.string.common_done)) } },
        text = {
            val slot = ControllerSlots.slot(s)
            val live = ControllerSlots.liveId(s)
            val dim = MaterialTheme.colorScheme.onSurfaceVariant
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val pads = ControllerSlots.connected().sortedBy { it.id }
                fun value(p: Pad) = if (p === TOUCH) p.key else "${p.id}"
                val now = if (live != null) "$live" else if (slot.owner === TOUCH) TOUCH.key else slot.owner?.let { Lang.s(R.string.menu_not_connected, it.name) } ?: Lang.s(R.string.players_empty)
                DropdownField(Lang.s(R.string.players_controller), (pads + TOUCH).map { p -> value(p) to p.name }, now, { v -> (pads + TOUCH).firstOrNull { value(it) == v }?.let { ControllerSlots.put(s, it) } }, Modifier.fillMaxWidth())
                DropdownField(Lang.s(R.string.players_swap), (0 until PLAYERS).filter { it != s }.map { o -> "$o" to (ControllerSlots.slot(o).owner?.let { Lang.s(R.string.players_entry, o + 1, it.name) } ?: Lang.s(R.string.players_entry_empty, o + 1)) }, Lang.s(R.string.players_swap_choose),
                    { ControllerSlots.swap(s, it.toInt()); onClose() }, Modifier.fillMaxWidth())
                DropdownField(Lang.s(R.string.game_config), configs, if (configs.any { it.first == slot.config }) slot.config else "", { ControllerSlots.setConfig(s, it) }, Modifier.fillMaxWidth())
                if (BuiltinXServer.xServer != null && ControllerInput.padNeeded && !GamepadBridge.padLoaded)
                    Text(Lang.s(R.string.players_restart), style = MaterialTheme.typography.bodySmall, color = dim)
                val motor = ControllerSlots.vibrator(s, always = true)
                SwitchRow(
                    Lang.s(R.string.players_vibration),
                    if (motor == null) Lang.s(R.string.players_vibration_none) else if (!OverlayPrefs.gameRumble(ctx)) Lang.s(R.string.players_vibration_off, Words(R.string.controls_rumble), Words(R.string.settings_overlay_title))
                    else Lang.s(if (live != null) R.string.players_vibration_controller else R.string.players_vibration_phone),
                    slot.vibration, { ControllerSlots.setVibration(s, it) }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ motor?.vibrate(VibrationEffect.createOneShot(500, 255)) }, Modifier.heightIn(min = 48.dp), enabled = motor != null) { Text(Lang.s(R.string.players_vibration_test)) }
                    // Touch controls without a slot of their own are player 1 by themselves: nothing to clear.
                    if (slot.owner != null && (slot.owner !== TOUCH || ControllerSlots.touchFixed)) TextButton({ ControllerSlots.clear(s); onClose() }, Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.players_clear)) }
                }
            }
        }
    )
}
