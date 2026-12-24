// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Valve's client: install and start it, and start the games that it has installed. [onRun] runs the installer. */
@Composable
fun SteamPage(busy: Boolean, onRun: (String) -> Unit, onLaunch: (Shortcut) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var reload by remember { mutableIntStateOf(0) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<(() -> Unit)?>(null) } // what goes on after the warning
    val installed by produceState<Boolean?>(null, busy, reload) { value = withContext(Dispatchers.IO) { SteamClient.installed(ctx) != null } }
    val games by produceState<List<SteamGame>?>(null, busy, reload) { value = withContext(Dispatchers.IO) { SteamGames.list(ctx) } }

    fun accepted(go: () -> Unit) { if (prefs.getBoolean(SteamClient.ACCEPTED, false)) go() else asking = go }
    fun start(entry: () -> Shortcut?) = accepted { scope.launch { withContext(Dispatchers.IO) { entry() }?.let(onLaunch) } }

    StoreScaffold(StoreBrand.STEAM, onBack, actions = {
        if (installed == true) IconButton(onClick = { reload++ }) { Icon(Icons.Rounded.Refresh, contentDescription = "Read the games again") }
    }) { m ->
        GameGrid(m) {
            wide("client") { SteamCard(installed, busy, onRun, onInstall = { accepted(it) }, onStart = { start { SteamClient.entry(ctx) } }) }
            val all = games
            if (installed == true && all != null) {
                if (all.isEmpty()) wide("empty") {
                    EmptyState(Icons.Rounded.SportsEsports, "No Steam games yet", "Start Steam and install a game there. It then shows here with its own Play button.")
                } else {
                    wide("title") { SectionTitle("Installed by Steam") }
                    items(all, key = { it.id }, contentType = { "game" }) { g ->
                        GameTile(g.name, listOf(steamState(g)), { open = g.id }, "Details of ${g.name}", cover = {
                            Cover(g.name, StoreBrand.STEAM.id, g.id)
                        }) {
                            Button(onClick = { start { SteamGames.entry(ctx, g) } }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(if (g.ready) "Play" else "Continue")
                            }
                        }
                    }
                }
            }
        }
    }
    games?.firstOrNull { it.id == open }?.let { g ->
        GameSheet(g.name, if (g.ready) "Installed" else "Not finished", if (g.ready) Tone.Ok else Tone.Warn, { open = null }, cover = { Cover(g.name, StoreBrand.STEAM.id, g.id) }) {
            Facts("On this device" to mib(g.size), "Free space" to mib(ctx.filesDir.usableSpace))
            Text(
                "Steam itself updates, checks and uninstalls this game: start Steam and open its library. " +
                    if (g.ready) "Play also puts the game on the Games tab, where it can have its own settings." else "Continue opens Steam, which loads the rest.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            BigButton(if (g.ready) "Play" else "Continue", !busy) { start { SteamGames.entry(ctx, g) } }
        }
    }
    asking?.let { go ->
        SteamWarning(onAccept = { asking = null; prefs.edit().putBoolean(SteamClient.ACCEPTED, true).apply(); go() }, onCancel = { asking = null })
    }
}

internal fun steamState(g: SteamGame) =
    if (g.ready) "Installed, ${mib(g.size)}" else g.progress?.let { "Not finished, ${(it * 100).toInt()} %" } ?: "Not finished"

/** The client itself. [onInstall] gets what loads the installer. */
@Composable
private fun SteamCard(installed: Boolean?, busy: Boolean, onRun: (String) -> Unit, onInstall: (() -> Unit) -> Unit, onStart: () -> Unit) {
    val ctx = LocalContext.current
    val task = SteamClient.task
    val progress = task.progress
    var wanted by rememberSaveable { mutableStateOf(false) } // not in the task: nothing starts when the user has left the page
    LaunchedEffect(task.revision) {
        val setup = SteamClient.setup(ctx)
        if (wanted && setup.isFile) { wanted = false; onRun(setup.path) }
    }
    PlainCard {
        task.error?.let { ErrorBanner(it, onDismiss = { task.error = null }) }
        if (progress != null) {
            BusyCard(progress.first, progress.second)
            OutlinedButton(onClick = { task.cancel() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
        } else {
            Text(
                if (installed == true) "Installed. Steam is also on the Games tab, where you can change its arguments."
                else "PanPlay downloads Valve's installer (about 2 MiB) and opens it. Steam then loads the rest itself, also over mobile data.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = { if (installed == true) onStart() else onInstall { wanted = true; SteamClient.download(ctx) } },
                enabled = !busy && installed != null, modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(if (installed == true) "Start Steam" else "Install Steam") }
        }
    }
}

@Composable
private fun SteamWarning(onAccept: () -> Unit, onCancel: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel,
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
    confirmButton = { TextButton(onClick = onAccept) { Text("I accept") } },
    dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
)
