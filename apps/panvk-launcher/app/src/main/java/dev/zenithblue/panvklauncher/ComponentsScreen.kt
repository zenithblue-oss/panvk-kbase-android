package dev.zenithblue.panvklauncher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** "11.0-2-arm64ec" -> "v11.0-2-arm64ec", "bionic" -> "bionic". */
fun versionLabel(v: String): String = if (v.firstOrNull()?.isDigit() == true) "v$v" else v

/** The page of [page]: one component, the audio driver, or what is not in the catalog. */
@Composable
fun ComponentsScreen(
    page: String,
    catalog: List<CatalogEntry>,
    installedList: List<InstalledContent>,
    busy: Boolean,
    busyEntryType: String?,
    progressText: String?,
    errorText: String?,
    running: Boolean,
    onDismissError: () -> Unit,
    onInstallLocalClick: () -> Unit,
    onDownload: (ComponentState) -> Unit,
    onDelete: (InstalledContent) -> Unit
) {
    var confirmDelete by remember { mutableStateOf<InstalledContent?>(null) }
    var versionsOf by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val bundledTypes = remember(catalog) {
        catalog.filter { ContentManager.bundledAsset(context, it) != null }.map { it.type }.toSet()
    }
    val states = remember(catalog, installedList) { catalog.map { ContentManager.stateFor(it, installedList) } }
    val catalogTypes = remember(catalog) { catalog.map { it.type }.toSet() }
    val others = remember(installedList, catalogTypes) { installedList.filter { it.type !in catalogTypes } }

    val news = hasComponentsState(progressText, errorText)
    PageList {
        if (news) item { ComponentsState(busy, progressText, errorText, onDismissError) }

        items(states.filter { page == COMPONENT + it.entry.type }, key = { it.entry.type }) { st ->
            ComponentCard(
                st = st,
                bundled = st.entry.type in bundledTypes,
                busy = busy || running,
                installedAll = installedList,
                onVersions = { versionsOf = st.entry.type },
                working = busyEntryType == st.entry.type,
                onDownload = { onDownload(st) },
                onDelete = { confirmDelete = it }
            )
        }

        if (page == "audio") item {
            var audio by remember { mutableStateOf(GameAudio.defaultDriver(context)) }
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownField(
                        label = Lang.s(R.string.audio_default),
                        options = GameAudio.drivers.map { (k, v) -> k to if (k == GameAudio.DEFAULT) Lang.s(R.string.audio_recommended, v) else v },
                        selected = audio,
                        onSelect = { audio = it; GameAudio.setDefaultDriver(context, it) }
                    )
                    Text(
                        Lang.s(R.string.audio_default_about),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (page != "own") return@PageList
        if (others.isNotEmpty()) {
            item { SectionTitle(Lang.s(R.string.component_others)) }
            items(others, key = { it.dir.absolutePath }) { c ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Column(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp)) {
                        InstalledRow(c, busy || running) { confirmDelete = c }
                    }
                }
            }
        }

        item {
            FilledTonalButton(onClick = onInstallLocalClick, enabled = !busy && !running, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(Lang.s(R.string.component_install_file))
            }
        }
    }

    confirmDelete?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(Lang.s(R.string.component_remove_title, c.type, versionLabel(c.versionName))) },
            text = {
                val users = remember(c) { ComponentChoice.usedBy(context, c.type, c.versionName) }
                Text(deleteText(users) + if (c.versionName == ContentManager.catalogVersion(c.type)) " " + Lang.s(R.string.component_remove_needed) else "")
            },
            confirmButton = { TextButton(onClick = { confirmDelete = null; onDelete(c) }) { Text(Lang.s(R.string.common_remove)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }
    versionsOf?.let { type -> ComponentVersionsPage(type, running) { versionsOf = null } }
}

/** Whether [ComponentsState] has something to show. */
@Composable
fun hasComponentsState(progressText: String?, errorText: String?): Boolean {
    val ctx = LocalContext.current
    return progressText != null || errorText != null || remember(ComponentInstall.task.revision, ComponentInstall.task.progress != null) { HttpLoad.parts(ctx.cacheDir).isNotEmpty() }
}

/** What is being installed, what went wrong, and downloads that stopped half way. */
@Composable
fun ComponentsState(busy: Boolean, progressText: String?, errorText: String?, onDismissError: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (errorText != null) ErrorBanner(errorText, onDismissError)
    if (progressText != null) BusyCard(progressText)
    LoadedParts(busy || ComponentInstall.task.progress != null)
}

@Composable
private fun ComponentCard(
    st: ComponentState,
    bundled: Boolean,
    busy: Boolean,
    installedAll: List<InstalledContent>,
    onVersions: () -> Unit,
    working: Boolean,
    onDownload: () -> Unit,
    onDelete: (InstalledContent) -> Unit
) {
    val e = st.entry
    val ctx = LocalContext.current
    val install = if (bundled) R.string.component_install else if (remember(working) { HttpLoad.parts(ctx.cacheDir).any { it.url == st.entry.url } }) R.string.component_continue else R.string.component_download
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // The label goes to a line of its own when it does not fit beside the title.
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.padding(end = 8.dp)) {
                    Text(e.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (e.note.isNotEmpty()) {
                        Text(e.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                when (st.status) {
                    ComponentStatus.Installed -> StatusPill(
                        Lang.s(if (bundled && st.installedVersion == e.versionName) R.string.component_installed_bundled else R.string.component_installed, versionLabel(st.installedVersion ?: "")), Tone.Ok
                    )
                    ComponentStatus.UpdateAvailable -> StatusPill(Lang.s(R.string.component_installed, versionLabel(st.installedVersion ?: "")), Tone.Warn)
                    ComponentStatus.Incomplete -> StatusPill(Lang.s(R.string.component_incomplete), Tone.Error)
                    ComponentStatus.NotInstalled -> StatusPill(Lang.s(R.string.common_not_installed))
                }
            }

            if (e.type in ComponentChoice.TYPES) {
                GlobalVersionField(e.type, installedAll, enabled = !busy)
                TextButton(
                    onClick = onVersions,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = Lang.s(R.string.component_other_versions_spoken, e.title) }
                ) { Text(Lang.s(R.string.component_other_versions)) }
            }

            // What is on disk (one line per installed version); description comes from its profile.json.
            st.installed.forEach { c ->
                val complete = ContentManager.isComplete(c)
                Text(
                    (if (st.installed.size > 1 || !complete) "${if (complete) Lang.value(versionLabel(c.versionName)) else Lang.s(R.string.component_version_incomplete, versionLabel(c.versionName))}: " else "") +
                        Lang.value(c.description.ifEmpty { "${c.type} ${c.versionName}" }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3, overflow = TextOverflow.Ellipsis
                )
            }
            if (st.status == ComponentStatus.NotInstalled) {
                Text(e.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (st.status == ComponentStatus.Incomplete) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(Lang.s(R.string.component_damaged), style = MaterialTheme.typography.bodyMedium)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val primaryAction: Pair<ImageVector, String>? = when (st.status) {
                    ComponentStatus.NotInstalled -> Icons.Rounded.CloudDownload to Lang.s(install, versionLabel(e.versionName))
                    ComponentStatus.Incomplete -> Icons.Rounded.CloudDownload to Lang.s(R.string.component_reinstall, versionLabel(e.versionName))
                    ComponentStatus.UpdateAvailable -> Icons.Rounded.SystemUpdateAlt to Lang.s(R.string.component_update, versionLabel(e.versionName))
                    ComponentStatus.Installed -> null // up to date: nothing to download
                }
                if (primaryAction != null) {
                    Button(onClick = onDownload, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(primaryAction.first, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (working) Lang.s(R.string.component_working) else primaryAction.second)
                    }
                }
                Spacer(Modifier.weight(1f))
                st.installed.forEach { c ->
                    TextButton(
                        onClick = { onDelete(c) }, enabled = !busy,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = Lang.s(R.string.component_remove_spoken, e.title, versionLabel(c.versionName)) },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (st.installed.size > 1) Lang.s(R.string.component_remove, versionLabel(c.versionName)) else Lang.s(R.string.common_remove))
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledRow(c: InstalledContent, busy: Boolean, onDelete: () -> Unit) {
    val complete = remember(c.dir.path) { ContentManager.isComplete(c) }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                "${c.type} ${versionLabel(c.versionName)}".let { if (complete) Lang.value(it) else Lang.s(R.string.component_version_incomplete, it) },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            if (c.description.isNotEmpty()) {
                Text(
                    Lang.value(c.description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
            }
        }
        IconButton(onClick = onDelete, enabled = !busy) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = Lang.s(R.string.component_remove_spoken, c.type, versionLabel(c.versionName)))
        }
    }
}
