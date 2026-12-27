// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** All accounts and tokens here are invented. */
class SteamHostTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()
    private val id = "76561190000000042"
    private val name = "invented_name"
    private val token = "eyJpbnZlbnRlZA.eyJpbnZlbnRlZCI6MX0.INVENTED-TOKEN"

    @Test fun noBridgeToASteamOutsideWine() {
        val base = mapOf(ContainerManager.NO_LSTEAMCLIENT to "1", "WINEDEBUG" to "fixme-all")
        fun env(o: LaunchOptions) = base.toMutableMap().also { ContainerManager.addGameEnv(it, o) }
        assertEquals(base, env(LaunchOptions()))
        assertEquals("the game's own value wins", "0", env(LaunchOptions(env = mapOf(ContainerManager.NO_LSTEAMCLIENT to "0")))[ContainerManager.NO_LSTEAMCLIENT])
        assertNull(env(LaunchOptions(env = mapOf("DISPLAY" to ":9")))["DISPLAY"])
        val debug = mapOf("WINEDEBUG" to "+relay,+loaddll")
        assertEquals("+relay,+loaddll", env(LaunchOptions(env = debug))["WINEDEBUG"])
        assertEquals("not while Steam gets the token", "+loaddll", env(LaunchOptions(env = debug, game = "/g/a.exe"))["WINEDEBUG"])
    }

    @Test fun onlyQuietDebugChannels() {
        for (bad in listOf("", "+relay", "+all", "+snoop,+crypt", "trace+relay", "game.exe:+relay")) assertEquals(bad, "fixme-all", SteamHost.quiet(bad))
        assertEquals("fixme-all,+loaddll", SteamHost.quiet("fixme-all,+loaddll"))
        assertEquals("-all", SteamHost.quiet("-all,+server"))
    }

    @Test fun theTokenIsOnlyInTheInput() {
        val s = SteamHost.input(id, name, token)
        assertEquals(emptyList<String>(), s.shown)
        val said = StringBuilder()
        // A program that prints all that it gets: its command line, its environment and its input.
        val p = s.start(listOf("sh", "-c", "echo \"$0 $*\"; env; echo ---; cat", "steamhost"), { said.append(it) })!!
        val (before, input) = p.inputStream.bufferedReader().readText().split("---\n")
        assertEquals("$id\n$name\n$token\n", input)
        for (secret in listOf(id, name, token)) {
            assertFalse(secret in before)
            assertFalse(secret in said)
            assertFalse("the log of Wine", secret in s.clean(input))
            assertFalse(secret in s.toString())
        }
        assertFalse(token in SteamHost.input(id, name, token).also { it.start(listOf("/no/such/program"), { l -> said.append(l) }) }.let { said.toString() })
    }

    @Test fun theInputIsEmptiedAfterUse() {
        val bytes = token.toByteArray()
        SecretArgs(emptyList(), listOf(token), bytes).start(listOf("true"), {})!!.waitFor()
        assertArrayEquals(ByteArray(bytes.size), bytes)
    }

    @Test(expected = UserMessage::class) fun aLineBreakCannotMoveTheToken() { SteamHost.input(id, "a\nb", token) }

    @Test fun argumentsSayNothingAboutTheAccount() = assertEquals(
        listOf("C:\\Program Files (x86)\\Steam", "3405340", "Z:\\data\\games\\steam\\3405340\\A b.exe"),
        SteamStart.hostArgs("C:\\Program Files (x86)\\Steam\\steam.exe", "3405340", "/data/games/steam/3405340/A b.exe")
    )

    @Test fun noOverlayInTheGame() {
        val key = ContainerManager.EXTRA_DLL_OVERRIDES
        assertEquals(mapOf(key to ";gameoverlayrenderer64,gameoverlayrenderer=d"), SteamStart.withoutOverlay(emptyMap()))
        assertEquals("the user's own stay", mapOf("A" to "1", key to ";x=n;gameoverlayrenderer64,gameoverlayrenderer=d"), SteamStart.withoutOverlay(mapOf("A" to "1", key to ";x=n")))
    }

    @Test fun readsTheState() {
        assertEquals(SteamHost.State.STARTING to "", SteamHost.state("STEAMHOST: starting"))
        assertEquals(SteamHost.State.FAILED to "check-4", SteamHost.state("STEAMHOST: failed check-4\r"))
        for (other in listOf("", "starting", "STEAMHOST: unknown", "x STEAMHOST: ready", "STEAMHOST: failed a b c")) assertNull(other, SteamHost.state(other))
    }

    @Test fun eachEndHasOneRepair() {
        fun repair(s: SteamHost.State?, why: String = "") = SteamHost.problem(s?.let { it to why })?.repair
        assertNull(repair(SteamHost.State.READY))
        assertNull(repair(SteamHost.State.ENDED))
        assertEquals(SteamHost.Repair.SIGN_IN, repair(SteamHost.State.SIGN_IN))
        assertEquals(SteamHost.Repair.AGAIN, repair(SteamHost.State.OFFLINE))
        assertEquals(SteamHost.Repair.AGAIN, repair(SteamHost.State.FAILED, "timeout"))
        assertEquals(SteamHost.Repair.WINDOW, repair(SteamHost.State.FAILED, "check-4"))
        for (s in listOf(null, SteamHost.State.STARTING, SteamHost.State.SIGNING_IN)) assertEquals(SteamHost.Repair.WINDOW, repair(s))
        assertNull("the user has closed it after a while", SteamStart.closed(60))
        assertTrue("44 s" in SteamStart.closed(44)!!)
    }

    @Test fun onlyTheUserChoosesTheWindow() {
        assertTrue(SteamHost.wanted(emptyMap()))
        assertFalse(SteamHost.wanted(mapOf(SteamHost.WAY to SteamHost.WINDOW)))
    }

    @Test fun asksBeforeTheTokenIsUsed() {
        for (token in listOf(true, false)) for (kept in listOf(true, false)) assertEquals(SteamNeeded.Need.ANSWER, SteamStart.need(true, null, token, kept))
        assertNull(SteamStart.need(true, true, token = true, kept = false))
        assertNull("Valve's own copy is the second choice", SteamStart.need(true, true, token = false, kept = true))
        assertEquals(SteamNeeded.Need.SIGN_IN, SteamStart.need(true, true, token = false, kept = false))
        assertEquals("the window needs its own sign-in", SteamNeeded.Need.START, SteamStart.need(false, false, token = true, kept = false))
        assertNull(SteamStart.need(false, null, token = false, kept = true))
    }

    private fun users(vararg a: Triple<String, String, Boolean>) = "\"users\"\n{\n" + a.joinToString("") { (i, n, last) ->
        "\t\"$i\"\n\t{\n\t\t\"AccountName\"\t\t\"$n\"\n\t\t\"PersonaName\"\t\t\"}\\\"{\"\n\t\t\"MostRecent\"\t\t\"${if (last) 1 else 0}\"\n\t}\n" } + "}\n"

    @Test fun findsTheAccountThatValveHasKept() {
        val client = tmp.newFolder("Steam")
        assertNull(SteamHost.kept(client))
        val f = File(client, "config/loginusers.vdf").apply { parentFile!!.mkdirs() }
        f.writeText(users(Triple("76561190000000041", "other", false), Triple(id, name, true)))
        assertEquals(id to name, SteamHost.kept(client))
        f.writeText("damaged {")
        assertNull(SteamHost.kept(client))
    }

    @Test fun signOutDeletesOnlySignIns() {
        val prefix = tmp.newFolder("container")
        val drive = File(prefix, ".wine/drive_c")
        fun file(path: String, text: String) = File(drive, path).apply { parentFile!!.mkdirs(); writeText(text) }
        file("Program Files (x86)/Steam/steam.exe", "x")
        val list = file("Program Files (x86)/Steam/config/loginusers.vdf", users(Triple(id, name, true), Triple("76561190000000041", "other", false)))
        val kept = file("users/xuser/AppData/Local/Steam/local.vdf", "secret")
        val stay = listOf(file("users/xuser/AppData/Local/Game/save.dat", "s"), file("Program Files (x86)/Steam/userdata/42/remote/a", "s"), file("Program Files (x86)/Steam/steamapps/appmanifest_10.acf", "s"))
        SteamHost.forget(listOf(prefix), id)
        assertFalse(kept.exists())
        assertEquals(users(Triple("76561190000000041", "other", false)).filterNot { it.isWhitespace() }, list.readText().filterNot { it.isWhitespace() })
        for (f in stay) assertEquals("s", f.readText())
        SteamHost.forget(listOf(prefix), "") // nobody was signed in
        assertTrue("other" in list.readText())
        for (broken in listOf("", "\"$id\"", "\"$id\" { \"a\" \"b", "}\"$id\"}")) assertEquals(broken, SteamHost.without(broken, id))
    }

    @Test fun steamsCopyIsInNoBackup() {
        for (f in listOf("backup_rules.xml", "backup_rules_old.xml")) {
            val text = File("src/main/res/xml/$f").readText()
            for (path in listOf("container/.wine/drive_c/users/xuser/AppData/Local/Steam", "container/.wine/drive_c/Program Files (x86)/Steam/config"))
                assertEquals(f, if (f == "backup_rules.xml") 2 else 1, text.split("path=\"$path\"").size - 1)
        }
    }
}
