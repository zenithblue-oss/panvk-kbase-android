// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import java.util.Collections
import kotlin.concurrent.thread

class HttpLoadTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()

    private val data = ByteArray(300_000) { (it * 31 / 7).toByte() }
    private val half = data.size / 2
    private val part get() = File(tmp.root, "dl")
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    /** The headers of each request, names in lower case. */
    private val requests = Collections.synchronizedList(ArrayList<Map<String, String>>())

    @After fun stop() = server.close()

    /** [answer] gets the number of the request, from 0, and the first byte that the client asks for. */
    private fun serve(answer: (n: Int, from: Int, out: OutputStream) -> Unit) = thread(isDaemon = true) {
        try {
            while (true) {
                val s = server.accept()
                thread(isDaemon = true) {
                    try {
                        s.use {
                            val lines = it.getInputStream().bufferedReader()
                            val h = generateSequence { lines.readLine() }.takeWhile { l -> l.isNotEmpty() }.drop(1)
                                .associate { l -> l.substringBefore(':').lowercase() to l.substringAfter(':').trim() }
                            val n = synchronized(requests) { requests.add(h); requests.size - 1 }
                            answer(n, h["range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0, it.getOutputStream())
                        }
                    } catch (_: IOException) {} // the client went away
                }
            }
        } catch (_: IOException) {} // closed
    }

    private fun OutputStream.full(d: ByteArray, tag: String = "a", upTo: Int = d.size) {
        write("HTTP/1.1 200 OK\r\nETag: \"$tag\"\r\nContent-Length: ${d.size}\r\nConnection: close\r\n\r\n".toByteArray())
        write(d, 0, upTo); flush()
    }

    private fun OutputStream.rest(d: ByteArray, from: Int, tag: String = "a", upTo: Int = d.size) {
        write(("HTTP/1.1 206 Partial Content\r\nETag: \"$tag\"\r\nContent-Range: bytes $from-${d.size - 1}/${d.size}\r\n" +
            "Content-Length: ${d.size - from}\r\nConnection: close\r\n\r\n").toByteArray())
        write(d, from, upTo - from); flush()
    }

    private fun sha(d: ByteArray) = MessageDigest.getInstance("SHA-256").digest(d).joinToString("") { "%02x".format(it) }

    private fun load(sha256: String? = sha(data), onProgress: (Long) -> Unit = {}) = runBlocking {
        HttpLoad.load(URL("http://127.0.0.1:${server.localPort}/f"), part, sha256, onlyHttps = false, readTimeoutMs = 400, waitMs = 1, onProgress = onProgress)
    }

    @Test fun interruptedDownloadContinues() {
        serve { n, from, out -> if (n == 0) out.full(data, upTo = half) else out.rest(data, from) }
        var last = 0L
        assertEquals(sha(data), load { last = it })
        assertArrayEquals(data, part.readBytes())
        assertEquals(data.size.toLong(), last)
        assertEquals(2, requests.size)
        assertNull(requests[0]["range"])
        assertTrue(requests[1].getValue("range") != "bytes=0-")
        assertEquals("\"a\"", requests[1]["if-range"])
        assertEquals(listOf("dl"), tmp.root.list()!!.toList()) // no .tag left
    }

    @Test fun serverWithoutRangeStartsFromZero() {
        serve { n, _, out -> out.full(data, upTo = if (n == 0) half else data.size) }
        load()
        assertArrayEquals(data, part.readBytes())
    }

    @Test fun changedFileStartsFromZero() {
        val new = data.reversedArray()
        // This server ignores If-Range. Same size, another tag.
        serve { n, from, out -> if (n == 0) out.full(data, upTo = half) else if (from > 0) out.rest(new, from, "b") else out.full(new, "b") }
        load(sha(new))
        assertArrayEquals(new, part.readBytes())
        assertEquals(3, requests.size)
    }

    @Test fun changedSizeStartsFromZero() {
        val new = data + 1
        serve { n, from, out -> if (n == 0) out.full(data, upTo = half) else if (from > 0) out.rest(new, from) else out.full(new) }
        load(sha(new))
        assertArrayEquals(new, part.readBytes())
    }

    @Test fun stalledServerIsLeftAndContinued() {
        serve { n, from, out -> if (n == 0) { out.full(data, upTo = half); Thread.sleep(5000) } else out.rest(data, from) }
        load()
        assertArrayEquals(data, part.readBytes())
        assertEquals(2, requests.size)
    }

    @Test fun loadedPartStaysForTheNextTry() {
        var broken = true
        serve { n, from, out -> if (n == 0) out.full(data, upTo = half) else if (!broken) out.rest(data, from) }
        assertThrows(IOException::class.java) { load() }
        assertTrue(part.length() > 0)
        broken = false
        load()
        assertArrayEquals(data, part.readBytes())
        assertTrue(requests.last().containsKey("range"))
    }

    private val step = 3 shl 19 // 1.5 MiB
    private val big = ByteArray(step * 8) { (it * 31 / 7).toByte() }

    @Test fun moreThanFiveDropsWithProgressEndWell() {
        serve { _, from, out -> if (from == 0) out.full(big, upTo = step) else out.rest(big, from, upTo = from + step) }
        assertEquals(sha(big), load(sha(big)))
        assertArrayEquals(big, part.readBytes())
        assertEquals(8, requests.size)
    }

    @Test fun fiveDropsWithAFewBytesEndTheLoad() {
        serve { n, from, out -> if (n == 0) out.full(big, upTo = 100) else out.rest(big, from, upTo = from + 100) }
        assertThrows(IOException::class.java) { load(sha(big)) }
        assertEquals(5, requests.size)
        assertEquals(500L, part.length())
    }

    @Test fun startingFromZeroEachTimeIsNoProgress() {
        serve { _, _, out -> out.full(big, upTo = step) } // no Range
        assertThrows(IOException::class.java) { load(sha(big)) }
        assertEquals(5, requests.size)
    }

    @Test fun wrongHashAfterContinuingDeletesEverything() {
        val other = data.reversedArray() // same tag and size, another content
        serve { n, from, out -> if (n == 0) out.full(data, upTo = half) else out.rest(other, from) }
        assertThrows(SecurityException::class.java) { load() }
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun cancelDeletesTheLoadedPart() {
        serve { _, _, out -> out.full(data) }
        assertThrows(CancellationException::class.java) { load { throw CancellationException("cancel") } }
        assertEquals(0, tmp.root.list()!!.size)
    }

    /** Starts a load that [cancelAt] cancels; returns how long the load went on after that, in ms. */
    private fun cancelled(readTimeoutMs: Int, waitMs: Long = 1, cancelAt: suspend (Job) -> Unit, onProgress: (Job, Long) -> Unit = { _, _ -> }): Long = runBlocking {
        lateinit var job: Job
        job = CoroutineScope(Dispatchers.IO).launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            HttpLoad.load(URL("http://127.0.0.1:${server.localPort}/f"), part, sha(data), onlyHttps = false, readTimeoutMs = readTimeoutMs, waitMs = waitMs) { onProgress(job, it) }
        }
        job.start()
        cancelAt(job)
        val t0 = System.nanoTime()
        job.cancelAndJoin()
        (System.nanoTime() - t0) / 1_000_000
    }

    @Test fun cancelEndsAWaitingConnectionAtOnce() {
        serve { _, _, _ -> Thread.sleep(8000) } // never answers
        val ms = cancelled(readTimeoutMs = 8000, cancelAt = { while (requests.isEmpty()) kotlinx.coroutines.delay(10); kotlinx.coroutines.delay(100) })
        assertTrue("$ms ms", ms < 3000)
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun cancelDuringTheWaitAfterADropEndsAtOnce() {
        serve { _, from, out -> if (from == 0) out.full(big, upTo = step) else out.rest(big, from, upTo = from + step) }
        val ms = cancelled(readTimeoutMs = 2000, waitMs = 60_000, cancelAt = { while (part.length() < step) kotlinx.coroutines.delay(10); kotlinx.coroutines.delay(200) })
        assertTrue("$ms ms", ms < 3000)
        assertEquals(1, requests.size)
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun cancelBeforeTheHashDeletesTheWholeFile() {
        serve { _, _, out -> out.full(data) }
        cancelled(readTimeoutMs = 2000, cancelAt = { it.join() }) { job, got -> if (got == data.size.toLong()) job.cancel() }
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun partDeletedDuringTheLoadStartsFreshTwiceAtMost() {
        serve { _, _, out -> out.full(data) }
        var deletions = 1
        load { if (it == data.size.toLong() && deletions-- > 0) part.delete() }
        assertArrayEquals(data, part.readBytes())
        assertEquals(2, requests.size)
        HttpLoad.forget(part)
        val e = assertThrows(UserMessage::class.java) { load { if (it == data.size.toLong()) part.delete() } }
        assertFalse("ENOENT" in e.text)
        assertEquals(2 + 3, requests.size)
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun unfinishedDownloadIsListedAndCleanedUpAfterAWeek() {
        serve { n, _, out -> if (n == 0) out.full(data, upTo = half) } // then nothing
        val url = "http://127.0.0.1:${server.localPort}/f"
        val file = HttpLoad.fileFor(tmp.root, url)
        assertThrows(IOException::class.java) { runBlocking { HttpLoad.load(URL(url), file, null, onlyHttps = false, readTimeoutMs = 400, waitMs = 1) } }
        val p = HttpLoad.parts(tmp.root).single()
        assertEquals(listOf(file, url, "f", data.size.toLong()), listOf(p.file, p.url, p.name, p.total))
        assertTrue(p.loaded in 1..half.toLong())
        HttpLoad.cleanUp(tmp.root)
        assertEquals(1, HttpLoad.parts(tmp.root).size)
        HttpLoad.cleanUp(tmp.root, System.currentTimeMillis() + 8L * 24 * 3600 * 1000)
        assertEquals(0, tmp.root.list()!!.size)
    }

    @Test fun fullStorageKeepsTheLoadedPartAndSaysSo() {
        serve { _, _, out -> out.full(data) }
        val url = "http://127.0.0.1:${server.localPort}/f"
        val file = HttpLoad.fileFor(tmp.root, url)
        val e = assertThrows(UserMessage::class.java) {
            runBlocking { HttpLoad.load(URL(url), file, null, onlyHttps = false, waitMs = 1) { throw IOException("write failed: ENOSPC (No space left on device)") } }
        }
        assertTrue("kept" in e.text)
        assertTrue(file.length() > 0)
        assertEquals(file.length(), HttpLoad.loaded(tmp.root, url)) // counts as free storage for the next try
        assertEquals(0L, HttpLoad.loaded(tmp.root, "$url/other"))
        assertEquals(1, requests.size)
    }

    @Test fun onlyGitHubHostsAreTrusted() {
        for (good in listOf("https://github.com/a", "https://release-assets.githubusercontent.com/a", "https://objects.githubusercontent.com/a"))
            assertTrue(good, HttpLoad.isGitHub(URL(good)))
        for (bad in listOf("http://github.com/a", "https://github.com.evil.org/a", "https://evilgithubusercontent.com/a", "https://example.org/github.com"))
            assertFalse(bad, HttpLoad.isGitHub(URL(bad)))
    }

    @Test fun missingFileIsNotTriedAgain() {
        serve { _, _, out -> out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()) }
        assertThrows(UserMessage::class.java) { load() }
        assertEquals(1, requests.size)
    }

    @Test fun onlyHttpsIsAllowed() {
        assertThrows(SecurityException::class.java) {
            runBlocking { HttpLoad.load(URL("http://127.0.0.1:${server.localPort}/f"), part, null) }
        }
        assertFalse(part.exists())
        assertEquals(0, requests.size)
    }
}
