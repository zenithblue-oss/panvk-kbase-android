package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.Comparator

class ProtonUpdateTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()

    private val panplay = ContentManager.PANPLAY
    private val oldV = "11.0-2-arm64ec"
    private val newV = "11.0-3-arm64ec"
    private val files get() = tmp.root
    private val cj get() = File(files, "container/container.json")
    private val staging get() = File(files, "staging")
    private fun list() = ContentManager.list(files)
    private fun versions() = list().map { it.versionName }.toSet()
    private fun json() = JSONObject(cj.readText())

    private val shipped = ContentManager.SHIPPED_PROTON

    @Before fun newProcess() {
        ContentManager.stagingClean = false
        ContentManager.SHIPPED_PROTON = listOf(oldV, newV).associateWith { v ->
            val f = tmp.newFile().apply { writeText("panplay $v") }
            setOf(ContentManager.sha256(f)!!).also { f.delete() }
        }
    }

    @After fun reset() { ContentManager.SHIPPED_PROTON = shipped }

    /** Same layout as the real package: bin/wine is a link into lib/, so it works until lib/ is nearly gone. */
    private fun proton(version: String, by: String = "panplay"): InstalledContent {
        val dir = File(files, "contents/Proton/$version")
        for (f in listOf("bin/wineserver", "lib/wine/aarch64-unix/wine", "lib/wine/aarch64-unix/ntdll.so",
            "lib/wine/i386-windows/ntdll.dll", "share/wine/wine.inf", "prefixPack.txz"))
            File(dir, f).apply { parentFile!!.mkdirs(); writeText("$by $version") }
        File(dir, "share/wine/wine.inf").setLastModified(1_100_000_000_000) // stamp() has whole seconds: a second install could be one later
        Files.deleteIfExists(File(dir, "bin/wine").toPath())
        Files.createSymbolicLink(File(dir, "bin/wine").toPath(), File("../lib/wine/aarch64-unix/wine").toPath())
        File(dir, "profile.json").writeText("""{"type":"Proton","versionName":"$version","files":[]}""")
        return InstalledContent("Proton", version, "", dir)
    }

    private fun breakIt(c: InstalledContent) { File(c.dir, "bin/wineserver").delete() }

    private fun container(proton: File, use: String? = null) {
        cj.parentFile!!.mkdirs()
        cj.writeText(JSONObject().put("wine", proton.path).put("fex", "x").apply { if (use != null) put("use_Proton", use) }.toString())
        stamp()
    }

    /** Like wineboot: the time of the wine.inf that the prefix was made for. */
    private fun stamp() {
        val inf = File(json().getString("wine"), "share/wine/wine.inf")
        File(files, "container/.wine").mkdirs()
        File(files, "container/.wine/.update-timestamp").writeText("${inf.lastModified() / 1000}\n")
    }

    private fun switch(confirmed: Boolean = false, free: Long = Long.MAX_VALUE, update: () -> Boolean) =
        ContainerManager.switchProton(cj, list(), use(), confirmed, free) { update().also { if (it) stamp() } }

    /** What a start without a choice uses: the Proton that the prefix belongs to. */
    private fun use() = ContainerManager.originalUse(try { json() } catch (_: Exception) { JSONObject() }, list())
    private fun pending() = ContainerManager.updatePending(json(), list(), use(), File(files, "container/.wine"))
    private fun failed() = ContainerManager.updateFailed(json(), list(), use())

    @Test fun halfDeletedProtonIsNeverChosen() {
        val new = proton(newV)
        val old = proton(oldV)
        val order = Files.walk(old.dir.toPath()).use { s -> s.sorted(Comparator.reverseOrder()).toArray().size }
        ContentManager.deleteTree(old.dir)
        for (n in 0..order) { // killed after n deleted files, in the order of deleteTree
            proton(oldV)
            Files.walk(old.dir.toPath()).use { s -> s.sorted(Comparator.reverseOrder()).limit(n.toLong()).forEach { Files.delete(it) } }
            container(old.dir)
            assertNull(switch { true })
            assertEquals("after $n deletions", new.dir.path, json().getString("wine"))
            ContentManager.deleteTree(old.dir)
        }
    }

    /** Runs the first [steps] steps of the update, as if the app was killed after them. */
    private fun updateUntil(steps: Int) {
        if (steps >= 1) proton(newV)
        if (steps >= 2) try { switch { throw InterruptedException("killed") } } catch (_: InterruptedException) {}
        if (steps >= 3) switch { true }
        if (steps >= 4) { // renamed, not yet deleted
            staging.mkdirs()
            assertTrue(File(files, "contents/Proton/$oldV").renameTo(File(staging, "del_1")))
        }
    }

    @Test fun updateFinishesAfterAKillAtEveryStep() {
        for (steps in 0..4) {
            ContentManager.deleteTree(File(files, "contents"))
            container(proton(oldV).dir)
            updateUntil(steps)

            ContentManager.stagingClean = false // the next start: same calls, in the same order
            ContentManager.staging(files)
            if (newV !in versions()) proton(newV)
            var updates = 0
            assertNull(switch { updates++; true })
            val new = ContentManager.protonFor(panplay, list())!!
            ContainerManager.obsoleteProtons(json(), list()).forEach { assertTrue(ContentManager.delete(files, it)) }

            val msg = "killed after step $steps"
            assertEquals(msg, new.dir.path, json().getString("wine"))
            assertEquals(msg, panplay, json().getString("use_Proton"))
            assertEquals(msg, "x", json().getString("fex"))
            assertFalse(msg, json().has("updating"))
            assertEquals(msg, if (steps < 3) 1 else 0, updates)
            assertEquals(msg, setOf(newV), versions())
            assertTrue(msg, staging.list().isNullOrEmpty())
        }
    }

    /** After "Make new Windows files" and a kill, files/container has no container.json, or that of the unfinished container. */
    @Test fun noProtonIsDeletedWhileNewWindowsFilesArePending() {
        val old = proton(oldV)
        container(old.dir, oldV)
        proton(newV)
        ContainerRescue.putAside(files)
        assertFalse(ContainerManager.deleteObsolete(files))
        assertEquals(setOf(oldV, newV), versions())
        cj.parentFile!!.mkdirs()
        cj.writeText(JSONObject().put("wine", File(files, "contents/Proton/$newV").path).toString())
        assertFalse(ContainerManager.deleteObsolete(files))
        assertEquals(setOf(oldV, newV), versions())

        ContentManager.deleteTree(cj.parentFile!!)
        ContainerRescue.putBack(files)
        container(File(files, "contents/Proton/$newV"), panplay)
        assertTrue(ContainerManager.deleteObsolete(files))
        assertEquals(setOf(newV), versions())
    }

    @Test fun whichSetupCountsAsFailed() {
        fun failed(files: Boolean = true, done: Boolean = false, repair: Boolean = false, pending: Boolean = false, wineFailed: Boolean = false) =
            ContainerManager.setupFailed(files, done, repair, pending, wineFailed)
        assertTrue("no Windows files", failed(files = false))
        assertTrue("unfinished repair", failed(repair = true))
        assertTrue("new Windows files for old saves, Wine does not work", failed(pending = true, wineFailed = true))
        assertFalse("the same, but only too slow: the question comes at a later start", failed(pending = true))
        assertFalse("first setup: the question comes at a later start", failed(wineFailed = true))
        assertFalse(failed(done = true, repair = true, pending = true))
    }

    @Test fun failedPrefixUpdateIsRepeatedAndKeepsTheOldProton() {
        assertTrue(BootLog.isWriteError("0024:err:setupapi:install_fake_dll failed to write to L\"C:\\\\windows\\\\system32\\\\ntdll.dll\" (error=112)"))
        container(proton(oldV).dir)
        proton(newV)
        assertNull(switch { false })
        assertTrue(json().has("updating"))
        assertTrue(ContainerManager.obsoleteProtons(json(), list()).isEmpty())
        var again = false
        assertNull(switch(confirmed = true) { again = true; true })
        assertTrue(again)
        assertFalse(json().has("updating"))
        assertEquals(listOf(oldV), ContainerManager.obsoleteProtons(json(), list()).map { it.versionName })
    }

    /** Setup and update use the same test: Wine's exit code is 0 in both of these cases. */
    @Test fun winesOutputTellsAHalfMadePrefix() {
        fun log(vararg lines: String) = BootLog().apply { lines.forEach { add(it) } }
        assertFalse(log("wine: created the configuration directory").let { it.late || it.writeError })
        assertTrue(log("0024:err:environ:init_peb boot event wait timed out", "exit=0").late)
        val full = log("err:setupapi:install_fake_dll failed to write to C:\\windows\\system32\\a.dll", "exit=0")
        assertFalse(ContainerManager.updateDone(0, true, full.writeError, false, false))
    }

    /** The exact version of ours that the original prefix runs needs no second prefix, until a newer one is there. */
    @Test fun exactVersionOfOursUsesTheOriginalPrefix() {
        val old = proton(oldV)
        val own = proton("10.0-custom", "me")
        container(old.dir, panplay)
        fun separate(use: String) = ContainerManager.isSeparate(use, use(), json().getString("wine"), list(), exists = false)
        fun withFiles(use: String) = ContainerManager.isSeparate(use, use(), json().getString("wine"), list(), exists = true)
        assertFalse(separate(panplay) || separate(oldV))
        assertTrue(separate(own.versionName))
        assertTrue(withFiles(oldV)) // it has Windows files already: a game never goes from them to others by itself
        assertFalse(withFiles(panplay))
        proton(newV)
        assertTrue(separate(oldV)) // the original prefix goes on to the new one
        container(own.dir)
        assertFalse(separate(own.versionName))
        assertTrue(separate(panplay) && separate(newV))
        val texts = ComponentChoice.options("Proton", true, "", emptyMap(), list(), ::separate).toMap()
        assertTrue("separate Windows files" in texts.getValue(newV) && "separate Windows files" !in texts.getValue(own.versionName))
    }

    @Test fun theNoticeTellsWhereTheEarlierWindowsFilesAre() {
        assertTrue("\"PanPlay build\"" in ContainerManager.noticeText(oldV, panplay).text)
        for ((use, original) in listOf("10.0-custom" to panplay, panplay to "10.0-custom", oldV to "10.0-custom"))
            assertFalse(use, "PanPlay build" in ContainerManager.noticeText(use, original).text)
    }

    /** An extra prefix of PanPlay's Proton is updated only at its next start. Until then it needs the old one. */
    @Test fun theProtonOfAnExtraPrefixIsKept() {
        val old = proton(oldV)
        container(proton(newV).dir, panplay)
        val extra = JSONObject().put("use_Proton", panplay).put("wine", old.dir.path)
        assertEquals(listOf(oldV), ContainerManager.versionsOf(extra))
        assertEquals(listOf(oldV), ContainerManager.obsoleteProtons(json(), list()).map { it.versionName })
        assertTrue(ContainerManager.obsoleteProtons(json(), list(), ContainerManager.versionsOf(extra).toSet()).isEmpty())
        assertTrue(ContainerManager.versionsOf(JSONObject()).isEmpty())
    }

    /** What the next start does after an update that was killed, failed or hung. */
    @Test fun onlyAKilledUpdateRunsAgainWithoutAsking() {
        fun done(code: Int = 0, writeError: Boolean = false, hung: Boolean = false, stale: Boolean = false) =
            ContainerManager.updateDone(code, true, writeError, hung, stale)
        assertTrue(done())
        val ends = mapOf<String, () -> Boolean>(
            "killed" to { throw InterruptedException() },
            "failed" to { done(code = 1) },
            "full storage" to { done(writeError = true) },
            "no stamp" to { done(stale = true) },
            "hung" to { done(hung = true) })
        for ((name, end) in ends) {
            ContentManager.deleteTree(File(files, "contents"))
            container(proton(oldV).dir)
            val new = proton(newV)
            File(new.dir, "share/wine/wine.inf").setLastModified(1_000_000_000_000)
            assertTrue(name, pending())
            try { switch(update = end) } catch (_: InterruptedException) {}
            assertEquals(name, name != "killed", failed())

            var updates = 0
            if (name != "killed") {
                // The start that failed must not let Wine try it again inside the game, and the screen must ask.
                assertFalse(name, ContainerManager.prefixStale(File(files, "container/.wine"), new.dir))
                File(files, "container/.wine/.update-timestamp").delete() // as if it could not be written
                assertNull(name, switch { updates++; true }) // start anyway
                assertEquals(name, 0, updates)
                assertTrue(name, json().has("updating"))
                assertTrue(name, ContainerManager.obsoleteProtons(json(), list()).isEmpty())
                assertFalse(name, ContainerManager.prefixStale(File(files, "container/.wine"), new.dir)) // Wine does not update either
            }
            assertNull(name, switch(confirmed = name != "killed") { updates++; true })
            assertEquals(name, 1, updates)
            assertFalse(name, json().has("updating") || json().has("update_failed"))
            assertFalse(name, pending())
        }
    }

    /** A first setup that Wine did not finish is kept, and the screen asks what to do. */
    @Test fun anUnfinishedSetupCanBeTriedAgainOrStarted() {
        val new = proton(newV)
        container(new.dir, panplay)
        File(files, "container/.wine/.update-timestamp").delete()
        ContainerManager.markUnfinished(cj, new.dir)
        assertTrue(failed())
        var updates = 0
        assertNull(switch { updates++; true }) // start anyway
        assertEquals(0, updates)
        assertFalse(ContainerManager.prefixStale(File(files, "container/.wine"), new.dir))
        assertNull(switch(confirmed = true) { updates++; true })
        assertEquals(1, updates)
        assertFalse(json().has("updating") || json().has("update_failed"))
    }

    @Test fun fullStorageStopsTheUpdateBeforeItStarts() {
        val old = proton(oldV)
        proton(newV)
        container(old.dir)
        assertNull(switch(free = 0) { throw AssertionError("no update expected") }) // goes on with the old one
        assertEquals(old.dir.path, json().getString("wine"))
        assertTrue(ContainerManager.obsoleteProtons(json(), list()).isEmpty())
        breakIt(old)
        assertEquals(ContainerManager.noSpaceToUpdate().text, switch(free = 0) { throw AssertionError("no update expected") }?.text)
        assertFalse(json().has("updating"))
    }

    @Test fun reinstalledProtonUpdatesThePrefix() {
        val p = proton(newV)
        container(p.dir)
        assertNull(switch { throw AssertionError("no update expected") })
        File(p.dir, "share/wine/wine.inf").setLastModified(1_000_000_000_000)
        var updates = 0
        assertNull(switch { updates++; true })
        assertNull(switch { updates++; true })
        assertEquals(1, updates)
    }

    @Test fun missingOrDamagedProtonOfOursIsInstalledAgainNotReplacedByTheUsers() {
        val ours = proton(newV)
        val own = proton("99.0-custom", by = "user")
        for (gone in listOf(false, true)) {
            proton(newV)
            container(ours.dir, panplay)
            if (gone) ContentManager.deleteTree(ours.dir) else breakIt(ours)
            assertNull(ContentManager.protonExact(panplay, list()))
            assertEquals(ContainerManager.noProton().text, switch { throw AssertionError("no update expected") }?.text)
            assertEquals(ours.dir.path, json().getString("wine"))
            assertEquals(panplay, json().getString("use_Proton"))
            assertTrue(ContainerManager.obsoleteProtons(JSONObject(), list()).isEmpty())
            // The first prefix ever: with a damaged one of ours install it again; the user's own only when ours was never there.
            assertEquals(if (gone) own.dir else null, ContainerManager.firstProton(list())?.dir)
        }
        proton(newV) // installed again
        assertNull(switch { throw AssertionError("no update expected") })
        assertEquals(ours.dir, ContainerManager.firstProton(list())?.dir)
    }

    @Test fun prefixStaysWithTheProtonItBelongsTo() {
        val ours = proton(newV)
        val own = proton("99.0-custom", by = "user")
        fun use(wine: File?, use: String? = null) = ContainerManager.originalUse(
            JSONObject().apply { if (wine != null) put("wine", wine.path); if (use != null) put("use_Proton", use) }, list())
        assertEquals(panplay, use(null))
        assertEquals(panplay, use(ours.dir))
        assertEquals("99.0-custom", use(own.dir))
        assertEquals(panplay, use(ours.dir, "99.0-custom")) // PanPlay's Proton has updated this prefix after a yes
        assertEquals("99.0-custom", use(File(files, "contents/Proton/gone"), "99.0-custom"))
        // A newer version of ours is an update of the same prefix; an exact old version is another prefix.
        val old = proton(oldV)
        assertEquals(ours.dir, ContentManager.protonExact(panplay, list())?.dir)
        assertEquals(old.dir, ContentManager.protonExact(oldV, list())?.dir)
        assertNull(ContentManager.protonExact("1.0", list()))
    }

    /** One section of 512 bytes behind 512 bytes of headers. */
    private fun pe() = java.nio.ByteBuffer.allocate(1024).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
        put(0, 'M'.code.toByte()); put(1, 'Z'.code.toByte())
        putInt(0x3c, 128); putInt(128, 0x4550); putShort(134, 1); putShort(148, 240)
        putInt(128 + 24 + 240 + 16, 512); putInt(128 + 24 + 240 + 20, 512)
    }.array()

    @Test fun cutOffWineDllsAreRemovedBeforeTheUpdate() {
        val p = proton(newV).dir
        val prefix = File(files, "container/.wine")
        val sys = File(prefix, "drive_c/windows/system32").apply { mkdirs() }
        File(p, "lib/wine/aarch64-windows").mkdirs()
        val cut = mapOf("kernel32.dll" to 0, "user32.dll" to 95, "gdi32.dll" to 300, "ole32.dll" to 1023)
        for ((n, size) in cut + ("ntdll.dll" to 1024)) {
            File(p, "lib/wine/aarch64-windows/$n").writeBytes(pe())
            File(sys, n).writeBytes(pe().copyOf(size))
        }
        File(sys, "game.dll").writeBytes(ByteArray(0))
        File(sys, "notes.txt").writeText("")

        val lines = ContainerManager.removeCutOff(prefix, p)
        assertEquals(setOf("ntdll.dll", "game.dll", "notes.txt"), sys.list()!!.toSet())
        assertEquals(cut.size + 1, lines.size)
        assertTrue(lines.any { "game.dll" in it && "stays" in it })
        assertTrue(cut.keys.all { n -> lines.any { n in it } })
        assertEquals(1, ContainerManager.removeCutOff(prefix, p).size) // game.dll again, nothing else
    }

    @Test fun everyIdFileOfOursMustMatch() {
        val p = proton(oldV)
        assertTrue(ContentManager.ours(p))
        File(p.dir, "lib/wine/aarch64-unix/ntdll.so").writeText("changed by the user")
        assertFalse(ContentManager.ours(p))
        File(p.dir, "lib/wine/aarch64-unix/ntdll.so").delete()
        assertTrue(ContentManager.ours(p)) // damaged, the other file still tells it
        breakIt(p)
        assertFalse(ContentManager.ours(p))
    }

    @Test fun oldProtonStaysWhileTheContainerUsesIt() {
        val old = proton(oldV)
        val new = proton(newV)
        assertEquals(emptyList<InstalledContent>(), ContentManager.superseded(list(), new, old.dir.path))
        assertEquals(listOf(old.dir), ContentManager.superseded(list(), new, new.dir.path).map { it.dir })
    }

    @Test fun withoutTheNewProtonNothingChanges() {
        val old = proton(oldV)
        proton("99.0-custom")
        container(old.dir)
        assertNull(switch { throw AssertionError("no update expected") })
        assertEquals(old.dir.path, json().getString("wine"))
        assertEquals(panplay, json().getString("use_Proton"))
    }

    /** Containers from before the entry; [version] is the user's own build. */
    private fun ownProtonIsRecorded(version: String, broken: Boolean) {
        ContentManager.deleteTree(File(files, "contents"))
        val own = proton(version, by = "user")
        proton(newV)
        container(own.dir)
        if (broken) breakIt(own)
        val answer = switch { throw AssertionError("no update expected") }
        assertEquals("the user is asked only for a broken one", broken, answer?.text?.contains(version) == true)
        assertEquals(version, json().getString("use_Proton"))
        assertEquals(own.dir.path, json().getString("wine"))
        // An update or a reinstall leaves it alone.
        assertTrue(ContentManager.superseded(list(), list().first { it.versionName == newV }, "").isEmpty())
        assertTrue(ContentManager.broken(list()).isEmpty())
    }

    @Test fun ownProtonIsKeptAndRecorded() {
        for (broken in listOf(false, true)) {
            ownProtonIsRecorded("10.0-custom", broken)
            ownProtonIsRecorded(oldV, broken) // another build under the name of a shipped version
        }
    }

    @Test fun deletedOwnProtonIsRecordedFromThePath() {
        proton(newV)
        container(File(files, "contents/Proton/10.0-custom"))
        assertTrue(switch { throw AssertionError("asks first") }!!.text.contains("10.0-custom"))
        assertEquals("10.0-custom", json().getString("use_Proton"))
    }

    @Test fun ownProtonIsNeverReplacedInItsPrefix() {
        val own = proton("10.0-custom", by = "user")
        proton(newV)
        container(own.dir, "10.0-custom")
        breakIt(own)
        for (confirmed in listOf(false, true))
            assertTrue(switch(confirmed) { throw AssertionError("no update expected") }!!.text.contains("10.0-custom"))
        assertEquals(own.dir.path, json().getString("wine"))

        proton("10.0-custom", by = "user") // imported again
        assertNull(switch { true })
        assertEquals(own.dir.path, json().getString("wine"))
    }

    @Test fun damagedBuildOfOursIsStillOurs() {
        val old = proton(oldV)
        breakIt(old) // ntdll.so still tells it
        assertEquals(listOf(oldV), ContentManager.broken(list()).map { it.versionName })
        File(old.dir, "lib/wine/aarch64-unix/ntdll.so").delete()
        assertTrue(ContentManager.broken(list()).isEmpty()) // nothing tells it: kept
    }

    @Test fun nothingUsableIsReported() {
        val old = proton(oldV)
        val own = proton("10.0-custom")
        container(old.dir, panplay)
        breakIt(old); breakIt(own)
        val before = cj.readText()
        assertEquals(ContainerManager.noProton().text, switch { throw AssertionError("no update expected") }?.text)
        assertEquals(before, cj.readText())
        assertEquals(listOf(oldV), ContentManager.broken(list()).map { it.versionName }) // only ours makes room for a reinstall
    }

    @Test fun damagedContainerJsonIsRepaired() {
        val p = proton(newV)
        cj.parentFile!!.mkdirs()
        cj.writeText("{\"wine\": \"/da")
        assertNull(switch { true })
        assertEquals(p.dir.path, json().getString("wine"))
    }

    @Test fun newContainerPrefersOurProton() {
        val own = proton("99.0-custom")
        assertEquals(own.dir, ContentManager.protonFor(panplay, list())?.dir)
        assertEquals("99.0-custom", ContentManager.protonUse(own))
        val ours = proton(oldV)
        assertEquals(ours.dir, ContentManager.protonFor(panplay, list())?.dir)
        assertEquals(panplay, ContentManager.protonUse(ours))
        assertNull(ContentManager.protonFor(panplay, emptyList()))
    }

    @Test fun nothingIsDeletedWhileTheContainerIsBusy() {
        val old = proton(oldV)
        val dxvk = InstalledContent("DXVK", "1", "", File(files, "contents/DXVK/1").apply { mkdirs() })
        ContainerManager.claim {
            assertTrue(ContainerManager.isRunning())
            assertFalse(ContentManager.delete(files, old))
            assertFalse(ContentManager.delete(files, dxvk))
            assertNull(ContainerManager.claim { })
        }
        assertTrue(ContentManager.isComplete(old) && dxvk.dir.isDirectory)
        assertFalse(ContainerManager.isRunning())
        assertTrue(ContentManager.delete(files, old))
        assertFalse(old.dir.exists())
    }

    @Test fun dllsReplacedByThePrefixUpdateAreCopiedAgain() {
        fun pkg(type: String, dlls: List<String>, profile: String = "[]"): InstalledContent {
            val dir = File(files, "contents/$type/1")
            for (d in dlls) File(dir, d).apply { parentFile!!.mkdirs(); writeText("$type $d") }
            File(dir, "profile.json").writeText("""{"type":"$type","versionName":"1","files":$profile}""")
            return InstalledContent(type, "1", "", dir)
        }
        val fex = """[{"source":"a/libarm64ecfex.dll","target":"${'$'}{system32}/libarm64ecfex.dll"}]"""
        val all = listOf(pkg("DXVK", listOf("system32/d3d9.dll", "syswow64/d3d9.dll")), pkg("VKD3D", listOf("system32/d3d12.dll")),
            pkg("FEXCore", listOf("a/libarm64ecfex.dll"), fex), pkg("Box64", listOf("system32/wowbox64.dll")))
        val win = File(files, "container/.wine/drive_c/windows")
        val wine = proton(newV).dir
        // The same function as at every start (ContainerManager.syncComponents).
        fun restore() = all.sumOf { ComponentPrefix.apply(it.type, it.dir, win, wine) }

        assertEquals(5, restore())
        assertEquals(0, restore())
        for (n in listOf("d3d9.dll", "d3d12.dll", "libarm64ecfex.dll", "wowbox64.dll")) File(win, "system32/$n").apply { writeText("x".repeat(length().toInt())) } // same size
        assertEquals(4, restore())
        assertEquals("DXVK system32/d3d9.dll", File(win, "system32/d3d9.dll").readText())
        assertEquals("Box64 system32/wowbox64.dll", File(win, "system32/wowbox64.dll").readText())
    }

    @Test fun stagingIsCleanedOncePerProcess() {
        File(staging, "stage_1/bin").mkdirs()
        val dir = ContentManager.staging(files)
        assertFalse(File(dir, "stage_1").exists())
        File(dir, "stage_2").mkdirs()
        ContentManager.staging(files)
        assertTrue(File(dir, "stage_2").isDirectory)
    }

    @Test fun shippedListHoldsTheCatalogVersion() {
        val v = ContentManager.CATALOG.first { it.type == "Proton" }.versionName
        // Without this the next update would take the then old Proton for the user's own.
        assertEquals("add $v to SHIPPED_PROTON", 2, shipped[v]?.size)
    }

    @Test fun deletesNtsyncShmOfEveryLayout() {
        val keep = listOf("ntsync_debug.log", "adapterinfo", "other.v9.shm", "ntsync_userspace.v10.shm.txt")
        for (n in keep + "ntsync_userspace.v9.shm" + "ntsync_userspace.v10.shm") tmp.newFile(n)
        ContainerManager.deleteNtsyncShm(tmp.root)
        assertEquals(keep.toSet(), tmp.root.list()!!.toSet())
        ContainerManager.deleteNtsyncShm(File(tmp.root, "missing")) // rootfs not installed: no exception
    }

    private fun words(vararg w: Long) = ByteArray(w.size * 4) { i -> (w[i / 4] shr (i % 4 * 8)).toByte() }

    @Test fun cntfrqLoopIsPatchedOnce() {
        val nop = 0xd503201f
        // mrs x9, CNTFRQ_EL0; mov x21, x9; lsl x9, x9, #1; cmp x21, x10; b.lo -12
        val b = words(nop, nop, 0xd53be009, 0xaa0903f5, 0xd37ff929, 0xeb0a02bf, 0x54ffffa3, nop)
        assertEquals(16, ContainerManager.fixCntfrqLoop(b))
        // adds x9, x9, x9; ccmp x21, x10, #2, ne
        val fixed = words(nop, nop, 0xd53be009, 0xaa0903f5, 0xab090129, 0xfa4a12a2, 0x54ffffa3, nop)
        assertArrayEquals(fixed, b)
        assertNull(ContainerManager.fixCntfrqLoop(b))
        assertArrayEquals(fixed, b)
        assertNull(ContainerManager.fixCntfrqLoop(ByteArray(4))) // shorter than the loop
        assertNull(ContainerManager.fixCntfrqLoop(ByteArray(64)))
    }
}
