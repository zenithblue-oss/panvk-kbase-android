// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val LATE_MS = 30_000L
private const val FADE_MS = 200

/** The pages over the game on its own screen, which closes with the session. [onPage]: a page covers the game now. [onGame]: the game is in front now. */
internal fun sessionPages(a: ComponentActivity, onPage: () -> Unit, onGame: () -> Unit) = ComposeView(a).apply {
    setContent {
        PanvkTheme(mode = UiPrefs.theme(a), dynamic = UiPrefs.dynamic(a)) { SessionPages(stay = true) }
    }
    a.lifecycleScope.launch { // not in the composition: that one rests while the screen is covered
        val own = SessionFlow.view.value?.id
        if (own == null) { visibility = View.GONE; return@launch } // a test loop or a Wine tool
        launch {
            SessionFlow.view.collect {
                if (it?.phase != SessionPhase.PLAYING) { visibility = View.VISIBLE; onPage(); return@collect }
                onGame()
                delay(FADE_MS + 100L)
                if (SessionFlow.view.value?.phase != SessionPhase.PLAYING) return@collect
                visibility = View.GONE
                withContext(Dispatchers.Default) { System.gc() } // the pictures of the tiles and of this page are in GPU memory until then
            }
        }
        SessionFlow.view.first { it?.id != own }
        a.finish()
    }
}

/** Loading page, exit page and what stays after a crash, over everything else. [stay]: the last page stays when the session is over. */
@Composable
internal fun SessionPages(stay: Boolean = false) {
    val now by SessionFlow.view.collectAsState()
    val last = remember { arrayOfNulls<SessionView>(1) } // still shown while it fades out
    now?.takeIf { it.phase != SessionPhase.PLAYING }?.let { last[0] = it }
    AnimatedVisibility(
        visible = now?.let { it.phase != SessionPhase.PLAYING } ?: (stay && last[0] != null),
        enter = EnterTransition.None, exit = if (now == null) ExitTransition.None else fadeOut(tween(FADE_MS))
    ) {
        last[0]?.let { SessionPage(it) }
    }
    now?.let { OpenLogs(it) }
}

/** Opens the logs page from the screen that is in front, and takes the exit page away once it is covered. */
@Composable
private fun OpenLogs(v: SessionView) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, v.id, v.logs) {
        var opened = false
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP && opened || e == Lifecycle.Event.ON_RESUME && opened) SessionFlow.clear(v.id) // covered, or closed at once
            if (e == Lifecycle.Event.ON_RESUME && v.logs != null && !opened) { opened = true; SessionLogsActivity.open(ctx, v.logs, v.count) }
        }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }
}

private fun title(v: SessionView) = when (v.phase) {
    SessionPhase.CLOSING -> Lang.s(R.string.end_title, v.name)
    else -> v.name
}

@Composable
private fun SessionPage(v: SessionView) {
    val ctx = LocalContext.current
    val store = v.game?.store.orEmpty()
    val id = v.game?.storeId.orEmpty()
    // At once if the cover is in memory: the exit page, and this page on the screen of the game, have the art in their first frame.
    // It goes with the page; the cover itself stays in memory for the in-game menu.
    var art by remember(store, id) { mutableStateOf(Covers.cached(store, id)?.let(::sessionArt)) }
    var sought by remember(store, id) { mutableStateOf(art != null || store.isEmpty()) }
    LaunchedEffect(store, id) {
        if (!sought) { art = withContext(Dispatchers.IO) { Covers.local(ctx, store, id)?.let(::sessionArt) }; sought = true }
    }
    val fade by animateFloatAsState(if (art == null) 0f else 1f, tween(250))
    val focus = remember { FocusRequester() }
    LaunchedEffect(v.phase) { runCatching { focus.requestFocus() } } // no key goes to the page below
    BackHandler { if (v.phase == SessionPhase.RESULT) SessionFlow.clear(v.id) }
    // Art is dimmed with black, so its page is dark in the light theme too.
    PanvkTheme(mode = if (store.isEmpty()) UiPrefs.theme(ctx) else "dark", dynamic = UiPrefs.dynamic(ctx)) { Surface(
        Modifier.fillMaxSize().semantics { paneTitle = title(v) }, color = MaterialTheme.colorScheme.surface
    ) {
        art?.let {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade }) {
                Image(it.back, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = it.dim)))
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
            val picture: @Composable (Modifier) -> Unit = { m -> v.game?.let { g -> Picture(g, art, sought, m) } }
            val state: @Composable (Modifier) -> Unit = { m ->
                Column(
                    m.focusRequester(focus).focusable().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally
                ) { State(v) }
            }
            // A phone in landscape has no room for one below the other.
            if (maxHeight < 480.dp && maxWidth > maxHeight && v.game != null) Row(
                Modifier.widthIn(max = 760.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(32.dp)
            ) { picture(Modifier.weight(1f)); state(Modifier.weight(1f)) }
            else Column(
                Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally
            ) { picture(Modifier); state(Modifier.weight(1f, fill = false)) }
        }
    } }
}

/** The art of a game on its pages: [cover] is sharp, [back] small and blurred, and black over it with [dim] keeps the text readable. */
private class SessionArt(val cover: ImageBitmap, val back: ImageBitmap, val dim: Float)

private fun sessionArt(cover: ImageBitmap): SessionArt? {
    val all = cover.asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false) ?: return null // is in GPU memory
    val w = 128
    val h = (w * all.height / all.width).coerceIn(1, 2 * w)
    val px = IntArray(w * h)
    Bitmap.createScaledBitmap(all, w, h, true).getPixels(px, 0, w, 0, 0, w, h)
    repeat(3) { boxBlur(px, w, h, 2) }
    return SessionArt(cover, Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap(), artDim(px))
}

/** Black over a picture so that its brightest part is at most a grey of 80: the text of the dark theme has 4.5:1 on that. */
internal fun artDim(px: IntArray): Float {
    val brightest = px.maxOf { maxOf(it shr 16 and 255, it shr 8 and 255, it and 255) }
    return (1 - 80f / brightest.coerceAtLeast(1)).coerceAtLeast(0.4f)
}

/** [sought]: false while the art may still come. */
@Composable
private fun Picture(g: Shortcut, art: SessionArt?, sought: Boolean, modifier: Modifier) = Box(modifier, contentAlignment = Alignment.Center) {
    if (art != null) Image(
        art.cover, contentDescription = Lang.s(R.string.games_cover, g.name),
        modifier = Modifier.heightIn(max = 240.dp).aspectRatio(art.cover.width.toFloat() / art.cover.height).clip(MaterialTheme.shapes.large)
    )
    else if (sought) GameIcon(g, size = 96)
    else Box(Modifier.fillMaxWidth().aspectRatio(16f / 9))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.State(v: SessionView) {
    val ctx = LocalContext.current
    val type = MaterialTheme.typography
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        title(v), Modifier.semantics { heading() }, style = type.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        maxLines = 3, overflow = TextOverflow.Ellipsis
    )
    if (v.phase == SessionPhase.RESULT) {
        Text(v.result?.title.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = type.titleMedium, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        v.result?.detail?.takeIf { it.isNotEmpty() }?.let { Text(it, style = type.bodyMedium, color = dim, textAlign = TextAlign.Center) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!v.result?.needs.isNullOrEmpty()) Button(onClick = {
                SessionFlow.clear(v.id)
                RequirementsView.show(v.game?.components, v.result?.needs, ctx)
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.settings_requirements_title)) }
            if (v.collect != null) Button(onClick = { showLogs(ctx.applicationContext, v) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.end_show_logs)) }
            OutlinedButton(onClick = { SessionFlow.clear(v.id) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_close)) }
        }
        return
    }
    LinearProgressIndicator(Modifier.widthIn(max = 240.dp).fillMaxWidth())
    // The update of the Windows files is part of a start, and it can take minutes: it says so itself.
    val update by produceState(ContainerManager.updateText) { while (true) { value = ContainerManager.updateText; delay(500) } }
    Text(
        update?.takeIf { v.phase == SessionPhase.LOADING }?.text ?: v.step, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = type.bodyLarge, color = dim, textAlign = TextAlign.Center
    )
    if (v.phase == SessionPhase.LOADING) {
        var late by remember(v.id) { mutableStateOf(false) }
        LaunchedEffect(v.id) { delay(LATE_MS - (System.nanoTime() - v.since) / 1_000_000); late = true }
        if (late) Text(Lang.s(R.string.load_late), style = type.bodyMedium, color = dim, textAlign = TextAlign.Center)
        OutlinedButton(onClick = {
            SessionFlow.closing(byUser = true)
            if (v.started) Thread({ ContainerManager.exitSession(ctx.applicationContext) }, "exit-session").start()
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_cancel)) }
    } else {
        var late by remember(v.id) { mutableStateOf(false) }
        LaunchedEffect(v.id) { delay(LATE_MS); late = true; delay(LATE_MS); SessionFlow.giveUp(v.id) }
        // Leaves the page only. The session goes on ending, and its logs are saved.
        if (late) OutlinedButton(onClick = { SessionFlow.giveUp(v.id) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_close)) }
    }
}

/** Without logging the logs are only put together when the user wants to see them. */
private fun showLogs(app: Context, v: SessionView) {
    val collect = v.collect ?: return
    SessionFlow.saving(v.id)
    Thread({
        try { SessionFlow.openLogs(v.id, collect().name, GameSession.count.value) } catch (e: Exception) {
            v.result?.let { SessionFlow.result(v.id, it, null) }
            app.mainExecutor.execute { Toast.makeText(app, Lang.s(R.string.end_logs_failed, (e as? UserMessage)?.text ?: e.message), Toast.LENGTH_LONG).show() }
        }
    }, "session-logs").start()
}
