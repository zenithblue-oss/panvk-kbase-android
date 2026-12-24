package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HudDefaultsTest {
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
