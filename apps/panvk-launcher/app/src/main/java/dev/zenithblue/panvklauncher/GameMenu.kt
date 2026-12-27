// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.view.Gravity
import android.view.WindowManager
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Animation
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.North
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.South
import androidx.compose.material.icons.rounded.SouthEast
import androidx.compose.material.icons.rounded.SouthWest
import androidx.compose.material.icons.rounded.SpaceDashboard
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.winlator.renderer.FrameGen
import com.winlator.xserver.Drawable
import com.winlator.xserver.FramePacer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private enum class MenuPage(@param:StringRes val title: Int, val icon: ImageVector) {
    QUICK(R.string.menu_page_quick, Icons.Rounded.Bolt), DISPLAY(R.string.menu_page_display, Icons.Rounded.Monitor), CONTROLS(R.string.menu_page_controls, Icons.Rounded.SportsEsports),
    PERFORMANCE(R.string.menu_page_performance, Icons.Rounded.Speed), SESSION(R.string.menu_page_session, Icons.Rounded.Info)
}

/** The picture fills the screen and loses its shape. Counts for the running session only. */
object Stretch {
    private var session = -1
    var on
        get() = session == GameSession.count.value
        set(v) { session = if (v) GameSession.count.value else -1 }
}

/** Width of the column of pages. */
private val TABS = 84.dp

/** The places of the performance overlay as they lie on the screen, the upper ones first. */
internal val PLACES = listOf(
    OverlaySpot.TOP_LEFT to Icons.Rounded.NorthWest, OverlaySpot.TOP to Icons.Rounded.North, OverlaySpot.TOP_RIGHT to Icons.Rounded.NorthEast,
    OverlaySpot.BOTTOM_LEFT to Icons.Rounded.SouthWest, OverlaySpot.BOTTOM to Icons.Rounded.South, OverlaySpot.BOTTOM_RIGHT to Icons.Rounded.SouthEast
)

/** "1:02:03" or "2:03". */
internal fun runningTime(ms: Long): String = (ms.coerceAtLeast(0) / 1000).let { s ->
    if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
}

/** FPS of the last second and the slowest 1 % of the last ten, null while no picture comes. */
private fun measured(now: Long = System.nanoTime()): Pair<PerfMath.Frames, PerfMath.Frames>? {
    val second = PerfMath.frames(FramePacer.frameTimes(now - 1_000_000_000L)) ?: return null
    return second to (PerfMath.frames(FramePacer.frameTimes(now - 10_000_000_000L)) ?: second)
}

/** Why there is no frame generation in this session, null: there can be. Off the main thread, see [FrameGen.missing]. */
@StringRes private fun noFrameGen(): Int? = if (!Drawable.eglPresent) R.string.framegen_needs_egl else FrameGen.missing()

/**
 * The in-game menu: a panel over the running game, with a column of pages at its left. Resume and Stop are always there, Stop
 * asks first. Pad: D-pad moves, L1 and R1 change the page, B or Back closes; a tap on the game closes too. Everything works at
 * once. The filled screen and MangoHud count for the running session, the rest is stored where the page of the game stores it.
 * Each setting is one [MenuRow] with a [MenuSwitch], a [Choice] or a [MenuButton], without an explanation.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun GameMenu(
    hidden: Boolean, onHide: (Boolean) -> Unit, onStretch: (Boolean) -> Unit, onControlsChanged: () -> Unit, onEditLayout: () -> Unit,
    onKeyboard: () -> Unit, askStop: Boolean, onAskStop: (Boolean) -> Unit, onStop: () -> Unit, onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val id = GameSession.shortcutId
    var rev by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    val game = remember { id?.let { ShortcutStore.find(ctx, it) } }

    fun reload() {
        // Key / mouse bindings take effect on the next pad update; nothing is held (menu released it).
        if (id != null) ControllerInput.config = ControllerConfig.resolve(ctx, id, GameSession.exePath)
        ControllerSlots.reloadConfigs() // a player can use the config that was edited
        ControllerInput.layout = TouchLayouts.resolve(ctx, id)
        onControlsChanged(); rev++
    }

    if (editing && id != null) {
        GameControllerEditor(id, GameSession.name, GameSession.exePath) { editing = false; reload() }
        if (askStop) StopGameDialog(GameSession.name, { onAskStop(false) }, onStop, glass = true)
        return
    }

    val stored = game != null && !BuiltinTests.isBuiltin(game)
    var fps by remember { mutableIntStateOf(FramePacer.limit) }
    fun setFps(n: Int) {
        fps = n
        FramePacer.limit = n
        if (stored) ShortcutStore.find(ctx, id!!)?.let { ShortcutStore.save(ctx, it.copy(fpsLimit = n)) }
    }
    fun setFrameGen(n: Int) {
        FrameGen.choose(n)
        if (stored) ShortcutStore.find(ctx, id!!)?.let { ShortcutStore.save(ctx, it.copy(frameGen = n)) }
    }
    fun setFrameGenQuality(q: Int) {
        FrameGen.quality = q
        if (stored) ShortcutStore.find(ctx, id!!)?.let { ShortcutStore.save(ctx, it.copy(frameGenQuality = q)) }
    }
    val perf by produceState(measured()) { while (true) { delay(500); value = measured() } }
    val shown by produceState(shownFps()) { while (true) { delay(500); value = shownFps() } }
    val fg = shown?.let { if (it.isNaN()) "–" else "${it.roundToInt()}" }
    var page by remember { mutableStateOf(MenuPage.QUICK) }
    val cs = MaterialTheme.colorScheme

    val screen = LocalWindowInfo.current.containerSize
    val wide = screen.width > screen.height

    // The window is as large as the panel, because the system blurs what is behind the whole window. A tap beside it closes it.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val density = LocalDensity.current
        val width = with(density) { min(480.dp, screen.width.toDp() - 16.dp) }
        val height = with(density) { min(560.dp, screen.height.toDp() - 16.dp) }
        SideEffect {
            window?.attributes = window.attributes.apply {
                with(density) {
                    // The same for every page: nothing moves under the finger.
                    gravity = Gravity.TOP or if (wide) Gravity.RIGHT else Gravity.CENTER_HORIZONTAL
                    this@apply.width = width.roundToPx()
                    this@apply.height = height.roundToPx()
                    x = if (wide) 8.dp.roundToPx() else 0
                    y = (screen.height.toDp() - height).let { if (wide) it / 2 else it - 8.dp }.roundToPx()
                }
            }
            window?.setDimAmount(DIM); window?.hideSystemBars()
        }
        GlassWindow(24.dp)
        val first = remember { FocusRequester() }
        val tabs = remember { MenuPage.entries.map { FocusRequester() } }
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) {
            // Leave touch mode so the first button shows focus and the pad / D-pad drives the menu at once.
            inputMode.requestInputMode(InputMode.Keyboard)
            runCatching { first.requestFocus() }
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color.Transparent, // the glass is the background of the window
            contentColor = cs.onSurface,
            modifier = Modifier
                .fillMaxSize()
                .onPreviewKeyEvent {
                    // B closes like Back (consume both edges so no BACK fallback fires twice).
                    val turn = when (it.key) { Key.ButtonB -> 0; Key.ButtonL1 -> -1; Key.ButtonR1 -> 1; else -> return@onPreviewKeyEvent false }
                    if (it.type == KeyEventType.KeyUp) {
                        if (turn == 0) onDismiss()
                        else {
                            page = MenuPage.entries[(page.ordinal + turn).mod(MenuPage.entries.size)]
                            tabs[page.ordinal].requestFocus() // the focused item may be on the page that goes
                        }
                    }
                    true
                }
        ) {
            Column(Modifier.windowInsetsPadding(WindowInsets.displayCutout)) {
                Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (game != null) GameIcon(game, size = 40)
                    Column(Modifier.weight(1f)) {
                        Text(GameSession.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            Lang.line(listOfNotNull(perf?.let { Lang.s(R.string.fps_value, it.first.avgFps.roundToInt()) }, fg?.let { Lang.s(R.string.menu_fg, it) }, if (fps > 0) Lang.s(R.string.menu_limit, fps) else null)),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    HeadButton(Icons.Rounded.PlayArrow, Lang.s(R.string.menu_resume), cs.primaryContainer, cs.onPrimaryContainer, Modifier.focusRequester(first), onClick = onDismiss)
                    HeadButton(Icons.Rounded.Stop, Lang.s(R.string.game_stop), cs.surfaceContainerHighest, cs.error, text = if (width < 420.dp) null else Lang.s(R.string.common_stop)) { onAskStop(true) }
                }
                HorizontalDivider(color = cs.outlineVariant)
                Row(Modifier.weight(1f).drawBehind {
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - TABS.toPx() else TABS.toPx()
                    drawLine(cs.outlineVariant, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                }) {
                    Column(Modifier.width(TABS).verticalScroll(rememberScrollState()).padding(4.dp).selectableGroup()) {
                        MenuPage.entries.forEach { p -> PageTab(p, p == page, Modifier.focusRequester(tabs[p.ordinal])) { page = p } }
                    }
                    // The glass shows through the cards too.
                    MaterialTheme(cs.copy(surfaceContainerLow = cs.surfaceContainerLow.copy(alpha = 0.35f))) {
                        key(page) { // each page starts at its top
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                when (page) {
                                    MenuPage.QUICK -> QuickPage(hidden, onHide, onKeyboard) { FpsLimit(fps, ::setFps); FrameGenRows(::setFrameGen, ::setFrameGenQuality) }
                                    MenuPage.DISPLAY -> DisplayPage(onStretch) { FpsLimit(fps, ::setFps) }
                                    MenuPage.CONTROLS -> ControlsPage(id, rev, hidden, onHide, onEditLayout, onControlsChanged, ::reload) { editing = true }
                                    MenuPage.PERFORMANCE -> PerformancePage(game, perf, fg)
                                    MenuPage.SESSION -> SessionPage(game)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (askStop) StopGameDialog(GameSession.name, { onAskStop(false) }, onStop, glass = true)
    }
}

/**
 * A small question over the game or its loading page, on the glass of the menu. A pad starts on [no]: the question can come while
 * the user presses a button for the game. [strong]: a line that must not be missed. [color], [onColor]: of [yes].
 */
@Composable
internal fun GameQuestion(
    title: String, text: String, yes: String, onYes: () -> Unit, no: String, onNo: () -> Unit, color: Color, onColor: Color,
    strong: String? = null, tapBeside: Boolean = true
) = Dialog(onDismissRequest = onNo, properties = DialogProperties(dismissOnClickOutside = tapBeside)) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    SideEffect { window?.setDimAmount(DIM); window?.hideSystemBars() }
    GlassWindow(24.dp)
    val first = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    LaunchedEffect(Unit) {
        if (GamepadBridge.physicalConnected()) inputMode.requestInputMode(InputMode.Keyboard) // shows the focus at once, as in the menu
        runCatching { first.requestFocus() }
    }
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    Column(Modifier.widthIn(max = 360.dp).border(1.dp, cs.outlineVariant, RoundedCornerShape(24.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
            if (strong != null) Text(strong, style = MaterialTheme.typography.titleMedium, color = cs.primary)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onNo, Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(first).focusOutline(), shape = shape, contentPadding = padding) {
                Text(no, textAlign = TextAlign.Center)
            }
            Button(onYes, Modifier.weight(1.5f).heightIn(min = 48.dp).focusOutline(), shape = shape, colors = ButtonDefaults.buttonColors(color, onColor), contentPadding = padding) {
                Text(yes, textAlign = TextAlign.Center)
            }
        }
    }
}

// ---- pages ---------------------------------------------------------------------------------------------------------

@Composable
private fun QuickPage(hidden: Boolean, onHide: (Boolean) -> Unit, onKeyboard: () -> Unit, frames: @Composable () -> Unit) = MenuCard {
    frames()
    MenuSwitch(Icons.Rounded.TouchApp, Lang.s(R.string.menu_touch), !hidden) { onHide(!it) }
    MenuRow(Icons.Rounded.Keyboard, Lang.s(R.string.menu_keyboard), small = true) { MenuButton(Lang.s(R.string.menu_keyboard_spoken), onKeyboard) { Text(Lang.s(R.string.menu_keyboard_show)) } }
    OverlayRows(place = false)
    MangoHudRows(level = false)
}

@Composable
private fun DisplayPage(onStretch: (Boolean) -> Unit, fpsLimit: @Composable () -> Unit) {
    var stretch by remember { mutableStateOf(Stretch.on) }
    MenuCard {
        fpsLimit()
        MenuSwitch(Icons.Rounded.Fullscreen, Lang.s(R.string.menu_stretch), stretch) { stretch = it; onStretch(it) }
    }
    MenuCard {
        BuiltinXServer.xServer?.screenInfo?.let { InfoLine(Lang.s(R.string.game_resolution), "${it.width}x${it.height}") }
        InfoLine(Lang.s(R.string.menu_screen), "${Words(R.string.menu_hz, screenRate())}")
    }
}

@Composable
private fun ControlsPage(
    id: String?, rev: Int, hidden: Boolean, onHide: (Boolean) -> Unit, onEditLayout: () -> Unit, onControlsChanged: () -> Unit, reload: () -> Unit, onEditConfig: () -> Unit
) {
    val ctx = LocalContext.current
    MenuCard {
        MenuSwitch(Icons.Rounded.TouchApp, Lang.s(R.string.menu_touch), !hidden) { onHide(!it) }
        PickRow(
            Icons.Rounded.SpaceDashboard, Lang.s(R.string.menu_layout), remember(rev, Lang.tag) { TouchLayouts.options(ctx, id) }, remember(rev) { TouchLayouts.assignment(ctx, id) },
            Lang.s(R.string.menu_layout_edit), onEditLayout
        ) { TouchLayouts.assign(ctx, id, it); reload() }
        if (remember(rev) { padMissing() })
            Text(Lang.s(R.string.menu_pad_restart), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    MenuCard {
        val pad = remember(rev) { TouchLayouts.padRef(ctx) }
        var opacity by remember { mutableFloatStateOf(OverlayPrefs.opacity(ctx)) }
        var size by remember { mutableFloatStateOf(OverlayPrefs.size(ctx)) }
        var haptics by remember { mutableStateOf(OverlayPrefs.haptics(ctx)) }
        var rumble by remember { mutableStateOf(OverlayPrefs.gameRumble(ctx)) }
        SliderRow(Icons.Rounded.Opacity, Lang.s(R.string.controls_opacity), Lang.s(R.string.unit_percent, (opacity * 100).toInt()), opacity, 0.2f..1f) { opacity = it; OverlayPrefs.setOpacity(ctx, it); onControlsChanged() }
        SliderRow(Icons.Rounded.OpenInFull, Lang.s(R.string.controls_size), Lang.s(R.string.unit_percent, (size * 100).toInt()), size, OverlayPrefs.SIZE_MIN..OverlayPrefs.SIZE_MAX) {
            size = it; OverlayPrefs.setSize(ctx, it)
            if (TouchLayouts.padRef(ctx) != pad) reload() else onControlsChanged() // the automatic pad depends on the size
        }
        ChoiceRow(Icons.Rounded.Fingerprint, Lang.s(R.string.menu_haptics), OverlayPrefs.hapticLevels.map { it.first }, haptics, { OverlayPrefs.hapticLevels.toMap()[it] ?: it }) {
            haptics = it; OverlayPrefs.setHaptics(ctx, it); onControlsChanged()
        }
        MenuSwitch(Icons.Rounded.Vibration, Lang.s(R.string.controls_rumble), rumble) { rumble = it; OverlayPrefs.setGameRumble(ctx, it) }
    }
    MenuCard {
        repeat(PLAYERS) { s ->
            val slot = ControllerSlots.slot(s)
            slot.owner?.let { InfoLine(Lang.s(R.string.common_player, s + 1), if (slot.connected) it.name else Lang.s(R.string.menu_not_connected, it.name)) }
        }
        if (id == null) return@MenuCard
        val ref = remember(rev) { ControllerLibrary.assignment(ctx, id) }
        val options = remember(rev, Lang.tag) {
            buildList {
                add("" to Lang.s(R.string.common_automatic))
                if (ref == "own") add("own" to Lang.s(R.string.game_config_own))
                ControllerLibrary.all(ctx).forEach { add(it.ref to it.config.name) }
            }
        }
        PickRow(Icons.Rounded.SportsEsports, Lang.s(R.string.settings_tab_controller), options, ref, Lang.s(R.string.menu_config_edit, remember(rev) { ControllerInput.config.name }), onEditConfig) {
            ControllerLibrary.assign(ctx, id, it); reload()
        }
    }
}

@Composable
private fun PerformancePage(game: Shortcut?, perf: Pair<PerfMath.Frames, PerfMath.Frames>?, fg: String?) {
    val ctx = LocalContext.current
    MenuCard {
        Row {
            Stat(Lang.s(R.string.overlay_fps), perf?.first?.avgFps?.roundToInt()?.toString())
            if (fg != null) Stat(Lang.s(R.string.overlay_fg), fg)
            Stat(Lang.s(R.string.menu_low), perf?.second?.low1?.roundToInt()?.toString())
            Stat(Lang.s(R.string.menu_frame_ms), perf?.first?.p50Ms?.let { Lang.number("%.1f", it) })
        }
    }
    MenuCard {
        OverlayRows(place = true)
        MangoHudRows(level = true)
    }
    MenuCard {
        InfoLine(Lang.s(R.string.settings_hud_title), remember { DxvkHud.resolve(ctx, game?.env?.get("DXVK_HUD")) } ?: Lang.s(R.string.common_off))
        sessionLines(game).filter { it.first != GameLine.PROTON }.forEach { InfoLine(Lang.s(it.first.title), it.second) }
    }
}

@Composable
private fun SessionPage(game: Shortcut?) {
    val ctx = LocalContext.current
    val time by produceState(runningTime(System.currentTimeMillis() - GameSession.startedAt)) {
        while (true) { delay(1000); value = runningTime(System.currentTimeMillis() - GameSession.startedAt) }
    }
    MenuCard {
        if (EpicPage.page.collectAsState().value != null)
            MenuRow(Icons.Rounded.Info, Lang.s(R.string.menu_epic), small = true) { MenuButton(Lang.s(R.string.menu_epic_spoken), { EpicPage.open(ctx) }) { Text(Lang.s(R.string.common_open)) } }
        MenuRow(Icons.Rounded.History, Lang.s(R.string.settings_sessions_title), small = true) { MenuButton(Lang.s(R.string.menu_logs_spoken), { SessionLogsActivity.open(ctx) }) { Text(Lang.s(R.string.common_open)) } }
    }
    MenuCard {
        InfoLine(Lang.s(R.string.menu_running_for), time)
        InfoLine(Lang.s(R.string.menu_program), GameSession.exePath.substringAfterLast('/'))
        sessionLines(game).filter { it.first == GameLine.DRIVER }.forEach { InfoLine(Lang.s(it.first.title), it.second) }
        remember { ContainerManager.lastComponents - ComponentChoice.DRIVER }.forEach { (type, version) ->
            if (version != "none") InfoLine(ComponentChoice.title(type), versionLabel(version))
        }
    }
}

/** The lines of the notification of the running game. */
@Composable
private fun sessionLines(game: Shortcut?): List<Pair<GameLine, String>> {
    val ctx = LocalContext.current
    return produceState(emptyList<Pair<GameLine, String>>(), Lang.tag) {
        value = withContext(Dispatchers.IO) {
            val driver = DriverManager.chosen(ctx, DriverManager.getDrivers(ctx), game?.driver ?: "")?.label.orEmpty()
            gameLines(ContainerManager.lastComponents, driver, RenderApi.norm(game?.renderApi ?: RenderApi.AUTO))
        }
    }.value
}

// ---- parts ---------------------------------------------------------------------------------------------------------

@Composable
private fun screenRate(): Int {
    val display = LocalView.current.display
    return remember(display) { display?.supportedModes?.maxOfOrNull { it.refreshRate }?.roundToInt() ?: 60 }
}

@Composable
private fun FpsLimit(fps: Int, onFps: (Int) -> Unit) = FpsSlider(fps, onFps, Modifier.focusOutline().padding(horizontal = 8.dp)) {
    Row(Modifier.heightIn(min = 36.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        RowName(Icons.Rounded.Speed, Lang.s(R.string.fps_limit))
        Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
    }
}

/** For the running session, and kept for the game. Both change by themselves too, when it is too slow. */
@Composable
private fun FrameGenRows(onFactor: (Int) -> Unit, onQuality: (Int) -> Unit) {
    fun now() = Triple(if (FrameGen.on()) FrameGen.factor else 0, FrameGen.quality(), FrameGen.hint())
    var state by remember { mutableStateOf(now()) }
    LaunchedEffect(Unit) { while (true) { delay(500); state = now() } }
    val (factor, quality, hint) = state
    val no by produceState<Int?>(null) { while (true) { value = withContext(Dispatchers.IO) { noFrameGen() }; delay(500) } }
    no?.let {
        return MenuRow(Icons.Rounded.Animation, Lang.s(R.string.game_frame_generation)) {
            Text(Lang.s(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    ChoiceRow(Icons.Rounded.Animation, Lang.s(R.string.game_frame_generation), listOf(0, 2, 3, 4), factor, { if (it == 0) Lang.s(R.string.common_off) else "${it}x" }, note = hint?.let { Lang.s(it) }) { onFactor(it); state = now() }
    if (factor > 1) ChoiceRow(Icons.Rounded.AutoAwesome, Lang.s(R.string.framegen_quality), listOf(1, 2, 3), quality, { Lang.s(listOf(R.string.framegen_fast, R.string.framegen_balanced, R.string.framegen_high)[it - 1]) }) { onQuality(it); state = now() }
}

/** The performance overlay, with [place] also where it is. */
@Composable
private fun OverlayRows(place: Boolean) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(FpsOverlayPrefs.on(ctx)) }
    var spot by remember { mutableStateOf(FpsOverlayPrefs.spot(ctx)) }
    MenuSwitch(Icons.Rounded.BarChart, Lang.s(R.string.menu_overlay), on) { on = it; FpsOverlayPrefs.setOn(ctx, it) }
    if (place && on) ChoiceRow(Icons.Rounded.Place, Lang.s(R.string.menu_overlay_place), PLACES.map { it.first }, spot, { it.label }, fill = true, icon = PLACES.toMap()::getValue) {
        spot = it; FpsOverlayPrefs.setSpot(ctx, it)
    }
}

/** MangoHud, for the running session only, with [level] also how much it shows. */
@Composable
private fun MangoHudRows(level: Boolean) {
    val live = MangoHudSettings.live ?: return MenuRow(Icons.Rounded.QueryStats, "MangoHud") {
        Text(Lang.s(R.string.common_not_installed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    MenuSwitch(Icons.Rounded.QueryStats, "MangoHud", live.shown) { live.set(shown = it) }
    if (level && live.shown) ChoiceRow(Icons.Rounded.Tune, Lang.s(R.string.menu_mangohud_level), listOf(false, true), live.fpsOnly, { Lang.s(if (it) R.string.menu_mangohud_fps else R.string.menu_mangohud_mine) }) { live.set(fpsOnly = it) }
}

/** [SettingsCard] with less space, for the low screen of a phone in landscape. */
@Composable
private fun MenuCard(content: @Composable ColumnScope.() -> Unit) =
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(4.dp), content = content)
    }

private val SHAPE = RoundedCornerShape(12.dp)

/** A finger has 48 dp, but the button or the choice looks 36 dp high. */
private fun Modifier.look(color: Color) = padding(vertical = 6.dp).background(color, SHAPE)

/** Every setting of the menu: icon, short name, control at the right edge. [small]: a control that needs little room, so a long name gets the rest and a second line. */
@Composable
private fun MenuRow(icon: ImageVector, name: String, modifier: Modifier = Modifier, nameWidth: Dp = 0.dp, small: Boolean = false, control: @Composable RowScope.() -> Unit) =
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RowName(icon, name, nameWidth, modifier = if (small) Modifier.weight(1f) else Modifier, lines = if (small) 2 else 1)
        Row(if (small) Modifier else Modifier.weight(1f), Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically, control)
    }

@Composable
private fun RowName(icon: ImageVector, name: String, width: Dp = 0.dp, note: String? = null, modifier: Modifier = Modifier, lines: Int = 1) {
    Icon(icon, contentDescription = null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(modifier) {
        Text(name, Modifier.widthIn(min = width), style = MaterialTheme.typography.bodyMedium, maxLines = lines, overflow = TextOverflow.Ellipsis)
        if (note != null) Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun MenuSwitch(icon: ImageVector, name: String, on: Boolean, onChange: (Boolean) -> Unit) =
    MenuRow(icon, name, Modifier.focusOutline().clip(SHAPE).toggleable(on, role = Role.Switch, onValueChange = onChange), small = true) { Switch(on, onCheckedChange = null) }

/** [desc]: what it does, for the screen reader. */
@Composable
private fun MenuButton(desc: String, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.labelLarge) {
        Row(
            modifier.focusOutline().clip(SHAPE).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = desc }
                .defaultMinSize(48.dp, 48.dp).look(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 12.dp),
            Arrangement.Center, Alignment.CenterVertically, content
        )
    }

/** A choice whose values are too many or too long for [ChoiceRow], and a button that edits the chosen one. Below the name if they do not fit beside it. */
@Composable
private fun PickRow(
    icon: ImageVector, name: String, options: List<Pair<String, String>>, selected: String, editDesc: String, onEdit: () -> Unit, onPick: (String) -> Unit
) = FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
    var open by remember { mutableStateOf(false) }
    val current = if (selected.isEmpty()) Lang.s(R.string.common_automatic) else options.firstOrNull { it.first == selected }?.second ?: selected
    Row(Modifier.heightIn(min = 48.dp).padding(end = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { RowName(icon, name) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f, fill = false)) {
            MenuButton(Lang.s(R.string.ui_dropdown_spoken, name, current), { open = true }) {
                Text(current, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, Modifier.size(20.dp))
            }
            DropdownMenu(open, { open = false }, shape = SHAPE, containerColor = MaterialTheme.colorScheme.surfaceContainerHighest) {
                options.forEach { (ref, text) ->
                    DropdownMenuItem(
                        { Text(text) }, { open = false; onPick(ref) }, Modifier.heightIn(min = 48.dp).semantics { this.selected = ref == selected },
                        trailingIcon = if (ref == selected) ({ Icon(Icons.Rounded.Check, contentDescription = null) }) else null
                    )
                }
            }
        }
        MenuButton(editDesc, onEdit) { Icon(Icons.Rounded.Edit, contentDescription = null, Modifier.size(20.dp)) }
    }
}

/** One of a few values. [fill]: many of them, below the name; fewer go there only if they do not fit beside it. [icon] of a value: in place of its text. [note]: a few words below the name. */
@Composable
private fun <T> ChoiceRow(
    rowIcon: ImageVector, name: String, options: List<T>, selected: T, label: (T) -> String, fill: Boolean = false,
    icon: ((T) -> ImageVector)? = null, note: String? = null, onPick: (T) -> Unit
) = FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.heightIn(min = if (fill) 36.dp else 48.dp).padding(end = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { RowName(rowIcon, name, note = note) }
    Box(if (fill) Modifier.fillMaxWidth() else Modifier) {
        Box(Modifier.matchParentSize().look(cs.surfaceContainerHighest))
        Row(Modifier.selectableGroup(), if (icon != null) Arrangement.Absolute.Left else Arrangement.Start) { // arrows point at the screen: the left ones stay at the left in Arabic
            options.forEach { v ->
                val on = v == selected
                Box(
                    (if (fill) Modifier.weight(1f) else Modifier).focusOutline().clip(SHAPE).selectable(on, role = Role.RadioButton) { onPick(v) }
                        .semantics { contentDescription = Lang.s(R.string.common_label_value, name, label(v)) }.defaultMinSize(if (fill) 0.dp else 48.dp, 48.dp)
                        .look(if (on) cs.primaryContainer else Color.Transparent).padding(horizontal = if (fill) 0.dp else 10.dp),
                    Alignment.Center
                ) {
                    val color = if (on) cs.onPrimaryContainer else cs.onSurface
                    if (icon != null) Icon(icon(v), contentDescription = null, Modifier.size(20.dp), tint = color)
                    else Text(label(v), style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
                }
            }
        }
    }
}

/** A small number that a finger drags. */
@Composable
private fun SliderRow(
    icon: ImageVector, name: String, text: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit
) = MenuRow(icon, name, nameWidth = 76.dp) {
    LowSlider(value, onChange, range, Modifier.weight(1f).focusOutline().semantics { contentDescription = Lang.s(R.string.menu_slider_spoken, name, text) })
    Text(text, Modifier.widthIn(min = 40.dp), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End, maxLines = 1)
}

/** Something to read only, lower than a [MenuRow]. */
@Composable
private fun InfoLine(name: String, value: String) = Row(
    Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = 8.dp, vertical = 4.dp).semantics(mergeDescendants = true) {},
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically
) {
    Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
}

/** Outline around what the pad or the keyboard is on. */
@Composable
internal fun Modifier.focusOutline(shape: Shape = SHAPE): Modifier {
    var on by remember { mutableStateOf(false) }
    val visible = on && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    return onFocusChanged { on = it.hasFocus }.border(2.dp, if (visible) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
}

@Composable
private fun HeadButton(icon: ImageVector, desc: String, color: Color, content: Color, modifier: Modifier = Modifier, text: String? = null, onClick: () -> Unit) =
    Surface(onClick, modifier.focusOutline().semantics { contentDescription = desc }, shape = SHAPE, color = color, contentColor = content) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(icon, contentDescription = null)
            if (text != null) Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }

@Composable
private fun PageTab(p: MenuPage, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        selected, onClick, modifier.fillMaxWidth().focusOutline().semantics { role = Role.Tab }, shape = RoundedCornerShape(12.dp),
        color = if (selected) cs.secondaryContainer else Color.Transparent, contentColor = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant
    ) {
        Column(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(p.icon, contentDescription = null, Modifier.size(22.dp))
            // "Performance" is wider than the column with a larger system font: it gets smaller instead of cut.
            Text(Lang.s(p.title), style = MaterialTheme.typography.labelMedium, maxLines = 1, autoSize = TextAutoSize.StepBased(7.sp, MaterialTheme.typography.labelMedium.fontSize))
        }
    }
}

@Composable
private fun RowScope.Stat(label: String, value: String?) =
    Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 4.dp).semantics(mergeDescendants = true) {}) {
        Text(value ?: "–", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
