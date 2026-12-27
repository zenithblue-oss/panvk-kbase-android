// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.annotation.StringRes
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WineBar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.winlator.renderer.FrameGen
import com.winlator.xserver.FramePacer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private val ARCHES = listOf("auto", "i386", "x86_64", "arm64ec")
internal fun archText(arch: String) = if (arch == "auto") Lang.s(R.string.game_arch_auto) else arch

/** What opens from the launch page of a game. */
enum class GamePage(@param:StringRes val title: Int, val icon: ImageVector) {
    GRAPHICS(R.string.settings_tab_graphics, Icons.Rounded.Monitor),
    COMPATIBILITY(R.string.game_page_compatibility, Icons.Rounded.WineBar),
    CONTROLS(R.string.game_page_controls, Icons.Rounded.Gamepad),
    AUDIO(R.string.game_page_audio, Icons.AutoMirrored.Rounded.VolumeUp),
    FILES(R.string.game_page_files, Icons.Rounded.FolderOpen),
    MANAGE(R.string.game_page_manage, Icons.Rounded.Tune)
}

/** A part that a start uses, with its version. */
private fun LaunchItem.text() = Lang.s(R.string.game_line_component, name, version)

internal fun graphicsLine(g: Shortcut, detected: RenderApi.Detected?, defaultResolution: String): String {
    val api = if (g.renderApi != RenderApi.AUTO) RenderApi.name(g.renderApi)
    else if (detected?.api == null) Lang.s(R.string.api_auto)
    else RenderApi.name(detected.suggested).let { api -> detected.engine?.let { Lang.s(R.string.game_line_auto_engine, api, it) } ?: Lang.s(R.string.game_line_auto, api, detected.apiLabel) }
    return Lang.line(listOfNotNull(
        api, g.resolution.ifEmpty { defaultResolution }, if (g.fpsLimit > 0) Lang.s(R.string.game_line_limit, g.fpsLimit) else null, if (g.driver.isNotEmpty()) Lang.s(R.string.game_line_own_driver) else null,
        ShownGpu.line(g.gpu, g.gpuMemory)
    ))
}

/** [mode]: see [Box64Presets]. */
internal fun compatibilityLine(g: Shortcut, wine: LaunchItem, mode: String) = Lang.line(listOfNotNull(
    if (Box64Presets.isBox(mode)) Box64Presets.label(mode) else "FEX ${Box64Presets.label(mode)}", wine.text(), if (g.args.isNotEmpty() && !BuiltinTests.isBuiltin(g)) Lang.s(R.string.game_line_own_args) else null,
    if (g.env.isEmpty()) null else Lang.q(R.plurals.game_line_variables, g.env.size, g.env.size)
))

internal fun audioLine(g: Shortcut, audio: LaunchItem) = if (g.audio.isEmpty()) Lang.s(R.string.common_default_value, audio.name) else audio.name

internal fun playTimeText(sec: Long) = duration(sec).toString()

/** (label, value) of what is known. [report]: see [PerfRecorder.summary]. [bytes]: size on the device. */
internal fun gameStats(played: String, playSec: Long, report: JSONObject?, bytes: Long?): List<Pair<String, String>> {
    fun fps(key: String) = report?.optDouble(key)?.takeIf { it > 0 }?.let { Lang.number("%.1f", it) }
    return listOfNotNull(
        Lang.s(R.string.game_stat_last) to played,
        if (playSec > 0) Lang.s(R.string.game_stat_time) to playTimeText(playSec) else null,
        fps("avgFps")?.let { Lang.s(R.string.game_stat_fps) to it },
        fps("low1Fps")?.let { Lang.s(R.string.game_stat_low) to it },
        bytes?.takeIf { it > 0 }?.let { Lang.s(R.string.game_stat_size) to size(it).toString() }
    )
}

/** The line of a report about the switch with the same name. No value: it was off, or the report is older. */
internal fun fileReadsRow(report: JSONObject): Pair<String, String?> = Lang.s(R.string.game_file_reads) to
    if (!report.has("fileReadsMb")) null else report.optLong("fileReadsMb").let { if (it > 0) "${Words(R.string.unit_mb, it)}" else Lang.s(R.string.game_file_reads_unused) }

/** Whether a tap on "Play" starts the game: not for [wait] ms after the button was "Return to game", and not while a finger is still on it from then. */
internal class PlayTap(private val wait: Long = 1000) {
    var starts = true
        private set

    /** Again for each change of [here], the button is "Return to game", and of [pressed]. */
    suspend fun follow(here: Boolean, pressed: Boolean) {
        if (here) starts = false else if (!starts && !pressed) { delay(wait); starts = true }
    }
}

/** The report of the last run of [g]. Null if that run was not recorded. */
private fun lastReport(ctx: Context, g: Shortcut): JSONObject? =
    PerfRecorder.lastFor(ctx, g.name)?.let { PerfRecorder.summary(ctx, it) }?.takeIf { it.optLong("startMs") >= g.lastPlayed }

/**
 * The launch page of [game] and the pages with its settings. A change is saved at once and counts from the next start on, the FPS limit
 * also in the running game. Of a built-in test only the driver and the versions are saved, the rest counts while its page is open. [session]: its last run.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamePages(
    game: Shortcut, drivers: List<Driver>, defaultResolution: String, busy: Boolean, runningName: String?, session: JSONObject?,
    onStop: () -> Unit, onPlay: (Shortcut) -> Unit, onEdit: (Shortcut) -> Unit, onDuplicate: (Shortcut) -> Unit, onDelete: (Shortcut) -> Unit, onClose: () -> Unit
) {
    val ctx = LocalContext.current
    val builtin = BuiltinTests.isBuiltin(game)
    var g by remember(game.id) { mutableStateOf(game) }
    LaunchedEffect(game) { g = if (builtin) g.copy(driver = game.driver, components = game.components) else game } // renamed, or a run has started or ended
    LifecycleResumeEffect(game.id) { // the in-game menu may have changed it
        if (!builtin) ShortcutStore.find(ctx, game.id)?.let { g = it }
        onPauseOrDispose {}
    }
    fun edit(change: (Shortcut) -> Shortcut) {
        g = change(if (builtin) g else ShortcutStore.find(ctx, g.id) ?: g) // a run that ends writes to it too
        ShortcutStore.save(ctx, g)
    }

    var page by rememberSaveable(game.id) { mutableStateOf<GamePage?>(null) }
    val scroll = rememberSaveableStateHolder() // the launch page keeps its scroll position
    BackHandler { if (page != null) page = null else onClose() }

    var ctlRev by remember { mutableStateOf(0) }
    val info = remember(g.id, g.exe, g.arch, g.components, ctlRev, busy, Lang.tag) { LaunchInfoResolver.resolve(ctx, g) }
    // PE import scan + engine hint (Godot/Unity/Unreal) off the main thread; the exe can be tens of MB.
    val detected by produceState<RenderApi.Detected?>(null, info.exePath) { value = withContext(Dispatchers.IO) { RenderApi.detect(info.exePath) } }
    val mode = Box64Presets.resolve(Box64Presets.modeFor(g)).let { if (info.arch != "i386" && Box64Presets.isBox(it)) FexPresets.DEFAULT else it }
    // Old ids of the bundled driver become the current one; a driver that is gone stays chosen and is shown as missing.
    val driverId = DriverManager.find(ctx, drivers, g.driver)?.id ?: g.driver
    val driver = DriverManager.chosen(ctx, drivers, driverId) // null: not installed, the start will say so
    val driverWarning = driver?.let { BuiltinTests.driverWarning(g, it) }?.text
    val apiWarning = remember(detected, g.renderApi, g.components, busy) {
        detected?.let {
            RenderApi.warning(g.renderApi, it, ContentManager.current(ctx, RenderApi.MESA_TYPE, g.components) != null, ContentManager.current(ctx, "VKD3D", g.components) != null)
        }
    }?.text
    val audio = remember(g.audio, g.components, busy, Lang.tag) { GameAudio.describe(ctx, GameAudio.resolve(ctx, g.audio), g.components) }
    val audioWarning = if (audio.missing) Lang.s(R.string.game_audio_missing, audio.name) else null

    GlassPage(bar = {
        TopAppBar(
            title = {
                page?.let {
                    Column {
                        Text(Lang.s(it.title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(g.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            navigationIcon = { BackButton { if (page != null) page = null else onClose() } },
            colors = glassBarColors()
        )
    }) {
        scroll.SaveableStateProvider(page?.name ?: "") {
            when (page) {
                null -> {
                    val problems = remember(info, g.components, Lang.tag) {
                        info.missing.map { Lang.s(R.string.game_component_missing, it.label) } +
                            listOfNotNull(
                                if (!info.exeExists) Lang.s(R.string.game_exe_missing) else null,
                                if (info.arch == "i386") ContainerManager.wow64Problem(ctx, g.components)?.text else null
                            )
                    }
                    val touch = remember(ctlRev, page, Lang.tag) { TouchLayouts.options(ctx, g.id).toMap()[TouchLayouts.assignment(ctx, g.id)] }
                    LaunchPage(
                        g, session.takeIf { builtin }, busy, runningName, problems, listOfNotNull(driverWarning, apiWarning, audioWarning), onStop,
                        onPlay = { onPlay(g.copy(driver = driverId, fex = mode)) }
                    ) {
                        GamePage.entries.filter { !builtin || it != GamePage.MANAGE }.forEach { p ->
                            FolderCard(Lang.s(p.title), listOf(when (p) {
                                GamePage.GRAPHICS -> graphicsLine(g, detected, defaultResolution)
                                GamePage.COMPATIBILITY -> compatibilityLine(g, info.wine, mode)
                                GamePage.CONTROLS -> Lang.line(listOfNotNull(info.controller.name, touch?.let { Lang.s(R.string.game_line_touch, it) }))
                                GamePage.AUDIO -> audioLine(g, audio)
                                GamePage.FILES -> File(info.exePath).name
                                GamePage.MANAGE -> Lang.s(R.string.game_manage_about)
                            }), p.icon) { page = p }
                        }
                    }
                }
                GamePage.GRAPHICS -> PageList {
                    item {
                        SettingsCard {
                            ResolutionField(Lang.s(R.string.game_resolution), g.resolution, { v -> edit { it.copy(resolution = v) } }, defaultLabel = Lang.s(R.string.common_default_value, defaultResolution))
                            FpsLimitField(g.fpsLimit) { v ->
                                edit { it.copy(fpsLimit = v) }
                                if (busy && GameSession.shortcutId == g.id) FramePacer.limit = v
                            }
                            DropdownField(Lang.s(R.string.game_frame_generation), listOf("0" to Lang.s(R.string.common_off), "2" to "2x", "3" to "3x", "4" to "4x"), "${g.frameGen}", { v ->
                                edit { it.copy(frameGen = v.toInt()) }
                                if (busy && GameSession.shortcutId == g.id) FrameGen.choose(v.toInt())
                            })
                            DropdownField(
                                Lang.s(R.string.component_driver), ComponentChoice.driverOptions(Lang.s(R.string.common_default_value, DriverManager.chosen(ctx, drivers, "")?.label ?: Lang.s(R.string.component_none)), drivers, driverId),
                                driverId, { v -> edit { it.copy(driver = v) } }
                            )
                            driverWarning?.let { Note(it, error = true) }
                            DropdownField(Lang.s(R.string.game_render_api), RenderApi.options, g.renderApi, { v -> edit { it.copy(renderApi = v) } })
                            Note(detected?.let { if (g.renderApi == RenderApi.AUTO) it.auto else Lang.s(R.string.game_detected, it.text) } ?: Lang.s(R.string.game_detecting))
                            apiWarning?.let { Note(it, error = true) }
                            val global = DisplayServer.presentOptions.first { it.first == DisplayServer.present(ctx) }.second
                            DropdownField(Lang.s(R.string.display_path), listOf("" to Lang.s(R.string.game_global_value, global)) + DisplayServer.presentOptions, g.present, { v -> edit { it.copy(present = v) } })
                        }
                    }
                    if (!builtin) item { SettingsCard { ShownGpuFields(g) { change -> edit(change) } } }
                    if (!builtin) item { SettingsCard { Overlays(g) { key, v -> edit { it.copy(env = if (v.isEmpty()) it.env - key else it.env + (key to v)) } } } }
                    item {
                        SettingsCard { ComponentChoiceFields(listOf("DXVK", "VKD3D", RenderApi.MESA_TYPE, MangoHudSettings.TYPE), g.components) { v -> edit { it.copy(components = v) } } }
                    }
                    item {
                        InUse {
                            if (driver != null) InfoRow(Lang.s(R.string.component_driver), driver.label, driver.buildId.ifEmpty { withoutBuildDate(driver.driverVersion) })
                            else InfoRow(Lang.s(R.string.component_driver), driverId.ifEmpty { DriverManager.getSelectedDriverId(ctx) }, Lang.s(R.string.component_none), subIsError = true)
                            InfoRow(info.dxvk.label, info.dxvk.name, Lang.s(if (info.dxvkEnabled) R.string.game_dxvk_on else R.string.game_dxvk_off, info.dxvk.version), subIsError = info.dxvk.missing)
                            InfoRow(Lang.s(R.string.game_detected_api), detected?.text ?: Lang.s(R.string.game_scanning), detected?.suggested?.takeIf { it != RenderApi.AUTO }?.let { Lang.s(R.string.game_suggests, RenderApi.name(it)) } ?: "")
                            if (g.lastApi.isNotEmpty()) InfoRow(Lang.s(R.string.game_last_api), RenderApi.usedText(g.lastApi))
                        }
                    }
                }
                GamePage.COMPATIBILITY -> PageList {
                    item {
                        SettingsCard {
                            // Box64 (WowBox64) only emulates 32-bit WoW64 processes; 64-bit games always use FEX.
                            val box = Box64Presets.isBox(mode)
                            DropdownField(
                                Lang.s(R.string.game_translator), listOf("FEX" to Lang.s(R.string.game_translator_fex), "Box64" to "Box64"), if (box) "Box64" else "FEX",
                                { v -> edit { it.copy(fex = if (v == "Box64") Box64Presets.modes[0] else FexPresets.DEFAULT) } }, enabled = info.arch == "i386"
                            )
                            if (info.arch != "i386") Note(Lang.s(R.string.game_fex_always))
                            DropdownField(
                                Lang.s(if (box) R.string.game_box64_mode else R.string.game_fex_mode), (if (box) Box64Presets.modes else FexPresets.modes).map { it to Box64Presets.label(it) }, mode, { v -> edit { it.copy(fex = v) } }
                            )
                            Note(if (box) Box64Presets.hint(mode) else FexPresets.hint(mode))
                            if (!builtin) DropdownField(Lang.s(R.string.game_arch), ARCHES.map { it to archText(it) }, g.arch, { v -> edit { ShortcutStore.ensureMeta(ctx, it.copy(arch = v)) } })
                        }
                    }
                    if (!builtin) item { SettingsCard { StartFields(g) { change -> edit(change) } } }
                    item { SettingsCard { ComponentChoiceFields(listOf("Proton", "FEXCore", "Box64"), g.components) { v -> edit { it.copy(components = v) } } } }
                    if (!builtin) item {
                        FolderCard(Lang.s(R.string.settings_requirements_title), listOf(Lang.s(R.string.game_requirements_about)), Icons.Rounded.Extension) { RequirementsView.show(game = g.components) }
                    }
                    item {
                        InUse {
                            listOf(info.rootfs, info.wine, info.fex).forEach { InfoRow(it.label, it.name, it.version, subIsError = it.missing) }
                            InfoRow(Lang.s(R.string.game_arch), info.arch)
                        }
                    }
                }
                GamePage.CONTROLS -> PageList {
                    item { SettingsCard { Controls(g, info.exePath, choices = !builtin, ctlRev) { ctlRev++ } } }
                    item { InUse { InfoRow(info.controller.label, info.controller.name, info.controller.version) } }
                }
                GamePage.AUDIO -> PageList {
                    item {
                        SettingsCard {
                            val default = GameAudio.label(GameAudio.defaultDriver(ctx))
                            DropdownField(Lang.s(R.string.game_audio_driver), listOf("" to Lang.s(R.string.common_default_value, default)) + GameAudio.drivers, g.audio, { v -> edit { it.copy(audio = v) } })
                            audioWarning?.let { Note(it, error = true) }
                        }
                    }
                    item { SettingsCard { ComponentChoiceFields(listOf("PulseAudio", "ALSA"), g.components) { v -> edit { it.copy(components = v) } } } }
                    item { InUse { InfoRow(audio.label, audio.name, audio.version, subIsError = audio.missing) } }
                }
                GamePage.FILES -> PageList {
                    item { FolderCard(Lang.s(R.string.settings_sessions_title), listOf(Lang.s(R.string.settings_sessions_about)), Icons.Rounded.History) { SessionLogsActivity.open(ctx, game = g.name) } }
                    item {
                        FolderCard(Lang.s(R.string.settings_performance_title), listOf(Lang.s(R.string.settings_performance_about)), Icons.Rounded.Speed) { PerfReportActivity.open(ctx, game = g.name) }
                    }
                    item { SettingsCard { LabeledValue(Lang.s(if (info.exeExists) R.string.game_exe else R.string.game_exe_not_found), info.exePath, maxLines = 10) } }
                }
                GamePage.MANAGE -> PageList {
                    item { FolderCard(Lang.s(R.string.game_name_program), listOf(g.name), Icons.Rounded.Edit) { onEdit(g) } }
                    item { FolderCard(Lang.s(R.string.game_duplicate), listOf(Lang.s(R.string.game_duplicate_about)), Icons.Rounded.ContentCopy) { onDuplicate(g) } }
                    item {
                        FolderCard(Lang.s(R.string.common_delete), listOf(Lang.s(if (g.store.isEmpty()) R.string.games_delete_about else R.string.game_delete_asks)), Icons.Rounded.DeleteOutline) { onDelete(g) }
                    }
                }
            }
        }
    }
}

/** Picture, name, Play and statistics of [g], then [rows]. Two columns where they fit. [session]: last run of a built-in test. */
@Composable
private fun LaunchPage(
    g: Shortcut, session: JSONObject?, busy: Boolean, runningName: String?, problems: List<String>, warnings: List<String>,
    onStop: () -> Unit, onPlay: () -> Unit, rows: @Composable ColumnScope.() -> Unit
) {
    val ctx = LocalContext.current
    val start by GameSession.count.collectAsState() // the session gets its game after busy is set
    val here = remember(start, busy, runningName, g.id) { busy && GameSession.shortcutId == g.id && GameSession.name == runningName }
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val tap = remember { PlayTap() } // the game can end by itself at the moment of a tap on "Return to game"
    LaunchedEffect(here, pressed) { tap.follow(here, pressed) }
    val report by produceState<JSONObject?>(null, g.name, g.lastPlayed, busy, session) { value = withContext(Dispatchers.IO) { lastReport(ctx, g) } }
    val bytes by produceState<Long?>(null, g.id, busy) {
        if (g.store.isNotEmpty()) value = withContext(Dispatchers.IO) { StoreInstall.list(ctx, g.store).firstOrNull { it.id == g.storeId }?.let { StoreInstall.used(ctx, it) } }
    }
    val played = when {
        BuiltinTests.isBuiltin(g) -> (session?.optLong("time") ?: report?.optLong("startMs"))?.let { ago(it) } ?: Lang.s(R.string.game_played_unknown)
        g.lastPlayed > 0 -> ago(g.lastPlayed)
        else -> Lang.s(R.string.game_not_played)
    }
    val main: @Composable ColumnScope.() -> Unit = {
        val name: @Composable (Modifier) -> Unit = { m ->
            Text(g.name, m.semantics { heading() }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (g.store.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            GameIcon(g, size = 96) // of a local game there is only the small icon of its program
            name(Modifier.weight(1f))
        } else {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(MaterialTheme.shapes.large)) { Cover(g.name, g.store, g.storeId, blank = { IconCover(g) }) }
            name(Modifier)
        }
        session?.let { Note(BuiltinTests.result(it)) }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() } // for a gamepad and a keyboard; does nothing while the screen is used by touch
        Button(
            onClick = { if (here) DisplayServer.open(ctx)?.let { Toast.makeText(ctx, it.text, Toast.LENGTH_LONG).show() } else if (tap.starts) onPlay() },
            enabled = here || !busy && problems.isEmpty(), modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).focusRequester(focus), interactionSource = touch
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(Lang.s(if (here) R.string.game_return else R.string.common_play), style = MaterialTheme.typography.titleLarge)
        }
        if (busy) {
            if (!here) Note(Lang.s(R.string.game_other_running, runningName ?: "Wine"), error = true)
            OutlinedButton(onClick = askToStop(runningName, onStop), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Stop, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(Lang.s(R.string.common_stop))
            }
        }
        (problems + warnings).forEach { Note(it, error = true) }
        Stats(gameStats(played, g.playSec, report, bytes))
    }
    PageList {
        item {
            BoxWithConstraints {
                if (maxWidth >= 600.dp) Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), content = main)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), content = rows)
                } else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { main(); rows() }
            }
        }
    }
}

/** Tiles, three in a row or two with a large font. */
@Composable
private fun Stats(stats: List<Pair<String, String>>) = BoxWithConstraints {
    val columns = if (maxWidth / LocalDensity.current.fontScale >= 320.dp) 3 else 2
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.chunked(columns).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, value) ->
                    Card(Modifier.weight(1f).fillMaxHeight(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.padding(12.dp).semantics(mergeDescendants = true) {}) {
                            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String, error: Boolean = false) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)

/** What the next start uses, to read only. */
@Composable
private fun InUse(rows: @Composable ColumnScope.() -> Unit) = Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(Lang.s(R.string.game_in_use), Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        rows()
    }
}

/** Feature level, overlays, data files and the textures of Fallout 4. All but MangoHud are variables of the game: "" removes one, and any other value can be typed on the page Compatibility. */
@Composable
private fun Overlays(g: Shortcut, onEnv: (String, String) -> Unit) {
    val ctx = LocalContext.current
    DropdownField(
        Lang.s(R.string.game_feature_level), listOf("" to Lang.s(R.string.game_default_auto)) + listOf("11_0", "11_1", "12_0", "12_1").map { it to it },
        g.env["VKD3D_FEATURE_LEVEL"] ?: "", { onEnv("VKD3D_FEATURE_LEVEL", it) }
    )
    DropdownField(
        Lang.s(R.string.settings_hud_title),
        listOf("" to (if (DxvkHud.enabled(ctx)) Lang.s(R.string.game_hud_default, DxvkHud.params(ctx)) else Lang.s(R.string.game_hud_default_off)), "0" to Lang.s(R.string.common_off), "full" to "full",
            "fps" to "fps", "fps,frametimes" to "fps,frametimes", "devinfo,fps,frametimes,gpuload,memory" to "devinfo,fps,frametimes,gpuload,memory"),
        g.env["DXVK_HUD"] ?: "", { onEnv("DXVK_HUD", it) }
    )
    val exe = remember(g.exe) { File(ShortcutStore.resolveExe(ctx, g.exe, g.components)) }
    val fo4 = exe.name.lowercase() in ContainerManager.FO4_EXES
    val args = remember(g.args) { ShortcutStore.splitArgs(g.args) }
    val large by produceState(remember(exe, args) { GameFolder.known(ctx, exe, args) == true }, exe, args) { value = withContext(Dispatchers.IO) { GameFolder.count(ctx, exe, args) } }
    val byDefault = ContainerManager.fileReads(emptyMap(), exe, large)
    SwitchRow(
        Lang.s(R.string.game_file_reads), Lang.s(if (byDefault) R.string.game_file_reads_about_on else R.string.game_file_reads_about),
        ContainerManager.fileReads(g.env, exe, large), { on -> onEnv(ContainerManager.FILE_READS, if (on == byDefault) "" else if (on) "1" else "0") }
    )
    if (fo4) DropdownField(
        Lang.s(R.string.game_textures), listOf("" to Lang.s(R.string.game_textures_pc), "65536" to Lang.s(R.string.game_textures_exact)),
        g.env["PANVK_BC_RAW_MIN"] ?: "", { onEnv("PANVK_BC_RAW_MIN", it) }
    )
    if (g.store == SteamApi.STORE && !SteamGames.throughSteam(g)) {
        DropdownField(
            "Steam", listOf("" to Lang.s(R.string.game_steam_no_window), SteamHost.WINDOW to Lang.s(R.string.game_steam_window)),
            g.env[SteamHost.WAY] ?: "", { onEnv(SteamHost.WAY, it) }
        )
        Note(Lang.s(R.string.game_steam_about))
    }
    var mango by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { mango = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.game_mangohud)) }
    if (mango) MangoHudPage(g.id, g.name) { mango = false }
}

/** Arguments and environment, saved while the user types. */
@Composable
private fun StartFields(g: Shortcut, edit: ((Shortcut) -> Shortcut) -> Unit) {
    var args by remember { mutableStateOf(g.args) }
    var env by remember { mutableStateOf(ShortcutStore.envText(g.env)) }
    OutlinedTextField(args, { v -> args = v; edit { it.copy(args = v.trim()) } }, label = { Text(Lang.s(R.string.game_args)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(
        env, { v -> env = v; edit { it.copy(env = ShortcutStore.parseEnv(v)) } }, label = { Text(Lang.s(R.string.game_env)) },
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), minLines = 2, modifier = Modifier.fillMaxWidth()
    )
}

/** Controller config and touch layout. [choices]: false for a built-in test, whose config can only be edited. [onChange] raises [rev]. */
@Composable
private fun Controls(g: Shortcut, exePath: String, choices: Boolean, rev: Int, onChange: () -> Unit) {
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    var replaceOwn by remember { mutableStateOf<String?>(null) }
    if (editing) GameControllerEditor(g.id, g.name, exePath) { editing = false; onChange() }
    val config = remember(rev) { ControllerLibrary.assignment(ctx, g.id) }
    fun assign(ref: String) { ControllerLibrary.assign(ctx, g.id, ref); onChange() }
    if (choices) {
        val configs = remember(rev, Lang.tag) {
            buildList {
                add("" to Lang.s(R.string.game_config_auto))
                if (config == "own") add("own" to Lang.s(R.string.game_config_own))
                ControllerLibrary.templates(ctx).forEach { add(it.ref to Lang.s(R.string.game_config_template, it.config.name)) }
                ControllerLibrary.user(ctx).forEach { add(it.ref to it.config.name) }
            }
        }
        DropdownField(Lang.s(R.string.game_config), configs, config, { if (config == "own" && it != "own") replaceOwn = it else assign(it) })
    }
    OutlinedButton(onClick = { editing = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.game_config_edit)) }
    if (choices) DropdownField(
        Lang.s(R.string.game_touch_layout), remember(rev, Lang.tag) { TouchLayouts.options(ctx, g.id) }, remember(rev) { TouchLayouts.assignment(ctx, g.id) }, { TouchLayouts.assign(ctx, g.id, it); onChange() }
    )
    replaceOwn?.let { ref ->
        AlertDialog(
            onDismissRequest = { replaceOwn = null },
            title = { Text(Lang.s(R.string.game_config_replace_title)) },
            text = { Text(Lang.s(R.string.game_config_replace_about)) },
            confirmButton = { TextButton(onClick = { assign(ref); replaceOwn = null }) { Text(Lang.s(R.string.game_config_replace)) } },
            dismissButton = { TextButton(onClick = { replaceOwn = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }
}
