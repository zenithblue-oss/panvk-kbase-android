// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URL

/**
 * How the entry of the Games tab starts Steam. The mode is not stored: it is what the entry's own arguments and environment say.
 * "-gamepadui" starts the full-screen interface of the Steam Deck: https://store.steampowered.com/oldnews/166019
 */
enum class SteamMode(@param:StringRes val label: Int, @param:StringRes val hint: Int, val args: String, internal val dlls: String = "") {
    AUTO(R.string.common_automatic, R.string.steam_mode_auto_about, "-gamepadui"),
    COMPATIBLE(R.string.steam_mode_compatible, R.string.steam_mode_compatible_about, "-gamepadui $LEAN"),
    NO_GPU(R.string.steam_mode_no_gpu, R.string.steam_mode_no_gpu_about, "-gamepadui $LEAN -cef-disable-gpu"),
    NETWORK(R.string.steam_mode_network, R.string.steam_mode_network_about, "-gamepadui $LEAN", ";nsiproxy.sys=b"),
    WINDOWS(R.string.steam_mode_windows, R.string.steam_mode_windows_about, "-nobigpicture");

    fun on(s: Shortcut) = s.copy(args = args, env = s.env - DLLS + (if (dlls.isEmpty()) emptyMap() else mapOf(DLLS to dlls)))

    companion object {
        /** Null: the user has written other arguments. */
        fun of(s: Shortcut) = entries.firstOrNull { it.args == s.args.trim() && it.dlls == s.env[DLLS].orEmpty() }
    }
}
private const val LEAN = "-nofriendsui -nochatui -nointro -tcp"
private const val DLLS = ContainerManager.EXTRA_DLL_OVERRIDES

/** Valve's own Windows client, unchanged: PanPlay loads the installer, runs it, and starts steam.exe like any other game. */
object SteamClient {
    /** The button "Install Steam" on https://store.steampowered.com/about/ has this address. */
    private const val INSTALLER = "https://cdn.fastly.steamstatic.com/client/installer/SteamSetup.exe"
    private const val FOLDER = "Program Files (x86)/Steam"
    /** Preferences "launcher": the user has accepted the warning. */
    const val ACCEPTED = "steam_accepted"

    val task = DownloadTask()

    fun isValve(url: URL) = url.protocol == "https" &&
        listOf("steamstatic.com", "steampowered.com").any { url.host.equals(it, true) || url.host.endsWith(".$it", true) }

    internal fun setup(ctx: Context) = File(ctx.cacheDir, "steam/SteamSetup.exe")

    /** All of Valve's files are there. Its installer brings only a small steam.exe, which loads the rest and writes this list at the end. */
    internal fun complete(client: File) = SteamStart.child(client, "steamclient64.dll").isFile &&
        SteamStart.child(client, "package").listFiles().orEmpty().any { it.name.startsWith("steam_client_") && it.name.endsWith(".installed") }

    private val LOADING get() = Lang.s(R.string.steam_loading)
    /** Its files are about 450 MB, and the packed ones that it keeps 250 MB. For a moment there are more. */
    private const val NEED = 1500L shl 20
    /** Valve's installer runs, or the first start of Steam that loads its files. */
    @Volatile private var installing = false

    /**
     * Loads what is missing of Valve's client into the Windows files for all games, and shows no window: Valve's installer with its option
     * for that, then one start of Steam that ends after the update. When [task] ends without an error, everything is there.
     */
    fun load(context: Context) {
        val ctx = context.applicationContext
        if (StoreDemo.on) return StoreDemo.client(task)
        if (installed(ctx)?.parentFile?.let { complete(it) } == true) return
        task.start(LOADING) {
            if (ctx.filesDir.usableSpace < NEED) throw UserMessage(R.string.steam_no_space, size(NEED, mib = true), size(ctx.filesDir.usableSpace, mib = true))
            if (installed(ctx) == null) download(ctx)
            while (true) {
                ensureActive()
                if (!ContainerManager.isRunning()) {
                    task.progress = LOADING to null
                    installing = true
                    val why = try { ContainerManager.install(ctx, "", QUIET, {}) { prefix, run -> install(prefix, setup(ctx), run) { ContainerManager.endPrograms(ctx) } } } finally { installing = false }
                    if (why == null) break
                    if (why !== ContainerManager.BUSY) throw why
                }
                task.progress = Lang.s(R.string.steam_loading_waits) to null
                delay(2000)
            }
            setup(ctx).delete()
        }
    }

    /** No console and no menu entries: without a screen, a part of the installer waits for its console and never ends. */
    private const val QUIET = ";conhost.exe=d;winemenubuilder.exe=d"

    /** Why it failed, or null. [run]: see [ContainerManager.install]. [end] ends what [run] waits for. */
    internal fun install(prefix: File, setup: File, run: (List<String>) -> Int, end: () -> Unit): UserMessage? {
        if (installed(listOf(prefix)) == null) run(listOf(setup.path, "/S"))
        val exe = installed(listOf(prefix)) ?: return UserMessage(R.string.steam_installer_failed)
        val log = File(exe.parentFile, "logs/bootstrap_log.txt")
        val old = log.length()
        // Steam shows an error in a window that nobody sees, and may go on to its own interface after the update.
        val watch = Thread({
            try { do Thread.sleep(1000) while (!log.isFile || !updateOver(log.readText().drop(old.toInt()))); end() } catch (_: InterruptedException) {} catch (_: IOException) {}
        }, "steam-update").apply { isDaemon = true; start() }
        run(listOf(exe.path, "-exitsteam"))
        watch.interrupt()
        return if (complete(exe.parentFile!!)) null else UserMessage(R.string.steam_incomplete)
    }

    /** From Valve's log of the update: it has failed, or the new version has started and checked its files. */
    internal fun updateOver(log: String) = "] Error: " in log || "Verification complete" in log.substringAfter("Update complete", "")

    fun cancel(ctx: Context) = if (installing) { Thread({ ContainerManager.stop(ctx.applicationContext) }, "stop-installer").start() } else task.cancel()

    private suspend fun download(ctx: Context) {
        val exe = setup(ctx)
        exe.delete()
        val part = File(exe.path + ".part")
        try {
            HttpLoad.load(URL(INSTALLER), part, null)
            if (PeInfo.arch(part.path) == null) {
                part.delete()
                throw UserMessage(R.string.steam_not_windows)
            }
            if (!part.renameTo(exe)) throw UserMessage(R.string.steam_not_saved)
        } catch (e: CancellationException) { throw e }
        catch (e: UserMessage) { throw e }
        catch (e: IOException) { throw UserMessage(R.string.signin_failed_check, "Valve", e.message) }
    }

    /** steam.exe in the first of [prefixes] that has it. Android tells "Steam.exe" from "steam.exe", Windows does not. */
    internal fun installed(prefixes: List<File>): File? = prefixes.firstNotNullOfOrNull { p ->
        File(p, ".wine/drive_c/$FOLDER").listFiles { f -> f.isFile && f.name.equals("steam.exe", true) }?.firstOrNull()
    }

    fun installed(ctx: Context) = installed(ContainerManager.prefixesOf(ctx, emptyMap()))

    /** The entry on the Games tab, made if it is not there, or with [save] false only what it would be. Null: Steam is not installed. */
    fun entry(ctx: Context, save: Boolean = true): Shortcut? {
        val exe = "C:\\" + FOLDER.replace('/', '\\') + "\\" + (installed(ctx) ?: return null).name
        val old = own(ShortcutStore.list(ctx), exe)
        return entry(old, exe).also { if (save && it != old) save(ctx, it) }
    }

    /** The entry of Steam itself, not one of [SteamGames], which starts a game with the same program. */
    internal fun own(all: List<Shortcut>, exe: String) = all.filter { it.exe.equals(exe, true) && it.store.isEmpty() }.minByOrNull { it.created }

    /** With the on-screen gamepad, if the user has chosen no touch layout: the automatic one would type letters into Steam. */
    fun save(ctx: Context, s: Shortcut) {
        if (TouchLayouts.assignment(ctx, s.id).isEmpty()) TouchLayouts.assign(ctx, s.id, TouchLayouts.padRef(ctx))
        ShortcutStore.save(ctx, s)
    }

    /** No arguments at all: an entry from before there were modes, or a new one. */
    internal fun entry(old: Shortcut?, exe: String): Shortcut {
        val s = old?.copy(exe = exe) ?: Shortcut(id = ShortcutStore.newId(), name = "Steam", exe = exe)
        return if (s.args.isBlank()) SteamMode.AUTO.on(s) else s
    }

    /**
     * The installer (it can start Steam at its end), Steam, or a game in a Steam library. The output of such a run can name the
     * account, and an account name has no pattern that [Redact] could find: so there is no session report.
     */
    fun isSteam(exePath: String): Boolean {
        val p = exePath.replace('\\', '/').lowercase()
        val name = p.substringAfterLast('/')
        return "/${FOLDER.lowercase()}/" in p || "/steamapps/" in p || name == "steam.exe" || name.startsWith("steamsetup")
    }
}

/** The second line of the row. [progress]: text and part of the download, null without one. */
internal fun steamState(installed: Boolean?, progress: Pair<String, Float?>?) = when {
    progress != null -> progress.second?.let { Lang.line(listOf(progress.first, "${(it * 100).toInt()} %"), " ") } ?: progress.first
    installed == null -> "…"
    else -> Lang.s(if (installed) R.string.common_installed else R.string.common_not_installed)
}

/** The files of Valve's client while they load, or why they did not. Nothing at other times. */
@Composable
fun SteamLoading() {
    val ctx = LocalContext.current
    val task = SteamClient.task
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        task.error?.let { ErrorBanner(it, onDismiss = { task.error = null }) }
        if (task.error != null) Button(onClick = { SteamClient.load(ctx) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_try_again)) }
        task.progress?.let { p ->
            StoreRow(StoreBrand.STEAM, "Steam", steamState(null, p), bar = true, progress = p.second) {
                OutlinedButton(onClick = { SteamClient.cancel(ctx) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_cancel)) }
            }
        }
    }
}

/** Valve's program itself, in one row: its normal window and how that starts. Games do not need this. [onStart] starts its entry of the Games tab. */
@Composable
fun SteamSection(busy: Boolean, onStart: (Shortcut) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val task = SteamClient.task
    val progress = task.progress
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var asking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    val found by produceState<Boolean?>(null, busy, task.revision) { value = withContext(Dispatchers.IO) { SteamClient.installed(ctx) != null } }
    val installed = if (StoreDemo.on) StoreDemo.client else found
    var entry by remember { mutableStateOf<Shortcut?>(null) }
    LaunchedEffect(installed) {
        entry = if (installed != true) null else if (StoreDemo.on) SteamClient.entry(null, "C:\\made-up\\steam.exe") else withContext(Dispatchers.IO) { SteamClient.entry(ctx, save = false) }
    }
    fun go() {
        if (installed == true && !StoreDemo.on) entry?.let { scope.launch { withContext(Dispatchers.IO) { SteamClient.save(ctx, it) }; onStart(it) } }
        else SteamClient.load(ctx)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        task.error?.let { ErrorBanner(it, onDismiss = { task.error = null }) }
        StoreRow(StoreBrand.STEAM, "Steam", steamState(installed, progress), bar = progress != null, progress = progress?.second) {
            if (progress != null) OutlinedButton(onClick = { SteamClient.cancel(ctx) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_cancel)) }
            else Button(
                onClick = { if (prefs.getBoolean(SteamClient.ACCEPTED, false)) go() else asking = true },
                enabled = !busy && installed != null && (installed == false || entry != null), modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(Lang.s(if (installed == true) R.string.common_open else R.string.req_install)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = Lang.s(R.string.steam_options_spoken)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    entry?.let { e ->
                        val mode = SteamMode.of(e)
                        Text(Lang.s(R.string.steam_mode_title), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        SteamMode.entries.forEach { m ->
                            ModeItem(Lang.s(m.label), Lang.s(m.hint), m == mode, enabled = !busy) {
                                menu = false
                                val new = m.on(e)
                                entry = new
                                if (!StoreDemo.on) scope.launch(Dispatchers.IO) { SteamClient.save(ctx, new) }
                            }
                        }
                        if (mode == null) ModeItem(Lang.s(R.string.steam_mode_own), e.args, selected = true, enabled = false) {}
                        HorizontalDivider()
                    }
                    if (!StoreDemo.on && SteamHost.allowed(ctx) != null) DropdownMenuItem(
                        text = { Text(Lang.s(if (SteamHost.allowed(ctx) == true) R.string.steam_revoke else R.string.steam_ask_again)) },
                        onClick = { menu = false; scope.launch(Dispatchers.IO) { SteamHost.revoke(ctx, StoreTokens.load(ctx, SteamApi.STORE)?.userId.orEmpty()) } },
                        enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)
                    )
                    DropdownMenuItem(text = { Text(Lang.s(if (installed == true) R.string.steam_help else R.string.steam_help_download)) }, onClick = { menu = false; help = true }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text(Lang.s(if (installed == true) R.string.steam_help else R.string.steam_help_download)) },
        text = {
            Text(
                if (installed != true) Lang.s(R.string.steam_download_about)
                else listOfNotNull(
                    Lang.s(R.string.steam_help_about, Words(R.string.menu_keyboard), Words(R.string.common_stop)),
                    if (android.os.Build.VERSION.SDK_INT >= 34) Lang.s(R.string.steam_help_closes) else null
                ).joinToString("\n\n"),
                Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = { TextButton(onClick = { help = false }) { Text(Lang.s(R.string.common_close)) } }
    )
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(Lang.s(R.string.steam_consent_title)) },
        text = {
            Text(
                listOfNotNull(Lang.s(R.string.steam_consent), if (installed == false) Lang.s(R.string.steam_download_about) else null).joinToString("\n\n"),
                Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = { TextButton(onClick = { asking = false; if (!StoreDemo.on) prefs.edit().putBoolean(SteamClient.ACCEPTED, true).apply(); go() }) { Text(Lang.s(R.string.steam_accept)) } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(Lang.s(R.string.common_cancel)) } }
    )
}

@Composable
private fun ModeItem(label: String, hint: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    text = {
        Column(Modifier.padding(vertical = 4.dp)) {
            Text(label)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },
    leadingIcon = { RadioButton(selected = selected, onClick = null) }, onClick = onClick, enabled = enabled, modifier = Modifier.semantics { this.selected = selected }
)
