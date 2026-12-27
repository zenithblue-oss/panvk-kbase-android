// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.DeflaterOutputStream

/** All names, numbers and addresses here are invented. */
class GogApiTest {
    init { englishTexts() }

    private val hash = "ab12" + "0".repeat(28)

    private fun zlib(b: ByteArray) = ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(b) } }.toByteArray()

    // ---- sign-in ----

    @Test fun signInAddress() {
        val url = GogApi.signInUrl("5tate")
        assertTrue(url, url.startsWith("https://auth.gog.com/auth?"))
        assertTrue(url, "redirect_uri=https%3A%2F%2Fembed.gog.com%2Fon_login_success%3Forigin%3Dclient&" in url)
        assertTrue(url, url.endsWith("&state=5tate"))
        assertFalse("the secret is not for the page", "secret" in url)
    }

    @Test fun loginCode() {
        val page = "${GogApi.SIGNED_IN}?origin=client"
        assertEquals("a-b_c", GogApi.loginCode("$page&code=a-b_c&state=s1", "s1"))
        assertEquals("a/b", GogApi.loginCode("$page&state=s1&code=a%2Fb#top", "s1"))
        assertNull("another state", GogApi.loginCode("$page&code=abc&state=s2", "s1"))
        assertNull("no state", GogApi.loginCode("$page&code=abc", "s1"))
        assertNull("no code", GogApi.loginCode("$page&state=s1", "s1"))
        assertNull("empty code", GogApi.loginCode("$page&state=s1&code=", "s1"))
        assertNull("damaged code", GogApi.loginCode("$page&state=s1&code=%zz", "s1"))
        assertNull("no query", GogApi.loginCode(GogApi.SIGNED_IN, "s1"))
    }

    @Test fun tokens() {
        val t = GogApi.parseTokens("""{"expires_in":3600,"access_token":"acc","refresh_token":"ref","user_id":"77","session_id":"1"}""", 1000)
        assertEquals(listOf<Any>("acc", "ref", "77", 3_601_000L), listOf<Any>(t.access, t.refresh, t.userId, t.expiresAt))
    }

    @Test fun errorsDoNotQuoteTheAnswer() {
        for (bad in listOf("made-up-token", """{"access_token":"made-up-token"}""",
            """{"access_token":"a","refresh_token":"b","user_id":"1","expires_in":"made-up-token"}""")) {
            val e = assertThrows(IOException::class.java) { GogApi.parseTokens(bad, 0) }
            assertFalse(e.toString(), "made-up-token" in e.toString())
            assertNull(e.cause)
        }
    }

    @Test fun unknownAnswersCanBeReadOut() {
        fun text(block: () -> Unit) = assertThrows(UserMessage::class.java) { block() }.text.substringAfter("this text: ")
        assertEquals("list of games: a web page", text { GogApi.parseGames("\n<html>made-up</html>") })
        assertEquals("list of games: empty", text { GogApi.parseGames("") })
        assertEquals("sign-in: no JSON, 7 characters", text { GogApi.parseTokens("made-up", 0) })
        assertEquals("download addresses: no urls; {links: list of 2 text}", text { GogApi.parseLinks("""{"links":["https://made-up.example.com","b"]}""") })
        assertEquals("download addresses: no server for format 2; {urls: list of 1 {supports_generation: list of 1 number}}",
            text { GogApi.parseLinks("""{"urls":[{"supports_generation":[1]}]}""") })
        val odd = JSONObject("""{"url_format":"{base_url}{path}{extra}","parameters":{"base_url":"https://made-up.example.com","path":"/made-up","token":"made-up","48123":null}}""")
        assertEquals("download address: uses base_url, path, extra; {parameters: {?: nothing, base_url: text, path: text, token: text}, url_format: text}",
            text { GogApi.partUrl(odd, hash) })
        assertEquals("download address: uses no names; {url: text}", text { GogApi.partUrl(JSONObject("""{"url":"https://made-up.example.com"}"""), hash) })
        assertEquals("download address: uses no names; {url: text}", text { GogApi.parseLinks("""{"urls":[{"url":"https://made-up.example.com"}]}""") })
        assertEquals("one usable server is enough", 1, GogApi.parseLinks(JSONObject().put("urls", JSONArray(listOf(odd, server("a")))).toString()).size)
        assertTrue("not endless", text { GogApi.parseRepo(JSONObject((1..500).associate { "field" + "x".repeat(it % 25) + it % 97 to 1 }).toString()) }.length < 700)
    }

    // ---- requests ----

    private class Answer(private val status: Int, private val body: ByteArray) : HttpURLConnection(URL("https://example.com/token?refresh_token=made-up")) {
        override fun getResponseCode(): Int = status
        override fun getInputStream(): InputStream = if (status == 200) ByteArrayInputStream(body) else throw FileNotFoundException(url.toString())
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
    }

    private fun read(status: Int, body: ByteArray, max: Int) = runBlocking { GogApi.read(Answer(status, body), "sign-in", max) }

    @Test fun answers() {
        val body = ByteArray(100_000) { it.toByte() }
        assertArrayEquals(body, read(200, body, body.size))
        assertThrows("too long", IOException::class.java) { read(200, body, body.size - 1) }
        val e = assertThrows(HttpFail::class.java) { read(403, body, 10) }
        assertEquals("only the code and the purpose", "HTTP 403: sign-in", e.message)
    }

    // ---- games and builds ----

    private fun page(pages: Int, vararg games: String) = """{"totalPages":$pages,"products":[${games.joinToString()}]}"""
    private fun game(id: Int, windows: Boolean = true, isGame: Boolean = true) =
        """{"id":$id,"title":"Game $id","isGame":$isGame,"worksOn":{"Windows":$windows,"Linux":true}}"""

    @Test fun games() {
        val (first, pages) = GogApi.parseGames(page(3, game(1), game(2, windows = false), game(3, isGame = false), """{"id":4,"title":"No systems","isGame":true}"""))
        assertEquals(3, pages)
        assertEquals(listOf("1" to "Game 1"), first.map { it.id to it.title })
        assertEquals(listOf("5", "6"), GogApi.parseGames(page(3, game(5), game(6))).first.map { it.id })
        assertTrue(GogApi.parseGames(page(0)).first.isEmpty())
        assertThrows(IOException::class.java) { GogApi.parseGames("<html>") }
    }

    private fun build(id: String, generation: Int = 2, branch: String = "null", public: Boolean = true) =
        """{"build_id":"$id","generation":$generation,"branch":$branch,"public":$public,"version_name":"v$id","link":"https://cdn.example.com/$id"}"""
    private fun builds(vararg b: String) = """{"items":[${b.joinToString()}]}"""

    @Test fun pickBuild() {
        val b = GogApi.pickBuild(builds(build("1", generation = 1), build("2", public = false), build("3", branch = "\"beta\""), build("4"), build("5")))!!
        assertEquals(listOf("4", "v4", "https://cdn.example.com/4"), listOf(b.id, b.version, b.link))
        assertNull("only the old format", GogApi.pickBuild(builds(build("1", generation = 1))))
        assertNull(GogApi.pickBuild(builds()))
    }

    // ---- depots and files ----

    private fun depot(name: String, languages: String, bits: String? = null, product: String = "10") =
        """{"productId":"$product","manifest":"$name","languages":[$languages]${if (bits == null) "" else ",\"osBitness\":[$bits]"}}"""
    private fun picked(language: String, vararg depots: String) =
        GogApi.pickDepots(GogApi.parseRepo("""{"baseProductId":"10","dependencies":["RUNTIME1"],"depots":[${depots.joinToString()}]}"""), language).map { it.manifest }

    @Test fun languages() {
        val all = arrayOf(depot("all", "\"*\""), depot("de", "\"de-DE\""), depot("en", "\"en-US\""), depot("es", "\"es-ES\""), depot("mx", "\"es-MX\""))
        assertEquals(listOf("all", "de"), picked("de", *all))
        assertEquals(listOf("all", "de"), picked("de-AT", *all))
        assertEquals("the exact one, not both", listOf("all", "mx"), picked("es-MX", *all))
        assertEquals("one of two", listOf("all", "es"), picked("es", *all))
        assertEquals("English if the game does not have it", listOf("all", "en"), picked("fr-FR", *all))
        assertEquals("the first one without English", listOf("pl"), picked("fr", depot("pl", "\"pl-PL\""), depot("ru", "\"ru-RU\"")))
        assertEquals(listOf("a", "b"), picked("fr", depot("a", "\"*\",\"en\""), depot("b", "\"*\"")))
    }

    @Test fun depotsOfOtherSystemsAndProducts() {
        assertEquals(listOf("both", "64", "none"), picked("en", depot("32", "\"*\"", "\"32\""), depot("both", "\"*\"", "\"32\",\"64\""),
            depot("64", "\"*\"", "\"64\""), depot("none", "\"*\"", ""), depot("dlc", "\"*\"", product = "11")))
    }

    @Test fun repo() {
        assertEquals(listOf("RUNTIME1"), GogApi.parseRepo("""{"baseProductId":"10","dependencies":["RUNTIME1"],"depots":[]}""").dependencies)
        assertTrue(GogApi.parseRepo("""{"baseProductId":10,"depots":[]}""").dependencies.isEmpty())
    }

    private val chunk = """{"compressedMd5":"$hash","compressedSize":5,"md5":"m","size":9}"""
    private fun items(vararg i: String) = """{"depot":{"items":[${i.joinToString()}]},"version":2}"""

    @Test fun files() {
        val f = GogApi.parseFiles(items(
            """{"type":"DepotDirectory","path":"empty\\folder"}""",
            """{"type":"DepotFile","path":"bin\\game.exe","chunks":[$chunk,$chunk],"flags":["executable"]}""",
            """{"type":"DepotFile","path":"setup.exe","chunks":[$chunk],"flags":["support","executable"]}""",
            """{"type":"DepotFile","path":"zero.txt","chunks":[]}"""
        ))
        assertEquals(listOf("empty\\folder"), f.folders)
        assertEquals(listOf("bin\\game.exe" to 2, "zero.txt" to 0), f.files.map { it.path to it.chunks.size })
        val c = f.files[0].chunks[0]
        assertEquals(listOf<Any>(hash, 5L, "m", 9L), listOf<Any>(c.id, c.packedSize, c.md5!!, c.size))
        val e = assertThrows(UserMessage::class.java) { GogApi.parseFiles(items("""{"type":"DepotLink","path":"a","target":"b"}""")) }
        assertTrue(e.text, "not supported yet" in e.text)
    }

    // ---- addresses of the parts ----

    private fun server(name: String, format: String = "{base_url}/token=nva={expires_at}~token={token}{path}") = JSONObject()
        .put("url_format", format)
        .put("parameters", JSONObject().put("base_url", "https://$name.example.com").put("expires_at", 17).put("token", "t{path}").put("path", "/store/10"))

    @Test fun partAddress() {
        assertEquals("https://a.example.com/token=nva=17~token=t{path}/store/10/ab/12/$hash", GogApi.partUrl(server("a"), hash))
        assertEquals("https://a.example.com/store/10/ab/12/$hash?t=17", GogApi.partUrl(server("a", "{base_url}{path}?t={expires_at}"), hash))
        assertThrows("an unknown name", IOException::class.java) { GogApi.partUrl(server("a", "{base_url}{other}"), hash) }
        for (bad in listOf("../../../x", "", hash.uppercase(), "$hash/x")) assertThrows(bad, IOException::class.java) { GogApi.partUrl(server("a"), bad) }
    }

    @Test fun serversOfFormat2() {
        fun s(name: String, generations: String?) = server(name).also { if (generations != null) it.put("supports_generation", JSONArray(generations)) }
        val json = JSONObject().put("urls", JSONArray(listOf(s("old", "[1]"), s("both", "[1,2]"), s("new", "[2]"), s("unknown", null)))).toString()
        assertEquals(listOf("both", "new", "unknown"),
            GogApi.parseLinks(json).map { it.getJSONObject("parameters").getString("base_url").substringAfter("//").substringBefore('.') })
    }

    /** Loads the same part again and again; [answer] gets the server and the number of the signature. */
    private class Load(val servers: List<String>, val answer: (server: String, signature: Int) -> Unit) {
        val asked = ArrayList<String>()
        var signatures = 0
        val links = GogLinks(
            ask = { signatures++; servers.map { JSONObject().put("url_format", "$it-$signatures{path}").put("parameters", JSONObject().put("path", "")) } },
            load = { url, _ -> asked += url.substringBefore('/'); answer(url.substringBefore('-'), signatures); ByteArray(1) }
        )
        fun part() = runBlocking { runCatching { links.part(StoreChunk("ab12" + "0".repeat(28), 1, "", 1)) } }
    }

    @Test fun nextServerAfterTwoFailures() {
        val l = Load(listOf("a", "b")) { s, _ -> if (s == "a") throw IOException("no connection") }
        assertEquals(listOf(true, true, false, false), List(4) { l.part().isFailure })
        assertEquals(listOf("a-1", "a-1", "b-1", "b-1"), l.asked)
        assertEquals("asked once", 1, l.signatures)
    }

    @Test fun newSignature() {
        val l = Load(listOf("a", "b")) { _, n -> if (n == 1) throw HttpFail(403, "part") }
        assertTrue(l.part().isSuccess)
        assertEquals("the same part again, with a new address", listOf("a-1", "a-2"), l.asked)
        val never = Load(listOf("a", "b")) { s, _ -> if (s == "a") throw HttpFail(403, "part") }
        assertEquals("also a server that refuses every signature gives way", listOf(true, true, false), List(3) { never.part().isFailure })
        assertTrue(Load(emptyList()) { _, _ -> }.part().exceptionOrNull() is IOException)
    }

    // ---- packed answers and the start entry ----

    @Test fun unzlib() {
        val json = "{\"a\":\"${"x".repeat(200_000)}\"}".toByteArray()
        val packed = zlib(json)
        assertArrayEquals(json, GogApi.unzlib(packed, json.size))
        assertArrayEquals("plain JSON", json, GogApi.unzlib(json, json.size))
        assertThrows("too long", IOException::class.java) { GogApi.unzlib(packed, json.size - 1) }
        assertThrows("cut off", IOException::class.java) { GogApi.unzlib(packed.copyOf(20), json.size) }
        packed[packed.size - 1] = (packed.last() + 1).toByte() // the checksum
        assertThrows("damaged", IOException::class.java) { GogApi.unzlib(packed, json.size) }
    }

    @Test fun playTasks() {
        fun task(path: String, more: String = "") = """{"type":"FileTask","path":"$path"$more}"""
        val web = """{"type":"URLTask","link":"https://example.com","isPrimary":true}"""
        fun of(vararg t: String) = GogApi.playTask("""{"gameId":"10","playTasks":[${t.joinToString()}]}""")
        val t = of(web, task("a.exe"), task("bin\\\\b.exe", ",\"isPrimary\":true,\"arguments\":\"-x 1\",\"workingDir\":\"bin\""))!!
        assertEquals(listOf("bin\\b.exe", "-x 1", "bin"), listOf(t.path, t.arguments, t.workingDir))
        assertEquals("the first one without a primary entry", "a.exe", of(web, task("a.exe"), task("b.exe"))!!.path)
        assertEquals("", of(task("a.exe"))!!.arguments)
        assertNull(of(web))
        assertNull(of())
        assertNull("an old info file", GogApi.playTask("{\"gameId\":\"10\"}"))
        assertNull(GogApi.playTask("not JSON"))
        assertEquals("byte order mark", "a.exe", GogApi.playTask("\uFEFF{\"playTasks\":[${task("a.exe")}]}")!!.path)
    }
}
