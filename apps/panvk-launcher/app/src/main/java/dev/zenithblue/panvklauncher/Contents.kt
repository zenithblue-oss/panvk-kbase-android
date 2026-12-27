package dev.zenithblue.panvklauncher

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import com.github.luben.zstd.ZstdInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.Comparator

data class InstalledContent(
    val type: String,
    val versionName: String,
    val description: String,
    val dir: File,
    /** Set for a version from the download page. */
    val source: ContentSource? = null
)

data class CatalogEntry(
    val type: String,
    val name: String,
    val url: String,
    val sha256: String?,
    /** Human label of the component kind, e.g. "Wine (Proton)". */
    @param:StringRes val titleId: Int,
    /** profile.json versionName the entry installs as; used to detect "already installed" from files. */
    val versionName: String = "",
    @param:StringRes val noteId: Int,
    /** APK asset holding this exact archive (bundled builds, see app/bundled-components.json). */
    val asset: String? = null,
    /** Bytes of [asset] on the storage when it is unpacked, in blocks of 4 KiB, links not counted. FirstStartTest compares them with the archives. */
    val unpacked: Long = 0
) {
    val title get() = Lang.s(titleId)
    val note get() = Lang.s(noteId)
}

enum class ComponentStatus { NotInstalled, Installed, UpdateAvailable, Incomplete }

/** Install state of one catalog slot, derived from files under filesDir/contents (not from prefs). */
data class ComponentState(
    val entry: CatalogEntry,
    val status: ComponentStatus,
    val installed: List<InstalledContent>,
    val installedVersion: String?
)

object ContentManager {

    val CATALOG = listOf(
        CatalogEntry(
            type = "imagefs",
            name = "imagefs_bionic rootfs (GameNative-hosted, licence unclear)",
            url = "https://downloads.gamenative.app/imagefs_bionic.txz",
            sha256 = "368db62bfc58b72c97e5169bda9aa64d4246f07964c447e27c79a065e7e9c48b",
            titleId = R.string.component_rootfs,
            versionName = "bionic",
            noteId = R.string.component_rootfs_about,
            asset = "components/imagefs_bionic.txz",
            unpacked = 901_230_592
        ),
        CatalogEntry(
            type = "Proton",
            name = "proton-11.0-2-arm64ec (GameNative bionic)",
            url = "https://github.com/GameNative/proton-wine/releases/download/proton-11.0-2-20260928/proton-11.0-2-arm64ec.wcp",
            sha256 = "fffa467241bdae3eacd6ceb7e8096bb7793d617ce53a198dae8bc63a3453f595",
            titleId = R.string.component_proton,
            versionName = "11.0-2-arm64ec",
            noteId = R.string.component_proton_about,
            asset = "components/proton-11.0-2-arm64ec.wcp",
            unpacked = 808_316_928
        ),
        // FEX and DXVK are built from upstream source (scripts/build-*.sh) and only ship inside the APK.
        CatalogEntry(
            type = "FEXCore",
            name = "FEX-2611.1 ARM64EC + WOW64 (built from FEX-Emu source)",
            url = "",
            sha256 = null,
            titleId = R.string.component_fex,
            versionName = "2611.1",
            noteId = R.string.component_fex_about,
            asset = "components/fexcore-2611.1.wcp",
            unpacked = 10_600_448
        ),
        CatalogEntry(
            type = "DXVK",
            name = "DXVK v3.1.1 + clear fix, ARM64EC + i686 (built from doitsujin/dxvk source)",
            url = "",
            sha256 = null,
            titleId = R.string.component_dxvk,
            versionName = "3.1.1-5-arm64ec",
            noteId = R.string.direct3d_dxvk_about,
            asset = "components/dxvk-3.1.1-5-arm64ec.wcp",
            unpacked = 47_337_472
        ),
        CatalogEntry(
            type = "VKD3D",
            name = "vkd3d-proton 3.0.1-452-g22307558 + readback fix, ARM64EC + i686 (built from HansKristian-Work/vkd3d-proton source)",
            url = "",
            sha256 = null,
            titleId = R.string.component_vkd3d,
            versionName = "3.0.1-452-2-g22307558",
            noteId = R.string.component_vkd3d_about,
            asset = "components/vkd3d-3.0.1-452-2-g22307558.wcp",
            unpacked = 13_811_712
        ),
        CatalogEntry(
            type = "Box64",
            name = "Box64 v0.4.5-2 wowbox64.dll, ARM64 PE (built from ptitSeb/box64 source)",
            url = "",
            sha256 = null,
            titleId = R.string.component_box64,
            versionName = "0.4.5-2-76a690c",
            noteId = R.string.component_box64_about,
            asset = "components/box64-0.4.5-2-76a690c.wcp",
            unpacked = 4_726_784
        ),
        // Game audio (scripts/build-audio.sh); the driver is picked per game / on this page (GameAudio).
        CatalogEntry(
            type = "PulseAudio",
            name = "PulseAudio 17.0 + AAudio sink, aarch64 bionic (built from pulseaudio source)",
            url = "",
            sha256 = null,
            titleId = R.string.component_pulse,
            versionName = "17.0-2",
            noteId = R.string.component_pulse_about,
            asset = "components/PulseAudio-17.0-2.wcp",
            unpacked = 2_408_448
        ),
        CatalogEntry(
            type = "ALSA",
            name = "alsa-lib 1.2.16.1 + PanPlay AAudio PCM plugin, aarch64 bionic (built from source)",
            url = "",
            sha256 = null,
            titleId = R.string.component_alsa,
            versionName = "1.2.16.1-2",
            noteId = R.string.component_alsa_about,
            asset = "components/ALSA-1.2.16.1-2.wcp",
            unpacked = 794_624
        ),
        // OpenGL for Wine (scripts/build-mesa-zink.sh): Mesa EGL + Zink on PanVK, used through winex11's EGL backend (RenderApi).
        CatalogEntry(
            type = "Mesa-Zink",
            name = "Mesa 26.2.4 EGL + Zink (OpenGL on Vulkan), aarch64 bionic (built from mesa-26.2.4.tar.xz)",
            url = "",
            sha256 = null,
            titleId = R.string.component_zink,
            versionName = "26.2.4-1",
            noteId = R.string.component_zink_about,
            asset = "components/Mesa-Zink-26.2.4-1.wcp",
            unpacked = 19_701_760
        ),
        // Performance overlay (scripts/build-mangohud.sh); enabled and configured on the MangoHud page (MangoHudSettings).
        CatalogEntry(
            type = MangoHudSettings.TYPE,
            name = "MangoHud v0.8.4 Vulkan overlay layer, aarch64 bionic (built from flightlessmango/MangoHud source)",
            url = "",
            sha256 = null,
            titleId = R.string.component_mangohud,
            versionName = "0.8.4-1",
            noteId = R.string.component_mangohud_about,
            asset = "components/MangoHud-0.8.4-1.wcp",
            unpacked = 5_001_216
        )
    )

    /** Asset path if this APK bundles [entry], else null (lite build or no asset). */
    fun bundledAsset(context: Context, entry: CatalogEntry): String? = entry.asset?.takeIf { a ->
        try { context.assets.openFd(a).close(); true } catch (_: IOException) { false }
    }

    /** Compressed bytes of the archive in this APK, 0 without one. */
    fun bundledSize(context: Context, entry: CatalogEntry): Long = bundledAsset(context, entry)?.let { a -> context.assets.openFd(a).use { it.length } } ?: 0

    /** Bundled components that are missing, broken or older than the ones in this APK. */
    fun toUnpack(context: Context, installed: List<InstalledContent> = list(context)): List<ComponentState> =
        CATALOG.map { stateFor(it, installed) }.filter { it.status != ComponentStatus.Installed && bundledAsset(context, it.entry) != null }

    /** What unpacking [todo] still writes, and the first container after it if setup() will make one by itself. Not on the main thread. */
    fun space(context: Context, todo: List<ComponentState> = toUnpack(context)): Space {
        // What a killed app left is deleted first, or it would count as used.
        staging(context.filesDir)
        ContainerManager.clearHalfMade(context)
        val container = if (ContainerManager.isSetup(context) || ContainerRescue.needsUser(context.filesDir)) 0 else ContainerRescue.SPACE
        return Space(todo.sumOf { it.entry.unpacked } + container, context.filesDir.usableSpace)
    }

    /** Leading numeric part of a version ("11.0-2-arm64ec" -> [11,0,2]); empty if not numeric ("bionic"). */
    private fun versionNumbers(v: String): List<Int> =
        Regex("^\\d+(?:[.\\-]\\d+)*").find(v)?.value?.split('.', '-')?.mapNotNull { it.toIntOrNull() } ?: emptyList()

    /** True only if [candidate] is known to be newer than [installed]. */
    fun isNewer(candidate: String, installed: String): Boolean {
        val a = versionNumbers(candidate)
        val b = versionNumbers(installed)
        if (a.isEmpty() || b.isEmpty()) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Payload files that must exist for an install to be usable (guards against half-deleted dirs). */
    fun isComplete(c: InstalledContent): Boolean {
        val base = when (c.type) {
            "Proton" -> File(c.dir, "bin/wine").exists() && File(c.dir, "bin/wineserver").exists()
            "imagefs" -> File(c.dir, "usr").isDirectory
            else -> true
        }
        if (!base || (c.type in ComponentPrefix.DLLS && ComponentPrefix.files(c.type, c.dir).isEmpty())) return false
        // Every file the profile maps (DXVK dlls, FEX dlls ...) must be present in the package.
        return try {
            val files = JSONObject(File(c.dir, "profile.json").readText()).optJSONArray("files")
            (0 until (files?.length() ?: 0)).all { i ->
                val src = files!!.optJSONObject(i)?.optString("source", "") ?: ""
                src.isEmpty() || File(c.dir, src).exists()
            }
        } catch (_: Exception) {
            false
        }
    }

    fun stateFor(entry: CatalogEntry, installedAll: List<InstalledContent>): ComponentState {
        // Imported and downloaded versions are extra: PanPlay's own build is installed and updated next to them.
        val ofType = installedAll.filter { it.type == entry.type && (it.type !in ComponentChoice.TYPES || ours(it)) }
        val usable = ofType.filter { isComplete(it) }
        // Exact catalog version if present, else the newest usable one.
        val best = usable.firstOrNull { it.versionName == entry.versionName }
            ?: usable.reduceOrNull { a, b -> if (isNewer(b.versionName, a.versionName)) b else a }
        // Our build is the one in this APK, also when that is an older version. Not for Proton: its Windows files do not go back.
        val followsApk = entry.type in ComponentChoice.TYPES && entry.type != "Proton"
        val status = when {
            ofType.isEmpty() -> ComponentStatus.NotInstalled
            best == null -> ComponentStatus.Incomplete
            best.versionName != entry.versionName && (followsApk || isNewer(entry.versionName, best.versionName)) -> ComponentStatus.UpdateAvailable
            else -> ComponentStatus.Installed
        }
        return ComponentState(entry, status, ofType, best?.versionName)
    }

    /**
     * Every Proton that PanPlay has shipped, the current one included: version to the sha256 of its [PROTON_ID_FILES].
     * The version alone is not enough, a user can import another build under the same name. var: tests use small files.
     */
    internal var SHIPPED_PROTON = mapOf(
        "11.0-2-arm64ec" to setOf("0dc11843e4597195d284b7c0c08a896504207ea14e09f66e026f915cb396fb20",
            "ad7b5129c9657a06e8367b66df8e672fe3431ac0893eb139a708b684329a382e"),
        "11.0-3-arm64ec" to setOf("dd4e20ffb0290f31d8033a56174cf9c08e1f0bf2db5cabdc76e88e878d51665b",
            "c0cf34b56764d7a69901e08c948024e9ab99be1c3c88aa6a5fef365d96f42cc4")
    )
    /** Each one that exists must match, so a damaged install of ours is still known. PanPlay changes neither (only wineboot.exe). */
    private val PROTON_ID_FILES = listOf("bin/wineserver", "lib/wine/aarch64-unix/ntdll.so")

    /** "PanPlay's own build" where a version is chosen; any other value is an exact version. */
    const val PANPLAY = "panplay"

    private val shaCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    internal fun sha256(f: File): String? = if (!f.isFile) null else try {
        shaCache.getOrPut("${f.path}:${f.length()}:${f.lastModified()}") {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (_: IOException) { "" } // there, but matches nothing

    /**
     * Files that tell a build of ours from another one with the same version, like [PROTON_ID_FILES].
     * PanPlay never changes them after the install.
     */
    private val ID_FILES = mapOf(
        "Proton" to PROTON_ID_FILES,
        "FEXCore" to listOf("wine/aarch64-windows/libarm64ecfex.dll", "wine/aarch64-windows/libwow64fex.dll"),
        "DXVK" to listOf("system32/d3d11.dll", "syswow64/d3d11.dll"),
        "Box64" to listOf("system32/wowbox64.dll"),
        "PulseAudio" to listOf("bin/pulseaudio"), "ALSA" to listOf("lib/libasound.so")
    )

    /**
     * Every other version that PanPlay has shipped or is about to: version to the sha256 of its [ID_FILES]. Add the new one with
     * each update; hashes are a must when others use the same version name (FEX "2611.1"). An empty set means by name only:
     * names that only PanPlay uses, of builds that are gone, not final, or were made more than once. var: tests use small files.
     */
    internal var SHIPPED: Map<String, Map<String, Set<String>>> = mapOf(
        "FEXCore" to mapOf("2609.1" to setOf("1a1aae6203f1349391170bc3d264c4f34a2938bead0ff354b7088ca4b641ccb9",
            "58b4253a8600a0271c301893ee40b2cbdd7a2272fef83d04178b5740fda09027"),
            "2611.1" to setOf("dab2c1444376e65392eb31fa7a03f00b98a739e898d53f9a8681819f67105806",
                "921d47e01d408b4bc1911c3afe90b0a2c27baca63fe2858da431d9f8f14d6d1a")),
        "DXVK" to listOf("3.1.1-1-arm64ec", "3.1.1-2-arm64ec", "3.1.1-3-arm64ec", "3.1.1-4-arm64ec").associateWith { emptySet<String>() } +
            ("3.1.1-5-arm64ec" to setOf("db5925f4dd97cb65a6d5078e1a82568552dbd7daa6e42f5457b802da02acf137",
                "66ff7541a6fd943a4ebb36d1fa4f038e3df11eb2c4b56071f2216ed901b93131")) +
            ("3.2.1-1-arm64ec" to setOf("3fb90efb4c6866b30b90188f7051336d7608d52239518c715c7313ca2a4d2f49",
                "1d683f1e4bac4a7780e46a5ec0a33dac31fa3308757e2e19c064454ee31fd745")),
        "VKD3D" to mapOf("3.0.1-452-g22307558" to emptySet<String>(), "3.0.1-452-2-g22307558" to emptySet<String>()),
        "Box64" to mapOf("0.4.5-2f47bdf" to setOf("6ed76e135b1cc403731e88961f65c42652d557bac2a170563e45a1493389d225"),
            "0.4.5-2-76a690c" to setOf("ec9df3dfb27fda1ca70bf8e9475f368b79ca12a10c7b81308e9154a8add494b7")),
        "PulseAudio" to mapOf("17.0-2" to setOf("26e5498bd4f3d4cb445709ebd6be4a2d79295ec9d8029ced5e98c484bde2949e")),
        "ALSA" to mapOf("1.2.16.1-2" to setOf("6639590b9c3128796cb0a34ae57cf753dc1e300dff08437497af5a28582999be")),
        RenderApi.MESA_TYPE to mapOf("26.2.4-1" to emptySet<String>()), MangoHudSettings.TYPE to mapOf("0.8.4-1" to emptySet<String>())
    )

    fun catalogVersion(type: String): String? = CATALOG.firstOrNull { it.type == type }?.versionName

    /** PanPlay's own build, ours to replace. Any other version is the user's: only the user deletes it. */
    fun ours(c: InstalledContent): Boolean {
        if (c.source != null) return false
        val versions = if (c.type == "Proton") SHIPPED_PROTON else SHIPPED[c.type] ?: return true
        val known = versions[c.versionName] ?: return false
        return known.isEmpty() ||
            ID_FILES.getValue(c.type).mapNotNull { sha256(File(c.dir, it)) }.let { it.isNotEmpty() && known.containsAll(it) }
    }

    fun protonUse(c: InstalledContent): String = if (ours(c)) PANPLAY else c.versionName

    /** The complete Proton for the choice [use], or null: for a start, which never takes another one instead. */
    fun protonExact(use: String, installed: List<InstalledContent>): InstalledContent? =
        protonFor(use, installed)?.takeIf { if (use == PANPLAY) ours(it) else it.versionName == use }

    /** The complete Proton for the choice [use]. Without it our newest, and the user's newest when we have none. */
    fun protonFor(use: String, installed: List<InstalledContent>): InstalledContent? {
        val ok = installed.filter { it.type == "Proton" && isComplete(it) }
        return ok.firstOrNull { it.versionName == use } ?: ok.filter { ours(it) }.ifEmpty { ok }
            .reduceOrNull { a, b -> if (isNewer(b.versionName, a.versionName)) b else a }
    }

    /**
     * What an update to [new] replaces, except the Proton in the folder [stored], which the container still uses, and the
     * versions [used] that a game or the global setting names.
     */
    fun superseded(installed: List<InstalledContent>, new: InstalledContent, stored: String, used: Set<String> = emptySet()): List<InstalledContent> =
        installed.filter { it.type == new.type && it.dir != new.dir && ours(it) && it.dir.path != stored && it.versionName !in used }

    /** Damaged folders an install may delete first. The user's own Proton stays; the Components page shows it as incomplete. */
    fun broken(installed: List<InstalledContent>): List<InstalledContent> = installed.filter { ours(it) && !isComplete(it) }

    internal var stagingClean = false

    /**
     * files/staging, for everything that is unpacked or deleted. The first call in a process deletes what a killed one left
     * there: nobody can use the folder yet, because all users get it here.
     */
    @Synchronized fun staging(filesDir: File): File {
        val dir = File(filesDir, "staging")
        if (!stagingClean) {
            stagingClean = true
            try { deleteTree(dir) } catch (_: Exception) {}
        }
        return dir
    }

    /** The version of [type] that a start uses. [game]: the choices of the game, by default those of the running launch. */
    fun current(
        context: Context, type: String, game: Map<String, String> = ContainerManager.launchComponents,
        installed: List<InstalledContent> = list(context)
    ): InstalledContent? {
        if (type in ComponentChoice.TYPES) return ComponentChoice.pick(type, game, ComponentChoice.global(context), installed).content
        return installed.firstOrNull { it.type == type && isComplete(it) }
    }

    /** Other projects write Box64 for Wine as WOWBox64, Wowbox64 or WOWBOX64. */
    fun typeName(raw: String): String = if (raw.equals("WOWBox64", ignoreCase = true)) "Box64" else raw

    fun list(context: Context): List<InstalledContent> = list(context.filesDir)

    fun list(filesDir: File): List<InstalledContent> {
        val list = mutableListOf<InstalledContent>()
        val contentsDir = File(filesDir, "contents")
        if (contentsDir.exists() && contentsDir.isDirectory) {
            val typeDirs = contentsDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
            for (typeDir in typeDirs) {
                val verDirs = typeDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
                for (verDir in verDirs) {
                    val profileFile = File(verDir, "profile.json")
                    if (!profileFile.isFile || profileFile.length() > 64 * 1024L) continue
                    try {
                        val json = JSONObject(profileFile.readText())
                        val type = typeName(json.optString("type", typeDir.name))
                        val versionName = json.optString("versionName", verDir.name)
                        val description = json.optString("description", "")
                        list.add(
                            InstalledContent(
                                type = type,
                                versionName = versionName,
                                description = description,
                                dir = verDir,
                                source = ContentSource.read(verDir)
                            )
                        )
                    } catch (_: Exception) {
                        // Skip unreadable or corrupted profile.json
                    }
                }
            }
        }
        return list
    }

    fun deleteTree(f: File) {
        val p = f.toPath()
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(p).use {
            it.sorted(Comparator.reverseOrder()).forEach { x ->
                Files.deleteIfExists(x)
            }
        }
    }

    fun delete(context: Context, c: InstalledContent): Boolean = delete(context.filesDir, c)

    /** False, and nothing changed, while a Windows program or a prefix update runs. */
    fun delete(filesDir: File, c: InstalledContent): Boolean {
        val contentsDir = File(filesDir, "contents")
        val contentsCanonical = contentsDir.canonicalPath
        val dirCanonical = c.dir.canonicalPath
        if (!dirCanonical.startsWith(contentsCanonical + File.separator)) {
            return false
        }
        // Renamed first: a folder under contents/ is whole or gone, also when the app dies while it deletes.
        val trash = File(staging(filesDir), "del_${System.nanoTime()}")
        val moved = ContainerManager.whenIdle(filesDir) { trash.parentFile?.mkdirs(); c.dir.renameTo(trash) } ?: false
        if (moved) try { deleteTree(trash) } catch (_: Exception) {} // the next start deletes the rest
        return moved
    }

    /**
     * Downloads [url] and returns the file, which the caller deletes, and its SHA-256. Continues what an earlier failed
     * try has loaded, see [HttpLoad].
     */
    suspend fun download(
        context: Context,
        url: String,
        expectedSha256: String?,
        onSize: (Long) -> Unit = {},
        onProgress: (Long) -> Unit = {}
    ): Result<Pair<File, String>> = withContext(Dispatchers.IO) {
        val part = HttpLoad.fileFor(context.cacheDir, url)
        try {
            Result.success(part to HttpLoad.load(URL(url), part, expectedSha256, onSize = onSize, onProgress = onProgress))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun copyFromUri(context: Context, uri: Uri): Result<Pair<File, String>> = withContext(Dispatchers.IO) {
        val outputFile = File(context.cacheDir, "dl_${System.nanoTime()}.wcp")
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        val maxBytes = 2L * 1024L * 1024L * 1024L // 2 GiB

        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outputFile).use { fos ->
                    val buffer = ByteArray(32768)
                    var bytesRead: Int
                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        if (bytesRead > 0) {
                            totalBytes += bytesRead
                            if (totalBytes > maxBytes) {
                                throw SecurityException("File size exceeded 2 GiB limit")
                            }
                            digest.update(buffer, 0, bytesRead)
                            fos.write(buffer, 0, bytesRead)
                        }
                    }
                }
            } ?: throw IOException("Could not open input stream for URI: $uri")

            val hexSha256 = digest.digest().joinToString("") { "%02x".format(it) }
            Result.success(Pair(outputFile, hexSha256))
        } catch (t: Throwable) {
            if (outputFile.exists()) {
                outputFile.delete()
            }
            Result.failure(t)
        }
    }

    fun extractTar(archive: File, destDir: File, lenient: Boolean = false) =
        extractTar(FileInputStream(archive), destDir, lenient)

    /** Extracts a tar.xz / tar.zst / tar.gz stream into [destDir]; closes [input]. [onEntry] may throw to stop. */
    fun extractTar(
        input: InputStream, destDir: File, lenient: Boolean = false,
        maxBytes: Long = 3L * 1024L * 1024L * 1024L, onEntry: () -> Unit = {}
    ) {
        val destCanonical = destDir.canonicalPath
        val destPrefix = destCanonical + File.separator

        val bis = BufferedInputStream(input)
        try {
            bis.mark(16)
            val magic = ByteArray(6)
            val bytesRead = bis.read(magic)
            bis.reset()
            if (bytesRead < 4) {
                throw IOException("Archive file is too small to identify format")
            }

            val isZstd = bytesRead >= 4 &&
                    magic[0] == 0x28.toByte() &&
                    magic[1] == 0xB5.toByte() &&
                    magic[2] == 0x2F.toByte() &&
                    magic[3] == 0xFD.toByte()

            val isXz = bytesRead >= 6 &&
                    magic[0] == 0xFD.toByte() &&
                    magic[1] == 0x37.toByte() &&
                    magic[2] == 0x7A.toByte() &&
                    magic[3] == 0x58.toByte() &&
                    magic[4] == 0x5A.toByte() &&
                    magic[5] == 0x00.toByte()

            val decompressor: InputStream = when {
                isZstd -> ZstdInputStream(bis)
                isXz -> XZInputStream(bis, 256 * 1024)
                magic[0] == 0x1F.toByte() && magic[1] == 0x8B.toByte() -> java.util.zip.GZIPInputStream(bis)
                else -> throw IllegalArgumentException("Unsupported archive compression format: unknown magic bytes")
            }

            var entryCount = 0
            var totalBytes = 0L
            val maxEntries = 50000

            TarArchiveInputStream(decompressor).use { tarIn ->
                var entry = tarIn.nextTarEntry
                while (entry != null) {
                    onEntry()
                    entryCount++
                    if (entryCount > maxEntries) {
                        throw SecurityException("Archive contains too many entries (limit $maxEntries)")
                    }

                    var name = entry.name
                    while (name.startsWith("./")) {
                        name = name.removePrefix("./")
                    }

                    if (name.isEmpty() || name == ".") {
                        if (entry.isDirectory) {
                            entry = tarIn.nextTarEntry
                            continue
                        } else {
                            throw SecurityException("Invalid entry name: ${entry.name}")
                        }
                    }

                    if (name.startsWith("/") || File(name).isAbsolute) {
                        throw SecurityException("Absolute path in archive: ${entry.name}")
                    }

                    val target = File(destDir, name)
                    val targetCanonical = target.canonicalPath
                    if (!targetCanonical.startsWith(destPrefix)) {
                        throw SecurityException("Path traversal / symlink escape detected for entry: ${entry.name}")
                    }

                    when {
                        entry.isSymbolicLink -> {
                            val linkName = entry.linkName
                            if (linkName.isNullOrEmpty()) {
                                throw SecurityException("Empty symlink target for ${entry.name}")
                            }
                            if (linkName.startsWith("/") || File(linkName).isAbsolute) {
                                if (lenient) {
                                    // (a) symlink entries whose target is absolute are SKIPPED (not created, not an error)
                                } else {
                                    throw SecurityException("Absolute symlink target for ${entry.name}: $linkName")
                                }
                            } else {
                                val parent = target.parentFile ?: destDir
                                parent.mkdirs()
                                val lexicalTarget = File(parent, linkName).toPath().normalize()
                                val destPath = destDir.toPath().normalize()
                                if (!lexicalTarget.startsWith(destPath)) {
                                    throw SecurityException("Symlink target escapes stage: ${entry.name} -> $linkName")
                                }
                                try {
                                    Files.deleteIfExists(target.toPath())
                                } catch (_: Exception) {}
                                android.system.Os.symlink(linkName, target.path)
                            }
                        }
                        entry.isDirectory -> {
                            target.mkdirs()
                        }
                        entry.isLink || entry.isCharacterDevice || entry.isBlockDevice || entry.isFIFO ->
                            throw SecurityException("Unsupported entry type (hardlink/device/fifo): ${entry.name}")
                        entry.isFile -> {
                            target.parentFile?.mkdirs()
                            try {
                                if (Files.isSymbolicLink(target.toPath())) {
                                    Files.delete(target.toPath())
                                }
                            } catch (_: Exception) {}
                            FileOutputStream(target).use { fos ->
                                val buffer = ByteArray(32768)
                                var count: Int
                                while (tarIn.read(buffer).also { count = it } != -1) {
                                    if (count > 0) {
                                        totalBytes += count
                                        if (totalBytes > maxBytes) {
                                            throw SecurityException("Archive extracted size exceeds ${maxBytes shr 20} MiB limit")
                                        }
                                        fos.write(buffer, 0, count)
                                    }
                                }
                            }
                            if ((entry.mode and 0b001_001_001) != 0) {
                                target.setExecutable(true, false)
                            }
                        }
                        else -> {
                            throw SecurityException("Unsupported entry type in archive: ${entry.name}")
                        }
                    }

                    entry = tarIn.nextTarEntry
                }
            }
        } finally {
            try { bis.close() } catch (_: Exception) {}
        }

        // Post-pass: walk destDir and ensure all symlinks resolve under destDir
        val dangling = mutableListOf<java.nio.file.Path>()
        Files.walk(destDir.toPath()).use { stream ->
            stream.forEach { path ->
                if (Files.isSymbolicLink(path)) {
                    val file = path.toFile()
                    val targetExists = Files.exists(path)
                    if (targetExists) {
                        val canon = file.canonicalPath
                        if (canon != destCanonical && !canon.startsWith(destPrefix)) {
                            throw SecurityException("Symlink chain escapes stage: $path -> $canon")
                        }
                    } else {
                        if (lenient) {
                            dangling.add(path)
                        } else {
                            throw SecurityException("Dangling symlink: $path -> ${Files.readSymbolicLink(path)}")
                        }
                    }
                }
            }
        }
        for (p in dangling) {
            try {
                Files.deleteIfExists(p)
            } catch (_: Exception) {}
        }
    }

    suspend fun install(
        context: Context,
        archive: File,
        rootfs: Boolean = false
    ): Result<InstalledContent> = install(context, rootfs) { FileInputStream(archive) }

    /** Installs the APK-bundled archive [asset]; [onProgress] gets 0..100 (compressed bytes read). */
    suspend fun installAsset(
        context: Context,
        asset: String,
        rootfs: Boolean,
        onProgress: (Int) -> Unit
    ): Result<InstalledContent> = install(context, rootfs) {
        val total = context.assets.openFd(asset).use { it.length }.coerceAtLeast(1)
        object : java.io.FilterInputStream(context.assets.open(asset, android.content.res.AssetManager.ACCESS_STREAMING)) {
            var done = 0L
            var last = -1
            private fun count(n: Int): Int {
                if (n > 0) {
                    done += n
                    val pct = (done * 100 / total).toInt()
                    if (pct != last) { last = pct; onProgress(pct) }
                }
                return n
            }
            override fun read(): Int = super.read().also { if (it >= 0) count(1) }
            override fun read(b: ByteArray, off: Int, len: Int): Int = count(super.read(b, off, len))
        }
    }

    private suspend fun install(
        context: Context,
        rootfs: Boolean,
        open: () -> InputStream
    ): Result<InstalledContent> = withContext(Dispatchers.IO) {
        val stageDir = File(staging(context.filesDir), "stage_${System.nanoTime()}")
        if (!stageDir.mkdirs()) {
            return@withContext Result.failure(IOException("Failed to create stage directory: ${stageDir.absolutePath}"))
        }

        try {
            extractTar(open(), stageDir, lenient = rootfs)

            if (rootfs) {
                val profileFile = File(stageDir, "profile.json")
                if (!profileFile.exists()) {
                    profileFile.writeText("""{"type":"imagefs","versionName":"bionic","description":"GameNative imagefs_bionic rootfs"}""")
                }
            }

            // Read profile.json
            val profileFile = File(stageDir, "profile.json")
            if (!profileFile.isFile) {
                throw IllegalArgumentException("profile.json not found in archive")
            }
            if (profileFile.length() > 64 * 1024L) {
                throw IllegalArgumentException("profile.json exceeds 64 KiB limit")
            }

            val json = JSONObject(profileFile.readText())
            val rawType = json.optString("type", "")
            val rawVersion = json.optString("versionName", "")
            val description = json.optString("description", "")

            val type = typeName(rawType).replace(Regex("[^A-Za-z0-9._-]"), "_")
            val versionName = rawVersion.replace(Regex("[^A-Za-z0-9._-]"), "_")

            if (type.isEmpty() || type == "." || type == "..") {
                throw IllegalArgumentException("Invalid type in profile.json: '$rawType'")
            }
            if (type.equals("Box64EC", ignoreCase = true)) throw UserMessage(R.string.component_box64ec)
            if (versionName.isEmpty() || versionName == "." || versionName == "..") {
                throw IllegalArgumentException("Invalid versionName in profile.json: '$rawVersion'")
            }

            val contentsDir = File(context.filesDir, "contents")
            val typeDir = File(contentsDir, type)
            val dest = File(typeDir, versionName)
            // Only the download page may say where a version comes from.
            File(stageDir, ContentSource.FILE).delete()

            // Without a readable profile.json it is what a cut-off deletion left. It is not listed, so the user cannot remove it.
            if (dest.exists() && (list(context).any { it.dir == dest } || !delete(context, InstalledContent(type, versionName, "", dest)))) {
                throw UserMessage(R.string.component_already_installed, type, versionName, Words(R.string.settings_title), Words(R.string.settings_tab_components))
            }

            dest.parentFile?.mkdirs()
            if (!stageDir.renameTo(dest)) {
                throw IOException("Failed to move staged contents to destination: ${dest.absolutePath}")
            }

            Result.success(
                InstalledContent(
                    type = type,
                    versionName = versionName,
                    description = description,
                    dir = dest
                )
            )
        } catch (t: Throwable) {
            try {
                deleteTree(stageDir)
            } catch (_: Exception) {}
            Result.failure(t)
        }
    }
}
