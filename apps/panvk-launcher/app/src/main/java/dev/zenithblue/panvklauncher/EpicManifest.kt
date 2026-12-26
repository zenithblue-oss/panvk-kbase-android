// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import dev.zenithblue.panvklauncher.GogApi.objects
import org.json.JSONObject
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * A packed block on Epic's servers, of which files use parts. [path]: below the folder of the file list. [sha1]: of the unpacked
 * [window] bytes, null if the list does not have it. [packed]: length of the block's file, 0 if not known.
 */
class EpicChunk(val path: String, val sha1: ByteArray?, val window: Int, val packed: Long)

/**
 * [size] bytes of [chunk] from [offset]. Only a part that is the whole block has a checksum: [EpicParts] checks the block,
 * [StoreInstall] the finished file.
 */
class EpicPart(val chunk: EpicChunk, val offset: Int, size: Long) : StoreChunk(
    chunk.path, chunk.packed, null, size, chunk.sha1?.takeIf { size == chunk.window.toLong() }?.joinToString("") { "%02x".format(it) }
)

/** Epic's list of the files of one build. Everything in it comes from the internet: sizes are checked before memory is taken. */
class EpicManifest(val files: List<StoreFile>, val exe: String, val arguments: String, val prerequisite: String) {
    companion object {
        private const val MAGIC = 0x44BEC00C
        private const val CHUNK_MAGIC = 0xB1FE3AA2.toInt()
        private const val PACKED = 1
        private const val ENCRYPTED = 2
        private const val MAX_LIST = 128 shl 20
        private const val MAX_WINDOW = 16 shl 20
        private const val MAX_PACKED = 64L shl 20
        private const val WINDOW = 1 shl 20 // of every block in the JSON form, which does not name it
        private val HEX = Regex("[0-9A-Fa-f]*")
        private const val NEW = "This game uses a format of Epic that PanPlay does not support yet."

        fun parse(data: ByteArray): EpicManifest = try {
            if (data.size > 4 && buffer(data).getInt() == MAGIC) binary(data) else json(String(data))
        } catch (e: UserMessage) { throw e }
        catch (_: DamagedPart) { damaged() }
        catch (_: BufferUnderflowException) { damaged() }
        catch (_: IllegalArgumentException) { damaged() } // a position outside the data

        private fun damaged(): Nothing = throw UserMessage("Epic sent a damaged file list. Try again later.")
        private fun need(ok: Boolean) { if (!ok) damaged() }

        private fun buffer(data: ByteArray) = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        private fun ByteBuffer.uint() = getInt().toLong() and 0xFFFFFFFFL
        private fun ByteBuffer.bytes(n: Int) = ByteArray(n).also { get(it) }

        /** A number of entries that need at least [each] bytes: more than the rest of the data can hold is refused. */
        private fun ByteBuffer.count(each: Int): Int = uint().also { need(it * each <= remaining()) }.toInt()

        /** Length with the zero at the end, then the text. A negative length counts UTF-16 characters. */
        private fun ByteBuffer.text(): String {
            val n = getInt().toLong()
            val size = if (n < 0) -n * 2 else n
            need(size <= remaining())
            return String(bytes(size.toInt()), if (n < 0) Charsets.UTF_16LE else Charsets.UTF_8).trimEnd('\u0000')
        }

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        private fun hex32(n: Long) = n.toString(16).uppercase().padStart(8, '0')

        /** Runs [read] on a section that begins with its own length, and goes to its end: newer lists can have more fields. */
        private inline fun <T> ByteBuffer.section(read: () -> T): T {
            val start = position()
            val size = uint()
            need(size >= 4 && start + size <= limit())
            return read().also { need(position() <= start + size); position((start + size).toInt()) }
        }

        private fun chunk(version: Long, group: Int, hash: String, guid: String, sha1: ByteArray?, window: Long, packed: Long): EpicChunk {
            need(packed in 0..MAX_PACKED && window >= 0)
            if (window > MAX_WINDOW) throw UserMessage(NEW)
            val folder = if (version >= 15) "ChunksV4" else if (version >= 6) "ChunksV3" else if (version >= 3) "ChunksV2" else "Chunks"
            return EpicChunk("$folder/${group.toString().padStart(2, '0')}/${hash}_$guid.chunk", sha1?.takeIf { s -> s.any { it != 0.toByte() } }, window.toInt(), packed)
        }

        private fun part(chunk: EpicChunk?, offset: Long, size: Long): EpicPart {
            if (chunk == null || offset < 0 || size < 0 || offset + size > chunk.window) damaged()
            return EpicPart(chunk, offset.toInt(), size)
        }

        private fun binary(data: ByteArray): EpicManifest {
            val head = buffer(data)
            head.getInt()
            val start = head.uint()
            val size = head.uint()
            head.getInt() // packed size
            val sha1 = head.bytes(20)
            val stored = head.get().toInt()
            need(start in 37..data.size.toLong() && size in 1..MAX_LIST)
            if (stored and ENCRYPTED != 0) throw UserMessage(NEW)
            val plain = if (stored and PACKED != 0) unpack(data, start.toInt(), size.toInt()) else data.copyOfRange(start.toInt(), data.size)
            need(MessageDigest.getInstance("SHA-1").digest(plain).contentEquals(sha1))
            val b = buffer(plain)

            var version = 0L
            var exe = ""
            var arguments = ""
            var prerequisite = ""
            b.section {
                b.get()
                version = b.uint()
                if (b.get().toInt() != 0) throw UserMessage(NEW) // files instead of blocks
                b.getInt()
                b.text(); b.text() // name and version of the build
                exe = b.text()
                arguments = b.text()
                repeat(b.count(4)) { b.text() }
                prerequisite = b.text()
            }
            // Both lists are stored by column: first one field of all entries, then the next.
            val chunks = HashMap<Pair<Long, Long>, EpicChunk>()
            b.section {
                b.get()
                val n = b.count(16 + 8 + 20 + 1 + 4 + 8)
                val ids = List(n) { LongArray(4) { b.uint() } }
                val hashes = List(n) { b.getLong().let { hex32(it ushr 32) + hex32(it and 0xFFFFFFFFL) } }
                val sums = List(n) { b.bytes(20) }
                val groups = b.bytes(n)
                val windows = List(n) { b.uint() }
                for (i in 0 until n) ids[i].let { id ->
                    chunks[key(id)] = chunk(version, groups[i].toInt() and 0xFF, hashes[i], id.joinToString("") { hex32(it) }, sums[i], windows[i], b.getLong())
                }
            }
            val files = b.section {
                b.get()
                val n = b.count(4 + 4 + 20 + 1 + 4 + 4)
                val names = List(n) { b.text() }
                repeat(n) { if (b.text().isNotEmpty()) throw UserMessage("This game has a kind of file that is not supported yet.") } // a link
                val sums = List(n) { hex(b.bytes(20)) }
                b.bytes(n) // flags
                // Tags mark optional files, such as languages. PanPlay loads all of them.
                repeat(n) { repeat(b.count(4)) { b.text() } }
                List(n) { i ->
                    StoreFile(names[i], List(b.count(28)) { b.section { part(chunks[key(LongArray(4) { b.uint() })], b.uint(), b.uint()) } }, sums[i])
                }
            }
            return EpicManifest(files, exe, arguments, prerequisite)
        }

        private fun key(id: LongArray) = (id[0] shl 32 or id[1]) to (id[2] shl 32 or id[3])

        /** The older form. Its numbers are texts with three decimal digits for each byte, the lowest byte first. */
        private fun json(text: String): EpicManifest = GogApi.parse("list of files", text, "Epic") { j ->
            if (j.optBoolean("bIsFileData")) throw UserMessage(NEW)
            val version = number(j.getString("ManifestFileVersion"))
            val hashes = j.getJSONObject("ChunkHashList")
            val groups = j.getJSONObject("DataGroupList")
            val sums = j.optJSONObject("ChunkShaList") ?: JSONObject()
            val sizes = j.optJSONObject("ChunkFilesizeList") ?: JSONObject()
            val chunks = HashMap<String, EpicChunk>()
            for (id in hashes.keys()) {
                need(id.length == 32 && HEX.matches(id))
                val hash = hex(blob(hashes.getString(id)).also { need(it.size == 8) }.reversedArray()).uppercase()
                val sum = sums.optString(id).also { need((it.isEmpty() || it.length == 40) && HEX.matches(it)) }
                chunks[id] = chunk(
                    version, blob(groups.getString(id)).single().toInt() and 0xFF, hash, id.uppercase(),
                    if (sum.isEmpty()) null else sum.chunked(2).map { it.toInt(16).toByte() }.toByteArray(),
                    WINDOW.toLong(), sizes.optString(id).let { if (it.isEmpty()) 0 else number(it) }
                )
            }
            val files = j.getJSONArray("FileManifestList").objects().map { f ->
                StoreFile(f.getString("Filename"), f.getJSONArray("FileChunkParts").objects().map {
                    part(chunks[it.getString("Guid")], number(it.getString("Offset")), number(it.getString("Size")))
                }, hex(blob(f.getString("FileHash")).also { need(it.size == 20) }))
            }
            EpicManifest(files, j.optString("LaunchExeString"), j.optString("LaunchCommand"), j.optString("PrereqName"))
        }

        private fun blob(s: String): ByteArray {
            need(s.isNotEmpty() && s.length % 3 == 0 && s.all { it in '0'..'9' })
            return ByteArray(s.length / 3) { i -> s.substring(i * 3, i * 3 + 3).toInt().also { need(it < 256) }.toByte() }
        }

        private fun number(s: String): Long {
            val b = blob(s)
            need(b.size <= 8)
            return b.foldRight(0L) { x, n -> (n shl 8) or (x.toLong() and 0xFF) }.also { need(it >= 0) }
        }

        /** The unpacked bytes of a block from Epic's servers, checked against [c]. */
        internal fun block(data: ByteArray, c: EpicChunk): ByteArray {
            val head = buffer(data)
            if (data.size < 41 || head.getInt() != CHUNK_MAGIC) throw DamagedPart()
            head.getInt() // version of the header
            val start = head.uint()
            head.position(40) // after the packed size, the ID and Epic's own checksum
            val stored = head.get().toInt()
            if (stored and ENCRYPTED != 0) throw UserMessage(NEW)
            if (start !in 41..data.size.toLong()) throw DamagedPart()
            val plain = if (stored and PACKED != 0) unpack(data, start.toInt(), c.window) else data.copyOfRange(start.toInt(), data.size)
            // Without a checksum in an old list, the one of the finished file finds a wrong block.
            if (plain.size != c.window || c.sha1 != null && !MessageDigest.getInstance("SHA-1").digest(plain).contentEquals(c.sha1)) throw DamagedPart()
            return plain
        }

        /** Unpacks [data] from [start] on, to exactly [size] bytes. */
        private fun unpack(data: ByteArray, start: Int, size: Int): ByteArray {
            val inf = Inflater()
            try {
                inf.setInput(data, start, data.size - start)
                val out = ByteArray(size)
                var at = 0
                while (at < size) {
                    val n = inf.inflate(out, at, size - at)
                    if (n == 0) throw DamagedPart()
                    at += n
                }
                if (inf.inflate(ByteArray(1)) != 0) throw DamagedPart()
                return out
            } catch (_: DataFormatException) { throw DamagedPart() } finally { inf.end() }
        }
    }
}
