// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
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
    val words = search.lowercase().split(' ').filter { it.isNotEmpty() }
    return (local.map { StoreEntry(titles[it.id], it) } + client.filter { it.id !in ours }.map { StoreEntry(titles[it.id], null, it) } + owned.filter { it.id !in here }.map { StoreEntry(it, null) })
        .filter { filter == GameFilter.ALL || it.installed == (filter == GameFilter.INSTALLED) }
        .filter { e -> e.title.lowercase().let { t -> words.all { it in t } } }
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
 * installed, and [header] the card of that program.
 */
@Composable
fun StorePage(
    brand: StoreBrand, wineBusy: Boolean, onLaunch: (Shortcut) -> Unit, onBack: () -> Unit,
    clientGames: ((Context) -> List<SteamGame>)? = null, header: (@Composable () -> Unit)? = null
) {
    val store = remember { brand.api }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val task = StoreInstall.task
    val busy by remember { derivedStateOf { task.progress != null } } // the page does not draw again for every MiB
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
    val owned = ownedGames[brand.id]

    // Installed and paused games come from the device: they are there without a network and without a sign-in.
    val local by produceState<List<StoreGame>?>(null, task.revision, StoreInstall.loading, changed) {
        value = withContext(Dispatchers.IO) { gamesHere(ctx, brand.id) }
    }
    val client by produceState<List<SteamGame>?>(if (clientGames == null) emptyList() else null, wineBusy, reload) {
        if (clientGames != null) value = withContext(Dispatchers.IO) { clientGames(ctx) }
    }
    val onTab by produceState(emptySet<String>(), task.revision, changed) {
        value = withContext(Dispatchers.IO) { ShortcutStore.list(ctx).filter { it.store == brand.id }.map { it.storeId }.toSet() }
    }
    suspend fun checkSignIn() { signedIn = withContext(Dispatchers.IO) { signedIn(ctx, brand.id) } }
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
        scope.launch {
            withContext(Dispatchers.IO) {
                store?.signOut(ctx)
                if (StoreDemo.on) return@withContext
                prefs.edit().remove(countKey(brand.id)).apply()
                Covers.forget(ctx, brand.id, gamesHere(ctx, brand.id).map { it.id }.toSet())
            }
            reload++
        }
    }
    fun install(e: StoreEntry) {
        if (store == null) return
        val game = e.owned ?: e.local!!.let { StoreTitle(it.id, it.title, it.link, it.note, offline = it.offline, ownership = it.ownership) }
        if (StoreDemo.on) StoreDemo.load(e.id, e.title) else StoreInstall.start(ctx, store, game)
    }
    fun play(g: StoreGame) {
        if (StoreDemo.on) return
        scope.launch {
            val (entry, why) = withContext(Dispatchers.IO) {
                fun find() = ShortcutStore.list(ctx).firstOrNull { StoreInstall.ours(it, g, StoreInstall.root(ctx, g.store, g.id)) }
                find()?.let { it to null } ?: StoreInstall.addShortcut(ctx, g).let { find() to it }
            }
            if (entry != null) onLaunch(entry) else refuse(why)
        }
    }
    fun playClient(g: SteamGame) {
        if (StoreDemo.on) return
        if (!prefs.getBoolean(SteamClient.ACCEPTED, false)) return refuse("Start ${brand.title} once with the button on this page. It shows what you should know first.")
        scope.launch { withContext(Dispatchers.IO) { SteamGames.entry(ctx, g) }?.let(onLaunch) }
    }

    val everything = remember(owned, local, client) { storeEntries(owned.orEmpty(), local.orEmpty(), GameFilter.ALL, "", client.orEmpty()) }
    val entries = remember(owned, local, client, filter, search) { storeEntries(owned.orEmpty(), local.orEmpty(), filter, search, client.orEmpty()) }
    val any = everything.isNotEmpty()
    val grid = rememberLazyGridState()
    LaunchedEffect(signedIn) { if (signedIn == false) grid.scrollToItem(0) } // the grid stays at the first game when something comes above it

    StoreScaffold(brand, onBack, actions = {
        if (signedIn == true || clientGames != null) IconButton(onClick = { reload++ }, enabled = !loading) { Icon(Icons.Rounded.Refresh, contentDescription = "Load again") }
        if (signedIn == true) {
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Sign out") }, onClick = { menu = false; signOut() }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
    }) { m ->
        Column(m) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            // Not in the grid: there they would be above what the user has scrolled to.
            Column(Modifier.padding(horizontal = 16.dp)) {
                task.error?.let { ErrorBanner(it, onDismiss = { task.error = null }) }
                error?.takeIf { any || signedIn != true }?.let { ErrorBanner(it, onDismiss = { error = null }, Modifier.padding(top = 8.dp)) }
            }
            GameGrid(state = grid) {
                if (header != null) wide("header") { header() }
                if (signedIn == false && store != null) wide("sign-in") {
                    EmptyState(ImageVector.vectorResource(brand.icon), "Sign in to ${brand.title}", "See the games that you own and install them on this device.") {
                        Button(onClick = { signIn.launch(Intent(ctx, store.signInPage)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Sign in") }
                    }
                }
                if (any) {
                    wide("search") {
                        // One line on a tablet, two on a phone.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            SearchField(search) { search = it }
                            GameFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) }, modifier = Modifier.heightIn(min = 48.dp)) }
                        }
                    }
                }
                // A game of the other store, or one that the filter hides.
                val loadingId = StoreInstall.loading
                if (loadingId != null && entries.none { it.id == loadingId }) wide("busy") { OtherDownload() }
                items(entries, key = { "g-" + it.id }, contentType = { "game" }) { e ->
                    StoreTile(brand, e, busy, wineBusy, onOpen = { open = e.id }, onContinue = { install(e) }, onPlay = ::play, onPlayClient = ::playClient)
                }
                when {
                    entries.isNotEmpty() -> {}
                    any -> wide("nothing") {
                        EmptyState(Icons.Rounded.SearchOff, "No game found", if (search.isBlank()) "No game is in this list." else "No game here has “${search.trim()}” in its name.") {
                            OutlinedButton(onClick = { search = ""; filter = GameFilter.ALL }) { Text("Show all games") }
                        }
                    }
                    signedIn == false || local == null || client == null -> {}
                    store == null -> wide("empty") {
                        EmptyState(Icons.Rounded.SportsEsports, "No ${brand.title} games yet", "A game that you install inside ${brand.title} shows here with its own Play button.")
                    }
                    error != null -> wide("offline") {
                        EmptyState(Icons.Rounded.CloudOff, "Your games are not loaded", error.orEmpty()) { Button(onClick = { reload++ }) { Text("Try again") } }
                    }
                    owned == null -> items(12, contentType = { "ghost" }) { GhostTile() }
                    else -> wide("empty") { EmptyState(Icons.Rounded.SportsEsports, "No Windows games", "This account has no games for Windows. Tap “Load again” after you get a game on ${brand.title}'s website.") }
                }
            }
        }
    }

    val shown = open?.let { id -> everything.firstOrNull { it.id == id } }
    if (shown != null) StoreSheet(
        brand, store, shown, busy, wineBusy, onTab = shown.id in onTab, onClose = { open = null },
        onInstall = { install(shown) }, onPlay = ::play, onPlayClient = ::playClient, onRemove = { removing = it },
        onAddToTab = { g -> scope.launch { refuse(withContext(Dispatchers.IO) { StoreInstall.addShortcut(ctx, g) }); changed++ } }
    )
    removing?.let { UninstallDialog(it, onShortcutOnly = null) { removing = null; changed++ } }
}

@Composable
private fun SearchField(text: String, onText: (String) -> Unit) = OutlinedTextField(
    text, onText, Modifier.widthIn(max = 480.dp).fillMaxWidth(), placeholder = { Text("Search your games") }, singleLine = true, shape = MaterialTheme.shapes.medium,
    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
    trailingIcon = if (text.isEmpty()) null else ({ IconButton(onClick = { onText("") }) { Icon(Icons.Rounded.Close, contentDescription = "Clear the search") } })
)

/** Reads the progress itself: only this part draws again while a game loads. */
@Composable
private fun OtherDownload() = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    StoreInstall.task.progress?.let { BusyCard(it.first, it.second) }
    PauseButton(Modifier)
}

@Composable
private fun PauseButton(modifier: Modifier) = OutlinedButton(onClick = { StoreInstall.task.cancel() }, modifier = modifier) { Text("Pause") }

internal fun stateOf(e: StoreEntry) = when {
    e.installed -> "Installed"
    e.here -> "Not finished" + if (e.local == null) e.client?.progress?.let { ", ${(it * 100).toInt()} %" }.orEmpty() else ""
    e.owned?.blocked == true -> "Not available here"
    else -> "Not installed"
}

/** Large games in GiB: "71 526 MiB" says little. */
internal fun sizeText(bytes: Long) = if (bytes < 1L shl 30) mib(bytes) else "%.1f GiB".format(bytes / (1L shl 30).toDouble())

/** "Downloading X: 1 MiB of 9 MiB" is too long for a card. */
internal fun shortProgress(p: Pair<String, Float?>): String =
    p.second?.let { "Downloading, ${(it * 100).toInt()} %" } ?: (p.first.substringBefore(' ').trimEnd('…') + "…")

@Composable
private fun StoreTile(
    brand: StoreBrand, e: StoreEntry, busy: Boolean, wineBusy: Boolean, onOpen: () -> Unit, onContinue: () -> Unit,
    onPlay: (StoreGame) -> Unit, onPlayClient: (SteamGame) -> Unit
) {
    val progress = if (StoreInstall.loading == e.id) StoreInstall.task.progress else null
    val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    GameTile(
        e.title, listOf(progress?.let(::shortProgress) ?: stateOf(e).let { if (e.size > 0 && '%' !in it) "$it, ${sizeText(e.size)}" else it }), onOpen, "Details of ${e.title}",
        cover = {
            Cover(e.title, brand.id, e.id, e.owned?.image.orEmpty())
            if (progress != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                val p = progress.second
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    ) {
        val local = e.local
        val client = e.client
        when {
            progress != null -> PauseButton(wide)
            local?.installed == true -> Button(onClick = { onPlay(local) }, enabled = !wineBusy, modifier = wide) { Text("Play") }
            local != null -> Button(onClick = onContinue, enabled = !busy, modifier = wide) { Text("Continue") }
            client != null -> Button(onClick = { onPlayClient(client) }, enabled = !wineBusy, modifier = wide) { Text(if (client.ready) "Play" else "Continue") }
            // The sheet has the size and the free space, and asks there.
            e.owned?.blocked == true -> OutlinedButton(onClick = onOpen, modifier = wide) { Text("Why?") }
            else -> FilledTonalButton(onClick = onOpen, enabled = !busy, modifier = wide) { Text("Install") }
        }
    }
}

@Composable
private fun StoreSheet(
    brand: StoreBrand, store: StoreApi?, e: StoreEntry, busy: Boolean, wineBusy: Boolean, onTab: Boolean, onClose: () -> Unit,
    onInstall: () -> Unit, onPlay: (StoreGame) -> Unit, onPlayClient: (SteamGame) -> Unit, onRemove: (StoreGame) -> Unit, onAddToTab: (StoreGame) -> Unit
) {
    val ctx = LocalContext.current
    val local = e.local
    val client = e.client
    val owned = e.owned
    val working = StoreInstall.loading == e.id
    val tone = if (e.installed) Tone.Ok else if (e.here) Tone.Warn else Tone.Neutral
    GameSheet(e.title, stateOf(e), tone, onClose, cover = { Cover(e.title, brand.id, e.id, owned?.image.orEmpty()) }) {
        val note = owned?.note?.ifEmpty { null } ?: local?.note.orEmpty()
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        val free = remember(busy) { sizeText(ctx.filesDir.usableSpace) }
        StoreInstall.task.error?.let { ErrorBanner(it, onDismiss = { StoreInstall.task.error = null }) }
        if (note.isNotEmpty()) Text(note, color = dim)
        when {
            working -> {
                StoreInstall.task.progress?.let { BusyCard(it.first, it.second) }
                PauseButton(Modifier.fillMaxWidth().heightIn(min = 48.dp))
            }
            local != null -> {
                val used by produceState<Long?>(null, local) { value = withContext(Dispatchers.IO) { StoreInstall.used(ctx, local) } }
                Facts("On this device" to (used?.let(::sizeText) ?: "…"), "Free space" to free)
                if (local.installed) {
                    if (local.dependencies.isNotEmpty()) Text("This game may need: ${local.dependencies.joinToString()}. PanPlay does not install them.", color = dim)
                    if (!onTab) Text("This game is not on the Games tab.", color = dim)
                    BigButton("Play", !wineBusy) { onPlay(local) }
                } else {
                    Text("The loaded files are kept.", color = dim)
                    WifiSwitch()
                    BigButton("Continue", !busy, onInstall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (local.installed && !onTab) OutlinedButton(onClick = { onAddToTab(local) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add to Games") }
                    if (local.installed) OutlinedButton(onClick = { StoreInstall.check(ctx, local) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Check files") }
                    OutlinedButton(onClick = { onRemove(local) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (local.installed) "Uninstall" else "Delete") }
                }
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
                BigButton("Install", s?.isSuccess == true && !busy) { onInstall(); onClose() }
            }
        }
    }
}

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
private fun WifiSwitch() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var on by remember { mutableStateOf(prefs.getBoolean(StoreInstall.WIFI_ONLY, true)) }
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { on = it; prefs.edit().putBoolean(StoreInstall.WIFI_ONLY, it).apply() }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Load games only on Wi-Fi", Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = null)
    }
}
