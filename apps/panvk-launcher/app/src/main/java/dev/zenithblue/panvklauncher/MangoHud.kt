package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.File

/**
 * MangoHud (component "MangoHud", scripts/build-mangohud.sh): on/off plus every MangoHud.conf option, global and per game.
 * Saved in prefs "mangohud" (key "global", "game_<shortcut id>" = per-game override). At launch [env] writes the
 * MangoHud.conf and an implicit layer manifest pointing at the component's libMangoHud.so, and returns the env that
 * the imagefs Vulkan loader (libvulkan.so.1 in Wine's unix side) needs to load it.
 */
object MangoHudSettings {
    const val TYPE = "MangoHud"
    private const val LAYER = "VK_LAYER_MANGOHUD_overlay_panplay"
    /** imagefs ships this manifest without its library; disabled so the loader does not try to load it. */
    private const val STOCK_LAYER = "VK_LAYER_MANGOHUD_overlay_aarch64"

    /** The code and the file know [key], the user sees [label]. kind: b = switch, c = choice, n = number, t = text, k = colour (RRGGBB). */
    class Opt(val key: String, @param:StringRes val label: Int, val kind: Char = 'b', val def: String = "", val hint: String = "", val choices: List<String> = emptyList())

    private fun b(k: String, l: Int, on: Boolean = false) = Opt(k, l, 'b', if (on) "1" else "0")
    private fun n(k: String, l: Int, hint: String = "", def: String = "") = Opt(k, l, 'n', def, hint)
    private fun t(k: String, l: Int, hint: String = "") = Opt(k, l, 't', "", hint)
    private fun k(k: String, l: Int, hint: String) = Opt(k, l, 'k', "", hint)
    private fun c(k: String, l: Int, def: String, vararg ch: String) = Opt(k, l, 'c', def, "", ch.toList())

    /** The code asks [id], the user sees [title]. */
    class Group(val id: String, @param:StringRes val title: Int, val opts: List<Opt>)

    // Defaults follow MangoHud's own, except position: top-right, so it does not cover the DXVK HUD (top-left).
    val GROUPS: List<Group> = listOf(
        Group("layout", R.string.mangohud_group_layout, listOf(
            c("position", R.string.mangohud_position, "top-right", "top-left", "top-center", "top-right", "middle-left", "middle-right", "bottom-left", "bottom-center", "bottom-right"),
            n("offset_x", R.string.mangohud_offset_x, "0"), n("offset_y", R.string.mangohud_offset_y, "0"),
            n("width", R.string.mangohud_width, "0"), n("height", R.string.mangohud_height, "140"),
            n("table_columns", R.string.mangohud_table_columns, "3"), n("cellpadding_y", R.string.mangohud_cellpadding_y, "-0.085"),
            n("round_corners", R.string.mangohud_round_corners, "0"),
            t("preset", R.string.mangohud_preset, "-1"),
            b("full", R.string.mangohud_full, true), b("fps_only", R.string.mangohud_fps_only), b("legacy_layout", R.string.mangohud_legacy_layout, true),
            b("hud_no_margin", R.string.mangohud_hud_no_margin), b("hud_compact", R.string.mangohud_hud_compact), b("horizontal", R.string.mangohud_horizontal),
            b("horizontal_stretch", R.string.mangohud_horizontal_stretch, true), b("no_display", R.string.mangohud_no_display)
        )),
        Group("fps", R.string.overlay_fps, listOf(
            b("fps", R.string.overlay_fps, true), b("frame_count", R.string.mangohud_frame_count), b("show_fps_limit", R.string.mangohud_show_fps_limit),
            n("fps_sampling_period", R.string.mangohud_fps_sampling_period, "500"),
            b("fps_color_change", R.string.mangohud_fps_color_change), t("fps_value", R.string.mangohud_fps_value, "30,60"), t("fps_color", R.string.mangohud_fps_color, "B22222,FDFD09,39F900"),
            t("fps_text", R.string.mangohud_fps_text), t("fps_metrics", R.string.mangohud_fps_metrics, "avg,0.01"),
            t("fps_limit", R.string.mangohud_fps_limit, "0"), c("fps_limit_method", R.string.mangohud_fps_limit_method, "", "", "late", "early"),
            c("vsync", R.string.mangohud_vsync, "", "", "-1", "0", "1", "2", "3"),
            c("vulkan_present_mode", R.string.mangohud_vulkan_present_mode, "", "", "immediate", "mailbox", "fifo", "fifo_relaxed")
        )),
        Group("frametime", R.string.mangohud_frame_timing, listOf(
            b("frametime", R.string.mangohud_frametime, true), b("frame_timing", R.string.mangohud_frame_timing, true), b("frame_timing_detailed", R.string.mangohud_frame_timing_detailed),
            b("dynamic_frame_timing", R.string.mangohud_dynamic_frame_timing), b("histogram", R.string.mangohud_histogram),
            t("graphs", R.string.mangohud_graphs, "gpu_load,cpu_load,ram,vram"), b("throttling_status", R.string.mangohud_throttling_status),
            b("throttling_status_graph", R.string.mangohud_throttling_status_graph)
        )),
        Group("gpu", R.string.mangohud_gpu, listOf(
            b("gpu_stats", R.string.mangohud_gpu_stats, true), b("gpu_name", R.string.mangohud_gpu_name), b("vulkan_driver", R.string.mangohud_vulkan_driver), b("gpu_temp", R.string.mangohud_gpu_temp),
            b("gpu_junction_temp", R.string.mangohud_gpu_junction_temp), b("gpu_mem_temp", R.string.mangohud_gpu_mem_temp), b("gpu_core_clock", R.string.mangohud_gpu_core_clock),
            b("gpu_mem_clock", R.string.mangohud_gpu_mem_clock), b("gpu_power", R.string.mangohud_gpu_power), b("gpu_power_limit", R.string.mangohud_gpu_power_limit), b("gpu_fan", R.string.mangohud_gpu_fan),
            b("gpu_voltage", R.string.mangohud_gpu_voltage), b("gpu_efficiency", R.string.mangohud_gpu_efficiency), b("vram", R.string.mangohud_vram), b("proc_vram", R.string.mangohud_proc_vram),
            t("gpu_text", R.string.mangohud_gpu_text), b("gpu_load_change", R.string.mangohud_gpu_load_change), t("gpu_load_value", R.string.mangohud_gpu_load_value, "60,90"),
            t("gpu_load_color", R.string.mangohud_gpu_load_color, "39F900,FDFD09,B22222"), t("gpu_list", R.string.mangohud_gpu_list, "0,1"), t("pci_dev", R.string.mangohud_pci_dev, "0000:03:00.0")
        )),
        Group("cpu", R.string.mangohud_cpu, listOf(
            b("cpu_stats", R.string.mangohud_cpu_stats, true), b("cpu_temp", R.string.mangohud_cpu_temp), b("cpu_power", R.string.mangohud_cpu_power), b("cpu_mhz", R.string.mangohud_cpu_mhz),
            b("cpu_efficiency", R.string.mangohud_gpu_efficiency), b("core_load", R.string.mangohud_core_load), b("core_load_change", R.string.mangohud_core_load_change),
            b("core_bars", R.string.mangohud_core_bars), b("core_type", R.string.mangohud_core_type), t("cpu_text", R.string.mangohud_cpu_text), b("cpu_load_change", R.string.mangohud_gpu_load_change),
            t("cpu_load_value", R.string.mangohud_gpu_load_value, "60,90"), t("cpu_load_color", R.string.mangohud_gpu_load_color, "39F900,FDFD09,B22222")
        )),
        Group("memory", R.string.mangohud_group_memory, listOf(
            b("ram", R.string.mangohud_ram), b("swap", R.string.mangohud_swap), b("procmem", R.string.mangohud_procmem), b("procmem_shared", R.string.mangohud_procmem_shared),
            b("procmem_virt", R.string.mangohud_procmem_virt), b("io_read", R.string.mangohud_io_read), b("io_write", R.string.mangohud_io_write)
        )),
        Group("info", R.string.mangohud_group_info, listOf(
            b("time", R.string.mangohud_clock), b("time_no_label", R.string.mangohud_time_no_label), t("time_format", R.string.mangohud_time_format, "%T"), b("version", R.string.mangohud_own_version),
            b("engine_version", R.string.mangohud_engine_version), b("engine_short_names", R.string.mangohud_engine_short_names), b("wine", R.string.mangohud_wine),
            b("exec_name", R.string.mangohud_exec_name), b("arch", R.string.mangohud_arch), b("present_mode", R.string.mangohud_present_mode), b("resolution", R.string.mangohud_resolution),
            b("refresh_rate", R.string.mangohud_refresh_rate), b("display_server", R.string.mangohud_display_server), b("winesync", R.string.mangohud_winesync), b("hdr", R.string.mangohud_hdr),
            b("fsr", R.string.mangohud_fsr), b("hide_fsr_sharpness", R.string.mangohud_hide_fsr_sharpness), b("vkbasalt", R.string.mangohud_vkbasalt), b("gamemode", R.string.mangohud_gamemode),
            b("fex_stats", R.string.mangohud_fex_stats), b("debug", R.string.mangohud_debug), b("temp_fahrenheit", R.string.mangohud_temp_fahrenheit), b("flip_efficiency", R.string.mangohud_flip_efficiency),
            t("custom_text_center", R.string.mangohud_custom_text_center), t("custom_text", R.string.mangohud_custom_text), t("exec", R.string.mangohud_exec)
        )),
        Group("battery", R.string.mangohud_group_battery, listOf(
            b("battery", R.string.mangohud_battery), b("battery_icon", R.string.mangohud_battery_icon), b("battery_watt", R.string.mangohud_battery_watt), b("battery_time", R.string.mangohud_battery_time),
            t("device_battery", R.string.mangohud_device_battery, "gamepad,mouse"), b("device_battery_icon", R.string.mangohud_device_battery_icon),
            t("network", R.string.mangohud_network, "wlan0"), b("media_player", R.string.mangohud_media_player), t("media_player_name", R.string.mangohud_media_player_name),
            t("media_player_format", R.string.mangohud_media_player_format, "title,artist,album")
        )),
        Group("font", R.string.mangohud_group_font, listOf(
            n("font_size", R.string.mangohud_font_size, "24"), n("font_scale", R.string.mangohud_font_scale, "1.0"), n("font_size_text", R.string.mangohud_font_size_text, "24"),
            n("font_scale_media_player", R.string.mangohud_font_scale_media_player, "0.55"), b("no_small_font", R.string.mangohud_no_small_font),
            t("font_file", R.string.mangohud_font_file), t("font_file_text", R.string.mangohud_font_file_text), t("font_glyph_ranges", R.string.mangohud_font_glyph_ranges, "korean,chinese,japanese,cyrillic"),
            b("text_outline", R.string.mangohud_text_outline, true), k("text_outline_color", R.string.mangohud_text_outline_color, "000000"), n("text_outline_thickness", R.string.mangohud_text_outline_thickness, "1.5")
        )),
        Group("colours", R.string.mangohud_group_colours, listOf(
            n("background_alpha", R.string.mangohud_background_alpha, "0.5"), n("alpha", R.string.mangohud_alpha, "1.0"),
            k("background_color", R.string.mangohud_background_color, "020202"), k("text_color", R.string.mangohud_text_color, "FFFFFF"), k("gpu_color", R.string.mangohud_gpu, "2E9762"),
            k("cpu_color", R.string.mangohud_cpu, "2E97CB"), k("vram_color", R.string.mangohud_vram, "AD64C1"), k("ram_color", R.string.mangohud_ram, "C26693"), k("engine_color", R.string.mangohud_engine_color, "EB5B5B"),
            k("io_color", R.string.mangohud_io_color, "A491D3"), k("frametime_color", R.string.mangohud_frametime_color, "00FF00"), k("wine_color", R.string.mangohud_wine_color, "EB5B5B"),
            k("battery_color", R.string.mangohud_battery, "FF9078"), k("network_color", R.string.mangohud_network_color, "E07B85"), k("media_player_color", R.string.mangohud_media_player, "FFFFFF"),
            k("horizontal_separator_color", R.string.mangohud_horizontal_separator_color, "AD64C1")
        )),
        Group("filtering", R.string.mangohud_group_filtering, listOf(
            n("picmip", R.string.mangohud_picmip, "0"), n("af", R.string.mangohud_af, "0"),
            b("bicubic", R.string.mangohud_bicubic), b("trilinear", R.string.mangohud_trilinear), b("retro", R.string.mangohud_retro)
        )),
        Group("keys", R.string.mangohud_group_keys, listOf(
            t("toggle_hud", R.string.mangohud_toggle_hud, "Shift_R+F12"), t("toggle_hud_position", R.string.mangohud_toggle_hud_position, "Shift_R+F11"),
            t("toggle_preset", R.string.mangohud_toggle_preset, "Shift_R+F10"), t("toggle_fps_limit", R.string.mangohud_toggle_fps_limit, "Shift_L+F1"),
            t("toggle_logging", R.string.mangohud_toggle_logging, "Shift_L+F2"), t("reload_cfg", R.string.mangohud_reload_cfg, "Shift_L+F4"),
            t("reset_fps_metrics", R.string.mangohud_reset_fps_metrics, "Shift_R+F9"), t("upload_log", R.string.mangohud_upload_log, "Shift_L+F3")
        )),
        Group("logging", R.string.mangohud_group_logging, listOf(
            n("autostart_log", R.string.mangohud_autostart_log), n("log_duration", R.string.mangohud_log_duration), n("log_interval", R.string.mangohud_log_interval, "0"),
            t("output_folder", R.string.mangohud_output_folder), b("log_versioning", R.string.mangohud_log_versioning), n("permit_upload", R.string.mangohud_permit_upload, "0"),
            b("fcat", R.string.mangohud_fcat), n("fcat_overlay_width", R.string.mangohud_fcat_overlay_width, "24"), n("fcat_screen_edge", R.string.mangohud_fcat_screen_edge, "0"),
            t("blacklist", R.string.mangohud_blacklist, "pamac-manager,lutris")
        ))
    )
    private val ALL = GROUPS.flatMap { it.opts }

    /** What does more than show something: it changes the game, or writes files. */
    private val ACTS = GROUPS.filter { it.id in setOf("filtering", "logging") }.flatMap { it.opts }.map { it.key } +
        listOf("fps_limit", "fps_limit_method", "vsync", "vulkan_present_mode")

    /** Off means loaded but hidden, so that the game menu can show it. This costs no FPS (0.3 % measured with 224 FPS on a Mali-G57). */
    fun atStart(cfg: Cfg) = if (cfg.enabled) cfg else cfg.copy(values = cfg.values - ACTS.toSet() + ("no_display" to "1"))

    /** What draws a line of its own. MangoHud's fps_only makes the box as narrow as the number but still draws all of them into it. */
    private val LINES = GROUPS.filter { it.id in setOf("fps", "frametime", "gpu", "cpu", "memory", "info", "battery") }
        .flatMap { it.opts }.filter { it.kind == 'b' }.map { it.key } - "fps_color_change" +
        listOf("full", "preset", "fps_metrics", "graphs", "network", "custom_text_center", "custom_text", "exec")

    // Options with no data source inside an Android app (tested on Mali-G615 kbase, Android 14): shown greyed out.
    // The MangoHud build also forces the switches among them off (runtimes/mangohud/android-bionic.patch).
    val NOT_AVAILABLE: Map<String, Int> = buildMap {
        // GPU load and VRAM come from PanVK itself (PANVK_GPU_STATS, see env()); the rest has no source.
        listOf("gpu_temp", "gpu_junction_temp", "gpu_mem_temp", "gpu_core_clock", "gpu_mem_clock", "gpu_power",
            "gpu_power_limit", "gpu_fan", "gpu_voltage", "gpu_efficiency", "gpu_list", "pci_dev", "throttling_status",
            "throttling_status_graph").forEach { put(it, R.string.mangohud_na_gpu) }
        listOf("core_load", "core_load_change", "core_bars").forEach { put(it, R.string.mangohud_na_cpu_load) }
        listOf("cpu_power", "cpu_efficiency", "flip_efficiency").forEach { put(it, R.string.mangohud_na_cpu_power) }
        put("network", R.string.mangohud_na_network)
        listOf("media_player", "media_player_name", "media_player_format").forEach { put(it, R.string.mangohud_na_dbus) }
        listOf("device_battery", "device_battery_icon").forEach { put(it, R.string.mangohud_na_hid) }
        put("core_type", R.string.mangohud_na_core_type)
        put("display_server", R.string.mangohud_na_x_server)
        put("refresh_rate", R.string.mangohud_na_gamescope)
        put("fex_stats",R.string.mangohud_na_fex)
        listOf("toggle_hud", "toggle_hud_position", "toggle_preset", "toggle_fps_limit", "toggle_logging", "reload_cfg",
            "reset_fps_metrics", "upload_log").forEach { put(it, R.string.mangohud_na_keys) }
    }

    data class Cfg(val enabled: Boolean = false, val values: Map<String, String> = emptyMap()) {
        fun get(o: Opt) = values[o.key] ?: o.def
    }

    private fun prefs(c: Context) = c.getSharedPreferences("mangohud", Context.MODE_PRIVATE)
    private fun key(gameId: String?) = if (gameId.isNullOrEmpty()) "global" else "game_$gameId"

    /** Saved config: global (gameId null) or the game's override (null when the game uses the global one). */
    fun load(c: Context, gameId: String?): Cfg? = parse(stored(c, gameId)) ?: if (gameId.isNullOrEmpty()) Cfg() else null

    private fun stored(c: Context, gameId: String?) = prefs(c).getString(key(gameId), null)

    private fun parse(s: String?): Cfg? {
        if (s == null) return null
        return try {
            val j = JSONObject(s)
            val v = j.optJSONObject("values")
            Cfg(j.optBoolean("enabled", true), v?.keys()?.asSequence()?.associateWith { v.optString(it) } ?: emptyMap())
        } catch (_: Exception) { Cfg() }
    }

    fun save(c: Context, gameId: String?, cfg: Cfg) {
        prefs(c).edit().putString(key(gameId), toJson(cfg)).apply()
    }

    fun toJson(cfg: Cfg) = JSONObject().put("enabled", cfg.enabled).put("values", JSONObject(cfg.values)).toString()

    fun clear(c: Context, gameId: String) = prefs(c).edit().remove(key(gameId)).apply()

    fun effective(c: Context, gameId: String?): Cfg = effective(stored(c, null), stored(c, gameId))

    /** From the stored texts, null = never saved: the game's own, else the global one, else the default (off). */
    fun effective(global: String?, game: String?): Cfg = parse(game) ?: parse(global) ?: Cfg()

    /**
     * MangoHud.conf text. Switches that are off by default are only written when on (some are not 0/1 parsers). With "FPS only"
     * all other lines are off, whatever is stored for them.
     */
    fun confText(cfg: Cfg): String = buildString {
        val fpsOnly = cfg.values["fps_only"] == "1"
        append("# Written by PanPlay at launch (MangoHud page). Edits here are overwritten.\n")
        for (o in ALL) {
            val v = (if (fpsOnly && o.key in LINES) "" else cfg.get(o)).replace('\n', ' ').replace('\r', ' ').trim()
            val na = o.key in NOT_AVAILABLE
            when {
                na -> if (o.kind == 'b' && o.def == "1") append(o.key).append("=0\n")
                o.kind == 'b' -> when {
                    v == "1" -> append(o.key).append('\n')
                    o.def == "1" -> append(o.key).append("=0\n")
                }
                v.isNotEmpty() -> append(o.key).append('=').append(v).append('\n')
            }
        }
    }

    /**
     * MangoHud of the running session. It watches its config file (inotify) and takes a change over at once, for Vulkan and for
     * OpenGL, which Zink draws with Vulkan. The game gets no key for it, and what is stored stays.
     */
    class Live(private val conf: File, private val cfg: Cfg) {
        var shown by mutableStateOf(cfg.values["no_display"] != "1"); private set
        val gpuStats = File(conf.parentFile, GPU_STATS)
        var fpsOnly by mutableStateOf(false); private set // false: the stored settings

        fun set(shown: Boolean = this.shown, fpsOnly: Boolean = this.fpsOnly) {
            this.shown = shown; this.fpsOnly = fpsOnly
            fun s(on: Boolean) = if (on) "1" else "0"
            val more = if (fpsOnly) mapOf("fps_only" to "1") else emptyMap()
            // In place: a new file under the old name would end the watch.
            try { conf.writeText(confText(cfg.copy(values = cfg.values + more + ("no_display" to s(!shown))))) } catch (_: java.io.IOException) {}
        }
    }

    /** Here PanVK writes the GPU load, for MangoHud and for the overlay of the app. */
    private const val GPU_STATS = "gpu_stats"

    /** Null: the session runs without MangoHud. It can only be loaded at the start. */
    @Volatile var live: Live? = null

    /** Env for the Wine process; empty when the component is missing. DISABLE_MANGOHUD=1 in the variables of a game keeps it out. */
    fun env(c: Context, gameId: String?, containerDir: File): Map<String, String> {
        val cfg = atStart(effective(c, gameId))
        val lib = ContentManager.current(c, TYPE)?.let { File(it.dir, "lib/libMangoHud.so") }?.takeIf { it.isFile } ?: return emptyMap()
        val dir = File(containerDir, "mangohud").apply { mkdirs() }
        val layerDir = File(dir, "layer").apply { mkdirs() }
        val conf = File(dir, "MangoHud.conf")
        return try {
            conf.writeText(confText(cfg))
            File(layerDir, "MangoHud.panplay.json").writeText(JSONObject().put("file_format_version", "1.0.0").put("layer", JSONObject()
                .put("name", LAYER).put("type", "GLOBAL").put("api_version", "1.3.0").put("library_path", lib.absolutePath)
                .put("implementation_version", "1").put("description", "MangoHud overlay (PanPlay)")
                .put("functions", JSONObject().put("vkGetInstanceProcAddr", "overlay_GetInstanceProcAddr").put("vkGetDeviceProcAddr", "overlay_GetDeviceProcAddr"))
                .put("enable_environment", JSONObject().put("MANGOHUD", "1"))
                .put("disable_environment", JSONObject().put("DISABLE_MANGOHUD", "1"))).toString(2))
            startBatteryMirror(c, File(dir, "power_supply"))
            File(dir, GPU_STATS).delete() // of the last session: this driver may not write one
            live = Live(conf, cfg)
            mapOf(
                "MANGOHUD" to "1",
                "MANGOHUD_POWER_SUPPLY" to File(dir, "power_supply").absolutePath,
                // PanVK writes GPU load % (from its GPU timestamps) and VRAM used here; MangoHud reads it.
                "PANVK_GPU_STATS" to File(dir, GPU_STATS).absolutePath,
                "MANGOHUD_CONFIGFILE" to conf.absolutePath,
                "VK_ADD_IMPLICIT_LAYER_PATH" to layerDir.absolutePath,
                "VK_LOADER_LAYERS_DISABLE" to STOCK_LAYER
            )
        } catch (_: Exception) { emptyMap() }
    }

    @Volatile private var mirror: Thread? = null

    /**
     * Apps cannot read /sys/class/power_supply, so MangoHud's battery items read this mirror of BatteryManager
     * (sysfs units: %, µA, µV, µW, µAh), refreshed every second while Wine runs.
     */
    private fun startBatteryMirror(c: Context, root: File) {
        if (mirror?.isAlive == true) return
        val bat = File(root, "BAT0").apply { mkdirs() }
        val app = c.applicationContext
        mirror = Thread({
            val bm = app.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 15_000 || ContainerManager.isRunning()) {
                try {
                    val i = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
                    val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                    val ua = bm?.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Long.MIN_VALUE
                    val chargeUah = bm?.getLongProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) ?: Long.MIN_VALUE
                    val uv = (i?.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, 0) ?: 0) * 1000L
                    val status = when (i?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)) {
                        android.os.BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
                        android.os.BatteryManager.BATTERY_STATUS_FULL -> "Full"
                        android.os.BatteryManager.BATTERY_STATUS_DISCHARGING, android.os.BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Discharging"
                        else -> "Unknown"
                    }
                    fun put(n: String, v: Any) { val f = File(bat, "$n.tmp"); f.writeText("$v\n"); f.renameTo(File(bat, n)) }
                    if (pct in 0..100) put("capacity", pct)
                    put("status", status)
                    // Some devices report mA instead of µA: treat small magnitudes as mA.
                    val cur = if (ua == Long.MIN_VALUE || ua == 0L) null else if (kotlin.math.abs(ua) < 10_000) ua * 1000 else ua
                    if (cur != null && uv > 0) {
                        put("current_now", kotlin.math.abs(cur)); put("voltage_now", uv)
                        put("power_now", kotlin.math.abs(cur) * uv / 1_000_000)
                    }
                    if (chargeUah > 0 && pct in 1..100) { put("charge_now", chargeUah); put("charge_full", chargeUah * 100 / pct) }
                } catch (_: Throwable) {}
                try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
            }
        }, "mangohud-battery").apply { isDaemon = true; start() }
    }
}

/** Full-screen MangoHud page: global settings (gameId null) or one game's override. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MangoHudPage(gameId: String?, gameName: String?, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val perGame = !gameId.isNullOrEmpty()
    var own by remember { mutableStateOf(!perGame || MangoHudSettings.load(ctx, gameId) != null) }
    var cfg by remember { mutableStateOf(MangoHudSettings.effective(ctx, gameId)) }
    val installed = remember { ContentManager.current(ctx, MangoHudSettings.TYPE) != null }
    fun update(n: MangoHudSettings.Cfg) { cfg = n; MangoHudSettings.save(ctx, gameId, n) }

    FullScreenDialog(onDismiss) {
        GlassPage(bar = {
            TopAppBar(
                title = {
                    Column {
                        Text(Lang.s(R.string.settings_mangohud_title))
                        Text(if (perGame) Lang.s(R.string.common_for_game, gameName ?: gameId) else Lang.s(R.string.mangohud_global),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = Lang.s(R.string.common_back)) } },
                colors = glassBarColors()
            )
        }) {
            PageList {
                item {
                    MhCard {
                        if (perGame) MhSwitch(Lang.s(R.string.mangohud_own), Lang.s(R.string.mangohud_own_about), own) {
                            own = it
                            if (it) update(cfg) else { MangoHudSettings.clear(ctx, gameId!!); cfg = MangoHudSettings.effective(ctx, null) }
                        }
                        MhSwitch(Lang.s(R.string.settings_mangohud_title), Lang.s(R.string.mangohud_about), cfg.enabled, own) {
                            update(cfg.copy(enabled = it))
                        }
                        if (!installed) Text(Lang.s(R.string.mangohud_missing, Words(R.string.settings_title), Words(R.string.settings_tab_components)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = { update(MangoHudSettings.Cfg(cfg.enabled)) }, enabled = own, modifier = Modifier.heightIn(min = 48.dp)) { Text(Lang.s(R.string.mangohud_reset)) }
                    }
                }
                MangoHudSettings.GROUPS.forEach { g ->
                    item(key = g.id) { SectionTitle(Lang.s(g.title)) }
                    item(key = "${g.id}-card") {
                        MhCard {
                            g.opts.forEach { o -> MhOption(o, cfg.get(o), own) { v -> update(cfg.copy(values = cfg.values + (o.key to v))) } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MhCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun MhSwitch(title: String, subtitle: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Values of MangoHud that are words. The others are numbers and names of Vulkan. */
private val CHOICES = mapOf(
    "top-left" to R.string.mangohud_at_top_left,
    "top-center" to R.string.mangohud_at_top_center,
    "top-right" to R.string.mangohud_at_top_right,
    "middle-left" to R.string.mangohud_at_middle_left,
    "middle-right" to R.string.mangohud_at_middle_right,
    "bottom-left" to R.string.mangohud_at_bottom_left,
    "bottom-center" to R.string.mangohud_at_bottom_center,
    "bottom-right" to R.string.mangohud_at_bottom_right,
    "late" to R.string.mangohud_limit_late, "early" to R.string.mangohud_limit_early
)

@Composable
private fun MhOption(o: MangoHudSettings.Opt, value: String, editable: Boolean, onValue: (String) -> Unit) {
    val na = MangoHudSettings.NOT_AVAILABLE[o.key]
    val enabled = editable && na == null
    val label = Lang.s(o.label)
    val note = Lang.line(listOfNotNull(o.key + (if (o.kind == 'k') " (RRGGBB)" else ""), na?.let { Lang.s(it) }), " · ")
    when (o.kind) {
        'b' -> MhSwitch(label, note, value == "1" && na == null, enabled) { onValue(if (it) "1" else "0") }
        'c' -> DropdownField(label, o.choices.map { it to (CHOICES[it]?.let { id -> Lang.s(id) } ?: it.ifEmpty { Lang.s(R.string.common_default) }) }, value, onValue, enabled = enabled)
        else -> OutlinedTextField(
            value, onValue, enabled = enabled, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            placeholder = { if (o.hint.isNotEmpty()) Text(o.hint) },
            supportingText = { Text(note) }
        )
    }
}
