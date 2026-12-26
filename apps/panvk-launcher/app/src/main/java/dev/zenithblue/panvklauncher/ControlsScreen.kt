// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** [touch]: the touch layout library, else the controller config library: read-only templates, user entries (new / edit / duplicate / delete / import / export). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlsScreen(touch: Boolean, onLog: (String) -> Unit) {
    val ctx = LocalContext.current
    var rev by remember { mutableStateOf(0) }
    val templates = remember(rev, Lang.tag) { ControllerLibrary.templates(ctx) }
    val mine = remember(rev) { ControllerLibrary.user(ctx) }
    var editing by remember { mutableStateOf<ControllerLibrary.Entry?>(null) }
    var deleting by remember { mutableStateOf<ControllerLibrary.Entry?>(null) }
    var exporting by remember { mutableStateOf<Pair<String, JSONObject>?>(null) }
    var touchRev by remember { mutableStateOf(0) }
    val layouts = remember(touchRev, Lang.tag) { TouchLayouts.user(ctx) + TouchLayouts.templates(ctx) }
    val defaultLayout = remember(touchRev) { TouchLayouts.assignment(ctx, null) }
    val defaultOptions = remember(touchRev, Lang.tag) { TouchLayouts.options(ctx, null) }
    var deletingLayout by remember { mutableStateOf<TouchLayouts.Entry?>(null) }
    val layoutEditor = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { touchRev++ }
    var error by remember { mutableStateOf<String?>(null) }

    fun clone(e: ControllerLibrary.Entry): ControllerLibrary.Entry {
        val c = e.config.with(name = ControllerLibrary.copyName(ctx, e.config.name), exe = emptyList())
        val ref = ControllerLibrary.save(ctx, null, c)
        rev++
        return ControllerLibrary.Entry(ref, c, false)
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val buf = ByteArray(256 * 1024 + 1); var n = 0
            ctx.contentResolver.openInputStream(uri)!!.use { s -> while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r } }
            if (n == buf.size) throw UserMessage(R.string.library_import_too_large)
            val text = buf.decodeToString(0, n)
            val j = JSONObject(text)
            if (j.has("controls")) {
                val l = TouchLayout.fromJson(j)
                if (l.controls.isEmpty()) throw UserMessage(R.string.library_import_no_controls)
                val named = l.copy(name = if (TouchLayouts.all(ctx).any { it.layout.name == l.name }) TouchLayouts.copyName(ctx, l.name) else l.name)
                TouchLayouts.save(ctx, null, named)
                onLog("Imported touch layout '${named.name}'")
                touchRev++
                return@rememberLauncherForActivityResult
            }
            if (!j.has("bindings") && !j.has("leftStick") && !j.has("rightStick")) throw UserMessage(R.string.library_import_no_bindings)
            val c = ControllerConfig.fromJson(j)
            val named = c.with(name = if (ControllerLibrary.all(ctx).any { it.config.name == c.name }) ControllerLibrary.copyName(ctx, c.name) else c.name, exe = emptyList())
            ControllerLibrary.save(ctx, null, named)
            onLog("Imported controller config '${named.name}'")
            rev++
        } catch (t: Throwable) {
            error = (t as? UserMessage)?.text ?: Lang.s(R.string.library_import_failed, t.message)
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val e = exporting; exporting = null
        if (uri == null || e == null) return@rememberLauncherForActivityResult
        try {
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(e.second.toString(2).toByteArray()) }
            onLog("Exported '${e.first}'")
        } catch (t: Throwable) { error = Lang.s(R.string.library_export_failed, t.message) }
    }
    fun export(name: String, json: JSONObject) {
        exporting = name to json
        exporter.launch("${name.replace(Regex("[^\\p{L}\\p{M}\\p{N}._-]"), "_")}.json")
    }

    PageList {
        error?.let { msg -> item { ErrorBanner(msg, { error = null }) } }

        if (touch) {
            item {
                Text(
                    Lang.s(R.string.library_touch_about, Words(R.string.common_automatic)),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item { DropdownField(Lang.s(R.string.library_touch_default), defaultOptions, defaultLayout, { TouchLayouts.assign(ctx, null, it); touchRev++ }, Modifier.fillMaxWidth()) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { layoutEditor.launch(TouchLayoutActivity.intent(ctx, TouchLayouts.autoRef(ctx, null))) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.library_touch_new))
                    }
                    OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.library_touch_import))
                    }
                }
            }
            items(layouts, key = { "touch " + it.ref }) { e ->
                val edit = { layoutEditor.launch(TouchLayoutActivity.intent(ctx, e.ref)) }
                LibraryCard(
                    e.layout.name, e.layout.controls.size.let { Lang.q(R.plurals.library_touch_controls, it, it) }, if (e.ref == defaultLayout) Lang.s(R.string.library_touch_is_default) else null, e.template,
                    openLabel = Lang.s(if (e.template) R.string.library_edit_copy else R.string.common_edit),
                    onOpen = edit,
                    onDuplicate = {
                        try { TouchLayouts.save(ctx, null, e.layout.copy(name = TouchLayouts.copyName(ctx, e.layout.name))) }
                        catch (t: java.io.IOException) { error = Lang.s(R.string.library_copy_failed, t.message) }
                        touchRev++
                    },
                    onExport = { export(e.layout.name, e.layout.toJson()) },
                    onDelete = if (e.template) null else { { deletingLayout = e } },
                    onDefault = if (e.ref == defaultLayout) null else { { TouchLayouts.assign(ctx, null, e.ref); touchRev++ } })
            }
        } else {
            item {
                Text(
                    Lang.s(R.string.library_config_about),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { templates.firstOrNull { it.ref == "preset:default.json" }?.let { editing = clone(it) } }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.library_config_new))
                    }
                    OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.library_config_import))
                    }
                }
            }

            item { SectionTitle(Lang.s(R.string.library_config_mine)) }
            if (mine.isEmpty()) {
                item {
                    Text(
                        Lang.s(R.string.library_config_none, Words(R.string.library_config_new)),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(mine, key = { it.ref }) { e ->
                LibraryCard(e.config.name, e.config.summary(), null, false,
                    openLabel = Lang.s(R.string.common_edit),
                    onOpen = { editing = e },
                    onDuplicate = { clone(e) },
                    onExport = { export(e.config.name, e.config.toJson()) },
                    onDelete = { deleting = e })
            }

            item { SectionTitle(Lang.s(R.string.library_config_templates)) }
            items(templates, key = { it.ref }) { e ->
                LibraryCard(e.config.name, e.config.summary(), if (e.config.exe.isEmpty()) null else Lang.s(R.string.library_config_auto_for, e.config.exe), true,
                    openLabel = Lang.s(R.string.library_view), readOnly = true,
                    onOpen = { editing = e },
                    onDuplicate = { editing = clone(e) },
                    onExport = { export(e.config.name, e.config.toJson()) },
                    onDelete = null)
            }
        }
    }

    editing?.let { e ->
        key(e.ref) {
            ControllerEditorScreen(
                initial = e.config,
                readOnly = e.template,
                subtitle = Lang.s(if (e.template) R.string.library_built_in else R.string.library_saved),
                onDismiss = { editing = null },
                onSave = { c -> ControllerLibrary.save(ctx, e.ref, c); editing = null; rev++ },
                onClone = { editing = clone(e) }
            )
        }
    }
    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(Lang.s(R.string.games_delete_title, e.config.name)) },
            text = { Text(Lang.s(R.string.library_config_delete_about)) },
            confirmButton = { TextButton(onClick = { ControllerLibrary.delete(ctx, e.ref); deleting = null; rev++ }) { Text(Lang.s(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }
    deletingLayout?.let { e ->
        AlertDialog(
            onDismissRequest = { deletingLayout = null },
            title = { Text(Lang.s(R.string.games_delete_title, e.layout.name)) },
            text = { Text(Lang.s(R.string.library_touch_delete_about)) },
            confirmButton = { TextButton(onClick = { TouchLayouts.delete(ctx, e.ref); deletingLayout = null; touchRev++ }) { Text(Lang.s(R.string.common_delete)) } },
            dismissButton = { TextButton(onClick = { deletingLayout = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }
}

@Composable
private fun LibraryCard(
    name: String,
    summary: String,
    note: String?,
    template: Boolean,
    openLabel: String,
    readOnly: Boolean = false,
    onOpen: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: (() -> Unit)?,
    onDefault: (() -> Unit)? = null
) {
    var menu by remember { mutableStateOf(false) }
    Card(onClick = onOpen, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (template) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Rounded.Lock, contentDescription = Lang.s(R.string.library_read_only), modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (template) {
                TextButton(onClick = onDuplicate, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.library_clone)) }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = Lang.s(R.string.games_menu_spoken, name)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(openLabel) }, leadingIcon = { Icon(if (readOnly) Icons.Rounded.Visibility else Icons.Rounded.Edit, null) }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text(Lang.s(if (template) R.string.library_clone else R.string.game_duplicate)) }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text(Lang.s(R.string.library_export)) }, leadingIcon = { Icon(Icons.Rounded.FileDownload, null) }, onClick = { menu = false; onExport() })
                    if (onDefault != null) DropdownMenuItem(text = { Text(Lang.s(R.string.library_use_for_all)) }, leadingIcon = { Icon(Icons.Rounded.Check, null) }, onClick = { menu = false; onDefault() })
                    if (onDelete != null) DropdownMenuItem(text = { Text(Lang.s(R.string.common_delete)) }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}
