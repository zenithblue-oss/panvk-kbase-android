// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamePagesTest {
    init { englishTexts() }

    private val g = Shortcut(id = "g1", name = "Game", exe = "/sdcard/game.exe")
    private val renpy = RenderApi.Detected("opengl", "Ren'Py")

    @Test fun graphics() {
        assertEquals("Auto  ·  1280x720", graphicsLine(g, null, "1280x720")) // still being read
        assertEquals("Auto  ·  1280x720", graphicsLine(g, RenderApi.Detected(null, null), "1280x720"))
        assertEquals("Auto, OpenGL (Ren'Py game)  ·  1280x720", graphicsLine(g, renpy, "1280x720"))
        assertEquals("Auto, DXVK (Direct3D 11)  ·  1280x720", graphicsLine(g, RenderApi.Detected("d3d11", null), "1280x720"))
        assertEquals(
            "OpenGL  ·  800x600  ·  limit 60 FPS  ·  own driver",
            graphicsLine(g.copy(renderApi = RenderApi.OPENGL, resolution = "800x600", fpsLimit = 60, driver = "x"), renpy, "1280x720")
        )
    }

    @Test fun shownGpu() {
        fun line(gpu: String, memory: String) = graphicsLine(g.copy(gpu = gpu, gpuMemory = memory), null, "1280x720").substringAfter("1280x720")
        assertEquals("  ·  shows NVIDIA GeForce GTX 1650", line("gtx1650", ""))
        assertEquals("  ·  shows own GPU, 4 GB", line("own", "4"))
        assertEquals("", line("", ShownGpu.AS_CARD))
    }

    @Test fun compatibility() {
        val wine = LaunchItem("Wine", "Proton Wine", "v11.0-2")
        assertEquals("FEX Intermediate  ·  Proton Wine v11.0-2", compatibilityLine(g, wine, "Intermediate"))
        assertEquals("Box64 Default  ·  Proton Wine v11.0-2  ·  own arguments  ·  1 variable", compatibilityLine(g.copy(args = "-w", env = mapOf("A" to "1")), wine, "Box64 Default"))
    }

    @Test fun argumentsOfABuiltinTestAreNotTheUsers() = assertEquals(
        "FEX Intermediate  ·  Wine v1", compatibilityLine(g.copy(id = "builtin-d3d11-dxcube", args = "-x"), LaunchItem("Wine", "Wine", "v1"), "Intermediate")
    )

    @Test fun lessThanAMinuteAgo() = assertEquals(listOf("just now", "just now"), listOf(100_000L, 40_001).map { ago(it, now = 100_000) })

    @Test fun aTapOnReturnToGameStartsNoGame() = runBlocking {
        val tap = PlayTap(wait = 50)
        tap.follow(here = false, pressed = true)
        assertTrue(tap.starts) // no game was running
        tap.follow(here = true, pressed = false)
        tap.follow(here = false, pressed = true) // the game ends under the finger
        assertFalse(tap.starts)
        val end = launch { tap.follow(here = false, pressed = false) }
        yield()
        assertFalse(tap.starts) // the finger is up, or lands late
        end.cancel() // the game is there again
        tap.follow(here = true, pressed = false)
        assertFalse(tap.starts)
        tap.follow(here = false, pressed = false)
        assertTrue(tap.starts)
    }

    @Test fun foldersFillTheRow() {
        assertEquals(listOf(1, 2, 3, 5, 5), listOf(328, 568, 768, 1248, 1888).map { foldersInRow(it.dp, 5, list = false) })
        assertEquals(listOf(1, 1, 3, 4), listOf(328, 768, 1248, 1888).map { foldersInRow(it.dp, 5, list = true) })
        assertEquals(1, foldersInRow(1248.dp, 0, list = false))
    }

    @Test fun searchOfTheGamesEnds() {
        GamesSearch.text = "cat"; GamesSearch.open = true
        GamesSearch.close()
        assertEquals("" to false, GamesSearch.text to GamesSearch.open)
    }

    @Test fun audio() {
        val alsa = LaunchItem("Audio", "ALSA", "v1")
        assertEquals("Default (ALSA)", audioLine(g, alsa))
        assertEquals("ALSA", audioLine(g.copy(audio = GameAudio.ALSA), alsa))
    }

    @Test fun statisticsLeaveOutWhatIsNotKnown() {
        assertEquals(listOf("Last played" to "Not played yet"), gameStats("Not played yet", 0, null, null))
        assertEquals(listOf("Last played" to "now"), gameStats("now", 0, JSONObject("""{"avgFps":0,"low1Fps":null}"""), 0))
        assertEquals(
            listOf("Last played" to "now", "Play time" to "2 h 5 min", "Average FPS" to "59.9", "1% low FPS" to "41.0", "On this device" to "300 MiB"),
            gameStats("now", 7530, JSONObject("""{"avgFps":59.94,"low1Fps":41}"""), 300L shl 20)
        )
    }

    @Test fun time() = assertEquals(listOf("< 1 min", "1 min", "59 min", "1 h 0 min"), listOf(59L, 60, 3599, 3600).map(::playTimeText))

    @Test fun playTimeIsStored() {
        val j = ShortcutStore.toJson(g.copy(playSec = 90))
        assertEquals(90L, ShortcutStore.fromJson(JSONObject(j.toString())).playSec)
        assertEquals(0L, ShortcutStore.fromJson(JSONObject("""{"id":"g1","exe":"C:\\game.exe"}""")).playSec)
        assertEquals(0L, ShortcutStore.copyOf(g.copy(playSec = 90), "g2", "none").playSec)
    }
}
