// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import dev.zenithblue.panvklauncher.GogApi.objects
import dev.zenithblue.panvklauncher.GogApi.parse
import dev.zenithblue.panvklauncher.GogApi.query
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64

/** One owned program of the account: [app] is its name at Epic, [item] its entry in the catalog. */
class EpicAsset(val app: String, val namespace: String, val item: String)
/** The newest build. [hash]: SHA-1 of its file list. [lists]: addresses of the file list with their query, one for each server. */
class EpicBuild(val hash: String, val version: String, val lists: List<Pair<String, String>>)

/**
 * The part of Epic's interface that is needed to list and load owned games. Epic has no public documentation for it. Source of
 * the facts: the MIT-licensed egs-api, https://docs.rs/egs-api. Epic can change it at any time.
 *
 * shortcut: PanPlay does not give a game the one-time sign-in code that Epic's launcher puts on the command line, because the
 * command line is written to our log and shown on the screen. [NEEDS_SIGN_IN] tells the user. Add the code when it can reach the
 * game without our command line.
 */
object EpicApi : StoreApi {
    const val STORE = "epic"
    override val id get() = STORE
    override val label get() = "Epic"
    override val signInPage get() = EpicSignInActivity::class.java
    override val ahead get() = 14 // parts of 1 MiB or less, GOG has 10 MiB

    /** Epic's page after the sign-in: a JSON text with the one-time code. */
    const val SIGNED_IN = "https://www.epicgames.com/id/api/redirect"
    // The values of Epic's launcher, public in the source above. Epic offers no way to register other programs for this.
    private const val CLIENT_ID = "34a02cf8f4414e29b15921876da36f9a"
    private const val CLIENT_SECRET = "daafbccc737745039dffe53d94fc76cf"
    private const val ACCOUNT = "https://account-public-service-prod03.ol.epicgames.com/account/api/oauth/token"
    private const val ASSETS = "https://launcher-public-service-prod06.ol.epicgames.com/launcher/api/public/assets"
    private const val CATALOG = "https://catalog-public-service-prod06.ol.epicgames.com/catalog/api/shared/namespace"
    private const val MAX = 64 shl 20 // bytes of one answer
    internal const val NEEDS_SIGN_IN = "Epic's launcher signs this game in at every start. PanPlay cannot do that yet, so the game may " +
        "refuse to start or run without its online functions."
    private val CODE = Regex(""""authorizationCode"\s*:\s*"([A-Za-z0-9_\-]{16,128})"""")
    /** Kinds of images in the catalog, the best one for a wide card first. */
    private val COVERS = listOf("DieselGameBox", "DieselStoreFrontWide", "OfferImageWide", "DieselGameBoxTall", "OfferImageTall", "Thumbnail")
    private val NAME = Regex("[A-Za-z0-9_][A-Za-z0-9_.\\-]{0,99}")

    private val session = StoreSession(this) { requestTokens("refresh_token", "refresh_token" to it) }

    // ---- sign-in -----------------------------------------------------------------------------------------------

    fun signInUrl() = "https://www.epicgames.com/id/login?" + query("redirectUrl" to "$SIGNED_IN?" + query("clientId" to CLIENT_ID, "responseType" to "code"))

    /** The one-time code in the text of Epic's last page, or null. */
    fun loginCode(page: String): String? = CODE.find(page)?.groupValues?.get(1)

    suspend fun signIn(ctx: Context, code: String) = session.signIn(ctx) { requestTokens("authorization_code", "code" to code) }

    override suspend fun signOut(ctx: Context) = session.signOut(ctx)

    private suspend fun requestTokens(type: String, value: Pair<String, String>): Tokens {
        val basic = "Basic " + Base64.getEncoder().encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray())
        val answer = request(ACCOUNT, "sign-in", basic, form = query("grant_type" to type, value, "token_type" to "eg1"))
        return parseTokens(String(answer), System.currentTimeMillis())
    }

    // ---- requests ----------------------------------------------------------------------------------------------

    /** With [auth] a redirect is an error. The connection stays open for the next part: a new one for each MiB would be slow. */
    private suspend fun request(url: String, what: String, auth: String? = null, form: String? = null, max: Int = MAX): ByteArray =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://")) throw IOException("Not a safe address: $what")
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = auth == null
            c.setRequestProperty("User-Agent", "PanPlay")
            if (auth != null) c.setRequestProperty("Authorization", auth)
            try {
                if (form != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(form.toByteArray()) }
                }
                GogApi.read(c, what, max)
            } catch (t: Throwable) { c.disconnect(); throw t }
        }

    private suspend fun signed(ctx: Context, url: String, what: String): String = session.signed(ctx) { String(request(url, what, "Bearer $it")) }

    /** Two steps: the names of the programs that the account owns, then their titles from the catalog. */
    override suspend fun games(ctx: Context): List<StoreTitle> = coroutineScope {
        val limit = Semaphore(8)
        parseAssets(signed(ctx, "$ASSETS/Windows?label=Live", "list of games")).groupBy { it.namespace }.flatMap { (space, all) ->
            all.chunked(25).map { some ->
                async {
                    limit.withPermit {
                        val ids = some.map { "id" to it.item }.distinct().toTypedArray()
                        val url = "$CATALOG/$space/bulk/items?" + query(*ids, "includeMainGameDetails" to "true", "country" to "US", "locale" to "en-US")
                        parseTitles(signed(ctx, url, "game titles"), some)
                    }
                }
            }
        }.awaitAll().flatten().distinctBy { it.id }.sortedBy { it.title.lowercase() }
    }

    private suspend fun build(ctx: Context, item: String, app: String): EpicBuild {
        val (space, entry) = item.split('/').also { if (it.size != 2 || !it.all(NAME::matches) || !NAME.matches(app)) throw IOException("Not a game of Epic") }
        return parseBuild(signed(ctx, "$ASSETS/v2/platform/Windows/namespace/$space/catalogItem/$entry/app/$app/label/Live", "build"))
    }

    override suspend fun newest(ctx: Context, game: StoreTitle, language: String): StoreGame = build(ctx, game.item, game.id).let {
        StoreGame(STORE, game.id, game.title, it.hash, it.version, game.item, language, false, emptyList(), game.note)
    }

    /** Epic only gives the newest file list: the one of a started game is kept in its folder. */
    override suspend fun content(ctx: Context, game: StoreGame): StoreContent {
        val data = withContext(Dispatchers.IO) { saved(StoreInstall.root(ctx, STORE, game.id))?.takeIf { sha1(it) == game.buildId } } ?: run {
            val b = build(ctx, game.link, game.id)
            if (b.hash != game.buildId) throw UserMessage("Epic has a newer version of this game. Delete this one and install the game again.")
            fileList(b)
        }
        val m = withContext(Dispatchers.Default) { EpicManifest.parse(data) }
        return StoreContent(StoreFiles(m.files, emptyList()), listOf(m.prerequisite).filter { it.isNotEmpty() }, data)
    }

    private suspend fun fileList(b: EpicBuild): ByteArray {
        var error = IOException("Epic sent no address")
        for ((address, query) in b.lists) try {
            return request(address + query, "list of files").also { if (sha1(it) != b.hash) throw DamagedPart() }
        } catch (e: IOException) { error = e } // the next server
        throw error
    }

    override fun parts(ctx: Context, game: StoreGame): suspend (StoreChunk) -> ByteArray {
        val parts = EpicParts(
            ask = { servers(build(ctx, game.link, game.id)) },
            load = { url, max -> request(url, "part of the game", max = max) }
        )
        return { parts.part(it as EpicPart) }
    }

    private fun saved(dir: File): ByteArray? = try { File(dir, StoreInstall.LIST).readBytes() } catch (_: IOException) { null }

    override fun playTask(dir: File, id: String): PlayTask? = saved(dir)?.let { data ->
        try { EpicManifest.parse(data) } catch (_: IOException) { null }?.takeIf { it.exe.isNotEmpty() }?.let { PlayTask(it.exe, it.arguments, "") }
    }

    // ---- pure functions ----------------------------------------------------------------------------------------

    private fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

    internal fun parseTokens(json: String, now: Long): Tokens = parse("sign-in", json, "Epic") { j ->
        Tokens(j.getString("access_token"), j.getString("refresh_token"), now + j.getLong("expires_in") * 1000, j.getString("account_id"))
    }

    /** Without the parts of the Unreal Engine, and without names that cannot be a folder or an address. */
    internal fun parseAssets(json: String): List<EpicAsset> = parse("list of games", "{\"list\":$json}", "Epic") { j ->
        j.getJSONArray("list").objects().map { EpicAsset(it.getString("appName"), it.getString("namespace"), it.getString("catalogItemId")) }
            .filter { it.namespace != "ue" && NAME.matches(it.app) && NAME.matches(it.namespace) && NAME.matches(it.item) }
    }

    /** The games among [assets], without DLC. A program that the catalog does not know keeps its short name. */
    internal fun parseTitles(json: String, assets: List<EpicAsset>): List<StoreTitle> = parse("game titles", json, "Epic") { j ->
        assets.mapNotNull { a ->
            val i = j.optJSONObject(a.item) ?: JSONObject()
            val kinds = i.optJSONArray("categories").objects().map { it.optString("path") }
            if (i.optJSONObject("mainGameItem") != null || kinds.any { it.startsWith("addons") || it.startsWith("digitalextras") }) return@mapNotNull null
            fun attribute(name: String) = i.optJSONObject("customAttributes")?.optJSONObject(name)?.optString("value").orEmpty()
            val other = attribute("ThirdPartyManagedApp")
            StoreTitle(
                a.app, i.optString("title").ifEmpty { a.app }, "${a.namespace}/${a.item}", blocked = other.isNotEmpty(),
                note = when {
                    other.isNotEmpty() -> "This game is installed by another program ($other), so PanPlay cannot install it."
                    attribute("CanRunOffline") != "true" || attribute("OwnershipToken") == "true" -> NEEDS_SIGN_IN
                    else -> ""
                },
                image = i.optJSONArray("keyImages").objects().associate { it.optString("type") to it.optString("url") }.let { all -> COVERS.firstNotNullOfOrNull(all::get) }
                    ?.takeIf { it.isNotEmpty() && '?' !in it }?.let { "$it?w=640&resize=1&quality=medium" }.orEmpty()
            )
        }
    }

    internal fun parseBuild(json: String): EpicBuild = parse("build", json, "Epic") { j ->
        val e = j.getJSONArray("elements").objects().firstOrNull() ?: throw UserMessage("Epic has no Windows version of this game for your account.")
        EpicBuild(e.getString("hash").lowercase(), e.optString("buildVersion"), e.getJSONArray("manifests").objects().map { m ->
            val q = m.optJSONArray("queryParams").objects().map { it.getString("name") to it.getString("value") }
            m.getString("uri") to if (q.isEmpty()) "" else "?" + q.joinToString("&") { (k, v) -> "$k=$v" } // encoded by Epic
        })
    }

    /** Folder and query of every server. First without the query: it is not known which servers want it for the parts. */
    internal fun servers(b: EpicBuild): List<Pair<String, String>> =
        b.lists.flatMap { (address, query) -> address.substringBeforeLast('/').let { listOf(it to "", it to query) } }.distinct()
}

/**
 * Loads the blocks of one game and cuts the parts out of them. Small files share a block, and one block can be used again later:
 * the last ones stay in memory. [ask] gets the servers, [load] one address.
 */
internal class EpicParts(private val ask: suspend () -> List<Pair<String, String>>, private val load: suspend (url: String, max: Int) -> ByteArray) {
    companion object {
        private const val KEEP = 32L shl 20
        private const val HEADER = 64 shl 10 // more than the header of a block needs
    }

    private val lock = Mutex() // for the servers
    private val limit = Semaphore(5) // as many connections as Android keeps open for one server
    private var servers = emptyList<Pair<String, String>>()
    private var at = 0

    /** The least recently used first, with those that are still loading. Only used in synchronized(blocks). */
    private val blocks = LinkedHashMap<EpicChunk, CompletableDeferred<ByteArray>>(16, 0.75f, true)

    private suspend fun server() = lock.withLock {
        if (servers.isEmpty()) { servers = ask().ifEmpty { throw IOException("Epic sent no download address") }; at = 0 }
        servers[at]
    }

    /** The next server gets its turn, after the last one with new addresses: a query is only valid for some time. */
    private suspend fun failed(s: Pair<String, String>) = lock.withLock {
        if (servers.getOrNull(at) === s && ++at == servers.size) servers = emptyList()
    }

    private suspend fun block(c: EpicChunk): ByteArray = limit.withPermit {
        val s = server()
        val max = (if (c.packed > 0) c.packed.toInt() else c.window) + HEADER
        try { EpicManifest.block(load("${s.first}/${c.path}${s.second}", max), c) } catch (e: UserMessage) { throw e } catch (e: IOException) { failed(s); throw e }
    }

    suspend fun part(p: EpicPart): ByteArray {
        val c = p.chunk
        val mine = CompletableDeferred<ByteArray>()
        val block = synchronized(blocks) {
            blocks[c] ?: mine.also {
                blocks[c] = it
                var sum = blocks.keys.sumOf { b -> b.window.toLong() }
                val old = blocks.keys.iterator()
                while (sum > KEEP && blocks.size > 1) { sum -= old.next().window; old.remove() }
            }
        }
        if (block === mine) try { mine.complete(block(c)) } catch (t: Throwable) {
            synchronized(blocks) { if (blocks[c] === mine) blocks.remove(c) }
            mine.completeExceptionally(t)
            throw t
        }
        val data = block.await()
        return if (p.size == data.size.toLong()) data else data.copyOfRange(p.offset, p.offset + p.size.toInt())
    }
}
