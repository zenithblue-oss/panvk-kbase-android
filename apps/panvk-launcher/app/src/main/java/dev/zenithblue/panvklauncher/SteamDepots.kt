// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import com.github.luben.zstd.ZstdInputStream
import com.google.protobuf.ByteString
import com.google.protobuf.InvalidProtocolBufferException
import `in`.dragonbra.javasteam.protobufs.steamclient.ContentManifest.ContentManifestMetadata
import `in`.dragonbra.javasteam.protobufs.steamclient.ContentManifest.ContentManifestPayload
import `in`.dragonbra.javasteam.types.KeyValue
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.tukaani.xz.LZMAInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** One part of a game at Valve, in the version [manifest]. [app]: the program that it belongs to, mostly the game. */
data class SteamDepot(val id: Int, val manifest: Long, val app: Int, val size: Long = 0) {
    override fun toString() = "$id:${manifest.toULong()}:$app"

    companion object {
        /** The parts in a [StoreGame.buildId]. */
        fun list(buildId: String): List<SteamDepot> = try {
            buildId.split(',').map { d -> d.split(':').let { (id, manifest, app) -> SteamDepot(id.toInt(), manifest.toULong().toLong(), app.toInt()) } }
        } catch (_: RuntimeException) { throw IOException("Not a game of Steam") }
    }
}

/** [sha1]: of its content, and its name at Valve. */
class SteamChunk(val depot: Int, sha1: String, packed: Long, size: Long) : StoreChunk(sha1, packed, null, size, sha1)

/**
 * What PanPlay keeps in the game folder: everything that a check, a start and Valve's client need without a connection.
 * [buildId]: of the game that it belongs to. [depots]: without the parts that the account does not own.
 */
class SteamContents(val buildId: String, val installDir: String, val play: PlayTask?, val shared: List<Int>, val depots: List<Pair<SteamDepot, ContentManifestPayload>>) {
    fun toBytes(): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            val j = JSONObject().put("installDir", installDir).put("shared", JSONArray(shared)).put("buildId", buildId).put("depots", depots.joinToString(",") { it.first.toString() })
            if (play != null) j.put("exe", play.path).put("arguments", play.arguments).put("workingDir", play.workingDir)
            z.putNextEntry(ZipEntry(INFO)); z.write(j.toString().toByteArray())
            for ((d, m) in depots) { z.putNextEntry(ZipEntry("${d.id}")); z.write(m.toByteArray()) }
        }
    }.toByteArray()

    companion object {
        private const val INFO = "game.json"

        /** Null: damaged, or from another version of PanPlay. */
        fun read(data: ByteArray): SteamContents? = try {
            val parts = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(data)).use { z -> while (true) { val e = z.nextEntry ?: break; parts[e.name] = SteamDepots.bytes(z, SteamDepots.MAX_LIST) } }
            val j = JSONObject(String(parts.getValue(INFO)))
            SteamContents(
                j.getString("buildId"), j.getString("installDir"), j.optString("exe").takeIf { it.isNotEmpty() }?.let { PlayTask(it, j.optString("arguments"), j.optString("workingDir")) },
                j.getJSONArray("shared").let { a -> List(a.length()) { a.getInt(it) } },
                SteamDepot.list(j.getString("depots")).map { it to ContentManifestPayload.parseFrom(parts.getValue("${it.id}")) }
            )
        } catch (_: IOException) { null } catch (_: JSONException) { null } catch (_: NoSuchElementException) { null }
    }
}

/**
 * The parts of a Steam game, without a connection. Sources: Valve's documentation of depots and languages (partner.steamgames.com/doc),
 * and for the form of lists and chunks the MIT-licensed node-steam-user. Everything here comes from the internet and is not trusted.
 */
internal object SteamDepots {
    const val MAX_LIST = 128 shl 20
    const val MAX_CHUNK = 16 shl 20 // unpacked; real ones have 1 MiB
    /** "Steamworks Common Redistributables": Microsoft's runtimes, which the client installs by itself. */
    private const val REDISTRIBUTABLES = 228980
    private const val DIRECTORY = 64
    private const val LINK = 512
    private const val PAYLOAD = 0x71F617D0
    private const val METADATA = 0x1F4812BE
    private const val SIGNATURE = 0x1B81B817
    private const val END = 0x32C415AB
    private val ANTI_CHEAT = Regex("easyanticheat|start_protected_game|battleye|beservice|belauncher", RegexOption.IGNORE_CASE)
    private val IMAGE = Regex("(?:[0-9a-f]{40}/)?[A-Za-z0-9_\\-]{1,80}\\.(?:jpg|png)")
    private val LANGUAGES = mapOf(
        "ar" to "arabic", "bg" to "bulgarian", "cs" to "czech", "da" to "danish", "de" to "german", "el" to "greek", "en" to "english", "es" to "spanish",
        "fi" to "finnish", "fr" to "french", "hu" to "hungarian", "id" to "indonesian", "it" to "italian", "ja" to "japanese", "ko" to "koreana",
        "nb" to "norwegian", "nl" to "dutch", "nn" to "norwegian", "no" to "norwegian", "pl" to "polish", "pt" to "portuguese", "ro" to "romanian",
        "ru" to "russian", "sv" to "swedish", "th" to "thai", "tr" to "turkish", "uk" to "ukrainian", "vi" to "vietnamese", "zh" to "schinese"
    )

    // ---- the description of a game -----------------------------------------------------------------------------

    /** Valve's name of a language, from a tag like "pt-BR". */
    fun language(tag: String): String {
        val p = tag.split('-')
        val rest = p.drop(1).map { it.uppercase() }
        return when {
            p[0] == "pt" && "BR" in rest -> "brazilian"
            p[0] == "es" && rest.isNotEmpty() && "ES" !in rest -> "latam"
            p[0] == "zh" && rest.any { it in setOf("HANT", "TW", "HK", "MO") } && "HANS" !in rest -> "tchinese"
            else -> LANGUAGES[p[0]] ?: "english"
        }
    }

    private fun KeyValue.text(name: String) = this[name].value.orEmpty()
    private fun forWindows(config: KeyValue) = config.text("oslist").let { it.isEmpty() || "windows" in it.split(',') }

    private fun parts(app: KeyValue) = app["depots"].children.filter { d -> d.name?.toIntOrNull()?.let { it > 0 } == true }
    private fun owner(depot: KeyValue) = depot.text("depotfromapp").toIntOrNull()
    private fun isShared(depot: KeyValue) = depot.text("sharedinstall") == "1" || owner(depot) == REDISTRIBUTABLES

    /** Programs whose description is needed, because the game uses a part of them. */
    fun others(app: KeyValue): List<Int> = parts(app).filter { !isShared(it) }.mapNotNull(::owner).distinct()

    /** The runtimes that Valve's client installs besides the game. */
    fun shared(app: KeyValue): List<Int> = parts(app).filter { isShared(it) && forWindows(it["config"]) }.map { it.name!!.toInt() }

    /**
     * What to install: for Windows, 64-bit if there is such a part, in [language] or else in English, without DLC. [others]: see above.
     * The order is Valve's: a file in a later part replaces the one of an earlier part.
     */
    fun choose(id: Int, app: KeyValue, language: String, others: Map<Int, KeyValue> = emptyMap()): List<SteamDepot> {
        val all = parts(app).filter { d ->
            val c = d["config"]
            !isShared(d) && d.text("dlcappid").isEmpty() && c.text("lowviolence") != "1" && forWindows(c)
        }
        val arch = all.map { it["config"].text("osarch") }.let { if ("64" in it) "32" else "" } // the one to leave out
        val languages = all.map { it["config"].text("language") }
        val mine = if (language in languages) language else "english"
        return all.filter { d ->
            val c = d["config"]
            (arch.isEmpty() || c.text("osarch") != arch) && c.text("language").let { it.isEmpty() || it == mine }
        }.mapNotNull { d ->
            val from = owner(d) ?: id
            val m = (if (from == id) d else others[from]?.get("depots")?.get(d.name!!) ?: return@mapNotNull null)["manifests"]["public"]
            val manifest = (m.text("gid").ifEmpty { m.value.orEmpty() }).toULongOrNull()?.toLong() ?: return@mapNotNull null
            SteamDepot(d.name!!.toInt(), manifest, from, m.text("size").toLongOrNull()?.coerceAtLeast(0) ?: 0)
        }
    }

    fun build(app: KeyValue) = app["depots"]["branches"]["public"].text("buildid")

    /** The program that Valve's client would start. */
    fun play(app: KeyValue): PlayTask? = app["config"]["launch"].children
        .filter { l -> l.text("executable").isNotEmpty() && "://" !in l.text("executable") && forWindows(l["config"]) && l["config"].text("betakey").isEmpty() }
        .minWithOrNull(compareBy({ it.text("type") !in setOf("", "none", "default") }, { it["config"].text("osarch") == "32" }))
        ?.let { PlayTask(it.text("executable"), it.text("arguments"), it.text("workingdir")) }

    /** The folder below steamapps/common. Null: not the name of one folder. */
    fun installDir(app: KeyValue): String? = app["config"].text("installdir").trim().takeIf { d ->
        d.isNotEmpty() && d.length <= 200 && d.none { it in "/\\:*?\"<>|" || it.isISOControl() } && !d.endsWith('.') && !d.startsWith(".panplay-")
    }

    /** Null: a tool, a soundtrack, a video, a DLC or another thing that is not a game. */
    fun title(id: Int, app: KeyValue, language: String): StoreTitle? {
        val c = app["common"]
        val name = c.text("name").filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().take(200)
        if (!c.text("type").equals("game", true) || name.isEmpty()) return null
        val depots = choose(id, app, language)
        val possible = (depots.isNotEmpty() || others(app).isNotEmpty()) && installDir(app) != null
        val image = c["header_image"].let { h -> h.text("english").ifEmpty { h.children.firstOrNull()?.value.orEmpty() } }.takeIf(IMAGE::matches) ?: "header.jpg"
        val guarded = c["category"].text("category_8") == "1" || app["config"]["launch"].children.any { ANTI_CHEAT.containsMatchIn(it.text("executable")) }
        return StoreTitle(
            "$id", name, blocked = !possible,
            note = when {
                !possible -> "Steam has no Windows version of this game that PanPlay can install."
                guarded -> "This game uses an anti-cheat program. It may not start in PanPlay, and online play could get you banned."
                else -> ""
            },
            image = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$id/$image", size = depots.sumOf { it.size }
        )
    }

    // ---- file lists --------------------------------------------------------------------------------------------

    private fun damaged(): Nothing = throw UserMessage("Steam sent a damaged file list. Try again later.")

    fun bytes(s: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 shl 10)
        while (true) {
            val n = s.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) throw IOException("too long")
            out.write(buf, 0, n)
        }
    }

    /** The file list of [d] from a server, with readable file names. */
    fun list(d: SteamDepot, answer: ByteArray, key: ByteArray): ContentManifestPayload = try {
        val data = ZipInputStream(ByteArrayInputStream(answer)).use { z -> if (z.nextEntry == null) damaged(); bytes(z, MAX_LIST) }
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        var files: ContentManifestPayload? = null
        var about: ContentManifestMetadata? = null
        while (b.remaining() >= 4) {
            val kind = b.getInt()
            if (kind == END) break
            if (kind != PAYLOAD && kind != METADATA && kind != SIGNATURE || b.remaining() < 4) damaged()
            val size = b.getInt()
            if (size !in 0..b.remaining()) damaged()
            val part = b.slice().apply { limit(size) }
            b.position(b.position() + size)
            if (kind == PAYLOAD) files = ContentManifestPayload.parseFrom(part) else if (kind == METADATA) about = ContentManifestMetadata.parseFrom(part)
        }
        if (files == null || about == null || about.depotId != d.id || about.gidManifest != d.manifest) damaged()
        if (!about.filenamesEncrypted) files
        else files.toBuilder().apply { for (i in 0 until mappingsCount) getMappingsBuilder(i).let { it.filename = name(it.filename, key) } }.build()
    } catch (e: UserMessage) { throw e }
    catch (_: InvalidProtocolBufferException) { damaged() }
    catch (_: IllegalArgumentException) { damaged() } // not Base64
    catch (_: IOException) { damaged() }

    private fun name(text: String, key: ByteArray) = String(decrypt(Base64.getMimeDecoder().decode(text), key)).substringBefore('\u0000')

    fun files(depots: List<Pair<SteamDepot, ContentManifestPayload>>): StoreFiles {
        val files = ArrayList<StoreFile>()
        val folders = ArrayList<String>()
        for ((d, list) in depots) for (f in list.mappingsList) {
            if (f.flags and LINK != 0 || f.linktarget.isNotEmpty()) throw UserMessage("This game uses a format of Steam that PanPlay does not support yet.")
            if (f.flags and DIRECTORY != 0) { folders += f.filename; continue }
            var at = 0L
            val chunks = f.chunksList.sortedBy { it.offset }.map { c ->
                if (c.offset != at || c.sha.size() != 20 || c.cbOriginal !in 1..MAX_CHUNK || c.cbCompressed !in 1..2 * MAX_CHUNK) damaged()
                at += c.cbOriginal
                SteamChunk(d.id, hex(c.sha), c.cbCompressed.toLong(), c.cbOriginal.toLong())
            }
            if (at != f.size) damaged()
            files += StoreFile(f.filename, chunks, f.shaContent.takeIf { at > 0 && it.size() == 20 }?.let(::hex))
        }
        return StoreFiles(files, folders)
    }

    private fun hex(b: ByteString) = b.toByteArray().joinToString("") { "%02x".format(it) }

    // ---- parts of files ----------------------------------------------------------------------------------------

    /** AES-256: the first block is the IV, encrypted by itself, the rest is CBC. */
    fun decrypt(data: ByteArray, key: ByteArray): ByteArray = try {
        val k = SecretKeySpec(key, "AES")
        val iv = Cipher.getInstance("AES/ECB/NoPadding").run { init(Cipher.DECRYPT_MODE, k); doFinal(data, 0, 16) }
        Cipher.getInstance("AES/CBC/PKCS5Padding").run { init(Cipher.DECRYPT_MODE, k, IvParameterSpec(iv)); doFinal(data, 16, data.size - 16) }
    } catch (_: GeneralSecurityException) { throw DamagedPart() } catch (_: IllegalArgumentException) { throw DamagedPart() }

    /** The content of [c] from the [data] of a server, checked with its SHA-1. */
    fun chunk(c: SteamChunk, data: ByteArray, key: ByteArray): ByteArray {
        val out = ByteArray(c.size.toInt())
        try { DataInputStream(unpacked(decrypt(data, key), out.size)).use { it.readFully(out) } } catch (_: IOException) { throw DamagedPart() }
        val sha1 = MessageDigest.getInstance("SHA-1").digest(out).joinToString("") { "%02x".format(it) }
        if (sha1 != c.id) throw DamagedPart()
        return out
    }

    /** Three forms: Zstandard ("VSZa", 4 bytes, data, 15 bytes), LZMA ("VZa", 4 bytes, 5 bytes of settings, data, 10 bytes), or ZIP. */
    private fun unpacked(d: ByteArray, size: Int): InputStream {
        fun starts(text: String) = d.size >= text.length && text.indices.all { d[it] == text[it].code.toByte() }
        return when {
            starts("VSZa") && d.size > 23 -> ZstdInputStream(ByteArrayInputStream(d, 8, d.size - 23))
            starts("VZa") && d.size > 22 -> {
                val dictionary = ByteBuffer.wrap(d, 8, 4).order(ByteOrder.LITTLE_ENDIAN).getInt()
                // More than the content is never used: the list says how much memory this takes, not the part.
                LZMAInputStream(ByteArrayInputStream(d, 12, d.size - 22), size.toLong(), d[7], dictionary.coerceIn(4096, maxOf(4096, size)))
            }
            starts("PK") -> ZipInputStream(ByteArrayInputStream(d)).also { it.nextEntry ?: throw DamagedPart() }
            else -> throw DamagedPart()
        }
    }
}
