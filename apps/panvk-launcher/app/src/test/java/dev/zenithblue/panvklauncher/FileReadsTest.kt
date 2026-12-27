// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileReadsTest {
    private val game = File("/games/A/a.exe")
    private val fo4 = File("/games/F/Fallout4.exe")
    private fun own(v: String) = mapOf(ContainerManager.FILE_READS to v)

    @Test fun onForALargeGameAndForFallout4() {
        fun env(exe: File, large: Boolean, lastRun: String? = null) = ContainerManager.fileReadsEnv(emptyMap(), exe, large, GameFolder.of(exe), lastRun)
        assertFalse(ContainerManager.fileReads(emptyMap(), game, large = false))
        assertEquals(emptyMap<String, String>(), env(game, large = false))
        assertEquals(own("1") + ("PANPLAY_FILE_READS_DIR" to "/games/A"), env(game, large = true))
        assertEquals(own("1") + ("PANPLAY_FILE_READS_DIR" to "/games/F"), env(fo4, large = false))
        assertEquals("5 9", env(fo4, large = false, lastRun = "5 9")["PANPLAY_FILE_READS_LAST"])
    }

    @Test fun theUsersOwnValueWins() {
        for (large in listOf(false, true)) {
            assertTrue(ContainerManager.fileReads(own("1"), game, large))
            for (v in listOf("0", "", "yes")) for (exe in listOf(game, fo4)) assertFalse("$v $exe", ContainerManager.fileReads(own(v), exe, large))
        }
    }

    @Test fun neverInABuiltinTest() {
        val dir = Files.createTempDirectory("builtin").toFile()
        try {
            for (exe in listOf("dxcube8", "dxcube", "d3d12-multithreading", "vkd3d-gears", "d3d11fl")) File(dir, "$exe-x86_64.exe").writeText("")
            val all = BuiltinTests.inDir(dir)
            assertTrue(all.isNotEmpty())
            for (t in all) {
                assertFalse(t.id, ContainerManager.fileReads(t.env, File(t.exe), large = false))
                assertEquals(t.id, false, GameFolder.large(File("/data/user/0/app/files/games/builtin", File(t.exe).name), emptyList(), limit = -1))
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun folderOfTheWholeGame() {
        fun dir(exe: String) = GameFolder.of(File(exe)).path
        assertEquals("/g/U/Game", dir("/g/U/Game/Binaries/Win64/Game-Win64-Shipping.exe"))
        assertEquals("/g/C", dir("/g/C/bin/x64/C.exe"))
        assertEquals("/g/Bingo", dir("/g/Bingo/b.exe"))
        assertEquals("/data/user/0/app/files/games/gog/12", dir("/data/user/0/app/files/games/gog/12/Game/Retail/g.exe"))
        assertEquals("/c/Steam/steamapps/common/Big", dir("/c/Steam/steamapps/common/Big/Game/Binaries/Win64/b.exe"))
    }

    @Test fun lineOfTheReport() {
        fun line(j: String) = fileReadsRow(JSONObject(j))
        assertEquals("Data files outside the swap" to "480 MB", line("""{"fileReadsMb":480}"""))
        assertEquals("This game did not use it", line("""{"fileReadsMb":0}""").second)
        assertEquals(null, line("{}").second)
    }

    @Test fun countOfTheShim() {
        assertEquals(480L, mappedMb(byteArrayOf(0, 0, 0, 0x1e, 0, 0, 0, 0)))
        assertEquals("64 KB are not nothing", 1L, mappedMb(byteArrayOf(0, 0, 1, 0, 0, 0, 0, 0)))
        assertEquals(0L, mappedMb(ByteArray(8)))
        assertEquals(null, mappedMb(ByteArray(0)))
    }
}
