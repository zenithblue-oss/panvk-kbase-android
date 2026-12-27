// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.time.Duration
import kotlin.coroutines.CoroutineContext

/** What a page of Compose offers to TalkBack, and so to a test. */
internal fun nodes(a: ComponentActivity): List<SemanticsNode> = generateSequence(listOf<View>(a.window.decorView)) { l -> l.flatMap { v -> (v as? ViewGroup)?.let { g -> List(g.childCount) { g.getChildAt(it) } }.orEmpty() }.ifEmpty { null } }
    .flatten().filterIsInstance<RootForTest>().toList().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }

/** The pages of the first start, alone and in the app. Pictures of all of them: app/build/outputs/pictures/first-*.png */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [NoNativeCode::class], qualifiers = "w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstStartScreenTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val sdk = Build.VERSION.SDK_INT

    @Before fun start() {
        // Else a page with an endless animation asks for frame after frame, and the time stands still.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        // Compose keeps the clock of the first test of a process, and no later test would see a change.
        val clock = ReflectionHelpers.getStaticField<Lazy<CoroutineContext>>(AndroidUiDispatcher::class.java, "Main\$delegate")
        clock.value // so that the next line is not overwritten
        val fresh = ReflectionHelpers.callConstructor(AndroidUiDispatcher::class.java, ClassParameter.from(Choreographer::class.java, Choreographer.getInstance()), ClassParameter.from(Handler::class.java, Handler(Looper.getMainLooper())))
        ReflectionHelpers.setField(clock, "_value", fresh + fresh.frameClock)
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 29) // the glass of GlassPage needs a GPU, and Robolectric does not know the storage access of Android 11
        ReflectionHelpers.setStaticField(FirstStart::class.java, "current", null)
        ReflectionHelpers.setStaticField(Lang::class.java, "english", ReflectionHelpers.getStaticField(Lang::class.java, "none"))
        Lang.init(app)
        StoragePromptState.askedThisProcess = false
        SettingsView.close()
        shadowOf(manager).setNotificationsEnabled(false)
    }
    @After fun end() { ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk) }

    private class Phone(val mali: Boolean = true, val name: String = "Mali-G615 MC6", var free: Long = 45_230_000_000) : FirstPhone(RuntimeEnvironment.getApplication()) {
        var filesAllowed = false
        var notes: Boolean? = false
        override fun mali() = mali
        override fun gpu() = name
        override fun space() = Space(3_016_260_672, free)
        override fun files() = filesAllowed
        override fun askFiles(legacy: () -> Unit) { filesAllowed = true }
        override fun notifications() = notes
        override fun askNotifications() { notes = true }
    }

    private fun wait(times: Int = 6) = repeat(times) { Thread.sleep(20); Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200)) }

    private fun <A : ComponentActivity> with(c: org.robolectric.android.controller.ActivityController<A>, block: (A) -> Unit) = try { block(c.get()) } finally { c.pause().stop().destroy(); wait(1) }
    private fun page(first: FirstStart, phone: Phone = Phone(), mode: String = "dark", block: (ComponentActivity) -> Unit) = with(Robolectric.buildActivity(ComponentActivity::class.java).setup()) { a ->
        a.setContent { PanvkTheme(mode, false) { Surface { FirstStartPages(first, phone, listOf("[12:00:00] a line of the log")) { first.finish() } } } }
        wait()
        block(a)
    }

    private fun SemanticsNode.words() = (config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()).joinToString(" | ")
    private fun words(a: ComponentActivity) = nodes(a).joinToString("\n") { it.words() }
    private fun press(a: ComponentActivity, text: String) {
        val n = nodes(a).filter { it.config.getOrNull(SemanticsActions.OnClick) != null && it.words().split(" | ").first() == text }
        assertEquals("$text in\n${words(a)}", 1, n.size)
        assertNull("$text is enabled", n[0].config.getOrNull(SemanticsProperties.Disabled))
        n[0].config[SemanticsActions.OnClick].action!!()
        wait()
    }

    @Test fun throughThePages() {
        Lang.set("")
        val marks = mutableListOf<String>()
        val first = FirstStart(FirstPage.LANGUAGE) { marks += it }
        val phone = Phone()
        page(first, phone) { a ->
            val rows = nodes(a).filter { it.config.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.RadioButton }
            assertEquals("every language once", Lang.ALL.size, rows.size)
            assertEquals("that of the phone first", "English", rows[0].words())
            assertTrue(rows[0].config[SemanticsProperties.Selected])
            assertTrue("Page 1 of 5" in words(a))
            press(a, "Deutsch")
            assertEquals("de", Lang.tag)
            assertTrue("the note", Lang.s(R.string.first_language_note) in words(a))
            press(a, "English")
            assertEquals("follows the phone", "", Lang.choice)
            assertFalse(Lang.s(R.string.first_language_note) in words(a))
            press(a, "Continue")
            assertTrue(words(a), "Found on this device: Mali-G615 MC6" in words(a))
            press(a, "Continue")
            assertTrue(words(a), "Needs 3.1 GB of free space. This device has 45.2 GB." in words(a))
            press(a, "Set up now")
            assertTrue(first.running)
            first.part = Words(R.string.component_proton)
            first.unpacked = 0.62f
            wait()
            val step = nodes(a).single { "Unpacking Windows files" in it.words() }
            assertEquals("spoken as a percent", 0.62f, step.config[SemanticsProperties.ProgressBarRangeInfo].current)
            assertNull("without chatter", step.config.getOrNull(SemanticsProperties.LiveRegion))
            a.onBackPressedDispatcher.onBackPressed(); wait()
            assertEquals("no way back now", FirstPage.SETUP, first.page)
            assertFalse(a.isFinishing)
            assertTrue("nothing to press", nodes(a).none { it.config.getOrNull(SemanticsActions.OnClick) != null })
            first.unpacked = 1f; wait()
            assertTrue(words(a), "Copying system files" in words(a) && "Working for" in words(a))
            first.succeeded(); wait()
            press(a, "Later")
            assertFalse("Later asks for nothing", phone.filesAllowed || phone.notes == true)
            press(a, "Open PanPlay")
            assertNull(first.page)
            assertEquals(listOf("WELCOME", "SETUP", "SETUP begun", "ACCESS", "DONE", "finished"), marks)
        }
    }

    @Test fun tooLittleSpaceThenEnough() {
        val first = FirstStart(FirstPage.SETUP) {}
        val phone = Phone(free = 1_450_000_000)
        page(first, phone) { a ->
            assertTrue(words(a), "The set-up needs 3.1 GB, but only 1.4 GB are free." in words(a))
            press(a, "Check again")
            assertFalse("does not start", first.running)
            phone.free = 9_000_000_000
            press(a, "Check again")
            assertFalse(words(a), "Not enough free space" in words(a))
            press(a, "Set up now")
            assertTrue(first.running)
            first.fail { "The reason." }; wait()
            assertTrue(words(a), "The reason." in words(a))
            press(a, "Show the log")
            val log = ShadowDialog.getLatestDialog()
            assertTrue(log.isShowing)
            log.dismiss()
            press(a, "Try again")
            assertTrue(first.running && first.failed == null)
        }
    }

    @Test fun phoneWithoutMali() {
        val first = FirstStart(FirstPage.WELCOME) {}
        page(first, Phone(mali = false, name = "Adreno (TM) 740")) { a ->
            assertTrue(words(a), "Games will not run on this device." in words(a))
            press(a, "Continue")
            assertEquals("may still go on", FirstPage.SETUP, first.page)
        }
        page(FirstStart(FirstPage.WELCOME) {}, Phone(name = "")) { a -> assertTrue("without a name only what is known", "A Mali GPU was found on this device." in words(a)) }
    }

    @Test fun access() {
        val first = FirstStart(FirstPage.ACCESS) {}
        val phone = Phone()
        page(first, phone) { a ->
            assertEquals("a button for each", 2, nodes(a).count { it.words() == "Allow" })
            nodes(a).first { it.words() == "Allow" }.config[SemanticsActions.OnClick].action!!(); wait()
            assertTrue(phone.filesAllowed)
            press(a, "Allow")
            assertEquals(true, phone.notes)
            press(a, "Continue")
            assertEquals(FirstPage.DONE, first.page)
        }
        page(FirstStart(FirstPage.ACCESS) {}, Phone().apply { notes = null }) { a -> assertFalse("Android 12 does not ask", "Notifications" in words(a)) }
    }

    private val launcher get() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    private fun open(i: Intent = launcher) = Robolectric.buildActivity(MainActivity::class.java, i).setup().also { wait() }
    /** The one of the running activity. */
    private fun current() = ReflectionHelpers.getStaticField<FirstStart?>(FirstStart::class.java, "current")

    @Test fun newInstallationInTheApp() {
        Lang.set("de") // out of a backup
        with(open()) { a ->
            Lang.set("en")
            assertEquals(FirstPage.LANGUAGE, current()!!.page)
            assertNull("no dialog over the pages", ShadowDialog.getLatestDialog())
            assertFalse(StoragePromptState.askedThisProcess)
            assertTrue("Android does not ask yet", manager.notificationChannels.isEmpty())
            assertTrue(WhatsNew.shouldShow(app))
            current()!!.go(FirstPage.DONE)
            wait(); draw("first-app-done", a.window.decorView); wait() // drawing measures the new page; no screen does it here
            press(a, "Open PanPlay")
            assertFalse("not on a new installation", WhatsNew.shouldShow(app))
            assertNull(ShadowDialog.getLatestDialog())
            assertFalse("the Games page", SettingsView.open)
            assertTrue(words(a), "PanPlay" in words(a))
        }
        with(open()) {
            assertNull("the next start", current()!!.page)
            assertNull("Later is not asked again", ShadowDialog.getLatestDialog())
        }
    }

    @Test fun updateWithAContainer() {
        File(app.filesDir, "container/.wine").mkdirs()
        with(open()) {
            assertNull(current()!!.page)
            assertNotNull("the storage question, as before", ShadowDialog.getLatestDialog())
            assertTrue(StoragePromptState.askedThisProcess)
            assertEquals("the channel, as before", 1, manager.notificationChannels.size)
        }
    }

    @Test fun startByAdb() {
        with(open(Intent(Intent.ACTION_MAIN).putExtra("run_exe", "/x.exe"))) { assertNull(current()!!.page) }
        with(open(Intent(Intent.ACTION_MAIN).putExtra(EXTRA_LAUNCH_SHORTCUT, "x"))) { assertNull(current()!!.page) }
        ShortcutRequests.pending.value = null
        with(open()) { assertEquals("and then by a person", FirstPage.LANGUAGE, current()!!.page) }
    }

    /** Any app can send these extras to the launcher. */
    @Test fun extrasForAdbDoNothingInARelease() {
        val test = "http://127.0.0.1:8080"
        val extras = Intent(Intent.ACTION_MAIN).putExtra("run_exe", "/x.exe").putExtra("autoprobe", true).putExtra("uploadEndpoint", test).putExtra(EXTRA_LAUNCH_SHORTCUT, "x")
        val info = app.applicationInfo
        val flags = info.flags
        try {
            info.flags = flags or ApplicationInfo.FLAG_DEBUGGABLE
            with(open(Intent(extras))) { assertNull("debug: no pages before the program", current()!!.page) }
            assertEquals(test, resolveUploadEndpoint(app))
            assertEquals("x", ShortcutRequests.pending.value)
            ShortcutRequests.pending.value = null
            val loop = Intent(GameLoop.ACTION)
            assertTrue(GameLoop.isGameLoop(app, loop))

            info.flags = flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
            assertEquals("stored by an earlier version", test, UploadPrefs.getStoredEndpoint(app))
            assertEquals(PANVK_UPLOAD_ENDPOINT, resolveUploadEndpoint(app))
            assertEquals(PANVK_UPLOAD_ENDPOINT, resolveUploadEndpoint(app, test))
            UploadPrefs.setStoredEndpoint(app, null)
            val c = open(Intent(extras))
            with(c) {
                assertEquals("a normal start", FirstPage.LANGUAGE, current()!!.page)
                c.newIntent(Intent(extras))
                assertNull(UploadPrefs.getStoredEndpoint(app))
                assertNull(ShortcutRequests.pending.value)
                c.newIntent(Intent(loop))
                assertFalse("the game loop", GameLoop.active)
            }
            with(open(Intent(loop))) { assertEquals("a normal start", FirstPage.LANGUAGE, current()!!.page) }
            assertFalse("the game loop", GameLoop.active)
        } finally { info.flags = flags }
    }

    /** The real set-up without components on the storage, as after a kill: it runs by itself, fails with its reason, and stays on its page. */
    @Test fun failedSetUpInTheApp() {
        assumeFalse("the temporary folder of this PC has less free space than the set-up needs", ContentManager.space(app).short)
        File(app.noBackupFilesDir, "first-start").writeText("SETUP begun")
        with(open()) { a ->
            repeat(50) { if (current()!!.running) wait() }
            assertEquals(FirstPage.SETUP, current()!!.page)
            assertFalse(current()!!.running)
            assertTrue(words(a), "The set-up did not finish" in words(a) && "rootfs" in words(a))
            assertNull(ShadowDialog.getLatestDialog())
        }
        ReflectionHelpers.setStaticField(FirstStart::class.java, "current", null) // a new process
        with(open()) { a ->
            assertFalse("waits for its button after a failure", current()!!.running)
            ContainerProblem.report(UserMessage("The Proton is missing."), instead = Fix.RENEW); wait()
            assertNotNull("a question that Try again cannot answer", ShadowDialog.getLatestDialog())
            ContainerProblem.solved()
            press(a, "Set up now")
            repeat(50) { if (current()!!.running) wait() }
            press(a, "Open PanPlay anyway")
            assertNull(current()!!.page)
            assertFalse("the Games page", SettingsView.open)
        }
        assertTrue(FirstStart.finished(app))
        assertFalse(File(app.filesDir, "container").exists())
    }

    @Test fun closedActivityIsNoFailedSetUp() {
        File(app.noBackupFilesDir, "first-start").writeText("SETUP begun")
        val busy = java.util.concurrent.CountDownLatch(1)
        val other = Thread { ContainerManager.claim { busy.await() } }.apply { start() } // the set-up of the activity before
        while (!ContainerManager.isSettingUp()) Thread.sleep(5)
        val c = open()
        val first = current()!!
        c.pause().stop().destroy(); wait()
        assertNull(first.failed)
        assertTrue("the next activity goes on", first.running)
        busy.countDown(); other.join()
    }

    @Test fun anUpdateWhileThePagesAreOpen() {
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).lastUpdateTime = 5
        val prefs = app.getSharedPreferences("components", Context.MODE_PRIVATE)
        prefs.edit().putLong("bundledInstalledFor", -5).commit() // all is there, only the end of the update is missing
        File(app.noBackupFilesDir, "first-start").writeText("DONE")
        with(open()) {
            assertEquals("not under the pages", -5, prefs.getLong("bundledInstalledFor", 0))
            current()!!.finish()
            repeat(50) { if (prefs.getLong("bundledInstalledFor", 0) != 5L) wait(1) }
            assertEquals("in the same session", 5, prefs.getLong("bundledInstalledFor", 0))
        }
    }

    @Test fun storageThatAndroidNoLongerAsksFor() {
        val phone = object : FirstPhone(app) {
            var details = 0
            override fun files() = false
            override fun askFiles(legacy: () -> Unit) = legacy()
            override fun notifications(): Boolean? = null
            override fun openAppDetails() { details++ }
        }
        with(Robolectric.buildActivity(ComponentActivity::class.java).setup()) { a ->
            a.setContent { PanvkTheme("dark", false) { Surface { FirstStartPages(FirstStart(FirstPage.ACCESS) {}, phone, emptyList()) {} } } }
            wait()
            press(a, "Allow")
            val r = shadowOf(a).lastRequestedPermission
            a.onRequestPermissionsResult(r.requestCode, r.requestedPermissions, IntArray(r.requestedPermissions.size) { android.content.pm.PackageManager.PERMISSION_DENIED })
            wait()
            assertEquals("the page of the app in Android's settings", 1, phone.details)
        }
    }

    private fun put(path: String, text: String = "x") = File(app.filesDir, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun component(folder: String, type: String, version: String) = put("contents/$folder/$version/profile.json", """{"type":"$type","versionName":"$version"}""")
    private fun halfMade() {
        for (f in listOf(ContainerCheck.STARTED, "container.json", ".wine/drive_c/windows/system32/ntdll.dll")) put("container/$f")
    }
    /** Little space while a [leftover] is there, enough without it. */
    private fun tight(vararg leftover: String) = object : ContextWrapper(app) {
        override fun getFilesDir() = object : File(app.filesDir.path) {
            override fun getUsableSpace() = if (leftover.any { File(this, it).exists() }) 100L else 9_000_000_000
        }
    }
    private fun need(ctx: Context) = ContentManager.space(ctx).need
    private val all get() = ContentManager.CATALOG.sumOf { it.unpacked }

    @Test fun leftoversOfAKilledSetUpAreFree() {
        halfMade()
        put("staging/stage_1/half")
        ContentManager.stagingClean = false // a new process
        assertFalse("both are gone before it measures", ContentManager.space(tight("container", "staging/stage_1")).short)
        component("imagefs", "imagefs", "bionic"); File(app.filesDir, "contents/imagefs/bionic/usr").mkdirs()
        assertEquals("only what is missing", all - ContentManager.CATALOG.single { it.type == "imagefs" }.unpacked + ContainerRescue.SPACE, need(app))
    }

    @Test fun spaceCheckKeepsEveryOtherContainer() {
        for ((what, make) in mapOf<String, () -> Unit>(
            "finished" to { put("container/${ContainerCheck.DONE}") },
            "repair" to { put("container/${ContainerCheck.REPAIRING}") },
            "file of the user" to { put("container/.wine/drive_c/users/xuser/Documents/save.dat") },
            "new Windows files" to { put("container.old-1/.wine/system.reg") },
        )) {
            halfMade(); make()
            if (what == "new Windows files") assertTrue(ContainerRescue.isPending(app.filesDir))
            assertEquals("$what: setup() asks first, so nothing is made now", all, need(app))
            assertTrue(what, File(app.filesDir, "container/.wine/drive_c/windows/system32/ntdll.dll").exists())
            app.filesDir.listFiles()!!.filter { it.name.startsWith("container") }.forEach { ContentManager.deleteTree(it) }
        }
        halfMade()
        ContainerManager.claim { need(app) }
        assertTrue("another one uses it", File(app.filesDir, "container").exists())
    }

    @Test fun spaceAfterAnUpdate() {
        finishedContainer()
        component("imagefs", "imagefs", "bionic"); File(app.filesDir, "contents/imagefs/bionic/usr").mkdirs()
        val shipped = ContentManager.SHIPPED_PROTON
        ContentManager.SHIPPED_PROTON = shipped + ("10.0-1-arm64ec" to emptySet())
        try {
            component("Proton", "Proton", "10.0-1-arm64ec")
            for (f in listOf("wine", "wineserver")) put("contents/Proton/10.0-1-arm64ec/bin/$f")
            assertEquals(ComponentStatus.UpdateAvailable, ContentManager.toUnpack(app).single { it.entry.type == "Proton" }.status)
            assertEquals("the new Proton, no container", all - ContentManager.CATALOG.single { it.type == "imagefs" }.unpacked, need(app))
        } finally { ContentManager.SHIPPED_PROTON = shipped }
    }

    /** Drawing measures a new page; no screen does it here. */
    private fun look(a: ComponentActivity) { wait(); draw("first-app", a.window.decorView); wait() }

    private fun finishedContainer() {
        for (f in listOf(ContainerCheck.DONE, "container.json")) put("container/$f")
        put("container/.wine/system.reg", ContainerCheck.REGISTRY_HEADER)
        for (f in listOf("ntdll.dll", "kernel32.dll", "kernelbase.dll")) put("container/.wine/drive_c/windows/system32/$f")
        assertTrue(ContainerManager.isSetup(app))
    }
    /** Everything that the app has stored: games, Windows files, components, settings and the mark. */
    private fun stored() = File(app.dataDir.path).walk().filter { it.isFile }.associate { it.path to it.readBytes().toList() }

    @Test fun shownAgainFromTheSettings() {
        val card = "Show the first-start pages again"
        finishedContainer()
        put("container/.wine/drive_c/users/xuser/Documents/save.dat")
        put("staging/stage_1/half"); put("container/old-1/note")
        ShortcutStore.save(app, Shortcut("game-1", "Moon Garden", "C:\\moon.exe"))
        File(app.noBackupFilesDir, "first-start").writeText("finished")
        StoragePromptState.askedThisProcess = true
        ContentManager.stagingClean = true // else the start of the app cleans it
        WhatsNew.markSeen(app)
        SettingsView.show(SettingsTab.GENERAL)
        with(open()) { a ->
            fun tap(text: String) { press(a, text); look(a) }
            look(a)
            val before = stored()
            assertTrue(before.keys.any { it.endsWith("save.dat") } && before.keys.any { it.endsWith("first-start") } && before.keys.any { "shared_prefs" in it })
            tap(card)
            assertTrue(words(a), "Page 1 of 5" in words(a))
            assertNull("no first start", current()!!.page)
            tap("Continue"); tap("Continue")
            assertTrue(words(a), "Everything is ready." in words(a) && "free space" !in words(a))
            tap("Continue"); tap("Later"); tap("Done")
            assertTrue("on the page they came from", card in words(a) && SettingsView.open)
            tap(card); tap("Continue"); tap("Close")
            assertTrue(card in words(a))
            tap(card)
            a.onBackPressedDispatcher.onBackPressed(); look(a)
            assertTrue("back on the first page", card in words(a))
            tap(card); tap("Continue")
            assertEquals("nothing is changed, deleted or stored", before, stored())
        }
        ReflectionHelpers.setStaticField(FirstStart::class.java, "current", null) // killed in the middle
        SettingsView.close()
        with(open()) { a ->
            look(a)
            assertNull(current()!!.page)
            assertFalse(words(a), "Page 1 of 5" in words(a) || "Page 2 of 5" in words(a))
        }
    }

    @Test fun notShownAgainWhileItWouldBeWrong() {
        val card = "Show the first-start pages again"
        File(app.noBackupFilesDir, "first-start").writeText("finished")
        StoragePromptState.askedThisProcess = true
        fun row(a: ComponentActivity) = nodes(a).single { it.words().startsWith(card) }
        SettingsView.show(SettingsTab.GENERAL)
        with(open()) { a ->
            look(a)
            assertNotNull("without Windows files", row(a).config.getOrNull(SemanticsProperties.Disabled))
        }
        finishedContainer()
        with(open()) { a ->
            look(a)
            assertNull(row(a).config.getOrNull(SemanticsProperties.Disabled))
            GameSession.starts.incrementAndGet()
            try {
                SettingsView.search = "onboarding"; look(a) // reads it again, as the running game does in the app
                assertTrue(row(a).words(), "Stop the running game first." in row(a).words())
                assertNotNull("also in the search", row(a).config.getOrNull(SemanticsProperties.Disabled))
            } finally { GameSession.starts.decrementAndGet() }
        }
    }

    /** The same without the pages: a later start makes the container by itself. */
    @Test fun setupMeasuresWithoutTheLeftovers() {
        component("imagefs", "imagefs", "bionic"); File(app.filesDir, "contents/imagefs/bionic/usr").mkdirs()
        component("Proton", "Proton", "11.0-2-arm64ec")
        for (f in listOf("wine", "wineserver")) put("contents/Proton/11.0-2-arm64ec/bin/$f")
        halfMade()
        val why = ContainerManager.setup(tight("container")).exceptionOrNull()!! // there is no Wine here
        assertFalse(why.message, why.message == ContainerRescue.noSpace(ContainerRescue.SPACE).message)
        halfMade()
        put("full")
        assertEquals("else it does say it", ContainerRescue.noSpace(ContainerRescue.SPACE).message, ContainerManager.setup(tight("full")).exceptionOrNull()!!.message)
    }

    @Test fun turnedPhoneHasOneSetUp() {
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).lastUpdateTime = 5 // there is something to unpack
        File(app.noBackupFilesDir, "first-start").writeText("SETUP begun")
        runBlocking { FirstStart.unpacking.lock() } // the activity before still unpacks
        val c = open()
        val first = current()!!
        assertTrue(first.running)
        first.unpacked = 0.4f
        c.pause().stop().destroy()
        val next = open()
        assertSame("the same set-up", first, current())
        assertTrue(first.running)
        assertEquals("shows how far it is", 0.4f, first.unpacked)
        assertTrue("nothing is unpacked a second time", File(app.filesDir, "staging").list().isNullOrEmpty() && ContentManager.list(app).isEmpty())
        next.pause().stop().destroy(); wait(1)
        FirstStart.unpacking.unlock()
    }

    @Test fun pictures() {
        fun start(p: FirstPage, change: FirstStart.() -> Unit = {}) = { FirstStart(p) {}.apply(change) }
        val pages = mapOf(
            "1-language" to (start(FirstPage.LANGUAGE) to Phone()),
            "2-welcome" to (start(FirstPage.WELCOME) to Phone()),
            "2-welcome-other-gpu" to (start(FirstPage.WELCOME) to Phone(mali = false)),
            "3-setup" to (start(FirstPage.SETUP) to Phone()),
            "3-setup-space" to (start(FirstPage.SETUP) to Phone(free = 1_450_000_000)),
            "3-setup-unpack" to (start(FirstPage.SETUP) { begin(); unpacked = 0.62f; part = Words(R.string.component_proton) } to Phone()),
            "3-setup-prepare" to (start(FirstPage.SETUP) { begin(); unpacked = 1f } to Phone()),
            "3-setup-failed" to (start(FirstPage.SETUP) { begin(); fail { Lang.s(R.string.windows_not_finished) } } to Phone()),
            "4-access" to (start(FirstPage.ACCESS) to Phone().apply { filesAllowed = true }),
            "5-done" to (start(FirstPage.DONE) to Phone()),
            "6-again-language" to ({ FirstStart.showAgain() } to Phone()),
            "6-again-setup" to ({ FirstStart.showAgain().apply { go(FirstPage.SETUP) } } to Phone()),
        )
        fun all(device: String, qualifiers: String) {
            RuntimeEnvironment.setQualifiers("+$qualifiers")
            for (tag in PICTURE_TAGS) for (mode in PICTURE_MODES) {
                Lang.set(tag)
                for ((name, p) in pages) page(p.first(), p.second, mode) { draw("first-$device-$name-$tag-$mode", it.window.decorView) }
            }
        }
        all("phone", "w400dp-h860dp-port-xhdpi")
        all("wide", "w860dp-h400dp-land-xhdpi")
        all("tablet", "w1280dp-h800dp-land-mdpi")
        all("tall", "w800dp-h1280dp-port-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        all("big", "w400dp-h860dp-port-xhdpi")
        all("bigwide", "w860dp-h400dp-land-xhdpi")
        RuntimeEnvironment.setFontScale(1f)
        Lang.set("en")
    }

    private fun draw(name: String, v: View) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File("build/outputs/pictures/$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        b.recycle()
    }
}
