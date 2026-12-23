package dev.zenithblue.panvklauncher

import android.content.Context
import android.util.Log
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile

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
        val root = dest.canonicalPath + File.separator
        ZipFile(zip).use { z ->
            for (e in z.entries()) {
                onEntry()
                val name = e.name.replace('\\', '/') // this zip was made on Windows
                val out = File(dest, name)
                if (name.startsWith("/") || !out.canonicalPath.startsWith(root)) throw SecurityException("Path outside the target folder: ${e.name}")
                if (name.endsWith("/")) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                z.getInputStream(e).use { i -> out.outputStream().use { i.copyTo(it) } }
            }
        }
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

    // Outlives the Games screen, so switching tabs or rotating does not stop a download.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null // main thread only, like every state change except the progress text

    /** Text and fraction (null = unknown) while busy, else null. */
    var progress by mutableStateOf<Pair<String, Float?>?>(null); private set
    var error by mutableStateOf<String?>(null)

    /** Changes after an install or a delete: list the tests again. */
    var revision by mutableIntStateOf(0); private set

    private fun dir(ctx: Context) = File(ctx.filesDir, "games/bindless-v1.0")

    /** The entry for BuiltinTests.list, or null while the files are not there. */
    fun shortcut(ctx: Context): Shortcut? = File(dir(ctx), "BindlessDeferred/BindlessDeferred.exe").takeIf { it.isFile }?.let {
        Shortcut(id = "builtin-bindless-x86_64", name = "$NAME · x64", exe = it.path, arch = "x86_64", icon = "res:ic_directx_cube", created = 0)
    }

    fun mib(bytes: Long) = "${(bytes + (1 shl 19)) shr 20} MiB"

    fun install(context: Context) {
        if (job != null) return
        val ctx = context.applicationContext
        val need = BindlessZip.ZIP_BYTES + BindlessZip.UNPACKED_BYTES + (50L shl 20)
        val free = ctx.filesDir.usableSpace
        if (free < need) {
            error = "Not enough free space: ${mib(need)} needed while installing, ${mib(free)} free."
            return
        }
        error = null
        progress = "Connecting to GitHub…" to null
        job = scope.launch {
            try { withContext(Dispatchers.IO) { downloadAndUnpack(ctx) } }
            catch (_: CancellationException) {}
            catch (t: Throwable) { Log.w("PanPlayBindless", "install failed", t); error = message(t) }
            finally { finished() }
        }
    }

    private suspend fun downloadAndUnpack(ctx: Context) = coroutineScope {
        // Unpacked under another name and renamed at the end, so a half-unpacked test never shows up.
        val tmp = File(ctx.filesDir, "games/bindless.tmp")
        var shown = -1L
        val zip = ContentManager.download(ctx, BindlessZip.URL, null) { got ->
            ensureActive()
            if (got > BindlessZip.ZIP_BYTES) throw SecurityException("Download is larger than expected")
            if (got shr 20 != shown) {
                shown = got shr 20
                progress = "Downloading: $shown of ${mib(BindlessZip.ZIP_BYTES)}" to got.toFloat() / BindlessZip.ZIP_BYTES
            }
        }.getOrThrow().first
        try {
            progress = "Checking and unpacking…" to null
            ContentManager.deleteTree(tmp)
            BindlessZip.unpack(zip, tmp) { ensureActive() }
            ctx.assets.open("bindless/$HELPER").use { i -> File(tmp, "BindlessDeferred/$HELPER").outputStream().use { i.copyTo(it) } }
            ContentManager.deleteTree(dir(ctx))
            if (!tmp.renameTo(dir(ctx))) throw IOException("rename failed")
        } finally {
            zip.delete()
            try { ContentManager.deleteTree(tmp) } catch (_: IOException) {}
        }
    }

    private fun finished() { revision++; progress = null; job = null }

    fun cancel() {
        progress = "Cancelling…" to null
        job?.cancel()
    }

    fun delete(context: Context) {
        if (job != null) return
        val ctx = context.applicationContext
        error = null
        progress = "Deleting…" to null
        job = scope.launch {
            try { withContext(Dispatchers.IO) { ContentManager.deleteTree(dir(ctx)) } }
            catch (_: IOException) { error = "Some files could not be deleted. Try again." }
            finally { finished() }
        }
    }

    private fun message(t: Throwable) = when {
        t is SecurityException -> "The downloaded file is not the expected one, so it was deleted. Try again later."
        t.message?.contains("ENOSPC") == true -> "The device ran out of free space. Nothing was installed."
        t.message?.startsWith("HTTP error") == true -> "GitHub did not send the file. Try again later. (${t.message})"
        t is java.net.UnknownHostException || t is java.net.SocketException || t is java.net.SocketTimeoutException || t is javax.net.ssl.SSLException ->
            "The connection to GitHub failed. Check your internet connection and try again."
        else -> "The test could not be installed. Try again. (${t.message ?: t.javaClass.simpleName})"
    }
}

/** Below the built-in tests: what the download is, its size, author, license and source; download, cancel, delete. */
@Composable
fun BindlessTestCard(running: Boolean) {
    val ctx = LocalContext.current
    val uri = LocalUriHandler.current
    val installed = remember(BindlessTest.revision) { BindlessTest.shortcut(ctx) != null }
    val progress = BindlessTest.progress
    var confirm by remember { mutableStateOf(false) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(BindlessTest.NAME, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                if (installed) "Installed. Play it from the list above. It runs until you stop it."
                else "Optional 3D test, not part of the app. Shows the Sponza scene. Needs Direct3D feature level 12_0; without it, " +
                    "the test only shows an error box. Uses ${BindlessTest.mib(BindlessZip.UNPACKED_BYTES)} when installed.",
                style = MaterialTheme.typography.bodyMedium, color = dim
            )
            Text("By Matt Pettineo (TheRealMJP), v1.0, MIT license.", style = MaterialTheme.typography.bodySmall, color = dim)
            BindlessTest.error?.let { ErrorBanner(it, onDismiss = { BindlessTest.error = null }) }
            progress?.let { (text, fraction) -> BusyCard(text, fraction) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val size = Modifier.heightIn(min = 48.dp)
                when {
                    progress != null -> OutlinedButton(onClick = { BindlessTest.cancel() }, modifier = size) { Text("Cancel") }
                    installed -> OutlinedButton(onClick = { confirm = true }, enabled = !running, modifier = size) { Text("Delete") }
                    else -> Button(onClick = { BindlessTest.install(ctx) }, modifier = size) { Text("Download (${BindlessTest.mib(BindlessZip.ZIP_BYTES)})") }
                }
                TextButton(onClick = { runCatching { uri.openUri(BindlessTest.SOURCE) } }, modifier = size) { Text("Source and license") }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Delete this test?") },
        text = { Text("This frees ${BindlessTest.mib(BindlessZip.UNPACKED_BYTES)}. To use the test again, you download it again.") },
        confirmButton = { TextButton(onClick = { confirm = false; BindlessTest.delete(ctx) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}
