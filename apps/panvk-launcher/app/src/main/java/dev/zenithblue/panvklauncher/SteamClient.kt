// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URL

/**
 * How the entry of the Games tab starts Steam. The mode is not stored: it is what the entry's own arguments and environment say.
 * "-gamepadui" starts the full-screen interface of the Steam Deck: https://store.steampowered.com/oldnews/166019
 */
enum class SteamMode(val label: String, val hint: String, val args: String, internal val dlls: String = "") {
    AUTO("Automatic", "Steam's full-screen interface, as on the Steam Deck.", "-gamepadui"),
    COMPATIBLE("Compatible", "For a start that hangs: without friends, chat and intro, and with another connection type.", "-gamepadui $LEAN"),
    NO_GPU("Without graphics acceleration", "For a black window. Steam's menus are slower, games are not.", "-gamepadui $LEAN -cef-disable-gpu"),
    NETWORK("Other network driver", "For \"no connection\". Steam can also hang with it.", "-gamepadui $LEAN", ";nsiproxy.sys=b"),
    WINDOWS("Desktop windows", "Steam's normal windows, as on a PC. Best with a mouse.", "-nobigpicture");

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

    fun setup(ctx: Context) = File(ctx.cacheDir, "steam/SteamSetup.exe")

    /** Loads the installer to [setup]. Without an error and without a cancel the file is there when [task] ends. */
    fun download(ctx: Context) {
        val text = "Downloading Steam…"
        val exe = setup(ctx)
        exe.delete()
        task.start(text) {
            val part = File(exe.path + ".part")
            var total = 0L
            try {
                HttpLoad.load(URL(INSTALLER), part, null, onSize = { total = it },
                    onProgress = { task.progress = text to if (total > 0) it.toFloat() / total else null })
                if (PeInfo.arch(part.path) == null) {
                    part.delete()
                    throw UserMessage("The downloaded file is not a Windows program, so it was deleted. Try again later.")
                }
                if (!part.renameTo(exe)) throw UserMessage("Could not save the Steam installer.")
            } catch (e: CancellationException) { throw e }
            catch (e: UserMessage) { throw e }
            catch (e: IOException) { throw UserMessage("The connection to Valve failed. Check your internet connection and try again. (${e.message})") }
        }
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
    progress != null -> progress.first + progress.second?.let { " ${(it * 100).toInt()} %" }.orEmpty()
    installed == null -> "…"
    else -> if (installed) "Installed" else "Not installed"
}

private const val LOADS = "PanPlay downloads Valve's installer (about 2 MiB) and opens it. Steam then loads the rest itself, also over mobile data."

/** Steam on its store page, in one row. [onRun] runs the installer, [onStart] starts the entry of the Games tab. */
@Composable
fun SteamSection(busy: Boolean, onRun: (String) -> Unit, onStart: (Shortcut) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val task = SteamClient.task
    val progress = task.progress
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var asking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var wanted by rememberSaveable { mutableStateOf(false) } // not in the task: nothing starts when the user has left the page
    val found by produceState<Boolean?>(null, busy) { value = withContext(Dispatchers.IO) { SteamClient.installed(ctx) != null } }
    val installed = if (StoreDemo.on) StoreDemo.client else found
    var entry by remember { mutableStateOf<Shortcut?>(null) }
    LaunchedEffect(installed) {
        entry = if (installed != true) null else if (StoreDemo.on) SteamClient.entry(null, "C:\\made-up\\steam.exe") else withContext(Dispatchers.IO) { SteamClient.entry(ctx, save = false) }
    }
    LaunchedEffect(task.revision) {
        val setup = SteamClient.setup(ctx)
        if (wanted && setup.isFile) { wanted = false; onRun(setup.path) }
    }
    fun go() {
        if (StoreDemo.on) StoreDemo.client(task)
        else if (installed == true) entry?.let { scope.launch { withContext(Dispatchers.IO) { SteamClient.save(ctx, it) }; onStart(it) } }
        else { wanted = true; SteamClient.download(ctx) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        task.error?.let { ErrorBanner(it, onDismiss = { task.error = null }) }
        StoreRow(StoreBrand.STEAM, "Steam", steamState(installed, progress), bar = progress != null, progress = progress?.second) {
            if (progress != null) OutlinedButton(onClick = { task.cancel() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
            else Button(
                onClick = { if (prefs.getBoolean(SteamClient.ACCEPTED, false)) go() else asking = true },
                enabled = !busy && installed != null && (installed == false || entry != null), modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(if (installed == true) "Open" else "Install") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Steam options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    entry?.let { e ->
                        val mode = SteamMode.of(e)
                        Text("Steam start mode", Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        SteamMode.entries.forEach { m ->
                            ModeItem(m.label, m.hint, m == mode, enabled = !busy) {
                                menu = false
                                val new = m.on(e)
                                entry = new
                                if (!StoreDemo.on) scope.launch(Dispatchers.IO) { SteamClient.save(ctx, new) }
                            }
                        }
                        if (mode == null) ModeItem("Your own arguments", e.args, selected = true, enabled = false) {}
                        HorizontalDivider()
                    }
                    if (!StoreDemo.on && SteamHost.offered(getAppVersion(ctx)) && SteamHost.allowed(ctx) != null) DropdownMenuItem(
                        text = { Text(if (SteamHost.allowed(ctx) == true) "Stop giving Steam the sign-in" else "Ask again about starts without the window") },
                        onClick = { menu = false; scope.launch(Dispatchers.IO) { SteamHost.revoke(ctx, StoreTokens.load(ctx, SteamApi.STORE)?.userId.orEmpty()) } },
                        enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)
                    )
                    DropdownMenuItem(text = { Text(if (installed == true) "How to use Steam" else "About the download") }, onClick = { menu = false; help = true }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text(if (installed == true) "How to use Steam" else "About the download") },
        text = {
            Text(
                if (installed != true) LOADS
                else "Sign in, install games and start them in Steam's own interface. Steam is also on the Games tab.\n\n" +
                    "To type, press Back and choose Keyboard. To leave, exit Steam in its own menu, or press Back and choose Stop." +
                    if (android.os.Build.VERSION.SDK_INT >= 34) "\n\nIf Steam closes by itself, turn on \"Disable child process restrictions\" in Android's developer options." else "",
                Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = { TextButton(onClick = { help = false }) { Text("Close") } }
    )
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Before you use Steam") },
        text = {
            Text(
                "PanPlay is not made or approved by Valve. It runs Valve's own Steam program for Windows, unchanged. " +
                    "Steam may not work here, and Valve could limit your account. PanPlay cannot help you with that.\n\n" +
                    "Online games with anti-cheat may refuse to run and could ban you.\n\n" +
                    "You sign in inside Steam, and PanPlay does not see your password there. " +
                    "Steam keeps its own sign-in data in PanPlay's Windows folder on this device. PanPlay makes no session report for Steam." +
                    if (installed == false) "\n\n$LOADS" else "",
                Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = { TextButton(onClick = { asking = false; if (!StoreDemo.on) prefs.edit().putBoolean(SteamClient.ACCEPTED, true).apply(); go() }) { Text("I accept") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } }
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
