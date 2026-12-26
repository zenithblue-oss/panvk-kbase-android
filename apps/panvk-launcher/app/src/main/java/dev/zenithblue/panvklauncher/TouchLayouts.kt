// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Saved touch layouts. Templates = bundled assets (read-only, copy to change); user layouts live in
 * files/touch-layouts/<id>.json. Refs: "preset:<asset>.json" / "lib:<id>". Which one a game uses is kept in the
 * "touch_layout" preferences: "game_<shortcutId>", else "default", else automatic ([autoRef]).
 */
object TouchLayouts {
    class Entry(val ref: String, val layout: TouchLayout, val template: Boolean)

    const val ASSETS = "touch-layouts"
    private const val KEYS = "preset:keyboard-mouse.json"
    private const val PAD = "preset:pad.json"
    private const val WIDE = "preset:pad-wide.json"

    private fun dir(ctx: Context) = File(ctx.filesDir, "touch-layouts").apply { mkdirs() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("touch_layout", Context.MODE_PRIVATE)

    fun templates(ctx: Context): List<Entry> = (ctx.assets.list(ASSETS) ?: emptyArray()).sorted().mapNotNull { entry(ctx, "preset:$it") }

    fun user(ctx: Context): List<Entry> = (dir(ctx).list() ?: emptyArray()).filter { it.endsWith(".json") }.sorted()
        .mapNotNull { entry(ctx, "lib:${it.removeSuffix(".json")}") }

    fun all(ctx: Context) = templates(ctx) + user(ctx)

    private fun entry(ctx: Context, ref: String) = load(ctx, ref)?.let { Entry(ref, it, ref.startsWith("preset:")) }

    /** Templates read so far; they cannot change. The in-game size slider asks for [padRef] on every step. */
    private val read = ConcurrentHashMap<String, TouchLayout>()

    /** Names of the templates by asset file. A copy keeps the name it got. */
    internal val NAMES = mapOf(
        "keyboard-mouse.json" to R.string.preset_keyboard_mouse, "pad.json" to R.string.preset_gamepad, "pad-wide.json" to R.string.preset_gamepad_wide,
        "racing.json" to R.string.preset_racing, "racing-pad.json" to R.string.preset_racing_gamepad
    )
    /** The only label of a template that is a word. */
    internal const val DRIFT = "DRIFT"

    /** A template in the present language. */
    private fun TouchLayout.named(ref: String): TouchLayout {
        val id = NAMES[ref.removePrefix("preset:")] ?: return this
        return copy(name = Lang.s(id), controls = controls.map { if (it.label == DRIFT) it.copy(label = Lang.s(R.string.preset_racing_drift)) else it })
    }

    /** null = no such layout or unreadable. Only names found in the two directories are opened. */
    fun load(ctx: Context, ref: String): TouchLayout? = (read[ref] ?: open(ctx, ref))?.named(ref)

    private fun open(ctx: Context, ref: String): TouchLayout? = try {
        val n = ref.substringAfter(':')
        when {
            ref.startsWith("preset:") && n in ctx.assets.list(ASSETS).orEmpty() -> ctx.assets.open("$ASSETS/$n").bufferedReader().use { it.readText() }
            ref.startsWith("lib:") && "$n.json" in dir(ctx).list().orEmpty() -> File(dir(ctx), "$n.json").readText()
            else -> null
        }?.let { TouchLayout.fromJson(JSONObject(it)) }?.also { if (ref.startsWith("preset:")) read[ref] = it }
    } catch (_: Exception) { null }

    /** The bundled pad (the same controls as the controller config editor lists) in the arrangement that suits this screen. */
    internal fun padRef(ctx: Context): String {
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") ctx.getSystemService(android.view.WindowManager::class.java).defaultDisplay.getRealMetrics(dm)
        val wide = load(ctx, WIDE) ?: return PAD
        return if (widePad(load(ctx, PAD) ?: return WIDE, wide, maxOf(dm.widthPixels, dm.heightPixels), minOf(dm.widthPixels, dm.heightPixels), ctx.resources.displayMetrics.density, gameInsets(ctx), OverlayPrefs.size(ctx))) WIDE else PAD
    }

    fun pad(ctx: Context) = load(ctx, padRef(ctx)) ?: TouchLayout.FALLBACK

    /**
     * The layout without any choice: keyboard + mouse, which nearly every PC game takes. A game the user gave a controller
     * config keeps the pad, because that config maps the pad's controls. [config] = the game's controller config ref.
     */
    fun autoRef(ctx: Context, shortcutId: String?, config: String = configRef(ctx, shortcutId)) =
        if (mapsPad(config) { ControllerLibrary.load(ctx, it) }) padRef(ctx) else KEYS

    private fun configRef(ctx: Context, shortcutId: String?) = shortcutId?.let { ControllerLibrary.assignment(ctx, it) } ?: ""

    /** The user chose [config]: it still exists and is no template with an exe list, which games get without being asked. */
    internal fun mapsPad(config: String, load: (String) -> ControllerConfig?) =
        config == "own" || config.isNotEmpty() && load(config)?.exe?.isEmpty() == true

    /** Safe-area insets the game screen will have in landscape, also when asked in portrait. Not known before Android 11: none. */
    private fun gameInsets(ctx: Context): Edges {
        if (android.os.Build.VERSION.SDK_INT < 30) return Edges()
        val m = ctx.getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics
        fun of(type: Int) = m.windowInsets.getInsetsIgnoringVisibility(type)
        val cut = of(android.view.WindowInsets.Type.displayCutout()); val nav = of(android.view.WindowInsets.Type.navigationBars())
        if (m.bounds.width() >= m.bounds.height())
            return Edges(maxOf(cut.left, nav.left).toFloat(), cut.top.toFloat(), maxOf(cut.right, nav.right).toFloat(), maxOf(cut.bottom, nav.bottom).toFloat())
        // Portrait: the cutout ends up at a side. So does a button bar on a phone; a gesture bar or a tablet's stays at the bottom.
        val sideBar = of(android.view.WindowInsets.Type.tappableElement()).bottom > 0 && ctx.resources.configuration.smallestScreenWidthDp < 600
        return Edges(cut.top.toFloat(), 0f, maxOf(cut.bottom, if (sideBar) nav.bottom else 0).toFloat(), if (sideBar) 0f else nav.bottom.toFloat())
    }

    /** [wide] can be drawn bigger than [pad] on a [w] x [h] px screen with insets [e] at the size the user set. */
    internal fun widePad(pad: TouchLayout, wide: TouchLayout, w: Int, h: Int, dp: Float, e: Edges, size: Float): Boolean {
        fun unit(l: TouchLayout) = TouchPlacement.place(l, w.toFloat(), h.toFloat(), dp, e, size).unit
        return unit(wide) > unit(pad) * 1.001f
    }

    /** Saves a user layout, a new one if [ref] is null or a template; returns its ref. Throws if it could not be written. */
    fun save(ctx: Context, ref: String?, l: TouchLayout): String {
        val id = ref?.takeIf { it.startsWith("lib:") }?.removePrefix("lib:") ?: ("t" + System.currentTimeMillis().toString(36))
        val f = File(dir(ctx), "$id.json")
        val tmp = File(f.path + ".tmp")
        tmp.writeText(l.toJson().toString(2))
        if (!tmp.renameTo(f)) throw IOException("cannot write ${f.name}")
        return "lib:$id"
    }

    /** Games (and the default) that used it go back to automatic. */
    fun delete(ctx: Context, ref: String) {
        if (!ref.startsWith("lib:")) return
        File(dir(ctx), ref.removePrefix("lib:") + ".json").delete()
        val p = prefs(ctx)
        p.edit().apply { p.all.forEach { (k, v) -> if (v == ref) remove(k) } }.apply()
    }

    fun copyName(ctx: Context, base: String) = copyName(base, all(ctx).map { it.layout.name }.toSet())

    /** Choices for a game ([shortcutId]) with controller config [config], or for the default of all games (null), as (ref, name). */
    fun options(ctx: Context, shortcutId: String?, config: String = configRef(ctx, shortcutId)): List<Pair<String, String>> = buildList {
        val auto = (if (shortcutId == null) "" else assignment(ctx, null)).ifEmpty { autoRef(ctx, shortcutId, config) }
        add("" to Lang.s(R.string.touch_automatic, load(ctx, auto)?.name))
        all(ctx).forEach { add(it.ref to it.layout.name) }
    }

    private fun key(shortcutId: String?) = if (shortcutId == null) "default" else "game_$shortcutId"

    /** The ref set for a game, or for all games ([shortcutId] null); "" = automatic, also if that layout is gone. */
    fun assignment(ctx: Context, shortcutId: String?): String = live(prefs(ctx).getString(key(shortcutId), null)) { load(ctx, it) }

    internal fun live(ref: String?, load: (String) -> TouchLayout?) = ref?.takeIf { load(it) != null } ?: ""

    /** Saving the user layout [ref] while editing it for [shortcutId] (null = no game) also changes it for other games. */
    fun shared(ctx: Context, ref: String, shortcutId: String?) = shared(prefs(ctx).all, ref, shortcutId)

    internal fun shared(assigned: Map<String, *>, ref: String, shortcutId: String?) =
        ref.startsWith("lib:") && assigned.any { (k, v) -> v == ref && (shortcutId == null || k != key(shortcutId)) }

    fun assign(ctx: Context, shortcutId: String?, ref: String) =
        prefs(ctx).edit().apply { if (ref.isEmpty()) remove(key(shortcutId)) else putString(key(shortcutId), ref) }.apply()

    /** Ref of the layout a game runs with. */
    fun resolveRef(ctx: Context, shortcutId: String?): String =
        (shortcutId?.let { assignment(ctx, it) } ?: "").ifEmpty { assignment(ctx, null) }.ifEmpty { autoRef(ctx, shortcutId) }

    fun resolve(ctx: Context, shortcutId: String?): TouchLayout = load(ctx, resolveRef(ctx, shortcutId)) ?: TouchLayout.FALLBACK
}
