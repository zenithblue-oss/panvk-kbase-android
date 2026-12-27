// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** "PanPlay x.y.z is available": asks GitHub for the releases of PanPlay and shows the newest one. The user loads and installs it in the browser. */
object AppUpdate {
    const val REPO = "zenithblue-oss/panplay"
    class Release(val version: String, val notes: String)

    private val TAG = Regex("panplay-v(\\d{1,6}\\.\\d{1,6}\\.\\d{1,6})")
    private const val MAX_NOTES = 6000

    /** What [AppUpdateDialog] shows. */
    var found by mutableStateOf<Release?>(null)
    /** Result of the last check by hand. A function: the language may change. */
    var message by mutableStateOf<(() -> String)?>(null); private set
    private var checking = false

    /** Debug builds only (checked in MainActivity): pretend this version is installed (intent extra "appUpdateAs"). */
    var debugInstalledAs: String? = null
    fun installed(c: Context) = debugInstalledAs ?: getAppVersion(c)

    private fun prefs(c: Context) = c.getSharedPreferences("app_update", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("enabled", true)
    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("enabled", on).apply()
    fun skip(c: Context, version: String) = prefs(c).edit().putString("skipped", version).apply()

    /** A last check in the future comes from a clock that was wrong. */
    fun due(now: Long, last: Long) = now - last !in 0 until DriverUpdate.DAY_MS

    /** The page is built from the checked version, not taken from the answer of the server. */
    fun page(r: Release) = "https://github.com/$REPO/releases/tag/panplay-v${r.version}"

    /** The newest final release in a GitHub /releases JSON array, or null. */
    fun newest(json: String): Release? {
        val all = JSONArray(json)
        var best: Release? = null
        for (i in 0 until all.length()) {
            val r = all.getJSONObject(i)
            val version = TAG.matchEntire(r.optString("tag_name"))?.groupValues?.get(1) ?: continue
            if (r.optBoolean("draft") || r.optBoolean("prerelease") || best != null && !DriverUpdate.isNewer(version, best.version)) continue
            best = Release(version, if (r.isNull("body")) "" else plain(r.optString("body")))
        }
        return best
    }

    /** [skipped]: null for a check by hand. */
    fun offered(r: Release?, installed: String, skipped: String?) = r?.takeIf { DriverUpdate.isNewer(it.version, installed) && it.version != skipped }

    /** Markdown with HTML as plain text: headings, lists and the texts of links stay; tables, pictures and tags go. */
    fun plain(markdown: String): String {
        val text = markdown.take(1 shl 16).replace("\r", "")
            .replace(Regex("(?is)<!--.*?-->|<table\\b.*?</table>"), "")
            .replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), "")
            .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("</?[a-zA-Z][^>]*>"), "")
            .replace(Regex("(?m)^\\|.*$"), "")
            .replace(Regex("(?m)^#{1,6} +"), "")
            .replace(Regex("(?m)^( *)[-*+] +"), "$1• ")
            .replace(Regex("\\*\\*|`"), "").replace(Regex("\\\\([*_#|<>\\[\\]])"), "$1")
            .replace(Regex("(?m)[ \\t]+$"), "").replace(Regex("\n{3,}"), "\n\n").trim()
        return if (text.length <= MAX_NOTES) text else text.take(MAX_NOTES).substringBeforeLast('\n').trimEnd() + "\n…"
    }

    /** [manual]: always asks, also for a skipped version, and says what came out. Else at most once a day, and silent on failure. */
    suspend fun check(c: Context, manual: Boolean) {
        val now = System.currentTimeMillis()
        if (if (manual) checking else !enabled(c) || !due(now, prefs(c).getLong("lastCheck", 0L))) return
        prefs(c).edit().putLong("lastCheck", now).apply()
        if (manual) { checking = true; message = { Lang.s(R.string.driver_update_checking) } }
        try {
            val r = withContext(Dispatchers.IO) { newest(DriverUpdate.getText("https://api.github.com/repos/$REPO/releases", 4 shl 20)) }
            val installed = installed(c)
            val offer = offered(r, installed, if (manual) null else prefs(c).getString("skipped", null))
            if (offer != null) found = offer
            if (manual) message = if (offer != null) null else ({ Lang.s(R.string.driver_update_none, installed) })
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (manual) message = null
            throw e
        } catch (e: Exception) {
            if (manual) message = { Lang.s(R.string.driver_update_check_failed, e.message ?: e.javaClass.simpleName) }
        } finally {
            if (manual) checking = false
        }
    }
}

/** Closing it is "Later": the next daily check may bring it again. */
@Composable
fun AppUpdateDialog(onOpen: (String) -> Unit) {
    val r = AppUpdate.found ?: return
    val ctx = LocalContext.current
    val close = { AppUpdate.found = null }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(Lang.s(R.string.app_update_title, r.version)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(Lang.s(R.string.common_label_value, Lang.s(R.string.common_installed), AppUpdate.installed(ctx)), color = MaterialTheme.colorScheme.onSurface)
                if (r.notes.isNotEmpty()) Text(r.notes)
            }
        },
        // Three children of the dialog's own row, which puts them one below the other when they do not fit.
        confirmButton = { Button(onClick = { close(); onOpen(AppUpdate.page(r)) }) { Text(Lang.s(R.string.common_download), textAlign = TextAlign.Center) } },
        dismissButton = {
            TextButton(onClick = { AppUpdate.skip(ctx, r.version); close() }) { Text(Lang.s(R.string.app_update_skip), textAlign = TextAlign.Center) }
            TextButton(onClick = close) { Text(Lang.s(R.string.first_later), textAlign = TextAlign.Center) }
        }
    )
}
