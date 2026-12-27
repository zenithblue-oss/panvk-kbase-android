// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import androidx.annotation.StringRes
import com.winlator.xserver.Window
import com.winlator.xserver.WindowManager
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** What a start is doing. Each one comes from what has really happened, in this order. */
enum class LoadStep(@param:StringRes val text: Int) {
    FILES(R.string.load_files), WINE(R.string.load_wine), STEAM(R.string.load_steam), SIGN_IN(R.string.load_sign_in), GAME(R.string.load_game), PICTURE(R.string.load_picture)
}

enum class SessionPhase { LOADING, PLAYING, CLOSING, RESULT }

/**
 * A session as its pages show it, see [SessionPages]. [started]: its thread runs, so that a stop has to go through [ContainerManager].
 * [stopped]: by the user. [result] and [collect], which saves the logs now: for the page that stays after a crash. [logs]: the
 * folder of the logs page to open, after session number [count] of [GameSession].
 */
data class SessionView(
    val id: Int, val name: String, val game: Shortcut?, val since: Long = System.nanoTime(), val phase: SessionPhase = SessionPhase.LOADING,
    val load: LoadStep = LoadStep.FILES, val started: Boolean = false, val stopped: Boolean = false, val saving: Boolean = false,
    val result: RunResult? = null, val collect: (() -> File)? = null, val logs: String? = null, val count: Int = 0
) {
    val step get() = Lang.s(if (phase == SessionPhase.LOADING) load.text else if (saving) R.string.end_logs else R.string.end_programs)
    /** A window of a Windows program can appear, and no page may cover it. */
    val waits get() = started && (phase == SessionPhase.LOADING || phase == SessionPhase.CLOSING && !stopped && !saving)
}

/** What follows when the session is over. */
enum class AfterSession { BACK, LOGS, RESULT }

/**
 * [silent]: a question or another problem is on the screen, or the app was swiped away. [stopped]: by the user. [ran]: Wine was started.
 * [failed]: the game crashed or did not start.
 */
internal fun afterSession(logging: Boolean, silent: Boolean, stopped: Boolean, ran: Boolean, failed: Boolean) = when {
    silent || stopped && !ran -> AfterSession.BACK
    logging -> AfterSession.LOGS
    failed -> AfterSession.RESULT // also after a stop: a game that lost the GPU stands still, and the user ends it
    else -> AfterSession.BACK
}

/** The session whose pages are shown. Null: none, or one without pages (test loop, Wine tools). Any thread. */
object SessionFlow {
    val view = MutableStateFlow<SessionView?>(null)
    private val ids = AtomicInteger()

    /** From the tap on Play. Goes on with the page of the same start, if it is still there. */
    fun begin(name: String, game: Shortcut?): Int {
        val new = SessionView(ids.incrementAndGet(), name, game)
        view.update { if (it != null && it.phase == SessionPhase.LOADING && !it.started && it.name == name && it.game?.id == game?.id) it else new }
        return view.value?.id ?: new.id
    }

    /** Whether the pages are still those of session [id]. The user can cancel a start, or leave the exit page. */
    fun holds(id: Int) = view.value?.id == id

    private fun change(id: Int, to: (SessionView) -> SessionView?) = view.update { if (it?.id == id) to(it) else it }

    fun started(id: Int) = change(id) { it.copy(started = true) }

    fun step(step: LoadStep) = view.update { if (it?.phase == SessionPhase.LOADING && it.started && step > it.load) it.copy(load = step) else it }

    val waits get() = view.value?.waits == true

    /** One of the pages is over the game: keys and the gamepad are for the page. */
    val covers get() = view.value.let { it != null && it.phase != SessionPhase.PLAYING }

    /** Returns when the game that runs now has ended, or seems to have. Never for a session without pages. */
    suspend fun awaitEnd() {
        val own = view.value?.id ?: awaitCancellation()
        view.first { it?.id != own || it.phase != SessionPhase.PLAYING }
    }

    /** The first picture, or a window after the programs seemed to be over. */
    fun picture() = view.update { if (it?.waits == true) it.copy(phase = SessionPhase.PLAYING) else it }

    /**
     * The end begins. [byUser]: stopped. A start that has nothing running yet is only dropped, and only by the user: what ends then is
     * the update of the Windows files before it.
     */
    fun closing(byUser: Boolean = false) = view.update {
        when {
            it == null || it.phase == SessionPhase.RESULT -> it
            !it.started -> if (byUser) null else it
            else -> it.copy(phase = SessionPhase.CLOSING, stopped = it.stopped || byUser)
        }
    }

    /** A question or a message comes instead of the start that is being prepared. */
    fun drop() = view.update { if (it?.started == false) null else it }

    /** The user has stopped the session, maybe before Wine ran. */
    val stopped get() = view.value?.stopped == true

    fun saving(id: Int) = change(id) { it.copy(phase = SessionPhase.CLOSING, saving = true) }
    fun openLogs(id: Int, dir: String, count: Int) = change(id) { it.copy(logs = dir, count = count) }
    fun result(id: Int, result: RunResult, collect: (() -> File)?) =
        change(id) { it.copy(phase = SessionPhase.RESULT, result = result, collect = collect) }
    fun clear(id: Int) = change(id) { null }

    /** The end takes too long: away with the page. Not while a logs page waits until the app is on the screen again. */
    fun giveUp(id: Int) = change(id) { if (it.phase == SessionPhase.CLOSING && it.logs == null) null else it }
}

/** Tells [SessionFlow] about the first window that a program shows. Called with a lock of the X server: it must not wait. */
class PictureWatch : WindowManager.OnWindowModificationListener {
    private val drawn: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    override fun onUpdateWindowContent(window: Window) {
        if (!SessionFlow.waits) return
        drawn += window.id
        if (visible(window)) SessionFlow.picture()
    }

    override fun onMapWindow(window: Window) {
        if (!SessionFlow.waits) return
        SessionFlow.step(LoadStep.PICTURE)
        if (hasDrawn(window)) SessionFlow.picture() // drawn before it was shown
    }

    private fun visible(w: Window) = w.parent != null && w.isInputOutput && w.width > 1 && w.height > 1 && w.mapState == Window.MapState.VIEWABLE
    private fun hasDrawn(w: Window): Boolean = w.id in drawn && visible(w) || w.children.any { hasDrawn(it) }
}
