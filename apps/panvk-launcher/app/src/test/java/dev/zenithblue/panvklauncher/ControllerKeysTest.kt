package dev.zenithblue.panvklauncher

import com.winlator.xserver.Keyboard
import com.winlator.xserver.XKeycode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ControllerKeysTest {
    init { englishTexts() }

    private val keysyms = Keyboard.createKeyboard(null).keysyms

    /** Every keyboard dropdown entry has an X keycode with a keysym the injected key event carries; nothing is missing. */
    @Test fun everyKeyboardOptionIsInjectable() {
        val codes = ControllerKeys.KEYBOARD.map { n ->
            val k = ControllerKeys.key(n)
            assertNotNull("no keycode: $n", k)
            val i = ((k!!.id.toInt() and 0xff) - Keyboard.MIN_KEYCODE) * Keyboard.KEYSYMS_PER_KEYCODE
            assertTrue("keycode out of keysym table: $n", i >= 0 && i + 1 < keysyms.size)
            assertNotEquals("no keysym: $n", 0, keysyms[i])
            k
        }
        assertEquals("two options share a keycode", codes.size, codes.toSet().size)
        val all = XKeycode.values().filter { it != XKeycode.KEY_NONE && it != XKeycode.KEY_MAX }.toSet()
        assertEquals("keycodes missing from the dropdown", all, codes.toSet())
        assertEquals(116, ControllerKeys.KEYBOARD.size)
        assertEquals(listOf(0xFFCA, 0xFFD5), listOf("F13", "F24").map { keysyms[(ControllerKeys.key(it)!!.id - 8) * 2] })
    }

    @Test fun optionsPerType() {
        val mouse = ControllerKeys.options("mouse").flatMap { it.second }
        assertEquals(13, mouse.size)
        assertTrue(mouse.all { ControllerKeys.mouse(it) != null || it in ControllerKeys.MOUSE_AXES })
        val pad = ControllerKeys.options("gamepad").flatMap { it.second }
        assertEquals(26, pad.size); assertEquals("gamepad", pad[0])
        assertEquals("Same (A)", ControllerKeys.describe("gamepad", "A"))
        assertEquals("Left stick up", ControllerKeys.describe("pad:LS_UP"))
        assertTrue(ControllerKeys.options("keyboard").flatMap { it.second } == ControllerKeys.KEYBOARD)
        // Legacy names and aliases still resolve.
        listOf("w", "Escape", "esc", "Shift_L", "Prior", "pagedown", "Return", "enter").forEach { assertNotNull(it, ControllerKeys.key(it)) }
        listOf("space", "mouse:wheelleft", "pad:B", "gamepad", "none").forEach {
            assertEquals(it, ControllerKeys.options(ControllerKeys.type(it)).flatMap { g -> g.second }.firstOrNull { o -> o == it } ?: "none")
        }
    }

    @Test fun wordsAndPrintedKeys() {
        assertEquals(listOf("Space", "Left Shift", "Numpad 7", "Esc", "F5", "W", "Left click", "Select / Back", "None", "Gamepad (same input)"),
            listOf("space", "Shift_L", "KP_7", "Escape", "F5", "w", "mouse:left", "pad:BACK", "none", "gamepad").map { ControllerKeys.describe(it) })
        assertEquals(listOf("SPACE", "SHIFT", "N7", "ESC", "W", "UP", "LMB", "W↑", "SEL", "LS↑"),
            listOf("space", "Shift_L", "KP_7", "Escape", "w", "Up", "mouse:left", "mouse:wheelup", "pad:BACK", "pad:LS_UP").map { ControllerKeys.short(it) })
        assertEquals(listOf("Letters", "Digits", "Function keys", "Common", "Modifiers", "Navigation", "System", "Numpad", "Symbols"), ControllerKeys.options("keyboard").map { it.first })
        assertEquals("Left: WASD · Right: mouse look · keys + mouse", ControllerConfig.WASD.summary())
        assertEquals("Left: pad · Right: pad · Xbox pad", ControllerConfig.FALLBACK.summary())
        val arrows = StickConfig("keys", "Up", "Down", "Left", "Right")
        assertEquals("Left: UP/LEFT/DOWN/RIGHT · Right: off · keys + pad", ControllerConfig.WASD.with(leftStick = arrows, rightStick = StickConfig("none"), output = "both").summary())
    }

    /** A word can have one letter or four in some languages. The look of a control does not depend on it. */
    @Test fun lengthOfAWordChangesNothing() {
        fun shapes() = TouchPresets.groups.flatMap { it.second }.map { it.second }
        val english = shapes()
        val stick = TouchControl("stick", 0, 0, 0f, 0f, 9f, 9f, listOf("Up", "Down", "Left", "Right"))
        val mouse = stick.copy(bind = listOf("mouse:y-", "mouse:y+", "mouse:x-", "mouse:x+"))
        fun letters(c: TouchControl) = ControlTypes.letters(c, ControlTypes.caption(c, ControllerConfig.WASD))
        for (word in listOf("上", "MAUS")) {
            Lang.raw = { _, _ -> word }
            assertEquals(english, shapes())
            assertEquals("arrows", "", ControlTypes.caption(stick, ControllerConfig.WASD)); assertFalse(letters(stick))
            assertEquals(word, ControlTypes.caption(mouse, ControllerConfig.WASD)); assertFalse(letters(mouse))
            val wasd = stick.copy(bind = listOf("in:LS"))
            assertEquals("WASD", ControlTypes.caption(wasd, ControllerConfig.WASD)); assertTrue(letters(wasd)); assertFalse(letters(wasd.copy(label = "MOVE")))
        }
    }

    /** The files keep their English names, the page shows the ones of the resources. */
    @Test fun namesOfWhatComesWithTheApp() {
        fun names(folder: String) = File("src/main/assets/$folder").listFiles()!!.associate { it.name to JSONObject(it.readText()).getString("name") }
        assertEquals(names("controller-presets") - "miside.json", ControllerConfig.NAMES.mapValues { Lang.s(it.value) })
        assertEquals("a name of a game", "MiSide", names("controller-presets")["miside.json"])
        assertEquals(names("touch-layouts"), TouchLayouts.NAMES.mapValues { Lang.s(it.value) })
        val labels = File("src/main/assets/touch-layouts").listFiles()!!.flatMap { TouchLayout.fromJson(JSONObject(it.readText())).controls }.map { it.label }.filter { it.isNotEmpty() }.toSet()
        assertEquals("another label needs a text too", setOf(TouchLayouts.DRIFT), labels)
        assertEquals(TouchLayouts.DRIFT, Lang.s(R.string.preset_racing_drift))
        assertEquals("names in the files", TouchIcons.names, TouchIcons.names.map { TouchIcons.title(it) })
    }

    @Test fun nameOfACopy() {
        assertEquals("Mine copy", copyName("Mine", setOf("Mine")))
        assertEquals("Mine copy 3", copyName("Mine", setOf("Mine", "Mine copy", "Mine copy 2")))
        assertEquals("100% %1\$s copy 2", copyName("100% %1\$s", setOf("100% %1\$s copy")))
        assertEquals("no invisible marks", "Mine (a) copy 2", copyName("\u2068Mine (a)\u2069\u200e", setOf("Mine (a) copy")))
    }
}
