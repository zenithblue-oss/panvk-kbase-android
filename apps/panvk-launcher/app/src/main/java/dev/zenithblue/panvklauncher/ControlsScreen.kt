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
import androidx.compose.material.icons.rounded.SportsEsports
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
    val templates = remember(rev) { ControllerLibrary.templates(ctx) }
    val mine = remember(rev) { ControllerLibrary.user(ctx) }
    var editing by remember { mutableStateOf<ControllerLibrary.Entry?>(null) }
    var deleting by remember { mutableStateOf<ControllerLibrary.Entry?>(null) }
    var exporting by remember { mutableStateOf<Pair<String, JSONObject>?>(null) }
    var touchRev by remember { mutableStateOf(0) }
    val layouts = remember(touchRev) { TouchLayouts.user(ctx) + TouchLayouts.templates(ctx) }
    val defaultLayout = remember(touchRev) { TouchLayouts.assignment(ctx, null) }
    val defaultOptions = remember(touchRev) { TouchLayouts.options(ctx, null) }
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
            require(n < buf.size) { "file too large" }
            val text = buf.decodeToString(0, n)
            val j = JSONObject(text)
            if (j.has("controls")) {
                val l = TouchLayout.fromJson(j)
                require(l.controls.isNotEmpty()) { "no usable controls" }
                val named = l.copy(name = if (TouchLayouts.all(ctx).any { it.layout.name == l.name }) TouchLayouts.copyName(ctx, l.name) else l.name)
                TouchLayouts.save(ctx, null, named)
                onLog("Imported touch layout '${named.name}'")
                touchRev++
                return@rememberLauncherForActivityResult
            }
            require(j.has("bindings") || j.has("leftStick") || j.has("rightStick")) { "no bindings / sticks" }
            val c = ControllerConfig.fromJson(j)
            val named = c.with(name = if (ControllerLibrary.all(ctx).any { it.config.name == c.name }) ControllerLibrary.copyName(ctx, c.name) else c.name, exe = emptyList())
            ControllerLibrary.save(ctx, null, named)
            onLog("Imported controller config '${named.name}'")
            rev++
        } catch (t: Throwable) {
            error = "Import failed: not a touch layout or controller config (${t.message})"
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val e = exporting; exporting = null
        if (uri == null || e == null) return@rememberLauncherForActivityResult
        try {
            ctx.contentResolver.openOutputStream(uri)!!.use { it.write(e.second.toString(2).toByteArray()) }
            onLog("Exported '${e.first}'")
        } catch (t: Throwable) { error = "Export failed: ${t.message}" }
    }
    fun export(name: String, json: JSONObject) {
        exporting = name to json
        exporter.launch("${name.replace(Regex("[^A-Za-z0-9._-]"), "_")}.json")
    }

    PageList {
        error?.let { msg -> item { ErrorBanner(msg, { error = null }) } }

        if (touch) {
            item {
                Text(
                    "Where the on-screen controls are, how they look and what they send. Pick one per game in its Edit sheet or in the in-game menu; other games use the one for all games. " +
                        "Automatic is keyboard + mouse, or the pad for a game you chose a controller config for.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item { DropdownField("Layout for all games", defaultOptions, defaultLayout, { TouchLayouts.assign(ctx, null, it); touchRev++ }, Modifier.fillMaxWidth()) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { layoutEditor.launch(TouchLayoutActivity.intent(ctx, TouchLayouts.autoRef(ctx, null))) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("New layout")
                    }
                    OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Import layout")
                    }
                }
            }
            items(layouts, key = { "touch " + it.ref }) { e ->
                val edit = { layoutEditor.launch(TouchLayoutActivity.intent(ctx, e.ref)) }
                LibraryCard(
                    e.layout.name, "${e.layout.controls.size} controls", if (e.ref == defaultLayout) "Default for all games" else null, e.template,
                    openLabel = if (e.template) "Edit a copy" else "Edit",
                    onOpen = edit,
                    onDuplicate = {
                        try { TouchLayouts.save(ctx, null, e.layout.copy(name = TouchLayouts.copyName(ctx, e.layout.name))) }
                        catch (t: java.io.IOException) { error = "Copy failed: ${t.message}" }
                        touchRev++
                    },
                    onExport = { export(e.layout.name, e.layout.toJson()) },
                    onDelete = if (e.template) null else { { deletingLayout = e } },
                    onDefault = if (e.ref == defaultLayout) null else { { TouchLayouts.assign(ctx, null, e.ref); touchRev++ } })
            }
        } else {
            item {
                Text(
                    "Controller configs map the on-screen pad and physical controllers: every button, trigger and stick to the Xbox pad, " +
                        "any key, mouse button, wheel or mouse movement. Assign one to a game in its Edit sheet; games without one use their exe template or Gamepad.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { templates.firstOrNull { it.ref == "preset:default.json" }?.let { editing = clone(it) } }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("New config")
                    }
                    OutlinedButton(onClick = { importer.launch(arrayOf("application/json", "*/*")) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Import JSON")
                    }
                }
            }

            item { SectionTitle("My configs") }
            if (mine.isEmpty()) {
                item {
                    Text(
                        "None yet. Clone a template below or tap New config.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(mine, key = { it.ref }) { e ->
                LibraryCard(e.config.name, e.config.summary(), null, false,
                    openLabel = "Edit",
                    onOpen = { editing = e },
                    onDuplicate = { clone(e) },
                    onExport = { export(e.config.name, e.config.toJson()) },
                    onDelete = { deleting = e })
            }

            item { SectionTitle("Templates (read-only)") }
            items(templates, key = { it.ref }) { e ->
                LibraryCard(e.config.name, e.config.summary(), if (e.config.exe.isEmpty()) null else "Auto for ${e.config.exe.joinToString(", ")}", true,
                    openLabel = "View",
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
                subtitle = if (e.template) "Built-in template" else "Saved on this device",
                onDismiss = { editing = null },
                onSave = { c -> ControllerLibrary.save(ctx, e.ref, c); editing = null; rev++ },
                onClone = { editing = clone(e) }
            )
        }
    }
    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${e.config.name}?") },
            text = { Text("Games using it fall back to their exe template or the default config.") },
            confirmButton = { TextButton(onClick = { ControllerLibrary.delete(ctx, e.ref); deleting = null; rev++ }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
    deletingLayout?.let { e ->
        AlertDialog(
            onDismissRequest = { deletingLayout = null },
            title = { Text("Delete ${e.layout.name}?") },
            text = { Text("Games using it go back to the default touch layout.") },
            confirmButton = { TextButton(onClick = { TouchLayouts.delete(ctx, e.ref); deletingLayout = null; touchRev++ }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deletingLayout = null }) { Text("Cancel") } }
        )
    }
}

/** The physical controller. */
@Composable
fun PadCard() {
    var padName by remember { mutableStateOf(GamepadBridge.physicalName()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); padName = GamepadBridge.physicalName() } }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SportsEsports, contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(padName ?: "No controller connected", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (padName != null) "Physical controller connected" else "Connect one by USB or Bluetooth", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun LibraryCard(
    name: String,
    summary: String,
    note: String?,
    template: Boolean,
    openLabel: String,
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
                    Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (template) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Rounded.Lock, contentDescription = "Read-only template", modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                if (note != null) {
                    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (template) {
                TextButton(onClick = onDuplicate, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clone") }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, contentDescription = "Options for $name") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(openLabel) }, leadingIcon = { Icon(if (openLabel == "View") Icons.Rounded.Visibility else Icons.Rounded.Edit, null) }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text(if (template) "Clone" else "Duplicate") }, leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) }, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text("Export JSON") }, leadingIcon = { Icon(Icons.Rounded.FileDownload, null) }, onClick = { menu = false; onExport() })
                    if (onDefault != null) DropdownMenuItem(text = { Text("Use for all games") }, leadingIcon = { Icon(Icons.Rounded.Check, null) }, onClick = { menu = false; onDefault() })
                    if (onDelete != null) DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}
