package dev.zenithblue.panvklauncher

import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private val ARCHES = listOf("auto", "i386", "x86_64", "arm64ec")

/** Game library. Tap a game (or Play) launches it with its saved settings; the card menu has Launch options. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamesScreen(
    drivers: List<Driver>,
    activeDriver: Driver,
    defaultResolution: String,
    busy: Boolean,
    runningName: String?,
    onStop: () -> Unit,
    onRunExe: (String) -> Unit,
    onLaunch: (Shortcut) -> Unit,
    onSettings: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val stores = remember { storesEnabled(ctx) }
    var games by remember { mutableStateOf(ShortcutStore.list(ctx) + StoreDemo.shortcuts()) }
    var editing by remember { mutableStateOf<Shortcut?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Shortcut?>(null) }
    var launching by remember { mutableStateOf<Shortcut?>(null) }

    fun refresh() { games = ShortcutStore.list(ctx) + StoreDemo.shortcuts() }
    var showStores by remember { mutableStateOf(false) }
    val downloads = remember { if (stores) StoreInstall.queue(ctx) else null } // also continues what was loading when the app ended
    LaunchedEffect(DownloadsView.open) { if (stores && DownloadsView.open) showStores = true } // from the notification
    LaunchedEffect(downloads?.revision, busy) { refresh() } // an installed game, or the end of the Steam installer, has made a shortcut

    // Read-only own test programs bundled in the APK, extracted to files/games/builtin on first run.
    var builtin by remember { mutableStateOf(emptyList<Shortcut>()) }
    var builtinRev by remember { mutableStateOf(0) }
    LaunchedEffect(BindlessTest.revision, builtinRev) { builtin = withContext(Dispatchers.IO) { BuiltinTests.extract(ctx); BuiltinTests.list(ctx) } }
    val versions = remember(builtin) { BuiltinTests.versions(builtin) }
    var openDx by rememberSaveable { mutableStateOf<Int?>(null) }
    var openTest by rememberSaveable { mutableStateOf<String?>(null) }
    val tests = versions[openDx]
    val folder = tests?.firstOrNull { it.first.api == openTest }
    val goUp: () -> Unit = { if (folder != null) openTest = null else openDx = null }
    BackHandler(enabled = tests != null) { goUp() }
    // Newest kept session of each test, by name. Read again when the user comes back from a run or its session logs.
    var sessions by remember { mutableStateOf(emptyMap<String, JSONObject>()) }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        if (focused) sessions = withContext(Dispatchers.IO) { SessionLogs.list(ctx).reversed().map { SessionLogs.summary(it) }.associateBy { it.optString("game") } }
    }
    val listState = rememberGamesState()
    val list = gamesAsList()
    val dxState = key(openDx) { rememberLazyGridState() }
    val testState = key(openTest) { rememberLazyGridState() }

    // Shortcuts written over adb have arch/icon = auto: resolve them here.
    LaunchedEffect(games) {
        if (games.any { it.arch == "auto" || it.icon == "auto" }) {
            withContext(Dispatchers.IO) { games.forEach { ShortcutStore.ensureMeta(ctx, it) } }
            refresh()
        }
    }

    // Shortcuts whose exe is gone are hidden, never deleted (SD card / storage may just be unmounted).
    // Without storage access nothing under /storage is readable, so nothing counts as missing then.
    var missing by remember { mutableStateOf(emptySet<String>()) }
    var showMissing by remember { mutableStateOf(false) }
    LaunchedEffect(games) {
        missing = withContext(Dispatchers.IO) {
            if (!StorageAccess.granted(ctx) || StoreDemo.on) emptySet()
            else games.filter { !java.io.File(ShortcutStore.resolveExe(ctx, it.exe, it.components)).isFile }.map { it.id }.toSet()
        }
    }
    // Missing ones go last (stable sort), so "Show missing" reveals them in view instead of above the scroll anchor.
    var search by rememberSaveable { mutableStateOf("") }
    val shown = remember(games, missing, showMissing, search) {
        (if (showMissing) games.sortedBy { it.id in missing } else games.filter { it.id !in missing }).filter { found(search, it.name) }
    }
    val foundTests = if (search.isBlank()) emptyList() else remember(builtin, search) { builtin.filter { found(search, it.name) } }
    LaunchedEffect(search) { if (search.isNotEmpty()) listState.scrollToItem(0) }

    // Games whose exe matches a controller preset (e.g. MiSide.exe) get that preset as their own editable file.
    LaunchedEffect(games) {
        withContext(Dispatchers.IO) { games.forEach { ControllerConfig.attachPreset(ctx, it.id, ShortcutStore.resolveExe(ctx, it.exe, it.components)) } }
    }

    @Composable
    fun Variant(g: Shortcut, name: String) = TestCard(
        g = g.copy(name = name), busy = busy, defaultResolution = defaultResolution,
        onPlay = { onLaunch(ShortcutStore.find(ctx, g.id) ?: g) }, onOptions = { launching = ShortcutStore.find(ctx, g.id) ?: g },
        status = sessions[g.name]?.let { "${ago(it.optLong("time"))}: ${BuiltinTests.result(it)}" } ?: "No result stored"
    )

    Scaffold(
        topBar = { GamesBar(search, { search = it }, canSearch = tests == null && (games.isNotEmpty() || search.isNotEmpty()), stores, onSettings) },
        containerColor = MaterialTheme.colorScheme.surface
    ) { inner -> Box(Modifier.fillMaxSize().padding(inner)) {
        Column(Modifier.fillMaxSize()) {
            AnimatedVisibility(visible = busy) { RunningBanner(runningName, onStop) }
            run {
                LazyVerticalGrid(
                    columns = if (tests != null) GridCells.Adaptive(minSize = 400.dp) else gameColumns(),
                    modifier = Modifier.fillMaxSize(),
                    state = if (folder != null) testState else if (tests != null) dxState else listState,
                    // Bottom padding keeps the last row clear of the FAB.
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (folder != null) {
                        val (test, variants) = folder
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            FolderHeader(listOf("Built-in tests", "DirectX $openDx"), test.title, test.about, goUp)
                        }
                        items(variants, key = { it.id }) { g -> Variant(g, BuiltinTests.variantName(g)) }
                        if (test.api == BuiltinTests.BINDLESS) item(span = { GridItemSpan(maxLineSpan) }) { BindlessTestCard(running = busy) }
                        return@LazyVerticalGrid
                    }
                    if (tests != null) {
                        item(span = { GridItemSpan(maxLineSpan) }) { FolderHeader(listOf("Built-in tests"), "DirectX $openDx", null, goUp) }
                        items(tests, key = { "test-${it.first.api}" }) { (test, variants) ->
                            FolderCard(test.title, listOf(test.about, variants.joinToString { BuiltinTests.variantName(it) }.ifEmpty { "Not installed" })) { openTest = test.api }
                        }
                        return@LazyVerticalGrid
                    }
                    if (stores) item(span = { GridItemSpan(maxLineSpan) }) {
                        StoresCard { showStores = true }
                    }
                    if (games.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "No games yet. Tap Add game to pick a Windows .exe, or run a built-in test below.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                    items(shown, key = { it.id }) { g ->
                        GameCard(
                            g = g,
                            busy = busy,
                            defaultResolution = defaultResolution,
                            menuOpen = menuFor == g.id,
                            onOpenMenu = { menuFor = g.id },
                            onCloseMenu = { menuFor = null },
                            // Re-read: the list is loaded once, a finished run saves lastApi / lastPlayed behind it.
                            onPlay = { onLaunch(ShortcutStore.find(ctx, g.id) ?: g) },
                            onOptions = { menuFor = null; launching = ShortcutStore.find(ctx, g.id) ?: g },
                            onEdit = { menuFor = null; editingIsNew = false; editing = g },
                            onDuplicate = {
                                menuFor = null
                                scope.launch(Dispatchers.IO) { ShortcutStore.duplicate(ctx, g); withContext(Dispatchers.Main) { refresh() } }
                            },
                            onDelete = { menuFor = null; deleting = g }
                        )
                    }
                    if (search.isNotBlank()) {
                        items(foundTests, key = { "found-${it.id}" }, span = { GridItemSpan(maxLineSpan) }) { g -> Variant(g, g.name) }
                        if (shown.isEmpty() && foundTests.isEmpty()) wide("nothing") { NothingFound(search) { search = "" } }
                    }
                    if (missing.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                        TextButton(onClick = { showMissing = !showMissing }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (showMissing) "Hide missing (${missing.size})" else "Show missing (${missing.size})")
                        }
                    }
                    if (builtin.isNotEmpty() && search.isBlank()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text("Built-in tests", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() })
                        }
                        items(versions.keys.toList(), key = { "dx-$it" }, span = { GridItemSpan(if (list) 1 else minOf(2, maxLineSpan)) }) { dx ->
                            val n = versions.getValue(dx).size
                            FolderCard("DirectX $dx", listOf(if (n == 1) "1 test" else "$n tests")) { openDx = dx }
                        }
                    }
                }
            }
        }
        if (tests == null) {
            ExtendedFloatingActionButton(
                onClick = {
                    editingIsNew = true
                    editing = Shortcut(id = ShortcutStore.newId(), name = "", exe = "")
                },
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("Add game") },
                expanded = LocalConfiguration.current.screenWidthDp >= 600, // on a phone the text would lie on Play buttons
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .semantics { contentDescription = "Add game" }
            )
        }
    } }

    launching?.let { g ->
        LaunchSheet(
            game = g,
            drivers = drivers,
            activeDriver = activeDriver,
            defaultResolution = defaultResolution,
            busy = busy,
            onDismiss = { launching = null },
            onLaunch = { updated ->
                launching = null
                // Resolution / driver picked on the card are saved on the game, then it starts.
                scope.launch(Dispatchers.IO) {
                    ShortcutStore.save(ctx, updated)
                    withContext(Dispatchers.Main) { refresh(); builtinRev++; onLaunch(updated) }
                }
            }
        )
    }

    if (showStores) StoresPage(
        busy, onRunExe = { showStores = false; onRunExe(it) }, onLaunch = { showStores = false; DownloadsView.open = false; refresh(); onLaunch(it) }
    ) { showStores = false; refresh() }

    val storeGame = remember(deleting) { deleting?.takeIf { it.store.isNotEmpty() }?.let { g -> StoreInstall.list(ctx, g.store).firstOrNull { it.id == g.storeId } } }
    if (storeGame != null) UninstallDialog(
        storeGame,
        onShortcutOnly = { deleting?.let { ShortcutStore.delete(ctx, it) }; deleting = null; refresh() },
        onClose = { deleting = null; refresh() }
    )
    else deleting?.let { g ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${g.name}?") },
            text = { Text("Removes the shortcut only. The game files stay.") },
            confirmButton = {
                TextButton(onClick = { ShortcutStore.delete(ctx, g); deleting = null; refresh() }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }

    editing?.let { e ->
        ShortcutEditorSheet(
            initial = e, isNew = editingIsNew, drivers = drivers,
            onDismiss = { editing = null },
            onSave = { s ->
                scope.launch(Dispatchers.IO) {
                    ShortcutStore.save(ctx, ShortcutStore.ensureMeta(ctx, s))
                    withContext(Dispatchers.Main) { editing = null; if (editingIsNew) search = ""; refresh() } // the new game shows
                }
            }
        )
    }
}

/** Logo, search, list switch, downloads and settings. On a phone in portrait the search opens in place of the logo and the switch. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GamesBar(search: String, onSearch: (String) -> Unit, canSearch: Boolean, stores: Boolean, onSettings: () -> Unit) {
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    var open by rememberSaveable { mutableStateOf(false) }
    val close = { onSearch(""); open = false }
    BackHandler(enabled = canSearch && (open || search.isNotEmpty())) { close() }
    val field = canSearch && (wide || open || search.isNotEmpty())
    val onlyField = field && !wide
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (!onlyField) Logo()
                if (onlyField) SearchField(search, onSearch, SEARCH_GAMES, Modifier.fillMaxWidth(), focus = open)
                else if (field) SearchRow(search, onSearch)
            }
        },
        navigationIcon = { if (onlyField) IconButton(onClick = close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close the search") } },
        actions = {
            if (canSearch && !field) {
                IconButton(onClick = { open = true }) { Icon(Icons.Rounded.Search, contentDescription = SEARCH_GAMES) }
                ListSwitch()
            }
            if (stores) DownloadsIcon()
            IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, contentDescription = "Settings") }
        },
        expandedHeight = searchBarHeight()
    )
}

/** The launcher icon. Its picture has a wide border for the masks of Android, which is cut off here. */
@Composable
private fun Logo() = Box(Modifier.size(32.dp).clip(MaterialTheme.shapes.small).background(colorResource(R.color.ic_launcher_background)), contentAlignment = Alignment.Center) {
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = "PanPlay", modifier = Modifier.requiredSize(54.dp))
}

/** Shown on top of the library while Wine runs: which game, and a Stop button (EXIT in-game does the same). */
@Composable
private fun RunningBanner(name: String?, onStop: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val stop = askToStop(name, onStop)
    Card(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
        colors = CardDefaults.cardColors(containerColor = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SportsEsports, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Running", style = MaterialTheme.typography.labelMedium)
                Text(name ?: "Wine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = stop, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Stop, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Stop")
            }
        }
    }
}

private fun ago(ms: Long) = DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE)

/** A folder of the built-in tests (a DirectX version or one test), or a page of the settings. */
@Composable
internal fun FolderCard(title: String, lines: List<String>, icon: ImageVector = Icons.Rounded.Folder, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Open $title", onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
        shape = MaterialTheme.shapes.large
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(if (icon == Icons.Rounded.Folder) 40.dp else 32.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
        }
    }
}

/** Top of an open folder: the way back, the folders around it and its name. */
@Composable
private fun FolderHeader(parents: List<String>, title: String, about: String?, onBack: () -> Unit) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(parents.joinToString("") { "$it  ›  " }, style = MaterialTheme.typography.labelMedium, color = dim,
                modifier = Modifier.semantics { contentDescription = "In " + parents.joinToString() })
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            about?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = dim) }
        }
    }
}

/** The way to the Stores page. */
@Composable
private fun StoresCard(onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClickLabel = "Open the stores", onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer), shape = MaterialTheme.shapes.large
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Stores", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Get your games", style = MaterialTheme.typography.bodySmall)
            }
            StoreBrand.entries.forEach { Icon(painterResource(it.icon), contentDescription = it.title, modifier = Modifier.size(26.dp)) }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
        }
    }
}

private fun played(g: Shortcut) = if (g.lastPlayed > 0) "Played ${ago(g.lastPlayed)}" else "Never played"

/** A game of the library: the cover of a store game, the icon of a local one. */
@Composable
private fun GameCard(
    g: Shortcut,
    busy: Boolean,
    defaultResolution: String,
    menuOpen: Boolean,
    onOpenMenu: () -> Unit,
    onCloseMenu: () -> Unit,
    onPlay: () -> Unit,
    onOptions: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit
) = GameTile(
    title = g.name, lines = listOf(if (gamesAsList()) StoreBrand.of(g.store)?.title ?: "Own game" else "${g.arch}  ·  ${g.resolution.ifEmpty { defaultResolution }}", played(g)),
    onOpen = onOptions, openLabel = "Open launcher for ${g.name}", enabled = !busy, brand = StoreBrand.of(g.store),
    cover = { if (g.store.isEmpty()) IconCover(g) else Cover(g.name, g.store, g.storeId, blank = { IconCover(g) }) }
) {
    // Quick launch with the game's saved settings; tapping the card opens the launch sheet instead.
    val label = if (busy) "Wine is running" else "Launch ${g.name}"
    if (gamesAsList()) FilledTonalIconButton(onClick = onPlay, enabled = !busy, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.PlayArrow, contentDescription = label) }
    else FilledTonalButton(
        onClick = onPlay, enabled = !busy, contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = label }
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
        Spacer(Modifier.width(4.dp))
        Text("Play", maxLines = 1)
    }
    Box {
        IconButton(onClick = onOpenMenu, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.MoreVert, contentDescription = "Options for ${g.name}")
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = onCloseMenu) {
            DropdownMenuItem(text = { Text("Launch options") }, onClick = onOptions, leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) }, modifier = Modifier.heightIn(min = 48.dp))
            val pctx = LocalContext.current
            DropdownMenuItem(text = { Text("Last session performance") }, onClick = { onCloseMenu(); PerfReportActivity.open(pctx, game = g.name) }, leadingIcon = { Icon(Icons.Rounded.Speed, null) }, modifier = Modifier.heightIn(min = 48.dp))
            DropdownMenuItem(text = { Text("Edit") }, onClick = onEdit, leadingIcon = { Icon(Icons.Rounded.Edit, null) }, modifier = Modifier.heightIn(min = 48.dp))
            DropdownMenuItem(text = { Text("Duplicate") }, onClick = onDuplicate, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, modifier = Modifier.heightIn(min = 48.dp))
            DropdownMenuItem(text = { Text("Delete") }, onClick = onDelete, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
}

/** One variant of a built-in test. */
@Composable
private fun TestCard(g: Shortcut, busy: Boolean, defaultResolution: String, onPlay: () -> Unit, onOptions: () -> Unit, status: String) {
    val res = g.resolution.ifEmpty { defaultResolution }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !busy, onClickLabel = "Open launcher for ${g.name}", onClick = onOptions),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.large
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            GameIcon(g, size = 72)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(g.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    "${g.arch}  ·  $res",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            // Quick launch with the game's saved settings; tapping the card opens the launch sheet instead.
            FilledIconButton(onClick = onPlay, enabled = !busy, modifier = Modifier.size(52.dp)) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = if (busy) "Wine is running" else "Launch ${g.name}", modifier = Modifier.size(28.dp))
            }
        }
    }
}

@Composable
private fun iconOf(g: Shortcut): ImageBitmap? {
    val ctx = LocalContext.current
    return remember(g.id, g.icon) {
        if (g.icon == "res:ic_directx_cube") BitmapFactory.decodeResource(ctx.resources, R.drawable.ic_directx_cube)?.asImageBitmap()
        else ShortcutStore.iconFile(ctx, g)?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
    }
}

/** The icon of the program on a plain card, or the initial letter. */
@Composable
private fun IconCover(g: Shortcut) {
    val icon = iconOf(g) ?: return LetterCover(g.name)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        // Exe icons are 32-48 px: keep them crisp instead of blowing them up.
        Image(icon, contentDescription = "Icon of ${g.name}", filterQuality = FilterQuality.Low, modifier = Modifier.size(64.dp))
    }
}

@Composable
fun GameIcon(g: Shortcut, size: Int = 56) {
    val cs = MaterialTheme.colorScheme
    val bmp = iconOf(g)
    val (bg, fg) = letterColors(g.name)
    Surface(
        color = if (bmp != null) cs.surfaceContainerHighest else bg,
        shape = RoundedCornerShape((size / 5).dp), modifier = Modifier.size(size.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (bmp != null) {
                // Exe icons are 32-48 px: keep them crisp and inset on a tile instead of blowing them up.
                Image(bmp, contentDescription = null, filterQuality = FilterQuality.Low, modifier = Modifier.fillMaxSize().padding((size / 8).dp))
            } else {
                Text(
                    g.name.firstOrNull()?.uppercase() ?: "?",
                    style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = fg
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShortcutEditorSheet(
    initial: Shortcut,
    isNew: Boolean,
    drivers: List<Driver>,
    onDismiss: () -> Unit,
    onSave: (Shortcut) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.name) }
    var exe by remember { mutableStateOf(initial.exe) }
    var args by remember { mutableStateOf(initial.args) }
    var env by remember { mutableStateOf(ShortcutStore.envText(initial.env)) }
    var arch by remember { mutableStateOf(initial.arch) }
    var res by remember { mutableStateOf(initial.resolution) }
    var fps by remember { mutableStateOf(initial.fpsLimit) }
    var driver by remember { mutableStateOf(DriverManager.find(ctx, drivers, initial.driver)?.id ?: initial.driver) }
    var components by remember { mutableStateOf(initial.components) }
    var importing by remember { mutableStateOf(false) }
    var detected by remember { mutableStateOf<String?>(null) }
    var editCtl by remember { mutableStateOf(false) }
    var ctlRev by remember { mutableStateOf(0) }
    var ctlRef by remember { mutableStateOf(ControllerLibrary.assignment(ctx, initial.id)) }
    val ctlOptions = remember(ctlRev) {
        buildList {
            add("" to "Automatic (exe template or Default)")
            if (ControllerLibrary.assignment(ctx, initial.id) == "own") add("own" to "This game's own config")
            ControllerLibrary.templates(ctx).forEach { add(it.ref to "${it.config.name} (template)") }
            ControllerLibrary.user(ctx).forEach { add(it.ref to it.config.name) }
        }
    }
    var layoutRef by remember { mutableStateOf(TouchLayouts.assignment(ctx, initial.id)) }
    val layoutOptions = remember(ctlRef) { TouchLayouts.options(ctx, initial.id, ctlRef) }
    if (editCtl) {
        GameControllerEditor(initial.id, name.ifBlank { "this game" }, ShortcutStore.resolveExe(ctx, exe, components)) {
            editCtl = false; ctlRef = ControllerLibrary.assignment(ctx, initial.id); ctlRev++
        }
    }

    LaunchedEffect(exe) {
        // New executable: the previous one's architecture no longer applies.
        if (exe.trim() != initial.exe) arch = "auto"
        detected = withContext(Dispatchers.IO) { PeInfo.arch(ShortcutStore.resolveExe(ctx, exe, components)) }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            importing = true
            scope.launch(Dispatchers.IO) {
                val path = ContainerManager.importUri(ctx, uri)
                withContext(Dispatchers.Main) {
                    importing = false
                    if (path != null) {
                        exe = path
                        if (name.isBlank()) name = File(path).nameWithoutExtension
                    } else android.widget.Toast.makeText(ctx, ContainerManager.IMPORT_FAIL_MSG, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = uri?.let { ContainerManager.resolveTreeToExe(it) }
        if (path != null) {
            exe = path
            if (name.isBlank()) name = File(path).nameWithoutExtension
        } else if (uri != null) android.widget.Toast.makeText(ctx, "No game .exe found in that folder (needs All files access).", android.widget.Toast.LENGTH_LONG).show()
    }

    // Fresh install has no storage permission: picked /sdcard exe would be copied alone, without its DLLs/data.
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        picker.launch(arrayOf("*/*"))
    }
    fun pickExe() {
        if (StorageAccess.granted(ctx)) picker.launch(arrayOf("*/*"))
        else StorageAccess.request(ctx) { permLauncher.launch(StorageAccess.legacyPerms) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(if (isNew) "Add game" else "Edit game", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                exe, { exe = it }, label = { Text("Executable (device path or C:\\...)") },
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text(if (importing) "Importing..." else detected?.let { "Detected: $it" } ?: "Detected: unknown / not found") }
            )
            OutlinedButton(onClick = { pickExe() }, enabled = !importing, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Browse for .exe")
            }
            OutlinedButton(onClick = { folderPicker.launch(null) }, enabled = !importing, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Pick game folder")
            }
            OutlinedTextField(args, { args = it }, label = { Text("Arguments") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                env, { env = it }, label = { Text("Environment (KEY=VALUE per line)") },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                minLines = 2, modifier = Modifier.fillMaxWidth()
            )
            // D3D12 feature level cap (vkd3d-proton VKD3D_FEATURE_LEVEL): edits that line of the env text above.
            DropdownField(
                "D3D12 feature level",
                listOf("" to "Default (auto)") + listOf("11_0", "11_1", "12_0", "12_1").map { it to it },
                ShortcutStore.parseEnv(env)["VKD3D_FEATURE_LEVEL"] ?: "",
                { fl ->
                    val m = ShortcutStore.parseEnv(env).toMutableMap()
                    if (fl.isEmpty()) m.remove("VKD3D_FEATURE_LEVEL") else m["VKD3D_FEATURE_LEVEL"] = fl
                    env = ShortcutStore.envText(m)
                }
            )
            // DXVK HUD for this game: edits the DXVK_HUD line of the env text (any custom value typed there also works).
            DropdownField(
                "DXVK HUD",
                listOf("" to "Default (Settings: ${if (DxvkHud.enabled(ctx)) DxvkHud.params(ctx) else "off"})", "0" to "Off", "full" to "full",
                    "fps" to "fps", "fps,frametimes" to "fps,frametimes", "devinfo,fps,frametimes,gpuload,memory" to "devinfo,fps,frametimes,gpuload,memory"),
                ShortcutStore.parseEnv(env)["DXVK_HUD"] ?: "",
                { h ->
                    val m = ShortcutStore.parseEnv(env).toMutableMap()
                    if (h.isEmpty()) m.remove("DXVK_HUD") else m["DXVK_HUD"] = h
                    env = ShortcutStore.envText(m)
                }
            )
            var mango by remember { mutableStateOf(false) }
            OutlinedButton(onClick = { mango = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("MangoHud for this game…")
            }
            if (mango) MangoHudPage(initial.id, name.ifBlank { null }) { mango = false }
            DropdownField("Architecture", ARCHES.map { it to it }, arch, { arch = it })
            ResolutionField("Resolution", res, { res = it }, defaultLabel = "Launcher default")
            FpsLimitField(fps) { fps = it }
            DropdownField(
                "Driver",
                ComponentChoice.driverOptions("Launcher default", drivers, driver), driver, { driver = it }
            )
            ComponentChoiceFields(components) { components = it }
            DropdownField("Controller config", ctlOptions, ctlRef, { ctlRef = it })
            OutlinedButton(
                // Editor works on the saved assignment: apply the picked one first.
                onClick = { ControllerLibrary.assign(ctx, initial.id, ctlRef); editCtl = true },
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Edit controller config" }
            ) { Text("Edit controls…") }
            DropdownField("Touch layout", layoutOptions, layoutRef, { layoutRef = it })

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
                Button(
                    enabled = exe.isNotBlank() && !importing,
                    onClick = {
                        val n = name.ifBlank { File(exe.replace('\\', '/')).nameWithoutExtension }
                        if (ctlRef != ControllerLibrary.assignment(ctx, initial.id)) ControllerLibrary.assign(ctx, initial.id, ctlRef)
                        TouchLayouts.assign(ctx, initial.id, layoutRef)
                        onSave(
                            initial.copy(
                                name = n, exe = exe.trim(), args = args.trim(), env = ShortcutStore.parseEnv(env),
                                arch = arch, resolution = res, driver = driver, fpsLimit = fps, components = components,
                                // exe changed: re-extract icon
                                icon = if (exe.trim() != initial.exe) "auto" else initial.icon
                            )
                        )
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text("Save") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
