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

    @Test fun offForAnyGameAndOnForFallout4() {
        assertFalse(ContainerManager.fileReads(emptyMap(), game))
        assertEquals(emptyMap<String, String>(), ContainerManager.fileReadsEnv(emptyMap(), game))
        assertTrue(ContainerManager.fileReads(emptyMap(), fo4))
        assertEquals(own("1") + ("PANPLAY_FILE_READS_DIR" to "/games/F"), ContainerManager.fileReadsEnv(emptyMap(), fo4))
    }

    @Test fun theUsersOwnValueWins() {
        assertTrue(ContainerManager.fileReads(own("1"), game))
        for (v in listOf("0", "", "yes")) assertFalse(v, ContainerManager.fileReads(own(v), fo4))
    }

    @Test fun neverInABuiltinTest() {
        val dir = Files.createTempDirectory("builtin").toFile()
        try {
            for (exe in listOf("dxcube8", "dxcube", "d3d12-multithreading", "vkd3d-gears", "d3d11fl")) File(dir, "$exe-x86_64.exe").writeText("")
            val all = BuiltinTests.inDir(dir)
            assertTrue(all.isNotEmpty())
            for (t in all) assertFalse(t.id, ContainerManager.fileReads(t.env, File(t.exe)))
        } finally { dir.deleteRecursively() }
    }

    @Test fun folderOfTheWholeGame() {
        fun dir(exe: String) = ContainerManager.fileReadsEnv(own("1"), File(exe))["PANPLAY_FILE_READS_DIR"]
        assertEquals("/g/U/Game", dir("/g/U/Game/Binaries/Win64/Game-Win64-Shipping.exe"))
        assertEquals("/g/C", dir("/g/C/bin/x64/C.exe"))
        assertEquals("/g/Bingo", dir("/g/Bingo/b.exe"))
    }

    @Test fun lineOfTheReport() {
        fun line(j: String) = fileReadsRow(JSONObject(j))
        assertEquals("Data files outside the swap" to "480 MB", line("""{"fileReadsMb":480}"""))
        assertEquals("This game did not use it", line("""{"fileReadsMb":0}""").second)
        assertEquals(null, line("{}").second)
    }

    @Test fun countOfTheShim() {
        assertEquals(480L, mappedMb(byteArrayOf(0, 0, 0, 0x1e, 0, 0, 0, 0)))
        assertEquals(null, mappedMb(ByteArray(0)))
    }
}
