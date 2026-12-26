package dev.zenithblue.panvklauncher

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class RenderApiTest {
    init { englishTexts() }

    /** Smallest PE32+ with one section holding an import table for [dlls] (and [extra] bytes appended, e.g. engine markers). */
    private fun pe(dlls: List<String>, extra: ByteArray = ByteArray(0)): File {
        val b = ByteBuffer.allocate(0x400 + 0x1000).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(0, 0x5a4d); b.putInt(0x3c, 0x40)
        b.putInt(0x40, 0x4550); b.putShort(0x44, 0x8664.toShort()); b.putShort(0x46, 1); b.putShort(0x54, 0xF0.toShort())
        val opt = 0x58
        b.putShort(opt, 0x20b)
        b.putInt(opt + 112 + 8, 0x1000) // import directory RVA
        b.putInt(opt + 112 + 12, (dlls.size + 1) * 20)
        val sec = opt + 0xF0
        b.putInt(sec + 8, 0x1000); b.putInt(sec + 12, 0x1000); b.putInt(sec + 16, 0x1000); b.putInt(sec + 20, 0x400)
        var name = 0x400 + (dlls.size + 1) * 20
        dlls.forEachIndexed { i, d ->
            b.putInt(0x400 + i * 20 + 12, 0x1000 + (name - 0x400))
            d.toByteArray().forEachIndexed { k, c -> b.put(name + k, c) }
            name += d.length + 1
        }
        val out = ByteArrayOutputStream().apply { write(b.array()); write(extra) }
        return File.createTempFile("pe_", ".exe").apply { deleteOnExit(); writeBytes(out.toByteArray()) }
    }

    /** A game folder: path to the imports of the program there, or null for an empty folder. */
    private fun folder(vararg files: Pair<String, List<String>?>): File {
        val dir = java.nio.file.Files.createTempDirectory("game").toFile()
        for ((path, dlls) in files) File(dir, path).let { f ->
            if (dlls == null) f.mkdirs() else { f.parentFile!!.mkdirs(); pe(dlls).copyTo(f) }
        }
        return dir
    }
    private fun detect(dir: File, exe: String) = RenderApi.detect(File(dir, exe).path)

    @Test fun readsImports() {
        val f = pe(listOf("KERNEL32.dll", "OPENGL32.dll"))
        assertEquals(setOf("kernel32.dll", "opengl32.dll"), PeInfo.imports(f.path))
        assertEquals("x86_64", PeInfo.arch(f.path))
    }

    @Test fun detectsApiFromImports() {
        assertEquals("opengl", RenderApi.detect(pe(listOf("OPENGL32.dll", "GDI32.dll")).path).api)
        assertEquals("d3d11", RenderApi.detect(pe(listOf("d3d11.dll", "dxgi.dll", "opengl32.dll")).path).api)
        assertEquals("d3d12", RenderApi.detect(pe(listOf("D3D12.dll", "d3d11.dll")).path).api)
        assertEquals("d3d9", RenderApi.detect(pe(listOf("d3d9.dll", "ddraw.dll")).path).api)
        assertEquals("ddraw", RenderApi.detect(pe(listOf("DDRAW.dll")).path).api)
        assertEquals("vulkan", RenderApi.detect(pe(listOf("vulkan-1.dll")).path).api)
        assertNull(RenderApi.detect(pe(listOf("KERNEL32.dll")).path).api)
    }

    @Test fun autoGivesRenpyOpenGl() {
        val g = folder("DDLC.exe" to listOf("KERNEL32.dll"), "lib/windows-i686/DDLC.exe" to listOf("python27.dll"), "renpy" to null, "game" to null)
        for (exe in listOf("DDLC.exe", "lib/windows-i686/DDLC.exe")) {
            val d = detect(g, exe)
            assertEquals(true, RenderApi.wantsGl(RenderApi.AUTO, d))
            assertEquals("Auto: OpenGL, Ren'Py game", d.auto)
            assertEquals("a choice of the user stays", false, RenderApi.wantsGl(RenderApi.DXVK, d))
        }
        val py3 = folder("Game.exe" to listOf("KERNEL32.dll"), "lib/py3-windows-x86_64/libEGL.dll" to listOf("d3d9.dll"), "renpy" to null)
        assertEquals("opengl", detect(py3, "Game.exe").api)
    }

    @Test fun autoLooksIntoTheGamesOwnDlls() {
        val gl = detect(folder("Game.exe" to listOf("KERNEL32.dll", "Engine.dll"), "engine.dll" to listOf("OPENGL32.dll")), "Game.exe")
        assertEquals("Auto: OpenGL, the game uses OpenGL", gl.auto)
        assertEquals("not used by the program", null,
            detect(folder("Game.exe" to listOf("KERNEL32.dll"), "other.dll" to listOf("OPENGL32.dll")), "Game.exe").api)
    }

    /** These get what they got before the look at engines and DLLs: DXVK or vkd3d-proton, and no OpenGL. */
    @Test fun autoLeavesDirect3dGames() {
        fun check(api: String?, exe: String, vararg files: Pair<String, List<String>?>) {
            val d = detect(folder(*files), exe)
            assertEquals("$exe ${files.toList()}", api, d.api)
            assertEquals(false, RenderApi.wantsGl(RenderApi.AUTO, d))
        }
        val glDll = "engine.dll" to listOf("OPENGL32.dll")
        for ((dll, api) in listOf("d3d8.dll" to "d3d8", "d3d9.dll" to "d3d9", "d3d10.dll" to "d3d10", "d3d11.dll" to "d3d11", "d3d12.dll" to "d3d12", "ddraw.dll" to "ddraw"))
            check(api, "Game.exe", "Game.exe" to listOf(dll, "engine.dll"), glDll)
        check(null, "Game.exe", "Game.exe" to listOf("engine.dll"), "engine.dll" to listOf("d3d9.dll", "OPENGL32.dll")) // both
        check(null, "Game.exe", "Game.exe" to listOf("engine.dll", "gl.dll"), "engine.dll" to listOf("d3d11.dll"), "gl.dll" to listOf("OPENGL32.dll"))
        check("d3d11", "Game.exe", "Game.exe" to listOf("UnityPlayer.dll"), "UnityPlayer.dll" to listOf("OPENGL32.dll"), "Game_Data" to null)
        check("d3d11", "G/Binaries/Win64/Game.exe", "G/Binaries/Win64/Game.exe" to listOf("KERNEL32.dll"))
        check(null, "Launcher.exe", "Launcher.exe" to listOf("KERNEL32.dll"), "Game.exe" to listOf("d3d9.dll"), glDll)
        assertEquals("Auto: DXVK, the game uses Direct3D 9", RenderApi.Detected("d3d9", null).auto)
        assertEquals("Auto: DXVK and Vulkan, the game does not say what it uses", RenderApi.Detected(null, null).auto)
    }

    @Test fun detectsGodotMajor() {
        fun marks(vararg s: String) = s.joinToString("\u0000").toByteArray()
        val g3 = RenderApi.detect(pe(listOf("OPENGL32.dll"), marks("Godot Engine", "  --video-driver <driver>")).path)
        assertEquals("Godot 3", g3.engine); assertEquals("OpenGL (Godot 3)", g3.text)
        val g4 = RenderApi.detect(pe(listOf("KERNEL32.dll"), marks("Godot Engine", "--rendering-driver")).path)
        assertEquals("Godot 4", g4.engine)
        assertEquals(listOf("--rendering-driver", "vulkan"), RenderApi.godotArgs(RenderApi.VULKAN, g4))
        assertEquals(emptyList<String>(), RenderApi.godotArgs(RenderApi.VULKAN, g3))
    }

    @Test fun overridesAppendOnly() {
        assertEquals("", RenderApi.overrides(RenderApi.AUTO))
        assertEquals(true, RenderApi.overrides(RenderApi.WINED3D).startsWith(";"))
        assertEquals(RenderApi.OPENGL, RenderApi.Detected("opengl", null).suggested)
        assertEquals(RenderApi.AUTO, RenderApi.norm("bogus"))
    }

    @Test fun usedFromLogs() {
        val dir = java.nio.file.Files.createTempDirectory("ra").toFile()
        val d11 = File(dir, "Game_d3d11.log").apply { writeText("x") }
        assertEquals("DXVK (D3D11)", RenderApi.used(listOf(d11, File(dir, "Game_dxgi.log")), "", false, false))
        assertEquals("OpenGL (Zink)", RenderApi.used(emptyList(), "trace:loaddll:build_module Loaded L\"C:\\\\windows\\\\system32\\\\opengl32.dll\"", true, false))
        assertEquals("cnc-ddraw", RenderApi.used(emptyList(), "", false, true))
    }

    /** "lastApi" of a shortcut and "api" of a session.json, as PanPlay 1.4.0 wrote them. */
    @Test fun storedApis() {
        for (old in listOf("", "DXVK (D3D9/D3D11)", "DXVK (D3D11) + OpenGL failed (no GL driver)", "VKD3D (D3D12) + cnc-ddraw", "WineD3D (OpenGL via Zink)"))
            assertEquals(old, RenderApi.usedText(old))
        assertEquals("OpenGL failed (no GL driver)", RenderApi.used(emptyList(), "0024:err:wgl:X OpenGL support is disabled", glActive = true, cncSwapped = false))
    }

    @Test fun shortNames() = assertEquals(listOf("Auto", "DXVK", "VKD3D", "WineD3D-Zink", "OpenGL", "Vulkan", "cnc-ddraw"), RenderApi.options.map { RenderApi.name(it.first) })
}
