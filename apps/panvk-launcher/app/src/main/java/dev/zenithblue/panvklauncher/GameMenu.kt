// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.winlator.xserver.FramePacer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class MenuPage(val title: String, val icon: ImageVector) {
    QUICK("Quick", Icons.Rounded.Bolt), DISPLAY("Display", Icons.Rounded.Monitor), CONTROLS("Controls", Icons.Rounded.SportsEsports),
    PERFORMANCE("Performance", Icons.Rounded.Speed), SESSION("Session", Icons.Rounded.Info)
}

/** The picture fills the screen and loses its shape. Counts for the running session only. */
object Stretch {
    private var session = -1
    var on
        get() = session == GameSession.count.value
        set(v) { session = if (v) GameSession.count.value else -1 }
}

/** The limits to offer on a screen with [rate] Hz. */
internal fun fpsSteps(rate: Int) = FPS_STEPS.filter { it <= maxOf(rate, 60) }

/** "1:02:03" or "2:03". */
internal fun runningTime(ms: Long): String = (ms.coerceAtLeast(0) / 1000).let { s ->
    if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** FPS of the last second and the slowest 1 % of the last ten, null while no picture comes. */
private fun measured(now: Long = System.nanoTime()): Pair<PerfMath.Frames, PerfMath.Frames>? {
    val second = PerfMath.frames(FramePacer.frameTimes(now - 1_000_000_000L)) ?: return null
    return second to (PerfMath.frames(FramePacer.frameTimes(now - 10_000_000_000L)) ?: second)
}

/**
 * The in-game menu: a panel over the running game, with a column of pages at its left. Resume and Stop are always there, Stop
 * asks first. Pad: D-pad moves, L1 and R1 change the page, B or Back closes; a tap on the game closes too. Everything works at
 * once. What the text of a switch does not call "this session" is stored where the page of the game stores it.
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
    fun setFps(n: Int, save: Boolean) {
        fps = n
        FramePacer.limit = n
        if (save && stored) ShortcutStore.find(ctx, id!!)?.let { ShortcutStore.save(ctx, it.copy(fpsLimit = n)) }
    }
    val perf by produceState(measured()) { while (true) { delay(500); value = measured() } }
    var page by remember { mutableStateOf(MenuPage.QUICK) }
    val cs = MaterialTheme.colorScheme

    val screen = LocalWindowInfo.current.containerSize
    val wide = screen.width > screen.height

    // The window is as large as the panel, because the system blurs what is behind the whole window. A tap beside it closes it.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val density = LocalDensity.current
        val width = with(density) { min(480.dp, screen.width.toDp() - 16.dp) }
        SideEffect {
            window?.attributes = window.attributes.apply {
                with(density) {
                    gravity = if (wide) Gravity.CENTER_VERTICAL or Gravity.RIGHT else Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    this@apply.width = width.roundToPx()
                    height = min(560.dp, screen.height.toDp() - 16.dp).roundToPx()
                    x = if (wide) 8.dp.roundToPx() else 0
                    y = if (wide) 0 else 8.dp.roundToPx()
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
        val narrow = width < 420.dp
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
                            listOfNotNull(perf?.let { "${it.first.avgFps.roundToInt()} FPS" }, if (fps > 0) "limit $fps" else null).joinToString("  ·  "),
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    HeadButton(Icons.Rounded.PlayArrow, "Resume", narrow, cs.primaryContainer, cs.onPrimaryContainer, Modifier.focusRequester(first), onClick = onDismiss)
                    HeadButton(Icons.Rounded.Stop, "Stop", narrow, cs.errorContainer, cs.onErrorContainer, desc = "Stop game") { onAskStop(true) }
                }
                HorizontalDivider(color = cs.outlineVariant)
                Row(Modifier.weight(1f)) {
                    Column(Modifier.width(84.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(4.dp).selectableGroup()) {
                        MenuPage.entries.forEach { p -> PageTab(p, p == page, Modifier.focusRequester(tabs[p.ordinal])) { page = p } }
                    }
                    VerticalDivider(color = cs.outlineVariant)
                    // The glass shows through the cards too.
                    MaterialTheme(cs.copy(surfaceContainerLow = cs.surfaceContainerLow.copy(alpha = 0.35f))) {
                        key(page) { // each page starts at its top
                            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                when (page) {
                                    MenuPage.QUICK -> QuickPage(hidden, onHide, onEditLayout, onKeyboard) { FpsLimit(fps, stored, ::setFps) }
                                    MenuPage.DISPLAY -> DisplayPage(onStretch) { FpsLimit(fps, stored, ::setFps) }
                                    MenuPage.CONTROLS -> ControlsPage(id, rev, hidden, onHide, onEditLayout, onControlsChanged, ::reload) { editing = true }
                                    MenuPage.PERFORMANCE -> PerformancePage(game, perf)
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
private fun QuickPage(hidden: Boolean, onHide: (Boolean) -> Unit, onEditLayout: () -> Unit, onKeyboard: () -> Unit, fpsLimit: @Composable () -> Unit) {
    fpsLimit()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Tile(Icons.Rounded.TouchApp, "Touch", if (hidden) "off" else "on", !hidden, if (hidden) "Show touch controls" else "Hide touch controls") { onHide(!hidden) }
        Tile(Icons.Rounded.Keyboard, "Keyboard", "show", false, "Show keyboard", onKeyboard)
        Tile(Icons.Rounded.Edit, "Layout", "edit", false, "Edit touch layout", onEditLayout)
    }
    MenuCard { FpsOverlaySwitch(); MangoHudSwitch(level = false) }
}

@Composable
private fun DisplayPage(onStretch: (Boolean) -> Unit, fpsLimit: @Composable () -> Unit) {
    fpsLimit()
    var stretch by remember { mutableStateOf(Stretch.on) }
    MenuCard {
        SwitchRow("Fill the screen", "Stretches the picture to the edges, for this session. Off keeps its shape.", stretch, { stretch = it; onStretch(it) })
        BuiltinXServer.xServer?.screenInfo?.let { InfoRow("Resolution", "${it.width}x${it.height}") }
        InfoRow("Screen", "${screenRate()} Hz")
    }
}

@Composable
private fun ControlsPage(
    id: String?, rev: Int, hidden: Boolean, onHide: (Boolean) -> Unit, onEditLayout: () -> Unit, onControlsChanged: () -> Unit, reload: () -> Unit, onEditConfig: () -> Unit
) {
    val ctx = LocalContext.current
    MenuCard {
        SwitchRow("Touch controls", "A tap with four fingers does the same", !hidden, { onHide(!it) })
        MenuTitle(if (id != null) "Layout" else "Layout for all games")
        val current = remember(rev) { TouchLayouts.assignment(ctx, id) }
        Column(Modifier.selectableGroup()) {
            remember(rev) { TouchLayouts.options(ctx, id) }.forEach { (r, name) -> LayoutChoice(name, r == current) { TouchLayouts.assign(ctx, id, r); reload() } }
        }
        if (remember(rev) { padMissing() }) Text(PAD_RESTART, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        MenuButton("Edit layout", onEditLayout)
    }
    MenuCard {
        val pad = remember(rev) { TouchLayouts.padRef(ctx) }
        OverlayFields { if (TouchLayouts.padRef(ctx) != pad) reload() else onControlsChanged() } // the automatic pad depends on the size
    }
    MenuCard {
        MenuTitle("Players")
        repeat(PLAYERS) { s ->
            val slot = ControllerSlots.slot(s)
            InfoRow("Player ${s + 1}", slot.owner?.name ?: "Empty", if (slot.owner != null && !slot.connected) "Not connected" else "")
        }
        if (id == null) return@MenuCard Hint("Add this exe as a game to set its controller config.")
        val ref = remember(rev) { ControllerLibrary.assignment(ctx, id) }
        val options = remember(rev) {
            buildList {
                add("" to "Automatic")
                if (ref == "own") add("own" to "This game's own config")
                ControllerLibrary.all(ctx).forEach { add(it.ref to it.config.name) }
            }
        }
        Hint("Automatic touch controls follow this choice.")
        DropdownField("Controller config", options, ref, { ControllerLibrary.assign(ctx, id, it); reload() }, Modifier.fillMaxWidth().focusOutline())
        MenuButton("Edit ${remember(rev) { ControllerInput.config.name }}", onEditConfig)
    }
}

@Composable
private fun PerformancePage(game: Shortcut?, perf: Pair<PerfMath.Frames, PerfMath.Frames>?) {
    val ctx = LocalContext.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Stat("FPS", perf?.first?.avgFps?.roundToInt()?.toString())
        Stat("1% low", perf?.second?.low1?.roundToInt()?.toString())
        Stat("Frame, ms", perf?.first?.p50Ms?.let { "%.1f".format(it) })
    }
    MenuCard {
        MangoHudSwitch(level = true)
        InfoRow(
            "DXVK HUD", remember { DxvkHud.resolve(ctx, game?.env?.get("DXVK_HUD")) } ?: "off",
            "DXVK reads it when the game starts. Change it " + if (game != null && !BuiltinTests.isBuiltin(game)) "on the page of the game." else "in Settings, Graphics."
        )
    }
    MenuCard { sessionLines(game).filter { !it.startsWith("Container") }.forEach { SessionRow(it) } }
}

@Composable
private fun SessionPage(game: Shortcut?) {
    val ctx = LocalContext.current
    val time by produceState(runningTime(System.currentTimeMillis() - GameSession.startedAt)) {
        while (true) { delay(1000); value = runningTime(System.currentTimeMillis() - GameSession.startedAt) }
    }
    MenuCard {
        InfoRow("Running for", time)
        InfoRow("Program", GameSession.exePath.substringAfterLast('/'))
        sessionLines(game).filter { it.startsWith("Graphics driver") }.forEach { SessionRow(it) }
        remember { ContainerManager.lastComponents - ComponentChoice.DRIVER }.forEach { (type, version) ->
            if (version != "none") InfoRow(ComponentChoice.title(type), versionLabel(version))
        }
    }
    if (EpicPage.page.collectAsState().value != null) Box(Modifier.focusOutline(RoundedCornerShape(24.dp))) {
        FolderCard("Epic needs your approval for this game", listOf("Opens Epic's page in your browser. The game goes on meanwhile."), Icons.Rounded.Info) { EpicPage.open(ctx) }
    }
    Box(Modifier.focusOutline(RoundedCornerShape(24.dp))) {
        FolderCard("Session logs", listOf("Of the runs before." + if (PerfRecorder.gamingMode(ctx)) "" else " The logs of this one come when the game ends."), Icons.Rounded.History) { SessionLogsActivity.open(ctx) }
    }
}

/** The lines of the notification of the running game. */
@Composable
private fun sessionLines(game: Shortcut?): List<String> {
    val ctx = LocalContext.current
    return produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) {
            val driver = DriverManager.chosen(ctx, DriverManager.getDrivers(ctx), game?.driver ?: "")?.label.orEmpty()
            gameLines(ContainerManager.lastComponents, driver, RenderApi.norm(game?.renderApi ?: RenderApi.AUTO))
        }
    }.value
}

@Composable
private fun SessionRow(line: String) = InfoRow(line.substringBefore(": ", "Graphics API"), line.substringAfter(": "))

// ---- parts ---------------------------------------------------------------------------------------------------------

@Composable
private fun screenRate(): Int {
    val display = LocalView.current.display
    return remember(display) { display?.supportedModes?.maxOfOrNull { it.refreshRate }?.roundToInt() ?: 60 }
}

/** [onFps]: the value, and whether to store it: not while the slider still moves. */
@Composable
private fun FpsLimit(fps: Int, stored: Boolean, onFps: (Int, Boolean) -> Unit) = MenuCard {
    val rate = screenRate()
    val steps = fpsSteps(rate)
    val custom = fps > 0 && fps !in steps
    var slider by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { MenuTitle("FPS limit") }
        Hint((if (fps > 0) "$fps FPS" else "Off") + if (stored) ", saved for this game" else ", for this session")
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SmallChip("Off", fps == 0) { onFps(0, true) }
        steps.forEach { n -> SmallChip("$n", fps == n) { onFps(n, true) } }
        SmallChip(if (custom) "$fps" else "…", custom, "Other FPS limit") { slider = !slider }
    }
    if (slider) {
        val max = maxOf(rate, 60).toFloat()
        Slider(
            if (fps == 0) max else fps.toFloat().coerceIn(10f, max), { onFps(it.roundToInt(), false) }, valueRange = 10f..max,
            onValueChangeFinished = { onFps(FramePacer.limit, true) }, // not [fps]: after a tap it is still the old one here
            modifier = Modifier.focusOutline().semantics { contentDescription = "FPS limit, any value" }
        )
    }
}

@Composable
private fun FpsOverlaySwitch() {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(FpsOverlayPrefs.on(ctx)) }
    var spot by remember { mutableStateOf(FpsOverlayPrefs.spot(ctx)) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { SwitchRow("Performance overlay", "In every game. CPU and RAM are those of the game and Wine; 100 % CPU is all cores", on, { on = it; FpsOverlayPrefs.setOn(ctx, it) }) }
        if (on) SmallChip(spot.label, false, "Place: ${spot.label}. Move to the next place", Role.Button) { spot = spot.next; FpsOverlayPrefs.setSpot(ctx, spot) }
    }
}

/** For the running session only. */
@Composable
private fun MangoHudSwitch(level: Boolean) {
    val live = MangoHudSettings.live
    if (live != null) {
        SwitchRow("MangoHud", "More details, for this session", live.shown, { live.set(shown = it) })
        if (level && live.shown) Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("My settings", !live.fpsOnly) { live.set(fpsOnly = false) }
            Chip("FPS only", live.fpsOnly) { live.set(fpsOnly = true) }
        }
        return
    }
    MenuTitle("MangoHud")
    Hint("Not installed. Install it in Settings, Components.")
}

/** [SettingsCard] with less space, for the low screen of a phone in landscape. */
@Composable
private fun MenuCard(content: @Composable ColumnScope.() -> Unit) =
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }

@Composable
private fun MenuTitle(text: String) = Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Outline around what the pad or the keyboard is on. */
@Composable
private fun Modifier.focusOutline(shape: Shape = RoundedCornerShape(12.dp)): Modifier {
    var on by remember { mutableStateOf(false) }
    val visible = on && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    return onFocusChanged { on = it.hasFocus }.border(2.dp, if (visible) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
}

@Composable
private fun HeadButton(
    icon: ImageVector, label: String, narrow: Boolean, color: Color, content: Color, modifier: Modifier = Modifier, desc: String = label, onClick: () -> Unit
) = Surface(onClick, modifier.focusOutline().semantics { contentDescription = desc }, shape = RoundedCornerShape(12.dp), color = color, contentColor = content) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = null)
        if (!narrow) Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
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
            Text(p.title, style = MaterialTheme.typography.labelMedium, maxLines = 1, autoSize = TextAutoSize.StepBased(7.sp, MaterialTheme.typography.labelMedium.fontSize))
        }
    }
}

@Composable
private fun RowScope.Tile(icon: ImageVector, label: String, state: String, on: Boolean, desc: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick, Modifier.weight(1f).focusOutline(RoundedCornerShape(16.dp)).semantics { contentDescription = desc }, shape = RoundedCornerShape(16.dp),
        color = if (on) cs.secondaryContainer else cs.surfaceContainerHighest, contentColor = if (on) cs.onSecondaryContainer else cs.onSurface
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        ) {
            Icon(icon, contentDescription = null, Modifier.size(20.dp))
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable
private fun RowScope.Stat(label: String, value: String?) =
    Surface(Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(10.dp).semantics(mergeDescendants = true) {}) {
            Text(value ?: "–", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

/** One of a few values. */
@Composable
private fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        selected, onClick, Modifier.focusOutline().semantics { role = Role.RadioButton }, shape = RoundedCornerShape(12.dp),
        color = if (selected) cs.primaryContainer else cs.surfaceContainerHighest, contentColor = if (selected) cs.onPrimaryContainer else cs.onSurface
    ) {
        Box(Modifier.defaultMinSize(48.dp, 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }
    }
}

/** Looks 32 dp high, but a finger has 48 dp. */
@Composable
private fun SmallChip(text: String, selected: Boolean, desc: String = text, kind: Role = Role.RadioButton, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val tap = if (kind == Role.RadioButton) Modifier.selectable(selected, role = kind, onClick = onClick) else Modifier.clickable(role = kind, onClick = onClick)
    Box(Modifier.focusOutline(shape).clip(shape).then(tap).heightIn(min = 48.dp).semantics { contentDescription = desc }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.background(if (selected) cs.primaryContainer else cs.surfaceContainerHighest, shape).defaultMinSize(38.dp, 32.dp).padding(horizontal = 7.dp),
            contentAlignment = Alignment.Center
        ) { Text(text, style = MaterialTheme.typography.labelLarge, color = if (selected) cs.onPrimaryContainer else cs.onSurface, maxLines = 1) }
    }
}

@Composable
private fun LayoutChoice(name: String, selected: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        selected, onClick, Modifier.fillMaxWidth().focusOutline().semantics { role = Role.RadioButton }, shape = RoundedCornerShape(12.dp),
        color = if (selected) cs.secondaryContainer else Color.Transparent, contentColor = if (selected) cs.onSecondaryContainer else cs.onSurface
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selected) Icon(Icons.Rounded.Check, contentDescription = null, Modifier.size(20.dp))
        }
    }
}

@Composable
private fun MenuButton(text: String, onClick: () -> Unit) =
    OutlinedButton(onClick, Modifier.heightIn(min = 48.dp).focusOutline(RoundedCornerShape(50))) { Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis) }
