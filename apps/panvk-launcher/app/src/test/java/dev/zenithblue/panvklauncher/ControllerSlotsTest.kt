// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ControllerSlotsTest {
    init { englishTexts() }

    private val a = Pad("a", "Pad A", 11); private val b = Pad("b", "Pad B", 12); private val c = Pad("c", "Pad C", 13)
    private val d = Pad("d", "Pad D", 14); private val e = Pad("e", "Pad E", 15)
    private fun again(p: Pad, id: Int) = Pad(p.key, p.name, id)
    private fun table(vararg pads: Pad, game: Boolean = true) = SlotTable().apply { refresh(pads.toList(), false); refresh(pads.toList(), game) }
    private fun SlotTable.names() = (0 until PLAYERS).joinToString("") { s -> owner(s)?.let { if (it === TOUCH) "T" else if (live[s] != null) it.key else it.key.uppercase() } ?: "-" }

    @Test fun onePlayerAsBefore() {
        val t = table()
        assertEquals("T---", t.names()); assertEquals(0, t.touchSlot(true)); assertEquals(1, t.players())
        t.refresh(listOf(a), true)
        assertEquals("a---", t.names())
        assertEquals(0, t.touchSlot(true)); assertEquals(1, t.players()) // touch controls and the pad play together
        t.refresh(emptyList(), true); t.refresh(listOf(b), true)
        assertEquals("b---", t.names()) // another pad for the only player
        assertFalse(t.custom)
    }

    @Test fun orderOfConnectionAndFivePads() {
        val t = table(a, b, c, d, e)
        assertEquals("abcd", t.names()); assertEquals(4, t.players())
        assertEquals(listOf(0, 3, -1, null), listOf(11, 14, 15, 99).map { t.slotOf(it) })
        assertEquals(0, t.touchSlot(true)) // no free slot: with player 1
        t.refresh(listOf(a, c, d, e), true)
        assertEquals("aBcd", t.names()); assertEquals(-1, t.slotOf(15)) // the slot is kept for B
        t.put(1, e); t.refresh(listOf(a, c, d, e), true)
        assertEquals("aecd", t.names())
    }

    @Test fun unplugAndReturn() {
        val t = table(a, b, c)
        t.refresh(listOf(b, c), true); assertEquals("Abc-", t.names())
        t.refresh(listOf(b, c, d), true); assertEquals("Abcd", t.names()) // a new one does not take it
        val back = again(a, 20)
        t.refresh(listOf(b, c, d, back), true); assertEquals("abcd", t.names()); assertEquals(0, t.slotOf(20))
        t.refresh(emptyList(), true)
        t.refresh(listOf(again(c, 21)), true); t.refresh(listOf(again(c, 21), again(a, 22)), true)
        assertEquals("aBcD", t.names())
        t.refresh(listOf(again(c, 21)), false); assertEquals("c---", t.names()) // no game: in order again
    }

    @Test fun twoOfTheSameModel() {
        // Android gives two pads without a serial number different descriptors. With the same one, the free slot counts.
        val x = Pad("x", "Same", 1); val y = Pad("x", "Same", 2)
        val t = table(x, y)
        assertEquals("xx--", t.names())
        t.refresh(listOf(x), true); assertEquals("xX--", t.names())
        t.refresh(listOf(x, again(y, 3)), true); assertEquals(1, t.slotOf(3)); assertEquals(0, t.slotOf(1))
        t.put(0, again(y, 3)); assertEquals(0, t.slotOf(3)); assertEquals(1, t.slotOf(1))
    }

    @Test fun assignSwapClearReset() {
        val t = table(a, b, c, game = false)
        fun now(vararg p: Pad): String { t.refresh(p.toList(), false); return t.names() }
        t.put(1, a); assertEquals("bac-", now(a, b, c)); assertTrue(t.custom)
        t.swap(0, 3); assertEquals("Tacb", now(a, b, c))
        assertEquals(0, t.touchSlot(true)); assertEquals(4, t.players())
        t.clear(1); assertEquals("T-cb", now(a, b, c)); assertEquals(-1, t.slotOf(11)) // out until the user gives it a slot
        t.put(2, a); assertEquals("c-ab", now(a, b, c))
        t.reset(); assertEquals("abc-", now(a, b, c)); assertFalse(t.custom)
    }

    @Test fun savedOrder() {
        val t = table(a, b, game = false)
        t.swap(0, 1); t.put(2, TOUCH); t.refresh(listOf(a, b, c), false); t.clear(3)
        val s = SlotTable().apply { load(JSONObject(t.toJson().toString())) }
        assertSame(TOUCH, s.fixed[2]); assertEquals("Pad B", s.fixed[0]?.name)
        s.refresh(listOf(again(a, 5), again(b, 6), again(c, 7)), false)
        assertEquals("baT-", s.names()); assertEquals(-1, s.slotOf(7))
        s.refresh(listOf(d), false); assertEquals("dAT-", s.names()) // the only controller is player 1
        SlotTable().load(JSONObject("{}"))
    }

    /** As PanPlay 1.4.0 wrote it. */
    @Test fun savedOrderOfTheReleasedVersion() {
        val s = SlotTable().apply { load(JSONObject("""{"off":[3],"fixed":[{"key":"b","name":"Pad B"},{"key":"touch","name":"Touch controls"},null,null]}""")) }
        assertSame(TOUCH, s.fixed[1]); assertEquals("Touch controls", s.fixed[1]?.name); assertEquals("Pad B", s.fixed[0]?.name)
        Lang.raw = { _, _ -> "a word of another language" }
        assertEquals("a word of another language", s.fixed[1]?.name)
        assertEquals("an older version reads the same", "touch Touch controls", s.toJson().getJSONArray("fixed").getJSONObject(1).let { "${it["key"]} ${it["name"]}" })
        s.load(JSONObject("""{"off":[],"fixed":[{"key":"touch","name":"a word of another language"},null,null,null]}"""))
        assertSame(TOUCH, s.fixed[0])
    }

    @Test fun touchControls() {
        val t = table(a, b)
        assertEquals(0, t.touchSlot()); assertEquals(2, t.players())
        assertEquals(2, t.touchSlot(true)); assertEquals("abT-", t.names()); assertEquals(3, t.players())
        t.refresh(listOf(a, b, c), true); assertEquals("abTc", t.names()); assertEquals(2, t.touchSlot())
        val u = table(a)
        u.put(0, TOUCH); u.refresh(listOf(a), true)
        assertEquals("Ta--", u.names()); assertEquals(0, u.touchSlot())
        u.clear(0); assertEquals("Ta--", u.names()); assertFalse(u.fixed.any { it === TOUCH })
    }

    /** Player n is block n - 1 of the shared file, which libpadshim gives to Wine as XInput user index n - 1. */
    @Test fun playerNumberInTheSharedFile() {
        val f = ByteBuffer.allocate(4 * 64).order(ByteOrder.LITTLE_ENDIAN)
        val t = table(a, b, c)
        val s = t.slotOf(13)!!
        GamepadBridge.write(f, s, PadState(1f, -1f, 0f, 0f, 0f, 1f, 1 shl GamepadBridge.BTN_START, GamepadBridge.HAT_LEFT), true)
        assertEquals(2, s)
        assertEquals(1, f.getInt(128)); assertEquals(1, f.getInt(132))
        assertEquals(32767, f.getShort(136).toInt()); assertEquals(-32767, f.getShort(138).toInt()); assertEquals(32767, f.getShort(146).toInt())
        assertEquals(1 shl GamepadBridge.BTN_START, f.getShort(148).toInt()); assertEquals(GamepadBridge.HAT_LEFT, f.get(150).toInt())
        assertTrue((0 until 256).filter { it !in 128 until 192 }.all { f.get(it).toInt() == 0 })
    }
}
