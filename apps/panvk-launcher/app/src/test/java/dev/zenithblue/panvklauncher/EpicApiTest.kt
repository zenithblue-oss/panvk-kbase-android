// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.DeflaterOutputStream

/** Made-up lists, blocks and answers. No network, nothing from an account. */
class EpicApiTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()
    private val root get() = File(tmp.root, "game")

    private fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun pack(b: ByteArray) = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(b) } }.toByteArray()
    private fun data(size: Int, seed: Int) = ByteArray(size) { ((it * 31 + seed) / 7).toByte() }

    private class Out {
        val o = ByteArrayOutputStream()
        fun raw(b: ByteArray) = apply { o.write(b) }
        fun u8(n: Int) = apply { o.write(n) }
        fun u32(n: Long) = raw(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n.toInt()).array())
        fun u64(n: Long) = raw(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(n).array())
        fun text(s: String) = if (s.isEmpty()) u32(0) else u32(s.length + 1L).raw(s.toByteArray()).u8(0)
        fun wide(s: String) = u32(-(s.length + 1L)).raw(s.toByteArray(Charsets.UTF_16LE)).u8(0).u8(0)
        fun bytes(): ByteArray = o.toByteArray()
        fun section(): ByteArray = Out().u32(o.size() + 4L).raw(bytes()).bytes()
    }

    private class Block(val n: Long, val plain: ByteArray)
    private class Piece(val block: Block, val offset: Long, val size: Long)
    private class Entry(val name: String, val pieces: List<Piece>, val link: String = "") {
        val content get() = pieces.fold(ByteArray(0)) { a, p -> a + p.block.plain.copyOfRange(p.offset.toInt(), (p.offset + p.size).toInt()) }
    }

    private val one = Block(1, data(1000, 1))
    private val two = Block(0xFFFFFFFE, data(700, 2))
    private val exe = Entry("Bin/Game.exe", listOf(Piece(one, 0, 1000), Piece(two, 100, 500)))
    private val small = Entry("Data/small.txt", listOf(Piece(two, 600, 100)))
    private val empty = Entry("empty.dat", emptyList())
    private val all = listOf(exe, small, empty)

    private fun plain(files: List<Entry>, blocks: List<Block> = listOf(one, two), window: (Block) -> Long = { it.plain.size.toLong() }, count: Long = blocks.size.toLong()): ByteArray {
        val meta = Out().u8(1).u32(18).u8(0).u32(0).text("App").text("1.0").text("Bin/Game.exe").text("-a \"b c\"")
            .u32(1).text("id").wide("Runtime\u00e9").text("p.exe").text("/q").text("build").section()
        val c = Out().u8(0).u32(count)
        blocks.forEach { c.u32(it.n).u32(2).u32(3).u32(4) }
        blocks.forEach { c.u64(0xAB00000000000000uL.toLong() + it.n) }
        blocks.forEach { c.raw(sha1(it.plain)) }
        blocks.forEach { _ -> c.u8(7) }
        blocks.forEach { c.u32(window(it)) }
        blocks.forEach { c.u64(file(it).size.toLong()) }
        val f = Out().u8(1).u32(files.size.toLong())
        files.forEach { f.text(it.name) }
        files.forEach { f.text(it.link) }
        files.forEach { f.raw(sha1(it.content)) }
        files.forEach { _ -> f.u8(0) }
        files.forEach { _ -> f.u32(1).text("optional") }
        files.forEach { e ->
            f.u32(e.pieces.size.toLong())
            e.pieces.forEach { f.u32(28).u32(it.block.n).u32(2).u32(3).u32(4).u32(it.offset).u32(it.size) }
        }
        files.forEach { _ -> f.u32(0) } // MD5 and MIME type: newer fields that PanPlay jumps over
        files.forEach { _ -> f.text("x/y") }
        return meta + c.section() + f.section() + Out().u8(0).u32(0).section()
    }

    private fun list(plain: ByteArray, packed: Boolean = true, size: Long = plain.size.toLong(), sum: ByteArray = sha1(plain)): ByteArray {
        val body = if (packed) pack(plain) else plain
        return Out().u32(0x44BEC00C).u32(41).u32(size).u32(body.size.toLong()).raw(sum).u8(if (packed) 1 else 0).u32(18).raw(body).bytes()
    }

    private fun file(b: Block, plain: ByteArray = b.plain, stored: Int = 1): ByteArray {
        val body = if (stored == 0) plain else pack(plain)
        return Out().u32(0xB1FE3AA2).u32(3).u32(66).u32(body.size.toLong()).u32(b.n).u32(2).u32(3).u32(4).u64(0).u8(stored)
            .raw(sha1(plain)).u8(2).u32(plain.size.toLong()).raw(body).bytes()
    }

    private fun refused(why: String, data: ByteArray) { assertThrows(why, UserMessage::class.java) { EpicManifest.parse(data) } }

    // ---- file list ----

    @Test fun binaryList() {
        for (packed in listOf(true, false)) {
            val m = EpicManifest.parse(list(plain(all), packed))
            assertEquals(listOf("Bin/Game.exe", "-a \"b c\"", "Runtime\u00e9"), listOf(m.exe, m.arguments, m.prerequisite))
            assertEquals(all.map { it.name }, m.files.map { it.path })
            assertEquals(all.map { hex(sha1(it.content)) }, m.files.map { it.sha1 })
            assertEquals(listOf(1500L, 100L, 0L), m.files.map { it.size })
            val p = m.files[0].chunks[1] as EpicPart
            assertEquals(100 to 500L, p.offset to p.size)
            assertEquals("ChunksV4/07/AB000000FFFFFFFE_FFFFFFFE000000020000000300000004.chunk", p.chunk.path)
            assertNull("no checksum of its own", p.md5)
        }
    }

    @Test fun jsonList() {
        fun blob(b: ByteArray) = b.joinToString("") { "%03d".format(it.toInt() and 0xFF) }
        fun le(n: Long, size: Int) = blob(ByteArray(size) { (n shr (8 * it)).toByte() })
        val id = "0123456789ABCDEF0123456789ABCDEF"
        fun json(guid: String = id, size: Long = 5) = JSONObject().put("ManifestFileVersion", le(13, 4)).put("bIsFileData", false)
            .put("LaunchExeString", "a.exe").put("LaunchCommand", "-x").put("PrereqName", "")
            .put("ChunkHashList", JSONObject().put(id, le(0x1122334455667788, 8))).put("DataGroupList", JSONObject().put(id, "042"))
            .put("ChunkShaList", JSONObject().put(id, "AB".repeat(20))).put("ChunkFilesizeList", JSONObject().put(id, le(70_000, 8)))
            .put("FileManifestList", JSONArray().put(JSONObject().put("Filename", "a.exe").put("FileHash", blob(ByteArray(20) { it.toByte() }))
                .put("FileChunkParts", JSONArray().put(JSONObject().put("Guid", guid).put("Offset", le(300, 4)).put("Size", le(size, 4)))))).toString().toByteArray()
        val m = EpicManifest.parse(json())
        val p = m.files.single().chunks.single() as EpicPart
        assertEquals("ChunksV3/42/1122334455667788_$id.chunk", p.chunk.path)
        assertEquals(listOf(300L, 5L, 70_000L), listOf(p.offset.toLong(), p.size, p.packedSize))
        assertEquals(hex(ByteArray(20) { it.toByte() }), m.files.single().sha1)
        assertEquals("a.exe" to "-x", m.exe to m.arguments)
        refused("an unknown block", json(guid = "0".repeat(32)))
        refused("more than the block has", json(size = 1 shl 20))
        refused("no JSON", "<html>".toByteArray())
        refused("nothing", ByteArray(0))
    }

    @Test fun brokenList() {
        val good = plain(all)
        val packed = list(good)
        for (n in listOf(5, 30, 41, 60, packed.size / 2)) refused("cut at $n", packed.copyOf(n))
        refused("another checksum", list(good, sum = ByteArray(20)))
        refused("a size that is too small", list(good, size = good.size - 1L))
        refused("a size that is too large", list(good, size = good.size + 1L))
        refused("2 GiB", list(good, size = 0x7FFFFFFF))
        // The last 9 bytes are the section of extra fields, which PanPlay does not read.
        for (n in 0 until good.size - 9) list(good.copyOf(n)).let { refused("sections end at $n", it) }
        refused("more blocks than data", list(plain(all, count = 0x7FFFFFFF)))
        refused("more blocks than an Int", list(plain(all, count = 0xFFFFFFFF)))
        refused("a huge block", list(plain(all, window = { 0xFFFFFFFF })))
        refused("a part behind the end of its block", list(plain(all, window = { 550 })))
        refused("a block that is not in the list", list(plain(all, blocks = listOf(one))))
        refused("a link", list(plain(listOf(Entry("a", emptyList(), link = "/etc/passwd")))))
        // One wrong byte anywhere: refused or read, but never another kind of error.
        for (i in good.indices) for (x in listOf(0xFF, 0x80)) {
            val bad = good.clone().also { it[i] = (it[i].toInt() xor x).toByte() }
            try { EpicManifest.parse(list(bad)) } catch (_: UserMessage) {}
        }
    }

    @Test fun escapingPath() {
        for (bad in listOf("../x", "Bin/../../x", "C:/x", "..\\x", "//x", StoreInstall.STATE, StoreInstall.LIST)) {
            val m = EpicManifest.parse(list(plain(listOf(Entry(bad, exe.pieces)))))
            assertThrows(bad, UserMessage::class.java) { StoreInstall.clean(StoreFiles(m.files, emptyList())) }
        }
    }

    // ---- blocks ----

    private fun chunk(b: Block) = EpicManifest.parse(list(plain(all))).files[0].chunks.map { (it as EpicPart).chunk }.first { it.window == b.plain.size }

    @Test fun blockCheck() {
        val c = chunk(one)
        assertArrayEquals(one.plain, EpicManifest.block(file(one), c))
        assertArrayEquals("not packed", one.plain, EpicManifest.block(file(one, stored = 0), c))
        fun bad(why: String, data: ByteArray) { assertThrows(why, DamagedPart::class.java) { EpicManifest.block(data, c) } }
        bad("wrong hash", file(one, one.plain.clone().also { it[50]++ }))
        bad("wrong hash, not packed", file(one, one.plain.clone().also { it[50]++ }, stored = 0))
        bad("too short", file(one, one.plain.copyOf(999)))
        bad("too long", file(one, one.plain.copyOf(1001)))
        bad("cut", file(one).copyOf(80))
        bad("no block", ByteArray(500))
        bad("nothing", ByteArray(0))
        assertThrows("encrypted", UserMessage::class.java) { EpicManifest.block(file(one, stored = 3), c) }
    }

    private val asked = AtomicInteger()
    private fun parts(load: (Block) -> ByteArray = { file(it) }) = EpicParts({ listOf("https://a.example/x" to "") }) { url, _ ->
        asked.incrementAndGet()
        load(if ("_00000001" in url) one else two)
    }
    private fun write(files: StoreFiles, p: EpicParts) = runBlocking(Dispatchers.IO) {
        StoreInstall.write(root, files, { p.part(it as EpicPart) }, {}, pause = 1, ahead = 14)
    }

    @Test fun install() {
        val files = StoreInstall.clean(StoreFiles(EpicManifest.parse(list(plain(all))).files, emptyList()))
        write(files, parts())
        for (e in all) assertArrayEquals(e.name, e.content, File(root, e.name).readBytes())
        assertEquals("a block that two files share is loaded once", 2, asked.get())
        assertTrue(runBlocking { StoreInstall.verify(root, files) }.isEmpty())
        File(root, "Data/small.txt").run { writeBytes(readBytes().also { it[3]++ }) }
        assertEquals(listOf("Data/small.txt"), runBlocking { StoreInstall.verify(root, files) }.map { it.path })
    }

    @Test fun continueAfterThePause() {
        val files = StoreInstall.clean(StoreFiles(EpicManifest.parse(list(plain(listOf(exe)))).files, emptyList()))
        val part = File(root, "Bin/Game.exe.panplay-part").apply { parentFile!!.mkdirs() }
        part.writeBytes(exe.content.copyOf(1200)) // the first part, and a bit of the second
        assertEquals(500L, StoreInstall.missing(root, files))
        write(files, parts())
        assertEquals("only the second block", 1, asked.get())
        assertArrayEquals(exe.content, File(root, "Bin/Game.exe").readBytes())
    }

    @Test fun damagedFile() {
        val files = StoreInstall.clean(StoreFiles(EpicManifest.parse(list(plain(listOf(exe)))).files, emptyList()))
        val part = File(root, "Bin/Game.exe.panplay-part").apply { parentFile!!.mkdirs() }
        part.writeBytes(exe.content.copyOf(1000).also { it[5]++ })
        write(files, parts())
        assertArrayEquals(exe.content, File(root, "Bin/Game.exe").readBytes())
        root.deleteRecursively()
        assertThrows(DamagedPart::class.java) { write(files, parts { file(it, it.plain.clone().also { d -> d[9]++ }) }) }
        assertFalse(File(root, "Bin/Game.exe").exists())
    }

    @Test fun nextServer() = runBlocking {
        val urls = ArrayList<String>()
        var asks = 0
        val p = EpicParts({ asks++; listOf("https://a.example/x" to "", "https://a.example/x" to "?k=1") }) { url, _ ->
            urls += url
            if (urls.size < 4) throw HttpFail(403, "part") else file(one)
        }
        val part = EpicPart(chunk(one), 10, 20)
        repeat(3) { try { p.part(part) } catch (e: IOException) { assertEquals(403, (e as HttpFail).code) } }
        assertArrayEquals(one.plain.copyOfRange(10, 30), p.part(part))
        assertEquals(listOf("", "?k=1", "", "?k=1"), urls.map { it.substringAfter(".chunk") })
        assertEquals("new addresses after the last server", 2, asks)
    }

    @Test fun sameBlockAtTheSameTime() = runBlocking(Dispatchers.IO) {
        val go = CompletableDeferred<Unit>()
        val p = EpicParts({ listOf("https://a.example/x" to "") }) { _, _ -> asked.incrementAndGet(); go.await(); file(one) }
        val c = chunk(one)
        val all = List(10) { async { p.part(EpicPart(c, it, 5)) } }
        go.complete(Unit)
        all.awaitAll().forEachIndexed { i, b -> assertArrayEquals(one.plain.copyOfRange(i, i + 5), b) }
        assertEquals(1, asked.get())
    }

    // ---- answers ----

    @Test fun library() {
        val assets = EpicApi.parseAssets("""[
            {"appName":"Good","namespace":"n1","catalogItemId":"c1"},{"appName":"Online","namespace":"n1","catalogItemId":"c2"},
            {"appName":"Dlc","namespace":"n1","catalogItemId":"c3"},{"appName":"Extra","namespace":"n1","catalogItemId":"c4"},
            {"appName":"Other","namespace":"n1","catalogItemId":"c5"},{"appName":"Unknown","namespace":"n1","catalogItemId":"c6"},
            {"appName":"UE_5","namespace":"ue","catalogItemId":"c7"},{"appName":"../x","namespace":"n1","catalogItemId":"c8"},
            {"appName":"..","namespace":"n1","catalogItemId":"c9"}]""")
        assertEquals(listOf("Good", "Online", "Dlc", "Extra", "Other", "Unknown"), assets.map { it.app })
        val t = EpicApi.parseTitles("""{
            "c1":{"title":"Good Game","categories":[{"path":"games"}],"customAttributes":{"CanRunOffline":{"type":"STRING","value":"true"}}},
            "c2":{"title":"Online Game","customAttributes":{"CanRunOffline":{"value":"false"},"OwnershipToken":{"value":"true"}}},
            "c3":{"title":"More","mainGameItem":{"id":"c1"}},"c4":{"title":"Music","categories":[{"path":"digitalextras/soundtrack"}]},
            "c5":{"title":"Other Game","customAttributes":{"ThirdPartyManagedApp":{"value":"Launcher X"}}}}""", assets).associateBy { it.id }
        assertEquals(setOf("Good", "Online", "Other", "Unknown"), t.keys)
        assertEquals(listOf("Good Game", "n1/c1", ""), t.getValue("Good").let { listOf(it.title, it.item, it.note) })
        assertEquals(EpicApi.NEEDS_SIGN_IN, t.getValue("Online").note)
        assertEquals(listOf(true to false, false to true, false to false), listOf("Good", "Online", "Unknown").map { t.getValue(it).offline to t.getValue(it).ownership })
        assertTrue(t.getValue("Other").let { it.blocked && "Launcher X" in it.note })
        assertEquals("Unknown", t.getValue("Unknown").title)
    }

    @Test fun onlyGamesAndPrograms() {
        fun shown(entry: String, app: String = "App") = EpicApi.parseTitles("""{"c":{"title":"T",$entry}}""", listOf(EpicAsset(app, "n", "c"))).size == 1
        fun kinds(vararg k: String) = "\"categories\":[" + k.joinToString { "{\"path\":\"$it\"}" } + "]"
        val forEngine = "\"releaseInfo\":[{\"platform\":[\"Windows\"],\"compatibleApps\":[\"UE_4.27\",\"UE_5.0\"]}]"
        for (good in listOf(
            kinds("public", "games", "applications"), kinds("applications"), kinds("software"), kinds(), "\"id\":\"c\"", kinds("something/new"),
            kinds("games") + ",\"dlcItemList\":[{\"id\":\"x\"}]", kinds("games", "projects"), kinds("games") + "," + forEngine,
            "\"releaseInfo\":[{\"appId\":\"App\",\"platform\":[\"Windows\"]}]"
        )) assertTrue(good, shown(good))
        for (bad in listOf(
            kinds("assets"), kinds("assets/environments"), kinds("engines", "applications"), kinds("plugins/engine"), kinds("projects"), forEngine,
            kinds("addons"), kinds("games") + ",\"mainGameItem\":{\"id\":\"x\"}"
        )) assertFalse(bad, shown(bad))
        assertFalse("the engine", shown("\"id\":\"c\"", "UE_5.3"))
        assertTrue("a name that only looks like it", shown("\"id\":\"c\"", "UE_Tournament"))
        assertEquals("not in the catalog", "App", EpicApi.parseTitles("{}", listOf(EpicAsset("App", "n", "c"))).single().title)
    }

    @Test fun buildAndServers() {
        val b = EpicApi.parseBuild("""{"elements":[{"appName":"Good","buildVersion":"1.2","hash":"ABCD","manifests":[
            {"uri":"https://a.example/Builds/x/one.manifest","queryParams":[{"name":"k","value":"a%2Fb"},{"name":"l","value":"2"}]},
            {"uri":"https://b.example/Builds/x/one.manifest"}]}]}""")
        assertEquals("abcd" to "1.2", b.hash to b.version)
        assertEquals("https://a.example/Builds/x/one.manifest?k=a%2Fb&l=2", b.lists[0].let { it.first + it.second })
        assertEquals(listOf("https://a.example/Builds/x" to "", "https://a.example/Builds/x" to "?k=a%2Fb&l=2", "https://b.example/Builds/x" to ""), EpicApi.servers(b))
        assertThrows(UserMessage::class.java) { EpicApi.parseBuild("""{"elements":[]}""") }
    }

    @Test fun startEntry() {
        val g = StoreGame("epic", "Good", "Good Game", "b", "1", "n1/c1", "en", true, emptyList(), "a note", offline = false, ownership = true)
        File(root, "bin").mkdirs()
        File(root, "bin/game.exe").writeText("MZ")
        File(root, StoreInstall.LIST).writeBytes(list(plain(all)))
        val s = StoreInstall.shortcutFor(root, g, "s1")!!.first
        assertEquals(listOf(File(root, "bin/game.exe").path, "-a \"b c\"", "epic", "Good"), listOf(s.exe, s.args, s.store, s.storeId))
        StoreInstall.save(root, g)
        assertEquals(listOf("a note", false, true), StoreInstall.read(root)!!.let { listOf(it.note, it.offline, it.ownership) })
    }

    /** The sentences as PanPlay 1.4.0 stored them. */
    @Test fun storedNotes() {
        val epic = "Epic signs this game in at every start: stay signed in and connected to the internet. " +
            "PanPlay does not have Epic's launcher, its overlay or anti-cheat programs. A game that needs one of them may not start."
        assertEquals(epic, EpicApi.NEEDS_SIGN_IN)
        val g = StoreGame.fromJson(JSONObject("""{"store":"epic","id":"Good","title":"Good Game","buildId":"b","version":"1","link":"n1/c1","language":"en",
            "installed":true,"dependencies":["MSVC2019"],"note":"$epic","offline":false,"ownership":true}"""))
        for (n in listOf(g.note, StoreNotes.NOT_FOR_WINDOWS, StoreNotes.ANTI_CHEAT, StoreNotes.otherProgram("Launcher X"), "of a newer version", "")) assertEquals(n, StoreNotes.text(n))
        assertEquals("Steam has no Windows version of this game that PanPlay can install.", StoreNotes.NOT_FOR_WINDOWS)
        assertEquals("This game uses an anti-cheat program. It may not start in PanPlay, and online play could get you banned.", StoreNotes.ANTI_CHEAT)
    }

    // ---- secrets ----

    /** The code of the sign-in page, and the one that Epic's launcher gives to a game: in no form that could get into a log. */
    @Test fun oneTimeCodeIsRemovedFromLogs() {
        val code = "3f0a9c5be1d24476a8b1c9d0e2f34a5b"
        val page = """{"warning":"Do not share this code","redirectUrl":"https://localhost/launcher/authorized?code=$code","authorizationCode":"$code","sid":null}"""
        assertEquals(code, EpicApi.loginCode(page))
        assertNull(EpicApi.loginCode("""{"redirectUrl":"x","authorizationCode":null}"""))
        for (line in listOf(
            page, JSONObject().put("line", page).toString(), "grant_type=authorization_code&code=$code&token_type=eg1",
            "wine Z:\\game.exe -AUTH_LOGIN=unused -AUTH_PASSWORD=$code -AUTH_TYPE=exchangecode -epicapp=Good",
            JSONObject().put("cmd", "\"Z:\\a b\\game.exe\" \"-AUTH_PASSWORD=$code\"").toString()
        )) Redact.text(line).let { assertFalse(it, code in it) }
        assertFalse("no code in an error", code in HttpFail(400, "sign-in").message!!)
    }

    @Test fun tokens() {
        val t = EpicApi.parseTokens("""{"access_token":"eg1~a","refresh_token":"eg1~r","expires_in":7200,"account_id":"acc","displayName":"Me"}""", 1000)
        assertEquals(listOf("eg1~a", "eg1~r", 7_201_000L, "acc", "Me"), listOf(t.access, t.refresh, t.expiresAt, t.userId, t.name))
        val e = assertThrows(UserMessage::class.java) { EpicApi.parseTokens("""{"access_token":"verysecret"}""", 0) }
        assertTrue(e.text, e.text.startsWith("Epic sent") && "verysecret" !in e.text)
        assertEquals(
            "https://www.epicgames.com/id/login?redirectUrl=https%3A%2F%2Fwww.epicgames.com%2Fid%2Fapi%2Fredirect%3FclientId%3D34a02cf8f4414e29b15921876da36f9a%26responseType%3Dcode",
            EpicApi.signInUrl()
        )
    }
}
