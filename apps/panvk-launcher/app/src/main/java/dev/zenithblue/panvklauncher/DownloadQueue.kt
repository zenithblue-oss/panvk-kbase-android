// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

enum class LoadState { RUNNING, WAITING, PAUSED, FAILED, DONE }

/**
 * One game in the [DownloadQueue]. [reason]: why it is paused or failed, a sentence for the user; [why]: the same for the code, one
 * of the constants of [LoadPaused] or "". [auto]: paused by the network, goes on by itself when that
 * is back. [check]: compare every file with the list before going on, because the ones on the device may be wrong or of another
 * version. [info]: something that the user should know, whatever the state. [done] and [total]: unpacked bytes, 0 if not known.
 */
data class Download(
    val store: String, val game: StoreTitle, val state: LoadState = LoadState.WAITING, val reason: String = "", val auto: Boolean = false,
    val check: Boolean = false, val info: String = "", val done: Long = 0, val total: Long = 0,
    val why: String = ""
) {
    val key get() = "$store/${game.id}"
    val active get() = state == LoadState.RUNNING || state == LoadState.WAITING

    fun toJson(): JSONObject = JSONObject().put("store", store).put("id", game.id).put("title", game.title).put("item", game.item).put("note", game.note)
        .put("offline", game.offline).put("ownership", game.ownership).put("image", game.image).put("state", state.name).put("reason", reason)
        .put("auto", auto).put("check", check).put("info", info).put("done", done).put("total", total).put("why", why)

    companion object {
        /** Null for an entry that this version of the app cannot read. */
        fun fromJson(j: JSONObject): Download? = try {
            Download(
                j.getString("store"),
                StoreTitle(j.getString("id"), j.getString("title"), j.optString("item"), j.optString("note"), offline = j.optBoolean("offline", true),
                    ownership = j.optBoolean("ownership"), image = j.optString("image")),
                LoadState.valueOf(j.getString("state")), j.optString("reason"), j.optBoolean("auto"), j.optBoolean("check"), j.optString("info"),
                j.optLong("done"), j.optLong("total"), if (j.has("why")) j.optString("why") else oldWhy(j.optString("reason"))
            )
        } catch (_: JSONException) { null } catch (_: IllegalArgumentException) { null }

        /** Up to PanPlay 1.4.0 there was only the English sentence. That of [LoadPaused.NO_INTERNET] is not needed: [DownloadQueue.restore] tries those again. */
        private fun oldWhy(reason: String) = if (Regex("Sign in to .+ again\\..*").matches(reason)) LoadPaused.SIGN_IN else ""
    }
}

/** [step] is a word for the user. [loaded]: bytes of this run, for the [speed] in bytes per second. */
data class LoadProgress(val key: String, val step: String, val done: Long, val total: Long, val loaded: Long = 0, val speed: Long = 0) {
    val part get() = if (step == LOADING && total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null

    companion object {
        const val LOADING = "Downloading"
        const val PREPARING = "Preparing"
        const val CHECKING = "Checking files"
    }
}

/** Ends a download without a failure: the user can continue it, or it does so itself ([Download.auto]). [why]: see [Download.why]. */
class LoadPaused(text: String, val auto: Boolean, val why: String = "") : UserMessage(text) {
    /** Stored in the file of the queue: never change the values. */
    companion object {
        const val SIGN_IN = "signin"
        const val NO_INTERNET = "nointernet"
    }
}

/** Bytes per second over the last ten seconds. */
internal class Speed {
    private val seen = ArrayDeque<Pair<Long, Long>>()
    fun add(ms: Long, bytes: Long): Long {
        seen.addLast(ms to bytes)
        while (seen.size > 2 && ms - seen.first().first > 10_000) seen.removeFirst()
        val time = ms - seen.first().first
        return if (time <= 0) 0 else (bytes - seen.first().second) * 1000 / time
    }
}

/**
 * The games to load, one at a time, in the order of [all]. Outlives the screens and is kept in [file], null for a queue that nothing
 * stores. [run] loads a game and is cancelled for a pause; [delete] removes what it has loaded. Functions are for the thread of
 * [scope], except [change], [report] and [save]. [boot]: a number that is another one after each start of the phone.
 */
class DownloadQueue(
    private val file: File?, private val scope: CoroutineScope, private val boot: Int = 0, private val delete: (Download) -> Unit = {},
    private val onStart: () -> Unit = {}, private val run: suspend (Download, DownloadQueue) -> Unit
) {
    var all by mutableStateOf(emptyList<Download>()); private set
    /** Of the running game, renewed once a second. */
    var progress by mutableStateOf<LoadProgress?>(null); private set
    /** Changes after every finished, paused or deleted game: read the installed files again. */
    var revision by mutableIntStateOf(0); private set
    val running get() = all.firstOrNull { it.state == LoadState.RUNNING }

    private var job: Job? = null
    private var jobKey = ""
    private val stopping = HashSet<String>()
    private val disk = Any()
    @Volatile private var now: LoadProgress? = null

    fun find(key: String) = all.firstOrNull { it.key == key }

    // ---- kept in the file --------------------------------------------------------------------------------------

    /**
     * After a kill or a restart of the phone: what ran or waited goes on, in the same order. When the phone went off during a
     * download, files that looked finished may have lost their last bytes, so they are compared.
     */
    fun restore(more: List<Download> = emptyList()) {
        val j = try { JSONObject(file?.readText() ?: "{}") } catch (_: IOException) { JSONObject() } catch (_: JSONException) { JSONObject() }
        val saved = j.optJSONArray("all")?.let { a -> List(a.length()) { a.optJSONObject(it) }.mapNotNull { it?.let(Download::fromJson) } }.orEmpty().distinctBy { it.key }
        val off = j.optInt("boot") != boot
        all = saved.map { d ->
            if (d.state == LoadState.RUNNING) d.copy(state = LoadState.WAITING, check = d.check || off)
            else if (d.auto) d.copy(state = LoadState.WAITING, auto = false, reason = "", why = "") else d
        } + more.filter { m -> saved.none { it.key == m.key } }
        pump()
    }

    @Throws(IOException::class)
    fun save() = synchronized(disk) {
        if (file != null) ContainerManager.replaceText(file, JSONObject().put("boot", boot).put("all", JSONArray(all.map { it.toJson() })).toString(1))
    }

    /** A full storage must not end the app; the next change writes everything again. */
    private fun store() { if (file != null) scope.launch(Dispatchers.IO) { try { save() } catch (_: IOException) {} } }

    // ---- what the user does -------------------------------------------------------------------------------------

    @Synchronized fun change(key: String, to: Download.() -> Download) { all = all.map { if (it.key == key) it.to() else it } }
    @Synchronized private fun edit(to: (List<Download>) -> List<Download>) { all = to(all) }

    /** A new game goes to the end. One that is paused or failed continues in its place. */
    fun add(d: Download) {
        val old = find(d.key)
        if (d.key in stopping || old?.active == true) return
        if (old == null || old.state == LoadState.DONE) edit { l -> l.filter { it.key != d.key } + d }
        else change(d.key) { copy(check = check || d.check).again() }
        pump(); store()
    }

    private fun Download.again() = copy(state = LoadState.WAITING, reason = "", why = "", auto = false)
    private fun Download.canGoOn() = (state == LoadState.PAUSED || state == LoadState.FAILED) && key !in stopping

    fun resume(key: String) { change(key) { if (canGoOn()) again() else this }; pump(); store() }
    fun resumeAll() { edit { l -> l.map { if (it.canGoOn()) it.again() else it } }; pump(); store() }
    /** The network is back, for those with [which]. */
    fun resumeAuto(which: (Download) -> Boolean = { true }) {
        if (all.any { it.auto && which(it) }) { edit { l -> l.map { if (it.auto && which(it) && it.canGoOn()) it.again() else it } }; pump(); store() }
    }

    fun pause(key: String) = pause { it.key == key }
    fun pauseAll() = pause { true }
    private fun pause(which: (Download) -> Boolean) {
        val runs = running?.takeIf(which)
        edit { l -> l.map { if (which(it) && (it.active || it.auto)) it.at(now).copy(state = LoadState.PAUSED, reason = "", why = "", auto = false) else it } }
        if (runs != null) { progress = null; job?.cancel() }
        store()
    }

    /** The next one after the running game. */
    fun first(key: String) { edit { l -> l.filter { it.key == key } + l.filter { it.key != key } }; store() }

    /** From the list only. */
    fun forget(key: String) { edit { l -> l.filter { it.key != key || it.state == LoadState.RUNNING } }; store() }
    fun forgetDone() { edit { l -> l.filter { it.state != LoadState.DONE } }; store() }

    /** Takes the game out and deletes what is loaded, after the last write of a running one has ended. */
    fun stop(key: String): Job = scope.launch {
        if (find(key) == null || !stopping.add(key)) return@launch
        try {
            pause(key)
            if (jobKey == key) job?.join()
            withContext(Dispatchers.IO) { find(key)?.let(delete) }
            edit { l -> l.filter { it.key != key } }
        } catch (e: IOException) { change(key) { copy(reason = "The loaded files could not be deleted. Try again. (${e.message})", why = "") } }
        finally { stopping.remove(key) }
        revision++
        pump(); store()
    }

    // ---- the running one ----------------------------------------------------------------------------------------

    /** From [run], as often as it likes. */
    fun report(p: LoadProgress) {
        val step = now?.step
        now = p
        if (step != p.step && progress?.key == p.key) progress = p
    }

    private fun Download.at(p: LoadProgress?) = if (p?.key == key && p.total > 0) copy(done = p.done, total = p.total) else this

    private fun pump() {
        if (job != null) return
        val d = all.firstOrNull { it.state == LoadState.WAITING && it.key !in stopping } ?: return
        change(d.key) { copy(state = LoadState.RUNNING, reason = "") }
        now = LoadProgress(d.key, LoadProgress.PREPARING, d.done, d.total)
        progress = now
        jobKey = d.key
        job = scope.launch {
            var end: Download.() -> Download = { this }
            try {
                coroutineScope {
                    val tick = launch { tick(d.key) }
                    withContext(Dispatchers.IO) { run(d, this@DownloadQueue) }
                    tick.cancel()
                }
                end = { copy(state = LoadState.DONE, done = total, reason = "", check = false) }
            } catch (_: CancellationException) {
                if (isActive) end = { copy(state = LoadState.FAILED, reason = "The download was interrupted.") } // by itself, not by a pause
            } catch (e: LoadPaused) { end = { copy(state = LoadState.PAUSED, reason = e.text, why = e.why, auto = e.auto) } }
            catch (t: Throwable) { end = { copy(state = LoadState.FAILED, reason = (t as? UserMessage)?.text ?: t.toString()) } }
            // Paused in the meantime: stays so, except when it was finished before that.
            change(d.key) { at(now).let { a -> a.end().takeIf { state == LoadState.RUNNING || it.state == LoadState.DONE } ?: this } }
            job = null
            jobKey = ""
            now = null
            progress = null
            revision++
            pump(); store()
        }
        onStart()
    }

    private suspend fun tick(key: String) {
        val speed = Speed()
        var n = 0
        while (true) {
            now?.let { p -> speed.add(System.nanoTime() / 1_000_000, p.loaded).let { s -> if (running?.key == key) progress = p.copy(speed = s) } }
            if (++n % 10 == 0) { change(key) { at(now) }; store() }
            delay(1000)
        }
    }
}

// ---- texts for the page, the cards and the notification --------------------------------------------------------------

/** A few words, for a card. [p] counts only for the running game. */
internal fun loadText(d: Download, p: LoadProgress?): String {
    val percent = if (d.total > 0) ", ${d.done * 100 / d.total} %" else ""
    return when (d.state) {
        LoadState.RUNNING -> p?.takeIf { it.key == d.key }.let { r -> r?.part?.let { "${r.step}, ${(it * 100).toInt()} %" } ?: "${r?.step ?: LoadProgress.PREPARING}…" }
        LoadState.WAITING -> "Waiting$percent"
        LoadState.PAUSED -> "Paused$percent"
        LoadState.FAILED -> "Failed$percent"
        LoadState.DONE -> "Installed"
    }
}

/** Size, speed and time, as far as they are known, or "". */
internal fun loadFacts(d: Download, p: LoadProgress?): String {
    val r = p?.takeIf { it.key == d.key && d.state == LoadState.RUNNING }
    val done = r?.done ?: d.done
    val total = r?.total ?: d.total
    if (total <= 0) return ""
    if (d.state == LoadState.DONE) return sizeText(total)
    val size = "${sizeText(done)} of ${sizeText(total)}"
    return if (r == null || r.part == null || r.speed <= 0) size else "$size, ${mib(r.speed)}/s, ${timeText((total - done) / r.speed)} left"
}

/** For the notification, the most important first. [waiting]: number of games after this one. */
internal fun loadLines(d: Download, p: LoadProgress?, waiting: Int): List<String> = listOf(
    loadText(d, p), loadFacts(d, p), when (waiting) { 0 -> ""; 1 -> "1 more game waits"; else -> "$waiting more games wait" }
).filter { it.isNotEmpty() }

internal fun timeText(seconds: Long): String = when {
    seconds < 60 -> "less than a minute"
    seconds < 3600 -> "${seconds / 60} min"
    else -> "${seconds / 3600} h ${seconds / 60 % 60} min"
}
