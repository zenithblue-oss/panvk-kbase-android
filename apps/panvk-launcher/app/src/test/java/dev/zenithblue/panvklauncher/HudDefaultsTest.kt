package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HudDefaultsTest {
    init { englishTexts() }

    @Test fun bothOverlaysAreOffUntilSomebodySwitchesThemOn() {
        assertNull(DxvkHud.resolve(DxvkHud.DEFAULT_ON, DxvkHud.DEFAULT, null))
        assertFalse(MangoHudSettings.effective(null, null).enabled)
    }

    @Test fun anOwnChoiceStays() {
        assertEquals("fps", DxvkHud.resolve(true, "fps", null))
        assertNull(DxvkHud.resolve(false, "fps", null))
        // As 1.3 and older saved it.
        val on = MangoHudSettings.effective("""{"enabled":true,"values":{"position":"top-left"}}""", null)
        assertTrue(on.enabled)
        assertEquals(mapOf("position" to "top-left"), on.values)
        assertFalse(MangoHudSettings.effective("""{"enabled":false,"values":{}}""", null).enabled)
        assertEquals(on, MangoHudSettings.effective(MangoHudSettings.toJson(on), null))
    }

    @Test fun aGamesOwnSettingWins() {
        assertEquals("full", DxvkHud.resolve(false, "fps", "full"))
        for (off in listOf("0", "off", "")) assertNull(DxvkHud.resolve(true, "fps", off))
        val on = MangoHudSettings.toJson(MangoHudSettings.Cfg(true))
        val off = MangoHudSettings.toJson(MangoHudSettings.Cfg(false))
        assertTrue(MangoHudSettings.effective(off, on).enabled)
        assertTrue(MangoHudSettings.effective(null, on).enabled)
        assertFalse(MangoHudSettings.effective(on, off).enabled)
    }

    /** Every other line is off, or MangoHud squeezes it into a box as narrow as the number. */
    @Test fun mangoHudFpsOnly() {
        fun conf(vararg v: Pair<String, String>) = MangoHudSettings.confText(MangoHudSettings.Cfg(true, mapOf(*v))).lines().filter { it.isNotEmpty() && it[0] != '#' }.toSet()
        val off = setOf("full=0", "fps=0", "frametime=0", "frame_timing=0", "gpu_stats=0", "cpu_stats=0")
        val look = setOf("position=top-right", "fps_only", "legacy_layout", "horizontal_stretch", "text_outline")
        assertEquals(look + off, conf("fps_only" to "1"))
        assertEquals("the look stays, the lines go", look + off + setOf("font_size=30", "fps_color_change"),
            conf("fps_only" to "1", "font_size" to "30", "fps_color_change" to "1", "ram" to "1", "preset" to "3", "custom_text" to "Hi", "fps_metrics" to "avg"))
        assertEquals(setOf("position=top-right", "full", "legacy_layout", "horizontal_stretch", "fps", "frametime", "frame_timing", "gpu_stats", "cpu_stats", "text_outline"), conf())
        assertTrue(conf("ram" to "1", "preset" to "3", "full" to "0").containsAll(setOf("ram", "preset=3", "full=0")))
    }

    /** The file is for MangoHud: the language of the app is not in it. */
    @Test fun mangoHudFileHasNoLanguage() {
        val all = MangoHudSettings.Cfg(true, MangoHudSettings.GROUPS.flatMap { it.opts }.associate { it.key to it.choices.lastOrNull().orEmpty().ifEmpty { it.hint.ifEmpty { "1" } } })
        fun files() = listOf(MangoHudSettings.Cfg(), all, MangoHudSettings.atStart(all.copy(enabled = false))).map { MangoHudSettings.confText(it) }
        val english = files()
        assertEquals("# Written by PanPlay at launch (MangoHud page). Edits here are overwritten.\nposition=top-right\nfull\nlegacy_layout\nhorizontal_stretch\nfps\nframetime\n" +
            "frame_timing\ngpu_stats\ncpu_stats\ntext_outline\n", english[0])
        assertEquals("Colour by FPS", MangoHudSettings.GROUPS.flatMap { it.opts }.first { it.key == "fps_color_change" }.let { Lang.s(it.label) })
        Lang.raw = { _, _ -> "\u0643\u0644\u0645\u0629" }
        assertEquals(english, files())
    }

    /** Off: loaded and hidden, and nothing of it changes the game. */
    @Test fun mangoHudOffIsHidden() {
        val v = mapOf("vsync" to "3", "fps_limit" to "30", "af" to "16", "autostart_log" to "1", "ram" to "1")
        assertEquals(mapOf("ram" to "1", "no_display" to "1"), MangoHudSettings.atStart(MangoHudSettings.Cfg(false, v)).values)
        assertEquals(v, MangoHudSettings.atStart(MangoHudSettings.Cfg(true, v)).values)
    }

    /** The switch in the game menu writes the file that MangoHud watches, and leaves the setting alone. */
    @Test fun mangoHudOfTheRunningSession() {
        val conf = java.io.File.createTempFile("mangohud", ".conf")
        try {
            val cfg = MangoHudSettings.Cfg(true, mapOf("position" to "top-left"))
            val live = MangoHudSettings.Live(conf, cfg)
            assertTrue(live.shown); assertFalse(live.fpsOnly)
            fun lines() = conf.readLines().filter { it.isNotEmpty() && it[0] != '#' }
            live.set(shown = false)
            assertTrue("no_display" in lines()); assertTrue("position=top-left" in lines())
            live.set(shown = true)
            assertEquals(MangoHudSettings.confText(cfg), conf.readText())
            live.set(fpsOnly = true)
            assertEquals(MangoHudSettings.confText(cfg.copy(values = cfg.values + ("fps_only" to "1"))), conf.readText()) // as a start with it
            live.set(shown = false)
            assertTrue(lines().containsAll(listOf("fps_only", "no_display")))
            live.set(shown = true)
            live.set(fpsOnly = false)
            assertEquals(MangoHudSettings.confText(cfg), conf.readText())
            assertFalse(MangoHudSettings.Live(conf, MangoHudSettings.Cfg(true, mapOf("no_display" to "1"))).shown)
        } finally { conf.delete() }
    }

    /** Old versions wrote DXVK_HUD=full into every game, so it is a choice only in files with hudV. */
    @Test fun theOldStandardValueInAGameFileIsNoChoice() {
        fun hud(more: String) = ShortcutStore.fromJson(JSONObject("""{"id":"g1","exe":"/s.exe","env":{"DXVK_HUD":"full"}$more}""")).env["DXVK_HUD"]
        assertNull(hud(""))
        assertEquals("full", hud(""","hudV":1"""))
    }

    /** A measuring run gets the HUD only when its config asks for it. */
    @Test fun aGameLoopPassCanAskForTheHud() {
        fun env(common: String) = GameLoopMath.parseConfig(JSONObject("""{"env":{$common},"envSets":{"d":{"env":{}}},
            "tasks":{"t":{"shortcut":"builtin-d3d9-i686"}},"scenarios":{"1":{"name":"s","tasks":["t"],"envSets":["d"]}}}"""))
            .let { GameLoopMath.passEnv(it, GameLoopMath.passes(it, 1).single(), "/log") }
        assertNull(DxvkHud.resolve(DxvkHud.DEFAULT_ON, DxvkHud.DEFAULT, env("")["DXVK_HUD"]))
        assertEquals("full", DxvkHud.resolve(DxvkHud.DEFAULT_ON, DxvkHud.DEFAULT, env(""""DXVK_HUD":"full"""")["DXVK_HUD"]))
    }
}
