// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FpsOverlayTest {
    init { englishTexts() }

    private val area = Box(16f, 4f, 984f, 440f)
    private fun place(c: OverlaySpot, vararg controls: Box) = overlayPlace(c, 90f, 16f, area, controls.toList())

    private fun row(v: Map<OverlayPart, String>) = v.entries.joinToString("  ") { (p, s) -> "${p.label} $s".trim() }.trim()

    @Test fun oneRow() {
        assertEquals("FPS 58  CPU 12%  GPU 88%  RAM 1.4 GB  BAT 34 °C", row(overlayValues(57.6, 341, 12.4, "88%", 1_468_006)))
        assertEquals("nothing is known yet", "FPS –  CPU –  RAM –", row(overlayValues(null, 0, Double.NaN, null, 0)))
        assertEquals("FPS 60  CPU 100%  RAM 12 GB", row(overlayValues(60.0, 0, 100.7, null, 12_400_000)))
        assertEquals("real frames, and all pictures", "FPS 32  FG 64  CPU 50%  RAM –", row(overlayValues(32.4, 0, 50.0, null, 0, 63.8)))
        assertEquals("FPS –  FG –  CPU –  RAM –", row(overlayValues(null, 0, Double.NaN, null, 0, Double.NaN)))
        assertEquals("not wider than its place", "RAM 10 GB", row(overlayValues(60.0, 0, 1.0, null, 10_470_000)).substringAfter("1%  "))
    }

    @Test fun swapOfThePhone() {
        val m = "MemTotal:        7495372 kB\nSwapCached:        42228 kB\nSwapTotal:       3747680 kB\nSwapFree:         706908 kB\n"
        assertEquals(3_040_772L to 3_747_680L, swapKb(m))
        assertNull("no swap", swapKb("SwapTotal:             0 kB\nSwapFree:              0 kB\n"))
        assertNull("not readable", swapKb(""))
        assertNull(swapKb("SwapTotal:       3747680 kB\n"))
        assertEquals("FPS 60  CPU 1%  RAM 2.9 GB  SWAP 2.9 GB  BAT 34 °C", row(overlayValues(60.0, 340, 1.0, null, 3_040_772, swap = swapKb(m))))
        assertEquals("SWAP 10 GB", row(overlayValues(60.0, 0, 1.0, null, 0, swap = 10_485_760L to 12_582_912L)).substringAfter("–  "))
        val all = setOf(OverlayPart.FPS, OverlayPart.SWAP)
        assertEquals(setOf(OverlayPart.FPS), fitting(all, 60f, 10f) { 50f })
    }

    @Test fun aNarrowScreenLosesTheGraphFirst() {
        val all = OverlayPart.entries.toSet() - OverlayPart.FG - OverlayPart.SWAP // 6 parts of 50 with 5 gaps of 10
        fun lost(max: Float) = all - fitting(all, max, 10f) { 50f }
        assertEquals(emptySet<OverlayPart>(), lost(350f))
        assertEquals(setOf(OverlayPart.GRAPH), lost(349f))
        assertEquals(setOf(OverlayPart.GRAPH), lost(290f))
        assertEquals(setOf(OverlayPart.GRAPH, OverlayPart.BATTERY), lost(289f))
        assertEquals("the rest always stays", setOf(OverlayPart.GRAPH, OverlayPart.BATTERY), lost(10f))
    }

    @Test fun aPhoneThatHidesTheGpuLoadShowsNone() {
        assertEquals("FPS 60  CPU 12%  RAM 0.5 GB  BAT 34 °C", row(overlayValues(60.0, 340, 12.0, gpuLoad(null, 0), 524_288)))
        assertNull(gpuLoad("", 0))
        assertNull(gpuLoad("vram=1", 0))
        assertEquals("83%", gpuLoad("load=83\nvram=165822464\n", 500))
        assertEquals("0%", gpuLoad("load=0\n", 500))
        assertEquals("100%", gpuLoad("load=104\n", 500))
        assertEquals("the game does not draw", "–", gpuLoad("load=83\n", 3001))
    }

    @Test fun theGraphKeepsTheLastMinute() {
        val s = ArrayDeque<Float>()
        for (i in 1..GRAPH_SECONDS + 5) s.addSecond(i.toFloat())
        assertEquals((6..GRAPH_SECONDS + 5).map { it.toFloat() }, s.toList())
    }

    @Test fun theGraphEndsAtTheRightEdge() {
        assertEquals(listOf(30, 30, 60, 60, 120, 240, 240), listOf(0f, 31f, 32f, 60.4f, 90f, 144f, 500f).map { graphTop(listOf(it, 0f)) })
        assertEquals(30, graphTop(emptyList()))
        assertEquals(0, graphLines(emptyList(), 60, 118f, 20f).size + graphLines(listOf(60f), 60, 118f, 20f).size)
        assertEquals(listOf(114f, 20f, 116f, 10f, 116f, 10f, 118f, 0f), graphLines(listOf(0f, 30f, 61f), 60, 118f, 20f).toList())
        assertEquals("a full graph starts at the left edge", 0f, graphLines(List(GRAPH_SECONDS) { 60f }, 60, 118f, 20f)[0], 0.001f)
    }

    @Test fun theMenuOffersAllSpotsAsTheyLieOnTheScreen() =
        assertEquals(OverlaySpot.entries.sortedWith(compareBy({ it.bottom }, { it.side })), PLACES.map { it.first })

    @Test fun staysInTheCornerWhenItIsFree() {
        val middle = Box(400f, 200f, 500f, 300f)
        assertEquals(16f to 4f, place(OverlaySpot.TOP_LEFT, middle))
        assertEquals(894f to 4f, place(OverlaySpot.TOP_RIGHT, middle))
        assertEquals(894f to 424f, place(OverlaySpot.BOTTOM_RIGHT, middle))
        assertEquals(16f to 424f, place(OverlaySpot.BOTTOM_LEFT, middle))
        assertEquals(455f to 424f, place(OverlaySpot.BOTTOM, middle))
        assertEquals(455f to 4f, place(OverlaySpot.TOP, middle))
    }

    @Test fun theMiddleGoesToTheNearerSideOfTheControls() {
        assertEquals("beside the menu button", 520f to 4f, place(OverlaySpot.TOP, Box(470f, 0f, 520f, 40f)))
        assertEquals(390f to 4f, place(OverlaySpot.TOP, Box(480f, 0f, 530f, 40f)))
        assertEquals("the nearer side is not free", 600f to 424f, place(OverlaySpot.BOTTOM, Box(480f, 400f, 600f, 440f), Box(0f, 400f, 450f, 440f)))
        assertEquals("the edge is full", 455f to 384f, place(OverlaySpot.BOTTOM, Box(0f, 400f, 1000f, 440f)))
    }

    @Test fun goesBesideTheControlsOfItsEdge() {
        val lt = Box(7f, 8f, 69f, 46f); val lb = Box(75f, 8f, 137f, 46f); val rt = Box(931f, 8f, 993f, 46f)
        assertEquals(137f to 4f, place(OverlaySpot.TOP_LEFT, lb, lt, rt))
        assertEquals(841f to 4f, place(OverlaySpot.TOP_RIGHT, lb, lt, rt))
    }

    @Test fun roomAtTheEdge() {
        val area = Box(16f, 4f, 984f, 496f)
        val l3 = Box(200f, 470f, 300f, 500f); val r3 = Box(700f, 470f, 800f, 500f); val top = Box(400f, 0f, 600f, 40f)
        assertEquals(968f, edgeRoom(OverlaySpot.BOTTOM, 16f, area, listOf(top)))
        assertEquals(400f, edgeRoom(OverlaySpot.BOTTOM, 16f, area, listOf(r3, l3, top)))
        assertEquals(384f, edgeRoom(OverlaySpot.TOP, 16f, area, listOf(r3, l3, top)))
        assertEquals(0f, edgeRoom(OverlaySpot.TOP, 16f, area, listOf(Box(0f, 0f, 1000f, 60f))))
    }

    @Test fun goesPastTheControlsWhenItsEdgeIsFull() {
        assertEquals(16f to 60f, place(OverlaySpot.TOP_LEFT, Box(0f, 0f, 1000f, 60f)))
        assertEquals(894f to 364f, place(OverlaySpot.BOTTOM_RIGHT, Box(0f, 400f, 1000f, 440f), Box(0f, 380f, 1000f, 420f)))
        assertEquals("beside what is in the next row", 137f to 60f, place(OverlaySpot.TOP_LEFT, Box(0f, 0f, 1000f, 60f), Box(0f, 50f, 137f, 90f)))
        assertEquals("no free place", 16f to 4f, place(OverlaySpot.TOP_LEFT, Box(0f, 0f, 1000f, 440f)))
    }
}
