// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Test

class FpsOverlayTest {
    private val area = Box(16f, 4f, 984f, 440f)
    private fun place(c: OverlayCorner, vararg controls: Box) = overlayPlace(c, 90f, 16f, area, controls.toList())

    @Test fun oneShortLine() {
        assertEquals("58 FPS  34 °C", overlayText(57.6, 341))
        assertEquals("60 FPS", overlayText(60.0, 0))
        assertEquals("– FPS  34 °C", overlayText(null, 340))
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
