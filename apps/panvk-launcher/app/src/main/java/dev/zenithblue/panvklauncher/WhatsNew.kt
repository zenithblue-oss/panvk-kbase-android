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
    val added = listOf(
        "Performance overlay: also shows how much swap the phone uses",
        "Fallout 4 on Mali-G615 and G715: small textures need less memory",
        "GOG, Steam and Epic: a page for each store. Sign in, see your Windows games, download them and start them from the Games page",
        "Downloads from the stores in a queue that you can pause and continue. An interrupted download goes on where it stopped",
        "Valve's own Steam program can be installed too, for the games that need it",
        "The stores have not approved PanPlay and could limit your account: you use them at your own risk. Older GOG games cannot be installed yet, games with anti-cheat may not start, and some Epic games need your approval in the browser",
        "Choose the versions of DXVK, vkd3d-proton, FEX, Box64 and Proton, for all games or for one game. Download other versions in Settings, Components",
        "Damaged Windows files can be repaired, or made new. Your saves are kept",
        "Game requirements: install .NET (Wine Mono), OpenAL, PhysX, Visual C++ and DirectX files from their makers, for games that need them. New, and not tested with many games yet. In Settings, Wine",
        "When a game ends because a Windows file is missing, PanPlay names the file",
        "Newer FEX 2611.1 and Box64 0.4.5-2",
        "New touch controls: edit, import and export layouts, for all games or for one game",
        "Changed how the picture reaches the screen, to prevent shifted lines on some phones",
        "A page while a game starts and one while it ends, with the art of store games, and session logs with a summary, a list of the problems and a search",
        "A compact menu beside the game, with an FPS slider that works at once, and vibration of the phone for game rumble",
        "Frame generation (experimental): 2x to 4x as many pictures, with FG quality Fast, Balanced or High. Off by default, in the menu of the game",
        "Up to four players, each with a controller and a vibration of their own",
        "Performance overlay in the menu of the game: FPS with a graph, battery temperature, GPU load, and the CPU and RAM that the game uses",
        "Comes with the driver Mesa PanVK 27.0.0-devel (git-521d5e60aa)",
        "DXVK HUD and MangoHud are now off by default. Switch them on in Settings, Graphics",
        "Games are told that the graphics card is a GeForce GT 1030 with 2 GB, so that they do not choose settings that are too high. Change it in Settings, Graphics, or for one game",
        "Render API Auto now picks OpenGL for Ren'Py games",
        "Search and a list view on the Games page",
        "A clean page for each game with Play and its statistics. The settings of the game are on pages of their own",
        "The bar at the bottom is gone: everything but the games is in Settings, in tabs with a search. New there: About and License",
        "New 3D tests for Direct3D 8, 9, 10 and 11, and folders for the built-in tests",
        "More built-in tests for Direct3D 12 feature levels 12_0, 12_1 and 12_2",
    )
    val fixed = listOf(
        "When Windows files were damaged, PanPlay could delete the Wine container with its saves",
        "Games with the Xbox pad layout sometimes did not start",
        "Clicks and keys were lost in some games",
        "The picture went black when Android opened the game screen again, for example after a font size change",
        "Deleting a Wine folder in the Files app could also delete files in Download",
        "PanPlay's log recorded the keys pressed in games, and session reports included it. Keys are no longer recorded, and the old logs are deleted",
        "PanPlay crashed when the options of Fallout 4's launcher were opened",
        "\"Keyboard\" in the menu of the game: the keyboard closed again at once",
        "A game that crashed behind its launcher was shown as ended normally",
        "Explorer in the Wine tools closed by itself after a few seconds",
    )
    val driver = listOf(
        "Mali v7, v9 and v11 to v14: compressed textures in Direct3D 12 games need less memory",
        "Mali v7 and v9: a draw that reads what the draw before has written now waits for it. Without this, pictures could be wrong",
        "Mali v9, for example G57: some compute work runs several times as fast",
        "Mali v6 (G71 and G72): draws that write only memory and no color no longer lose these writes. Hair, transparency or lighting could be missing in some games",
        "Mali v11 to v13 with an older kernel interface, for example G615: a GPU hang in games with nearly full memory is much less likely (seen in Fallout 4). It can still happen when the phone has no memory left",
        "32-bit Direct3D 8 and 9 programs no longer crash at the start on phones with an old memory interface of the kernel, for example the Galaxy A05",
        "Mali v6 and v7: geometry shaders run much faster in draws whose size only the GPU knows",
        "Mali v6 and v7: a query for the texture detail level respects the levels of the view",
        "Games should now start on Pixel phones with a Mali-G715, where there was no usable Vulkan driver",
        "Mali v9, for example G57: point sprites have the right size, and layered geometry shaders run faster",
        "Mali v9: a multisampled image that is resolved without a draw is no longer empty",
        "Mali v9 and later: a sampler's mip level limits count with explicit gradients. On v12 and later its LOD bias counts too",
    )

    private const val KEY = "changelog_seen"
    private fun prefs(c: Context) = c.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    fun shouldShow(c: Context) = prefs(c).getLong(KEY, 0L) < getAppVersionCode(c)
    fun markSeen(c: Context) = prefs(c).edit().putLong(KEY, getAppVersionCode(c)).apply()
}

fun LazyListScope.whatsNew() {
    for ((head, lines) in listOf("Added" to WhatsNew.added, "Fixed" to WhatsNew.fixed, "Driver git-521d5e60aa" to WhatsNew.driver)) {
        item { SectionTitle(head) }
        items(lines) { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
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
        title = { Text("What's new in ${getAppVersion(context)}") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                whatsNew()
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("OK") } }
    )
}
