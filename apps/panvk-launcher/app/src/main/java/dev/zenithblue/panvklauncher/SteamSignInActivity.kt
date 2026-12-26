// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.CAuthentication_AllowedConfirmation
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import java.io.IOException
import java.util.Locale

/** The sign-in with a QR code, or with name and password. It goes on while the user is in the Steam app of the same device. */
internal object SteamSignIn {
    sealed interface State
    data object Idle : State
    /** [code]: with a code of [Guard], after the password was right. */
    class Connecting(val code: Boolean = false) : State
    /** Shown until the user has approved it. Whoever approves [url] signs PanPlay in to their account: it must not get into a log. */
    class Code(val url: String) : State
    /** The password was right, and Steam Guard wants one more step. [wrong]: the last code was. */
    class Guard(steps: List<CAuthentication_AllowedConfirmation>, val wrong: Boolean = false) : State {
        private val by = steps.associate { it.confirmationType to it.associatedMessage }
        private val device = EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode in by
        private val app = EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceConfirmation in by
        private val link = EAuthSessionGuardType.k_EAuthSessionGuardType_EmailConfirmation in by
        /** Nothing more to do: the account has no Steam Guard. */
        val none = EAuthSessionGuardType.k_EAuthSessionGuardType_None in by
        /** Goes on without a code. */
        val waits = app || link
        val takesCode = device || EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode in by
        val waitText get() = if (app) "Approve the sign-in in the Steam app on your phone." else "Steam sent an e-mail${to(EAuthSessionGuardType.k_EAuthSessionGuardType_EmailConfirmation)}. Open the link in it."
        val codeText get() = if (device) "Enter the code from the Steam app: tap Steam Guard there." else "Steam sent an e-mail${to(EAuthSessionGuardType.k_EAuthSessionGuardType_EmailCode)}. Enter the code from it."

        /** Steam sends a masked address, or only the part after the "@", or nothing. */
        private fun to(type: EAuthSessionGuardType) = by[type].orEmpty().let { if (it.isEmpty() || '@' in it) it else "your address at $it" }.let { if (it.isEmpty()) "" else " to $it" }
    }
    data object Done : State
    class Failed(val text: String) : State

    private const val RETRIES = 5
    private val device = "PanPlay (${Build.MODEL})"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var codes = Channel<String>(Channel.CONFLATED)
    var state by mutableStateOf<State>(Idle); private set

    fun start(ctx: Context) { start(ctx) { it.beginSignIn(device) } }

    /** Takes [password] and empties it when Steam has it, and at the latest at the end of the sign-in. */
    fun start(ctx: Context, name: String, password: CharArray) {
        start(ctx) { it.beginSignIn(device, name, password) }.invokeOnCompletion { password.fill('\u0000') }
    }

    private fun start(ctx: Context, begin: suspend (SteamAuth) -> SteamSession): Job {
        val app = ctx.applicationContext
        job?.cancel()
        state = Connecting()
        val mine = Channel<String>(Channel.CONFLATED).also { codes = it }
        return scope.launch {
            state = try {
                val t = run(if (StoreDemo.on) ({ StoreDemo.Auth() }) else ({ SteamLink.open() }), begin, mine) { state = it }
                if (StoreDemo.on) StoreDemo.signIn(SteamApi.STORE)
                else {
                    StoreTokens.save(app, SteamApi.STORE, t)
                    SteamNet.reset()
                }
                Done
            } catch (e: CancellationException) { throw e }
            catch (e: UserMessage) { Failed(e.text) }
            catch (e: IOException) { Failed("The connection to Steam failed. Check your internet connection and try again. (${e.message})") }
        }.also { job = it }
    }

    fun stop() { job?.cancel(); job = null; state = Idle }

    fun send(code: String) { state = Connecting(code = true); codes.trySend(code) }

    /** A whole sign-in. [codes]: what the user enters while [show] has a [Guard]. */
    @OptIn(ExperimentalCoroutinesApi::class) // onTimeout: a timeout around receive() could lose a code
    internal suspend fun run(open: suspend () -> SteamAuth, begin: suspend (SteamAuth) -> SteamSession, codes: ReceiveChannel<String>, show: (State) -> Unit): Tokens {
        var link = open()
        try {
            val session = begin(link)
            if (session.url.isNotEmpty()) show(qr(session.url))
            else Guard(session.steps).let {
                if (!it.none && !it.waits && !it.takesCode) throw UserMessage("Steam asks for a step that PanPlay does not know. Use the QR code.")
                if (!it.none) show(it)
            }
            var lost = 0
            var code: String? = null
            while (true) {
                if (code != null) delay(session.wait) // the connection broke before Steam had it
                else code = select { codes.onReceive { it }; onTimeout(session.wait) { null } }
                // Android may have closed the connection while the user was in the Steam app. The sign-in is still valid.
                val a = try {
                    if (code != null && !link.sendCode(session, code)) show(Guard(session.steps, wrong = true))
                    code = null
                    link.pollSignIn(session).also { lost = 0 }
                } catch (e: UserMessage) { throw e } catch (e: IOException) {
                    link.close()
                    if (++lost > RETRIES) throw e
                    try { link = open() } catch (e: IOException) { if (lost == RETRIES) throw e }
                    continue
                }
                if (a.newClientId != 0L) session.id = a.newClientId
                if (a.newChallengeUrl.isNotEmpty()) show(qr(a.newChallengeUrl))
                if (a.refreshToken.isNotEmpty()) return SteamApi.tokens(a.accountName, a.refreshToken)
            }
        } finally { link.close() }
    }

    private fun qr(url: String): Code {
        if (!url.startsWith("https://") || url.length > QrCode.MAX) throw UserMessage("Steam did not send the expected answer. Try again.")
        return Code(url)
    }
}

/** Shows [SteamSignIn], with the QR code or with name and password. RESULT_OK: signed in. */
class SteamSignInActivity : ComponentActivity() {
    private var accepted by mutableStateOf(false)
    private var byPassword by mutableStateOf(false)
    private var hint by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storesEnabled(this) // sets StoreDemo.on, also when Android starts the app with this page
        // The demo has nothing to hide, and its pictures show the design.
        if (!StoreDemo.on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        accepted = savedInstanceState?.getBoolean("accepted") == true
        byPassword = savedInstanceState?.getBoolean("byPassword") == true
        if (accepted && !byPassword && SteamSignIn.state is SteamSignIn.Idle) SteamSignIn.start(this) // the app was restarted
        setContent {
            PanvkTheme(mode = UiPrefs.theme(this), dynamic = UiPrefs.dynamic(this)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screen() }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("accepted", accepted)
        outState.putBoolean("byPassword", byPassword)
    }

    override fun onDestroy() {
        if (isFinishing) SteamSignIn.stop()
        super.onDestroy()
    }

    /** The other way ends the sign-in that waits. */
    private fun choose(password: Boolean) {
        if (byPassword == password) return
        byPassword = password
        hint = ""
        if (password) SteamSignIn.stop() else SteamSignIn.start(this)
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
        var name by rememberSaveable { mutableStateOf("") }
        LaunchedEffect(state) { if (state is SteamSignIn.Done) { setResult(RESULT_OK); finish() } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Sign in to Steam", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = { finish() }) { Text("Close") }
            }
            if (accepted) {
                SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
                    listOf("QR code", "Password").forEachIndexed { i, label ->
                        SegmentedButton(selected = byPassword == (i == 1), onClick = { choose(i == 1) }, shape = SegmentedButtonDefaults.itemShape(i, 2), modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
                    }
                }
                val busy = state is SteamSignIn.Connecting && !state.code
                if (byPassword && (busy || state is SteamSignIn.Idle || state is SteamSignIn.Failed)) PasswordForm(name, { name = it }, (state as? SteamSignIn.Failed)?.text.orEmpty(), busy)
                when (state) {
                    is SteamSignIn.Idle -> {}
                    is SteamSignIn.Connecting -> {
                        BusyCard("Connecting to Steam…")
                        if (byPassword) TextButton(onClick = { SteamSignIn.stop() }) { Text("Cancel") }
                    }
                    is SteamSignIn.Done -> BusyCard("Signed in")
                    is SteamSignIn.Failed -> if (!byPassword) {
                        ErrorBanner(state.text)
                        Button(onClick = { hint = ""; SteamSignIn.start(this@SteamSignInActivity) }) { Text("Try again") }
                    }
                    is SteamSignIn.Guard -> GuardStep(state)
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
        }
        if (!accepted) SignInWarning("Steam", "You approve the sign-in in Valve's Steam app, or enter your name and password here. The password goes only to Steam, and PanPlay does not keep it.",
            onAccept = { accepted = true; SteamSignIn.start(this) }, onCancel = { finish() })
    }

    /**
     * [error]: why the last try failed. [busy]: Steam checks the password. The form stays until then, because Android offers to save
     * the password when the form goes away. The password is only in "secret", which is never saved, and nothing can be copied from its field.
     */
    @Composable
    private fun PasswordForm(name: String, onName: (String) -> Unit, error: String, busy: Boolean) {
        val secret = remember { TextFieldState() }
        var shown by remember { mutableStateOf(false) }
        fun signIn() {
            if (name.isBlank() || secret.text.isEmpty()) return
            val password = CharArray(secret.text.length) { secret.text[it] }
            SteamSignIn.start(this, name.trim(), password)
        }
        val autofill = LocalAutofillManager.current
        LaunchedEffect(busy) { if (!busy) { secret.clearText(); autofill?.cancel() } } // refused: nothing to save
        val field = Modifier.widthIn(max = 480.dp).fillMaxWidth()
        if (error.isNotEmpty()) ErrorBanner(error)
        OutlinedTextField(
            name, onName, field.semantics { contentType = ContentType.Username }, enabled = !busy, label = { Text("Steam account name") }, singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next)
        )
        OutlinedSecureTextField(
            secret, field.semantics { contentType = ContentType.Password }, enabled = !busy, label = { Text("Password") },
            textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
            trailingIcon = {
                IconButton(onClick = { shown = !shown }) {
                    Icon(if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = if (shown) "Hide the password" else "Show the password")
                }
            },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            onKeyboardAction = { signIn() }
        )
        Text("Your password goes only to Steam. PanPlay does not keep it.", style = MaterialTheme.typography.bodySmall)
        if (StoreDemo.on) Text(StoreDemo.SIGN_IN, style = MaterialTheme.typography.bodySmall)
        Button(onClick = ::signIn, enabled = !busy && name.isNotBlank() && secret.text.isNotEmpty(), modifier = field.heightIn(min = 48.dp)) { Text("Sign in") }
    }

    @Composable
    private fun GuardStep(g: SteamSignIn.Guard) {
        var typing by remember { mutableStateOf(!g.waits || g.wrong) }
        var code by remember { mutableStateOf("") }
        fun send() { if (code.isNotBlank()) SteamSignIn.send(code.trim().uppercase(Locale.ROOT)) }
        if (g.wrong) ErrorBanner("The code is wrong or too old. Enter a new one.")
        if (g.waits) {
            Text(g.waitText)
            BusyCard("Waiting for your approval…")
        }
        if (typing) {
            val field = Modifier.widthIn(max = 480.dp).fillMaxWidth()
            Text(g.codeText)
            OutlinedTextField(
                code, { code = it }, field, label = { Text("Steam Guard code") }, singleLine = true,
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { send() })
            )
            Button(onClick = ::send, enabled = code.isNotBlank(), modifier = field.heightIn(min = 48.dp)) { Text("Sign in") }
        } else if (g.takesCode) OutlinedButton(onClick = { typing = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Enter a code instead") }
        TextButton(onClick = { SteamSignIn.stop() }) { Text("Cancel") }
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
