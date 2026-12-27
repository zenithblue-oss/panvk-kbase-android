// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.Normalizer
import kotlin.math.ceil

/** [id]: folder name and name in shortcuts, for GOG and Epic the one of their [StoreApi]. */
enum class StoreBrand(val id: String, val title: String, @param:DrawableRes val icon: Int) {
    STEAM("steam", "Steam", R.drawable.ic_store_steam),
    GOG(GogApi.STORE, "GOG", R.drawable.ic_store_gog),
    EPIC(EpicApi.STORE, "Epic Games", R.drawable.ic_store_epic);

    /** Null: no sign-in inside PanPlay, only the store's own program. */
    val api: StoreApi? get() = StoreApi.ALL.firstOrNull { it.id == id }?.let { if (StoreDemo.on) StoreDemo.Api(it) else it }

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
}

/** Preferences "launcher": games in a list and not in a grid. One choice for the Games tab and the stores. */
private const val AS_LIST = "games_list"
private var asList by mutableStateOf<Boolean?>(null)

@Composable
fun gamesAsList(): Boolean {
    val ctx = LocalContext.current
    return asList ?: remember { ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean(AS_LIST, false) }
}

/** Two columns on a phone in portrait, about five on a tablet. A list has one, or two where they fit. */
@Composable
fun gameColumns() = GridCells.Adaptive(if (gamesAsList()) 400.dp else if (LocalConfiguration.current.screenWidthDp < 600) 150.dp else 200.dp)

/** Also makes the tiles of the next screen, so that their pictures load ahead. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberGamesState() = rememberLazyGridState(remember { LazyLayoutCacheWindow(aheadFraction = 1f) })

private val ACCENTS = Regex("\\p{Mn}+")
private fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").lowercase()

/** Whether [name] has every word of [search], whatever the case and the accents. */
internal fun found(search: String, name: String) = search.isBlank() || plain(name).let { n -> plain(search).split(' ').all { it in n } }

/** The page itself closes the search on Back. [focus]: ready to type. */
@Composable
fun SearchField(text: String, onText: (String) -> Unit, hint: String, modifier: Modifier = Modifier, enabled: Boolean = true, focus: Boolean = false) {
    val requester = remember { FocusRequester() }
    if (focus) LaunchedEffect(Unit) { requester.requestFocus() }
    OutlinedTextField(
        text, onText, modifier.focusRequester(requester), enabled, textStyle = MaterialTheme.typography.bodyLarge, singleLine = true, shape = MaterialTheme.shapes.medium,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = if (text.isEmpty()) null else ({ IconButton(onClick = { onText("") }) { Icon(Icons.Rounded.Close, contentDescription = Lang.s(R.string.common_clear_search)) } })
    )
}

val SEARCH_GAMES get() = Lang.s(R.string.games_search)

/** Height of a top bar that can hold a [SearchField]: that one grows with the system font. */
@Composable
fun searchBarHeight() = with(LocalDensity.current) { 40.dp + 24.sp.toDp() }.coerceAtLeast(64.dp)

/** The switch between grid and list. */
@Composable
fun ListSwitch() {
    val ctx = LocalContext.current
    val list = gamesAsList()
    IconButton(onClick = {
        asList = !list
        ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putBoolean(AS_LIST, !list).apply()
    }) { Icon(if (list) Icons.Rounded.GridView else Icons.AutoMirrored.Rounded.ViewList, contentDescription = Lang.s(if (list) R.string.games_as_grid else R.string.games_as_list)) }
}

@Composable
fun SearchRow(text: String, onText: (String) -> Unit, enabled: Boolean = true) {
    Row(Modifier.widthIn(max = 528.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SearchField(text, onText, SEARCH_GAMES, Modifier.weight(1f), enabled)
        ListSwitch()
    }
}

/** When [search] has no result. */
@Composable
fun NothingFound(search: String, onClear: () -> Unit) =
    EmptyState(Icons.Rounded.SearchOff, Lang.s(R.string.games_none_found), if (search.isBlank()) Lang.s(R.string.games_none_in_list) else Lang.s(R.string.games_none_named, search.trim())) {
        OutlinedButton(onClick = onClear) { Text(Lang.s(R.string.games_show_all)) }
    }

@Composable
fun GameGrid(modifier: Modifier = Modifier, state: LazyGridState = rememberLazyGridState(), content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    columns = gameColumns(), modifier = modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = LocalBarHeight.current + 8.dp, bottom = 24.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content
)

/** An item over the whole width of the grid. */
fun LazyGridScope.wide(key: Any? = null, content: @Composable () -> Unit) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** Restrained palette: the three theme container colors, picked by name so a game keeps its color. */
@Composable
fun letterColors(name: String): Pair<Color, Color> = MaterialTheme.colorScheme.let { cs ->
    when (Math.floorMod(name.hashCode(), 3)) {
        0 -> cs.primaryContainer to cs.onPrimaryContainer
        1 -> cs.secondaryContainer to cs.onSecondaryContainer
        else -> cs.tertiaryContainer to cs.onTertiaryContainer
    }
}

/** The initial letter in place of a picture. */
@Composable
fun LetterCover(name: String) {
    val (bg, fg) = letterColors(name)
    Box(Modifier.fillMaxSize().background(bg), contentAlignment = Alignment.Center) {
        Text(name.firstOrNull()?.uppercase() ?: "?", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = fg)
    }
}

/** The name in place of a cover that could not be loaded. Not read aloud: the name is also beside the picture. */
@Composable
private fun NameCover(name: String) = Box(Modifier.fillMaxSize().padding(8.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
    Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** The cover of a store game: an empty place while it loads, [blank] if there is none. */
@Composable
fun Cover(title: String, store: String, id: String, url: String = "", blank: @Composable () -> Unit = { NameCover(title) }) {
    val ctx = LocalContext.current.applicationContext
    var image by remember(store, id) { mutableStateOf(Covers.cached(store, id)) }
    var none by remember(store, id, url) { mutableStateOf(false) }
    var gave by remember(store, id) { mutableStateOf(false) } // the picture, for as long as a game runs
    if (Covers.away != gave && (gave || image != null)) {
        gave = !gave
        if (gave) Covers.gaveUp(store, id)
        image = if (gave) null else Covers.cached(store, id)
    }
    LaunchedEffect(store, id, url, gave) { if (image == null && !gave) { image = Covers.load(ctx, store, id, url); none = image == null } }
    val alpha by animateFloatAsState(if (image == null && !gave) 0f else 1f, tween(250)) // Compose leaves it out with Android's "remove animations"
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        image?.let {
            // Cropping a picture of clearly another shape would cut its logo.
            val fits = it.width.toFloat() / it.height in 1.6f..1.96f
            Image(
                it, contentDescription = Lang.s(R.string.games_cover, title), contentScale = if (fits) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }
            )
        } ?: if (none) blank() else Unit
    }
}

/** One game in a list, or a small card: [lines] of state beside the picture. [titleLines]: keeps room for so many, where rows stand side by side. */
@Composable
fun GameRow(title: String, lines: List<String>, modifier: Modifier = Modifier, titleLines: Int = 1, cover: @Composable () -> Unit, buttons: @Composable RowScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).then(modifier),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow), shape = MaterialTheme.shapes.medium
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.width(96.dp).aspectRatio(16f / 9).clip(MaterialTheme.shapes.small)) { cover() }
            val type = MaterialTheme.typography
            // Whole pixels for each line, as Text has them.
            val height = with(LocalDensity.current) { (ceil(type.titleSmall.lineHeight.toPx()) * titleLines + ceil(type.bodySmall.lineHeight.toPx()) * lines.size).toDp() }
            Column(Modifier.weight(1f).heightIn(min = height), verticalArrangement = Arrangement.Center) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, content = buttons)
        }
    }
}

/** One game in a grid: picture, name on two lines, [lines] of state and the buttons. A [GameRow] if the user has chosen the list. */
@Composable
fun GameTile(
    title: String, lines: List<String>, onOpen: () -> Unit, openLabel: String, enabled: Boolean = true, brand: StoreBrand? = null,
    cover: @Composable () -> Unit, buttons: @Composable RowScope.() -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val open = Modifier.clickable(enabled = enabled, onClickLabel = openLabel, onClick = onOpen)
    if (gamesAsList()) return GameRow(title, lines, open, titleLines = 2, cover, buttons)
    Card(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).then(open),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow), shape = MaterialTheme.shapes.medium
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)) {
            cover()
            if (brand != null) Surface(
                Modifier.align(Alignment.BottomStart).padding(8.dp), shape = MaterialTheme.shapes.small, color = cs.surface.copy(alpha = 0.9f), contentColor = cs.onSurface
            ) { Icon(painterResource(brand.icon), contentDescription = Lang.s(R.string.games_from_store, brand.title), modifier = Modifier.padding(5.dp).size(18.dp)) }
        }
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Always the height of two lines, so that the buttons of a row stand side by side.
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, content = buttons)
    }
}

/** An empty place while a list loads, with the size of a real tile. */
@Composable
fun GhostTile() = Box(Modifier.clearAndSetSemantics {}) {
    val c = MaterialTheme.colorScheme.surfaceContainerHighest
    GameTile("", listOf(""), onOpen = {}, openLabel = "", enabled = false, cover = { Box(Modifier.fillMaxSize().background(c)) }) {
        Box(Modifier.width(88.dp).height(40.dp).clip(MaterialTheme.shapes.large).background(c))
    }
}

/** The details of a game over its page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GameSheet(title: String, state: String, tone: Tone, onClose: () -> Unit, cover: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.width(144.dp).aspectRatio(16f / 9).clip(MaterialTheme.shapes.small)) { cover() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 5, overflow = TextOverflow.Ellipsis)
                    StatusPill(state, tone)
                }
            }
            content()
        }
    }
