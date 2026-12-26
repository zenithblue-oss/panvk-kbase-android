package dev.zenithblue.panvklauncher

import dev.zenithblue.panvklauncher.ContainerCheck.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files

class ContainerCheckTest {
    init { englishTexts() }
    @get:Rule val tmp = TemporaryFolder()
    private val c get() = File(tmp.root, "container")
    private val drive = ".wine/drive_c"
    private val save = "$drive/users/xuser/Documents/game/save.dat"
    private val user = listOf(save, "$drive/Games/game.exe", "$drive/ProgramData/game/save.dat")
    private val app get() = ContainerFiles(c.canonicalFile)

    private fun put(path: String, text: String = "x") = File(c, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private val registry = "${ContainerCheck.REGISTRY_HEADER} Version 2\n"
    private fun state() = ContainerCheck.of(c).state

    /** A setup that was killed while Wine ran. */
    private fun halfMade() {
        ContentManager.deleteTree(c)
        for (f in listOf(ContainerCheck.STARTED, "container.json", ".wine/system.reg", "$drive/windows/system32/ntdll.dll",
            "$drive/windows/system32/kernel32.dll", "$drive/windows/system32/kernelbase.dll", "$drive/ProgramData/Microsoft/a",
            "$drive/Program Files/Internet Explorer/iexplore.exe", "$drive/users/xuser/AppData/Roaming/._Microsoft",
            "$drive/users/xuser/AppData/Local/Microsoft/a.dat",
            "$drive/users/xuser/AppData/Local/fex-emu/cache/a.bin", "$drive/users/xuser/Temp/a.tmp", "$drive/users/Public/Desktop/a.lnk")) put(f)
        put(".wine/system.reg", registry)
    }

    private fun complete() {
        halfMade()
        assertTrue(File(c, ContainerCheck.STARTED).renameTo(File(c, ContainerCheck.DONE)))
        assertEquals(State.READY, state())
        assertTrue(ContainerCheck.isReady(c))
    }

    @Test fun aUsedContainerIsDamagedAndNotUnused() {
        for (gone in listOf(".wine/system.reg", "$drive/windows/system32", ContainerCheck.DONE)) for (file in user + "") {
            complete()
            if (file.isNotEmpty()) put(file, "mine")
            ContentManager.deleteTree(File(c, gone))
            val r = ContainerCheck.of(c)
            assertEquals("$gone, $file", State.DAMAGED, r.state)
            assertEquals("$gone, $file", gone == ContainerCheck.DONE && file.isEmpty(), r.unfinished)
            if (!r.unfinished) assertTrue(r.message.text, File(gone).name in r.message.text && "Do not uninstall" in r.message.text)
            assertFalse(ContainerCheck.isReady(c))
            if (file.isNotEmpty()) assertEquals("mine", File(c, file).readText())
        }
    }

    @Test fun onlyFilesOfTheUserAreEnough() {
        for (file in user) {
            ContentManager.deleteTree(c)
            put(file)
            assertEquals(file, State.DAMAGED, state())
        }
    }

    @Test fun interruptedFirstSetupIsMadeAgainUnlessSomethingWasAdded() {
        assertEquals(State.UNUSED, state()) // no container
        c.mkdirs()
        assertEquals(State.UNUSED, state()) // ContainerDocumentsProvider makes the empty folder
        halfMade()
        assertEquals(State.UNUSED, state())
        for (file in user + listOf("game/game.exe", "save.dat", "users-from-10.0/xuser/save.dat", "$drive/save.dat", "$drive/Program Files/Game/game.exe",
            "$drive/users/xuser/AppData/Local/Game/save.dat", "$drive/users/other/save.dat")) {
            halfMade()
            put(file)
            assertEquals(file, State.DAMAGED, state())
        }
        halfMade()
        File(c, "$drive/Games").mkdirs() // the name is enough
        assertEquals(State.DAMAGED, state())
        // An older app version leaves no sign of a started setup, so system.reg can come from use.
        halfMade()
        File(c, ContainerCheck.STARTED).delete()
        assertEquals(State.DAMAGED, state())
    }

    /** Only these may setup() delete when a check fails before it makes them again, such as the one for free storage. */
    @Test fun onlyAnUnusedContainerOfAKilledSetupIsHalfMade() {
        assertFalse(ContainerCheck.isHalfMade(c)) // not there
        halfMade()
        assertTrue(ContainerCheck.isHalfMade(c))
        for (file in user + ContainerCheck.REPAIRING) {
            halfMade()
            put(file)
            assertFalse(file, ContainerCheck.isHalfMade(c))
        }
        halfMade()
        File(c, ContainerCheck.STARTED).delete()
        assertFalse(ContainerCheck.isHalfMade(c))
        complete()
        assertFalse(ContainerCheck.isHalfMade(c))
    }

    @Test fun aRenamedWineFolderIsTheUsers() {
        for (mark in listOf(true, false)) {
            halfMade()
            put(save, "mine")
            if (!mark) File(c, ContainerCheck.STARTED).delete()
            assertTrue(File(c, ".wine").renameTo(File(c, ".wine.old")))
            assertEquals(State.DAMAGED, state())
        }
        // What the first start of Wine leaves in the home folder is not.
        halfMade()
        for (f in listOf(".cache/fontconfig/a", ".config/a", ".local/share/a", ".fontconfig/a", ".deps-rev")) put(f)
        assertEquals(State.UNUSED, state())
    }

    @Test fun aMissingWineFolderIsNamed() {
        complete()
        assertTrue("Missing: " in ContainerCheck.of(c.also { put(".wine/system.reg", "") }).message.text)
        assertTrue(File(c, ".wine").renameTo(File(c, "my wine")))
        ContainerCheck.of(c).let { assertTrue(it.message.text, it.state == State.DAMAGED && "Not now" in it.message.text && "Do not uninstall" in it.message.text) }
        assertTrue(File(c, "my wine").renameTo(File(c, ".wine")))
        put(".wine/system.reg", registry)
        assertEquals(State.READY, state())
    }

    /** Left by a kill in ContainerManager.replaceText(). A new user must not get the damage dialog for it. */
    @Test fun aLeftTemporaryFileIsNotTheUsers() {
        val left = listOf("container.json.tmp", ".wine/system.reg.tmp")
        halfMade()
        for (f in left) put(f, "")
        assertEquals(State.UNUSED, state())
        ContentManager.deleteTree(c)
        put(left[0], "") // alone too
        assertEquals(State.UNUSED, state())
        complete()
        for (f in left) put(f, "cut off")
        assertEquals(State.READY, state())
    }

    /** Without the sign of a started setup .wine comes from use, also when only things are left that Wine writes too. */
    @Test fun anyWineFolderWithoutTheMarkIsUsed() {
        for (file in listOf(".wine/user.reg", "$drive/users/xuser/AppData/Roaming/Microsoft/Game/save.dat", "$drive/users/xuser/Temp/save.dat",
            "$drive/users/xuser/Desktop/game.lnk", "$drive/windows/save.dat", "$drive/Users/xuser/save.dat")) {
            ContentManager.deleteTree(c)
            put(file)
            assertEquals(file, State.DAMAGED, state())
        }
        // With the mark, a name in another case is not one that Wine made.
        halfMade()
        put("$drive/USERS/xuser/save.dat")
        assertEquals(State.DAMAGED, state())
    }

    /** What runExe() writes into the container before setup() would count as the user's. It needs Android, so this reads the source. */
    @Test fun runExeMakesTheContainerFirst() {
        val src = File("src/main/java/dev/zenithblue/panvklauncher/Containers.kt").readText()
        val body = src.substringAfter("fun runExe(").substringBefore("\n    }\n")
        val setup = body.indexOf("val why = preparePrefix(ctx, onLine)")
        assertTrue(setup >= 0 && body.indexOf("runExeHere(") > setup)
        for (later in listOf("\"container", "applyGamePrefs(", "swapDdraw(", "needsHlslFix(", "ensureFo4Registry(")) assertFalse(later, later in body)
    }

    /** An older version of PanPlay left no mark when its first setup was interrupted. */
    @Test fun anUnfinishedFirstSetupOfAnOlderVersionIsOffered() {
        halfMade()
        File(c, ContainerCheck.STARTED).delete()
        ContainerCheck.of(c).let { assertTrue(it.state == State.DAMAGED && it.unfinished && !it.tried && "Set up again" in it.message.text) }
        put(save)
        assertFalse(ContainerCheck.of(c).unfinished)
        halfMade()
        assertTrue(File(c, ContainerCheck.STARTED).renameTo(File(c, ContainerCheck.REPAIRING)))
        ContainerCheck.of(c).let { assertTrue(it.tried && !it.unfinished) }
    }

    @Test fun emptyWindowsFilesCountAsMissing() {
        complete()
        put(".wine/system.reg", "")
        assertEquals(State.DAMAGED, state())
        assertFalse(ContainerCheck.hasWindowsFiles(c))
        for (bad in listOf("WINE", "REGEDIT4\n\n", "\u0000".repeat(4096))) {
            put(".wine/system.reg", bad)
            assertEquals(bad.take(8), State.DAMAGED, state())
        }
        complete()
        for (f in File(c, "$drive/windows/system32").listFiles()!!) f.delete()
        assertEquals(State.DAMAGED, state())
        assertFalse(ContainerCheck.hasWindowsFiles(c))
    }

    @Test fun withoutTheDllsThatWineStartsWithAContainerIsDamaged() {
        for (dll in listOf("ntdll.dll", "kernel32.dll", "kernelbase.dll")) {
            val path = "$drive/windows/system32/$dll"
            complete() // whole
            put(path, "")
            ContainerCheck.of(c).let { assertTrue(dll, it.state == State.DAMAGED && !it.unfinished && "system32" in it.message.text) }
            File(c, path).delete()
            assertEquals(dll, State.DAMAGED, state())
            put("container.json", """{"updating":true}""")
            assertEquals(dll, State.READY, state())
            put("container.json", "{}")
            val upper = put("$drive/windows/system32/${dll.uppercase()}")
            assertEquals(dll, State.READY, state())
            assertTrue(upper.delete())
            Files.createSymbolicLink(File(c, path).toPath(), put("real.dll").canonicalFile.toPath())
            assertEquals(dll, State.READY, state())
            assertTrue(File(c, "real.dll").delete())
            assertEquals(dll, State.DAMAGED, state())
            halfMade()
            File(c, path).delete()
            assertEquals(dll, State.UNUSED, state())
        }
    }

    @Test fun notReadableIsNotMissing() {
        for (path in listOf(ContainerCheck.DONE, ".wine/system.reg", "$drive/windows/system32", "$drive/users", drive)) {
            halfMade()
            val f = File(c, path)
            ContentManager.deleteTree(f)
            Files.createSymbolicLink(f.toPath(), f.toPath()) // a loop: reading fails, for root too, and not with "no such file"
            assertEquals(path, State.UNREADABLE, state())
            assertFalse(path, ContainerCheck.isReady(c))
        }
    }

    @Test fun filesAppStaysInTheContainer() {
        complete()
        put(save, "my save")
        val photo = File(tmp.newFolder("Download"), "photo.jpg").apply { writeText("photo") }
        val dos = File(c, ".wine/dosdevices").apply { mkdirs() }
        Files.createSymbolicLink(File(dos, "d:").toPath(), photo.parentFile!!.toPath())
        Files.createSymbolicLink(File(dos, "c:").toPath(), File("../drive_c").toPath())
        val link = ".wine/dosdevices/d:"
        assertTrue(link in app.children(".wine/dosdevices").map { app.id(it) })
        for (id in listOf(link, "$link/photo.jpg", "../Download", "../Download/photo.jpg")) {
            assertThrows(id, SecurityException::class.java) { app.file(id) } // openDocument uses this
            assertThrows(id, SecurityException::class.java) { app.children(id) }
            assertThrows(id, SecurityException::class.java) { app.rename(id, "x") }
            assertThrows(id, SecurityException::class.java) { app.delete(id) }
        }
        assertThrows(SecurityException::class.java) { app.delete(".wine/dosdevices/c:") }
        assertThrows(SecurityException::class.java) { app.rename(".wine/dosdevices/c:", "x") }
        assertEquals("my save", app.file(save).readText())
        app.delete(".wine")
        assertFalse(File(c, ".wine").exists())
        assertEquals("photo", photo.readText())
    }

    @Test fun aNewDocumentTakesTheNextFreeName() {
        put("saves/a.b.dat", "old"); put("saves/plain", "old"); put("saves/.hidden", "old"); put("saves/dir.d/in.dat", "old")
        assertEquals("saves/a.b (1).dat", app.create("saves", "a.b.dat", false))
        assertEquals("saves/a.b (2).dat", app.create("saves", "a.b.dat", false))
        assertEquals("saves/plain (1)", app.create("saves", "plain", false))
        assertEquals("saves/.hidden (1)", app.create("saves", ".hidden", false))
        assertEquals("saves/dir.d (1)", app.create("saves", "dir.d", true))
        assertEquals("saves/dir (1).d", app.create("saves", "dir.d", false)) // a file, where a folder has the name
        assertEquals("saves/plain (2)", app.create("saves", "plain", true))
        assertEquals("new.dat", app.create("root", "../new.dat", false))
        for (f in listOf("a.b.dat", "plain", ".hidden", "dir.d/in.dat")) assertEquals("old", File(c, "saves/$f").readText())
        assertTrue(File(c, "saves/dir.d (1)").isDirectory && File(c, "saves/a.b (1).dat").length() == 0L)
    }

    @Test fun renameDoesNotOverwrite() {
        put("a.dat", "a"); put("b.dat", "b")
        assertThrows(FileNotFoundException::class.java) { app.rename("a.dat", "b.dat") }
        assertEquals("a", File(c, "a.dat").readText())
        assertEquals("b", File(c, "b.dat").readText())
        assertEquals("c.dat", app.rename("a.dat", "../c.dat"))
        assertEquals("a", File(c, "c.dat").readText())
    }
}
