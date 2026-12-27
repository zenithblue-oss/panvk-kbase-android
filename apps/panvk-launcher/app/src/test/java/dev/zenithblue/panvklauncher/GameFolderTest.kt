// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GameFolderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val no = emptyList<String>()

    private fun file(path: String, size: Int = 0) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size)) }

    @Test fun largerThanTheLimit() {
        assertEquals(10_000_000_000L, GameFolder.LARGE)
        val exe = file("A/bin/x64/a.exe", 10)
        file("A/data/one.pak", 50); file("A/data/deep/two.pak", 40)
        Files.createSymbolicLink(File(tmp.root, "A/link").toPath(), file("other/much.pak", 1000).toPath())
        assertEquals(true, GameFolder.large(exe, no, limit = 99))
        assertEquals(false, GameFolder.large(exe, no, limit = 100))
        file("A/data/dlc.pak", 1)
        assertEquals("a game that grows", true, GameFolder.large(exe, no, limit = 100))
    }

    @Test fun sharedFoldersAreNoGame() {
        for (p in listOf(
            "/storage/emulated/0", "/storage/emulated/0/Download", "/storage/1234-ABCD", "/storage/self/primary", "/sdcard", "/sdcard/Games", "/storage/emulated/0/Download/bin",
            "/data/user/0/app/files/container/.wine/drive_c", "/x/drive_c/Program Files", "/x/drive_c/Program Files (x86)", "/x/drive_c/windows/system32", "/x/drive_c/users/xuser",
            "/x/drive_c/users/xuser/Desktop", "/data/user/0/app/files", "/data/user/0/app/files/games/steam", "/c/Steam/steamapps/common"
        )) assertNull(p, GameFolder.find(File(p, "a.exe"), no))
        for (p in listOf("/storage/emulated/0/Fallout 4", "/storage/emulated/0/Download/Big", "/storage/1234-ABCD/Big", "/x/drive_c/Big", "/x/drive_c/Program Files/Big", "/data/user/0/app/files/games/gog/12"))
            assertEquals(p, GameFolder.find(File(p, "a.exe"), no)!!.first.path)
        file("Download/a.exe"); file("Download/films.zip", 100)
        assertEquals(false, GameFolder.large(File(tmp.root, "Download/a.exe"), no, limit = 10))
    }

    private fun steam(id: String, dir: String, size: String?) = file("Program Files (x86)/Steam/steamapps/appmanifest_$id.acf")
        .writeText("\"AppState\" { \"appid\" \"$id\" \"name\" \"G\" \"installdir\" \"$dir\" ${size?.let { "\"SizeOnDisk\" \"$it\"" }.orEmpty()} }")

    @Test fun aSteamGameCountsWithItsOwnFolder() {
        val exe = file("Program Files (x86)/Steam/steam.exe")
        fun start(id: String) = listOf("-silent", "-applaunch", id)
        file("Program Files (x86)/Steam/steamapps/common/Big/g.exe", 20)
        steam("10", "Big", "10000000001"); steam("20", "Big", "10000000000"); steam("30", "Big", null); steam("40", "../..", "10000000001"); steam("50", "Gone", "10000000001")
        assertEquals(File(exe.parentFile, "steamapps/common/Big"), GameFolder.find(exe, start("10"))!!.first)
        assertEquals(true, GameFolder.large(exe, start("10")))
        assertEquals(false, GameFolder.large(exe, start("20")))
        assertEquals("counted", true, GameFolder.large(exe, start("30"), limit = 19))
        assertEquals("not a folder of the library", false, GameFolder.large(exe, start("40")))
        assertNull("deleted", GameFolder.large(exe, start("50")))
        for (args in listOf(no, listOf("-silent"), listOf("-applaunch"), start("99"), start("x"))) assertEquals("$args: Steam itself", false, GameFolder.large(exe, args, limit = -1))
        assertEquals("its program directly", true, GameFolder.large(File(exe.parentFile, "steamapps/common/Big/g.exe"), no, limit = 19))
    }

    @Test fun unknownIsOffUntilItIsCounted() {
        val exe = file("Program Files (x86)/Steam/steam.exe")
        val args = listOf("-applaunch", "10")
        file("Program Files (x86)/Steam/steamapps/common/Big/g.exe")
        steam("10", "Big", "10000000001")
        assertNull(GameFolder.known(ctx, exe, args))
        assertNull("other game", GameFolder.known(ctx, exe, listOf("-applaunch", "11")))
        assertTrue(GameFolder.atStart(ctx, exe, args, waitMs = 60_000))
        assertEquals(true, GameFolder.known(ctx, exe, args))
        File(tmp.root, "Program Files (x86)/Steam/steamapps/common/Big").deleteRecursively()
        assertTrue("the card is out: the old answer stays", GameFolder.count(ctx, exe, args))
        val small = file("B/b.exe")
        assertFalse(GameFolder.atStart(ctx, small, no, waitMs = 60_000))
        assertEquals(false, GameFolder.known(ctx, small, no))
        assertFalse(GameFolder.count(ctx, File(tmp.root, "nowhere/c.exe"), no))
        assertNull(GameFolder.known(ctx, File(tmp.root, "nowhere/c.exe"), no))
    }

    @Test fun lastRunOfTheGame() {
        val dir = File("/g/A")
        assertNull(GameFolder.started(ctx, dir, 5_000))
        assertEquals("ended by Android", "5 9", GameFolder.started(ctx, dir, 9_000))
        GameFolder.ended(ctx, dir, 9_000, 20_999)
        assertEquals("9 21", GameFolder.started(ctx, dir, 30_000))
        assertNull(GameFolder.started(ctx, File("/g/B"), 30_000))
    }
}
