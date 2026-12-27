// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ComponentManagerTest {
    init { englishTexts() }

    @get:Rule val tmp = TemporaryFolder()

    private val own = ContentManager.catalogVersion("DXVK")!!
    private val shipped = ContentManager.SHIPPED

    /** The packages of these tests hold no real DLLs: our DXVK counts by name here. */
    @Before fun byName() { ContentManager.SHIPPED = shipped + ("DXVK" to (shipped.getValue("DXVK").keys + own).associateWith { emptySet<String>() }) }

    @After fun reset() { ContentManager.SHIPPED = shipped }
    private val third = ContentSource("doitsujin/dxvk", "v3.2.1", "dxvk-3.2.1.tar.gz", "00", true, "32-bit games.")

    /** An installed package with [dlls] ("system32/d3d11.dll") whose content is the version name. */
    private fun content(
        version: String, type: String = "DXVK", source: ContentSource? = null,
        dlls: List<String> = listOf("system32/d3d11.dll", "system32/dxgi.dll")
    ): InstalledContent {
        val dir = tmp.newFolder("contents-$type-$version", type, version)
        for (d in dlls) File(dir, d).apply { parentFile!!.mkdirs(); writeText(version) }
        val files = JSONArray().apply { dlls.forEach { put(JSONObject().put("source", it).put("target", "\${${it.substringBefore('/')}}/" + it.substringAfter('/'))) } }
        File(dir, "profile.json").writeText(JSONObject().put("type", type).put("versionName", version).put("files", files).toString())
        return InstalledContent(type, version, "", dir, source)
    }

    private fun game(name: String, components: Map<String, String> = emptyMap(), driver: String = "") =
        Shortcut(id = name, name = name, exe = "/x.exe", driver = driver, components = components)

    // ---- which version is used

    @Test fun gameChoiceThenGlobalChoiceThenOurBuild() {
        val ours = content(own); val import = content("9.9-custom"); val down = content("dxvk-3.2.1_1", source = third)
        val all = listOf(import, down, ours)
        fun use(game: String?, global: String?) =
            ComponentChoice.pick("DXVK", listOfNotNull(game?.let { "DXVK" to it }).toMap(), listOfNotNull(global?.let { "DXVK" to it }).toMap(), all).content
        assertEquals(ours, use(null, null))
        assertEquals(down, use(null, down.versionName))
        assertEquals(import, use(import.versionName, down.versionName))
        assertEquals(ours, use(ComponentChoice.OWN, down.versionName))
        assertNull(use("gone", down.versionName))
    }

    @Test fun deletedVersionIsReportedAndNotReplaced() {
        val ours = content(own); val down = content("dxvk-3.2.1_1", source = third)
        val game = mapOf("DXVK" to down.versionName)
        assertNull(ComponentChoice.problem(ComponentChoice.pick("DXVK", game, emptyMap(), listOf(ours, down))))
        File(down.dir, "system32/dxgi.dll").delete() // a broken version counts as missing
        assertNull(ComponentChoice.pick("DXVK", game, emptyMap(), listOf(ours, down)).content)
        down.dir.deleteRecursively()
        val p = ComponentChoice.problem(ComponentChoice.pick("DXVK", game, emptyMap(), listOf(ours)))!!
        assertTrue(p.perGame && p.type == "DXVK" && down.versionName in p.text)
        assertFalse(ComponentChoice.problem(ComponentChoice.pick("DXVK", emptyMap(), game, listOf(ours)))!!.perGame)
        // The offer "use PanPlay's build" sets OWN.
        assertEquals(ours, ComponentChoice.pick("DXVK", mapOf("DXVK" to ComponentChoice.OWN), game, listOf(ours)).content)
        assertTrue(ComponentChoice.options("DXVK", true, down.versionName, emptyMap(), listOf(ours)).any { it.first == down.versionName && "not installed" in it.second })
    }

    @Test fun firstEntryIsTheDefault() {
        val all = listOf(content(own))
        assertEquals("", ComponentChoice.options("DXVK", true, "", emptyMap(), all).first().first)
        assertTrue(ComponentChoice.options("DXVK", true, "", emptyMap(), all).first().second.startsWith("Global setting"))
        assertTrue("default" in ComponentChoice.options("DXVK", false, "", emptyMap(), all).first().second)
        assertTrue("third party" in ComponentChoice.label(content("dxvk-3.2.1_1", source = third)))
    }

    @Test fun sentencesOfTheChoice() {
        val now = "v" + ContentManager.catalogVersion("DXVK")
        val import = content("9.9-custom")
        val all = listOf(content(own), import)
        fun texts(perGame: Boolean, global: String = "", selected: String = "", separate: Boolean = false, type: String = "DXVK") =
            ComponentChoice.options(type, perGame, selected, mapOf(type to global), all, { separate }).map { it.second }
        assertEquals(listOf("PanPlay build (now $now) (default)", "v$own · PanPlay build, stays on this version", "v9.9-custom · imported by you"), texts(false))
        assertEquals(listOf("Global setting: PanPlay build", "PanPlay build (now $now)"), texts(true).take(2))
        assertEquals("Global setting: v1.2 (not installed)", texts(true, "1.2")[0])
        assertEquals("v1.3 (not installed)", texts(true, selected = "1.3").last())
        assertEquals("Global setting: PanPlay build, separate Windows files", texts(true, separate = true, type = "Proton")[0])
        fun problem(want: String, perGame: Boolean) = ComponentChoice.problem(ComponentChoice.Pick("FEXCore", want, perGame, null))!!.text
        assertEquals("FEX translator: PanPlay's own build is chosen for this game, but it is not installed or its files are damaged.", problem(ComponentChoice.OWN, true))
        assertEquals("FEX translator: v2612 is chosen for all games, but it is not installed or its files are damaged.", problem("2612", false))
        assertEquals("Its files are deleted from this device. It is in use by: A, B. These will ask for another version at their next start.", deleteText(listOf("A", "B")))
    }

    // ---- updates

    @Test fun updateKeepsChosenImportedAndDownloadedVersions() {
        val old = content("3.1.1-3-arm64ec"); val chosen = content("3.1.1-4-arm64ec")
        val import = content("2.7-custom"); val down = content("dxvk-3.2.1_1", source = third); val new = content(own)
        assertEquals(listOf(old), ContentManager.superseded(listOf(old, chosen, import, down, new), new, "", setOf(chosen.versionName)))
    }

    @Test fun ourBuildIsInstalledNextToNewerForeignOnes() {
        val entry = ContentManager.CATALOG.first { it.type == "DXVK" }
        val foreign = listOf(content("99.0-custom"), content("99.1", source = third))
        assertEquals(ComponentStatus.NotInstalled, ContentManager.stateFor(entry, foreign).status)
        assertEquals(ComponentStatus.UpdateAvailable, ContentManager.stateFor(entry, foreign + content("3.1.1-4-arm64ec")).status)
        assertEquals(ComponentStatus.Installed, ContentManager.stateFor(entry, foreign + content(own)).status)
    }

    @Test fun anOlderBundledVersionReplacesOursButNoChoice() {
        val entry = ContentManager.CATALOG.first { it.type == "DXVK" }
        val newer = content("3.2.1-1-arm64ec")
        assertTrue(ContentManager.isNewer(newer.versionName, own))
        assertEquals(ComponentStatus.UpdateAvailable, ContentManager.stateFor(entry, listOf(newer)).status)
        val bundled = content(own); val all = listOf(newer, bundled); val choice = mapOf("DXVK" to newer.versionName)
        assertEquals(ComponentStatus.Installed, ContentManager.stateFor(entry, all).status)
        // Nobody chose the newer one: it goes, and the bundled one is used.
        assertEquals(bundled, ComponentChoice.pick("DXVK", emptyMap(), emptyMap(), all).content)
        assertEquals(listOf(newer), ContentManager.superseded(listOf(newer), bundled, ""))
        // Chosen for all games or for one game: it stays and is used.
        assertEquals(newer, ComponentChoice.pick("DXVK", emptyMap(), choice, all).content)
        assertEquals(newer, ComponentChoice.pick("DXVK", choice, emptyMap(), all).content)
        assertEquals(emptyList<InstalledContent>(), ContentManager.superseded(listOf(newer), bundled, "", setOf(newer.versionName)))
    }

    @Test fun namesWhoUsesAVersion() {
        val games = listOf(game("A", mapOf("DXVK" to "1")), game("B", mapOf("VKD3D" to "1")), game("C", driver = "d1"))
        assertEquals(listOf("A"), ComponentChoice.usedBy("1", "DXVK", emptyMap(), games))
        assertEquals(2, ComponentChoice.usedBy("1", "DXVK", mapOf("DXVK" to "1"), games).size)
        assertEquals(listOf("C"), ComponentChoice.usedBy("d1", ComponentChoice.DRIVER, emptyMap(), games))
    }

    @Test fun firstUpdateKeepsAnImportThatWasInUse() {
        val ours = content("3.1.1-4-arm64ec"); val import = content("2.7-custom")
        assertEquals("2.7-custom", ComponentChoice.legacyChoice("DXVK", listOf(import, ours)))
        assertNull(ComponentChoice.legacyChoice("DXVK", listOf(ours, import)))
        assertNull(ComponentChoice.legacyChoice("DXVK", emptyList()))
    }

    @Test fun buildsUnderTheNameOfOursAreTheUsers() {
        val dll = "wine/aarch64-windows/libarm64ecfex.dll"
        val a = content("2611.1", "FEXCore", dlls = listOf(dll))
        ContentManager.SHIPPED = shipped + ("FEXCore" to mapOf("2611.1" to setOf(ContentManager.sha256(File(a.dir, dll))!!)))
        assertTrue(ContentManager.ours(a))
        File(a.dir, dll).writeText("another build")
        assertFalse(ContentManager.ours(a))
        assertTrue(ContentManager.superseded(listOf(a), content("2612", "FEXCore"), "").isEmpty())
        assertFalse(ContentManager.ours(content("2609", "FEXCore")))
        assertFalse(ContentManager.ours(content(own, source = third)))
        assertTrue(ContentManager.ours(InstalledContent("imagefs", "bionic", "", tmp.root)))
    }

    @Test fun ourBuildIsNotUsedWhenItsInstallationFailed() {
        val none = Words(R.string.component_driver)
        val problems = listOf(ComponentChoice.Problem("DXVK", true, none), ComponentChoice.Problem("VKD3D", false, none), ComponentChoice.Problem(ComponentChoice.DRIVER, true, none))
        val import = content("9.9-custom")
        assertEquals(listOf("DXVK", "VKD3D"), ComponentChoice.withoutOwn(problems, listOf(import)))
        val broken = content(own); File(broken.dir, "system32/dxgi.dll").delete()
        assertEquals(listOf("DXVK"), ComponentChoice.withoutOwn(problems.take(1), listOf(import, broken)))
        File(broken.dir, "system32/dxgi.dll").writeText("again")
        assertEquals(emptyList<String>(), ComponentChoice.withoutOwn(problems.take(1), listOf(import, broken)))
    }

    @Test fun anotherInstalledVersionCanStandInForAMissingOne() {
        val import = content("9.9-custom")
        val broken = content("9.8-custom"); File(broken.dir, "system32/dxgi.dll").delete()
        val list = listOf(content(own), import, broken, content("2611.1", "FEXCore"))
        assertEquals(listOf(ComponentChoice.OWN, "9.9-custom"), ComponentChoice.replacements("DXVK", list, emptyList()).map { it.first })
        assertEquals(listOf(ComponentChoice.OWN), ComponentChoice.replacements("Proton", list, emptyList()).map { it.first })
    }

    @Test fun releasesWithTheSameFileNameAreToldApartByTheirTag() {
        val asset = "proton-11.0-3-arm64ec.wcp"
        assertEquals("proton-11.0-3-20261222", ComponentSources.shortName("proton-11.0-3-20261222", asset))
        assertEquals("proton-11.0-3-20261130", ComponentSources.shortName("proton-11.0-3-20261130", asset))
    }

    @Test fun choicesDoNotChangeWhileWineIsBusy() {
        var written = false
        ContainerManager.claim { assertNull(ContainerManager.whenIdle(tmp.root) { written = true }) } // what setGlobal uses
        assertFalse(written)
        assertEquals(Unit, ContainerManager.whenIdle(tmp.root) { written = true })
        assertTrue(written)
    }

    // ---- drivers

    private val FORMER_IDS = ("0146a719f6 07132536df 15fd70c7c4 3506474d17 62ba524b64 6a5d4e2756 795ca7ff3e 8e8e6b5813 94af3802af 9dde9e7a18 " +
        "a0412457ab ad5cd69141 b04b8ee36d e2f5118e2a e7d836d5a6 f7e78953ac").split(' ').map { "mesa-panvk-26.3.0-devel-git-$it" } +
        listOf("mesa-panvk-27.0.0-devel-git-3d8cf514ed", "mesa-panvk-27.0.0-devel-git-200662244a") +
        listOf("rc2", "rc3", "rc3-lowmem", "rc5-universal-110", "rc5-universal-111", "rc5-universal-112", "rc5-universal-113", "rc5-universal-114")
            .map { "panvk-kbase-0.1.0-$it" } +
        listOf("9", "10", "11", "12", "13", "14", "15", "17", "18-dev-bcperf", "18-rc1").map { "panvk-kbase-g615-0.1.0-beta.$it" }

    @Test fun driverChoicesSurviveAnUpdate() {
        fun d(id: String, bundled: Boolean = false) = Driver(id, id, "", "", "", "/$id.so", bundled)
        val now = d("mesa-panvk-27.0.0-devel-git-aaaa1111bb", true); val users = d("panvk-kbase-26.3.1")
        val all = listOf(now, users)
        assertEquals(users, DriverManager.find(all, "panvk-kbase-26.3.1"))
        assertEquals(now, DriverManager.find(all, "bundled"))
        for (id in FORMER_IDS) assertEquals(id, now, DriverManager.find(all, id))
        val rc3 = d("panvk-kbase-0.1.0-rc3")
        assertEquals(rc3, DriverManager.find(all + rc3, rc3.id)) // downloaded by the user
        assertNull(DriverManager.find(all, "my-own-driver")) // reported, not replaced
        assertNull(DriverManager.find(listOf(now), "panvk-kbase-26.3.1"))
        for (id in listOf("panvk-kbase-0.1.0", "panvk-kbase-0.1.0-rc30", "panvk-kbase-0.1.1-rc3")) assertNull(id, DriverManager.find(all, id))
        val list = ComponentChoice.driverOptions("Default", all, "my-own-driver")
        assertEquals("my-own-driver", list.last().first)
        assertEquals(3, ComponentChoice.driverOptions("Default", all, users.id).size)
    }

    @Test fun shownDriverHasTheCommitButNoDate() {
        assertEquals("Mesa 27.0.0-devel (git-0123456789)", withoutBuildDate("Mesa 27.0.0-devel (git-0123456789, 2026-12-24)"))
        assertEquals("26.3.0-devel (git-795ca7ff3e)", withoutBuildDate("26.3.0-devel (git-795ca7ff3e, p0175, 2026-10-31)"))
        for (same in listOf("", "Mesa 27.0.0-devel (git-0123456789)", "PanVK-kbase RC4 (Mesa 26.3.0-devel (git-5a07217f03))", "26.3.1", "my driver, 2026-12-24"))
            assertEquals(same, withoutBuildDate(same))
    }

    @Test fun builtInTestSaysWhenTheDriverIsTooOld() {
        fun d(v: String) = Driver("x", "x", "", "", "", "/x.so", false, driverVersion = v)
        val t = game("t").copy(needsMesa = 27)
        assertNotNull(BuiltinTests.driverWarning(t, d("Mesa 26.3.0-devel (git-795ca7ff3e)")))
        assertNull(BuiltinTests.driverWarning(t, d("Mesa 27.0.0-devel (git-795ca7ff3e)")))
        assertNull(BuiltinTests.driverWarning(t, d("")))
        assertNull(BuiltinTests.driverWarning(t, d("0.1.0-rc3")))
        assertNull(BuiltinTests.driverWarning(game("own game"), d("Mesa 26.3.0")))
    }

    // ---- shortcut files

    @Test fun oldShortcutFileLoadsAndUnknownFieldsSurvive() {
        val file = """{"id":"g1","name":"NFS","exe":"/s.exe","env":{"A":"1"},"driver":"panvk-kbase-26.3.1","fex":"Stability","hudV":1,"future":{"x":[1,2]}}"""
        val s = ShortcutStore.fromJson(JSONObject(file))
        assertEquals(emptyMap<String, String>(), s.components)
        assertEquals("panvk-kbase-26.3.1", s.driver)
        val saved = ShortcutStore.toJson(s.copy(components = mapOf("DXVK" to "v1", "Later" to "v2")), JSONObject(file))
        assertEquals("[1,2]", saved.getJSONObject("future").getJSONArray("x").toString())
        val again = ShortcutStore.fromJson(JSONObject(saved.toString()))
        assertEquals(mapOf("DXVK" to "v1", "Later" to "v2"), again.components) // also a type this version does not know
        assertEquals(s, again.copy(components = emptyMap()))
        assertFalse(ShortcutStore.toJson(s, JSONObject(saved.toString())).has("components"))
    }

    // ---- release lists

    /** Else they stay English in every language. */
    @Test fun sentencesOfTheSourcesAreInTheResources() {
        val known = ComponentSources.SENTENCES.map { Lang.en(it) }
        assertEquals(known.toSet(), sources.flatMap { listOf(it.fits, it.note) }.toSet())
        assertEquals("a sentence of another version", ComponentSources.shown("a sentence of another version"))
    }

    private val sources by lazy { ComponentSources.parseSources(File("src/main/assets/component-sources.json").readText()) }

    private fun asset(repo: String, name: String, id: Int, digest: String? = "sha256:" + "a".repeat(64), host: String = "https://github.com") = JSONObject()
        .put("id", id).put("name", name).put("size", 1000).put("updated_at", "2026-12-08T10:00:00Z").put("uploader", JSONObject())
        .put("digest", digest ?: JSONObject.NULL).put("browser_download_url", "$host/$repo/releases/download/t/$name")

    @Test fun releaseListGivesOnlyMatchingFilesOfTheRepository() {
        val src = sources.first { it.repo == "Arihany/WinlatorWCPHub" && it.tag == "DXVK-ARM64EC" && !it.test }
        val answer = JSONObject().put("tag_name", "DXVK-ARM64EC").put("body", "text").put("assets", JSONArray()
            .put(asset(src.repo, "dxvk-arm64ec-2.7.1.wcp", 1))
            .put(asset(src.repo, "dxvk-arm64ec-3.2.1.wcp", 2, digest = null))
            .put(asset(src.repo, "dxvk-arm64ec-2.4.1-pre-reg.wcp", 3))
            .put(asset(src.repo, "dxvk-arm64ec-3.1.wcp", 4, host = "https://example.com"))
            .put(asset("other/repo", "dxvk-arm64ec-3.0.wcp", 5)))
        val offers = ComponentSources.parseReleases(ComponentSources.reduce(answer.toString()), src)
        assertEquals(listOf("dxvk-arm64ec-3.2.1.wcp", "dxvk-arm64ec-2.7.1.wcp"), offers.map { it.asset }) // newest first
        assertNull(offers[0].sha256)
        assertEquals("a".repeat(64), offers[1].sha256)
        assertEquals("dxvk-arm64ec-3.2.1_2", offers[0].versionName)
        assertEquals("2026-12-08", offers[0].date)
    }

    @Test fun releaseListSkipsDraftsAndReadsPrereleases() {
        val src = sources.first { it.repo == "doitsujin/dxvk" }
        fun rel(tag: String, id: Int) = JSONObject().put("tag_name", tag)
            .put("assets", JSONArray().put(asset(src.repo, "dxvk-${tag.drop(1)}.tar.gz", id)).put(asset(src.repo, "dxvk-native-${tag.drop(1)}-steamrt-sniper.tar.gz", id + 100)))
        val list = JSONArray().put(rel("v3.3", 1).put("draft", true)).put(rel("v3.2.1", 2).put("prerelease", true)).put(rel("v3.2", 3))
        val offers = ComponentSources.parseReleases(ComponentSources.reduce(list.toString()), src)
        assertEquals(listOf("dxvk-3.2.1.tar.gz", "dxvk-3.2.tar.gz"), offers.map { it.asset })
        assertTrue(offers[0].prerelease)
        assertTrue(ComponentSources.parseReleases(ComponentSources.reduce("[]"), src).isEmpty())
    }

    @Test fun shippedSourcesMatchRealFileNames() {
        fun types(name: String) = sources.filter { it.asset.matches(name) }.map { it.type }.distinct()
        assertEquals(listOf("Box64"), types("wowbox64-0.4.2.wcp"))
        assertEquals(listOf("Box64"), types("WOWBox64-0.4.5-e1776cc77.wcp"))
        assertEquals(emptyList<String>(), types("Bionic-Box64-0.4.5-e1776cc77.wcp")) // the Linux program
        assertEquals(listOf("FEXCore"), types("FEXCore-2612.wcp"))
        assertEquals(listOf("VKD3D"), types("vkd3d-proton-3.0b.tar.zst"))
        assertEquals(listOf(ComponentChoice.DRIVER), types("libvulkan_panfrost-android-aarch64.so"))
        assertEquals(emptyList<String>(), types("libvulkan_panfrost-glibc-aarch64.so"))
        assertTrue(sources.all { it.type in ComponentChoice.TYPES || it.type == ComponentChoice.DRIVER })
    }

    @Test fun warnsAboutNewFexOnly() {
        assertNull(ComponentChoice.warning("FEXCore", "FEXCore-2611_261200001"))
        assertNotNull(ComponentChoice.warning("FEXCore", "FEXCore-2612_5"))
        assertNotNull(ComponentChoice.warning("FEXCore", "2701.1"))
        assertNull(ComponentChoice.warning("FEXCore", "2611.1"))
        assertNull(ComponentChoice.warning("DXVK", "2701"))
    }

    // ---- archives

    private fun zip(vararg names: String): File = tmp.newFile().also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for (n in names) { z.putNextEntry(ZipEntry(n)); z.write(ByteArray(1000)); z.closeEntry() } }
    }

    private fun tarGz(vararg names: String): File = tmp.newFile().also { f ->
        TarArchiveOutputStream(GZIPOutputStream(f.outputStream())).use { t ->
            for (n in names) { t.putArchiveEntry(TarArchiveEntry(n, true).apply { size = 1000 }); t.write(ByteArray(1000)); t.closeArchiveEntry() }
        }
    }

    @Test fun archivesCannotWriteOutsideTheirFolder() {
        for (bad in listOf("../evil.dll", "a/../../evil.dll", "/evil.dll")) for (archive in listOf(zip(bad), tarGz(bad))) {
            val dest = File(tmp.newFolder(), "dest")
            assertThrows("$bad", SecurityException::class.java) { ComponentPackage.unpack("DXVK", archive, dest) }
            assertFalse(File(dest.parentFile, "evil.dll").exists())
        }
        for (good in listOf(zip("x/a.dll"), tarGz("x/a.dll")))
            assertEquals(1000L, File(ComponentPackage.unpack("DXVK", good, File(tmp.newFolder(), "dest")), "x/a.dll").length())
    }

    @Test fun unpackingStopsAtTheLimitAndOnCancel() {
        assertThrows(SecurityException::class.java) { SafeZip.unpack(zip("a", "b"), tmp.newFolder(), maxBytes = 1500) }
        assertThrows(SecurityException::class.java) { ContentManager.extractTar(tarGz("a", "b").inputStream(), tmp.newFolder(), maxBytes = 1500) }
        assertThrows(IllegalStateException::class.java) { ComponentPackage.unpack("DXVK", zip("a"), tmp.newFolder()) { throw IllegalStateException("cancelled") } }
    }

    // ---- layouts

    /** The start of a PE file for [machine], enough for PeInfo.arch. */
    private fun pe(f: File, machine: Int) {
        val b = ByteArray(1024)
        fun put(o: Int, v: Int, n: Int) { for (i in 0 until n) b[o + i] = (v shr (8 * i)).toByte() }
        put(0x3C, 0x40, 4); put(0x40, 0x4550, 4); put(0x44, machine, 2); put(0x54, 0xF0, 2); put(0x58, 0x20b, 2)
        f.parentFile!!.mkdirs(); f.writeBytes(b)
    }

    @Test fun officialDxvkLayoutBecomesOurs() {
        val raw = tmp.newFolder()
        for (n in ComponentPrefix.DLLS.getValue("DXVK")) { pe(File(raw, "dxvk-3.2.1/x64/$n"), 0xAA64); pe(File(raw, "dxvk-3.2.1/x32/$n"), 0x14c) }
        val folders = sources.first { it.repo == "doitsujin/dxvk" }.folders
        // Wrong processor in the 64-bit folder: refused.
        assertThrows(UserMessage::class.java) { ComponentPackage.assemble("DXVK", raw, folders, "v", "", File(tmp.newFolder(), "out")) }
        for (n in ComponentPrefix.DLLS.getValue("DXVK")) pe(File(raw, "dxvk-3.2.1/x64/$n"), 0xA641)
        val out = ComponentPackage.assemble("DXVK", raw, folders, "v", "", File(tmp.newFolder(), "out"))
        assertEquals(10, ComponentPrefix.files("DXVK", out).size)
        assertTrue(ContentManager.isComplete(InstalledContent("DXVK", "v", "", out)))
    }

    @Test fun foreignBox64PackageBecomesOurs() {
        val raw = tmp.newFolder()
        pe(File(raw, "wowbox64.dll"), 0xAA64)
        File(raw, "profile.json").writeText("""{"type":"WOWBox64","versionName":"0.4.2","files":[{"source":"wowbox64.dll","target":"${'$'}{system32}/wowbox64.dll"}]}""")
        val out = ComponentPackage.assemble("Box64", raw, emptyMap(), "v", "", File(tmp.newFolder(), "out"))
        assertTrue(File(out, "system32/wowbox64.dll").isFile)
        assertEquals("Box64", JSONObject(File(out, "profile.json").readText()).getString("type"))
        assertEquals("Box64", ContentManager.typeName("Wowbox64"))
        assertEquals("Box64EC", ContentManager.typeName("Box64EC"))
    }

    @Test fun unexpectedLayoutIsRefused() {
        assertThrows(UserMessage::class.java) {
            ComponentPackage.assemble("DXVK", tmp.newFolder().also { File(it, "readme.txt").writeText("x") }, emptyMap(), "v", "", File(tmp.newFolder(), "out"))
        }
    }

    // ---- the Wine prefix

    @Test fun switchingVersionsNeverMixesTheirFiles() {
        val win = tmp.newFolder("windows"); val wine = tmp.newFolder("wine")
        File(wine, "lib/wine/aarch64-windows").mkdirs()
        File(wine, "lib/wine/aarch64-windows/d3d8.dll").writeText("wine")
        val a = content("aaaa", dlls = listOf("system32/d3d8.dll", "system32/d3d11.dll", "syswow64/d3d11.dll"))
        val b = content("bbbb", dlls = listOf("system32/d3d11.dll")) // same size, fewer files
        fun text(n: String) = File(win, n).takeIf { it.isFile }?.readText()
        assertEquals(3, ComponentPrefix.apply("DXVK", a.dir, win, wine))
        assertEquals(0, ComponentPrefix.apply("DXVK", a.dir, win, wine))
        ComponentPrefix.apply("DXVK", b.dir, win, wine)
        assertEquals(listOf("wine", "bbbb", null), listOf("system32/d3d8.dll", "system32/d3d11.dll", "syswow64/d3d11.dll").map(::text))
        File(win, "system32/d3d11.dll").writeText("aaaa") // an interrupted switch is completed by the next start
        assertEquals(1, ComponentPrefix.apply("DXVK", b.dir, win, wine))
        assertEquals("bbbb", text("system32/d3d11.dll"))
        assertTrue(win.walk().none { it.name.endsWith(".panplay-tmp") })
    }

    @Test fun fullStorageStopsTheSwitchBeforeTheFirstFile() {
        val win = tmp.newFolder("windows"); val wine = tmp.newFolder("wine")
        val a = content("aaaa"); val b = content("bbbb")
        ComponentPrefix.apply("DXVK", a.dir, win, wine)
        assertThrows(java.io.IOException::class.java) { ComponentPrefix.apply("DXVK", b.dir, win, wine, free = 7) }
        assertEquals("aaaa", File(win, "system32/d3d11.dll").readText())
        assertEquals(2, ComponentPrefix.apply("DXVK", b.dir, win, wine, free = 8)) // still pending, the next start does it
        assertEquals("bbbb", File(win, "system32/d3d11.dll").readText())
    }

    @Test fun fexToBox64AndBack() {
        val win = tmp.newFolder("windows"); val wine = tmp.newFolder("wine")
        val fex = content("2611.1", "FEXCore", dlls = listOf("system32/libarm64ecfex.dll", "system32/libwow64fex.dll"))
        val box = content("0.4.5", "Box64", dlls = listOf("system32/wowbox64.dll"))
        assertEquals(2, ComponentPrefix.apply("FEXCore", fex.dir, win, wine))
        assertEquals(1, ComponentPrefix.apply("Box64", box.dir, win, wine))
        assertEquals(0, ComponentPrefix.apply("FEXCore", fex.dir, win, wine)) // both stay, the registry chooses

        val reg = "WINE REGISTRY\n\n[Software\\\\Microsoft\\\\Wow64\\\\x86] 1767\n#time=1d\n@=\"libwow64fex.dll\"\n\n[Other]\n@=\"keep\"\n"
        val boxed = ContainerManager.withWow64Emulator(reg, "wowbox64.dll")
        assertEquals(reg.replace("libwow64fex.dll", "wowbox64.dll"), boxed)
        assertEquals(reg, ContainerManager.withWow64Emulator(boxed, "libwow64fex.dll"))
    }

    @Test fun packageCannotPlaceOtherFiles() {
        val dir = tmp.newFolder()
        File(dir, "x.dll").writeText("x"); File(dir.parentFile, "outside.dll").writeText("x")
        File(dir, "profile.json").writeText("""{"files":[{"source":"x.dll","target":"${'$'}{system32}/kernel32.dll"},
            {"source":"x.dll","target":"${'$'}{system32}/../d3d11.dll"},{"source":"../outside.dll","target":"${'$'}{system32}/d3d11.dll"}]}""")
        assertTrue(ComponentPrefix.files("DXVK", dir).isEmpty())
    }

    // ---- game loop

    @Test fun gameLoopFixesVersionsWithoutTheUsersChoices() {
        val c = GameLoopMath.parseConfig(JSONObject("""{"components":{"DXVK":"a","VKD3D":"v"},"driver":"bundled",
            "envSets":{"x":{"components":{"DXVK":"c"},"driver":"d2"}},
            "tasks":{"t":{"shortcut":"s","components":{"DXVK":"b"},"driver":"d1"},"u":{"shortcut":"s"}},
            "scenarios":{"1":{"tasks":["t","u"],"envSets":["default","x"]}}}"""))
        val p = GameLoopMath.passes(c, 1)
        assertEquals(listOf("b", "c", "a", "c"), p.map { GameLoopMath.passComponents(c, it)["DXVK"] })
        assertEquals(listOf("d1", "d2", "bundled", "d2"), p.map { GameLoopMath.passDriver(c, it) })
        assertEquals("v", GameLoopMath.passComponents(c, p[0])["VKD3D"])
        // Every other type is set to PanPlay's build, so the global choice of the user never counts.
        assertEquals(ComponentChoice.TYPES.toSet(), GameLoopMath.passComponents(c, p[0]).keys)
        assertEquals(ComponentChoice.OWN, GameLoopMath.passComponents(c, p[0])["FEXCore"])
        assertThrows(IllegalArgumentException::class.java) {
            GameLoopMath.parseConfig(JSONObject("""{"components":{"dxvk":"a"},"tasks":{"t":{"shortcut":"s"}},"scenarios":{"1":{"tasks":["t"]}}}"""))
        }
    }

    /** Without an entry PanPlay takes its own build for an import: it is never cleaned up and the user's choice of ours misses it. */
    @Test fun everyVersionWeShipCountsAsOurs() {
        val known = shipped + ("Proton" to ContentManager.SHIPPED_PROTON)
        for (e in ContentManager.CATALOG.filter { it.type != "imagefs" })
            assertTrue("add ${e.type} ${e.versionName} of the catalog to ContentManager.SHIPPED", e.versionName in known[e.type].orEmpty())

        val names = known.flatMap { (type, versions) -> versions.keys.map { "$type-$it".lowercase() } }
        val bundled = JSONObject(File("bundled-components.json").readText()).getJSONArray("components")
        assertTrue(bundled.length() > 1)
        for (n in 0 until bundled.length()) {
            val file = bundled.getJSONObject(n).getString("file")
            if (!file.startsWith("imagefs")) assertTrue("add $file of bundled-components.json to ContentManager.SHIPPED", file.lowercase().removeSuffix(".wcp") in names)
        }
    }
}
