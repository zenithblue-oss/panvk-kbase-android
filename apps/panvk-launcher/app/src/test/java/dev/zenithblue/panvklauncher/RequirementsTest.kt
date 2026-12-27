// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URL

class RequirementsTest {
    init { englishTexts() }
    @get:Rule val tmp = TemporaryFolder()
    private val prefix get() = tmp.root
    private val stage get() = File(prefix, ".wine/drive_c/panplay-install")
    private val vc = Requirements.find("vc2013")!!
    private val mono = Requirements.find("mono")!!

    private fun file(path: String, text: String) = File(prefix, ".wine/drive_c/windows/$path").apply { parentFile!!.mkdirs(); writeText(text) }
    private fun wines(path: String) = file(path, "x".repeat(64) + "Wine builtin DLL" + "y".repeat(40))
    /** Wine's own files, as in a new prefix. */
    private fun newPrefix() { for (d in listOf("system32", "syswow64")) for (n in vc.dlls) wines("$d/$n.dll") }
    private fun download() = vc.files.map { File(prefix, it.name).apply { writeText(it.name) } }
    /** What Microsoft's installer does: it leaves out atl120. */
    private fun installs() { for (d in listOf("system32", "syswow64")) for (n in listOf("MSVCP120", "msvcr120", "vcomp120")) file("$d/$n.dll", "maker's") }

    @Test fun catalogue() {
        val all = Requirements.ALL
        assertEquals(listOf("mono", "openal", "physx"), all.take(3).map { it.id })
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.drop(3), all.filter { it.hasOwn })
        val hosts = setOf("dl.winehq.org", "www.openal.org", "us.download.nvidia.com", "download.microsoft.com", "download.visualstudio.microsoft.com")
        for (r in all) {
            assertTrue(r.id, r.terms.startsWith("https://") && r.proof.isNotEmpty() && r.files.isNotEmpty())
            for (f in r.files) {
                assertEquals("https", URL(f.url).protocol)
                assertTrue(f.url, URL(f.url).host in hosts && f.size > 0 && Regex("[0-9a-f]{64}").matches(f.sha256))
                assertTrue(f.url, f.steps.isNotEmpty() && Requirements.owns(f.url))
            }
        }
        assertEquals(listOf("C:\\panplay-install\\vcredist_x86.exe", "/install", "/quiet", "/norestart"), vc.files[0].steps[0])
    }

    @Test fun dllLeadsToItsEntry() {
        for ((dll, id) in listOf("mscoree.dll" to "mono", "OpenAL32.dll" to "openal", "PhysXLoader.dll" to "physx", "MSVCP140.dll" to "vc2015", "mfc100u.dll" to "vc2010",
            "msvcr90.dll" to "vc2008", "vcomp.dll" to "vc2005", "d3dx9_43.dll" to "directx")) assertEquals(dll, id, Requirements.forDll(dll)?.id)
        assertNull(Requirements.forDll("steam_api64.dll"))
    }

    @Test fun exitCodesThatMeanDone() {
        for (c in listOf(0, 194, 105, 102)) assertTrue("$c", Requirements.accepted(c))
        for (c in listOf(-1, 1, 53, 67, 137)) assertFalse("$c", Requirements.accepted(c))
    }

    @Test fun installsAndSwitches() {
        newPrefix()
        assertEquals("", Requirements.overrides(prefix))
        val ran = ArrayList<List<String>>()
        assertNull(Requirements.install(prefix, vc, download()) { args ->
            ran += args
            assertEquals(Requirements.State.INTERRUPTED, Requirements.state(prefix, vc)) // what is left when the app is killed here
            assertFalse(File(prefix, ".wine/drive_c/windows/system32/msvcr120.dll").exists() && ran.size == 1) // else the installer keeps Wine's
            assertTrue(File(stage, args[0].substringAfterLast('\\')).isFile)
            if (ran.size == 2) installs()
            194
        })
        assertEquals(vc.files.flatMap { it.steps.toList() }, ran)
        assertEquals(Requirements.State.INSTALLED, Requirements.state(prefix, vc))
        assertFalse(stage.exists())
        assertTrue(Requirements.isWines(File(prefix, ".wine/drive_c/windows/system32/atl120.dll"))) // the package has none
        assertFalse(File(prefix, ".wine/drive_c/windows/system32/msvcp120.dll").exists()) // the maker's MSVCP120.dll is there
        assertEquals(";atl120,msvcp120,msvcr120,vcomp120=n,b", Requirements.overrides(prefix))
        Requirements.setOn(prefix, vc, false)
        assertEquals("", Requirements.overrides(prefix))
        assertEquals(Requirements.State.INSTALLED, Requirements.state(prefix, vc))
        Requirements.setOn(prefix, vc, true)
        wines("system32/MSVCP120.dll") // new Windows files, or a repair
        assertEquals(Requirements.State.NONE, Requirements.state(prefix, vc))
        assertEquals("", Requirements.overrides(prefix))
    }

    @Test fun failedInstallationLeavesNothing() {
        for (code in listOf(67, 0)) { // an error, and an installer that says yes and does nothing
            newPrefix()
            assertNotNull(Requirements.install(prefix, vc, download()) { code })
            assertEquals(Requirements.State.NONE, Requirements.state(prefix, vc))
            for (n in vc.dlls) assertTrue(n, Requirements.isWines(File(prefix, ".wine/drive_c/windows/syswow64/$n.dll")))
            assertFalse(stage.exists())
        }
    }

    @Test fun killedInstallationIsUndoneAtTheNextStart() {
        newPrefix()
        class Killed : RuntimeException()
        runCatching { Requirements.install(prefix, vc, download()) { file("system32/MSVCR120.dll", "maker's"); throw Killed() } }.let { assertTrue(it.exceptionOrNull() is Killed) }
        assertTrue(stage.exists())
        Requirements.cleanUp(prefix)
        assertFalse(stage.exists())
        for (n in vc.dlls) assertTrue(n, Requirements.isWines(File(prefix, ".wine/drive_c/windows/system32/$n.dll")))
        assertFalse(File(prefix, ".wine/drive_c/windows/system32/MSVCR120.dll").exists())
        assertEquals(Requirements.State.INTERRUPTED, Requirements.state(prefix, vc))
        assertEquals("", Requirements.overrides(prefix))
    }

    @Test fun netIsOnlyOnWhileMonoIsThere() {
        wines("mono/mono-2.0/bin/libmono-2.0-x86.dll") // Mono is of the Wine project and has its mark
        File(prefix, ".wine/panplay-requirements.json").writeText("""{"mono":{"state":"installed"}}""")
        assertEquals("", Requirements.overrides(prefix)) // half of it
        wines("mono/mono-2.0/bin/libmono-2.0-x86_64.dll")
        assertEquals(";mscoree=b", Requirements.overrides(prefix))
        Requirements.setOn(prefix, mono, false)
        assertEquals("", Requirements.overrides(prefix)) // mscoree=d of every start stays
    }

    /** Also when Mono was there before and its installer finds nothing to do. */
    @Test fun installsMonoWithTheMarkOfWine() {
        newPrefix()
        val msi = File(prefix, "mono.msi").apply { writeText("msi") }
        assertNotNull(Requirements.install(prefix, mono, listOf(msi)) { 0 })
        assertEquals(Requirements.State.NONE, Requirements.state(prefix, mono))
        for (n in listOf("x86", "x86_64")) wines("mono/mono-2.0/bin/libmono-2.0-$n.dll")
        assertNull(Requirements.install(prefix, mono, listOf(msi)) { 0 })
        assertEquals(Requirements.State.INSTALLED, Requirements.state(prefix, mono))
        assertEquals(";mscoree=b", Requirements.overrides(prefix))
    }

    @Test fun unpacksAZipAndNeedsNoOverride() {
        newPrefix()
        val al = Requirements.find("openal")!!
        val zip = File(prefix, "oalinst.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("oalinst.exe")); z.write(1); z.closeEntry() }
        assertNull(Requirements.install(prefix, al, listOf(zip)) { args ->
            assertEquals(listOf("C:\\panplay-install\\oalinst.exe", "/s"), args)
            assertTrue(File(stage, "oalinst.exe").isFile)
            for (d in listOf("system32", "syswow64")) file("$d/OpenAL32.dll", "maker's")
            0
        })
        assertEquals(Requirements.State.INSTALLED, Requirements.state(prefix, al))
        assertEquals("", Requirements.overrides(prefix))
        assertFalse(stage.exists())
    }

    @Test fun directxKeepsWinesSound() {
        val dx = Requirements.find("directx")!!
        for (o in listOf(dx.on, dx.off)) assertTrue(o, o.substringAfterLast(';').let { "xaudio2_7" in it && it.endsWith("=b,n") })
        assertTrue(dx.on.startsWith(";d3dx9_24,") && dx.on.substringBeforeLast(';').endsWith("=n,b"))
    }

    @Test fun findsFilesWhateverTheirCase() {
        file("winsxs/x86_microsoft.vc90.crt_1fc8b3b9a1e18e3b_9.0.30729.6161_none_1/MSVCR90.dll", "maker's")
        val c = File(prefix, ".wine/drive_c")
        assertEquals(1, Requirements.find(c, "windows/winsxs/x86_microsoft.vc90.crt_*/msvcr90.dll").size)
        assertTrue(Requirements.find(c, "windows/winsxs/amd64_microsoft.vc90.crt_*/msvcr90.dll").isEmpty())
    }

    @Test fun missingDllOfExitCode53() {
        val log = listOf(
            """0024:err:module:import_dll Library PhysXLoader.dll (which is needed by L"C:\\game\\engine.dll") not found""",
            """0024:err:module:import_dll Library engine.dll (which is needed by L"C:\\game\\game.exe") not found"""
        )
        fun run(exit: Int, lines: List<String>) = ContainerManager.RunInfo(File("x"), 0, emptyList(), emptyMap()).apply { lines.forEach(::line); this.exit = exit }.missing()
        assertEquals("PhysXLoader.dll", run(53, log))
        assertEquals("", run(0, log)) // the game ran: it was a helper, or a file that it can do without
        assertEquals("", run(53, listOf("0024:err:seh:other")))
        // From the log of Control on a phone, with a shorter path.
        val control = listOf(
            """0024:err:module:fixup_imports_ilonly mscoree.dll not found, IL-only binary L"Control.exe" cannot be loaded""",
            """0024:err:module:loader_init Importing dlls for L"Z:\\games\\Control.exe" failed, status c0000135"""
        )
        assertEquals("mscoree.dll", run(53, control))
        assertEquals("", run(53, control.drop(1))) // no DLL is named
        val helper = """0030:err:module:import_dll Library other.dll (which is needed by L"C:\\game\\helper.exe") not found"""
        assertEquals("mscoree.dll", run(53, control.take(1) + helper + control.drop(1))) // the program counts, not what else ran

        val net = plainResult(JSONObject("""{"exit":53,"missingDll":"mscoree.dll"}"""))
        assertEquals("mono", net.needs)
        assertTrue(net.bad && ".NET" in net.detail)
        val other = plainResult(JSONObject("""{"exit":53,"missingDll":"steam_api64.dll"}"""))
        assertTrue("steam_api64.dll" in other.detail && other.needs.isEmpty())
        assertEquals("Exit code 53", plainResult(JSONObject("""{"exit":53}""")).detail)
    }
}
