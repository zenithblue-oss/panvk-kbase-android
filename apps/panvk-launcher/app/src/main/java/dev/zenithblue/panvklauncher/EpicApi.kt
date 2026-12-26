// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import dev.zenithblue.panvklauncher.GogApi.objects
import dev.zenithblue.panvklauncher.GogApi.parse
import dev.zenithblue.panvklauncher.GogApi.query
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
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
    private const val EXCHANGE = "https://account-public-service-prod03.ol.epicgames.com/account/api/oauth/exchange"
    private const val IDENTITIES = "https://ecommerceintegration-public-service-ecomprod02.ol.epicgames.com/ecommerceintegration/api/public/platforms/EPIC/identities"
    private const val MAX = 64 shl 20 // bytes of one answer
    internal const val NEEDS_SIGN_IN = "Epic signs this game in at every start: stay signed in and connected to the internet. " +
        "PanPlay does not have Epic's launcher, its overlay or anti-cheat programs. A game that needs one of them may not start."
    private val CODE = Regex(""""authorizationCode"\s*:\s*"([A-Za-z0-9_\-]{16,128})"""")
    /** Kinds of images in the catalog, the best one for a wide card first. */
    private val COVERS = listOf("DieselGameBox", "DieselStoreFrontWide", "OfferImageWide", "DieselGameBoxTall", "OfferImageTall", "Thumbnail")
    /** Categories of what Unreal Engine and Fab offer to developers; the first part of the path. */
    private val FOR_DEVELOPERS = setOf("assets", "engines", "plugins", "projects")
    private val ENGINE = Regex("UE_\\d.*")
    private val ANTI_CHEAT = setOf("easyanticheat", "easyanticheat_eos", "battleye")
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
    internal suspend fun request(url: String, what: String, auth: String? = null, form: String? = null, max: Int = MAX): ByteArray =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://")) throw IOException("Not a safe address: $what")
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = auth == null
            c.setRequestProperty("User-Agent", "PanPlay")
            if (auth != null) c.setRequestProperty("Authorization", auth)
            // A blocked read does not see a cancel: this closes the connection under it.
            var done = false
            val watch = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { if (!done) c.disconnect() } }
            try {
                if (form != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(form.toByteArray()) }
                }
                GogApi.read(c, what, max).also { done = true }
            } catch (t: Throwable) { c.disconnect(); ensureActive(); throw t } finally { watch.cancel() }
        }

    private suspend fun signed(ctx: Context, url: String, what: String, form: String? = null): String =
        session.signed(ctx) { String(request(url, what, "Bearer $it", form)) }

    // ---- start of a game ---------------------------------------------------------------------------------------

    /** Not in the Wine container: the Files app shows that one to other apps. */
    private fun ownershipFile(ctx: Context) = File(ctx.noBackupFilesDir, "epic.ovt")

    fun forgetStart(ctx: Context) { ownershipFile(ctx).delete() }

    /**
     * The sign-in for the start of [exe], with a new code each time; nothing if it is not a game of Epic. Call it directly before
     * the start and [forgetStart] after the game. [SignInNeeded]: the game cannot do without, and Epic did not give it.
     */
    fun startArgs(ctx: Context, exe: File, say: (String) -> Unit): SecretArgs {
        forgetStart(ctx) // left when the app died during a game
        val games = File(ctx.filesDir, "games/$STORE").canonicalFile
        val path = exe.canonicalFile
        if (!path.startsWith(games)) return SecretArgs.NONE
        val root = File(games, path.relativeTo(games).path.substringBefore(File.separator))
        val game = StoreInstall.read(root) ?: return SecretArgs.NONE
        antiCheat(root)?.let {
            say("This game has the anti-cheat program ${it.name}. That does not run in PanPlay, so the game may not start or not go online.")
        }
        say("Signing the game in to Epic")
        val t = EpicStart.ticket(game, say) { ticket(ctx, game) } ?: return SecretArgs.NONE
        t.ownership?.let { ownershipFile(ctx).writeText(it) }
        return EpicStart.args(game, t, t.ownership?.let { ContainerManager.toWinPath(ctx, ownershipFile(ctx).path) })
    }

    /** The folder of an anti-cheat program in the game folder [root], or null. */
    internal fun antiCheat(root: File): File? = root.walkTopDown().maxDepth(4).firstOrNull { it.isDirectory && it.name.lowercase() in ANTI_CHEAT }

    /** The code last: it is only valid for some minutes. */
    private suspend fun ticket(ctx: Context, game: StoreGame): EpicTicket {
        val ownership = if (!game.ownership) null else {
            val account = StoreTokens.load(ctx, STORE)?.userId ?: throw UserMessage(signInAgain)
            parseSecret("proof of purchase", "token", signed(ctx, "$IDENTITIES/$account/ownershipToken", "proof of purchase",
                query("nsCatalogItemId" to game.link.replace('/', ':'))))
        }
        val code = parseSecret("game sign-in", "code", signed(ctx, EXCHANGE, "game sign-in"))
        val t = StoreTokens.load(ctx, STORE) ?: throw UserMessage(signInAgain)
        return EpicTicket(code, t.userId, t.name, ownership)
    }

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
        StoreGame(STORE, game.id, game.title, it.hash, it.version, game.item, language, false, emptyList(), game.note, game.offline, game.ownership)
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
        Tokens(j.getString("access_token"), j.getString("refresh_token"), now + j.getLong("expires_in") * 1000, j.getString("account_id"), j.optString("displayName"))
    }

    /** Shorter than [SecretArgs.MIN] it could not be kept out of the logs. */
    internal fun parseSecret(what: String, field: String, json: String): String = parse(what, json, "Epic") { it.getString(field) }
        .also { if (it.length < SecretArgs.MIN) throw UserMessage("Epic sent an empty answer: $what") }

    /** Without the parts of the Unreal Engine, and without names that cannot be a folder or an address. */
    internal fun parseAssets(json: String): List<EpicAsset> = parse("list of games", "{\"list\":$json}", "Epic") { j ->
        j.getJSONArray("list").objects().map { EpicAsset(it.getString("appName"), it.getString("namespace"), it.getString("catalogItemId")) }
            .filter { it.namespace != "ue" && NAME.matches(it.app) && NAME.matches(it.namespace) && NAME.matches(it.item) }
    }

    /**
     * True for the engine itself and for assets, plugins and sample projects. Only what the entry [i] says clearly counts: a wrong
     * line in the list is better than a missing game.
     */
    private fun forDevelopers(app: String, i: JSONObject, kinds: List<String>): Boolean = kinds.none { it.substringBefore('/') == "games" } && (ENGINE.matches(app) ||
        kinds.any { it.substringBefore('/') in FOR_DEVELOPERS } ||
        i.optJSONArray("releaseInfo").objects().any { r -> r.optJSONArray("compatibleApps")?.let { a -> (0 until a.length()).any { ENGINE.matches(a.optString(it)) } } == true })

    /** The games and programs among [assets], without DLC. One that the catalog does not know keeps its short name. */
    internal fun parseTitles(json: String, assets: List<EpicAsset>): List<StoreTitle> = parse("game titles", json, "Epic") { j ->
        assets.mapNotNull { a ->
            val i = j.optJSONObject(a.item) ?: JSONObject()
            val kinds = i.optJSONArray("categories").objects().map { it.optString("path") }
            if (i.optJSONObject("mainGameItem") != null || kinds.any { it.startsWith("addons") || it.startsWith("digitalextras") } || forDevelopers(a.app, i, kinds)) return@mapNotNull null
            fun attribute(name: String) = i.optJSONObject("customAttributes")?.optJSONObject(name)?.optString("value").orEmpty()
            val other = attribute("ThirdPartyManagedApp")
            val offline = attribute("CanRunOffline") == "true"
            val ownership = attribute("OwnershipToken") == "true"
            StoreTitle(
                a.app, i.optString("title").ifEmpty { a.app }, "${a.namespace}/${a.item}", blocked = other.isNotEmpty(), offline = offline, ownership = ownership,
                note = when {
                    other.isNotEmpty() -> "This game is installed by another program ($other), so PanPlay cannot install it."
                    !offline || ownership -> NEEDS_SIGN_IN
                    else -> ""
                },
                image = i.optJSONArray("keyImages").objects().associate { it.optString("type") to it.optString("url") }.let { all -> COVERS.firstNotNullOfOrNull(all::get) }
                    ?.takeIf { it.isNotEmpty() && '?' !in it }?.let { "$it?w=480&resize=1&quality=medium" }.orEmpty()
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
internal class EpicParts(ask: suspend () -> List<Pair<String, String>>, private val load: suspend (url: String, max: Int) -> ByteArray) {
    companion object {
        private const val KEEP = 32L shl 20
        private const val HEADER = 64 shl 10 // more than the header of a block needs
    }

    private val servers = StoreServers("Epic", ask)
    private val limit = Semaphore(5) // as many connections as Android keeps open for one server

    /** The least recently used first, with those that are still loading. Only used in synchronized(blocks). */
    private val blocks = LinkedHashMap<EpicChunk, CompletableDeferred<ByteArray>>(16, 0.75f, true)

    private suspend fun block(c: EpicChunk): ByteArray = limit.withPermit {
        val s = servers.next()
        val max = (if (c.packed > 0) c.packed.toInt() else c.window) + HEADER
        try { EpicManifest.block(load("${s.first}/${c.path}${s.second}", max), c) } catch (e: UserMessage) { throw e } catch (e: IOException) { servers.failed(s); throw e }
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
