// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * One part of a file. [id]: MD5 of the packed bytes, [md5]: of the unpacked ones. Without [md5], the store's own code has already
 * checked and unpacked the part (see [EpicPart]); [sha1] of the unpacked bytes then finds a damaged part on the device.
 */
open class StoreChunk(val id: String, val packedSize: Long, val md5: String?, val size: Long, val sha1: String? = null)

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
/** A finished file is wrong, and at least one part of it that was there before has no checksum of its own. */
private class WrongFile : IOException("wrong file")
/** A part that could not be loaded after all tries. */
internal class PartFailed(e: IOException) : IOException(e.message, e)

/**
 * Loads a game into filesDir/games/<store>/<id>. A second start continues it: finished files stay, and of a file in progress
 * ("<name>.panplay-part") only the parts load that are missing or damaged. What differs between the stores is in [StoreApi], the
 * order of the games and what the user does with them in [DownloadQueue].
 */
object StoreInstall {
    internal const val STATE = ".panplay-store.json"
    /** [StoreContent.list]. */
    internal const val LIST = ".panplay-files"
    private const val PART = ".panplay-part"
    private const val RESERVE = 500L shl 20
    /** Loading stops here: Android and the running game need some storage too. */
    private const val MIN_FREE = 200L shl 20
    private const val MAX_PACKED = 64L shl 20
    private const val MAX_SIZE = 1L shl 32
    private const val TRIES = 5
    private const val BUFFER = 64 shl 10
    private const val KEPT = "The loaded files are kept."
    /** GOG has numbers, Epic also names. Never "." or "..". */
    private val ID = Regex("[A-Za-z0-9_][A-Za-z0-9_.\\-]{0,99}")
    /** Preferences "launcher": the switch "Only on Wi-Fi", on by default. */
    const val WIFI_ONLY = "stores_wifi_only"
    internal const val NO_INTERNET = "This network has no internet access. The download goes on when it has, or tap Continue to try again."

    private var queue: DownloadQueue? = null

    /**
     * The downloads of all stores. The first call reads them from the device and continues what ran or waited when the app ended.
     * That is on a page of the app and never in the background, so Android allows the service. Main thread.
     */
    fun queue(ctx: Context): DownloadQueue = queue ?: ctx.applicationContext.let { app ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val start = { StoreDownloadService.start(app) }
        if (StoreDemo.on) return@let StoreDemo.queue(scope, start).also { queue = it }
        val q = DownloadQueue(
            File(app.noBackupFilesDir, "store-downloads.json"), scope, Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0),
            delete = { discard(app, it); StoreDownloadService.forgetEnded(app) }, onStart = start
        ) { d, q -> work(app, d, q) }
        queue = q
        // Started before there was a queue, or the queue was lost. Nobody knows what is in the files, so they are compared.
        q.restore(StoreApi.ALL.flatMap { s -> list(app, s.id) }.filter { !it.installed }.map { Download(it.store, title(it), LoadState.PAUSED, check = true) })
        fun goOn() { scope.launch { if (noNetwork(app) == null) internet(app).let { ok -> q.resumeAuto { goesOn(it.why, ok) } } } }
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, now: NetworkCapabilities) = goOn()
            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) = goOn() // Android blocks apps in the background
        })
        scope.launch { snapshotFlow { q.all.count { it.auto } }.collect { goOn() } } // the network can be back before the download has stopped
        q
    }

    /** What [StoreApi.newest] needs, from a game on the device. */
    private fun title(g: StoreGame) = StoreTitle(g.id, g.title, g.link, g.note, offline = g.offline, ownership = g.ownership)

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

    /** Installs [game], or continues it. */
    fun start(ctx: Context, store: String, game: StoreTitle) =
        queue(ctx).run { add(Download(store, game, check = find("$store/${game.id}") == null && read(root(ctx, store, game.id)) != null)) }

    /** Compares every file with the file list, then loads what is missing or different. */
    fun check(ctx: Context, game: StoreGame) = queue(ctx).add(Download(game.store, title(game), check = true))

    /** Deletes the game and its shortcut, not the ones that the user made. Null, or the reason why not. Blocking: not on the main thread. */
    fun uninstall(ctx: Context, game: StoreGame): String? {
        val dir = root(ctx, game.store, game.id)
        if (dir.canonicalFile.parentFile != File(ctx.filesDir, "games/${game.store}").canonicalFile) return "This folder does not belong to the store."
        if (queue?.find("${game.store}/${game.id}")?.active == true) return "Pause the download first."
        StoreApi.of(game.store).filesChanged(ctx, game.id)
        val trash = trash(ctx)
        val moved = ContainerManager.whenIdle(ctx.filesDir) { dir.renameTo(trash) } ?: return "Close the running game first."
        if (!moved) return "The game could not be deleted. Try again."
        queue?.forget("${game.store}/${game.id}")
        ShortcutStore.list(ctx).filter { ours(it, game, dir) }.forEach { ShortcutStore.delete(ctx, it) }
        try { ContentManager.deleteTree(trash) } catch (_: Exception) {} // the next start deletes the rest
        return null
    }

    /** Folders are renamed to this first, like in ContentManager.delete: they are there or gone, also when the app dies while it deletes. */
    private fun trash(ctx: Context) = File(ContentManager.staging(ctx.filesDir).apply { mkdirs() }, "del_${System.nanoTime()}")

    private fun partFiles(dir: File): List<File> = if (!dir.isDirectory) emptyList() else Files.walk(dir.toPath()).use { all ->
        all.filter { it.toString().endsWith(PART) && Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.map { it.toFile() }.toList()
    }

    /**
     * What Stop deletes: a game that was never finished as a whole. An installed one, where only a check was running, stays with
     * everything in its folder, and so does a folder that PanPlay does not know.
     */
    internal fun discard(ctx: Context, d: Download) {
        val dir = root(ctx, d.store, d.game.id)
        if (read(dir)?.installed != false) return partFiles(dir).forEach { it.delete() }
        StoreApi.of(d.store).filesChanged(ctx, d.game.id)
        val trash = trash(ctx)
        if (!dir.renameTo(trash)) throw IOException(dir.name)
        try { ContentManager.deleteTree(trash) } catch (_: Exception) {} // the next start deletes the rest
    }

    /** Bytes that [discard] frees. */
    internal fun partial(ctx: Context, d: Download): Long = root(ctx, d.store, d.game.id).let { dir ->
        read(dir)?.takeIf { !it.installed }?.let { used(ctx, it) } ?: partFiles(dir).sumOf { it.length() }
    }

    /** Made by [addShortcut] and still for a program in the folder [dir] of [game]: the user may have changed it to another one. */
    internal fun ours(s: Shortcut, game: StoreGame, dir: File) =
        s.store == game.store && s.storeId == game.id && s.exe.startsWith(dir.path + File.separator)

    /** The entry of the Games tab that starts [game], made again if the user has removed it, or null and the reason why not. */
    fun entry(ctx: Context, game: StoreGame): Pair<Shortcut?, String?> {
        fun find() = ShortcutStore.list(ctx).firstOrNull { ours(it, game, root(ctx, game.store, game.id)) }
        return find()?.let { it to null } ?: addShortcut(ctx, game).let { find() to it }
    }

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
        ShortcutStore.list(ctx).filter { ofClient(it, game) }.forEach { ShortcutStore.delete(ctx, it) } // one game, one entry: PanPlay's own copy wins
        return null
    }

    /** The entry that starts the copy of [game] that the store's own program has installed ([SteamGames.entry]). */
    internal fun ofClient(s: Shortcut, game: StoreGame) = s.store == game.store && s.storeId == game.id && s.store == StoreBrand.STEAM.id && SteamClient.isSteam(s.exe)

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

    private suspend fun work(ctx: Context, d: Download, q: DownloadQueue) {
        val store = StoreApi.of(d.store)
        fun gate() { noNetwork(ctx)?.let { throw it } }
        try { load(ctx, store, d, q, ::gate) { ctx.filesDir.usableSpace } }
        catch (e: CancellationException) { throw e }
        catch (e: LoadPaused) { throw e }
        catch (t: Throwable) {
            gate() // without a network this is no failure of the store
            Log.w("PanPlayDownload", "failed", t)
            throw ended(t, store, internet(ctx))
        }
    }

    /** What the user can put right is a pause and no failure. */
    internal fun ended(t: Throwable, store: StoreApi, internet: Boolean = true): UserMessage = t as? LoadPaused
        ?: errorText(t, store).let { if (needsSignIn(t, store)) LoadPaused(it, auto = false, LoadPaused.SIGN_IN) else if (fullStorage(t)) LoadPaused(it, auto = false)
            else if (!internet && noAnswer(t)) LoadPaused(NO_INTERNET, auto = true, LoadPaused.NO_INTERNET) else UserMessage(it) }

    private fun network(ctx: Context) = ctx.getSystemService(ConnectivityManager::class.java).run { getNetworkCapabilities(activeNetwork) }

    /** False: no network at all, so nothing can be reached. */
    fun online(ctx: Context) = network(ctx) != null

    /** Android has reached the internet over the network. Only a hint: some networks block the server that Android asks. */
    private fun internet(ctx: Context) = network(ctx)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    /** Asked again before every part, so that a download does not go on over mobile data. */
    private fun noNetwork(ctx: Context): LoadPaused? {
        val wifiOnly = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE).getBoolean(WIFI_ONLY, true)
        val transports = network(ctx)?.let { n ->
            listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_ETHERNET, NetworkCapabilities.TRANSPORT_CELLULAR, NetworkCapabilities.TRANSPORT_VPN).filter { n.hasTransport(it) }
        }
        return blocked(transports, wifiOnly)?.let { LoadPaused(it, auto = true) }
    }

    /**
     * Why nothing may be loaded now, or null. [transports] of the active network, null without one; a VPN also has those of the
     * networks under it. Metered or not does not count: Android also calls some Wi-Fi networks metered.
     */
    internal fun blocked(transports: List<Int>?, wifiOnly: Boolean): String? {
        val why = when {
            transports == null -> return "No internet connection, or Android blocks it for PanPlay. The download goes on when it is back."
            !wifiOnly -> return null
            NetworkCapabilities.TRANSPORT_CELLULAR in transports -> "This connection uses mobile data."
            NetworkCapabilities.TRANSPORT_WIFI in transports || NetworkCapabilities.TRANSPORT_ETHERNET in transports -> return null
            NetworkCapabilities.TRANSPORT_VPN in transports -> "The VPN does not say if it runs over Wi-Fi."
            else -> "This connection is not Wi-Fi."
        }
        return "$why The download goes on over Wi-Fi, or when you turn off \"Load games only on Wi-Fi\"."
    }

    /** For a download that waits for the network, when [blocked] is null. Without [internet] it would stop again for the same reason. */
    internal fun goesOn(why: String, internet: Boolean) = internet || why != LoadPaused.NO_INTERNET

    /** One run of the queue. [gate] throws [LoadPaused] when nothing may be loaded now; [free]: bytes of free storage. */
    internal suspend fun load(ctx: Context, store: StoreApi, d: Download, q: DownloadQueue, gate: () -> Unit, free: () -> Long) {
        val root = root(ctx, d.store, d.game.id)
        val old = read(root)
        val repair = old?.installed == true
        if (repair && !d.check) return // the app ended between the last file and the note in the queue
        gate()
        val newest = if (repair) null else store.newest(ctx, d.game, old?.language ?: language())
        val renewed = old != null && newest != null && newest.buildId != old.buildId
        val game = if (old == null || renewed) newest!! else old
        val files: StoreFiles
        val content: StoreContent
        if (renewed) {
            // On the device before anything of the new version is: finished files of the old one can have the right size.
            q.change(d.key) { copy(check = true, info = "${store.label} has a newer version of this game${game.version.let { if (it.isEmpty()) "" else " ($it)" }}. PanPlay loads that one and keeps the files that did not change.") }
            q.save()
            val before = try { clean(store.content(ctx, old).files) } catch (_: IOException) { null } // the store may not have it any more
            content = store.content(ctx, game)
            files = clean(content.files)
            if (before != null) { store.filesChanged(ctx, game.id); removeOld(root, before, files) }
        } else {
            content = store.content(ctx, game)
            files = clean(content.files)
        }
        // shortcut: a game with only Steam's protection and no library is found at its first start, which then asks.
        if (d.store == SteamApi.STORE && files.files.any { SteamStart.isLibrary(it.path) }) SteamClient.load(ctx)
        val total = files.files.sumOf { it.size }
        val check = d.check || renewed
        if (check) q.report(LoadProgress(d.key, LoadStage.CHECKING, 0, total))
        val bad = if (check) verify(root, files).mapTo(HashSet()) { it.path } else emptySet()
        if (repair && bad.isEmpty()) return

        val left = missing(root, files, bad)
        if (free() < left + RESERVE) throw LoadPaused("Not enough free space: ${sizeText(left + RESERVE)} needed, ${sizeText(free())} free. Free some space, then tap Continue.", auto = false)

        store.filesChanged(ctx, game.id)
        content.list?.let { list ->
            val f = File(root.apply { mkdirs() }, LIST)
            if (!f.isFile || !f.readBytes().contentEquals(list)) f.writeBytes(list) // an installed game needs it to start, also after a kill right here
        }
        // A check leaves an installed game installed: each wrong file is there until the right one takes its place.
        save(root, game.with(installed = repair, content.dependencies))
        var done = total - left
        var loaded = 0L
        q.report(LoadProgress(d.key, LoadStage.LOADING, done, total))
        val parts = store.parts(ctx, game)
        write(root, files, {
            gate()
            if (free() < MIN_FREE) throw LoadPaused("The device is almost full: ${sizeText(free())} free. $KEPT Free some space, then tap Continue.", auto = false)
            parts(it)
        }, onBytes = { n ->
            synchronized(files) {
                done += n
                if (n > 0) loaded += n
                q.report(LoadProgress(d.key, LoadStage.LOADING, done.coerceIn(0, total), total, loaded))
            }
        }, ahead = store.ahead, bad = bad)
        save(root, game.with(installed = true, content.dependencies))
        val info = if (repair) null else addShortcut(ctx, game) // not after a check: the user may have removed it
        q.change(d.key) { copy(info = info.orEmpty()) }
    }

    /** Files of the version [before] that the new one does not have. Nothing else in the folder is touched. */
    private fun removeOld(root: File, before: StoreFiles, now: StoreFiles) {
        val stay = now.files.mapTo(HashSet()) { it.path }
        for (f in before.files) if (f.path !in stay) {
            val t = target(root, f.path)
            t.delete()
            File(t.path + PART).delete()
            var dir = t.parentFile
            while (dir != null && dir != root && dir.delete()) dir = dir.parentFile // only empty ones
        }
    }

    private fun needsSignIn(t: Throwable, store: StoreApi) = t is UserMessage && t.text == store.signInAgain

    private fun fullStorage(t: Throwable) = generateSequence(t) { it.cause }.take(5).any { it.message?.contains("ENOSPC") == true }

    /** The store was not reached at all. */
    private fun noAnswer(t: Throwable) = t is PartFailed && t.cause !is HttpFail || t is java.net.UnknownHostException || t is java.net.SocketException ||
        t is java.net.SocketTimeoutException || t is javax.net.ssl.SSLException

    internal fun errorText(t: Throwable, store: StoreApi): String = when {
        t is UserMessage -> if (needsSignIn(t, store)) "${t.text} $KEPT" else t.text
        fullStorage(t) -> "The device ran out of free space. $KEPT Free some space, then tap Continue."
        t is DamagedPart -> "${store.label} sent a damaged file. Try again later."
        t is PartFailed || t is HttpFail || noAnswer(t) ->
            "The connection to ${store.label} failed. $KEPT" + if (t is HttpFail || t.cause is HttpFail) " (${t.message})" else ""
        else -> "The installation stopped. $KEPT (${t.message ?: t.javaClass.simpleName})"
    }

    // ---- state file --------------------------------------------------------------------------------------------

    internal fun read(root: File): StoreGame? =
        try { StoreGame.fromJson(JSONObject(File(root, STATE).readText())) } catch (_: IOException) { null } catch (_: JSONException) { null }

    internal fun save(root: File, game: StoreGame) {
        root.mkdirs()
        ContainerManager.replaceText(File(root, STATE), game.toJson().toString(2))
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

    /** Bytes that are still to write. Goes by the sizes: what [write] finds damaged comes on top. [bad]: files that do not count as finished. */
    internal fun missing(root: File, files: StoreFiles, bad: Set<String> = emptySet()): Long = files.files.sumOf { f ->
        val t = target(root, f.path)
        if (f.path !in bad && finished(t, f.size)) return@sumOf 0L
        val have = File(t.path + PART).length()
        var at = 0L
        for (c in f.chunks) { if (at + c.size > have) break; at += c.size }
        f.size - at
    }

    /** The files that are missing or do not have the content of the list. */
    internal suspend fun verify(root: File, files: StoreFiles): List<StoreFile> = files.files.filter { f ->
        val t = target(root, f.path)
        val sha1 = f.sha1?.let { MessageDigest.getInstance("SHA-1") }
        !finished(t, f.size) || false in good(t, f.chunks, whole = sha1) || sha1 != null && !same(sha1, f.sha1.orEmpty())
    }

    private fun sum(c: StoreChunk) = c.md5?.let { MessageDigest.getInstance("MD5") to it } ?: c.sha1?.let { MessageDigest.getInstance("SHA-1") to it }

    /**
     * Which parts of [file] are right. One without a checksum counts when it is there as a whole and [trust] is true. [whole] gets
     * all bytes of the parts that are there.
     */
    private suspend fun good(file: File, chunks: List<StoreChunk>, trust: Boolean = true, whole: MessageDigest? = null): BooleanArray {
        val ok = BooleanArray(chunks.size)
        if (!file.isFile) return ok
        file.inputStream().use { s ->
            val buf = ByteArray(BUFFER)
            chunks.forEachIndexed { i, c ->
                val sum = sum(c)
                var left = c.size
                while (left > 0) {
                    currentCoroutineContext().ensureActive()
                    val n = s.read(buf, 0, minOf(left, BUFFER.toLong()).toInt())
                    if (n < 0) return ok
                    sum?.first?.update(buf, 0, n)
                    whole?.update(buf, 0, n)
                    left -= n
                }
                ok[i] = if (sum != null) same(sum.first, sum.second) else trust
            }
        }
        return ok
    }

    private fun same(hash: MessageDigest, hex: String) = hash.digest().joinToString("") { "%02x".format(it) }.equals(hex, true)

    /** The part [c] at [at] of a file that is there but wrong as a whole, or null if this part is not right either. */
    private fun reuse(old: File, at: Long, c: StoreChunk): ByteArray? {
        val sum = sum(c) ?: return null
        if (c.size > MAX_PACKED || at + c.size > old.length()) return null
        val data = ByteArray(c.size.toInt())
        RandomAccessFile(old, "r").use { it.seek(at); it.readFully(data) }
        return data.takeIf { same(sum.first.apply { update(data) }, sum.second) }
    }

    private class Loaded(val bytes: ByteArray, val packed: Boolean)

    /**
     * One step of the writer: puts [data] at [at] of [file], and gives the file its name after the [last] one. Without [data] the part
     * is already there. [sha1] runs over the whole file.
     */
    private class Item(val file: StoreFile, val at: Long, val chunk: StoreChunk?, val data: Deferred<Loaded>?, val last: Boolean, val sha1: MessageDigest?)

    /**
     * Writes everything that is missing. Up to [ahead] + 2 parts load at the same time, across file borders, and stay packed until one
     * writer has written them in order. A cancel is a pause: everything stays. [onBytes]: unpacked bytes that were added, below zero for
     * a part that [missing] had counted and that is damaged. [pause]: milliseconds before the second try, twice as long before each
     * further one. [bad]: files that are there with the right size but the wrong content.
     */
    internal suspend fun write(
        root: File, files: StoreFiles, fetch: suspend (StoreChunk) -> ByteArray, onBytes: (Long) -> Unit, pause: Long = 1000, ahead: Int = 2, bad: Set<String> = emptySet()
    ) {
        val wrong: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply { addAll(bad) }
        try { write(root, files, fetch, onBytes, pause, ahead, wrong, trust = true) }
        catch (_: WrongFile) { write(root, files, fetch, onBytes, pause, ahead, wrong, trust = false) } // loads the parts again that nobody can check
    }

    private suspend fun write(
        root: File, files: StoreFiles, fetch: suspend (StoreChunk) -> ByteArray, onBytes: (Long) -> Unit, pause: Long, ahead: Int, wrong: MutableSet<String>, trust: Boolean
    ) = coroutineScope {
        root.mkdirs()
        for (d in files.folders) target(root, d).let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Could not create the folder $d") }
        // One part that the writer waits for, [ahead] in the channel, and one that waits for a place in it.
        val items = Channel<Item>(ahead)
        launch {
            for (f in files.files) {
                val t = target(root, f.path)
                if (finished(t, f.size) && f.path !in wrong) continue
                val part = File(t.path + PART)
                val have = part.length()
                // Read again and not only counted: the device may have lost bytes when it went off.
                val ok = good(part, f.chunks, trust)
                // Parts with their own checksums make the one of the file needless.
                val sha1 = if (needsWhole(f)) MessageDigest.getInstance("SHA-1") else null
                if (f.chunks.isEmpty()) items.send(Item(f, 0, null, null, last = true, sha1))
                var at = 0L
                f.chunks.forEachIndexed { i, c ->
                    val here = at
                    if (!ok[i] && at + c.size <= have) onBytes(-c.size)
                    val data = if (ok[i]) null else async {
                        (if (t.isFile) reuse(t, here, c) else null)?.let { Loaded(it, false) } ?: Loaded(loadPart(c, fetch, pause), c.md5 != null)
                    }
                    items.send(Item(f, at, c, data, last = i == f.chunks.size - 1, sha1))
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
                    RandomAccessFile(part, "rw").also { out = it }
                }
                if (i.chunk != null) {
                    o.seek(i.at)
                    if (i.data != null) {
                        unpack(i.data.await(), i.chunk, o, i.sha1)
                        onBytes(i.chunk.size)
                    } else if (i.sha1 != null) read(o, i.chunk.size, i.sha1)
                }
                if (i.last) {
                    o.setLength(i.file.size)
                    o.close()
                    out = null
                    if (i.sha1 != null && !same(i.sha1, i.file.sha1.orEmpty())) {
                        if (trust) throw WrongFile()
                        part.delete()
                        throw DamagedPart()
                    }
                    if (!part.renameTo(t)) throw IOException("Could not write ${i.file.path}")
                    wrong.remove(i.file.path)
                }
            }
        } finally { out?.close() }
    }

    private fun needsWhole(f: StoreFile) = f.sha1 != null && f.chunks.any { it.md5 == null && it.sha1 == null }

    private suspend fun read(from: RandomAccessFile, size: Long, sha1: MessageDigest) {
        val buf = ByteArray(BUFFER)
        var left = size
        while (left > 0) {
            currentCoroutineContext().ensureActive()
            val n = from.read(buf, 0, minOf(left, BUFFER.toLong()).toInt())
            if (n < 0) throw IOException("The loaded part is gone")
            sha1.update(buf, 0, n)
            left -= n
        }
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

    private suspend fun unpack(loaded: Loaded, c: StoreChunk, out: RandomAccessFile, sha1: MessageDigest?) {
        val data = loaded.bytes
        if (!loaded.packed) {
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
        if (size != c.size || !same(md5, c.md5.orEmpty())) throw DamagedPart()
    }
}
