// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.DeflaterOutputStream

/** The "store" is a map from the ID of a part to its packed bytes. No network. */
class StoreInstallTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()
    private val root get() = File(tmp.root, "game")

    private val store = HashMap<String, ByteArray>()
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val fetch: suspend (StoreChunk) -> ByteArray = { asked += it.id; store.getValue(it.id) }

    private fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }
    private fun data(size: Int, seed: Int) = ByteArray(size) { ((it * 31 + seed) / 7).toByte() }

    private fun chunk(plain: ByteArray, size: Long = plain.size.toLong(), md5: String = md5(plain)): StoreChunk {
        val packed = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(plain) } }.toByteArray()
        return StoreChunk(md5(packed), packed.size.toLong(), md5, size).also { store[it.id] = packed }
    }
    private fun file(path: String, vararg parts: ByteArray) = StoreFile(path, parts.map { chunk(it) })
    private fun list(vararg f: StoreFile, folders: List<String> = emptyList()) = StoreFiles(f.toList(), folders)
    private fun content(path: String) = File(root, path).readBytes()
    private fun names() = root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path }.toSet()

    private val a = data(200_000, 1); private val b = data(70_000, 2); private val c = data(5, 3)

    private fun write(files: StoreFiles, get: suspend (StoreChunk) -> ByteArray = fetch): Long {
        var n = 0L
        runBlocking(Dispatchers.IO) { StoreInstall.write(root, files, get, { n += it }, pause = 1) }
        return n
    }

    // ---- install, pause, continue ----

    @Test fun wholeGame() {
        val files = list(file("bin/game.exe", a, b, c), file("empty.txt"), file("data/one.pak", c), folders = listOf("save/slot"))
        assertEquals(files.files.sumOf { it.size }, StoreInstall.missing(root, files))
        assertEquals(files.files.sumOf { it.size }, write(files))
        assertArrayEquals(a + b + c, content("bin/game.exe"))
        assertArrayEquals(c, content("data/one.pak"))
        assertEquals(setOf("bin/game.exe", "empty.txt", "data/one.pak"), names())
        assertTrue(File(root, "save/slot").isDirectory)
        assertEquals(0L, StoreInstall.missing(root, files))
        assertTrue(runBlocking { StoreInstall.verify(root, files) }.isEmpty())
        asked.clear()
        assertEquals("a second run has nothing to do", 0L, write(files))
        assertTrue(asked.isEmpty())
    }

    @Test fun pauseAndContinue() {
        val parts = List(8) { data(30_000 + it, 10 + it) }
        val files = list(file("first.bin", c), file("big.bin", *parts.toTypedArray()))
        val third = files.files[1].chunks[3].id
        runBlocking(Dispatchers.IO) {
            val reached = CompletableDeferred<Unit>()
            val job = launch {
                StoreInstall.write(root, files, { if (it.id == third) awaitCancellation() else fetch(it) }, { if (File(root, "big.bin.panplay-part").length() >= 90_000) reached.complete(Unit) })
            }
            reached.await()
            job.cancelAndJoin()
        }
        assertEquals("not finished, so no file with the real name", setOf("first.bin", "big.bin.panplay-part"), names())
        assertEquals(parts.drop(3).sumOf { it.size }.toLong(), StoreInstall.missing(root, files))
        asked.clear()
        write(files)
        assertArrayEquals(parts.reduce { x, y -> x + y }, content("big.bin"))
        assertEquals("the finished parts are not loaded again", files.files[1].chunks.drop(3).map { it.id }.toSet(), asked.toSet())
        assertEquals(setOf("first.bin", "big.bin"), names())
    }

    @Test fun partFileThatEndsInsideAPart() {
        val files = list(file("x", a, b, c))
        root.mkdirs()
        File(root, "x.panplay-part").writeBytes(a + b.copyOf(100))
        assertEquals((b.size + c.size).toLong(), StoreInstall.missing(root, files))
        write(files)
        assertArrayEquals(a + b + c, content("x"))
        assertEquals(files.files[0].chunks.drop(1).map { it.id }.toSet(), asked.toSet())
    }

    @Test fun partFileWithLostBytes() {
        val files = list(file("x", a, b, c))
        root.mkdirs()
        File(root, "x.panplay-part").writeBytes(a + ByteArray(b.size) + c) // the right length, but the middle was never stored
        write(files)
        assertArrayEquals(a + b + c, content("x"))
        assertEquals("only the bad part", listOf(files.files[0].chunks[1].id), asked)
    }

    @Test fun completePartFileOnlyGetsItsName() {
        val files = list(file("x", a, c), file("y"))
        root.mkdirs()
        File(root, "x.panplay-part").writeBytes(a + c)
        write(files)
        assertTrue(asked.isEmpty())
        assertEquals(setOf("x", "y"), names())
    }

    @Test fun atMostFourPartsAtOnce() {
        val files = list(*Array(30) { file("f$it", data(1000, it)) })
        val now = AtomicInteger(); val most = AtomicInteger()
        write(files) { p ->
            most.accumulateAndGet(now.incrementAndGet(), ::maxOf)
            kotlinx.coroutines.delay(3)
            fetch(p).also { now.decrementAndGet() }
        }
        assertTrue("${most.get()}", most.get() in 2..4)
        assertEquals(30, names().size)
    }

    // ---- failures ----

    private fun fails(files: StoreFiles, get: suspend (StoreChunk) -> ByteArray = fetch): Throwable =
        runCatching { write(files, get) }.exceptionOrNull()!!.also { assertFalse("no file with the real name", names().any { !it.endsWith(".panplay-part") }) }

    @Test fun damagedParts() {
        val good = chunk(a)
        assertTrue("another content", fails(list(StoreFile("x", listOf(good)))) { store.getValue(it.id).clone().also { d -> d[50]++ } } is DamagedPart)
        assertTrue("too short", fails(list(StoreFile("x", listOf(good)))) { ByteArray(3) } is DamagedPart)
        assertTrue("unpacks to more", fails(list(StoreFile("x", listOf(chunk(a, size = 100))))) is DamagedPart)
        assertTrue("unpacks to less", fails(list(StoreFile("x", listOf(chunk(a, size = a.size + 1L))))) is DamagedPart)
        assertTrue("another checksum", fails(list(StoreFile("x", listOf(chunk(a, md5 = md5(b)))))) is DamagedPart)
        val junk = data(500, 9).also { store[md5(it)] = it }
        assertTrue("not packed", fails(list(StoreFile("x", listOf(StoreChunk(md5(junk), 500, md5(junk), 500))))) is DamagedPart)
    }

    @Test fun triesAgain() {
        val n = AtomicInteger()
        write(list(file("x", a))) { if (n.incrementAndGet() <= 2) throw IOException("no connection") else fetch(it) }
        assertArrayEquals(a, content("x"))
        assertEquals(3, n.get())
    }

    @Test fun givesUp() {
        val n = AtomicInteger()
        assertTrue(fails(list(file("x", a))) { n.incrementAndGet(); throw HttpFail(503, "part") } is PartFailed)
        assertEquals(5, n.get())
        n.set(0)
        val e = fails(list(file("x", a))) { n.incrementAndGet(); throw UserMessage("no Wi-Fi") }
        assertEquals("no Wi-Fi", (e as UserMessage).text)
        assertEquals("a text for the user is not tried again", 1, n.get())
    }

    @Test fun errorTexts() {
        val kept = "The loaded files are kept."
        for (t in listOf(PartFailed(IOException("x")), java.net.UnknownHostException("host"), HttpFail(503, "part")))
            StoreInstall.errorText(t, GogApi).text.let { assertTrue(it, it.startsWith("The connection to GOG failed. $kept")) }
        assertTrue(StoreInstall.errorText(PartFailed(HttpFail(404, "part")), GogApi).text.endsWith("(HTTP 404: part)"))
        assertTrue(StoreInstall.errorText(IOException("write failed: ENOSPC (No space left on device)"), GogApi).text.startsWith("The device ran out of free space. $kept"))
        assertEquals("GOG sent a damaged file. Try again later.", StoreInstall.errorText(DamagedPart(), GogApi).text)
        assertEquals("Sign in to GOG again. $kept", StoreInstall.errorText(SignInAgain(GogApi), GogApi).text)
        assertEquals("as it is", StoreInstall.errorText(UserMessage("as it is"), GogApi).text)
    }

    // ---- paths from the internet ----

    @Test fun badPaths() {
        for (bad in listOf("../x", "a/../../x", "..\\x", "a/..", "./x", "C:\\x", "c:x", "a//b", "//server/x", "\\\\server\\x", "", "/", "a/", "a\u0000b", "a\nb",
            ".panplay-store.json", "sub/.PanPlay-Store.json", ".panplay-store.json.tmp", "x.panplay-part"))
            assertThrows(bad, UserMessage::class.java) { StoreInstall.clean(list(file(bad, c))) }
        for (bad in listOf("..", "a/../b", "C:\\", "")) assertThrows(bad, UserMessage::class.java) { StoreInstall.clean(list(folders = listOf(bad))) }
        assertThrows("a file and a folder", UserMessage::class.java) { StoreInstall.clean(list(file("Data", c), file("data/x", c))) }
        for (c in listOf(StoreChunk("", (64L shl 20) + 1, "", 1), StoreChunk("", -1, "", 1), StoreChunk("", 1, "", -1), StoreChunk("", 1, "", Long.MAX_VALUE)))
            assertThrows("a size", UserMessage::class.java) { StoreInstall.clean(list(StoreFile("x", listOf(c)))) }
    }

    @Test fun goodPaths() {
        val f = StoreInstall.clean(list(file("\\Data\\a.txt", a), file("data/b.txt", b), file("DATA/Sub/c", c), file("..x/y..z", c), folders = listOf("data\\sub\\New", "Empty/")))
        assertEquals("the first spelling of a folder counts", listOf("Data/a.txt", "Data/b.txt", "Data/Sub/c", "..x/y..z"), f.files.map { it.path })
        assertEquals(setOf("Data", "Data/Sub", "..x", "Data/Sub/New", "Empty"), f.folders.toSet())
        write(f)
        assertEquals(setOf("Data/a.txt", "Data/b.txt", "Data/Sub/c", "..x/y..z"), names())
    }

    @Test fun sameFileTwice() {
        val f = StoreInstall.clean(list(file("Read.me", a), file("read.ME", b)))
        assertEquals(listOf("Read.me" to b.size.toLong()), f.files.map { it.path to it.size })
    }

    @Test fun linkOutOfTheGameFolder() {
        val outside = tmp.newFolder("outside")
        root.mkdirs()
        Files.createSymbolicLink(File(root, "data").toPath(), outside.toPath())
        val files = list(file("data/x", a))
        assertThrows(SecurityException::class.java) { write(files) }
        assertThrows(SecurityException::class.java) { StoreInstall.missing(root, files) }
        assertTrue(outside.list()!!.isEmpty())
    }

    // ---- check and state ----

    @Test fun verifyFindsWhatIsWrong() {
        val files = list(file("same", a, b), file("changed", a, b), file("gone", c), file("short", a))
        write(files)
        File(root, "changed").apply { writeBytes(readBytes().also { it[a.size + 5]++ }) }
        File(root, "gone").delete()
        File(root, "short").writeBytes(a.copyOf(10))
        assertEquals(listOf("changed", "gone", "short"), runBlocking { StoreInstall.verify(root, files) }.map { it.path })
    }

    @Test fun state() {
        assertNull("no folder", StoreInstall.read(root))
        val g = StoreGame("gog", "10", "A \"game\"", "b1", "1.0", "https://cdn.example.com/x", "de-DE", false, listOf("RUNTIME1"))
        StoreInstall.save(root, g)
        assertEquals(g.toJson().toString(), StoreInstall.read(root)!!.toJson().toString())
        assertFalse(StoreInstall.read(root)!!.installed)
        StoreInstall.save(root, g.with(installed = true, listOf("RUNTIME2")))
        assertTrue(StoreInstall.read(root)!!.installed)
        assertEquals(listOf("RUNTIME2"), StoreInstall.read(root)!!.dependencies)
        assertEquals("no temporary file stays", setOf(StoreInstall.STATE), names())
        File(root, StoreInstall.STATE).writeText("{\"store\":\"gog\",\"installed\":true}")
        assertNull("damaged: never counts as installed", StoreInstall.read(root))
    }

    // ---- shortcut ----

    private val game = StoreGame("gog", "10", "My Game", "b1", "1.0", "https://cdn.example.com/x", "en", true, emptyList())
    private fun put(path: String, text: String = "MZ") = File(root, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun info(task: String) = put("GOGGAME-10.info", """{"playTasks":[{"type":"FileTask","isPrimary":true,$task}]}""")

    @Test fun shortcutFromTheStartEntry() {
        put("Bin/Game.exe"); put("big.exe", "x".repeat(100))
        info(""" "path":"bin\\game.EXE","arguments":"-a \"b c\"","workingDir":"data" """)
        val (s, folder) = StoreInstall.shortcutFor(root, game, "g1")!!
        assertEquals(listOf("g1", "My Game", File(root, "Bin/Game.exe").path, "-a \"b c\"", "gog", "10", "data"), listOf(s.id, s.name, s.exe, s.args, s.store, s.storeId, folder))
        assertTrue("no HUD for store games", s.env.isEmpty())
    }

    @Test fun shortcutWithoutAUsableStartEntry() {
        put("bin/a.exe"); File(tmp.root, "outside.exe").writeText("MZ")
        for (path in listOf("gone.exe", "../outside.exe", "", "bin", "readme.txt")) {
            put("readme.txt")
            info(""" "path":"$path","arguments":"-x" """)
            val s = StoreInstall.shortcutFor(root, game, "g1")!!.first
            assertEquals(path, File(root, "bin/a.exe").path to "", s.exe to s.args)
        }
        File(root, "GOGGAME-10.info").delete()
        assertEquals("no info file", File(root, "bin/a.exe").path, StoreInstall.shortcutFor(root, game, "g1")!!.first.exe)
        File(root, "bin/a.exe").delete()
        assertNull("no program at all", StoreInstall.shortcutFor(root, game, "g1"))
    }

    @Test fun startEntryBehindALinkIsNotUsed() {
        val outside = tmp.newFolder("outside").also { File(it, "x.exe").writeText("MZ") }
        root.mkdirs()
        Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
        put("a.exe"); info(""" "path":"link/x.exe" """)
        assertEquals(File(root, "a.exe").path, StoreInstall.shortcutFor(root, game, "g1")!!.first.exe)
    }

    @Test fun entryOfTheClientGoesWhenPanPlayHasTheGame() {
        val g = StoreGame("steam", "440", "Game", "b", "1", "", "en", true, emptyList())
        val client = Shortcut(id = "s1", name = "Game", exe = "C:\\Program Files (x86)\\Steam\\steam.exe", args = "-applaunch 440", store = "steam", storeId = "440")
        assertTrue(StoreInstall.ofClient(client, g))
        assertFalse("Steam itself", StoreInstall.ofClient(client.copy(storeId = ""), g))
        assertFalse("another game", StoreInstall.ofClient(client.copy(storeId = "570"), g))
        assertFalse("PanPlay's own copy", StoreInstall.ofClient(client.copy(exe = "/data/files/games/steam/440/game.exe"), g))
    }

    @Test fun uninstallTakesOnlyItsOwnShortcut() {
        val own = Shortcut(id = "g1", name = "My Game", exe = File(root, "a.exe").path, store = "gog", storeId = "10")
        assertTrue(StoreInstall.ours(own, game, root))
        assertTrue("another name and program of the same game", StoreInstall.ours(own.copy(name = "x", exe = File(root, "b/c.exe").path), game, root))
        for ((why, s) in listOf(
            "made by the user" to own.copy(store = "", storeId = ""), "a copy" to ShortcutStore.copyOf(own, "g2", "none"), "another game" to own.copy(storeId = "11"),
            "another store" to own.copy(store = "epic"), "changed to another program" to own.copy(exe = "/sdcard/other.exe"),
            "a folder with a longer name" to own.copy(exe = root.path + "0/a.exe")
        )) assertFalse(why, StoreInstall.ours(s, game, root))
    }
}
