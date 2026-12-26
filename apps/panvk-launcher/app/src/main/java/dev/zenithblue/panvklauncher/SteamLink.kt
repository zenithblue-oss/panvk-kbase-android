// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.networking.steam3.Connection
import `in`.dragonbra.javasteam.networking.steam3.IConnectionFactory
import `in`.dragonbra.javasteam.networking.steam3.NetMsgEventArgs
import `in`.dragonbra.javasteam.networking.steam3.ProtocolTypes
import `in`.dragonbra.javasteam.protobufs.steamclient.Enums.ESessionPersistence
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_AllowedConfirmation
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_BeginAuthSessionViaCredentials_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_DeviceDetails
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_GetPasswordRSAPublicKey_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Response
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_Token_Revoke_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType
import `in`.dragonbra.javasteam.rpc.service.Authentication
import `in`.dragonbra.javasteam.steam.authentication.AuthSessionDetails
import `in`.dragonbra.javasteam.steam.discovery.IServerListProvider
import `in`.dragonbra.javasteam.steam.discovery.ServerRecord
import `in`.dragonbra.javasteam.steam.handlers.steamapps.License
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo
import `in`.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest
import `in`.dragonbra.javasteam.steam.handlers.steamapps.SteamApps
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback
import `in`.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback
import `in`.dragonbra.javasteam.steam.handlers.steamcontent.SteamContent
import `in`.dragonbra.javasteam.steam.handlers.steamunifiedmessages.SteamUnifiedMessages
import `in`.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails
import `in`.dragonbra.javasteam.steam.handlers.steamuser.SteamUser
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOffCallback
import `in`.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback
import `in`.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration
import `in`.dragonbra.javasteam.steam.webapi.SteamDirectory
import `in`.dragonbra.javasteam.types.KeyValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.nio.CharBuffer
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.time.Instant
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import kotlin.random.Random
import `in`.dragonbra.javasteam.steam.steamclient.SteamClient as ValveClient

/** A sign-in that Valve has begun. [wait]: milliseconds between two questions whether it is approved. [url]: of the QR code. [steps]: how the user can approve it. */
internal class SteamSession(
    var id: Long, val request: ByteArray, val wait: Long, val url: String = "", val user: Long = 0, val steps: List<CAuthentication_AllowedConfirmation> = emptyList()
) {
    /** The code that Valve accepts, null if none. */
    val codeType get() = listOf(EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode, EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode)
        .firstOrNull { t -> steps.any { it.confirmationType == t } }
}

/** What a sign-in asks of Valve. [SteamLink] does it, the tests and the demo play it. Every failure is an [IOException] with a text that has no secret in it. */
internal interface SteamAuth {
    /** With a QR code. */
    suspend fun beginSignIn(device: String): SteamSession
    /** [password] is empty afterwards, also after a failure. */
    suspend fun beginSignIn(device: String, name: String, password: CharArray): SteamSession
    suspend fun pollSignIn(s: SteamSession): CAuthentication_PollAuthSessionStatus_Response.Builder
    /** False: the code is wrong or too old. */
    suspend fun sendCode(s: SteamSession, code: String): Boolean
    fun close()
}

/**
 * One connection to Valve's network, through the library JavaSteam. The library has a log of its own to which nobody listens: no
 * token and no sign-in link reaches a log of PanPlay. Every failure is an [IOException] with a text that has no secret in it.
 */
internal class SteamLink private constructor() : SteamAuth {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = ValveClient(CONFIG, scope)
    private val connected = CompletableDeferred<Unit>()
    private val loggedOn = CompletableDeferred<EResult>()
    private val licences = CompletableDeferred<List<License>>()
    @Volatile var open = true; private set

    private val apps get() = client.getHandler(SteamApps::class.java)!!
    private val content get() = client.getHandler(SteamContent::class.java)!!
    private val sessions by lazy { client.getHandler(SteamUnifiedMessages::class.java)!!.createService(Authentication::class.java) }

    /** The answers to requests go to their requests by themselves. These are the messages that nobody has asked for. */
    private suspend fun follow() {
        while (true) when (val m = client.waitForCallbackAsync()) {
            is ConnectedCallback -> connected.complete(Unit)
            is LoggedOnCallback -> loggedOn.complete(m.result)
            is LicenseListCallback -> licences.complete(m.licenseList)
            is LoggedOffCallback, is DisconnectedCallback -> {
                open = false
                val e = SocketException("Valve closed the connection")
                connected.completeExceptionally(e); loggedOn.completeExceptionally(e); licences.completeExceptionally(e)
                client.disconnect()
                return
            }
        }
    }

    /** Does not wait: the library may still be busy with [open]. */
    override fun close() {
        open = false
        CoroutineScope(Dispatchers.IO).launch { client.disconnect(); scope.cancel() }
    }

    suspend fun logOn(t: Tokens) {
        val details = LogOnDetails(
            username = t.name, accessToken = t.refresh, shouldRememberPassword = true, machineName = "PanPlay",
            loginID = Random.nextInt(1, Int.MAX_VALUE) // Steam on other devices of the user stays signed in
        )
        client.getHandler(SteamUser::class.java)!!.logOn(details)
        logOnError(answer { loggedOn.await() })?.let { throw it }
    }

    // ---- sign-in -----------------------------------------------------------------------------------------------

    override suspend fun beginSignIn(device: String): SteamSession =
        answer { client.authentication.beginAuthSessionViaQR(AuthSessionDetails().apply { deviceFriendlyName = device }, scope).await() }
            .let { SteamSession(it.clientID, it.requestID, pause(it.pollingInterval), it.challengeUrl) }

    /** The library's own function needs BouncyCastle, which PanPlay does not have. So the messages are the library's, and only the encryption is Android's. */
    override suspend fun beginSignIn(device: String, name: String, password: CharArray): SteamSession = try {
        val key = answer { sessions.getPasswordRSAPublicKey(CAuthentication_GetPasswordRSAPublicKey_Request.newBuilder().setAccountName(name).build()).await() }
        signInError(key.result)?.let { throw it }
        val like = AuthSessionDetails() // the same values as with the QR code
        val ask = CAuthentication_BeginAuthSessionViaCredentials_Request.newBuilder().setAccountName(name)
            .setEncryptedPassword(seal(key.body.publickeyMod, key.body.publickeyExp, password)).setEncryptionTimestamp(key.body.timestamp)
            .setPersistence(ESessionPersistence.k_ESessionPersistence_Persistent).setWebsiteId(like.websiteID)
            .setDeviceDetails(CAuthentication_DeviceDetails.newBuilder().setDeviceFriendlyName(device).setPlatformType(like.platformType).setOsType(like.clientOSType.code()))
        val a = answer { sessions.beginAuthSessionViaCredentials(ask.build()).await() }
        signInError(a.result)?.let { throw it }
        a.body.run { SteamSession(clientId, requestId.toByteArray(), pause(interval), user = steamid, steps = allowedConfirmationsList) }
    } finally { password.fill('\u0000') }

    /** Not the library's own loop, which takes Valve's seconds for milliseconds. It also works on another connection than [beginSignIn]. */
    override suspend fun pollSignIn(s: SteamSession): CAuthentication_PollAuthSessionStatus_Response.Builder {
        val ask = CAuthentication_PollAuthSessionStatus_Request.newBuilder().setClientId(s.id).setRequestId(com.google.protobuf.ByteString.copyFrom(s.request))
        val a = answer { sessions.pollAuthSessionStatus(ask.build()).await() }
        signInError(a.result)?.let { throw it }
        return a.body
    }

    override suspend fun sendCode(s: SteamSession, code: String): Boolean {
        val ask = CAuthentication_UpdateAuthSessionWithSteamGuardCode_Request.newBuilder().setClientId(s.id).setSteamid(s.user).setCode(code).setCodeType(s.codeType)
        return codeAccepted(answer { sessions.updateAuthSessionWithSteamGuardCode(ask.build()).await() }.result)
    }

    /** The token is worthless after this. */
    suspend fun revoke(token: String) { answer { sessions.revokeToken(CAuthentication_Token_Revoke_Request.newBuilder().setToken(token).build()).await() } }

    // ---- library and content -----------------------------------------------------------------------------------

    suspend fun licences(): List<License> = answer { licences.await() }

    suspend fun packages(list: List<License>): List<KeyValue> =
        info { apps.picsGetProductInfo(emptyList(), list.map { PICSRequest(it.packageID, it.accessToken) }).await() }.flatMap { it.packages.values }.map { it.keyValues }

    /** The number that changes with every change of an app. */
    suspend fun changes(ids: List<PICSRequest>): Map<Int, Int> =
        info { apps.picsGetProductInfo(ids, emptyList(), metaDataOnly = true).await() }.flatMap { it.apps.values }.associate { it.id to it.changeNumber }

    suspend fun apps(ids: List<PICSRequest>): List<PICSProductInfo> = info { apps.picsGetProductInfo(ids, emptyList()).await() }.flatMap { it.apps.values }

    private suspend fun info(ask: suspend () -> `in`.dragonbra.javasteam.types.AsyncJobMultiple.ResultSet<PICSProductInfoCallback>): List<PICSProductInfoCallback> =
        answer(ask = ask).let { if (it.complete) it.results else throw SocketException("Steam did not send the whole answer") }

    /** [ids] with the key that Valve wants for some apps. */
    suspend fun requests(ids: List<Int>): List<PICSRequest> {
        val keys = answer { apps.picsGetAccessTokens(ids, emptyList()).await() }.appTokens
        return ids.map { PICSRequest(it, keys[it] ?: 0L) }
    }

    /** Null: the account does not own this part of the game. */
    suspend fun depotKey(depot: Int, app: Int): ByteArray? {
        val a = answer { apps.getDepotDecryptionKey(depot, app).await() }
        return when (a.result) {
            EResult.OK -> a.depotKey
            EResult.AccessDenied, EResult.Blocked -> null
            else -> throw SocketException("Steam did not send the key of the game (${a.result})")
        }
    }

    /** 0: Valve does not give this version to the account. */
    suspend fun manifestCode(d: SteamDepot): Long = answer { content.getManifestRequestCode(d.id, d.app, d.manifest, "public", null, scope).await() }

    /** Names of servers that have the content of [app], the least busy first. */
    suspend fun servers(app: Int): List<String> = answer { content.getServersForSteamPipe(null, null, scope).await() }
        .filter { s -> !s.steamChinaOnly && (s.type == "SteamCache" || s.type == "CDN") && (s.allowedAppIds.isEmpty() || app in s.allowedAppIds) }
        .sortedBy { it.weightedLoad }.mapNotNull { it.vHost?.takeIf(HOST::matches) }.distinct()

    companion object {
        private val HOST = Regex("[A-Za-z0-9.\\-]{1,253}")
        private const val LIMIT = 60_000L
        private val HTTP by lazy { OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build() }
        /** One for all connections: it remembers which servers did not answer. */
        private val CONFIG: SteamConfiguration by lazy {
            SteamConfiguration.create { c ->
                c.withHttpClient(HTTP).withDirectoryFetch(false).withServerListProvider(FewServers).withProtocolTypes(ProtocolTypes.WEB_SOCKET).withConnectionFactory(IConnectionFactory { _, _ -> SteamSocket(HTTP) })
            }
        }

        /** The library would load Valve's whole list and look up the address of each server in it, which takes many seconds. */
        private object FewServers : IServerListProvider {
            override val lastServerListRefresh: Instant get() = Instant.now()
            override fun fetchServerList(): List<ServerRecord> = SteamDirectory.load(CONFIG, 20)
            override fun updateServerList(endpoints: List<ServerRecord>) {}
        }

        /** Connected, not logged on. Tries up to three servers. */
        suspend fun open(): SteamLink = withContext(Dispatchers.IO) {
            var error: IOException? = null
            repeat(3) {
                val link = SteamLink()
                try {
                    link.scope.launch { link.follow() }
                    link.scope.launch { link.client.connect() } // it blocks, and a pause must not wait for it
                    link.answer(25_000) { link.connected.await() }
                    return@withContext link
                } catch (e: IOException) { link.close(); error = e } catch (t: Throwable) { link.close(); throw t }
            }
            throw error!!
        }

        private fun pause(seconds: Float) = (seconds * 1000).toLong().coerceIn(2_000, 30_000)

        /** [password] as Valve wants it: encrypted with the public key that it made for this sign-in. Nothing of it stays in memory in clear text. */
        internal fun seal(mod: String, exp: String, password: CharArray): String {
            val plain = Charsets.UTF_8.encode(CharBuffer.wrap(password))
            return try {
                val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(mod, 16), BigInteger(exp, 16)))
                val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, key) }
                Base64.getEncoder().encodeToString(cipher.doFinal(plain.array(), 0, plain.limit()))
            } catch (_: Exception) { throw UserMessage("Steam did not send the expected answer. Try again.") }
            finally { plain.array().fill(0); password.fill('\u0000') }
        }

        private const val TOO_MANY = "Steam does not accept more sign-ins from this connection for now. Wait half an hour, then try again."

        /** Null: the sign-in goes on. */
        internal fun signInError(r: EResult): IOException? = when (r) {
            EResult.OK -> null
            EResult.InvalidPassword, EResult.IllegalPassword, EResult.InvalidName, EResult.AccountNotFound -> UserMessage("The account name or the password is wrong.")
            EResult.RateLimitExceeded, EResult.AccountLoginDeniedThrottle, EResult.LimitExceeded, EResult.AccountLimitExceeded, EResult.AccountActivityLimitExceeded ->
                UserMessage(TOO_MANY)
            EResult.Expired, EResult.FileNotFound -> UserMessage("The sign-in has ended: it took too long or was refused. Try again.")
            else -> UserMessage("Steam refused the sign-in ($r). Try again later.")
        }

        internal fun codeAccepted(r: EResult): Boolean = when (r) {
            EResult.DuplicateRequest -> true // sent again after a lost connection, or approved in the Steam app at the same time
            EResult.InvalidLoginAuthCode, EResult.ExpiredLoginAuthCode, EResult.TwoFactorCodeMismatch -> false
            else -> signInError(r)?.let { throw it } ?: true
        }

        /** Null: logged on. [SignInAgain]: the token is worthless. */
        internal fun logOnError(r: EResult): IOException? = when (r) {
            EResult.OK -> null
            EResult.InvalidPassword, EResult.AccessDenied, EResult.Expired, EResult.Revoked, EResult.InvalidSignature, EResult.LogonSessionReplaced ->
                SignInAgain(SteamApi)
            EResult.RateLimitExceeded, EResult.AccountLoginDeniedThrottle -> UserMessage(TOO_MANY)
            else -> SocketException("Steam refused the connection ($r)")
        }
    }

    /** The library reports a request without an answer as a cancel, which PanPlay would take for a pause by the user. */
    private suspend fun <T> answer(limit: Long = LIMIT, ask: suspend () -> T): T {
        val a = try { withTimeoutOrNull(limit) { listOf(ask()) } }
        catch (e: CancellationException) { currentCoroutineContext().ensureActive(); null }
        catch (e: IOException) { throw e }
        catch (e: Exception) { throw SocketException("Steam did not answer as expected (${e.javaClass.simpleName})") }
        return (a ?: throw SocketException("Steam did not answer"))[0]
    }
}

/** The library's own WebSocket needs a second network library. This one uses OkHttp, which it needs anyway. */
private class SteamSocket(private val http: OkHttpClient) : Connection() {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var end: InetSocketAddress? = null
    private val gone = AtomicBoolean()

    override fun connect(endPoint: InetSocketAddress, timeout: Int) {
        end = endPoint
        socket = http.newWebSocket(Request.Builder().url("https://${endPoint.hostString}:${endPoint.port}/cmsocket/").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { socket = webSocket; onConnected() }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onNetMsgReceived(NetMsgEventArgs(bytes.toByteArray(), endPoint))
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = disconnect(false)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = disconnect(false)
        })
    }

    override fun disconnect(userInitiated: Boolean) {
        socket?.cancel()
        if (gone.compareAndSet(false, true)) onDisconnected(userInitiated)
    }

    override fun send(data: ByteArray) { socket?.send(data.toByteString()) }
    override fun getLocalIP(): InetAddress = InetAddress.getLoopbackAddress() // not sent: PanPlay always sets a loginID
    override fun getCurrentEndPoint(): InetSocketAddress? = end
    override fun getProtocolTypes(): ProtocolTypes = ProtocolTypes.WEB_SOCKET
}

/** The connection of the signed-in account. It stays for a minute after its last use: every log-on counts for Valve's limit. */
internal object SteamNet {
    private const val IDLE = 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex() // for everything below
    private var link: SteamLink? = null
    private var users = 0
    private var idle: Job? = null

    suspend fun <T> use(ctx: Context, block: suspend (SteamLink) -> T): T = withContext(Dispatchers.IO) {
        val l = lock.withLock {
            idle?.cancel()
            (link?.takeIf { it.open } ?: logOn(ctx).also { link = it }).also { users++ }
        }
        try { block(l) } finally {
            withContext(NonCancellable) {
                lock.withLock { if (--users == 0) idle = scope.launch { delay(IDLE); lock.withLock { if (users == 0) drop() } } }
            }
        }
    }

    private suspend fun logOn(ctx: Context): SteamLink {
        val t = StoreTokens.load(ctx, SteamApi.STORE) ?: throw SignInAgain(SteamApi)
        var error: IOException? = null
        repeat(2) { // Valve sometimes sends a client to another server
            val l = SteamLink.open()
            try { forgetWorthless(ctx) { l.logOn(t) }; return l }
            catch (e: UserMessage) { l.close(); throw e }
            catch (e: IOException) { l.close(); error = e } catch (t: Throwable) { l.close(); throw t }
        }
        throw error!!
    }

    /** Only [SignInAgain] deletes the stored sign-in, no other error. */
    internal suspend fun forgetWorthless(ctx: Context, logOn: suspend () -> Unit) =
        try { logOn() } catch (e: SignInAgain) { StoreTokens.delete(ctx, SteamApi.STORE); throw e }

    private fun drop() { link?.close(); link = null }

    /** After a sign-in or a sign-out: the next request uses the new account, or none. */
    suspend fun reset() = lock.withLock { drop() }
}
