// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Who sees the pages of the first start, and where they go on. */
class FirstStartTest {
    init { englishTexts() }

    @Test fun whoSeesThePages() {
        class Case(val what: String, val expected: FirstPage?, val mark: String? = null, val container: Boolean = false, val bundled: Boolean = true, val test: Boolean = false)
        for (c in listOf(
            Case("new installation, also with settings from a backup", FirstPage.LANGUAGE),
            Case("update with a container, good or damaged", null, container = true),
            Case("been through the pages", null, mark = "finished", container = true),
            Case("been through them, the container is gone", null, mark = "finished"),
            Case("closed on the second page", FirstPage.WELCOME, mark = "WELCOME"),
            Case("killed while it unpacked", FirstPage.SETUP, mark = "SETUP begun"),
            Case("killed with half a container", FirstPage.SETUP, mark = "SETUP begun", container = true),
            Case("closed after the set-up", FirstPage.ACCESS, mark = "ACCESS", container = true),
            Case("closed on the last page", FirstPage.DONE, mark = "DONE", container = true),
            Case("a mark that nobody knows", FirstPage.LANGUAGE, mark = "?", container = true),
            Case("adb with a program", null, test = true),
            Case("adb in the middle of the pages", null, mark = "SETUP begun", container = true, test = true),
            Case("an APK without the components", null, bundled = false),
        )) assertEquals(c.what, c.expected, firstPage(c.mark, c.container, c.bundled, c.test))
    }

    private var stored: String? = null
    private fun start(page: FirstPage?, begun: Boolean = false) = FirstStart(page, begun) { stored = it }
    /** As a new process reads it. */
    private fun again() = start(firstPage(stored, true, true, false), stored!!.endsWith(" begun"))

    @Test fun fromTheFirstPageToTheApp() {
        val f = start(FirstPage.LANGUAGE)
        assertFalse("nothing before the first page", f.canGoBack)
        f.go(FirstPage.WELCOME)
        f.back()
        assertEquals(FirstPage.LANGUAGE, f.page)
        f.begin()
        assertFalse("only on its page", f.running)
        f.go(FirstPage.SETUP)
        f.begin()
        assertTrue(f.running)
        assertFalse("not during the set-up", f.canGoBack)
        f.back()
        assertEquals(FirstPage.SETUP, f.page)
        f.succeeded()
        assertEquals(FirstPage.ACCESS, f.page)
        assertFalse("the set-up is over", f.canGoBack)
        f.go(FirstPage.DONE)
        f.finish()
        assertNull(f.page)
        assertNull("and never again", again().page)
    }

    @Test fun goesOnAfterAKill() {
        val f = start(FirstPage.SETUP)
        f.go(FirstPage.SETUP)
        assertFalse("waits for its button", again().running)
        f.begin()
        val g = again()
        assertEquals(FirstPage.SETUP, g.page)
        assertTrue("goes on by itself", g.running)
        g.succeeded()
        assertEquals(FirstPage.ACCESS, again().page)
        assertFalse(again().running)
    }

    @Test fun failureAndTheNextTry() {
        val f = start(FirstPage.SETUP)
        f.begin()
        f.unpacked = 0.6f
        f.fail { "no" }
        assertFalse(f.running)
        assertFalse("the next start waits for the button", again().running)
        assertEquals(FirstPage.SETUP, again().page)
        assertEquals("no", f.failed!!())
        assertEquals("stays on its page", FirstPage.SETUP, f.page)
        assertTrue(f.canGoBack)
        f.begin(Fix.REPAIR, ours = true)
        assertNull(f.failed)
        assertEquals(0f, f.unpacked)
        assertEquals("the answer to the question", Fix.REPAIR to true, f.fix)
        f.fail { "no" }
        f.begin()
        assertEquals("only for one try", Fix.NONE to false, f.fix)
        val since = f.since
        f.begin()
        assertEquals("a second tap does nothing", since, f.since)
    }

    @Test fun shownAgain() {
        val f = FirstStart.showAgain()
        assertEquals(FirstPage.LANGUAGE, f.page)
        for (p in FirstPage.entries) { f.go(p); f.begin(Fix.RENEW); assertFalse("never a set-up", f.running) }
        while (f.page != FirstPage.LANGUAGE) { assertTrue(f.canGoBack); f.back() }
        assertTrue(f.canGoBack)
        f.back()
        assertNull("back on the first page leaves", f.page)
    }

    @Test fun androidThatNoLongerAsks() {
        val no = mapOf("read" to false, "write" to false)
        assertTrue(StorageAccess.refusedForGood(before = false, after = false, no))
        assertFalse("the first no", StorageAccess.refusedForGood(before = false, after = true, no))
        assertFalse("the no that is for good: Android has just asked", StorageAccess.refusedForGood(before = true, after = false, no))
        assertFalse("allowed", StorageAccess.refusedForGood(before = false, after = false, mapOf("read" to true)))
        assertFalse("closed without an answer", StorageAccess.refusedForGood(before = false, after = false, emptyMap()))
    }

    @Test fun space() {
        assertTrue(Space(3_000_000_001, 3_000_000_000).short)
        assertFalse(Space(3_000_000_000, 3_000_000_000).short)
        val close = Space(3_010_000_000, 3_009_000_000)
        assertEquals("never the same number for too little", "3.1 GB 3.0 GB", "${close.needText} ${close.freeText}")
    }

    @Test fun oneUnpackingAtATime() = runBlocking {
        FirstStart.unpacking.lock()
        val next = async(start = CoroutineStart.UNDISPATCHED) { FirstStart.unpacking.withLock { "in" } }
        assertFalse("waits for the activity before", next.isCompleted)
        FirstStart.unpacking.unlock()
        assertEquals("in", next.await())
    }

    /** The number in the catalog is what the archive in the APK takes on the storage. */
    @Test fun sizesOfTheArchives() {
        val folder = File("build/generated/componentAssets")
        assumeTrue("needs the archives, xz and zstd", folder.isDirectory && listOf("xz", "zstd").all { File("/usr/bin/$it").canExecute() })
        for (e in ContentManager.CATALOG) {
            val f = File(folder, e.asset!!)
            val p = ProcessBuilder(if (f.extension == "txz") "xz" else "zstd", "-dcq", f.path).start()
            var bytes = 0L
            TarArchiveInputStream(p.inputStream.buffered(1 shl 20)).use { tar ->
                while (true) { val entry = tar.nextTarEntry ?: break; bytes += if (entry.isDirectory) 4096 else (entry.size + 4095) / 4096 * 4096 }
            }
            assertEquals(e.asset, bytes, e.unpacked)
        }
        assertTrue("about 1.8 GB", ContentManager.CATALOG.sumOf { it.unpacked } in 1_700_000_000..1_900_000_000)
    }
}
