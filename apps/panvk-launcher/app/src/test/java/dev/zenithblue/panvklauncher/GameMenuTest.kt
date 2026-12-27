// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameMenuTest {
    init { englishTexts() }

    @Test fun everyFpsLimitHasItsPlaceOnTheSlider() {
        for (fps in 0..120) assertEquals(fps, fpsAt(fpsPlace(fps)))
        assertEquals("the right end", listOf(120, 0, 0), listOf(130f, 130.5f, 140f).map(::fpsAt))
        assertEquals("a stored one above stands at 120", fpsPlace(120), fpsPlace(144))
    }

    @Test fun aFingerHits30And60() =
        assertEquals(listOf(27, 30, 30, 30, 33, 57, 60, 60, 63, 120, 0), listOf(27, 28, 30, 32, 33, 57, 58, 62, 63, 120, 0).map(::fpsSnap))

    @Test fun aKeyReachesEveryFpsLimit() {
        assertEquals("off, then all down to 1, and no further", listOf(0) + (120 downTo 1) + 1, generateSequence(0) { fpsStep(it, -1) }.take(122).toList())
        assertEquals(0, fpsStep(120, 1)); assertEquals(0, fpsStep(118, 5)); assertEquals(0, fpsStep(0, 5))
        assertEquals("a stored one above", 119, fpsStep(144, -1))
    }

    @Test fun runningTimeIsReadable() {
        assertEquals("0:00", runningTime(-5))
        assertEquals("2:03", runningTime(123_999))
        assertEquals("1:02:03", runningTime(3_723_000))
    }

    @Test fun aFilledScreenCountsForOneSession() {
        GameSession.set(null, "/a.exe")
        Stretch.on = true
        assertTrue(Stretch.on)
        GameSession.set(null, "/b.exe")
        assertFalse(Stretch.on)
    }
}
