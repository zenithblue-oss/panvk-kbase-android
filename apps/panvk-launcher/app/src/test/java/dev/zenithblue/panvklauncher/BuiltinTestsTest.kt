package dev.zenithblue.panvklauncher

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinTestsTest {
    init { englishTexts() }

    private val withX86 = listOf("i686", "x86_64", "arm64ec")
    private val only64 = listOf("x86_64", "arm64ec")
    private val exes = mapOf(
        "dxcube8" to withX86, "dxcube" to withX86, "d3d12-multithreading" to only64, "vkd3d-gears" to only64, "d3d12fl" to only64,
        "d3d11fl" to only64, "d3d12-reserved-resources" to only64, "vkd3d-tests" to only64, "fl12-3d" to only64
    )

    private fun shortcuts(vararg more: String): List<Shortcut> {
        val dir = Files.createTempDirectory("builtin").toFile()
        try {
            (exes.flatMap { (exe, files) -> files.map { "$exe-$it.exe" } } + more).forEach { File(dir, it).writeText("") }
            return BuiltinTests.inDir(dir)
        } finally { dir.deleteRecursively() }
    }

    private val bindless = Shortcut(id = "builtin-bindless-x86_64", name = "b", exe = "/b.exe", arch = "x86_64")

    /** The labels of 1.4.0 are in session logs and find a shortcut: never another language, never a new wording. */
    @Test fun labelsAreUnchanged() = assertEquals(
        listOf(
            "Cube · D3D8", "D3D8 · 3D scene", "Cube · D3D9", "D3D9 · 3D scene", "Cube · D3D10", "D3D10 · 3D scene", "Cube · D3D11", "D3D11 · 3D scene",
            "D3D11 · Feature levels", "D3D12 · SquidRoom", "D3D12 · Gears", "D3D12 · Feature levels", "D3D12 · Reserved resources (12_0)",
            "D3D12 · Tiled tests (12_0)", "D3D12 · 3D island, tiled (12_0)", "D3D12 · Bindless Sponza (12_0)", "D3D12 · ROV tests (12_1)",
            "D3D12 · Conservative raster tests (12_1)", "D3D12 · 3D glass and voxels (12_1)", "D3D12 · 3D Ultimate test (12_2)"
        ), BuiltinTests.TESTS.map { it.label }
    )

    /** Ids and names of 1.4.0: the game loop, the saved choices and the session logs use them. */
    @Test fun idsNamesAndArgumentsAreUnchanged() {
        val all = shortcuts()
        assertEquals(
            (listOf("d3d8", "d3d9", "d3d10", "d3d11").flatMap { t -> withX86.map { "builtin-$t-$it" } } +
                listOf("d3d12", "d3d12gears", "d3d12fl", "d3d11fl", "d3d12tiled", "vkd3dtiled", "vkd3drov", "vkd3dcons", "fl12_0", "fl12_1", "fl12_2")
                    .flatMap { t -> only64.map { "builtin-$t-$it" } }).sorted(),
            all.map { it.id }.sorted()
        )
        fun of(id: String) = all.first { it.id == id }.let { listOf(it.name, File(it.exe).name, it.args, it.arch) }
        assertEquals(listOf("Cube · D3D9 · x86", "dxcube-i686.exe", "d3d9", "i386"), of("builtin-d3d9-i686"))
        assertEquals(listOf("D3D12 · ROV tests (12_1) · x64", "vkd3d-tests-x86_64.exe", "rov", "x86_64"), of("builtin-vkd3drov-x86_64"))
        assertEquals(listOf("D3D12 · 3D Ultimate test (12_2) · ARM64EC", "fl12-3d-arm64ec.exe", "12_2", "arm64ec"), of("builtin-fl12_2-arm64ec"))
        assertEquals(
            setOf("d3d12tiled", "vkd3dtiled", "vkd3drov", "vkd3dcons", "fl12_0", "fl12_1", "bindless"),
            BuiltinTests.TESTS.filter { it.needsMesa == 27 }.map { it.api }.toSet()
        )
    }

    @Test fun everyGameLoopTaskHasItsTest() {
        val ids = (shortcuts("d3d8scene-arm64ec.exe", "d3d9scene-arm64ec.exe", "d3d10scene-arm64ec.exe", "d3d11scene-arm64ec.exe") + bindless).map { it.id }
        val tasks = GameLoopMath.parseConfig(JSONObject(File("src/main/assets/gameloop.json").readText())).tasks
        for (t in tasks.values) assertTrue(t.shortcut, t.shortcut in ids)
    }

    @Test fun everyVariantIsInExactlyOneFolder() {
        val all = shortcuts() + bindless
        val folders = BuiltinTests.versions(all).values.flatten()
        assertEquals(all.map { it.id }.sorted(), folders.flatMap { it.second }.map { it.id }.sorted())
        assertEquals(16, folders.size)
        assertEquals(listOf("32-bit", "64-bit (x86-64)", "ARM64EC"), folders.first { it.first.api == "d3d9" }.second.map { BuiltinTests.variantName(it) })
        // Without the download the folder stays, because the download is in it.
        assertEquals(emptyList<Shortcut>(), BuiltinTests.folders(shortcuts()).single { it.first.api == "bindless" }.second)
    }

    @Test fun everyTestIsInTheFolderOfItsDirectXVersion() {
        val versions = BuiltinTests.versions(shortcuts() + bindless).mapValues { (_, tests) -> tests.map { it.first.title } }
        assertEquals(listOf(8, 9, 10, 11, 12), versions.keys.toList())
        for (dx in 8..10) assertEquals(listOf("Cube"), versions[dx])
        assertEquals(listOf("Cube", "Feature levels"), versions[11])
        assertEquals(
            listOf(
                "SquidRoom", "Gears", "Feature levels", "Reserved resources (12_0)", "Tiled tests (12_0)", "3D island, tiled (12_0)", "Bindless Sponza (12_0)",
                "ROV tests (12_1)", "Conservative raster tests (12_1)", "3D glass and voxels (12_1)", "3D Ultimate test (12_2)"
            ),
            versions[12]
        )
        // The version of the table is the one in the name, so no title says a version of its own.
        for (t in BuiltinTests.TESTS) assertTrue(t.label, "D3D${t.dx}" in t.label && "D3D" !in t.title)
        assertEquals(BuiltinTests.TESTS.size, BuiltinTests.TESTS.map { it.api }.toSet().size)
    }

    @Test fun aTestShowsUpWhenItsExeIsThere() {
        val scenes = listOf("d3d8scene", "d3d9scene", "d3d10scene", "d3d11scene")
        fun shown(all: List<Shortcut>) = BuiltinTests.versions(all).flatMap { (dx, tests) -> tests.map { it.first.api }.filter { it in scenes && it == "d3d${dx}scene" } }
        assertEquals(emptyList<String>(), shown(shortcuts()))
        val all = shortcuts("d3d9scene-i686.exe")
        assertEquals(listOf("d3d9scene"), shown(all))
        assertTrue(all.any { it.id == "builtin-d3d9scene-i686" })
        assertTrue(BuiltinTests.TESTS.map { it.api }.containsAll(scenes))
    }

    @Test fun theLastResultLineGivesTheNumbers() {
        val line = "DXSCENE: FAIL api=d3d11 level=11_0 reason=a,b features=49 pass=43 fail=1 known=2 not_offered=3 checks=900 driver=\"x pass=9\""
        assertEquals("43 passed, 1 failed, 2 known, 3 not offered", BuiltinTests.checks("start\r\n$line\r\nwine: end\r\n"))
        assertEquals("45 passed", BuiltinTests.checks("$line\nDXSCENE: PASS api=d3d11 features=45 pass=45 fail=0 not_offered=0"))
        assertEquals("44 passed, 1 known", BuiltinTests.checks("X: PASS pass=44 fail=0 known=1"))
        // A hang after an earlier result: no old numbers.
        assertEquals("Failed: hang during=GEOMETRY SHADER", BuiltinTests.checks("$line\nDXSCENE: FAIL api=d3d11 level=11_1 reason=hang during=GEOMETRY SHADER\r\n"))
        // Lines of the tests that are there today, and of single checks.
        for (l in listOf("", "CUBE: PASS api=d3d11 frames=9 (check pixels)", "D3DFL: level 11_0 PASS pass=9 fail=0 unsupported=0", "X: FAIL one new=1 known=0"))
            assertEquals(l, null, BuiltinTests.checks(l))
    }

    @Test fun failedChecksAreNoCrash() {
        assertEquals("Finished, 1 check failed", BuiltinTests.finished("43 passed, 1 failed, 2 known"))
        assertEquals("Finished, 12 checks failed", BuiltinTests.finished("0 passed, 12 failed"))
        for (c in listOf(null, "45 passed", "Failed: hang during=X")) assertEquals(c, null, BuiltinTests.finished(c))
    }

    @Test fun theExitReasonStaysUnlessTheChecksExplainIt() {
        fun result(exit: Int?, checks: String?, lost: Boolean = false) = BuiltinTests.result(
            JSONObject().put("reason", "R").put("exit", exit ?: JSONObject.NULL).put("deviceLost", lost).apply { checks?.let { put("checks", it) } })
        assertEquals("R", result(0, null))
        assertEquals("45 passed", result(0, "45 passed"))
        assertEquals("44 passed, 1 failed", result(1, "44 passed, 1 failed"))
        assertEquals("Failed: hang", result(1, "Failed: hang"))
        assertEquals("45 passed. R", result(1, "45 passed"))
        assertEquals("45 passed. R", result(139, "45 passed"))
        assertEquals("45 passed. R", result(null, "45 passed"))
        assertEquals("45 passed. R", result(0, "45 passed", lost = true))
    }

    /** "checks" and "reason" of a session.json, as PanPlay 1.4.0 wrote them. In English nothing changes. */
    @Test fun storedResults() {
        for (c in listOf("45 passed", "43 passed, 1 failed, 2 known, 3 not offered", "Failed: hang during=GEOMETRY SHADER", "36 of 36 passed", ""))
            assertEquals(c, BuiltinTests.checksText(c))
        val lost = " + driver failure: VK_ERROR_DEVICE_LOST seen in logs"
        for (r in listOf("No Wine run recorded", "Launch failed before Wine started", "User exit (overlay EXIT or Stop)", "Finished, 1 check failed", "Finished, 12 checks failed",
            "Crash: Unhandled page fault on read access to 0000000000000010", "Game exited normally (exit 0)", "Crash: Wine killed by SIGSEGV (exit 139)",
            "Run aborted (no exit code)", "Abnormal exit (code 53)", "Launch failed: no driver")) for (end in listOf("", lost)) assertEquals(r + end, BuiltinTests.reasonText(r + end))
        val old = JSONObject("""{"exit":1,"reason":"Finished, 1 check failed","checks":"43 passed, 1 failed"}""")
        assertEquals("43 passed, 1 failed", BuiltinTests.result(old))
        assertEquals(RunResult("Test finished", "43 passed, 1 failed", ok = true), plainResult(old))
        assertTrue(plainResult(JSONObject("""{"exit":null,"reason":"No Wine run recorded"}""")).bad)
    }
}
