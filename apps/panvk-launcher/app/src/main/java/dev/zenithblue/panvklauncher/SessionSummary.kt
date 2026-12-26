// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.annotation.StringRes
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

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

private fun missingText(dll: String, r: Requirement?) =
    if (r == null) Lang.s(R.string.run_missing_dll, dll, NO_DLL) else Lang.s(R.string.run_missing_dll_known, dll, NO_DLL, r.title, Words(R.string.settings_requirements_title))

/**
 * [started]: Wine ran. [exit]: null without an exit code; it is the one of the started program, which can be a launcher that ended long
 * before the game. [checks]: see [BuiltinTests.checks]. [why]: what is known of a failed start. [crash]: see [ContainerManager.RunInfo.crash].
 * [missing]: see [ContainerManager.RunInfo.missing].
 */
internal fun plainResult(
    started: Boolean, deviceLost: Boolean, stopped: Boolean, exit: Int?, checks: String = "", why: String = "", crash: String = "", missing: String = ""
): RunResult = when {
    !started -> RunResult(Lang.s(R.string.run_not_started), why.ifEmpty { Lang.s(R.string.run_not_started_text) }, bad = true)
    deviceLost -> RunResult(Lang.s(R.string.run_crashed), Lang.s(R.string.run_lost_gpu), bad = true)
    stopped -> RunResult(Lang.s(R.string.run_stopped))
    exit == null -> RunResult(Lang.s(R.string.run_crashed), Lang.s(R.string.run_no_code), bad = true)
    checks.isNotEmpty() && (exit == 0 || exit == 1 && checks.contains("failed", ignoreCase = true)) -> RunResult(Lang.s(R.string.run_test_finished), BuiltinTests.checksText(checks), ok = true)
    crash.isNotEmpty() -> RunResult(Lang.s(R.string.run_crashed), Lang.s(R.string.run_crashed_text, crash), bad = true)
    exit == 0 -> RunResult(Lang.s(R.string.run_ended), ok = true)
    exit > 128 -> RunResult(Lang.s(R.string.run_crashed), when (exit - 128) {
        4 -> Lang.s(R.string.run_sigill)
        6 -> Lang.s(R.string.run_sigabrt)
        7, 11 -> Lang.s(R.string.run_sigsegv, if (exit == 135) "SIGBUS" else "SIGSEGV")
        9 -> Lang.s(R.string.run_sigkill)
        else -> Lang.s(R.string.run_signal, exit - 128)
    }, bad = true)
    exit == NO_DLL && missing.isNotEmpty() -> Requirements.forDll(missing).let { RunResult(Lang.s(R.string.run_missing_file), missingText(missing, it), bad = true, needs = it?.id.orEmpty()) }
    else -> RunResult(Lang.s(R.string.run_error), Lang.s(R.string.run_exit_code, exit), bad = true)
}

/** Of a session.json, also of an older version. */
internal fun plainResult(s: JSONObject): RunResult {
    val reason = s.optString("reason")
    return plainResult(
        !reason.startsWith("No Wine run") && !reason.startsWith("Launch failed"), s.optBoolean("deviceLost"), s.optBoolean("userStopped"),
        if (s.isNull("exit")) null else s.optInt("exit"), s.optString("checks"), crash = s.optString("wineCrash"), missing = s.optString("missingDll")
    )
}

internal fun durationText(sec: Long) = duration(sec, seconds = true).toString()

/** (label, value) of what is known about a session. [perf]: see [PerfRecorder.summary]. */
internal fun sessionFacts(s: JSONObject, perf: JSONObject): List<Pair<String, String>> {
    val info = s.optJSONObject("manifestInfo") ?: JSONObject()
    val used = info.optJSONObject("components") ?: JSONObject()
    fun fps(key: String) = perf.optDouble(key).takeIf { it > 0 }?.let { Lang.number("%.1f", it) }
    fun version(type: String, old: String? = null) = (used.optString(type).ifEmpty { old?.let { info.optJSONObject(it) }?.optString("version").orEmpty() })
        .takeIf { it.isNotEmpty() && it != "none" && it != "null" }?.let(::versionLabel)
    val driver = info.optJSONObject("driver")
    return listOf(
        Lang.s(R.string.run_duration) to durationText(s.optLong("durationSec")),
        Lang.s(R.string.run_average_fps) to fps("avgFps"), Lang.s(R.string.run_low_fps) to fps("low1Fps"),
        Lang.s(R.string.session_api) to RenderApi.usedText(s.optString("api")),
        Lang.s(R.string.run_driver) to driver?.let { listOf(it.optString("name"), it.optString("version")).filter { t -> t.isNotEmpty() }.distinct().joinToString(" ") },
        "DXVK" to version("DXVK", "dxvk"), "vkd3d-proton" to version("VKD3D"), "Mesa (OpenGL)" to version(RenderApi.MESA_TYPE),
        "Proton" to version("Proton", "wine"), "FEX" to version("FEXCore"), "Box64" to version("Box64"),
        Lang.s(R.string.game_resolution) to info.optString("resolution"),
        Lang.s(R.string.run_code) to if (s.isNull("exit")) Lang.s(R.string.run_code_none) else "${s.optInt("exit")}",
        Lang.s(R.string.run_tombstone) to if (s.isNull("tombstone")) null else s.optString("tombstone")
    ).mapNotNull { (k, v) -> v?.takeIf { it.isNotEmpty() }?.let { k to it } }
}

/** What a log file is about, in the order of the page. */
enum class LogGroup(@param:StringRes val title: Int) {
    WINE(R.string.run_group_wine), GRAPHICS(R.string.run_group_graphics), DRIVER(R.string.session_driver), GAME(R.string.run_group_game),
    LAUNCHER(R.string.run_group_launcher), ANDROID(R.string.run_group_android)
}

internal fun logGroup(name: String) = when {
    name.startsWith("wine-run") -> LogGroup.WINE
    name.startsWith("dxvk-") || name.startsWith("vkd3d") -> LogGroup.GRAPHICS
    name.startsWith("mesa-") -> LogGroup.DRIVER
    name.startsWith("unity-") -> LogGroup.GAME
    name.startsWith("logcat") || name.startsWith("device") -> LogGroup.ANDROID
    else -> LogGroup.LAUNCHER
}

/** The headings of config.txt, which stays English, for the page. */
private val PARTS = mapOf(
    "Shortcut" to R.string.sessions_part_game, "FEX mode" to R.string.sessions_part_fex, "Controller config" to R.string.sessions_part_controller,
    "Wine command" to R.string.sessions_part_command, "Environment (as passed to Wine)" to R.string.sessions_part_environment, "Device" to R.string.sessions_part_device
)
internal fun partTitle(heading: String) = PARTS[heading]?.let { Lang.s(it) } ?: heading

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
