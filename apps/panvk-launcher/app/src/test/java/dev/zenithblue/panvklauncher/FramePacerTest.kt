// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import com.winlator.xserver.FramePacer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The FPS limit: when the X server lets the next frame of a game in. */
class FramePacerTest {
    private val ms = 1_000_000L
    private val window = 7
    private val pacer = FramePacer()
    private var now = 5_000 * ms

    private fun ask(id: Int = window) = assertEquals(0L, pacer.hold(14, 0, id, now)) // GetGeometry
    private fun shmPut(id: Int = window) = pacer.hold(-101, 3, id, now)
    private fun put(id: Int = window) = pacer.hold(72, 2, id, now)

    /** One frame that is ready [work] after the last one went in, as Mesa sends it. Returns the time it goes in. */
    private fun frame(work: Long): Long {
        now += work
        while (true) { val until = shmPut(); if (until == 0L) break; assertTrue(until > now); now = until }
        ask()
        return now
    }

    private fun gaps(n: Int, work: Long): List<Long> { var last = now; return List(n) { val t = frame(work); (t - last).also { last = t } } }

    @Before fun fresh() { FramePacer.start(0); ask() }
    @After fun off() = FramePacer.start(0)

    @Test fun offHoldsNothing() = assertEquals(List(100) { 2 * ms }, gaps(100, 2 * ms))

    @Test fun paceIsEvenAndDoesNotDrift() {
        for (fps in listOf(30, 40, 45, 60, 90, 120)) {
            FramePacer.limit = fps
            frame(ms); frame(ms)
            val t0 = now
            val g = gaps(fps * 10, ms)
            assertEquals("$fps", setOf(1_000_000_000L / fps), g.toSet())
            assertEquals(10_000.0, (now - t0) / 1e6, 0.01)
        }
    }

    @Test fun aLateWakeUpIsMadeUpFor() {
        FramePacer.limit = 50
        frame(ms)
        val t0 = now
        repeat(100) { now += ms; val until = shmPut(); now = until + ms / 2; assertEquals(0L, shmPut()); ask() } // each time 0.5 ms late
        assertEquals(2000.5, (now - t0) / 1e6, 0.001)
    }

    @Test fun aSlowGameIsNotHeld() {
        FramePacer.limit = 60
        assertEquals(List(50) { 25 * ms }, gaps(50, 25 * ms))
    }

    @Test fun noBurstAfterAPause() {
        FramePacer.limit = 50
        gaps(10, ms)
        frame(60_000 * ms) // minimised, a loading screen, a debugger
        assertEquals(List(10) { 20 * ms }, gaps(10, ms))
    }

    @Test fun aChangeCountsFromTheNextFrame() {
        FramePacer.limit = 10
        gaps(3, ms)
        now += ms
        assertEquals(99 * ms, shmPut() - now)
        FramePacer.limit = 100 // while the frame is held
        assertEquals(9 * ms, shmPut() - now)
        FramePacer.limit = 0
        assertEquals(0L, shmPut())
        ask()
        assertEquals(List(5) { ms }, gaps(5, ms))
        FramePacer.limit = 100
        assertEquals(10 * ms, gaps(5, ms).last())
    }

    @Test fun theOtherPicturesOfAFrameAndDialogsAreNotHeld() {
        FramePacer.limit = 10
        frame(ms)
        now += ms
        val until = put()
        assertTrue(until > now)
        now = until
        assertEquals(0L, put())
        repeat(5) { assertEquals(0L, put()) } // the damaged parts of the same frame
        repeat(50) { assertEquals(0L, put(id = 8)) } // Wine draws a dialog and never asks for its geometry
        ask()
        assertTrue(put() > now)
    }

    @Test fun twoWindowsHaveTheirOwnPace() {
        FramePacer.limit = 10
        ask(8)
        assertEquals(0L, shmPut()); assertEquals(0L, shmPut(8))
        ask(); ask(8)
        now += 100 * ms
        assertEquals(0L, shmPut()); assertEquals(0L, shmPut(8))
        pacer.remove(8) // closed: a new window with this id starts afresh
        ask(8)
        assertEquals(0L, shmPut(8))
    }

    @Test fun frameTimesOfTheLastSecond() {
        assertEquals(0, FramePacer.frameTimes(now).size)
        FramePacer.limit = 50
        gaps(3000, ms) // more than the list holds
        val t = FramePacer.frameTimes(now - 1_000 * ms)
        assertEquals(List(50) { 20_000L }, t.toList())
        assertEquals(1022, FramePacer.frameTimes(0).size)
        FramePacer.start(0)
        assertEquals(0, FramePacer.frameTimes(0).size)
    }

    // ---- the setting ----

    @Test fun startsWithTheSettingOfTheGame() {
        assertEquals(45, LaunchOptions(fpsLimit = 45).startLimit)
        assertEquals(0, LaunchOptions().startLimit)
        assertEquals("the user limits it with a variable", 0, LaunchOptions(fpsLimit = 45, env = mapOf("DXVK_FRAME_RATE" to "30")).startLimit)
    }

    @Test fun isStoredWithTheGame() {
        val s = Shortcut(id = "g1", name = "Game", exe = "/game.exe")
        fun stored(n: Int) = ShortcutStore.fromJson(JSONObject(ShortcutStore.toJson(s.copy(fpsLimit = n)).toString())).fpsLimit
        for (n in listOf(0, 30, 47, 144)) assertEquals(n, stored(n))
        assertEquals(0, stored(-5)); assertEquals(0, stored(5000))
    }

    @Test fun soIsFrameGeneration() {
        val s = Shortcut(id = "g1", name = "Game", exe = "/game.exe")
        assertEquals("off by default", 0, ShortcutStore.fromJson(JSONObject("""{"id":"g1","exe":"/game.exe"}""")).frameGen)
        fun stored(n: Int) = ShortcutStore.fromJson(JSONObject(ShortcutStore.toJson(s.copy(frameGen = n)).toString())).frameGen
        assertEquals(listOf(0, 0, 2, 3, 4, 0), listOf(0, 1, 2, 3, 4, 5).map(::stored))
        fun quality(n: Int) = ShortcutStore.fromJson(JSONObject(ShortcutStore.toJson(s.copy(frameGenQuality = n)).toString())).frameGenQuality
        assertEquals(listOf(0, 1, 3, 0), listOf(0, 1, 3, 4).map(::quality))
    }
}
