// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassPageTest {
    @Test
    fun textStaysReadableOverAnyContent() {
        for (cs in listOf(LightScheme, DarkScheme)) for (text in listOf(cs.onSurface, cs.onSurfaceVariant)) for (behind in listOf(Color.White, Color.Black)) {
            val a = text.luminance() + 0.05f
            val b = cs.surface.copy(alpha = GLASS_TINT).compositeOver(behind).luminance() + 0.05f
            assertTrue("$text over $behind", maxOf(a, b) / minOf(a, b) >= 4.5f)
        }
    }

    /** The in-game menu is always dark, and its accent and error colors are texts too. */
    @Test
    fun menuStaysReadableOverAnyGame() {
        val cs = DarkScheme
        for (way in Glass.entries) for (text in listOf(cs.onSurface, cs.onSurfaceVariant, cs.primary, cs.error)) for (game in listOf(Color.White, Color.Black)) {
            val b = cs.surface.copy(alpha = windowTint(way)).compositeOver(Color.Black.copy(alpha = DIM).compositeOver(game)).luminance() + 0.05f
            assertTrue("$text over $game, $way", (text.luminance() + 0.05f) / b >= 4.5f)
        }
    }

    /** The loading page and the exit page over the art of a game. */
    @Test
    fun sessionPagesStayReadableOverAnyArt() {
        val cs = DarkScheme
        for (art in listOf(0xFFFFFFFF, 0xFFFF0000, 0xFFFFFF00, 0xFF808080, 0xFF505050, 0xFF000000)) {
            val dim = artDim(intArrayOf(0xFF000000.toInt(), art.toInt()))
            assertTrue(dim in 0.4f..0.7f) // the art can still be seen
            val b = Color.Black.copy(alpha = dim).compositeOver(Color(art)).luminance() + 0.05f
            for (text in listOf(cs.onSurface, cs.onSurfaceVariant, cs.primary, cs.error)) assertTrue("$text over ${art.toString(16)}", (text.luminance() + 0.05f) / b >= 4.5f)
        }
    }

    @Test
    fun theSystemBlursOnlyWhenItCanAndMay() {
        assertEquals(Glass.SYSTEM, glassWay(supported = true, on = true, picture = false, less = false))
        assertEquals(Glass.PICTURE, glassWay(supported = false, on = true, picture = true, less = false)) // Lenovo TB336FU
        assertEquals(Glass.PICTURE, glassWay(supported = true, on = false, picture = true, less = false)) // battery saver
        assertEquals(Glass.DARK, glassWay(supported = false, on = true, picture = false, less = false))
        for (can in listOf(true, false)) assertEquals("Use less memory", Glass.DARK, glassWay(supported = can, on = true, picture = true, less = true))
        assertTrue(windowTint(Glass.DARK) > windowTint(Glass.PICTURE))
    }

    @Test
    fun theBlurSpreadsAPointAndKeepsAPlainPicture() {
        val plain = IntArray(35) { 0x00336699 } // a surface may have no alpha
        boxBlur(plain, 7, 5, 2)
        assertTrue(plain.all { it == 0xFF336699.toInt() })
        val point = IntArray(35).also { it[2 * 7 + 3] = 0xFFFFFF }
        boxBlur(point, 7, 5, 1)
        for (y in 0 until 5) for (x in 0 until 7) assertEquals(if (y in 1..3 && x in 2..4) 28 else 0, point[y * 7 + x] and 255) // 255 / 3 / 3
    }
}
