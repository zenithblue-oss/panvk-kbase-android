// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile

/** One background download or deletion with progress, error text and Cancel. Outlives the screen that started it. */
class DownloadTask {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null // main thread only, like every state change except the progress text

    /** Text and fraction (null = unknown) while busy, else null. */
    var progress by mutableStateOf<Pair<String, Float?>?>(null)
    var error by mutableStateOf<String?>(null)

    /** Changes after every finished job: read the installed files again. */
    var revision by mutableIntStateOf(0); private set

    fun start(text: String, block: suspend CoroutineScope.() -> Unit) {
        if (job != null) return
        error = null
        progress = text to null
        job = scope.launch {
            try { withContext(Dispatchers.IO, block) }
            catch (_: CancellationException) {}
            catch (t: Throwable) { Log.w("PanPlayDownload", "failed", t); error = downloadError(t) }
            finally { revision++; progress = null; job = null }
        }
    }

    fun cancel() {
        if (job == null) return
        progress = Lang.s(R.string.download_cancelling) to null
        job?.cancel()
    }
}

/** A failure that already has a text for the user. */
open class UserMessage private constructor(english: String, private val shown: () -> String) : IOException(english) {
    /** In the language of the app at the time of reading. [message] stays English, for the logs. */
    val text: String get() = shown()

    constructor(@StringRes id: Int, vararg args: Any?) : this(Lang.en(id, *args), { Lang.s(id, *args) })

    /** A finished sentence that has no id yet. */
    constructor(text: String) : this(text, { text })

    /** Several paragraphs. Each of the [parts] is [Words], another [UserMessage], or a text that is the same in every language. */
    constructor(parts: List<Any>) : this(
        parts.joinToString("\n\n") { if (it is Words) it.english else if (it is UserMessage) it.message!! else "$it" },
        { parts.joinToString("\n\n") { if (it is Words) it.text else if (it is UserMessage) it.text else "$it" } }
    )
}

/** The server was not reached, or it stopped in the middle. Messages of exceptions are English in every language. */
internal fun noConnection(t: Throwable) = t.message?.startsWith("The connection ended") == true ||
    t is java.net.UnknownHostException || t is java.net.SocketException || t is java.net.SocketTimeoutException || t is javax.net.ssl.SSLException

fun downloadError(t: Throwable): String = when {
    t is UserMessage -> t.text
    t is SecurityException -> Lang.s(R.string.download_wrong_file, t.message)
    t.message?.contains("ENOSPC") == true -> Lang.s(R.string.download_disk_full)
    t.message?.startsWith("HTTP error") == true -> Lang.s(R.string.download_not_sent, "GitHub", t.message)
    noConnection(t) -> Lang.s(R.string.download_no_connection)
    else -> Lang.s(R.string.download_not_installed, t.message ?: t.javaClass.simpleName)
}

/**
 * Loads a file over HTTP and continues an interrupted one with a Range request. The loaded part, and its ETag and size in
 * "<part>.tag", stay after a failure, so the next call continues there. A cancel, a wrong file, [forget] or a week without a next try deletes them.
 * shortcut: no foreground service, so Android may stop the app in the background. Add one if big downloads need it.
 */
object HttpLoad {
    private const val MAX = 2L shl 30
    private const val TRIES = 5
    /** The failures count from one again when the part has grown this much, so a server that sends a few bytes each time cannot go on for ever. */
    private const val PROGRESS = 1L shl 20
    private const val KEEP_MS = 7L * 24 * 3600 * 1000

    /** The loaded part is not as long as what was written: Android may delete files in the cache folder at any time. */
    private class PartGone : IOException("The loaded part is gone")

    /** A download that stopped half way. */
    class Part(val file: File, val url: String, val total: Long) {
        val name get() = url.substringAfterLast('/')
        val loaded get() = file.length()
    }

    /** Paths of the parts that are loading now. */
    private val active: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun tagFile(part: File) = File(part.path + ".tag")
    fun forget(part: File) { part.delete(); tagFile(part).delete() }

    /** ETag, size and address of the file that [part] belongs to, or null when nobody can continue it. */
    private fun readTag(part: File): List<String>? = try { tagFile(part).readLines().takeIf { it.size >= 3 } } catch (_: IOException) { null }

    /** Bytes of [url] that a next try need not load, so that they count as free storage. */
    fun loaded(cacheDir: File, url: String): Long = fileFor(cacheDir, url).let { if (readTag(it) == null) 0L else it.length() }

    /** Where [url] is loaded to. The cache folder and not staging(), which each start of the app empties: a part survives the end of the app. */
    fun fileFor(cacheDir: File, url: String) = File(cacheDir, "dl_${UUID.nameUUIDFromBytes(url.toByteArray())}")

    /** The downloads in [cacheDir] that a next try can continue and that are not loading now. */
    fun parts(cacheDir: File): List<Part> {
        val tags = cacheDir.listFiles { f -> f.name.startsWith("dl_") && f.name.endsWith(".tag") } ?: return emptyList()
        return tags.mapNotNull { tag ->
            val file = File(tag.path.removeSuffix(".tag"))
            val saved = readTag(file)
            val total = saved?.get(1)?.toLongOrNull()
            if (saved == null || total == null || file.length() == 0L || file.path in active) null else Part(file, saved[2], total)
        }.sortedBy { it.name }
    }

    /** At the start of the app: deletes what nobody has continued for a week. */
    fun cleanUp(cacheDir: File, now: Long = System.currentTimeMillis()) {
        val files = cacheDir.listFiles { f -> f.name.startsWith("dl_") && f.path.removeSuffix(".tag") !in active } ?: return
        for ((part, both) in files.groupBy { it.path.removeSuffix(".tag") }) if (both.all { it.lastModified() < now - KEEP_MS }) forget(File(part))
    }

    /** GitHub and the hosts it sends downloads to. */
    internal fun isGitHub(url: URL) = url.protocol == "https" && (url.host == "github.com" || url.host.endsWith(".githubusercontent.com"))

    /** Returns the SHA-256 of the whole file in [part]. Throws SecurityException when it is not [sha256]. */
    suspend fun load(
        url: URL, part: File, sha256: String?, onlyHttps: Boolean = true, readTimeoutMs: Int = 30_000, waitMs: Long = 2_000,
        onSize: (Long) -> Unit = {}, onProgress: (Long) -> Unit = {}
    ): String = coroutineScope {
        if (!active.add(part.path)) throw UserMessage(R.string.download_running)
        val open = AtomicReference<HttpURLConnection?>()
        // A blocking read does not notice a cancel. Closing its connection from here ends it at once.
        val closer = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { open.get()?.disconnect() } }
        try {
            tries(part, sha256, waitMs) { once(url, part, onlyHttps, readTimeoutMs, open, onSize, onProgress) }
        } catch (t: Throwable) {
            // Without the tag nobody can continue it.
            if (t is CancellationException || t is SecurityException || readTag(part) == null) forget(part)
            throw if (t.message?.contains("ENOSPC") == true && part.length() > 0)
                UserMessage(R.string.download_disk_full_part, size(part.length(), mib = true)) else t
        } finally {
            closer.cancel()
            active.remove(part.path)
        }
    }

    private suspend fun tries(part: File, sha256: String?, waitMs: Long, once: () -> Boolean): String {
        val job = currentCoroutineContext()
        var failed = 0
        var gone = 0
        var most = part.length() // not the bytes of a try: a server without Range starts from zero each time
        while (true) {
            job.ensureActive()
            try {
                if (!once()) continue
                val got = hash(part) { job.ensureActive() }
                if (sha256 != null && !got.equals(sha256, ignoreCase = true)) throw SecurityException("SHA-256 mismatch: expected $sha256, got $got")
                job.ensureActive()
                tagFile(part).delete()
                return got
            } catch (e: IOException) {
                job.ensureActive() // a closed connection after a cancel is not a failure
                if (e is PartGone || e is FileNotFoundException) {
                    forget(part)
                    if (++gone > 2) throw UserMessage(R.string.download_part_gone)
                } else {
                    if (part.length() - most >= PROGRESS) { most = part.length(); failed = 0 }
                    if (++failed >= TRIES || e is UserMessage || e.message?.contains("ENOSPC") == true) throw e
                    delay(waitMs * failed)
                }
            }
        }
    }

    private fun hash(part: File, check: () -> Unit): String {
        val md = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { i ->
            val buf = ByteArray(1 shl 16)
            while (true) { check(); val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** One request. False: the loaded part does not fit the file on the server and is gone, so start again. */
    private fun once(
        url: URL, part: File, onlyHttps: Boolean, readTimeoutMs: Int, open: AtomicReference<HttpURLConnection?>, onSize: (Long) -> Unit, onProgress: (Long) -> Unit
    ): Boolean {
        part.parentFile?.mkdirs()
        val saved = readTag(part)
        val etag = saved?.get(0) ?: ""
        val size = saved?.get(1)?.toLongOrNull() ?: -1L
        var have = part.length()
        if (etag.isEmpty() || have > size) { forget(part); have = 0 }
        if (have > 0 && have == size) { onSize(size); onProgress(have); return true }
        var at = url
        for (hop in 0..5) {
            if (onlyHttps && at.protocol != "https") throw SecurityException("Not an https address: $at")
            // Many files on GitHub have no checksum, so the address is their only protection.
            if (onlyHttps && (url.host == "github.com" && !isGitHub(at) || SteamClient.isValve(url) && !SteamClient.isValve(at))) throw UserMessage(R.string.download_other_site, at.host)
            val c = at.openConnection() as HttpURLConnection
            open.set(c)
            try {
                c.instanceFollowRedirects = false // each address is checked above
                c.connectTimeout = 15_000
                c.readTimeout = readTimeoutMs
                c.setRequestProperty("User-Agent", "PanPlay") // the default one names the phone model
                c.setRequestProperty("Accept-Encoding", "identity")
                if (have > 0) {
                    c.setRequestProperty("Range", "bytes=$have-")
                    c.setRequestProperty("If-Range", etag)
                }
                val code = c.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    at = URL(at, c.getHeaderField("Location") ?: throw IOException("HTTP redirect $code without Location header"))
                    continue
                }
                var total = size
                if (code == 206 && have > 0) {
                    // Not every server knows If-Range, so compare here too.
                    val same = c.getHeaderField("Content-Range")?.startsWith("bytes $have-") == true &&
                        c.getHeaderField("Content-Range").endsWith("/$size") && (c.getHeaderField("ETag") ?: etag) == etag
                    if (!same) { forget(part); return false }
                } else if (code == 416 && have > 0) { forget(part); return false }
                else if (code == 200) {
                    forget(part)
                    have = 0
                    total = c.contentLengthLong
                    val tag = c.getHeaderField("ETag") ?: ""
                    // A weak tag (W/"...") does not promise the same bytes: then a new try starts from zero.
                    if (total > 0 && tag.startsWith("\"")) tagFile(part).writeText("$tag\n$total\n$url")
                } else {
                    val e = "HTTP error $code: ${c.responseMessage}"
                    throw if (code >= 500 || code == 408 || code == 429) IOException(e)
                    else UserMessage(R.string.download_not_sent, if (isGitHub(url)) "GitHub" else url.host, e)
                }
                if (total > MAX) throw SecurityException("larger than ${MAX shr 20} MiB")
                if (part.length() != have) throw PartGone()
                onSize(total)
                c.inputStream.use { i ->
                    FileOutputStream(part, true).use { o ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = i.read(buf)
                            if (n < 0) break
                            have += n
                            if (have > MAX) throw SecurityException("larger than ${MAX shr 20} MiB")
                            o.write(buf, 0, n)
                            onProgress(have)
                        }
                    }
                }
                if (part.length() != have) throw PartGone()
                if (total >= 0 && have != total) throw IOException("The connection ended after $have of $total bytes")
                return true
            } finally { c.disconnect() }
        }
        throw IOException("too many redirects")
    }
}

object SafeZip {
    /** Unpacks [zip] into [dest]. Refuses a path outside [dest] and more than [maxBytes]. [onEntry] may throw to stop. */
    fun unpack(zip: File, dest: File, maxBytes: Long = Long.MAX_VALUE, onEntry: () -> Unit = {}) {
        val root = dest.canonicalPath + File.separator
        var total = 0L
        ZipFile(zip).use { z ->
            for (e in z.entries()) {
                onEntry()
                val name = e.name.replace('\\', '/') // some zips are made on Windows
                val out = File(dest, name)
                if (name.startsWith("/") || !out.canonicalPath.startsWith(root)) throw SecurityException("Path outside the target folder: ${e.name}")
                if (name.endsWith("/")) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                z.getInputStream(e).use { i ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = i.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) throw SecurityException("more than ${maxBytes shr 20} MiB unpacked")
                            o.write(buf, 0, n)
                        }
                    }
                }
            }
        }
    }
}
