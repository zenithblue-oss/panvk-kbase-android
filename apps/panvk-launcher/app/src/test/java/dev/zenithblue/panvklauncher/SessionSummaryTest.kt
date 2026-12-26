// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SessionSummaryTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String, text: String) = File(tmp.root, name).apply { writeText(text) }

    @Test fun resultInPlainWords() {
        fun title(json: String) = plainResult(JSONObject(json)).title
        assertEquals("Ended normally", title("""{"exit":0}"""))
        assertEquals("Stopped by you", title("""{"exit":137,"userStopped":true}"""))
        assertEquals("Crashed", title("""{"exit":139,"crash":true}"""))
        assertEquals("Crashed", title("""{"exit":0,"deviceLost":true}"""))
        assertEquals("Crashed", title("""{"exit":null,"reason":"Run aborted"}"""))
        assertEquals("Did not start", title("""{"exit":null,"reason":"Launch failed: no driver"}"""))
        assertEquals("Test finished", title("""{"exit":0,"checks":"36 of 36 passed"}"""))
        assertEquals(RunResult("Ended with an error", "Exit code 3", bad = true), plainResult(JSONObject("""{"exit":3}""")))
        assertFalse(plainResult(JSONObject("""{"exit":0}""")).bad)
        assertEquals("no space", plainResult(false, false, false, null, why = "no space").detail)
    }

    /** Fallout4Launcher.exe is back with 0 before the game starts, so the exit code says nothing about the game. */
    @Test fun endOfTheGameBehindItsLauncher() {
        val crash = wineCrash("wine: Unhandled page fault on read access to 0000000000000010 at address 0000000140001000 (thread 0154), starting debugger...")
        assertEquals("Unhandled page fault on read access to 0000000000000010 at address 0000000140001000 (thread 0154)", crash)
        assertEquals(null, wineCrash("0154:err:seh:dispatch_exception something"))
        assertEquals(null, wineCrash("wine: configuration in /x has been updated."))
        fun result(lost: Boolean = false, stopped: Boolean = false, crash: String = "") = plainResult(true, lost, stopped, 0, crash = crash)
        assertEquals("Ended normally", result().title)
        assertEquals("Crashed", result(crash = crash!!).title)
        assertTrue(result(crash = crash).bad)
        assertEquals("Crashed", result(lost = true, stopped = true).title) // the picture stood still, so the user ended it
        assertEquals("Stopped by you", result(stopped = true).title)
        assertEquals("Crashed", plainResult(JSONObject("""{"exit":0,"wineCrash":"Unhandled page fault"}""")).title)

        val run = ContainerManager.RunInfo(File("x"), 0, emptyList(), emptyMap())
        val now = System.currentTimeMillis()
        assertEquals("", run.crash(now))
        run.line("wine: Unhandled exception 0xc0000417 in thread 24 at address 0000000140001000 (thread 0024), starting debugger...")
        assertTrue(run.crash(now).startsWith("Unhandled exception 0xc0000417"))
        assertEquals("", run.crash(now + 120_000)) // a helper: the game went on
        assertTrue(lostGpu("err:   DxvkSubmissionQueue: Command submission failed: VK_ERROR_DEVICE_LOST"))
        assertFalse(lostGpu("info:  Device properties:"))
    }

    @Test fun factsOfTheRun() {
        val s = JSONObject("""{"exit":0,"durationSec":3725,"api":"DXVK (D3D11)","tombstone":null,
            "manifestInfo":{"driver":{"name":"PanVK","version":"27.0"},"components":{"DXVK":"3.1.1-5","VKD3D":"none"}}}""")
        val facts = sessionFacts(s, JSONObject("""{"avgFps":59.94,"low1Fps":0}""")).toMap()
        assertEquals("1 h 2 min", facts["Duration"])
        assertEquals("59.9", facts["Average FPS"])
        assertEquals("DXVK (D3D11)", facts["Graphics API"])
        assertEquals("PanVK 27.0", facts["Driver"])
        assertEquals("v3.1.1-5", facts["DXVK"])
        assertEquals("0", facts["Exit code"])
        for (none in listOf("vkd3d-proton", "1% low FPS", "Tombstone", "Resolution")) assertFalse(none, none in facts)
    }

    @Test fun repeatedProblemsCountOnce() {
        val wine = file("wine-run.log", "ok\n0024:err:module:load failed 0x1234\n0030:err:module:load failed 0x99\n0024:warn:heap:low 5\n")
        val launcher = file("launcher.log", "0024:err:module:load failed 0x1234\n")
        val found = problems(listOf(wine, launcher, file("summary.txt", "0024:err:other\n")))
        val error = found.first()
        assertTrue(error.error)
        assertEquals(listOf(2, 1), listOf(error.count, error.line))
        assertEquals("wine-run.log", error.file)
        assertEquals(1, found.count { it.error })
    }

    @Test fun logLines() {
        LogText(file("a.log", "one\r\ntwo\n\nThe end")).use { l ->
            assertEquals(listOf("one", "two", "", "The end"), (0 until l.size).map(l::line))
            assertArrayEquals(intArrayOf(0, 3), l.find { "e" in it })
            assertArrayEquals(intArrayOf(1), l.find(intArrayOf(1, 3)) { "end" in it }) // places in the rows
            assertEquals(Triple("\nThe end", 2, 4), copyText(l, null, 10))
            assertEquals(Triple("two", 1, 1), copyText(l, intArrayOf(1)))
        }
        LogText(file("empty.log", "")).use { assertEquals(0, it.size) }
        LogText(file("long.log", "x".repeat(9000) + "\nnext\n")).use { l ->
            assertEquals(4001, l.line(0).length)
            assertEquals("next", l.line(1))
            assertEquals(2, l.size)
        }
    }

    @Test fun filesAndConfig() {
        assertEquals(LogGroup.WINE, logGroup("wine-run.log"))
        assertEquals(LogGroup.GRAPHICS, logGroup("dxvk-game_d3d11.log"))
        assertEquals(LogGroup.DRIVER, logGroup("mesa-panvk.txt"))
        assertEquals(LogGroup.ANDROID, logGroup("logcat.txt"))
        assertEquals(LogGroup.LAUNCHER, logGroup("summary.txt"))
        assertEquals(listOf("Shortcut" to "a\nb", "Wine command" to ""), configParts("== Shortcut ==\na\nb\n\n== Wine command ==\n"))
    }
}
