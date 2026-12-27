// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ShownGpuTest {
    init { englishTexts() }

    private val gt1030 = ShownGpu.choice("gt1030", ShownGpu.AS_CARD)
    private val own = ShownGpu.choice(ShownGpu.OWN, ShownGpu.AS_CARD)
    private val track = "dxvk.trackPipelineLifetime = False; "
    private fun ids(api: String, vendor: String, device: String, name: String) =
        "$api.customVendorId = $vendor; $api.customDeviceId = $device; $api.customDeviceDesc = \"$name\""
    private fun Map<String, String>.dxvk() = getValue("DXVK_CONFIG")

    @Test fun theDefault() = assertEquals(
        mapOf(
            "DXVK_CONFIG" to track + ids("dxgi", "10de", "1d01", "NVIDIA GeForce GT 1030") + "; " + ids("d3d9", "10de", "1d01", "NVIDIA GeForce GT 1030") +
                "; dxgi.maxDeviceMemory = 2047; dxgi.maxSharedMemory = 1024; d3d9.maxAvailableMemory = 2047",
            "WINE_D3D_CONFIG" to "VideoPciVendorID=0x10de,VideoPciDeviceID=0x1d01,VideoMemorySize=2047",
            "force_gl_vendor" to "NVIDIA Corporation", "force_gl_renderer" to "NVIDIA GeForce GT 1030/PCIe/SSE2",
            ContainerManager.EXTRA_DLL_OVERRIDES to ";nvapi,nvapi64,nvcuda=d"
        ), ShownGpu.env(gt1030, gl = true)
    )

    @Test fun everyCard() {
        for (c in ShownGpu.cards) {
            val e = ShownGpu.env(ShownGpu.choice(c.id, ShownGpu.AS_CARD), gl = true)
            assertTrue(c.id, ids("dxgi", c.vendor, c.device, c.name) in e.dxvk() && ids("d3d9", c.vendor, c.device, c.name) in e.dxvk())
            assertTrue(c.id, "dxgi.maxDeviceMemory = ${c.gb * 1024 - 1};" in e.dxvk())
            assertTrue(c.id, e.getValue("force_gl_renderer").startsWith(c.name))
            assertEquals(c.id, c.vendor == "10de", ContainerManager.EXTRA_DLL_OVERRIDES in e)
        }
        assertFalse("force_gl_vendor" in ShownGpu.env(gt1030)) // a Direct3D game
    }

    @Test fun theOwnGpuIsAsBefore() {
        assertEquals(emptyMap<String, String>(), ShownGpu.env(own, mapOf("DXVK_CONFIG" to "a = 1"), gl = true))
        assertEquals(
            mapOf("DXVK_CONFIG" to track + "dxgi.maxDeviceMemory = 2048; dxgi.maxSharedMemory = 1024; dxvk.numCompilerThreads = 2"),
            ShownGpu.env(own, capMb = 2048, more = listOf("dxvk.numCompilerThreads = 2"))
        )
    }

    @Test fun memory() {
        fun max(c: ShownGpu.Choice, cap: Int? = null) = Regex("dxgi.maxDeviceMemory = (\\d+)").find(ShownGpu.env(c, capMb = cap).dxvk())?.groupValues?.get(1)
        assertEquals("6143", max(ShownGpu.choice("gt1030", "6")))
        assertEquals("4095", max(ShownGpu.choice(ShownGpu.OWN, "4")))
        assertEquals("2048", max(ShownGpu.choice("gtx1650", ShownGpu.AS_CARD), 2048)) // Unity
        assertEquals("4095", max(ShownGpu.choice("gtx1650", "4"), 2048)) // an amount was chosen
        assertTrue("d3d9.maxAvailableMemory = 4095" in ShownGpu.env(ShownGpu.choice("gt1030", "6")).dxvk())
    }

    @Test fun ownSettingsWin() {
        val env = ShownGpu.env(gt1030, mapOf("DXVK_CONFIG" to "dxgi.maxDeviceMemory = 512; dxgi.customDeviceId = 1234")).dxvk()
        assertTrue(env, env.endsWith("; dxgi.maxDeviceMemory = 512; dxgi.customDeviceId = 1234"))
        assertEquals(env, 1, Regex("dxgi\\.custom").findAll(env).count())
        assertTrue(env, "d3d9.customVendorId = 10de" in env)

        val file = ShownGpu.env(gt1030, conf = "# dxgi.maxDeviceMemory = 0\r\nd3d9.customVendorId = 8086\r\n").dxvk()
        assertTrue(file, "dxgi.maxDeviceMemory = 2047" in file && "dxgi.customVendorId" in file)
        assertFalse(file, "d3d9.custom" in file)

        assertEquals("VideoPciDeviceID=1,VideoMemorySize=2047", ShownGpu.env(gt1030, mapOf("WINE_D3D_CONFIG" to "VideoPciDeviceID=1"))["WINE_D3D_CONFIG"])
        assertNull(ShownGpu.env(gt1030, mapOf("force_gl_vendor" to "x"), gl = true)["force_gl_renderer"])
        for (u in listOf(mapOf("DXVK_ENABLE_NVAPI" to "1"), mapOf("WINEDLLOVERRIDES" to "nvapi64=n"))) assertNull(ShownGpu.env(gt1030, u)[ContainerManager.EXTRA_DLL_OVERRIDES])
    }

    @Test fun rulesOfDxvkForSomeGames() {
        fun of(exe: String, c: ShownGpu.Choice = gt1030) = ShownGpu.env(c, exes = listOf("/g/Launcher.exe", exe))["DXVK_CONFIG"].orEmpty()
        assertTrue("dxgi.customDeviceId = 67ef" in of("/g/Skyrim/TESV.exe"))
        assertTrue("1c82" in of("/g/Skyrim/TESV.exe", ShownGpu.choice("gtx1050ti", ShownGpu.AS_CARD, gameCard = "gtx1050ti")))
        assertFalse("custom" in of("/g/The Sims 2/TSBin/Sims2.exe"))
        assertFalse("max" in of("/g/GTAIV.exe"))
        assertTrue("1d01" in of("/g/game.exe"))
        assertTrue("67ef" in of("/g/Perilous Warp/system64/game.exe"))
    }

    @Test fun aGameOverridesTheGlobalSetting() {
        val g = Shortcut(id = "g1", name = "Game", exe = "/g/game.exe", gpu = "rx460", gpuMemory = "3")
        val back = ShortcutStore.fromJson(JSONObject(ShortcutStore.toJson(g).toString()))
        assertEquals("rx460" to "3", back.gpu to back.gpuMemory)
        val unknown = ShortcutStore.fromJson(ShortcutStore.toJson(g.copy(gpu = "rtx9090", gpuMemory = "99")))
        assertEquals("" to "", unknown.gpu to unknown.gpuMemory)
        assertEquals("AMD Radeon RX 460, 3 GB", ShownGpu.choice("gt1030", "1", back.gpu, back.gpuMemory).text)
        assertEquals("NVIDIA GeForce GT 1030, 1 GB", ShownGpu.choice("gt1030", "1").text)
        assertEquals("NVIDIA GeForce GT 1030, 2 GB", ShownGpu.choice("gt1030", "1", gameMemory = ShownGpu.AS_CARD).text)
        assertEquals("This device's own GPU", ShownGpu.choice("gt1030", ShownGpu.AS_CARD, gameCard = ShownGpu.OWN).text)
    }

    @Test fun testsSeeTheOwnGpu() =
        assertEquals(listOf(true, true, false), listOf(ShownGpu.isTest("builtin-d3d11-dxcube", false), ShownGpu.isTest("g1", true), ShownGpu.isTest("g1", false)))

    @Test fun theSettingsAreAFile() {
        val settings = ShownGpu.env(gt1030).dxvk()
        assertTrue(settings.length >= 260) // DXVK would ignore it as a variable
        val lines = ShownGpu.file(settings, "d3d9.maxFrameRate = 30\n").lines()
        assertEquals("dxvk.trackPipelineLifetime = False", lines.first())
        assertTrue("dxgi.customDeviceDesc = \"NVIDIA GeForce GT 1030\"" in lines && "d3d9.customVendorId = 10de" in lines)
        assertEquals(listOf("d3d9.maxAvailableMemory = 2047", "d3d9.maxFrameRate = 30", ""), lines.takeLast(3))
    }

    @Test fun theFileOfDxvk() {
        val dir = Files.createTempDirectory("conf").toFile()
        try {
            val drives = dir.resolve("dosdevices"); File(drives, "d:").mkdirs() // resolve() takes "d:" for a root
            dir.resolve("dxvk.conf").writeText("a"); dir.resolve("game.exe").writeText(""); File(drives, "d:/my.conf").writeText("b")
            assertEquals("a", ShownGpu.conf(dir, "", drives))
            assertEquals("b", ShownGpu.conf(dir, "D:\\my.conf", drives))
            assertEquals("a", ShownGpu.conf(null, dir.path + "/dxvk.conf", drives))
            assertEquals("", ShownGpu.conf(dir, "none.conf", drives))
            assertEquals(listOf(dir.path + "/game.exe"), ShownGpu.exes(dir.resolve("game.exe")))
        } finally { dir.deleteRecursively() }
    }
}
