// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Android refuses a clipboard text of about 1 MB. */
private const val COPY_MAX = 200_000

/** One log file with search and filters. [start]: the line to open at, from 0 on, or -1. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogViewer(file: File, start: Int, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var search by rememberSaveable { mutableStateOf("") }
    var errors by rememberSaveable { mutableStateOf(false) }
    var warnings by rememberSaveable { mutableStateOf(false) }
    var wrap by rememberSaveable { mutableStateOf(true) }

    val log by produceState<LogText?>(null, file) {
        val opened = withContext(Dispatchers.IO) { runCatching { LogText(file) }.getOrNull() }
        value = opened
        awaitDispose { opened?.close() }
    }
    // The numbers of the lines that are shown. Null: all.
    val rows by produceState<IntArray?>(null, log, errors, warnings) {
        val l = log
        value = if (l == null || !errors && !warnings) null
        else withContext(Dispatchers.IO) { l.find(null, { isActive }) { errors && SessionLogs.isError(it) || warnings && SessionLogs.isWarn(it) } }
    }
    val hits by produceState(IntArray(0), log, rows, search) {
        val l = log
        val r = rows
        if (l == null || search.isBlank()) { value = IntArray(0); return@produceState }
        delay(250) // the user still types
        value = withContext(Dispatchers.IO) { l.find(r, { isActive }) { it.contains(search, ignoreCase = true) } }
    }
    var hit by remember(hits) { mutableIntStateOf(0) }
    LaunchedEffect(hits) {
        if (hits.isEmpty()) return@LaunchedEffect
        hit = hits.indexOfFirst { it >= list.firstVisibleItemIndex }.coerceAtLeast(0)
        list.scrollToItem(hits[hit])
    }
    LaunchedEffect(log) { if (log != null && start > 0 && list.firstVisibleItemIndex == 0) list.scrollToItem(start) }
    fun go(by: Int) {
        if (hits.isEmpty()) return
        hit = Math.floorMod(hit + by, hits.size)
        scope.launch { list.scrollToItem(hits[hit]) }
    }
    fun copy() {
        val l = log ?: return
        val r = rows
        scope.launch {
            val (text, n, all) = withContext(Dispatchers.IO) { copyText(l, r) }
            val safe = withContext(Dispatchers.IO) { Redact.text(text, StoreTokens.secrets(ctx)) }
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(file.name, safe))
            Toast.makeText(ctx, if (n == all) Lang.s(R.string.common_copied) else Lang.q(R.plurals.log_copied_part, n, n), Toast.LENGTH_LONG).show()
        }
    }

    val short = LocalConfiguration.current.screenHeightDp < 480 // a phone in landscape: the search goes into the top bar
    val field: @Composable (Modifier) -> Unit = { SearchField(search, { v -> search = v }, Lang.s(R.string.log_search), it.fillMaxWidth()) }
    GlassPage(bar = {
        TopAppBar(
            title = { if (short) field(Modifier.padding(end = 8.dp)) else Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { BackButton(onBack) },
            actions = {
                val end = !list.canScrollForward
                IconButton(onClick = { scope.launch { list.scrollToItem(if (end) 0 else (list.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) } }) {
                    Icon(if (end) Icons.Rounded.VerticalAlignTop else Icons.Rounded.VerticalAlignBottom, contentDescription = Lang.s(if (end) R.string.log_to_start else R.string.log_to_end))
                }
                IconToggleButton(checked = wrap, onCheckedChange = { wrap = it }) { Icon(Icons.AutoMirrored.Rounded.WrapText, contentDescription = Lang.s(R.string.log_wrap)) }
                IconButton(onClick = { copy() }) { Icon(Icons.Rounded.ContentCopy, contentDescription = Lang.s(R.string.log_copy_shown)) }
            },
            expandedHeight = if (short) searchBarHeight() else TopAppBarDefaults.TopAppBarExpandedHeight,
            colors = glassBarColors()
        )
        if (!short) field(Modifier.padding(horizontal = 16.dp))
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            FilterChip(errors, { errors = !errors }, { Text(Lang.s(R.string.log_errors)) })
            FilterChip(warnings, { warnings = !warnings }, { Text(Lang.s(R.string.log_warnings)) })
            if (search.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (hits.isEmpty()) Lang.s(R.string.log_no_hits) else Lang.s(R.string.log_hit, hit + 1, hits.size), style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = { go(-1) }, enabled = hits.isNotEmpty()) { Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = Lang.s(R.string.log_previous_hit)) }
                IconButton(onClick = { go(1) }, enabled = hits.isNotEmpty()) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = Lang.s(R.string.log_next_hit)) }
            }
        }
    }) {
        val l = log ?: return@GlassPage
        val r = rows
        val count = r?.size ?: l.size
        if (count == 0) Box(Modifier.fillMaxSize().padding(top = LocalBarHeight.current), contentAlignment = Alignment.Center) {
            Text(Lang.s(if (l.size == 0) R.string.log_empty else R.string.log_no_such_lines), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val digits = "${l.size}".length
        val mark = MaterialTheme.colorScheme.secondaryContainer
        val found = SpanStyle(background = MaterialTheme.colorScheme.primaryContainer, color = MaterialTheme.colorScheme.onPrimaryContainer)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { BoxWithConstraints { // a log, in every language
            val width = maxWidth
            val side = rememberScrollState()
            SelectionContainer {
                LazyColumn(
                    (if (wrap) Modifier.fillMaxSize() else Modifier.horizontalScroll(side).widthIn(min = width).fillMaxHeight()), list,
                    PaddingValues(start = 12.dp, end = 12.dp, top = LocalBarHeight.current + 8.dp, bottom = 24.dp)
                ) {
                    items(count) { place ->
                        val n = r?.get(place) ?: place
                        val text = remember(l, n) { l.line(n) } // a few KB from the file cache
                        val here = if (search.isBlank()) n == start else hits.isNotEmpty() && hits.getOrNull(hit) == place
                        Row(Modifier.fillMaxWidth().background(if (here) mark else Color.Transparent), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DisableSelection { LogLine(AnnotatedString("${n + 1}".padStart(digits)), MaterialTheme.colorScheme.outline, false) }
                            LogLine(remember(text, search, found) { marked(text, search, found) }, logColor(text), wrap)
                        }
                    }
                }
            }
        } }
    }
}

@Composable
private fun LogLine(text: AnnotatedString, color: Color, wrap: Boolean) =
    Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, color = color, softWrap = wrap)

/** [text] with each [search] in it marked. */
internal fun marked(text: String, search: String, style: SpanStyle): AnnotatedString = if (search.isBlank()) AnnotatedString(text) else buildAnnotatedString {
    append(text)
    var at = text.indexOf(search, ignoreCase = true)
    while (at >= 0) {
        addStyle(style, at, at + search.length)
        at = text.indexOf(search, at + search.length, ignoreCase = true)
    }
}

/** The last lines of [rows] that fit into the clipboard, how many these are, and how many there are. */
internal fun copyText(log: LogText, rows: IntArray?, max: Int = COPY_MAX): Triple<String, Int, Int> {
    val all = rows?.size ?: log.size
    val lines = ArrayDeque<String>()
    var chars = 0
    for (p in all - 1 downTo 0) {
        val l = log.line(rows?.get(p) ?: p)
        chars += l.length + 1
        if (chars > max) break
        lines.addFirst(l)
    }
    return Triple(lines.joinToString("\n"), lines.size, all)
}
