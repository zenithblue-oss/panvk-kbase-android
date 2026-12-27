// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.NetworkCapabilities.TRANSPORT_BLUETOOTH
import android.net.NetworkCapabilities.TRANSPORT_CELLULAR
import android.net.NetworkCapabilities.TRANSPORT_ETHERNET
import android.net.NetworkCapabilities.TRANSPORT_VPN
import android.net.NetworkCapabilities.TRANSPORT_WIFI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.zip.DeflaterOutputStream
import kotlin.concurrent.thread

/** Whole downloads with a made-up store, whose parts come from a small HTTP server. It does not know Range requests: a part is one file. */
class DownloadQueueTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()
    private val ctx: Context by lazy { object : ContextWrapper(null) { override fun getFilesDir() = tmp.root } }

    // ---- the server --------------------------------------------------------------------------------------------

    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val served = Collections.synchronizedMap(HashMap<String, ByteArray>())
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** What to do before the answer; false: cut it in the middle. */
    @Volatile private var before: (id: String) -> Boolean = { true }

    init {
        thread(isDaemon = true) {
            try {
                while (true) server.accept().let { s ->
                    thread(isDaemon = true) {
                        try {
                            s.use {
                                val lines = it.getInputStream().bufferedReader()
                                val id = lines.readLine().split(' ')[1].removePrefix("/")
                                while (lines.readLine().isNotEmpty()) { /* the headers */ }
                                asked += id
                                val whole = before(id)
                                val d = served.getValue(id)
                                it.getOutputStream().run {
                                    write("HTTP/1.1 200 OK\r\nContent-Length: ${d.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                    write(d, 0, if (whole) d.size else d.size / 2); flush()
                                }
                            }
                        } catch (_: IOException) {} // the client went away
                    }
                }
            } catch (_: IOException) {} // closed
        }
    }

    // ---- the store ---------------------------------------------------------------------------------------------

    private class Version(val build: String, val files: StoreFiles)
    private val versions = HashMap<String, MutableList<Version>>() // by game, the last one is the newest

    @Volatile private var signedOut = false
    private val store = object : StoreApi {
        override val id = "gog"
        override val label = "GOG"
        override val signInPage get() = Activity::class.java
        override suspend fun games(ctx: Context) = emptyList<StoreTitle>()
        override suspend fun signOut(ctx: Context) {}
        override suspend fun newest(ctx: Context, game: StoreTitle, language: String) =
            if (signedOut) throw SignInAgain(this) else StoreGame(id, game.id, game.title, versions.getValue(game.id).last().build, versions.getValue(game.id).last().build, "", language, false, emptyList())
        override suspend fun content(ctx: Context, game: StoreGame) = StoreContent(versions.getValue(game.id).first { it.build == game.buildId }.files, emptyList())
        override fun parts(ctx: Context, game: StoreGame): suspend (StoreChunk) -> ByteArray = { c ->
            if (signedOut) throw SignInAgain(this)
            coroutineScope {
                val http = URL("http://127.0.0.1:${server.localPort}/${c.id}").openConnection() as HttpURLConnection
                // Like the real stores: a pause ends a blocked read.
                val closer = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { http.disconnect() } }
                try { withContext(Dispatchers.IO) { http.inputStream.use { it.readBytes() } } } finally { closer.cancel() }
            }
        }
        override fun playTask(dir: File, id: String): PlayTask? = null
    }

    private fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
    private fun data(seed: Int, size: Int = 20_000) = ByteArray(size) { ((it * 31 + seed * 977) / 7).toByte() }
    private fun chunk(plain: ByteArray): StoreChunk {
        val packed = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(plain) } }.toByteArray()
        return StoreChunk(md5(packed), packed.size.toLong(), md5(plain), plain.size.toLong()).also { served[it.id] = packed }
    }
    private fun file(path: String, vararg seeds: Int) = StoreFile(path, seeds.map { chunk(data(it)) })
    private fun game(id: String, vararg f: StoreFile, build: String = "1") = StoreTitle(id, "Game $id").also { versions.getOrPut(id) { ArrayList() } += Version(build, StoreFiles(f.toList(), emptyList())) }
    private fun ids(f: StoreFile, vararg n: Int) = n.map { f.chunks[it].id }.toSet()

    // ---- the queue ---------------------------------------------------------------------------------------------

    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scopes = ArrayList<CoroutineScope>()
    @Volatile private var network: LoadPaused? = null
    @Volatile private var free = 1L shl 40
    private val saved get() = File(tmp.root, "queue.json")

    /** Like a start of the app. */
    private fun queue(boot: Int = 1): DownloadQueue {
        val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        val q = DownloadQueue(saved, scope, boot, delete = { StoreInstall.discard(ctx, it) }) { d, q ->
            try { StoreInstall.load(ctx, store, d, q, { network?.let { throw it } }) { free } } catch (e: IOException) { throw StoreInstall.ended(e, store) }
        }
        on { q.restore() }
        return q
    }
    /** Like a kill: nothing is told to the queue. */
    private fun kill() { scopes.last().cancel(); Thread.sleep(100) }

    @After fun end() { scopes.forEach { it.cancel() }; server.close(); main.close() }

    private fun <T> on(block: () -> T): T = runBlocking(main) { block() }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) { assertTrue("too long: $what", System.currentTimeMillis() < end); Thread.sleep(5) }
    }
    private fun stopped(stop: () -> Job) = runBlocking { withTimeout(10_000) { on(stop).join() } }
    private fun DownloadQueue.state(id: String) = on { find("gog/$id")?.state }
    private fun DownloadQueue.wait(id: String, s: LoadState) = until("$id $s, is ${find("gog/$id")}") { state(id) == s }
    private fun DownloadQueue.load(g: StoreTitle, check: Boolean = false) = on { add(Download("gog", g, check = check)) }
    private fun dir(id: String) = File(tmp.root, "games/gog/$id")
    private fun have(id: String, f: StoreFile, vararg seeds: Int) = assertArrayEquals(seeds.map { data(it) }.fold(ByteArray(0)) { a, b -> a + b }, File(dir(id), f.path).readBytes())

    /** Loads until the server is asked for [part], which then does not answer, and [count] parts are on the device. */
    private fun DownloadQueue.loadUntil(g: StoreTitle, f: StoreFile, part: Int, count: Int) {
        val never = CountDownLatch(1)
        before = { if (it == f.chunks[part].id) never.await(); true }
        load(g)
        until("$count parts") { File(dir(g.id), f.path + ".panplay-part").length() >= count * 20_000L }
    }
    private fun freely() { before = { true }; asked.clear() }

    // ---- pause, kill, restart ----------------------------------------------------------------------------------

    @Test fun pauseAndContinueInTheMiddleOfAFile() {
        val f = file("big.bin", 1, 2, 3, 4, 5, 6, 7, 8)
        val q = queue()
        q.loadUntil(game("10", f), f, part = 5, count = 5)
        on { q.pause("gog/10") }
        assertEquals(LoadState.PAUSED, q.state("10"))
        assertTrue("the loaded part stays", File(dir("10"), "big.bin.panplay-part").length() >= 100_000)
        assertFalse(File(dir("10"), "big.bin").exists())
        freely()
        on { q.resume("gog/10") }
        q.wait("10", LoadState.DONE)
        have("10", f, 1, 2, 3, 4, 5, 6, 7, 8)
        assertEquals("only what was missing", ids(f, 5, 6, 7), asked.toSet())
        assertTrue(StoreInstall.read(dir("10"))!!.installed)
        on { q.find("gog/10")!! }.let { assertEquals(160_000L to 160_000L, it.done to it.total) }
    }

    @Test fun killedBetweenTwoParts() {
        val f = file("big.bin", 1, 2, 3, 4, 5, 6)
        val q = queue()
        q.loadUntil(game("10", f), f, part = 3, count = 3)
        until("saved") { "RUNNING" in saved.readText() }
        kill()
        freely()
        val q2 = queue()
        q2.wait("10", LoadState.DONE)
        have("10", f, 1, 2, 3, 4, 5, 6)
        assertEquals(ids(f, 3, 4, 5), asked.toSet())
    }

    @Test fun onlyDamagedAndCutPartsLoadAgain() {
        val f = file("big.bin", 1, 2, 3, 4, 5, 6)
        val q = queue()
        q.loadUntil(game("10", f), f, part = 5, count = 5)
        on { q.pause("gog/10") }
        Thread.sleep(100)
        val part = File(dir("10"), "big.bin.panplay-part")
        part.writeBytes(part.readBytes().copyOf(90_000).also { it[20_000 + 7]++ }) // the second is damaged, the fifth is cut
        freely()
        on { q.resume("gog/10") }
        q.wait("10", LoadState.DONE)
        have("10", f, 1, 2, 3, 4, 5, 6)
        assertEquals(ids(f, 1, 4, 5), asked.toSet())
        assertEquals("not more than the whole", 120_000L, on { q.find("gog/10")!!.done })
    }

    @Test fun cutAnswerIsAskedAgain() {
        val f = file("a", 1, 2, 3)
        var first = true
        before = { if (it == f.chunks[1].id && first) { first = false; false } else true }
        val q = queue()
        q.load(game("10", f))
        q.wait("10", LoadState.DONE)
        have("10", f, 1, 2, 3)
        assertEquals("one part twice", listOf(1, 2, 1), f.chunks.map { c -> asked.count { it == c.id } })
    }

    /** The phone went off: a finished file has the right size, but its content was never stored. */
    @Test fun restartOfThePhoneComparesFinishedFiles() {
        val a = file("a", 1, 2, 3); val b = file("b", 4, 5, 6)
        val q = queue()
        q.loadUntil(game("10", a, b), b, part = 2, count = 2)
        until("saved") { "RUNNING" in saved.readText() }
        kill()
        File(dir("10"), "a").run { writeBytes(readBytes().also { it.fill(0, 40_000, 60_000) }) }
        freely()
        val q2 = queue(boot = 2)
        q2.wait("10", LoadState.DONE)
        have("10", a, 1, 2, 3); have("10", b, 4, 5, 6)
        assertEquals(ids(a, 2) + ids(b, 2), asked.toSet())
    }

    @Test fun newVersionInBetween() {
        val same = file("same", 1, 2); val old = file("Data/changed", 3, 4, 5, 6); val gone = file("Old/gone", 7)
        val last = file("z", 20, 21)
        val q = queue()
        q.loadUntil(game("10", same, old, gone, last), last, part = 1, count = 1)
        on { q.pause("gog/10") }
        File(dir("10"), "mine.txt").writeText("of the user")
        val new = file("Data/changed", 3, 9, 5, 6) // of the same size
        game("10", same, new, last, build = "2")
        freely()
        on { q.resume("gog/10") }
        q.wait("10", LoadState.DONE)
        have("10", same, 1, 2); have("10", new, 3, 9, 5, 6); have("10", last, 20, 21)
        assertEquals("only what the new version changed or what was missing", ids(new, 1) + ids(last, 1), asked.toSet())
        assertFalse("not in the new version", File(dir("10"), "Old").exists())
        assertTrue(File(dir("10"), "mine.txt").exists())
        assertEquals("2", StoreInstall.read(dir("10"))!!.buildId)
    }

    @Test fun newVersionIsSaidAndSurvivesAKill() {
        val old = file("a", 1, 2, 3); val end = file("z", 7, 8)
        val q = queue()
        q.loadUntil(game("10", old, end), end, part = 1, count = 1)
        on { q.pause("gog/10") }
        val new = file("a", 1, 4, 3)
        game("10", new, end, build = "2")
        freely()
        val never = CountDownLatch(1)
        before = { if (it == new.chunks[1].id) never.await(); true }
        on { q.resume("gog/10") }
        until("asked") { new.chunks[1].id in asked }
        assertTrue(on { q.find("gog/10")!!.info }, on { q.find("gog/10")!!.info }.startsWith("GOG has a newer version of this game (2)."))
        kill()
        freely()
        val q2 = queue()
        q2.wait("10", LoadState.DONE)
        have("10", new, 1, 4, 3)
    }

    // ---- stop --------------------------------------------------------------------------------------------------

    @Test fun stopDeletesOnlyThisGame() {
        val f = file("big.bin", 1, 2, 3, 4); val g = file("g", 5)
        val q = queue()
        q.load(game("11", g))
        q.wait("11", LoadState.DONE)
        q.loadUntil(game("10", f), f, part = 2, count = 2)
        q.load(game("12", file("h", 6)))
        assertTrue(StoreInstall.partial(ctx, on { q.find("gog/10")!! }) >= 40_000)
        stopped { q.stop("gog/10") }
        assertFalse(dir("10").exists())
        assertEquals(null, q.state("10"))
        have("11", g, 5)
        q.wait("12", LoadState.DONE) // the next one starts
        assertEquals("nothing of the stopped one stays in the file", false, on { q.save() }.let { "Game 10" in saved.readText() })
    }

    @Test fun stoppedCheckKeepsTheGameAndItsSaves() {
        val f = file("game.dat", 1, 2, 3)
        val q = queue()
        q.load(game("10", f))
        q.wait("10", LoadState.DONE)
        File(dir("10"), "save.dat").writeText("hours of play")
        File(dir("10"), "game.dat").run { writeBytes(readBytes().also { it[20_005]++ }) }
        val never = CountDownLatch(1)
        before = { never.await(); true }
        asked.clear()
        q.load(versions.getValue("10").let { StoreTitle("10", "Game 10") }, check = true)
        until("asked") { asked.isNotEmpty() }
        assertTrue("still installed", StoreInstall.read(dir("10"))!!.installed)
        stopped { q.stop("gog/10") }
        assertEquals(setOf("game.dat", "save.dat", StoreInstall.STATE), dir("10").list()!!.toSet())
        assertTrue(StoreInstall.read(dir("10"))!!.installed)
        // And a check that may go on repairs the one part.
        freely()
        q.load(StoreTitle("10", "Game 10"), check = true)
        q.wait("10", LoadState.DONE)
        have("10", f, 1, 2, 3)
        assertEquals(ids(f, 1), asked.toSet())
        assertEquals("hours of play", File(dir("10"), "save.dat").readText())
    }

    // ---- order, storage, network -------------------------------------------------------------------------------

    @Test fun orderStaysAfterARestart() {
        val f = file("big.bin", 1, 2, 3)
        val q = queue()
        q.loadUntil(game("10", f), f, part = 1, count = 1)
        for (i in 11..14) q.load(game("$i", file("x", i)))
        on { q.first("gog/13"); q.pause("gog/12") }
        fun order(q: DownloadQueue) = on { q.all.map { it.game.id to it.state } }
        assertEquals(1, on { q.all.count { it.state == LoadState.RUNNING } })
        on { q.save() }
        kill()
        val never = CountDownLatch(1)
        before = { never.await(); true }
        val q2 = queue()
        assertEquals(listOf("13" to LoadState.RUNNING, "10" to LoadState.WAITING, "11" to LoadState.WAITING, "12" to LoadState.PAUSED, "14" to LoadState.WAITING), order(q2))
        on { q2.pauseAll() }
        assertTrue(order(q2).all { it.second == LoadState.PAUSED })
        freely()
        on { q2.resumeAll() }
        listOf("10", "11", "12", "13", "14").forEach { q2.wait(it, LoadState.DONE) }
        assertEquals("one after the other", listOf("13", "10", "11", "12", "14").map { versions.getValue(it)[0].files.files[0].chunks.last().id }, asked.distinct().filter { it !in ids(f, 0, 1) })
        on { q2.forgetDone() }
        assertTrue(order(q2).isEmpty())
        assertTrue("clearing the list deletes no game", File(dir("13"), "x").isFile)
    }

    @Test fun fullStorage() {
        val f = file("big.bin", 1, 2, 3, 4, 5, 6, 7, 8)
        free = 100L shl 20
        val q = queue()
        q.load(game("10", f))
        q.wait("10", LoadState.PAUSED)
        assertTrue(on { q.find("gog/10")!!.reason }.startsWith("Not enough free space: "))
        assertTrue("nothing was loaded", asked.isEmpty() && !dir("10").exists())
        free = 1L shl 40
        before = { if (it == f.chunks[2].id) free = 100L shl 20; true } // full while it loads
        on { q.resume("gog/10") }
        until("paused again") { on { q.find("gog/10")!! }.let { it.state == LoadState.PAUSED && it.reason.startsWith("The device is almost full") } }
        free = 1L shl 40
        freely()
        on { q.resume("gog/10") }
        q.wait("10", LoadState.DONE)
        have("10", f, 1, 2, 3, 4, 5, 6, 7, 8)
        assertFalse("the first part was there", f.chunks[0].id in asked)
    }

    @Test fun withoutWifiItWaitsAndGoesOnByItself() {
        val f = file("big.bin", 1, 2, 3, 4, 5, 6, 7, 8)
        val off = LoadPaused(UserMessage("No Wi-Fi."), auto = true)
        before = { if (it == f.chunks[1].id) network = off; true }
        val q = queue()
        q.load(game("10", f)); q.load(game("11", file("x", 11)))
        q.wait("10", LoadState.PAUSED); q.wait("11", LoadState.PAUSED)
        assertEquals("No Wi-Fi.", on { q.find("gog/10")!!.reason })
        assertFalse("no part after that", f.chunks[7].id in asked)
        on { q.pause("gog/11") } // the user does not want it any more
        on { q.save() }
        kill()
        network = null
        freely()
        val q2 = queue() // also after a restart of the app
        q2.wait("10", LoadState.DONE)
        have("10", f, 1, 2, 3, 4, 5, 6, 7, 8)
        assertEquals(LoadState.PAUSED, q2.state("11"))
        on { q2.resumeAuto() }
        assertEquals("only what the network had stopped", LoadState.PAUSED, q2.state("11"))
    }

    /** A metered Wi-Fi has the same transports as any other: the decision does not know the word. */
    @Test fun onlyOnWifi() {
        fun why(vararg t: Int) = StoreInstall.blocked(t.toList(), wifiOnly = true)?.text
        assertEquals("Wi-Fi", null, why(TRANSPORT_WIFI))
        assertEquals("Ethernet", null, why(TRANSPORT_ETHERNET))
        assertEquals("VPN over Wi-Fi", null, why(TRANSPORT_VPN, TRANSPORT_WIFI))
        for (t in listOf(intArrayOf(TRANSPORT_CELLULAR), intArrayOf(TRANSPORT_VPN, TRANSPORT_CELLULAR), intArrayOf(TRANSPORT_VPN, TRANSPORT_WIFI, TRANSPORT_CELLULAR)))
            assertTrue(why(*t)!!.startsWith("This connection uses mobile data."))
        assertTrue(why(TRANSPORT_VPN)!!.startsWith("The VPN does not say"))
        assertTrue(why(TRANSPORT_BLUETOOTH)!!.startsWith("This connection is not Wi-Fi."))
        assertEquals("the switch is off", null, StoreInstall.blocked(listOf(TRANSPORT_CELLULAR), wifiOnly = false))
        for (on in listOf(true, false)) assertTrue(StoreInstall.blocked(null, on)!!.text.startsWith("No internet connection"))
        // Wi-Fi without internet: tried, and only then a pause. An answer of the store is no fault of the network.
        val lost = PartFailed(java.net.SocketTimeoutException())
        assertEquals(StoreInstall.NO_INTERNET.text, (StoreInstall.ended(lost, store, internet = false) as LoadPaused).also { assertTrue(it.auto); assertEquals("nointernet", it.why) }.text)
        assertFalse(StoreInstall.ended(lost, store, internet = true) is LoadPaused)
        assertFalse(StoreInstall.ended(PartFailed(HttpFail(404, "part")), store, internet = false) is LoadPaused)
    }

    @Test fun goesOnByItselfWhenTheNetworkIsRight() {
        val q = queue()
        fun back(internet: Boolean) = on { q.resumeAuto { StoreInstall.goesOn(it.why, internet) } }
        network = LoadPaused(StoreInstall.blocked(listOf(TRANSPORT_CELLULAR), wifiOnly = true)!!, auto = true)
        q.load(game("10", file("x", 1)))
        q.wait("10", LoadState.PAUSED)
        on { q.resume("gog/10") } // still over mobile data: the reason is there again
        until("the reason") { on { q.find("gog/10")!! }.let { it.state == LoadState.PAUSED && it.reason.startsWith("This connection uses mobile data.") } }
        network = null
        back(internet = false) // a new Wi-Fi, before Android has checked it
        q.wait("10", LoadState.DONE)
        network = LoadPaused(StoreInstall.NO_INTERNET, auto = true, LoadPaused.NO_INTERNET)
        q.load(game("11", file("y", 2)))
        q.wait("11", LoadState.PAUSED)
        network = null
        back(internet = false)
        assertEquals("not again and again", LoadState.PAUSED, q.state("11"))
        back(internet = true)
        q.wait("11", LoadState.DONE)
    }

    /** Parts as Steam and Epic have them: already unpacked, with a SHA-1 of their own or only one for the whole file. */
    @Test fun partsOfTheOtherStores() {
        val sha = { b: ByteArray -> MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) } }
        for ((id, own) in listOf("20" to true, "21" to false)) {
            val f = StoreFile("big", (1..5).map { n -> data(n).let { d -> StoreChunk("$id-$n", 1, null, d.size.toLong(), if (own) sha(d) else null).also { served[it.id] = d } } },
                sha((1..5).map { data(it) }.reduce { a, b -> a + b }))
            val q = queue()
            q.loadUntil(game(id, f), f, part = 4, count = 4)
            on { q.pause("gog/$id") }
            Thread.sleep(100)
            File(dir(id), "big.panplay-part").run { writeBytes(readBytes().also { it[25_000]++ }) }
            freely()
            on { q.resume("gog/$id") }
            q.wait(id, LoadState.DONE)
            have(id, f, 1, 2, 3, 4, 5)
            if (own) assertEquals("only the damaged part and the missing one", ids(f, 1, 4), asked.toSet())
        }
    }

    @Test fun expiredSignInPauses() {
        val f = file("big.bin", 1, 2, 3, 4, 5, 6, 7, 8)
        before = { if (it == f.chunks[2].id) signedOut = true; true }
        val q = queue()
        q.load(game("10", f))
        q.wait("10", LoadState.PAUSED)
        assertEquals("Sign in to GOG again. The loaded files are kept.", on { q.find("gog/10")!!.reason })
        assertEquals("for the button", "signin", on { q.find("gog/10")!!.why })
        until("saved") { "signin" in saved.readText() }
        signedOut = false
        freely()
        on { q.resume("gog/10") }
        q.wait("10", LoadState.DONE)
        have("10", f, 1, 2, 3, 4, 5, 6, 7, 8)
        assertFalse("the first part was there", f.chunks[0].id in asked)
    }

    @Test fun failureLetsTheNextOneStart() {
        val f = file("a", 1)
        val packed = served.remove(f.chunks[0].id)!!
        val q = queue()
        versions["10"] = mutableListOf() // the store does not know it
        q.load(StoreTitle("10", "Game 10")); q.load(game("11", file("x", 2)))
        q.wait("10", LoadState.FAILED); q.wait("11", LoadState.DONE)
        assertTrue(on { q.find("gog/10")!!.reason }.isNotEmpty())
        served[f.chunks[0].id] = packed
        versions.clear(); game("10", f)
        on { q.resume("gog/10") }
        q.wait("10", LoadState.DONE)
    }

    // ---- file and texts ----------------------------------------------------------------------------------------

    @Test fun brokenFile() {
        for (text in listOf("", "{", "[]", """{"all":7}""", """{"all":[null,{"store":"gog"},{"store":"gog","id":"1","title":"x","state":"NEW"}]}""")) {
            saved.writeText(text)
            assertTrue(text, queue().all.isEmpty())
        }
    }

    @Test fun entryKeepsEverything() {
        val d = Download("epic", StoreTitle("a", "A \"b\"", "s/c", "note", offline = false, ownership = true, image = "https://x"), LoadState.PAUSED, "why", true, true, "info", 5, 9, "signin")
        assertEquals(d.toJson().toString(), Download.fromJson(d.toJson())!!.toJson().toString())
    }

    /** As PanPlay 1.4.0 wrote it, without "why". */
    @Test fun fileOfTheReleasedVersion() {
        fun entry(id: String, reason: String, auto: Boolean) = """{"store":"gog","id":"$id","title":"Game $id","item":"","note":"","offline":true,"ownership":false,"image":"",
            "state":"PAUSED","reason":"$reason","auto":$auto,"check":false,"info":"","done":5,"total":9}"""
        game("3", file("x", 1))
        saved.writeText("""{"boot":1,"all":[
            ${entry("1", "Sign in to GOG again. The loaded files are kept.", false)},
            ${entry("2", "The device ran out of free space. The loaded files are kept. Free some space, then tap Continue.", false)},
            ${entry("3", "This network has no internet access. The download goes on when it has, or tap Continue to try again.", true)}]}""")
        val q = queue()
        q.wait("3", LoadState.DONE) // by itself
        val all = on { q.all }
        assertEquals(listOf("signin", "", ""), all.map { it.why })
        assertEquals(listOf(LoadState.PAUSED, LoadState.PAUSED), all.take(2).map { it.state })
        assertEquals("shown as it is", "Sign in to GOG again. The loaded files are kept.", all[0].reason)
        on { q.resume("gog/2") }
        until("read again") { "\"why\"" in saved.readText() }
    }

    /** A sentence in another language still has its button after the next start. */
    @Test fun whyIsKeptWithoutTheEnglishSentence() {
        val d = Download("gog", StoreTitle("1", "X"), LoadState.PAUSED, "Снова войдите в GOG.", why = LoadPaused.SIGN_IN)
        assertEquals("signin", Download.fromJson(JSONObject(d.toJson().toString()))!!.why)
        assertEquals("the new field counts", "", Download.fromJson(d.copy(reason = "Sign in to GOG again.", why = "").toJson())!!.why)
    }

    @Test fun demoStoresNothing() {
        val scope = CoroutineScope(SupervisorJob() + main).also { scopes += it }
        val q = on { StoreDemo.queue(scope) {} }
        assertEquals("every state", LoadState.entries.toSet(), on { q.all.map { it.state }.toSet() })
        on { q.save() }
        stopped { q.stop(q.all.last().key) }
        assertTrue(tmp.root.list()!!.isEmpty())
    }

    @Test fun texts() {
        val d = Download("gog", StoreTitle("1", "X"), LoadState.PAUSED, done = 38, total = 100)
        assertEquals("Paused, 38 %", loadText(d, null))
        assertEquals("Waiting", loadText(d.copy(state = LoadState.WAITING, total = 0), null))
        val run = d.copy(state = LoadState.RUNNING)
        val p = LoadProgress("gog/1", LoadStage.LOADING, 1L shl 30, 4L shl 30, speed = 10L shl 20)
        assertEquals("Downloading, 25 %", loadText(run, p))
        assertEquals("${sizeText(1L shl 30)} of ${sizeText(4L shl 30)}, 10 MiB/s, 5 min left", loadFacts(run, p))
        assertEquals("Checking files…", loadText(run, p.copy(step = LoadStage.CHECKING)))
        assertEquals("of another game", "Preparing…", loadText(run, p.copy(key = "gog/2")))
        assertEquals(listOf(loadText(run, p), loadFacts(run, p), "2 more games wait"), loadLines(run, p, 2))
        assertEquals(listOf("Checking files…", "0 MiB of ${sizeText(4L shl 30)}", "1 more game waits"), loadLines(run, p.copy(step = LoadStage.CHECKING, done = 0), 1))
        assertEquals("nothing known yet", listOf("Preparing…"), loadLines(run.copy(total = 0), null, 0))
        assertEquals(listOf("less than a minute", "59 min", "2 h 5 min"), listOf(59L, 3599L, 7520L).map(::timeText))
        val s = Speed()
        assertEquals(0L, s.add(0, 0))
        assertEquals(1000L, s.add(2000, 2000))
        for (i in 3..20) s.add(i * 1000L, 2000)
        assertEquals("a dead connection", 0L, s.add(21_000, 2000))
    }
}
