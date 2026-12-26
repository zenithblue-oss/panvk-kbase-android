// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files

/** The game needs Valve's client. [install]: the client is not there, else nobody is signed in to it. */
class SteamNeeded(message: String, val install: Boolean) : IOException(message)

/**
 * Starts the games that [SteamApi] has installed. A game that uses Steam's functions or its protection starts through Valve's own,
 * unchanged client; PanPlay never replaces or removes a part of either. The client gets the files that PanPlay has loaded: a link
 * in its library folder, and the file appmanifest_<id>.acf that tells which version is there.
 */
object SteamStart {
    private const val MAX = 1L shl 20
    private val LIBRARY = setOf("steam_api.dll", "steam_api64.dll")
    private val ACCOUNT = Regex("\"7656119\\d{10}\"")

    /** The folder of the Steam game that [exe] belongs to, or null. */
    private fun root(ctx: Context, exe: String): File? {
        val games = File(ctx.filesDir, "games/${SteamApi.STORE}").canonicalFile
        val f = File(exe).canonicalFile
        return if (f != games && f.startsWith(games)) File(games, f.relativeTo(games).path.substringBefore(File.separator)) else null
    }

    fun needsSteam(ctx: Context, exe: String): Boolean = root(ctx, exe)?.let { needsSteam(it, File(exe)) } == true

    /** Steam's library is in the game, or [exe] has the section ".bind" of Steam's own protection. */
    internal fun needsSteam(root: File, exe: File) = ".bind" in PeInfo.sections(exe.path) || root.walkTopDown().any { it.name.lowercase() in LIBRARY && it.isFile }

    /**
     * What to start instead of [exe], and with which options: those of the game in [opts], after the ones that the user has set for Steam.
     * Null: [exe] itself.
     * [SteamNeeded]: the client is missing, or nobody is signed in to it.
     */
    fun prepare(ctx: Context, exe: String, opts: LaunchOptions, say: (String) -> Unit): Pair<String, LaunchOptions>? {
        val root = root(ctx, exe) ?: return null
        EpicApi.antiCheat(root)?.let {
            say("This game has the anti-cheat program ${it.name}. That does not run in PanPlay, so the game may not start or not go online.")
        }
        if (!needsSteam(root, File(exe))) return null
        val client = SteamClient.installed(ctx)?.parentFile
        val entry = SteamClient.entry(ctx, save = false)
        if (client == null || entry == null) throw SteamNeeded("This game needs Valve's Steam program, and it is not installed in PanPlay.", install = true)
        if (!signedIn(client)) throw SteamNeeded(
            "This game needs Valve's Steam program. Start Steam and sign in there once, then start the game again.", install = false)
        val game = StoreInstall.read(root)
        val files = SteamApi.saved(root)
        if (game != null && files != null) handOver(client, root, game, files, StoreTokens.load(ctx, SteamApi.STORE)?.userId.orEmpty())
        say("Starting the game through Steam")
        return entry.exe to opts.copy(args = ShortcutStore.splitArgs(entry.args) + listOf("-applaunch", root.name) + opts.args, env = entry.env + opts.env)
    }

    /** Valve's client writes the number of each account that stays signed in to this file. Nothing of it goes to a log. */
    internal fun signedIn(client: File): Boolean = child(child(client, "config"), "loginusers.vdf").let { it.isFile && it.length() < MAX && ACCOUNT.containsMatchIn(it.readText()) }

    /** The entry [name] of [dir], whatever its upper and lower case. */
    private fun child(dir: File, name: String) = File(dir, name).takeIf { it.exists() } ?: dir.listFiles()?.firstOrNull { it.name.equals(name, true) } ?: File(dir, name)

    /** Once: after that, the client looks after the game and may have loaded a newer version. Its own copy of the game stays as it is. */
    internal fun handOver(client: File, root: File, game: StoreGame, files: SteamContents, account: String) {
        val apps = child(client, "steamapps")
        val acf = child(apps, "appmanifest_${game.id}.acf")
        val dir = child(child(apps, "common"), files.installDir)
        if (acf.exists() || dir.exists() && dir.canonicalFile != root.canonicalFile) return
        dir.parentFile?.mkdirs()
        Files.deleteIfExists(dir.toPath()) // the link itself, never a folder with files
        Files.createSymbolicLink(dir.toPath(), root.canonicalFile.toPath())
        val tmp = File(apps, acf.name + ".tmp")
        tmp.writeText(manifest(game, files, account, System.currentTimeMillis() / 1000))
        if (!tmp.renameTo(acf)) throw IOException("Could not write ${acf.name}")
    }

    /** Before PanPlay changes or deletes the files of the game: the client must not trust them any more. */
    fun forget(ctx: Context, id: String) {
        val apps = SteamClient.installed(ctx)?.parentFile?.let { child(it, "steamapps") } ?: return
        forget(apps, StoreInstall.root(ctx, SteamApi.STORE, id))
    }

    internal fun forget(apps: File, root: File) {
        val links = child(apps, "common").listFiles().orEmpty().filter { Files.isSymbolicLink(it.toPath()) && Files.readSymbolicLink(it.toPath()).toFile().canonicalFile == root.canonicalFile }
        if (links.isEmpty()) return // the client has its own copy, or nothing
        child(apps, "appmanifest_${root.name}.acf").delete()
        links.forEach { it.delete() }
    }

    /** The client's file about an installed game. State 4: complete. A client that knows a newer version loads only the difference. */
    internal fun manifest(game: StoreGame, files: SteamContents, account: String, now: Long): String {
        val sizes = files.depots.associate { (d, list) -> d to list.mappingsList.sumOf { it.size } }
        val out = StringBuilder()
        fun text(s: String) = "\"" + s.filterNot { it.isISOControl() }.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        fun line(depth: Int, key: String, value: String) { out.append("\t".repeat(depth)).append(text(key)).append("\t\t").append(text(value)).append('\n') }
        fun block(depth: Int, key: String, inside: () -> Unit) {
            val tabs = "\t".repeat(depth)
            out.append(tabs).append(text(key)).append('\n').append(tabs).append("{\n")
            inside()
            out.append(tabs).append("}\n")
        }
        block(0, "AppState") {
            line(1, "appid", game.id)
            line(1, "universe", "1")
            line(1, "name", game.title)
            line(1, "StateFlags", "4")
            line(1, "installdir", files.installDir)
            line(1, "LastUpdated", "$now")
            line(1, "SizeOnDisk", "${sizes.values.sum()}")
            line(1, "buildid", game.version)
            if (account.isNotEmpty()) line(1, "LastOwner", account)
            block(1, "InstalledDepots") {
                for ((d, size) in sizes) block(2, "${d.id}") { line(3, "manifest", "${d.manifest.toULong()}"); line(3, "size", "$size") }
            }
            block(1, "UserConfig") { line(2, "language", game.language) }
            block(1, "MountedConfig") { line(2, "language", game.language) }
        }
        return out.toString()
    }
}
