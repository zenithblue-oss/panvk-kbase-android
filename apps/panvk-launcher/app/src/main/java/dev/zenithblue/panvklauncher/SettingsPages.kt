// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale

enum class SettingsTab(@param:StringRes val text: Int) {
    DRIVERS(R.string.settings_tab_drivers), COMPONENTS(R.string.settings_tab_components), CONTROLLER(R.string.settings_tab_controller),
    GRAPHICS(R.string.settings_tab_graphics), WINE(R.string.settings_tab_wine), LOGS(R.string.settings_tab_logs),
    GENERAL(R.string.settings_tab_general), ABOUT(R.string.settings_tab_about), LICENSE(R.string.settings_tab_license);

    val title get() = Lang.s(text)
}

/**
 * A card of a tab and the page behind it. [direct]: the tab shows it itself. [link]: an address in place of the description.
 * [words]: what else the search finds it by, English in every language.
 */
class SettingsEntry(
    val tab: SettingsTab, val id: String, @param:StringRes private val name: Int, val icon: ImageVector, @param:StringRes private val text: Int?,
    val words: String = "", val direct: Boolean = false, private val link: String = ""
) {
    val title get() = Lang.s(name)
    val about get() = text?.let { Lang.s(it) } ?: link
    /** In the language of the app and in English, so that "driver" is found in every language. */
    val searched get() = "${Lang.both(name)} ${Lang.both(tab.text)} ${text?.let { Lang.both(it) } ?: link} $words"
}

const val COMPONENT = "component/"
private const val LICENSE = "license/"

val SETTINGS: List<SettingsEntry> = listOf(
    SettingsEntry(SettingsTab.DRIVERS, "drivers", R.string.settings_tab_drivers, Icons.Rounded.Memory, R.string.settings_drivers_about,
        words = "gpu graphics card mali mesa panvk adpkg zip version download delete", direct = true)
) + ContentManager.CATALOG.map {
    SettingsEntry(SettingsTab.COMPONENTS, COMPONENT + it.type, it.titleId, when (it.type) {
        "imagefs" -> Icons.Rounded.Storage
        "Proton" -> Icons.Rounded.WineBar
        "FEXCore", "Box64" -> Icons.Rounded.Memory
        "PulseAudio", "ALSA" -> Icons.Rounded.MusicNote
        MangoHudSettings.TYPE -> Icons.Rounded.Speed
        else -> Icons.Rounded.Layers
    }, it.noteId, words = "${it.type} version update download install remove " + when (it.type) {
        "DXVK", "VKD3D" -> "directx dx"
        "FEXCore", "Box64" -> "cpu wow64 x86"
        "PulseAudio", "ALSA" -> "sound audio"
        else -> ""
    })
} + listOf(
    SettingsEntry(SettingsTab.COMPONENTS, "audio", R.string.settings_audio_title, Icons.AutoMirrored.Rounded.VolumeUp, R.string.settings_audio_about,
        words = "sound music pulseaudio alsa volume"),
    SettingsEntry(SettingsTab.COMPONENTS, "own", R.string.settings_own_title, Icons.Rounded.FileUpload, R.string.settings_own_about,
        words = "import wcp"),

    SettingsEntry(SettingsTab.CONTROLLER, "overlay", R.string.settings_overlay_title, Icons.Rounded.TouchApp, R.string.settings_overlay_about,
        words = "overlay touch rumble haptics transparency gamepad buttons"),
    SettingsEntry(SettingsTab.CONTROLLER, "layouts", R.string.settings_layouts_title, Icons.Rounded.Dashboard, R.string.settings_layouts_about,
        words = "overlay buttons keyboard mouse edit import export"),
    SettingsEntry(SettingsTab.CONTROLLER, "configs", R.string.settings_configs_title, Icons.Rounded.Gamepad, R.string.settings_configs_about,
        words = "gamepad joystick xbox mapping keyboard bluetooth usb template import export"),
    SettingsEntry(SettingsTab.CONTROLLER, "players", R.string.settings_players_title, Icons.Rounded.SportsEsports, R.string.settings_players_about,
        words = "multiplayer multi controller co-op coop slot player 1 2 3 4 gamepad order swap vibration battery bluetooth usb", direct = true),

    SettingsEntry(SettingsTab.GRAPHICS, "display", R.string.settings_display_title, Icons.Rounded.Monitor, R.string.settings_display_about,
        words = "screen termux x11 shm egl framebuffer size"),
    SettingsEntry(SettingsTab.GRAPHICS, "gpu", R.string.settings_gpu_title, Icons.Rounded.Memory, R.string.settings_gpu_about,
        words = "spoof fake vram video gpu nvidia geforce gt 1030 gtx 1050 ti 1650 amd radeon rx 460 vega intel uhd low settings"),
    SettingsEntry(SettingsTab.GRAPHICS, "direct3d", R.string.settings_direct3d_title, Icons.Rounded.ViewInAr, R.string.settings_direct3d_about,
        words = "directx dx vulkan"),
    SettingsEntry(SettingsTab.GRAPHICS, "hud", R.string.settings_hud_title, Icons.Rounded.Speed, R.string.settings_hud_about,
        words = "fps counter frame time performance"),
    SettingsEntry(SettingsTab.GRAPHICS, "mangohud", R.string.settings_mangohud_title, Icons.Rounded.Speed, R.string.settings_mangohud_about,
        words = "counter performance hud temperature"),

    SettingsEntry(SettingsTab.WINE, "environment", R.string.settings_environment_title, Icons.Rounded.WineBar, R.string.settings_environment_about,
        words = "container setup proton stop windows"),
    SettingsEntry(SettingsTab.WINE, "container", R.string.settings_container_title, Icons.Rounded.FolderOpen, R.string.settings_container_about,
        words = "saves backup drive_c files storage delete"),
    SettingsEntry(SettingsTab.WINE, "requirements", R.string.settings_requirements_title, Icons.Rounded.Extension, R.string.settings_requirements_about,
        words = "requirement dependencies runtime redistributable vcredist mono dotnet framework openal directx msvcp140 winetricks exit code 53 dll missing"),
    SettingsEntry(SettingsTab.WINE, "tools", R.string.settings_tools_title, Icons.Rounded.Build, R.string.settings_tools_about,
        words = "cmd reg regedit program path"),
    SettingsEntry(SettingsTab.WINE, "recent", R.string.settings_recent_title, Icons.Rounded.History, R.string.settings_recent_about,
        words = "exe history run"),

    SettingsEntry(SettingsTab.LOGS, "log", R.string.settings_log_title, Icons.Rounded.Receipt, R.string.settings_log_about,
        words = "error copy clear"),
    SettingsEntry(SettingsTab.LOGS, "sessions", R.string.settings_sessions_title, Icons.Rounded.History, R.string.settings_sessions_about,
        words = "crash error report upload cloud zip"),
    SettingsEntry(SettingsTab.LOGS, "performance", R.string.settings_performance_title, Icons.Rounded.BarChart, R.string.settings_performance_about,
        words = "report graph benchmark"),
    SettingsEntry(SettingsTab.LOGS, "recording", R.string.settings_recording_title, Icons.Rounded.FiberManualRecord, R.string.settings_recording_about,
        words = "logging fps speed"),

    // The names of the languages, and the word for it in each: somebody may be unable to read the present one.
    SettingsEntry(SettingsTab.GENERAL, "language", R.string.settings_language_title, Icons.Rounded.Language, R.string.settings_language_about,
        words = "translation locale 语言 語言 язык idioma لغة भाषा bahasa langue sprache 言語 언어 dil ngôn ngữ " + Lang.ALL.joinToString(" ") { "${it.name} ${it.nameIn(Locale.ENGLISH)}" }),
    SettingsEntry(SettingsTab.GENERAL, "first", R.string.settings_first_title, Icons.Rounded.Replay, R.string.settings_first_about,
        words = "onboarding welcome introduction tutorial setup permissions redo"),
    SettingsEntry(SettingsTab.GENERAL, "appearance", R.string.settings_appearance_title, Icons.Rounded.Palette, R.string.settings_appearance_about,
        words = "dark light night mode material you wallpaper colour use less memory ram blur update new version", direct = true),

    SettingsEntry(SettingsTab.ABOUT, "new", R.string.settings_new_title, Icons.Rounded.NewReleases, R.string.settings_new_about,
        words = "changelog release notes version update"),
    SettingsEntry(SettingsTab.ABOUT, "github", R.string.settings_github_title, Icons.Rounded.Public, null,
        words = "releases download website link", link = "github.com/${AppUpdate.REPO}"),
    SettingsEntry(SettingsTab.ABOUT, "update", R.string.driver_update_check, Icons.Rounded.Update, null,
        words = "new version release upgrade", link = "github.com/${AppUpdate.REPO}/releases"),
    SettingsEntry(SettingsTab.ABOUT, "source", R.string.settings_source_title, Icons.Rounded.Code, null,
        words = "github repository website link", link = "github.com/${DriverUpdate.REPO}"),
    SettingsEntry(SettingsTab.ABOUT, "issues", R.string.settings_issues_title, Icons.Rounded.BugReport, R.string.settings_issues_about,
        words = "bug problem error help link"),
    SettingsEntry(SettingsTab.ABOUT, "support", R.string.settings_support_title, Icons.Rounded.Favorite, null,
        words = "donate donation kofi ko-fi coffee support tip", link = "ko-fi.com/zenithblue"),

    SettingsEntry(SettingsTab.LICENSE, "license", R.string.settings_tab_license, Icons.Rounded.Gavel, R.string.settings_license_about,
        words = "licence mit gpl lgpl copyright notice open source legal", direct = true)
)

/** Cards of the About tab that open the browser. */
val SETTINGS_LINKS = mapOf(
    "github" to "https://github.com/${AppUpdate.REPO}", "source" to "https://github.com/${DriverUpdate.REPO}", "issues" to "https://github.com/${DriverUpdate.REPO}#known-issues",
    "support" to "https://ko-fi.com/zenithblue"
)

internal fun searchSettings(search: String) = SETTINGS.filter { found(search, it.searched) }

/** Where the user is in the settings. Kept while the app runs, so that they open at the last tab. */
object SettingsView {
    var open by mutableStateOf(false)
    var tab by mutableStateOf(SettingsTab.DRIVERS)
    /** Id of a [SettingsEntry] or a notice. Null: the tab. */
    var page by mutableStateOf<String?>(null)
    var search by mutableStateOf("")

    fun show(tab: SettingsTab, page: String? = null) { this.tab = tab; this.page = page; search = ""; open = true }
    fun close() { page = null; search = ""; open = false }
    fun back() = if (page != null) page = null else if (search.isNotEmpty()) search = "" else close()
}

/**
 * Search, tabs and pages of the settings. [state]: what a card says, null = its description. [top]: what a tab shows above its cards.
 * [actions]: cards that open something other than a page of [content]. [bar]: buttons in the top bar of a page. [off]: why a card cannot be opened now.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPages(
    running: Boolean,
    state: @Composable (String) -> String?,
    top: Map<SettingsTab, @Composable () -> Unit>,
    actions: Map<String, () -> Unit>,
    bar: @Composable RowScope.(String) -> Unit,
    off: (String) -> String? = { null },
    content: @Composable (String) -> Unit
) {
    val view = SettingsView
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val pages = rememberSaveableStateHolder() // each tab keeps its scroll position
    val tabScroll = rememberScrollState()
    BackHandler { view.back() }

    fun open(e: SettingsEntry) {
        focus.clearFocus()
        val action = actions[e.id]
        view.show(e.tab, e.id.takeIf { !e.direct && action == null })
        action?.invoke()
    }

    val page = view.page
    if (page != null) {
        val title = SETTINGS.firstOrNull { it.id == page }?.title ?: licenseOf(ctx, page).title
        GlassPage(bar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton { view.back() } },
                actions = { if (running) StatusPill(Lang.s(R.string.common_running), Tone.Accent, Modifier.padding(end = 12.dp)); bar(page) },
                colors = glassBarColors()
            )
        }) { if (page.startsWith(LICENSE)) LicenseText(licenseOf(ctx, page)) else content(page) }
        return
    }

    val short = LocalConfiguration.current.screenHeightDp < 480 // a phone in landscape: the search goes into the top bar
    GlassPage(bar = {
        TopAppBar(
            title = { if (short) SettingsSearch(Modifier.padding(end = 8.dp)) else Text(Lang.s(R.string.settings_title)) },
            navigationIcon = { BackButton { view.close() } },
            actions = { if (running) StatusPill(Lang.s(R.string.common_running), Tone.Accent, Modifier.padding(end = 12.dp)) },
            expandedHeight = if (short) searchBarHeight() else TopAppBarDefaults.TopAppBarExpandedHeight,
            colors = glassBarColors()
        )
        BoxWithConstraints {
            val side = pageSide(maxWidth)
            val wide = side > 16.dp // narrower tabs: all of them fit into the content column, so that the row does not scroll
            Column {
                if (!short) SettingsSearch(Modifier.padding(horizontal = side).padding(bottom = 4.dp))
                PrimaryScrollableTabRow(
                    view.tab.ordinal, scrollState = tabScroll, edgePadding = side, containerColor = Color.Transparent, divider = {},
                    minTabWidth = if (wide) 0.dp else TabRowDefaults.ScrollableTabRowMinTabWidth
                ) {
                    SettingsTab.entries.forEach { t ->
                        Tab(view.tab == t, { focus.clearFocus(); view.show(t) }, Modifier.heightIn(min = 48.dp), unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant) {
                            Text(t.title, Modifier.padding(horizontal = if (wide) 12.dp else 16.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        }
                    }
                }
            }
        }
    }) {
        if (view.search.isNotBlank()) SearchResults(off) { open(it) }
        else pages.SaveableStateProvider(view.tab.name) {
            val cards = SETTINGS.filter { it.tab == view.tab }
            if (view.tab == SettingsTab.LICENSE) LicenseList { view.page = LICENSE + it }
            else if (cards[0].direct) content(cards[0].id)
            else PageList {
                top[view.tab]?.let { item { it() } }
                items(cards.filter { !it.direct }, key = { it.id }) { e -> off(e.id).let { why -> FolderCard(e.title, listOf(why ?: state(e.id) ?: e.about), e.icon, why == null) { open(e) } } }
            }
        }
    }
}

@Composable
internal fun BackButton(onBack: () -> Unit) = IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = Lang.s(R.string.common_back)) }

@Composable
private fun SettingsSearch(modifier: Modifier) = SearchField(SettingsView.search, { SettingsView.search = it }, Lang.s(R.string.settings_search), modifier.fillMaxWidth())

@Composable
private fun SearchResults(off: (String) -> String?, onOpen: (SettingsEntry) -> Unit) {
    val hits = searchSettings(SettingsView.search)
    PageList {
        items(hits, key = { it.id }) { e -> off(e.id).let { why -> FolderCard(e.title, listOf(Lang.s(R.string.settings_in_tab, e.tab.title), why ?: e.about), e.icon, why == null) { onOpen(e) } } }
        if (hits.isEmpty()) item {
            EmptyState(Icons.Rounded.SearchOff, Lang.s(R.string.settings_none_found), Lang.s(R.string.settings_none_matches, SettingsView.search.trim())) {
                OutlinedButton(onClick = { SettingsView.search = "" }) { Text(Lang.s(R.string.common_clear_search)) }
            }
        }
    }
}

/** The launcher icon. Its picture has a wide border for the masks of Android, which is cut off here. */
@Composable
internal fun AppLogo(size: Dp) = Box(Modifier.size(size).clip(MaterialTheme.shapes.extraLarge).background(colorResource(R.color.ic_launcher_background)), contentAlignment = Alignment.Center) {
    Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = Lang.s(R.string.about_logo), modifier = Modifier.requiredSize(size * 1.6875f))
}

/** Above the cards of the About tab. */
@Composable
fun AboutCard() {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AppLogo(96.dp)
            Text("PanPlay", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall)
            Text(Lang.s(R.string.about_version, getAppVersion(ctx), getAppVersionCode(ctx)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Lang.s(R.string.about_maker), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge)
            Text(
                Lang.s(R.string.about_text),
                Modifier.fillMaxWidth().padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            InfoRow(Lang.s(R.string.about_driver), remember { DriverManager.bundledDriver(ctx).label }, labelWidth = 124)
        }
    }
}

/** A license text. No [text]: only a heading of the notices file. */
class Notice(val title: String, val license: String, val text: List<String>)

private val NOTICE_KEY = Regex("([A-Z]\\w+: |sha256 |- |#).*")

/** The paragraphs of a text whose lines are wrapped for a wide screen. */
internal fun paragraphs(text: String): List<String> = buildList {
    var fresh = true
    for (l in text.lines().map { it.trim() }) {
        if (l.isEmpty()) fresh = true
        else if (fresh || l.matches(NOTICE_KEY)) { add(l); fresh = false }
        else add(removeAt(lastIndex) + " " + l)
    }
}

/** The parts of components-NOTICE.txt: a heading at the start of the line after an empty line, and indented text. */
internal fun notices(file: String): List<Notice> = file.trim().split(Regex("\n\\s*\n(?=\\S)")).map { part ->
    val head = part.lines().takeWhile { it.isNotBlank() && !it[0].isWhitespace() }
    val body = part.lines().drop(head.size).joinToString("\n")
    val licenses = Regex("License: (.+?)(?=[;,]|\\. | \\(|\\.?$)", RegexOption.MULTILINE).findAll(body).map { it.groupValues[1] }.distinct().joinToString(", ")
    val title = head.joinToString(" ")
    if (body.isBlank()) Notice(title, "", emptyList()) else Notice(title.substringBefore(" ("), licenses, listOf(title) + paragraphs(body))
}

/** With the language of its titles. */
private var licenses: Pair<String, List<Notice>>? = null

private fun licenses(ctx: Context): List<Notice> = licenses?.takeIf { it.first == Lang.tag }?.second ?: run {
    fun asset(name: String) = ctx.assets.open(name).bufferedReader().use { it.readText() }
    listOf(
        Notice("PanPlay", "MIT License", paragraphs(asset("licenses/MIT.txt"))),
        Notice(Lang.s(R.string.license_x_server), "LGPL-2.1", paragraphs(asset("licenses/LGPL-2.1.txt"))),
        Notice(Lang.s(R.string.license_repository), Lang.s(R.string.license_repository_about), paragraphs(asset("licenses/NOTICE.md")))
    ) + notices(asset("components-NOTICE.txt")) + Notice("Apache License 2.0", Lang.s(R.string.license_apache_about), paragraphs(asset("licenses/Apache-2.0.txt")))
}.also { licenses = Lang.tag to it }

private fun licenseOf(ctx: Context, page: String) = licenses(ctx)[page.removePrefix(LICENSE).toInt()]

@Composable
private fun LicenseList(onOpen: (Int) -> Unit) {
    val ctx = LocalContext.current
    val list = licenses(ctx)
    PageList {
        items(list.size) { i ->
            val n = list[i]
            if (n.text.isEmpty()) Text(n.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else FolderCard(n.title, listOf(n.license), Icons.Rounded.Description) { onOpen(i) }
        }
    }
}

@Composable
private fun LicenseText(n: Notice) = SelectionContainer {
    PageList { items(n.text) { Text(it, style = MaterialTheme.typography.bodyMedium) } }
}
