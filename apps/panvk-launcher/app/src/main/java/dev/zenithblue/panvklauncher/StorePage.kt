// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class GameFilter(val label: String) { ALL("All"), INSTALLED("Installed"), NOT_INSTALLED("Not installed") }

/** One game on the page of a store: owned by the account, installed by PanPlay ([local]) or by the store's own program ([client]). */
class StoreEntry(val owned: StoreTitle?, val local: StoreGame?, val client: SteamGame? = null) {
    val id get() = local?.id ?: client?.id ?: owned!!.id
    val title get() = local?.title ?: client?.name ?: owned!!.title
    val installed get() = local?.installed ?: client?.ready ?: false
    val here get() = local != null || client != null
    /** In bytes, 0: only the details know it. */
    val size get() = client?.size ?: owned?.size ?: 0
}

/** The games on the device first, also without a list of the account. A game matches when it has every word of [search]. */
internal fun storeEntries(
    owned: List<StoreTitle>, local: List<StoreGame>, filter: GameFilter, search: String, client: List<SteamGame> = emptyList()
): List<StoreEntry> {
    val titles = owned.associateBy { it.id }
    val ours = local.mapTo(HashSet()) { it.id }
    val here = client.mapTo(HashSet(ours)) { it.id }
    return (local.map { StoreEntry(titles[it.id], it) } + client.filter { it.id !in ours }.map { StoreEntry(titles[it.id], null, it) } + owned.filter { it.id !in here }.map { StoreEntry(it, null) })
        .filter { filter == GameFilter.ALL || it.installed == (filter == GameFilter.INSTALLED) }
        .filter { found(search, it.title) }
}

/** Why the list or the size of a game is not there. Not [StoreInstall.errorText], which speaks of a download that can go on. */
internal fun listError(t: Throwable, store: String): String = when (t) {
    is UserMessage -> t.text
    is HttpFail -> "$store did not answer as expected. Try again later. (${t.message})"
    is IOException -> "No connection to $store. Check your internet connection and try again."
    else -> "The games of $store could not be read. (${t.javaClass.simpleName})"
}

/** The lists of this run of the app, so that a way back to a page does not load again. */
private val ownedGames = mutableStateMapOf<String, List<StoreTitle>>()

/**
 * The page of a store: sign in, install, continue, play, check and uninstall games. [clientGames]: what the store's own program has
 * installed, [header] a row above the games, and [advanced] what the menu has for that program.
 */
@Composable
fun StorePage(
    brand: StoreBrand, wineBusy: Boolean, onLaunch: (Shortcut) -> Unit, onBack: () -> Unit,
    clientGames: ((Context) -> List<SteamGame>)? = null, header: (@Composable () -> Unit)? = null, advanced: (@Composable () -> Unit)? = null
) {
    val store = remember { brand.api }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val queue = StoreInstall.queue(ctx)
    val running by remember { derivedStateOf { queue.running?.key } } // the page does not draw again for every second
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var reload by remember { mutableIntStateOf(0) }
    var changed by remember { mutableIntStateOf(0) }
    var signedIn by remember { mutableStateOf<Boolean?>(null) } // null: not known yet
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(GameFilter.ALL) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<StoreGame?>(null) }
    var askSignOut by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    var askSteam by remember { mutableStateOf(false) }
    val owned = ownedGames[brand.id]

    // Installed and paused games come from the device: they are there without a network and without a sign-in.
    val local by produceState<List<StoreGame>?>(null, queue.revision, running, changed) {
        value = withContext(Dispatchers.IO) { gamesHere(ctx, brand.id) }
    }
    val client by produceState<List<SteamGame>?>(if (clientGames == null) emptyList() else null, wineBusy, reload) {
        if (clientGames != null) value = withContext(Dispatchers.IO) { clientGames(ctx) }
    }
    val onTab by produceState(emptySet<String>(), queue.revision, changed) {
        value = withContext(Dispatchers.IO) { ShortcutStore.list(ctx).filter { it.store == brand.id }.map { it.storeId }.toSet() }
    }
    suspend fun checkSignIn() {
        signedIn = withContext(Dispatchers.IO) { signedIn(ctx, brand.id) }
        // Directly after the sign-in, and only until it is answered.
        if (signedIn == true && brand == StoreBrand.STEAM && !StoreDemo.on && SteamHost.allowed(ctx) == null) askSteam = true
    }
    LaunchedEffect(reload) {
        error = null
        if (store == null) return@LaunchedEffect
        checkSignIn()
        if (signedIn != true) { ownedGames.remove(brand.id); return@LaunchedEffect }
        if (reload == 0 && ownedGames[brand.id] != null) return@LaunchedEffect
        loading = true
        try {
            val all = store.games(ctx)
            ownedGames[brand.id] = all
            if (!StoreDemo.on) prefs.edit().putInt(countKey(brand.id), all.size).apply()
        } catch (e: CancellationException) { throw e }
        catch (t: Throwable) {
            error = listError(t, brand.title)
            checkSignIn() // the store may have refused the tokens
            if (signedIn != true) ownedGames.remove(brand.id)
        } finally { loading = false }
    }
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) reload++ }

    /** Closes the details, which would cover the text. */
    fun refuse(why: String?) { error = why; if (why != null) open = null }
    fun signOut() {
        queue.all.forEach { if (it.store == brand.id) queue.pause(it.key) }
        scope.launch {
            withContext(Dispatchers.IO) {
                store?.signOut(ctx)
                if (StoreDemo.on) return@withContext
                if (brand == StoreBrand.STEAM) SteamHost.left(ctx)?.let { t -> withContext(Dispatchers.Main) { android.widget.Toast.makeText(ctx, t, android.widget.Toast.LENGTH_LONG).show() } }
                prefs.edit().remove(countKey(brand.id)).apply()
                Covers.forget(ctx, brand.id, gamesHere(ctx, brand.id).map { it.id }.toSet())
            }
            reload++
        }
    }
    fun install(e: StoreEntry) {
        if (store == null) return
        val game = e.owned ?: e.local!!.let { StoreTitle(it.id, it.title, it.link, it.note, offline = it.offline, ownership = it.ownership) }
        StoreInstall.start(ctx, store.id, game)
    }
    fun play(g: StoreGame) {
        if (StoreDemo.on) return
        scope.launch {
            val (entry, why) = withContext(Dispatchers.IO) { StoreInstall.entry(ctx, g) }
            if (entry != null) onLaunch(entry) else refuse(why)
        }
    }
    fun playClient(g: SteamGame) {
        if (StoreDemo.on) return
        if (!prefs.getBoolean(SteamClient.ACCEPTED, false)) return refuse("Open ${brand.title} once: it is in the menu of this page, under \"Advanced\". It shows what you should know first.")
        scope.launch { withContext(Dispatchers.IO) { SteamGames.entry(ctx, g) }?.let(onLaunch) }
    }

    val everything = remember(owned, local, client) { storeEntries(owned.orEmpty(), local.orEmpty(), GameFilter.ALL, "", client.orEmpty()) }
    val entries = remember(owned, local, client, filter, search) { storeEntries(owned.orEmpty(), local.orEmpty(), filter, search, client.orEmpty()) }
    val any = everything.isNotEmpty()
    val first = loading && owned == null
    val ghosts = first && filter != GameFilter.INSTALLED && search.isBlank()
    val grid = rememberGamesState()
    BackHandler(enabled = search.isNotEmpty()) { search = "" }
    LaunchedEffect(signedIn) { if (signedIn == false) grid.scrollToItem(0) } // the grid stays at the first game when something comes above it

    StoreScaffold(brand, onBack, actions = {
        if (signedIn == true || clientGames != null) {
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Load again") }, onClick = { menu = false; reload++ }, enabled = !loading, modifier = Modifier.heightIn(min = 48.dp))
                    if (advanced != null) DropdownMenuItem(text = { Text("Advanced") }, onClick = { menu = false; showAdvanced = true }, modifier = Modifier.heightIn(min = 48.dp))
                    if (signedIn == true) DropdownMenuItem(text = { Text("Sign out") }, onClick = { menu = false; askSignOut = true }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }, below = {
        // Not in the grid: there it would be above what the user has scrolled to.
        error?.takeIf { any || signedIn != true }?.let { ErrorBanner(it, onDismiss = { error = null }, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) }
    }) {
        GameGrid(state = grid) {
            if (header != null) wide("header") { header() }
            if (signedIn == false && store != null && local != null && client != null) wide("sign-in") {
                val button = @Composable { Button(onClick = { signIn.launch(Intent(ctx, store.signInPage)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Sign in") } }
                // With games on the device, those are what the page is for.
                if (any) StoreRow(brand, "Not signed in", "Sign in to see all games that you own.") { button() }
                else EmptyState(ImageVector.vectorResource(brand.icon), "Sign in to ${brand.title}", "See the games that you own and install them on this device.") { button() }
            }
            if (any || first) {
                wide("search") {
                    // One line where the search field keeps a useful width beside the filters, else two.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f, fill = false).widthIn(min = 320.dp)) { SearchRow(search, { search = it }, enabled = any) }
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GameFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, enabled = any, label = { Text(f.label) }, modifier = Modifier.heightIn(min = 48.dp)) }
                        }
                    }
                }
            }
            items(entries, key = { "g-" + it.id }, contentType = { "game" }) { e ->
                StoreTile(brand, e, wineBusy, onOpen = { open = e.id }, onContinue = { install(e) }, onPlay = ::play, onPlayClient = ::playClient)
            }
            if (ghosts) items(12, contentType = { "ghost" }) { GhostTile() }
            when {
                entries.isNotEmpty() || first -> {}
                any -> wide("nothing") { NothingFound(search) { search = ""; filter = GameFilter.ALL } }
                signedIn == false || local == null || client == null -> {}
                store == null -> wide("empty") {
                    EmptyState(Icons.Rounded.SportsEsports, "No ${brand.title} games yet", "A game that you install inside ${brand.title} shows here with its own Play button.")
                }
                signedIn == null -> {}
                error != null -> wide("offline") {
                    EmptyState(Icons.Rounded.CloudOff, "Your games are not loaded", error.orEmpty()) { Button(onClick = { reload++ }) { Text("Try again") } }
                }
                else -> wide("empty") { EmptyState(Icons.Rounded.SportsEsports, "No Windows games", "This account has no games for Windows. Tap “Load again” in the menu after you get a game on ${brand.title}'s website.") }
            }
        }
        // Over the grid, so that nothing moves when the list is there.
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = LocalBarHeight.current))
            Surface(Modifier.align(Alignment.BottomCenter).padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.inverseSurface) {
                Text("Loading your ${brand.title} library…", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    val shown = open?.let { id -> everything.firstOrNull { it.id == id } }
    if (shown != null) StoreSheet(
        brand, store, shown, wineBusy, onTab = shown.id in onTab, onClose = { open = null },
        onInstall = { install(shown) }, onPlay = ::play, onPlayClient = ::playClient, onRemove = { removing = it },
        onAddToTab = { g -> scope.launch { refuse(withContext(Dispatchers.IO) { StoreInstall.addShortcut(ctx, g) }); changed++ } }
    )
    removing?.let { UninstallDialog(it, onShortcutOnly = null) { removing = null; changed++ } }
    if (showAdvanced && advanced != null) AlertDialog(
        onDismissRequest = { showAdvanced = false },
        title = { Text("Advanced") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${brand.title}'s own window and its start modes. Your games do not need them.")
                advanced()
            }
        },
        confirmButton = { TextButton(onClick = { showAdvanced = false }) { Text("Close") } }
    )
    if (askSteam) QuestionDialog(
        SteamHost.TITLE, SteamHost.QUESTION, "Allow and continue", { SteamHost.answer(ctx, true) }, "Not now", { SteamHost.answer(ctx, false) }
    ) { askSteam = false }
    if (askSignOut) AlertDialog(
        onDismissRequest = { askSignOut = false },
        title = { Text("Sign out of ${brand.title}?") },
        text = {
            Text("Installed games stay. Downloads pause, and you can continue them after you sign in again." +
                if (brand == StoreBrand.STEAM) "\n\nPanPlay also deletes the sign-ins that Steam itself has kept on this device. Saves stay." else "")
        },
        confirmButton = { TextButton(onClick = { askSignOut = false; signOut() }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { askSignOut = false }) { Text("Cancel") } }
    )
}

/** One line above the games, with its button and its menu as [actions]. [bar]: a progress bar below, with [progress] if that is known. */
@Composable
internal fun StoreRow(brand: StoreBrand, title: String, state: String, bar: Boolean = false, progress: Float? = null, actions: @Composable RowScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            // The actions go below the text where a word of it would not fit beside them.
            FlowRow(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 12.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(painterResource(brand.icon), contentDescription = null, modifier = Modifier.size(24.dp))
                    Column {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        Text(state, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
            }
            if (bar) { if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
    }

@Composable
private fun PauseButton(d: Download, modifier: Modifier) {
    val queue = StoreInstall.queue(LocalContext.current)
    OutlinedButton(onClick = { queue.pause(d.key) }, modifier = modifier) { Text("Pause") }
}

internal fun stateOf(e: StoreEntry) = when {
    e.installed -> "Installed"
    e.here -> "Not finished" + if (e.local == null) e.client?.progress?.let { ", ${(it * 100).toInt()} %" }.orEmpty() else ""
    e.owned?.blocked == true -> "Not available here"
    else -> "Not installed"
}

internal enum class TileAction { PAUSE, CONTINUE, PLAY, PLAY_CLIENT, WHY, INSTALL }

/** What the button of a game does. First its place [d] in the queue: a game that waits for its first file has no folder yet. */
internal fun actionOf(e: StoreEntry, d: Download?) = when {
    d?.active == true -> TileAction.PAUSE
    d != null && d.state != LoadState.DONE -> TileAction.CONTINUE
    e.local != null -> if (e.local.installed) TileAction.PLAY else TileAction.CONTINUE
    e.client != null -> TileAction.PLAY_CLIENT
    e.owned?.blocked == true -> TileAction.WHY
    else -> TileAction.INSTALL
}

/** Large games in GiB: "71 526 MiB" says little. */
internal fun sizeText(bytes: Long) = if (bytes < 1L shl 30) mib(bytes) else "%.1f GiB".format(bytes / (1L shl 30).toDouble())

@Composable
private fun StoreTile(
    brand: StoreBrand, e: StoreEntry, wineBusy: Boolean, onOpen: () -> Unit, onContinue: () -> Unit,
    onPlay: (StoreGame) -> Unit, onPlayClient: (SteamGame) -> Unit
) {
    val queue = StoreInstall.queue(LocalContext.current)
    val load by remember(brand, e.id) { derivedStateOf { queue.find("${brand.id}/${e.id}")?.takeIf { it.state != LoadState.DONE } } }
    val d = load
    val progress = if (d?.state == LoadState.RUNNING) queue.progress else null // only this card draws again every second
    val wide = (if (gamesAsList()) Modifier else Modifier.fillMaxWidth()).heightIn(min = 48.dp)
    GameTile(
        e.title, listOf(d?.let { loadText(it, progress) } ?: stateOf(e).let { if (e.size > 0 && '%' !in it) "$it, ${sizeText(e.size)}" else it }), onOpen, "Details of ${e.title}",
        cover = {
            Cover(e.title, brand.id, e.id, e.owned?.image.orEmpty())
            if (d?.state == LoadState.RUNNING) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                val p = progress?.part
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    ) {
        when (actionOf(e, d)) {
            TileAction.PAUSE -> PauseButton(d!!, wide)
            TileAction.CONTINUE -> Button(onClick = { if (d != null) queue.resume(d.key) else onContinue() }, modifier = wide) { Text(goOnText(d)) }
            TileAction.PLAY -> Button(onClick = { onPlay(e.local!!) }, enabled = !wineBusy, modifier = wide) { Text("Play") }
            TileAction.PLAY_CLIENT -> Button(onClick = { onPlayClient(e.client!!) }, enabled = !wineBusy, modifier = wide) { Text(if (e.client!!.ready) "Play" else "Continue") }
            // The sheet has the size and the free space, and asks there.
            TileAction.WHY -> OutlinedButton(onClick = onOpen, modifier = wide) { Text("Why?") }
            TileAction.INSTALL -> FilledTonalButton(onClick = onOpen, modifier = wide) { Text("Install") }
        }
    }
}

@Composable
private fun StoreSheet(
    brand: StoreBrand, store: StoreApi?, e: StoreEntry, wineBusy: Boolean, onTab: Boolean, onClose: () -> Unit,
    onInstall: () -> Unit, onPlay: (StoreGame) -> Unit, onPlayClient: (SteamGame) -> Unit, onRemove: (StoreGame) -> Unit, onAddToTab: (StoreGame) -> Unit
) {
    val ctx = LocalContext.current
    val local = e.local
    val client = e.client
    val owned = e.owned
    val queue = StoreInstall.queue(ctx)
    val load = queue.find("${brand.id}/${e.id}")?.takeIf { it.state != LoadState.DONE }
    val tone = if (e.installed) Tone.Ok else if (e.here) Tone.Warn else Tone.Neutral
    GameSheet(e.title, load?.let { loadText(it, queue.progress) } ?: stateOf(e), tone, onClose, cover = { Cover(e.title, brand.id, e.id, owned?.image.orEmpty()) }) {
        val note = owned?.note?.ifEmpty { null } ?: local?.note.orEmpty()
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        val free = remember(queue.revision) { sizeText(ctx.filesDir.usableSpace) }
        load?.reason?.ifEmpty { null }?.let { if (load.state == LoadState.FAILED) ErrorBanner(it) else Text(it) }
        load?.info?.ifEmpty { null }?.let { Text(it, color = dim) }
        if (note.isNotEmpty()) Text(note, color = dim)
        if (queue.all.isEmpty()) NotificationNotice()
        when {
            load?.active == true -> {
                val p = if (load.state == LoadState.RUNNING) queue.progress else null
                BusyCard(listOf(loadText(load, p), loadFacts(load, p)).filter { it.isNotEmpty() }.joinToString(", "), p?.part ?: if (load.total > 0) load.done.toFloat() / load.total else 0f)
                PauseButton(load, Modifier.fillMaxWidth().heightIn(min = 48.dp))
                ShowDownload(onClose)
            }
            local != null -> {
                val used by produceState<Long?>(null, local) { value = withContext(Dispatchers.IO) { StoreInstall.used(ctx, local) } }
                Facts("On this device" to (used?.let(::sizeText) ?: "…"), "Free space" to free)
                if (local.installed) {
                    if (local.dependencies.isNotEmpty()) Text("This game may need: ${local.dependencies.joinToString()}. PanPlay does not install them with the game.", color = dim)
                    if (local.dependencies.isNotEmpty()) TextButton(onClick = { onClose(); RequirementsView.show() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Game requirements") }
                    if (!onTab) Text("This game is not on the Games tab.", color = dim)
                    BigButton("Play", !wineBusy) { onPlay(local) }
                    if (load != null) { // its files are checked
                        OutlinedButton(onClick = { queue.resume(load.key) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(goOnText(load)) }
                        ShowDownload(onClose)
                    }
                } else {
                    Text("The loaded files are kept.", color = dim)
                    WifiSwitch()
                    BigButton(goOnText(load), true) { if (load != null) queue.resume(load.key) else onInstall() }
                    if (load != null) ShowDownload(onClose)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (local.installed && !onTab) OutlinedButton(onClick = { onAddToTab(local) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add to Games") }
                    if (local.installed) OutlinedButton(onClick = { StoreInstall.check(ctx, local) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Check files") }
                    OutlinedButton(onClick = { onRemove(local) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (local.installed) "Uninstall" else "Delete") }
                }
            }
            load != null -> {
                Facts("Loaded" to loadFacts(load, null).ifEmpty { "…" }, "Free space" to free)
                WifiSwitch()
                BigButton(goOnText(load), true) { queue.resume(load.key) }
                ShowDownload(onClose)
            }
            client != null -> {
                Facts("On this device" to sizeText(client.size), "Free space" to free)
                Text(
                    "${brand.title} itself updates, checks and uninstalls this game: open ${brand.title} and its library. " +
                        if (client.ready) "Play also puts the game on the Games tab, where it can have its own settings." else "Continue opens ${brand.title}, which loads the rest.",
                    color = dim
                )
                BigButton(if (client.ready) "Play" else "Continue", !wineBusy) { onPlayClient(client) }
            }
            owned != null && store != null && !owned.blocked -> {
                // Reads the file list first, so that the question has the size.
                val size by produceState<Result<Long>?>(null, owned.id) {
                    value = try { Result.success(withContext(Dispatchers.IO) { StoreInstall.size(ctx, store, owned) }) }
                    catch (e: CancellationException) { throw e }
                    catch (t: Throwable) { Result.failure(t) }
                }
                val s = size
                if (s?.isFailure == true) ErrorBanner(listError(s.exceptionOrNull()!!, brand.title))
                else Facts("Size" to (s?.let { sizeText(it.getOrThrow()) } ?: "Reading the file list…"), "Free space" to free)
                WifiSwitch()
                Text("Removing PanPlay also removes this game.", style = MaterialTheme.typography.bodySmall, color = dim)
                BigButton("Install", s?.isSuccess == true) { onInstall(); onClose() }
            }
        }
    }
}

@Composable
private fun ShowDownload(onClose: () -> Unit) =
    OutlinedButton(onClick = { onClose(); DownloadsView.open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Show download") }

/** Short values side by side. */
@Composable
fun Facts(vararg facts: Pair<String, String>) = Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    facts.forEach { (label, value) -> LabeledValue(label, value, Modifier.weight(1f)) }
}

@Composable
fun BigButton(text: String, enabled: Boolean, onClick: () -> Unit) =
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }

/** [StoreInstall.WIFI_ONLY], one switch for all games. */
@Composable
fun WifiSwitch() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var on by remember { mutableStateOf(prefs.getBoolean(StoreInstall.WIFI_ONLY, true)) }
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) {
            on = it
            prefs.edit().putBoolean(StoreInstall.WIFI_ONLY, it).apply()
            if (!it) StoreInstall.queue(ctx).resumeAuto() // what still has no network pauses again
        }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Load games only on Wi-Fi", Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}
