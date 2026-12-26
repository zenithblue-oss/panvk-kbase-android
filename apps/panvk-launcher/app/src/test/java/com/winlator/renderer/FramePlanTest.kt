// SPDX-License-Identifier: MIT
package com.winlator.renderer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePlanTest {
    private val ms = 1_000_000L

    /** A game with a real frame every [period], whose generated frames take [work] each, on a display of [hz]. */
    private inner class Run(val hz: Int, val wanted: Int, val work: Long, val limit: Int = 0, val period: (Int) -> Long) {
        val plan = FramePlan()
        val refresh = 1_000_000_000L / hz
        /** When a picture was shown, and which: 2.5 lies in the middle of the real frames 2 and 3. */
        val shown = ArrayList<Pair<Long, Double>>()
        var slowAt = 0L

        fun go(seconds: Int): Run {
            val finish = LongArray(wanted + 1)
            val order = LongArray(wanted + 1)
            val steps = HashMap<Long, Int>()
            val step = HashMap<Pair<Long, Int>, Int>()
            var slot = 0
            var next = 1_000 * ms
            var gpuFree = 0L
            var frame = 0
            for (v in 1_000 * ms / refresh..(1_000L + seconds * 1000) * ms / refresh) {
                val now = v * refresh
                fun collect(at: Long) { for (s in finish.indices) if (order[s] != 0L && finish[s] <= at) { plan.finished(at - order[s], work); order[s] = 0 } }
                while (next <= now) {
                    collect(next)
                    val n = plan.arrive(next, wanted, refresh)
                    steps[frame.toLong()] = n
                    for (k in 1 until n) if (plan.inTime(k, n, next)) {
                        if (order[slot] != 0L || plan.holds(slot)) { plan.missed(); break }
                        gpuFree = maxOf(gpuFree, next) + work
                        finish[slot] = gpuFree; order[slot] = next
                        step[frame.toLong() to slot] = k
                        plan.addGenerated(slot, frame.toLong(), k, n)
                        slot = (slot + 1) % finish.size
                    }
                    plan.addReal(frame, frame.toLong())
                    if (plan.tooSlow(next, limit) && slowAt == 0L) slowAt = next
                    next += period(frame++)
                }
                collect(now)
                plan.refresh(now, refresh) { order[it] == 0L }?.let { p ->
                    shown += now to if (p.real) p.sequence.toDouble() else p.sequence - 1 + step[p.sequence to p.buffer]!!.toDouble() / steps[p.sequence]!!
                }
            }
            return this
        }

        fun after(sec: Int) = shown.filter { it.first > (1000 + sec * 1000) * ms }
        fun fps(sec: Int) = after(sec).let { (it.size - 1) * 1e9 / (it.last().first - it.first().first) }
        /** The longest and the shortest time between two pictures, in refreshes. */
        fun gaps(sec: Int) = after(sec).zipWithNext { a, b -> ((b.first - a.first) + refresh / 2) / refresh }.let { it.min() to it.max() }
    }

    @Test fun neverMorePicturesThanTheDisplayShows() {
        val hz90 = 1_000_000_000L / 90
        val hz60 = 1_000_000_000L / 60
        assertEquals(listOf(2, 3, 3), listOf(2, 3, 4).map { FramePlan.steps(it, 1_000_000_000L / 30, hz90) })
        assertEquals(listOf(2, 2, 2), listOf(2, 3, 4).map { FramePlan.steps(it, 1_000_000_000L / 30, hz60) })
        assertEquals("45 of 90", 2, FramePlan.steps(4, 1_000_000_000L / 45, hz90))
        assertEquals("nothing fits between", 1, FramePlan.steps(4, 1_000_000_000L / 60, hz90))
        assertEquals("faster than the display", 1, FramePlan.steps(2, 1_000_000_000L / 200, hz60))
    }

    @Test fun picturesComeInOrderAtEvenTimes() {
        for ((wanted, hz, fps) in listOf(Triple(2, 60, 60.0), Triple(2, 90, 60.0), Triple(3, 90, 90.0), Triple(2, 120, 60.0), Triple(4, 120, 120.0))) {
            val r = Run(hz, wanted, 4 * ms) { 33_333_333L }.go(8)
            assertEquals("${wanted}x at $hz Hz", fps, r.fps(2), 0.5)
            val (least, most) = r.gaps(2)
            assertTrue("${wanted}x at $hz Hz: $least to $most", most - least <= if (fps.toInt() == hz) 0 else 1)
            assertTrue(r.after(2).zipWithNext { a, b -> b.second > a.second }.all { it })
            assertEquals(0L, r.slowAt)
        }
    }

    @Test fun anUnevenGameKeepsItsRealFrames() {
        val r = Run(120, 2, 5 * ms) { if (it % 2 == 0) 29 * ms else 37 * ms }.go(8)
        val real = r.after(2).count { it.second % 1.0 == 0.0 }
        assertEquals(6 * 30.0, real.toDouble(), 3.0)
        assertTrue(r.fps(2) > 55)
        assertEquals(0L, r.slowAt)
    }

    @Test fun aLateFrameIsDroppedAndTheRealOnesGoOn() {
        val r = Run(90, 2, 200 * ms) { 33_333_333L }.go(12)
        assertTrue("only real ones", r.after(3).all { it.second % 1.0 == 0.0 })
        assertEquals(30.0, r.fps(3), 0.5)
        assertTrue(r.plan.total(), Regex("[1-9]\\d* generated, 0 shown, [1-9]\\d* dropped").matches(r.plan.total()))
        assertEquals("after the warm-up and two windows", 9.0, r.slowAt / 1e9, 0.5) // from 1 s on
    }

    @Test fun tooMuchOfTheGpuEndsItUnlessTheLimitHoldsTheGame() {
        assertTrue("the tablet, GPU full", Run(90, 2, 18 * ms) { 40 * ms }.go(12).slowAt > 0)
        assertEquals("held at 30", 0L, Run(90, 2, 18 * ms, 30) { 33_333_333L }.go(12).slowAt)
        assertEquals("with a break now and then", 0L, Run(90, 2, 18 * ms, 30) { if (it % 45 == 0) 200 * ms else 33_333_333L }.go(16).slowAt)
        assertTrue("below its limit of 60", Run(90, 2, 18 * ms, 60) { 40 * ms }.go(12).slowAt > 0)
        assertEquals("the X6 Pro", 0L, Run(120, 4, 2 * ms) { 33_333_333L }.go(12).slowAt)
    }

    @Test fun nothingIsGeneratedAcrossAPause() {
        val plan = FramePlan()
        var now = 1_000 * ms
        repeat(20) { now += 33 * ms; plan.arrive(now, 2, 8 * ms) }
        assertEquals(2, plan.arrive(now + 33 * ms, 2, 8 * ms))
        assertEquals(1, plan.arrive(now + 700 * ms, 2, 8 * ms))
        plan.addReal(3, 40)
        assertEquals("at once", 3, plan.refresh(now + 700 * ms, 8 * ms) { false }!!.buffer)
        assertTrue(plan.isEmpty)
        assertFalse(plan.holds(3))
    }

    @Test fun afterAPauseOnlyTheNewestCounts() {
        val plan = FramePlan()
        plan.arrive(1_000 * ms, 2, 8 * ms); plan.addReal(0, 1)
        plan.arrive(1_300 * ms, 2, 8 * ms); plan.addReal(1, 2)
        plan.arrive(1_600 * ms, 2, 8 * ms); plan.addReal(2, 3)
        assertEquals("what is behind is left out", 3L, plan.refresh(1_600 * ms, 8 * ms) { true }!!.sequence)
        plan.addReal(4, 4)
        plan.clear()
        assertNullPicture(plan)
    }

    private fun assertNullPicture(plan: FramePlan) = assertEquals(null, plan.refresh(9_000 * ms, 8 * ms) { true })
}
