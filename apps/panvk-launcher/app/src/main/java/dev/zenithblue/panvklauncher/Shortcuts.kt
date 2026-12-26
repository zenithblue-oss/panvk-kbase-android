package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Game shortcut = files/shortcuts/<id>.json (+ <id>.png icon). Edited by the Games tab or
 * written directly over adb (tools/launch-shortcut.py --add); see docs/GAME-SHORTCUTS.md.
 * [icon]: "auto" = not extracted yet, "none" = no usable icon, else icon file name.
 */
data class Shortcut(
    val id: String,
    val name: String,
    val exe: String,
    val args: String = "",
    val env: Map<String, String> = emptyMap(), // DXVK_HUD here overrides the global DXVK HUD setting (DxvkHud)
    val arch: String = "auto", // auto | i386 | x86_64 | arm64ec | arm64
    val resolution: String = "", // "" = launcher default, else e.g. 1280x720
    val driver: String = "", // "" = launcher default, else Driver.id
    val fex: String = "", // "" = FexPresets.DEFAULT, else a FexPresets mode
    val fpsLimit: Int = 0, // 0 = off, else 1..1000 (FramePacer)
    val frameGen: Int = 0, // 0 = off, else 2..4 pictures for each real frame (FrameGen)
    val frameGenQuality: Int = 0, // 0 = what suits the GPU, else 1..3
    val audio: String = "", // "" = launcher default, else GameAudio.PULSE | ALSA | OFF
    val renderApi: String = RenderApi.AUTO, // RenderApi.AUTO | DXVK | VKD3D | WINED3D | OPENGL | VULKAN | CNC
    val present: String = "", // "" = global present path, else DisplayServer.PRESENT_DEFAULT | PRESENT_EGL
    val gpu: String = "", // "" = the global setting, else the GPU that the game is told: ShownGpu.cardOptions
    val gpuMemory: String = "", // "" = the global setting, else its memory: ShownGpu.memoryOptions
    val lastApi: String = "", // API the last run actually used (RenderApi.used), shown on the page Graphics of the game
    val components: Map<String, String> = emptyMap(), // component type -> version or ComponentChoice.OWN; absent = the global choice
    val needsMesa: Int = 0, // built-in tests only, never stored: first Mesa version whose driver can pass
    val icon: String = "auto",
    val created: Long = System.currentTimeMillis(),
    val lastPlayed: Long = 0,
    val playSec: Long = 0, // seconds of all runs since PanPlay 1.4.0, which was the first to count them
    val store: String = "", // "" = made by the user, else the store that installed the game (StoreInstall)
    val storeId: String = ""
)

/** Per-launch overrides threaded into ContainerManager.env() / runExe(). */
data class LaunchOptions(
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val driverId: String = "",
    val fexMode: String = "",
    val fpsLimit: Int = 0,
    val frameGen: Int = 0,
    val frameGenQuality: Int = 0,
    val audio: String = "",
    val renderApi: String = RenderApi.AUTO,
    val present: String = "",
    val gpu: String = "",
    val gpuMemory: String = "",
    val gameId: String = "", // shortcut id: per-game MangoHud settings
    val components: Map<String, String> = emptyMap(), // see Shortcut.components
    val signIn: Boolean = true, // false: start a game of Epic without its sign-in, or one of Steam without Steam
    val game: String = "" // the program of the game when another one starts it, see SteamStart: its settings are for this one
) {
    /** The FPS limit at the start, 0 = off: also for a game with a DXVK_FRAME_RATE of its own, whose user limits it that way. */
    val startLimit get() = fpsLimit.takeIf { it in 1..1000 && "DXVK_FRAME_RATE" !in env } ?: 0
}

/** FEX emulation presets, applied as FEX_* env on the Wine process (FEX also reads them in libwow64fex.dll). The names are stored in the
 * files of the games: never change them. What the user sees is [Box64Presets.label]. */
object FexPresets {
    const val DEFAULT = "Intermediate"
    val modes = listOf("Stability", "Compatibility", "Intermediate", "Performance", "Extreme", "Denuvo")
    fun resolve(m: String) = if (m in modes) m else DEFAULT

    fun hint(m: String) = when (resolve(m)) {
        "Stability" -> "Full TSO, no multiblock. Slowest, safest."
        "Compatibility" -> "Full TSO with multiblock."
        "Intermediate" -> "Default. Partial TSO; good for most games."
        "Performance" -> "TSO off. Fast; multithreaded games can crash."
        "Extreme" -> "TSO off plus fast timing. Best for old single-threaded games; multithreaded games can crash."
        else -> "Extreme plus full SMC checks and hidden hypervisor bit. For DRM titles; slower."
    }

    // TSO, VECTORTSO, MEMCPYSETTSO, HALFBARRIERTSO, X87REDUCEDPRECISION, MULTIBLOCK
    private val keys = listOf("TSOENABLED", "VECTORTSOENABLED", "MEMCPYSETTSOENABLED", "HALFBARRIERTSOENABLED", "X87REDUCEDPRECISION", "MULTIBLOCK")
    private val table = mapOf(
        "Stability" to "111100", "Compatibility" to "111101", "Intermediate" to "100111",
        "Performance" to "000011", "Extreme" to "000011", "Denuvo" to "000011"
    )

    fun env(m: String): Map<String, String> {
        val mode = resolve(m)
        val e = keys.zip(table.getValue(mode).toList()).associate { (k, v) -> "FEX_$k" to v.toString() }.toMutableMap()
        if (mode == "Extreme" || mode == "Denuvo") { e["FEX_SMALLTSCSCALE"] = "1"; e["FEX_VOLATILEMETADATA"] = "1" }
        if (mode == "Denuvo") { e["FEX_SMCCHECKS"] = "full"; e["FEX_HIDEHYPERVISORBIT"] = "1" }
        return e
    }
}

/**
 * Box64 (WowBox64, PE build of ptitSeb/box64) as the 32-bit WoW64 emulator instead of FEX. Stored in [Shortcut.fex]
 * as one of [modes]; anything else is a FEX preset. Applied as BOX64_* env (only the keys the WowBox64 build reads).
 */
object Box64Presets {
    val modes = listOf("Box64 Default", "Box64 Stability", "Box64 Performance")
    fun isBox(m: String) = m in modes

    // Per-exe default when the game has no saved choice. NFS Undercover (SecuROM self-modifying code) stalls forever
    // at "Compiling shaders" under FEX 2609.1 and 2610 (SMC re-translation loop) but runs on WowBox64.
    private val EXE_DEFAULT = mapOf("nfs.exe" to "Box64 Stability")
    /** [Shortcut.fex] if set, else the per-exe default, else "" (FEX default). */
    fun modeFor(s: Shortcut) = s.fex.ifEmpty { EXE_DEFAULT[java.io.File(s.exe).name.lowercase()] ?: "" }
    /** Mode shown/saved for a shortcut's [Shortcut.fex] value. */
    fun resolve(m: String) = if (isBox(m)) m else FexPresets.resolve(m)
    /** One of [modes] or of [FexPresets.modes] for the user. */
    fun label(m: String) = m
    /** "emulator" of a performance report, for the user. */
    fun emulatorText(stored: String) = if (stored.startsWith("FEX ")) "FEX " + label(stored.removePrefix("FEX ")) else label(stored)

    fun hint(m: String) = when (m) {
        "Box64 Stability" -> "Strong memory model, no big blocks, safe flags. Slowest, safest."
        "Box64 Performance" -> "Big blocks, fast NaN/rounding, relaxed flags. Fast; may crash or glitch."
        else -> "Box64 defaults. Good starting point; 32-bit games only."
    }

    fun env(m: String): Map<String, String> = when (m) {
        "Box64 Stability" -> mapOf(
            "BOX64_DYNAREC_STRONGMEM" to "2", "BOX64_DYNAREC_BIGBLOCK" to "0", "BOX64_DYNAREC_SAFEFLAGS" to "2",
            "BOX64_DYNAREC_CALLRET" to "0", "BOX64_DYNAREC_FASTNAN" to "0", "BOX64_DYNAREC_FASTROUND" to "0",
            "BOX64_DYNAREC_X87DOUBLE" to "1", "BOX64_DYNAREC_WEAKBARRIER" to "0"
        )
        "Box64 Performance" -> mapOf(
            "BOX64_DYNAREC_STRONGMEM" to "0", "BOX64_DYNAREC_BIGBLOCK" to "3", "BOX64_DYNAREC_SAFEFLAGS" to "0",
            "BOX64_DYNAREC_CALLRET" to "1", "BOX64_DYNAREC_FASTNAN" to "1", "BOX64_DYNAREC_FASTROUND" to "1",
            "BOX64_DYNAREC_FORWARD" to "1024", "BOX64_DYNAREC_WEAKBARRIER" to "2"
        )
        else -> emptyMap()
    }
}

/** Intent extra consumed by MainActivity (debug builds only): shortcut id or name. */
const val EXTRA_LAUNCH_SHORTCUT = "dev.zenithblue.panvklauncher.LAUNCH_SHORTCUT"

/** Pending launch request from an intent; consumed by LauncherApp. */
object ShortcutRequests {
    val pending = mutableStateOf<String?>(null)

    fun fromIntent(ctx: Context, intent: android.content.Intent?) {
        val v = intent?.getStringExtra(EXTRA_LAUNCH_SHORTCUT) ?: return
        // Exported activity: only honour the extra in debuggable builds.
        if ((ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        pending.value = v
    }
}

object ShortcutStore {
    private fun dir(ctx: Context) = File(ctx.filesDir, "shortcuts").apply { mkdirs() }
    fun iconFile(ctx: Context, s: Shortcut): File? = iconName(s)?.let { File(dir(ctx), it) }?.takeIf { it.isFile }

    /** The icon of the program, or null if it has none, or if the program is Steam that only starts the game: that icon is Steam's. */
    internal fun iconName(s: Shortcut): String? = s.icon.takeIf { it != "auto" && it != "none" && !SteamGames.throughSteam(s) }

    fun newId() = "g" + UUID.randomUUID().toString().replace("-", "").take(8)

    /** Writes [s] into [into], the stored file: fields that this app version does not know stay as they are. */
    fun toJson(s: Shortcut, into: JSONObject = JSONObject()) = into.apply {
        put("id", s.id); put("name", s.name); put("exe", s.exe); put("args", s.args)
        put("env", JSONObject(s.env)); put("arch", s.arch); put("resolution", s.resolution)
        put("driver", s.driver); put("fex", s.fex); put("fpsLimit", s.fpsLimit); put("frameGen", s.frameGen); put("frameGenQuality", s.frameGenQuality); put("audio", s.audio); put("renderApi", s.renderApi); put("present", s.present);put("lastApi", s.lastApi); put("icon", s.icon); put("created", s.created)
        put("lastPlayed", s.lastPlayed); put("playSec", s.playSec); put("hudV", 1)
        put("gpu", s.gpu); put("gpuMemory", s.gpuMemory)
        if (s.components.isEmpty()) remove("components") else put("components", JSONObject(s.components))
        if (s.store.isEmpty()) { remove("store"); remove("storeId") } else { put("store", s.store); put("storeId", s.storeId) }
    }

    private fun strings(o: JSONObject?): MutableMap<String, String> =
        mutableMapOf<String, String>().apply { o?.keys()?.forEach { put(it, o.optString(it)) } }

    fun fromJson(j: JSONObject): Shortcut {
        val env = strings(j.optJSONObject("env"))
        // Before hudV 1 every game was saved with DXVK_HUD=full (ignored at launch): drop it so the global HUD setting applies.
        if (!j.has("hudV") && env["DXVK_HUD"] == "full") env.remove("DXVK_HUD")
        return Shortcut(
            id = j.getString("id"), name = j.optString("name", j.getString("id")),
            exe = j.getString("exe"), args = j.optString("args", ""), env = env,
            arch = j.optString("arch", "auto"), resolution = j.optString("resolution", ""),
            driver = j.optString("driver", ""), fex = j.optString("fex", ""), fpsLimit = j.optInt("fpsLimit", 0).takeIf { it in 1..1000 } ?: 0,
            frameGen = j.optInt("frameGen", 0).takeIf { it in 2..4 } ?: 0,
            frameGenQuality = j.optInt("frameGenQuality", 0).takeIf { it in 1..3 } ?: 0,
            audio = j.optString("audio", "").takeIf { a -> GameAudio.drivers.any { it.first == a } } ?: "", renderApi = RenderApi.norm(j.optString("renderApi", RenderApi.AUTO)), present = j.optString("present", ""), lastApi = j.optString("lastApi", ""),
            gpu = ShownGpu.norm(ShownGpu.cardOptions, j.optString("gpu", "")), gpuMemory = ShownGpu.norm(ShownGpu.memoryOptions, j.optString("gpuMemory", "")),
            components = strings(j.optJSONObject("components")).filterValues { it.isNotEmpty() },
            icon = j.optString("icon", "auto"),
            created = j.optLong("created", 0), lastPlayed = j.optLong("lastPlayed", 0), playSec = j.optLong("playSec", 0),
            store = j.optString("store", ""), storeId = j.optString("storeId", "")
        )
    }

    fun list(ctx: Context): List<Shortcut> =
        (dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { f -> try { fromJson(JSONObject(f.readText())) } catch (_: Exception) { null } }
            .sortedBy { it.name.lowercase() }

    /** Match by exact id, else case-insensitive name, else unique name prefix. Includes built-in tests. */
    fun find(ctx: Context, key: String): Shortcut? {
        val all = list(ctx) + BuiltinTests.list(ctx)
        all.firstOrNull { it.id == key }?.let { return it }
        all.firstOrNull { it.name.equals(key, true) }?.let { return it }
        return all.filter { it.name.startsWith(key, true) }.singleOrNull()
    }

    fun save(ctx: Context, s: Shortcut) {
        if (BuiltinTests.isBuiltin(s)) return BuiltinTests.saveChoices(ctx, s)
        val f = File(dir(ctx), "${s.id}.json")
        val tmp = File(dir(ctx), "${s.id}.json.tmp")
        val old = try { JSONObject(f.readText()) } catch (_: Exception) { JSONObject() }
        tmp.writeText(toJson(s, old).toString(2))
        tmp.renameTo(f)
    }

    fun delete(ctx: Context, s: Shortcut) {
        File(dir(ctx), "${s.id}.json").delete()
        File(dir(ctx), "${s.id}.png").delete()
        ControllerConfig.file(ctx, s.id).delete()
        TouchLayouts.assign(ctx, s.id, "")
    }

    /** Without the store: the copy belongs to the user, so uninstalling the game does not delete it. */
    internal fun copyOf(s: Shortcut, id: String, icon: String) = s.copy(
        id = id, name = s.name + " (copy)", icon = icon, created = System.currentTimeMillis(), lastPlayed = 0, playSec = 0, store = "", storeId = ""
    )

    fun duplicate(ctx: Context, s: Shortcut): Shortcut {
        val id = newId()
        var icon = s.icon
        iconFile(ctx, s)?.let { src ->
            val dst = File(dir(ctx), "$id.png")
            src.copyTo(dst, overwrite = true)
            icon = dst.name
        }
        ControllerConfig.file(ctx, s.id).takeIf { it.isFile }?.copyTo(ControllerConfig.file(ctx, id), overwrite = true)
        TouchLayouts.assign(ctx, id, TouchLayouts.assignment(ctx, s.id))
        File(dir(ctx), "${s.id}.json").takeIf { it.isFile }?.copyTo(File(dir(ctx), "$id.json")) // save() keeps the unknown fields
        val copy = copyOf(s, id, icon)
        save(ctx, copy)
        return copy
    }

    /** Fill in arch / icon for shortcuts created without them (CLI). Returns updated shortcut. */
    fun ensureMeta(ctx: Context, s: Shortcut): Shortcut {
        var n = s
        val exe = resolveExe(ctx, s.exe, s.components)
        if (n.arch == "auto") PeInfo.arch(exe)?.let { n = n.copy(arch = it) }
        if (n.icon == "auto") {
            val png = PeInfo.iconPng(exe)
            n = if (png != null) {
                File(dir(ctx), "${n.id}.png").writeBytes(png)
                n.copy(icon = "${n.id}.png")
            } else n.copy(icon = "none")
        }
        if (n != s) save(ctx, n)
        return n
    }

    /** exe may be an Android path or a path on C:. Then the prefix of the Proton that [game] chooses comes first, and the original one second. */
    fun resolveExe(ctx: Context, exe: String, game: Map<String, String> = emptyMap()): String {
        val m = Regex("^([A-Za-z]):[\\\\/](.*)$").matchEntire(exe)
        val p = if (m == null || !m.groupValues[1].equals("c", true)) exe
        else ContainerManager.prefixesOf(ctx, game).map { File(it, ".wine/drive_c/" + m.groupValues[2].replace('\\', '/')) }
            .let { l -> (l.firstOrNull { it.exists() } ?: l.last()).path }
        return findExeIn(p) ?: p
    }

    private val NOT_GAME = Regex("(?i)unins|setup|install|redist|vcredist|dxsetup|crash|report|updater|dotnet|handler|config")

    /**
     * Zip/installer extracts often nest the game twice (Game/Game/Game.exe, outer copy without the data dirs).
     * Among the exe and its same-named copies in direct subfolders, the one in the fullest folder has the game data.
     * Burnout Paradise otherwise spins forever on a missing VEHICLES/VEHICLELIST.BUNDLE (a tiny T2B/ copy also exists).
     */
    fun preferInner(exe: File): File {
        val copies = exe.parentFile?.listFiles { f -> f.isDirectory }
            ?.mapNotNull { d -> d.listFiles { f -> f.isFile && f.name.equals(exe.name, true) }?.firstOrNull() } ?: emptyList()
        return (copies + exe).maxByOrNull { it.parentFile?.list()?.size ?: 0 } ?: exe
    }

    /** [path] is a game folder: pick its main exe (name closest to the folder's, else largest; depth 2). Else null. */
    fun findExeIn(path: String): String? {
        val dir = File(path)
        if (!dir.isDirectory) return null
        val exes = dir.walkTopDown().maxDepth(2)
            .filter { it.isFile && it.name.endsWith(".exe", true) && !NOT_GAME.containsMatchIn(it.name) }.toList()
        val key = dir.name.lowercase().filter { it.isLetterOrDigit() }
        return exes.minWithOrNull(compareBy<File>(
            { it.parentFile != dir },
            { !(key.isNotEmpty() && (it.nameWithoutExtension.lowercase().filter { c -> c.isLetterOrDigit() }.let { n -> key.startsWith(n) || n.startsWith(key) })) },
            { -it.length() }))?.let { preferInner(it).path }
    }

    fun launchOptions(ctx: Context, s: Shortcut) = LaunchOptions(
        args = splitArgs(s.args), env = s.env, driverId = s.driver, fexMode = Box64Presets.modeFor(s), fpsLimit = s.fpsLimit, frameGen = s.frameGen, frameGenQuality = s.frameGenQuality,
        audio = s.audio, renderApi = RenderApi.norm(s.renderApi), present = s.present, gpu = s.gpu, gpuMemory = s.gpuMemory, gameId = s.id, components = s.components
    )

    /** Whitespace split honouring "double quotes". */
    fun splitArgs(s: String): List<String> =
        Regex("\"([^\"]*)\"|(\\S+)").findAll(s).map { it.groups[1]?.value ?: it.groups[2]!!.value }.toList()

    /** "KEY=VALUE" per line (blank / # lines ignored) <-> map. */
    fun parseEnv(text: String): Map<String, String> = text.lines().map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") && it.contains('=') }
        .associate { it.substringBefore('=').trim() to it.substringAfter('=') }
        .filterKeys { it.isNotEmpty() }

    fun envText(env: Map<String, String>) = env.entries.joinToString("\n") { "${it.key}=${it.value}" }
}

/** Minimal PE reader: machine type and first icon (PNG or DIB entry) from the resource section. */
object PeInfo {
    private class Pe(val f: RandomAccessFile) {
        fun u16(o: Long): Int { f.seek(o); return f.read() or (f.read() shl 8) }
        fun u32(o: Long): Long { f.seek(o); var v = 0L; for (i in 0 until 4) v = v or (f.read().toLong() shl (8 * i)); return v }
        fun bytes(o: Long, n: Int): ByteArray { f.seek(o); val b = ByteArray(n); f.readFully(b); return b }
        val peOff = u32(0x3C)
        val machine = u16(peOff + 4)
        val nSec = u16(peOff + 6)
        val optOff = peOff + 24
        val plus = u16(optOff) == 0x20b
        val secOff = optOff + u16(peOff + 20)
        fun rvaToOff(rva: Long): Long {
            for (i in 0 until nSec) {
                val s = secOff + i * 40L
                val va = u32(s + 12); val raw = u32(s + 20)
                val size = maxOf(u32(s + 8), u32(s + 16))
                if (rva >= va && rva < va + size) return raw + (rva - va)
            }
            return -1
        }
    }

    fun arch(path: String): String? = try {
        RandomAccessFile(path, "r").use { f ->
            val pe = Pe(f)
            if (pe.u32(pe.peOff) != 0x4550L) null
            else when (pe.machine) {
                0x14c -> "i386"; 0xA641 -> "arm64ec"; 0xAA64 -> "arm64"
                // ARM64EC images carry the AMD64 machine id; they differ by a non-null CHPEMetadataPointer
                // (load config dir, offset 200).
                0x8664 -> {
                    val lc = pe.rvaToOff(pe.u32(pe.optOff + 112 + 10 * 8L))
                    if (lc > 0 && pe.u32(lc) >= 208 && (pe.u32(lc + 200) != 0L || pe.u32(lc + 204) != 0L)) "arm64ec" else "x86_64"
                }
                else -> null
            }
        }
    } catch (_: Throwable) { null }

    /** Names of the sections (empty when unreadable). */
    fun sections(path: String): List<String> = try {
        RandomAccessFile(path, "r").use { f -> Pe(f).run { List(nSec) { String(bytes(secOff + it * 40L, 8)).trimEnd('\u0000') } } }
    } catch (_: Throwable) { emptyList() }

    /** Lower-case DLL names the PE statically imports (empty when unreadable). */
    fun imports(path: String): Set<String> = try {
        RandomAccessFile(path, "r").use { f ->
            val pe = Pe(f)
            val rva = pe.u32(pe.optOff + (if (pe.plus) 112 else 96) + 8)
            var d = pe.rvaToOff(rva)
            val out = mutableSetOf<String>()
            while (d > 0 && out.size < 200) {
                if (pe.u32(d + 12) == 0L) break
                val n = pe.rvaToOff(pe.u32(d + 12))
                if (n < 0) break
                f.seek(n)
                val sb = StringBuilder()
                while (sb.length < 64) { val c = f.read(); if (c <= 0) break; sb.append(c.toChar()) }
                out.add(sb.toString().lowercase())
                d += 20
            }
            out
        }
    } catch (_: Throwable) { emptySet() }

    fun iconPng(path: String): ByteArray? = try {
        RandomAccessFile(path, "r").use { f -> extract(Pe(f)) }
    } catch (_: Throwable) { null }

    // Resource directory node at [dir]; returns (id, offsetField) entries.
    private fun entries(pe: Pe, dir: Long): List<Pair<Long, Long>> {
        val n = pe.u16(dir + 12) + pe.u16(dir + 14)
        return (0 until n).map { pe.u32(dir + 16 + it * 8L) to pe.u32(dir + 20 + it * 8L) }
    }

    /** Follow first child down to a data entry; returns bytes. [id]=null: first entry. */
    private fun leaf(pe: Pe, root: Long, rsrcRva: Long, node: Long, id: Long?): ByteArray? {
        var cur = node
        var want = id
        repeat(3) {
            val e = entries(pe, cur).let { l -> if (want != null) l.firstOrNull { it.first == want } else l.firstOrNull() } ?: return null
            want = null
            if (e.second and 0x80000000L != 0L) cur = root + (e.second and 0x7fffffffL)
            else {
                val d = root + e.second
                val off = pe.rvaToOff(pe.u32(d)); val size = pe.u32(d + 4).toInt()
                if (off < 0 || size <= 0 || size > 4_000_000) return null
                return pe.bytes(off, size)
            }
        }
        return null
    }

    private fun typeDir(pe: Pe, root: Long, type: Long): Long? =
        entries(pe, root).firstOrNull { it.first == type && it.second and 0x80000000L != 0L }
            ?.let { root + (it.second and 0x7fffffffL) }

    private fun extract(pe: Pe): ByteArray? {
        if (pe.u32(pe.peOff) != 0x4550L) return null
        val rsrcRva = pe.u32(pe.optOff + (if (pe.plus) 112 else 96) + 16)
        if (rsrcRva == 0L) return null
        val root = pe.rvaToOff(rsrcRva)
        if (root < 0) return null
        val grpDir = typeDir(pe, root, 14) ?: return null
        val grp = leaf(pe, root, rsrcRva, grpDir, null) ?: return null
        val count = (grp[4].toInt() and 0xff) or ((grp[5].toInt() and 0xff) shl 8)
        var best: Triple<Int, Int, Long>? = null // (score, w, id)
        for (i in 0 until count) {
            val o = 6 + i * 14
            if (o + 14 > grp.size) break
            val w = (grp[o].toInt() and 0xff).let { if (it == 0) 256 else it }
            val bpp = (grp[o + 6].toInt() and 0xff) or ((grp[o + 7].toInt() and 0xff) shl 8)
            val id = ((grp[o + 12].toInt() and 0xff) or ((grp[o + 13].toInt() and 0xff) shl 8)).toLong()
            // prefer <=128 px (cheap), then higher bpp
            val score = (if (w <= 128) w else 128 - w / 4) * 64 + bpp
            if (best == null || score > best.first) best = Triple(score, w, id)
        }
        val icoDir = typeDir(pe, root, 3) ?: return null
        val data = leaf(pe, root, rsrcRva, icoDir, best?.third ?: return null) ?: return null
        return toPng(data)
    }

    private fun toPng(d: ByteArray): ByteArray? {
        if (d.size > 8 && d[1] == 'P'.code.toByte() && d[2] == 'N'.code.toByte()) return d
        fun i32(o: Int) = (d[o].toInt() and 0xff) or ((d[o + 1].toInt() and 0xff) shl 8) or
            ((d[o + 2].toInt() and 0xff) shl 16) or ((d[o + 3].toInt() and 0xff) shl 24)
        val hdr = i32(0); val w = i32(4); val h = i32(8) / 2
        val bpp = (d[14].toInt() and 0xff) or ((d[15].toInt() and 0xff) shl 8)
        if (w <= 0 || h <= 0 || w > 512 || h > 512 || i32(16) != 0) return null
        val nPal = if (bpp <= 8) (i32(32).takeIf { it > 0 } ?: (1 shl bpp)) else 0
        val palOff = hdr
        val pixOff = hdr + nPal * 4
        val stride = ((w * bpp + 31) / 32) * 4
        val maskOff = pixOff + stride * h
        val mStride = ((w + 31) / 32) * 4
        val px = IntArray(w * h)
        var anyAlpha = false
        for (y in 0 until h) {
            val row = pixOff + (h - 1 - y) * stride
            for (x in 0 until w) {
                val argb = when (bpp) {
                    32 -> { val o = row + x * 4; (i32(o)).also { if (it ushr 24 != 0) anyAlpha = true } }
                    24 -> { val o = row + x * 3; (0xff shl 24) or ((d[o + 2].toInt() and 0xff) shl 16) or ((d[o + 1].toInt() and 0xff) shl 8) or (d[o].toInt() and 0xff) }
                    8, 4, 1 -> {
                        val bit = x * bpp
                        val b = d[row + bit / 8].toInt() and 0xff
                        val idx = (b shr (8 - bpp - bit % 8)) and ((1 shl bpp) - 1)
                        (0xff shl 24) or (i32(palOff + idx * 4) and 0xffffff)
                    }
                    else -> return null
                }
                px[y * w + x] = argb
            }
        }
        if (bpp != 32 || !anyAlpha) {
            for (y in 0 until h) {
                val row = maskOff + (h - 1 - y) * mStride
                if (row + mStride > d.size) break
                for (x in 0 until w) {
                    val masked = (d[row + x / 8].toInt() shr (7 - x % 8)) and 1
                    px[y * w + x] = if (masked == 1) 0 else px[y * w + x] or (0xff shl 24)
                }
            }
        }
        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
}

/**
 * One built-in test: a folder in the folder of its DirectX version [dx], with one variant per CPU type. [api] is part of the shortcut ids, which the
 * game loop and the saved choices use, and [label] of the names in the session logs: do not change them.
 */
class BuiltinTest(
    /** [label] is the name of the shortcut: in session folders, reports and for finding it. The same in every language. */
    val api: String, val dx: Int, val label: String, val exe: String, val arg: String,
    /** One sentence for the folder. */
    val about: String,
    /** First Mesa version whose PanVK has what the test needs (feature levels 12_0 and 12_1), 0 = any. */
    val needsMesa: Int = 0
) {
    /** Name on the screen, where the folder around it already says the version. */
    val title get() = label.removePrefix("D3D$dx · ").removeSuffix(" · D3D$dx")
}

/** Own test programs (built from tests/dxcube.c) shipped in assets/builtin; read-only shortcuts, never stored in files/shortcuts. */
object BuiltinTests {
    private val ARCHES = listOf(Triple("i686", "i386", "x86"), Triple("x86_64", "x86_64", "x64"), Triple("arm64ec", "arm64ec", "ARM64EC"))
    // To add a test, add one entry here and put <exe>-<i686|x86_64|arm64ec>.exe in assets/builtin. A variant without its exe is
    // left out, and so is a test without any variant. The folders show the tests in this order. The shortcut name is the label with " · <arch>" appended.
    // D3D12 (vkd3d-proton, 64-bit only, so no i686 exe): the Microsoft D3D12 Multithreading sample (SquidRoom
    // scene; SquidRoom.bin and the two .cso files sit next to the exe) and vkd3d-proton's gears demo. Sources,
    // patches and build scripts: tests/dx12. Both print "DX12: Present frame=", "DX12: fps=", "DX12: PASS|FAIL".
    // Feature levels (tests/dfl, own code): D3D12 11_0-12_2 and D3D11 10_0-11_1, every level by default
    // (D3DFL_LEVEL picks one); they print "D3DFL: feature ...", "D3DFL: level ...", "D3DFL: PASS|FAIL|UNSUPPORTED|DONE".
    val TESTS = listOf(
        BuiltinTest("d3d8", 8, "Cube · D3D8", "dxcube8", "", "Four turning blocks drawn with Direct3D 8, as a quick check that a picture appears."),
        BuiltinTest("d3d8scene", 8, "D3D8 · 3D scene", "d3d8scene", "", "Checks 36 features of Direct3D 8, from fixed lighting to pixel shader 1.4. \"Known\" is a known limit of the driver."),
        BuiltinTest("d3d9", 9, "Cube · D3D9", "dxcube", "d3d9", "Four turning blocks drawn with Direct3D 9, as a quick check that a picture appears."),
        BuiltinTest("d3d9scene", 9, "D3D9 · 3D scene", "d3d9scene", "", "Checks 37 features of Direct3D 9, with shader models 2 and 3. \"Known\" is a known limit of the driver."),
        BuiltinTest("d3d10", 10, "Cube · D3D10", "dxcube", "d3d10", "Four turning blocks drawn with Direct3D 10, as a quick check that a picture appears."),
        BuiltinTest("d3d10scene", 10, "D3D10 · 3D scene", "d3d10scene", "", "Checks 46 features of Direct3D 10 and 10.1, with geometry shaders and stream output. \"Known\" is a known limit of the driver."),
        BuiltinTest("d3d11", 11, "Cube · D3D11", "dxcube", "d3d11", "Four turning blocks drawn with Direct3D 11, as a quick check that a picture appears."),
        BuiltinTest("d3d11scene", 11, "D3D11 · 3D scene", "d3d11scene", "", "Checks 50 features of Direct3D 11 and 11.1, with tessellation and compute shaders. \"Known\" is a known limit of the driver."),
        BuiltinTest("d3d11fl", 11, "D3D11 · Feature levels", "d3d11fl", "", "Checks the features of Direct3D 11 levels 10_0 to 11_1, one level after the other."),
        BuiltinTest("d3d12", 12, "D3D12 · SquidRoom", "d3d12-multithreading", "", "Microsoft's sample of a room with textures and shadows, drawn by several CPU threads."),
        BuiltinTest("d3d12gears", 12, "D3D12 · Gears", "vkd3d-gears", "", "Three turning gears. Starts fast, so it is a good first check of Direct3D 12."),
        BuiltinTest("d3d12fl", 12, "D3D12 · Feature levels", "d3d12fl", "", "Checks the features of Direct3D 12 levels 11_0 to 12_2, one level after the other."),
        BuiltinTest("d3d12tiled", 12, "D3D12 · Reserved resources (12_0)", "d3d12-reserved-resources", "", "Microsoft's sample of a texture that is only partly in memory.", 27),
        BuiltinTest("vkd3dtiled", 12, "D3D12 · Tiled tests (12_0)", "vkd3d-tests", "tiled", "vkd3d-proton's own checks of tiled resources. Shows no picture.", 27),
        BuiltinTest("fl12_0", 12, "D3D12 · 3D island, tiled (12_0)", "fl12-3d", "12_0", "An island with one very large texture, loaded in tiles as the camera moves.", 27),
        // Its exe is a download, see BindlessTest.shortcut.
        BuiltinTest(BINDLESS, 12, BindlessTest.NAME, "", "", "The Sponza scene with bindless textures. An optional download.", 27),
        BuiltinTest("vkd3drov", 12, "D3D12 · ROV tests (12_1)", "vkd3d-tests", "rov", "vkd3d-proton's own checks of rasterizer ordered views. Shows no picture.", 27),
        BuiltinTest("vkd3dcons", 12, "D3D12 · Conservative raster tests (12_1)", "vkd3d-tests", "conservative", "vkd3d-proton's own checks of conservative rasterization. Shows no picture.", 27),
        BuiltinTest("fl12_1", 12, "D3D12 · 3D glass and voxels (12_1)", "fl12-3d", "12_1", "Overlapping glass with rasterizer ordered views, and a knot made of voxels with conservative rasterization.", 27),
        BuiltinTest("fl12_2", 12, "D3D12 · 3D Ultimate test (12_2)", "fl12-3d", "12_2", "Mesh shaders, ray tracing, variable rate shading and sampler feedback in one scene.")
    )
    const val BINDLESS = "bindless"

    /** The table entry of a built-in shortcut. */
    fun test(s: Shortcut) = TESTS.first { it.api == s.id.split('-')[1] }

    /** One folder per test, with its variants from [all]. Bindless is there without a variant too: its folder has the download. */
    fun folders(all: List<Shortcut>): List<Pair<BuiltinTest, List<Shortcut>>> =
        TESTS.map { t -> t to all.filter { test(it) === t } }.filter { (t, variants) -> variants.isNotEmpty() || t.api == BINDLESS }

    /** The same folders by DirectX version. */
    fun versions(all: List<Shortcut>) = folders(all).groupBy { it.first.dx }

    /** Name of a variant inside its folder. */
    fun variantName(s: Shortcut) = when (s.arch) { "i386" -> "32-bit"; "x86_64" -> "64-bit (x86-64)"; else -> "ARM64EC" }

    private val RESULT = Regex("^\\w+: (?:PASS|FAIL) .*", RegexOption.MULTILINE)

    /**
     * "43 passed, 1 failed, 2 known, 3 not offered" from the last result line in the log of a test with several checks:
     * "<WORD>: PASS|FAIL ... pass=43 fail=1 known=2 not_offered=3 ...". A test that hangs or loses the device prints only
     * "<WORD>: FAIL ... reason=hang during=...": "Failed: hang during=...". Null without such a line.
     */
    fun checks(log: String): String? {
        val line = RESULT.findAll(log).lastOrNull()?.value ?: return null
        fun n(key: String) = Regex(" $key=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull()
        val pass = n("pass"); val fail = n("fail"); val known = n("known") ?: 0; val missing = n("not_offered") ?: 0
        if (pass == null || fail == null) return line.substringAfter(" reason=", "").ifEmpty { null }?.let { "Failed: $it" }
        return listOfNotNull(
            "$pass passed", "$fail failed".takeIf { fail > 0 },
            "$known known".takeIf { known > 0 },
            "$missing not offered".takeIf { missing > 0 }
        ).joinToString()
    }

    /** Exit reason of a test that ran to its end and exits with 1 because of failed checks. Null when [checks] has no such number. */
    fun finished(checks: String?): String? = Regex("(\\d+) failed").find(checks ?: "")?.groupValues?.get(1)
        ?.let { "Finished, $it ${if (it == "1") "check" else "checks"} failed" }

    private val CHECKS = Regex("\\d+ passed(?:, \\d+ (?:failed|known|not offered))*")
    private val CHECK = Regex("(\\d+) (passed|failed|known|not offered)")
    /** [checks] for the user. They are stored in English, like the exit reason. */
    fun checksText(checks: String): String =
        if (checks.startsWith("Failed: ")) "Failed: ${checks.removePrefix("Failed: ")}"
        else if (!CHECKS.matches(checks)) checks
        else CHECK.findAll(checks).joinToString { c ->
            val n = c.groupValues[1]
            when (c.groupValues[2]) { "passed" -> "$n passed"; "failed" -> "$n failed"; "known" -> "$n known"; else -> "$n not offered" }
        }

    private const val LOST = " + driver failure: VK_ERROR_DEVICE_LOST seen in logs"
    private val FINISHED = Regex("Finished, (\\d+) checks? failed")
    private val KILLED = Regex("Crash: Wine killed by (.+) \\(exit (\\d+)\\)")
    private val ABNORMAL = Regex("Abnormal exit \\(code (-?\\d+)\\)")
    /** "reason" of a session.json for the user. One that is not known here is shown as it is. */
    fun reasonText(reason: String): String {
        val r = reason.removeSuffix(LOST)
        fun of(form: Regex) = form.matchEntire(r)?.groupValues
        return when (r) {
            "No Wine run recorded" -> "No Wine run recorded"
            "Launch failed before Wine started" -> "Launch failed before Wine started"
            "User exit (overlay EXIT or Stop)" -> "User exit (overlay EXIT or Stop)"
            "Game exited normally (exit 0)" -> "Game exited normally (exit 0)"
            "Run aborted (no exit code)" -> "Run aborted (no exit code)"
            else -> of(FINISHED)?.let { (_, n) -> "Finished, $n ${if (n == "1") "check" else "checks"} failed" }
                ?: of(KILLED)?.let { (_, signal, code) -> "Crash: Wine killed by $signal (exit $code)" }
                ?: of(ABNORMAL)?.let { (_, code) -> "Abnormal exit (code $code)" }
                ?: if (r.startsWith("Crash: ")) "Crash: ${r.removePrefix("Crash: ")}" else r
        } + if (r != reason) " + driver failure: VK_ERROR_DEVICE_LOST seen in logs" else ""
    }

    /** The result of a stored session. The exit reason stays unless the checks explain it: these tests exit with 1 when a check failed. */
    fun result(session: JSONObject): String {
        val checks = session.optString("checks"); val reason = session.optString("reason")
        val exit = if (session.isNull("exit")) -1 else session.optInt("exit", -1)
        val explained = !session.optBoolean("deviceLost") && (exit == 0 || exit == 1 && checks.contains("failed", ignoreCase = true))
        return if (checks.isEmpty()) reasonText(reason) else if (explained) checksText(checks) else "${checksText(checks)}. ${reasonText(reason)}"
    }

    fun isBuiltin(s: Shortcut) = s.id.startsWith("builtin-")
    private fun dir(ctx: Context) = File(ctx.filesDir, "games/builtin")

    /** Copy bundled exes out of the APK (first run, or when the APK ships a different size). */
    fun extract(ctx: Context) {
        val d = dir(ctx).apply { mkdirs() }
        val updated = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime } catch (_: Exception) { Long.MAX_VALUE }
        try {
            for (n in ctx.assets.list("builtin") ?: return) {
                val out = File(d, n)
                // Re-extract after each app update (compressed assets have no cheap length).
                if (out.isFile && out.lastModified() >= updated) continue
                ctx.assets.open("builtin/$n").use { i -> out.outputStream().use { i.copyTo(it) } }
            }
        } catch (_: Exception) {}
    }

    fun list(ctx: Context): List<Shortcut> =
        (inDir(dir(ctx)) + listOfNotNull(BindlessTest.shortcut(ctx))).map { withChoices(ctx, it) }

    /** Every variant whose exe is in [dir]. */
    fun inDir(dir: File): List<Shortcut> = TESTS.flatMap { t ->
        ARCHES.mapNotNull { (file, arch, short) ->
            val f = File(dir, "${t.exe}-$file.exe")
            if (!f.isFile) null else Shortcut(
                id = "builtin-${t.api}-$file", name = "${t.label} · $short", exe = f.path, args = t.arg,
                arch = arch, icon = "res:ic_directx_cube", created = 0
            )
        }
    }

    private fun choices(ctx: Context) = ctx.getSharedPreferences("builtin_choices", Context.MODE_PRIVATE)

    /** Only the driver and the component versions of a built-in test are kept. */
    fun saveChoices(ctx: Context, s: Shortcut) {
        val e = choices(ctx).edit()
        if (s.driver.isEmpty() && s.components.isEmpty()) e.remove(s.id)
        else e.putString(s.id, JSONObject().put("driver", s.driver).put("components", JSONObject(s.components)).toString())
        e.apply()
    }

    private fun withChoices(ctx: Context, s: Shortcut): Shortcut {
        val saved = try { choices(ctx).getString(s.id, null)?.let { ShortcutStore.fromJson(JSONObject(it).put("id", s.id).put("exe", s.exe)) } } catch (_: Exception) { null }
        return s.copy(driver = saved?.driver ?: "", components = saved?.components ?: emptyMap(),
            needsMesa = test(s).needsMesa)
    }

    /** Text when [driver] is too old for the built-in test [s], else null. */
    fun driverWarning(s: Shortcut, driver: Driver): String? {
        val mesa = Regex("(\\d+)\\.\\d+").find(driver.driverVersion.ifEmpty { driver.version }) ?: return null
        // Below 20 it is not a Mesa version but a package's own number.
        return if (mesa.groupValues[1].toInt() !in 20 until s.needsMesa) null
        else "This test needs a driver with Mesa ${s.needsMesa} or newer. The chosen driver has Mesa ${mesa.value}, so the test will fail."
    }
}
