// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URL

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

    /** The entry on the Games tab, made if it is not there. Null: Steam is not installed. */
    fun entry(ctx: Context): Shortcut? {
        val exe = "C:\\" + FOLDER.replace('/', '\\') + "\\" + (installed(ctx) ?: return null).name
        val old = ShortcutStore.list(ctx).filter { it.exe.equals(exe, true) }.minByOrNull { it.created }
        if (old?.exe == exe) return old
        return (old?.copy(exe = exe) ?: Shortcut(id = ShortcutStore.newId(), name = "Steam", exe = exe)).also { ShortcutStore.save(ctx, it) }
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

/** Steam on the Stores page. [onRun] runs the installer, [onStart] starts the entry of the Games tab. */
@Composable
fun SteamSection(busy: Boolean, onRun: (String) -> Unit, onStart: (Shortcut) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val task = SteamClient.task
    val progress = task.progress
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var asking by remember { mutableStateOf(false) }
    var wanted by rememberSaveable { mutableStateOf(false) } // not in the task: nothing starts when the user has left the page
    val installed by produceState<Boolean?>(null, busy) { value = withContext(Dispatchers.IO) { SteamClient.installed(ctx) != null } }
    LaunchedEffect(task.revision) {
        val setup = SteamClient.setup(ctx)
        if (wanted && setup.isFile) { wanted = false; onRun(setup.path) }
    }
    fun go() {
        if (installed == true) scope.launch { withContext(Dispatchers.IO) { SteamClient.entry(ctx) }?.let(onStart) }
        else { wanted = true; SteamClient.download(ctx) }
    }

    PlainCard {
        Text("Steam", style = MaterialTheme.typography.titleMedium)
        task.error?.let { ErrorBanner(it, onDismiss = { task.error = null }) }
        if (progress != null) {
            BusyCard(progress.first, progress.second)
            OutlinedButton(onClick = { task.cancel() }) { Text("Cancel") }
        } else {
            Text(
                if (installed == true) "Installed. Steam is also on the Games tab, where you can change its arguments."
                else "PanPlay downloads Valve's installer (about 2 MiB) and opens it. Steam then loads the rest itself, also over mobile data.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = { if (prefs.getBoolean(SteamClient.ACCEPTED, false)) go() else asking = true }, enabled = !busy && installed != null) {
                Text(if (installed == true) "Start Steam" else "Install Steam")
            }
        }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Before you use Steam") },
        text = {
            Text(
                "PanPlay is not made or approved by Valve. It runs Valve's own Steam program for Windows, unchanged. " +
                    "Steam may not work here, and Valve could limit your account. PanPlay cannot help you with that.\n\n" +
                    "Online games with anti-cheat may refuse to run and could ban you.\n\n" +
                    "You sign in inside Steam. PanPlay never asks for your password. " +
                    "Steam keeps its own sign-in data in PanPlay's Windows folder on this device. PanPlay makes no session report for Steam.",
                Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = { TextButton(onClick = { asking = false; prefs.edit().putBoolean(SteamClient.ACCEPTED, true).apply(); go() }) { Text("I accept") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } }
    )
}
