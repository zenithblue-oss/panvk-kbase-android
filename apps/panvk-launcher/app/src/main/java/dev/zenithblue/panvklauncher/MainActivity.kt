package dev.zenithblue.panvklauncher

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import android.content.Context
import android.os.Build
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OldKeyLogs.clean(this)
        ComponentChoice.migrate(this) // before any component update, also one by the game loop
        // Firebase Test Lab game loop: the harness screen instead of the launcher (GameLoop.kt).
        if (GameLoop.isGameLoop(this, intent)) { startGameLoop(intent); return }
        if (debugPages(this, intent)) return
        handleUploadEndpointIntent(intent)
        val adb = isDebuggable(this)
        val autoprobe = adb && intent?.getBooleanExtra("autoprobe", false) == true
        // adb: am start -n dev.zenithblue.panvklauncher/.MainActivity --es run_exe /path/to/game.exe
        val autoRunExe = if (adb) intent?.getStringExtra("run_exe") else null
        ShortcutRequests.fromIntent(this, intent) // --es dev.zenithblue.panvklauncher.LAUNCH_SHORTCUT <id|name>
        DownloadsView.fromIntent(intent)
        val first = FirstStart.of(this, test = autoprobe || autoRunExe != null || ShortcutRequests.pending.value != null)
        setContent {
            var themeMode by remember { mutableStateOf(UiPrefs.theme(this@MainActivity)) }
            var dynamicColor by remember { mutableStateOf(UiPrefs.dynamic(this@MainActivity)) }
            PanvkTheme(mode = themeMode, dynamic = dynamicColor) {
                EdgeToEdge()
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    LauncherApp(
                        first = first,
                        autoprobe = autoprobe,
                        autoRunExe = autoRunExe,
                        themeMode = themeMode,
                        onThemeMode = { themeMode = it; UiPrefs.setTheme(this@MainActivity, it) },
                        dynamicColor = dynamicColor,
                        onDynamicColor = { dynamicColor = it; UiPrefs.setDynamic(this@MainActivity, it) }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (GameLoop.isGameLoop(this, intent)) { startGameLoop(intent); return }
        handleUploadEndpointIntent(intent)
        ShortcutRequests.fromIntent(this, intent)
        DownloadsView.fromIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        Covers.back(this)
        // Android's question about notifications comes with the first channel: here, not over a game and not in a start by adb.
        if (intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true && !FirstStart.asks(this)) {
            GameService.channel(this)
            if (!ContainerManager.isRunning() && GameSession.starts.get() == 0 && SessionFlow.view.value == null && ShortcutRequests.pending.value == null && !WhatsNew.shouldShow(this))
                lifecycleScope.launch { AppUpdate.check(this@MainActivity, manual = false) }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        ControllerSlots.pressed(event)
        return super.dispatchKeyEvent(event)
    }

    private fun startGameLoop(i: Intent) {
        SessionFlow.view.value = null // no page over the tests
        GameLoop.start(this, i)
        setContent { PanvkTheme(mode = "dark", dynamic = false) { GameLoopScreen() } }
    }

    private fun handleUploadEndpointIntent(intent: Intent?) {
        // Debug builds only (checked in DriverUpdate): --es updateAs 0.1.0-beta.15 makes an older release look newer.
        intent?.getStringExtra("updateAs")?.let { DriverUpdate.debugInstalledAs = it.ifEmpty { null } }
        if (isDebuggable(this)) intent?.getStringExtra("appUpdateAs")?.let { AppUpdate.debugInstalledAs = it.ifEmpty { null } } // the same for PanPlay itself: --es appUpdateAs 1.3.0
        if (isDebuggable(this) && intent?.hasExtra("uploadEndpoint") == true) {
            val extra = intent.getStringExtra("uploadEndpoint")
            if (extra.isNullOrEmpty()) {
                UploadPrefs.setStoredEndpoint(this, null)
            } else if (isValidUploadEndpoint(extra)) {
                UploadPrefs.setStoredEndpoint(this, extra)
            }
        }
    }
}

object StoragePromptState {
    var askedThisProcess = false
}

object StorageAccess {
    val legacyPerms = arrayOf(
        android.Manifest.permission.READ_EXTERNAL_STORAGE,
        android.Manifest.permission.WRITE_EXTERNAL_STORAGE
    )

    fun granted(ctx: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) try {
            android.os.Environment.isExternalStorageManager()
        } catch (_: IndexOutOfBoundsException) { false } // Android has no storage volume for us at this moment and does not expect it
        else legacyPerms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    /**
     * Android 9 and 10 answer a request without a dialog after "Don't ask again". They say so only by having no rationale, which is
     * also so before the first question: so not [before] the request, not [after] it, and [answers] with a no.
     */
    fun refusedForGood(before: Boolean, after: Boolean, answers: Map<String, Boolean>) = !before && !after && answers.containsValue(false)

    /** API 30+: open All files access settings; below: [legacy] runs the runtime-permission request. */
    fun request(ctx: Context, legacy: () -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { legacy(); return }
        val uri = android.net.Uri.parse("package:${ctx.packageName}")
        try {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri))
        } catch (_: Exception) {
            ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }
}

/** Asked before a start. [onSkip]: also offers "Start anyway". */
private class StartQuestion(val title: String, val text: String, val yes: String, val onYes: () -> Unit, val skip: String = Lang.s(R.string.common_start_anyway), val onSkip: (() -> Unit)? = null)

/** A start that needs a version which is not installed. [retry] gets the game as it is saved after the user's answer. */
private class BlockedStart(val sc: Shortcut?, val problems: List<ComponentChoice.Problem>, val retry: (Shortcut?) -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherApp(
    first: FirstStart,
    autoprobe: Boolean,
    autoRunExe: String? = null,
    themeMode: String = "dark",
    onThemeMode: (String) -> Unit = {},
    dynamicColor: Boolean = false,
    onDynamicColor: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(DownloadsView.open) { if (DownloadsView.open) SettingsView.close() } // the page is with the games
    LaunchedEffect(SettingsView.open) { if (SettingsView.open) GamesSearch.close() }
    var drivers by remember { mutableStateOf(DriverManager.getDrivers(context)) }
    var selectedDriverId by remember { mutableStateOf(DriverManager.getSelectedDriverId(context)) }

    val selectedDriver = remember(drivers, selectedDriverId) {
        DriverManager.getSelectedDriver(context, drivers)
    }

    var probeResult by remember { mutableStateOf<String?>(null) }
    var isProbing by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val driverUpdate = remember { DriverUpdate(context) }
    LaunchedEffect(first.open) { if (!first.open) driverUpdate.check(manual = false) }
    var installedComponents by remember { mutableStateOf(ContentManager.list(context)) }
    var isComponentBusy by remember { mutableStateOf(false) }
    var componentProgress by remember { mutableStateOf<(() -> String)?>(null) } // read at display, in the language of that moment
    var lastComputedSha256 by remember { mutableStateOf<String?>(null) }
    var busyEntryType by remember { mutableStateOf<String?>(null) }
    var componentError by remember { mutableStateOf<(() -> String)?>(null) }
    LaunchedEffect(ComponentInstall.task.revision) {
        installedComponents = withContext(Dispatchers.IO) { ContentManager.list(context) }
        drivers = DriverManager.getDrivers(context)
    }
    /** A start that was refused because a chosen version is missing. */
    var blocked by remember { mutableStateOf<BlockedStart?>(null) }
    var startError by remember { mutableStateOf<String?>(null) }
    val logs = remember { mutableStateListOf<String>() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var isWineRunning by remember { mutableStateOf(ContainerManager.isRunning()) }
    var runningName by remember { mutableStateOf<String?>(null) }
    var isSettingUp by remember { mutableStateOf(false) }
    var updateText by remember { mutableStateOf<String?>(null) }
    var noProton by remember { mutableStateOf(false) }
    var question by remember { mutableStateOf<StartQuestion?>(null) }
    var afterSteam by remember { mutableStateOf<(() -> Unit)?>(null) } // the start that waits for the files of Valve's client
    var isContainerSetup by remember { mutableStateOf(ContainerManager.isSetup(context)) }
    var recentExes by remember { mutableStateOf(ContainerManager.recentExes(context)) }

    fun addLogs(msgs: List<String>) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        logs.addAll(msgs.map { "[$time] $it" })
        if (logs.size > 2000) logs.removeRange(0, logs.size - 2000) // keep the last 2000 lines
    }
    fun addLog(msg: String) = addLogs(listOf(msg))

    // Wine output lines: queued off the UI thread, drained to logs at most every 250 ms.
    val pendingLogs = remember { java.util.concurrent.ConcurrentLinkedQueue<String>() }
    val logFlushQueued = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    fun postLog(line: String) {
        pendingLogs.add(line)
        if (logFlushQueued.compareAndSet(false, true)) mainHandler.postDelayed({
            logFlushQueued.set(false)
            val batch = ArrayList<String>()
            while (true) batch.add(pendingLogs.poll() ?: break)
            if (batch.isNotEmpty()) addLogs(batch)
        }, 250)
    }

    val hasProton = remember(installedComponents) {
        installedComponents.any { it.type == "Proton" && ContentManager.isComplete(it) }
    }
    val hasImagefs = remember(installedComponents) {
        installedComponents.any { it.type == "imagefs" && it.versionName == "bionic" }
    }

    LaunchedEffect(Unit) {
        while (true) {
            isWineRunning = ContainerManager.isRunning()
            updateText = ContainerManager.updateText?.text
            delay(500)
        }
    }

    /** Makes the container, or does with a damaged one what the user has chosen. Returns why it failed. */
    suspend fun setupContainer(fix: Fix, ours: Boolean = false): Throwable? {
        if (isSettingUp) return null
        isSettingUp = true
        try {
            // The app was closed and opened again meanwhile. A repair also needs components that are not just being replaced.
            while (ContainerManager.isSettingUp() || (fix != Fix.NONE && isComponentBusy)) kotlinx.coroutines.delay(1000)
            addLog("Setting up container...")
            val result = withContext(Dispatchers.IO) {
                ContainerManager.setup(context, fix, ours) { line ->
                    postLog(line)
                }
            }
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    addLog("Container setup complete.")
                } else {
                    addLog("Container setup failed: ${result.exceptionOrNull()?.message}")
                }
            }
            return result.exceptionOrNull()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // the activity is gone, not the set-up: the next activity goes on with it
        } catch (t: Throwable) {
            addLog("Container setup failed: ${t.message}")
            return t
        } finally {
            isSettingUp = false
            isContainerSetup = ContainerManager.isSetup(context)
        }
    }

    // The pages of the first start show a failure themselves, unless there is something to choose.
    if (!first.open || ((ContainerProblem.found?.state == ContainerCheck.State.DAMAGED || ContainerProblem.instead != null) && !first.running))
        ContainerProblemDialog(onFix = { fix, ours -> if (first.open) first.begin(fix, ours) else scope.launch { setupContainer(fix, ours) } })
    OldContainerDialog(ready = isContainerSetup && !isSettingUp && !first.open)

    LaunchedEffect(hasProton, hasImagefs) {
        if (!first.open && hasProton && hasImagefs && !ContainerManager.isSetup(context)) setupContainer(Fix.NONE)
    }

    /** Why Wine must not start and no component may be replaced or deleted now. */
    fun notIdle(): Words? = when {
        ContainerManager.updating -> ContainerManager.updateText ?: ContainerManager.UPDATING
        // Also when the app was opened again meanwhile, and while components unpack for the first setup.
        isSettingUp || ContainerManager.isSettingUp() || (isComponentBusy && !isContainerSetup) -> ContainerManager.WAIT
        isComponentBusy -> Words(R.string.start_components_busy)
        isWineRunning || GameSession.starts.get() > 0 || ContainerManager.isRunning() -> Words(R.string.common_busy)
        else -> null
    }

    /** False, with the reason of [notIdle] on screen. */
    fun wineIdle(): Boolean {
        val why = notIdle() ?: return true
        addLog(why.english)
        android.widget.Toast.makeText(context, why.text, android.widget.Toast.LENGTH_LONG).show()
        return false
    }

    /**
     * Lets the container follow its Proton, then calls [retry]: with true to start, with false when the update failed, so
     * that [canStart] asks at once. Any other reason not to start is shown. [page]: see [canStart].
     */
    fun updateThen(confirmed: Boolean, game: Map<String, String>, page: (() -> Int)?, retry: (Boolean) -> Unit) {
        if (!wineIdle()) return
        val id = page?.invoke()
        isWineRunning = true
        scope.launch(Dispatchers.IO) {
            val why = ContainerManager.followProton(context, game, confirmed) { postLog(it) }
            val failed = ContainerManager.updateFailed(context, game)
            mainHandler.post {
                isWineRunning = ContainerManager.isRunning()
                if (id != null && !SessionFlow.holds(id)) return@post // cancelled
                if (why == null) retry(!failed) else {
                    SessionFlow.drop()
                    addLog(why.message!!)
                    android.widget.Toast.makeText(context, why.text, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /**
     * [wineIdle], and the Proton of this start is ready. Else a dialog offers to install PanPlay's one, or asks what to do after
     * a failed update. [game]: the game's component versions. [retry] repeats the start; it gets the new [anyway],
     * true = start without the update and do not ask. [page]: opens the loading page of a game, and gives its [SessionView.id].
     */
    fun canStart(anyway: Boolean, game: Map<String, String>, page: (() -> Int)? = null, retry: (Boolean) -> Unit): Boolean {
        if (!wineIdle()) { SessionFlow.drop(); return false }
        noProton = ContainerManager.needsProton(context, game)
        if (noProton) { SessionFlow.drop(); return false }
        if (anyway) return true
        if (ContainerManager.updateFailed(context, game)) {
            SessionFlow.drop()
            question = StartQuestion(Lang.s(R.string.start_not_updated_title), ContainerManager.UPDATE_FAILED.text, Lang.s(R.string.common_try_again),
                onYes = { updateThen(true, game, page, retry) }, onSkip = { retry(true) })
            return false
        }
        if (!ContainerManager.updatePending(context, game)) return true
        updateThen(false, game, page, retry)
        return false
    }

    /**
     * Runs [start] when everything is installed that a start of [exe] uses, else asks; [retry] is the start with what the user
     * chose. Also asks before the first start with another Proton, because not everything comes along. [page]: see [canStart].
     */
    fun whenUsable(sc: Shortcut?, exe: String?, retry: (Shortcut?) -> Unit, page: (() -> Int)? = null, start: () -> Unit) {
        val id = page?.invoke()
        scope.launch {
            val opts = sc?.let { ShortcutStore.launchOptions(context, it) } ?: LaunchOptions()
            if (withContext(Dispatchers.IO) { ContainerManager.hasOwnUsers(context, opts.components) }) {
                if (id != null && !SessionFlow.holds(id)) return@launch // cancelled
                SessionFlow.drop()
                question = StartQuestion(Lang.s(R.string.start_own_users_title),
                    Lang.s(R.string.start_own_users_text, ProtonPrefix.USERS_FROM, Words(R.string.settings_title)),
                    Lang.s(R.string.start_own_users_move), onYes = {
                        scope.launch {
                            val why = withContext(Dispatchers.IO) { runCatching { ContainerManager.moveOwnUsers(context, opts.components) }.exceptionOrNull() }
                            if (why == null) whenUsable(sc, exe, retry, page, start) else {
                                addLog("The folder was not moved: ${why.message}")
                                android.widget.Toast.makeText(context, Lang.s(R.string.start_not_moved, why as? UserMessage ?: why.message), android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    })
                return@launch
            }
            val (problems, notice) = withContext(Dispatchers.IO) {
                ComponentChoice.problems(context, opts, exe?.let { ShortcutStore.findExeIn(it) ?: it }) to ContainerManager.newPrefixNotice(context, opts.components)
            }
            if (id != null && !SessionFlow.holds(id)) return@launch // cancelled
            if (problems.isNotEmpty() || notice != null) SessionFlow.drop()
            if (problems.isNotEmpty()) {
                problems.forEach { addLog(it.english) }
                blocked = BlockedStart(sc, problems, retry)
            } else if (notice != null) question = StartQuestion(Lang.s(R.string.start_new_proton_title), notice.text, Lang.s(R.string.start_continue), onYes = { if (wineIdle()) start() })
            else if (wineIdle()) start() else SessionFlow.drop() // asked again: something else may have started meanwhile
        }
    }

    fun startWineArgs(args: List<String>) {
        isWineRunning = true
        runningName = "wine " + args.joinToString(" ")
        scope.launch(Dispatchers.IO) {
            try {
                ContainerManager.run(context, args) { line ->
                    postLog(line)
                }
            } catch (t: Throwable) {
                mainHandler.post { addLog("Run error: ${t.message}") }
            } finally {
                mainHandler.post {
                    isWineRunning = ContainerManager.isRunning()
                    isContainerSetup = ContainerManager.isSetup(context)
                }
            }
        }
    }

    fun runWineArgs(args: List<String>, anyway: Boolean = false) {
        if (!canStart(anyway, emptyMap()) { runWineArgs(args, it) }) return
        whenUsable(null, null, { runWineArgs(args, anyway) }) { startWineArgs(args) }
    }

    fun startImportReg(uri: android.net.Uri) {
        isWineRunning = true
        runningName = "wine reg import"
        scope.launch(Dispatchers.IO) {
            val msg = try { ContainerManager.importReg(context, uri) { postLog(it) } } catch (t: Throwable) { Words(R.string.tools_reg_failed, t.message) }
            mainHandler.post {
                addLog(msg.english)
                android.widget.Toast.makeText(context, msg.text, android.widget.Toast.LENGTH_LONG).show()
                isWineRunning = ContainerManager.isRunning()
                isContainerSetup = ContainerManager.isSetup(context)
            }
        }
    }

    fun importReg(uri: android.net.Uri, anyway: Boolean = false) {
        if (!canStart(anyway, emptyMap()) { importReg(uri, it) }) return
        whenUsable(null, null, { importReg(uri, anyway) }) { startImportReg(uri) }
    }

    /** [window]: a game that needs Steam starts through Steam's normal window. */
    fun startWineExe(exePath: String, sc: Shortcut?, signIn: Boolean = true, window: Boolean = false) {
        sc?.let { BuiltinTests.driverWarning(it, DriverManager.chosen(context, drivers, it.driver) ?: selectedDriver) }?.let {
            addLog(it.english)
            android.widget.Toast.makeText(context, it.text, android.widget.Toast.LENGTH_LONG).show()
        }
        isWineRunning = true
        question = null // of an earlier start
        val name = sc?.name ?: File(exePath).nameWithoutExtension
        runningName = name
        val session = SessionFlow.begin(name, sc)
        SessionFlow.started(session)
        scope.launch(Dispatchers.IO) {
            GameSession.starts.incrementAndGet()
            val startMs = System.currentTimeMillis()
            val launcherLog = StringBuffer()
            var launched = false
            var refused = false
            var lastLine = ""
            var why: String? = null // a start that never got to Wine has failed
            var steam: Pair<String, LaunchOptions>? = null
            var hostState: Pair<SteamHost.State, String>? = null
            var hostHangs = false
            val noReport = SteamClient.isSteam(exePath) || SteamStart.needsSteam(context, exePath) // the logs can name the account: never a session report
            val gaming = PerfRecorder.gamingMode(context) || noReport // skips session report; wine run log still written
            try {
                // PanVK drives Mali kbase only; warn (not block, an imported driver may differ) when no Mali node exists.
                if (!hasMali()) {
                    val w = Lang.en(R.string.start_no_mali)
                    launcherLog.append(w).append('\n')
                    mainHandler.post { addLog(w); android.widget.Toast.makeText(context, Lang.s(R.string.start_no_mali), android.widget.Toast.LENGTH_LONG).show() }
                }
                // Controller mapping (shortcut file, exe preset or default) must be set before Wine/X server start.
                ControllerInput.config = ControllerConfig.resolve(context, sc?.id, exePath)
                ControllerInput.layout = TouchLayouts.resolve(context, sc?.id)
                GameSession.set(sc, exePath)
                ContainerManager.addRecent(context, exePath)
                mainHandler.post {
                    recentExes = ContainerManager.recentExes(context)
                }
                if (sc != null) {
                    // Shortcut: per-game resolution (global display pref), lastPlayed, args/env/driver via LaunchOptions.
                    // Game's own size applies to this run only; the saved default stays as it is.
                    DisplayServer.launchOverride = sc.resolution.takeIf { Resolution.parse(it) != null }
                    if (!BuiltinTests.isBuiltin(sc)) ShortcutStore.save(context, sc.copy(lastPlayed = System.currentTimeMillis()))
                    mainHandler.post { addLog("Launch shortcut '${sc.name}' (${sc.id})") }
                }
                val options = (sc?.let { ShortcutStore.launchOptions(context, it) } ?: LaunchOptions()).let { if (window) it.copy(env = it.env + (SteamHost.WAY to SteamHost.WINDOW)) else it }
                if (signIn) steam = SteamStart.prepare(context, exePath, options) { postLog(it) }
                if (!SessionFlow.stopped) {
                    launched = true
                    PerfRecorder.start(context, sc, exePath)
                    // The program ends by itself when Steam does not answer. This is for a Wine that hangs before it runs.
                    val watch = if (steam != null) scope.launch(Dispatchers.IO) {
                        SessionFlow.view.first { it?.load == LoadStep.STEAM }
                        delay(210_000) // more than both limits of the program together
                        if (hostState?.first.let { it == null || it < SteamHost.State.READY }) { hostHangs = true; ContainerManager.stop(context) }
                    } else null
                    try { ContainerManager.runExe(context, steam?.first ?: exePath, { line ->
                        SteamHost.state(line)?.let {
                            hostState = it
                            if (it.first == SteamHost.State.SIGNING_IN) SessionFlow.step(LoadStep.SIGN_IN)
                            if (it.first == SteamHost.State.READY) SessionFlow.step(LoadStep.GAME)
                        }
                        if (!gaming) launcherLog.append(line).append('\n')
                        lastLine = line
                        postLog(line)
                    }, (steam?.second ?: options).copy(signIn = signIn)) } finally { watch?.cancel() }
                    why = ContainerManager.refused?.text
                }
            } catch (e: SignInNeeded) {
                refused = true
                mainHandler.post {
                    question = StartQuestion(Lang.s(R.string.start_epic_title),
                        "${e.text}\n\n${Lang.s(R.string.start_epic_text)}",
                        Lang.s(if (e.signedOut) R.string.stores_sign_in else R.string.common_try_again),
                        onYes = { if (e.signedOut) context.startActivity(Intent(context, EpicApi.signInPage)) else if (wineIdle()) startWineExe(exePath, sc) },
                        onSkip = { if (wineIdle()) startWineExe(exePath, sc, signIn = false) })
                }
            } catch (e: SteamNeeded) {
                refused = true
                mainHandler.post {
                    val again = { if (wineIdle()) startWineExe(exePath, sc) }
                    question = when (e.need) {
                        SteamNeeded.Need.ANSWER -> StartQuestion(SteamHost.TITLE, SteamHost.QUESTION, Lang.s(R.string.steam_host_allow),
                            onYes = { SteamHost.answer(context, true); again() }, skip = Lang.s(R.string.common_not_now), onSkip = { SteamHost.answer(context, false); again() })
                        SteamNeeded.Need.SIGN_IN -> StartQuestion(Lang.s(R.string.start_steam_title), e.text, Lang.s(R.string.stores_sign_in),
                            onYes = { context.startActivity(Intent(context, SteamApi.signInPage)) })
                        SteamNeeded.Need.ONLINE -> StartQuestion(Lang.s(R.string.start_offline_title), e.text, Lang.s(R.string.common_try_again), onYes = again)
                        SteamNeeded.Need.INSTALL -> StartQuestion(Lang.s(R.string.start_steam_title), e.text, Lang.s(R.string.start_continue),
                            onYes = { SteamClient.load(context); afterSteam = again })
                        SteamNeeded.Need.START -> StartQuestion(Lang.s(R.string.start_steam_title), e.text, Lang.s(R.string.start_steam_button), onYes = {
                            scope.launch { withContext(Dispatchers.IO) { SteamClient.entry(context) }?.let { if (wineIdle()) startWineExe(it.exe, it) } }
                        }, onSkip = { if (wineIdle()) startWineExe(exePath, sc, signIn = false) })
                    }
                }
            } catch (t: Throwable) {
                launcherLog.append("Run error: ${t.message}\n")
                why = (t as? UserMessage)?.text ?: t.message ?: "$t"
                mainHandler.post { addLog("Run error: ${t.message}") }
            } finally {
                val endMs = System.currentTimeMillis() // the next line can take some seconds
                PerfRecorder.finish(context)
                DisplayServer.launchOverride = null
                GameSession.starts.decrementAndGet() // after what the next start sets again
                // The time, and the render API the run really used (DXVK/vkd3d logs, GL loads), shown on the page of the game.
                if (sc != null && launched && !refused && !BuiltinTests.isBuiltin(sc)) ShortcutStore.find(context, sc.id)?.let {
                    ShortcutStore.save(context, it.copy(lastApi = ContainerManager.lastUsedApi.ifEmpty { it.lastApi }, playSec = it.playSec + (endMs - startMs) / 1000))
                }
                mainHandler.post {
                    isWineRunning = ContainerManager.isRunning()
                    isContainerSetup = ContainerManager.isSetup(context)
                }
                UploadLogs.bifrostFromLogcat()?.let { m -> mainHandler.post { addLog(m); android.widget.Toast.makeText(context, Lang.s(R.string.gpu_bifrost), android.widget.Toast.LENGTH_LONG).show() } }
                // Game returned (exit, crash or driver failure): what the exit page does now.
                val app = context.applicationContext
                val collect = { SessionLogs.collect(app, sc, exePath, startMs, launcherLog.toString(), launched, endMs) }
                val run = ContainerManager.lastRun?.takeIf { it.startMs >= startMs - 1000 && "wineboot" !in it.command } // that one only updates the Windows files
                val checks = if (sc != null && BuiltinTests.isBuiltin(sc)) run?.let { r -> runCatching { BuiltinTests.checks(r.logFile.readText()) }.getOrNull() } else null
                val bySteam = steam?.first ?: exePath
                val host = File(bySteam).name == SteamHost.EXE
                val problem = if (host && run != null && (hostHangs || !SessionFlow.stopped)) SteamHost.problem(if (hostHangs) SteamHost.State.FAILED to "timeout" else hostState) else null
                if (problem != null) {
                    refused = true
                    mainHandler.post {
                        question = StartQuestion(Lang.s(R.string.start_failed_title), problem.text, problem.repair.label, onYes = {
                            when (problem.repair) {
                                SteamHost.Repair.SIGN_IN -> context.startActivity(Intent(context, SteamApi.signInPage))
                                SteamHost.Repair.AGAIN -> if (wineIdle()) startWineExe(exePath, sc)
                                SteamHost.Repair.WINDOW -> if (wineIdle()) startWineExe(exePath, sc, window = true) // only this time: the page of the game has the lasting choice
                            }
                        })
                    }
                }
                val closed = if (!host && !SessionFlow.stopped && run != null && File(bySteam.replace('\\', '/')).name.equals("steam.exe", true)) SteamStart.closed((endMs - run.startMs) / 1000) else null
                val result = if (closed != null) RunResult(Lang.s(R.string.start_steam_closed_title), closed, bad = true) else plainResult(run != null, run?.deviceLost == true, SessionFlow.stopped, run?.exit?.takeIf { it != Int.MIN_VALUE },
                    checks.orEmpty(), why ?: lastLine.ifEmpty { null }?.let { Lang.s(R.string.run_last_line, it) }.orEmpty(), run?.crash(endMs).orEmpty(), run?.missing().orEmpty())
                val silent = refused || ContainerProblem.open || GameService.swiped // not over the dialog
                when (afterSession(!gaming, silent, SessionFlow.stopped, run != null, result.bad)) {
                    AfterSession.BACK -> SessionFlow.clear(session)
                    AfterSession.RESULT -> SessionFlow.result(
                        session, if (noReport) result.copy(detail = result.detail + "\n" + Lang.s(R.string.start_steam_no_logs)) else result,
                        collect.takeIf { !noReport }
                    )
                    AfterSession.LOGS -> try {
                        SessionFlow.saving(session)
                        val dir = collect()
                        mainHandler.post {
                            val count = GameSession.count.value // read first: a start from here on closes the page
                            if (SessionFlow.holds(session) && logsMayOpen(GameSession.starts.get(), ContainerManager.isRunning() && !ContainerManager.isSettingUp()))
                                SessionFlow.openLogs(session, dir.name, count)
                            else { SessionFlow.clear(session); addLog("Saved the session logs ${dir.name}.") }
                        }
                    } catch (t: Throwable) {
                        if (result.bad) SessionFlow.result(session, result, null) else SessionFlow.clear(session)
                        mainHandler.post { addLog("Session logs failed: $t") }
                    }
                }
            }
        }
    }

    fun runWineExe(exePath: String, sc: Shortcut? = null, anyway: Boolean = false) {
        val page = { SessionFlow.begin(sc?.name ?: File(exePath).nameWithoutExtension, sc) }
        if (!canStart(anyway, sc?.components ?: emptyMap(), page) { runWineExe(exePath, sc, it) }) return
        whenUsable(sc, exePath, { runWineExe(exePath, it, anyway) }, page) { startWineExe(exePath, sc) }
    }

    fun startExplorer() {
        isWineRunning = true
        runningName = "Wine Explorer"
        GameSession.set(null, "Wine Explorer")
        scope.launch(Dispatchers.IO) {
            try {
                ContainerManager.runExplorer(context) { line ->
                    postLog(line)
                }
            } catch (t: Throwable) {
                mainHandler.post { addLog("Explorer run error: ${t.message}") }
            } finally {
                mainHandler.post {
                    isWineRunning = ContainerManager.isRunning()
                    isContainerSetup = ContainerManager.isSetup(context)
                }
            }
        }
    }

    fun runExplorer(anyway: Boolean = false) {
        if (!canStart(anyway, emptyMap()) { runExplorer(it) }) return
        whenUsable(null, null, { runExplorer(anyway) }) { startExplorer() }
    }

    fun stopWine() {
        scope.launch(Dispatchers.IO) {
            try {
                mainHandler.post { addLog("Stopping Wine...") }
                ContainerManager.stop(context)
                mainHandler.post { addLog("Wine stopped.") }
            } catch (t: Throwable) {
                mainHandler.post { addLog("Stop error: ${t.message}") }
            } finally {
                mainHandler.post {
                    isWineRunning = ContainerManager.isRunning()
                }
            }
        }
    }

    var isDxvkEnabled by remember { mutableStateOf(ContainerManager.isDxvkEnabled(context)) }

    var isVkd3dEnabled by remember { mutableStateOf(ContainerManager.isVkd3dEnabled(context)) }

    fun toggleVkd3d(enabled: Boolean) {
        scope.launch(Dispatchers.IO) {
            val err = ContainerManager.setVkd3dEnabled(context, enabled)
            withContext(Dispatchers.Main) {
                isVkd3dEnabled = ContainerManager.isVkd3dEnabled(context)
                addLog(if (err != null) "vkd3d-proton error: $err" else "vkd3d-proton ${if (enabled) "enabled" else "disabled"}")
            }
        }
    }

    fun toggleDxvk(enabled: Boolean) {
        scope.launch(Dispatchers.IO) {
            val err = ContainerManager.setDxvkEnabled(context, enabled)
            withContext(Dispatchers.Main) {
                isDxvkEnabled = ContainerManager.isDxvkEnabled(context)
                if (err != null) {
                    addLog("DXVK error: $err")
                } else {
                    addLog("DXVK ${if (enabled) "enabled" else "disabled"}")
                }
            }
        }
    }

    var displayRev by remember { mutableStateOf(0) }
    val builtinDisplay = displayRev.let { DisplayServer.mode(context) == DisplayServer.Mode.BUILTIN }
    val displayRes = displayRev.let { DisplayServer.resolution(context) }
    val displayShm = displayRev.let { DisplayServer.useShm(context) }

    fun openScreen() {
        val intent = Intent(context, ScreenActivity::class.java)
        context.startActivity(intent)
    }

    val exePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                mainHandler.post { addLog("Importing URI: $uri...") }
                val resolvedPath = ContainerManager.importUri(context, uri)
                if (resolvedPath != null) {
                    mainHandler.post { addLog("Imported: $resolvedPath") }
                    withContext(Dispatchers.Main) {
                        runWineExe(resolvedPath)
                    }
                } else {
                    mainHandler.post { addLog("Failed to import URI: $uri. ${ContainerManager.IMPORT_FAIL_MSG.english}") }
                }
            }
        }
    }

    var pendingStoragePath by rememberSaveable { mutableStateOf<String?>(null) }
    var showStorageDialog by rememberSaveable { mutableStateOf(false) }
    lateinit var resumePending: () -> Unit
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { resumePending() }
    resumePending = {
        val path = pendingStoragePath
        pendingStoragePath = null
        if (path != null) {
            if (path == "__PICK__") {
                exePickerLauncher.launch(arrayOf("*/*"))
            } else if (path.startsWith("__SC__:")) {
                ShortcutStore.find(context, path.removePrefix("__SC__:"))?.let {
                    runWineExe(ShortcutStore.resolveExe(context, it.exe, it.components), it)
                }
            } else {
                runWineExe(path)
            }
        }
    }

    fun hasStoragePermission(): Boolean = StorageAccess.granted(context)

    fun launchExePickerWithPermission() {
        if (hasStoragePermission()) {
            exePickerLauncher.launch(arrayOf("*/*"))
        } else {
            pendingStoragePath = "__PICK__"
            showStorageDialog = true
        }
    }

    // Startup prompt (once per app open) + re-check when returning from Settings.
    LaunchedEffect(Unit) {
        if (!first.open && !StoragePromptState.askedThisProcess && !StorageAccess.granted(context) && !FirstStart.finished(context)) {
            StoragePromptState.askedThisProcess = true
            showStorageDialog = true
        }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME && StorageAccess.granted(context)) {
                showStorageDialog = false
                if (pendingStoragePath != null) resumePending()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    if (showStorageDialog) {
        AlertDialog(
            onDismissRequest = { showStorageDialog = false; pendingStoragePath = null },
            title = { Text(Lang.s(R.string.start_storage_title)) },
            text = { Text(Lang.s(R.string.start_storage_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showStorageDialog = false
                    StorageAccess.request(context) { storagePermissionLauncher.launch(StorageAccess.legacyPerms) }
                }) { Text(Lang.s(R.string.start_storage_grant)) }
            },
            dismissButton = {
                TextButton(onClick = { showStorageDialog = false; pendingStoragePath = null }) { Text(Lang.s(R.string.common_not_now)) }
            }
        )
    }
    if (!first.open) WhatsNewDialog(enabled = !showStorageDialog)

    fun runExeWithPermission(path: String, sc: Shortcut? = null, anyway: Boolean = false) {
        val appFiles = context.filesDir.absolutePath
        val appData = context.applicationInfo.dataDir
        val privatePath = path.startsWith("$appFiles/") || path.startsWith("$appData/")
        if (privatePath || hasStoragePermission()) {
            runWineExe(path, sc, anyway)
        } else {
            pendingStoragePath = if (sc != null) "__SC__:${sc.id}" else path
            showStorageDialog = true
        }
    }

    fun runProbe(driver: Driver) {
        if (isProbing) return
        isProbing = true
        scope.launch {
            try {
                addLog("Probing driver: ${driver.name} (${driver.libPath})")
                val result = try {
                    withContext(Dispatchers.IO) {
                        Native.probe(driver.libPath)
                    }
                } catch (t: Throwable) {
                    "FAIL exception: ${t}"
                }
                val bifrost = if (result.startsWith("FAIL")) withContext(Dispatchers.IO) { UploadLogs.bifrostFromLogcat() } else null
                probeResult = if (bifrost != null) "${Lang.s(R.string.gpu_bifrost)}\n\n$result" else result
                addLog("Probe (${driver.name}):\n${if (bifrost != null) "$bifrost\n\n$result" else result}")
                Log.i("PanVKLauncher", result)
            } finally {
                isProbing = false
            }
        }
    }

    // Auto-probe when launched with intent extra autoprobe=true
    var autoprobeTriggered by remember { mutableStateOf(false) }
    LaunchedEffect(autoprobe) {
        if (autoprobe && !autoprobeTriggered) {
            autoprobeTriggered = true
            runProbe(selectedDriver)
        }
    }

    var autoRunTriggered by remember { mutableStateOf(false) }
    LaunchedEffect(autoRunExe, isContainerSetup, isComponentBusy) {
        if (autoRunExe != null && !autoRunTriggered && isContainerSetup && !isWineRunning && !isComponentBusy) {
            autoRunTriggered = true
            runWineExe(autoRunExe, anyway = true) // perhaps nobody is there to answer
        }
    }

    fun runShortcut(sc: Shortcut, anyway: Boolean = false) = runExeWithPermission(ShortcutStore.resolveExe(context, sc.exe, sc.components), sc, anyway)

    // adb / script: LAUNCH_SHORTCUT intent extra (debug builds). Waits for container setup + idle Wine.
    val shortcutReq = ShortcutRequests.pending.value
    LaunchedEffect(shortcutReq, isContainerSetup, isSettingUp, isComponentBusy, first.open) {
        if (!first.open && shortcutReq != null && isContainerSetup && !isSettingUp && !isComponentBusy) {
            ShortcutRequests.pending.value = null
            val sc = ShortcutStore.find(context, shortcutReq)
            if (sc == null) addLog("Shortcut not found: $shortcutReq")
            else if (ContainerManager.isRunning()) addLog("Wine busy, not launching '${sc.name}' (stop it first)")
            else runShortcut(sc, anyway = true)
        }
    }

    // .reg has no reliable MIME type across providers; isRegFile checks the header instead.
    val regLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importReg(uri)
    }

    /** Makes [id] the driver for all games, unless a game runs. */
    fun selectDriver(id: String): Boolean {
        val ok = ContainerManager.whenIdle(context.filesDir) { DriverManager.setSelectedDriverId(context, id) } != null
        if (ok) selectedDriverId = DriverManager.getSelectedDriverId(context)
        else android.widget.Toast.makeText(context, BUSY_TEXT, android.widget.Toast.LENGTH_LONG).show()
        return ok
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importing = true
            scope.launch {
                try {
                    addLog("Importing package from $uri...")
                    val result = DriverManager.importDriver(context, uri)
                    result.onSuccess { imported ->
                        drivers = DriverManager.getDrivers(context)
                        selectDriver(imported.id)
                        addLog("Imported driver: ${imported.name} (${imported.version})")
                    }.onFailure { err ->
                        addLog("Import failed: ${err.message}")
                    }
                } finally {
                    importing = false
                }
            }
        }
    }

    val componentImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (isComponentBusy || uri == null) return@rememberLauncherForActivityResult
        isComponentBusy = true
        componentProgress = { Lang.s(R.string.component_copying) }
        scope.launch {
            try {
                addLog("Copying local .wcp from $uri...")
                val copyResult = ContentManager.copyFromUri(context, uri)
                copyResult.onSuccess { (file, sha256) ->
                    lastComputedSha256 = sha256
                    addLog("Local file copied: ${file.name}")
                    addLog("UNVERIFIED sha256=$sha256")
                    addLog("Installing component...")
                    componentProgress = { Lang.s(R.string.component_installing) }
                    try {
                        val installResult = ContentManager.install(context, file)
                        installResult.onSuccess { installed ->
                            val updatedList = withContext(Dispatchers.IO) {
                                ContentManager.list(context)
                            }
                            installedComponents = updatedList
                            addLog("Installed component: ${installed.type}/${installed.versionName}")
                        }.onFailure { err ->
                            addLog("Installation failed: ${err.message}")
                        }
                    } finally {
                        file.delete()
                    }
                }.onFailure { err ->
                    addLog("Copy failed: ${err.message}")
                }
            } finally {
                isComponentBusy = false
                componentProgress = null
            }
        }
    }

    /** Installs [st] from the APK when bundled, else downloads it. Caller holds isComponentBusy. [onPart]: percent of a bundled one. */
    suspend fun installEntry(st: ComponentState, onPart: (Int) -> Unit = {}) {
        val entry = st.entry
        busyEntryType = entry.type
        componentError = null
        // Broken install of the same version must be removed first (install refuses an existing dir).
        withContext(Dispatchers.IO) { ContentManager.broken(st.installed).forEach { ContentManager.delete(context, it) } }
        val asset = ContentManager.bundledAsset(context, entry)
        val installResult = if (asset != null) {
            addLog("Installing bundled ${entry.name}...")
            componentProgress = { Lang.s(R.string.component_installing_bundled, Words(entry.titleId)) }
            ContentManager.installAsset(context, asset, rootfs = (entry.type == "imagefs")) { pct ->
                onPart(pct)
                mainHandler.post { componentProgress = { Lang.s(R.string.component_installing_bundled_part, Words(entry.titleId), pct) } }
            }
        } else {
            if (entry.url.isEmpty()) {
                addLog(Lang.en(R.string.component_only_in_apk, Words(entry.titleId)))
                componentError = { Lang.s(R.string.component_only_in_apk, Words(entry.titleId)) }
                return
            }
            addLog("Downloading ${entry.name}...")
            componentProgress = { Lang.s(R.string.downloads_loading) }
            var total = -1L
            val (file, sha256) = ContentManager.download(
                context = context,
                url = entry.url,
                expectedSha256 = entry.sha256,
                onProgress = { bytes ->
                    componentProgress = { if (total > 0) Lang.s(R.string.component_downloading_of, size(bytes, true), size(total, true)) else Lang.s(R.string.component_downloading, size(bytes, true)) }
                },
                onSize = { total = it }
            ).getOrElse { err ->
                componentError = { downloadError(err) }
                addLog("Download failed: ${err.message}")
                return
            }
            lastComputedSha256 = sha256
            addLog(if (entry.sha256 != null) "SHA-256 (verified): $sha256" else "UNVERIFIED sha256=$sha256")
            addLog("Installing ${entry.name}...")
            componentProgress = { Lang.s(R.string.component_installing) }
            try {
                ContentManager.install(context, file, rootfs = (entry.type == "imagefs"))
            } finally {
                file.delete()
            }
        }
        installResult.onSuccess { installed ->
            val updatedList = withContext(Dispatchers.IO) {
                // Update: new version is in place, drop PanPlay's older builds that no game and no setting names.
                if (installed.type != "Proton")
                    ContentManager.superseded(st.installed, installed, "", ComponentChoice.usedVersions(context, installed.type)).forEach { ContentManager.delete(context, it) }
                if (installed.type == "Proton") ContainerManager.updateProton(context) { postLog(it) }
                ContentManager.list(context)
            }
            installedComponents = updatedList
            addLog("Installed component: ${installed.type}/${installed.versionName}")
        }.onFailure { err ->
            componentError = { Lang.s(R.string.component_install_failed, err as? UserMessage ?: err.message) }
            addLog("Installation failed: ${err.message}")
        }
    }

    fun downloadComponent(st: ComponentState) {
        if (!wineIdle()) return
        isComponentBusy = true
        scope.launch {
            try {
                installEntry(st)
            } finally {
                isWineRunning = ContainerManager.isRunning()
                isComponentBusy = false
                busyEntryType = null
                componentProgress = null
            }
        }
    }

    /**
     * First start after each install/update: unpack bundled components that are missing, broken or older.
     * Once per APK install, so a component the user removes stays removed until the next update.
     */
    suspend fun unpackBundled() {
        val prefs = context.getSharedPreferences("components", Context.MODE_PRIVATE)
        val stamp = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        if (prefs.getLong("bundledInstalledFor", 0L) == stamp || isComponentBusy) return
        // A game that an intent started keeps its components until it ends.
        while (isWineRunning || isSettingUp || ContainerManager.isRunning()) delay(500)
        if (isComponentBusy) return
        isComponentBusy = true
        var failed: (() -> String)? = null
        val clean = try {
            FirstStart.unpacking.withLock { // the activity before this one may still unpack
                val todo = if (prefs.getLong("bundledInstalledFor", 0L) == -stamp) emptyList() else withContext(Dispatchers.IO) { ContentManager.toUnpack(context) }
                if (todo.isNotEmpty() && !first.open) SettingsView.show(SettingsTab.COMPONENTS)
                val space = withContext(Dispatchers.IO) { ContentManager.space(context, todo) }
                if (todo.isNotEmpty() && space.short) {
                    addLog("Bundled components not installed: ${Lang.en(R.string.common_no_space_to_install, space.needText, space.freeText)}")
                    failed = { Lang.s(R.string.common_no_space_to_install, space.needText, space.freeText) }
                } else {
                    val bytes = ContentManager.CATALOG.associateWith { ContentManager.bundledSize(context, it) }
                    val all = bytes.values.sum().coerceAtLeast(1)
                    var done = all - todo.sumOf { bytes.getValue(it.entry) }
                    first.unpacked = done.toFloat() / all
                    for (st in todo) {
                        val size = bytes.getValue(st.entry)
                        first.part = Words(st.entry.titleId)
                        installEntry(st) { pct -> first.unpacked = (done + size * pct / 100f) / all }
                        done += size
                        failed = failed ?: componentError // the next component would clear it
                        if (first.open && failed != null) break
                    }
                }
            }
            // Also without anything to install: the app may have been killed before the old Proton was deleted.
            withContext(Dispatchers.IO) { ContainerManager.updateProton(context) { postLog(it) } }
        } finally {
            isWineRunning = ContainerManager.isRunning() // the poll is late, and a waiting intent starts as soon as this is over
            isComponentBusy = false
            busyEntryType = null
            componentProgress = null
        }
        installedComponents = ContentManager.list(context)
        componentError = failed
        // Negative: all is installed, only the Proton update is not finished. Then nothing the user removed comes back.
        if (failed == null) prefs.edit().putLong("bundledInstalledFor", if (clean) stamp else -stamp).apply()
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            ContentManager.staging(context.filesDir) // deletes what a killed app left there
            HttpLoad.cleanUp(context.cacheDir)
            ContentManager.list(context).forEach { ContentManager.ours(it) } // hashes files once, so that canStart need not
        }
        snapshotFlow { first.open }.first { !it } // an update of the app can come while its pages are open
        if (first.failed == null) unpackBundled() // else the person has just seen why it does not work: again at the next start
    }

    // The set-up of a new installation: first all components, then the container.
    LaunchedEffect(first.running) {
        if (!first.running) return@LaunchedEffect
        unpackBundled()
        componentError?.let { why -> componentError = null; first.fail(why); return@LaunchedEffect }
        first.unpacked = 1f
        val why = setupContainer(first.fix.first, first.fix.second)
        if (ContainerManager.isSetup(context)) first.succeeded()
        else first.fail { (why as? UserMessage)?.text ?: why?.message.orEmpty() }
    }

    fun deleteComponent(c: InstalledContent) {
        if (!wineIdle()) return
        isComponentBusy = true
        scope.launch {
            try {
                val label = "${c.type}/${c.versionName}"
                val (deleted, updatedList) = withContext(Dispatchers.IO) {
                    val deleted = ContentManager.delete(context, c)
                    val list = ContentManager.list(context)
                    Pair(deleted, list)
                }
                installedComponents = updatedList
                isContainerSetup = ContainerManager.isSetup(context)
                if (deleted) {
                    addLog("Deleted component: $label")
                } else {
                    addLog("Not deleted: $label. A Windows program may still be running.")
                }
            } finally {
                isComponentBusy = false
            }
        }
    }

    question?.let { q ->
        QuestionDialog(q.title, q.text, q.yes, q.onYes, q.skip, q.onSkip) { question = null }
    }

    afterSteam?.let { start ->
        val task = SteamClient.task
        LaunchedEffect(task.progress == null) {
            if (task.progress != null) return@LaunchedEffect
            afterSteam = null
            val there = withContext(Dispatchers.IO) { SteamClient.installed(context)?.parentFile?.let { SteamClient.complete(it) } == true }
            if (there) start()
            else task.error?.let { why -> task.error = null; question = StartQuestion(Lang.s(R.string.start_steam_files_title), why, Lang.s(R.string.common_try_again), onYes = { SteamClient.load(context); afterSteam = start }) }
        }
        AlertDialog(
            onDismissRequest = {},
            title = { Text(Lang.s(R.string.start_steam_ready_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(task.progress?.first.orEmpty() + "\n" + Lang.s(R.string.start_steam_ready_text))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = { afterSteam = null; SteamClient.cancel(context) }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }

    if (noProton) AlertDialog(
        onDismissRequest = { noProton = false },
        title = { Text(Lang.s(R.string.start_no_wine_title)) },
        text = { Text(Lang.s(R.string.start_no_wine_text, Words(R.string.settings_title), Words(R.string.settings_tab_components))) },
        confirmButton = {
            TextButton(onClick = {
                noProton = false
                SettingsView.show(SettingsTab.COMPONENTS)
                downloadComponent(ContentManager.stateFor(ContentManager.CATALOG.first { it.type == "Proton" }, ContentManager.list(context)))
            }) { Text(Lang.s(R.string.req_install)) }
        },
        dismissButton = { TextButton(onClick = { noProton = false }) { Text(Lang.s(R.string.common_not_now)) } }
    )

    blocked?.let { b ->
        ComponentProblemDialog(b.problems, onDismiss = { blocked = null }, onUse = { picks ->
            blocked = null
            if (wineIdle()) scope.launch {
                isComponentBusy = true
                componentError = null
                val game = try {
                    // The user may have removed PanPlay's build: put it back first, from the APK or from its download.
                    for (type in b.problems.map { it.type }.distinct().filter { (picks[it] ?: ComponentChoice.OWN) == ComponentChoice.OWN }) {
                        val entry = ContentManager.CATALOG.firstOrNull { it.type == type } ?: continue
                        val st = ContentManager.stateFor(entry, withContext(Dispatchers.IO) { ContentManager.list(context) })
                        if (st.status == ComponentStatus.NotInstalled || st.status == ComponentStatus.Incomplete) installEntry(st)
                    }
                    withContext(Dispatchers.IO) { ComponentChoice.replace(context, b.sc, b.problems, picks) }
                } catch (e: UserMessage) {
                    // No start without our build: the DLLs of the missing version may still be in the prefix.
                    startError = listOfNotNull(e.text, componentError?.invoke()).joinToString("\n\n")
                    return@launch
                } finally {
                    isComponentBusy = false
                    busyEntryType = null
                    componentProgress = null
                }
                selectedDriverId = DriverManager.getSelectedDriverId(context)
                componentChoiceRev.intValue++
                b.retry(game)
            }
        })
    }

    startError?.let {
        AlertDialog(
            onDismissRequest = { startError = null },
            title = { Text(Lang.s(R.string.start_not_started)) },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { startError = null }) { Text(Lang.s(R.string.common_ok)) } }
        )
    }

    val wineBusy = isWineRunning || isSettingUp
    val running = if (isSettingUp) Lang.s(R.string.wine_setting_up_name) else updateText ?: runningName ?: GameSession.name.ifEmpty { null } // this activity may be newer than the game
    val wineReady = !isWineRunning && !isSettingUp && isContainerSetup
    var mango by remember { mutableStateOf(false) }

    /** What the card of a settings page says. Null: its description. */
    @Composable
    fun stateOf(id: String): String? = when (id) {
        "language" -> Lang.ALL.first { it.tag == Lang.tag }.name.let { if (Lang.choice.isEmpty()) Lang.s(R.string.settings_language_phone, it) else it }
        "audio" -> GameAudio.drivers.first { it.first == GameAudio.defaultDriver(context) }.second
        "overlay" -> Lang.s(when (OverlayPrefs.haptics(context)) {
            "off" -> R.string.settings_state_overlay_off
            "strong" -> R.string.settings_state_overlay_strong
            else -> R.string.settings_state_overlay_light
        }, (OverlayPrefs.opacity(context) * 100).toInt(), (OverlayPrefs.size(context) * 100).toInt())
        "layouts" -> remember(Lang.tag) { TouchLayouts.options(context, null).toMap()[TouchLayouts.assignment(context, null)] }?.let { Lang.s(R.string.settings_state_layout, it) }
        "configs" -> remember { ControllerLibrary.user(context).size }.let { if (it == 0) Lang.s(R.string.settings_state_configs_none) else Lang.q(R.plurals.settings_state_configs, it, it) }
        "display" -> displayRev.let { DisplayServer.status(context) }.replaceFirstChar { it.titlecase(Lang.dates) }
        "gpu" -> ShownGpu.choice(ShownGpu.card(context), ShownGpu.memory(context)).text
        "direct3d" -> listOf("DXVK" to isDxvkEnabled, "vkd3d-proton" to isVkd3dEnabled)
            .map { (name, on) -> Lang.s(if (on) R.string.settings_state_name_on else R.string.settings_state_name_off, name) }.let(Lang::list)
        "hud" -> if (DxvkHud.enabled(context)) Lang.s(R.string.settings_state_hud, DxvkHud.params(context)) else Lang.s(R.string.common_off)
        "mangohud" -> mango.let { if (MangoHudSettings.effective(context, null).enabled) Lang.s(R.string.common_on) else Lang.s(R.string.common_off) } // read again when its page closes
        "environment" -> when {
            isSettingUp -> Lang.s(R.string.wine_setting_up)
            isWineRunning -> Lang.s(R.string.common_running)
            isContainerSetup -> Lang.s(R.string.wine_ready)
            else -> Lang.s(R.string.wine_not_set_up)
        }
        "update" -> AppUpdate.message?.invoke()
        "recent" -> if (recentExes.isEmpty()) Lang.s(R.string.recent_none) else Lang.list(recentExes.take(3).map { File(it).name })
        "log" -> if (logs.isEmpty()) Lang.s(R.string.log_none_title) else Lang.q(R.plurals.settings_state_log, logs.size, logs.size)
        "recording" -> if (PerfRecorder.gamingMode(context)) Lang.s(R.string.settings_state_gaming) else if (PerfRecorder.enabled(context)) Lang.s(R.string.settings_state_recording) else Lang.s(R.string.common_off)
        else -> ContentManager.CATALOG.firstOrNull { id == COMPONENT + it.type }?.let { e ->
            val st = remember(installedComponents) { ContentManager.stateFor(e, installedComponents) }
            when (st.status) {
                ComponentStatus.NotInstalled -> Lang.s(R.string.common_not_installed)
                ComponentStatus.Incomplete -> Lang.s(R.string.settings_state_incomplete)
                ComponentStatus.UpdateAvailable -> Lang.s(R.string.settings_state_update, versionLabel(st.installedVersion ?: ""), versionLabel(e.versionName))
                ComponentStatus.Installed -> versionLabel(ContentManager.current(context, e.type, emptyMap(), installedComponents)?.versionName ?: st.installedVersion ?: "")
            }
        }
    }

    fun openLink(url: String) {
        if (runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }.isFailure)
            android.widget.Toast.makeText(context, url, android.widget.Toast.LENGTH_LONG).show()
    }

    val pages = rememberSaveableStateHolder() // the games keep their scroll position
    val covered = SessionFlow.view.collectAsState().value?.let { it.phase != SessionPhase.PLAYING } == true
    var again by remember { mutableStateOf<FirstStart?>(null) } // lost with the activity: then the settings are there again
    val pagesNow = if (first.open) first else again?.takeIf { it.open }
    if (pagesNow != null) FirstStartPages(pagesNow, remember { FirstPhone(context) }, logs) {
        if (!pagesNow.again) WhatsNew.markSeen(context)
        pagesNow.finish()
    } else Crossfade(SettingsView.open, if (covered) Modifier.clearAndSetSemantics {} else Modifier, label = "page") { settings ->
        if (!settings) pages.SaveableStateProvider("games") {
            GamesScreen(
                drivers = drivers,
                defaultResolution = displayRes,
                busy = wineBusy,
                runningName = running,
                onStop = { stopWine() },
                onLaunch = { runShortcut(it) },
                onSettings = { SettingsView.open = true }
            )
        } else SettingsPages(
            running = wineBusy,
            state = { stateOf(it) },
            top = buildMap {
                if (hasComponentsState(updateText ?: componentProgress?.invoke(), componentError?.invoke()))
                    put(SettingsTab.COMPONENTS) { ComponentsState(isComponentBusy, updateText ?: componentProgress?.invoke(), componentError?.invoke()) { componentError = null } }
                put(SettingsTab.CONTROLLER) { PlayersCard() }
                put(SettingsTab.GENERAL) { AppearanceSettings(themeMode, onThemeMode, dynamicColor, onDynamicColor) }
                put(SettingsTab.ABOUT) { AboutCard() }
            },
            actions = mapOf(
                "mangohud" to { mango = true },
                "first" to { if (wineIdle() && isContainerSetup) again = FirstStart.showAgain() },
                "update" to { if (wineIdle()) scope.launch { AppUpdate.check(context, manual = true) } },
                "sessions" to { SessionLogsActivity.open(context) },
                "performance" to { PerfReportActivity.open(context) }
            ) + SETTINGS_LINKS.mapValues { (_, url) -> { openLink(url) } },
            // They say that everything is ready, so there must be finished Windows files.
            off = { id -> if (id != "first") null else notIdle()?.text ?: if (isContainerSetup) null else Lang.s(R.string.wine_not_set_up) },
            bar = { page ->
                if (page == "log") {
                    IconButton(onClick = { SessionLogsActivity.open(context) }) { Icon(Icons.Rounded.History, contentDescription = Lang.s(R.string.menu_logs_spoken)) }
                    LogActions(logs) { logs.clear() }
                }
            }
        ) { page ->
            when (page) {
                "drivers" -> DriversScreen(
                    drivers = drivers,
                    selectedDriver = selectedDriver,
                    probeResult = probeResult,
                    isProbing = isProbing,
                    importing = importing,
                    onSelectDriver = { driver -> selectDriver(driver.id) },
                    running = wineBusy,
                    missingDriver = selectedDriverId.takeIf { DriverManager.find(drivers, it) == null },
                    onImportClick = { importLauncher.launch(arrayOf("application/zip", "*/*")) },
                    onProbeClick = { runProbe(selectedDriver) },
                    onDeleteDriver = { driver ->
                        val driverName = driver.name
                        val deleted = ContainerManager.whenIdle(context.filesDir) { DriverManager.deleteDriver(context, driver) }
                        if (deleted == null) android.widget.Toast.makeText(context, BUSY_TEXT, android.widget.Toast.LENGTH_LONG).show()
                        if (deleted == true) {
                            drivers = DriverManager.getDrivers(context)
                            if (selectedDriverId == driver.id) {
                                selectedDriverId = DriverManager.bundledId(context)
                                DriverManager.setSelectedDriverId(context, DriverManager.bundledId(context))
                            }
                            addLog("Deleted driver: $driverName")
                        }
                    },
                    updateCard = {
                        val rel = driverUpdate.available
                        val relId = rel?.let { DriverManager.releaseId(it) }
                        fun select() {
                            if (relId == null) return
                            selectDriver(relId)
                        }
                        DriverUpdateCard(
                            upd = driverUpdate,
                            downloaded = relId != null && drivers.any { it.id == relId },
                            selected = relId != null && selectedDriver.id == relId,
                            onCheck = { scope.launch { driverUpdate.check(manual = true) } },
                            onDownload = {
                                scope.launch {
                                    if (driverUpdate.download { f, r -> DriverManager.installRelease(context, f, r) }) {
                                        drivers = DriverManager.getDrivers(context)
                                        select()
                                        addLog("Downloaded driver ${rel?.tag} and made it active")
                                    }
                                }
                            },
                            onSelect = { select() }
                        )
                    }
                )
                "overlay" -> OverlaySettings()
                "layouts", "configs" -> ControlsScreen(touch = page == "layouts", onLog = { addLog(it) })
                "display" -> DisplaySettings(
                    displayStatus = displayRev.let { DisplayServer.describe(context) },
                    builtinDisplay = builtinDisplay,
                    onToggleBuiltin = {
                        DisplayServer.setMode(context, if (it) DisplayServer.Mode.BUILTIN else DisplayServer.Mode.TERMUX)
                        displayRev++
                    },
                    displayRes = displayRes,
                    onSetRes = { DisplayServer.setResolution(context, it); displayRev++ },
                    displayShm = displayShm,
                    onToggleShm = { DisplayServer.setShm(context, it); displayRev++ },
                    isRunning = isWineRunning,
                    onOpenDisplay = {
                        val err = DisplayServer.open(context)
                        if (err != null) addLog(err.english) else addLog("Opened display")
                    },
                    onOpenScreen = { openScreen() }
                )
                "gpu" -> ShownGpuSettings()
                "direct3d" -> Direct3dSettings(isDxvkEnabled, { toggleDxvk(it) }, isVkd3dEnabled, { toggleVkd3d(it) })
                "hud" -> DxvkHudSettings()
                "environment" -> WineEnvironment(isContainerSetup, isSettingUp, isWineRunning, running, installedComponents, selectedDriver, onStop = { stopWine() })
                "container" -> ContainerFiles(enabled = !isWineRunning && !isSettingUp)
                "tools" -> WineTools(
                    actionEnabled = wineReady,
                    onLaunchExplorer = { runExplorer() },
                    onRunCmdVer = { runWineArgs(listOf("cmd", "/c", "ver")) },
                    onPickExe = { launchExePickerWithPermission() },
                    onImportReg = { regLauncher.launch(arrayOf("*/*")) },
                    onRunManualExe = { path -> runExeWithPermission(path) }
                )
                "requirements" -> RequirementsScreen()
                "recent" -> RecentExes(recentExes, wineReady) { path -> runExeWithPermission(path) }
                "log" -> LogsScreen(logs)
                "recording" -> RecordingSettings()
                "language" -> LanguageSettings { openLink(SETTINGS_LINKS.getValue("github")) }
                "new" -> PageList { whatsNew() }
                else -> ComponentsScreen(
                    page = page,
                    catalog = ContentManager.CATALOG,
                    installedList = installedComponents,
                    busy = isComponentBusy,
                    busyEntryType = busyEntryType,
                    progressText = updateText ?: componentProgress?.invoke(),
                    errorText = componentError?.invoke(),
                    running = wineBusy,
                    onDismissError = { componentError = null },
                    onInstallLocalClick = { componentImportLauncher.launch(arrayOf("*/*")) },
                    onDownload = { st -> downloadComponent(st) },
                    onDelete = { component -> deleteComponent(component) }
                )
            }
        }
    }
    if (mango) MangoHudPage(null, null) { mango = false }
    if (pagesNow == null && !wineBusy && GameSession.starts.get() == 0 && !showStorageDialog && ShortcutRequests.pending.value == null && SessionFlow.view.collectAsState().value == null)
        AppUpdateDialog { openLink(it) }
    SessionPages()
}
