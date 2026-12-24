// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** [id]: folder name and name in shortcuts, for GOG and Epic the one of their [StoreApi]. */
enum class StoreBrand(val id: String, val title: String, @param:DrawableRes val icon: Int) {
    STEAM("steam", "Steam", R.drawable.ic_store_steam),
    GOG(GogApi.STORE, "GOG", R.drawable.ic_store_gog),
    EPIC(EpicApi.STORE, "Epic Games", R.drawable.ic_store_epic);

    /** Null: no sign-in inside PanPlay, only the store's own program. */
    val api: StoreApi? get() = StoreApi.ALL.firstOrNull { it.id == id }?.let { if (StoreDemo.on) StoreDemo.Api(it) else it }

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } }
}

/** Two columns on a phone in portrait, about five on a tablet. */
@Composable
fun gameColumns() = GridCells.Adaptive(if (LocalConfiguration.current.screenWidthDp < 600) 150.dp else 200.dp)

@Composable
fun GameGrid(modifier: Modifier = Modifier, state: LazyGridState = rememberLazyGridState(), content: LazyGridScope.() -> Unit) = LazyVerticalGrid(
    columns = gameColumns(), modifier = modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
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

/** The cover of a store game; [blank] while there is none. */
@Composable
fun Cover(title: String, store: String, id: String, url: String = "", blank: @Composable () -> Unit = { LetterCover(title) }) {
    val ctx = LocalContext.current.applicationContext
    var image by remember(store, id) { mutableStateOf(Covers.cached(store, id)) }
    LaunchedEffect(store, id, url) { if (image == null) image = Covers.load(ctx, store, id, url) }
    image?.let {
        // Cropping a picture of clearly another shape would cut its logo.
        val fits = it.width.toFloat() / it.height in 1.6f..1.96f
        Image(
            it, contentDescription = "Cover of $title", contentScale = if (fits) ContentScale.Crop else ContentScale.Fit,
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest)
        )
    } ?: blank()
}

/** One game in a grid: picture, name on two lines, [lines] of state and the buttons. */
@Composable
fun GameTile(
    title: String, lines: List<String>, onOpen: () -> Unit, openLabel: String, enabled: Boolean = true, brand: StoreBrand? = null,
    cover: @Composable () -> Unit, buttons: @Composable RowScope.() -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(enabled = enabled, onClickLabel = openLabel, onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow), shape = MaterialTheme.shapes.medium
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)) {
            cover()
            if (brand != null) Surface(
                Modifier.align(Alignment.BottomStart).padding(8.dp), shape = MaterialTheme.shapes.small, color = cs.surface.copy(alpha = 0.9f), contentColor = cs.onSurface
            ) { Icon(painterResource(brand.icon), contentDescription = "From ${brand.title}", modifier = Modifier.padding(5.dp).size(18.dp)) }
        }
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Always the height of two lines, so that the buttons of a row stand side by side.
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, content = buttons)
    }
}

/** Empty places while a list loads. */
@Composable
fun GhostTile() = Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), shape = MaterialTheme.shapes.medium) {
    val c = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).background(c))
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth(0.8f).height(14.dp).clip(MaterialTheme.shapes.small).background(c))
        Box(Modifier.fillMaxWidth(0.5f).height(12.dp).clip(MaterialTheme.shapes.small).background(c))
        Spacer(Modifier.height(44.dp))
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
