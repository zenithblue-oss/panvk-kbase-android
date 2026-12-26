// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale

/** How a run ended, in plain words. [bad]: a crash, or a start that failed. [ok]: it did what it should. [needs]: id of the
 * [Requirement] that would help. */
data class RunResult(val title: String, val detail: String = "", val bad: Boolean = false, val needs: String = "", val ok: Boolean = false)

private val LOST = Regex("(?i)device[_ ]lost")
/** Whether a log says that the driver lost the GPU. */
internal fun lostGpu(log: String) = LOST.containsMatchIn(log)

private val UNHANDLED = Regex("""^wine: (Unhandled .+?)(?:, starting debugger.*)?$""")
/** What Wine says of a program that it ends after a crash, else null. */
internal fun wineCrash(line: String) = UNHANDLED.find(line.trimEnd())?.groupValues?.get(1)

/** Exit code of a program that Windows could not load: 0xC0000135, of which Wine passes on the last 8 bits. Wine uses it for other reasons too. */
internal const val NO_DLL = 53
private val NEEDED = Regex("""Library (\S+) \(which is needed by L"(.+)"\) not found""")
private val IL_ONLY = Regex("""(mscoree\.dll) not found, IL-only binary L"(.+)" cannot be loaded""")
private val NOT_STARTED = Regex("""Importing dlls for L"(.+)" failed, status c0000135""")
/** A DLL that Wine did not find, and the file that needs it. Or the program that did not start for that reason, and "". Else null. */
internal fun missingDll(line: String): Pair<String, String>? =
    (NEEDED.find(line) ?: IL_ONLY.find(line))?.let { it.groupValues[1] to it.groupValues[2].substringAfterLast('\\') }
        ?: NOT_STARTED.find(line)?.let { it.groupValues[1].substringAfterLast('\\') to "" }

/** Wine reports the innermost DLL first and the program last. So from the last one back to the DLL that was not there itself. */
internal fun missingRoot(all: List<Pair<String, String>>): String {
    var at = all.lastOrNull() ?: return ""
    for (p in all.asReversed()) if (p.second.equals(at.first, true)) at = p
    return if (at.second.isEmpty()) "" else at.first
}

private fun missingText(dll: String, r: Requirement?) = "The program needs $dll, which Wine could not load (exit code $NO_DLL)." +
    (r?.let { " It belongs to ${it.title}. You can install that on the page \"Game requirements\"." } ?: "")

/**
 * [started]: Wine ran. [exit]: null without an exit code; it is the one of the started program, which can be a launcher that ended long
 * before the game. [checks]: see [BuiltinTests.checks]. [why]: what is known of a failed start. [crash]: see [ContainerManager.RunInfo.crash].
 * [missing]: see [ContainerManager.RunInfo.missing].
 */
internal fun plainResult(
    started: Boolean, deviceLost: Boolean, stopped: Boolean, exit: Int?, checks: String = "", why: String = "", crash: String = "", missing: String = ""
): RunResult = when {
    !started -> RunResult("Did not start", why.ifEmpty { "Wine was not started. The launcher log says why." }, bad = true)
    deviceLost -> RunResult("Crashed", "The game ended unexpectedly. The graphics driver lost the GPU (VK_ERROR_DEVICE_LOST).", bad = true)
    stopped -> RunResult("Stopped by you")
    exit == null -> RunResult("Crashed", "The run broke off without an exit code.", bad = true)
    checks.isNotEmpty() && (exit == 0 || exit == 1 && checks.contains("failed", ignoreCase = true)) -> RunResult("Test finished", BuiltinTests.checksText(checks), ok = true)
    crash.isNotEmpty() -> RunResult("Crashed", "The game ended unexpectedly. $crash", bad = true)
    exit == 0 -> RunResult("Ended normally", ok = true)
    exit > 128 -> RunResult("Crashed", when (exit - 128) {
        4 -> "The program ran an instruction that this device does not have (SIGILL)."
        6 -> "The program stopped itself after an error (SIGABRT)."
        7, 11 -> "The program used memory that is not its own (${if (exit == 135) "SIGBUS" else "SIGSEGV"})."
        9 -> "Android or another program ended it (SIGKILL), often because the memory was full."
        else -> "Wine was ended by signal ${exit - 128}."
    }, bad = true)
    exit == NO_DLL && missing.isNotEmpty() -> Requirements.forDll(missing).let { RunResult("A Windows file is missing", missingText(missing, it), bad = true, needs = it?.id.orEmpty()) }
    else -> RunResult("Ended with an error", "Exit code $exit", bad = true)
}

/** Of a session.json, also of an older version. */
internal fun plainResult(s: JSONObject): RunResult {
    val reason = s.optString("reason")
    return plainResult(
        !reason.startsWith("No Wine run") && !reason.startsWith("Launch failed"), s.optBoolean("deviceLost"), s.optBoolean("userStopped"),
        if (s.isNull("exit")) null else s.optInt("exit"), s.optString("checks"), crash = s.optString("wineCrash"), missing = s.optString("missingDll")
    )
}

internal fun durationText(sec: Long) = when {
    sec < 60 -> "$sec s"
    sec < 3600 -> "${sec / 60} min ${sec % 60} s"
    else -> "${sec / 3600} h ${sec % 3600 / 60} min"
}

/** (label, value) of what is known about a session. [perf]: see [PerfRecorder.summary]. */
internal fun sessionFacts(s: JSONObject, perf: JSONObject): List<Pair<String, String>> {
    val info = s.optJSONObject("manifestInfo") ?: JSONObject()
    val used = info.optJSONObject("components") ?: JSONObject()
    fun fps(key: String) = perf.optDouble(key).takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f", it) }
    fun version(type: String, old: String? = null) = (used.optString(type).ifEmpty { old?.let { info.optJSONObject(it) }?.optString("version").orEmpty() })
        .takeIf { it.isNotEmpty() && it != "none" && it != "null" }?.let(::versionLabel)
    val driver = info.optJSONObject("driver")
    return listOf(
        "Duration" to durationText(s.optLong("durationSec")),
        "Average FPS" to fps("avgFps"), "1% low FPS" to fps("low1Fps"),
        "Graphics API" to RenderApi.usedText(s.optString("api")),
        "Driver" to driver?.let { listOf(it.optString("name"), it.optString("version")).filter { t -> t.isNotEmpty() }.distinct().joinToString(" ") },
        "DXVK" to version("DXVK", "dxvk"), "vkd3d-proton" to version("VKD3D"), "Mesa (OpenGL)" to version(RenderApi.MESA_TYPE),
        "Proton" to version("Proton", "wine"), "FEX" to version("FEXCore"), "Box64" to version("Box64"),
        "Resolution" to info.optString("resolution"),
        "Exit code" to if (s.isNull("exit")) "None" else "${s.optInt("exit")}",
        "Tombstone" to if (s.isNull("tombstone")) null else s.optString("tombstone")
    ).mapNotNull { (k, v) -> v?.takeIf { it.isNotEmpty() }?.let { k to it } }
}

/** What a log file is about, in the order of the page. */
enum class LogGroup(val title: String) {
    WINE("Wine"), GRAPHICS("DXVK and vkd3d-proton"), DRIVER("Graphics driver"), GAME("Game engine"), LAUNCHER("Launcher"), ANDROID("Android and device")
}

internal fun logGroup(name: String) = when {
    name.startsWith("wine-run") -> LogGroup.WINE
    name.startsWith("dxvk-") || name.startsWith("vkd3d") -> LogGroup.GRAPHICS
    name.startsWith("mesa-") -> LogGroup.DRIVER
    name.startsWith("unity-") -> LogGroup.GAME
    name.startsWith("logcat") || name.startsWith("device") -> LogGroup.ANDROID
    else -> LogGroup.LAUNCHER
}

/** The parts of config.txt: "== Title ==" and what follows it. */
internal fun configParts(text: String): List<Pair<String, String>> =
    Regex("""^== (.+) ==$""", RegexOption.MULTILINE).findAll(text).toList().let { heads ->
        heads.mapIndexed { i, h -> h.groupValues[1] to text.substring(h.range.last + 1, heads.getOrNull(i + 1)?.range?.first ?: text.length).trim() }
    }

/**
 * The lines of a log file. Only where they start is in memory, so that the size of the file does not matter; a line is read when it is
 * shown. Lines end with \n, as in the files that the parts of a session write.
 */
class LogText(file: File) : Closeable {
    private val starts: LongArray
    private val data = RandomAccessFile(file, "r")
    val size get() = starts.size - 1

    init {
        var at = LongArray(1024)
        var n = 1
        var pos = 0L
        fun add(p: Long) { if (n == at.size) at = at.copyOf(n * 2); at[n++] = p }
        file.inputStream().use { s ->
            val b = ByteArray(1 shl 16)
            while (true) {
                val r = s.read(b)
                if (r < 0) break
                for (i in 0 until r) if (b[i] == '\n'.code.toByte()) add(pos + i + 1)
                pos += r
            }
        }
        if (at[n - 1] < pos) add(pos) // the last line has no end
        starts = at.copyOf(n)
    }

    /** Line [i] from 0 on. Only the start of a very long one. Empty when the page was closed during a search. */
    fun line(i: Int): String = synchronized(data) {
        val all = starts[i + 1] - starts[i]
        val b = ByteArray(minOf(all, MAX_LINE).toInt())
        try {
            data.seek(starts[i])
            data.readFully(b)
        } catch (_: IOException) { return "" }
        String(b, Charsets.UTF_8).trimEnd('\n', '\r') + if (all > MAX_LINE) "…" else ""
    }

    /** Which of [rows], numbers of lines, [match]: their places in it. Null: all lines. [go]: false ends the search. */
    fun find(rows: IntArray? = null, go: () -> Boolean = { true }, match: (String) -> Boolean): IntArray {
        var out = IntArray(256)
        var n = 0
        for (i in 0 until (rows?.size ?: size)) {
            if (i % 256 == 0 && !go()) break
            if (match(line(rows?.get(i) ?: i))) { if (n == out.size) out = out.copyOf(n * 2); out[n++] = i }
        }
        return out.copyOf(n)
    }

    override fun close() = synchronized(data) { data.close() }

    private companion object { const val MAX_LINE = 4000L }
}

/** An error or a warning of a session. [line]: where it is first, from 0 on. [count]: how often it is in [file]. */
class Problem(val text: String, val file: String, val line: Int, val error: Boolean) { var count = 1 }

// Times, process and thread numbers, addresses and counters: what differs between two of the same message.
private val VARYING = Regex("""^\d\d-\d\d [\d:.]+\s+\d+\s+\d+ |^(?:[0-9a-f]{4}:)+|0x[0-9a-fA-F]+|\d+""")
private const val MAX_PROBLEMS = 1000

/** Files that repeat or only describe what is in the others. */
private fun hasProblems(name: String) = !name.endsWith(".json") && name !in setOf("summary.txt", "device.txt", "config.txt", "mesa-panvk.txt")

/**
 * Errors, then warnings, each message once. The launcher log repeats the output of Wine: a message counts in the first file that has
 * it, and [files] must have Wine's one first.
 */
internal fun problems(files: List<File>): List<Problem> {
    val found = LinkedHashMap<String, Problem>()
    for (f in files.filter { hasProblems(it.name) }) LogText(f).use { log ->
        val logcat = f.name.startsWith("logcat") // most of it is from Android itself: only what it marks as one
        for (i in 0 until log.size) {
            val l = log.line(i)
            val error = SessionLogs.isError(l) && (!logcat || " E " in l || " F " in l)
            if (!error && !(SessionLogs.isWarn(l) && (!logcat || " W " in l))) continue
            val key = VARYING.replace(l, "#").trim()
            val old = found[key]
            if (old == null) { if (found.size < MAX_PROBLEMS) found[key] = Problem(l.trim(), f.name, i, error) }
            else if (old.file == f.name) old.count++
        }
    }
    return found.values.sortedBy { !it.error }
}
