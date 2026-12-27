package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Release notes shown once per versionCode. Update these lists each release. What the driver fixes goes in [driver], not in [fixed]. */
object WhatsNew {
    const val DRIVER = "git-521d5e60aa"
    val added = listOf(
        Words(R.string.news_added_swap),
        Words(R.string.news_added_small_textures),
        Words(R.string.news_added_stores),
        Words(R.string.news_added_queue),
        Words(R.string.news_added_steam),
        Words(R.string.news_added_stores_risk),
        Words(R.string.news_added_versions, Words(R.string.settings_title), Words(R.string.settings_tab_components)),
        Words(R.string.news_added_repair),
        Words(R.string.news_added_requirements, Words(R.string.settings_title), Words(R.string.settings_tab_wine)),
        Words(R.string.news_added_missing_file),
        Words(R.string.news_added_emulators),
        Words(R.string.news_added_touch),
        Words(R.string.news_added_shifted_lines),
        Words(R.string.news_added_session_pages),
        Words(R.string.news_added_menu),
        Words(R.string.news_added_frame_generation, Words(R.string.framegen_quality), Words(R.string.framegen_fast), Words(R.string.framegen_balanced), Words(R.string.framegen_high)),
        Words(R.string.news_added_players),
        Words(R.string.news_added_overlay),
        Words(R.string.news_added_driver, "Mesa PanVK 27.0.0-devel ($DRIVER)"),
        Words(R.string.news_added_huds_off, Words(R.string.settings_title), Words(R.string.settings_tab_graphics)),
        Words(R.string.news_added_shown_gpu, Words(R.string.settings_title), Words(R.string.settings_tab_graphics)),
        Words(R.string.news_added_render_api),
        Words(R.string.news_added_search),
        Words(R.string.news_added_game_page, Words(R.string.common_play)),
        Words(R.string.news_added_settings, Words(R.string.settings_title), Words(R.string.settings_tab_about), Words(R.string.settings_tab_license)),
        Words(R.string.news_added_tests_3d),
        Words(R.string.news_added_tests_12)
    )
    val fixed = listOf(
        Words(R.string.news_fixed_container),
        Words(R.string.news_fixed_xbox),
        Words(R.string.news_fixed_clicks),
        Words(R.string.news_fixed_black),
        Words(R.string.news_fixed_files_app),
        Words(R.string.news_fixed_keys),
        Words(R.string.news_fixed_fallout),
        Words(R.string.news_fixed_keyboard, Words(R.string.menu_keyboard)),
        Words(R.string.news_fixed_launcher),
        Words(R.string.news_fixed_explorer)
    )
    val driver = listOf(
        Words(R.string.news_driver_small_textures),
        Words(R.string.news_driver_draw_waits),
        Words(R.string.news_driver_compute),
        Words(R.string.news_driver_lost_writes),
        Words(R.string.news_driver_gpu_hang),
        Words(R.string.news_driver_start_32),
        Words(R.string.news_driver_geometry),
        Words(R.string.news_driver_texture_levels),
        Words(R.string.news_driver_pixel),
        Words(R.string.news_driver_points),
        Words(R.string.news_driver_resolve),
        Words(R.string.news_driver_gradients)
    )

    private const val KEY = "changelog_seen"
    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun shouldShow(c: Context) = prefs(c).getLong(KEY, 0L) < getAppVersionCode(c)
    fun markSeen(c: Context) = prefs(c).edit().putLong(KEY, getAppVersionCode(c)).apply()
}

fun LazyListScope.whatsNew() {
    for ((head, lines) in listOf(Words(R.string.news_added) to WhatsNew.added, Words(R.string.news_fixed) to WhatsNew.fixed, Words(R.string.news_driver, WhatsNew.DRIVER) to WhatsNew.driver)) {
        item { SectionTitle(head.text) }
        items(lines) { Text("• ${it.text}", style = MaterialTheme.typography.bodyMedium) }
    }
}

/** "What's new" dialog: shows once after install or update, then never again for this versionCode. */
@Composable
fun WhatsNewDialog(enabled: Boolean = true) {
    val context = LocalContext.current
    var show by remember { mutableStateOf(WhatsNew.shouldShow(context)) }
    if (!show || !enabled) return
    val close = { WhatsNew.markSeen(context); show = false }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(Lang.s(R.string.news_title, getAppVersion(context))) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                whatsNew()
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(Lang.s(R.string.common_ok)) } }
    )
}
