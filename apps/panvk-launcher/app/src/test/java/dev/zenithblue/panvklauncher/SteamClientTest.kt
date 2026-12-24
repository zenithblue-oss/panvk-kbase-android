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

    @Test fun noReportForSteam() {
        for (p in listOf("C:\\Program Files (x86)\\Steam\\steam.exe", "/data/c/.wine/drive_c/Program Files (x86)/Steam/Steam.exe",
            "/data/cache/steam/SteamSetup.exe", "/storage/emulated/0/Download/SteamSetup (1).exe", "/storage/emulated/0/lib/steamapps/common/Game/game.exe"))
            assertTrue(p, SteamClient.isSteam(p))
        for (p in listOf("/data/games/gog/10/game.exe", "/storage/emulated/0/Steamworld/steamworld.exe")) assertFalse(p, SteamClient.isSteam(p))
    }
}
