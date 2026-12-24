// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.security.SecureRandom
import java.util.Locale

/**
 * GOG's own sign-in page in a WebView, after a warning that the user must accept. PanPlay only reads the one-time code from
 * the address of GOG's last page; it never sees the password. RESULT_OK: signed in.
 */
class GogSignInActivity : ComponentActivity() {
    companion object {
        /** Boolean: show the numbers of the check with a real account (docs/plans/panplay-stores.md, 14.5) after the sign-in. */
        const val EXTRA_CHECK = "gogCheck"
    }

    private enum class Step { WARNING, PAGE, BUSY, FAILED, CHECK }

    private val state = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private var step by mutableStateOf(Step.WARNING)
    private var host by mutableStateOf("")
    private var error by mutableStateOf("")
    private var web: WebView? = null

    // For EXTRA_CHECK only.
    private var games by mutableStateOf(emptyList<GogGame>())
    private var numbers by mutableStateOf("")
    private val check get() = intent.getBooleanExtra(EXTRA_CHECK, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (check && StoreTokens.load(this, GogApi.STORE) != null) listGames()
        setContent {
            PanvkTheme(mode = UiPrefs.theme(this), dynamic = UiPrefs.dynamic(this)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Screen() }
            }
        }
    }

    override fun onDestroy() {
        web?.let {
            it.stopLoading()
            it.clearCache(true)
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
            forgetPage()
        }
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled") // GOG's page needs it; there is no JavaScript interface to the app
    private fun openPage() {
        val w = try {
            // PanPlay ships a debuggable app: without this, the page could be read over USB.
            WebView.setWebContentsDebuggingEnabled(false)
            WebView(this)
        } catch (_: Throwable) { fail("Android System WebView is missing."); return }
        web = w
        // Compose would take "wrap content". The page then gets a window of height 0 and stays white.
        w.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && (finishPage(request.url.toString()) || request.url.scheme != "https")

            // Also here: Android does not ask above for every kind of load.
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (!finishPage(url)) host = Uri.parse(url).host.orEmpty()
            }
        }
        // Without this, messages of the page go to logcat together with its address.
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage) = true
        }
        // Left when the app died on this page. Load only after that, or the new cookies could be deleted too.
        forgetPage { w.loadUrl(GogApi.signInUrl(state)) }
        step = Step.PAGE
    }

    /** True if [url] is GOG's page after the sign-in. Takes the code from it once. */
    private fun finishPage(url: String): Boolean {
        if (!url.startsWith(GogApi.SIGNED_IN)) return false
        if (step != Step.PAGE) return true
        web?.stopLoading()
        forgetPage()
        val code = GogApi.loginCode(url, state)
        if (code == null) fail("GOG did not send the expected answer. Try again.")
        else work {
            GogApi.signIn(this, code)
            setResult(RESULT_OK)
            if (check) listGames() else finish()
        }
        return true
    }

    /** The tokens are enough: nothing of the page stays. */
    private fun forgetPage(then: () -> Unit = {}) {
        CookieManager.getInstance().apply { removeAllCookies { flush(); then() } }
        WebStorage.getInstance().deleteAllData()
    }

    private fun fail(text: String) { error = text; step = Step.FAILED }

    private fun work(block: suspend () -> Unit) {
        step = Step.BUSY
        lifecycleScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (t: Throwable) { fail((t as? UserMessage)?.text ?: "The connection to GOG failed. (${t.message ?: t.javaClass.simpleName})") }
        }
    }

    @Composable
    private fun Screen() {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (step == Step.PAGE) host else "Sign in to GOG", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp)
                )
                TextButton(onClick = { finish() }) { Text("Close") }
            }
            when (step) {
                Step.WARNING -> Warning()
                Step.PAGE -> web?.let { w -> AndroidView(factory = { w }, modifier = Modifier.fillMaxSize()) }
                Step.BUSY -> BusyCard("Connecting to GOG…", modifier = Modifier.padding(16.dp))
                Step.FAILED -> ErrorBanner(error, modifier = Modifier.padding(16.dp))
                Step.CHECK -> Check()
            }
        }
    }

    @Composable
    private fun Warning() = AlertDialog(
        onDismissRequest = { finish() },
        title = { Text("Before you sign in to GOG") },
        text = {
            Text(
                "PanPlay is not made or approved by GOG. GOG offers no official way for other apps to download your games. " +
                    "PanPlay uses the same connection as GOG's own program.\n\n" +
                    "GOG's terms do not allow every program to do this. GOG could block the sign-in or limit your account. " +
                    "PanPlay cannot help you with that.\n\n" +
                    "You sign in on GOG's own page. PanPlay never sees or stores your password. " +
                    "It stores a sign-in key, encrypted, on this device only.",
                Modifier.verticalScroll(rememberScrollState())
            )
        },
        confirmButton = { TextButton(onClick = { openPage() }) { Text("I accept, continue") } },
        dismissButton = { TextButton(onClick = { finish() }) { Text("Cancel") } }
    )

    // ---- check with a real account -----------------------------------------------------------------------------
    // shortcut: only numbers. Remove it when the Stores page exists (step 7). In a build with -PgogCheck=true:
    // adb shell am start -n dev.zenithblue.panvklauncher/.GogSignInActivity --ez gogCheck true

    private fun listGames() = work { games = GogApi.games(this); step = Step.CHECK }

    private fun countFiles(g: GogGame) = work {
        val files = GogApi.files(GogApi.build(this, g.id).link, Locale.getDefault().toLanguageTag()).second.files
        numbers = "Files: ${files.size}, bytes: ${files.sumOf { f -> f.chunks.sumOf { it.size } }}"
        step = Step.CHECK
    }

    @Composable
    private fun Check() = LazyColumn(Modifier.fillMaxSize().padding(16.dp)) {
        item { Text("Windows games: ${games.size}. Tap a small one to read its file list.\n$numbers") }
        items(games) { g -> TextButton(onClick = { countFiles(g) }) { Text(g.title) } }
    }
}
