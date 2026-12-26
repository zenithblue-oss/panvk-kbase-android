// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Where a downloaded version came from: source.json in its folder. PanPlay's own builds and imported files have none. */
data class ContentSource(
    val repo: String, val tag: String, val asset: String, val sha256: String,
    /** False = GitHub gave no checksum, [sha256] is only what this phone computed. */
    val verified: Boolean,
    /** Which games it fits. */
    val fits: String
) {
    fun toJson(): JSONObject = JSONObject().put("repo", repo).put("tag", tag).put("asset", asset).put("sha256", sha256)
        .put("verified", verified).put("fits", fits)

    companion object {
        const val FILE = "source.json"
        fun read(dir: File): ContentSource? = try {
            JSONObject(File(dir, FILE).readText()).let {
                ContentSource(it.getString("repo"), it.optString("tag"), it.optString("asset"), it.optString("sha256"),
                    it.optBoolean("verified"), it.optString("fits"))
            }
        } catch (_: Exception) { null }
    }
}

/**
 * Which installed version of each component is used. Global: preferences "components", key use_<type>; per game:
 * [Shortcut.components]. A chosen version that is missing or broken is reported, never replaced silently.
 */
object ComponentChoice {
    /** Per game: PanPlay's current build, whatever the global setting says. */
    const val OWN = "panplay"
    /** Type of the Vulkan driver, which has its own store ([DriverManager]). */
    const val DRIVER = "driver"

    val TYPES = listOf("Proton", "DXVK", "VKD3D", "FEXCore", "Box64", "PulseAudio", "ALSA", RenderApi.MESA_TYPE, MangoHudSettings.TYPE)

    fun title(type: String) = titleIn(type).toString()

    /** [title] as an argument of a sentence. */
    private fun titleIn(type: String): Any = when (type) {
        DRIVER -> R.string.component_driver
        "FEXCore" -> R.string.component_fex_translator
        "Box64" -> R.string.component_box64_translator
        else -> ContentManager.CATALOG.firstOrNull { it.type == type }?.titleId
    }?.let { Words(it) } ?: type

    /** [want]: "" = no choice anywhere, [OWN], or a version. [content]: what to use, or null when it is missing or broken. */
    data class Pick(val type: String, val want: String, val perGame: Boolean, val content: InstalledContent?)

    fun pick(type: String, game: Map<String, String>, global: Map<String, String>, installed: List<InstalledContent>): Pick {
        val own = game[type].orEmpty()
        val want = own.ifEmpty { global[type].orEmpty() }
        val usable = installed.filter { it.type == type && ContentManager.isComplete(it) }
        fun best(from: List<InstalledContent>) = from.firstOrNull { it.versionName == ContentManager.catalogVersion(type) }
            ?: from.reduceOrNull { a, b -> if (ContentManager.isNewer(b.versionName, a.versionName)) b else a }
        val content = if (type == "Proton") ContentManager.protonExact(want.ifEmpty { OWN }, installed) else when (want) {
            "" -> best(usable.filter { ContentManager.ours(it) }) ?: best(usable.filter { it.source == null })
            OWN -> best(usable.filter { ContentManager.ours(it) })
            else -> usable.firstOrNull { it.versionName == want }
        }
        return Pick(type, want, own.isNotEmpty(), content)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("components", Context.MODE_PRIVATE)

    fun global(ctx: Context): Map<String, String> = prefs(ctx).let { p ->
        TYPES.associateWith { p.getString("use_$it", "").orEmpty().ifEmpty { if (it == "Proton") ContainerManager.originalUse(ctx) else "" } }
            .filterValues { it.isNotEmpty() && it != OWN }
    }

    /** "" = PanPlay's build. False while a game runs or the container is being changed. */
    fun setGlobal(ctx: Context, type: String, version: String): Boolean =
        // No entry for Proton means: the one that the original prefix belongs to, which can be the user's own.
        ContainerManager.whenIdle(ctx.filesDir) {
            prefs(ctx).edit().putString("use_$type", if (type == "Proton") version.ifEmpty { OWN } else version).commit()
        } ?: false

    /**
     * Before there was a choice the app used the first installed version. Keep it when it is the user's own import.
     * The folder name counts: packages of type WOWBox64 were never found before.
     */
    fun legacyChoice(type: String, installed: List<InstalledContent>): String? =
        installed.firstOrNull { it.type == type && it.dir.parentFile?.name == type && ContentManager.isComplete(it) }
            ?.takeIf { !ContentManager.ours(it) }?.versionName

    /** Once, before the first component update of an app version that has choices. */
    fun migrate(ctx: Context) {
        val p = prefs(ctx)
        if (p.getBoolean("choices", false)) return
        val installed = ContentManager.list(ctx)
        val e = p.edit().putBoolean("choices", true)
        for (t in TYPES - "Proton") legacyChoice(t, installed)?.let { e.putString("use_$t", it) }
        e.commit()
    }

    /** Names of what uses exactly [version] of [type]: the global setting and games. */
    fun usedBy(version: String, type: String, global: Map<String, String>, games: List<Shortcut>): List<String> =
        listOfNotNull(Lang.s(R.string.component_all_games).takeIf { global[type] == version }) +
            games.filter { (if (type == DRIVER) it.driver else it.components[type]) == version }.map { it.name }

    fun usedBy(ctx: Context, type: String, version: String): List<String> = usedBy(
        version, type, if (type == DRIVER) mapOf(DRIVER to DriverManager.getSelectedDriverId(ctx)) else global(ctx),
        ShortcutStore.list(ctx) + BuiltinTests.list(ctx)
    )

    data class Problem(val type: String, val perGame: Boolean, private val words: Words) {
        val text get() = words.toString()
        /** For logs, and for the results of the game loop. */
        val english get() = words.english
    }

    fun problem(p: Pick): Problem? {
        if (p.want.isEmpty() || p.content != null) return null
        return Problem(p.type, p.perGame, if (p.want == OWN) Words(if (p.perGame) R.string.component_problem_own_game else R.string.component_problem_own_all, titleIn(p.type))
            else Words(if (p.perGame) R.string.component_problem_game else R.string.component_problem_all, titleIn(p.type), versionLabel(p.want)))
    }

    fun driverProblem(ctx: Context, gameDriver: String): Problem? {
        if (DriverManager.chosen(ctx, DriverManager.getDrivers(ctx), gameDriver) != null) return null
        val game = gameDriver.isNotEmpty()
        return Problem(DRIVER, game, Words(if (game) R.string.component_problem_driver_game else R.string.component_problem_driver_all,
            titleIn(DRIVER), gameDriver.ifEmpty { DriverManager.getSelectedDriverId(ctx) }))
    }

    /** Components that a start with [o] uses. [gl]: OpenGL through Zink. */
    private fun needed(ctx: Context, o: LaunchOptions, gl: Boolean): List<String> {
        val audio = GameAudio.resolve(ctx, o.audio)
        val dxvk = ContainerManager.wantsDxvk(ctx)
        return TYPES.filter {
            when (it) {
                "DXVK" -> dxvk
                "VKD3D" -> dxvk && ContainerManager.isVkd3dEnabled(ctx)
                "Box64" -> Box64Presets.isBox(o.fexMode)
                "PulseAudio" -> audio == GameAudio.PULSE
                "ALSA" -> audio == GameAudio.ALSA
                RenderApi.MESA_TYPE -> gl
                MangoHudSettings.TYPE -> !GameLoop.active && MangoHudSettings.effective(ctx, o.gameId).enabled
                else -> true
            }
        }
    }

    /** Chosen versions this start needs and that are not usable. Mesa-Zink only counts with [exe]. Blocking file access. */
    fun problems(ctx: Context, o: LaunchOptions, exe: String? = null): List<Problem> {
        val gl = exe != null && RenderApi.wantsGl(RenderApi.norm(o.env["PANPLAY_RENDER_API"] ?: o.renderApi), RenderApi.detect(exe))
        val installed = ContentManager.list(ctx)
        val global = global(ctx)
        return needed(ctx, o, gl).mapNotNull { problem(pick(it, o.components, global, installed)) } + listOfNotNull(driverProblem(ctx, o.driverId))
    }

    /** What a start with [o] uses, for the logs: component type to version. */
    fun used(ctx: Context, o: LaunchOptions, gl: Boolean): Map<String, String> =
        needed(ctx, o, gl).associateWith { ContentManager.current(ctx, it, o.components)?.versionName ?: "none" } +
            (DRIVER to (DriverManager.chosen(ctx, DriverManager.getDrivers(ctx), o.driverId)?.let { "${it.id} (${it.version})" } ?: "none"))

    /** Versions of [type] that the global setting, a game or an extra prefix needs: an update must keep them. */
    fun usedVersions(ctx: Context, type: String): Set<String> =
        (listOfNotNull(global(ctx)[type]) + (ShortcutStore.list(ctx) + BuiltinTests.list(ctx)).mapNotNull { it.components[type] } +
            (if (type == "Proton") ContainerManager.extraVersions(ctx) else emptyList())).toSet()

    /** Components of [problems] that PanPlay's build cannot replace, because it is not installed either. */
    fun withoutOwn(problems: List<Problem>, installed: List<InstalledContent>): List<String> = problems.map { it.type }.distinct()
        .filter { it != DRIVER && pick(it, mapOf(it to OWN), emptyMap(), installed).content == null }

    /** What can stand in for a missing version of [type]: PanPlay's build first, then every other usable one. */
    fun replacements(type: String, installed: List<InstalledContent>, drivers: List<Driver>): List<Pair<String, String>> =
        listOf(OWN to Lang.s(R.string.component_own)) +
            if (type == DRIVER) drivers.filter { !it.bundled }.map { it.id to it.label }
            else installed.filter { it.type == type && ContentManager.isComplete(it) && !ContentManager.ours(it) }.map { it.versionName to label(it) }

    /**
     * Sets what [problems] names to [picks] (component type to version, without an entry [OWN]) where it was chosen: for the
     * game or for all games. Returns [game] as it is saved now. Throws [UserMessage], with nothing changed for the game, when
     * a build of ours is missing or Wine still runs.
     */
    fun replace(ctx: Context, game: Shortcut?, problems: List<Problem>, picks: Map<String, String> = emptyMap()): Shortcut? {
        fun pick(p: Problem) = picks[p.type] ?: OWN
        val missing = withoutOwn(problems.filter { pick(it) == OWN }, ContentManager.list(ctx))
        if (missing.isNotEmpty()) throw UserMessage(R.string.component_own_failed, missing.map(::titleIn))
        if (!ContainerManager.endLeftovers(ctx)) throw UserMessage(R.string.common_busy)
        var g = game
        for (p in problems) {
            val to = if (p.type == DRIVER && pick(p) == OWN) DriverManager.bundledDriver(ctx).id else pick(p)
            when {
                p.type == DRIVER && p.perGame -> g = g?.copy(driver = to)
                p.type == DRIVER -> DriverManager.setSelectedDriverId(ctx, to)
                p.perGame -> g = g?.let { it.copy(components = it.components + (p.type to to)) }
                else -> if (!setGlobal(ctx, p.type, if (to == OWN) "" else to)) throw UserMessage(R.string.common_busy)
            }
        }
        if (g != null && g != game) ShortcutStore.save(ctx, g)
        return g
    }

    /** "v3.1.1-5-arm64ec · PanPlay build", "dxvk-3.2.1 · doitsujin/dxvk (third party)", "v2.7.1 · imported by you". */
    fun label(c: InstalledContent): String = when {
        c.source != null -> Lang.s(R.string.component_label_third, ComponentSources.shortName(c.source.tag, c.source.asset), c.source.repo)
        ContentManager.ours(c) -> Lang.s(R.string.component_label_own, versionLabel(c.versionName))
        else -> Lang.s(R.string.component_label_imported, versionLabel(c.versionName))
    }

    /** Values and texts for a dropdown. A saved choice that is gone stays visible. [separate]: see [ContainerManager.separate]. */
    fun options(type: String, perGame: Boolean, selected: String, global: Map<String, String>, installed: List<InstalledContent>,
        separate: (String) -> Boolean = { false }): List<Pair<String, String>> {
        fun String.withFiles(v: String) = if (type == "Proton" && separate(v)) Lang.s(R.string.component_separate_files, this) else this
        val ofType = installed.filter { it.type == type && ContentManager.isComplete(it) }
        fun name(v: String) = ofType.firstOrNull { it.versionName == v }?.let { label(it) } ?: Lang.s(R.string.component_not_installed, versionLabel(v))
        val g = global[type].orEmpty()
        val now = ContentManager.catalogVersion(type)?.let { versionLabel(it) }
        val out = mutableListOf<Pair<String, String>>()
        if (perGame) {
            out += "" to Lang.s(R.string.component_global, if (g.isEmpty()) Lang.s(R.string.component_own) else name(g)).withFiles(g.ifEmpty { OWN })
            out += OWN to (if (now == null) Lang.s(R.string.component_own) else Lang.s(R.string.component_own_now, now)).withFiles(OWN)
        } else out += "" to (if (now == null) Lang.s(R.string.component_own_default) else Lang.s(R.string.component_own_now_default, now)).withFiles(OWN)
        ofType.forEach { out += it.versionName to label(it).let { l -> if (ContentManager.ours(it)) Lang.s(R.string.component_stays, l) else l }.withFiles(it.versionName) }
        if (selected.isNotEmpty() && out.none { it.first == selected }) out += selected to name(selected)
        return out
    }

    /** Entries of a driver list. A chosen driver that is gone stays visible instead of looking like the default. */
    fun driverOptions(default: String, drivers: List<Driver>, selected: String): List<Pair<String, String>> =
        listOf("" to default) + drivers.map { it.id to it.label } +
            (if (selected.isEmpty() || drivers.any { it.id == selected }) emptyList() else listOf(selected to Lang.s(R.string.component_not_installed, selected)))

    private val FEX_VERSION = Regex("(?<!\\d)(2\\d(?:0[1-9]|1[0-2]))(?!\\d)")

    /** FEX 2612 dropped CONTEXT_ARM64_FEX_YMMSTATE, which Proton 11.0-3 uses for AVX registers. Remove with a Proton that does not. */
    fun warning(type: String, name: String): String? =
        if (type == "FEXCore" && (FEX_VERSION.find(name)?.value?.toInt() ?: 0) >= 2612)
            Lang.s(R.string.component_warning_avx) else null
}
