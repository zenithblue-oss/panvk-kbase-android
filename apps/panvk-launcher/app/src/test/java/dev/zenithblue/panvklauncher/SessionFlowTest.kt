// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SessionFlowTest {
    init { englishTexts() }

    @Before @After fun none() { SessionFlow.view.value = null }

    private val phase get() = SessionFlow.view.value?.phase
    private fun started() = SessionFlow.begin("Game", null).also { SessionFlow.started(it) }

    @Test fun startToPictureToEnd() {
        val id = started()
        assertEquals("Preparing Windows files", SessionFlow.view.value?.step)
        SessionFlow.step(LoadStep.GAME)
        SessionFlow.step(LoadStep.WINE) // never back
        assertEquals("Starting the game", SessionFlow.view.value?.step)
        SessionFlow.picture()
        assertEquals(SessionPhase.PLAYING, phase)
        SessionFlow.step(LoadStep.PICTURE)
        assertEquals(SessionPhase.PLAYING, phase)
        SessionFlow.closing()
        assertEquals("Ending Windows programs", SessionFlow.view.value?.step)
        SessionFlow.saving(id)
        assertEquals("Saving logs", SessionFlow.view.value?.step)
        SessionFlow.openLogs(id, "dir", 3)
        SessionFlow.giveUp(id) // the logs page still has to open
        assertEquals("dir", SessionFlow.view.value?.logs)
        SessionFlow.clear(id)
        assertNull(SessionFlow.view.value)
    }

    @Test fun launcherOpensAWindowAfterItsEnd() {
        started()
        SessionFlow.closing()
        SessionFlow.picture()
        assertEquals(SessionPhase.PLAYING, phase)
        SessionFlow.closing(byUser = true)
        SessionFlow.picture() // a dying program must not bring the game back
        assertEquals(SessionPhase.CLOSING, phase)
        assertTrue(SessionFlow.stopped)
    }

    @Test fun awaitEndReturnsWithTheGame() = runBlocking {
        fun waiter() = launch(Dispatchers.Unconfined) { SessionFlow.awaitEnd() }
        val none = waiter()
        val id = started()
        SessionFlow.picture()
        assertFalse(none.isCompleted) // a session without pages
        none.cancel()
        val ends = listOf({ SessionFlow.closing() }, { SessionFlow.result(id, RunResult("Crashed", bad = true), null) }, { SessionFlow.clear(id) })
        for (end in ends) {
            SessionFlow.view.value = SessionView(id, "Game", null, phase = SessionPhase.PLAYING, started = true)
            val w = waiter()
            assertFalse(w.isCompleted)
            end()
            assertTrue(w.isCompleted)
        }
    }

    @Test fun cancelBeforeAndAfterTheThreadRuns() {
        val id = SessionFlow.begin("Game", null)
        SessionFlow.step(LoadStep.GAME)
        SessionFlow.picture()
        SessionFlow.closing() // all three from the update of the Windows files
        assertEquals("Preparing Windows files", SessionFlow.view.value?.step)
        SessionFlow.closing(byUser = true)
        assertFalse(SessionFlow.holds(id))
        started()
        SessionFlow.closing(byUser = true)
        assertEquals(SessionPhase.CLOSING, phase)
        SessionFlow.closing() // Wine ends after it: still stopped by the user
        assertTrue(SessionFlow.stopped)
    }

    @Test fun oneStartKeepsItsPage() {
        val id = SessionFlow.begin("Game", null)
        assertEquals(id, SessionFlow.begin("Game", null))
        SessionFlow.started(id)
        SessionFlow.drop() // only a start that is being prepared
        assertTrue(SessionFlow.holds(id))
        assertTrue(SessionFlow.begin("Other", null) != id)
        SessionFlow.clear(id) // late, from the old session
        assertEquals("Other", SessionFlow.view.value?.name)
        SessionFlow.drop()
        assertNull(SessionFlow.view.value)
    }

    @Test fun crashPageStays() {
        val id = started()
        SessionFlow.result(id, RunResult("Crashed", bad = true), null)
        SessionFlow.closing(byUser = true)
        SessionFlow.picture()
        SessionFlow.giveUp(id)
        assertEquals(SessionPhase.RESULT, phase)
    }

    @Test fun whatFollows() {
        fun after(logging: Boolean, silent: Boolean = false, stopped: Boolean = false, ran: Boolean = true, failed: Boolean = false) =
            afterSession(logging, silent, stopped, ran, failed)
        assertEquals(AfterSession.LOGS, after(true))
        assertEquals(AfterSession.LOGS, after(true, stopped = true))
        assertEquals(AfterSession.LOGS, after(true, failed = true))
        assertEquals(AfterSession.LOGS, after(true, ran = false, failed = true))
        assertEquals(AfterSession.BACK, after(false))
        assertEquals(AfterSession.RESULT, after(false, stopped = true, failed = true)) // stopped after the GPU was lost
        assertEquals(AfterSession.RESULT, after(false, failed = true))
        assertEquals(AfterSession.RESULT, after(false, ran = false, failed = true))
        assertEquals(AfterSession.BACK, after(true, stopped = true, ran = false, failed = true)) // cancelled
        assertEquals(AfterSession.BACK, after(true, silent = true, failed = true))
    }

    @Test fun wineItselfIsNoGame() {
        assertFalse(ContainerManager.isGame("C:\\windows\\system32\\services.exe\u0000"))
        assertFalse(ContainerManager.isGame("C:\\windows\\system32\\winedevice.exe\u0000-k\u0000"))
        assertFalse(ContainerManager.isGame("/data/x/bin/wineserver\u0000"))
        assertFalse(ContainerManager.isGame(""))
        assertTrue(ContainerManager.isGame("Z:\\games\\My Game\\Game.EXE\u0000-window\u0000"))
        assertTrue(ContainerManager.isGame("something"))
    }
}
