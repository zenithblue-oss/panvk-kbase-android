// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BindlessTestTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(vararg names: String): File = tmp.newFile().also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for (n in names) { z.putNextEntry(ZipEntry(n)); z.write(n.toByteArray()); z.closeEntry() } }
    }

    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @Test fun unpacksWindowsPaths() {
        val z = zip("BindlessDeferred\\a.exe", "Content\\Models\\b.fbx")
        val out = File(tmp.root, "out")
        BindlessZip.unpack(z, out, sha(z))
        assertEquals("BindlessDeferred\\a.exe", File(out, "BindlessDeferred/a.exe").readText())
        assertTrue(File(out, "Content/Models/b.fbx").isFile)
    }

    @Test fun wrongHashWritesNothing() {
        val out = File(tmp.root, "out")
        assertThrows(SecurityException::class.java) { BindlessZip.unpack(zip("a.txt"), out) }
        val z = zip("a.txt")
        val good = sha(z)
        z.appendBytes(byteArrayOf(0))
        assertThrows(SecurityException::class.java) { BindlessZip.unpack(z, out, good) }
        assertFalse(out.exists())
    }

    @Test fun rejectsPathsOutsideTheFolder() {
        for (n in listOf("../evil.txt", "..\\evil.txt", "a\\..\\..\\evil.txt", "/evil.txt", "\\evil.txt", "../out2/evil.txt")) {
            val z = zip(n)
            assertThrows(n, SecurityException::class.java) { BindlessZip.unpack(z, File(tmp.root, "out"), sha(z)) }
        }
        assertFalse(File(tmp.root, "evil.txt").exists())
        assertFalse(File(tmp.root, "out2").exists())
    }
}
