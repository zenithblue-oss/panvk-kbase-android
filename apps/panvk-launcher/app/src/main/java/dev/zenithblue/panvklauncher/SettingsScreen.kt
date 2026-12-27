package dev.zenithblue.panvklauncher

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File

private fun openContainerInFileManager(ctx: android.content.Context) {
    val uri = android.provider.DocumentsContract.buildRootUri("dev.zenithblue.panvklauncher.documents", "container")
    val base = android.content.Intent(android.content.Intent.ACTION_VIEW)
        .setDataAndType(uri, android.provider.DocumentsContract.Root.MIME_TYPE_ITEM)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    val ok = listOf("com.google.android.documentsui", "com.android.documentsui", null).any { pkg ->
        runCatching { ctx.startActivity(android.content.Intent(base).also { if (pkg != null) it.setPackage(pkg) }) }.isSuccess
    }
    if (!ok) android.widget.Toast.makeText(ctx, Lang.s(R.string.container_open_by_hand), android.widget.Toast.LENGTH_LONG).show()
}

/** A page with one group of settings. The settings in it are listed in [SETTINGS]. */
@Composable
private fun Group(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) = PageList { item { SettingsCard(content) } }

@Composable
fun ContainerFiles(enabled: Boolean) = Group {
    Text(Lang.s(R.string.container_browse), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Button(onClick = { openContainerInFileManager(ctx) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.container_open))
    }
    Text(Lang.s(R.string.container_copy_back),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OldContainerList(enabled = enabled)
}

@Composable
fun WineEnvironment(
    isSetup: Boolean,
    isSettingUp: Boolean,
    isRunning: Boolean,
    runningName: String?,
    installedComponents: List<InstalledContent>,
    selectedDriver: Driver,
    onStop: () -> Unit
) {
    val verCtx = androidx.compose.ui.platform.LocalContext.current
    fun ver(type: String) = ContentManager.current(verCtx, type, emptyMap(), installedComponents)?.versionName
        ?.let { versionLabel(it) } ?: Lang.s(R.string.component_none)
    val stop = askToStop(runningName, onStop)
    Group {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        isSettingUp -> Lang.s(R.string.wine_setting_up)
                        isSetup -> Lang.s(R.string.wine_ready)
                        else -> Lang.s(R.string.wine_not_set_up)
                    },
                    style = MaterialTheme.typography.titleMedium
                )
                if (!isSetup && !isSettingUp) {
                    Text(
                        ContainerProblem.text ?: Lang.s(R.string.wine_install_first),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            when {
                isRunning -> StatusPill(Lang.s(R.string.common_running), Tone.Accent)
                isSetup -> StatusPill(Lang.s(R.string.wine_pill_ready), Tone.Ok)
                isSettingUp -> StatusPill(Lang.s(R.string.wine_pill_setting_up), Tone.Warn)
                else -> StatusPill(Lang.s(R.string.wine_pill_not_set_up), Tone.Error)
            }
        }
        if (isSettingUp) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
        Column {
            InfoRow(Lang.s(R.string.component_rootfs), ver("imagefs"))
            InfoRow("Wine", ver("Proton"))
            InfoRow("FEX", ver("FEXCore"))
            InfoRow("DXVK", ver("DXVK"))
            InfoRow("vkd3d-proton", ver("VKD3D"))
            InfoRow("Box64", ver("Box64"))
            InfoRow(Lang.s(R.string.component_driver), selectedDriver.label)
        }
        if (isRunning) {
            Button(
                onClick = stop,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(Icons.Rounded.Stop, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(Lang.s(R.string.wine_stop))
            }
        }
    }
}

@Composable
fun DisplaySettings(
    displayStatus: String,
    builtinDisplay: Boolean,
    onToggleBuiltin: (Boolean) -> Unit,
    displayRes: String,
    onSetRes: (String) -> Unit,
    displayShm: Boolean,
    onToggleShm: (Boolean) -> Unit,
    isRunning: Boolean,
    onOpenDisplay: () -> Unit,
    onOpenScreen: () -> Unit
) = Group {
    Text(displayStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SwitchRow(Lang.s(R.string.display_builtin), Lang.s(R.string.display_builtin_about), builtinDisplay, onToggleBuiltin, enabled = !isRunning)
    if (builtinDisplay) {
        SwitchRow(Lang.s(R.string.display_shm), Lang.s(R.string.display_shm_about), displayShm, onToggleShm, enabled = !isRunning)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        var present by remember { mutableStateOf(DisplayServer.present(ctx)) }
        DropdownField(
            label = Lang.s(R.string.display_path),
            options = DisplayServer.presentOptions,
            selected = present,
            onSelect = { present = it; DisplayServer.setPresent(ctx, it) },
            enabled = !isRunning
        )
        Text(Lang.s(R.string.display_path_about),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ResolutionField(Lang.s(R.string.display_resolution), displayRes, onSetRes, enabled = !isRunning)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = onOpenDisplay, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Rounded.Monitor, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.display_open_termux))
        }
        OutlinedButton(onClick = onOpenScreen, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.display_framebuffer)) }
    }
}

/** Look and feel of the touch controls. The in-game menu has the same settings in its own rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverlaySettings() = Group {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var opacity by remember { mutableStateOf(OverlayPrefs.opacity(ctx)) }
    var size by remember { mutableStateOf(OverlayPrefs.size(ctx)) }
    var haptics by remember { mutableStateOf(OverlayPrefs.haptics(ctx)) }
    var rumble by remember { mutableStateOf(OverlayPrefs.gameRumble(ctx)) }
    Column {
        Row { Text(Lang.s(R.string.controls_opacity), Modifier.weight(1f)); Text(Lang.s(R.string.unit_percent, (opacity * 100).toInt()), style = MaterialTheme.typography.labelLarge) }
        androidx.compose.material3.Slider(
            opacity, { opacity = it; OverlayPrefs.setOpacity(ctx, it) }, valueRange = 0.2f..1f,
            modifier = Modifier.semantics { contentDescription = Lang.s(R.string.controls_opacity_spoken, (opacity * 100).toInt()) }
        )
    }
    Column {
        Row { Text(Lang.s(R.string.controls_size), Modifier.weight(1f)); Text(Lang.s(R.string.unit_percent, (size * 100).toInt()), style = MaterialTheme.typography.labelLarge) }
        androidx.compose.material3.Slider(
            size, { size = it; OverlayPrefs.setSize(ctx, it) }, valueRange = OverlayPrefs.SIZE_MIN..OverlayPrefs.SIZE_MAX,
            modifier = Modifier.semantics { contentDescription = Lang.s(R.string.controls_size_spoken, (size * 100).toInt()) }
        )
        Text(
            Lang.s(R.string.controls_size_about),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Text(Lang.s(R.string.controls_haptics), style = MaterialTheme.typography.bodyLarge)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        val opts = OverlayPrefs.hapticLevels
        opts.forEachIndexed { i, (v, label) ->
            SegmentedButton(
                selected = haptics == v,
                onClick = { haptics = v; OverlayPrefs.setHaptics(ctx, v) },
                shape = SegmentedButtonDefaults.itemShape(i, opts.size),
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(label) }
        }
    }
    SwitchRow(Lang.s(R.string.controls_rumble), Lang.s(R.string.controls_rumble_about), rumble,
        { rumble = it; OverlayPrefs.setGameRumble(ctx, it) })
}

@Composable
fun Direct3dSettings(isDxvkEnabled: Boolean, onToggleDxvk: (Boolean) -> Unit, isVkd3dEnabled: Boolean, onToggleVkd3d: (Boolean) -> Unit) = Group {
    SwitchRow("DXVK", Lang.s(R.string.direct3d_dxvk_about), isDxvkEnabled, onToggleDxvk)
    SwitchRow("vkd3d-proton", Lang.s(R.string.direct3d_vkd3d_about), isVkd3dEnabled, onToggleVkd3d)
    Text(
        Lang.s(R.string.direct3d_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
fun DxvkHudSettings() = Group {
    val hctx = androidx.compose.ui.platform.LocalContext.current
    var hudOn by remember { mutableStateOf(DxvkHud.enabled(hctx)) }
    var hudParams by remember { mutableStateOf(DxvkHud.params(hctx)) }
    SwitchRow(Lang.s(R.string.settings_hud_title), Lang.s(R.string.hud_about), hudOn, { hudOn = it; DxvkHud.set(hctx, it, hudParams) })
    OutlinedTextField(
        value = hudParams,
        onValueChange = { hudParams = it; DxvkHud.set(hctx, hudOn, it) },
        enabled = hudOn,
        label = { Text(Lang.s(R.string.hud_items)) },
        placeholder = { Text(DxvkHud.DEFAULT) },
        supportingText = { Text(Lang.s(R.string.hud_items_about)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun WineTools(
    actionEnabled: Boolean,
    onLaunchExplorer: () -> Unit,
    onRunCmdVer: () -> Unit,
    onPickExe: () -> Unit,
    onImportReg: () -> Unit,
    onRunManualExe: (String) -> Unit
) {
    var manualPath by remember { mutableStateOf("") }
    Group {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onLaunchExplorer, enabled = actionEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.tools_explorer))
            }
            FilledTonalButton(onClick = onRunCmdVer, enabled = actionEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp)); Text("wine cmd /c ver")
            }
            FilledTonalButton(onClick = onPickExe, enabled = actionEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(Lang.s(R.string.tools_pick))
            }
            FilledTonalButton(onClick = onImportReg, enabled = actionEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(Lang.s(R.string.tools_reg))
            }
        }
        Text(Lang.s(R.string.tools_reg_about),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = manualPath,
            onValueChange = { manualPath = it },
            label = { Text(Lang.s(R.string.tools_path)) },
            placeholder = { Text("/storage/emulated/0/Download/app.exe") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { onRunManualExe(manualPath.trim()) },
            enabled = actionEnabled && manualPath.isNotBlank(),
            modifier = Modifier.heightIn(min = 48.dp)
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(8.dp)); Text(Lang.s(R.string.tools_run))
        }
    }
}

@Composable
fun RecentExes(recentExes: List<String>, actionEnabled: Boolean, onRunRecentExe: (String) -> Unit) = PageList {
    if (recentExes.isEmpty()) {
        item {
            EmptyState(Icons.Rounded.History, Lang.s(R.string.recent_none), Lang.s(R.string.recent_none_about))
        }
    } else {
        items(recentExes) { exePath ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = actionEnabled, onClickLabel = Lang.s(R.string.recent_run_spoken, File(exePath).name)) { onRunRecentExe(exePath) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(File(exePath).name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            Lang.value(exePath), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
fun RecordingSettings() = Group {
    val rctx = androidx.compose.ui.platform.LocalContext.current
    var rec by remember { mutableStateOf(PerfRecorder.enabled(rctx)) }
    var gaming by remember { mutableStateOf(PerfRecorder.gamingMode(rctx)) }
    SwitchRow(Lang.s(R.string.recording_gaming), Lang.s(R.string.recording_gaming_about), gaming, { gaming = it; PerfRecorder.setGamingMode(rctx, it) })
    SwitchRow(Lang.s(R.string.recording_perf), Lang.s(R.string.recording_perf_about), rec, { rec = it; PerfRecorder.setEnabled(rctx, it) }, enabled = !gaming)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceSettings(themeMode: String, onThemeMode: (String) -> Unit, dynamicColor: Boolean, onDynamicColor: (Boolean) -> Unit) = SettingsCard {
    Text(Lang.s(R.string.appearance_theme), style = MaterialTheme.typography.bodyLarge)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        val opts = listOf("system" to Lang.s(R.string.appearance_system), "light" to Lang.s(R.string.appearance_light), "dark" to Lang.s(R.string.appearance_dark))
        opts.forEachIndexed { i, (v, label) ->
            SegmentedButton(
                selected = themeMode == v,
                onClick = { onThemeMode(v) },
                shape = SegmentedButtonDefaults.itemShape(i, opts.size),
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(label) }
        }
    }
    if (Build.VERSION.SDK_INT >= 31) {
        SwitchRow(Lang.s(R.string.appearance_dynamic), Lang.s(R.string.appearance_dynamic_about), dynamicColor, onDynamicColor)
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var less by remember { mutableStateOf(UiPrefs.lessMemory(ctx)) }
    SwitchRow(Lang.s(R.string.memory_less), Lang.s(R.string.memory_less_about), less, { less = it; UiPrefs.setLessMemory(ctx, it) })
    var updates by remember { mutableStateOf(AppUpdate.enabled(ctx)) }
    SwitchRow(Lang.s(R.string.app_update_tell), Lang.s(R.string.app_update_tell_about), updates, { updates = it; AppUpdate.setEnabled(ctx, it) })
}

/** Each language in its own script, for a person who cannot read the present one. */
@Composable
fun LanguageSettings(onReport: () -> Unit) = Group {
    val phone = Lang.ALL.first { it.tag == Lang.ofPhone }
    Column(Modifier.selectableGroup()) {
        LanguageRow(AnnotatedString(Lang.s(R.string.settings_language_phone, phone.name)), "", Lang.choice.isEmpty()) { Lang.set("") }
        for (l in Lang.ALL) // with its locale: for the shape of the characters in Chinese and Japanese, and the voice of TalkBack
            LanguageRow(AnnotatedString(l.name, SpanStyle(localeList = LocaleList(l.tag))), l.nameIn(Lang.dates).takeIf { !it.equals(l.name, true) }.orEmpty(), Lang.choice == l.tag) { Lang.set(l.tag) }
    }
    Text(Lang.s(R.string.settings_language_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedButton(onClick = onReport, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.settings_github_title)) }
}

@Composable
internal fun LanguageRow(name: AnnotatedString, second: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected, role = Role.RadioButton, onClick = onClick).then(modifier).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = 16.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (second.isNotEmpty()) Text(second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SettingsCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
