package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RegFileTest {
    private val v5 = "Windows Registry Editor Version 5.00\r\n\r\n[HKEY_CURRENT_USER\\Software]"

    @Test fun acceptsKnownHeaders() {
        assertTrue(ContainerManager.isRegFile(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + v5.toByteArray(Charsets.UTF_16LE).copyOf(78)))
        assertTrue(ContainerManager.isRegFile(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + v5.toByteArray()))
        assertTrue(ContainerManager.isRegFile(v5.toByteArray()))
        assertTrue(ContainerManager.isRegFile("REGEDIT4\r\n".toByteArray()))
    }

    @Test fun graphicsNullIsOnlyAddedToARegistryFile() {
        val f = java.io.File.createTempFile("user", ".reg")
        try {
            val text = "WINE REGISTRY Version 2\n\n[Environment]\n\"A\"=\"\u00e9\"\n"
            f.writeText(text, Charsets.ISO_8859_1)
            ContainerManager.setGraphicsNull(f)
            assertTrue(f.readText(Charsets.ISO_8859_1) == text + "\n[Software\\\\Wine\\\\Drivers]\n\"Graphics\"=\"null\"\n")
            f.writeText("")
            ContainerManager.setGraphicsNull(f)
            assertTrue(f.length() == 0L)
        } finally { f.delete() }
    }

    @Test fun readsX11ValuesFromUserReg() {
        val head = "WINE REGISTRY Version 2\n#arch=win64\n\n"
        val key = "[Software\\\\Wine\\\\X11 Driver]"
        val both = "\"GrabPointer\"=\"N\"\n\"UseEGL\"=\"Y\"\n"
        assertTrue(ContainerManager.hasX11Values("$head$key 1791799511\n#time=1dd5a312b279616\n$both\n[Volatile]\n\"A\"=\"B\"\n"))
        assertFalse(ContainerManager.hasX11Values(head)) // the key is gone
        assertFalse(ContainerManager.hasX11Values("$head$key\n\"GrabPointer\"=\"N\"\n"))
        assertFalse(ContainerManager.hasX11Values("$head$key\n\n[Software\\\\Wine\\\\Other]\n$both")) // same names in another key
        assertTrue(ContainerManager.hasX11Values("$head$key\n\"GrabPointer\"=\"Y\"\n\n$key\n$both")) // the later one wins
        assertFalse(ContainerManager.hasX11Values("$head$key\n$both\n$key\n\"GrabPointer\"=\"Y\"\n"))
    }

    /** What Wine does with the value: it takes the escapes out, cuts at commas and adds the link as the last argument. */
    @Test fun webLinksArePrintedWithoutTheirSecrets() {
        val command = ContainerManager.BROWSER_VALUE.removePrefix("\"Browsers\"=\"").removeSuffix("\"").replace("\\\"", "\"")
        assertFalse(',' in command)
        val (shell, script, name) = Regex("(\\S+ -c) \"([^\"]*)\" (\\S+)").matchEntire(command)!!.destructured
        assertEquals("/system/bin/sh -c", shell)
        fun printed(link: String) = ProcessBuilder("sh", "-c", script, name, link).start().inputStream.bufferedReader().readText()
        assertEquals("Web page not opened: https://www.epicgames.com/id/authorize\n", printed("https://www.epicgames.com/id/authorize?code=secret&a=b#c"))
        assertEquals("Web page not opened: https://example.com/a\n", printed("https://example.com/a#token=secret?x"))
        assertEquals("Web page not opened: https://example.com/${'$'}(id);`id`\n", printed("https://example.com/${'$'}(id);`id`")) // text, never a command
    }

    @Test fun rejectsOthers() {
        assertFalse(ContainerManager.isRegFile("MZ\u0090\u0000".toByteArray()))
        assertFalse(ContainerManager.isRegFile(ByteArray(0)))
        assertFalse(ContainerManager.isRegFile(v5.toByteArray(Charsets.UTF_16LE))) // UTF-16 without BOM
    }
}
