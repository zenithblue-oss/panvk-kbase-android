// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** The stores' own image servers. Complete names only: a subdomain can belong to somebody else. */
private val COVER_HOSTS = (1..4).flatMap { listOf("images-$it.gog.com", "images-$it.gog-statics.com") }.toSet() +
    setOf("images.gog.com", "images.gog-statics.com", "cdn1.epicgames.com", "shared.fastly.steamstatic.com")

internal fun coverAllowed(address: String): Boolean {
    val u = address.toHttpUrlOrNull() ?: return false // the parser that also makes the request
    return u.isHttps && u.host in COVER_HOSTS && u.port == 443 && u.username.isEmpty() && u.password.isEmpty()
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
    /** HTTP/2: all pictures of a server share one connection. A new one for each picture took longer than the picture. */
    private val http by lazy {
        OkHttpClient.Builder().followRedirects(false) // only the hosts of the list
            .callTimeout(30, TimeUnit.SECONDS).dispatcher(Dispatcher().apply { maxRequestsPerHost = 12 }).build()
    }
    /** The server has no such image: not asked again until the next start of the app. */
    private val missing: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var written = 0

    private fun dir(ctx: Context) = File(ctx.cacheDir, "covers")
    private fun file(ctx: Context, key: String) = File(dir(ctx), UUID.nameUUIDFromBytes(key.toByteArray()).toString())
    /** "store/id" to the address of the image in the cache: the Games tab has no address of its own. */
    private fun addresses(ctx: Context) = ctx.getSharedPreferences("covers", Context.MODE_PRIVATE)

    /** The screen of a game lies over the launcher, whose tiles let go of their pictures, see [Cover]. */
    var away by mutableStateOf(false); private set
    /** The pictures that the tiles had then, "store/id". */
    private val shown: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** A game starts: up to 64 MB for it, and the pictures of the tiles. They come back from the cache folder. */
    fun forget() { memory.evictAll(); away = true }
    fun gaveUp(store: String, id: String) { shown += "$store/$id" }

    /** The game is over. The pictures come first and then the tiles ask for them, so that nobody sees them load. */
    fun back(ctx: Context) {
        if (!away) return
        val app = ctx.applicationContext
        Thread({
            try { for (k in shown) local(app, k.substringBefore('/'), k.substringAfter('/')) } finally { shown.clear(); away = false }
        }, "covers").start()
    }

    /** Android wants memory. What is on the screen stays. */
    fun trim() = memory.evictAll()

    fun cached(store: String, id: String): ImageBitmap? = memory["$store/$id"]

    /** The cover of a game, or null. [url]: its address if the caller knows it. */
    suspend fun load(ctx: Context, store: String, id: String, url: String = ""): ImageBitmap? = withContext(Dispatchers.IO) {
        val key = "$store/$id"
        (cached(store, id) ?: stored(ctx, key, url) ?: if (store != StoreBrand.STEAM.id) null else SteamGames.coverAddresses(id).let { a ->
            a.firstOrNull()?.let { stored(ctx, key, it) } ?: read(SteamGames.localCover(ctx, id)) ?: a.lastOrNull()?.let { stored(ctx, key, it) }
        })?.also { memory.put(key, it) }
    }

    /** The same picture from this device only, or null. Not on the main thread. */
    fun local(ctx: Context, store: String, id: String): ImageBitmap? =
        cached(store, id) ?: (read(file(ctx, "$store/$id")) ?: if (store == StoreBrand.STEAM.id) read(SteamGames.localCover(ctx, id)) else null)
            ?.also { memory.put("$store/$id", it) }

    private suspend fun stored(ctx: Context, key: String, url: String): ImageBitmap? {
        val f = file(ctx, key)
        val known = addresses(ctx).getString(key, "").orEmpty()
        val address = url.ifEmpty { known }
        val old = read(f)
        if (old != null && address == known) { f.setLastModified(System.currentTimeMillis()); return old }
        if (!coverAllowed(address) || address in missing) return old
        return try {
            if (StoreDemo.on) StoreDemo.picture(key)
            val data = fetch(address)
            decode(data)?.also { save(ctx, f, data); if (!StoreDemo.on) addresses(ctx).edit().putString(key, address).apply() } ?: old
        } catch (e: IOException) {
            if (e is HttpFail && e.code in listOf(403, 404, 410)) missing += address // not a busy server
            old
        }
    }

    /** In the order of the calls. A tile that leaves the screen cancels its own, so that the visible ones do not wait for it. */
    private suspend fun fetch(address: String): ByteArray = suspendCancellableCoroutine { c ->
        val call = http.newCall(Request.Builder().url(address).header("User-Agent", "PanPlay").build())
        c.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = c.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) = c.resumeWith(runCatching {
                response.use {
                    if (it.code != 200) throw HttpFail(it.code, "cover")
                    val s = it.body.source()
                    if (s.request(MAX_BYTES + 1L)) throw IOException("The answer is too long: cover")
                    s.readByteArray()
                }
            })
        })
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
