// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Raised after every change of a global choice, so that all screens read it again. */
val componentChoiceRev = mutableIntStateOf(0)

val BUSY_TEXT get() = Lang.s(R.string.common_busy)

/** What the user should know about a component before choosing another version of it. */
private fun about(type: String): String = when (type) {
    "Proton" -> Lang.s(R.string.versions_about_proton)
    "DXVK" -> Lang.s(R.string.versions_about_dxvk)
    "VKD3D" -> Lang.s(R.string.versions_about_vkd3d)
    "FEXCore" -> Lang.s(R.string.versions_about_fexcore)
    "Box64" -> Lang.s(R.string.versions_about_box64)
    ComponentChoice.DRIVER -> Lang.s(R.string.versions_about_driver)
    else -> ""
}

/** What fits and what to look out for, for the version that is chosen now. */
@Composable
private fun VersionNotes(type: String, c: InstalledContent?) {
    val warning = c?.let { ComponentChoice.warning(type, it.versionName) }
    if (c?.source != null) Text(
        Lang.s(R.string.versions_foreign, ComponentSources.shown(c.source.fits)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (warning != null) Text(warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/** The version of [type] for all games that have no choice of their own. */
@Composable
fun GlobalVersionField(type: String, installed: List<InstalledContent>, enabled: Boolean) {
    val ctx = LocalContext.current
    val global = remember(componentChoiceRev.intValue) { ComponentChoice.global(ctx) }
    val selected = global[type].orEmpty()
    DropdownField(
        label = Lang.s(R.string.versions_for_all),
        options = ComponentChoice.options(type, perGame = false, selected = selected, global = global, installed = installed,
            separate = remember(componentChoiceRev.intValue, installed) { if (type == "Proton") ContainerManager.separate(ctx) else ({ _: String -> false }) }),
        selected = selected,
        onSelect = {
            if (!ComponentChoice.setGlobal(ctx, type, it)) Toast.makeText(ctx, BUSY_TEXT, Toast.LENGTH_LONG).show()
            componentChoiceRev.intValue++
        },
        enabled = enabled
    )
    VersionNotes(type, installed.firstOrNull { it.type == type && it.versionName == selected })
}

/** "Component versions" of one game, for the components [types]: closed by default, the first entry of every list is the global setting. */
@Composable
fun ComponentChoiceFields(types: List<String>, selected: Map<String, String>, onChange: (Map<String, String>) -> Unit) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val rev = componentChoiceRev.intValue + ComponentInstall.task.revision
    val global = remember(rev) { ComponentChoice.global(ctx) }
    var separate by remember { mutableStateOf<(String) -> Boolean>({ false }) }
    val installed by produceState<List<InstalledContent>?>(null, rev) {
        val (sep, list) = withContext(Dispatchers.IO) { ContainerManager.separate(ctx) to ContentManager.list(ctx) }
        separate = sep
        value = list
    }
    TextButton(onClick = { open = !open }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(selected.keys.count { it in types }.let { if (it == 0) Lang.s(R.string.versions_game) else Lang.q(R.plurals.versions_game_changed, it, it) }, Modifier.weight(1f, fill = false))
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = Lang.s(if (open) R.string.common_collapse else R.string.common_expand))
    }
    val list = installed
    if (open && list != null) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            Lang.s(R.string.versions_game_about),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        for (type in types) {
            val sel = selected[type].orEmpty()
            DropdownField(
                label = ComponentChoice.title(type),
                options = ComponentChoice.options(type, perGame = true, selected = sel, global = global, installed = list, separate = separate),
                selected = sel,
                onSelect = { onChange(if (it.isEmpty()) selected - type else selected + (type to it)) }
            )
            VersionNotes(type, list.firstOrNull { it.type == type && it.versionName == sel })
        }
    }
}

/** A start was refused because a chosen version is gone: say which one, and offer PanPlay's build or another installed version. */
@Composable
fun ComponentProblemDialog(problems: List<ComponentChoice.Problem>, onUse: (picks: Map<String, String>) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var picks by remember { mutableStateOf(emptyMap<String, String>()) }
    val options by produceState(emptyMap<String, List<Pair<String, String>>>()) {
        value = withContext(Dispatchers.IO) {
            val installed = ContentManager.list(ctx)
            val drivers = DriverManager.getDrivers(ctx)
            problems.map { it.type }.distinct().associateWith { ComponentChoice.replacements(it, installed, drivers) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(Lang.s(R.string.versions_missing_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                problems.forEach { Text(it.text) }
                Text(Lang.s(R.string.versions_missing_about) + if (problems.any { !it.perGame }) " " + Lang.s(R.string.versions_missing_for_all) else "")
                for ((type, list) in options) DropdownField(
                    label = ComponentChoice.title(type), options = list, selected = picks[type] ?: ComponentChoice.OWN, onSelect = { picks = picks + (type to it) }
                )
            }
        },
        confirmButton = { TextButton(onClick = { onUse(picks) }, enabled = options.isNotEmpty()) { Text(Lang.s(R.string.versions_missing_use)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Lang.s(R.string.common_cancel)) } }
    )
}

/** Text of a delete dialog: who uses this version and what happens then. */
fun deleteText(usedBy: List<String>): String = Lang.s(R.string.component_delete_files) +
    if (usedBy.isEmpty()) "" else " " + Lang.s(R.string.component_delete_used, usedBy.joinToString())

@Composable
fun PlainCard(content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

/** A download that stopped half way: size, loaded size and Delete. */
@Composable
fun PartRow(p: HttpLoad.Part, onDelete: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(p.name, style = MaterialTheme.typography.bodyLarge)
        Text(Lang.s(R.string.part_loaded, size(p.total, mib = true), size(p.loaded, mib = true)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    IconButton(onClick = onDelete) { Icon(Icons.Rounded.DeleteOutline, contentDescription = Lang.s(R.string.part_delete_spoken, p.name)) }
}

/** Downloads that stopped half way, with Delete. "Continue" stands at the version itself. */
@Composable
fun LoadedParts(busy: Boolean) {
    val ctx = LocalContext.current
    var deleted by remember { mutableIntStateOf(0) }
    val parts = remember(busy, deleted, ComponentInstall.task.revision) {
        HttpLoad.parts(ctx.cacheDir).filter { it.url != BindlessZip.URL && !Requirements.owns(it.url) } // those are on their own cards
    }
    if (busy || parts.isEmpty()) return
    PlainCard {
        Text(Lang.s(R.string.part_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(Lang.s(R.string.part_about),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (p in parts) PartRow(p) { HttpLoad.forget(p.file); deleted++ }
    }
}

/** Full-screen page: versions of a component from its GitHub repositories. [running]: a game runs, so nothing may be deleted. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComponentVersionsPage(initialType: String, running: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val task = ComponentInstall.task
    val sources = remember { ComponentSources.all(ctx) }
    var type by remember { mutableStateOf(initialType) }
    var showTest by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf<Pair<InstalledContent, List<String>>?>(null) }
    var deletingPrefix by remember { mutableStateOf<File?>(null) }
    val installed by produceState(emptyList<InstalledContent>(), task.revision) { value = withContext(Dispatchers.IO) { ContentManager.list(ctx) } }
    val shown = sources.filter { it.type == type && (showTest || !it.test) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant

    FullScreenDialog(onDismiss) {
        GlassPage(bar = {
            TopAppBar(
                title = { Text(Lang.s(R.string.versions_title)) },
                navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = Lang.s(R.string.common_back)) } },
                actions = { IconButton(onClick = { refresh++ }) { Icon(Icons.Rounded.Refresh, contentDescription = Lang.s(R.string.versions_reload)) } },
                colors = glassBarColors()
            )
        }) {
            PageList {
                item {
                    DropdownField(
                        Lang.s(R.string.versions_component), (ComponentChoice.TYPES + ComponentChoice.DRIVER).map { it to ComponentChoice.title(it) }, type, { type = it }
                    )
                }
                item {
                    Text(
                        Lang.s(R.string.versions_about) + " " + about(type),
                        style = MaterialTheme.typography.bodyMedium, color = dim
                    )
                }
                task.error?.let { item { ErrorBanner(it, onDismiss = { task.error = null }) } }
                task.progress?.let { (text, fraction) ->
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BusyCard(text, fraction)
                            OutlinedButton(onClick = { task.cancel() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.common_cancel)) }
                        }
                    }
                }

                item { LoadedParts(task.progress != null) }

                if (type != ComponentChoice.DRIVER) {
                    item { SectionTitle(Lang.s(R.string.versions_installed)) }
                    item {
                        PlainCard {
                            GlobalVersionField(type, installed, enabled = !running)
                            val extra = installed.filter { it.type == type && !ContentManager.ours(it) }
                            extra.forEach { c ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(ComponentChoice.label(c), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                    IconButton(
                                        onClick = { deleting = c to ComponentChoice.usedBy(ctx, type, c.versionName) },
                                        enabled = !running && task.progress == null
                                    ) { Icon(Icons.Rounded.DeleteOutline, contentDescription = Lang.s(R.string.versions_delete_spoken, ComponentChoice.label(c))) }
                                }
                            }
                            if (extra.isEmpty()) Text(Lang.s(R.string.versions_only_own), style = MaterialTheme.typography.bodySmall, color = dim)
                        }
                    }
                }

                // A deleted Proton leaves its Windows files, because they can hold saves. This list is the way to remove them.
                val prefixes = if (type == "Proton") ContainerManager.extraPrefixes(ctx) else emptyList()
                if (prefixes.isNotEmpty()) {
                    item { SectionTitle(Lang.s(R.string.versions_prefixes)) }
                    item {
                        PlainCard {
                            for (p in prefixes) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(prefixTitle(p), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                IconButton(onClick = { deletingPrefix = p }, enabled = !running && task.progress == null) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = Lang.s(R.string.versions_prefix_delete_spoken, prefixTitle(p)))
                                }
                            }
                        }
                    }
                }

                if (type == "Proton" && ContainerRescue.old(ctx.filesDir).isNotEmpty()) item {
                    OldContainerList(enabled = !running && task.progress == null)
                }

                if (sources.any { it.type == type && it.test }) item {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = showTest, role = Role.Switch, onValueChange = { showTest = it }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(Lang.s(R.string.versions_test), style = MaterialTheme.typography.bodyLarge)
                            Text(Lang.s(R.string.versions_test_about),
                                style = MaterialTheme.typography.bodySmall, color = if (showTest) MaterialTheme.colorScheme.error else dim)
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(checked = showTest, onCheckedChange = null)
                    }
                }
                if (sources.none { it.type == type }) item {
                    Text(Lang.s(R.string.versions_no_source),
                        style = MaterialTheme.typography.bodyMedium, color = dim)
                }
                shown.forEach { src ->
                    item(key = "${src.repo}/${src.tag}/${src.asset.pattern}") { SourceCard(src, refresh, showTest, busy = task.progress != null, rev = task.revision) }
                }
            }
        }
    }

    deleting?.let { (c, users) ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(Lang.s(R.string.versions_delete_title)) },
            text = {
                Text(ComponentChoice.label(c) + "\n\n" + deleteText(users) +
                    if (c.type == "Proton") " " + Lang.s(R.string.versions_delete_prefix_stays) else "")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    val app: Context = ctx.applicationContext
                    task.start(Lang.s(R.string.common_deleting)) {
                        if (!ContentManager.delete(app, c)) throw UserMessage(R.string.versions_not_deleted)
                    }
                }) { Text(Lang.s(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }
    deletingPrefix?.let { p ->
        AlertDialog(
            onDismissRequest = { deletingPrefix = null },
            title = { Text(Lang.s(R.string.versions_prefix_delete_title)) },
            text = {
                Text("${prefixTitle(p)}\n\n" + Lang.s(R.string.versions_prefix_delete_about) +
                    if (ProtonPrefix.ownUsers(p) == null) "" else "\n\n" + Lang.s(R.string.versions_prefix_delete_users, "${ProtonPrefix.USERS_FROM}${p.name}"))
            },
            confirmButton = {
                TextButton(onClick = {
                    deletingPrefix = null
                    val app: Context = ctx.applicationContext
                    task.start(Lang.s(R.string.common_deleting)) { if (!ContainerManager.deletePrefix(app, p)) throw UserMessage(R.string.versions_not_deleted) }
                }) { Text(Lang.s(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { deletingPrefix = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }
}

private fun prefixTitle(p: File) = prefixTitle(p.name)
internal fun prefixTitle(use: String) = if (use == ContentManager.PANPLAY) Lang.s(R.string.prefix_panplay) else "Proton ${versionLabel(use)}"

/** One repository: its versions, or why they cannot be shown. */
@Composable
private fun SourceCard(src: ComponentSource, refresh: Int, showTest: Boolean, busy: Boolean, rev: Int) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    var list by remember { mutableStateOf<ComponentSources.Listing?>(null) }
    var seen by remember { mutableIntStateOf(refresh) }
    var all by remember { mutableStateOf(false) }
    LaunchedEffect(refresh) {
        val force = refresh != seen
        seen = refresh
        list = null
        list = ComponentSources.load(ctx, src, force)
    }
    PlainCard {
        Text(src.repo, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("${ComponentSources.shown(src.note)} ${Lang.s(R.string.versions_fits, ComponentSources.shown(src.fits))}", style = MaterialTheme.typography.bodyMedium, color = dim)
        TextButton(
            onClick = { runCatching { uri.openUri("https://github.com/${src.repo}") } },
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = Lang.s(R.string.versions_open_spoken, src.repo) }
        ) { Text(Lang.s(R.string.versions_open)) }
        val l = list
        if (l == null) { BusyCard(Lang.s(R.string.versions_loading)); return@PlainCard }
        l.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        if (l.releases == null) return@PlainCard
        if (l.note != null) Text(Lang.s(R.string.versions_old_list, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Lang.dates).format(Date(l.timeMs))),
            style = MaterialTheme.typography.bodySmall, color = dim)
        val loaded = remember(rev, busy) { HttpLoad.parts(ctx.cacheDir).map { it.url } }
        val offers = remember(l, showTest, loaded) { ComponentSources.parseReleases(l.releases, src).filter { showTest || !it.prerelease || it.url in loaded } }
        if (offers.isEmpty()) Text(Lang.s(R.string.versions_none_fit), style = MaterialTheme.typography.bodyMedium)
        for (o in if (all) offers else offers.filterIndexed { i, o -> i < 5 || o.url in loaded }) {
            val name = ComponentSources.shortName(o.tag, o.asset)
            val started = o.url in loaded
            val there = remember(rev, o) { ComponentInstall.target(ctx, o).isDirectory }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (o.prerelease) Lang.s(R.string.versions_test_build, name) else name, style = MaterialTheme.typography.bodyLarge)
                Text(Lang.s(if (o.sha256 != null) R.string.versions_facts else R.string.versions_facts_unverified, o.date, size(o.size.coerceAtLeast(1L shl 20), mib = true)),
                    style = MaterialTheme.typography.bodySmall, color = if (o.sha256 != null) dim else MaterialTheme.colorScheme.error)
                ComponentChoice.warning(o.type, name)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (there) Text(Lang.s(R.string.common_installed), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                else Button(
                    onClick = { ComponentInstall.start(ctx, o) }, enabled = !busy,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = Lang.s(if (started) R.string.component_continue else R.string.component_download, name) }
                ) { Text(Lang.s(if (started) R.string.common_continue else R.string.common_download)) }
            }
        }
        if (!all && offers.size > 5) TextButton(onClick = { all = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.q(R.plurals.versions_show_all, offers.size, offers.size)) }
    }
}
