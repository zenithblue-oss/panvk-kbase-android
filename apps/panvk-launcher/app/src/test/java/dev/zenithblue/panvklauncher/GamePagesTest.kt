// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class GamePagesTest {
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

    @Test fun compatibility() {
        val wine = LaunchItem("Wine", "Proton Wine", "v11.0-2")
        assertEquals("FEX Intermediate  ·  Proton Wine v11.0-2", compatibilityLine(g, wine, "Intermediate"))
        assertEquals("Box64 Default  ·  Proton Wine v11.0-2  ·  own arguments  ·  1 variable", compatibilityLine(g.copy(args = "-w", env = mapOf("A" to "1")), wine, "Box64 Default"))
    }

    @Test fun argumentsOfABuiltinTestAreNotTheUsers() = assertEquals(
        "FEX Intermediate  ·  Wine v1", compatibilityLine(g.copy(id = "builtin-d3d11-dxcube", args = "-x"), LaunchItem("Wine", "Wine", "v1"), "Intermediate")
    )

    @Test fun lessThanAMinuteAgo() = assertEquals(listOf("just now", "just now"), listOf(100_000L, 40_001).map { ago(it, now = 100_000) })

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
