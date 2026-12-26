// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files

/** The game needs Valve's client, and the user has to do something first. */
class SteamNeeded(message: String, val need: Need) : IOException(message) {
    /** [INSTALL] Valve's program, [START] it once, [ANSWER] the question about the sign-in, [SIGN_IN] on PanPlay's page, or go [ONLINE]. */
    enum class Need { INSTALL, START, ANSWER, SIGN_IN, ONLINE }
}

/**
 * Starts the games that [SteamApi] has installed. A game that uses Steam's functions or its protection starts through Valve's own,
 * unchanged client; PanPlay never replaces or removes a part of either. The client gets the files that PanPlay has loaded: a link
 * in its library folder, and the file appmanifest_<id>.acf that tells which version is there.
 */
object SteamStart {
    private const val MAX = 1L shl 20
    private val LIBRARY = setOf("steam_api.dll", "steam_api64.dll")
    private const val STEAM_ID = "7656119\\d{10}"
    private val ACCOUNT = Regex("\"$STEAM_ID\"")
    internal val ACCOUNT_ID = Regex(STEAM_ID)

    /** The folder of the Steam game that [exe] belongs to, or null. */
    private fun root(ctx: Context, exe: String): File? {
        val games = File(ctx.filesDir, "games/${SteamApi.STORE}").canonicalFile
        val f = File(exe).canonicalFile
        return if (f != games && f.startsWith(games)) File(games, f.relativeTo(games).path.substringBefore(File.separator)) else null
    }

    fun needsSteam(ctx: Context, exe: String): Boolean = root(ctx, exe)?.let { needsSteam(it, File(exe)) } == true

    /** Steam's library is in the game, or [exe] has the section ".bind" of Steam's own protection. */
    internal fun needsSteam(root: File, exe: File) = ".bind" in PeInfo.sections(exe.path) || root.walkTopDown().any { isLibrary(it.name) && it.isFile }

    fun isLibrary(path: String) = path.substringAfterLast('/').lowercase() in LIBRARY

    /**
     * What to start instead of [exe], and with which options: those of the game in [opts], after the ones that the user has set for Steam.
     * Null: [exe] itself.
     * Without Steam's window if [SteamHost] can do it and the user has not chosen the window.
     */
    fun prepare(ctx: Context, exe: String, opts: LaunchOptions, say: (String) -> Unit): Pair<String, LaunchOptions>? {
        val root = root(ctx, exe) ?: return null
        EpicApi.antiCheat(root)?.let {
            say("This game has the anti-cheat program ${it.name}. That does not run in PanPlay, so the game may not start or not go online.")
        }
        if (!needsSteam(root, File(exe))) return null
        val client = SteamClient.installed(ctx)?.parentFile
        val entry = SteamClient.entry(ctx, save = false)
        if (client == null || entry == null || !SteamClient.complete(client))
            throw SteamNeeded("This game needs Steam. PanPlay loads Valve's own files for it, about 250 MB, and then starts the game.", SteamNeeded.Need.INSTALL)
        val allowed = SteamHost.allowed(ctx)
        val host = if (allowed != false && SteamHost.wanted(opts.env)) SteamHost.program(ctx) else null
        need(host != null, allowed, StoreTokens.load(ctx, SteamApi.STORE) != null, signedIn(client))?.let {
            throw SteamNeeded(when (it) {
                SteamNeeded.Need.ANSWER -> SteamHost.QUESTION
                SteamNeeded.Need.SIGN_IN -> "Sign in to Steam to start this game."
                else -> "This game needs Valve's Steam program. Start Steam and sign in there once, then start the game again."
            }, it)
        }
        if (host != null && !StoreInstall.online(ctx)) throw SteamNeeded("Steam needs the internet to start this game. Check your connection.", SteamNeeded.Need.ONLINE)
        val game = StoreInstall.read(root)
        val files = SteamApi.saved(root)
        if (game != null && files != null) handOver(client, root, game, files, StoreTokens.load(ctx, SteamApi.STORE)?.userId.orEmpty())
        val own = ShortcutStore.preferInner(File(exe)).path
        if (host != null) {
            say("Starting the game with Steam, without its window")
            return host.path to opts.copy(args = hostArgs(entry.exe, root.name, own) + opts.args, env = withoutOverlay(entry.env + opts.env), game = own)
        }
        say("Starting the game through Steam")
        return entry.exe to opts.copy(args = ShortcutStore.splitArgs(entry.args) + listOf("-applaunch", root.name) + opts.args, env = entry.env + opts.env, game = own)
    }

    /** What is missing for a start, or null. [host]: without the window, only after a yes. [token]: PanPlay's sign-in. [kept]: the one that Valve's client has kept. */
    internal fun need(host: Boolean, allowed: Boolean?, token: Boolean, kept: Boolean): SteamNeeded.Need? = when {
        host && allowed == null -> SteamNeeded.Need.ANSWER
        host && allowed == true -> if (token || kept) null else SteamNeeded.Need.SIGN_IN
        else -> if (kept) null else SteamNeeded.Need.START
    }

    /**
     * Wine does not load the library of Steam's overlay into the game. The overlay has no window here, and its library can hold the game
     * for minutes: it looks for free memory beside every function that it changes, 1.5 s each, and that depends on where Wine puts the DLLs.
     */
    internal fun withoutOverlay(env: Map<String, String>) = env + (ContainerManager.EXTRA_DLL_OVERRIDES to env[ContainerManager.EXTRA_DLL_OVERRIDES].orEmpty() + ";gameoverlayrenderer64,gameoverlayrenderer=d")

    /** For runtimes/steamhost: Steam's folder, the number of the game, its program. Nothing about the account. [steam]: steam.exe on C:. */
    internal fun hostArgs(steam: String, id: String, exe: String) = listOf(steam.substringBeforeLast('\\'), id, "Z:" + exe.replace('/', '\\'))

    /** Null, or why Steam's window has ended after [sec] seconds without a stop by the user. */
    internal fun closed(sec: Long): String? = if (sec >= 60) null
        else "Steam closed by itself after $sec s. If you did not close it, start it again. If that does not help, choose another start mode on the Steam page, under \"Advanced\"."

    /** Valve's client writes the number of each account that stays signed in to this file. Nothing of it goes to a log. */
    internal fun signedIn(client: File): Boolean = child(child(client, "config"), "loginusers.vdf").let { it.isFile && it.length() < MAX && ACCOUNT.containsMatchIn(it.readText()) }

    /** The entry [name] of [dir], whatever its upper and lower case. */
    internal fun child(dir: File, name: String) = File(dir, name).takeIf { it.exists() } ?: dir.listFiles()?.firstOrNull { it.name.equals(name, true) } ?: File(dir, name)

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
