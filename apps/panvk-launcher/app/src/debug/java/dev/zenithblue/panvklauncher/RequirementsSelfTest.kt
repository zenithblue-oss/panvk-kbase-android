// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.net.URL
import java.nio.file.Files

/**
 * Installs [ENTRIES] of [Requirements] into Windows files of its own, in files/reqtest, and deletes them again. It never opens the user's
 * container. Only in debug builds, and only adb can start it, also with the app closed:
 *
 *     adb shell am start-foreground-service -n dev.zenithblue.panvklauncher/.RequirementsSelfTest
 *     adb shell ls /sdcard/Android/data/dev.zenithblue.panvklauncher/files/reqtest-results    (run.txt is written last)
 *     … --ez steam true    installs Valve's client in place of the entries
 *     adb shell am stopservice -n dev.zenithblue.panvklauncher/.RequirementsSelfTest          (ends it early)
 *
 * The programs in assets/reqtest are "static int Main() { return 42; }", compiled by csc for .NET Framework 4 and x64, x86 and any CPU.
 */
class RequirementsSelfTest : Service() {
    companion object {
        const val FOLDER = "reqtest"
        private const val TAG = "PanPlayReqTest"
        private val ENTRIES = listOf("mono", "vc2013")
        /** Exit code of the small programs: only .NET can have run them. */
        private const val RAN = 42
        /** This much stays free on the device. */
        private const val KEEP = 5L shl 30
        /** Estimate: new Windows files are up to 834 MB, Wine Mono with its download below 450 MB. */
        private const val NEED = 2L shl 30
        private val LOCK = Any()
        @Volatile private var running = false

        /** Deletes [filesDir]/reqtest. What its links point to stays. */
        internal fun wipe(filesDir: File) {
            val dir = File(filesDir, FOLDER)
            for (i in 1..3) try { return ContentManager.deleteTree(dir) } catch (e: IOException) { if (i == 3) throw e } // a process that was just killed can still have written
        }

        private fun clean(app: Context) {
            if (Files.exists(File(app.filesDir, FOLDER).toPath())) {
                ContainerManager.endLeftovers(OwnFolder(app)) // only processes of files/reqtest
                wipe(app.filesDir)
            }
            File(app.dataDir, "shared_prefs").list().orEmpty().filter { it.startsWith("${FOLDER}_") }.forEach { app.deleteSharedPreferences(it.removeSuffix(".xml")) }
        }

        /** What a killed run has left. */
        fun cleanAfterKill(app: Context) {
            if (File(app.filesDir, FOLDER).exists()) Thread({
                synchronized(LOCK) { if (!running) try { clean(app) } catch (e: IOException) { Log.w(TAG, "clean up", e) } }
            }, "reqtest-clean").start()
        }
    }

    /** The app with another folder and other settings: all code for containers asks the context for them. */
    private class OwnFolder(app: Context) : ContextWrapper(app) {
        override fun getFilesDir() = File(super.getFilesDir(), FOLDER)
        override fun getCacheDir() = File(filesDir, "cache")
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("${FOLDER}_$name", mode)
    }

    @Volatile private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(FOLDER, "Test of the requirements", NotificationManager.IMPORTANCE_LOW))
        startForeground(77, Notification.Builder(this, FOLDER).setSmallIcon(R.drawable.ic_notification).setContentTitle("Testing the game requirements").build())
        val first = synchronized(LOCK) { !running.also { running = true } }
        if (first) Thread({ test(applicationContext, intent?.getBooleanExtra("steam", false) == true) }, "reqtest").start()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopped = true
        if (running && ContainerManager.lastPrefix?.startsWith(File(filesDir, FOLDER)) == true) Thread { ContainerManager.stop(OwnFolder(applicationContext)) }.start()
        super.onDestroy()
    }

    private fun test(app: Context, steam: Boolean) {
        val out = File(app.getExternalFilesDir(null), "reqtest-results")
        val wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PanPlay:reqtest").apply { acquire(60 * 60_000L) }
        var end = "finished"
        try {
            out.deleteRecursively()
            out.mkdirs()
            refusal(app)?.let { throw UserMessage("refused: $it") }
            synchronized(LOCK) { clean(app) }
            run(OwnFolder(app), app.filesDir, out, steam)
        } catch (t: Throwable) {
            Log.w(TAG, "failed", t)
            end = if (stopped) "stopped" else (t as? UserMessage)?.text ?: "failed: $t"
        }
        synchronized(LOCK) {
            try { clean(app) } catch (e: IOException) { end += "; files/$FOLDER could not be deleted: ${e.message}" }
            running = false
        }
        File(out, "run.txt").writeText("$end\nfiles/$FOLDER is ${if (File(app.filesDir, FOLDER).exists()) "still there" else "deleted"}\nfree: ${mib(app.filesDir.usableSpace)}\n")
        wake.release()
        stopSelf()
    }

    private fun refusal(app: Context): String? {
        // The queue of the stores is not asked: that would continue its downloads.
        @Suppress("DEPRECATION") // still gives the app its own services
        val services = app.getSystemService(ActivityManager::class.java).getRunningServices(100).map { it.service.className }
        return when {
            StoreDownloadService::class.java.name in services -> "a store download runs"
            GameService::class.java.name in services || GameSession.starts.get() > 0 || ContainerManager.whenIdle(app.filesDir) { } == null -> "a Windows program runs"
            Requirements.task.progress != null || ComponentInstall.task.progress != null -> "PanPlay is installing something"
            app.filesDir.usableSpace < KEEP + NEED -> "${mib(KEEP + NEED)} of free storage are needed, ${mib(app.filesDir.usableSpace)} are free"
            else -> null
        }
    }

    private fun goOn(ctx: Context) {
        if (stopped) throw UserMessage("stopped")
        if (ctx.filesDir.usableSpace < KEEP) throw UserMessage("ended: less than ${mib(KEEP)} of storage are free")
    }

    private fun run(own: Context, filesDir: File, out: File, steam: Boolean) {
        own.cacheDir.mkdirs()
        // Proton and the Linux files, which a container uses but does not hold. Their programs have the real path built in, so no copy would run.
        Files.createSymbolicLink(File(own.filesDir, "contents").toPath(), File(filesDir, "contents").toPath())
        val log: (String) -> Unit = { l -> File(out, "wine.log").appendText(l + "\n") }
        ContainerManager.setup(own, onLine = log).getOrThrow()
        val prefix = File(own.filesDir, "container")
        if (steam) return steam(own, prefix, File(out, "steam.txt"))
        for (id in ENTRIES) {
            goOn(own)
            val r = Requirements.find(id)!!
            val report = File(out, "$id.txt")
            fun say(l: String) = report.appendText(l + "\n")
            fun programs(at: String) {
                if (id == "mono") for (p in listOf("x64", "x86", "anycpu")) { goOn(own); say("$at, .NET program for $p: ${program(own, prefix, p, log)}") }
            }
            say("${r.title} ${r.version}")
            programs("before")
            say("overrides before: ${Requirements.overrides(prefix).ifEmpty { "none" }}")
            val loaded = r.files.map { f ->
                goOn(own)
                val part = HttpLoad.fileFor(own.cacheDir, f.url)
                val sha = try { runBlocking { HttpLoad.load(URL(f.url), part, f.sha256) } } catch (e: Exception) { say("download of ${f.name}: failed, $e"); throw e }
                part.also { say("download of ${f.name}: ${it.length()} bytes (expected ${f.size}), checksum fits: $sha") }
            }
            val why = ContainerManager.install(own, ContentManager.PANPLAY, r.on, log) { dir, wine ->
                Requirements.install(dir, r, loaded) { args -> wine(args).also { say("${args.joinToString(" ")}: exit code $it") } }
            }
            loaded.forEach { it.delete() }
            say("result: ${why ?: "installed"}")
            for (p in r.proof) say("$p: " + Requirements.find(File(prefix, ".wine/drive_c"), p).joinToString { "${it.length()} bytes" + if (Requirements.isWines(it)) ", Wine's own" else "" }.ifEmpty { "missing" })
            say("state: ${Requirements.state(prefix, r)}")
            say("overrides: ${Requirements.overrides(prefix).ifEmpty { "none" }}")
            programs("installed")
            if (why == null) {
                Requirements.setOn(prefix, r, false)
                say("overrides, switched off: ${Requirements.overrides(prefix).ifEmpty { "none" }}")
                programs("switched off")
                Requirements.setOn(prefix, r, true)
            }
        }
    }

    /** Valve's client as [SteamClient.load] gets it, without an account. */
    private fun steam(own: Context, prefix: File, report: File) {
        val start = System.nanoTime()
        fun say(l: String) = report.appendText("${(System.nanoTime() - start) / 1_000_000_000} s: $l\n")
        SteamClient.load(own)
        var last = ""
        do {
            goOn(own)
            Thread.sleep(1000)
            val now = SteamClient.task.progress?.first.orEmpty()
            if (now != last) say(now.ifEmpty { "ended" })
            last = now
        } while (now.isNotEmpty())
        val exe = SteamClient.installed(listOf(prefix))
        say("error: ${SteamClient.task.error ?: "none"}, steam.exe: ${exe != null}, complete: ${exe?.parentFile?.let { SteamClient.complete(it) }}, still running: ${ContainerManager.isRunning()}")
    }

    private fun program(own: Context, prefix: File, name: String, log: (String) -> Unit): String {
        val exe = File(prefix, ".wine/drive_c/$FOLDER/net-$name.exe")
        exe.parentFile!!.mkdirs()
        own.assets.open("$FOLDER/${exe.name}").use { i -> exe.outputStream().use { i.copyTo(it) } }
        val code = ContainerManager.run(own, listOf("C:\\$FOLDER\\${exe.name}"), log)
        return if (code == RAN) "runs" else "does not run, exit code $code" + ContainerManager.lastRun?.missing().orEmpty().let { if (it.isEmpty()) "" else ", missing $it" }
    }
}

/** Android makes it at every start of the app, before anything else of the app. */
class SelfTestCleaner : ContentProvider() {
    override fun onCreate(): Boolean { RequirementsSelfTest.cleanAfterKill(context!!); return true }
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0
}
