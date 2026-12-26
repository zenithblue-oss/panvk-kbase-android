// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Activity
import android.content.Context
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * A game that the account owns. [item]: what the store needs besides the [id] to find the game. [note]: a limit that the user
 * should know before the installation. [blocked]: PanPlay cannot install it, for the reason in [note]. [offline]: it can start
 * without the store's sign-in. [ownership]: it wants a file from the store that proves the purchase at every start.
 * [image]: address of the cover, unchecked ([coverAllowed]), or "". [size]: in bytes, 0 if the list does not have it.
 */
class StoreTitle(
    val id: String, val title: String, val item: String = "", val note: String = "", val blocked: Boolean = false,
    val offline: Boolean = true, val ownership: Boolean = false, val image: String = "", val size: Long = 0
)

/**
 * [StoreTitle.note]s are English in the files of installed games and in the list of Steam, for every version of PanPlay. [text] is for
 * the page. A changed sentence: keep the old one readable here too.
 */
internal object StoreNotes {
    const val NOT_FOR_WINDOWS = "Steam has no Windows version of this game that PanPlay can install."
    const val ANTI_CHEAT = "This game uses an anti-cheat program. It may not start in PanPlay, and online play could get you banned."
    private val OTHER = Regex("This game is installed by another program \\((.*)\\), so PanPlay cannot install it\\.")
    fun otherProgram(name: String) = "This game is installed by another program ($name), so PanPlay cannot install it."

    fun text(stored: String): String = when (stored) {
        NOT_FOR_WINDOWS -> "Steam has no Windows version of this game that PanPlay can install."
        ANTI_CHEAT -> "This game uses an anti-cheat program. It may not start in PanPlay, and online play could get you banned."
        EpicApi.NEEDS_SIGN_IN -> "Epic signs this game in at every start: stay signed in and connected to the internet. " +
            "PanPlay does not have Epic's launcher, its overlay or anti-cheat programs. A game that needs one of them may not start."
        else -> OTHER.matchEntire(stored)?.let { "This game is installed by another program (${it.groupValues[1]}), so PanPlay cannot install it." } ?: stored
    }
}

/** [list]: the store's own file list, if it must stay in the game folder because the store does not keep old ones. */
class StoreContent(val files: StoreFiles, val dependencies: List<String>, val list: ByteArray? = null)

/** What [StoreInstall] and the Stores page need from a store. */
interface StoreApi {
    /** Folder name, and the name in shortcuts and state files. */
    val id: String
    val label: String
    val signInPage: Class<out Activity>
    /** Parts that wait for the writer, besides the one that it needs and the next one. More for a store with small parts. */
    val ahead: Int get() = 2

    suspend fun games(ctx: Context): List<StoreTitle>
    suspend fun signOut(ctx: Context)
    /** The newest version of [game], not installed yet. */
    suspend fun newest(ctx: Context, game: StoreTitle, language: String): StoreGame
    suspend fun content(ctx: Context, game: StoreGame): StoreContent
    /** Loads the parts of one game: one try per call, the caller repeats it. */
    fun parts(ctx: Context, game: StoreGame): suspend (StoreChunk) -> ByteArray
    /** The start entry of the game in [dir], or null. */
    fun playTask(dir: File, id: String): PlayTask?
    /** Called before PanPlay changes or deletes files of the game [id]. */
    fun filesChanged(ctx: Context, id: String) {}

    companion object {
        /** Not a stored value: the objects need this interface while they are created. */
        val ALL get() = listOf(GogApi, EpicApi, SteamApi)
        fun of(id: String): StoreApi = ALL.first { it.id == id }
    }
}

/** The sign-in of [store] is missing or worthless, and only the user can help. The code asks for this type, never for the text. */
class SignInAgain(store: StoreApi) : UserMessage("Sign in to ${store.label} again.")

/** The tokens of one store. [renew]: a refresh token to new tokens; [HttpFail] 400 or 401 means [SignInAgain]. */
internal class StoreSession(private val store: StoreApi, private val renew: suspend (String) -> Tokens) {
    /** Held while tokens are renewed, stored or deleted, so that two parts do not renew at the same time. */
    private val lock = Mutex()

    suspend fun signIn(ctx: Context, tokens: suspend () -> Tokens) = lock.withLock { StoreTokens.save(ctx, store.id, tokens()) }

    /** Waits for a running renewal, which would store the tokens again. */
    suspend fun signOut(ctx: Context) = lock.withLock { StoreTokens.delete(ctx, store.id) }

    /** A valid access token. [refused]: the one that the store just answered with 401. */
    private suspend fun token(ctx: Context, refused: String? = null): String = lock.withLock {
        val t = StoreTokens.load(ctx, store.id) ?: throw SignInAgain(store)
        if (t.access != refused && t.expiresAt - System.currentTimeMillis() > 60_000) return@withLock t.access
        // Not cancellable: the old refresh token may be worthless as soon as the store has answered.
        withContext(NonCancellable) {
            val new = try { renew(t.refresh) } catch (e: HttpFail) {
                if (e.code != 400 && e.code != 401) throw e
                StoreTokens.delete(ctx, store.id)
                throw SignInAgain(store)
            }
            StoreTokens.save(ctx, store.id, new)
            new.access
        }
    }

    /** Runs [request] with a token, and once more with a new one if the store refuses the first. */
    suspend fun <T> signed(ctx: Context, request: suspend (token: String) -> T): T {
        val t = token(ctx)
        return try { request(t) } catch (e: HttpFail) {
            if (e.code != 401) throw e
            request(token(ctx, refused = t))
        }
    }
}

/** The servers of one game, in turn. [ask] gets their addresses, each with its query. */
internal class StoreServers(private val label: String, private val ask: suspend () -> List<Pair<String, String>>) {
    private val lock = Mutex()
    private var servers = emptyList<Pair<String, String>>()
    private var at = 0

    suspend fun next() = lock.withLock {
        if (servers.isEmpty()) { servers = ask().ifEmpty { throw IOException("$label sent no download address") }; at = 0 }
        servers[at]
    }

    /** The next server gets its turn, after the last one with new addresses: a query is only valid for some time. */
    suspend fun failed(s: Pair<String, String>) = lock.withLock {
        if (servers.getOrNull(at) === s && ++at == servers.size) servers = emptyList()
    }
}
