// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.View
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
import org.json.JSONException
import org.json.JSONTokener
import java.security.SecureRandom

/** PanPlay reads the one-time code from the address of GOG's last page. */
class GogSignInActivity : StoreSignInActivity("GOG") {
    private val state = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    override fun startUrl() = GogApi.signInUrl(state)
    override fun isLast(url: String) = url.startsWith(GogApi.SIGNED_IN)
    override fun last(url: String) = finish(GogApi.loginCode(url, state)) { GogApi.signIn(this, it) }
}

/** Epic's last page is a JSON text with the one-time code: it loads, but the user does not see it. */
class EpicSignInActivity : StoreSignInActivity("Epic") {
    override fun startUrl() = EpicApi.signInUrl()
    override fun isLast(url: String) = false
    override fun started(url: String) { web?.visibility = if (url.startsWith(EpicApi.SIGNED_IN)) View.INVISIBLE else View.VISIBLE }
    override fun finished(url: String) {
        if (url.startsWith(EpicApi.SIGNED_IN)) web?.evaluateJavascript("document.documentElement.textContent") { text ->
            val page = try { JSONTokener(text).nextValue().toString() } catch (_: JSONException) { "" }
            finish(EpicApi.loginCode(page)) { EpicApi.signIn(this, it) }
        }
    }
}

/**
 * The store's own sign-in page in a WebView, after a warning that the user must accept. PanPlay only reads the one-time code from
 * the last page; it never sees the password. RESULT_OK: signed in.
 */
abstract class StoreSignInActivity(private val label: String) : ComponentActivity() {
    private enum class Step { WARNING, PAGE, BUSY, FAILED }

    protected abstract fun startUrl(): String
    /** The last page does not load: its address is enough, and [last] gets it. */
    protected abstract fun isLast(url: String): Boolean
    protected open fun last(url: String) {}
    protected open fun started(url: String) {}
    protected open fun finished(url: String) {}

    private var step by mutableStateOf(Step.WARNING)
    private var host by mutableStateOf("")
    private var error by mutableStateOf("")
    protected var web: WebView? = null; private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    @SuppressLint("SetJavaScriptEnabled") // the page needs it; there is no JavaScript interface to the app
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
                if (!finishPage(url)) { host = Uri.parse(url).host.orEmpty(); started(url) }
            }

            override fun onPageFinished(view: WebView, url: String) { if (step == Step.PAGE) finished(url) }
        }
        // Without this, messages of the page go to logcat together with its address.
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage) = true
        }
        // Left when the app died on this page. Load only after that, or the new cookies could be deleted too.
        forgetPage { w.loadUrl(startUrl()) }
        step = Step.PAGE
    }

    /** True if [url] is the store's page after the sign-in. */
    private fun finishPage(url: String): Boolean = isLast(url).also { if (it) last(url) }

    /** Only the first call counts. [code]: null if the page did not have it. */
    protected fun finish(code: String?, signIn: suspend (String) -> Unit) {
        if (step != Step.PAGE) return
        web?.stopLoading()
        forgetPage()
        if (code == null) fail("$label did not send the expected answer. Try again.")
        else work {
            signIn(code)
            setResult(RESULT_OK)
            finish()
        }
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
            catch (t: Throwable) { fail((t as? UserMessage)?.text ?: "The connection to $label failed. (${t.message ?: t.javaClass.simpleName})") }
        }
    }

    @Composable
    private fun Screen() {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (step == Step.PAGE) host else "Sign in to $label", maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp)
                )
                TextButton(onClick = { finish() }) { Text("Close") }
            }
            when (step) {
                Step.WARNING -> SignInWarning(label, "You sign in on $label's own page. PanPlay never sees or stores your password.", onAccept = { openPage() }, onCancel = { finish() })
                Step.PAGE -> web?.let { w -> AndroidView(factory = { w }, modifier = Modifier.fillMaxSize()) }
                Step.BUSY -> BusyCard("Connecting to $label…", modifier = Modifier.padding(16.dp))
                Step.FAILED -> ErrorBanner(error, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

/** The risk for the account, before each sign-in. [how]: where the user signs in, and what happens with the password. */
@Composable
internal fun SignInWarning(label: String, how: String, onAccept: () -> Unit, onCancel: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel,
    title = { Text("Before you sign in to $label") },
    text = {
        Text(
            "PanPlay is not made or approved by $label. $label offers no official way for other apps to download your games. " +
                "PanPlay uses the same connection as $label's own program.\n\n" +
                "$label's terms do not allow every program to do this. $label could block the sign-in or limit your account. " +
                "PanPlay cannot help you with that.\n\n" +
                "$how It stores a sign-in key, encrypted, on this device only.",
            Modifier.verticalScroll(rememberScrollState())
        )
    },
    confirmButton = { TextButton(onClick = onAccept) { Text("I accept, continue") } },
    dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
)
