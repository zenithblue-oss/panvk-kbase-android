package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import java.io.File

/** What [ContainerRescue] has to tell the user. Saved, so that it is still shown when the app is killed before. */
object OldContainerNote {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("old_container", Context.MODE_PRIVATE)
    fun get(ctx: Context): String? = prefs(ctx).getString("note", null)?.let(::shown)
    /** Keeps what was not shown yet: there can be more than one old container, and after a kill the same note comes again. */
    fun add(ctx: Context, note: ContainerRescue.Note) { prefs(ctx).edit().putString("note", joined(prefs(ctx).getString("note", null), note)).commit() }

    /** A list of notes, or the sentences of PanPlay 1.4.0 and older. */
    private fun all(saved: String): List<String> = try { JSONArray(saved).let { a -> List(a.length()) { a.getString(it) } } } catch (_: JSONException) { listOf(saved) }
    internal fun joined(saved: String?, note: ContainerRescue.Note): String {
        val before = saved?.let(::all) ?: emptyList()
        // PanPlay 1.4.0 wrote it as an English sentence before it was killed, some with a space at the end of a paragraph.
        val there = before.any { note.message.message!! in it.replace(" \n", "\n") }
        return JSONArray(if (there) before else (before + note.toJson().toString()).distinct()).toString()
    }
    internal fun shown(saved: String) = all(saved).joinToString("\n\n", transform = ContainerRescue::noteText)
    fun clear(ctx: Context) { prefs(ctx).edit().remove("note").commit() }
}

/** Shows the note once the new container is [ready]. */
@Composable
fun OldContainerDialog(ready: Boolean) {
    val ctx = LocalContext.current
    var text by remember(ready) { mutableStateOf(if (ready) OldContainerNote.get(ctx) else null) }
    fun close() { OldContainerNote.clear(ctx); text = null }
    text?.let {
        AlertDialog(
            onDismissRequest = { close() },
            title = { Text(Lang.s(R.string.windows_new_title)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(it) } },
            confirmButton = { TextButton(onClick = { close() }) { Text(Lang.s(R.string.common_ok)) } }
        )
    }
}

/** The containers that were put aside, with Delete. Shows nothing when there are none. */
@Composable
fun OldContainerList(enabled: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var changes by remember { mutableIntStateOf(0) }
    var deleting by remember { mutableStateOf<File?>(null) }
    val old = remember(changes, enabled) { ContainerRescue.old(ctx.filesDir) }
    for (f in old) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(Lang.s(R.string.windows_old, f.name), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        IconButton(onClick = { deleting = f }, enabled = enabled) {
            Icon(Icons.Rounded.DeleteOutline, contentDescription = Lang.s(R.string.windows_old_delete_spoken, f.name))
        }
    }
    deleting?.let { f ->
        // Null while it searches: there can be many files.
        val own by produceState<Boolean?>(null, f) { value = withContext(Dispatchers.IO) { ContainerRescue.hasOwnUserFiles(f) } }
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(Lang.s(R.string.windows_old_delete_title)) },
            text = {
                Text(Lang.s(R.string.windows_old_delete_text, f.name) + if (own == true) "\n\n${Lang.s(R.string.windows_old_delete_own)}" else "")
            },
            confirmButton = {
                TextButton(enabled = own != null, onClick = {
                    deleting = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { ContainerRescue.deleteOld(ctx.filesDir, f) }.isSuccess }
                        if (!ok) android.widget.Toast.makeText(ctx, Lang.s(R.string.common_not_deleted), android.widget.Toast.LENGTH_LONG).show()
                        changes++
                    }
                }) { Text(Lang.s(R.string.common_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(Lang.s(R.string.common_cancel)) } }
        )
    }
}
