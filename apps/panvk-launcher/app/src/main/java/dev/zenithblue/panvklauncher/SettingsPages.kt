// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.unit.dp

enum class SettingsTab(val title: String) {
    DRIVERS("Drivers"), COMPONENTS("Components"), CONTROLLER("Controller"), GRAPHICS("Graphics"), WINE("Wine"),
    LOGS("Logs"), GENERAL("General"), ABOUT("About"), LICENSE("License")
}

/** A card of a tab and the page behind it. [direct]: the tab shows it itself. [words]: what else the search finds it by. */
class SettingsEntry(
    val tab: SettingsTab, val id: String, val title: String, val icon: ImageVector, val about: String, val words: String = "", val direct: Boolean = false
)

const val COMPONENT = "component/"
private const val LICENSE = "license/"

val SETTINGS: List<SettingsEntry> = listOf(
    SettingsEntry(SettingsTab.DRIVERS, "drivers", "Drivers", Icons.Rounded.Memory, "The Vulkan driver for all games: choose, update, import and probe",
        "gpu graphics card mali mesa panvk adpkg zip version download delete", direct = true)
) + ContentManager.CATALOG.map {
    SettingsEntry(SettingsTab.COMPONENTS, COMPONENT + it.type, it.title, when (it.type) {
        "imagefs" -> Icons.Rounded.Storage
        "Proton" -> Icons.Rounded.WineBar
        "FEXCore", "Box64" -> Icons.Rounded.Memory
        "PulseAudio", "ALSA" -> Icons.Rounded.MusicNote
        MangoHudSettings.TYPE -> Icons.Rounded.Speed
        else -> Icons.Rounded.Layers
    }, it.note, "${it.type} version update download install remove " + when (it.type) {
        "DXVK", "VKD3D" -> "directx dx"
        "FEXCore", "Box64" -> "cpu wow64 x86"
        "PulseAudio", "ALSA" -> "sound audio"
        else -> ""
    })
} + listOf(
    SettingsEntry(SettingsTab.COMPONENTS, "audio", "Game audio", Icons.AutoMirrored.Rounded.VolumeUp, "Default audio driver of the games", "sound music pulseaudio alsa volume"),
    SettingsEntry(SettingsTab.COMPONENTS, "own", "Add from file", Icons.Rounded.FileUpload, "Install a local .wcp file, and other installed components", "import wcp"),

    SettingsEntry(SettingsTab.CONTROLLER, "overlay", "On-screen controls", Icons.Rounded.TouchApp, "Opacity, button size, haptic feedback and game vibration",
        "overlay touch rumble haptics transparency gamepad buttons"),
    SettingsEntry(SettingsTab.CONTROLLER, "layouts", "Touch layouts", Icons.Rounded.Dashboard, "Where the on-screen controls are and what they send",
        "overlay buttons keyboard mouse edit import export"),
    SettingsEntry(SettingsTab.CONTROLLER, "configs", "Controller configs", Icons.Rounded.Gamepad, "Buttons, triggers and sticks of the pad to keys and mouse",
        "gamepad joystick xbox mapping keyboard bluetooth usb template import export"),
    SettingsEntry(SettingsTab.CONTROLLER, "players", "Players", Icons.Rounded.SportsEsports, "Up to four controllers, one for each player",
        "multiplayer multi controller co-op coop slot player 1 2 3 4 gamepad order swap vibration battery bluetooth usb", direct = true),

    SettingsEntry(SettingsTab.GRAPHICS, "display", "Display", Icons.Rounded.Monitor, "X server, present path and default resolution",
        "screen termux x11 shm egl framebuffer size"),
    SettingsEntry(SettingsTab.GRAPHICS, "gpu", "GPU shown to games", Icons.Rounded.Memory, "The graphics card and the memory that games are told",
        "spoof fake vram video gpu nvidia geforce gt 1030 gtx 1050 ti 1650 amd radeon rx 460 vega intel uhd low settings"),
    SettingsEntry(SettingsTab.GRAPHICS, "direct3d", "Direct3D", Icons.Rounded.ViewInAr, "DXVK and vkd3d-proton on or off", "directx dx vulkan"),
    SettingsEntry(SettingsTab.GRAPHICS, "hud", "DXVK HUD", Icons.Rounded.Speed, "Overlay drawn by DXVK", "fps counter frame time performance"),
    SettingsEntry(SettingsTab.GRAPHICS, "mangohud", "MangoHud", Icons.Rounded.Speed, "Overlay with FPS, frame time, CPU and memory", "counter performance hud temperature"),

    SettingsEntry(SettingsTab.WINE, "environment", "Wine environment", Icons.Rounded.WineBar, "State and versions of Wine, and Stop", "container setup proton stop windows"),
    SettingsEntry(SettingsTab.WINE, "container", "Wine container", Icons.Rounded.FolderOpen, "The C: drive in the file manager, and old Windows files",
        "saves backup drive_c files storage delete"),
    SettingsEntry(SettingsTab.WINE, "requirements", "Game requirements", Icons.Rounded.Extension, "Install .NET, Visual C++, PhysX and others that some games need",
        "requirement dependencies runtime redistributable vcredist mono dotnet framework openal directx msvcp140 winetricks exit code 53 dll missing"),
    SettingsEntry(SettingsTab.WINE, "tools", "Wine tools", Icons.Rounded.Build, "Explorer, command line, run an .exe, import a registry file", "cmd reg regedit program path"),
    SettingsEntry(SettingsTab.WINE, "recent", "Recent executables", Icons.Rounded.History, "Programs that you ran by path or picked", "exe history run"),

    SettingsEntry(SettingsTab.LOGS, "log", "Launcher log", Icons.Rounded.Receipt, "Output of setup, downloads and game runs", "error copy clear"),
    SettingsEntry(SettingsTab.LOGS, "sessions", "Session logs", Icons.Rounded.History, "The logs of the last runs, to read and share", "crash error report upload cloud zip"),
    SettingsEntry(SettingsTab.LOGS, "performance", "Last session performance", Icons.Rounded.BarChart, "FPS, frame times, load and temperatures", "report graph benchmark"),
    SettingsEntry(SettingsTab.LOGS, "recording", "Recording", Icons.Rounded.FiberManualRecord, "Gaming mode, and performance recording", "logging fps speed"),

    SettingsEntry(SettingsTab.GENERAL, "appearance", "Appearance", Icons.Rounded.Palette, "Theme and dynamic color", "dark light night mode material you wallpaper colour", direct = true),

    SettingsEntry(SettingsTab.ABOUT, "new", "What's new", Icons.Rounded.NewReleases, "Changes of this version", "changelog release notes version update"),
    SettingsEntry(SettingsTab.ABOUT, "github", "PanPlay on GitHub", Icons.Rounded.Public, "github.com/$APP_REPO", "releases download website link"),
    SettingsEntry(SettingsTab.ABOUT, "source", "Source code", Icons.Rounded.Code, "github.com/${DriverUpdate.REPO}", "github repository website link"),
    SettingsEntry(SettingsTab.ABOUT, "issues", "Known issues", Icons.Rounded.BugReport, "The list on GitHub", "bug problem error help link"),
    SettingsEntry(SettingsTab.ABOUT, "support", "Support PanPlay", Icons.Rounded.Favorite, "ko-fi.com/zenithblue", "donate donation kofi ko-fi coffee support tip"),

    SettingsEntry(SettingsTab.LICENSE, "license", "License", Icons.Rounded.Gavel, "PanPlay's license and the notices of the bundled components",
        "licence mit gpl lgpl copyright notice open source legal", direct = true)
)

private const val APP_REPO = "zenithblue-oss/panplay"
/** Cards of the About tab that open the browser. */
val SETTINGS_LINKS = mapOf(
    "github" to "https://github.com/$APP_REPO", "source" to "https://github.com/${DriverUpdate.REPO}", "issues" to "https://github.com/${DriverUpdate.REPO}#known-issues",
    "support" to "https://ko-fi.com/zenithblue"
)

/** Everything that has an id goes in with [Lang.both], so that "driver" is found in every language. [SettingsEntry.words] stay English. */
internal fun searchSettings(search: String) = SETTINGS.filter { found(search, "${it.title} ${it.tab.title} ${it.about} ${it.words}") }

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
 * [actions]: cards that open something other than a page of [content]. [bar]: buttons in the top bar of a page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPages(
    running: Boolean,
    state: @Composable (String) -> String?,
    top: Map<SettingsTab, @Composable () -> Unit>,
    actions: Map<String, () -> Unit>,
    bar: @Composable RowScope.(String) -> Unit,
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
        val title = remember(page) { SETTINGS.firstOrNull { it.id == page }?.title ?: licenseOf(ctx, page).title }
        GlassPage(bar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton { view.back() } },
                actions = { if (running) StatusPill("Running", Tone.Accent, Modifier.padding(end = 12.dp)); bar(page) },
                colors = glassBarColors()
            )
        }) { if (page.startsWith(LICENSE)) LicenseText(licenseOf(ctx, page)) else content(page) }
        return
    }

    val short = LocalConfiguration.current.screenHeightDp < 480 // a phone in landscape: the search goes into the top bar
    GlassPage(bar = {
        TopAppBar(
            title = { if (short) SettingsSearch(Modifier.padding(end = 8.dp)) else Text("Settings") },
            navigationIcon = { BackButton { view.close() } },
            actions = { if (running) StatusPill("Running", Tone.Accent, Modifier.padding(end = 12.dp)) },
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
        if (view.search.isNotBlank()) SearchResults { open(it) }
        else pages.SaveableStateProvider(view.tab.name) {
            val cards = SETTINGS.filter { it.tab == view.tab }
            if (view.tab == SettingsTab.LICENSE) LicenseList { view.page = LICENSE + it }
            else if (cards[0].direct) content(cards[0].id)
            else PageList {
                top[view.tab]?.let { item { it() } }
                items(cards.filter { !it.direct }, key = { it.id }) { e -> FolderCard(e.title, listOf(state(e.id) ?: e.about), e.icon) { open(e) } }
            }
        }
    }
}

@Composable
internal fun BackButton(onBack: () -> Unit) = IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }

@Composable
private fun SettingsSearch(modifier: Modifier) = SearchField(SettingsView.search, { SettingsView.search = it }, "Search the settings", modifier.fillMaxWidth())

@Composable
private fun SearchResults(onOpen: (SettingsEntry) -> Unit) {
    val hits = searchSettings(SettingsView.search)
    PageList {
        items(hits, key = { it.id }) { e -> FolderCard(e.title, listOf("In ${e.tab.title}", e.about), e.icon) { onOpen(e) } }
        if (hits.isEmpty()) item {
            EmptyState(Icons.Rounded.SearchOff, "No setting found", "No setting matches “${SettingsView.search.trim()}”.") {
                OutlinedButton(onClick = { SettingsView.search = "" }) { Text("Clear the search") }
            }
        }
    }
}

/** Above the cards of the About tab. */
@Composable
fun AboutCard() {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(96.dp).clip(MaterialTheme.shapes.extraLarge).background(colorResource(R.color.ic_launcher_background)), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = "PanPlay logo", modifier = Modifier.requiredSize(162.dp))
            }
            Text("PanPlay", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.headlineSmall)
            Text("Version ${getAppVersion(ctx)} (${getAppVersionCode(ctx)})", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Made by zenithblue", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge)
            Text(
                "PanPlay starts Windows games on Android devices with a Mali GPU. It runs them with Wine (Proton) and FEX, " +
                    "and draws them with the bundled Vulkan driver Mesa PanVK.",
                Modifier.fillMaxWidth().padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            InfoRow("Bundled driver", remember { DriverManager.bundledDriver(ctx).label }, labelWidth = 124)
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

private var licenses: List<Notice>? = null

private fun licenses(ctx: Context): List<Notice> = licenses ?: run {
    fun asset(name: String) = ctx.assets.open(name).bufferedReader().use { it.readText() }
    listOf(
        Notice("PanPlay", "MIT License", paragraphs(asset("licenses/MIT.txt"))),
        Notice("Built-in X server (Winlator)", "LGPL-2.1", paragraphs(asset("licenses/LGPL-2.1.txt"))),
        Notice("Notice of the source repository", "What is under which license", paragraphs(asset("licenses/NOTICE.md")))
    ) + notices(asset("components-NOTICE.txt")) + Notice("Apache License 2.0", "Text for the libraries above", paragraphs(asset("licenses/Apache-2.0.txt")))
}.also { licenses = it }

private fun licenseOf(ctx: Context, page: String) = licenses(ctx)[page.removePrefix(LICENSE).toInt()]

@Composable
private fun LicenseList(onOpen: (Int) -> Unit) {
    val ctx = LocalContext.current
    val list = remember { licenses(ctx) }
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
