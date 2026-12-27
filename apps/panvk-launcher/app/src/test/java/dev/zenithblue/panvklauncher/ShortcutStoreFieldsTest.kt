// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShortcutStoreFieldsTest {
    private val s = Shortcut(id = "g1", name = "Game", exe = "/data/games/gog/10/game.exe", store = "gog", storeId = "10")

    @Test fun surviveWriteAndRead() {
        val back = ShortcutStore.fromJson(JSONObject(ShortcutStore.toJson(s).toString()))
        assertEquals("gog" to "10", back.store to back.storeId)
    }

    @Test fun noKeysWithoutAStore() {
        for (j in listOf(ShortcutStore.toJson(s.copy(store = "", storeId = "")), ShortcutStore.toJson(s.copy(store = "", storeId = ""), ShortcutStore.toJson(s)))) {
            assertFalse(j.has("store"))
            assertFalse(j.has("storeId"))
        }
    }

    @Test fun oldFile() {
        val old = ShortcutStore.fromJson(JSONObject("""{"id":"g1","name":"Game","exe":"C:\\game.exe"}"""))
        assertEquals("" to "", old.store to old.storeId)
    }

    @Test fun aCopyBelongsToTheUser() {
        val copy = ShortcutStore.copyOf(s, "g2", "none")
        assertEquals(listOf("g2", "Game (copy)", s.exe, "", ""), listOf(copy.id, copy.name, copy.exe, copy.store, copy.storeId))
    }

    @Test fun noHudOfItsOwn() = assertEquals(emptyMap<String, String>(), s.env)

    /** The translator preset, as PanPlay 1.4.0 stored it. Every name stays, and none may become another one. */
    @Test fun translatorOfTheReleasedVersion() {
        for (old in listOf("Stability", "Compatibility", "Intermediate", "Performance", "Extreme", "Denuvo", "Box64 Default", "Box64 Stability", "Box64 Performance")) {
            val s = ShortcutStore.fromJson(JSONObject("""{"id":"g1","name":"Game","exe":"C:\\game.exe","fex":"$old","hudV":1}"""))
            assertEquals(old, Box64Presets.resolve(Box64Presets.modeFor(s)))
            assertEquals(old, ShortcutStore.toJson(s).getString("fex"))
        }
        assertEquals("2", Box64Presets.env("Box64 Stability")["BOX64_DYNAREC_STRONGMEM"])
        assertEquals("full", FexPresets.env("Denuvo")["FEX_SMCCHECKS"])
        assertEquals("of a report", listOf("FEX Intermediate", "Box64 Default"), listOf("FEX Intermediate", "Box64 Default").map(Box64Presets::emulatorText))
    }
}
