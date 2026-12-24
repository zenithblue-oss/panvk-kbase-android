// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only in a build with -Pstores=true, until a real sign-in and a real download have worked (build.gradle.kts). */
fun storesEnabled(ctx: Context): Boolean =
    ctx.packageManager.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA).metaData?.getBoolean("stores") == true

/** Full-screen page: sign in to GOG, install, continue, check and uninstall games. A game is played from the Games tab. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoresPage(steam: @Composable () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val task = StoreInstall.task
    val busy = task.progress
    var reload by remember { mutableIntStateOf(0) }
    var changed by remember { mutableIntStateOf(0) }
    var signedIn by remember { mutableStateOf<Boolean?>(null) } // null: not known yet
    var owned by remember { mutableStateOf<List<GogGame>?>(null) } // null: loading, or not loaded
    var error by remember { mutableStateOf<String?>(null) }
    var search by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf<GogGame?>(null) }
    var removing by remember { mutableStateOf<StoreGame?>(null) }
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var wifiOnly by remember { mutableStateOf(prefs.getBoolean(StoreInstall.WIFI_ONLY, true)) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant

    // Installed and paused games come from the device: they are there without a network and without a sign-in.
    val local by produceState(emptyList<StoreGame>(), task.revision, StoreInstall.loading, changed) {
        value = withContext(Dispatchers.IO) { StoreInstall.list(ctx, GogApi.STORE) }
    }
    val onTab by produceState(emptySet<String>(), task.revision, changed) {
        value = withContext(Dispatchers.IO) { ShortcutStore.list(ctx).filter { it.store == GogApi.STORE }.map { it.storeId }.toSet() }
    }
    LaunchedEffect(reload) {
        owned = null
        error = null
        signedIn = withContext(Dispatchers.IO) { StoreTokens.load(ctx, GogApi.STORE) != null }
        if (signedIn == true) try { owned = GogApi.games(ctx) }
        catch (e: CancellationException) { throw e }
        catch (t: Throwable) {
            error = StoreInstall.errorText(t)
            signedIn = withContext(Dispatchers.IO) { StoreTokens.load(ctx, GogApi.STORE) != null } // GOG may have refused the tokens
        }
    }
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) reload++ }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Scaffold(topBar = {
                TopAppBar(
                    title = { Text("Stores") },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") } },
                    actions = {
                        if (signedIn == true) {
                            IconButton(onClick = { reload++ }) { Icon(Icons.Rounded.Refresh, contentDescription = "Load again") }
                            TextButton(onClick = { scope.launch { withContext(Dispatchers.IO) { GogApi.signOut(ctx) }; reload++ } }) { Text("Sign out of GOG") }
                        }
                    }
                )
            }) { pad ->
                val rest = owned.orEmpty().filter { o -> local.none { it.id == o.id } }
                PageList(Modifier.padding(pad)) {
                    item { steam() }
                    task.error?.let { item { ErrorBanner(it, onDismiss = { task.error = null }) } }
                    error?.let { item { ErrorBanner(it, onDismiss = { error = null }) } }
                    if (signedIn == false) item {
                        PlainCard {
                            Text("Sign in to see your GOG games and to install them.")
                            Button(onClick = { signIn.launch(Intent(ctx, GogSignInActivity::class.java)) }) { Text("Sign in to GOG") }
                        }
                    }
                    item {
                        Row(
                            Modifier.fillMaxWidth().toggleable(wifiOnly, role = Role.Switch) {
                                wifiOnly = it
                                prefs.edit().putBoolean(StoreInstall.WIFI_ONLY, it).apply()
                            }.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Only on Wi-Fi", Modifier.weight(1f))
                            Switch(checked = wifiOnly, onCheckedChange = null)
                        }
                    }
                    if (local.size + rest.size > 0) item {
                        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("Search") }, singleLine = true)
                    }
                    if (busy != null && local.none { it.id == StoreInstall.loading }) item { BusyCard(busy.first, busy.second); PauseButton() } // before its folder exists
                    items(local.filter { it.title.contains(search, true) }, key = { it.id }) { g ->
                        PlainCard {
                            Text(g.title, style = MaterialTheme.typography.titleMedium)
                            if (g.id == StoreInstall.loading && busy != null) {
                                BusyCard(busy.first, busy.second)
                                PauseButton()
                            } else if (g.installed) {
                                Text(if (g.id in onTab) "Installed. Play it from the Games tab." else "Installed, but not on the Games tab.", color = dim)
                                if (g.dependencies.isNotEmpty()) Text("This game may need: ${g.dependencies.joinToString()}. PanPlay does not install them.", color = dim)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (g.id !in onTab) OutlinedButton(onClick = {
                                        scope.launch { error = withContext(Dispatchers.IO) { StoreInstall.addShortcut(ctx, g) }; changed++ }
                                    }) { Text("Add to Games") }
                                    OutlinedButton(onClick = { StoreInstall.check(ctx, g) }, enabled = busy == null) { Text("Check files") }
                                    OutlinedButton(onClick = { removing = g }) { Text("Uninstall") }
                                }
                            } else {
                                Text("Not finished. The loaded files are kept.", color = dim)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { StoreInstall.start(ctx, GogGame(g.id, g.title)) }, enabled = busy == null) { Text("Continue") }
                                    OutlinedButton(onClick = { removing = g }) { Text("Delete") }
                                }
                            }
                        }
                    }
                    if (signedIn == true && owned == null && error == null) item { BusyCard("Loading your games…") }
                    if (owned != null) item { Text(if (rest.isEmpty()) "No other Windows games in this account." else "Not installed: ${rest.size}", color = dim) }
                    items(rest.filter { it.title.contains(search, true) }, key = { "o" + it.id }) { g ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(g.title, Modifier.weight(1f))
                            OutlinedButton(onClick = { asking = g }, enabled = busy == null) { Text("Install") }
                        }
                    }
                }
            }
        }
        asking?.let { InstallDialog(it) { asking = null } }
        removing?.let { UninstallDialog(it, onShortcutOnly = null) { removing = null; changed++ } }
    }
}

@Composable
private fun PauseButton() = OutlinedButton(onClick = { StoreInstall.task.cancel() }) { Text("Pause") }

/** Reads the file list first, so that the question has the size. */
@Composable
private fun InstallDialog(g: GogGame, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val size by produceState<Result<Long>?>(null) {
        value = try { Result.success(withContext(Dispatchers.IO) { StoreInstall.size(ctx, g) }) }
        catch (e: CancellationException) { throw e }
        catch (t: Throwable) { Result.failure(t) }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Install ${g.title}?") },
        text = {
            val s = size
            when {
                s == null -> BusyCard("Reading the file list…")
                s.isFailure -> Text(StoreInstall.errorText(s.exceptionOrNull()!!))
                else -> Text("Size: ${mib(s.getOrThrow())}. Free space: ${mib(ctx.filesDir.usableSpace)}.\n\nRemoving PanPlay also removes this game.")
            }
        },
        confirmButton = { TextButton(onClick = { onClose(); StoreInstall.start(ctx, g) }, enabled = size?.isSuccess == true) { Text("Install") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}

/** Asks before a game is deleted. [onShortcutOnly]: also offers to keep the files, for the Games tab. */
@Composable
fun UninstallDialog(g: StoreGame, onShortcutOnly: (() -> Unit)?, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val used by produceState<Long?>(null, g) { value = withContext(Dispatchers.IO) { StoreInstall.used(ctx, g) } }
    AlertDialog(
        onDismissRequest = { if (!working) onClose() },
        title = { Text("Uninstall ${g.title}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("This deletes the game and frees ${used?.let { mib(it) } ?: "…"}. Saved games inside the game folder are deleted too. " +
                    "Shortcuts that you made yourself stay.")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !working, onClick = {
                working = true
                scope.launch {
                    error = withContext(Dispatchers.IO) { StoreInstall.uninstall(ctx, g) }
                    working = false
                    if (error == null) onClose()
                }
            }) { Text("Uninstall") }
        },
        dismissButton = {
            Row {
                if (onShortcutOnly != null) TextButton(onClick = onShortcutOnly, enabled = !working) { Text("Remove from Games only") }
                TextButton(onClick = onClose, enabled = !working) { Text("Cancel") }
            }
        }
    )
}
