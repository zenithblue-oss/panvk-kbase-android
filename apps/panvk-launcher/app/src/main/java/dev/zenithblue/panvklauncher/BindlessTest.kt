package dev.zenithblue.panvklauncher

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Hash check and unpacking of the downloaded zip. No Android imports: unit-tested on the JVM (BindlessTestTest). */
object BindlessZip {
    const val URL = "https://github.com/TheRealMJP/DeferredTexturing/releases/download/v1.0/BindlessDeferred.zip"
    const val SHA256 = "002227bf77ac696b9561c9e067b22c43599ab923d431b36619b57f03ddebe0fd"
    const val ZIP_BYTES = 123_877_444L
    const val UNPACKED_BYTES = 149_157_821L

    /**
     * Unpacks [zip] into [dest] if its SHA-256 is [sha256], else throws SecurityException before it writes anything.
     * [onEntry] runs before each entry and may throw to stop. The hash pins the content, so there are no size limits.
     */
    fun unpack(zip: File, dest: File, sha256: String = SHA256, onEntry: () -> Unit = {}) {
        val md = MessageDigest.getInstance("SHA-256")
        zip.inputStream().use { i ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        val got = md.digest().joinToString("") { "%02x".format(it) }
        if (got != sha256) throw SecurityException("SHA-256 mismatch: expected $sha256, got $got")
        SafeZip.unpack(zip, dest, onEntry = onEntry)
    }
}

/**
 * Matt Pettineo's BindlessDeferred v1.0 (MIT, Sponza scene, D3D12 feature level 12_0): a built-in test that is not in
 * the APK. The user downloads it from the official GitHub release. Our helper d3dcompiler_47.dll goes next to the exe
 * and nowhere else, because Wine's own has no D3DDecompressShaders (source: tests/dx12/bindless-v1.0).
 */
object BindlessTest {
    const val NAME = "D3D12 · Bindless Sponza (12_0)"
    const val SOURCE = "https://github.com/TheRealMJP/DeferredTexturing/tree/v1.0"
    private const val HELPER = "d3dcompiler_47.dll"

    val task = DownloadTask()
    val revision get() = task.revision

    private fun dir(ctx: Context) = File(ctx.filesDir, "games/bindless-v1.0")

    /** The entry for BuiltinTests.list, or null while the files are not there. */
    fun shortcut(ctx: Context): Shortcut? = File(dir(ctx), "BindlessDeferred/BindlessDeferred.exe").takeIf { it.isFile }?.let {
        Shortcut(id = "builtin-bindless-x86_64", name = "$NAME · x64", exe = it.path, arch = "x86_64", icon = "res:ic_directx_cube", created = 0)
    }

    fun install(context: Context) {
        val ctx = context.applicationContext
        val need = BindlessZip.ZIP_BYTES + BindlessZip.UNPACKED_BYTES + (50L shl 20) - HttpLoad.loaded(ctx.cacheDir, BindlessZip.URL)
        val free = ctx.filesDir.usableSpace
        if (free < need) {
            task.error = "Not enough free space: ${mib(need)} needed while installing, ${mib(free)} free."
            return
        }
        task.start("Connecting to GitHub…") { downloadAndUnpack(ctx) }
    }

    private suspend fun downloadAndUnpack(ctx: Context) = coroutineScope {
        // Unpacked under another name and renamed at the end, so a half-unpacked test never shows up.
        val stage = File(ContentManager.staging(ctx.filesDir), "bindless_${System.nanoTime()}")
        val tmp = File(stage, "ready")
        var shown = -1L
        val loaded = ContentManager.download(ctx, BindlessZip.URL, null) { got ->
            ensureActive()
            if (got > BindlessZip.ZIP_BYTES) throw SecurityException("Download is larger than expected")
            if (got shr 20 != shown) {
                shown = got shr 20
                task.progress = "Downloading: $shown of ${mib(BindlessZip.ZIP_BYTES)}" to got.toFloat() / BindlessZip.ZIP_BYTES
            }
        }.getOrThrow().first
        try {
            stage.mkdirs()
            val zip = File(stage, "download") // from here on it goes with the stage folder, also after a kill
            if (!loaded.renameTo(zip)) {
                loaded.copyTo(zip)
                loaded.delete()
            }
            task.progress = "Checking and unpacking…" to null
            ContentManager.deleteTree(File(ctx.filesDir, "games/bindless.tmp")) // a killed older version may have left it
            BindlessZip.unpack(zip, tmp) { ensureActive() }
            ctx.assets.open("bindless/$HELPER").use { i -> File(tmp, "BindlessDeferred/$HELPER").outputStream().use { i.copyTo(it) } }
            ContentManager.deleteTree(dir(ctx))
            dir(ctx).parentFile?.mkdirs()
            if (!tmp.renameTo(dir(ctx))) throw IOException("rename failed")
        } finally {
            loaded.delete()
            try { ContentManager.deleteTree(stage) } catch (_: IOException) {}
        }
    }

    fun delete(context: Context) {
        val ctx = context.applicationContext
        task.start("Deleting…") {
            try { ContentManager.deleteTree(dir(ctx)) } catch (_: IOException) { throw UserMessage("Some files could not be deleted. Try again.") }
        }
    }
}

/** In the folder of the test: what the download is, its size, author, license and source; download, cancel, delete. */
@Composable
fun BindlessTestCard(running: Boolean) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val installed = remember(BindlessTest.revision) { BindlessTest.shortcut(ctx) != null }
    val progress = BindlessTest.task.progress
    var confirm by remember { mutableStateOf(false) }
    var deleted by remember { mutableIntStateOf(0) }
    val part = remember(BindlessTest.revision, progress == null, deleted) { HttpLoad.parts(ctx.cacheDir).firstOrNull { it.url == BindlessZip.URL } }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(BindlessTest.NAME, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                if (installed) "Installed. Play it from the list above. It runs until you stop it."
                else "Optional 3D test, not part of the app. Shows the Sponza scene. Needs Direct3D feature level 12_0; without it, " +
                    "the test only shows an error box. Uses ${mib(BindlessZip.UNPACKED_BYTES)} when installed.",
                style = MaterialTheme.typography.bodyMedium, color = dim
            )
            Text("By Matt Pettineo (TheRealMJP), v1.0, MIT license.", style = MaterialTheme.typography.bodySmall, color = dim)
            BindlessTest.task.error?.let { ErrorBanner(it, onDismiss = { BindlessTest.task.error = null }) }
            progress?.let { (text, fraction) -> BusyCard(text, fraction) }
            if (progress == null) part?.let { PartRow(it) { HttpLoad.forget(it.file); deleted++ } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val size = Modifier.heightIn(min = 48.dp)
                when {
                    progress != null -> OutlinedButton(onClick = { BindlessTest.task.cancel() }, modifier = size) { Text("Cancel") }
                    installed -> OutlinedButton(onClick = { confirm = true }, enabled = !running, modifier = size) { Text("Delete") }
                    else -> Button(onClick = { BindlessTest.install(ctx) }, modifier = size) { Text(if (part != null) "Continue" else "Download (${mib(BindlessZip.ZIP_BYTES)})") }
                }
                TextButton(onClick = { runCatching { uri.openUri(BindlessTest.SOURCE) } }, modifier = size) { Text("Source and license") }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete this test?") },
        text = { Text("This frees ${mib(BindlessZip.UNPACKED_BYTES)}. To use the test again, you download it again.") },
        confirmButton = { TextButton(onClick = { confirm = false; BindlessTest.delete(ctx) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}
