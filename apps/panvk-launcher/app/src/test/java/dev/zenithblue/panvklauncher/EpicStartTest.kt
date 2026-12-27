// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** All codes, names and answers are made up. "echo" stands for a Wine or a game that prints its whole command line. */
class EpicStartTest {
    init { englishTexts() }

    private val account = "0123456789abcdef0123456789abcdef"
    private val proof = "eyJhbGciOi.made.up"
    private var asked = 0

    private fun game(offline: Boolean = false, ownership: Boolean = false) =
        StoreGame("epic", "Good", "Good Game", "b", "1", "space/item", "en-US", true, emptyList(), "", offline, ownership)

    /** Epic's answer: another code each time. */
    private fun answer(): EpicTicket {
        val json = """{"expiresInSeconds":299,"code":"3f0a9c5be1d24476a8b1c9d0e2f3%04d","creatingClientId":"x"}""".format(++asked)
        return EpicTicket(EpicApi.parseSecret("game sign-in", "code", json), account, "Made Up", proof)
    }

    private class Run(val printed: List<String>, val got: String?)

    /** As ContainerManager.runInternal() does it. [Run.got]: what the process printed, before it was cleaned. */
    private fun run(secret: SecretArgs, program: String = "echo"): Run {
        val printed = mutableListOf<String>()
        val p = secret.start(listOf(program, "game.exe", "-windowed"), { printed += it }) { redirectErrorStream(true) }
        val got = p?.inputStream?.bufferedReader()?.readText()
        got?.lines()?.forEach { printed += secret.clean(it) }
        return Run(printed, got)
    }

    private fun clean(text: String, t: EpicTicket) {
        for (x in listOf(t.code, account, proof)) assertFalse(text, x in text)
    }

    @Test fun normalStart() {
        val t = EpicStart.ticket(game(ownership = true), {}) { answer() }!!
        val r = run(EpicStart.args(game(ownership = true), t, "Z:\\epic.ovt"))
        assertEquals(
            "game.exe -windowed -AUTH_LOGIN=unused -AUTH_PASSWORD=${t.code} -AUTH_TYPE=exchangecode -epicapp=Good -epicenv=Prod -EpicPortal " +
                "-epicusername=Made Up -epicuserid=$account -epiclocale=en-US -epicsandboxid=space -epicovt=Z:\\epic.ovt", r.got!!.trim()
        )
        clean(r.printed.joinToString("\n"), t)
        assertEquals(
            "$ echo game.exe -windowed -AUTH_LOGIN=unused -AUTH_PASSWORD=<hidden> -AUTH_TYPE=exchangecode -epicapp=Good -epicenv=Prod -EpicPortal " +
                "-epicusername=<hidden> -epicuserid=<hidden> -epiclocale=en-US -epicsandboxid=space -epicovt=<hidden>", r.printed[0]
        )
    }

    @Test fun startError() {
        val t = answer()
        val r = run(EpicStart.args(game(), t, null), "/no/such/program")
        assertNull(r.got)
        assertEquals(2, r.printed.size)
        clean(r.printed.joinToString("\n"), t)
    }

    /** Several passes, as the game loop does them: a new code each, and none in the lines of any pass. */
    @Test fun gameLoop() {
        val tickets = List(3) { EpicStart.ticket(game(), {}) { answer() }!! }
        assertEquals(3, tickets.map { it.code }.distinct().size)
        val lines = tickets.flatMap { t -> run(EpicStart.args(game(), t, null)).also { assertTrue(t.code in it.got!!) }.printed }
        for (t in tickets) clean(lines.joinToString("\n"), t)
    }

    @Test fun sessionReport() {
        val t = answer()
        val secret = EpicStart.args(game(), t, null)
        val info = ContainerManager.RunInfo(File("run.log"), 0, listOf("wine", "game.exe") + secret.shown, emptyMap())
        clean(info.command.joinToString(" "), t)
        // Logs that the game writes itself do not go through clean().
        val log = "LogInit: started with ${t.code} for $account"
        assertTrue(t.code in Redact.text(log))
        clean(Redact.text(log, EpicStart.last), t)
        clean(Redact.text(JSONObject().put("log", log).toString(), EpicStart.last), t)
    }

    @Test fun requestTimesOut() {
        val said = mutableListOf<String>()
        val t0 = System.nanoTime()
        // A connection that hangs does not react to a cancelled coroutine.
        val slow: suspend () -> EpicTicket = { Thread.sleep(5000); answer() }
        val e = assertThrows(SignInNeeded::class.java) { EpicStart.ticket(game(), { said += it }, 1000, slow) }
        assertNull(EpicStart.ticket(game(offline = true), { said += it }, 1000, slow))
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 4000)
        assertEquals("Epic did not answer within 1 seconds.", e.message)
        assertFalse(e.signedOut)
        assertEquals(listOf(e.message, e.message + " The game can run offline, so it starts without the sign-in."), said)
    }

    @Test fun signedOutOrNoConnection() {
        val out: suspend () -> EpicTicket = { throw SignInAgain(EpicApi) }
        val e = assertThrows(SignInNeeded::class.java) { EpicStart.ticket(game(), {}, ask = out) }
        assertTrue(e.signedOut)
        assertEquals("You are not signed in to Epic.", e.message)
        assertNull(EpicStart.ticket(game(offline = true), {}, ask = out))
        val no = assertThrows(SignInNeeded::class.java) { EpicStart.ticket(game(), {}) { throw IOException("no network") } }
        assertFalse(no.signedOut)
        assertThrows(UserMessage::class.java) { EpicApi.parseSecret("game sign-in", "code", """{"code":""}""") }
    }
}
