package dev.zenithblue.panvklauncher

import com.winlator.xserver.BufferTurn
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Order of the window buffers of the EGL present path: what is written, what is shown, when old content is copied. */
class BufferTurnTest {
    @Test
    fun twoBuffersTakeTurns() {
        val t = BufferTurn(2)
        assertNotEquals("never write the shown buffer", t.shown(), t.write())
        val first = t.write()
        assertFalse("both start empty", t.begin(false))
        assertEquals(first, t.take())
        assertNotEquals(first, t.write())
        assertFalse(t.begin(true))
        assertNotEquals(first, t.take())
        assertEquals(first, t.write())
    }

    @Test
    fun partialUpdateAfterATurnCopiesOnce() {
        val t = BufferTurn(2)
        t.begin(true); t.take()
        assertTrue("the other buffer has the older picture", t.begin(false))
        assertFalse("already complete", t.begin(false))
        t.take()
        assertFalse("a full frame replaces everything", t.begin(true))
        assertFalse(t.begin(false))
    }

    @Test
    fun drawingAgainWithoutNewContentKeepsTheBuffer() {
        val t = BufferTurn(2)
        t.begin(true)
        val shown = t.take()
        assertEquals(shown, t.take())
        assertNotEquals(shown, t.write())
    }

    @Test
    fun threeBuffersWriteTheOldestPicture() {
        val t = BufferTurn(3)
        val shown = List(9) { t.begin(true); t.take() }
        for (i in 3..8) assertEquals(shown[i - 3], shown[i])
        assertEquals(3, shown.toSet().size)
        assertEquals("shown two pictures before the current one", shown[6], t.write())
    }

    @Test
    fun oneBufferNeverCopies() {
        val t = BufferTurn(1)
        repeat(3) {
            assertEquals(0, t.write())
            assertFalse(t.begin(false))
            assertEquals(0, t.take())
        }
    }

    /** Random full and partial writes and frames, on real arrays, against one plain picture. */
    @Test
    fun shownPictureIsAlwaysTheNewest() {
        for (count in 1..3) {
            val t = BufferTurn(count)
            val rnd = Random(count)
            val bufs = Array(count) { IntArray(16) }
            val want = IntArray(16)
            for (step in 1..5000) {
                if (rnd.nextInt(3) == 0) {
                    assertArrayEquals("step $step", want, bufs[t.take()])
                } else {
                    val full = rnd.nextBoolean()
                    val from = if (full) 0 else rnd.nextInt(16)
                    val to = if (full) 16 else rnd.nextInt(from, 16) + 1
                    val w = t.write()
                    if (count > 1) assertNotEquals("step $step", t.shown(), w)
                    if (t.begin(full)) bufs[t.shown()].copyInto(bufs[w])
                    bufs[w].fill(step, from, to)
                    want.fill(step, from, to)
                }
            }
        }
    }
}
