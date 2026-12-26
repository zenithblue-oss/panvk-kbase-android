// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date

/**
 * One entry of assets/component-sources.json: which release files of [repo] are versions of [type].
 * [tag]: only this release (projects that keep all versions in one), "" = the newest 30 releases.
 * [folders]: folder name in the archive to system32 or syswow64; empty = a .wcp package with its own profile.json.
 * [test]: nightly or experimental, hidden until the user asks for test builds.
 * The archive format is recognized from the file itself (tar.xz, tar.zst, tar.gz, zip; for drivers also a plain .so).
 */
data class ComponentSource(
    val type: String, val repo: String, val tag: String, val asset: Regex, val folders: Map<String, String>,
    val fits: String, val note: String, val test: Boolean
)

/** One downloadable file. [sha256] is GitHub's digest, or null when GitHub gives none. */
data class Offer(
    val source: ComponentSource, val tag: String, val asset: String, val assetId: Long, val url: String,
    val size: Long, val sha256: String?, val date: String, val prerelease: Boolean
) {
    val type get() = source.type
    /** Folder and version name. The id of the file is part of it, because some projects replace files under the same name. */
    val versionName get() = ComponentSources.shortName(tag, asset).take(100).replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.') + "_$assetId"
}

object ComponentSources {
    private const val MAX_AGE_MS = 6L * 3600 * 1000
    private const val MAX_FILE = 2L shl 30
    private val REPO = Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+")
    private val HEX64 = Regex("[0-9a-fA-F]{64}")

    /** File name without its ending; with the tag when the file name does not tell the version. */
    fun shortName(tag: String, asset: String): String {
        val base = asset.replace(Regex("\\.(wcp|zip|so|tar\\.\\w+)$"), "").removeSuffix(".adpkg")
        // GameNative's Proton: the file has the same name in every release, only the tag has the date.
        if (tag.startsWith(base.removeSuffix("arm64ec"))) return tag
        return if (Regex("\\d\\.\\d|\\d{4}").containsMatchIn(base)) base else "$tag $base"
    }

    fun parseSources(json: String): List<ComponentSource> {
        val a = JSONObject(json).getJSONArray("sources")
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val folders = o.optJSONObject("folders")?.let { f -> f.keys().asSequence().associateWith { f.getString(it) } } ?: emptyMap()
            require(REPO.matches(o.getString("repo"))) { "bad repo ${o.getString("repo")}" }
            require(folders.values.all { it in ComponentPrefix.DIRS }) { "bad folder in ${o.getString("repo")}" }
            ComponentSource(o.getString("type"), o.getString("repo"), o.optString("tag"), Regex(o.getString("asset")), folders,
                o.getString("fits"), o.optString("note"), o.optBoolean("test"))
        }
    }

    fun all(ctx: Context): List<ComponentSource> =
        parseSources(ctx.assets.open("component-sources.json").bufferedReader().use { it.readText() })

    /** The fields this app needs of GitHub's answer: a list of releases, or one release. */
    fun reduce(answer: String): JSONArray {
        fun copy(o: JSONObject, vararg keys: String) = JSONObject().apply { for (k in keys) if (!o.isNull(k)) put(k, o.get(k)) }
        val a = if (answer.trimStart().startsWith("{")) JSONArray().put(JSONObject(answer)) else JSONArray(answer)
        val out = JSONArray()
        for (i in 0 until a.length()) {
            val r = a.getJSONObject(i)
            val files = r.optJSONArray("assets") ?: JSONArray()
            val kept = JSONArray()
            for (j in 0 until files.length()) kept.put(copy(files.getJSONObject(j), "id", "name", "size", "digest", "browser_download_url", "updated_at"))
            out.put(copy(r, "tag_name", "prerelease", "draft").put("assets", kept))
        }
        return out
    }

    /** Numbers of a file name, for the order inside one release only. */
    private fun numbers(name: String) = Regex("\\d+").findAll(name.removePrefix("dxvk-").replace("arm64ec", "")).map { it.value.toLongOrNull() ?: 0 }.toList()
    private val newestFirst = Comparator<Offer> { a, b ->
        val x = numbers(a.asset); val y = numbers(b.asset)
        for (i in 0 until maxOf(x.size, y.size)) { val c = (y.getOrNull(i) ?: -1).compareTo(x.getOrNull(i) ?: -1); if (c != 0) return@Comparator c }
        0
    }

    /** Files of [src] in a (reduced) release list, newest first. */
    fun parseReleases(releases: JSONArray, src: ComponentSource): List<Offer> = (0 until releases.length()).flatMap { i ->
        val r = releases.optJSONObject(i)
        val files = r?.optJSONArray("assets")
        if (r == null || files == null || r.optBoolean("draft")) emptyList()
        else (0 until files.length()).mapNotNull { j ->
            val f = files.optJSONObject(j) ?: return@mapNotNull null
            val url = f.optString("browser_download_url")
            val size = f.optLong("size")
            if (!src.asset.matches(f.optString("name")) || size !in 1..MAX_FILE ||
                !url.startsWith("https://github.com/${src.repo}/releases/download/", ignoreCase = true)) null
            else Offer(src, r.optString("tag_name"), f.optString("name"), f.optLong("id"), url, size,
                f.optString("digest").removePrefix("sha256:").takeIf { HEX64.matches(it) }?.lowercase(),
                f.optString("updated_at").take(10), r.optBoolean("prerelease"))
        }.sortedWith(newestFirst)
    }

    /** [releases]: null when there is no list at all. [note]: a problem to show next to it. */
    class Listing(val releases: JSONArray?, val timeMs: Long, val note: String?)

    fun rateLimitNote(resetSec: Long?): String = if (resetSec == null) Lang.s(R.string.sources_limit)
        else Lang.s(R.string.sources_limit_until, DateFormat.getTimeInstance(DateFormat.SHORT, Lang.dates).format(Date(resetSec * 1000)))

    /**
     * What stands under "fits" and "note" in component-sources.json. The English sentence is the key, because installed versions keep it
     * in their [ContentSource.FILE]. After a change of one, the old sentence is shown in English.
     */
    internal val SENTENCES = listOf(
        R.string.sources_fits_both, R.string.sources_fits_32_slow_64, R.string.sources_fits_32, R.string.sources_fits_mali, R.string.sources_fits_g57,
        R.string.sources_fits_g57_device, R.string.sources_note_gamenative, R.string.sources_note_dxvk, R.string.sources_note_dxvk_gplasync,
        R.string.sources_note_dxvk_sarek, R.string.sources_note_dxvk_official, R.string.sources_note_variants, R.string.sources_note_vkd3d,
        R.string.sources_note_vkd3d_official, R.string.sources_note_fex, R.string.sources_note_box64, R.string.sources_note_box64_nightly,
        R.string.sources_note_panplay_driver, R.string.sources_note_third_party_driver
    )

    /** [english] in the language of the app, or as it is: a sentence of another version of PanPlay. */
    fun shown(english: String): String = SENTENCES.firstOrNull { Lang.en(it) == english }?.let { Lang.s(it) } ?: english

    /** The releases for [src]: from the cache while it is younger than 6 hours, else from GitHub. [force]: ask GitHub now. */
    suspend fun load(ctx: Context, src: ComponentSource, force: Boolean): Listing = withContext(Dispatchers.IO) {
        val file = File(ctx.filesDir, "component-lists/${GameLoopMath.safe("${src.repo}_${src.tag}")}.json")
        val cached = try { JSONObject(file.readText()) } catch (_: Exception) { null }
        val old = cached?.optJSONArray("releases")
        val oldTime = cached?.optLong("time") ?: 0
        val oldTag = cached?.optString("etag").orEmpty()
        if (old != null && !force && System.currentTimeMillis() - oldTime in 0..MAX_AGE_MS) return@withContext Listing(old, oldTime, null)
        fun save(releases: JSONArray, etag: String): Listing {
            val now = System.currentTimeMillis()
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp")
                tmp.writeText(JSONObject().put("time", now).put("etag", etag).put("releases", releases).toString())
                tmp.renameTo(file)
            } catch (_: IOException) {} // without a cache the next visit asks GitHub again
            return Listing(releases, now, null)
        }
        fun failed(note: String) = Listing(old, oldTime, note)
        var c: HttpURLConnection? = null
        try {
            val path = if (src.tag.isEmpty()) "?per_page=30" else "/tags/${src.tag}"
            c = URL("https://api.github.com/repos/${src.repo}/releases$path").openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "PanPlay") // the default one names the phone model
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (old != null && oldTag.isNotEmpty()) c.setRequestProperty("If-None-Match", oldTag)
            val code = c.responseCode
            when {
                c.url.protocol != "https" -> failed(Lang.s(R.string.sources_not_encrypted))
                code == 304 && old != null -> save(old, oldTag)
                code == 200 -> save(reduce(c.inputStream.use { readCapped(it) }), c.getHeaderField("ETag") ?: "")
                code == 429 || (code == 403 && c.getHeaderField("X-RateLimit-Remaining") == "0") ->
                    failed(rateLimitNote(c.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()))
                code == 404 -> failed(Lang.s(R.string.sources_gone))
                else -> failed(Lang.s(R.string.sources_http, code))
            }
        } catch (e: IOException) {
            failed(if (noConnection(e)) downloadError(e) else Lang.s(R.string.sources_failed, e.message))
        } catch (_: org.json.JSONException) {
            failed(Lang.s(R.string.sources_unreadable))
        } finally { c?.disconnect() }
    }

    private fun readCapped(i: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = i.read(buf)
            if (n < 0) return out.toString("UTF-8")
            out.write(buf, 0, n)
            if (out.size() > 16 shl 20) throw IOException("the list is larger than 16 MiB")
        }
    }
}
