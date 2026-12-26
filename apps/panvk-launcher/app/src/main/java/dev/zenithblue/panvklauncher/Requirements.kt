// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URL

/** An installer at its maker's own address. [steps]: the command lines that run it. */
class ReqFile(val url: String, val size: Long, val sha256: String, vararg val steps: List<String>) {
    val name get() = url.substringAfterLast('/')
}

/**
 * Something that games expect on a PC and that Proton lacks or has only in a version of its own. [terms]: the maker's page with the licence,
 * [licence]: false when it is only the page of the download. [proof]: files on C: that are there after a good installation, see [Requirements.find].
 * [dlls]: Wine's own versions of them have to give way, see [on] and [off]. [more]: other DLLs that come with it.
 */
class Requirement(
    val id: String, val title: String, val version: String, val about: String, val maker: String, val terms: String, val licence: Boolean,
    val files: List<ReqFile>, val proof: List<String>, val dlls: List<String> = emptyList(), val more: List<String> = emptyList(),
    /** For WINEDLLOVERRIDES while it is installed and switched on, or switched off. Both empty: Wine loads it without an override. */
    val on: String = "", val off: String = "", val note: String = "",
    /** Somebody has installed it with PanPlay on a device and used it. */
    val tested: Boolean = false
) {
    val size get() = files.sumOf { it.size }
    val hasSwitch get() = on != off
    /** Proton has a version of its own, which is good enough for most games. */
    val hasOwn get() = dlls.isNotEmpty()
}

object Requirements {
    enum class State { NONE, INTERRUPTED, INSTALLED }

    private const val FILE = ".wine/panplay-requirements.json"
    private const val STAGE = "panplay-install"
    private const val C = "C:\\$STAGE\\"
    private const val MS = "https://download.microsoft.com/download"
    private const val VS = "https://download.visualstudio.microsoft.com/download/pr"
    private fun page(id: Int) = "https://www.microsoft.com/en-us/download/details.aspx?id=$id"

    private fun vc(
        year: String, version: String, about: String, terms: String, x86: Triple<String, Long, String>, x64: Triple<String, Long, String>, args: List<String>,
        proof: List<String>, dlls: String, more: String, licence: Boolean = false
    ): Requirement {
        val names = dlls.split(' ')
        return Requirement(
            "vc" + year.substringBefore(' '), "Visual C++ $year", version, about, "Microsoft", terms, licence,
            listOf(x86, x64).map { (url, size, sha) -> ReqFile(url, size, sha, listOf(C + url.substringAfterLast('/')) + args) },
            proof, names, more.split(' '), on = names.joinToString(",", ";", "=n,b")
        )
    }
    private val QUIET = listOf("/install", "/quiet", "/norestart")
    private fun both(vararg dlls: String) = dlls.flatMap { listOf("windows/system32/$it", "windows/syswow64/$it") }
    private fun sxs(crt: String, dll: String) = listOf("x86", "amd64").map { "windows/winsxs/${it}_microsoft.$crt.crt_*/$dll" }

    private val D3DX = (24..43).map { "d3dx9_$it" } + (33..43).map { "d3dx10_$it" } + listOf("d3dx11_42", "d3dx11_43") + (33..43).map { "d3dcompiler_$it" }
    /** The DirectX package brings Microsoft's sound DLLs too, and Wine would prefer them. They do not know Wine's sound output: keep Wine's. */
    private val SOUND = ((0..7).map { "x3daudio1_$it" } + (0..10).map { "xactengine2_$it" } + (0..7).map { "xactengine3_$it" } +
        (1..5).map { "xapofx1_$it" } + (0..7).map { "xaudio2_$it" }).joinToString(",", ";", "=b,n")

    /** What Proton lacks comes first. Sizes and checksums are from winget, winetricks and GitHub; the addresses are the makers'. */
    val ALL = listOf(
        Requirement(
            "mono", ".NET Framework (Wine Mono)", "10.4.1", "For games and launchers made with .NET, and most games made with XNA. " +
                "Wine Mono is a free replacement for Microsoft's .NET Framework, so not every program works with it.",
            "The Wine project", "https://github.com/wine-mono/wine-mono/blob/wine-mono-10.4.1/COPYING", true,
            listOf(ReqFile("https://dl.winehq.org/wine/wine-mono/10.4.1/wine-mono-10.4.1-x86.msi", 85504000, "071f4b2887e1c97a11d791ff3d65be9429eed6dec4c2708888bfd546ba358e23",
                listOf("msiexec", "/i", C + "wine-mono-10.4.1-x86.msi", "/qn"))),
            listOf("windows/mono/mono-2.0/bin/libmono-2.0-x86.dll", "windows/mono/mono-2.0/bin/libmono-2.0-x86_64.dll"), more = listOf("mscoree"), on = ";mscoree=b",
            note = "Programs that .NET calls \"any CPU\" probably do not start with it on this device, because it has no part for ARM processors. Those made only for x86 or x64 should."
        ),
        Requirement(
            "openal", "OpenAL", "1.1", "Sound of some older games. Helps when a game names OpenAL32.dll.", "Creative", "https://www.openal.org/downloads/", false,
            listOf(ReqFile("https://www.openal.org/downloads/oalinst.zip", 590434, "d165bcb7628fd950d14847585468cc11943b2a1da92a59a839d397c68f9d4b06", listOf(C + "oalinst.exe", "/s"))),
            both("openal32.dll"), more = listOf("openal32", "wrap_oal")
        ),
        Requirement(
            "physx", "PhysX", "9.23.1019", "Physics of games from about 2008 to 2013. Helps when a game names PhysXLoader.dll or asks for PhysX. It runs on the CPU.",
            "NVIDIA", "https://www.nvidia.com/en-us/drivers/nvidia-license/", true,
            listOf(ReqFile("https://us.download.nvidia.com/Windows/9.23.1019/PhysX_9.23.1019_SystemSoftware.exe", 29417888,
                "9b42b84e881769d681e09f62a1b51532616b2e6a2d5d99d0ccae6eb5fbbc208c", listOf(C + "PhysX_9.23.1019_SystemSoftware.exe", "/s"))),
            listOf("Program Files (x86)/NVIDIA Corporation/PhysX/Engine/86C5F4F22ECD/APEX_Particles_x64.dll"),
            more = listOf("physxloader", "physxloader64", "physxcooking", "physxcooking64", "physxcore", "physxcore64", "physxdevice", "physxdevice64")
        ),
        vc("2015 to 2022", "14.44", "Most newer games. Helps when a game stops with an error in msvcp140.dll or vcruntime140.dll.",
            "https://visualstudio.microsoft.com/license-terms/vs2022-cruntime/",
            Triple("$VS/ced55bd0-7b56-4221-832d-ba87f2f40e8c/0C09F2611660441084CE0DF425C51C11E147E6447963C3690F97E0B25C55ED64/VC_redist.x86.exe", 13953392,
                "0c09f2611660441084ce0df425c51c11e147e6447963c3690f97e0b25c55ed64"),
            Triple("$VS/ced55bd0-7b56-4221-832d-ba87f2f40e8c/CC0FF0EB1DC3F5188AE6300FAEF32BF5BEEBA4BDD6E8E445A9184072096B713B/VC_redist.x64.exe", 25635768,
                "cc0ff0eb1dc3f5188ae6300faef32bf5beeba4bdd6e8e445a9184072096b713b"),
            QUIET, both("msvcp140.dll", "vcruntime140.dll"),
            "concrt140 msvcp140 msvcp140_1 msvcp140_2 msvcp140_atomic_wait msvcp140_codecvt_ids vcamp140 vccorlib140 vcomp140 vcruntime140 vcruntime140_1", "mfc140 mfc140u", licence = true),
        vc("2013", "12.0.40664", "Games from about 2013 to 2016. Helps when a game stops with an error in msvcp120.dll or msvcr120.dll.", page(40784),
            Triple("$VS/10912113/5da66ddebb0ad32ebd4b922fd82e8e25/vcredist_x86.exe", 6510136, "53b605d1100ab0a88b867447bbf9274b5938125024ba01f5105a9e178a3dcdbd"),
            Triple("$VS/10912041/cee5d6bca2ddbcd039da727bf4acb48a/vcredist_x64.exe", 7200744, "a4bba7701e355ae29c403431f871a537897c363e215cafe706615e270984f17c"),
            QUIET, both("msvcp120.dll", "msvcr120.dll"), "atl120 msvcp120 msvcr120 vcomp120", "mfc120 mfc120u"),
        vc("2012", "11.0.61030", "Games from about 2012 to 2014. Helps when a game stops with an error in msvcp110.dll or msvcr110.dll.", page(30679),
            Triple("$MS/1/6/B/16B06F60-3B20-4FF2-B699-5E9B7962F9AE/VSU_4/vcredist_x86.exe", 6554576, "b924ad8062eaf4e70437c8be50fa612162795ff0839479546ce907ffa8d6e386"),
            Triple("$MS/1/6/B/16B06F60-3B20-4FF2-B699-5E9B7962F9AE/VSU_4/vcredist_x64.exe", 7186992, "681be3e5ba9fd3da02c09d7e565adfa078640ed66a0d58583efad2c1e3cc4064"),
            QUIET, both("msvcp110.dll", "msvcr110.dll"), "atl110 msvcp110 msvcr110 vcomp110", "mfc110 mfc110u"),
        vc("2010", "10.0.40219", "Games from about 2010 to 2013. Helps when a game stops with an error in msvcp100.dll or msvcr100.dll.", page(26999),
            Triple("$MS/1/6/5/165255E7-1014-4D0A-B094-B6A430A6BFFC/vcredist_x86.exe", 8993744, "99dce3c841cc6028560830f7866c9ce2928c98cf3256892ef8e6cf755147b0d8"),
            Triple("$MS/1/6/5/165255E7-1014-4D0A-B094-B6A430A6BFFC/vcredist_x64.exe", 10277328, "f3b7a76d84d23f91957aa18456a14b4e90609e4ce8194c5653384ed38dada6f3"),
            listOf("/quiet", "/norestart"), both("msvcp100.dll", "msvcr100.dll"), "atl100 msvcp100 msvcr100 vcomp100", "mfc100 mfc100u"),
        vc("2008", "9.0.30729", "Games from about 2008 to 2011. Helps when a game stops with an error in msvcp90.dll or msvcr90.dll.", page(26368),
            Triple("$MS/5/D/8/5D8C65CB-C849-4025-8E95-C3966CAFD8AE/vcredist_x86.exe", 4483040, "8742bcbf24ef328a72d2a27b693cc7071e38d3bb4b9b44dec42aa3d2c8d61d92"),
            Triple("$MS/5/D/8/5D8C65CB-C849-4025-8E95-C3966CAFD8AE/vcredist_x64.exe", 5211080, "c5e273a4a16ab4d5471e91c7477719a2f45ddadb76c7f98a38fa5074a6838654"),
            listOf("/q"), sxs("vc90", "msvcr90.dll"), "atl90 msvcm90 msvcp90 msvcr90 vcomp90", "mfc90 mfc90u"),
        vc("2005", "8.0.61000", "Games from about 2005 to 2008. Helps when a game stops with an error in msvcp80.dll or msvcr80.dll.", page(26347),
            Triple("$MS/8/B/4/8B42259F-5D70-43F4-AC2E-4B208FD8D66A/vcredist_x86.EXE", 2710520, "8648c5fc29c44b9112fe52f9a33f80e7fc42d10f3b5b42b2121542a13e44adfd"),
            Triple("$MS/8/B/4/8B42259F-5D70-43F4-AC2E-4B208FD8D66A/vcredist_x64.EXE", 3179000, "4487570bd86e2e1aac29db2a1d0a91eb63361fcaac570808eb327cd4e0e2240d"),
            listOf("/Q"), sxs("vc80", "msvcr80.dll"), "atl80 msvcm80 msvcp80 msvcr80 vcomp", "mfc80 mfc80u"),
        Requirement(
            "directx", "DirectX 9 to 11 helper files", "June 2010", "The d3dx files of games from about 2005 to 2012. Helps when a game shows wrong effects, or names a d3dx9 or d3dcompiler file. " +
                "Direct3D itself stays with DXVK, and the sound with Wine.",
            "Microsoft", page(8109), false,
            listOf(ReqFile("$MS/8/4/A/84A35BF1-DAFE-4AE8-82AF-AD2AE20B6B14/directx_Jun2010_redist.exe", 100275120, "053f76dcbb28802e23341b6a787e3b0791c0fa5c8d4d011b1044172dbf89c73b",
                listOf(C + "directx_Jun2010_redist.exe", "/Q", "/C", "/T:${C}dx"), listOf(C + "dx\\DXSETUP.exe", "/silent"))),
            both("d3dx9_43.dll", "d3dx10_43.dll", "d3dx11_43.dll"), D3DX, on = D3DX.joinToString(",", ";", "=n,b") + SOUND, off = D3DX.joinToString(",", ";", "=b,n") + SOUND
        )
    )

    fun find(id: String) = ALL.firstOrNull { it.id == id }
    fun forDll(name: String) = name.lowercase().removeSuffix(".dll").let { n -> ALL.firstOrNull { n in it.dlls || n in it.more } }
    fun owns(url: String) = ALL.any { r -> r.files.any { it.url == url } }

    /** 0, or the last 8 bits of 3010 and 1641 (done, Windows should restart) and of 1638 (a newer version is there): Wine passes on no more. */
    internal fun accepted(code: Int) = code in setOf(0, 3010 and 255, 1641 and 255, 1638 and 255)

    /** Files at [path] below [dir], whatever the case of their names. A part that ends with * is only the start of a name. */
    internal fun find(dir: File, path: String): List<File> = path.split('/').fold(listOf(dir)) { at, part ->
        at.flatMap { d ->
            if (File(d, part).exists()) listOf(File(d, part))
            else d.listFiles { f -> if (part.endsWith("*")) f.name.startsWith(part.dropLast(1), true) else f.name.equals(part, true) }?.toList().orEmpty()
        }
    }

    /** Whether [f] is Wine's own version of a DLL. Wine marks them there itself. */
    internal fun isWines(f: File): Boolean = try {
        val b = ByteArray(96)
        val n = f.inputStream().use { it.read(b) }
        n == 96 && String(b, 64, 32, Charsets.ISO_8859_1).let { it.startsWith("Wine builtin DLL") || it.startsWith("Wine placeholder DLL") }
    } catch (_: IOException) { false }

    private fun drive(prefix: File) = File(prefix, ".wine/drive_c")
    private fun read(prefix: File) = ContainerManager.readJson(File(prefix, FILE))
    private fun save(prefix: File, json: JSONObject) = ContainerManager.replaceText(File(prefix, FILE), json.toString(2))
    /** Wine Mono has Wine's mark too, so the mark counts only where Proton has a version of its own. */
    private fun proven(prefix: File, r: Requirement) = r.proof.all { p -> find(drive(prefix), p).any { it.isFile && !(r.hasOwn && isWines(it)) } }

    /** What is in the Windows files in [prefix]. Never "installed" without the files. */
    fun state(prefix: File, r: Requirement): State = when (read(prefix).optJSONObject(r.id)?.optString("state")) {
        "installed" -> if (proven(prefix, r)) State.INSTALLED else State.NONE
        "installing" -> State.INTERRUPTED
        else -> State.NONE
    }

    fun isOn(prefix: File, r: Requirement) = read(prefix).optJSONObject(r.id)?.optBoolean("on", true) ?: true
    /** Whether games load the installed files. The files stay. */
    fun setOn(prefix: File, r: Requirement, on: Boolean) = read(prefix).let { j -> j.optJSONObject(r.id)?.put("on", on); save(prefix, j) }

    /** What to append to WINEDLLOVERRIDES: a later entry replaces an earlier one. Nothing for a prefix without requirements. */
    fun overrides(prefix: File): String {
        if (!File(prefix, FILE).isFile) return ""
        return ALL.filter { it.hasSwitch && state(prefix, it) == State.INSTALLED }.joinToString("") { if (isOn(prefix, it)) it.on else it.off }
    }

    /**
     * Installs [r] from the [loaded] files into [prefix], of which the caller is the only user. [run]: see [ContainerManager.install].
     * Returns why it failed, null when all is well.
     */
    internal fun install(prefix: File, r: Requirement, loaded: List<File>, run: (List<String>) -> Int): String? {
        val stage = File(drive(prefix), STAGE)
        val json = read(prefix)
        // cleanUp() before this has put back what an interrupted one had moved.
        for (id in json.keys().asSequence().toList()) if (json.optJSONObject(id)?.optString("state") == "installing") json.remove(id)
        save(prefix, json.put(r.id, JSONObject().put("state", "installing")))
        val why = try {
            if (!stage.mkdirs()) throw IOException("could not create ${stage.name}")
            // An installer keeps a file with the same or a newer version, and Wine's own have such versions. So they go out of the way.
            for (d in ComponentPrefix.DIRS) for (n in r.dlls) {
                val own = File(drive(prefix), "windows/$d/$n.dll")
                if (isWines(own)) move(own, File(stage, "wine/$d/$n.dll"))
            }
            for ((f, from) in r.files.zip(loaded)) if (f.name.endsWith(".zip")) SafeZip.unpack(from, stage, 64L shl 20) else from.copyTo(File(stage, f.name))
            val bad = r.files.asSequence().flatMap { it.steps.asSequence() }.map { run(it) }.firstOrNull { !accepted(it) }
            when {
                bad != null -> failed(bad)
                !proven(prefix, r) -> "The installer ended without an error, but its files are not there. Nothing is marked as installed."
                else -> null
            }
        } catch (e: IOException) { Log.w("PanPlay", "requirement ${r.id}", e); "The files could not be prepared: ${e.message}" }
        if (why == null) save(prefix, read(prefix).put(r.id, JSONObject().put("state", "installed").put("on", true)))
        cleanUp(prefix)
        if (why != null) save(prefix, read(prefix).apply { remove(r.id) })
        return why
    }

    private fun failed(code: Int) = when (code) {
        1603 and 255 -> "The installer stopped with an error of its own (probably 1603)."
        NO_DLL -> "The installer could not start: a Windows file that it needs is missing (exit code $NO_DLL)."
        else -> "The installer stopped with exit code $code."
    } + " Nothing is marked as installed. The launcher log in Settings, Logs, has its output."

    private fun move(from: File, to: File) {
        to.parentFile?.mkdirs()
        if (!from.renameTo(to)) throw IOException("could not move ${from.name}")
    }

    /**
     * Deletes the work folder of an installation, and puts Wine's own DLLs back: all of them when it did not finish, else those that the
     * maker's package does not have. Called before every start too, for one that was killed.
     */
    fun cleanUp(prefix: File) {
        val stage = File(drive(prefix), STAGE)
        if (!stage.exists()) return
        val json = read(prefix)
        val unfinished = json.keys().asSequence().any { json.optJSONObject(it)?.optString("state") == "installing" }
        try {
            for (d in ComponentPrefix.DIRS) for (f in File(stage, "wine/$d").listFiles().orEmpty()) {
                val there = find(drive(prefix), "windows/$d/${f.name}") // the maker's can be in capitals, and Windows knows only one of them
                if (unfinished || there.isEmpty()) {
                    there.forEach { it.delete() }
                    move(f, File(drive(prefix), "windows/$d/${f.name}"))
                }
            }
            ContentManager.deleteTree(stage)
        } catch (e: IOException) { Log.w("PanPlay", "requirements: clean up", e) } // the next start tries again
    }

    /** What is being installed now or was last, with its result in [task]. */
    class Job(val use: String, val id: String)
    var job by mutableStateOf<Job?>(null); private set
    /** shortcut: no foreground service, so Android may stop a long installation in the background, which then counts as interrupted. Add one if that happens. */
    val task = DownloadTask()
    /** The installer runs: it can be stopped, but not without a trace like a download. */
    var running by mutableStateOf(false); private set

    fun start(context: Context, use: String, r: Requirement) {
        if (task.progress != null) return
        val ctx = context.applicationContext
        job = Job(use, r.id)
        task.start("Connecting to ${URL(r.files[0].url).host}…") { load(ctx, use, r) }
    }

    private suspend fun load(ctx: Context, use: String, r: Requirement) = coroutineScope {
        // Unpacked they need more than twice their size, and for a moment there are two copies.
        val need = 4 * r.size + (100L shl 20) - r.files.sumOf { HttpLoad.loaded(ctx.cacheDir, it.url) }
        if (ctx.filesDir.usableSpace < need) throw UserMessage("Not enough free space: ${mib(need)} needed while installing, ${mib(ctx.filesDir.usableSpace)} free.")
        val loaded = ArrayList<File>()
        try {
            for (f in r.files) loaded += download(ctx, f)
            install(ctx, use, r, loaded)
        } finally { loaded.forEach { it.delete() } }
    }

    private suspend fun CoroutineScope.download(ctx: Context, f: ReqFile): File {
        val part = HttpLoad.fileFor(ctx.cacheDir, f.url)
        var shown = -1L
        try {
            HttpLoad.load(URL(f.url), part, f.sha256) { got ->
                ensureActive()
                if (got > f.size) throw SecurityException("larger than the expected ${f.size} bytes")
                if (got shr 18 != shown) {
                    shown = got shr 18
                    task.progress = "Downloading ${f.name}: ${mib(got)} of ${mib(f.size)}" to got.toFloat() / f.size
                }
            }
        } catch (e: IOException) {
            if (e is UserMessage || e.message?.contains("ENOSPC") == true) throw e
            throw UserMessage("The download from ${URL(f.url).host} failed. Check your internet connection and try again. (${e.message})")
        }
        return part
    }

    private suspend fun CoroutineScope.install(ctx: Context, use: String, r: Requirement, loaded: List<File>) {
        while (true) {
            ensureActive()
            if (!ContainerManager.isRunning()) {
                task.progress = "Installing ${r.title}. This can take some minutes." to null
                running = true
                val why = try { ContainerManager.install(ctx, use, r.on, { Log.i("PanPlayInstall", it) }) { prefix, run -> install(prefix, r, loaded, run) } } finally { running = false }
                if (why == null) return
                if (why != ContainerManager.BUSY) throw UserMessage(why)
            }
            task.progress = "Waiting until the running game has ended…" to null
            delay(2000)
        }
    }

    /** Ends the download, or the installer. */
    fun cancel(ctx: Context) = if (running) { Thread({ ContainerManager.stop(ctx.applicationContext) }, "stop-installer").start() } else task.cancel()
}
