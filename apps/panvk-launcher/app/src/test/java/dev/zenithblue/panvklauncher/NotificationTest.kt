// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.NotificationManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTest {
    init { englishTexts() }

    @Test fun gameDetails() {
        val used = mapOf("Proton" to "11.0-2-arm64ec", "DXVK" to "3.1.1-5", "VKD3D" to "3.0.1", "FEXCore" to "2611.1")
        fun lines(api: String) = gameLines(used, "Mesa PanVK — 27.0.0", api)
        val driver = listOf(GameLine.DRIVER to "Mesa PanVK — 27.0.0")
        val proton = listOf(GameLine.PROTON to "Proton v11.0-2-arm64ec")
        assertEquals(driver + (GameLine.API to "DXVK v3.1.1-5, vkd3d-proton v3.0.1") + proton, lines(RenderApi.AUTO))
        assertEquals(driver + (GameLine.API to "DXVK v3.1.1-5") + proton, lines(RenderApi.DXVK))
        assertEquals(driver + (GameLine.API to "vkd3d-proton v3.0.1") + proton, lines(RenderApi.VKD3D))
        assertEquals("the game uses neither", driver + proton, lines(RenderApi.VULKAN))
        val gl = driver + (GameLine.API to "OpenGL (Mesa Zink v26.2.4-1)") + proton
        for (api in listOf(RenderApi.OPENGL, RenderApi.WINED3D, RenderApi.AUTO)) // Auto: an OpenGL game was found
            assertEquals(api, gl, gameLines(used + (RenderApi.MESA_TYPE to "26.2.4-1"), "Mesa PanVK — 27.0.0", api))
        assertEquals("switched off, missing or not known", emptyList<Pair<GameLine, String>>(), gameLines(mapOf("Proton" to "none", "DXVK" to "none"), "", RenderApi.AUTO))
    }

    @Test fun gameStartNeverOpensAndroidsQuestion() {
        assertTrue("new installation", wouldAsk(33, enabled = false, channels = 0))
        assertFalse("already asked", wouldAsk(36, enabled = false, channels = 1))
        assertFalse("allowed", wouldAsk(36, enabled = true, channels = 0))
        assertFalse("Android 12 does not ask", wouldAsk(32, enabled = false, channels = 0))
    }

    @Test fun logsPageNeverCoversTheNextGame() {
        assertTrue("nothing new was started", logsMayOpen(starts = 0, running = false))
        assertFalse("the next game is being prepared", logsMayOpen(starts = 1, running = false))
        assertFalse("the next game runs", logsMayOpen(starts = 1, running = true))
        assertFalse("Wine Explorer or a test loop runs", logsMayOpen(starts = 0, running = true))
    }

    @Test fun oldLogsPageClosesWithTheNextGame() = runBlocking {
        val ended = GameSession.count.value
        for (session in listOf(ended, ended + 5)) { // the second: from before a restart of the app
            val page = launch(start = CoroutineStart.UNDISPATCHED) { GameSession.awaitNext(session) }
            assertTrue("no new game", page.isActive)
            GameSession.set(null, "/next.exe")
            withTimeout(5000) { page.join() }
        }
        withTimeout(5000) { GameSession.awaitNext(ended) } // the game started before the page was there
    }

    @Test fun logsOfTheNextGameStay() {
        val dir = java.nio.file.Files.createTempDirectory("gfx").toFile()
        try {
            for ((name, time) in listOf("old_d3d11.log" to 1_000_000L, "last_dxgi.log" to 2_000_000L, "next_d3d11.log" to 2_001_000L))
                java.io.File(dir, name).apply { writeText("x"); assertTrue(setLastModified(time)) }
            java.io.File(dir, "folder").apply { mkdir(); setLastModified(1_000_000L) }
            assertEquals(setOf("old_d3d11.log", "last_dxgi.log"), SessionLogs.filesUntil(dir, 2_000_000L).map { it.name }.toSet())
            assertEquals("no such folder", 0, SessionLogs.filesUntil(java.io.File(dir, "none"), 2_000_000L).size)
        } finally { dir.deleteRecursively() }
    }

    @Test fun blockedNotifications() {
        assertTrue("for the app", notificationsBlocked(false, NotificationManager.IMPORTANCE_LOW))
        assertTrue("for the downloads", notificationsBlocked(true, NotificationManager.IMPORTANCE_NONE))
        assertFalse(notificationsBlocked(true, NotificationManager.IMPORTANCE_LOW))
        assertFalse("before the first download", notificationsBlocked(true, null))
    }
}
