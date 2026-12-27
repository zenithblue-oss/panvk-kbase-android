package dev.zenithblue.panvklauncher

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DriversScreen(
    drivers: List<Driver>,
    selectedDriver: Driver,
    probeResult: String?,
    isProbing: Boolean,
    importing: Boolean,
    onSelectDriver: (Driver) -> Unit,
    onImportClick: () -> Unit,
    onProbeClick: () -> Unit,
    onDeleteDriver: (Driver) -> Unit,
    running: Boolean,
    /** Id of the chosen global driver when it is not installed. */
    missingDriver: String?,
    updateCard: @Composable () -> Unit = {}
) {
    var confirmDelete by remember { mutableStateOf<Driver?>(null) }
    var showVersions by remember { mutableStateOf(false) }
    val context = LocalContext.current

    PageList {
        item {
            Text(
                Lang.s(R.string.drivers_about),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (missingDriver != null) item {
            ErrorBanner(Lang.s(R.string.drivers_missing, missingDriver))
        }
        item { updateCard() }
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalButton(onClick = onImportClick, enabled = !importing) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(Lang.s(R.string.drivers_import))
                }
                OutlinedButton(onClick = onProbeClick, enabled = !isProbing) {
                    Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(Lang.s(if (isProbing) R.string.drivers_probing else R.string.drivers_probe))
                }
                OutlinedButton(onClick = { showVersions = true }) { Text(Lang.s(R.string.component_other_versions)) }
            }
        }
        if (importing) item { BusyCard(Lang.s(R.string.drivers_importing)) }
        if (isProbing) item { BusyCard(Lang.s(R.string.drivers_probing_name, selectedDriver.name)) }

        if (probeResult != null) {
            item {
                var expanded by remember { mutableStateOf(true) }
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(Lang.s(R.string.drivers_result), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            IconButton(onClick = { expanded = !expanded }) {
                                Icon(
                                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = Lang.s(if (expanded) R.string.drivers_result_close else R.string.drivers_result_open)
                                )
                            }
                        }
                        if (expanded) {
                            SelectionContainer {
                                Text(
                                    probeResult,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        item { SectionTitle(Lang.s(R.string.drivers_installed)) }

        if (drivers.isEmpty()) {
            item {
                EmptyState(
                    icon = Icons.Rounded.Memory,
                    title = Lang.s(R.string.drivers_none),
                    body = Lang.s(R.string.drivers_none_about),
                    action = { Button(onClick = onImportClick) { Text(Lang.s(R.string.drivers_import_short)) } }
                )
            }
        }

        items(drivers, key = { it.id }) { driver ->
            DriverCard(
                driver = driver,
                selected = missingDriver == null && driver.id == selectedDriver.id,
                onSelect = { onSelectDriver(driver) },
                onDelete = { confirmDelete = driver }
            )
        }
    }

    confirmDelete?.let { d ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(Lang.s(R.string.drivers_delete_title)) },
            text = {
                val users = remember(d) { ComponentChoice.usedBy(context, ComponentChoice.DRIVER, d.id) }
                Text(Lang.value("${d.name} (${d.shownVersion})") + ": " + deleteText(users) + if (d.id == selectedDriver.id) " " + Lang.s(R.string.drivers_delete_default) else "")
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; onDeleteDriver(d) }) { Text(Lang.s(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }
    if (showVersions) ComponentVersionsPage(ComponentChoice.DRIVER, running) { showVersions = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DriverCard(driver: Driver, selected: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    var details by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
        colors = CardDefaults.cardColors(containerColor = if (selected) cs.surfaceContainerHigh else cs.surfaceContainerLow),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) cs.primary else cs.outlineVariant)
    ) {
        Column(Modifier.padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(top = 12.dp, start = 8.dp, end = 8.dp))
                Column(Modifier.weight(1f).padding(top = 10.dp)) {
                    Text(driver.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        Lang.value(driver.shownVersion),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant
                    )
                    if (driver.buildId.isNotEmpty()) {
                        Text(Lang.s(R.string.drivers_build, driver.buildId), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = cs.onSurfaceVariant)
                    }
                    if (driver.bundled && driver.sha256.isNotEmpty()) {
                        Text(Lang.line(listOf("SHA-256 ${driver.sha256.take(12)}…")), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = cs.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (selected) StatusPill(Lang.s(R.string.drivers_default), Tone.Accent)
                        StatusPill(
                            when {
                                driver.bundled -> Lang.s(R.string.drivers_bundled)
                                driver.source == null -> Lang.s(R.string.drivers_imported)
                                driver.source.repo == DriverUpdate.REPO -> Lang.s(R.string.drivers_ours)
                                else -> Lang.s(R.string.drivers_third_party, driver.source.repo)
                            },
                            if (driver.bundled) Tone.Ok else Tone.Neutral
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { details = !details }) {
                    Text(Lang.s(if (details) R.string.drivers_details_hide else R.string.drivers_details))
                    Icon(
                        if (details) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                if (!driver.bundled) {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = Lang.s(R.string.drivers_delete_spoken, driver.name))
                    }
                }
            }
            if (details) {
                Column(
                    modifier = Modifier.padding(start = 12.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (driver.driverVersion.isNotEmpty()) LabeledValue("Mesa", withoutBuildDate(driver.driverVersion))
                    if (driver.description.isNotEmpty()) LabeledValue(Lang.s(R.string.drivers_description), driver.description, maxLines = 4)
                    LabeledValue(Lang.s(R.string.drivers_author), driver.author.ifEmpty { Lang.s(R.string.drivers_author_unknown) })
                    driver.source?.let {
                        LabeledValue(Lang.s(R.string.drivers_source), "github.com/${it.repo}, ${it.tag}".let { s -> if (it.verified) s else Lang.s(R.string.drivers_source_unverified, s) }, maxLines = 3)
                    }
                    if (driver.sha256.isNotEmpty()) LabeledValue("SHA-256", driver.sha256, mono = true, maxLines = 3)
                    LabeledValue(Lang.s(R.string.drivers_library), driver.libPath, mono = true, maxLines = 3)
                }
            }
        }
    }
}
