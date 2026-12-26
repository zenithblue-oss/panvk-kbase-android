// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.zip.DataFormatException
import java.util.zip.Inflater

class GogBuild(val id: String, val version: String, val link: String)
class GogRepo(val baseId: String, val depots: List<GogDepot>, val dependencies: List<String>)
class GogDepot(val productId: String, val manifest: String, val languages: List<String>, val bits: List<String>)
class PlayTask(val path: String, val arguments: String, val workingDir: String)

/** An answer other than 200. The text never has the address: the address of a token request holds the secrets. */
class HttpFail(val code: Int, what: String) : IOException("HTTP $code: $what")

/**
 * The part of GOG's interface that is needed to list and load owned games. Source: the unofficial documentation at
 * https://gogapidocs.readthedocs.io. GOG can change it at any time.
 */
object GogApi : StoreApi {
    const val STORE = "gog"
    override val id get() = STORE
    override val label get() = "GOG"
    override val signInPage get() = GogSignInActivity::class.java
    /** GOG's page after the sign-in; the address has the one-time code. */
    const val SIGNED_IN = "https://embed.gog.com/on_login_success"
    // GOG Galaxy's own values, public in the documentation above. GOG offers no way to register other programs.
    private const val CLIENT_ID = "46899977096215655"
    private const val CLIENT_SECRET = "9d85c43b1482497dbbce61f6e4aa173a433796eeae2ca8c5f6129f2dc4de46d9"
    private const val REDIRECT = "$SIGNED_IN?origin=client"
    private const val CONTENT = "https://content-system.gog.com/products"
    private const val META = "https://gog-cdn-fastly.gog.com/content-system/v2/meta"
    private const val MAX = 64 shl 20 // bytes of one answer
    private const val OLD_FORMAT = "This game uses an older GOG format that PanPlay does not support yet. " +
        "You can download the offline installer from gog.com and start it with Add game."
    private val HASH = Regex("[0-9a-f]{32}")
    private val ID = Regex("[0-9]+")
    private val PLACEHOLDER = Regex("""\{(\w+)\}""")
    private val FIELD = Regex("[A-Za-z_]{1,30}[0-9]{0,2}")
    /** The two texts for a missing field: Android's JSON, and the one of the unit tests. */
    private val MISSING = Regex("""^No value for (\w+)$|^JSONObject\["(\w+)"\] not found""")

    private val session = StoreSession(this) { requestTokens("refresh_token", "refresh_token" to it) }

    // ---- sign-in -----------------------------------------------------------------------------------------------

    fun signInUrl(state: String) = "https://auth.gog.com/auth?" + query(
        "client_id" to CLIENT_ID, "redirect_uri" to REDIRECT, "response_type" to "code", "layout" to "client2", "state" to state
    )

    /** The one-time code in the address of GOG's last page. Null if it is missing, or if the page does not belong to our request. */
    fun loginCode(url: String, state: String): String? {
        val q = url.substringAfter('?', "").substringBefore('#').split('&')
            .associate { it.substringBefore('=') to it.substringAfter('=', "") }
        return if (q["state"] != state) null else q["code"]?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.ifEmpty { null }
    }

    suspend fun signIn(ctx: Context, code: String) =
        session.signIn(ctx) { requestTokens("authorization_code", "code" to code, "redirect_uri" to REDIRECT) }

    override suspend fun signOut(ctx: Context) = session.signOut(ctx)

    private suspend fun requestTokens(type: String, vararg more: Pair<String, String>): Tokens {
        val q = query("client_id" to CLIENT_ID, "client_secret" to CLIENT_SECRET, "grant_type" to type, *more)
        return parseTokens(String(get("https://auth.gog.com/token?$q", "sign-in", secret = true)), System.currentTimeMillis())
    }

    // ---- requests ----------------------------------------------------------------------------------------------

    override suspend fun games(ctx: Context): List<StoreTitle> {
        val all = ArrayList<StoreTitle>()
        var page = 1
        do {
            val (games, pages) = parseGames(signed(ctx, "https://embed.gog.com/account/getFilteredProducts?mediaType=1&page=$page", "list of games"))
            all += games
        } while (page++ < pages)
        return all.distinctBy { it.id }
    }

    override suspend fun newest(ctx: Context, game: StoreTitle, language: String): StoreGame = build(ctx, game.id).let {
        StoreGame(STORE, game.id, game.title, it.id, it.version, it.link, language, false, emptyList())
    }

    override suspend fun content(ctx: Context, game: StoreGame): StoreContent =
        files(game.link, game.language).let { (repo, files) -> StoreContent(files, repo.dependencies) }

    private suspend fun build(ctx: Context, id: String): GogBuild =
        pickBuild(signed(ctx, "$CONTENT/${digits(id)}/os/windows/builds?generation=2", "list of builds")) ?: throw UserMessage(OLD_FORMAT)

    /** [language]: a tag like "de" or "pt-BR". */
    private suspend fun files(link: String, language: String): Pair<GogRepo, StoreFiles> {
        val repo = parseRepo(json(link, "build"))
        val lists = pickDepots(repo, language).map { parseFiles(json("$META/${hashPath(it.manifest)}", "list of files")) }
        return repo to StoreFiles(lists.flatMap { it.files }, lists.flatMap { it.folders })
    }

    override fun parts(ctx: Context, game: StoreGame): suspend (StoreChunk) -> ByteArray {
        val links = GogLinks(
            ask = { parseLinks(signed(ctx, "$CONTENT/${digits(game.id)}/secure_link?generation=2&_version=2&path=/", "download addresses")) },
            load = { url, max -> get(url, "part of the game", max = max) }
        )
        return { links.part(it) }
    }

    private suspend fun json(url: String, what: String) = String(unzlib(get(url, what), MAX))

    private suspend fun signed(ctx: Context, url: String, what: String): String = session.signed(ctx) { String(get(url, what, it)) }

    /** [secret]: the address itself holds secrets. Then, and with a [token], a redirect is an error. */
    private suspend fun get(url: String, what: String, token: String? = null, secret: Boolean = false, max: Int = MAX): ByteArray =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://")) throw IOException("Not a safe address: $what")
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = token == null && !secret
            c.setRequestProperty("User-Agent", "PanPlay")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            // A blocked read does not see a cancel: this closes the connection under it, as in EpicApi.
            val watch = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { c.disconnect() } }
            try { read(c, what, max) } catch (e: IOException) { ensureActive(); throw e } finally { watch.cancel() }
        }

    /** The code first: getInputStream() throws an exception that has the whole address. */
    internal suspend fun read(c: HttpURLConnection, what: String, max: Int): ByteArray {
        val code = c.responseCode
        if (code != 200) throw HttpFail(code, what)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 shl 10)
        c.inputStream.use { s ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = s.read(buf)
                if (n < 0) break
                if (out.size() + n > max) throw IOException("The answer is too long: $what")
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    // ---- pure functions ----------------------------------------------------------------------------------------

    internal fun query(vararg p: Pair<String, String>) = p.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }

    private fun digits(id: String) = id.also { require(ID.matches(it)) { "Not a product number" } }

    /** "/aa/bb/aabb…" without the first slash. */
    private fun hashPath(hash: String): String {
        if (!HASH.matches(hash)) throw IOException("GOG sent a wrong file name")
        return "${hash.take(2)}/${hash.substring(2, 4)}/$hash"
    }

    /**
     * Android's JSONException quotes the text that it could not read, and that can be a token: never pass it on. The user can
     * read the error to us, so it tells the form of the answer: names of fields and kinds of values, never a value.
     */
    internal inline fun <T> parse(what: String, json: String, who: String = "GOG", block: (JSONObject) -> T): T {
        val j = try { JSONObject(json) } catch (_: JSONException) {
            throw unknown(what, if (json.isBlank()) "empty" else if (json.trimStart().startsWith("<")) "a web page" else "no JSON, ${json.length} characters", who)
        }
        return try { block(j) } catch (e: JSONException) {
            val field = MISSING.find(e.message.orEmpty())?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
            throw unknown(what, (if (field == null) "" else "no ${name(field)}; ") + form(j), who)
        }
    }

    internal fun unknown(what: String, form: String, who: String = "GOG") = UserMessage("$who sent an answer that PanPlay does not know. Please send us this text: $what: ${form.take(600)}")

    /** A field name as it is, but nothing that could be a number, an address or an account. */
    private fun name(key: String) = if (FIELD.matches(key)) key else "?"

    internal fun form(v: Any?, depth: Int = 0): String = when (v) {
        is JSONObject -> if (depth > 3) "{…}" else v.keys().asSequence().toList().sorted().joinToString(prefix = "{", postfix = "}") { "${name(it)}: ${form(v.opt(it), depth + 1)}" }
        is JSONArray -> "list of ${v.length()}" + if (v.length() == 0) "" else " " + form(v.opt(0), depth + 1)
        is String -> if (v.isEmpty()) "empty text" else "text"
        is Number -> "number"
        is Boolean -> "yes/no"
        else -> "nothing"
    }

    internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { get(it).toString() }

    internal fun parseTokens(json: String, now: Long): Tokens = parse("sign-in", json) { j ->
        Tokens(j.getString("access_token"), j.getString("refresh_token"), now + j.getLong("expires_in") * 1000, j.get("user_id").toString())
    }

    /** The Windows games of one page, and the number of pages. */
    /** GOG sends "//host/hash" and has many sizes of each image: this one is 639 x 361. */
    private fun cover(image: String) = if (image.startsWith("//")) "https:${image}_product_card_v2_mobile_slider_639.jpg" else ""

    internal fun parseGames(json: String): Pair<List<StoreTitle>, Int> = parse("list of games", json) { j ->
        j.getJSONArray("products").objects()
            .filter { it.optBoolean("isGame") && it.optJSONObject("worksOn")?.optBoolean("Windows") == true }
            .map { StoreTitle(it.get("id").toString(), it.getString("title"), image = cover(it.optString("image"))) } to j.optInt("totalPages", 1)
    }

    internal fun pickBuild(json: String): GogBuild? = parse("list of builds", json) { j ->
        j.getJSONArray("items").objects()
            .firstOrNull { it.optInt("generation") == 2 && it.optBoolean("public") && (it.isNull("branch") || it.optString("branch").isEmpty()) }
            ?.let { GogBuild(it.get("build_id").toString(), it.optString("version_name"), it.getString("link")) }
    }

    internal fun parseRepo(json: String): GogRepo = parse("build", json) { j ->
        GogRepo(
            j.get("baseProductId").toString(),
            j.getJSONArray("depots").objects().map {
                GogDepot(it.get("productId").toString(), it.getString("manifest"), it.optJSONArray("languages").strings(), it.optJSONArray("osBitness").strings())
            },
            j.optJSONArray("dependencies").strings()
        )
    }

    /**
     * The depots of the game itself, without DLC, in one language: [language], else its first part ("en" is "en-US"), else
     * English, else the first one. Only one tag, because es-ES and es-MX hold the same files.
     */
    internal fun pickDepots(r: GogRepo, language: String): List<GogDepot> {
        val own = r.depots.filter { it.productId == r.baseId && (it.bits.isEmpty() || "64" in it.bits) }
        val tags = own.flatMap { it.languages }.filter { it != "*" }.distinct()
        fun first(l: String) = l.substringBefore('-').lowercase()
        val tag = tags.firstOrNull { it.equals(language, true) } ?: tags.firstOrNull { first(it) == first(language) }
            ?: tags.firstOrNull { first(it) == "en" } ?: tags.firstOrNull()
        return own.filter { "*" in it.languages || tag in it.languages }
    }

    internal fun parseFiles(json: String): StoreFiles = parse("list of files", json) { j ->
        val files = ArrayList<StoreFile>()
        val folders = ArrayList<String>()
        for (i in j.getJSONObject("depot").getJSONArray("items").objects()) when (i.getString("type")) {
            "DepotFile" -> if ("support" !in i.optJSONArray("flags").strings()) // those belong to GOG's own installer
                files += StoreFile(i.getString("path"), i.getJSONArray("chunks").objects().map {
                    StoreChunk(it.getString("compressedMd5"), it.getLong("compressedSize"), it.getString("md5"), it.getLong("size"))
                })
            "DepotDirectory" -> folders += i.getString("path")
            // DepotLink, or something new: a game without it would be incomplete.
            else -> throw UserMessage("This game has a kind of file that is not supported yet.")
        }
        StoreFiles(files, folders)
    }

    /**
     * The servers for format 2 whose addresses PanPlay can build, in GOG's order: the documentation does not say which end of
     * "priority" is the better one.
     */
    internal fun parseLinks(json: String): List<JSONObject> = parse("download addresses", json) { j ->
        val all = j.getJSONArray("urls").objects().filter { val g = it.optJSONArray("supports_generation"); g == null || "2" in g.strings() }
        if (all.isEmpty()) throw unknown("download addresses", "no server for format 2; ${form(j)}")
        all.filter { wanted(it) != null }.ifEmpty { throw unknownAddress(all[0]) }
    }

    private fun names(endpoint: JSONObject) = PLACEHOLDER.findAll(endpoint.optString("url_format")).map { it.groupValues[1] }.toList()

    /** The values for the address, or null if the path or one of them is missing. */
    private fun wanted(endpoint: JSONObject): JSONObject? {
        val names = names(endpoint)
        return endpoint.optJSONObject("parameters")?.takeIf { p -> "path" in names && names.none { p.isNull(it) } }
    }

    private fun unknownAddress(endpoint: JSONObject) =
        unknown("download address", "uses ${names(endpoint).joinToString { name(it) }.ifEmpty { "no names" }}; ${form(endpoint)}")

    internal fun partUrl(endpoint: JSONObject, compressedMd5: String): String {
        val p = wanted(endpoint) ?: throw unknownAddress(endpoint)
        return PLACEHOLDER.replace(endpoint.getString("url_format")) { m ->
            val name = m.groupValues[1]
            p.get(name).toString() + if (name == "path") "/" + hashPath(compressedMd5) else ""
        }
    }

    /** Unpacks [data] to at most [max] bytes. JSON that is not packed is returned as it is. */
    internal fun unzlib(data: ByteArray, max: Int): ByteArray {
        if (data.isEmpty() || data[0] != 0x78.toByte()) return data
        val inf = Inflater()
        try {
            inf.setInput(data)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 shl 10)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && !inf.finished()) throw IOException("GOG sent a damaged answer")
                if (out.size() + n > max) throw IOException("The answer is too long")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } catch (_: DataFormatException) { throw IOException("GOG sent a damaged answer") }
        finally { inf.end() }
    }

    override fun playTask(dir: File, id: String): PlayTask? =
        StoreInstall.find(dir, "goggame-$id.info")?.let { try { playTask(it.readText()) } catch (_: IOException) { null } }

    /** The start entry of goggame-<id>.info, or null if there is none that starts a file. */
    internal fun playTask(infoJson: String): PlayTask? = try {
        val tasks = JSONObject(infoJson.removePrefix("\uFEFF")).optJSONArray("playTasks").objects()
            .filter { it.optString("type") == "FileTask" && it.optString("path").isNotEmpty() }
        (tasks.firstOrNull { it.optBoolean("isPrimary") } ?: tasks.firstOrNull())
            ?.let { PlayTask(it.getString("path"), it.optString("arguments"), it.optString("workingDir")) }
    } catch (_: JSONException) { null }
}

/** The signed addresses of one game, for several parts at the same time. [ask] gets new ones, [load] one address. */
internal class GogLinks(private val ask: suspend () -> List<JSONObject>, private val load: suspend (url: String, max: Int) -> ByteArray) {
    private val lock = Mutex()
    private var servers = emptyList<JSONObject>()
    private var at = 0
    private var fails = 0

    /** The present server. [refused]: its signature is no longer valid. */
    private suspend fun server(refused: JSONObject? = null): JSONObject = lock.withLock {
        if (servers.isEmpty() || servers[at] === refused) {
            servers = ask().ifEmpty { throw IOException("GOG sent no download address") }
            at %= servers.size
        }
        servers[at]
    }

    /** After two failures the next server gets its turn. Another part may have changed it already. */
    private suspend fun failed(s: JSONObject) = lock.withLock {
        if (servers[at] === s && ++fails >= 2) { at = (at + 1) % servers.size; fails = 0 }
    }

    suspend fun part(c: StoreChunk): ByteArray {
        val max = c.packedSize.coerceIn(0, 64L shl 20).toInt()
        val s = server()
        try { return load(GogApi.partUrl(s, c.id), max) } catch (e: IOException) {
            if (e !is HttpFail || e.code != 401 && e.code != 403) { failed(s); throw e }
        }
        val fresh = server(refused = s)
        try { return load(GogApi.partUrl(fresh, c.id), max) } catch (e: IOException) { failed(fresh); throw e }
    }
}
