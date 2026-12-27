// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One recorded run. [perf]: its performance report, empty without one. */
private class SavedSession(val dir: File, val json: JSONObject, val perf: JSONObject) {
    val game: String = json.optString("game").ifEmpty { dir.name }
    val result get() = plainResult(json) // in the language of the moment
    val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(json.optLong("time")))
    val tone get() = if (result.ok) Tone.Ok else if (result.bad) Tone.Error else Tone.Neutral
}

private enum class LogTab(@param:StringRes val title: Int) {
    OVERVIEW(R.string.sessions_tab_overview), PROBLEMS(R.string.sessions_tab_problems), FILES(R.string.sessions_tab_files), DETAILS(R.string.sessions_tab_details)
}

/** The recorded runs, and the logs of each one. Follows the exit page of a game when logging is on. */
class SessionLogsActivity : ComponentActivity() {
    companion object {
        const val EXTRA_DIR = "dir"
        private const val EXTRA_SESSION = "session"
        private const val EXTRA_GAME = "game"

        /**
         * Without [dirName] the list of all runs, or of those of [game]. [session]: the page opens by itself after this one, and closes
         * when the next one starts. Null: the user opens it.
         */
        fun open(ctx: Context, dirName: String? = null, session: Int? = null, game: String? = null) {
            ctx.startActivity(Intent(ctx, SessionLogsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
                if (dirName != null) putExtra(EXTRA_DIR, dirName)
                if (session != null) putExtra(EXTRA_SESSION, session)
                if (game != null) putExtra(EXTRA_GAME, game)
            })
        }

        fun share(ctx: Context, dir: File, onBusy: ((Boolean) -> Unit)? = null) {
            Toast.makeText(ctx, Lang.s(R.string.common_preparing_zip), Toast.LENGTH_SHORT).show()
            onBusy?.invoke(true)
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    val zip = withContext(Dispatchers.IO) { SessionLogs.zip(ctx, dir) }
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", zip)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "PanPlay session logs: ${dir.name}") // English, like the logs
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    ctx.startActivity(Intent.createChooser(send, Lang.s(R.string.sessions_share_title)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (t: Throwable) {
                    Toast.makeText(ctx, Lang.s(R.string.common_share_failed, "$t"), Toast.LENGTH_LONG).show()
                } finally {
                    onBusy?.invoke(false)
                }
            }
        }
    }

    private var uploadEndpoint: String = PANVK_UPLOAD_ENDPOINT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        uploadEndpoint = resolveUploadEndpoint(this, intent?.getStringExtra("uploadEndpoint"))
        setContent {
            PanvkTheme(mode = UiPrefs.theme(this), dynamic = UiPrefs.dynamic(this)) {
                EdgeToEdge()
                Screen(intent.getStringExtra(EXTRA_DIR), uploadEndpoint)
            }
        }
    }

    @Composable
    private fun Screen(want: String?, uploadEndpoint: String) {
        val uploadState = rememberCloudUploadState(endpoint = uploadEndpoint)
        CloudUploadFlow(state = uploadState)
        if (intent.hasExtra(EXTRA_SESSION)) LaunchedEffect(uploadState) {
            GameSession.awaitNext(intent.getIntExtra(EXTRA_SESSION, 0))
            snapshotFlow { uploadState.run { isBusy || showLinkDialog || showErrorDialog } }.first { !it } // the user has seen the link
            finish()
        }

        var reload by remember { mutableIntStateOf(0) }
        val sessions by produceState<List<SavedSession>?>(null, reload) {
            value = withContext(Dispatchers.IO) {
                SessionLogs.list(this@SessionLogsActivity).map { d ->
                    val json = SessionLogs.summary(d)
                    val perf = if (json.isNull("perfId")) JSONObject() else PerfRecorder.summary(this@SessionLogsActivity, json.optString("perfId"))
                    SavedSession(d, json, perf)
                }
            }
        }
        var open by rememberSaveable { mutableStateOf(want) }
        var fromList by rememberSaveable { mutableStateOf(want == null) }
        var game by rememberSaveable { mutableStateOf(intent.getStringExtra(EXTRA_GAME).orEmpty()) }
        var tab by rememberSaveable { mutableStateOf(LogTab.OVERVIEW) }
        var file by rememberSaveable { mutableStateOf<String?>(null) }
        var line by rememberSaveable { mutableIntStateOf(-1) }

        val all = sessions ?: return Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
        val s = all.firstOrNull { it.dir.name == open }
        val files = remember(s) {
            (s?.dir?.listFiles() ?: emptyArray()).filter { it.isFile && it.name != "session.json" }.sortedWith(compareBy({ logGroup(it.name) }, { it.name }))
        }
        val found by produceState<List<Problem>?>(null, files) { value = null; value = withContext(Dispatchers.IO) { problems(files) } }
        val pages = rememberSaveableStateHolder() // a page is where it was when the user comes back from a log
        val shown = files.firstOrNull { it.name == file }
        val toList = { open = null; fromList = true; tab = LogTab.OVERVIEW }
        when {
            s == null -> pages.SaveableStateProvider("list") {
                SessionList(all, game, { game = it }) { open = it.dir.name; tab = LogTab.OVERVIEW }
            }
            shown != null -> {
                BackHandler { file = null }
                LogViewer(shown, line) { file = null }
            }
            else -> {
                val back = { if (fromList) toList() else finish() }
                BackHandler { back() }
                SessionPage(
                    s, files, found, tab, { tab = it }, pages, uploadState, back, toList.takeIf { !fromList },
                    onDeleted = { toList(); reload++ }
                ) { name, at -> line = at; file = name }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SessionList(all: List<SavedSession>, game: String, onGame: (String) -> Unit, onOpen: (SavedSession) -> Unit) = GlassPage(bar = {
        TopAppBar(title = { Text(Lang.s(R.string.settings_sessions_title)) }, navigationIcon = { BackButton { finish() } }, colors = glassBarColors())
    }) {
        val games = (all.map { it.game } + game).filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }
        val shown = all.filter { game.isEmpty() || it.game == game }
        PageList {
            if (games.size > 1 || game.isNotEmpty()) item {
                DropdownField(Lang.s(R.string.sessions_game), listOf("" to Lang.s(R.string.sessions_all_games)) + games.map { it to it }, game, onGame, Modifier.fillMaxWidth())
            }
            if (shown.isEmpty()) item {
                EmptyState(
                    Icons.Rounded.History, Lang.s(R.string.sessions_none_title), Lang.s(R.string.sessions_none_text, Words(R.string.recording_gaming))
                )
            }
            items(shown, key = { it.dir.name }) { s ->
                Card(
                    { onOpen(s) }, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(s.game, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        StatusPill(s.result.title, s.tone)
                        Dim(Lang.line(listOf(s.time, durationText(s.json.optLong("durationSec")))))
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SessionPage(
        s: SavedSession, files: List<File>, found: List<Problem>?, tab: LogTab, onTab: (LogTab) -> Unit,
        pages: androidx.compose.runtime.saveable.SaveableStateHolder, uploadState: CloudUploadState,
        onBack: () -> Unit, onAll: (() -> Unit)?, onDeleted: () -> Unit, onOpen: (String, Int) -> Unit
    ) {
        var sharing by remember { mutableStateOf(false) }
        var deleting by remember { mutableStateOf(false) }
        val busy = uploadState.isBusy || sharing
        GlassPage(bar = {
            TopAppBar(
                title = { Text(s.game, maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = { BackButton(onBack) },
                actions = {
                    if (onAll != null) IconButton(onClick = onAll, enabled = !busy) { Icon(Icons.Rounded.History, contentDescription = Lang.s(R.string.sessions_all_spoken)) }
                    IconButton(onClick = { deleting = true }, enabled = !busy) { Icon(Icons.Rounded.Delete, contentDescription = Lang.s(R.string.sessions_delete_spoken)) }
                },
                colors = glassBarColors()
            )
            PrimaryScrollableTabRow(tab.ordinal, edgePadding = 8.dp, containerColor = Color.Transparent, divider = {}, minTabWidth = 0.dp) {
                LogTab.entries.forEach { t ->
                    Tab(tab == t, { onTab(t) }, Modifier.heightIn(min = 48.dp), unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) {
                        Text(Lang.s(t.title), Modifier.padding(horizontal = 14.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    }
                }
            }
        }) {
            val parts by produceState<List<Pair<String, String>>>(emptyList(), files) {
                value = withContext(Dispatchers.IO) {
                    fun text(name: String) = files.firstOrNull { it.name == name }?.readText().orEmpty()
                    configParts(text("config.txt")) + ("Device" to text("device.txt").trim())
                }.filter { it.second.isNotEmpty() }
            }
            pages.SaveableStateProvider("${s.dir.name}/$tab") {
                PageList {
                    when (tab) {
                        LogTab.OVERVIEW -> {
                            item { ResultCard(s, found) { onTab(LogTab.PROBLEMS) } }
                            item { Actions(s, uploadState, busy) { sharing = it } }
                            item { SettingsCard { Column { sessionFacts(s.json, s.perf).forEach { (k, v) -> InfoRow(k, v) } } } }
                        }
                        LogTab.PROBLEMS -> problemItems(found, onOpen)
                        LogTab.FILES -> LogGroup.entries.forEach { g ->
                            val own = files.filter { logGroup(it.name) == g }
                            if (own.isNotEmpty()) item(key = g.name) {
                                SectionTitle(Lang.s(g.title))
                                SettingsCard { Column { own.forEach { f -> FileRow(f) { onOpen(f.name, -1) } } } }
                            }
                        }
                        LogTab.DETAILS -> items(parts) { (title, text) ->
                            SectionTitle(partTitle(title))
                            SettingsCard { SelectionContainer { Mono(text) } }
                        }
                    }
                }
            }
        }
        if (deleting) AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(Lang.s(R.string.sessions_delete_title)) },
            text = { Text(Lang.s(R.string.sessions_delete_text, s.game, s.time)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    CoroutineScope(Dispatchers.Main).launch {
                        withContext(Dispatchers.IO) { SessionLogs.delete(this@SessionLogsActivity, s.dir) }
                        onDeleted()
                    }
                }) { Text(Lang.s(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }

    @Composable
    private fun ResultCard(s: SavedSession, found: List<Problem>?, onProblems: () -> Unit) = SettingsCard {
        StatusPill(s.result.title, s.tone)
        if (s.result.detail.isNotEmpty()) Text(s.result.detail, style = MaterialTheme.typography.bodyMedium)
        Dim(Lang.line(listOf(s.time)))
        if (s.result.needs.isNotEmpty()) TextButton(
            onClick = { RequirementsView.show(id = s.result.needs, from = this@SessionLogsActivity) }, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(0.dp)
        ) { Text(Lang.s(R.string.settings_requirements_title)) }
        if (!found.isNullOrEmpty()) TextButton(onClick = onProblems, contentPadding = PaddingValues(0.dp)) { Text(counts(found)) }
    }

    private fun counts(found: List<Problem>): String {
        val errors = found.count { it.error }
        val warnings = found.size - errors
        return Lang.line(listOfNotNull(
            if (errors > 0) Lang.q(R.plurals.sessions_errors, errors, errors) else null, if (warnings > 0) Lang.q(R.plurals.sessions_warnings, warnings, warnings) else null
        ), Lang.s(R.string.common_comma))
    }

    @Composable
    private fun Actions(s: SavedSession, uploadState: CloudUploadState, busy: Boolean, onSharing: (Boolean) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val tall = Modifier.heightIn(min = 48.dp)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { uploadState.startFlow(s.dir) }, enabled = !busy, modifier = tall) { Text(Lang.s(R.string.sessions_send)) }
            OutlinedButton(
                onClick = { share(this@SessionLogsActivity, s.dir, onSharing) }, enabled = !busy, modifier = tall.semantics { contentDescription = Lang.s(R.string.sessions_share) }
            ) { Text(Lang.s(R.string.sessions_share)) }
            if (s.perf.length() > 0) OutlinedButton(
                onClick = { PerfReportActivity.open(this@SessionLogsActivity, id = s.json.optString("perfId")) }, modifier = tall
            ) { Text(Lang.s(R.string.sessions_performance)) }
        }
        Dim(Lang.s(R.string.sessions_send_about))
    }

    private fun LazyListScope.problemItems(found: List<Problem>?, onOpen: (String, Int) -> Unit) {
        if (found == null) return item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (found.isEmpty()) return item { EmptyState(Icons.Rounded.CheckCircle, Lang.s(R.string.sessions_no_problems_title), Lang.s(R.string.sessions_no_problems_text)) }
        for ((title, own) in listOf(R.string.sessions_errors_title to found.filter { it.error }, R.string.sessions_warnings_title to found.filter { !it.error })) {
            if (own.isEmpty()) continue
            item { SectionTitle(Lang.s(title, own.size)) }
            items(own) { p ->
                Card(
                    { onOpen(p.file, p.line) }, Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Mono(p.text, if (p.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary, 4)
                        Dim(Lang.line(listOfNotNull(Lang.s(R.string.sessions_place, p.file, p.line + 1), if (p.count > 1) Lang.q(R.plurals.sessions_times, p.count, p.count) else null)))
                    }
                }
            }
        }
    }

    @Composable
    private fun FileRow(f: File, onOpen: () -> Unit) = Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = Lang.s(R.string.sessions_open_file, f.name), onClick = onOpen).heightIn(min = 48.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Description, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(f.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        val bytes = remember(f) { f.length() }
        Dim(if (bytes < 1 shl 20) Lang.s(R.string.unit_kib, (bytes + 1023) / 1024) else "${size(bytes)}")
    }

    @Composable
    private fun Dim(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    /** Lines of a log: from left to right in every language. */
    @Composable
    private fun Mono(text: String, color: Color = Color.Unspecified, maxLines: Int = Int.MAX_VALUE) =
        Text(text, style = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}
