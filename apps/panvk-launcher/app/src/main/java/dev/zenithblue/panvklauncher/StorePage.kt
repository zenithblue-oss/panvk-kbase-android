// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.items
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

/** One game on the page of a store: owned by the account, on the device, or both. */
class StoreEntry(val owned: StoreTitle?, val local: StoreGame?) {
    val id get() = local?.id ?: owned!!.id
    val title get() = local?.title ?: owned!!.title
    val installed get() = local?.installed == true
}

/** The games on the device first, also without a list of the account. A game matches when it has every word of [search]. */
internal fun storeEntries(owned: List<StoreTitle>, local: List<StoreGame>, filter: GameFilter, search: String): List<StoreEntry> {
    val titles = owned.associateBy { it.id }
    val here = local.mapTo(HashSet()) { it.id }
    val words = search.lowercase().split(' ').filter { it.isNotEmpty() }
    return (local.map { StoreEntry(titles[it.id], it) } + owned.filter { it.id !in here }.map { StoreEntry(it, null) })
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

/** The page of GOG or Epic: sign in, install, continue, play, check and uninstall games. */
@Composable
fun StorePage(brand: StoreBrand, store: StoreApi, wineBusy: Boolean, onLaunch: (Shortcut) -> Unit, onBack: () -> Unit) {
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
    val owned = ownedGames[store.id]

    // Installed and paused games come from the device: they are there without a network and without a sign-in.
    val local by produceState<List<StoreGame>?>(null, task.revision, StoreInstall.loading, changed) {
        value = withContext(Dispatchers.IO) { StoreInstall.list(ctx, store.id) }
    }
    val onTab by produceState(emptySet<String>(), task.revision, changed) {
        value = withContext(Dispatchers.IO) { ShortcutStore.list(ctx).filter { it.store == store.id }.map { it.storeId }.toSet() }
    }
    suspend fun checkSignIn() { signedIn = withContext(Dispatchers.IO) { StoreTokens.load(ctx, store.id) != null } }
    LaunchedEffect(reload) {
        error = null
        checkSignIn()
        if (signedIn != true) { ownedGames.remove(store.id); return@LaunchedEffect }
        if (reload == 0 && ownedGames[store.id] != null) return@LaunchedEffect
        loading = true
        try {
            val all = store.games(ctx)
            ownedGames[store.id] = all
            prefs.edit().putInt(countKey(store.id), all.size).apply()
        } catch (e: CancellationException) { throw e }
        catch (t: Throwable) {
            error = listError(t, brand.title)
            checkSignIn() // the store may have refused the tokens
            if (signedIn != true) ownedGames.remove(store.id)
        } finally { loading = false }
    }
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) reload++ }

    fun signOut() {
        scope.launch {
            withContext(Dispatchers.IO) {
                store.signOut(ctx)
                prefs.edit().remove(countKey(store.id)).apply()
                Covers.forget(ctx, store.id, StoreInstall.list(ctx, store.id).map { it.id }.toSet())
            }
            reload++
        }
    }
    fun install(e: StoreEntry) = StoreInstall.start(ctx, store, e.owned ?: StoreTitle(e.id, e.title))
    fun play(g: StoreGame) {
        scope.launch {
            val (entry, why) = withContext(Dispatchers.IO) {
                fun find() = ShortcutStore.list(ctx).firstOrNull { StoreInstall.ours(it, g, StoreInstall.root(ctx, g.store, g.id)) }
                find()?.let { it to null } ?: StoreInstall.addShortcut(ctx, g).let { find() to it }
            }
            if (entry != null) onLaunch(entry) else error = why
        }
    }

    val entries = remember(owned, local, filter, search) { storeEntries(owned.orEmpty(), local.orEmpty(), filter, search) }
    val any = owned.orEmpty().isNotEmpty() || local.orEmpty().isNotEmpty()

    StoreScaffold(brand, onBack, actions = {
        if (signedIn == true) {
            IconButton(onClick = { reload++ }, enabled = !loading) { Icon(Icons.Rounded.Refresh, contentDescription = "Load again") }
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
            GameGrid {
                task.error?.let { wide("task-error") { ErrorBanner(it, onDismiss = { task.error = null }) } }
                error?.takeIf { any || signedIn == false }?.let { wide("error") { ErrorBanner(it, onDismiss = { error = null }) } }
                if (signedIn == false) wide("sign-in") {
                    EmptyState(ImageVector.vectorResource(brand.icon), "Your ${brand.title} games", "Sign in to see the games that you own and to install them on this device.") {
                        Button(onClick = { signIn.launch(Intent(ctx, store.signInPage)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Sign in") }
                    }
                }
                if (any) {
                    wide("search") { SearchField(search) { search = it } }
                    wide("filter") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GameFilter.entries.forEach { f -> FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) }, modifier = Modifier.heightIn(min = 48.dp)) }
                        }
                    }
                }
                // A game of the other store, or one that the filter hides.
                val loadingId = StoreInstall.loading
                if (loadingId != null && entries.none { it.id == loadingId }) wide("busy") { OtherDownload() }
                items(entries, key = { "g-" + it.id }, contentType = { "game" }) { e ->
                    StoreTile(brand, e, busy, wineBusy, onOpen = { open = e.id }, onContinue = { install(e) }, onPlay = ::play)
                }
                when {
                    entries.isNotEmpty() -> {}
                    any -> wide("nothing") {
                        EmptyState(Icons.Rounded.SearchOff, "No game found", if (search.isBlank()) "No game is in this list." else "No game here has “${search.trim()}” in its name.") {
                            OutlinedButton(onClick = { search = ""; filter = GameFilter.ALL }) { Text("Show all games") }
                        }
                    }
                    signedIn == false || local == null -> {}
                    error != null -> wide("offline") {
                        EmptyState(Icons.Rounded.CloudOff, "Your games are not loaded", error.orEmpty()) { Button(onClick = { reload++ }) { Text("Try again") } }
                    }
                    owned == null -> items(12, contentType = { "ghost" }) { GhostTile() }
                    else -> wide("empty") { EmptyState(Icons.Rounded.SportsEsports, "No Windows games", "This account has no games for Windows. Games that you get on the website of ${brand.title} show here after “Load again”.") }
                }
            }
        }
    }

    val shown = open?.let { id -> remember(owned, local) { storeEntries(owned.orEmpty(), local.orEmpty(), GameFilter.ALL, "") }.firstOrNull { it.id == id } }
    if (shown != null) StoreSheet(
        brand, store, shown, busy, wineBusy, onTab = shown.id in onTab, onClose = { open = null },
        onInstall = { install(shown) }, onPlay = ::play, onRemove = { removing = it },
        onAddToTab = { g -> scope.launch { error = withContext(Dispatchers.IO) { StoreInstall.addShortcut(ctx, g) }; changed++ } }
    )
    removing?.let { UninstallDialog(it, onShortcutOnly = null) { removing = null; changed++ } }
}

@Composable
private fun SearchField(text: String, onText: (String) -> Unit) = OutlinedTextField(
    text, onText, Modifier.fillMaxWidth(), placeholder = { Text("Search your games") }, singleLine = true, shape = MaterialTheme.shapes.medium,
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

private fun stateOf(e: StoreEntry) = when {
    e.installed -> "Installed"
    e.local != null -> "Not finished"
    e.owned?.blocked == true -> "Not available here"
    else -> "Not installed"
}

/** "Downloading X: 1 MiB of 9 MiB" is too long for a card. */
internal fun shortProgress(p: Pair<String, Float?>): String =
    p.second?.let { "Downloading, ${(it * 100).toInt()} %" } ?: (p.first.substringBefore(' ').trimEnd('…') + "…")

@Composable
private fun StoreTile(
    brand: StoreBrand, e: StoreEntry, busy: Boolean, wineBusy: Boolean, onOpen: () -> Unit, onContinue: () -> Unit, onPlay: (StoreGame) -> Unit
) {
    val progress = if (StoreInstall.loading == e.id) StoreInstall.task.progress else null
    val wide = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    GameTile(
        e.title, listOf(progress?.let(::shortProgress) ?: stateOf(e)), onOpen, "Details of ${e.title}",
        cover = {
            Cover(e.title, brand.id, e.id, e.owned?.image.orEmpty())
            if (progress != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                val p = progress.second
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    ) {
        val local = e.local
        when {
            progress != null -> PauseButton(wide)
            local?.installed == true -> Button(onClick = { onPlay(local) }, enabled = !wineBusy, modifier = wide) { Text("Play") }
            local != null -> Button(onClick = onContinue, enabled = !busy, modifier = wide) { Text("Continue") }
            // The sheet has the size and the free space, and asks there.
            e.owned?.blocked == true -> OutlinedButton(onClick = onOpen, modifier = wide) { Text("Why?") }
            else -> FilledTonalButton(onClick = onOpen, enabled = !busy, modifier = wide) { Text("Install") }
        }
    }
}

@Composable
private fun StoreSheet(
    brand: StoreBrand, store: StoreApi, e: StoreEntry, busy: Boolean, wineBusy: Boolean, onTab: Boolean, onClose: () -> Unit,
    onInstall: () -> Unit, onPlay: (StoreGame) -> Unit, onRemove: (StoreGame) -> Unit, onAddToTab: (StoreGame) -> Unit
) {
    val ctx = LocalContext.current
    val local = e.local
    val owned = e.owned
    val working = StoreInstall.loading == e.id
    val tone = if (e.installed) Tone.Ok else if (local != null) Tone.Warn else Tone.Neutral
    GameSheet(e.title, stateOf(e), tone, onClose, cover = { Cover(e.title, brand.id, e.id, owned?.image.orEmpty()) }) {
        val note = owned?.note?.ifEmpty { null } ?: local?.note.orEmpty()
        val dim = MaterialTheme.colorScheme.onSurfaceVariant
        val free = remember(busy) { mib(ctx.filesDir.usableSpace) }
        if (note.isNotEmpty()) Text(note, color = dim)
        when {
            working -> {
                StoreInstall.task.progress?.let { BusyCard(it.first, it.second) }
                PauseButton(Modifier.fillMaxWidth().heightIn(min = 48.dp))
            }
            local != null -> {
                val used by produceState<Long?>(null, local) { value = withContext(Dispatchers.IO) { StoreInstall.used(ctx, local) } }
                Facts("On this device" to (used?.let(::mib) ?: "…"), "Free space" to free)
                if (local.installed) {
                    if (local.dependencies.isNotEmpty()) Text("This game may need: ${local.dependencies.joinToString()}. PanPlay does not install them.", color = dim)
                    if (!onTab) Text("This game is not on the Games tab.", color = dim)
                    BigButton("Play", !wineBusy) { onPlay(local) }
                } else {
                    Text("The loaded files are kept.", color = dim)
                    WifiSwitch()
                    BigButton("Continue", !busy, onInstall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (local.installed && !onTab) OutlinedButton(onClick = { onAddToTab(local) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add to Games") }
                    if (local.installed) OutlinedButton(onClick = { StoreInstall.check(ctx, local) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text("Check files") }
                    OutlinedButton(onClick = { onRemove(local) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (local.installed) "Uninstall" else "Delete") }
                }
            }
            owned != null && !owned.blocked -> {
                // Reads the file list first, so that the question has the size.
                val size by produceState<Result<Long>?>(null, owned.id) {
                    value = try { Result.success(withContext(Dispatchers.IO) { StoreInstall.size(ctx, store, owned) }) }
                    catch (e: CancellationException) { throw e }
                    catch (t: Throwable) { Result.failure(t) }
                }
                val s = size
                if (s?.isFailure == true) ErrorBanner(listError(s.exceptionOrNull()!!, brand.title))
                else Facts("Size" to (s?.let { mib(it.getOrThrow()) } ?: "Reading the file list…"), "Free space" to free)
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
