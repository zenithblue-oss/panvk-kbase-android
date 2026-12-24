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
        for (blur in listOf(true, false)) for (text in listOf(cs.onSurface, cs.onSurfaceVariant, cs.primary, cs.error)) for (game in listOf(Color.White, Color.Black)) {
            val b = cs.surface.copy(alpha = windowTint(blur)).compositeOver(game).luminance() + 0.05f
            assertTrue("$text over $game, blur $blur", (text.luminance() + 0.05f) / b >= 4.5f)
        }
    }

    @Test
    fun withoutBlurTheMenuHidesMore() {
        assertEquals(GLASS_TINT, windowTint(true))
        assertTrue(windowTint(false) > 0.9f)
    }
}
