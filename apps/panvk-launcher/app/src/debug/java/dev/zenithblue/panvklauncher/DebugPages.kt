// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Intent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * Pages that a person sees only once, without touching any data. Nothing is unpacked, stored or allowed. For adb, on the MainActivity:
 *     --ez first_start true   the pages of the first start with a set-up of about 25 s that does nothing
 *         --es page WELCOME   begins there (LANGUAGE, WELCOME, SETUP, ACCESS, DONE)
 *         --ez no_mali true   a phone with another GPU
 *         --ez no_space true  too little space, until "Check again"
 *         --ez fail true      the first try fails, the next one succeeds
 *     --ez steam_consent true the question before Steam's program runs in the background
 */
internal fun debugPages(activity: ComponentActivity, intent: Intent?): Boolean {
    fun on(name: String) = intent?.getBooleanExtra(name, false) == true
    val consent = on("steam_consent")
    if (!consent && !on("first_start")) return false
    activity.setContent {
        PanvkTheme(UiPrefs.theme(activity), UiPrefs.dynamic(activity)) {
            activity.EdgeToEdge()
            Surface {
                if (consent) QuestionDialog(SteamHost.TITLE, SteamHost.QUESTION, Lang.s(R.string.steam_host_allow), {}, Lang.s(R.string.common_not_now), {}) { activity.finish() }
                else {
                    val first = kept ?: FirstStart(FirstPage.entries.find { it.name == intent?.getStringExtra("page") } ?: FirstPage.LANGUAGE) {}.also { kept = it }
                    LaunchedEffect(first.running) { if (first.running) pretend(first, on("fail")) }
                    FirstStartPages(first, remember { PretendPhone(activity, on("no_mali"), on("no_space")) }, listOf("[12:00:00] Installing bundled Proton...", "[12:00:09] Installation failed: this is a test")) {
                        kept = null
                        language?.let { Lang.set(it, save = false) }
                        language = null
                        activity.finish()
                    }
                }
            }
        }
    }
    return true
}

/** Outlives a turned phone, as the real one does. */
private var kept: FirstStart? = null
private var tries = 0
/** The real choice, while the pages show another one. */
private var language: String? = null

private suspend fun pretend(first: FirstStart, fail: Boolean) {
    val parts = listOf(R.string.component_rootfs, R.string.component_proton, R.string.component_dxvk)
    for (i in 1..100) {
        first.part = Words(parts[(i - 1) / 34])
        first.unpacked = i / 100f
        delay(120)
        if (fail && tries == 0 && i == 60) { tries++; return first.fail { Lang.s(R.string.component_install_failed, "this is a test") } }
    }
    delay(13_000)
    tries = 0
    first.succeeded()
}

private class PretendPhone(private val activity: ComponentActivity, private val noMali: Boolean, private val noSpace: Boolean) : FirstPhone(activity) {
    private var checks = 0
    private var files by mutableStateOf(false)
    private var notes by mutableStateOf(false)
    override fun mali() = !noMali && super.mali()
    override fun space() = Space(3_020_000_000, if (noSpace && ++checks < 3) 1_450_000_000 else 45_200_000_000)
    override fun files() = files
    override fun askFiles(legacy: () -> Unit) { files = true }
    override fun notifications(): Boolean? = super.notifications()?.let { notes }
    override fun askNotifications() { notes = true }
    override fun language(choice: String) { language = language ?: Lang.choice; Lang.set(choice, save = false) }
    override fun openStorage() = Toast.makeText(activity, "Storage settings", Toast.LENGTH_SHORT).show()
}
