package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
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

/** Release notes shown once per versionCode. Update these two lists each release. */
object WhatsNew {
    val added = listOf(
        "Choose the versions of DXVK, vkd3d-proton, FEX, Box64 and Proton, for all games or for one game. Download other versions in Components",
        "Damaged Windows files can be repaired, or made new. Your saves are kept",
        "Newer FEX 2611.1 and Box64 0.4.5-2",
        "New touch controls: edit, import and export layouts, for all games or for one game",
        "Changed how the picture reaches the screen, to prevent shifted lines on some phones",
        "A new menu beside the game, and vibration of the phone for game rumble",
        "Newer Mesa PanVK 27.0.0-devel driver",
        "DXVK HUD and MangoHud are now off by default. Switch them on in Settings, Graphics",
        "Search and a list view on the Games page",
        "New 3D tests for Direct3D 8, 9, 10 and 11, and folders for the built-in tests",
        "More built-in tests for Direct3D 12 feature levels 12_0, 12_1 and 12_2",
    )
    val fixed = listOf(
        "When Windows files were damaged, PanPlay could delete the Wine container with its saves",
        "Games with the Xbox pad layout sometimes did not start",
        "Clicks and keys were lost in some games",
        "The picture went black when Android opened the game screen again, for example after a font size change",
        "Deleting a Wine folder in the Files app could also delete files in Download",
        "Games should now start on Pixel phones with a Mali-G715, where PanPlay found no usable Vulkan driver",
        "PanPlay's log recorded the keys pressed in games, and session reports included it. Keys are no longer recorded, and the old logs are deleted",
    )

    private const val KEY = "changelog_seen"
    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun shouldShow(c: Context) = prefs(c).getLong(KEY, 0L) < getAppVersionCode(c)
    fun markSeen(c: Context) = prefs(c).edit().putLong(KEY, getAppVersionCode(c)).apply()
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
        title = { Text("What's new in ${getAppVersion(context)}") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((head, lines) in listOf("Added" to WhatsNew.added, "Fixed" to WhatsNew.fixed)) {
                    item { SectionTitle(head) }
                    items(lines) { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("OK") } }
    )
}
