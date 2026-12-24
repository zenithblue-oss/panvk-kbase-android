// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only in a build with -Pstores=true, until a real sign-in and a real download have worked (build.gradle.kts). */
fun storesEnabled(ctx: Context): Boolean =
    ctx.packageManager.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA).metaData?.getBoolean("stores") == true

/** Preferences "launcher": how many games the account had when its list was last loaded. */
internal fun countKey(store: String) = "stores_count_$store"

/** The line under the name of a store. [games] below zero: not known. */
internal fun storeState(brand: StoreBrand, ready: Boolean, games: Int): String {
    val count = if (games < 0) "" else ", $games ${if (games == 1) "game" else "games"}"
    return if (brand == StoreBrand.STEAM) if (ready) "Steam installed$count" else "Steam not installed"
    else if (ready) "Signed in$count" else "Not signed in"
}

/**
 * Full-screen page: the stores, and the page of the one that the user has opened. [busy]: Wine runs, so nothing can start.
 * [onRunExe] runs the Steam installer, [onLaunch] starts an entry of the Games tab.
 */
@Composable
fun StoresPage(busy: Boolean, onRunExe: (String) -> Unit, onLaunch: (Shortcut) -> Unit, onDismiss: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<StoreBrand?>(null) }
    val back = { if (open == null) onDismiss() else open = null }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            val brand = open
            val api = brand?.api
            when {
                brand == null -> StoreList(back) { open = it }
                api == null -> SteamPage(busy, onRunExe, onLaunch, back)
                else -> StorePage(brand, api, busy, onLaunch, back)
            }
        }
    }
}

/** Icon and name of the store, the way back and [actions]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreScaffold(brand: StoreBrand?, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, content: @Composable (Modifier) -> Unit) = Scaffold(
    topBar = {
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (brand != null) Icon(painterResource(brand.icon), contentDescription = null, modifier = Modifier.size(28.dp))
                    Text(brand?.title ?: "Stores")
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") } },
            actions = actions
        )
    }
) { pad -> content(Modifier.padding(pad)) }

@Composable
private fun StoreList(onBack: () -> Unit, onOpen: (StoreBrand) -> Unit) {
    val ctx = LocalContext.current
    val states by produceState(emptyMap<StoreBrand, String>(), StoreInstall.task.revision) {
        value = withContext(Dispatchers.IO) {
            val prefs = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
            StoreBrand.entries.associateWith { b ->
                val ready = if (b.api == null) SteamClient.installed(ctx) != null else StoreTokens.load(ctx, b.id) != null
                storeState(b, ready, if (b.api == null) SteamGames.list(ctx).size else prefs.getInt(countKey(b.id), -1))
            }
        }
    }
    StoreScaffold(null, onBack) { m ->
        PageList(m) {
            StoreBrand.entries.forEach { b -> item(key = b.id) { StoreCard(b, states[b] ?: "…") { onOpen(b) } } }
        }
    }
}

@Composable
private fun StoreCard(brand: StoreBrand, state: String, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClickLabel = "Open ${brand.title}", onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow), shape = MaterialTheme.shapes.large
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Surface(shape = MaterialTheme.shapes.medium, color = cs.primaryContainer, contentColor = cs.onPrimaryContainer) {
                Icon(painterResource(brand.icon), contentDescription = null, modifier = Modifier.padding(14.dp).size(36.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(brand.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(state, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
        }
    }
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
