package dev.zenithblue.panvklauncher

import dev.zenithblue.panvklauncher.ContainerCheck.State
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class ContainerRescueTest {
    init { englishTexts() }
    @get:Rule val tmp = TemporaryFolder()
    private val files get() = tmp.root
    private val c get() = File(files, "container")
    private val drive = ".wine/drive_c"
    private val save = "$drive/users/xuser/Documents/game/save.dat"
    private val game = "$drive/Games/game.exe"
    private val reg = ".wine/system.reg"
    private val proton get() = File(files, "proton")
    private val rename = ContainerRescue.rename
    private val notes = mutableListOf<String>()

    private class Killed : Error()

    private val shipped = ContentManager.SHIPPED_PROTON

    @After fun reset() { ContainerRescue.rename = rename; ContentManager.SHIPPED_PROTON = shipped }

    private fun put(path: String, text: String = "x") = File(files, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun wine(text: String) = "${ContainerCheck.REGISTRY_HEADER} Version 2\n$text"
    private fun text(path: String) = File(c, path).readText()
    private fun state() = ContainerCheck.of(c)

    /** The package, with the names it has besides the ones that matter, and the DLLs that Wine adds. */
    private fun unpack(dir: String) {
        for (f in listOf(reg, ".wine/user.reg", ".wine/userdef.reg", "$drive/windows/system32/ntdll.dll", "$drive/windows/new/new.dll",
            "$drive/windows/system32/kernel32.dll", "$drive/windows/system32/kernelbase.dll",
            "$drive/users/xuser/AppData/Roaming/._Microsoft", "$drive/ProgramData/Microsoft/a")) put("$dir/$f", if (f.endsWith(".reg")) wine("package") else "package")
    }

    /** What ContainerManager.setup() does, without Wine. */
    private fun setup(fix: Fix = Fix.NONE, wineWorks: Boolean = true, free: Long = Long.MAX_VALUE) {
        val made = ContainerCheck.isHalfMade(c)
        val found = state().state
        if (found == State.READY) return ContainerRescue.finish(files) { notes += it.text }
        check(found == State.UNUSED || (found == State.DAMAGED && fix != Fix.NONE)) { found }
        ContainerRescue.spaceProblem(free, found == State.DAMAGED && fix == Fix.REPAIR, proton, c)?.let { why ->
            if ((made || ContainerRescue.isPending(files)) && state().state == State.UNUSED) ContentManager.deleteTree(c)
            runCatching { ContainerRescue.putBack(files) }
            throw why
        }
        if (found == State.DAMAGED && fix == Fix.REPAIR) {
            ContainerRescue.startRepair(c)
            unpack("staging")
            ContainerRescue.removeEmptyDlls(c)
            ContainerRescue.fill(File(files, "staging"), c)
            if (!wineWorks) return
            ContainerRescue.repaired(c)
        } else {
            if (found == State.DAMAGED) ContainerRescue.putAside(files)
            ContentManager.deleteTree(c)
            put("container/${ContainerCheck.STARTED}")
            unpack("container")
            if (!wineWorks) return
            assertTrue(File(c, ContainerCheck.STARTED).renameTo(File(c, ContainerCheck.DONE)))
        }
        ContainerRescue.finish(files) { notes += it.text }
    }

    private fun usedContainer(damage: String) {
        ContainerRescue.rename = rename
        for (f in files.listFiles()!!) ContentManager.deleteTree(f)
        notes.clear()
        setup()
        put("container/$save", "my save"); put("container/$game", "my game"); put("container/.wine/user.reg", wine("my settings"))
        put("container/$drive/windows/system32/ntdll.dll", "mine")
        assertTrue(ContainerRescue.isReady(files) && !ContainerRescue.needsUser(files))
        if (damage == reg) put("container/$reg", "") else ContentManager.deleteTree(File(c, damage))
        assertTrue(!ContainerRescue.isReady(files) && ContainerRescue.needsUser(files))
    }

    @Test fun repairAddsOnlyWhatIsMissing() {
        for (damage in listOf(reg, "$drive/windows/system32", ContainerCheck.DONE)) {
            usedContainer(damage)
            val outside = put("Download/photo.jpg", "photo")
            val link = File(c, "$drive/windows/new").apply { ContentManager.deleteTree(this) }
            Files.createSymbolicLink(link.toPath(), outside.parentFile!!.toPath())
            setup(Fix.REPAIR)
            assertTrue(damage, ContainerRescue.isReady(files))
            assertEquals(listOf("my save", "my game", wine("my settings")), listOf(save, game, ".wine/user.reg").map { text(it) })
            assertEquals(if (damage == "$drive/windows/system32") "package" else "mine", text("$drive/windows/system32/ntdll.dll"))
            assertEquals(wine("package"), text(reg))
            assertEquals(wine("my settings"), text(".user.reg.before-repair"))
            assertEquals(listOf("photo.jpg"), outside.parentFile!!.list()!!.toList()) // not filled through the link
            assertTrue(notes.isEmpty() && ContainerRescue.old(files).isEmpty())
        }
    }

    private fun tree() = files.walkTopDown().associate { it.path to if (it.isFile) it.readText() else "" }

    private fun oneByteTooLittle(space: Long, fix: Fix = Fix.NONE) {
        val e = assertThrows(IOException::class.java) { setup(fix, free = space - 1) }
        assertEquals(ContainerRescue.noSpace(space).message, e.message)
    }

    @Test fun fullStorageStopsARepairAndNewWindowsFilesBeforeTheyStart() {
        for (damage in listOf(reg, "$drive/windows/system32", ContainerCheck.DONE)) for (fix in listOf(Fix.REPAIR, Fix.RENEW)) {
            usedContainer(damage)
            put("proton/prefixPack.txz", "pack")
            val space = if (fix == Fix.REPAIR) ContainerRescue.repairSpace(proton, c) else ContainerRescue.SPACE
            val before = tree()
            oneByteTooLittle(space, fix)
            assertEquals("$damage, $fix", before, tree())
            setup(fix, free = space)
            assertTrue("$damage, $fix", ContainerRescue.isReady(files))
            assertEquals("$damage, $fix", "my save", text(save))
        }
    }

    @Test fun fullStorageStopsAFirstSetupAndFreesWhatAKilledOneLeft() {
        oneByteTooLittle(ContainerRescue.SPACE)
        assertFalse(c.exists())
        setup(wineWorks = false)
        oneByteTooLittle(ContainerRescue.SPACE)
        assertFalse(c.exists())
        setup(free = ContainerRescue.SPACE)
        assertTrue(ContainerRescue.isReady(files))
    }

    @Test fun fullStorageWhileNewWindowsFilesAreNotFinished() {
        usedContainer(reg)
        val before = tree()
        setup(Fix.RENEW, wineWorks = false)
        oneByteTooLittle(ContainerRescue.SPACE)
        assertEquals(before, tree()) // the container with the saves is back in its place
        setup(Fix.RENEW, wineWorks = false)
        assertTrue(File(c, ContainerCheck.STARTED).renameTo(File(c, ContainerCheck.DONE)))
        assertTrue(ContainerRescue.isPending(files) && state().state == State.READY)
        setup(free = 0) // only renames are left
        checkRenewed("full storage")
    }

    /** The tests above use a copy of the steps of ContainerManager.setup(), so this checks their order in the real one. */
    @Test fun setupChecksTheStorageBeforeItChangesAnything() {
        val body = File("src/main/java/dev/zenithblue/panvklauncher/Containers.kt").readText().substringAfter("var made = ContainerCheck.isHalfMade(dir)")
        val check = body.indexOf("ContainerRescue.spaceProblem(ctx.filesDir.usableSpace, damaged && fix == Fix.REPAIR, wine.dir, dir)")
        assertTrue(check >= 0)
        for (later in listOf("ContainerRescue.startRepair(dir)", "ContainerRescue.putAside(ctx.filesDir)", "if (dir.exists())", "dir.mkdirs()", "made = true"))
            assertTrue(later, body.indexOf(later) > check)
    }

    /** Wine writes the stamp before the files. If one is left, a repair without kernel32.dll in system32 fails every time. */
    @Test fun everyRepairMakesWineWriteItsFilesAgain() {
        usedContainer("$drive/windows/system32")
        repeat(2) {
            put("container/.wine/.update-timestamp", "1")
            setup(Fix.REPAIR, wineWorks = false)
            assertFalse(File(c, ".wine/.update-timestamp").exists())
        }
        ContentManager.deleteTree(File(c, "$drive/windows/system32"))
        assertTrue("your saves are kept" in state().message.text)
    }

    @Test fun aRepairWithoutTheDllsThatWineStartsWithIsNotFinished() {
        val dll = File(c, "$drive/windows/system32/kernel32.dll")
        usedContainer(ContainerCheck.DONE)
        assertTrue(dll.delete())
        Files.createSymbolicLink(dll.toPath(), File(files, "gone.dll").toPath()) // nothing replaces a broken link
        assertThrows(IOException::class.java) { setup(Fix.REPAIR) }
        assertTrue(state().state == State.DAMAGED && state().tried) // so the dialog also offers new Windows files
        assertTrue(dll.delete())
        setup(Fix.REPAIR)
        assertTrue(ContainerRescue.isReady(files))
    }

    @Test fun onlyARepairThatStartsDeletesTheStampOfWine() {
        val stamp = ".wine/.update-timestamp"
        usedContainer("$drive/windows/system32")
        put("container/$stamp", "1")
        assertThrows(IllegalStateException::class.java) { setup() } // the user has not answered yet
        oneByteTooLittle(ContainerRescue.repairSpace(proton, c), Fix.REPAIR)
        assertEquals("1", text(stamp))
        setup(Fix.REPAIR)
        put("container/$stamp", "2")
        for (fix in Fix.values()) setup(fix) // finished
        assertEquals("2", text(stamp))
        assertEquals(listOf("my save", "my game", wine("my settings")), listOf(save, game, ".wine/user.reg").map { text(it) })
    }

    @Test fun aFailedRepairStaysUsedAndKeepsTheFirstCopy() {
        usedContainer(reg)
        assertFalse(state().tried)
        setup(Fix.REPAIR, wineWorks = false)
        assertTrue(state().tried && state().state == State.DAMAGED && File(c, ContainerCheck.REPAIRING).isFile)
        put("container/.wine/user.reg", "changed by Wine")
        setup(Fix.REPAIR, wineWorks = false)
        assertEquals(wine("my settings"), text(".user.reg.before-repair"))
        assertThrows(IllegalStateException::class.java) { setup() } // never without the user
        setup(Fix.REPAIR)
        assertTrue(ContainerRescue.isReady(files) && !File(c, ContainerCheck.REPAIRING).exists())
        assertEquals("my save", text(save))
    }

    /** Also a first setup that was interrupted after the user had put something into it. */
    @Test fun aHalfMadeContainerWithUserFilesCanBeRepaired() {
        setup(wineWorks = false)
        put("container/$game", "my game")
        setup(Fix.REPAIR)
        assertTrue(ContainerRescue.isReady(files) && !File(c, ContainerCheck.STARTED).exists())
        assertEquals("my game", text(game))
    }

    @Test fun setUpAgainDeletesNothing() {
        setup(wineWorks = false)
        File(c, ContainerCheck.STARTED).delete() // as an older version of PanPlay left it
        put("container/$drive/users/xuser/Temp/save.dat", "not recognized")
        assertTrue(state().unfinished)
        assertThrows(IllegalStateException::class.java) { setup() }
        setup(Fix.REPAIR)
        assertTrue(ContainerRescue.isReady(files))
        assertEquals("not recognized", text("$drive/users/xuser/Temp/save.dat"))
    }

    @Test fun newWindowsFilesTakeTheSavesAlong() {
        usedContainer(reg)
        setup(Fix.RENEW)
        checkRenewed("first")
        assertEquals(listOf("old-1"), ContainerRescue.old(files).map { it.name })
        assertTrue("old-1" in notes.single() && "came along" in notes.single())
        put("container/$reg", "")
        put("container/old-saves/a", "mine")
        setup(Fix.RENEW)
        assertEquals("my save", text(save))
        assertEquals(listOf("old-1", "old-2"), ContainerRescue.old(files).map { it.name })
        assertEquals("mine", File(ContainerRescue.old(files)[1], "old-saves/a").readText())
        assertThrows(IllegalArgumentException::class.java) { ContainerRescue.deleteOld(files, File(c, "old-saves")) }
        for (f in ContainerRescue.old(files)) ContainerRescue.deleteOld(files, f)
        assertEquals("my save", text(save))
    }

    private fun checkRenewed(msg: String) {
        assertTrue(msg, ContainerRescue.isReady(files))
        assertEquals(msg, "my save", text(save))
        assertEquals(msg, wine("package"), text(".wine/user.reg"))
        assertEquals(msg, "my game", ContainerRescue.old(files).single { File(it, game).isFile }.let { File(it, game).readText() })
        assertEquals(msg, 1, Files.walk(files.toPath()).use { s -> s.filter { it.fileName.toString() == "save.dat" }.count() }.toInt())
    }

    /** ProtonPrefix.moveOwnUsers() can put such a folder into a container whose setup was interrupted. */
    @Test fun movedUsersFoldersAreNeverDeletedAndComeAlong() {
        val own = "${ProtonPrefix.USERS_FROM}10.0-4/xuser/own.dat"
        setup(wineWorks = false)
        assertEquals(State.UNUSED, state().state)
        put("containers/10.0-4/$drive/users/xuser/own.dat", "own")
        ProtonPrefix.moveOwnUsers(files, File(files, "containers/10.0-4"))
        assertThrows(IllegalStateException::class.java) { setup() } // never made again without the user
        assertEquals("own", text(own))

        usedContainer(reg)
        put("container/$own", "own")
        setup(Fix.RENEW)
        checkRenewed("with a moved users folder")
        assertEquals("own", text(own))
    }

    @Test fun aKillAfterAnyRenameLosesNothingAndGoesOn() {
        for (step in 1..4) for (again in 1..4) {
            usedContainer(reg)
            var fix = Fix.RENEW // only the first time, after that the app goes on by itself
            for (at in listOf(step, again)) {
                var n = 0
                ContainerRescue.rename = { from, to -> rename(from, to); if (++n == at) throw Killed() }
                try { setup(fix) } catch (_: Killed) {}
                fix = Fix.NONE
                ContainerRescue.rename = rename
            }
            if (!ContainerRescue.isReady(files)) setup()
            checkRenewed("killed at $step, then at $again")
        }
    }

    @Test fun aKillWhileTheNewContainerIsMadeGoesOn() {
        usedContainer(reg)
        repeat(2) { setup(if (it == 0) Fix.RENEW else Fix.NONE, wineWorks = false) }
        assertTrue(ContainerRescue.isPending(files) && ContainerRescue.needsUser(files))
        setup()
        checkRenewed("after two kills")
    }

    /** The new container gets a save while it is not finished, and the user chooses the repair for it. */
    @Test fun aSaveInTheUnfinishedNewContainerIsReported() {
        usedContainer(reg)
        setup(Fix.RENEW, wineWorks = false)
        put("container/$drive/users/xuser/Documents/other.dat", "other")
        setup(Fix.REPAIR)
        checkRenewed("repaired while pending")
        assertTrue("files of its own" in notes.single())
        val old = ContainerRescue.old(files).single()
        assertTrue(ContainerRescue.hasOwnUserFiles(old))
        assertEquals("other", File(old, "$drive/users.new-1/xuser/Documents/other.dat").readText())
    }

    @Test fun aFailedSetupPutsTheContainerBack() {
        usedContainer(reg)
        ContainerRescue.putAside(files)
        val aside = File(files, "container.old-1")
        put("container/${ContainerCheck.STARTED}")
        assertThrows(java.io.IOException::class.java) { ContainerRescue.putBack(files) } // never over another one
        assertEquals("my save", File(aside, save).readText())
        ContentManager.deleteTree(c)
        c.mkdirs() // the Files app makes the empty folder
        ContainerRescue.putBack(files)
        assertEquals("my save", text(save))
        assertTrue(!ContainerRescue.isPending(files) && state().state == State.DAMAGED)
        assertThrows(NoSuchElementException::class.java) { ContainerRescue.putBack(files) }
    }

    /** "Make new Windows files", a kill, and then a run that fails: ContainerManager.setup() deletes what is half made and puts back. */
    @Test fun aRunThatFailsAfterAKillPutsTheContainerBack() {
        usedContainer(reg)
        setup(Fix.RENEW, wineWorks = false)
        assertEquals(State.UNUSED, state().state) // only then it may be deleted
        ContentManager.deleteTree(c)
        ContainerRescue.putBack(files)
        assertEquals("my save", text(save))
        assertEquals(State.DAMAGED, state().state)
        setup(Fix.RENEW)
        checkRenewed("after it was put back")
    }

    @Test fun theNewestContainerIsPutBack() {
        for (n in listOf("container.old-2", "container.old-10")) put("$n/a", n)
        put("container/a", "newest")
        ContainerRescue.putAside(files) // number 1 is free, but would count as the oldest
        ContainerRescue.putBack(files)
        assertEquals("newest", text("a"))
    }

    @Test fun emptyDllsAndUnreadableRegistryFilesAreReplaced() {
        usedContainer(ContainerCheck.DONE)
        val dll = "$drive/windows/system32/ntdll.dll"
        put("container/$dll", ""); put("container/$drive/windows/system32/empty.txt", "")
        put("container/.wine/user.reg", "cut off"); put("container/$drive/Games/user.reg", "REGEDIT4")
        put("container/.user.reg.before-repair", "good copy")
        setup(Fix.REPAIR)
        assertEquals("package", text(dll))
        assertEquals(wine("package"), text(".wine/user.reg"))
        assertEquals("good copy", text(".user.reg.before-repair"))
        assertEquals("REGEDIT4", text("$drive/Games/user.reg"))
        assertTrue(File(c, "$drive/windows/system32/empty.txt").isFile)
    }

    @Test fun aHalfRepairedContainerIsNotReady() {
        usedContainer(reg)
        setup(Fix.REPAIR, wineWorks = false)
        put("container/${ContainerCheck.DONE}")
        ContainerRescue.startRepair(c)
        assertFalse(ContainerRescue.isReady(files))
    }

    @Test fun aRepairNeedsSpaceOnlyForWhatIsMissing() {
        put("proton/lib/wine/aarch64-windows/a.dll", "12345"); put("proton/lib/wine/i386-windows/b.dll", "123"); put("proton/prefixPack.txz", "1")
        val proton = File(files, "proton")
        val all = ContainerRescue.repairSpace(proton, c)
        put("container/$drive/windows/system32/a.dll", "12345"); put("container/$drive/windows/syswow64/b.dll", "")
        assertEquals(5L, all - ContainerRescue.repairSpace(proton, c)) // the empty one counts as missing
        assertTrue("1.2 GB" in ContainerRescue.noSpace(ContainerRescue.SPACE).text && "0.4 GB" in ContainerRescue.noSpace(320_000_000L).text)
    }

    @Test fun theContainerStaysWithItsProton() {
        fun proton(version: String, complete: Boolean = true): InstalledContent {
            for (f in listOf("bin/wine", "bin/wineserver").take(if (complete) 2 else 1)) put("contents/Proton/$version/$f")
            put("contents/Proton/$version/profile.json", "{}")
            return InstalledContent("Proton", version, "", File(files, "contents/Proton/$version"))
        }
        val ours = proton(ContentManager.CATALOG.first { it.type == "Proton" }.versionName)
        // "x", what put() writes, is our build here. Another version of ours was used before and is gone.
        ContentManager.SHIPPED_PROTON = setOf("1.0-gone", ours.versionName).associateWith { setOf(ContentManager.sha256(File(ours.dir, "bin/wineserver"))!!) }
        fun json(version: String) = JSONObject().put("wine", File(files, "contents/Proton/$version").path)
        val own = proton("10.0-custom")
        val all = listOf(own, ours)
        assertEquals(own, ContainerManager.protonAfter(json("10.0-custom"), all))
        assertEquals(ours, ContainerManager.protonAfter(JSONObject(), all))
        assertEquals(ours, ContainerManager.protonAfter(json(ours.versionName), all))
        assertEquals(ours, ContainerManager.protonAfter(json("1.0-gone"), all))
        assertEquals(null, ContainerManager.protonAfter(json("10.0-custom"), listOf(ours)))
        // The user already agreed to ours in place of a missing one.
        assertEquals(ours, ContainerManager.protonAfter(json(ours.versionName).put("use_Proton", "9.0-half"), all))
        assertEquals(null, ContainerManager.protonAfter(json("9.0-half"), all + proton("9.0-half", complete = false)))
        assertEquals(null, ContainerManager.protonAfter(json(ours.versionName), listOf(own)))
        assertEquals(own, ContainerManager.protonAfter(JSONObject(), listOf(own)))
        assertTrue("10.0-custom" in ContainerRescue.protonMissing("10.0-custom", ours.versionName).text)

        // After a kill the name is in the container that was put aside last.
        put("container/container.json", json("10.0-custom").toString())
        ContainerRescue.putAside(files)
        val old = ContainerRescue.settings(files).map { ContainerManager.readJson(it) }.first { it.has("wine") }
        assertEquals(own, ContainerManager.protonAfter(old, all))
    }

    @Test fun aFileIsReplacedAsAWholeOrNotAtAll() {
        val f = put("container/$reg", wine("old"))
        ContainerManager.replaceText(f, wine("\u00e9"), Charsets.ISO_8859_1)
        assertEquals(wine("\u00e9"), f.readText(Charsets.ISO_8859_1))
        val tmp = File(f.path + ".tmp")
        assertFalse(tmp.exists())
        put("container/$reg.tmp/in/the.way") // the temporary file cannot be written
        assertThrows(java.io.IOException::class.java) { ContainerManager.replaceText(f, "new") }
        assertEquals(wine("\u00e9"), f.readText(Charsets.ISO_8859_1))
        val dir = put("container/dir/a").parentFile!! // cannot be renamed over
        assertThrows(java.io.IOException::class.java) { ContainerManager.replaceText(dir, "new") }
        assertEquals(listOf("a"), dir.list()!!.toList())
        assertFalse(File(dir.path + ".tmp").exists())
    }

    /** Files that came into the unfinished new container meanwhile are neither lost nor mixed with the first ones. */
    @Test fun twoOldContainersWithUserFiles() {
        usedContainer(reg)
        setup(Fix.RENEW, wineWorks = false)
        put("container/$drive/users/xuser/Documents/other.dat", "other")
        setup(Fix.RENEW)
        checkRenewed("two old ones")
        assertEquals(2, notes.size)
        assertEquals(1, notes.count { "files of its own" in it })
        val other = ContainerRescue.old(files).single { ContainerRescue.hasOwnUserFiles(it) }
        assertEquals("other", File(other, "$drive/users/xuser/Documents/other.dat").readText())
    }

    @Test fun winesOutputTellsAHalfMadePrefix() {
        fun log(vararg lines: String) = BootLog().apply { lines.forEach { add(it) } }
        assertFalse(log("wine: created the configuration directory").let { it.late || it.writeError })
        assertTrue(log("0024:err:environ:init_peb boot event wait timed out", "exit=0").late)
        assertTrue(log("err:setupapi:install_fake_dll failed to write to a.dll", "exit=0").writeError)
    }

    /** The preference "note" as PanPlay 1.4.0 wrote it: one or more finished sentences. */
    @Test fun storedNotes() {
        val old = "PanPlay has made new Windows files. Your saves and settings in Documents and AppData came along.\n\nThe folder \"old-1\" of the Wine container holds what stayed behind."
        assertEquals("unchanged", old, OldContainerNote.shown(old))
        val note = ContainerRescue.Note("old-2", taken = false, own = true)
        val both = OldContainerNote.joined(old, note)
        assertEquals("$old\n\n${note.text}", OldContainerNote.shown(both))
        assertEquals("after a kill the same comes again", both, OldContainerNote.joined(both, note))
        assertEquals(note.text, OldContainerNote.shown("""["{\"name\":\"old-2\",\"taken\":false,\"own\":true}"]"""))
    }

    /** PanPlay 1.4.0 was killed between the sentence and the last rename: this version finishes the same old container and tells it once. */
    @Test fun aNoteThatIsThereAsASentenceComesOnce() {
        val left = "The folder \"old-1\" of the Wine container holds what stayed behind: games and programs on C: with the saves in their own folders, saves in " +
            "ProgramData, and registry settings.\n\n"
        val look = "In Settings you can open the container in the file manager, or delete this folder."
        val own = "\"old-1\" also has files of its own in Documents or AppData, on its C: drive in \"users\" or \"users.new\" with a number. " +
            "They were not mixed with the ones in use.\n\n"
        for (taken in listOf(true, false)) for (hasOwn in listOf(true, false)) {
            val old = "PanPlay has made new Windows files. " + (if (taken) "Your saves and settings in Documents and AppData came along." else "") + "\n\n" +
                left + (if (hasOwn) own else "") + look
            assertEquals(old, OldContainerNote.shown(OldContainerNote.joined(old, ContainerRescue.Note("old-1", taken, hasOwn))))
            assertEquals(old, OldContainerNote.shown(OldContainerNote.joined("An older one.\n\n$old", ContainerRescue.Note("old-1", taken, hasOwn))).substringAfter("one.\n\n"))
            val next = ContainerRescue.Note("old-10", taken, hasOwn)
            assertEquals("another one is told", "$old\n\n${next.text}", OldContainerNote.shown(OldContainerNote.joined(old, next)))
        }
    }
}
