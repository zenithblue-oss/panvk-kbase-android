// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

/** A game in Steam's library. [ready]: Steam can start it. [progress]: of a download that is not finished. */
class SteamGame(val id: String, val name: String, val size: Long, val ready: Boolean, val progress: Float?)

/**
 * The games that Valve's client has installed, from its files steamapps/appmanifest_<id>.acf. Any program in the container can
 * write these files: only numbers, the name and the name of the folder are taken, never a path, and nothing goes to a log (they have
 * the account number).
 * shortcut: only the library in Steam's own folder. Read steamapps/libraryfolders.vdf when users make more libraries.
 */
object SteamGames {
    private const val MAX = 1L shl 20
    private const val INSTALLED = 4 // StateFlags
    private const val REDISTRIBUTABLES = "228980" // "Steamworks Common Redistributables" is not a game
    private val ID = Regex("[1-9][0-9]{0,9}")
    private val COVERS = listOf("library_header.jpg", "header.jpg", "library_hero.jpg", "library_600x900.jpg")

    fun list(ctx: Context): List<SteamGame> = if (StoreDemo.on) StoreDemo.steam else SteamClient.installed(ctx)?.parentFile?.let { steam ->
        val ours = StoreInstall.list(ctx, StoreBrand.STEAM.id).mapTo(HashSet()) { it.id } // handed to the client by SteamStart, so it lists them too
        list(steam).filter { it.id !in ours }
    }.orEmpty()

    internal fun list(steam: File): List<SteamGame> = steam.listFiles { f -> f.name.equals("steamapps", true) }.orEmpty()
        .flatMap { it.listFiles().orEmpty().toList() }.mapNotNull(::read).distinctBy { it.id }.sortedBy { it.name.lowercase() }

    private fun read(f: File): SteamGame? {
        val id = f.name.takeIf { it.startsWith("appmanifest_") && it.endsWith(".acf") }?.removePrefix("appmanifest_")?.removeSuffix(".acf") ?: return null
        return text(f)?.let { parse(id, it) }
    }

    private fun text(f: File): String? = if (!plain(f) || f.length() > MAX) null else try { f.readText() } catch (_: IOException) { null }

    /** Where Steam in the folder [steam] has the game [id], and its size if Steam knows it. */
    internal fun folder(steam: File, id: String): Pair<File, Long?>? {
        if (!ID.matches(id)) return null
        val apps = SteamStart.child(steam, "steamapps")
        val v = text(File(apps, "appmanifest_$id.acf"))?.let(::fields) ?: return null
        val name = v["installdir"]?.takeIf { it.isNotBlank() && it != "." && it != ".." && it.none { c -> c == '/' || c == '\\' } } ?: return null
        return SteamStart.child(SteamStart.child(apps, "common"), name) to v["sizeondisk"]?.toLongOrNull()?.takeIf { it > 0 }
    }

    /** Not a link: it could lead out of the container. */
    private fun plain(f: File) = Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)

    /** [id]: from the file name. Null when the file is damaged, belongs to another game or is no game. */
    internal fun parse(id: String, text: String): SteamGame? {
        val v = fields(text) ?: return null
        if (!ID.matches(id) || v["appid"] != id || id == REDISTRIBUTABLES) return null
        fun number(name: String) = v[name]?.toLongOrNull()?.coerceAtLeast(0) ?: 0
        val name = v["name"].orEmpty().filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().take(100)
        val ready = number("stateflags").toInt() and INSTALLED != 0
        val all = number("bytestodownload")
        return SteamGame(id, name.ifEmpty { "App $id" }, number("sizeondisk"), ready,
            if (ready || all == 0L) null else (number("bytesdownloaded").toFloat() / all).coerceIn(0f, 1f))
    }

    /** The values directly in the outer block, names in lower case. Null if the text is not in Valve's format or is cut off. */
    internal fun fields(text: String): Map<String, String>? {
        val out = HashMap<String, String>()
        var depth = 0
        var key: String? = null
        var i = 0
        while (i < text.length) {
            when (val c = text[i]) {
                '"' -> {
                    val s = StringBuilder()
                    while (true) {
                        val d = text.getOrNull(++i) ?: return null
                        if (d == '"') break
                        s.append(if (d == '\\') text.getOrNull(++i) ?: return null else d)
                    }
                    val k = key
                    if (k == null) key = s.toString()
                    else { if (depth == 1) out.putIfAbsent(k.lowercase(), s.toString()); key = null }
                }
                '{' -> { if (key == null) return null; key = null; depth++ }
                '}' -> if (key != null || --depth < 0) return null
                else -> if (!c.isWhitespace()) return null
            }
            i++
        }
        return out.takeIf { depth == 0 && key == null }
    }

    /** In the order to try. The first one has the shape of our cards, but new games do not have it; the other one is wider. */
    fun coverAddresses(id: String) = if (!ID.matches(id)) emptyList()
        else listOf("capsule_616x353.jpg", "header.jpg").map { "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$id/$it" }

    /** The image that the client itself has loaded. */
    fun localCover(ctx: Context, id: String): File? = SteamClient.installed(ctx)?.parentFile?.let { localCover(it, id) }

    internal fun localCover(steam: File, id: String): File? {
        if (!ID.matches(id)) return null
        val cache = File(steam, "appcache/librarycache")
        val all = File(cache, id).walkTopDown().maxDepth(2).filter(::plain).toList() // newer clients: one more folder for each image
        return COVERS.firstNotNullOfOrNull { n -> all.firstOrNull { it.name == n } ?: File(cache, "${id}_$n").takeIf(::plain) }
    }

    /** The entry on the Games tab that starts [game] through Steam, made if it is not there. Null: Steam is not installed. */
    fun entry(ctx: Context, game: SteamGame): Shortcut? {
        val steam = SteamClient.entry(ctx) ?: return null
        val old = ShortcutStore.list(ctx).firstOrNull { it.store == StoreBrand.STEAM.id && it.storeId == game.id }
        if (old?.exe == steam.exe) return old
        return (old?.copy(exe = steam.exe) ?: shortcut(steam, game, ShortcutStore.newId())).also { ShortcutStore.save(ctx, it) }
    }

    /** Whether [s] is a game that Steam starts, or a copy of such an entry, and not Steam itself. */
    internal fun throughSteam(s: Shortcut) = s.exe.replace('\\', '/').substringAfterLast('/').equals("steam.exe", true) && "-applaunch " in s.args

    /** With the settings that the user has made for Steam. */
    internal fun shortcut(steam: Shortcut, game: SteamGame, id: String) = steam.copy(
        id = id, name = game.name, args = "${steam.args} -applaunch ${game.id}".trim(), store = StoreBrand.STEAM.id, storeId = game.id,
        created = System.currentTimeMillis(), lastPlayed = 0, playSec = 0, lastApi = "", icon = "auto"
    )
}
