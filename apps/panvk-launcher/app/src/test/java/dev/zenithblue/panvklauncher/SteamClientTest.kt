// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URL

class SteamClientTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()

    @Test fun onlyValveHostsAreTrusted() {
        for (good in listOf("https://cdn.fastly.steamstatic.com/client/installer/SteamSetup.exe", "https://store.steampowered.com/about/"))
            assertTrue(good, SteamClient.isValve(URL(good)))
        for (bad in listOf("http://cdn.fastly.steamstatic.com/a.exe", "https://evilsteamstatic.com/a.exe", "https://steamstatic.com.evil.org/a.exe",
            "https://steamstatic.com@evil.org/a.exe", "https://evil.org/steamstatic.com/a.exe"))
            assertFalse(bad, SteamClient.isValve(URL(bad)))
    }

    @Test fun installedOnlyWhileTheProgramIsThere() {
        val new = tmp.newFolder("new")
        val original = tmp.newFolder("original")
        val dirs = listOf(new, original)
        assertNull(SteamClient.installed(dirs))
        val exe = File(original, ".wine/drive_c/Program Files (x86)/Steam/Steam.exe")
        exe.parentFile!!.mkdirs()
        assertNull("only the folder", SteamClient.installed(dirs))
        exe.writeText("x")
        assertEquals(exe, SteamClient.installed(dirs))
        exe.delete()
        assertNull("uninstalled", SteamClient.installed(dirs))
    }

    @Test fun loadsAllFilesOfTheClientOnce() {
        val prefix = tmp.newFolder("container")
        val steam = File(prefix, ".wine/drive_c/Program Files (x86)/Steam")
        val setup = File("/cache/SteamSetup.exe")
        val ran = ArrayList<List<String>>()
        fun run(online: Boolean) = SteamClient.install(prefix, setup, { args ->
            ran += args
            if (args[0] == setup.path) { steam.mkdirs(); File(steam, "Steam.exe").writeText("x") }
            else if (online) for (f in listOf("steamclient64.dll", "package/steam_client_win32.installed")) File(steam, f).run { parentFile!!.mkdirs(); writeText("x") }
            0
        }) {}
        assertTrue("not all files", "internet" in run(online = false)!!.text)
        assertFalse(SteamClient.complete(steam))
        assertNull(run(online = true))
        assertTrue(SteamClient.complete(steam))
        val start = listOf(File(steam, "Steam.exe").path, "-exitsteam")
        assertEquals("the installer runs only once", listOf(listOf(setup.path, "/S"), start, start), ran)
        assertTrue(SteamClient.install(tmp.newFolder("empty"), setup, { 1 }) {} != null)
        val first = "[2026-12-26 18:39:38] Verification complete\n[2026-12-26 18:39:38] Downloading update...\n"
        assertFalse(SteamClient.updateOver(first))
        assertTrue(SteamClient.updateOver(first + "[2026-12-26 21:22:23] Error: Download failed: http error 0\n"))
        val done = "$first[2026-12-26 18:40:31] Update complete, launching Steam...\n[2026-12-26 18:40:31] Shutdown\n"
        assertFalse(SteamClient.updateOver(done))
        assertTrue(SteamClient.updateOver("$done[2026-12-26 18:40:32] Verification complete\n"))
    }

    @Test fun startArgumentsPerMode() {
        val exe = "C:\\Program Files (x86)\\Steam\\steam.exe"
        fun args(m: SteamMode) = ShortcutStore.splitArgs(m.on(SteamClient.entry(null, exe)).args)
        val lean = listOf("-nofriendsui", "-nochatui", "-nointro", "-tcp")
        assertEquals(listOf("-gamepadui"), args(SteamMode.AUTO))
        assertEquals(listOf("-gamepadui") + lean, args(SteamMode.COMPATIBLE))
        assertEquals(listOf("-gamepadui") + lean + "-cef-disable-gpu", args(SteamMode.NO_GPU))
        assertEquals(listOf("-gamepadui") + lean, args(SteamMode.NETWORK))
        assertEquals(listOf("-nobigpicture"), args(SteamMode.WINDOWS))
        // Each mode is recognised again, also after another one, and the user's other environment stays.
        var s = Shortcut(id = "g1", name = "Steam", exe = exe, env = mapOf("DXVK_HUD" to "0"))
        for (m in SteamMode.entries + SteamMode.entries.reversed()) {
            s = m.on(s)
            assertEquals(m, SteamMode.of(s))
            assertEquals(if (m == SteamMode.NETWORK) ";nsiproxy.sys=b" else null, s.env[ContainerManager.EXTRA_DLL_OVERRIDES])
            assertEquals("0", s.env["DXVK_HUD"])
            assertTrue("no report in mode $m", SteamClient.isSteam(s.exe))
        }
    }

    @Test fun entryKeepsTheUsersArguments() {
        val new = SteamClient.entry(null, "C:\\a\\steam.exe")
        assertEquals(SteamMode.AUTO, SteamMode.of(new))
        assertEquals("an entry from before the modes", SteamMode.AUTO.args, SteamClient.entry(new.copy(args = ""), new.exe).args)
        val own = new.copy(args = "-silent")
        assertEquals(own, SteamClient.entry(own, own.exe))
        assertNull(SteamMode.of(own))
        assertEquals("C:\\a\\Steam.exe", SteamClient.entry(own, "C:\\a\\Steam.exe").exe)
    }

    @Test fun noReportForSteam() {
        for (p in listOf("C:\\Program Files (x86)\\Steam\\steam.exe", "/data/c/.wine/drive_c/Program Files (x86)/Steam/Steam.exe",
            "/data/cache/steam/SteamSetup.exe", "/storage/emulated/0/Download/SteamSetup (1).exe", "/storage/emulated/0/lib/steamapps/common/Game/game.exe"))
            assertTrue(p, SteamClient.isSteam(p))
        for (p in listOf("/data/games/gog/10/game.exe", "/storage/emulated/0/Steamworld/steamworld.exe")) assertFalse(p, SteamClient.isSteam(p))
    }

    @Test fun aSteamGameIsNotSteam() {
        val exe = "C:\\Program Files (x86)\\Steam\\steam.exe"
        val game = Shortcut("g", "Game", exe, args = "-applaunch 440", created = 1, store = "steam", storeId = "440")
        assertNull("the user has deleted the entry of Steam", SteamClient.own(listOf(game), exe))
        assertEquals("s", SteamClient.own(listOf(game, Shortcut("t", "Steam", exe, created = 3), Shortcut("s", "Steam", exe.uppercase(), created = 2)), exe)!!.id)
    }
}
