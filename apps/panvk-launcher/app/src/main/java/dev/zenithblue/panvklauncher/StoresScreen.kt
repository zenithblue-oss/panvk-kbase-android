// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** False only in a build with -Pstores=false (build.gradle.kts). */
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
    fun count(n: Int, @StringRes text: Int, @PluralsRes withGames: Int) = if (n < 0) Lang.s(text) else Lang.q(withGames, n, n)
    return if (signedIn == true) count(games, R.string.stores_signed_in, R.plurals.stores_signed_in_games)
    else if (client != null) count(client, R.string.stores_steam_installed, R.plurals.stores_steam_installed_games)
    else Lang.s(if (signedIn == null) R.string.stores_steam_not_installed else R.string.stores_not_signed_in)
}

/**
 * Full-screen page: the stores, and the page of the one that the user has opened. [busy]: Wine runs, so nothing can start.
 * [onLaunch] starts an entry of the Games tab.
 */
@Composable
fun StoresPage(busy: Boolean, onLaunch: (Shortcut) -> Unit, onDismiss: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<StoreBrand?>(null) }
    val pages = rememberSaveableStateHolder() // the page below the downloads keeps its search and its filter
    var onlyDownloads by remember { mutableStateOf(DownloadsView.open) } // opened from the games: Back goes there and not to the stores
    val back = {
        if (DownloadsView.open && !onlyDownloads) DownloadsView.open = false
        else if (open == null) { DownloadsView.open = false; onDismiss() } else open = null
    }
    FullScreenDialog(back) {
        val brand = open
        if (DownloadsView.open) DownloadsPage(busy, onLaunch, onStores = { onlyDownloads = false; DownloadsView.open = false; open = null }, back)
        else pages.SaveableStateProvider(brand?.id ?: "") {
            when (brand) {
                null -> StoreList(back) { open = it }
                StoreBrand.STEAM -> StorePage(brand, busy, onLaunch, back, clientGames = SteamGames::list, header = if (SteamClient.task.run { progress != null || error != null }) ({ SteamLoading() }) else null) { SteamSection(busy, onLaunch) }
                else -> StorePage(brand, busy, onLaunch, back)
            }
        }
    }
}

/** Icon and name of the store, the way back and [actions]. [below]: more in the bar, below them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreScaffold(
    brand: StoreBrand?, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, title: String = brand?.title ?: Lang.s(R.string.games_stores),
    below: @Composable () -> Unit = {}, content: @Composable BoxScope.() -> Unit
) = GlassPage(
    bar = {
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (brand != null) Icon(painterResource(brand.icon), contentDescription = null, modifier = Modifier.size(28.dp))
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(14.sp, MaterialTheme.typography.titleLarge.fontSize))
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = Lang.s(R.string.common_back)) } },
            actions = { if (!DownloadsView.open) DownloadsIcon(); actions() },
            colors = glassBarColors()
        )
        below()
    },
    content = content
)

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
    StoreScaffold(null, onBack) {
        PageList {
            StoreBrand.entries.forEach { b -> item(key = b.id) { StoreCard(b, states[b] ?: "…") { onOpen(b) } } }
        }
    }
}

@Composable
private fun StoreCard(brand: StoreBrand, state: String, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClickLabel = Lang.s(R.string.games_open_spoken, brand.title), onClick = onOpen),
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
        title = { Text(Lang.s(R.string.stores_uninstall_title, g.title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Lang.s(R.string.stores_uninstall_about, used?.let { size(it, mib = true) } ?: "…"))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        // One below the other: three do not fit side by side on a phone, and other languages need more room.
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val size = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                Button(enabled = !working, modifier = size, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError), onClick = {
                    working = true
                    scope.launch {
                        error = withContext(Dispatchers.IO) { StoreInstall.uninstall(ctx, g) }
                        working = false
                        if (error == null) onClose()
                    }
                }) { Text(Lang.s(if (working) R.string.stores_uninstalling else R.string.stores_uninstall), textAlign = TextAlign.Center) }
                if (onShortcutOnly != null) OutlinedButton(onClick = onShortcutOnly, enabled = !working, modifier = size) { Text(Lang.s(R.string.stores_shortcut_only), textAlign = TextAlign.Center) }
                TextButton(onClick = onClose, enabled = !working, modifier = size) { Text(Lang.s(R.string.common_cancel)) }
            }
        }
    )
}

/** A question before a start, or why one failed. The buttons are one below the other: long texts do not fit side by side on a phone. */
@Composable
fun QuestionDialog(title: String, text: String, yes: String, onYes: () -> Unit, skip: String, onSkip: (() -> Unit)?, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val size = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            Button(onClick = { onClose(); onYes() }, modifier = size) { Text(yes, textAlign = TextAlign.Center) }
            if (onSkip != null) OutlinedButton(onClick = { onClose(); onSkip() }, modifier = size) { Text(skip, textAlign = TextAlign.Center) }
            TextButton(onClick = onClose, modifier = size) { Text(Lang.s(R.string.common_cancel)) }
        }
    }
)
