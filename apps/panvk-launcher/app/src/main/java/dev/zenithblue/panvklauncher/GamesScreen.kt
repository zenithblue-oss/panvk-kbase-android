package dev.zenithblue.panvklauncher

import android.graphics.BitmapFactory
import android.icu.text.DateFormat
import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import kotlin.math.abs

/** The search of the Games page. Outside of the page, so that opening the settings can end it. */
object GamesSearch {
    var text by mutableStateOf("")
    /** On a phone in portrait: the field shows. */
    var open by mutableStateOf(false)

    fun close() { text = ""; open = false }
}

/** How many of [count] folders stand side by side in [width]: as many as tiles of the games, see [gameColumns], but in the whole width. */
internal fun foldersInRow(width: Dp, count: Int, list: Boolean) = ((width + 12.dp) / (if (list) 412.dp else 212.dp)).toInt().coerceAtMost(count).coerceAtLeast(1)

/** Game library. Play launches a game with its saved settings, a tap on its card opens its page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GamesScreen(
    drivers: List<Driver>,
    defaultResolution: String,
    busy: Boolean,
    runningName: String?,
    onStop: () -> Unit,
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
    var opened by rememberSaveable { mutableStateOf<String?>(null) } // id of the game or test whose page is open

    fun refresh() { games = ShortcutStore.list(ctx) + StoreDemo.shortcuts() }
    var showStores by remember { mutableStateOf(false) }
    val downloads = remember { if (stores) StoreInstall.queue(ctx) else null } // also continues what was loading when the app ended
    LaunchedEffect(DownloadsView.open) { if (stores && DownloadsView.open) showStores = true } // from the notification
    LaunchedEffect(showStores) { if (showStores) GamesSearch.close() } // also for the downloads
    LaunchedEffect(downloads?.revision, busy) { refresh() } // an installed game, or the end of the Steam installer, has made a shortcut

    // Read-only own test programs bundled in the APK, extracted to files/games/builtin on first run.
    var builtin by remember { mutableStateOf(emptyList<Shortcut>()) }
    var builtinRev by remember { mutableStateOf(0) }
    LaunchedEffect(BindlessTest.revision, builtinRev, busy) { builtin = withContext(Dispatchers.IO) { BuiltinTests.extract(ctx); BuiltinTests.list(ctx) } }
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
    var search by GamesSearch::text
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
        onPlay = { onLaunch(ShortcutStore.find(ctx, g.id) ?: g) }, onOptions = { opened = g.id },
        status = sessions[g.name]?.let { Lang.s(R.string.common_label_value, ago(it.optLong("time")), BuiltinTests.result(it)) } ?: Lang.s(R.string.test_no_result)
    )

    val page = opened?.let { id -> (games + builtin).firstOrNull { it.id == id } }
    if (page == null) GlassPage(
        bar = {
            GamesBar(search, { search = it }, canSearch = tests == null && (games.isNotEmpty() || search.isNotEmpty()), stores, onSettings)
            AnimatedVisibility(visible = busy) { RunningBanner(runningName, onStop) }
        },
        fab = {
            if (tests == null) {
                ExtendedFloatingActionButton(
                    onClick = {
                        editingIsNew = true
                        editing = Shortcut(id = ShortcutStore.newId(), name = "", exe = "")
                    },
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text(Lang.s(R.string.games_add)) },
                    expanded = LocalConfiguration.current.screenWidthDp >= 600, // on a phone the text would lie on Play buttons
                    modifier = Modifier.semantics { contentDescription = Lang.s(R.string.games_add) }
                )
            }
        }
    ) {
        LazyVerticalGrid(
            columns = if (tests != null) GridCells.Adaptive(minSize = 400.dp) else gameColumns(),
            modifier = Modifier.fillMaxSize(),
            state = if (folder != null) testState else if (tests != null) dxState else listState,
            // Bottom padding keeps the last row clear of the FAB.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = LocalBarHeight.current + 8.dp, bottom = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (folder != null) {
                val (test, variants) = folder
                item(span = { GridItemSpan(maxLineSpan) }) {
                    FolderHeader(listOf(Lang.s(R.string.games_builtin), "DirectX $openDx"), test.title, Lang.s(test.about), goUp)
                }
                items(variants, key = { it.id }) { g -> Variant(g, BuiltinTests.variantName(g)) }
                if (test.api == BuiltinTests.BINDLESS) item(span = { GridItemSpan(maxLineSpan) }) { BindlessTestCard(running = busy) }
                return@LazyVerticalGrid
            }
            if (tests != null) {
                item(span = { GridItemSpan(maxLineSpan) }) { FolderHeader(listOf(Lang.s(R.string.games_builtin)), "DirectX $openDx", null, goUp) }
                items(tests, key = { "test-${it.first.api}" }) { (test, variants) ->
                    FolderCard(test.title, listOf(Lang.s(test.about), Lang.list(variants.map { BuiltinTests.variantName(it) }).ifEmpty { Lang.s(R.string.common_not_installed) })) { openTest = test.api }
                }
                return@LazyVerticalGrid
            }
            if (stores) item(span = { GridItemSpan(maxLineSpan) }) {
                StoresCard { showStores = true }
            }
            if (games.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    Lang.s(R.string.games_none_yet),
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
                    onOptions = { menuFor = null; opened = g.id },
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
                    Text(Lang.s(if (showMissing) R.string.games_hide_missing else R.string.games_show_missing, missing.size))
                }
            }
            if (builtin.isNotEmpty() && search.isBlank()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(Lang.s(R.string.games_builtin), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() })
                }
                wide("dx") {
                    BoxWithConstraints {
                        val columns = foldersInRow(maxWidth / LocalDensity.current.fontScale, versions.size, list)
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            versions.keys.chunked(columns).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    row.forEach { dx ->
                                        val n = versions.getValue(dx).size
                                        Box(Modifier.weight(1f)) { FolderCard("DirectX $dx", listOf(Lang.q(R.plurals.games_tests, n, n))) { openDx = dx } }
                                    }
                                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    page?.let { game ->
        GamePages(
            game, drivers, defaultResolution, busy, runningName, sessions[game.name], onStop,
            onPlay = { g ->
                scope.launch(Dispatchers.IO) {
                    ShortcutStore.save(ctx, g)
                    withContext(Dispatchers.Main) { refresh(); builtinRev++; onLaunch(g) }
                }
            },
            onEdit = { editingIsNew = false; editing = it },
            onDuplicate = { g -> scope.launch(Dispatchers.IO) { val copy = ShortcutStore.duplicate(ctx, g); withContext(Dispatchers.Main) { refresh(); opened = copy.id } } },
            onDelete = { deleting = it },
            onClose = { opened = null; refresh(); builtinRev++ }
        )
    }

    if (showStores) StoresPage(
        busy, onLaunch = { showStores = false; DownloadsView.open = false; refresh(); onLaunch(it) }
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
            title = { Text(Lang.s(R.string.games_delete_title, g.name)) },
            text = { Text(Lang.s(R.string.games_delete_about)) },
            confirmButton = {
                TextButton(onClick = { ShortcutStore.delete(ctx, g); deleting = null; refresh() }) { Text(Lang.s(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }

    editing?.let { e ->
        ShortcutEditorSheet(
            initial = e, isNew = editingIsNew,
            onDismiss = { editing = null },
            onSave = { s ->
                scope.launch(Dispatchers.IO) {
                    ShortcutStore.save(ctx, ShortcutStore.ensureMeta(ctx, s))
                    withContext(Dispatchers.Main) { editing = null; refresh(); if (editingIsNew) { search = ""; opened = s.id } } // its other settings are on its page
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
    var open by GamesSearch::open
    val close = GamesSearch::close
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
        navigationIcon = { if (onlyField) IconButton(onClick = close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = Lang.s(R.string.games_close_search)) } },
        actions = {
            if (canSearch && !field) {
                IconButton(onClick = { open = true }) { Icon(Icons.Rounded.Search, contentDescription = SEARCH_GAMES) }
                ListSwitch()
            }
            if (stores) DownloadsIcon()
            IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, contentDescription = Lang.s(R.string.settings_title)) }
        },
        expandedHeight = searchBarHeight(),
        colors = glassBarColors()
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
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        colors = CardDefaults.cardColors(containerColor = cs.tertiaryContainer, contentColor = cs.onTertiaryContainer)
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SportsEsports, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(Lang.s(R.string.common_running), style = MaterialTheme.typography.labelMedium)
                Text(name ?: "Wine", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = stop, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Stop, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(Lang.s(R.string.common_stop))
            }
        }
    }
}

/** "5 min. ago", "Yesterday", and after a week the date: as DateUtils.getRelativeTimeSpanString, which has only the language of the phone. */
internal fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
    if (now - ms in 0 until 60_000) return Lang.s(R.string.time_just_now)
    val minutes = abs(now - ms) / 60_000
    val from = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()); val to = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
    if (minutes >= 7 * 24 * 60) return DateFormat.getInstanceForSkeleton(if (from.year == to.year) "MMMMd" else "yMMMMd", Lang.dates).format(Date(ms))
    val f = RelativeDateTimeFormatter.getInstance(ULocale.forLocale(Lang.dates), null, RelativeDateTimeFormatter.Style.SHORT, DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE)
    val way = if (now >= ms) RelativeDateTimeFormatter.Direction.LAST else RelativeDateTimeFormatter.Direction.NEXT
    if (minutes < 60) return f.format(minutes.toDouble(), way, RelativeDateTimeFormatter.RelativeUnit.MINUTES)
    if (minutes < 24 * 60) return f.format((minutes / 60).toDouble(), way, RelativeDateTimeFormatter.RelativeUnit.HOURS)
    val days = abs(ChronoUnit.DAYS.between(from.toLocalDate(), to.toLocalDate()))
    return if (days <= 1) f.format(way, RelativeDateTimeFormatter.AbsoluteUnit.DAY) else f.format(days.toDouble(), way, RelativeDateTimeFormatter.RelativeUnit.DAYS)
}

/** A folder of the built-in tests (a DirectX version or one test), or a page of the settings. */
@Composable
internal fun FolderCard(title: String, lines: List<String>, icon: ImageVector = Icons.Rounded.Folder, enabled: Boolean = true, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().clickable(enabled, onClickLabel = Lang.s(R.string.games_open_spoken, title), onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
        shape = MaterialTheme.shapes.large
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = if (enabled) cs.primary else cs.onSurface.copy(alpha = 0.38f), modifier = Modifier.size(if (icon == Icons.Rounded.Folder) 40.dp else 32.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = if (enabled) cs.onSurface else cs.onSurface.copy(alpha = 0.6f))
                lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
            }
            if (enabled) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
        }
    }
}

/** Top of an open folder: the way back, the folders around it and its name. */
@Composable
private fun FolderHeader(parents: List<String>, title: String, about: String?, onBack: () -> Unit) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = Lang.s(R.string.common_back)) }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(parents.joinToString("") { "$it  ›  " }, style = MaterialTheme.typography.labelMedium, color = dim,
                modifier = Modifier.semantics { contentDescription = Lang.s(R.string.games_inside_spoken, parents) })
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
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClickLabel = Lang.s(R.string.games_stores_spoken), onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer), shape = MaterialTheme.shapes.large
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(Lang.s(R.string.games_stores), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(Lang.s(R.string.games_stores_about), style = MaterialTheme.typography.bodySmall)
            }
            StoreBrand.entries.forEach { Icon(painterResource(it.icon), contentDescription = it.title, modifier = Modifier.size(26.dp)) }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
        }
    }
}

private fun played(g: Shortcut) = if (g.lastPlayed > 0) Lang.s(R.string.games_played, ago(g.lastPlayed)) else Lang.s(R.string.games_never_played)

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
    title = g.name, lines = listOf(if (gamesAsList()) StoreBrand.of(g.store)?.title ?: Lang.s(R.string.games_own) else Lang.line(listOf(archText(g.arch), g.resolution.ifEmpty { defaultResolution })), played(g)),
    onOpen = onOptions, openLabel = Lang.s(R.string.games_open_page_spoken, g.name), brand = StoreBrand.of(g.store),
    cover = { if (g.store.isEmpty()) IconCover(g) else Cover(g.name, g.store, g.storeId, blank = { IconCover(g) }) }
) {
    // Quick launch with the game's saved settings; tapping the card opens the page of the game instead.
    val label = if (busy) Lang.s(R.string.games_wine_running) else Lang.s(R.string.games_launch_spoken, g.name)
    if (gamesAsList()) FilledTonalIconButton(onClick = onPlay, enabled = !busy, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.PlayArrow, contentDescription = label) }
    else FilledTonalButton(
        onClick = onPlay, enabled = !busy, contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = label }
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
        Spacer(Modifier.width(4.dp))
        Text(Lang.s(R.string.common_play), maxLines = 1)
    }
    Box {
        IconButton(onClick = onOpenMenu, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Rounded.MoreVert, contentDescription = Lang.s(R.string.games_menu_spoken, g.name))
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = onCloseMenu) {
            DropdownMenuItem(text = { Text(Lang.s(R.string.games_launch_options)) }, onClick = onOptions, leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) }, modifier = Modifier.heightIn(min = 48.dp))
            val pctx = LocalContext.current
            DropdownMenuItem(text = { Text(Lang.s(R.string.settings_performance_title)) }, onClick = { onCloseMenu(); PerfReportActivity.open(pctx, game = g.name) }, leadingIcon = { Icon(Icons.Rounded.Speed, null) }, modifier = Modifier.heightIn(min = 48.dp))
            DropdownMenuItem(text = { Text(Lang.s(R.string.game_name_program)) }, onClick = onEdit, leadingIcon = { Icon(Icons.Rounded.Edit, null) }, modifier = Modifier.heightIn(min = 48.dp))
            DropdownMenuItem(text = { Text(Lang.s(R.string.game_duplicate)) }, onClick = onDuplicate, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, modifier = Modifier.heightIn(min = 48.dp))
            DropdownMenuItem(text = { Text(Lang.s(R.string.common_delete)) }, onClick = onDelete, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) }, modifier = Modifier.heightIn(min = 48.dp))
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
            .clickable(onClickLabel = Lang.s(R.string.games_open_page_spoken, g.name), onClick = onOptions),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.large
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            GameIcon(g, size = 72)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(g.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    Lang.line(listOf(archText(g.arch), res)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            // Quick launch with the game's saved settings; tapping the card opens the page of the game instead.
            FilledIconButton(onClick = onPlay, enabled = !busy, modifier = Modifier.size(52.dp)) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = if (busy) Lang.s(R.string.games_wine_running) else Lang.s(R.string.games_launch_spoken, g.name), modifier = Modifier.size(28.dp))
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
internal fun IconCover(g: Shortcut) {
    val icon = iconOf(g) ?: return LetterCover(g.name)
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        // Exe icons are 32-48 px: keep them crisp instead of blowing them up.
        Image(icon, contentDescription = Lang.s(R.string.games_icon_of, g.name), filterQuality = FilterQuality.Low, modifier = Modifier.size(64.dp))
    }
}

/** The picture of a game in a small square: its cover, else the icon of its program, else its initial letter. */
@Composable
fun GameIcon(g: Shortcut, size: Int = 56) {
    val ctx = LocalContext.current
    val cover by produceState(remember(g.id) { Covers.cached(g.store, g.storeId) }, g.id) {
        if (value == null && g.store.isNotEmpty()) value = withContext(Dispatchers.IO) { Covers.local(ctx, g.store, g.storeId) }
    }
    val cs = MaterialTheme.colorScheme
    val bmp = iconOf(g)
    val (bg, fg) = letterColors(g.name)
    Surface(
        color = if (cover != null || bmp != null) cs.surfaceContainerHighest else bg,
        shape = RoundedCornerShape((size / 5).dp), modifier = Modifier.size(size.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            val art = cover
            if (art != null) Image(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else if (bmp != null) {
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

/** Name and program of a game. Its other settings are on its page, see [GamePages]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShortcutEditorSheet(
    initial: Shortcut,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (Shortcut) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.name) }
    var exe by remember { mutableStateOf(initial.exe) }
    var importing by remember { mutableStateOf(false) }
    var detected by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(exe) {
        detected = withContext(Dispatchers.IO) { PeInfo.arch(ShortcutStore.resolveExe(ctx, exe, initial.components)) }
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
                    } else android.widget.Toast.makeText(ctx, ContainerManager.IMPORT_FAIL_MSG.text, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = uri?.let { ContainerManager.resolveTreeToExe(it) }
        if (path != null) {
            exe = path
            if (name.isBlank()) name = File(path).nameWithoutExtension
        } else if (uri != null) android.widget.Toast.makeText(ctx, Lang.s(R.string.games_no_exe_in_folder), android.widget.Toast.LENGTH_LONG).show()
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
            Text(Lang.s(if (isNew) R.string.games_add else R.string.games_edit), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(name, { name = it }, label = { Text(Lang.s(R.string.games_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                exe, { exe = it }, label = { Text(Lang.s(R.string.games_exe)) },
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text(if (importing) Lang.s(R.string.games_importing) else detected?.let { Lang.s(R.string.game_detected, it) } ?: Lang.s(R.string.games_detected_nothing)) }
            )
            OutlinedButton(onClick = { pickExe() }, enabled = !importing, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(Lang.s(R.string.games_browse))
            }
            OutlinedButton(onClick = { folderPicker.launch(null) }, enabled = !importing, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(Lang.s(R.string.games_pick_folder))
            }
            Text(
                Lang.s(if (isNew) R.string.games_other_settings_new else R.string.games_other_settings),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_cancel)) }
                Button(
                    enabled = exe.isNotBlank() && !importing,
                    onClick = {
                        val n = name.ifBlank { File(exe.replace('\\', '/')).nameWithoutExtension }
                        // New executable: the architecture and the icon of the previous one no longer apply.
                        val same = exe.trim() == initial.exe
                        onSave(initial.copy(name = n, exe = exe.trim(), arch = if (same) initial.arch else "auto", icon = if (same) initial.icon else "auto"))
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text(Lang.s(R.string.common_save)) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
