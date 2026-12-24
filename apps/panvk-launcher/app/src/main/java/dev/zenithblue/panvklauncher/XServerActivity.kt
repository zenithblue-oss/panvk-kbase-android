package dev.zenithblue.panvklauncher

import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.winlator.core.XLog
import com.winlator.widget.TouchpadView
import com.winlator.widget.XServerView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.io.File
import kotlin.math.roundToInt

/** The game this launch runs, for the in-game menu. Set before the X server starts. */
object GameSession {
    @Volatile var shortcutId: String? = null; private set
    @Volatile var name = ""; private set
    @Volatile var exePath = ""; private set
    /** FPS limit the game was started with (DXVK_FRAME_RATE / dxvk.maxFrameRate are read once at launch). */
    @Volatile var launchFps = 0; private set

    fun set(sc: Shortcut?, exe: String) {
        shortcutId = sc?.id; name = sc?.name ?: File(exe).nameWithoutExtension; exePath = exe; launchFps = sc?.fpsLimit ?: 0
        count.update { it + 1 }
    }

    /** Sessions since the app started. */
    val count = MutableStateFlow(0)

    /** Returns when a session newer than number [session] of [count] starts, or at once if it has. */
    suspend fun awaitNext(session: Int) {
        val last = minOf(session, count.value) // a new process counts from 0 again
        count.first { it > last }
    }

    /** Starts from the launcher that have not ended, also while [ContainerManager] is not running yet. */
    val starts = java.util.concurrent.atomic.AtomicInteger()
}

/** Whether the logs page of an ended session may open: never over a game that was started since. [starts]: [GameSession.starts]. */
internal fun logsMayOpen(starts: Int, running: Boolean) = starts == 0 && !running

private const val PAD_RESTART = "Restart the game to apply gamepad changes."
/** libpadshim is LD_PRELOADed at launch only when the config or touch layout then used the Xbox pad. */
private fun padMissing() = ControllerInput.padNeeded && !GamepadBridge.padLoaded

internal fun Activity.hideSystemBars() = window.hideSystemBars()

private fun Window.hideSystemBars() {
    @Suppress("DEPRECATION")
    decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or
        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
}

/**
 * Surface + input for the built-in X server. Games render into the X server's
 * windows; XServerView composites them with GLES, TouchpadView turns touches
 * into pointer events, keyboard goes straight to the X keyboard.
 */
class XServerActivity : ComponentActivity() {
    private var touchpad: TouchpadView? = null
    private var xView: XServerView? = null
    private var overlay: TouchOverlayView? = null
    private var menuOpen by mutableStateOf(false)
    private var askStop by mutableStateOf(false) // the question in the menu
    private var keyboardWanted = false // shown when the menu has given the window focus back

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val xs = BuiltinXServer.xServer
        if (xs == null) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this)
        val view = XServerView(this, xs)
        xs.setRenderer(view.renderer)
        val pad = TouchpadView(this, xs)
        val overlay = TouchOverlayView(this)
        overlay.touchpad = pad
        // Only the menu icon shows when a hardware pad is attached; four-finger tap toggles.
        // Game loop (Firebase): collapsed too, so screenshots and the video show the game and the HUD only.
        overlay.hidden = GamepadBridge.physicalConnected() || GameLoop.active
        pad.setFourFingersTapCallback { overlay.hidden = !overlay.hidden }
        overlay.onMenu = { openMenu() }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        root.addView(view)
        root.addView(pad)
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        // Menu host: empty until opened; the menu is a dialog window, so it takes all input while open.
        root.addView(ComposeView(this).apply {
            setContent {
                if (menuOpen) PanvkTheme(mode = UiPrefs.theme(this@XServerActivity), dynamic = UiPrefs.dynamic(this@XServerActivity)) {
                    var hidden by remember { mutableStateOf(overlay.hidden) }
                    InGameMenu(
                        hidden, { overlay.hidden = it; hidden = it },
                        onControlsChanged = { overlay.reload() },
                        onEditLayout = { menuOpen = false; editLayout() },
                        onKeyboard = { menuOpen = false; pad.requestFocus(); keyboardWanted = true },
                        askStop = askStop, onAskStop = { askStop = it },
                        onStop = { stopGame() },
                        onDismiss = { menuOpen = false; pad.requestFocus() }
                    )
                }
            }
        }, FrameLayout.LayoutParams(0, 0))
        root.addView(sessionPages(this) { pad.requestFocus() }, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        xView = view
        touchpad = pad
        this.overlay = overlay
        // In touch mode Android eats the first arrow/Tab key to "leave touch mode" and move focus, unless a
        // (non-ViewGroup) view already holds focus. Keep focus on the touchpad so every key reaches the game.
        pad.isFocusableInTouchMode = true
        pad.requestFocus()
        // Back opens the in-game menu; leaving the display only happens by stopping the game.
        onBackPressedDispatcher.addCallback(this) { openMenu() }
        BuiltinXServer.attach(this, xs)
        current = java.lang.ref.WeakReference(this)
        hideSystemBars()
        stopFromNotification(intent)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        stopFromNotification(intent)
    }

    /** Once per intent: Android gives the same one again to a new activity. */
    private fun stopFromNotification(intent: android.content.Intent) {
        if (!intent.getBooleanExtra(STOP, false)) return
        intent.removeExtra(STOP)
        openMenu()
        askStop = menuOpen
    }

    companion object {
        /** Extra: ask whether to stop the game. */
        const val STOP = "stop"
        @Volatile private var current: java.lang.ref.WeakReference<XServerActivity>? = null

        /** Game loop only: what a change of the system font does while a game runs. */
        fun recreateForTest() { current?.get()?.let { it.runOnUiThread { it.recreate() } } }

        /**
         * Game loop, layout editor: PNG of what the display view shows (game + DXVK HUD), via PixelCopy. Call off the UI thread;
         * false when no display is up or the copy fails.
         */
        fun capture(out: File, timeoutMs: Long = 5000): Boolean {
            val v = current?.get()?.xView ?: return false
            if (v.width <= 0 || v.height <= 0) return false
            val bmp = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
            val result = java.util.concurrent.atomic.AtomicInteger(-1)
            val latch = java.util.concurrent.CountDownLatch(1)
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            h.post {
                try {
                    android.view.PixelCopy.request(v, bmp, { r -> result.set(r); latch.countDown() }, h)
                } catch (_: Throwable) { latch.countDown() }
            }
            try {
                if (!latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) return false
            } catch (_: InterruptedException) { return false }
            if (result.get() != android.view.PixelCopy.SUCCESS) return false
            return try {
                out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            } catch (_: Throwable) { false } finally { bmp.recycle() }
        }
    }

    /** The X server has stopped. The exit page stays on this screen until the session is over, see [sessionPages]. */
    fun serverStopped() {
        menuOpen = false
        if (SessionFlow.view.value == null) return finish()
        xView?.let { (it.parent as android.view.ViewGroup).removeView(it) } // nothing to draw any more
        xView = null
    }

    /** Stops Wine + wineserver, then the X server. The exit page follows, and what comes after it: [afterSession]. */
    private fun stopGame() {
        menuOpen = false
        val app = applicationContext
        Thread({ ContainerManager.exitSession(app) }, "exit-session").start()
    }

    /** Releases everything the game holds, then shows the menu; the game keeps running behind it. */
    private fun openMenu() {
        if (menuOpen || BuiltinXServer.xServer == null || SessionFlow.stopped) return
        releaseInput()
        menuOpen = true
    }

    private var fromEditor = false

    /** Opens the layout editor over a still picture of the game; [onResume] picks up what it saved. */
    private fun editLayout() {
        val ref = TouchLayouts.resolveRef(this, GameSession.shortcutId)
        Thread({
            val shot = File(cacheDir, "touch-editor.png")
            val ok = capture(shot, 1500)
            runOnUiThread {
                fromEditor = true
                if (!isFinishing) startActivity(TouchLayoutActivity.intent(this, ref, assign = true, GameSession.shortcutId, shot.path.takeIf { ok }))
            }
        }, "editor-shot").start()
    }

    /** Lets go of everything touch and pads hold, so nothing stays pressed in the game while this screen gets no input. */
    private fun releaseInput() {
        overlay?.releaseAll()
        GamepadBridge.clearInput()
        touchpad?.cancelFingers()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars() else releaseInput()
        if (hasFocus && keyboardWanted) touchpad?.let { pad ->
            keyboardWanted = false
            pad.post { getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(pad, 0) }
        }
        GamepadBridge.rumbleOn = hasFocus && OverlayPrefs.gameRumble(this)
    }

    override fun onResume() {
        super.onResume()
        xView?.onResume()
        GamepadBridge.rumbleOn = hasWindowFocus() && OverlayPrefs.gameRumble(this)
        // The layout or the overlay settings may have been edited meanwhile.
        ControllerInput.layout = TouchLayouts.resolve(this, GameSession.shortcutId)
        overlay?.reload()
        if (fromEditor && padMissing()) android.widget.Toast.makeText(this, PAD_RESTART, android.widget.Toast.LENGTH_LONG).show()
        fromEditor = false
    }

    override fun onPause() {
        releaseInput()
        GamepadBridge.rumbleOn = false
        xView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        BuiltinXServer.detach(this)
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Never which key: a report with this log would contain typed passwords.
        if (event.repeatCount == 0) XLog.log("android key event action=${event.action} src=0x${Integer.toHexString(event.source)} dev=${event.deviceId}")
        val xs = BuiltinXServer.xServer ?: return super.dispatchKeyEvent(event)
        if (event.keyCode == KeyEvent.KEYCODE_BACK || SessionFlow.covers) return super.dispatchKeyEvent(event)
        if (GamepadBridge.onKeyEvent(event)) {
            // Start + Select on a physical pad opens the menu.
            val both = (1 shl GamepadBridge.BTN_START) or (1 shl GamepadBridge.BTN_BACK)
            if (event.action == KeyEvent.ACTION_DOWN && GamepadBridge.physicalButtons() and both == both) openMenu()
            return true
        }
        return xs.keyboard.onKeyEvent(event) || super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val a = event.actionMasked
        // Never where: the position is the key on an on-screen keyboard inside the game window.
        if (a != MotionEvent.ACTION_MOVE) XLog.log("android touch ${MotionEvent.actionToString(event.action)} src=0x${Integer.toHexString(event.source)} tool=${event.getToolType(0)} btn=${event.buttonState}")
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val a = event.actionMasked
        if (a != MotionEvent.ACTION_HOVER_MOVE && a != MotionEvent.ACTION_MOVE) XLog.log("android generic ${MotionEvent.actionToString(event.action)} src=0x${Integer.toHexString(event.source)} btn=${event.actionButton}")
        if (SessionFlow.covers) return super.dispatchGenericMotionEvent(event)
        return GamepadBridge.onMotionEvent(event) || touchpad?.onExternalMouseEvent(event) == true ||
            super.dispatchGenericMotionEvent(event)
    }
}

/**
 * In-game menu: a panel at the right edge, so the running game and the touch controls stay visible while the layout,
 * opacity and size are changed (all live). Controller config and FPS limit need a game shortcut; without one the layout
 * choice counts for all games. Stop asks first. Pad: D-pad moves, B or Back closes; a tap on the game closes too.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun InGameMenu(hidden: Boolean, onHide: (Boolean) -> Unit, onControlsChanged: () -> Unit, onEditLayout: () -> Unit, onKeyboard: () -> Unit, askStop: Boolean, onAskStop: (Boolean) -> Unit, onStop: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val id = GameSession.shortcutId
    var rev by remember { mutableStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    val cfg = remember(rev) { ControllerInput.config }
    val ref = remember(rev) { id?.let { ControllerLibrary.assignment(ctx, it) } ?: "" }
    val options = remember(rev) {
        buildList {
            add("" to "Automatic")
            if (ref == "own") add("own" to "This game's own config")
            ControllerLibrary.all(ctx).forEach { add(it.ref to it.config.name) }
        }
    }
    val game = remember { id?.let { ShortcutStore.find(ctx, it) } }
    val sc = game?.takeIf { !BuiltinTests.isBuiltin(it) }
    var fps by remember { mutableStateOf(sc?.fpsLimit ?: GameSession.launchFps) }

    fun reload() {
        // Key / mouse bindings take effect on the next pad update; nothing is held (menu released it).
        if (id != null) ControllerInput.config = ControllerConfig.resolve(ctx, id, GameSession.exePath)
        ControllerInput.layout = TouchLayouts.resolve(ctx, id)
        onControlsChanged(); rev++
    }

    if (editing && id != null) {
        GameControllerEditor(id, GameSession.name, GameSession.exePath) { editing = false; reload() }
        if (askStop) StopGameDialog(GameSession.name, { onAskStop(false) }, onStop)
        return
    }
    var customFps by remember { mutableStateOf(false) }
    fun setFps(n: Int) {
        fps = n
        sc?.let { s -> ShortcutStore.find(ctx, s.id)?.let { ShortcutStore.save(ctx, it.copy(fpsLimit = n)) } }
    }
    val cs = MaterialTheme.colorScheme
    val res = BuiltinXServer.xServer?.screenInfo?.let { "${it.width}x${it.height}" }
    val subtitle = listOfNotNull(res, if (GameSession.launchFps > 0) "${GameSession.launchFps} FPS limit" else null).joinToString(" · ")

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0.2f); window?.hideSystemBars() }
        val first = remember { FocusRequester() }
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) {
            // Leave touch mode so the first tile shows focus and the pad / D-pad drives the menu at once.
            inputMode.requestInputMode(InputMode.Keyboard)
            runCatching { first.requestFocus() }
        }
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { onDismiss() } } // tap on the game = Resume
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(8.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = cs.surfaceContainer.copy(alpha = 0.97f),
                contentColor = cs.onSurface,
                modifier = Modifier
                    .width(340.dp)
                    .fillMaxHeight()
                    .pointerInput(Unit) { detectTapGestures { } } // taps inside the panel never reach the scrim
                    .onPreviewKeyEvent {
                        // B closes like Back (consume both edges so no BACK fallback fires twice).
                        if (it.key != Key.ButtonB) false else { if (it.type == KeyEventType.KeyUp) onDismiss(); true }
                    }
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (game != null) GameIcon(game, size = 44)
                        Column {
                            Text(GameSession.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                    // Two in a row when large text would not fit into a third of the panel.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                        maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.3f) 2 else 3
                    ) {
                        MenuTile(Icons.Rounded.PlayArrow, "Resume", onDismiss, Modifier.weight(1f).focusRequester(first), cs.primaryContainer, cs.onPrimaryContainer)
                        MenuTile(if (hidden) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, if (hidden) "Show" else "Hide", { onHide(!hidden) }, Modifier.weight(1f), desc = if (hidden) "Show touch controls" else "Hide touch controls")
                        MenuTile(Icons.Rounded.Edit, "Edit", onEditLayout, Modifier.weight(1f), desc = "Edit touch layout")
                        MenuTile(Icons.Rounded.Keyboard, "Keyboard", onKeyboard, Modifier.weight(1f), desc = "Show keyboard")
                        MenuTile(Icons.Rounded.Stop, "Stop", { onAskStop(true) }, Modifier.weight(1f), content = cs.error, desc = "Stop game")
                    }

                    MenuTitle(if (id != null) "Touch controls" else "Touch controls for all games")
                    val current = remember(rev) { TouchLayouts.assignment(ctx, id) }
                    Column(Modifier.selectableGroup()) {
                        remember(rev) { TouchLayouts.options(ctx, id) }.forEach { (r, name) ->
                            MenuChoice(name, r == current) { TouchLayouts.assign(ctx, id, r); reload() }
                        }
                    }
                    if (remember(rev) { padMissing() }) Text(PAD_RESTART, style = MaterialTheme.typography.bodySmall, color = cs.error)
                    var opacity by remember { mutableStateOf(OverlayPrefs.opacity(ctx)) }
                    var size by remember { mutableStateOf(OverlayPrefs.size(ctx)) }
                    MenuSlider("Opacity", opacity, 0.2f..1f) { opacity = it; OverlayPrefs.setOpacity(ctx, it); onControlsChanged() }
                    val pad = remember(rev) { TouchLayouts.padRef(ctx) }
                    MenuSlider("Size", size, OverlayPrefs.SIZE_MIN..OverlayPrefs.SIZE_MAX) {
                        size = it; OverlayPrefs.setSize(ctx, it)
                        if (TouchLayouts.padRef(ctx) != pad) reload() else onControlsChanged() // the automatic pad depends on the size
                    }

                    if (sc != null) {
                        MenuTitle("FPS limit")
                        val presets = listOf(30, 40, 45, 60, 90, 120)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = fps == 0, onClick = { setFps(0) }, label = { Text("Off") })
                            presets.forEach { p -> FilterChip(selected = fps == p, onClick = { setFps(p) }, label = { Text("$p") }) }
                            val isCustom = fps > 0 && fps !in presets
                            FilterChip(selected = isCustom, onClick = { customFps = true }, label = { Text(if (isCustom) "$fps" else "Custom") })
                        }
                        if (fps != GameSession.launchFps) Text("Applies on next launch.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    if (id != null) {
                        MenuTitle("Controller config")
                        Text("Automatic touch controls follow this choice.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        DropdownField("Config", options, ref, { ControllerLibrary.assign(ctx, id, it); reload() }, Modifier.fillMaxWidth())
                        TextButton(onClick = { editing = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Edit ${cfg.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    } else Text("Add this exe as a game to set its FPS limit and controller config.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
        if (customFps) FpsCustomDialog(fps, ::setFps) { customFps = false }
        if (askStop) StopGameDialog(GameSession.name, { onAskStop(false) }, onStop)
    }
}

/** What a Stop button outside of the game does: it asks first, then runs [onStop]. */
@Composable
internal fun askToStop(name: String?, onStop: () -> Unit): () -> Unit {
    var ask by remember { mutableStateOf(false) }
    if (ask) StopGameDialog(name ?: "Wine", { ask = false }, onStop)
    // While Windows files are made or updated, no game has progress to lose.
    return { if (ContainerManager.updating || ContainerManager.isSettingUp()) onStop() else ask = true }
}

@Composable
internal fun StopGameDialog(name: String, onDismiss: () -> Unit, onStop: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Stop, contentDescription = null, tint = cs.error) },
        title = { Text("Stop $name?") },
        text = { Text("Unsaved progress is lost.") },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onStop() }, colors = ButtonDefaults.textButtonColors(contentColor = cs.error)) { Text("Stop game") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun MenuTitle(text: String) =
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))

/** Outline around the focused item, so the pad cursor is obvious. */
@Composable
private fun focusBorder(src: MutableInteractionSource): BorderStroke? {
    val focused by src.collectIsFocusedAsState()
    return if (focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
}

@Composable
private fun MenuTile(
    icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest, content: Color = MaterialTheme.colorScheme.onSurface, desc: String = label
) {
    val src = remember { MutableInteractionSource() }
    Surface(onClick, modifier.semantics { contentDescription = desc }, shape = RoundedCornerShape(16.dp), color = color, contentColor = content, border = focusBorder(src), interactionSource = src) {
        Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, contentDescription = null)
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun MenuChoice(name: String, selected: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val cs = MaterialTheme.colorScheme
    Surface(
        selected, onClick, Modifier.fillMaxWidth().semantics { role = Role.RadioButton }, shape = RoundedCornerShape(12.dp),
        color = if (selected) cs.secondaryContainer else Color.Transparent, contentColor = if (selected) cs.onSecondaryContainer else cs.onSurface,
        border = focusBorder(src), interactionSource = src
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selected) Icon(Icons.Rounded.Check, contentDescription = null, Modifier.size(20.dp))
        }
    }
}

@Composable
private fun MenuSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        val shown = "${(value * 100).roundToInt()}%"
        Text(label, Modifier.widthIn(min = 64.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        Slider(value, { onChange((it * 20).roundToInt() / 20f) }, Modifier.weight(1f).semantics { contentDescription = "$label $shown" }, valueRange = range)
        Text(shown, Modifier.width(48.dp * maxOf(1f, LocalDensity.current.fontScale)), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End, maxLines = 1)
    }
