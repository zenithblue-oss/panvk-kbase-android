// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether the Downloads page shows: the notification opens it from outside. */
object DownloadsView {
    /** Extra of [MainActivity]: open the page, and ask whether to stop the download with this key, if it is not empty. */
    const val EXTRA = "downloads"
    var open by mutableStateOf(false)
    /** The key of the download that the user is asked about. */
    var stopping by mutableStateOf<String?>(null)

    /** Once per intent: Android gives the same one again to a new activity. Another app can open the page this way, but nothing more. */
    fun fromIntent(intent: Intent?) {
        val key = intent?.getStringExtra(EXTRA) ?: return
        intent.removeExtra(EXTRA)
        open = true
        stopping = key.ifEmpty { null }
    }
}

/** The way to the page, with the number of games that are not finished. */
@Composable
fun DownloadsIcon() {
    val queue = StoreInstall.queue(LocalContext.current)
    val n by remember { derivedStateOf { queue.all.count { it.state != LoadState.DONE } } }
    Box {
        IconButton(onClick = { DownloadsView.open = true }) { Icon(Icons.Rounded.Download, contentDescription = if (n > 0) Lang.q(R.plurals.downloads_unfinished_spoken, n, n) else Lang.s(R.string.downloads_title)) }
        // Not a BadgedBox: it covers half of the icon, and the button cuts off what is outside its circle.
        if (n > 0) Badge(Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 2.dp).clearAndSetSemantics {}) { Text("$n") }
    }
}

/** All downloads of the stores. [wineBusy]: a game runs, so no other one can start. */
@Composable
fun DownloadsPage(wineBusy: Boolean, onLaunch: (Shortcut) -> Unit, onStores: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val queue = StoreInstall.queue(ctx)
    var error by remember { mutableStateOf<String?>(null) }
    fun play(d: Download) {
        if (StoreDemo.on) return
        scope.launch {
            val (entry, why) = withContext(Dispatchers.IO) { StoreInstall.read(StoreInstall.root(ctx, d.store, d.game.id))?.let { StoreInstall.entry(ctx, it) } ?: (null to Lang.s(R.string.downloads_game_gone)) }
            if (entry != null) onLaunch(entry) else error = why
        }
    }

    StoreScaffold(null, onBack, title = Lang.s(R.string.downloads_title)) {
        val all = queue.all
        PageList {
            error?.let { item(key = "error") { ErrorBanner(it, onDismiss = { error = null }) } }
            item(key = "head") { Head(queue) }
            if (SteamClient.task.run { progress != null || error != null }) item(key = "steam") { SteamLoading() }
            if (all.isEmpty()) item(key = "empty") { EmptyState(Icons.Rounded.DownloadDone, Lang.s(R.string.downloads_none), Lang.s(R.string.downloads_none_about)) {
                Button(onClick = onStores, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.downloads_open_stores)) }
            } }
            fun section(title: String, vararg states: LoadState) {
                val some = all.filter { it.state in states }
                if (some.isEmpty()) return
                item(key = states.first().name) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle(title, Modifier.weight(1f))
                        if (LoadState.DONE in states) TextButton(onClick = queue::forgetDone, modifier = Modifier.padding(top = 8.dp)) { // as SectionTitle
                            Text(Lang.s(R.string.downloads_clear)) }
                    }
                }
                items(some, key = { it.key }) { d ->
                    if (d.state in listOf(LoadState.WAITING, LoadState.DONE) && d.reason.isEmpty() && d.info.isEmpty()) DownloadRow(queue, d, next = d == some.first(), wineBusy) { play(d) }
                    else DownloadCard(queue, d, next = d == some.first(), wineBusy) { play(d) }
                }
            }
            section(Lang.s(R.string.downloads_section_running), LoadState.RUNNING)
            section(Lang.s(R.string.downloads_section_waiting), LoadState.WAITING)
            section(Lang.s(R.string.downloads_section_stopped), LoadState.PAUSED, LoadState.FAILED)
            section(Lang.s(R.string.downloads_section_done), LoadState.DONE)
        }
    }
    DownloadsView.stopping?.let { key ->
        val d = queue.find(key)?.takeIf { it.state != LoadState.DONE }
        if (d == null) LaunchedEffect(key) { DownloadsView.stopping = null } // finished in the meantime
        else StopDialog(d) { stop -> DownloadsView.stopping = null; if (stop) queue.stop(key) }
    }
}

@Composable
private fun Head(queue: DownloadQueue) {
    val ctx = LocalContext.current
    val free = remember(queue.progress?.done, queue.revision) { sizeText(ctx.filesDir.usableSpace) }
    val all = queue.all
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NotificationNotice()
        LabeledValue(Lang.s(R.string.stores_free), free)
        WifiSwitch()
        if (all.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = queue::pauseAll, enabled = all.any { it.active }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(Lang.s(R.string.downloads_pause_all)) }
            OutlinedButton(
                onClick = queue::resumeAll, enabled = all.any { it.state == LoadState.PAUSED || it.state == LoadState.FAILED }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) { Text(Lang.s(R.string.downloads_continue_all)) }
        }
    }
}

/** [next]: the first of its section, so that a waiting one need not be moved to the front. */
@Composable
private fun DownloadCard(queue: DownloadQueue, d: Download, next: Boolean, wineBusy: Boolean, onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val p = if (d.state == LoadState.RUNNING) queue.progress else null // only this card draws again every second
    val brand = StoreBrand.of(d.store)
    val ctx = LocalContext.current
    val signIn = brand?.api?.takeIf { d.state == LoadState.PAUSED && d.why == LoadPaused.SIGN_IN }?.signInPage
    val signedIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) queue.resume(d.key) }
    val big = d.state == LoadState.RUNNING
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow), shape = MaterialTheme.shapes.medium) { Box {
        if (big) {
            Box(Modifier.matchParentSize().clearAndSetSemantics {}.blur(16.dp)) { Cover(d.game.title, d.store, d.game.id, d.game.image) {} }
            Box(Modifier.matchParentSize().background(cs.surfaceContainerLow.copy(alpha = 0.85f))) // the text stays readable, also without the blur of Android 12
        }
        Column(Modifier.padding(if (big) 16.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(if (big) 144.dp else 112.dp).aspectRatio(16f / 9).clip(MaterialTheme.shapes.small)) { Cover(d.game.title, d.store, d.game.id, d.game.image) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (brand != null) Icon(painterResource(brand.icon), contentDescription = Lang.s(R.string.games_from_store, brand.title), modifier = Modifier.size(18.dp))
                        Text(d.game.title, style = if (big) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(loadText(d, p), style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
                    loadFacts(d, p?.copy(speed = 0)).ifEmpty { null }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
                }
            }
            val part = if (d.state == LoadState.RUNNING) p?.part else if (d.total > 0 && d.state != LoadState.DONE) (d.done.toFloat() / d.total).coerceIn(0f, 1f) else null
            if (part != null) LinearProgressIndicator(progress = { part }, modifier = Modifier.fillMaxWidth().height(if (big) 8.dp else 4.dp))
            else if (big) LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp))
            if (big) {
                val speed = p?.takeIf { it.part != null }?.speed ?: 0
                Facts(Lang.s(R.string.downloads_speed) to if (speed > 0) "${perSecond(speed)}" else "…", Lang.s(R.string.downloads_time) to if (speed > 0) timeText((p!!.total - p.done) / speed) else "…")
                SpeedGraph(queue, d.key)
            }
            if (d.reason.isNotEmpty()) Text(d.reason, style = MaterialTheme.typography.bodyMedium, color = if (d.state == LoadState.FAILED) cs.error else cs.onSurface)
            if (d.info.isNotEmpty()) Text(d.info, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tall = Modifier.heightIn(min = 48.dp)
                if (d.state == LoadState.DONE) {
                    Button(onClick = onPlay, enabled = !wineBusy, modifier = tall) { Text(Lang.s(R.string.common_play)) }
                    TextButton(onClick = { queue.forget(d.key) }, modifier = tall) { Text(Lang.s(R.string.downloads_forget)) }
                } else {
                    if (d.active) OutlinedButton(onClick = { queue.pause(d.key) }, modifier = tall) { Text(Lang.s(R.string.downloads_pause)) }
                    else if (signIn != null) Button(onClick = { signedIn.launch(Intent(ctx, signIn)) }, modifier = tall) { Text(Lang.s(R.string.stores_sign_in)) }
                    else Button(onClick = { queue.resume(d.key) }, modifier = tall) { Text(goOnText(d)) }
                    if (d.state == LoadState.WAITING && !next) OutlinedButton(onClick = { queue.first(d.key) }, modifier = tall) { Text(Lang.s(R.string.downloads_next)) }
                    TextButton(onClick = { DownloadsView.stopping = d.key }, modifier = tall) { Text(Lang.s(R.string.common_stop)) }
                }
            }
        }
    } }
}

/** The speed of the last minute, since the page is open. */
@Composable
private fun SpeedGraph(queue: DownloadQueue, key: String) {
    val seen = remember(key) { mutableStateListOf<Long>() }
    LaunchedEffect(key) {
        while (true) {
            queue.progress?.takeIf { it.part != null }?.let { seen += it.speed; if (seen.size > 60) seen.removeAt(0) }
            delay(1000)
        }
    }
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(40.dp)) {
        val top = (seen.maxOrNull() ?: 0).coerceAtLeast(1)
        val path = Path()
        seen.forEachIndexed { i, v ->
            val x = size.width * (60 - seen.size + i) / 59
            val y = size.height * (1 - v.toFloat() / top)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx()))
    }
}

/** A waiting or finished game that has nothing more to say. */
@Composable
private fun DownloadRow(queue: DownloadQueue, d: Download, next: Boolean, wineBusy: Boolean, onPlay: () -> Unit) = GameRow(
    d.game.title, listOf(loadText(d, null), Lang.line(listOfNotNull(StoreBrand.of(d.store)?.title, loadFacts(d, null).ifEmpty { null }))),
    cover = { Cover(d.game.title, d.store, d.game.id, d.game.image) }
) {
    if (d.state == LoadState.DONE) {
        FilledTonalIconButton(onClick = onPlay, enabled = !wineBusy, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.PlayArrow, contentDescription = Lang.s(R.string.downloads_play_spoken, d.game.title)) }
        IconButton(onClick = { queue.forget(d.key) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Close, contentDescription = Lang.s(R.string.downloads_forget_spoken, d.game.title)) }
    } else {
        var menu by remember { mutableStateOf(false) }
        IconButton(onClick = { queue.pause(d.key) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Pause, contentDescription = Lang.s(R.string.downloads_pause_spoken, d.game.title)) }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.MoreVert, contentDescription = Lang.s(R.string.games_menu_spoken, d.game.title)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (!next) DropdownMenuItem(text = { Text(Lang.s(R.string.downloads_next)) }, onClick = { menu = false; queue.first(d.key) }, modifier = Modifier.heightIn(min = 48.dp))
                DropdownMenuItem(text = { Text(Lang.s(R.string.common_stop)) }, onClick = { menu = false; DownloadsView.stopping = d.key }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
    }
}

internal fun goOnText(d: Download?) = if (d?.state == LoadState.FAILED) Lang.s(R.string.common_try_again) else Lang.s(R.string.common_continue)

@Composable
private fun StopDialog(d: Download, onClose: (stop: Boolean) -> Unit) {
    val ctx = LocalContext.current
    // Size of what goes, and whether the game was installed before and only its files are checked.
    val what by produceState<Pair<Long, Boolean>?>(null, d.key) {
        value = if (StoreDemo.on) d.done to false
        else withContext(Dispatchers.IO) { StoreInstall.partial(ctx, d) to (StoreInstall.read(StoreInstall.root(ctx, d.store, d.game.id))?.installed == true) }
    }
    val w = what
    AlertDialog(
        onDismissRequest = { onClose(false) },
        title = { Text(Lang.s(R.string.downloads_stop_title, d.game.title)) },
        text = {
            Text(
                if (w == null) "…"
                else if (w.second) Lang.s(R.string.downloads_stop_installed, size(w.first))
                else Lang.s(R.string.downloads_stop_new, size(w.first), Words(R.string.downloads_pause))
            )
        },
        confirmButton = { TextButton(onClick = { onClose(true) }, enabled = w != null) { Text(Lang.s(R.string.downloads_stop_yes)) } },
        dismissButton = { TextButton(onClick = { onClose(false) }) { Text(Lang.s(R.string.common_cancel)) } }
    )
}
