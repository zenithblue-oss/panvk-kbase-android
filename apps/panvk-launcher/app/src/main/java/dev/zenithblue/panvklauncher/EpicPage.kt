// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.net.URI
import java.net.URISyntaxException

/**
 * The web links that programs in Wine open, see [ContainerManager.BROWSER_VALUE]. A game's sign-in to Epic can wait until the user accepts
 * something on Epic's page, so that page can be opened, but only by the user. All other links stay closed.
 * A link can hold a sign-in code: it is only in memory, and [take] keeps it out of the log.
 */
internal object EpicPage {
    /** Before the link, in the output of Wine. */
    const val MARK = "PanPlay-link:"
    const val MAX = 2048

    /** [ask]: the notice is on the screen. [quiet]: the user does not want another one in this session. */
    class Page(val link: String, val ask: Boolean, val quiet: Boolean, val seen: Set<String>)

    /** The newest page of Epic that the game of this session has asked for. */
    val page = MutableStateFlow<Page?>(null)

    /** [line] of Wine's output as it goes into the log. Any thread. */
    fun take(line: String): String {
        val at = line.indexOf(MARK)
        if (at < 0) return line
        val link = line.substring(at + MARK.length)
        val epic = isEpic(link)
        if (epic) page.update {
            val new = it == null || link !in it.seen
            Page(link, it?.ask == true || new && it?.quiet != true, it?.quiet == true, it?.seen.orEmpty() + link)
        }
        val place = place(link)?.let { it.host + it.rawPath }?.take(200) ?: "unreadable address"
        return line.substring(0, at) + (if (epic) "Web page of Epic, only opened by the user: " else "Web page not opened: ") + place
    }

    /** Any program in Wine can name a link, so this looks at the parsed host. */
    fun isEpic(link: String): Boolean {
        if (link.length > MAX || link.any { it !in '!'..'~' }) return false
        val u = place(link) ?: return false
        val host = u.host.lowercase()
        return u.scheme.equals("https", true) && u.rawUserInfo == null && u.port in setOf(-1, 443) && (host == "epicgames.com" || host.endsWith(".epicgames.com"))
    }

    /** Without the part after ? or #: it is not needed for the host, and [URI] refuses some characters there that browsers take. */
    private fun place(link: String): URI? = try { URI(link.substringBefore('?').substringBefore('#')).takeIf { it.host != null } } catch (_: URISyntaxException) { null }

    /** For the question to the user. */
    fun host(link: String) = place(link)?.host.orEmpty().lowercase()

    fun notNow() = page.update { it?.run { Page(link, false, true, seen) } }

    /** In Android's browser: PanPlay's own sign-in page forgets the user each time, and a browser shows the address. */
    fun open(ctx: Context) {
        val link = page.value?.link ?: return
        page.update { it?.run { Page(this.link, false, quiet, seen) } }
        val opened = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE)) }.isSuccess
        if (!opened) Toast.makeText(ctx, "No browser could be opened.", Toast.LENGTH_LONG).show()
    }

    /** After the game. */
    fun forget() { page.value = null }
}

/** The notice over the game and over its loading page. A window of its own, so the game goes on but gets no input meanwhile. */
internal fun epicPageNotice(a: ComponentActivity) = ComposeView(a).apply {
    setContent {
        val page by EpicPage.page.collectAsState()
        val session by SessionFlow.view.collectAsState()
        val runs = session?.phase == SessionPhase.LOADING || session?.phase == SessionPhase.PLAYING
        val link = page?.takeIf { runs && it.ask }?.link
        if (link != null) PanvkTheme(mode = "dark", dynamic = UiPrefs.dynamic(a)) {
            AlertDialog(
                onDismissRequest = { EpicPage.notNow() },
                title = { Text("Epic needs your approval for this game") },
                text = {
                    Text(
                        "Do you want to visit ${EpicPage.host(link)} in your browser? The game wants to open a page there. Read it and decide yourself; " +
                            "you may have to sign in. The game goes on meanwhile. Then come back to PanPlay.\n\n" +
                            "You also find the page in the menu of the game, under Session."
                    )
                },
                confirmButton = { TextButton(onClick = { EpicPage.open(a) }) { Text("Open in browser") } },
                dismissButton = { TextButton(onClick = { EpicPage.notNow() }) { Text("Not now") } },
                properties = DialogProperties(dismissOnClickOutside = false) // it can appear while the user taps in the game
            )
        }
    }
}
