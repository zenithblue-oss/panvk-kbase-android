package dev.zenithblue.panvklauncher

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import com.winlator.core.XLog
import com.winlator.widget.TouchpadView
import com.winlator.widget.XServerView
import com.winlator.xserver.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.io.File

/** The game this launch runs, for the in-game menu. Set before the X server starts. */
object GameSession {
    @Volatile var shortcutId: String? = null; private set
    @Volatile var name = ""; private set
    @Volatile var exePath = ""; private set
    @Volatile var startedAt = 0L; private set

    fun set(sc: Shortcut?, exe: String) {
        shortcutId = sc?.id; name = sc?.name ?: File(exe).nameWithoutExtension; exePath = exe; startedAt = System.currentTimeMillis()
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

/** libpadshim is LD_PRELOADed at launch only when the config or touch layout then used the Xbox pad. */
internal fun padMissing() = ControllerInput.padNeeded && !GamepadBridge.padLoaded

internal fun Activity.hideSystemBars() = window.hideSystemBars()

internal fun Window.hideSystemBars() {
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
        Covers.forget()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val root = FrameLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR } // the pages in it follow PanvkTheme
        val view = XServerView(this, xs)
        xs.setRenderer(view.renderer)
        view.setSmall(UiPrefs.lessMemory(this))
        view.setFullscreen(Stretch.on) // this activity may be a new one in the same session
        val pad = TouchpadView(this, xs)
        val overlay = TouchOverlayView(this)
        overlay.touchpad = pad
        // Only the menu icon shows when a hardware pad is attached; four-finger tap toggles.
        // Game loop (Firebase): collapsed too, so screenshots and the video show the game and the HUD only.
        overlay.hidden = GamepadBridge.physicalConnected() && !ControllerSlots.touchFixed || GameLoop.active
        pad.setFourFingersTapCallback { overlay.hidden = !overlay.hidden }
        overlay.onMenu = { openMenu() }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        root.addView(view)
        root.addView(pad)
        root.addView(FpsOverlay(this), FrameLayout.LayoutParams(-2, -2)) // under the touch controls
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        // Menu host: empty until opened; the menu is a dialog window, so it takes all input while open.
        // The translucent theme is for that window: without it, Android does not blur the game behind it.
        val glass = ContextThemeWrapper(this, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
        root.addView(ComposeView(glass).apply {
            setContent {
                if (menuOpen) PanvkTheme(mode = "dark", dynamic = UiPrefs.dynamic(this@XServerActivity)) {
                    // Once each time the menu opens; the game goes on behind it.
                    val picture by produceState<Bitmap?>(null) { value = glassFor(this@XServerActivity, view) }
                    var hidden by remember { mutableStateOf(overlay.hidden) }
                    CompositionLocalProvider(LocalGlassPicture provides picture) { GameMenu(
                        hidden, { overlay.hidden = it; hidden = it },
                        onStretch = { Stretch.on = it; view.setFullscreen(it); pad.updateXform() },
                        onControlsChanged = { overlay.reload() },
                        onEditLayout = { menuOpen = false; editLayout() },
                        onKeyboard = {
                            menuOpen = false; pad.requestFocus(); keyboardWanted = true
                            // By default Android hides the keyboard of a window that gets the focus, also just after it was shown.
                            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED)
                        },
                        askStop = askStop, onAskStop = { askStop = it },
                        onStop = { stopGame() },
                        onDismiss = { menuOpen = false; pad.requestFocus() }
                    ) }
                }
            }
        }, FrameLayout.LayoutParams(0, 0))
        root.addView(sessionPages(this, ::closeMenu) { pad.requestFocus() }, FrameLayout.LayoutParams(-1, -1))
        root.addView(epicPageNotice(glass, view) { menuOpen }, FrameLayout.LayoutParams(0, 0)) // a dialog window, like the menu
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
        closeMenu()
        Covers.back(this)
        if (SessionFlow.view.value == null) return finish()
        xView?.let { (it.parent as android.view.ViewGroup).removeView(it) } // nothing to draw any more
        xView = null
    }

    /** With all that is open in it. The layout editor closes by itself, see [SessionFlow.awaitEnd]. */
    private fun closeMenu() {
        menuOpen = false
        askStop = false
    }

    /** Stops Wine + wineserver, then the X server. The exit page follows, and what comes after it: [afterSession]. */
    private fun stopGame() {
        menuOpen = false
        val app = applicationContext
        SessionFlow.closing(byUser = true)
        // After the exit page is drawn: Wine closes its windows at once, and an empty screen would flash.
        window.decorView.postDelayed({ Thread({ ContainerManager.exitSession(app) }, "exit-session").start() }, 100)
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
                if (!isFinishing && !SessionFlow.covers) startActivity(TouchLayoutActivity.intent(this, ref, assign = true, GameSession.shortcutId, shot.path.takeIf { ok }))
            }
        }, "editor-shot").start()
    }

    /** Lets go of everything touch and pads hold, so nothing stays pressed in the game while this screen gets no input. */
    private fun releaseInput() {
        overlay?.releaseAll()
        GamepadBridge.clearInput()
        touchpad?.cancelFingers()
        BuiltinXServer.xServer?.run { injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT); injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT) } // of a mouse
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars() else {
            releaseInput()
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED) // see onKeyboard
        }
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
        if (fromEditor && padMissing()) android.widget.Toast.makeText(this, Lang.s(R.string.menu_pad_restart), android.widget.Toast.LENGTH_LONG).show()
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

/** What a Stop button outside of the game does: it asks first, then runs [onStop]. */
@Composable
internal fun askToStop(name: String?, onStop: () -> Unit): () -> Unit {
    var ask by remember { mutableStateOf(false) }
    if (ask) StopGameDialog(name ?: "Wine", { ask = false }, onStop)
    // While Windows files are made or updated, no game has progress to lose.
    return { if (ContainerManager.updating || ContainerManager.isSettingUp()) onStop() else ask = true }
}

/** [glass]: over a game, see [GameQuestion]. */
@Composable
internal fun StopGameDialog(name: String, onDismiss: () -> Unit, onStop: () -> Unit, glass: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val title = Lang.s(R.string.stop_title, name)
    val text = Lang.s(R.string.stop_about)
    if (glass) return GameQuestion(title, text, Lang.s(R.string.game_stop), { onDismiss(); onStop() }, Lang.s(R.string.common_cancel), onDismiss, cs.errorContainer, cs.onErrorContainer)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Stop, contentDescription = null, tint = cs.error) },
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onStop() }, colors = ButtonDefaults.textButtonColors(contentColor = cs.error)) { Text(Lang.s(R.string.game_stop)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Lang.s(R.string.common_cancel)) } }
    )
}
