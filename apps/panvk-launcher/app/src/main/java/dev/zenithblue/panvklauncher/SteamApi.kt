// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import `in`.dragonbra.javasteam.enums.ELicenseFlags
import `in`.dragonbra.javasteam.types.KeyValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.Locale

/** The games of a Steam account, through [SteamLink]. A game that needs Steam itself starts through Valve's client, see [SteamStart]. */
object SteamApi : StoreApi {
    const val STORE = "steam"
    override val id get() = STORE
    override val label get() = "Steam"
    override val signInPage get() = SteamSignInActivity::class.java
    override val ahead get() = 14 // parts of 1 MiB, as at Epic

    private const val NOT_YOURS = "Steam does not give this game to your account."
    private val ENDED = setOf(
        ELicenseFlags.RenewalFailed, ELicenseFlags.Pending, ELicenseFlags.Expired, ELicenseFlags.CancelledByUser, ELicenseFlags.CancelledByAdmin,
        ELicenseFlags.RegionRestrictionExpired, ELicenseFlags.CancelledByFriendlyFraudLock, ELicenseFlags.NotActivated, ELicenseFlags.CancelledByPartner,
        ELicenseFlags.Borrowed
    )

    // ---- sign-in -----------------------------------------------------------------------------------------------

    /** [token] is a JWT: its middle part has the account number and the end of its validity. */
    internal fun tokens(name: String, token: String): Tokens = try {
        val j = JSONObject(String(Base64.getUrlDecoder().decode(token.split('.')[1])))
        Tokens("", token, j.getLong("exp") * 1000, j.getString("sub").also { it.toULong() }, name)
    } catch (_: RuntimeException) { throw UserMessage("Steam did not send the expected answer. Try again.") }
    catch (_: JSONException) { throw UserMessage("Steam did not send the expected answer. Try again.") }

    /** Also without a connection: then the token stays valid at Valve until it ends, or until the user removes the device there. */
    override suspend fun signOut(ctx: Context) {
        val old = StoreTokens.load(ctx, STORE)
        try { old?.let { t -> withTimeoutOrNull(15_000) { SteamNet.use(ctx) { it.revoke(t.refresh) } } } } catch (_: IOException) {}
        finally {
            StoreTokens.delete(ctx, STORE)
            library(ctx).delete()
            SteamHost.revoke(ctx, old?.userId.orEmpty())
        }
        SteamNet.reset()
    }

    // ---- library -----------------------------------------------------------------------------------------------

    private fun language() = SteamDepots.language(Locale.getDefault().toLanguageTag())
    private fun library(ctx: Context) = File(ctx.noBackupFilesDir, "stores/steam-library.json")

    /** Asks Valve only for what has changed. Without a connection: the list of the last time. */
    override suspend fun games(ctx: Context): List<StoreTitle> = withContext(Dispatchers.IO) {
        val me = StoreTokens.load(ctx, STORE)?.userId ?: throw SignInAgain(this@SteamApi)
        val old = SteamLibrary.read(library(ctx), me, language())
        val new = try { SteamNet.use(ctx) { update(it, old, me) } } catch (e: UserMessage) { throw e } catch (e: IOException) { old.takeIf { it.owned.isNotEmpty() } ?: throw e }
        if (new !== old) new.write(library(ctx))
        new.titles()
    }

    /** One request at a time, each for many apps: Valve limits the number of requests. */
    private suspend fun update(link: SteamLink, old: SteamLibrary, me: String): SteamLibrary {
        val account = me.toULong().toInt() // the lower half
        val packages = link.licences()
            .filter { l -> l.packageID != 0 && (l.ownerAccountID == account || l.ownerAccountID == 0) && l.licenseFlags.none { it in ENDED } }.distinctBy { it.packageID }
        val owned = packages.chunked(200).flatMap { link.packages(it) }.flatMap(::appsOf).distinct()
        val apps = HashMap<Int, SteamLibrary.App>()
        for (some in owned.chunked(500)) {
            val ask = link.requests(some)
            val changes = link.changes(ask)
            val (same, other) = ask.partition { old.apps[it.id]?.change == (changes[it.id] ?: return@partition false) }
            for (a in same) apps[a.id] = old.apps.getValue(a.id)
            for (few in other.chunked(100)) for (a in link.apps(few)) apps[a.id] = SteamLibrary.App(a.changeNumber, SteamDepots.title(a.id, a.keyValues, old.language))
        }
        return SteamLibrary(me, old.language, owned, apps)
    }

    internal fun appsOf(p: KeyValue): List<Int> =
        (if (p["appids"].children.isEmpty()) p.children.firstOrNull()?.get("appids") else p["appids"])?.children.orEmpty().mapNotNull { it.value?.toIntOrNull() }

    // ---- installation ------------------------------------------------------------------------------------------

    private suspend fun info(link: SteamLink, ids: List<Int>): Map<Int, KeyValue> =
        if (ids.isEmpty()) emptyMap() else link.apps(link.requests(ids)).associate { it.id to it.keyValues }

    private fun number(id: String) = id.toIntOrNull() ?: throw IOException("Not a game of Steam")

    override suspend fun newest(ctx: Context, game: StoreTitle, language: String): StoreGame = SteamNet.use(ctx) { link ->
        val id = number(game.id)
        val app = info(link, listOf(id))[id] ?: throw UserMessage(NOT_YOURS)
        val mine = SteamDepots.language(language)
        val depots = SteamDepots.choose(id, app, mine, info(link, SteamDepots.others(app)))
        if (depots.isEmpty()) throw UserMessage("Steam has no Windows version of this game.")
        // The versions of the parts, not Valve's build number: that one also changes for other systems and languages.
        StoreGame(STORE, game.id, game.title, depots.joinToString(","), SteamDepots.build(app), "", mine, false, emptyList(), game.note)
    }

    override suspend fun content(ctx: Context, game: StoreGame): StoreContent {
        val c = withContext(Dispatchers.IO) { saved(StoreInstall.root(ctx, STORE, game.id)) }
            ?.takeIf { it.buildId == game.buildId } ?: load(ctx, game)
        return withContext(Dispatchers.Default) {
            StoreContent(SteamDepots.files(c.depots), if (c.shared.isEmpty()) emptyList() else listOf("Microsoft runtimes (Visual C++, DirectX or .NET)"), c.toBytes())
        }
    }

    private suspend fun load(ctx: Context, game: StoreGame): SteamContents = SteamNet.use(ctx) { link ->
        val id = number(game.id)
        val app = info(link, listOf(id))[id] ?: throw UserMessage(NOT_YOURS)
        val servers = link.servers(id)
        val depots = SteamDepot.list(game.buildId).mapNotNull { d ->
            val key = link.depotKey(d.id, d.app) ?: return@mapNotNull null // Valve's client leaves such a part out too
            val code = link.manifestCode(d)
            if (code == 0L) throw UserMessage(
                if (SteamDepots.build(app) == game.version) NOT_YOURS else "Steam has a newer version of this game. Delete this one and install the game again."
            )
            d to SteamDepots.list(d, fileList(servers, "depot/${d.id}/manifest/${d.manifest.toULong()}/5/${code.toULong()}"), key)
        }
        if (depots.isEmpty()) throw UserMessage(NOT_YOURS)
        SteamContents(game.buildId, SteamDepots.installDir(app) ?: throw UserMessage("Steam sent a folder name that is not valid."), SteamDepots.play(app), SteamDepots.shared(app), depots)
    }

    private suspend fun fileList(servers: List<String>, path: String): ByteArray {
        var error = IOException("Steam sent no address")
        for (s in servers.take(5)) try { return EpicApi.request("https://$s/$path", "list of files", max = SteamDepots.MAX_LIST) } catch (e: IOException) { error = e }
        throw error
    }

    // shortcut: no token for a server that wants one. The documentation knows none that still does; add getCDNAuthToken when parts fail with 403.
    override fun parts(ctx: Context, game: StoreGame): suspend (StoreChunk) -> ByteArray {
        val owner = SteamDepot.list(game.buildId).associate { it.id to it.app }
        val parts = SteamParts(
            ask = { SteamNet.use(ctx) { it.servers(number(game.id)) }.map { "https://$it" to "" } },
            key = { depot -> SteamNet.use(ctx) { it.depotKey(depot, owner.getValue(depot)) } ?: throw UserMessage(NOT_YOURS) },
            load = { url, max -> EpicApi.request(url, "part of the game", max = max) }
        )
        return { parts.part(it as SteamChunk) }
    }

    internal fun saved(dir: File): SteamContents? = try { SteamContents.read(File(dir, StoreInstall.LIST).readBytes()) } catch (_: IOException) { null }

    override fun playTask(dir: File, id: String): PlayTask? = saved(dir)?.play

    override fun filesChanged(ctx: Context, id: String) = SteamStart.forget(ctx, id)
}

/** What the last answer said, for [account] and [language]. [apps] also has the ones that are no game, so that nobody asks for them again. */
internal class SteamLibrary(val account: String, val language: String, val owned: List<Int>, val apps: Map<Int, App>) {
    class App(val change: Int, val title: StoreTitle?)

    fun titles(): List<StoreTitle> = owned.mapNotNull { apps[it]?.title }.sortedBy { it.title.lowercase() }

    fun write(f: File) {
        val all = JSONObject()
        for ((id, a) in apps) all.put("$id", JSONObject().put("change", a.change).also { j ->
            a.title?.let { j.put("title", it.title).put("note", it.note).put("blocked", it.blocked).put("image", it.image).put("size", it.size) }
        })
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(JSONObject().put("account", account).put("language", language).put("owned", org.json.JSONArray(owned)).put("apps", all).toString())
        if (!tmp.renameTo(f)) tmp.delete() // only a cache
    }

    companion object {
        /** Empty if [f] is missing, damaged or of another account. */
        fun read(f: File, account: String, language: String): SteamLibrary = try {
            val j = JSONObject(f.readText())
            if (j.getString("account") != account || j.getString("language") != language) throw IOException()
            val all = j.getJSONObject("apps")
            SteamLibrary(account, language, j.getJSONArray("owned").let { a -> List(a.length()) { a.getInt(it) } }, all.keys().asSequence().associate { id ->
                val a = all.getJSONObject(id)
                id.toInt() to App(a.getInt("change"), if (!a.has("title")) null else
                    StoreTitle(id, a.getString("title"), note = a.getString("note"), blocked = a.getBoolean("blocked"), image = a.getString("image"), size = a.getLong("size")))
            })
        } catch (_: IOException) { none(account, language) } catch (_: JSONException) { none(account, language) } catch (_: NumberFormatException) { none(account, language) }

        private fun none(account: String, language: String) = SteamLibrary(account, language, emptyList(), emptyMap())
    }
}

/** Loads and unpacks the parts of one game. [ask] gets the servers, [key] the key of a depot, [load] one address. */
internal class SteamParts(
    ask: suspend () -> List<Pair<String, String>>, private val key: suspend (Int) -> ByteArray, private val load: suspend (url: String, max: Int) -> ByteArray
) {
    private val servers = StoreServers("Steam", ask)
    private val limit = Semaphore(5) // as many connections as Android keeps open for one server
    private val lock = Mutex()
    private val keys = HashMap<Int, ByteArray>() // only in memory

    suspend fun part(c: SteamChunk): ByteArray = limit.withPermit {
        val k = lock.withLock { keys[c.depot] ?: key(c.depot).also { keys[c.depot] = it } }
        val s = servers.next()
        try { SteamDepots.chunk(c, load("${s.first}/depot/${c.depot}/chunk/${c.id}${s.second}", c.packedSize.toInt()), k) }
        catch (e: UserMessage) { throw e } catch (e: IOException) { servers.failed(s); throw e }
    }
}
