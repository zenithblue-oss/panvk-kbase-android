// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FpsOverlayTest {
    private val area = Box(16f, 4f, 984f, 440f)
    private fun place(c: OverlayCorner, vararg controls: Box) = overlayPlace(c, 90f, 16f, area, controls.toList())

    @Test fun twoValuesInALine() {
        assertEquals("58 FPS  34 °C\nCPU 12 %  GPU 88 %\nRAM 1.4 GB", overlayText(57.6, 341, 12.4, "88 %", 1_468_006))
        assertEquals("nothing is known yet", "– FPS  CPU –\nRAM –", overlayText(null, 0, Double.NaN, null, 0))
        assertEquals("CPU 100 %", overlayText(60.0, 0, 100.7, null, 1).substringAfter("FPS  ").substringBefore("\n"))
    }

    @Test fun aPhoneThatHidesTheGpuLoadShowsNone() {
        assertEquals("60 FPS  34 °C\nCPU 12 %  RAM 0.5 GB", overlayText(60.0, 340, 12.0, gpuLoad(null, 0), 524_288))
        assertNull(gpuLoad("", 0))
        assertNull(gpuLoad("vram=1", 0))
        assertEquals("83 %", gpuLoad("load=83\nvram=165822464\n", 500))
        assertEquals("0 %", gpuLoad("load=0\n", 500))
        assertEquals("100 %", gpuLoad("load=104\n", 500))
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

    @Test fun aTapGoesThroughAllCorners() {
        assertEquals(OverlayCorner.entries.toList(), generateSequence(OverlayCorner.TOP_LEFT) { it.next }.take(4).toList())
        assertEquals(OverlayCorner.TOP_LEFT, OverlayCorner.BOTTOM_LEFT.next)
    }

    @Test fun staysInTheCornerWhenItIsFree() {
        val middle = Box(400f, 200f, 500f, 300f)
        assertEquals(16f to 4f, place(OverlayCorner.TOP_LEFT, middle))
        assertEquals(894f to 4f, place(OverlayCorner.TOP_RIGHT, middle))
        assertEquals(894f to 424f, place(OverlayCorner.BOTTOM_RIGHT, middle))
        assertEquals(16f to 424f, place(OverlayCorner.BOTTOM_LEFT, middle))
    }

    @Test fun goesBesideTheControlsOfItsEdge() {
        val lt = Box(7f, 8f, 69f, 46f); val lb = Box(75f, 8f, 137f, 46f); val rt = Box(931f, 8f, 993f, 46f)
        assertEquals(137f to 4f, place(OverlayCorner.TOP_LEFT, lb, lt, rt))
        assertEquals(841f to 4f, place(OverlayCorner.TOP_RIGHT, lb, lt, rt))
        assertEquals(16f to 4f, place(OverlayCorner.TOP_LEFT, Box(0f, 0f, 1000f, 60f))) // no free place
    }
}
