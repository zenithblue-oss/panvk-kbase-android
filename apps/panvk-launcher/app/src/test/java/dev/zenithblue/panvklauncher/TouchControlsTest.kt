// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TouchControlsTest {
    init { englishTexts() }

    private fun btn(vararg bind: String, x: Float = 0f, y: Float = 0f, ax: Int = 1, ay: Int = 1, mode: String = "hold", size: Float = 60f) =
        TouchControl("button", ax, ay, x, y, size, size, bind.toList(), mode = mode)

    // ---- layout file ----

    @Test fun jsonRoundTrip() {
        val l = TouchLayout("Mine", listOf(
            btn("Shift_L", "w", x = 12.3f, mode = "turbo").copy(shape = "pill", color = 0xFF60A5FA.toInt(), label = "RUN", icon = "run", opacity = 0.7f, haptic = false),
            TouchControl("stick", 0, 2, 81f, -73f, 130f, 130f, listOf("w", "s", "a", "none"), floating = true)
        ), scale = 1.2f, opacity = 0.8f, madeW = 812.5f, madeH = 344f)
        assertEquals(l, TouchLayout.fromJson(JSONObject(l.toJson().toString())))
    }

    @Test fun hostileJson() {
        assertThrows(Exception::class.java) { TouchLayout.fromJson(JSONObject("{\"bindings\":{}}")) }
        val ok = "\"type\":\"button\",\"bind\":[\"space\"]"
        val l = TouchLayout.fromJson(JSONObject("""{"name":"${"n".repeat(500)}","scale":1e30,"opacity":"x","controls":[
            null, 5, {"type":"laser","bind":["w"]}, {"type":"button"}, {"type":"button","bind":["nokey"]}, {"type":"button","bind":["app:menu","w"]},
            {"type":"stick","bind":["w"]}, {"type":"button","bind":["pad:Z"]}, {"type":"button","bind":["w","w","w","w","w"]},
            {$ok,"w":-5,"h":"1e39","x":1e30,"ax":9,"color":"zz","shape":"blob","mode":7}]}"""))
        assertEquals(60, l.name.length); assertEquals(TouchLayout.SCALE_MAX, l.scale, 0f); assertEquals(1f, l.opacity, 0f)
        val c = l.controls.single()
        assertEquals(TouchControl("button", 2, 1, 4000f, 0f, TouchControl.SIZE_MIN, 60f, listOf("space")), c)
        val many = JSONObject().put("controls", JSONArray(List(500) { JSONObject("{$ok}") }))
        assertEquals(TouchLayout.MAX_CONTROLS, TouchLayout.fromJson(many).controls.size)
    }

    // ---- editor ----

    @Test fun undoSteps() {
        val a = TouchLayout("t", listOf(btn("a")))
        fun s(v: Float) = a.copy(scale = v)
        var h = EditHistory(a).edit(a)
        assertFalse(h.canUndo)
        h = h.edit(s(1.1f), "scale").edit(s(1.2f), "scale").seal().edit(s(1.3f), "scale") // two slider drags
        assertEquals(s(1.2f), h.undo().now); assertEquals(a, h.undo().undo().now); assertEquals(a, h.undo().undo().undo().now)
        assertEquals(s(1.3f), h.undo().undo().redo().redo().now)
        assertFalse(h.undo().edit(s(2f)).canRedo)
        for (i in 0 until 80) h = h.edit(a.copy(name = "$i"))
        repeat(200) { h = h.undo() }
        assertEquals("29", h.now.name)
    }

    /** Opens [l] in the editor on a [w] x [h] px screen, applies [change], returns (saved, boxes the editor showed). */
    private fun edit(l: TouchLayout, w: Float, h: Float, e: Edges, size: Float, change: (TouchLayout) -> TouchLayout): Pair<TouchLayout, List<Box>> {
        val fit = TouchPlacement.fit(l, w, h, 3f, e, size); val n = change(l)
        val unit = TouchPlacement.unit(w, h, 3f, n.scale * size) * fit
        val saved = TouchPlacement.saved(l, n, w, h, 3f, e, size, fit)
        return TouchLayout.fromJson(JSONObject(saved.toJson().toString())) to n.controls.map { TouchPlacement.box(it, w, h, e, unit) }
    }

    private val screens = listOf(1440f to 1080f, 1728f to 1080f, 1920f to 1080f, 2400f to 1080f)
    private val cutout = Edges(l = 90f, b = 48f)

    @Test fun savingWithoutMovingKeepsScale() {
        for (n in listOf("pad.json", "pad-wide.json")) for ((w, h) in screens) for (size in listOf(0.6f, 1f, 1.5f)) {
            val l = template(n)
            assertEquals(l, edit(l, w, h, cutout, size) { it }.first)
            val red = edit(l, w, h, cutout, size) { it.copy(controls = it.controls.map { c -> c.copy(color = 0xFFFF0000.toInt()) }) }.first
            assertEquals(l.scale to l.madeW, red.scale to red.madeW)
        }
    }

    @Test fun gameShowsWhatTheEditorShowed() {
        // L3 moves; a new pair with different anchors overlaps on purpose.
        val change = { l: TouchLayout -> l.copy(controls = l.controls.map { if (it.bind == listOf("in:L3")) it.copy(x = it.x + 10) else it } +
            btn("a", ax = 0, x = 200f, y = -40f) + btn("b", ax = 1, x = -100f, y = -40f, size = 100f)) }
        for (n in listOf("pad.json", "pad-wide.json")) for ((w, h) in screens) for (size in listOf(0.6f, 1f, 1.5f)) {
            val (saved, shown) = edit(template(n), w, h, cutout, size, change)
            TouchPlacement.place(saved, w, h, 3f, cutout, size).boxes.zip(shown).forEach { (a, b) ->
                assertEquals("$n $w $size", b.cx, a.cx, 0.5f); assertEquals(b.cy, a.cy, 0.5f); assertEquals(b.w, a.w, 0.5f)
            }
        }
    }

    @Test fun madeSmallDoesNotOverlapBigger() {
        val row = TouchLayout("t", listOf(btn("a", ax = 0, x = 200f)))
        // At size 0.6 the screen is 1066 units wide: b fits beside a there, but not at 1.0.
        val saved = edit(row, 1920f, 1080f, Edges(), 0.6f) { it.copy(controls = it.controls + btn("b", ax = 2, x = -400f)) }.first
        assertEquals(0.6f * 3, TouchPlacement.place(saved, 1920f, 1080f, 3f, Edges(), 0.6f).unit, 1e-3f)
        val p = TouchPlacement.place(saved, 1920f, 1080f, 3f, Edges(), 1f)
        assertTrue(TouchPlacement.overlaps(saved.controls, p.boxes).isEmpty()); assertTrue(p.unit < 3f)
    }

    @Test fun presetsAreValid() {
        for ((name, c) in TouchPresets.groups.flatMap { it.second }) {
            assertTrue(name, ControlTypes[c.type]!!.accepts(c.bind))
            assertEquals(name, c, TouchControl.fromJson(JSONObject(c.toJson().toString())))
        }
    }

    // ---- placement ----

    @Test fun anchorsFollowEdgesAndInsets() {
        val l = TouchLayout("t", listOf(btn("a", x = -50f, y = -40f, ax = 2, ay = 2), btn("b", ay = 0, y = 40f)))
        for ((w, h) in listOf(1440f to 1080f, 1920f to 1080f, 2520f to 1080f)) {
            val p = TouchPlacement.place(l, w, h, 3f, Edges(l = 90f, r = 30f), 1f) // 3 px per unit
            assertEquals(3f, p.unit, 0f)
            assertEquals(w - 30 - 150, p.boxes[0].cx, 0.01f); assertEquals(h - 120, p.boxes[0].cy, 0.01f)
            assertEquals((90 + w - 30) / 2, p.boxes[1].cx, 0.01f); assertEquals(120f, p.boxes[1].cy, 0.01f)
        }
        // Off-screen offsets end up at the edge.
        assertEquals(1920f, TouchPlacement.box(btn("a", x = 900f, ax = 2), 1920f, 1080f, Edges(), 3f).r, 0.01f)
    }

    @Test fun shrinksInsteadOfOverlapping() {
        val row = TouchLayout("t", listOf(btn("a", ax = 0, x = 200f), btn("b", ax = 2, x = -200f)), madeW = 720f)
        assertEquals(1f, TouchPlacement.place(row, 720f, 360f, 1f, Edges(), 1f).unit, 0f)
        val p = TouchPlacement.place(row, 450f, 360f, 1f, Edges(), 1f)
        assertTrue(p.unit < 1f); assertTrue(TouchPlacement.overlaps(row.controls, p.boxes).isEmpty())
        // Overlap the user made on purpose does not shrink anything.
        val meant = TouchLayout("t", listOf(btn("a"), btn("b", x = 20f)))
        assertEquals(1.5f, TouchPlacement.place(meant, 640f, 360f, 1f, Edges(), 1.5f).unit, 1e-4f)
    }

    @Test fun anchoredRoundTrip() {
        val e = Edges(80f, 0f, 40f, 0f)
        for (x in listOf(100f, 700f, 1300f, 2300f)) for (y in listOf(10f, 500f, 1070f)) {
            val c = TouchPlacement.anchored(btn("a"), x, y, 2400f, 1080f, e, 3f)
            val b = TouchPlacement.box(c, 2400f, 1080f, e, 3f)
            assertEquals(x.coerceIn(170f, 2270f), b.cx, 0.01f); assertEquals(y.coerceIn(90f, 990f), b.cy, 0.01f)
            assertEquals(c, TouchPlacement.anchored(c, b.cx, b.cy, 2400f, 1080f, e, 3f).copy(x = c.x, y = c.y))
        }
        assertEquals(2, TouchPlacement.anchored(btn("a"), 2300f, 10f, 2400f, 1080f, e, 3f).ax)
    }

    @Test fun templatesFitEveryScreen() {
        val dir = File("src/main/assets/${TouchLayouts.ASSETS}")
        val files = dir.listFiles()!!.sorted()
        assertEquals(listOf("keyboard-mouse.json", "pad-wide.json", "pad.json", "racing-pad.json", "racing.json"), files.map { it.name })
        for (f in files) {
            val j = JSONObject(f.readText()); val l = TouchLayout.fromJson(j)
            assertEquals("${f.name}: dropped a control", j.getJSONArray("controls").length(), l.controls.size)
            for (c in l.controls) assertTrue("${f.name}: icon ${c.icon}", c.icon.isEmpty() || c.icon in TouchIcons.names)
            assertEquals(listOf("app:menu"), l.controls.flatMap { it.bind }.filter { it.startsWith("app:") }) // the only button of the app itself
            for (r in listOf(4 / 3f, 16 / 10f, 16 / 9f, 20 / 9f, 21 / 9f)) {
                val p = TouchPlacement.place(l, 1080 * r, 1080f, 3f, Edges(), 1f)
                assertTrue("${f.name} overlaps at $r: ${TouchPlacement.overlaps(l.controls, p.boxes)}", TouchPlacement.overlaps(l.controls, p.boxes).isEmpty())
                assertTrue("${f.name} at $r is only ${p.unit / 3}", p.unit / 3 >= if (r < 1.5f) 0.7f else 0.95f)
            }
            // An 11 inch tablet (800 dp high): full size, buttons 1.5 times a phone's.
            val p = TouchPlacement.place(l, 2560f, 1600f, 2f, Edges(), 1f)
            assertEquals(f.name, 2 * 1.4907f, p.unit, 1e-3f); assertTrue(TouchPlacement.overlaps(l.controls, p.boxes).isEmpty())
        }
        // The bundled pads have every input the controller config editor's preview offers.
        val ids = (ControllerConfig.IDS.filterNot { it.startsWith("DPAD") || it == "GUIDE" } + listOf("LS", "RS", "DPAD")).map { "in:$it" }
        for (n in listOf("pad.json", "pad-wide.json")) assertTrue(n, template(n).controls.flatMap { it.bind }.containsAll(ids))
    }

    private fun template(n: String) = TouchLayout.fromJson(JSONObject(File("src/main/assets/${TouchLayouts.ASSETS}/$n").readText()))

    /** Only a controller config the user chose means the on-screen pad is wanted; everything else gets keyboard + mouse. */
    @Test fun automaticChoice() {
        val dir = File("src/main/assets/${ControllerConfig.ASSETS}")
        fun mapsPad(ref: String) = TouchLayouts.mapsPad(ref) { r ->
            if (r == "lib:c1") ControllerConfig.WASD
            else File(dir, r.substringAfter(':')).takeIf { it.isFile }?.let { ControllerConfig.fromJson(JSONObject(it.readText())) }
        }
        for (r in listOf("own", "lib:c1", "preset:default.json", "preset:fallout4.json", "preset:wasd.json")) assertTrue(r, mapsPad(r))
        // Nothing chosen, attached by its exe list, deleted.
        for (r in listOf("", "preset:miside.json", "preset:darksouls.json", "lib:gone")) assertFalse(r, mapsPad(r))
    }

    @Test fun deadLayoutIsAutomatic() {
        val load = { r: String -> if (r == "lib:t1") template("pad.json") else null }
        assertEquals("lib:t1", TouchLayouts.live("lib:t1", load))
        assertEquals("", TouchLayouts.live("lib:gone", load)); assertEquals("", TouchLayouts.live(null, load))
    }

    @Test fun sharedLayouts() {
        val used = mapOf("game_a" to "lib:t1", "game_b" to "lib:t2", "game_c" to "lib:t2", "default" to "lib:t3", "game_d" to "preset:pad.json")
        assertFalse(TouchLayouts.shared(used, "lib:t1", "a")); assertTrue(TouchLayouts.shared(used, "lib:t1", null))
        assertTrue(TouchLayouts.shared(used, "lib:t2", "b"))
        assertTrue(TouchLayouts.shared(used, "lib:t3", "a")); assertTrue(TouchLayouts.shared(used, "lib:t3", null))
        assertFalse(TouchLayouts.shared(used, "lib:unused", null)); assertFalse("saved as a copy", TouchLayouts.shared(used, "preset:pad.json", "a"))
    }

    /** The automatic pad gets at least as big as the overlay before touch layouts did at the largest size setting. */
    @Test fun padReachesOldSizes() {
        val pad = template("pad.json"); val wide = template("pad-wide.json")
        for ((ratio, old) in listOf(4 / 3f to 0.85f, 16 / 10f to 0.95f, 16 / 9f to 1.05f, 20 / 9f to 1.35f, 21 / 9f to 1.4f)) {
            val w = (1080 * ratio).toInt()
            val l = if (TouchLayouts.widePad(pad, wide, w, 1080, 3f, Edges(), OverlayPrefs.SIZE_MAX)) wide else pad
            val scale = TouchPlacement.place(l, w.toFloat(), 1080f, 3f, Edges(), OverlayPrefs.SIZE_MAX).unit / 3
            assertTrue("$ratio: $scale < $old", scale >= old - 1e-3f)
        }
        assertFalse(TouchLayouts.widePad(pad, wide, 2400, 1080, 3f, Edges(), 1f)) // a tie keeps the usual arrangement
    }

    // ---- engine ----

    private class Fake : TouchEngine.Host {
        val sent = ArrayList<PadState>(); val apps = ArrayList<String>()
        val s get() = sent.lastOrNull() ?: PadState.REST
        override fun output(s: PadState) { sent += s }
        override fun app(action: String, down: Boolean) { apps += "$action $down" }
        override fun feedback(kind: Int) {}
    }
    private val h = Fake()

    /** Controls in a row, 100 px apart, the first at x = 50. */
    private fun engine(vararg c: TouchControl) = TouchEngine(h).apply {
        lives = c.mapIndexed { i, t -> Live(t, Box(i * 100f + 10, 10f, i * 100f + 90, 90f), 1f) }
    }
    private fun TouchEngine.press(i: Int, id: Int = i, now: Long = 0) = down(id, i * 100f + 50, 50f, now)

    @Test fun stickHeldWithButtons() {
        val e = engine(TouchControl("stick", 0, 2, 0f, 0f, 80f, 80f, listOf("in:LS")), btn("in:A"), btn("in:RT"), btn("w", "mouse:left"))
        e.press(0); assertTrue(e.move(0, 90f, 50f, 0))
        e.press(1); e.press(2); e.press(3)
        assertEquals(PadState(1f, 0f, 0f, 0f, 0f, 1f, 1 shl GamepadBridge.BTN_A, 0, mapOf("w" to 1f, "mouse:left" to 1f)), h.s)
        e.up(1, 0); e.up(3, 0)
        assertEquals(PadState(1f, 0f, 0f, 0f, 0f, 1f, 0, 0), h.s)
        // A finger that missed everything belongs to nobody.
        assertFalse(e.down(7, 50f, 500f, 0)); assertFalse(e.move(7, 50f, 50f, 0)); assertFalse(e.up(7, 0))
        val n = h.sent.size
        e.move(0, 90f, 50f, 0); assertEquals("same state sent twice", n, h.sent.size)
        e.releaseAll(); assertEquals(PadState.REST, h.s)
    }

    @Test fun sameTargetFromTwoControls() {
        val e = engine(btn("w"), btn("w"), btn("in:A"), btn("in:A"))
        for (i in 0..3) e.press(i)
        e.up(0, 0); e.up(2, 0)
        assertEquals(mapOf("w" to 1f), h.s.direct); assertEquals(1 shl GamepadBridge.BTN_A, h.s.btn)
        e.up(1, 0); e.up(3, 0); assertEquals(PadState.REST, h.s)
    }

    @Test fun toggleStaysUntilTappedAgainOrReleased() {
        val e = engine(btn("Shift_L", mode = "toggle"))
        e.press(0); e.up(0, 0); assertEquals(mapOf("Shift_L" to 1f), h.s.direct)
        e.press(0); e.up(0, 0); assertEquals(PadState.REST, h.s)
        e.press(0); e.releaseAll(); assertEquals(PadState.REST, h.s)
        e.press(0); e.up(0, 0); e.hidden = true; assertEquals(PadState.REST, h.s)
        e.hidden = false; e.press(0); e.lives = emptyList(); assertEquals(PadState.REST, h.s)
    }

    @Test fun turboPhases() {
        val e = engine(btn("w", mode = "turbo"))
        e.press(0, now = 1000); assertTrue(e.turbo); assertEquals(1, h.s.direct.size)
        e.tick(1000 + ButtonControl.TURBO_MS); assertTrue(h.s.direct.isEmpty())
        e.tick(1000 + 2 * ButtonControl.TURBO_MS); assertEquals(1, h.s.direct.size)
        e.up(0, 2000); assertFalse(e.turbo); assertEquals(PadState.REST, h.s)
    }

    @Test fun onlyMenuWhenHidden() {
        val e = engine(btn("w"), btn("app:menu"))
        e.hidden = true
        assertFalse(e.press(0)); assertTrue(e.press(1)); e.releaseAll()
        assertEquals(listOf("app:menu true", "app:menu false"), h.apps); assertTrue(h.sent.isEmpty())
    }

    @Test fun smallControlsForgiveNearMisses() {
        val e = TouchEngine(h).apply { lives = listOf(Live(btn("a"), Box(100f, 100f, 130f, 130f), 1f), Live(btn("b"), Box(135f, 100f, 235f, 200f), 1f)) }
        assertTrue(e.down(0, 94f, 115f, 0)); assertEquals(mapOf("a" to 1f), h.s.direct); e.up(0, 0)
        assertFalse(e.down(0, 88f, 115f, 0)); assertFalse("big controls do not", e.down(0, 239f, 150f, 0))
        assertTrue(e.down(0, 136f, 150f, 0)); assertEquals("a direct hit wins", mapOf("b" to 1f), h.s.direct)
    }

    @Test fun directionTargets() {
        val dirs = listOf("w", "s", "mouse:x-", "pad:RS_RIGHT")
        val e = engine(TouchControl("stick", 0, 0, 0f, 0f, 80f, 80f, dirs, floating = true), TouchControl("dpad", 0, 0, 0f, 0f, 80f, 80f, listOf("in:DPAD"), "rect"),
            TouchControl("trigger", 0, 0, 0f, 0f, 80f, 80f, listOf("in:LT"), "rect"))
        e.down(0, 60f, 60f, 0); assertEquals(PadState.REST, h.s) // floating: starts centred under the finger
        e.move(0, 60f, 50f, 0); assertTrue("a quarter up is not a key press", h.s.direct.isEmpty())
        e.move(0, 60f, 0f, 0); assertEquals(mapOf("w" to 1f), h.s.direct)
        e.move(0, 80f, 60f, 0); assertEquals(0.5f, h.s.direct["pad:RS_RIGHT"]!!, 1e-4f)
        e.move(0, 40f, 60f, 0); assertEquals(0.3536f, h.s.direct["mouse:x-"]!!, 1e-3f)
        e.up(0, 0)
        e.down(1, 185f, 15f, 0); assertEquals(GamepadBridge.HAT_UP or GamepadBridge.HAT_RIGHT, h.s.hat); e.up(1, 0)
        e.down(2, 250f, 42f, 0); assertEquals(0.5f, h.s.lt, 1e-4f); e.move(2, 250f, 300f, 0); assertEquals(1f, h.s.lt, 0f)
        e.up(2, 0); assertEquals(PadState.REST, h.s)
    }

    // ---- through the controller mapping ----

    @Test fun directBindingsSkipTheConfig() {
        val keys = ControllerConfig.WASD // no pad output at all
        val s = PadState.REST.copy(direct = mapOf("q" to 1f, "mouse:x+" to 0.4f, "pad:B" to 1f, "pad:RT" to 0.3f, "pad:LS_UP" to 0.7f, "e" to 0.4f))
        val t = HashSet<String>(); val mv = FloatArray(2)
        ControllerInput.collect(keys, s, t, mv)
        assertEquals(setOf("q"), t); assertEquals(0.4f, mv[0], 0f)
        val p = ControllerInput.padOut(keys, s)
        assertEquals(1 shl GamepadBridge.BTN_B, p.btn); assertEquals(0.3f, p.rt, 0f); assertEquals(-0.7f, p.ly, 0f)
        assertTrue(TouchLayout("t", listOf(btn("pad:B"))).usesPad); assertFalse(TouchLayout("t", listOf(btn("in:B"))).usesPad)
    }

    @Test fun captions() {
        val c = ControllerConfig.FALLBACK
        assertEquals("A", ControlTypes.caption(btn("in:A"), c)); assertEquals("SPACE", ControlTypes.caption(btn("in:A"), ControllerConfig.WASD))
        assertEquals("CTRL+C", ControlTypes.caption(btn("Control_L", "c"), c))
        assertEquals("WASD", ControlTypes.caption(TouchControl("stick", 0, 0, 0f, 0f, 9f, 9f, listOf("w", "s", "a", "d")), c))
        assertNull(TouchIcons.vector("nope"))
    }
}
