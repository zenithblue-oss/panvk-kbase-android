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
        Text("Players", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Each player is an Xbox controller of its own in the game. Controllers take the next free player in the order they connect. " +
                "Touch controls are player 1; with two or more controllers they join as the next free player when you use them.",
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
        if (waiting.isNotEmpty()) Text("Connected, but no player: ${waiting.joinToString { it.name }}. Tap a player to use one.", style = MaterialTheme.typography.bodySmall, color = dim)
        Text(
            "A controller that disconnects during a game gets its player back when it returns; until then the game sees it without input. " +
                "Where the controller config of a game sends keys or the mouse, all players share them.",
            style = MaterialTheme.typography.bodySmall, color = dim
        )
        if (ControllerSlots.custom) OutlinedButton({ ControllerSlots.reset() }, Modifier.heightIn(min = 48.dp)) { Text("Reset order") }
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
                Text("Player ${s + 1}", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                if (id != null) Box(Modifier.size(12.dp).background(light, CircleShape))
            }
            Text(
                slot.owner?.name ?: "Empty: connect a controller", style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (slot.connected) FontWeight.SemiBold else null, color = if (slot.connected) cs.onSurface else cs.onSurfaceVariant,
                maxLines = 3, overflow = TextOverflow.Ellipsis
            )
            val state = if (slot.owner != null && !slot.connected) "Not connected" else about
            if (state.isNotEmpty()) Text(state, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun SlotDialog(s: Int, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val configs = remember { listOf("" to "As set for the game") + ControllerLibrary.all(ctx).map { it.ref to it.config.name } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Player ${s + 1}") },
        confirmButton = { TextButton(onClose) { Text("Done") } },
        text = {
            val slot = ControllerSlots.slot(s)
            val live = ControllerSlots.liveId(s)
            val dim = MaterialTheme.colorScheme.onSurfaceVariant
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val pads = ControllerSlots.connected().sortedBy { it.id }
                fun value(p: Pad) = if (p === TOUCH) p.key else "${p.id}"
                val now = if (live != null) "$live" else if (slot.owner === TOUCH) TOUCH.key else slot.owner?.let { "${it.name} (not connected)" } ?: "Empty"
                DropdownField("Controller", (pads + TOUCH).map { p -> value(p) to p.name }, now, { v -> (pads + TOUCH).firstOrNull { value(it) == v }?.let { ControllerSlots.put(s, it) } }, Modifier.fillMaxWidth())
                DropdownField("Swap with", (0 until PLAYERS).filter { it != s }.map { o -> "$o" to "Player ${o + 1}: ${ControllerSlots.slot(o).owner?.name ?: "empty"}" }, "Choose a player",
                    { ControllerSlots.swap(s, it.toInt()); onClose() }, Modifier.fillMaxWidth())
                DropdownField("Controller config", configs, if (configs.any { it.first == slot.config }) slot.config else "", { ControllerSlots.setConfig(s, it) }, Modifier.fillMaxWidth())
                if (BuiltinXServer.xServer != null && ControllerInput.padNeeded && !GamepadBridge.padLoaded)
                    Text("Restart the running game to apply this config.", style = MaterialTheme.typography.bodySmall, color = dim)
                val motor = ControllerSlots.vibrator(s, always = true)
                SwitchRow(
                    "Vibration",
                    if (motor == null) "Nothing here that Android can make vibrate." else if (!OverlayPrefs.gameRumble(ctx)) "Off for all players: switch on Game vibration in On-screen controls."
                    else if (live != null) "The controller vibrates with the game." else "The phone vibrates with the game.",
                    slot.vibration, { ControllerSlots.setVibration(s, it) }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ motor?.vibrate(VibrationEffect.createOneShot(500, 255)) }, Modifier.heightIn(min = 48.dp), enabled = motor != null) { Text("Test vibration") }
                    // Touch controls without a slot of their own are player 1 by themselves: nothing to clear.
                    if (slot.owner != null && (slot.owner !== TOUCH || ControllerSlots.touchFixed)) TextButton({ ControllerSlots.clear(s); onClose() }, Modifier.heightIn(min = 48.dp)) { Text("Clear") }
                }
            }
        }
    )
}
