// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import `in`.dragonbra.javasteam.enums.EResult
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_AllowedConfirmation
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_PollAuthSessionStatus_Response
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import java.net.UnknownHostException
import java.util.Base64

/**
 * Made-up games for the store pages, to look at their design without an account. Only in a build with -Pstores=demo, which is
 * never given to users, and nothing of it is stored: the normal app uses the same data afterwards. "Load again" shows the next state: the list, no network, an empty account. Epic starts without network and has nothing on the device.
 */
object StoreDemo {
    /** Set by [storesEnabled]. */
    var on = false
    private val signedOut = HashSet<String>()
    private val round = mutableMapOf(EpicApi.STORE to 1)
    // Public images of GOG's shop.
    private val images = listOf(
        "51ea7e3c7030f97e04e9a9b37afcb1c53a60537f2f496d3982fad21b44121b5d",
        "15f19704c3495db826f3879def3acfcecc587e469b28bbf5df99ef368267fa73",
        "e77e66d6c881c9d93d2190c77af33dcd2b028c0747d8949bb19bdfa9ecc11d33",
        "7f92348005ac8bfeb1eecebd0f41889f011a217668369692f855063e6eada255"
    )
    private val names = listOf(
        "Lantern Bay", "The Last Orchard of Queen Ysolde: Complete Anniversary Edition", "Rust & Rain", "Hollow Meridian", "Tiny Harbour",
        "Starfall Courier II", "Under a Paper Moon", "Ironwood", "Zephyr", "A Quiet Kingdom", "Night Shift at Pier 9"
    )

    fun signedIn(id: String) = id !in signedOut
    fun signIn(id: String) { signedOut -= id }

    /** The text for the page, see [Auth]. */
    const val SIGN_IN = "Demo, nothing is sent. Names: app, code, mail, link, none, wrong, limit, ended, offline. Any password. Every code but 00000 is right."

    /** Steam's answers for the sign-in page. The name of the account chooses the case. The QR code is never approved. */
    internal class Auth : SteamAuth {
        private var asked = 0
        private var right = false
        private var name = ""

        override suspend fun beginSignIn(device: String): SteamSession { delay(1000); return SteamSession(1, ByteArray(0), 2000, "https://example.com/made-up") }

        override suspend fun beginSignIn(device: String, name: String, password: CharArray): SteamSession {
            password.fill('\u0000')
            delay(1500)
            this.name = name.lowercase()
            fun step(type: EAuthSessionGuardType, text: String = "") = CAuthentication_AllowedConfirmation.newBuilder().setConfirmationType(type).setAssociatedMessage(text).build()
            val code = step(EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode)
            return SteamSession(1, ByteArray(0), 2000, steps = when (this.name) {
                "app", "ended" -> listOf(step(EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation), code)
                "code" -> listOf(code)
                "mail" -> listOf(step(EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode, "m***@example.com"))
                "link" -> listOf(step(EAuthSessionGuardType.k_EAuthSessionGuardType_EmailConfirmation, "example.com"))
                "none" -> listOf(step(EAuthSessionGuardType.k_EAuthSessionGuardType_None))
                "limit" -> throw SteamLink.signInError(EResult.RateLimitExceeded)!!
                "offline" -> throw UnknownHostException("made-up")
                else -> throw SteamLink.signInError(EResult.InvalidPassword)!!
            })
        }

        /** Approved after 20 s, or after the right code. */
        override suspend fun pollSignIn(s: SteamSession): CAuthentication_PollAuthSessionStatus_Response.Builder {
            val late = ++asked >= 10
            if (name == "ended" && late) throw SteamLink.signInError(EResult.Expired)!!
            val token = "x." + Base64.getUrlEncoder().encodeToString("{\"sub\":\"1\",\"exp\":1}".toByteArray()) + ".x"
            return CAuthentication_PollAuthSessionStatus_Response.newBuilder().apply { if (right || name == "none" || late && name in listOf("app", "link")) setRefreshToken(token) }
        }
        override suspend fun sendCode(s: SteamSession, code: String): Boolean { delay(1000); right = code != "00000"; return right }
        override fun close() {}
    }

    /** Whether Steam itself is there. "Install" loads it in ten seconds, "Open" takes it away again, so that both states can be seen. */
    var client by mutableStateOf(false); private set
    fun client(task: DownloadTask) {
        if (client) { client = false; return }
        task.start("Downloading Steam…") {
            for (i in 0..100) { task.progress = "Downloading Steam…" to i / 100f; delay(100) }
            client = true
        }
    }

    fun owned(id: String) = List(500) { i ->
        StoreTitle("demo$i", names[i % names.size] + if (i < names.size) "" else " ${i / names.size + 1}", blocked = i == 5,
            note = if (i == 5) "This game is installed by another program (made-up), so PanPlay cannot install it." else if (id == EpicApi.STORE) EpicApi.NEEDS_SIGN_IN else "",
            image = if (i % 7 == 3) "" else "https://images-1.gog-statics.com/${if (i % 7 == 6) "0".repeat(64) else images[i % images.size]}_product_card_v2_mobile_slider_639.jpg",
            size = if (i % 2 == 0) (i % 40 + 1) * 700_000_000L else 0)
    }

    /** Some pictures come late. Those of [owned] with a wrong address do not come at all. */
    suspend fun picture(key: String) = delay(if (key.last() in "147") 4000 else 300)

    /** Epic also sends these; only the last one may show. */
    private val forDevelopers by lazy { EpicApi.parseAssets("""[{"appName":"UE_5.9","namespace":"n","catalogItemId":"a"},{"appName":"d2","namespace":"n","catalogItemId":"b"},
        {"appName":"d3","namespace":"n","catalogItemId":"c"},{"appName":"d4","namespace":"n","catalogItemId":"d"}]""").let {
        EpicApi.parseTitles("""{"a":{"title":"Unreal Engine (must not show)","categories":[{"path":"engines"}]},
            "b":{"title":"Unreal Forest Pack (must not show)","categories":[{"path":"assets/environments"}]},
            "c":{"title":"Unreal Sound Pack (must not show)","releaseInfo":[{"compatibleApps":["UE_5.8"]}]},
            "d":{"title":"Unreal Harbour, a game","categories":[{"path":"games"},{"path":"applications"}]}}""", it)
    } }

    fun local(id: String) = if (id == GogApi.STORE) installed(id) else emptyList()

    private fun installed(id: String) = owned(id).take(4).mapIndexed { i, t ->
        StoreGame(id, t.id, t.title, "", "1", "", "en", i != 2, if (i == 1) listOf("MSVC2019") else emptyList(), t.note)
    }

    val steam = listOf(440 to "Lantern Bay", 570 to "Hollow Meridian", 1245620 to "The Last Orchard of Queen Ysolde: Complete Anniversary Edition", 999999999 to "Ironwood")
        .mapIndexed { i, (id, name) -> SteamGame(id.toString(), name, (i + 1) * 7_300_000_000, i != 1, if (i == 1) 0.42f else null) }

    /** Never stored: neither the type nor the icon is "auto". */
    fun shortcuts() = if (!on) emptyList() else listOf(GogApi.STORE, EpicApi.STORE).flatMap { s ->
        installed(s).filter { it.installed }.map { Shortcut("demo-$s-${it.id}", it.title, "C:\\made-up.exe", arch = "x86_64", icon = "none", created = 0, store = s, storeId = it.id) }
    }

    /** Downloads in every state. The running one needs about a minute and makes room for the next. */
    fun queue(scope: CoroutineScope, onStart: () -> Unit) = DownloadQueue(null, scope, onStart = onStart) { d, q ->
        val total = if (d.total > 0) d.total else 9L shl 30
        delay(3000)
        val first = d.done * 100 / total
        for (i in first..100) {
            q.report(LoadProgress(d.key, LoadProgress.LOADING, total * i / 100, total, total * (i - first) / 100))
            delay(700)
        }
    }.apply {
        fun made(store: String, i: Int, state: LoadState, percent: Int, reason: String = "", info: String = "") =
            Download(store, owned(store)[i], state, reason, info = info, done = percent * (92L shl 20), total = 100 * (92L shl 20))
        val more = listOf(
            made(GogApi.STORE, 11, LoadState.WAITING, 12),
            made(EpicApi.STORE, 12, LoadState.WAITING, 0, info = "Epic Games has a newer version of this game (1.2). PanPlay loads that one and keeps the files that did not change."),
            made(EpicApi.STORE, 14, LoadState.WAITING, 0),
            made(GogApi.STORE, 2, LoadState.PAUSED, 41),
            made(EpicApi.STORE, 2, LoadState.PAUSED, 70, "The device is almost full: 180 MiB free. The loaded files are kept. Free some space, then tap Continue."),
            made(EpicApi.STORE, 17, LoadState.FAILED, 5, "The connection to Epic Games failed. The loaded files are kept. (HTTP 503: part of the game)"),
            made(GogApi.STORE, 0, LoadState.DONE, 100), made(EpicApi.STORE, 1, LoadState.DONE, 100)
        )
        restore(more)
    }

    /** [real] with a made-up account. */
    class Api(private val real: StoreApi) : StoreApi by real {
        override suspend fun games(ctx: Context): List<StoreTitle> {
            delay(2500)
            return when ((round[id] ?: 0).also { round[id] = it + 1 } % 3) { 0 -> owned(id) + if (id == EpicApi.STORE) forDevelopers else emptyList(); 1 -> throw UnknownHostException(); else -> emptyList() }
        }
        override suspend fun signOut(ctx: Context) { signedOut += id }
        override suspend fun newest(ctx: Context, game: StoreTitle, language: String) = StoreGame(id, game.id, game.title, "", "1", "", language, false, emptyList())
        override suspend fun content(ctx: Context, game: StoreGame): StoreContent {
            delay(1500)
            return StoreContent(StoreFiles(listOf(StoreFile("game.exe", List(9) { StoreChunk("", 0, null, 1L shl 30) })), emptyList()), emptyList())
        }
    }
}
