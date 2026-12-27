// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import com.google.protobuf.ByteString
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.ContentManifest.ContentManifestMetadata
import `in`.dragonbra.javasteam.protobufs.steamclient.ContentManifest.ContentManifestPayload
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_AllowedConfirmation
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaCredentials_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Response
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType
import `in`.dragonbra.javasteam.types.KeyValue
import `in`.dragonbra.javasteam.util.log.LogManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** All data is made up. Nothing here talks to Valve. */
class SteamApiTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()

    private val key = ByteArray(32) { (it * 7).toByte() }
    private val token = listOf("""{ "typ": "JWT" }""", """{"sub":"76561190000000042","exp":2000000000}""", "made-up signature")
        .joinToString(".") { Base64.getUrlEncoder().withoutPadding().encodeToString(it.toByteArray()) }

    // ---- the description of a game -----------------------------------------------------------------------------

    private fun depot(id: Int, config: String = "", more: String = "", gid: String = "${id}000", size: Long = 100) =
        """"$id" { "config" { $config } $more "manifests" { "public" { "gid" "$gid" "size" "$size" } } }"""

    private fun app(depots: String, common: String = """"name" "Made Up" "type" "Game"""", config: String = """"installdir" "Made Up"""") =
        KeyValue.loadFromString(""""appinfo" { "appid" "10" "common" { $common } "config" { $config } "depots" { $depots "branches" { "public" { "buildid" "77" } } } }""")!!

    private fun chosen(depots: String, language: String = "english") = SteamDepots.choose(10, app(depots), language).map { it.id }

    @Test fun choosesWindows64AndTheLanguage() {
        val all = depot(11, """"oslist" "windows" "osarch" "64"""") + depot(12, """"oslist" "windows" "osarch" "32"""") + depot(13, """"oslist" "macos"""") +
            depot(14, """"oslist" "linux"""") + depot(15) + depot(16, """"language" "german"""") + depot(17, """"language" "english"""") +
            depot(18, more = """"dlcappid" "99"""") + depot(19, """"lowviolence" "1"""") + depot(228988, more = """"depotfromapp" "228980" "sharedinstall" "1"""")
        assertEquals(listOf(11, 15, 17), chosen(all))
        assertEquals(listOf(11, 15, 16), chosen(all, "german"))
        assertEquals("a language that the game does not have", listOf(11, 15, 17), chosen(all, "polish"))
        assertEquals("only 32-bit", listOf(12, 15), chosen(depot(12, """"oslist" "windows" "osarch" "32"""") + depot(15)))
        assertEquals(emptyList<Int>(), chosen(depot(13, """"oslist" "macos,linux"""")))
        assertEquals(listOf(228988), SteamDepots.shared(app(all)))
        assertEquals("no public version", emptyList<Int>(), chosen(""""11" { "manifests" { "beta" { "gid" "5" } } }"""))
        assertEquals("the old form of the number, above 2^63", "11:18446744073709551615:10",
            SteamDepots.choose(10, app(""""11" { "manifests" { "public" "18446744073709551615" } }"""), "english").single().toString())
    }

    @Test fun takesAPartOfAnotherProgram() {
        val game = app(depot(11) + """"21" { "depotfromapp" "20" }""")
        assertEquals(listOf(20), SteamDepots.others(game))
        val all = SteamDepots.choose(10, game, "english", mapOf(20 to app(depot(21, gid = "555"))))
        assertEquals("11:11000:10,21:555:20", all.joinToString(","))
        assertEquals(all.map { "$it" }, SteamDepot.list(all.joinToString(",")).map { "$it" })
        for (bad in listOf("", "x:1:1", "1:2", "1:-1:1")) assertThrows(IOException::class.java) { SteamDepot.list(bad) }
    }

    @Test fun languages() {
        for ((tag, name) in listOf("de-DE" to "german", "pt-BR" to "brazilian", "pt-PT" to "portuguese", "es-ES" to "spanish", "es-MX" to "latam",
            "zh-Hans-CN" to "schinese", "zh-Hant-TW" to "tchinese", "zh-TW" to "tchinese", "ko-KR" to "koreana", "hi-IN" to "english"))
            assertEquals(tag, name, SteamDepots.language(tag))
    }

    @Test fun listsOnlyGames() {
        fun title(type: String, more: String = "", depots: String = depot(11, size = 5_000_000_000)) =
            SteamDepots.title(10, app(depots, """"name" "Made Up" "type" "$type" $more"""), "english")
        val t = title("game")!!
        assertEquals("Made Up", t.title)
        assertEquals("10", t.id)
        assertEquals(5_000_000_000, t.size)
        assertEquals("https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/10/header.jpg", t.image)
        assertFalse(t.blocked)
        for (other in listOf("Tool", "Music", "Video", "DLC", "Application", "Config", "")) assertNull(other, title(other))
        assertNull("nothing from Valve", SteamDepots.title(10, KeyValue(), "english"))
        assertTrue(title("Game", depots = depot(13, """"oslist" "macos""""))!!.blocked)
        assertTrue("anti-cheat" in title("Game", """"category" { "category_8" "1" }""")!!.note)
        val hash = "0123456789abcdef0123456789abcdef01234567"
        assertTrue(title("Game", """"header_image" { "english" "$hash/header.jpg" }""")!!.image.endsWith("/10/$hash/header.jpg"))
        assertTrue("a way out", title("Game", """"header_image" { "english" "../../x.jpg" }""")!!.image.endsWith("/10/header.jpg"))
    }

    @Test fun programAndFolder() {
        val launch = """"launch" { "0" { "executable" "mac.app" "config" { "oslist" "macos" } } "1" { "executable" "old.exe" "config" { "osarch" "32" } }
            "2" { "executable" "tool.exe" "type" "config" } "3" { "executable" "bin\\game.exe" "arguments" "-a" "type" "default" "config" { "oslist" "windows" } } }"""
        val p = SteamDepots.play(app("", config = launch))!!
        assertEquals("game.exe", p.path.substringAfterLast('\\'))
        assertEquals("-a", p.arguments)
        assertNull(SteamDepots.play(app("", config = """"launch" { "0" { "executable" "link2ea://x" } }""")))
        assertEquals("Made Up", SteamDepots.installDir(app("")))
        for (bad in listOf("..", ".", "a/b", "a:b", "", "a.", ".panplay-x")) assertNull(bad, SteamDepots.installDir(app("", config = """"installdir" "$bad"""")))
    }

    @Test fun appsOfAPackage() {
        fun ids(vararg v: String) = KeyValue("appids").apply { v.forEachIndexed { i, x -> children.add(KeyValue("$i", x)) } }
        assertEquals(listOf(10, 20), SteamApi.appsOf(KeyValue("5").apply { children.add(ids("10", "20", "x")) }))
        assertEquals(listOf(10), SteamApi.appsOf(KeyValue().apply { children.add(KeyValue("5").apply { children.add(ids("10")) }) }))
        assertEquals(emptyList<Int>(), SteamApi.appsOf(KeyValue()))
    }

    @Test fun libraryStaysForOfflineUse() {
        val f = File(tmp.root, "stores/library.json")
        val apps = (1..1000).associateWith { SteamLibrary.App(it, if (it % 2 == 0) null else StoreTitle("$it", "Game $it", note = "n", blocked = it == 1, image = "i", size = it.toLong())) }
        SteamLibrary("42", "german", (1..1000).toList(), apps).write(f)
        val new = SteamLibrary.read(f, "42", "german")
        assertEquals(500, new.titles().size)
        assertEquals(1000, new.apps.size)
        assertEquals(999L, new.titles().first { it.id == "999" }.size)
        assertTrue(new.titles().first { it.id == "1" }.blocked)
        assertTrue("another account", SteamLibrary.read(f, "43", "german").owned.isEmpty())
        f.writeText("{\"account\":\"42\"")
        assertTrue("damaged", SteamLibrary.read(f, "42", "german").owned.isEmpty())
    }

    // ---- file lists --------------------------------------------------------------------------------------------

    private fun encrypt(plain: ByteArray): ByteArray {
        val iv = ByteArray(16) { (it + 1).toByte() }
        val k = SecretKeySpec(key, "AES")
        return Cipher.getInstance("AES/ECB/NoPadding").run { init(Cipher.ENCRYPT_MODE, k); doFinal(iv) } +
            Cipher.getInstance("AES/CBC/PKCS5Padding").run { init(Cipher.ENCRYPT_MODE, k, IvParameterSpec(iv)); doFinal(plain) }
    }

    private fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b)
    private fun zip(b: ByteArray) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { it.putNextEntry(ZipEntry("z")); it.write(b) } }.toByteArray()
    private fun le(vararg v: Int) = ByteBuffer.allocate(4 * v.size).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putInt(it) } }.array()

    private fun file(name: String, vararg parts: ByteArray, flags: Int = 0) = ContentManifestPayload.FileMapping.newBuilder().apply {
        filename = name
        this.flags = flags
        size = parts.sumOf { it.size.toLong() }
        shaContent = ByteString.copyFrom(sha1(parts.fold(ByteArray(0)) { a, b -> a + b }))
        var at = 0L
        for (p in parts) {
            addChunks(ContentManifestPayload.FileMapping.ChunkData.newBuilder().setSha(ByteString.copyFrom(sha1(p))).setOffset(at).setCbOriginal(p.size).setCbCompressed(p.size))
            at += p.size
        }
    }

    private fun payload(vararg f: ContentManifestPayload.FileMapping.Builder) = ContentManifestPayload.newBuilder().apply { f.forEach { addMappings(it) } }.build()

    private fun answer(files: ContentManifestPayload, depot: Int, gid: Long, encrypted: Boolean): ByteArray {
        val about = ContentManifestMetadata.newBuilder().setDepotId(depot).setGidManifest(gid).setFilenamesEncrypted(encrypted).build().toByteArray()
        val list = files.toByteArray()
        return zip(le(0x71F617D0, list.size) + list + le(0x1F4812BE, about.size) + about + le(0x1B81B817, 0) + le(0x32C415AB))
    }

    private val d = SteamDepot(11, 5, 10)

    @Test fun readsAFileList() {
        val one = "one".toByteArray()
        val two = "second part".toByteArray()
        val secret = Base64.getMimeEncoder().encodeToString(encrypt("data\\long name of a file in a folder.bin\u0000".toByteArray()))
        val list = SteamDepots.list(d, answer(payload(file(secret, one, two)), 11, 5, encrypted = true), key)
        val f = SteamDepots.files(listOf(d to list)).files.single()
        assertEquals("data\\long name of a file in a folder.bin", f.path)
        assertEquals((one.size + two.size).toLong(), f.size)
        assertEquals(sha1(one + two).joinToString("") { "%02x".format(it) }, f.sha1)
        assertEquals(11, (f.chunks[1] as SteamChunk).depot)
        assertEquals("not encrypted", "a.txt", SteamDepots.list(d, answer(payload(file("a.txt")), 11, 5, false), key).getMappings(0).filename)
    }

    @Test fun refusesADamagedFileList() {
        val good = payload(file("a", "x".toByteArray()))
        fun refused(why: String, data: ByteArray) { assertThrows(why, UserMessage::class.java) { SteamDepots.list(d, data, key) } }
        refused("another depot", answer(good, 12, 5, false))
        refused("another version", answer(good, 11, 6, false))
        refused("names with another key", answer(payload(file(Base64.getEncoder().encodeToString(ByteArray(32)))), 11, 5, true))
        refused("no ZIP", ByteArray(50))
        refused("a length beyond the end", zip(le(0x71F617D0, 1_000_000)))
        refused("a negative length", zip(le(0x71F617D0, -1)))
        refused("an unknown section", zip(le(1, 0)))
        refused("empty", zip(ByteArray(0)))
        fun files(f: ContentManifestPayload.FileMapping.Builder) { assertThrows(UserMessage::class.java) { SteamDepots.files(listOf(d to payload(f))) } }
        files(file("a", "x".toByteArray()).setSize(2))
        files(file("a", "x".toByteArray()).apply { getChunksBuilder(0).offset = 1 })
        files(file("a", "x".toByteArray()).apply { getChunksBuilder(0).cbOriginal = -1 })
        files(file("a", "x".toByteArray()).apply { getChunksBuilder(0).cbOriginal = SteamDepots.MAX_CHUNK + 1; size = SteamDepots.MAX_CHUNK + 1L })
        files(file("a").setLinktarget("/etc"))
        files(file("a", flags = 512))
    }

    @Test fun hostileNamesStayInTheGameFolder() {
        for (bad in listOf("../a", "..\\..\\a", "a/../../b", "C:\\a", "a//b", ".panplay-store.json", "x/.PANPLAY-files", "a\u0001"))
            assertThrows(bad, UserMessage::class.java) { StoreInstall.clean(SteamDepots.files(listOf(d to payload(file(bad, "x".toByteArray()))))) }
        val clean = StoreInstall.clean(SteamDepots.files(listOf(d to payload(file("Data", flags = 64), file("/data/a.txt", "x".toByteArray())))))
        assertEquals("one spelling for a folder", listOf("data/a.txt"), clean.files.map { it.path })
    }

    @Test fun keepsWhatItNeedsInTheGameFolder() {
        val c = SteamContents("11:5:10,12:6:10", "Made Up", PlayTask("a.exe", "-x", "bin"), listOf(228988), listOf(d to payload(file("a", "x".toByteArray()))))
        val new = SteamContents.read(c.toBytes())!!
        assertEquals("Made Up", new.installDir)
        assertEquals("a.exe", new.play!!.path)
        assertEquals(listOf(228988), new.shared)
        assertEquals("11:5:10,12:6:10", new.buildId)
        assertEquals("11:5:10", new.depots.single().first.toString())
        assertEquals("a", new.depots.single().second.getMappings(0).filename)
        assertNull(SteamContents.read(c.toBytes().copyOf(40)))
        assertNull(SteamContents.read("text".toByteArray()))
    }

    // ---- parts of files ----------------------------------------------------------------------------------------

    private val content = ByteArray(300_000) { (it % 251 * (it / 1000)).toByte() }
    private fun part(b: ByteArray = content) = SteamChunk(11, sha1(b).joinToString("") { "%02x".format(it) }, 0, b.size.toLong())

    private fun lzma(b: ByteArray): ByteArray {
        val raw = ByteArrayOutputStream().also { o -> LZMAOutputStream(o, LZMA2Options(), b.size.toLong()).use { it.write(b) } }.toByteArray()
        return "VZa".toByteArray() + le(1234) + raw.copyOf(5) + raw.copyOfRange(13, raw.size) + le(0, b.size) + "zv".toByteArray()
    }

    @Test fun unpacksAPart() {
        assertArrayEquals("LZMA", content, SteamDepots.chunk(part(), encrypt(lzma(content)), key))
        assertArrayEquals("ZIP", content, SteamDepots.chunk(part(), encrypt(zip(content)), key))
        val small = "x".toByteArray()
        assertArrayEquals("smaller than any dictionary", small, SteamDepots.chunk(part(small), encrypt(lzma(small)), key))
    }

    @Test fun refusesADamagedPart() {
        val good = encrypt(lzma(content))
        fun refused(why: String, c: SteamChunk, data: ByteArray, k: ByteArray = key) { assertThrows(why, DamagedPart::class.java) { SteamDepots.chunk(c, data, k) } }
        refused("one bit", part(), good.copyOf().also { it[5000] = (it[5000].toInt() xor 1).toByte() })
        refused("cut off", part(), good.copyOf(1600))
        refused("another key", part(), good, ByteArray(32))
        refused("no key", part(), good, ByteArray(0))
        refused("other content", part("other".toByteArray()), good)
        refused("shorter than the list says", part(), encrypt(zip(content.copyOf(10))))
        refused("an unknown form", part(), encrypt("something else that is long enough".toByteArray()))
        refused("empty", part(), ByteArray(0))
        refused("too short", part(), encrypt("VZa".toByteArray()))
        // A dictionary of 2 GiB in the settings must not take 2 GiB of memory.
        val huge = lzma("x".toByteArray()).also { le(Int.MAX_VALUE).copyInto(it, 8) }
        assertArrayEquals("x".toByteArray(), SteamDepots.chunk(part("x".toByteArray()), encrypt(huge), key))
    }

    @Test fun anotherServerAfterAFailure() = runBlocking {
        val asked = ArrayList<String>()
        var keys = 0
        val p = SteamParts(ask = { listOf("https://a" to "", "https://b" to "") }, key = { keys++; key }, load = { url, _ ->
            asked += url
            if (url.startsWith("https://a")) throw HttpFail(503, "part") else encrypt(zip(content))
        })
        assertThrows(HttpFail::class.java) { runBlocking { p.part(part()) } }
        assertArrayEquals(content, p.part(part()))
        assertArrayEquals(content, p.part(part()))
        assertEquals("https://b/depot/11/chunk/${part().id}", asked.last())
        assertEquals("the key is asked for once", 1, keys)
    }

    @Test fun aPauseDoesNotWaitForTheServer() {
        java.net.ServerSocket(0).use { server ->
            val http = "https://localhost:${server.localPort}/" // accepts the connection, and never answers
            val started = System.currentTimeMillis()
            runBlocking {
                val job = launch(Dispatchers.IO) { EpicApi.request(http, "part") }
                delay(500)
                job.cancelAndJoin()
            }
            assertTrue(System.currentTimeMillis() - started < 5_000)
        }
    }

    // ---- start through Valve's client --------------------------------------------------------------------------

    private val game = StoreGame("steam", "10", "Made \"Up\" \\ Game\n", "11:5:10", "77", "", "german", true, emptyList())
    private val files = SteamContents("11:5:10", "Made Up", null, emptyList(), listOf(d to payload(file("a", ByteArray(700)))))

    @Test fun writesTheManifestOfTheClient() {
        val text = SteamStart.manifest(game, files, "76561190000000042", 1_800_000_000)
        val kv = KeyValue.loadFromString(text)!!
        assertEquals("AppState", kv.name)
        assertEquals("10", kv["appid"].value)
        assertEquals("4", kv["StateFlags"].value)
        assertEquals("Made Up", kv["installdir"].value)
        assertEquals("77", kv["buildid"].value)
        assertEquals("700", kv["SizeOnDisk"].value)
        assertEquals("5", kv["InstalledDepots"]["11"]["manifest"].value)
        assertEquals("700", kv["InstalledDepots"]["11"]["size"].value)
        assertEquals("german", kv["UserConfig"]["language"].value)
        assertTrue("quotes cannot end the text", "\"Made \\\"Up\\\" \\\\ Game\"" in text)
    }

    @Test fun handsTheFilesOverOnce() {
        val client = tmp.newFolder("Steam")
        val root = tmp.newFolder("games", "10")
        File(root, "a").writeText("x")
        SteamStart.handOver(client, root, game, files, "")
        val acf = File(client, "steamapps/appmanifest_10.acf")
        assertTrue(acf.isFile)
        assertEquals("x", File(client, "steamapps/common/Made Up/a").readText())
        acf.writeText("newer, from the client")
        SteamStart.handOver(client, root, game, files, "")
        assertEquals("newer, from the client", acf.readText())
        SteamStart.forget(File(client, "steamapps"), root)
        assertFalse(acf.exists())
        assertFalse(Files.exists(File(client, "steamapps/common/Made Up").toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue("the files of the game stay", File(root, "a").isFile)
    }

    @Test fun leavesTheClientsOwnCopyAlone() {
        val client = tmp.newFolder("Steam2")
        val root = tmp.newFolder("games2", "10")
        val own = File(client, "SteamApps/common/made up/save.dat").apply { parentFile!!.mkdirs(); writeText("mine") }
        val acf = File(client, "SteamApps/appmanifest_10.acf").apply { writeText("own") }
        SteamStart.handOver(client, root, game, files, "")
        SteamStart.forget(File(client, "SteamApps"), root)
        assertEquals("mine", own.readText())
        assertEquals("own", acf.readText())
        assertFalse(File(client, "steamapps").exists())
    }

    @Test fun knowsWhichGamesNeedSteam() {
        val root = tmp.newFolder("g")
        val exe = File(root, "game.exe").apply { writeBytes(program(".text")) }
        assertFalse(SteamStart.needsSteam(root, exe))
        assertTrue("Steam's protection", SteamStart.needsSteam(root, File(root, "p.exe").apply { writeBytes(program(".bind")) }))
        File(root, "bin/x64").mkdirs()
        File(root, "bin/x64/Steam_API64.dll").writeText("")
        assertTrue(SteamStart.needsSteam(root, exe))
        assertEquals("not a program", emptyList<String>(), PeInfo.sections(File(root, "bin/x64/Steam_API64.dll").path))
    }

    private fun program(section: String) = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(0x3C, 64); putInt(64, 0x4550); putShort(68, 0x14c); putShort(70, 1); putShort(84, 0x60)
        position(64 + 24 + 0x60); put(section.toByteArray())
    }.array()

    @Test fun seesTheClientsSignIn() {
        val client = tmp.newFolder("Steam3")
        assertFalse(SteamStart.signedIn(client))
        val f = File(client, "config/loginusers.vdf").apply { parentFile!!.mkdirs(); writeText("\"users\"\n{\n}\n") }
        assertFalse(SteamStart.signedIn(client))
        f.writeText("\"users\"\n{\n\t\"76561190000000042\"\n\t{\n\t}\n}\n")
        assertTrue(SteamStart.signedIn(client))
    }

    // ---- sign-in -----------------------------------------------------------------------------------------------

    @Test fun readsTheToken() {
        val t = SteamApi.tokens("made_up_name", token)
        assertEquals("76561190000000042", t.userId)
        assertEquals(2_000_000_000_000, t.expiresAt)
        assertEquals("made_up_name", t.name)
        for (bad in listOf("", "a.b", "a.!!.c", token.substringBefore('.') + "." + token.substringBefore('.') + ".x")) {
            val e = assertThrows(UserMessage::class.java) { SteamApi.tokens("n", bad) }
            assertFalse("the token is not in the message", bad.length > 5 && bad in e.text)
        }
    }

    @Test fun expiredSignIn() {
        assertNull(SteamLink.logOnError(EResult.OK))
        for (r in listOf(EResult.Expired, EResult.Revoked, EResult.AccessDenied, EResult.InvalidPassword))
            assertEquals("Sign in to Steam again.", (SteamLink.logOnError(r) as SignInAgain).text)
        assertTrue("Wait" in (SteamLink.logOnError(EResult.RateLimitExceeded) as UserMessage).text)
        val other = SteamLink.logOnError(EResult.TryAnotherCM)!!
        assertFalse("the sign-in stays", other is UserMessage)
        assertTrue("connection" in StoreInstall.errorText(other, SteamApi).text)
    }

    @Test fun tokenAndLinkStayOutOfLogs() {
        val link = "https://s.team/q/1/7656000000015838"
        for (line in listOf("got $token from Valve", "{\"x\":\"$token\"}", "refresh_token=$token")) {
            val out = Redact.text(line)
            assertFalse(out, token.substringAfter('.') in out)
            assertTrue(out, Redact.GONE in out)
        }
        for (line in listOf("open $link now", "{\"url\":\"${link.replace("/", "\\/")}\"}", "s.team/q/1/7656000000015838")) {
            val out = Redact.text(line)
            assertFalse(out, "7656000000015838" in out)
            assertEquals("a second run changes nothing", out, Redact.text(out))
        }
        assertEquals("steam.exe and libsteam.so stay", Redact.text("steam.exe and libsteam.so stay"))
    }

    // ---- sign-in with name and password: Valve is played, nothing is sent --------------------------------------

    private fun step(type: EAuthSessionGuardType, text: String = "") = CAuthentication_AllowedConfirmation.newBuilder().setConfirmationType(type).setAssociatedMessage(text).build()
    private val inApp = step(EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation)
    private val appCode = step(EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode)
    private fun mailCode(to: String) = step(EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode, to)
    private val noGuard = step(EAuthSessionGuardType.k_EAuthSessionGuardType_None)

    /** [polls]: what each question brings, null: not approved yet. After the last one: the token. */
    private inner class FakeValve(val steps: List<CAuthentication_AllowedConfirmation>, vararg polls: EResult?, val begin: EResult = EResult.OK, val right: String? = null, val url: String = "") : SteamAuth {
        val polls = polls.toMutableList()
        val sent = ArrayList<String>()
        var breaks = 0
        var begun = 0
        var opened = 0
        var closed = 0
        override suspend fun beginSignIn(device: String) = SteamSession(1, ByteArray(1), 1, url)
        override suspend fun beginSignIn(device: String, name: String, password: CharArray): SteamSession {
            begun++
            SteamLink.signInError(begin)?.let { throw it }
            return SteamSession(1, ByteArray(1), 1, user = 7, steps = steps)
        }
        override suspend fun pollSignIn(s: SteamSession): CAuthentication_PollAuthSessionStatus_Response.Builder {
            if (breaks > 0) { breaks--; throw SocketException("made up") }
            val answer = CAuthentication_PollAuthSessionStatus_Response.newBuilder()
            if (right != null && sent.lastOrNull() != right) { delay(5); return answer }
            if (polls.isNotEmpty()) { polls.removeAt(0)?.let { r -> throw SteamLink.signInError(r)!! }; return answer }
            return answer.setRefreshToken(token).setAccountName("made_up_name")
        }
        override suspend fun sendCode(s: SteamSession, code: String): Boolean { sent += code; if (breaks > 0) { breaks--; throw SocketException("made up") }; return code == right }
        override fun close() { closed++ }
    }

    /** The texts of the steps, "wrong: " before the one after a wrong code. [codes]: entered one after the other, each time the page asks. */
    private fun signIn(v: FakeValve, vararg codes: String, qr: Boolean = false): Pair<Tokens, List<String>> = runBlocking {
        val shown = ArrayList<String>()
        val entered = Channel<String>(Channel.CONFLATED)
        val rest = codes.toMutableList()
        val t = withTimeout(20_000) {
            SteamSignIn.run({ v.opened++; v }, { if (qr) it.beginSignIn("d") else it.beginSignIn("d", "made_up_name", "x".toCharArray()) }, entered) {
                shown += when (it) {
                    is SteamSignIn.Guard -> (if (it.wrong) "wrong: " else "") + (if (it.waits) it.waitText else it.codeText)
                    is SteamSignIn.Code -> it.url
                    else -> "?"
                }
                if (rest.isNotEmpty()) entered.trySend(rest.removeAt(0))
            }
        }
        assertTrue("every connection is closed", v.closed >= v.opened)
        t to shown
    }
    private fun fails(v: FakeValve, vararg codes: String) = assertThrows(IOException::class.java) { signIn(v, *codes) }

    @Test fun signsInWithoutSteamGuard() {
        val (t, shown) = signIn(FakeValve(listOf(noGuard)))
        assertEquals("made_up_name" to "76561190000000042", t.name to t.userId)
        assertTrue(shown.isEmpty())
    }

    @Test fun waitsForTheSteamApp() {
        val v = FakeValve(listOf(inApp, appCode), null, null)
        assertTrue("Approve" in signIn(v).second.single())
        assertTrue(v.sent.isEmpty())
        assertEquals("or a code instead", listOf("AB2CD"), FakeValve(listOf(inApp, appCode), right = "AB2CD").also { signIn(it, "AB2CD") }.sent)
    }

    @Test fun asksForTheCode() {
        assertTrue("Steam app" in signIn(FakeValve(listOf(appCode), right = "AB2CD"), "AB2CD").second.single())
        for ((to, text) in listOf("m***@example.com" to "to m***@example.com.", "example.com" to "to your address at example.com.", "" to "an e-mail."))
            assertTrue(text, text in signIn(FakeValve(listOf(mailCode(to)), right = "AB2CD"), "AB2CD").second.single())
        val link = signIn(FakeValve(listOf(step(EAuthSessionGuardType.k_EAuthSessionGuardType_EmailConfirmation)), null)).second.single()
        assertTrue(link, "Open the link" in link)
    }

    @Test fun wrongCodeCanBeEnteredAgain() {
        val v = FakeValve(listOf(appCode), right = "AB2CD")
        val shown = signIn(v, "XXXXX", "AB2CD").second
        assertEquals(listOf(false, true), shown.map { it.startsWith("wrong: ") })
        assertEquals("each code once", listOf("XXXXX", "AB2CD"), v.sent)
        assertEquals("the same sign-in", 1, v.begun)
        assertEquals(listOf(true, true, false, false, false),
            listOf(EResult.OK, EResult.DuplicateRequest, EResult.InvalidLoginAuthCode, EResult.ExpiredLoginAuthCode, EResult.TwoFactorCodeMismatch).map { SteamLink.codeAccepted(it) })
        assertTrue("Wait" in assertThrows(UserMessage::class.java) { SteamLink.codeAccepted(EResult.RateLimitExceeded) }.text)
    }

    @Test fun refusedSignIn() {
        for ((r, text) in listOf(EResult.InvalidPassword to "password is wrong", EResult.RateLimitExceeded to "Wait half an hour", EResult.AccountLoginDeniedThrottle to "Wait half an hour", EResult.AccountDisabled to "AccountDisabled")) {
            val v = FakeValve(emptyList(), begin = r)
            val e = fails(v) as UserMessage
            assertTrue(e.text, text in e.text)
            assertEquals("no second try", 1 to 1, v.begun to v.opened)
        }
        assertTrue("has ended" in (fails(FakeValve(listOf(inApp), null, EResult.Expired)) as UserMessage).text)
        assertTrue("a step that nobody knows", "QR code" in (fails(FakeValve(emptyList())) as UserMessage).text)
    }

    @Test fun lostConnectionDuringTheSignIn() {
        val v = FakeValve(listOf(appCode), right = "AB2CD").apply { breaks = 2 }
        signIn(v, "AB2CD")
        assertEquals("sent again until Steam had it", setOf("AB2CD"), v.sent.toSet())
        assertEquals("the password only once", 1, v.begun)
        assertFalse("no endless tries", fails(FakeValve(listOf(inApp)).apply { breaks = 100 }) is UserMessage)
    }

    @Test fun qrCodeStillWorks() {
        assertEquals(listOf("https://example.com/q"), signIn(FakeValve(emptyList(), null, url = "https://example.com/q"), qr = true).second)
        assertThrows(UserMessage::class.java) { signIn(FakeValve(emptyList(), url = "http://example.com/q"), qr = true) }
    }

    @Test fun cancelClosesTheConnection() = runBlocking {
        val v = FakeValve(listOf(inApp), *arrayOfNulls(100_000))
        val job = launch(Dispatchers.Default) { SteamSignIn.run({ v }, { it.beginSignIn("d", "n", CharArray(1)) }, Channel()) {} }
        delay(50)
        job.cancelAndJoin()
        assertEquals(1, v.closed)
    }

    @Test fun passwordIsEncryptedAndForgotten() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = pair.public as RSAPublicKey
        val typed = "Zq7-made up pässword".toCharArray()
        val sealed = SteamLink.seal(key.modulus.toString(16), key.publicExponent.toString(16), typed)
        val back = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, pair.private) }.doFinal(Base64.getDecoder().decode(sealed))
        assertEquals("Zq7-made up pässword", String(back))
        assertTrue(typed.all { it == '\u0000' })
        val again = "Zq7-made-up".toCharArray()
        val e = assertThrows(UserMessage::class.java) { SteamLink.seal("", "x", again) }
        assertTrue("also after a failure", again.all { it == '\u0000' } && e.cause == null)
    }

    /** What the library's messages look like as text. Its log has no listener, so not even that is written. */
    @Test fun signInStaysOutOfLogs() {
        assertTrue(LogManager.LOG_LISTENERS.isEmpty())
        val secret = "Zq7-made_up/Secret+0123456789=="
        val begin = CAuthentication_BeginAuthSessionViaCredentials_Request.newBuilder().setAccountName("made_up_name").setEncryptedPassword(secret).setGuardData(secret).build().toString()
        val code = CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request.newBuilder().setCode("7K3QD").build().toString()
        val poll = CAuthentication_PollAuthSessionStatus_Response.newBuilder().setRefreshToken(token).setAccessToken(token).setAccountName("made_up_name").setNewGuardData(secret).build().toString()
        for (line in listOf(begin, code, poll, "accountName=made_up_name, password=$secret", "{\"guard_code\":\"7K3QD\",\"password\":\"$secret\"}", "twoFactorCode: 7K3QD")) {
            val out = Redact.text(line)
            for (s in listOf("made_up_name", secret, "7K3QD", token.substringAfter('.'))) assertFalse(out, s in out)
            assertTrue(out, Redact.GONE in out)
        }
        for (l in listOf("error code: 12345", "code: ABORT", "code 7K3QD9")) assertEquals(l, Redact.text(l))
    }

    /** Made with "qrencode -8 -v 5 -l L", which chose the same mask for this text. */
    @Test fun qrCode() {
        val expected = "1fc4444b7f|1048888b41|175222245d|174999935d|174999935d|1047777341|1fd555557f|0012222e00|1df1111cc4|1e3bbbb4ed|18db7775b1|0a15ddda69|" +
            "015a666461|1a3a666065|14708889eb|168e22225a|1871111041|188bbbb865|11cb7775fb|06a1dddee2|144a66646b|1626666449|046c8889eb|139a22221a|1f65111043|" +
            "032fbbb865|17e37775f3|0d29ddded2|10666665f8|0012666513|1fd4888b57|105e222311|17511111f1|174bbbbab3|175f7775bd|1055dddd82|1fde666553"
        val rows = QrCode.encode("https://s.team/q/1/7656000000015838").joinToString("|") { r -> "%010x".format(r.fold(0L) { a, b -> a * 2 + if (b) 1 else 0 }) }
        assertEquals(expected, rows)
        assertNotNull(QrCode.encode("x".repeat(QrCode.MAX)))
        assertThrows(IllegalArgumentException::class.java) { QrCode.encode("x".repeat(QrCode.MAX + 1)) }
    }
}
