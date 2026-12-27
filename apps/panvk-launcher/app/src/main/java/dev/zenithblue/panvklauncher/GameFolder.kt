// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** The folder of a whole game, and whether it is so large that filereads.c is on by default. */
object GameFolder {
    const val LARGE = 10_000_000_000L

    private val PROGRAMS = Regex("bin(aries|32|64)?|x64|x86|win_?(x?64|32)")
    /** What PanPlay or Steam has installed: here the folder of the game is known, wherever its program is. */
    private val INSTALLED = Regex("(.*/(?:files/games/[^/]+|steamapps/common)/[^/]+)/.+")
    private val ROOT = Regex("/|/sdcard|/storage(/emulated|/self)?(/[^/]+)?|/mnt/[^/]+(/[^/]+)?|/(data|storage/.*/Android/data)/.*/files(/games(/[^/]+)?|/container)?|.*/drive_c/users/[^/]+")
    private val SHARED = setOf(
        "download", "downloads", "documents", "desktop", "games", "drive_c", "windows", "system32", "syswow64", "users", "program files", "program files (x86)",
        "programdata", "steamapps", "common", "dcim", "pictures", "movies", "music"
    )

    /** The folder above "Binaries/Win64", "bin/x64" and the like. */
    fun of(exe: File): File = INSTALLED.matchEntire(exe.path)?.let { File(it.groupValues[1]) }
        ?: generateSequence(exe.parentFile) { it.parentFile }.first { !PROGRAMS.matches(it.name.lowercase()) }

    /** Not of one game: a program that lies directly there must not count what is beside it. */
    internal fun shared(dir: File) = dir.name.lowercase() in SHARED || ROOT.matches(dir.path)

    /** The folder that counts for [exe] with [args], and its size if Steam knows it. Null: none, as for Steam itself. */
    internal fun find(exe: File, args: List<String>): Pair<File, Long?>? {
        if (!SteamClient.isSteam(exe.path) || "/steamapps/" in exe.path.lowercase()) return of(exe).takeIf { !shared(it) }?.let { it to null }
        return args.getOrNull(args.indexOf("-applaunch") + 1)?.takeIf { "-applaunch" in args }?.let { SteamGames.folder(exe.parentFile ?: return null, it) }
    }

    /** Null: the folder is not there now, for example on a card that was taken out. */
    internal fun large(exe: File, args: List<String>, limit: Long = LARGE): Boolean? {
        val (dir, size) = find(exe, args) ?: return false
        return if (!dir.isDirectory) null else size?.let { it > limit } ?: larger(dir, limit)
    }

    /** Stops counting as soon as [limit] is passed. What cannot be read does not count. */
    internal fun larger(dir: File, limit: Long): Boolean {
        var sum = 0L
        Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, a: BasicFileAttributes): FileVisitResult {
                if (a.isRegularFile) sum += a.size()
                return if (sum > limit) FileVisitResult.TERMINATE else FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, e: IOException) = FileVisitResult.CONTINUE
            override fun postVisitDirectory(dir: Path, e: IOException?) = FileVisitResult.CONTINUE
        })
        return sum > limit
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("game_folders", Context.MODE_PRIVATE)
    private fun key(exe: File, args: List<String>) = "large:${exe.path}" + if (SteamClient.isSteam(exe.path)) " " + args.joinToString(" ") else ""

    /** What the last [count] has found, or null. */
    fun known(ctx: Context, exe: File, args: List<String>): Boolean? = prefs(ctx).let { p -> key(exe, args).let { if (p.contains(it)) p.getBoolean(it, false) else null } }

    /** Counts each time, because an update can make a game larger. Blocking: not on the main thread. */
    fun count(ctx: Context, exe: File, args: List<String>): Boolean {
        val large = large(exe, args) ?: return known(ctx, exe, args) == true
        if (large != known(ctx, exe, args)) prefs(ctx).edit().putBoolean(key(exe, args), large).apply()
        return large
    }

    /** For the start of a game, which waits a second at most, and only if nothing is known. The count goes on and is there for the next start. */
    fun atStart(ctx: Context, exe: File, args: List<String>, waitMs: Long = 1000): Boolean {
        val known = known(ctx, exe, args)
        if (known == true) return true
        val counting = Thread({ count(ctx, exe, args) }, "game-size").apply { isDaemon = true; start() }
        if (known == null) counting.join(waitMs)
        return known(ctx, exe, args) == true
    }

    /**
     * Notes that the game in [dir] starts at [now], and gives "start end" of its run before, in seconds: a file from that time is one that the
     * game writes, see filereads.c. Without an end, Android ended PanPlay: then the time until now counts.
     */
    fun started(ctx: Context, dir: File, now: Long): String? {
        val last = prefs(ctx).getString("run:${dir.path}", null)
        prefs(ctx).edit().putString("run:${dir.path}", "${now / 1000}").apply()
        return last?.let { if (' ' in it) it else "$it ${now / 1000}" }
    }

    fun ended(ctx: Context, dir: File, started: Long, now: Long) =
        prefs(ctx).edit().putString("run:${dir.path}", "${started / 1000} ${now / 1000 + 1}").apply()
}
