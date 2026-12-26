// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Unpacks and checks a downloaded package. No Android imports: unit-tested on the JVM (ComponentManagerTest). */
object ComponentPackage {
    const val MAX_UNPACKED = 1L shl 30
    /** Proton 11.0-2: 93 MiB packed, 770 MiB unpacked. */
    private const val MAX_PROTON = 3L shl 30

    /** Free space for installing a package of [size] bytes: the packed file and its content are on the disk together. */
    fun space(type: String, size: Long): Long = size * (if (type == "Proton") 10 else 6) + (50L shl 20)

    /** Files without which a package cannot work. */
    private val REQUIRED = mapOf(
        "DXVK" to listOf("system32/d3d11.dll", "system32/dxgi.dll"), "VKD3D" to listOf("system32/d3d12.dll"),
        "FEXCore" to listOf("system32/libarm64ecfex.dll", "system32/libwow64fex.dll"), "Box64" to listOf("system32/wowbox64.dll"),
        "Proton" to listOf("bin/wine", "bin/wineserver", "prefixPack.txz", "lib/wine/aarch64-unix/ntdll.so", "lib/wine/aarch64-windows/ntdll.dll"),
        "PulseAudio" to listOf("bin/pulseaudio"), "ALSA" to listOf("lib/libasound.so"),
        RenderApi.MESA_TYPE to listOf("lib/libEGL.so.1"), MangoHudSettings.TYPE to listOf("lib/libMangoHud.so")
    )

    fun isZip(f: File) = f.inputStream().use { i -> i.read() == 'P'.code && i.read() == 'K'.code }

    fun unpack(type: String, archive: File, dest: File, onEntry: () -> Unit = {}): File {
        dest.mkdirs()
        if (isZip(archive)) SafeZip.unpack(archive, dest, MAX_UNPACKED, onEntry)
        else ContentManager.extractTar(archive.inputStream(), dest, maxBytes = if (type == "Proton") MAX_PROTON else MAX_UNPACKED, onEntry = onEntry)
        return dest
    }

    /**
     * Turns the unpacked archive [raw] into PanPlay's own layout in [out]: system32, syswow64 and a new profile.json for
     * the Windows components, the package as it is for the others. Throws [UserMessage] when it does not fit.
     */
    fun assemble(type: String, raw: File, folders: Map<String, String>, version: String, description: String, out: File): File {
        val dlls = ComponentPrefix.DLLS[type]
        // Some archives have one folder around everything.
        val root = if (folders.isEmpty() && !File(raw, "profile.json").isFile) raw.listFiles()?.singleOrNull { it.isDirectory } ?: raw else raw
        if (dlls == null) {
            if (!root.renameTo(out)) throw IOException("Could not move ${root.path}")
        } else {
            val files = if (folders.isEmpty()) ComponentPrefix.files(type, root) else root.walkTopDown().filter { it.isFile }.mapNotNull { f ->
                val to = folders[f.parentFile?.name]
                val name = f.name.lowercase()
                if (to != null && name in dlls) "$to/$name" to f else null
            }.toMap()
            for ((to, src) in files) {
                val arch = PeInfo.arch(src.path)
                val ok = when {
                    to.startsWith("syswow64/") -> arch == "i386"
                    type == "DXVK" || type == "VKD3D" -> arch == "x86_64" || arch == "arm64ec"
                    else -> arch == "arm64" || arch == "arm64ec"
                }
                if (!ok) throw UserMessage("This package does not fit: ${src.name} is built for ${arch ?: "an unknown processor"}. Nothing was installed.")
                src.copyTo(File(out, to))
            }
        }
        val missing = REQUIRED[type].orEmpty().filter { !File(out, it).isFile }
        if (missing.isNotEmpty()) throw UserMessage("This archive has an unexpected layout: ${missing.joinToString()} not found. Nothing was installed.")
        val list = JSONArray()
        for (d in ComponentPrefix.DIRS) for (n in dlls.orEmpty()) if (File(out, "$d/$n").isFile)
            list.put(JSONObject().put("source", "$d/$n").put("target", "\${$d}/$n"))
        File(out, "profile.json").writeText(JSONObject().put("type", type).put("versionName", version).put("versionCode", 1)
            .put("description", description).put("files", list).toString(2))
        return out
    }
}

/** Downloads a version from GitHub and installs it next to the others. Never touches a version that is already there. */
object ComponentInstall {
    val task = DownloadTask()

    private fun driverVersion(tag: String) = tag.replace(Regex("^(panvk-kbase|g615-v11-csf)-v"), "")

    /** Where [o] is or would be installed. */
    fun target(ctx: Context, o: Offer): File = when {
        o.type != ComponentChoice.DRIVER -> File(ctx.filesDir, "contents/${o.type}/${o.versionName}")
        // The Drivers tab stores releases of our own repository under this name.
        o.source.repo == DriverUpdate.REPO -> File(ctx.filesDir, "drivers/panvk-kbase-${driverVersion(o.tag)}")
        else -> File(ctx.filesDir, "drivers/${o.versionName}")
    }

    fun start(context: Context, o: Offer) {
        val ctx = context.applicationContext
        task.start("Connecting to GitHub…") { install(ctx, o) }
    }

    private suspend fun install(ctx: Context, o: Offer) = coroutineScope {
        val dest = target(ctx, o)
        if (dest.exists()) throw UserMessage("This version is already installed.")
        val need = ComponentPackage.space(o.type, o.size) - HttpLoad.loaded(ctx.cacheDir, o.url)
        val free = ctx.filesDir.usableSpace
        if (free < need) throw UserMessage("Not enough free space: ${mib(need)} needed while installing, ${mib(free)} free.")
        val stage = File(ContentManager.staging(ctx.filesDir), "get_${System.nanoTime()}")
        try {
            if (!stage.mkdirs()) throw IOException("Could not create ${stage.path}")
            var shown = -1L
            val (got0, sha) = ContentManager.download(ctx, o.url, o.sha256) { got ->
                ensureActive()
                if (got > o.size) throw SecurityException("larger than the listed ${o.size} bytes")
                if (got shr 18 != shown) {
                    shown = got shr 18
                    task.progress = "Downloading ${o.asset}: ${mib(got)} of ${mib(o.size)}" to got.toFloat() / o.size
                }
            }.getOrThrow()
            val file = File(stage, "download") // from here on it goes with the stage folder
            if (!got0.renameTo(file)) { got0.copyTo(file); got0.delete() }
            if (file.length() != o.size) throw SecurityException("${file.length()} bytes instead of ${o.size}")
            ensureActive()
            task.progress = "Unpacking and checking…" to null
            val from = ContentSource(o.source.repo, o.tag, o.asset, sha, verified = o.sha256 != null, fits = o.source.fits)
            val ready = if (o.type == ComponentChoice.DRIVER) driver(stage, file, sha, o) else {
                val raw = ComponentPackage.unpack(o.type, file, File(stage, "raw")) { ensureActive() }
                ComponentPackage.assemble(o.type, raw, o.source.folders, o.versionName, "${o.asset} from ${o.source.repo}", File(stage, "ready"))
            }
            File(ready, ContentSource.FILE).writeText(from.toJson().toString(2))
            dest.parentFile?.mkdirs()
            ensureActive()
            if (!ready.renameTo(dest)) throw IOException("Could not move the files to ${dest.path}")
        } finally {
            try { ContentManager.deleteTree(stage) } catch (_: IOException) {}
        }
    }

    /** A plain .so, or a package (.adpkg.zip) with meta.json like the ones the user can import. */
    private fun driver(stage: File, file: File, sha: String, o: Offer): File {
        val out = File(stage, "ready").apply { mkdirs() }
        val lib: File
        if (ComponentPackage.isZip(file)) {
            SafeZip.unpack(file, out, ComponentPackage.MAX_UNPACKED)
            val name = try { JSONObject(File(out, "meta.json").readText()).optString("libraryName") } catch (_: Exception) { "" }
            if (name.isEmpty() || name.contains('/') || name.contains("..") || !File(out, name).isFile)
                throw UserMessage("This archive has an unexpected layout: no driver library found. Nothing was installed.")
            lib = File(out, name)
        } else {
            lib = File(out, "libvulkan_panfrost.so")
            file.copyTo(lib)
            File(out, "meta.json").writeText(JSONObject().put("name", "Mesa PanVK").put("packageVersion", driverVersion(o.tag))
                .put("author", o.source.repo.substringBefore('/')).put("description", "Downloaded from ${o.source.repo}, release ${o.tag}")
                .put("libraryName", lib.name).put("sourceTag", o.tag).put("sha256", sha).toString(2))
        }
        if (!DriverUpdate.isAarch64So(lib)) throw UserMessage("This driver is not built for 64-bit Arm. Nothing was installed.")
        if (DriverUpdate.isGlibcSo(lib)) throw UserMessage(DriverUpdate.GLIBC_MSG)
        return out
    }
}
