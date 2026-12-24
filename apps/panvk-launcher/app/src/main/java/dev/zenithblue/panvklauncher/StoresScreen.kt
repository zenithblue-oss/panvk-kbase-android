// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Only in a build with -Pstores=true, until a real sign-in and a real download have worked (build.gradle.kts). */
@Suppress("DEPRECATION") // get(): the value is a boolean or a text
fun storesEnabled(ctx: Context): Boolean {
    val value = ctx.packageManager.getApplicationInfo(ctx.packageName, PackageManager.GET_META_DATA).metaData?.get("stores")
    StoreDemo.on = value == "demo"
    return value == true || StoreDemo.on
}

internal fun signedIn(ctx: Context, store: String) = if (StoreDemo.on) StoreDemo.signedIn(store) else StoreTokens.load(ctx, store) != null
internal fun gamesHere(ctx: Context, store: String) = if (StoreDemo.on) StoreDemo.local(store) else StoreInstall.list(ctx, store)
internal fun steamInstalled(ctx: Context) = StoreDemo.on || SteamClient.installed(ctx) != null

/** Preferences "launcher": how many games the account had when its list was last loaded. Not "stores_count_": that one counted Unreal Engine assets. */
internal fun countKey(store: String) = "stores_games_$store"

/**
 * The line under the name of a store. [signedIn]: null if PanPlay has no sign-in for it. [games] of the account, below zero: not
 * known. [client]: games of the store's own program, null if that is not installed.
 */
internal fun storeState(signedIn: Boolean?, games: Int, client: Int?): String {
    fun count(n: Int) = if (n < 0) "" else ", $n ${if (n == 1) "game" else "games"}"
    return if (signedIn == true) "Signed in" + count(games) else if (client != null) "Steam installed" + count(client)
    else if (signedIn == null) "Steam not installed" else "Not signed in"
}

/**
 * Full-screen page: the stores, and the page of the one that the user has opened. [busy]: Wine runs, so nothing can start.
 * [onRunExe] runs the Steam installer, [onLaunch] starts an entry of the Games tab.
 */
@Composable
fun StoresPage(busy: Boolean, onRunExe: (String) -> Unit, onLaunch: (Shortcut) -> Unit, onDismiss: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<StoreBrand?>(null) }
    val pages = rememberSaveableStateHolder() // the page below the downloads keeps its search and its filter
    var onlyDownloads by remember { mutableStateOf(DownloadsView.open) } // opened from the games: Back goes there and not to the stores
    val back = {
        if (DownloadsView.open && !onlyDownloads) DownloadsView.open = false
        else if (open == null) { DownloadsView.open = false; onDismiss() } else open = null
    }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            val brand = open
            if (DownloadsView.open) DownloadsPage(busy, onLaunch, onStores = { onlyDownloads = false; DownloadsView.open = false; open = null }, back)
            else pages.SaveableStateProvider(brand?.id ?: "") {
                when (brand) {
                    null -> StoreList(back) { open = it }
                    StoreBrand.STEAM -> StorePage(brand, busy, onLaunch, back, clientGames = SteamGames::list) { SteamSection(busy, onRunExe, onLaunch) }
                    else -> StorePage(brand, busy, onLaunch, back)
                }
            }
        }
    }
}

/** Icon and name of the store, the way back and [actions]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreScaffold(
    brand: StoreBrand?, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, title: String = brand?.title ?: "Stores", content: @Composable (Modifier) -> Unit
) = Scaffold(
    topBar = {
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (brand != null) Icon(painterResource(brand.icon), contentDescription = null, modifier = Modifier.size(28.dp))
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(14.sp, MaterialTheme.typography.titleLarge.fontSize))
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") } },
            actions = { if (!DownloadsView.open) DownloadsIcon(); actions() }
        )
    }
) { pad -> content(Modifier.padding(pad)) }

@Composable
private fun StoreList(onBack: () -> Unit, onOpen: (StoreBrand) -> Unit) {
    val ctx = LocalContext.current
    val states by produceState(emptyMap<StoreBrand, String>(), StoreInstall.queue(ctx).revision) {
        value = withContext(Dispatchers.IO) {
            val prefs = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
            StoreBrand.entries.associateWith { b ->
                storeState(b.api?.let { signedIn(ctx, b.id) }, if (StoreDemo.on) 500 else prefs.getInt(countKey(b.id), -1), if (b == StoreBrand.STEAM && steamInstalled(ctx)) SteamGames.list(ctx).size else null)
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
