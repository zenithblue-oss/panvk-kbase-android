// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.content.Context
import `in`.dragonbra.javasteam.types.KeyValue
import java.io.File
import java.io.IOException

/**
 * Starts a Steam game without Steam's window: our program [EXE] (runtimes/steamhost) loads Valve's own, unchanged client library.
 * Valve does not support this. The sign-in goes to that program only through its standard input, see [signIn].
 */
object SteamHost {
    const val EXE = "steamhost-x86_64.exe"
    /** Variable of a game: [WINDOW] starts it through Steam's normal window. */
    const val WAY = "PANPLAY_STEAM"
    const val WINDOW = "window"
    /** Preferences "launcher": what the user has answered to [QUESTION]. Absent: not asked yet. */
    const val ALLOWED = "steam_token_allowed"

    const val QUESTION = "This game needs Steam. PanPlay can start it without Steam's window, which is faster and uses less memory.\n\n" +
        "For that, PanPlay gives the sign-in key of your Steam account to Valve's own Steam files on this device. It goes nowhere else. " +
        "Steam then keeps its own copy in PanPlay's private storage. That copy is only weakly encrypted.\n\n" +
        "Valve does not support this way and could limit your account. A Steam update can break it. " +
        "Online games with anti-cheat may refuse to run and could ban you. PanPlay is not made or approved by Valve.\n\n" +
        "Cloud saves are not synchronized in such a start. Steam's normal window does that.\n\n" +
        "To undo it, sign out on the Steam page, or choose \"Stop giving Steam the sign-in\" in its menu. Both also delete Steam's copy."

    enum class State(val word: String) {
        STARTING("starting"), SIGNING_IN("signing-in"), READY("ready"), ENDED("ended"), SIGN_IN("sign-in"), OFFLINE("offline"), FAILED("failed")
    }
    /** What the button under a [Problem] does. */
    enum class Repair(val label: String) { SIGN_IN("Sign in again"), AGAIN("Try again"), WINDOW("Use Steam's normal window") }
    class Problem(val text: String, val repair: Repair)

    private val LINE = Regex("STEAMHOST: ([a-z-]+)(?: ([A-Za-z0-9_-]+))?")

    /** The state and its reason, from a line that [EXE] has printed. Null: another line. */
    fun state(line: String): Pair<State, String>? = LINE.matchEntire(line.trim())?.destructured?.let { (word, why) ->
        State.entries.firstOrNull { it.word == word }?.let { it to why }
    }

    /** After the end of a start. [last]: the last [state], null without one. Null: the game ran. */
    fun problem(last: Pair<State, String>?): Problem? {
        val why = last?.second.orEmpty()
        return when (last?.first) {
            State.READY, State.ENDED -> null
            State.SIGN_IN -> Problem("Steam did not accept the sign-in.", Repair.SIGN_IN)
            State.OFFLINE -> Problem("Steam did not answer. Check your internet connection.", Repair.AGAIN)
            State.FAILED -> when {
                why == "timeout" -> Problem("Steam took too long to start.", Repair.AGAIN)
                why.startsWith("game-") -> Problem("Windows could not start the game ($why).", Repair.AGAIN)
                else -> Problem("The installed version of Steam does not work without its window ($why).", Repair.WINDOW)
            }
            null, State.STARTING, State.SIGNING_IN -> Problem("Steam closed before the game started.", Repair.WINDOW)
        }
    }

    // shortcut: only in test versions. Remove the check when the start has passed on devices and the user wants it in a public one.
    fun offered(version: String) = "-test" in version

    fun wanted(version: String, env: Map<String, String>) = offered(version) && env[WAY] != WINDOW

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    /** Null: not asked yet. */
    fun allowed(ctx: Context): Boolean? = prefs(ctx).let { if (it.contains(ALLOWED)) it.getBoolean(ALLOWED, false) else null }
    /** The question has the warning about Valve's program in it, so that one does not come in addition. */
    fun answer(ctx: Context, yes: Boolean) = prefs(ctx).edit().putBoolean(ALLOWED, yes).also { if (yes) it.putBoolean(SteamClient.ACCEPTED, true) }.apply()

    /** Our program in the app's own folder, or null. */
    fun program(ctx: Context): File? {
        BuiltinTests.extract(ctx)
        return File(ctx.filesDir, "games/builtin/$EXE").takeIf { it.isFile }
    }

    // ---- sign-in -----------------------------------------------------------------------------------------------

    /**
     * For a start of [exe]: null if that is not [EXE]. The arguments are empty, because everybody can read them: SteamID, name and token
     * go through the standard input, a pipe without a name, and [SecretArgs] empties the buffer and keeps them out of every output.
     */
    fun signIn(ctx: Context, exe: String): SecretArgs? {
        if (File(exe).name != EXE) return null
        val t = if (allowed(ctx) == true) StoreTokens.load(ctx, SteamApi.STORE) else null
        if (t != null) return input(t.userId, t.name, t.refresh)
        val kept = SteamClient.installed(ctx)?.parentFile?.let { kept(it) }
        return input(kept?.first.orEmpty(), kept?.second.orEmpty(), "")
    }

    internal fun input(id: String, name: String, token: String): SecretArgs {
        val lines = listOf(id, name, token)
        if (lines.any { l -> l.any { it.isISOControl() } }) throw UserMessage("The sign-in of Steam is damaged. Sign in again.")
        return SecretArgs(emptyList(), lines, lines.joinToString("") { it + "\n" }.toByteArray())
    }

    /** SteamID and name of the account that stays signed in to Valve's client in [client], the last one first. */
    internal fun kept(client: File): Pair<String, String>? = try {
        SteamStart.child(SteamStart.child(client, "config"), "loginusers.vdf").takeIf { it.isFile && it.length() < 1L shl 20 }?.let { f ->
            KeyValue.loadFromString(f.readText())?.children.orEmpty().filter { SteamStart.ACCOUNT_ID.matches(it.name.orEmpty()) && !it["AccountName"].value.isNullOrEmpty() }
                .maxByOrNull { it["MostRecent"].value == "1" }?.let { it.name!! to it["AccountName"].value!! }
        }
    } catch (_: IOException) { null }

    /** Wine's debug channels that never print a text of the program. "+relay" does, and with it the token. */
    private val QUIET = setOf("-all", "fixme-all", "+loaddll")
    fun quiet(debug: String) = debug.split(',').filter { it in QUIET }.joinToString(",").ifEmpty { "fixme-all" }

    // ---- sign-out ----------------------------------------------------------------------------------------------

    private fun prefixes(ctx: Context) = listOf(File(ctx.filesDir, "container")) + ContainerManager.extraPrefixes(ctx)
    private fun copies(prefixes: List<File>) = prefixes.flatMap { File(it, ".wine/drive_c/users").listFiles().orEmpty().toList() }
        .map { File(it, "AppData/Local/Steam/local.vdf") }.filter { it.exists() }

    /** After the sign-out, or when the user takes the permission back: the next start asks again. */
    fun revoke(ctx: Context, id: String) { prefs(ctx).edit().remove(ALLOWED).apply(); forget(prefixes(ctx), id) }

    /** What the user must know after [revoke], or null. */
    fun left(ctx: Context): String? = if (copies(prefixes(ctx)).isEmpty() && !ContainerManager.isRunning()) null
        else "Steam can still have a copy of the sign-in on this device. Stop all games, then sign in and out again."

    /**
     * Deletes the sign-ins that Valve's library has kept in the Windows files, for all accounts because they are in one file, and account
     * [id] from its list. Games and saves stay.
     * shortcut: config.vdf and the registry still have the account's name, but no sign-in. Clean them too if users ask for it.
     */
    internal fun forget(prefixes: List<File>, id: String) {
        copies(prefixes).forEach { it.delete() }
        for (p in prefixes) {
            val list = SteamClient.installed(listOf(p))?.parentFile?.let { SteamStart.child(SteamStart.child(it, "config"), "loginusers.vdf") } ?: continue
            try { if (list.isFile) { val old = list.readText(); val new = without(old, id); if (new != old) list.writeText(new) } } catch (_: IOException) {}
        }
    }

    /** [text] in Valve's format without the block "[id]" { … }. Unchanged if it is not there or not complete. */
    internal fun without(text: String, id: String): String {
        val start = text.indexOf("\"$id\"").takeIf { id.isNotEmpty() && it >= 0 } ?: return text
        var i = start + id.length + 2
        var depth = 0
        while (i < text.length) {
            when (text[i]) {
                '"' -> { i++; while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1 }
                '{' -> depth++
                '}' -> if (--depth == 0) return text.removeRange(start, i + 1)
            }
            i++
        }
        return text
    }
}
