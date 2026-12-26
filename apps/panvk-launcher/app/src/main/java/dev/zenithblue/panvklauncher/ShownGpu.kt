// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.io.File

/**
 * "GPU shown to games": the graphics card and the memory that a game is told, so that it does not choose settings for a fast PC.
 * Only settings of the components: DXVK_CONFIG (D3D8 to D3D11, and D3D12, whose adapter comes from DXVK's dxgi.dll), WINE_D3D_CONFIG
 * (WineD3D) and Mesa's force_gl_* (OpenGL). Vulkan, the registry and WMI keep the device's own GPU: Wine fills them from the driver.
 */
object ShownGpu {
    /** Names, ids and memory: table gpu_description_table in wined3d.dll of Proton 11.0-2, which knows only its own cards. The ids are in pci.ids too. */
    class Card(val id: String, val label: String, val name: String, val vendor: String, val device: String, val gb: Int)

    const val OWN = "own"
    /** Memory: as the card has. */
    const val AS_CARD = "card"
    private const val NVIDIA = "10de"
    private const val AMD = "1002"

    val cards = listOf(
        Card("gt1030", "NVIDIA GeForce GT 1030", "NVIDIA GeForce GT 1030", NVIDIA, "1d01", 2),
        Card("gtx1050ti", "NVIDIA GeForce GTX 1050 Ti", "NVIDIA GeForce GTX 1050 Ti", NVIDIA, "1c82", 4),
        Card("gtx1650", "NVIDIA GeForce GTX 1650", "NVIDIA GeForce GTX 1650", NVIDIA, "1f82", 4),
        Card("vega10", "AMD Radeon Vega 10 Mobile", "AMD Radeon(TM) Vega 10 Mobile Graphics", AMD, "15dd", 1),
        Card("rx460", "AMD Radeon RX 460", "Radeon(TM) RX 460 Graphics", AMD, "67ef", 4),
        Card("uhd630", "Intel UHD Graphics 630", "Intel(R) UHD Graphics 630", "8086", "3e9b", 3)
    )
    val cardOptions = cards.map { it.id to "${it.label}, ${it.gb} GB" } + (OWN to "This device's own GPU")
    val memoryOptions = listOf(AS_CARD to "As the card has") + listOf(1, 2, 3, 4, 6).map { "$it" to "$it GB" }

    /** [s] if it is one of [options], else "": the global setting. */
    fun norm(options: List<Pair<String, String>>, s: String) = if (options.any { it.first == s }) s else ""

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun card(ctx: Context) = norm(cardOptions, prefs(ctx).getString("shown_gpu", "") ?: "").ifEmpty { cards[0].id }
    fun memory(ctx: Context) = norm(memoryOptions, prefs(ctx).getString("shown_gpu_memory", "") ?: "").ifEmpty { AS_CARD }
    fun setCard(ctx: Context, id: String) = prefs(ctx).edit().putString("shown_gpu", id).apply()
    fun setMemory(ctx: Context, gb: String) = prefs(ctx).edit().putString("shown_gpu_memory", gb).apply()

    /** [card] null: the device's own. [gb] null: as the card has. [forGame]: chosen for this game, so the rules for some games do not apply. */
    data class Choice(val card: Card?, val gb: Int?, val forGame: Boolean) {
        val text get() = (card?.label ?: "This device's own GPU") + ((gb ?: card?.gb)?.let { ", $it GB" } ?: "")
    }

    /** [gameCard], [gameMemory]: "" = the global setting. */
    internal fun choice(card: String, memory: String, gameCard: String = "", gameMemory: String = "") = Choice(
        cards.firstOrNull { it.id == gameCard.ifEmpty { card } }, gameMemory.ifEmpty { memory }.toIntOrNull(), gameCard.isNotEmpty() || gameMemory.isNotEmpty()
    )

    /** Built-in tests and the test loop see the device's own GPU, so that their results stay comparable. */
    internal fun isTest(gameId: String, testLoop: Boolean) = testLoop || gameId.startsWith("builtin-")

    /** What this start shows. */
    internal fun choice(ctx: Context, o: LaunchOptions) =
        if (isTest(o.gameId, GameLoop.active)) choice(OWN, AS_CARD) else choice(card(ctx), memory(ctx), o.gpu, o.gpuMemory)

    // DXVK 3.1.1 has rules for some programs (src/util/config/config.cpp), and a setting from outside switches them off. So these three
    // lists repeat them: the program needs a certain old card, has trouble with NVIDIA cards, or needs a certain amount of memory.
    private val KEEPS_CARD = Regex("""(Sims ?2.*|/(TS2\w+|Sims(LS|PS|CS)|halo(ce)?|mafia2|ShippingPC-AFEARGame|ARageMP|BEA|TS3W?|c4(lan)?|conviction_game|cm3|WOFF))\.exe$""", RegexOption.IGNORE_CASE)
    private val NOT_NVIDIA = Regex("""/(csgo|TESV|GTAIV|EFLC|WAR(TEST)?(-64)?|RRRE(64)?|FalloutNV(Launcher)?|Wargame European Escalation/WarGame|Perilous Warp/system(64)?/game)\.exe$""", RegexOption.IGNORE_CASE)
    private val KEEPS_MEMORY = Regex("""(Sims ?2.*|/(TS2\w+|Sims(LS|PS|CS)|vampire|GTAIV|EFLC|StarWarsG|sweaw|swfoc|PH|Anito|nfs4|Soldiers|GTR(Demo)?|3DConfig|prototypef|MgsGroundZeroes))\.exe$""", RegexOption.IGNORE_CASE)

    /**
     * The variables that show [c] to the game. What the user or the game has set stays: [user], the variables of the game, and [conf], the
     * text of its dxvk.conf. [exes]: the paths of the programs in the game's folder. [gl]: the game itself draws with OpenGL.
     * [capMb]: limit for a game that would fill the memory, unless an amount was chosen. [more]: other settings for DXVK.
     */
    internal fun env(
        c: Choice, user: Map<String, String> = emptyMap(), conf: String = "", exes: List<String> = emptyList(), gl: Boolean = false,
        capMb: Int? = null, more: List<String> = emptyList()
    ): Map<String, String> = buildMap {
        fun rule(r: Regex) = !c.forGame && exes.any { r.containsMatchIn(it) }
        val card = if (c.card?.vendor == NVIDIA && rule(NOT_NVIDIA)) cards.first { it.id == "rx460" } else c.card
        // 1 MB less: 2 GB is negative for a program that reads it as a signed number, and a real card has a little less too.
        val mb = (c.gb ?: c.card?.gb)?.let { it * 1024 - 1 }
        val limit = if (c.gb != null) mb else listOfNotNull(mb, capMb).minOrNull()

        val own = user["DXVK_CONFIG"]
        val keys = (conf.lines() + own.orEmpty().split(';')).map { it.substringBefore('=').trim() }
        val dxvk = buildList {
            if (card != null && !rule(KEEPS_CARD)) for (api in listOf("dxgi", "d3d9")) {
                if (keys.any { it.startsWith("$api.custom") || it.startsWith("$api.hide") }) continue
                add("$api.customVendorId = ${card.vendor}"); add("$api.customDeviceId = ${card.device}"); add("$api.customDeviceDesc = \"${card.name}\"")
            }
            if (limit != null && !rule(KEEPS_MEMORY)) {
                if ("dxgi.maxDeviceMemory" !in keys) add("dxgi.maxDeviceMemory = $limit")
                if ("dxgi.maxSharedMemory" !in keys) add("dxgi.maxSharedMemory = ${(limit + 1) / 2}")
                if (mb != null && "d3d9.maxAvailableMemory" !in keys) add("d3d9.maxAvailableMemory = ${minOf(limit, 4095)}") // a 32-bit number of bytes
            }
            addAll(more)
        }
        // DXVK takes the last value of a key.
        if (dxvk.isNotEmpty()) put("DXVK_CONFIG", (listOf("dxvk.trackPipelineLifetime = False") + dxvk + listOfNotNull(own)).joinToString("; "))

        // WineD3D takes the first one.
        val wined3d = user["WINE_D3D_CONFIG"].orEmpty()
        val ours = listOfNotNull(
            card?.takeIf { "VideoPci" !in wined3d }?.let { "VideoPciVendorID=0x${it.vendor},VideoPciDeviceID=0x${it.device}" },
            mb?.takeIf { "VideoMemorySize" !in wined3d }?.let { "VideoMemorySize=$it" }
        )
        if (ours.isNotEmpty()) put("WINE_D3D_CONFIG", (listOf(wined3d).filter { it.isNotEmpty() } + ours).joinToString(","))

        if (gl && card != null && "force_gl_vendor" !in user && "force_gl_renderer" !in user) {
            put("force_gl_vendor", when (card.vendor) { NVIDIA -> "NVIDIA Corporation"; AMD -> "ATI Technologies Inc."; else -> "Intel" })
            put("force_gl_renderer", card.name + if (card.vendor == NVIDIA) "/PCIe/SSE2" else "")
        }
        // Proton 11.0-2 has no nvapi, but another Proton may: a game must not find NVIDIA's driver behind the name.
        if (card?.vendor == NVIDIA && user["DXVK_ENABLE_NVAPI"] != "1" && "nvapi" !in user["WINEDLLOVERRIDES"].orEmpty())
            put(ContainerManager.EXTRA_DLL_OVERRIDES, user[ContainerManager.EXTRA_DLL_OVERRIDES].orEmpty() + ";nvapi,nvapi64,nvcuda=d")
    }

    /** The paths of the programs beside [exe]: a launcher starts the real one. */
    internal fun exes(exe: File): List<String> =
        ((exe.parentFile?.list()?.filter { it.endsWith(".exe", true) } ?: emptyList()) + exe.name).distinct().map { File(exe.parentFile, it).path }

    /** The text of the file that DXVK reads: DXVK_CONFIG_FILE, or dxvk.conf in the folder of the game. [drives]: dosdevices of the prefix. */
    internal fun conf(dir: File?, file: String, drives: File): String {
        val win = Regex("^([A-Za-z]:)[\\\\/]*(.*)$").matchEntire(file)
        val f = if (win != null) File(drives, win.groupValues[1].lowercase() + "/" + win.groupValues[2].replace('\\', '/'))
        else file.ifEmpty { "dxvk.conf" }.replace('\\', '/').let { if (it.startsWith("/")) File(it) else File(dir, it) }
        return try { if (f.isFile && f.length() < 1 shl 20) f.readText() else "" } catch (_: Exception) { "" }
    }

    /**
     * The file for DXVK_CONFIG_FILE: [settings], a text for DXVK_CONFIG, then [conf], the file that it replaces. DXVK ignores a DXVK_CONFIG
     * of 260 characters or more (getEnvVar in src/util/util_env.cpp), and one card is already more.
     */
    internal fun file(settings: String, conf: String) = settings.split(';').joinToString("\n", postfix = "\n") { it.trim() } + conf

    /** What the page of a game says, or null without a choice of its own. */
    fun line(gameCard: String, gameMemory: String): String? {
        val parts = listOfNotNull(if (gameCard == OWN) "own GPU" else cards.firstOrNull { it.id == gameCard }?.label, gameMemory.toIntOrNull()?.let { "$it GB" })
        return if (parts.isEmpty()) null else "shows " + parts.joinToString(", ")
    }
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** The page in the settings. */
@Composable
fun ShownGpuSettings() = PageList {
    item {
        SettingsCard {
            val ctx = LocalContext.current
            var card by remember { mutableStateOf(ShownGpu.card(ctx)) }
            var memory by remember { mutableStateOf(ShownGpu.memory(ctx)) }
            DropdownField("Graphics card", ShownGpu.cardOptions, card, { card = it; ShownGpu.setCard(ctx, it) })
            DropdownField("Memory shown to games", ShownGpu.memoryOptions, memory, { memory = it; ShownGpu.setMemory(ctx, it) })
            Hint("This changes what games are told, not how fast they run. Many games then choose lower settings by themselves. It counts from the next start on.")
            Hint("A game that has already saved its settings keeps them until you change or reset them in the game.")
            Hint("A game says that there is too little graphics memory: choose 4 GB or 6 GB. Direct3D 10 to 12 games never see more than the device has.")
            Hint("A game crashes or draws wrong with an NVIDIA card: choose an AMD card.")
            Hint("For Direct3D and OpenGL. Vulkan games, and games that ask Windows itself, still see this device's own GPU. Built-in tests always do.")
        }
    }
}

/** The same for one game. */
@Composable
fun ShownGpuFields(g: Shortcut, edit: ((Shortcut) -> Shortcut) -> Unit) {
    val ctx = LocalContext.current
    fun global(options: List<Pair<String, String>>, id: String) = listOf("" to "Global setting (${options.first { it.first == id }.second})") + options
    DropdownField("GPU shown to the game", global(ShownGpu.cardOptions, ShownGpu.card(ctx)), g.gpu, { v -> edit { it.copy(gpu = v) } })
    DropdownField("Memory shown to the game", global(ShownGpu.memoryOptions, ShownGpu.memory(ctx)), g.gpuMemory, { v -> edit { it.copy(gpuMemory = v) } })
    Hint("Changes what the game is told, not its speed. If it says that there is too little graphics memory, choose 4 GB or 6 GB.")
}
