// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every text that a person can see stands in res/values, so that it can be translated. A literal with a word in it fails here, except for
 * what the rules below take for code. What is left and is right has a line with its reason in src/test/resources/hard-coded-texts.txt.
 */
class HardCodedTextTest {
    private val sources = File("src/main/java").walkTopDown().filter { it.extension == "kt" || it.extension == "java" }.sortedBy { it.path }.toList()

    /** Lines "file | text | reason". The text * stands for the whole file. */
    private val allowed = File("src/test/resources/hard-coded-texts.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
        l.split(" | ").also { assertTrue("file | text | reason: $l", it.size == 3 && it.all(String::isNotBlank)) }
    }

    @Test fun textsStandInTheResources() {
        val used = mutableSetOf<List<String>>()
        val bad = sources.filter { it.name !in NOT_YET_MOVED }.flatMap { f ->
            hardCoded(f.readText()).filter { (_, text) ->
                val line = allowed.firstOrNull { it[0] == f.name && (it[1] == "*" || it[1] == text.trim()) }
                line?.let { used += it }
                line == null
            }.map { (line, text) -> "${f.name}:$line \"$text\"" }
        }
        assertEquals("Move these to res/values (or into hard-coded-texts.txt with a reason)", "", bad.joinToString("\n"))
        assertEquals("exceptions that nobody needs any more", emptyList<Any>(), allowed.filter { it[0] !in NOT_YET_MOVED } - used)
    }

    @Test fun listedFilesExist() {
        val names = sources.map { it.name }
        assertEquals(emptyList<String>(), NOT_YET_MOVED.filter { it !in names })
        assertEquals(emptyList<String>(), allowed.map { it[0] }.filter { it !in names })
    }

    private fun texts(code: String) = hardCoded(code).map { it.second }

    @Test fun findsNewTexts() {
        assertEquals(listOf("Hello there"), texts("Text(\"Hello there\")"))
        assertEquals(listOf("off"), texts("Text(if (x) \"off\" else \"\$n\")"))
        assertEquals(listOf("Saved"), texts("android.widget.Toast.makeText(ctx, \"Saved\", Toast.LENGTH_LONG).show()"))
        assertEquals(listOf("Frame rate", "Load"), texts("val rows = listOf(\"fps\" to \"Frame rate\", \"load\" to \"Load\")"))
        assertEquals(listOf("Top left"), texts("enum class Spot(val label: String) { TOP_LEFT(\"Top left\") }"))
        assertEquals(listOf("clear"), texts("Icon(Icons.Close, contentDescription = \"clear\")"))
        assertEquals(listOf("Error: {text}"), texts("Modifier.semantics { contentDescription = \"Error: \${text}\" }"))
        assertEquals(listOf(" (custom)"), texts("val a = b + \" (custom)\""))
        assertEquals(listOf("Not enough space"), texts("throw UserMessage(\"Not enough space\")"))
        assertEquals(listOf("inside"), texts("log(\"no\"); Text(\"\${f(\"a.b\")} \${if (x) \"inside\" else \"\"}\")"))
        assertEquals(listOf("{gb(kb)} GB", "\$sec s"), texts("val a = \"\${gb(kb)} GB\"; val b = \"\$sec s\""))
        assertEquals(listOf("PanPlay's Proton"), texts("val a = \"PanPlay's Proton\""))
        assertEquals("a raw text, and the line", listOf(2 to "It is \"so\""), hardCoded("\nval a = \"\"\"It is \"so\"\"\"\""))
        assertEquals("the body of a function with the name of a log", listOf("Hello there"), texts("fun log(a: String) { show(\"Hello there\") }"))
    }

    @Test fun leavesCodeAlone() {
        for (code in listOf(
            "// Text(\"Hello there\")", "/* \"Hello there\" */", "'\"'", "Log.w(\"PanPlay\", \"it failed again\", t)", "addLog(\"Install of \$x failed\")",
            "if (a == \"Some text\") b", "when (a) { \"Some text\" -> 1 }", "a.startsWith(\"HTTP error\")", "Regex(\"License: (.+?)\")",
            "throw IOException(\"Could not move it\")", "require(a) { \"bad repo \$a\" }", "p.getString(\"use_\$type\", \"\")", "File(dir, \"profile.json\")",
            "json.put(\"name\", \"Mesa of us\")", "@Suppress(\"Some thing\")", "val a = \"Mesa-Zink\"", "Text(\"DXVK\")", "Text(\"\${a.name} \$b 12%\")", "val k = \"fpsLimit\"",
            "Text(\"\\n\\n\")", "SettingsEntry(id, words = \"gpu graphics card\" + when (x) { 1 -> \"two words\" })"
        )) assertEquals(code, emptyList<String>(), texts(code))
    }

    private companion object {
        /** Files whose texts are still in the code. Each batch of the move takes its files out. Nothing comes in. */
        val NOT_YET_MOVED = setOf(
            "BindlessTest.kt", "BuiltinXServer.kt", "CloudUpload.kt", "CloudUploadUi.kt", "ComponentChoice.kt", "ComponentInstall.kt", "ComponentSources.kt",
            "ComponentVersionsScreen.kt", "ComponentsScreen.kt", "ContainerCheck.kt", "ContainerDocumentsProvider.kt", "ContainerProblem.kt",
            "ContainerRescue.kt", "Containers.kt", "Contents.kt", "ControllerConfig.kt", "ControllerEditor.kt", "ControllerSlots.kt", "ControlsScreen.kt",
            "DisplayServer.kt", "DownloadQueue.kt", "Downloads.kt", "DownloadsPage.kt", "DriverUpdate.kt", "Drivers.kt", "DriversScreen.kt", "EpicApi.kt",
            "EpicManifest.kt", "EpicPage.kt", "EpicStart.kt", "FpsOverlay.kt", "FpsSlider.kt", "FrameGen.java", "GameAudio.kt", "GameLoop.kt", "GameMenu.kt",
            "GamePages.kt", "GameService.kt", "GameTile.kt", "GamesScreen.kt", "GogApi.kt", "LaunchInfo.kt", "LogViewer.kt", "LogsScreen.kt", "MainActivity.kt",
            "MangoHud.kt", "OldContainers.kt", "PerfReportActivity.kt", "PlayersCard.kt", "ProtonPrefix.kt", "RenderApi.kt", "Requirements.kt",
            "RequirementsScreen.kt", "SessionFlow.kt", "SessionLogs.kt", "SessionLogsActivity.kt", "SessionScreens.kt", "SessionSummary.kt", "SettingsPages.kt",
            "SettingsScreen.kt", "Shortcuts.kt", "ShownGpu.kt", "SteamApi.kt", "SteamClient.kt", "SteamDepots.kt", "SteamGames.kt", "SteamLink.kt",
            "SteamSignInActivity.kt", "SteamStart.kt", "StoreApi.kt", "StoreDownloadService.kt", "StoreInstall.kt", "StorePage.kt", "StoreSignInActivity.kt",
            "StoresScreen.kt", "TouchControls.kt", "TouchLayout.kt", "TouchLayoutEditor.kt", "TouchLayouts.kt", "TouchOverlayView.kt", "UiKit.kt",
            "UploadLogs.kt", "WhatsNew.kt", "XServerActivity.kt"
        )
    }
}

/** A call or bracket that is open where a literal stands, and the name of its present argument or variable. */
private class Open(val call: String, var name: String = "")

/** Line and text of each literal in [s] that looks like a text for people. A template in it is {expression}. */
internal fun hardCoded(s: String): List<Pair<Int, String>> {
    val found = mutableListOf<Pair<Int, String>>()
    val open = ArrayDeque(listOf(Open("")))
    var closed = "" to -1 // the last call and its end: "require(x) { text }"
    fun callBefore(i: Int): String {
        val before = s.substring(maxOf(0, i - 90), i).trimEnd()
        if (before.endsWith(')') && closed.second == i - (s.substring(0, i).length - s.substring(0, i).trimEnd().length)) return closed.first.takeIf { ASSERT.matches(it) } ?: ""
        val m = CALL.find(before) ?: return ""
        return if (m.groupValues[1].isNotEmpty()) "" else m.groupValues[2]
    }

    lateinit var text: (Int) -> Int
    /** Reads code up to its end, or up to the end of a template. */
    fun code(start: Int, template: Boolean): Int {
        val depth = open.size
        var i = start
        while (i < s.length) {
            val c = s[i]
            when {
                s.startsWith("//", i) -> i = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                s.startsWith("/*", i) -> i = s.indexOf("*/", i).let { if (it < 0) s.length else it + 2 }
                c == '"' -> i = text(i)
                c == '\'' -> i = CHAR.matchAt(s, i)?.let { it.range.last + 1 } ?: (i + 1)
                c in "([{" -> { open += Open(if (c == '[') "" else callBefore(i)); i++ }
                c in ")]}" -> {
                    i++
                    if (template && open.size == depth) return i
                    if (open.size > 1) closed = open.removeLast().call to i
                }
                c == ',' || c == ';' || c == '\n' && open.last().call.isEmpty() -> { open.last().name = ""; i++ }
                c == '=' && s.getOrNull(i + 1) != '=' && s[i - 1] !in "=!<>" -> { open.last().name = NAME.find(s.substring(maxOf(0, i - 60), i))?.groupValues?.get(1).orEmpty(); i++ }
                else -> i++
            }
        }
        return i
    }
    text = fun(start: Int): Int {
        val raw = s.startsWith("\"\"\"", start)
        val out = StringBuilder()
        var i = start + if (raw) 3 else 1
        while (i < s.length) when {
            raw && s.startsWith("\"\"\"", i) -> { i += 3; while (s.getOrNull(i) == '"') { out.append('"'); i++ }; break }
            !raw && s[i] == '"' -> { i++; break }
            !raw && s[i] == '\\' -> { out.append(s, i, minOf(i + 2, s.length)); i += 2 }
            s.startsWith("\${", i) -> { val end = code(i + 2, true); out.append(s, i + 1, end); i = end }
            else -> out.append(s[i++])
        }
        if (forPeople(out.toString(), open, s.substring(0, start).trimEnd().takeLast(12), s.substring(i, minOf(i + 40, s.length)).trimStart())) found += s.substring(0, start).count { it == '\n' } + 1 to out.toString()
        return i
    }
    code(0, false)
    return found.sortedBy { it.first }
}

private fun forPeople(text: String, open: List<Open>, before: String, after: String): Boolean {
    val plain = NAMES.replace(text.replace(TEMPLATE, "").replace(ESCAPE, " "), "")
    val unit = UNIT.containsMatchIn(plain)
    if (!unit && !WORD.containsMatchIn(plain)) return false
    if (COMPARED.containsMatchIn(before) || after.startsWith("==") || after.startsWith("!=") || after.startsWith("->")) return false
    // From the inside to the outside: the first call that tells.
    for (o in open.asReversed()) {
        val call = o.call.substringAfterLast('.').removePrefix("@")
        if (o.name in SHOWN_NAME || call in SHOWN) return true
        if (o.name in CODE_NAME || call in CODE || LOG.matches(o.call) || THROWN.matches(call) || ASSERT.matches(call)) return false
    }
    return if (unit) true else if (plain.any(Char::isWhitespace)) PLAIN_WORD.containsMatchIn(plain) else ONE_WORD.matches(plain)
}

private val CALL = Regex("""(?:(\bfun\s+(?:<[^>]*>\s*)?)|(?<![\w.]))((?:[\w@]+\??\.)*@?\w+)$""")
private val CHAR = Regex("""'(\\u[0-9a-fA-F]{4}|\\.|[^'\\])'""")
private val NAME = Regex("""(\w+)(?:\s*:\s*[\w<>?, ]+)?\s*[+]?$""")
private val TEMPLATE = Regex("""\{[^{}]*(?:\{[^{}]*\}[^{}]*)*\}|\$\w+""")
private val ESCAPE = Regex("""\\u[0-9a-fA-F]{4}|\\.""")
private val COMPARED = Regex("""(==|!=)$""")

/** Two letters side by side. */
private val WORD = Regex("""\p{L}{2,}""")
/** One word alone, "Settings" or "Checking…": others without a space are keys, paths, types and so on. In a call of [SHOWN] each word counts. */
private val ONE_WORD = Regex("""\p{Lu}\p{Ll}+[.…:!?]*""")
/** A word between spaces and marks, not a part of a path, a variable or a number. */
private val PLAIN_WORD = Regex("""(?<![\w./:=%$@#<>-])\p{L}[\p{Ll}']+(?![\w/=_@]|[.:-]\w)|'s\s""")
/** After a number that is put in: "$n MiB". */
private val UNIT = Regex("""^\W*\s([KMG]i?B|FPS|°C|h|min|s|ms)\b(?![=:])""")
/** Not translated. */
private val NAMES = Regex(
    """\b(PanPlay|PanProbe|PanVK|Panfrost|Steam|GOG|Epic Games|Epic|DXVK|VKD3D|vkd3d-proton|MangoHud|Proton|Wine|FEX|FEXCore|WOWBox64|Box64|PulseAudio|ALSA|AAudio|Mesa-Zink|Mesa|Zink|GitHub|""" +
        """Vulkan|Direct3D|OpenGL|Mali|Android|Windows|Termux:X11|SHA-256)\b(?!')"""
)

/** Calls whose text is on the screen, whatever it looks like. */
private val SHOWN = setOf("Text", "makeText", "UserMessage", "LoadPaused", "StatusPill", "SectionTitle", "EmptyState", "ErrorBanner", "BusyCard", "InfoRow", "LabeledValue", "SwitchRow",
    "DropdownField", "ResolutionField", "SearchField", "setContentTitle", "setContentText", "setTitle", "setMessage", "NotificationChannel")
private val SHOWN_NAME = setOf("contentDescription", "stateDescription", "onClickLabel", "title", "subtitle", "label", "hint", "text", "placeholder", "message")

/** Calls that read, compare, store or send a text. */
private val CODE = setOf("startsWith", "endsWith", "contains", "removePrefix", "removeSuffix", "removeSurrounding", "substringBefore", "substringAfter", "substringBeforeLast", "substringAfterLast",
    "indexOf", "equals", "split", "replace", "Regex", "matches", "toRegex", "File", "getString", "putString", "getBoolean", "putBoolean", "getInt", "putInt", "getLong", "putLong", "getFloat", "putFloat",
    "getStringExtra", "putExtra", "getSharedPreferences", "put", "optString", "optJSONArray", "optJSONObject", "getJSONArray", "getJSONObject", "optLong", "optInt", "optBoolean", "optDouble",
    "setRequestProperty", "getHeaderField", "getInstance", "forName", "getMethod", "Thread", "Suppress", "SuppressLint", "Deprecated", "RequiresApi", "OptIn", "newPlainText", "loadLibrary")
/** The words that the search in the settings knows besides the texts. They stay English. */
private val CODE_NAME = setOf("words")
private val LOG = Regex("""(android\.util\.)?(Log|XLog|BootLog)\.\w+|addLog|postLog|log|logLine|onLine|println""")
/** For the log and the reports. What a person reads is thrown as UserMessage. */
private val THROWN = Regex("""\w*(Exception|Error)|error|PartGone""")
private val ASSERT = Regex("""require|requireNotNull|check|checkNotNull|assert""")
