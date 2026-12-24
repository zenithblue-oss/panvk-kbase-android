// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The stores' own image servers. Complete names only: a subdomain can belong to somebody else. */
private val COVER_HOSTS = (1..4).flatMap { listOf("images-$it.gog.com", "images-$it.gog-statics.com") }.toSet() +
    setOf("images.gog.com", "images.gog-statics.com", "cdn1.epicgames.com", "shared.fastly.steamstatic.com")

internal fun coverAllowed(address: String): Boolean {
    val u = try { URL(address) } catch (_: MalformedURLException) { return false }
    return u.protocol == "https" && u.host.lowercase() in COVER_HOSTS && u.port in listOf(-1, 443) && u.userInfo == null
}

/** Which power of two makes a picture small enough for a card, or null if the file cannot be a cover. */
internal fun coverSample(width: Int, height: Int): Int? {
    val pixels = width.toLong() * height
    if (width <= 0 || height <= 0 || pixels > 50_000_000) return null
    var s = 1
    while (pixels / (s * s) > 600_000) s *= 2
    return s
}

/** Cover images of store games, in memory and in the cache folder. Requests have no cookies and no tokens. */
object Covers {
    private const val MAX_BYTES = 3 shl 20
    private const val MAX_DISK = 100L shl 20
    private val memory = object : LruCache<String, ImageBitmap>(64 shl 20) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.asAndroidBitmap().allocationByteCount
    }
    private val limit = Semaphore(4)
    /** The server has no such image: not asked again until the next start of the app. */
    private val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var written = 0

    private fun dir(ctx: Context) = File(ctx.cacheDir, "covers")
    private fun file(ctx: Context, key: String) = File(dir(ctx), UUID.nameUUIDFromBytes(key.toByteArray()).toString())
    /** "store/id" to the address of the image in the cache: the Games tab has no address of its own. */
    private fun addresses(ctx: Context) = ctx.getSharedPreferences("covers", Context.MODE_PRIVATE)

    fun cached(store: String, id: String): ImageBitmap? = memory["$store/$id"]

    /** The cover of a game, or null. [url]: its address if the caller knows it. */
    suspend fun load(ctx: Context, store: String, id: String, url: String = ""): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "$store/$id"
        cached(store, id) ?: limit.withPermit {
            stored(ctx, key, url) ?: if (store != StoreBrand.STEAM.id) null else SteamGames.coverAddresses(id).let { a ->
                a.firstOrNull()?.let { stored(ctx, key, it) } ?: read(SteamGames.localCover(ctx, id)) ?: a.lastOrNull()?.let { stored(ctx, key, it) }
            }
        }?.also { memory.put(key, it) }
    }

    private suspend fun stored(ctx: Context, key: String, url: String): ImageBitmap? {
        val f = file(ctx, key)
        val known = addresses(ctx).getString(key, "").orEmpty()
        val address = url.ifEmpty { known }
        val old = read(f)
        if (old != null && address == known) { f.setLastModified(System.currentTimeMillis()); return old }
        if (!coverAllowed(address) || address in missing) return old
        return try {
            val data = fetch(address)
            decode(data)?.also { save(ctx, f, data); if (!StoreDemo.on) addresses(ctx).edit().putString(key, address).apply() } ?: old
        } catch (e: IOException) {
            if (e is HttpFail) missing += address
            old
        }
    }

    private suspend fun fetch(address: String): ByteArray {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 15_000
        c.instanceFollowRedirects = false // only the hosts of the list
        c.setRequestProperty("User-Agent", "PanPlay") // the default one names the phone model
        return try { GogApi.read(c, "cover", MAX_BYTES) } finally { c.disconnect() }
    }

    private fun save(ctx: Context, f: File, data: ByteArray) {
        if (StoreDemo.on) return
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(data)
        tmp.renameTo(f)
        if (written++ % 50 == 0) trim(dir(ctx), MAX_DISK) // not after every image: it reads the whole folder
    }

    /** Deletes the images that nobody has looked at for the longest time. */
    internal fun trim(dir: File, max: Long) {
        val all = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var sum = 0L
        for (f in all) { sum += f.length(); if (sum > max) f.delete() }
    }

    private fun read(f: File?): ImageBitmap? = try {
        if (f == null || !f.isFile || f.length() > MAX_BYTES) null else decode(f.readBytes())
    } catch (_: IOException) { null }

    private fun decode(data: ByteArray): ImageBitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        o.inSampleSize = coverSample(o.outWidth, o.outHeight) ?: return null
        o.inJustDecodeBounds = false
        o.inPreferredConfig = Bitmap.Config.HARDWARE // goes to the GPU here and not while the list scrolls
        return BitmapFactory.decodeByteArray(data, 0, data.size, o)?.asImageBitmap()
    }

    /** After a sign-out: the covers of the account go, those of the games in [keep] stay. */
    fun forget(ctx: Context, store: String, keep: Set<String>) {
        val gone = addresses(ctx).all.keys.filter { it.startsWith("$store/") && it.substringAfter('/') !in keep }
        val edit = addresses(ctx).edit()
        for (k in gone) { file(ctx, k).delete(); memory.remove(k); edit.remove(k) }
        edit.apply()
    }
}
