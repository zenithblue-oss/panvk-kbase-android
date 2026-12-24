// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameMenuTest {
    @Test fun offersWhatTheScreenCanShow() {
        assertEquals(listOf(30, 40, 45, 60), fpsSteps(60))
        assertEquals(listOf(30, 40, 45, 60, 90), fpsSteps(90))
        assertEquals(FPS_STEPS, fpsSteps(144))
        assertEquals(listOf(30, 40, 45, 60), fpsSteps(48))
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
