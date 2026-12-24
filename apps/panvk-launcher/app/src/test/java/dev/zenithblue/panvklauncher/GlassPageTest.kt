// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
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
}
