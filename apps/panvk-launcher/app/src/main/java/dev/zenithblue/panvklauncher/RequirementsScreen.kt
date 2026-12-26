// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

/** What the page "Game requirements" was opened for. */
object RequirementsView {
    /** The component choices of the game that it was opened from, null for the container of all games. */
    var game by mutableStateOf<Map<String, String>?>(null); private set
    /** Id of the [Requirement] that this game misses. */
    var id by mutableStateOf<String?>(null); private set

    /** [from]: a screen that may be over the settings, or outside of [MainActivity]. */
    fun show(game: Map<String, String>? = null, id: String? = null, from: Context? = null) {
        this.game = game
        this.id = id
        SettingsView.show(SettingsTab.WINE, "requirements")
        from?.startActivity(Intent(from, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    fun forget() { game = null; id = null }
}

private class WindowsFiles(val all: List<Pair<String, File>>, val game: String?)

@Composable
fun RequirementsScreen() {
    val ctx = LocalContext.current
    val task = Requirements.task
    val scope = rememberCoroutineScope()
    val game = RequirementsView.game
    DisposableEffect(Unit) { onDispose { RequirementsView.forget() } } // a later visit through the settings is not for this game
    val containers by produceState<WindowsFiles?>(null, task.revision, game) {
        value = withContext(Dispatchers.IO) { WindowsFiles(ContainerManager.containers(ctx), ContainerManager.containerOf(ctx, game.orEmpty())) }
    }
    var chosen by remember { mutableStateOf(Requirements.job?.use?.takeIf { task.progress != null }) }
    var changes by remember { mutableIntStateOf(0) }
    val c = containers ?: return
    if (c.all.isEmpty()) return PageList {
        item { EmptyState(Icons.Rounded.Extension, "No Windows files yet", "PanPlay creates them at the first start. Then you can install requirements here.") }
    }
    val (use, prefix) = c.all.firstOrNull { it.first == chosen } ?: c.all.firstOrNull { it.first == c.game } ?: c.all[0]
    // Reads files, so not in the composition.
    val states by produceState<Map<String, Pair<Requirements.State, Boolean>>>(emptyMap(), prefix, task.revision, changes) {
        value = withContext(Dispatchers.IO) { Requirements.ALL.associate { it.id to (Requirements.state(prefix, it) to Requirements.isOn(prefix, it)) } }
    }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    PageList {
        item {
            SettingsCard {
                Text("Some games need parts of Windows that Proton does not have. Install them only when a game needs one.", style = MaterialTheme.typography.bodyMedium)
                DropdownField("Install into the Windows files of", c.all.map { it.first to prefixTitle(it.first) }, use, { chosen = it }, enabled = task.progress == null)
                if (game != null && c.all.none { it.first == c.game }) Text(
                    "This game uses ${prefixTitle(c.game.orEmpty())}. Its Windows files are created at the first start of the game: start it once, then come back.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error
                )
            }
        }
        fun group(key: String, title: String, text: String?, list: List<Requirement>) {
            if (list.isEmpty()) return
            item(key = key) {
                SectionTitle(title)
                text?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = dim) }
            }
            items(list, key = { it.id }) { r ->
                val (state, on) = states[r.id] ?: (Requirements.State.NONE to true)
                RequirementCard(r, use, state, on) { v ->
                    // After a failed write the switch goes back by itself.
                    scope.launch { withContext(Dispatchers.IO) { runCatching { Requirements.setOn(prefix, r, v) } }; changes++ }
                }
            }
        }
        val (first, rest) = Requirements.ALL.partition { it.id == RequirementsView.id }
        group("game", "For this game", null, first)
        group("missing", "Not in Proton", null, rest.filter { !it.hasOwn })
        group("own", "Proton has its own", "Proton's own versions are enough for most games. Install one of these when a game asks for it, or ends with a message about one of its files.", rest.filter { it.hasOwn })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RequirementCard(r: Requirement, use: String, state: Requirements.State, on: Boolean, onSwitch: (Boolean) -> Unit) = SettingsCard {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val task = Requirements.task
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    val accepted = "terms_${r.id}"
    var asking by remember { mutableStateOf(false) }
    val mine = Requirements.job?.let { it.id == r.id && it.use == use } == true
    val busy = task.progress.takeIf { mine }
    val error = task.error.takeIf { mine && busy == null }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    fun openTerms() { if (runCatching { uri.openUri(r.terms) }.isFailure) Toast.makeText(ctx, r.terms, Toast.LENGTH_LONG).show() }

    Text(r.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            busy != null -> StatusPill(if (Requirements.running) "Installing" else "Downloading", Tone.Accent)
            state == Requirements.State.INSTALLED -> StatusPill("Installed", Tone.Ok)
            error != null -> StatusPill("Failed", Tone.Error)
            state == Requirements.State.INTERRUPTED -> StatusPill("Interrupted", Tone.Warn)
            else -> StatusPill("Not installed")
        }
        if (!r.tested) StatusPill("Not tested yet")
    }
    Text(r.about, style = MaterialTheme.typography.bodyMedium)
    if (r.note.isNotEmpty()) Text(r.note, style = small, color = dim)
    Text("Version ${r.version}, ${mib(r.size)}, from ${r.maker} (${URL(r.files[0].url).host})", style = small, color = dim)
    if (busy != null) BusyCard(busy.first, busy.second)
    if (error != null) ErrorBanner(error, onDismiss = { task.error = null })
    if (state == Requirements.State.INTERRUPTED && busy == null && error == null)
        Text("The last installation did not finish. Nothing of it is used. You can install it again.", style = small, color = dim)
    if (state == Requirements.State.INSTALLED && r.hasSwitch) SwitchRow(
        "Use it in games", if (on) "Active for all games with these Windows files. Switch it off if a game runs worse: the files stay." else "Off. Games run as before the installation.",
        on, onSwitch, enabled = task.progress == null
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val tall = Modifier.heightIn(min = 48.dp)
        if (busy != null) OutlinedButton(onClick = { Requirements.cancel(ctx) }, modifier = tall) { Text(if (Requirements.running) "Stop" else "Cancel") }
        else if (state != Requirements.State.INSTALLED) {
            val part = remember(task.revision, task.progress != null) { HttpLoad.parts(ctx.cacheDir).any { p -> r.files.any { it.url == p.url } } }
            Button(
                onClick = { if (prefs.getBoolean(accepted, false)) Requirements.start(ctx, use, r) else asking = true }, enabled = task.progress == null, modifier = tall
            ) { Text(if (part) "Continue" else "Install") }
        }
        TextButton(onClick = { openTerms() }, modifier = tall) { Text(if (r.licence) "License" else "Page of ${r.maker}") }
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Install ${r.title}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("PanPlay loads ${mib(r.size)} from ${r.maker} and runs the installer in the Windows files of ${prefixTitle(use)}. It asks nothing more.")
                Text("${r.title} belongs to ${r.maker} and has a license of its own. " +
                    if (r.licence) "Read it before you accept." else "Its text is in the installer, which does not show it here. The page of ${r.maker} is linked below.")
                TextButton(onClick = { openTerms() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (r.licence) "Open the license" else "Open the page of ${r.maker}") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                prefs.edit().putBoolean(accepted, true).apply()
                Requirements.start(ctx, use, r)
            }) { Text("Accept and install") }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } }
    )
}
