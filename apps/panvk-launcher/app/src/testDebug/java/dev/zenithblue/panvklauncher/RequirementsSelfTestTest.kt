// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class RequirementsSelfTestTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun wipeDeletesOnlyItsOwnFolder() {
        val kept = listOf("container/.wine/user.reg", "contents/Proton/wine").map { File(tmp.root, it).apply { parentFile!!.mkdirs(); writeText("user's") } }
        val own = File(tmp.root, "reqtest")
        File(own, "container/.wine/drive_c/users").mkdirs()
        File(own, "container/.wine/drive_c/users/a").writeText("x")
        Files.createSymbolicLink(File(own, "contents").toPath(), File(tmp.root, "contents").toPath())
        RequirementsSelfTest.wipe(tmp.root)
        assertFalse(own.exists())
        for (f in kept) assertEquals("user's", f.readText())
        RequirementsSelfTest.wipe(tmp.root) // nothing there
    }

    /** A release build takes src/main and src/release only. */
    @Test fun releaseHasNoTraceOfIt() {
        val trace = Regex("reqtest|RequirementsSelfTest|SelfTestCleaner")
        val src = File("src")
        assertTrue(trace.containsMatchIn(File(src, "debug/AndroidManifest.xml").readText()))
        val text = setOf("kt", "java", "xml", "json", "txt", "cpp", "c", "h")
        val release = listOf("main", "release").flatMap { File(src, it).walkTopDown() }.filter { it.isFile }
        assertTrue(release.size > 100)
        for (f in release) assertFalse(f.path, trace.containsMatchIn(f.path) || f.extension in text && trace.containsMatchIn(f.readText()))
        // No build script moves the debug files into another build.
        assertFalse(Regex("src/debug|reqtest").containsMatchIn(File("build.gradle.kts").readText()))
    }
}
