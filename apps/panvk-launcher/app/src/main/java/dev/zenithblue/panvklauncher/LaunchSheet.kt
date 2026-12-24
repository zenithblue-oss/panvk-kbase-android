package dev.zenithblue.panvklauncher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Launch" card shown before a game starts. Lists every runtime part with its real installed version
 * (read-only) and lets the user change resolution, FPS limit, driver, FEX mode and audio driver; all are saved on the game.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LaunchSheet(
    game: Shortcut,
    drivers: List<Driver>,
    activeDriver: Driver,
    defaultResolution: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onLaunch: (Shortcut) -> Unit
) {
    val ctx = LocalContext.current
    var ctlRev by remember { mutableStateOf(0) }
    var editCtl by remember { mutableStateOf(false) }
    var components by remember(game.id) { mutableStateOf(game.components) }
    val info = remember(game.id, game.exe, game.arch, ctlRev, components) { LaunchInfoResolver.resolve(ctx, game.copy(components = components)) }
    if (editCtl) GameControllerEditor(game.id, game.name, info.exePath) { editCtl = false; ctlRev++ }
    var resolution by remember(game.id) { mutableStateOf(game.resolution) }
    var fps by remember(game.id) { mutableStateOf(game.fpsLimit) }
    // Old ids of the bundled driver become the current one; a driver that is gone stays chosen and is shown as missing.
    var driverId by remember(game.id) {
        mutableStateOf(DriverManager.find(ctx, drivers, game.driver)?.id ?: game.driver)
    }
    var fexMode by remember(game.id) { mutableStateOf(Box64Presets.resolve(Box64Presets.modeFor(game))) }
    var audio by remember(game.id) { mutableStateOf(game.audio) }
    var renderApi by remember(game.id) { mutableStateOf(RenderApi.norm(game.renderApi)) }
    var present by remember(game.id) { mutableStateOf(game.present) }
    val presentGlobal = remember { DisplayServer.presentOptions.first { it.first == DisplayServer.present(ctx) }.second }
    // PE import scan + engine hint (Godot/Unity/Unreal) off the main thread; the exe can be tens of MB.
    val detected by produceState<RenderApi.Detected?>(null, info.exePath) {
        value = withContext(Dispatchers.IO) { RenderApi.detect(info.exePath) }
    }
    val mesaOk = remember(components) { ContentManager.current(ctx, RenderApi.MESA_TYPE, components) != null }
    val vkd3dOk = remember(components) { ContentManager.current(ctx, "VKD3D", components) != null }
    val apiWarn = detected?.let { RenderApi.warning(renderApi, it, mesaOk, vkd3dOk) }
    val audioDefault = remember { GameAudio.defaultDriver(ctx) }
    val audioInfo = remember(audio, components) { GameAudio.describe(ctx, GameAudio.resolve(ctx, audio), components) }
    // Box64 (WowBox64) only emulates 32-bit WoW64 processes; 64-bit games always use FEX.
    val is32 = info.arch == "i386"
    val box = is32 && Box64Presets.isBox(fexMode)
    val emuMode = if (!is32 && Box64Presets.isBox(fexMode)) FexPresets.DEFAULT else fexMode
    val globalDriver = DriverManager.chosen(ctx, drivers, "")
    val chosenDriver = DriverManager.chosen(ctx, drivers, driverId) // null: not installed, the start will say so

    val problems = buildList {
        info.missing.forEach { add("${it.label} is not installed. Install it in Settings, Components.") }
        if (!info.exeExists) add("Executable not found on this device.")
        if (busy) add("Wine is already running. Stop it first.")
        if (info.arch == "i386") ContainerManager.wow64Problem(ctx, components)?.let { add(it) }
    }

    // Default M3 sheet caps at 640dp; landscape gets a wider two-column sheet so Launch stays on screen.
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = 960.dp
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 640.dp
            val header: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GameIcon(game, size = 56)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Launch", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        Text(game.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            val runtime: @Composable () -> Unit = {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(6.dp))
                            Text("Runtime (read-only)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val dxvk = info.dxvk.copy(version = info.dxvk.version + if (info.dxvkEnabled) " · on" else " · off")
                        listOf(info.rootfs, info.wine, info.fex, dxvk, info.controller).forEach { r ->
                            InfoRow(r.label, r.name, r.version, subIsError = r.missing)
                        }
                        if (chosenDriver != null) InfoRow("PanVK driver", chosenDriver.label, chosenDriver.buildId.ifEmpty { withoutBuildDate(chosenDriver.driverVersion) })
                        else InfoRow("PanVK driver", driverId.ifEmpty { DriverManager.getSelectedDriverId(ctx) }, "not installed", subIsError = true)
                        InfoRow(if (box) "Box64 mode" else "FEX mode", emuMode)
                        InfoRow(audioInfo.label, audioInfo.name, audioInfo.version, subIsError = audioInfo.missing)
                        InfoRow("Executable", info.exePath, info.arch)
                        InfoRow("Detected API", detected?.text ?: "scanning…", detected?.suggested?.takeIf { it != RenderApi.AUTO }?.let { "suggests " + RenderApi.label(it).substringBefore(" (") } ?: "")
                        if (game.lastApi.isNotEmpty()) InfoRow("Last run used", game.lastApi, "")
                        // Controller assignment is set in the game's Edit sheet; its mapping can be edited from here.
                        TextButton(onClick = { editCtl = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Edit controls…") }
                    }
                }
            }
            val choices: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Change for this game", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    ResolutionField("Resolution", resolution, { resolution = it }, defaultLabel = "Default ($defaultResolution)")
                    FpsLimitField(fps) { fps = it }
                    DropdownField(
                        label = "PanVK driver",
                        options = ComponentChoice.driverOptions("Default (${globalDriver?.label ?: "not installed"})", drivers, driverId),
                        selected = driverId,
                        onSelect = { driverId = it }
                    )
                    chosenDriver?.let { BuiltinTests.driverWarning(game, it) }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    DropdownField(
                        label = "Render API",
                        options = RenderApi.options,
                        selected = renderApi,
                        onSelect = { renderApi = it }
                    )
                    Text(
                        (detected?.let { if (renderApi == RenderApi.AUTO) it.auto else "Detected: ${it.text}" } ?: "Detected: scanning…") + if (game.lastApi.isNotEmpty()) ". Last run used: ${game.lastApi}." else ".",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (apiWarn != null) Text(apiWarn, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    DropdownField(
                        label = "Present path",
                        options = listOf("" to "Global ($presentGlobal)") + DisplayServer.presentOptions,
                        selected = present,
                        onSelect = { present = it }
                    )
                    DropdownField(
                        label = "32-bit translator",
                        options = listOf("FEX" to "FEX (default)", "Box64" to "Box64"),
                        selected = if (box) "Box64" else "FEX",
                        onSelect = { fexMode = if (it == "Box64") Box64Presets.modes[0] else FexPresets.DEFAULT },
                        enabled = is32
                    )
                    if (!is32) Text("64-bit games always use FEX.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DropdownField(
                        label = if (box) "Box64 mode" else "FEX mode",
                        options = (if (box) Box64Presets.modes else FexPresets.modes).map { it to it },
                        selected = emuMode,
                        onSelect = { fexMode = it }
                    )
                    Text(if (box) Box64Presets.hint(emuMode) else FexPresets.hint(emuMode), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DropdownField(
                        label = "Audio driver",
                        options = listOf("" to "Default (${GameAudio.label(audioDefault)})") + GameAudio.drivers,
                        selected = audio,
                        onSelect = { audio = it }
                    )
                    if (audioInfo.missing) Text("${audioInfo.name} is not installed: the game runs without sound.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    ComponentChoiceFields(components) { components = it }
                    if (problems.isNotEmpty()) {
                        Column(
                            modifier = Modifier.semantics(mergeDescendants = true) {},
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 52.dp)) { Text("Cancel") }
                        Button(
                            onClick = { onLaunch(game.copy(resolution = resolution, driver = driverId, fex = emuMode, fpsLimit = fps, audio = audio, renderApi = renderApi, present = present, components = components)) },
                            enabled = problems.isEmpty(),
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Launch", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (wide) {
                    header()
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Column(Modifier.weight(1.15f)) { runtime() }
                        Column(Modifier.weight(1f)) { choices() }
                    }
                } else {
                    header(); runtime(); choices()
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
