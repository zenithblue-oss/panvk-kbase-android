// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.os.Looper
import android.util.LruCache
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.winlator.renderer.ViewTransformation
import com.winlator.xserver.BufferTurn
import com.winlator.xserver.Drawable
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.nio.ByteBuffer
import java.time.Duration

/** Window buffers in plain memory, counted. */
@Implements(Drawable::class)
class CountedBuffers {
    companion object {
        val alive = mutableSetOf<Long>()
        private var last = 0L
        @JvmStatic @Implementation fun __staticInitializer__() {}
        @JvmStatic @Implementation fun ahbAllocate(width: Int, height: Int): Long = (++last).also { alive += it }
        @JvmStatic @Implementation fun ahbGetStride(ahb: Long): Short = 64
        @JvmStatic @Implementation fun ahbLock(ahb: Long): ByteBuffer = ByteBuffer.allocateDirect(64 * 64 * 4)
        @JvmStatic @Implementation fun ahbSync(ahb: Long, data: ByteBuffer): ByteBuffer? = null
        @JvmStatic @Implementation fun ahbRelease(ahb: Long) { alive -= ahb }
        @JvmStatic @Implementation fun fillRect(x: Short, y: Short, width: Short, height: Short, color: Int, stride: Short, data: ByteBuffer) {}
        @JvmStatic @Implementation fun copyArea(srcX: Short, srcY: Short, dstX: Short, dstY: Short, width: Short, height: Short, srcStride: Short, dstStride: Short, from: ByteBuffer, to: ByteBuffer) {
            to.duplicate().put(from.duplicate().apply { clear() })
        }
    }
}

/** What PanPlay itself holds while a game runs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [CountedBuffers::class], instrumentedPackages = ["com.winlator.xserver"])
class MemoryTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val memory get() = ReflectionHelpers.getField<LruCache<String, ImageBitmap>>(Covers, "memory")
    private fun cover() = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).asImageBitmap()
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))

    @After fun end() {
        ReflectionHelpers.callInstanceMethod<Unit>(Covers, "setAway", ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false))
        memory.evictAll()
        Drawable.eglPresent = false
        CountedBuffers.alive.clear()
    }

    @Test fun aGameTakesThePicturesAndTheyComeBack() {
        memory.put("gog/1", cover())
        val a = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        a.setContent { PanvkTheme("dark", false) { Cover("One", "gog", "1") } }
        idle()
        Covers.forget()
        idle()
        assertEquals(0, memory.size())
        val shown = ReflectionHelpers.getField<Set<String>>(Covers, "shown")
        assertEquals("the tile let go of its picture", setOf("gog/1"), shown)
        Covers.back(a)
        repeat(100) { if (Covers.away) Thread.sleep(20) }
        assertFalse(Covers.away)
        assertTrue(shown.isEmpty())
    }

    @Test fun androidWantsMemory() {
        memory.put("gog/1", cover())
        ContainerDocumentsProvider().onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(0, memory.size())
        assertFalse("the tiles on the screen keep theirs", Covers.away)
    }

    private fun window(): Drawable {
        // The static fields that the shadow leaves empty.
        ReflectionHelpers.setStaticField(Drawable::class.java, "ahbDrawables", mutableSetOf<Drawable>())
        Drawable.ahbMode = BufferTurn.Mode.THREE
        Drawable.eglPresent = true
        return Drawable(1, 64, 64, null).also { it.attachAhb() }
    }

    @Test fun aQuietWindowHasOneBuffer() {
        val w = window()
        assertEquals(1, CountedBuffers.alive.size)
        repeat(50) { w.fillColor(it) } // one paint
        assertEquals(1, w.ahbCount)
        repeat(12) { ShadowSystemClock.advanceBy(Duration.ofMillis(5)); w.fillColor(it) }
        assertEquals("a game", 3, w.ahbCount)
        assertEquals(3, CountedBuffers.alive.size)
        w.releaseAhb()
        assertTrue(CountedBuffers.alive.isEmpty())
    }

    /** While a frame samples it: the X server must not wait for the GL thread, which may want one of its locks. */
    @Test fun aWriteDuringAFrameDoesNotWait() {
        val w = window()
        assertFalse(w.waitsForFrame())
        w.markDrawn(-1)
        w.fillColor(1) // would never return: the clock of these tests stands still
        assertEquals(3, w.ahbCount)
    }

    @Test fun frameGenerationGivesItsBuffersBack() {
        val w = window()
        assertEquals(5, w.replaceAhbs(5).size)
        assertEquals(5, CountedBuffers.alive.size)
        w.replaceAhbs(0)
        assertEquals(3, CountedBuffers.alive.size)
    }

    @Test fun paceOfAGame() {
        fun pace(ms: Long, writes: Int) = BufferTurn.Pace().let { p -> (1..writes).any { p.isGame(5_000_000_000L + it * ms * 1_000_000) } }
        assertTrue(pace(33, 10))
        assertTrue(pace(2, 40))
        assertFalse(pace(33, 9))
        assertFalse("twice a second for ever", pace(500, 1000))
    }

    @Test fun switchIsOffByItself() {
        assertFalse(UiPrefs.lessMemory(app))
        UiPrefs.setLessMemory(app, true)
        assertTrue(UiPrefs.lessMemory(app))
        val v = SurfaceView(app).apply { layout(0, 0, 800, 400) }
        assertNull("no copy of the game for the menu", runBlocking { glassFor(app, v) })
        UiPrefs.setLessMemory(app, false)
    }

    /** The compositor draws the picture of the game into it pixel by pixel. */
    @Test fun smallSurface() {
        for ((view, x) in listOf((2712 to 1220) to (1280 to 720), (2712 to 1220) to (1600 to 900), (2000 to 1200) to (1280 to 720), (2712 to 1220) to (800 to 600), (2400 to 1080) to (1280 to 536))) {
            val s = ViewTransformation.smallSurface(view.first, view.second, x.first, x.second, false)
            assertNotNull(s)
            val t = ViewTransformation().apply { update(s[0], s[1], x.first, x.second) }
            assertEquals("$view $x", x, t.viewWidth to t.viewHeight)
            assertEquals("the same shape", view.first / view.second.toDouble(), s[0] / s[1].toDouble(), 0.005)
        }
        assertArrayEquals(intArrayOf(1601, 720), ViewTransformation.smallSurface(2712, 1220, 1280, 720, false))
        assertArrayEquals(intArrayOf(1280, 720), ViewTransformation.smallSurface(2712, 1220, 1280, 720, true))
        assertNull("not smaller", ViewTransformation.smallSurface(1280, 720, 1920, 1080, false))
    }
}
