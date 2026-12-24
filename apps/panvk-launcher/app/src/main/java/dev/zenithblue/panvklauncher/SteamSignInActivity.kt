// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

/** The sign-in with a QR code. It goes on while the user is in the Steam app of the same device. */
object SteamSignIn {
    sealed interface State
    data object Connecting : State
    /** Shown until the user has approved it. Whoever approves [url] signs PanPlay in to their account: it must not get into a log. */
    class Code(val url: String) : State
    data object Done : State
    class Failed(val text: String) : State

    private const val RETRIES = 5
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    var state by mutableStateOf<State>(Connecting); private set

    fun start(ctx: Context) {
        val app = ctx.applicationContext
        job?.cancel()
        state = Connecting
        job = scope.launch {
            state = try { run(app); Done } catch (e: CancellationException) { throw e }
            catch (e: UserMessage) { Failed(e.text) }
            catch (e: IOException) { Failed("The connection to Steam failed. Check your internet connection and try again. (${e.message})") }
        }
    }

    fun stop() { job?.cancel(); job = null; state = Connecting }

    private suspend fun run(ctx: Context) {
        var link = SteamLink.open()
        try {
            val session = link.beginSignIn("PanPlay (${Build.MODEL})")
            var id = session.clientID
            var lost = 0
            show(session.challengeUrl)
            while (true) {
                delay((session.pollingInterval * 1000).toLong().coerceIn(2_000, 30_000))
                // Android may have closed the connection while the user was in the Steam app. The code is still valid.
                val a = try { link.pollSignIn(id, session.requestID).also { lost = 0 } } catch (e: UserMessage) { throw e } catch (e: IOException) {
                    link.close()
                    if (++lost > RETRIES) throw e
                    try { link = SteamLink.open() } catch (e: IOException) { if (lost == RETRIES) throw e }
                    continue
                }
                if (a.newClientId != 0L) id = a.newClientId
                if (a.newChallengeUrl.isNotEmpty()) show(a.newChallengeUrl)
                if (a.refreshToken.isNotEmpty()) {
                    StoreTokens.save(ctx, SteamApi.STORE, SteamApi.tokens(a.accountName, a.refreshToken))
                    SteamNet.reset()
                    return
                }
            }
        } finally { link.close() }
    }

    private fun show(url: String) {
        if (!url.startsWith("https://") || url.length > QrCode.MAX) throw UserMessage("Steam did not send the expected answer. Try again.")
        state = Code(url)
    }
}

/** Shows the QR code of [SteamSignIn]. PanPlay has no field for a password. RESULT_OK: signed in. */
class SteamSignInActivity : ComponentActivity() {
    private var accepted by mutableStateOf(false)
    private var hint by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accepted = savedInstanceState?.getBoolean("accepted") == true
        if (accepted && SteamSignIn.state is SteamSignIn.Connecting) SteamSignIn.start(this) // the app was restarted
        setContent {
            PanvkTheme(mode = UiPrefs.theme(this), dynamic = UiPrefs.dynamic(this)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screen() }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("accepted", accepted)
    }

    override fun onDestroy() {
        if (isFinishing) SteamSignIn.stop()
        super.onDestroy()
    }

    /** The user cannot scan the screen of the device that they hold: its Steam app opens the link of the code. */
    private fun openSteamApp(url: String) {
        hint = try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(STEAM_APP))
            "Approve the sign-in in the Steam app, then come back."
        } catch (_: ActivityNotFoundException) {
            "The Steam app on this device did not open the code. Install or update it, or scan the code with the Steam app on another phone."
        }
    }

    @Composable
    private fun Screen() {
        val state = SteamSignIn.state
        LaunchedEffect(state) { if (state is SteamSignIn.Done) { setResult(RESULT_OK); finish() } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Sign in to Steam", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { finish() }) { Text("Close") }
            }
            if (accepted) when (state) {
                is SteamSignIn.Connecting -> BusyCard("Connecting to Steam…")
                is SteamSignIn.Done -> BusyCard("Signed in")
                is SteamSignIn.Failed -> {
                    ErrorBanner(state.text)
                    Button(onClick = { hint = ""; SteamSignIn.start(this@SteamSignInActivity) }) { Text("Try again") }
                }
                is SteamSignIn.Code -> {
                    Text("Scan this code in the Steam app on your phone: Steam Guard, Scan a QR code. Then approve the sign-in.")
                    Code(state.url)
                    Text("Is the Steam app on this device?")
                    Button(onClick = { openSteamApp(state.url) }) { Text("Open in the Steam app") }
                    if (hint.isNotEmpty()) Text(hint)
                    BusyCard("Waiting for your approval…")
                }
            }
        }
        if (!accepted) SignInWarning("Steam", "You approve the sign-in in Valve's Steam app. PanPlay never asks for your password.",
            onAccept = { accepted = true; SteamSignIn.start(this) }, onCancel = { finish() })
    }

    @Composable
    private fun Code(url: String) {
        val rows = remember(url) { QrCode.encode(url) }
        // Always dark on white with a white border, also in the dark theme: many readers need that.
        Canvas(Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f).background(Color.White).semantics { contentDescription = "QR code for the Steam app" }) {
            val cell = size.width / (QrCode.SIZE + 8)
            for ((r, row) in rows.withIndex()) for ((c, dark) in row.withIndex())
                if (dark) drawRect(Color.Black, Offset((c + 4) * cell, (r + 4) * cell), Size(cell + 0.5f, cell + 0.5f)) // no gaps between modules
        }
    }

    private companion object { const val STEAM_APP = "com.valvesoftware.android.steam.community" }
}
