// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException

/**
 * Arguments that only the started process gets. Everything that is printed or stored uses [shown], and the output of the process
 * goes through [clean], because Wine, the emulators and the game itself can print their command line.
 */
class SecretArgs(private val args: List<String>, secrets: List<String>, private val input: ByteArray? = null) {
    private val secrets = secrets.filter { it.length >= MIN }
    val shown = args.map { a -> a.substringBefore('=').let { if (it in HIDDEN) "$it=$MASK" else a } }

    fun clean(s: String) = secrets.fold(s) { t, x -> t.replace(x, MASK) }

    /** Starts [command] with the arguments. Null: it did not start, and [say] got the reason. */
    fun start(command: List<String>, say: (String) -> Unit, prepare: ProcessBuilder.() -> Unit = {}): Process? {
        say("$ " + (command + shown).joinToString(" "))
        return try {
            ProcessBuilder(command + args).apply(prepare).start().also { p -> if (input != null) try { p.outputStream.use { it.write(input) } } catch (_: IOException) {} } // it has ended already
        } catch (e: Exception) { say(clean(e.message ?: e.toString())); null } finally { input?.fill(0) }
    }

    companion object {
        const val MASK = "<hidden>"
        const val MIN = 8
        private val HIDDEN = setOf("-AUTH_PASSWORD", "-epicusername", "-epicuserid", "-epicovt")
        val NONE = SecretArgs(emptyList(), emptyList())
    }
}

/** The game needs Epic's sign-in and did not get it. [signedOut]: the user must sign in, else a new try can help. */
class SignInNeeded(message: UserMessage, val signedOut: Boolean) : UserMessage(listOf(message))

/** What Epic gives for one start. [code] works once and only for some minutes. [ownership]: null if the game does not want it. */
class EpicTicket(val code: String, val account: String, val name: String, val ownership: String?)

/** Epic's sign-in of one start, without Android. The names of the arguments: Epic's public documentation for its store. */
internal object EpicStart {
    /** The secrets of the last start, for [Redact]. Only in memory. */
    @Volatile var last: List<String> = emptyList(); private set

    /**
     * Asks for a new ticket. Null: there is none, but [game] can run offline.
     * Not a child of this call: a connection that hangs cannot be interrupted, and the start must not wait for it.
     */
    fun ticket(game: StoreGame, say: (String) -> Unit, limitMs: Long = 10_000, ask: suspend () -> EpicTicket): EpicTicket? {
        val job = CoroutineScope(Dispatchers.IO).async { ask() }
        var signedOut = false
        val why = try { return runBlocking { withTimeout(limitMs) { job.await() } } }
        catch (_: TimeoutCancellationException) { job.cancel(); UserMessage(R.string.epic_timeout, limitMs / 1000) }
        catch (e: UserMessage) { signedOut = e is SignInAgain; if (signedOut) UserMessage(R.string.epic_signed_out) else e }
        catch (e: IOException) { UserMessage(R.string.epic_failed, e.message) }
        say(why.message + if (game.offline) " The game can run offline, so it starts without the sign-in." else "")
        if (!game.offline) throw SignInNeeded(why, signedOut)
        return null
    }

    /** [ownershipPath]: Windows path of the file with [EpicTicket.ownership]. */
    fun args(game: StoreGame, t: EpicTicket, ownershipPath: String?): SecretArgs {
        val secrets = listOfNotNull(t.code, t.account, t.ownership)
        last = secrets
        return SecretArgs(listOfNotNull(
            "-AUTH_LOGIN=unused", "-AUTH_PASSWORD=${t.code}", "-AUTH_TYPE=exchangecode", "-epicapp=${game.id}", "-epicenv=Prod", "-EpicPortal",
            t.name.takeIf { it.isNotEmpty() }?.let { "-epicusername=$it" }, "-epicuserid=${t.account}", "-epiclocale=${game.language}",
            "-epicsandboxid=${game.link.substringBefore('/')}", ownershipPath?.let { "-epicovt=$it" }
        ), secrets)
    }
}
