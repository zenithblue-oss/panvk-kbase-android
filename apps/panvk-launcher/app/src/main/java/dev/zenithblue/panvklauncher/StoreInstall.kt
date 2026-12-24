// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * One part of a file. [id]: MD5 of the packed bytes, [md5]: of the unpacked ones. Without [md5], the store's own code has already
 * checked and unpacked the part (see [EpicPart]).
 */
open class StoreChunk(val id: String, val packedSize: Long, val md5: String?, val size: Long)

/** [path] as the store sent it, until [StoreInstall.clean] has checked it. [sha1]: of the whole file, for parts without a checksum. */
class StoreFile(val path: String, val chunks: List<StoreChunk>, val sha1: String? = null) {
    val size get() = chunks.sumOf { it.size }
}
class StoreFiles(val files: List<StoreFile>, val folders: List<String>)

/**
 * A game folder, from the [StoreInstall.STATE] file in it. [installed] is false from the first byte until every file is there.
 * [note], [offline], [ownership]: see [StoreTitle].
 */
class StoreGame(
    val store: String, val id: String, val title: String, val buildId: String, val version: String, val link: String,
    val language: String, val installed: Boolean, val dependencies: List<String>, val note: String = "",
    val offline: Boolean = true, val ownership: Boolean = false
) {
    fun with(installed: Boolean, dependencies: List<String>) =
        StoreGame(store, id, title, buildId, version, link, language, installed, dependencies, note, offline, ownership)

    fun toJson(): JSONObject = JSONObject().put("store", store).put("id", id).put("title", title).put("buildId", buildId)
        .put("version", version).put("link", link).put("language", language).put("installed", installed).put("dependencies", JSONArray(dependencies))
        .put("note", note).put("offline", offline).put("ownership", ownership)

    companion object {
        fun fromJson(j: JSONObject) = StoreGame(
            j.getString("store"), j.getString("id"), j.getString("title"), j.getString("buildId"), j.getString("version"), j.getString("link"),
            j.getString("language"), j.getBoolean("installed"), j.getJSONArray("dependencies").let { a -> List(a.length()) { a.getString(it) } }, j.optString("note"),
            j.optBoolean("offline", true), j.optBoolean("ownership")
        )
    }
}

/** A part that does not have the size or the checksum of the file list. */
internal class DamagedPart : IOException("damaged part")
/** A part that could not be loaded after all tries. */
internal class PartFailed(e: IOException) : IOException(e.message, e)

/**
 * Loads a game into filesDir/games/<store>/<id>. A second start continues it: finished files stay, and a file in progress
 * ("<name>.panplay-part") goes on after its last good part. What differs between the stores is in [StoreApi].
 */
object StoreInstall {
    internal const val STATE = ".panplay-store.json"
    /** [StoreContent.list]. */
    internal const val LIST = ".panplay-files"
    private const val PART = ".panplay-part"
    private const val RESERVE = 500L shl 20
    private const val MAX_PACKED = 64L shl 20
    private const val MAX_SIZE = 1L shl 32
    private const val TRIES = 5
    private const val BUFFER = 64 shl 10
    private const val KEPT = "The loaded files are kept."
    /** GOG has numbers, Epic also names. Never "." or "..". */
    private val ID = Regex("[A-Za-z0-9_][A-Za-z0-9_.\\-]{0,99}")
    /** Preferences "launcher": the switch "Only on Wi-Fi", on by default. */
    const val WIFI_ONLY = "stores_wifi_only"

    val task = DownloadTask() // one game at a time
    /** The ID of the game that [task] works on. */
    var loading by mutableStateOf<String?>(null); private set

    /** The ID becomes a folder name. */
    fun root(ctx: Context, store: String, id: String): File {
        require(ID.matches(id)) { "Not a product ID" }
        return File(ctx.filesDir, "games/$store/$id")
    }

    /** Installed games, and those that can be continued. */
    fun list(ctx: Context, store: String): List<StoreGame> = (File(ctx.filesDir, "games/$store").listFiles() ?: emptyArray())
        .mapNotNull { d -> read(d)?.takeIf { it.store == store && it.id == d.name && ID.matches(it.id) } }.sortedBy { it.title.lowercase() }

    /** Unpacked bytes of [game], for the question before the installation. */
    suspend fun size(ctx: Context, store: StoreApi, game: StoreTitle): Long =
        clean(store.content(ctx, store.newest(ctx, game, language())).files).files.sumOf { it.size }

    private fun language() = Locale.getDefault().toLanguageTag()

    /** Installs [game], or continues it with the version that it was started with. */
    fun start(ctx: Context, store: StoreApi, game: StoreTitle) = work(ctx, store, game.id, game.title) { app ->
        val old = read(root(app, store.id, game.id))
        if (old?.installed == true) return@work
        load(app, old ?: store.newest(app, game, language()), check = false)
    }

    /** Compares every file with the file list, then loads what is missing or different. */
    fun check(ctx: Context, game: StoreGame) = work(ctx, StoreApi.of(game.store), game.id, game.title) { app -> load(app, game, check = true) }

    /** Deletes the game and its shortcut, not the ones that the user made. Null, or the reason why not. Blocking: not on the main thread. */
    fun uninstall(ctx: Context, game: StoreGame): String? {
        val dir = root(ctx, game.store, game.id)
        if (dir.canonicalFile.parentFile != File(ctx.filesDir, "games/${game.store}").canonicalFile) return "This folder does not belong to the store."
        if (loading == game.id) return "Pause the download first."
        StoreApi.of(game.store).filesChanged(ctx, game.id)
        // Renamed first, like ContentManager.delete: the game is there or gone, also when the app dies while it deletes.
        val trash = File(ContentManager.staging(ctx.filesDir), "del_${System.nanoTime()}")
        val moved = ContainerManager.whenIdle(ctx.filesDir) { trash.parentFile?.mkdirs(); dir.renameTo(trash) }
            ?: return "Close the running game first."
        if (!moved) return "The game could not be deleted. Try again."
        ShortcutStore.list(ctx).filter { ours(it, game, dir) }.forEach { ShortcutStore.delete(ctx, it) }
        try { ContentManager.deleteTree(trash) } catch (_: Exception) {} // the next start deletes the rest
        return null
    }

    /** Made by [addShortcut] and still for a program in the folder [dir] of [game]: the user may have changed it to another one. */
    internal fun ours(s: Shortcut, game: StoreGame, dir: File) =
        s.store == game.store && s.storeId == game.id && s.exe.startsWith(dir.path + File.separator)

    /** Bytes on the device, with everything that the game itself has written. */
    fun used(ctx: Context, game: StoreGame): Long = try {
        Files.walk(root(ctx, game.store, game.id).toPath()).use { all ->
            all.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.mapToLong { Files.size(it) }.sum()
        }
    } catch (_: Exception) { 0L }

    /** Puts [game] on the Games tab, once. Null, or the reason why not. */
    fun addShortcut(ctx: Context, game: StoreGame): String? {
        val dir = root(ctx, game.store, game.id)
        if (ShortcutStore.list(ctx).any { ours(it, game, dir) }) return null
        val (s, folder) = shortcutFor(dir, game, ShortcutStore.newId()) ?: return "Installed, but PanPlay did not find the program to start. Use Add game."
        // shortcut: PanPlay starts every program in its own folder. Add a folder to Shortcut when a game does not start because of it.
        if (folder.isNotEmpty()) Log.i("PanPlayDownload", "${game.store} ${game.id}: the store wants the working folder $folder")
        ShortcutStore.save(ctx, s)
        return null
    }

    /** The shortcut for the start entry of the store, else for the most likely program, and the working folder that the store wants. */
    internal fun shortcutFor(dir: File, game: StoreGame, id: String): Pair<Shortcut, String>? {
        val task = StoreApi.of(game.store).playTask(dir, game.id)
        val exe = task?.let { find(dir, it.path) }?.takeIf { it.name.endsWith(".exe", true) }
        val path = exe?.path ?: ShortcutStore.findExeIn(dir.path) ?: return null
        return Shortcut(id = id, name = game.title, exe = path, args = if (exe != null) task.arguments else "", store = game.store, storeId = game.id) to
            if (exe != null) task.workingDir else ""
    }

    /** The file [path] in [dir], whatever its upper and lower case, or null. The path comes from a file of the store: it must stay inside. */
    internal fun find(dir: File, path: String): File? {
        var f = dir
        for (p in path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }) {
            if (p == "..") return null
            f = File(f, p).takeIf { it.exists() } ?: f.listFiles()?.firstOrNull { it.name.equals(p, true) } ?: return null
        }
        return f.takeIf { it.isFile && it.canonicalPath.startsWith(dir.canonicalPath + File.separator) }
    }

    private fun work(ctx: Context, store: StoreApi, id: String, title: String, block: suspend (Context) -> Unit) {
        val app = ctx.applicationContext
        task.start("Preparing $title…") {
            loading = id
            try { block(app) }
            catch (e: CancellationException) { throw e }
            catch (t: Throwable) { throw UserMessage(errorText(t, store)) }
            finally { loading = null }
        }
        StoreDownloadService.start(app)
    }

    /** Asked again before every part, so that a download does not go on over mobile data. No network counts as metered. */
    private fun needWifi(ctx: Context) {
        if (ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean(WIFI_ONLY, true) &&
            ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered)
            throw UserMessage("Paused: no Wi-Fi. Tap Continue when you are connected, or allow other networks.")
    }

    private suspend fun load(ctx: Context, game: StoreGame, check: Boolean) {
        val root = root(ctx, game.store, game.id)
        needWifi(ctx)
        val store = StoreApi.of(game.store)
        val content = store.content(ctx, game)
        val files = clean(content.files)
        val bad = if (check) { task.progress = "Checking ${game.title}…" to null; verify(root, files) } else emptyList()
        if (check && bad.isEmpty() && game.installed) return

        val total = files.files.sumOf { it.size }.coerceAtLeast(1)
        var left = missing(root, files) + bad.filter { finished(target(root, it.path), it.size) }.sumOf { it.size }
        val free = ctx.filesDir.usableSpace
        if (free < left + RESERVE) throw UserMessage("Not enough free space: ${mib(left + RESERVE)} needed, ${mib(free)} free.")

        store.filesChanged(ctx, game.id)
        content.list?.let { root.mkdirs(); File(root, LIST).writeBytes(it) }
        save(root, game.with(installed = false, content.dependencies))
        for (f in bad) target(root, f.path).delete() // write() takes a file with the right size as finished
        var shown = -1L
        val parts = store.parts(ctx, game)
        write(root, files, { needWifi(ctx); parts(it) }, onBytes = { n ->
            left -= n
            val done = (total - left).coerceIn(0, total)
            if (done shr 20 != shown) {
                shown = done shr 20
                task.progress = "Downloading ${game.title}: ${mib(done)} of ${mib(total)}" to done.toFloat() / total
            }
        }, ahead = store.ahead)
        save(root, game.with(installed = true, content.dependencies))
        if (!game.installed) addShortcut(ctx, game)?.let { throw UserMessage(it) } // not after a check: the user may have removed it
    }

    internal fun errorText(t: Throwable, store: StoreApi): String = when {
        t is UserMessage -> if (t.text == store.signInAgain) "${t.text} $KEPT" else t.text
        t.message?.contains("ENOSPC") == true -> "The device ran out of free space. $KEPT Free some space, then tap Continue."
        t is DamagedPart -> "${store.label} sent a damaged file. Try again later."
        t is PartFailed || t is HttpFail || t is java.net.UnknownHostException || t is java.net.SocketException ||
            t is java.net.SocketTimeoutException || t is javax.net.ssl.SSLException ->
            "The connection to ${store.label} failed. $KEPT Tap Continue to try again." + if (t is HttpFail || t.cause is HttpFail) " (${t.message})" else ""
        else -> "The installation stopped. $KEPT (${t.message ?: t.javaClass.simpleName})"
    }

    // ---- state file --------------------------------------------------------------------------------------------

    internal fun read(root: File): StoreGame? =
        try { StoreGame.fromJson(JSONObject(File(root, STATE).readText())) } catch (_: IOException) { null } catch (_: JSONException) { null }

    internal fun save(root: File, game: StoreGame) {
        root.mkdirs()
        val tmp = File(root, "$STATE.tmp")
        tmp.writeText(game.toJson().toString(2))
        if (!tmp.renameTo(File(root, STATE))) throw IOException("Could not write $STATE")
    }

    // ---- files, without a store --------------------------------------------------------------------------------

    /**
     * The file list comes from the internet: refuses it as a whole if one path could leave the game folder, or one part is
     * larger than any real one. Windows does not know upper and lower case, Android does: the first spelling of a folder counts
     * for all, and of two entries for the same file the last one.
     */
    internal fun clean(list: StoreFiles): StoreFiles {
        fun refuse(path: String): Nothing = throw UserMessage("The file list of this game is not valid, so it was not loaded. (${path.take(80)})")
        fun parts(path: String) = path.replace('\\', '/').removePrefix("/").split('/').onEach { p ->
            if (p.isEmpty() || p == "." || p == ".." || p.any { it == ':' || it.isISOControl() } ||
                p.startsWith(".panplay-", true) || p.endsWith(PART, true)) refuse(path)
        }
        val spelling = HashMap<String, String>() // folder in lower case: as first written
        fun folder(parts: List<String>): String {
            var low = ""
            var real = ""
            for (p in parts) {
                low += p.lowercase() + "/"
                real = spelling.getOrPut(low) { "$real$p/" }
            }
            return real
        }
        val files = LinkedHashMap<String, StoreFile>()
        for (f in list.files) {
            if (f.chunks.any { it.packedSize !in 0..MAX_PACKED || it.size !in 0..MAX_SIZE }) refuse(f.path)
            val p = parts(f.path)
            val low = p.joinToString("/").lowercase()
            files[low] = StoreFile(files[low]?.path ?: (folder(p.dropLast(1)) + p.last()), f.chunks, f.sha1)
        }
        for (d in list.folders) folder(parts(d.removeSuffix("\\").removeSuffix("/")))
        files.entries.firstOrNull { it.key + "/" in spelling }?.let { refuse(it.value.path) } // a file and a folder of the same name
        return StoreFiles(files.values.toList(), spelling.values.map { it.removeSuffix("/") })
    }

    /** Also refuses a way out through a link that something has put into the game folder. */
    private fun target(root: File, path: String): File {
        val f = File(root, path)
        if (!f.canonicalPath.startsWith(root.canonicalPath + File.separator)) throw SecurityException("Path outside the game folder: $path")
        return f
    }

    private fun finished(f: File, size: Long) = f.isFile && f.length() == size

    /** Bytes that are still to write. Goes by the sizes: what [write] finds damaged comes on top. */
    internal fun missing(root: File, files: StoreFiles): Long = files.files.sumOf { f ->
        val t = target(root, f.path)
        if (finished(t, f.size)) return@sumOf 0L
        val have = File(t.path + PART).length()
        var at = 0L
        for (c in f.chunks) { if (at + c.size > have) break; at += c.size }
        f.size - at
    }

    /** The files that are missing or do not have the content of the list. */
    internal suspend fun verify(root: File, files: StoreFiles): List<StoreFile> = files.files.filter { f ->
        val t = target(root, f.path)
        val sha1 = f.sha1?.let { MessageDigest.getInstance("SHA-1") }
        !finished(t, f.size) || good(t, f.chunks, sha1).first != f.chunks.size || sha1 != null && !same(sha1, f.sha1.orEmpty())
    }

    /**
     * How many parts at the start of [file] are right, and their length together. A part without a checksum counts when it is
     * there as a whole. [sha1] gets the bytes of all these parts.
     */
    private suspend fun good(file: File, chunks: List<StoreChunk>, sha1: MessageDigest?): Pair<Int, Long> {
        if (!file.isFile) return 0 to 0L
        var at = 0L
        file.inputStream().use { s ->
            val buf = ByteArray(BUFFER)
            chunks.forEachIndexed { i, c ->
                if (at + c.size > file.length()) return i to at
                val md5 = MessageDigest.getInstance("MD5")
                var left = c.size
                while (left > 0) {
                    currentCoroutineContext().ensureActive()
                    val n = s.read(buf, 0, minOf(left, BUFFER.toLong()).toInt())
                    if (n < 0) return i to at
                    if (c.md5 != null) md5.update(buf, 0, n)
                    sha1?.update(buf, 0, n)
                    left -= n
                }
                if (c.md5 != null && !same(md5, c.md5)) return i to at
                at += c.size
            }
        }
        return chunks.size to at
    }

    private fun same(hash: MessageDigest, hex: String) = hash.digest().joinToString("") { "%02x".format(it) }.equals(hex, true)

    /** One step of the writer: opens [file] at [at] if it is not open, adds [data], and gives the file its name after the [last] one. [sha1] runs over the whole file. */
    private class Item(val file: StoreFile, val at: Long, val chunk: StoreChunk?, val data: Deferred<ByteArray>?, val last: Boolean, val sha1: MessageDigest?)

    /**
     * Writes everything that is missing. Up to [ahead] + 2 parts load at the same time, across file borders, and stay packed until one
     * writer has written them in order. A cancel is a pause: everything stays. [onBytes]: unpacked bytes that were added.
     * [pause]: milliseconds before the second try, twice as long before each further one.
     */
    internal suspend fun write(
        root: File, files: StoreFiles, fetch: suspend (StoreChunk) -> ByteArray, onBytes: (Long) -> Unit, pause: Long = 1000, ahead: Int = 2
    ) = coroutineScope {
        root.mkdirs()
        for (d in files.folders) target(root, d).let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Could not create the folder $d") }
        // One part that the writer waits for, [ahead] in the channel, and one that waits for a place in it.
        val items = Channel<Item>(ahead)
        launch {
            for (f in files.files) {
                val t = target(root, f.path)
                if (finished(t, f.size)) continue
                // Read again and not only counted: the device may have lost the last bytes when it went off.
                val sha1 = f.sha1?.let { MessageDigest.getInstance("SHA-1") }
                val (n, start) = good(File(t.path + PART), f.chunks, sha1)
                var at = start
                if (n == f.chunks.size) items.send(Item(f, at, null, null, last = true, sha1))
                for (i in n until f.chunks.size) {
                    val c = f.chunks[i]
                    items.send(Item(f, at, c, async { loadPart(c, fetch, pause) }, last = i == f.chunks.size - 1, sha1))
                    at += c.size
                }
            }
            items.close()
        }
        var out: RandomAccessFile? = null
        try {
            for (i in items) {
                val t = target(root, i.file.path)
                val part = File(t.path + PART)
                val o = out ?: run {
                    t.parentFile?.mkdirs()
                    RandomAccessFile(part, "rw").also { out = it; it.setLength(i.at); it.seek(i.at) }
                }
                if (i.chunk != null && i.data != null) {
                    unpack(i.data.await(), i.chunk, o, i.sha1)
                    onBytes(i.chunk.size)
                }
                if (i.last) {
                    o.close()
                    out = null
                    // Deleted: nobody knows which part is wrong, so the next start loads the whole file again.
                    if (i.sha1 != null && !same(i.sha1, i.file.sha1.orEmpty())) { part.delete(); throw DamagedPart() }
                    if (!part.renameTo(t)) throw IOException("Could not write ${i.file.path}")
                }
            }
        } finally { out?.close() }
    }

    private suspend fun loadPart(c: StoreChunk, fetch: suspend (StoreChunk) -> ByteArray, pause: Long): ByteArray {
        var n = 1
        while (true) {
            // Every kind of failure is tried again: GogLinks takes another server after two of them.
            try {
                val data = fetch(c)
                if (c.md5 == null) return data
                val md5 = MessageDigest.getInstance("MD5").apply { update(data) }
                if (data.size.toLong() != c.packedSize || !same(md5, c.id)) throw DamagedPart()
                return data
            } catch (e: UserMessage) { throw e } catch (e: IOException) {
                if (n == TRIES) throw if (e is DamagedPart) e else PartFailed(e)
            }
            delay(pause shl (n++ - 1))
        }
    }

    private suspend fun unpack(data: ByteArray, c: StoreChunk, out: RandomAccessFile, sha1: MessageDigest?) {
        if (c.md5 == null) {
            if (data.size.toLong() != c.size) throw DamagedPart()
            sha1?.update(data)
            out.write(data)
            return
        }
        val md5 = MessageDigest.getInstance("MD5")
        val buf = ByteArray(BUFFER)
        var size = 0L
        val inf = Inflater()
        try {
            inf.setInput(data)
            while (!inf.finished()) {
                currentCoroutineContext().ensureActive()
                val n = inf.inflate(buf)
                size += n
                if (n == 0 && !inf.finished() || size > c.size) throw DamagedPart()
                md5.update(buf, 0, n)
                sha1?.update(buf, 0, n)
                out.write(buf, 0, n)
            }
        } catch (_: DataFormatException) { throw DamagedPart() } finally { inf.end() }
        if (size != c.size || !same(md5, c.md5)) throw DamagedPart()
    }
}
