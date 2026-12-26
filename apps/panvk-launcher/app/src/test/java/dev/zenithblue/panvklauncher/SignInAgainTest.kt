// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.ContextWrapper
import `in`.dragonbra.javasteam.enums.EResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketException
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.concurrent.Executors
import javax.crypto.spec.SecretKeySpec

/** From the answer of each store that the sign-in is worthless to everything that must notice it, and that no other error looks like it. */
class SignInAgainTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()
    private val ctx: Context by lazy {
        object : ContextWrapper(null) {
            override fun getFilesDir() = tmp.root
            override fun getNoBackupFilesDir() = tmp.root
        }
    }
    private val keystore = object : Provider("AndroidKeyStore", 1.0, "for this test") {}.apply { put("KeyStore.AndroidKeyStore", OneKey::class.java.name) }
    init { Security.addProvider(keystore) }
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    @After fun end() { Security.removeProvider(keystore.name); main.close() }

    private fun signIn(store: StoreApi) = StoreTokens.save(ctx, store.id, Tokens("access", "refresh", 0, "1", "name")) // it has ended, so a request renews it
    private fun signedIn(store: StoreApi) = StoreTokens.load(ctx, store.id) != null

    /** What a request of [store] throws when its server answers with [answer]: a result of Steam, or an error of the others while they renew the tokens. */
    private fun request(store: StoreApi, answer: Any): Throwable = runCatching {
        runBlocking {
            if (answer is EResult) SteamNet.forgetWorthless(ctx) { SteamLink.logOnError(answer)?.let { throw it } }
            else StoreSession(store) { throw answer as IOException }.signed(ctx) { }
        }
    }.exceptionOrNull()!!

    private fun signedOut(store: StoreApi): List<Any> = if (store === SteamApi) listOf(EResult.Expired, EResult.Revoked, EResult.AccessDenied, EResult.InvalidPassword)
        else listOf(HttpFail(400, "sign-in"), HttpFail(401, "sign-in"))
    private fun others(store: StoreApi): List<Any> = if (store === SteamApi) listOf(EResult.RateLimitExceeded, EResult.TryAnotherCM, EResult.ServiceUnavailable)
        else listOf(HttpFail(403, "sign-in"), HttpFail(503, "sign-in"), SocketException("reset"), GogApi.unknown("sign-in", "empty", store.label))

    @Test fun deletesTheSignInOnlyWhenItIsWorthless() {
        for (s in StoreApi.ALL) {
            for (a in signedOut(s)) { signIn(s); assertTrue(signedIn(s)); assertTrue("${s.id} $a", request(s, a) is SignInAgain); assertFalse("${s.id} $a", signedIn(s)) }
            for (a in others(s)) { signIn(s); assertFalse("${s.id} $a", request(s, a) is SignInAgain); assertTrue("${s.id} $a stays signed in", signedIn(s)) }
        }
        signIn(GogApi); signIn(EpicApi); signIn(SteamApi)
        request(EpicApi, HttpFail(400, "sign-in"))
        assertEquals("only that of the store", listOf(true, false, true), StoreApi.ALL.map(::signedIn))
    }

    /** The queue keeps it as "signin": the Downloads page then has the button "Sign in". */
    @Test fun aDownloadPausesForTheSignIn() {
        for (s in StoreApi.ALL) {
            for (a in signedOut(s)) ended(s, a).let { d ->
                assertEquals(LoadState.PAUSED to LoadPaused.SIGN_IN, d.state to d.why)
                assertEquals("Sign in to ${s.label} again. The loaded files are kept.", d.reason)
                assertFalse("not by itself", d.auto)
                assertNotNull(StoreApi.of(d.store).signInPage)
            }
            for (a in others(s)) ended(s, a).let { d -> assertEquals("${s.id} $a", LoadState.FAILED to "", d.state to d.why) }
        }
    }

    /** The end of a download, read again from the file of the queue. */
    private fun ended(s: StoreApi, answer: Any): Download {
        val f = File(tmp.root, "queue.json").apply { delete() }
        signIn(s)
        val e = request(s, answer)
        val q = DownloadQueue(f, CoroutineScope(SupervisorJob() + main)) { _, _ -> throw StoreInstall.ended(e, s) }
        runBlocking(main) { q.add(Download(s.id, StoreTitle("1", "Game"))) }
        val end = System.currentTimeMillis() + 10_000
        while (q.all.single().active) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(5) }
        q.save()
        return Download.fromJson(org.json.JSONObject(f.readText()).getJSONArray("all").getJSONObject(0))!!
    }

    /** While parts load, several layers catch errors to try again or to take another server: this one goes through all of them as it is. */
    @Test fun goesThroughTheLoaders() {
        for (s in StoreApi.ALL) {
            signIn(s)
            val e = request(s, signedOut(s)[0])
            val tries = Collections.synchronizedList(ArrayList<Unit>())
            val chunk = when (s) {
                GogApi -> StoreChunk("0".repeat(32), 1, "0".repeat(32), 1)
                EpicApi -> EpicPart(EpicChunk("a", null, 1, 1), 0, 1)
                else -> SteamChunk(1, "a".repeat(40), 1, 1)
            }
            val gog = GogLinks({ tries += Unit; throw e }) { _, _ -> error("not asked") }
            val epic = EpicParts({ tries += Unit; throw e }) { _, _ -> error("not asked") }
            val steam = SteamParts({ error("not asked") }, { tries += Unit; throw e }) { _, _ -> error("not asked") }
            val load: suspend (StoreChunk) -> ByteArray = { if (it is EpicPart) epic.part(it) else if (it is SteamChunk) steam.part(it) else gog.part(it) }
            val files = StoreFiles(listOf(StoreFile("x", listOf(chunk))), emptyList())
            val out = runCatching { runBlocking { StoreInstall.write(File(tmp.root, "game-${s.id}"), files, load, {}, pause = 1) } }.exceptionOrNull()
            assertSame(s.id, e, out)
            assertEquals("not tried again", 1, tries.size)
            assertEquals("the page of the store", "Sign in to ${s.label} again.", listError(out!!, s.label))
        }
    }

    @Test fun withoutAStoredSignIn() {
        for (s in StoreApi.ALL) assertThrows(s.id, SignInAgain::class.java) { runBlocking { s.games(ctx) } }
    }

    @Test fun startOfAnEpicGame() {
        fun game(offline: Boolean) = StoreGame("epic", "a", "Game", "1", "1", "a/b", "en", true, emptyList(), offline = offline)
        for (a in signedOut(EpicApi) + others(EpicApi)) {
            signIn(EpicApi)
            val e = assertThrows(SignInNeeded::class.java) { EpicStart.ticket(game(offline = false), {}) { throw request(EpicApi, a) } }
            assertEquals("$a", a is HttpFail && a.code in 400..401, e.signedOut)
            assertNull(EpicStart.ticket(game(offline = true), {}) { throw request(EpicApi, a) })
        }
    }
}

/** Stands for the Android Keystore, which JVM tests do not have. It always has the same key. */
class OneKey : KeyStoreSpi() {
    override fun engineGetKey(alias: String?, password: CharArray?): Key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    override fun engineLoad(stream: InputStream?, password: CharArray?) {}
    override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
    override fun engineGetCertificate(alias: String?): Certificate? = null
    override fun engineGetCreationDate(alias: String?): Date? = null
    override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) {}
    override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) {}
    override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) {}
    override fun engineDeleteEntry(alias: String?) {}
    override fun engineAliases() = Collections.emptyEnumeration<String>()
    override fun engineContainsAlias(alias: String?) = true
    override fun engineSize() = 1
    override fun engineIsKeyEntry(alias: String?) = true
    override fun engineIsCertificateEntry(alias: String?) = false
    override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    override fun engineStore(stream: OutputStream?, password: CharArray?) {}
}
