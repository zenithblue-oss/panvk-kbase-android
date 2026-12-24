package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** No log says which key was pressed, and the logs of older versions that do are removed. */
class KeyLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String, text: String = "x") = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    /** Every statement of the app that writes a log, also over more lines, must not name a key, a character or a position. */
    @Test fun noLogCallNamesAKey() {
        val call = Regex("""\b(?:XLog\.log|Log\.[vdiwe]|println|printf|LOG[IE]|__android_log_print|appendText)\s*\(""")
        val key = Regex("""(?i)key_?code|keysym|unicodeChar|\.characters|KeyEvent\.|\$\{?event\}?["\s]|\+ ?event\b(?!\.)|event\.(?:get)?[xy]\b|rawX|rawY|commitText""")
        val bad = ArrayList<String>()
        var calls = 0
        for (f in File("src/main").walkTopDown().filter { it.extension in setOf("kt", "java", "c", "h") }) {
            val text = f.readText()
            for (m in call.findAll(text)) {
                calls++
                var depth = 0
                val end = (m.range.last until text.length).first { i ->
                    if (text[i] == '(') depth++ else if (text[i] == ')') depth--
                    depth == 0
                }
                val args = text.substring(m.range.last, end)
                if (key.containsMatchIn(args)) bad += "${f.name}: ${m.value}$args"
            }
        }
        assertTrue("$calls calls found", calls > 30)
        assertEquals(emptyList<String>(), bad)
    }

    /** What Android and older versions write about the keys of a typed word. */
    @Test fun typedTextIsRemovedFromReports() {
        val typed = "SECRET".map { "KEYCODE_$it" }
        val log = typed.joinToString("\n") {
            "W ViewRootImpl: Dropping event due to no window focus: KeyEvent { action=ACTION_DOWN, keyCode=$it, scanCode=31, characters=\"s\", source=0x101 }\n" +
                "android key $it action=0 src=0x101 dev=4\nkeyCode=47 scanCode=31"
        }
        val out = Redact.text(log)
        for (k in typed + listOf("scanCode", "characters", "keyCode")) assertFalse("$k in $out", k in out)
        assertTrue("the rest stays", "action=0 src=0x101 dev=4" in out && "Dropping event due to no window focus" in out)
    }

    @Test fun oldLogsAreRemovedAndNothingElse() {
        val gone = listOf(
            file("files/xserver.log"), file("files/sessions/20260101_Game/xserver.log"), file("cache/session-zips/20260101_Game-1.zip"),
            file("cache/session-zips/stage-20260101_Game-1/20260101_Game/xserver.log"), file("ext/gameloop/r1/p1/session/xserver.log"),
        )
        val logcat = file("files/sessions/20260101_Game/logcat.txt", "one\nx KeyEvent { keyCode=KEYCODE_A, scanCode=30 }\nthree\n")
        val kept = listOf(
            "files/sessions/20260101_Game/wine-run.log", "files/sessions/20260101_Game/session.json", "files/logs/run-1.log",
            "files/shortcuts/a.json", "files/container/.wine/drive_c/game/xserver.log", "files/container/.wine/drive_c/users/u/save.dat",
            "files/stores/tokens", "shared_prefs/launcher.xml", "cache/session-zips/perf-1.zip", "cache/dl_1", "ext/xserver.log", "ext/gameloop/r1/results.json",
        ).map { file(it, "KEYCODE_A $it") }
        val before = kept.map { it.readText() }
        assertTrue(OldKeyLogs.clean(File(tmp.root, "files"), File(tmp.root, "cache"), File(tmp.root, "ext")))
        for (f in gone) assertFalse(f.path, f.exists())
        assertEquals("one\nx [removed]\nthree\n", logcat.readText())
        assertEquals(before, kept.map { it.readText() })
        assertTrue("without the folders", OldKeyLogs.clean(File(tmp.root, "none"), File(tmp.root, "none"), null))
    }
}
