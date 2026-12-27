// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.io.IOException

/** The pages of a new installation, in this order. The names are stored. */
enum class FirstPage { LANGUAGE, WELCOME, SETUP, ACCESS, DONE }

/** In place of a page: the person has been through all of them. */
private const val FINISHED = "finished"
/** After the name of [FirstPage.SETUP]: the set-up was running when the app ended. It then goes on by itself. */
private const val BEGUN = " begun"

/**
 * The page to open with, null: the app itself. Only the container counts as "has used PanPlay before": settings can come out of a backup.
 * [mark]: what these pages have stored, null if they were never there. It wins, because a set-up that was killed leaves half a container.
 * [container]: there are Windows files, also damaged or unfinished ones, which have questions of their own.
 * [bundled]: this APK can set itself up. [test]: started by adb with a program to run.
 */
internal fun firstPage(mark: String?, container: Boolean, bundled: Boolean, test: Boolean): FirstPage? = when {
    test || !bundled || mark == FINISHED -> null
    mark != null -> FirstPage.entries.find { it.name == mark.removeSuffix(BEGUN) } ?: FirstPage.LANGUAGE
    container -> null
    else -> FirstPage.LANGUAGE
}

/** Bytes on the storage: what the set-up still writes, and what is free. */
class Space(val need: Long, val free: Long) {
    val short get() = free < need
    /** Rounded so that "needs 3.0, has 3.0" cannot be on the screen when it is too little. */
    val needText get() = Words(R.string.unit_gb_tenth, (need + 99_999_999) / 100_000_000 / 10.0)
    val freeText get() = Words(R.string.unit_gb_tenth, free / 100_000_000 / 10.0)
}

/**
 * Where a new installation is. It outlives the activity, so that a turned phone finds the running set-up again.
 * The work itself is in LauncherApp, which starts when [running] becomes true. [save] stores the mark for [firstPage].
 * [again]: only shown once more, from the settings, with finished Windows files. Then nothing is set up and nothing is stored, see [showAgain].
 */
class FirstStart(page: FirstPage?, begun: Boolean = false, val again: Boolean = false, private val save: (String) -> Unit) {
    var page by mutableStateOf(page); private set
    val open get() = page != null
    var running by mutableStateOf(begun && page == FirstPage.SETUP); private set
    /** Read at display, in the language of that moment. */
    var failed by mutableStateOf<(() -> String)?>(null); private set
    /** 0 to 1, of the compressed bytes of all bundled components. 1: Windows is prepared now. */
    var unpacked by mutableFloatStateOf(0f)
    /** The component that is unpacked now. */
    var part by mutableStateOf<Words?>(null)
    /** System.nanoTime() */
    var since = System.nanoTime(); private set
    /** What the person has chosen for damaged Windows files, for the next try. */
    var fix = Fix.NONE to false; private set

    fun go(to: FirstPage) {
        page = to
        save(to.name)
    }

    /** False: the back key must not do anything here. */
    val canGoBack get() = !running && (again && open || page == FirstPage.WELCOME || page == FirstPage.SETUP || page == FirstPage.DONE)
    fun back() { if (canGoBack) if (page == FirstPage.LANGUAGE) finish() else go(FirstPage.entries[page!!.ordinal - 1]) }

    fun begin(fix: Fix = Fix.NONE, ours: Boolean = false) {
        if (running || again || page != FirstPage.SETUP) return
        this.fix = fix to ours
        failed = null
        unpacked = 0f
        since = System.nanoTime()
        save(FirstPage.SETUP.name + BEGUN)
        running = true
    }

    /** The person sees [why], so the next start of the app waits for the button. */
    fun fail(why: () -> String) {
        save(FirstPage.SETUP.name)
        failed = why
        running = false
    }

    fun succeeded() {
        failed = null
        running = false
        if (page == FirstPage.SETUP) go(FirstPage.ACCESS)
    }

    fun finish() {
        save(FINISHED)
        page = null
    }

    companion object {
        /** The pages once more. Not [current], and without a mark: after a kill the app opens as always. */
        fun showAgain() = FirstStart(FirstPage.LANGUAGE, again = true) {}

        /** One unpacking of the bundled components at a time, also when Android makes the activity again. */
        val unpacking = Mutex()
        private var current: FirstStart? = null

        /** Not in the backup: on a new phone the set-up has to run again. */
        private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "first-start")
        private fun mark(ctx: Context) = try { file(ctx).readText() } catch (_: IOException) { null }

        /** The person has been through the pages, and has answered there what the app else asks at its start. */
        fun finished(ctx: Context) = mark(ctx) == FINISHED

        /** Android's question about notifications waits for the fourth page, and "Later" there counts: it comes with the first download then. */
        fun asks(ctx: Context) = current?.open == true ||
            finished(ctx) && ctx.getSystemService(NotificationManager::class.java).let { wouldAsk(Build.VERSION.SDK_INT, it.areNotificationsEnabled(), it.notificationChannels.size) }

        private fun hasContainer(filesDir: File) = ContainerRescue.isPending(filesDir) ||
            listOf("container", "containers").any { !File(filesDir, it).list().isNullOrEmpty() } // the Files app makes an empty one

        /** From the start of the activity. [test]: see [firstPage]. */
        fun of(ctx: Context, test: Boolean): FirstStart {
            if (!test) current?.takeIf { it.open }?.let { return it }
            val app = ctx.applicationContext
            val mark = mark(app)
            val bundled = ContentManager.bundledAsset(app, ContentManager.CATALOG.first()) != null
            return FirstStart(firstPage(mark, hasContainer(app.filesDir), bundled, test), mark?.endsWith(BEGUN) == true) {
                // With a full storage the pages go on without the mark. A later start then begins with the first one.
                try { ContainerManager.replaceText(file(app), it) } catch (_: IOException) {}
            }.also { current = it }
        }
    }
}
