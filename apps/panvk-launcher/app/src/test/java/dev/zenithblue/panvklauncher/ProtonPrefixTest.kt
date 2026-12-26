// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class ProtonPrefixTest {
    init { englishTexts() }
    @get:Rule val tmp = TemporaryFolder()

    private val files get() = tmp.root
    private val save get() = File(files, "container/.wine/drive_c/users/xuser/Documents/save.dat")
    private val extra get() = ProtonPrefix.folder(files, "10.0-custom", "panplay")
    private val link get() = File(extra, ".wine/drive_c/users")

    private fun original() { save.parentFile!!.mkdirs(); save.writeText("save") }

    @Test fun originalPrefixStaysWithItsProton() {
        assertEquals(File(files, "container"), ProtonPrefix.folder(files, "panplay", "panplay"))
        assertEquals(File(files, "containers/10.0-custom"), extra)
        // The original prefix can also belong to an import of the user.
        assertEquals(File(files, "container"), ProtonPrefix.folder(files, "10.0-custom", "10.0-custom"))
        assertEquals(File(files, "containers/panplay"), ProtonPrefix.folder(files, "panplay", "10.0-custom"))
        for (bad in listOf("", ".", "..", "../container", "a/b", "/a"))
            assertThrows(bad, IllegalArgumentException::class.java) { ProtonPrefix.folder(files, bad, "panplay") }
    }

    @Test fun savesAreSharedAndASecondCallChangesNothing() {
        original()
        repeat(2) {
            ProtonPrefix.linkUsers(files, extra)
            assertTrue(Files.isSymbolicLink(link.toPath()))
            assertFalse(Files.readSymbolicLink(link.toPath()).isAbsolute)
            assertEquals("save", File(link, "xuser/Documents/save.dat").readText())
        }
        File(link, "xuser/new.dat").writeText("new")
        assertEquals("new", File(files, "container/.wine/drive_c/users/xuser/new.dat").readText())
        ProtonPrefix.linkUsers(files, File(files, "container")) // the owner never links to itself
        assertFalse(Files.isSymbolicLink(File(files, "container/.wine/drive_c/users").toPath()))
    }

    @Test fun aWrongLinkIsReplacedAndItsTargetKept() {
        original()
        val other = File(tmp.newFolder("other"), "keep.dat").apply { writeText("keep") }
        link.parentFile!!.mkdirs()
        Files.createSymbolicLink(link.toPath(), other.parentFile!!.toPath())
        ProtonPrefix.linkUsers(files, extra)
        assertEquals(save.canonicalPath, File(link, "xuser/Documents/save.dat").canonicalPath)
        assertEquals("keep", other.readText())
    }

    @Test fun aRealUsersFolderIsReportedAndNeverDeleted() {
        original()
        val own = File(link, "xuser/own.dat").apply { parentFile!!.mkdirs(); writeText("own") }
        assertThrows(UserMessage::class.java) { ProtonPrefix.linkUsers(files, extra) }
        assertThrows(UserMessage::class.java) { ProtonPrefix.delete(files, extra) }
        assertEquals("own", own.readText())
        assertEquals("save", save.readText())
    }

    @Test fun aRealUsersFolderCanBeMovedAndThenLinked() {
        original()
        for (name in listOf("users-from-10.0-custom", "users-from-10.0-custom-2")) {
            File(link, "xuser/own.dat").apply { parentFile!!.mkdirs(); writeText(name) }
            assertEquals(link, ProtonPrefix.ownUsers(extra))
            assertEquals(File(files, "container/$name"), ProtonPrefix.moveOwnUsers(files, extra))
            assertEquals(name, File(files, "container/$name/xuser/own.dat").readText())
            ProtonPrefix.linkUsers(files, extra)
            assertNull(ProtonPrefix.ownUsers(extra))
            assertNull(ProtonPrefix.moveOwnUsers(files, extra)) // a link stays
            assertEquals("save", File(link, "xuser/Documents/save.dat").readText())
            Files.delete(link.toPath())
        }
        assertNull(ProtonPrefix.moveOwnUsers(files, File(files, "container"))) // never the shared one
        assertEquals("save", save.readText())
    }

    @Test fun missingOriginalPrefixIsReported() {
        assertThrows(UserMessage::class.java) { ProtonPrefix.linkUsers(files, extra) }
        assertFalse(extra.exists())
    }

    @Test fun deletingAPrefixLeavesTheSaves() {
        original()
        ProtonPrefix.linkUsers(files, extra)
        File(extra, ".wine/system.reg").writeText("reg")
        File(extra, ContainerCheck.STARTED).writeText("")
        assertTrue(ContainerCheck.isHalfMade(extra)) // the saves behind the link do not count
        val outside = File(tmp.newFolder("outside"), "keep.dat").apply { writeText("keep") }
        File(extra, ".wine/dosdevices").mkdirs()
        Files.createSymbolicLink(File(extra, ".wine/dosdevices/z:").toPath(), outside.parentFile!!.toPath()) // Wine's z: is a link to /
        ProtonPrefix.delete(files, extra)
        assertFalse(extra.exists())
        assertEquals("save", save.readText())
        assertEquals("keep", outside.readText())
    }

    @Test fun onlyExtraPrefixesCanBeDeleted() {
        original()
        for (f in listOf("container", "containers", "containers/..", "containers/a/b", "contents"))
            assertThrows(f, IllegalArgumentException::class.java) { ProtonPrefix.delete(files, File(files, f)) }
        assertEquals("save", save.readText())
    }
}
