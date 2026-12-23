package dev.zenithblue.panvklauncher

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.LinkOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.schedule

object ContainerManager {

    private const val PREFS_NAME = "launcher"
    private const val KEY_RECENTS = "recent_exes"

    private enum class State {
        IDLE,
        SETTING_UP,
        RUNNING,
        STOPPING
    }

    private val lifecycleLock = Any()
    private var state = State.IDLE
    private var stopRequested = false
    private var currentProcess: Process? = null

    /** Last real (non-registry) Wine run: log file, env, exit code. Read by [SessionLogs] after the run returns. */
    class RunInfo(val logFile: File, val startMs: Long, val command: List<String>, val env: Map<String, String>) {
        @Volatile var exit: Int = Int.MIN_VALUE
        @Volatile var endMs: Long = 0
    }
    @Volatile var lastRun: RunInfo? = null

    /** True when the current/last run was ended by Stop / the overlay EXIT button (not by the game itself). */
    @Volatile var userStopped = false

    /** Overlay EXIT: stop Wine + wineserver, then the X server (finishes the display activity). Blocking, call off the UI thread. */
    fun exitSession(ctx: Context) {
        stop(ctx) // no-op unless a run is active
        DisplayServer.stopOwned()
    }

    const val WAIT = "PanPlay is still setting up. Please wait."

    fun isSettingUp(): Boolean = synchronized(lifecycleLock) { state == State.SETTING_UP }

    private fun busyText() = if (state == State.SETTING_UP) WAIT else "Container is busy (${state.name})"

    fun isRunning(): Boolean = synchronized(lifecycleLock) {
        state != State.IDLE // SETTING_UP too: a tap while the prefix is made or updated must not start a second run
    }

    fun isSetup(ctx: Context): Boolean = ContainerRescue.isReady(ctx.filesDir)

    private fun getContainerConfig(ctx: Context): Pair<File, File?>? {
        val jsonFile = File(ctx.filesDir, "container/container.json")
        if (!jsonFile.isFile) return null
        return try {
            val json = JSONObject(jsonFile.readText())
            val winePath = json.optString("wine", "")
            val fexPath = json.optString("fex", "")
            if (winePath.isNotEmpty()) {
                val wineDir = File(winePath)
                val fexDir = if (fexPath.isNotEmpty()) File(fexPath) else null
                Pair(wineDir, fexDir)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * wineboot.exe (aarch64) runs `f = CNTFRQ_EL0; do { x = f; f <<= 1 } while (x < 1e9)`. Samsung Exynos 9810 (kernel 4.9)
     * leaves CNTFRQ_EL0 at 0, so wineboot spins forever and the prefix never gets created (wine then reports
     * "could not load kernel32.dll, c0000135"). Let f == 0 end the loop too: lsl + cmp become "adds x9, x9, x9" +
     * "ccmp x21, x10, #2, ne". Where CNTFRQ is set the result stays the same (Wine shows it to games as ~MHz).
     * Returns the offset of the 8 changed bytes, or null when [b] has no such loop (already patched).
     */
    fun fixCntfrqLoop(b: ByteArray): Int? {
        val old = byteArrayOf(0x09, 0xe0.toByte(), 0x3b, 0xd5.toByte(), 0xf5.toByte(), 0x03, 0x09, 0xaa.toByte(),
            0x29, 0xf9.toByte(), 0x7f, 0xd3.toByte(), 0xbf.toByte(), 0x02, 0x0a, 0xeb.toByte(),
            0xa3.toByte(), 0xff.toByte(), 0xff.toByte(), 0x54)
        val fix = byteArrayOf(0x29, 0x01, 0x09, 0xab.toByte(), 0xa2.toByte(), 0x12, 0x4a, 0xfa.toByte())
        val at = (0..b.size - old.size step 4).firstOrNull { i -> old.indices.all { b[i + it] == old[it] } } ?: return null
        fix.copyInto(b, at + 8)
        return at + 8
    }

    /** Runs before every Wine start, because an updated or reinstalled Proton brings the loop back. */
    private fun patchCntfrqLoop(wineDir: File) {
        val exe = File(wineDir, "lib/wine/aarch64-windows/wineboot.exe")
        try {
            val b = exe.readBytes()
            val at = fixCntfrqLoop(b) ?: return
            exe.setWritable(true)
            // Only the changed bytes: a rewrite cut off by a kill would leave a broken wineboot.exe.
            java.io.RandomAccessFile(exe, "rw").use { it.seek(at.toLong()); it.write(b, at, 8) }
        } catch (_: Exception) {}
    }

    internal fun readJson(f: File) = try { JSONObject(f.readText()) } catch (_: Exception) { JSONObject() }

    /** Renamed into place: a kill or a full storage leaves the old or the new file, never half of one. */
    internal fun replaceText(f: File, text: String, charset: Charset = Charsets.UTF_8) {
        val tmp = File(f.path + ".tmp")
        try {
            FileOutputStream(tmp).use { it.write(text.toByteArray(charset)); it.fd.sync() }
            if (!tmp.renameTo(f)) throw IOException("Could not write ${f.path}")
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun writeJson(f: File, json: JSONObject) = replaceText(f, json.toString(2))

    /** Before a mark that says "complete": what it speaks of must be on the storage first. */
    private fun sync() {
        try { ProcessBuilder("/system/bin/sync").start().waitFor(60, TimeUnit.SECONDS) } catch (_: Exception) {}
    }

    private fun exactProton(use: String, installed: List<InstalledContent>): InstalledContent? =
        ContentManager.protonFor(use, installed)?.takeIf { if (use == ContentManager.PANPLAY) ContentManager.ours(it) else it.versionName == use }

    private const val TOO_SLOW = "Wine did not finish the Windows files in time and was stopped.\n\nThe next try starts from the beginning and can take " +
        "up to 20 minutes again. Close other apps and keep PanPlay open meanwhile."

    /**
     * Runs [block], and kills Wine when that takes 20 minutes: this closes the pipe that runInternal reads without a limit.
     * Repeated, for a process that started during the search. False when it was killed. [long] is called once after 3 minutes.
     */
    private fun limited(ctx: Context, onLine: (String) -> Unit, long: () -> Unit = {}, block: () -> Unit): Boolean {
        val hung = java.util.concurrent.atomic.AtomicBoolean()
        val watchdog = java.util.Timer("wine-limit", true)
        try {
            var ticks = 0 // of 10 s: while Android freezes the app, no time counts
            watchdog.schedule(10_000L, 10_000L) {
                if (++ticks == 18) long()
                if (ticks >= 120) {
                    if (!hung.getAndSet(true)) onLine("Wine took more than 20 minutes for the Windows files and was stopped.")
                    killPrefixProcesses(ctx)
                }
            }
            block()
        } finally { watchdog.cancel() }
        return !hung.get()
    }

    /**
     * The Proton for a container that had [old] as its container.json: the same one, when it is complete. For a new container
     * PanPlay's, or the user's when PanPlay's is not there at all. Null when the one of [old] is missing: only the user may leave
     * it, except from one of PanPlay's to another.
     */
    internal fun protonAfter(old: JSONObject, installed: List<InstalledContent>): InstalledContent? {
        val use = protonChoice(old, installed)
        return installed.firstOrNull { it.type == "Proton" && ContentManager.isComplete(it) && it.dir.path == old.optString("wine") }
            ?: exactProton(use, installed)
            ?: ContentManager.protonFor(use, installed)?.takeIf { old.length() == 0 && !needsProton(old, installed) }
    }

    /**
     * Makes the container. Without [fix], the user's answer, it never touches one that was used: then it fails and says what is
     * wrong. New Windows files that were chosen before and are not finished go on without asking again.
     * [ours]: the user agreed to PanPlay's Proton, because the one of the container is missing.
     */
    fun setup(ctx: Context, fix: Fix = Fix.NONE, ours: Boolean = false, onLine: (String) -> Unit = {}): Result<Unit> {
        val dir = File(ctx.filesDir, "container")
        // Also what a killed first setup has left, up to 834 MB: else a check that fails before it is made again would never free it.
        var made = ContainerCheck.isHalfMade(dir)
        var repair = false
        var slow = false
        fun finish() {
            if (ContainerRescue.isPending(ctx.filesDir)) {
                wineserver(ctx, "-k", 10) // saves the registry; nothing may use the users folder while it moves
                killPrefixProcesses(ctx)
                ContainerRescue.finish(ctx.filesDir) { OldContainerNote.add(ctx, it); onLine(it) }
            }
            ContainerProblem.solved()
        }
        // Only what this run or a killed one before it has made, and not when the user has put something into it meanwhile.
        fun undo() {
            val pending = ContainerRescue.isPending(ctx.filesDir)
            if (!made && !repair && !pending) return
            killPrefixProcesses(ctx) // they could write there meanwhile
            if ((made || pending) && ContainerCheck.of(dir).state == ContainerCheck.State.UNUSED) ContentManager.deleteTree(dir)
        }

        fun refuse(found: ContainerCheck.Result): Nothing {
            ContainerProblem.report(found.text, found)
            throw IOException(found.text)
        }

        synchronized(lifecycleLock) {
            if (isSetup(ctx)) {
                return Result.success(Unit)
            }
            if (state != State.IDLE) {
                val msg = busyText()
                onLine(msg)
                return Result.failure(IllegalStateException(msg))
            }
            state = State.SETTING_UP
        }

        return try {
            val stage = File(ContentManager.staging(ctx.filesDir), "prefix")
            val found = ContainerCheck.of(dir)
            val damaged = found.state == ContainerCheck.State.DAMAGED
            if (found.state == ContainerCheck.State.READY) {
                finish()
                return Result.success(Unit)
            }
            if (found.state == ContainerCheck.State.UNREADABLE || (damaged && fix == Fix.NONE)) refuse(found)
            if (!damaged) ContainerProblem.solved()
            val installed = ContentManager.list(ctx)
            val imagefs = File(ctx.filesDir, "contents/imagefs/bionic")
            if (!imagefs.isDirectory || !installed.any { it.type == "imagefs" && it.versionName == "bionic" }) {
                throw IllegalStateException("imagefs_bionic rootfs is not installed")
            }

            // A container that is repaired or made again stays with its Proton.
            val old = (if (damaged || ContainerRescue.isPending(ctx.filesDir)) ContainerRescue.settings(ctx.filesDir) else emptyList())
                .map { readJson(it) }.firstOrNull { it.optString("wine").isNotEmpty() } ?: JSONObject()
            val use = if (ours) ContentManager.PANPLAY else protonChoice(old, installed)
            val wine = protonAfter(if (ours) JSONObject() else old, installed) ?: run {
                if (use == ContentManager.PANPLAY) {
                    if (damaged) ContainerProblem.report(NO_PROTON)
                    throw IllegalStateException(NO_PROTON)
                }
                val own = exactProton(ContentManager.PANPLAY, installed)
                val why = ContainerRescue.protonMissing(use, own?.versionName)
                // A pending container is put back below: then it has to be put aside again.
                ContainerProblem.report(why, instead = (if (damaged) fix else Fix.RENEW).takeIf { own != null })
                throw IOException(why)
            }
            val fex = installed.firstOrNull { it.type == "FEXCore" }
            // wineboot returns 0 with full storage
            ContainerRescue.spaceProblem(ctx.filesDir.usableSpace, damaged && fix == Fix.REPAIR, wine.dir, dir)?.let { why ->
                ContainerProblem.report(why, found)
                throw IOException(why)
            }
            killPrefixProcesses(ctx) // left by a killed launcher, they could still write there

            val prefixPack = File(wine.dir, "prefixPack.txz")
            if (damaged && fix == Fix.REPAIR) {
                repair = true
                ContainerRescue.startRepair(dir)
                sync()
                try { // not over the container: the package has registry files
                    stage.mkdirs()
                    if (prefixPack.exists()) ContentManager.extractTar(prefixPack, stage, lenient = true)
                    ContainerRescue.removeEmptyDlls(dir)
                    ContainerRescue.fill(stage, dir)
                } finally { ContentManager.deleteTree(stage) }
            } else {
                if (damaged) ContainerRescue.putAside(ctx.filesDir)
                // Again: the Files app can have put something into it meanwhile.
                ContainerCheck.of(dir).let { if (it.state != ContainerCheck.State.UNUSED) refuse(it) }
                if (dir.exists()) {
                    ContentManager.deleteTree(dir)
                }
                dir.mkdirs() // false when ContainerDocumentsProvider was faster
                if (!File(dir, ContainerCheck.STARTED).createNewFile()) {
                    throw IOException("Failed to create container directory: ${dir.absolutePath}")
                }
                made = true
                if (prefixPack.exists()) {
                    ContentManager.extractTar(prefixPack, dir, lenient = true)
                }
            }

            val winePrefix = File(dir, ".wine")
            val system32 = File(winePrefix, "drive_c/windows/system32")
            val syswow64 = File(winePrefix, "drive_c/windows/syswow64")
            system32.mkdirs()
            syswow64.mkdirs()

            val dosdevices = File(winePrefix, "dosdevices")
            dosdevices.mkdirs()

            val links = listOf(
                Pair("c:", "../drive_c"),
                Pair("z:", "/"),
                Pair("d:", "/storage/emulated/0/Download"),
                Pair("e:", "/storage/emulated/0")
            )
            for ((name, target) in links) {
                val linkFile = File(dosdevices, name)
                if (!Files.exists(linkFile.toPath(), LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(linkFile.toPath())) {
                    try {
                        Os.symlink(target, linkFile.absolutePath)
                    } catch (_: Exception) {}
                }
            }

            if (fex != null) applyFex(fex.dir, winePrefix)
            File(wine.dir, "lib/wine/i386-windows").listFiles { f -> f.isFile && f.extension.lowercase() in WOW64_EXT }
                ?.forEach { f -> File(syswow64, f.name).let { if (!it.exists()) f.copyTo(it) } }

            val containerJson = readJson(File(dir, "container.json")).apply {
                put("wine", wine.dir.absolutePath)
                put("fex", fex?.dir?.absolutePath ?: "")
                // With the user's own only until it is installed again, the container stays the user's own.
                put(USE_PROTON, if (ours || old.length() == 0) ContentManager.protonUse(wine) else use)
                // An update that did not finish is done by the wineboot below. If that fails, markUnfinished() or the missing mark of a finished setup tells it.
                remove("updating")
                remove("update_failed")
            }
            writeJson(File(dir, "container.json"), containerJson)

            if (repair) removeCutOff(winePrefix, wine.dir).forEach(onLine)
            val log = BootLog()
            // -r leaves out the Run keys and the StartUp folder: a launcher there would stay open, and this would never end.
            var exitCode = -1
            var ended = false
            val inTime = limited(ctx, onLine) {
                exitCode = runInternal(ctx, listOf("wineboot", "-u", "-r"), dir, { log.add(it); onLine(it) })
                ended = wineserver(ctx, "-w", 900) // the first process can stop waiting while Wine still writes
            }
            slow = !inTime || (exitCode == 0 && !ended)
            var done = ended && exitCode == 0 && inTime && !log.writeError
            if (setupFailed(ContainerCheck.hasWindowsFiles(dir), done, repair, ContainerRescue.isPending(ctx.filesDir), wineFailed = exitCode != 0 && inTime))
                throw IOException(if (log.writeError) "Wine could not write all Windows files. The storage may be full." else if (slow) TOO_SLOW else "Wine did not finish the Windows files (exit code $exitCode).")
            if (done) { // else a hanging Wine would cost the 20 minutes once more
                File(dir, ".graphics-x11").delete() // the next line undoes what this mark of a repaired container says
                val regArgs = listOf("reg", "add", """HKCU\Software\Wine\Drivers""", "/v", "Graphics", "/d", "null", "/f")
                var regCode = -1
                slow = !limited(ctx, onLine) { regCode = runInternal(ctx, regArgs, dir, onLine) }
                if (slow && repair) throw IOException(TOO_SLOW)
                if (regCode != 0) onLine("Wine Graphics=null failed during setup (exit=$regCode)")
                done = !slow
            }
            if (!done) {
                onLine("Wine did not finish the Windows files. PanPlay asks at a later start.")
                markUnfinished(File(dir, "container.json"), wine.dir)
            }
            wineserver(ctx, "-k", 10) // saves the registry
            if (!done) {
                killPrefixProcesses(ctx) // a wineserver that is left would write its own user.reg over this
                try { setGraphicsNull(File(dir, ".wine/user.reg")) } catch (e: IOException) { onLine("Wine Graphics=null not set: ${e.message}") }
            }
            // The next start copies DXVK and vkd3d-proton again: wineboot -u can put Wine's own DLLs in their place.
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove("dxvk_applied").commit()
            sync()
            if (repair) ContainerRescue.repaired(dir)
            else if (!File(dir, ContainerCheck.STARTED).renameTo(File(dir, ContainerCheck.DONE))) throw IOException("The end of the setup could not be saved")
            finish()
            Result.success(Unit)
        } catch (t: Throwable) {
            try {
                undo()
            } catch (_: Exception) {}
            // Else the Files app would not show the saves until a later try succeeds.
            val back = runCatching { ContainerRescue.putBack(ctx.filesDir) }.isSuccess
            if (ContainerProblem.open && ContainerProblem.instead != null) Unit // that question stays
            else if (repair || back) ContainerCheck.of(dir).let {
                ContainerProblem.report("${t.message}\n\n${it.text}", it)
            } else if (ContainerRescue.isPending(ctx.filesDir) && !ContainerProblem.open) {
                ContainerProblem.report("The new Windows files are not finished: ${t.message}\n\nYour saves are kept, but the Files app does not show them " +
                    "until the new Windows files are finished. PanPlay goes on at the next start.\n\n${ContainerCheck.KEEP}")
            } else if (slow) ContainerProblem.report(t.message ?: TOO_SLOW, again = true)
            Result.failure(t)
        } finally {
            synchronized(lifecycleLock) {
                state = State.IDLE
            }
        }
    }

    const val UPDATING = "PanPlay is updating Windows files. This happens once."
    const val UPDATING_LONG = "PanPlay is still updating Windows files. It is still working, but this may take longer."
    const val UPDATE_FAILED = "PanPlay could not update the Windows files last time.\n\n\"Try again\" can take up to 20 minutes.\n\n" +
        "\"Start anyway\" skips the update; games may not work correctly."
    const val NO_PROTON = "Wine (Proton) is missing or damaged. Install it again in Components; games and saves stay."
    const val NO_SPACE = "PanPlay has to update Windows files first and needs 300 MB of free storage. Free some space, then start again."
    private const val UPDATE_BYTES = 300L shl 20
    /** container.json: whose Proton the container uses, [ContentManager.PANPLAY] or the exact version of the user's own. */
    const val USE_PROTON = "use_Proton"

    /** True while [followProton] updates the prefix. */
    @Volatile var updating = false
        private set
    @Volatile private var updateIsLong = false

    /** What to show while [followProton] updates the prefix, else null. */
    val updateText: String? get() = if (!updating) null else if (updateIsLong) UPDATING_LONG else UPDATING

    /** Runs [block] as the only user of the container, or returns null when it is busy. */
    internal fun <T> claim(block: () -> T): T? {
        synchronized(lifecycleLock) {
            if (state != State.IDLE) return null
            state = State.SETTING_UP
        }
        try { return block() } finally { synchronized(lifecycleLock) { state = State.IDLE } }
    }

    /** Runs the short [block] while nothing can start Wine, or returns null when a Windows program or an update runs. */
    fun <T> whenIdle(filesDir: File, block: () -> T): T? {
        if (prefixPids(File(filesDir, "container/.wine")).isNotEmpty()) return null // left by a killed launcher
        return synchronized(lifecycleLock) { if (state == State.IDLE) block() else null }
    }

    /** Whether the container is on PanPlay's Proton. Of a folder that is gone only the name can tell; no path counts as ours. */
    private fun storedIsOurs(stored: String, installed: List<InstalledContent>): Boolean =
        installed.firstOrNull { it.type == "Proton" && it.dir.path == stored }?.let { ContentManager.ours(it) }
            ?: (stored.isEmpty() || File(stored).name in ContentManager.SHIPPED_PROTON)

    /** Whose Proton [json] chooses. Before the entry existed, the stored path tells it, also when that Proton is damaged or gone. */
    private fun protonChoice(json: JSONObject, installed: List<InstalledContent>): String = json.optString(USE_PROTON, "").ifEmpty {
        val stored = json.optString("wine", "")
        if (storedIsOurs(stored, installed)) ContentManager.PANPLAY
        else installed.firstOrNull { it.type == "Proton" && it.dir.path == stored }?.versionName ?: File(stored).name
    }

    /** What the user must confirm before the container leaves their own Proton, which is gone or damaged; null = nothing. */
    internal fun replacesOwn(json: JSONObject, installed: List<InstalledContent>): String? {
        val use = protonChoice(json, installed)
        val stored = json.optString("wine", "")
        val proton = ContentManager.protonFor(use, installed) ?: return null
        if (use == ContentManager.PANPLAY || use == proton.versionName || proton.dir.path == stored || storedIsOurs(stored, installed)) return null
        return "Your own Proton $use is missing or damaged. PanPlay will use Proton ${proton.versionName} instead and update " +
            "the Windows files for it. Your games and saves stay. To return to your own Proton, import it again."
    }

    fun replacesOwn(ctx: Context): String? =
        replacesOwn(readJson(File(ctx.filesDir, "container/container.json")), ContentManager.list(ctx))

    /** The last update of the prefix for the present Proton ended without success. After a kill this is false: it just runs again. */
    internal fun updateFailed(json: JSONObject, installed: List<InstalledContent>): Boolean = json.has("update_failed") &&
        ContentManager.protonFor(protonChoice(json, installed), installed)?.dir?.path == json.optString("wine", "")

    fun updateFailed(ctx: Context): Boolean =
        updateFailed(readJson(File(ctx.filesDir, "container/container.json")), ContentManager.list(ctx))

    /** No usable Proton, or ours is damaged: install it again instead of moving the container to an own one the user never chose. */
    internal fun needsProton(json: JSONObject, installed: List<InstalledContent>): Boolean {
        val use = protonChoice(json, installed)
        val proton = ContentManager.protonFor(use, installed) ?: return true
        return use == ContentManager.PANPLAY && !ContentManager.ours(proton) &&
            installed.any { it.type == "Proton" && ContentManager.ours(it) }
    }

    fun needsProton(ctx: Context): Boolean =
        needsProton(readJson(File(ctx.filesDir, "container/container.json")), ContentManager.list(ctx))

    /** The next [followProton] has to switch the Proton or update the prefix. */
    internal fun updatePending(json: JSONObject, installed: List<InstalledContent>, prefix: File): Boolean {
        val proton = ContentManager.protonFor(protonChoice(json, installed), installed) ?: return false
        return proton.dir.path != json.optString("wine", "") || json.has("updating") || prefixStale(prefix, proton.dir)
    }

    fun updatePending(ctx: Context): Boolean = isSetup(ctx) && File(ctx.filesDir, "container").let { dir ->
        updatePending(readJson(File(dir, "container.json")), ContentManager.list(ctx), File(dir, ".wine"))
    }

    /**
     * Points container.json [cj] at the Proton the container should use; [update] then brings the prefix up to date and
     * returns true when that finished. "updating" stays until then, so a start after a kill does it again. After a failure
     * only a start with [confirmed] does: any other one goes on without the update, the screen asks before ([updateFailed]).
     * Returns why Wine must not start, or null. [confirmed]: the user agreed to [replacesOwn] or to try again. [free]: free
     * storage in bytes.
     */
    internal fun switchProton(cj: File, installed: List<InstalledContent>, confirmed: Boolean, free: Long, update: () -> Boolean): String? {
        val json = readJson(cj)
        val stored = json.optString("wine", "")
        val use = protonChoice(json, installed)
        if (!json.has(USE_PROTON)) writeJson(cj, json.put(USE_PROTON, use)) // first, while the old path still tells it
        if (needsProton(json, installed)) return NO_PROTON
        val proton = ContentManager.protonFor(use, installed) ?: return NO_PROTON
        if (!confirmed) replacesOwn(json, installed)?.let { return it }
        val prefix = File(cj.parentFile, ".wine")
        if (!confirmed && updateFailed(json, installed)) {
            skipUpdate(prefix, proton.dir) // again: with full storage the first try could not write it
            return null
        }
        // None of ours is left, so the user's own takes over. Remember it, or our next version would replace it without asking.
        val own = use == ContentManager.PANPLAY && installed.none { it.type == "Proton" && ContentManager.ours(it) }
        if (own) json.put(USE_PROTON, proton.versionName)
        if (!updatePending(json, installed, prefix)) {
            if (own) writeJson(cj, json)
            return null
        }
        if (free < UPDATE_BYTES) {
            // The Proton in use still works: stay on it until there is room.
            val works = proton.dir.path != stored && !json.has("updating") &&
                installed.any { it.type == "Proton" && it.dir.path == stored && ContentManager.isComplete(it) }
            return if (works) null else NO_SPACE
        }
        writeJson(cj, json.put("wine", proton.dir.path).put("updating", true).apply { remove("update_failed") })
        val ok = update()
        writeJson(cj, readJson(cj).apply { if (ok) remove("updating") else put("update_failed", true) }) // read again: env() may have set "fex"
        if (!ok) skipUpdate(prefix, proton.dir)
        return null
    }

    /** After a setup that Wine did not finish. To make everything again at every try would have no way out, so the question of a failed update comes. */
    internal fun markUnfinished(cj: File, proton: File) {
        writeJson(cj, readJson(cj).put("updating", true).put("update_failed", true))
        skipUpdate(File(cj.parentFile, ".wine"), proton)
    }

    /** With a current stamp Wine does not start a failed update again by itself, inside the start of a game. */
    private fun skipUpdate(prefix: File, proton: File) {
        if (prefixStale(prefix, proton)) try {
            File(prefix, ".update-timestamp").writeText("${File(proton, "share/wine/wine.inf").lastModified() / 1000}\n")
        } catch (_: IOException) {}
    }

    /** Wine's own test (wineboot update_timestamp): would the next Wine start update the prefix for this Proton? */
    internal fun prefixStale(prefix: File, proton: File): Boolean {
        val inf = File(proton, "share/wine/wine.inf")
        if (!inf.isFile) return false
        val stamp = try { File(prefix, ".update-timestamp").readText().trim() } catch (_: IOException) { "" }
        return !stamp.startsWith("disable") && stamp.toLongOrNull() != inf.lastModified() / 1000
    }

    /** True for a PE file that was cut off while it was written: no MZ header, or shorter than its own sections. */
    internal fun cutOff(f: File): Boolean = java.io.RandomAccessFile(f, "r").use { r ->
        val head = ByteArray(minOf(r.length(), 4096L).toInt()).also { r.readFully(it) }
        if (head.size < 96 || head[0] != 'M'.code.toByte() || head[1] != 'Z'.code.toByte()) return@use true
        val b = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        try {
            val pe = b.getInt(0x3c)
            if (b.getInt(pe) != 0x4550) return@use false // 16-bit
            val sections = pe + 24 + b.getShort(pe + 20)
            (0 until b.getShort(pe + 6)).any { b.getInt(sections + 40 * it + 16).toLong() + b.getInt(sections + 40 * it + 20) > r.length() }
        } catch (_: IndexOutOfBoundsException) {
            r.length() == head.size.toLong() // ends inside its headers
        }
    }

    /**
     * Wine truncates a DLL before it writes it, and later takes what a kill left there for a native DLL that it must not
     * replace. With such a kernel32.dll no Wine process starts. Deletes the cut-off files that [proton] has too, so the
     * update writes them again; others belong to a game or the user and stay. Returns one line per file.
     */
    internal fun removeCutOff(prefix: File, proton: File): List<String> =
        listOf("system32" to "aarch64-windows", "syswow64" to "i386-windows").flatMap { (d, arch) ->
            val dir = File(prefix, "drive_c/windows/$d")
            if (!dir.isDirectory) return@flatMap emptyList<String>()
            val wine = (File(proton, "lib/wine/$arch").listFiles() ?: emptyArray()).associateBy { it.name.lowercase().removeSuffix("16") }
            java.nio.file.Files.walk(dir.toPath()).use { s ->
                s.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.map { it.toFile() }.collect(java.util.stream.Collectors.toList())
            }.mapNotNull { f ->
                val src = wine[f.name.lowercase()]
                val name = f.relativeTo(dir.parentFile!!).path
                try {
                    when {
                        src == null && f.extension.lowercase() !in setOf("dll", "exe", "sys", "drv") -> null
                        !cutOff(f) || (src != null && cutOff(src)) -> null
                        src == null -> "$name is damaged. It is not from Wine, so it stays."
                        else -> if (f.delete()) "$name was damaged. Wine writes it again." else "$name is damaged and could not be deleted."
                    }
                } catch (_: IOException) { null }
            }
        }

    /** The reg add of a setup, without Wine. For starts without a window; one with a window writes x11 itself. Wine merges a repeated key. */
    internal fun setGraphicsNull(userReg: File) {
        if (!ContainerCheck.isRegistry(userReg)) return // Wine makes a new one, and would reject a file with only these lines
        replaceText(userReg, userReg.readText(Charsets.ISO_8859_1) + "\n[Software\\\\Wine\\\\Drivers]\n\"Graphics\"=\"null\"\n", Charsets.ISO_8859_1)
    }

    /** The package already brings the Windows files, so with [pending] saves a Wine that did not work at all must not count as a setup. */
    internal fun setupFailed(windowsFiles: Boolean, done: Boolean, repair: Boolean, pending: Boolean, wineFailed: Boolean) =
        !windowsFiles || (repair && !done) || (pending && wineFailed)

    internal fun updateDone(code: Int, finished: Boolean, writeError: Boolean, hung: Boolean, stale: Boolean) =
        code == 0 && finished && !writeError && !hung && !stale

    /** Before Wine starts: makes the container use the right Proton. Returns why Wine must not start, or null. */
    fun followProton(ctx: Context, confirmed: Boolean = false, onLine: (String) -> Unit = {}): String? {
        if (!isSetup(ctx)) return null
        val dir = File(ctx.filesDir, "container")
        return claim {
            try {
                switchProton(File(dir, "container.json"), ContentManager.list(ctx), confirmed, dir.usableSpace) { updatePrefix(ctx, dir, onLine) }
            } catch (e: Exception) {
                onLine("Updating Windows files failed: ${e.message}")
                null
            }
        }
    }

    /**
     * stop() does nothing in SETTING_UP, so EXIT cannot interrupt this: Wine does not repair a system32 DLL that was cut
     * off while it was written.
     */
    private fun updatePrefix(ctx: Context, dir: File, onLine: (String) -> Unit): Boolean {
        updateIsLong = false
        updating = true
        onLine(UPDATING)
        val opts = launchOpts.get()
        launchOpts.remove() // the prefix serves every game: no DLL overrides, driver or emulator of the one being started
        val prefix = File(dir, ".wine")
        val proton = File(storedProton(ctx))
        try {
            killPrefixProcesses(ctx) // a wineserver of the old Proton refuses the new one
            removeCutOff(prefix, proton).forEach(onLine)
            File(prefix, ".update-timestamp").delete()
            val log = BootLog()
            var code = -1
            var done = false
            val inTime = limited(ctx, onLine, long = { updateIsLong = true; onLine(UPDATING_LONG) }) {
                // The first Wine process updates a prefix without a current stamp (wineboot --init); -r itself adds nothing.
                code = runInternal(ctx, listOf("wineboot", "-r"), dir, { log.add(it); onLine(it) })
                // Wine stops waiting for the update after 5 minutes, but the update goes on.
                done = !log.late || wineserver(ctx, "-w", 900)
                wineserver(ctx, "-k", 10) // saves the registry; killPrefixProcesses would lose it
            }
            // Before "updating" is cleared: the checks at a normal start would miss some DLLs that the update replaced.
            val restored = restoreDlls(ownedDlls(ContentManager.list(ctx), prefix, isDxvkEnabled(ctx), isVkd3dEnabled(ctx)))
            if (restored.isNotEmpty()) onLine("Copied again after the update: ${restored.joinToString()}")
            // Without its new stamp the prefix was not updated at all.
            val ok = updateDone(code, done, log.writeError, !inTime, prefixStale(prefix, proton))
            if (ok) sync() else onLine("The Windows files could not be updated.")
            return ok
        } catch (e: Exception) {
            onLine("The Windows files could not be updated: ${e.message}")
            return false
        } finally {
            launchOpts.set(opts)
            updating = false
        }
    }

    private val DXVK_DLLS = listOf("d3d8.dll", "d3d9.dll", "d3d10core.dll", "d3d11.dll", "dxgi.dll")
    private val VKD3D_DLLS = listOf("d3d12.dll", "d3d12core.dll")

    /** Package file to its copy in the prefix, for each DLL that the installed packages put there. */
    internal fun ownedDlls(installed: List<InstalledContent>, prefix: File, dxvk: Boolean, vkd3d: Boolean): List<Pair<File, File>> {
        val win = File(prefix, "drive_c/windows")
        fun pairs(c: InstalledContent?, dlls: List<String>) =
            if (c == null) emptyList()
            else listOf("system32", "syswow64").flatMap { d -> dlls.map { File(c.dir, "$d/$it") to File(win, "$d/$it") } }
        // The same package choice as in ensureFex, setDxvkEnabled and selectWow64Emulator.
        return (installed.firstOrNull { it.type == "FEXCore" }?.let { fexFiles(it.dir, prefix) } ?: emptyList()) +
            pairs(installed.firstOrNull { it.type == "DXVK" && dxvk }, DXVK_DLLS) +
            pairs(installed.firstOrNull { it.type == "VKD3D" && vkd3d && ContentManager.isComplete(it) }, VKD3D_DLLS) +
            pairs(installed.firstOrNull { it.type == "Box64" && ContentManager.isComplete(it) }, listOf("wowbox64.dll"))
                .filter { it.second.isFile } // only there once a game used it
    }

    /** Copies again what is missing or differs in content; returns the changed files. */
    internal fun restoreDlls(owned: List<Pair<File, File>>): List<String> = owned.filter { (src, dst) ->
        src.isFile && !(dst.isFile && src.length() == dst.length() && src.readBytes().contentEquals(dst.readBytes()))
    }.map { (src, dst) ->
        src.copyTo(dst, overwrite = true)
        "${dst.parentFile?.name}/${dst.name}"
    }

    /** Proton folder that container.json names, or "". */
    fun storedProton(ctx: Context): String = readJson(File(ctx.filesDir, "container/container.json")).optString("wine", "")

    /** PanPlay's old Protons that can go: none while the container still uses one or its prefix update is not finished. */
    internal fun obsoleteProtons(json: JSONObject, installed: List<InstalledContent>): List<InstalledContent> {
        if (json.has("updating")) return emptyList()
        val new = ContentManager.protonFor(ContentManager.PANPLAY, installed)?.takeIf { ContentManager.ours(it) } ?: return emptyList()
        return ContentManager.superseded(installed, new, json.optString("wine", ""))
    }

    /** After an install: switches the container first, then deletes PanPlay's old Protons. False when something is left to do. */
    fun updateProton(ctx: Context, onLine: (String) -> Unit = {}): Boolean {
        followProton(ctx, onLine = onLine)
        return deleteObsolete(ctx.filesDir)
    }

    internal fun deleteObsolete(filesDir: File): Boolean {
        // The container that names the Proton is put aside then, and the new one is not finished: it needs that Proton.
        if (ContainerRescue.isPending(filesDir)) return false
        val json = readJson(File(filesDir, "container/container.json"))
        if (json.has("updating")) return false
        obsoleteProtons(json, ContentManager.list(filesDir)).forEach { ContentManager.delete(filesDir, it) }
        // What a cut-off deletion of an older app version left. It is not listed, so the user cannot remove it.
        File(filesDir, "contents/Proton").listFiles { d -> d.isDirectory && !File(d, "profile.json").exists() }
            ?.forEach { ContentManager.delete(filesDir, InstalledContent("Proton", it.name, "", it)) }
        return obsoleteProtons(JSONObject(), ContentManager.list(filesDir)).isEmpty()
    }

    private fun applyFex(fexDir: File, winePrefix: File) {
        for ((sourceFile, destFile) in fexFiles(fexDir, winePrefix)) {
            if (!sourceFile.exists()) {
                throw IOException("FEX source file not found: ${sourceFile.absolutePath}")
            }
            destFile.parentFile?.mkdirs()
            sourceFile.copyTo(destFile, overwrite = true)
            if (sourceFile.canExecute()) destFile.setExecutable(true, false)
        }
    }

    /** The files that FEX's profile.json maps into the prefix: package file to its copy. */
    private fun fexFiles(fexDir: File, winePrefix: File): List<Pair<File, File>> {
        val out = mutableListOf<Pair<File, File>>()
        val system32 = File(winePrefix, "drive_c/windows/system32")
        val syswow64 = File(winePrefix, "drive_c/windows/syswow64")
        val fexProfile = File(fexDir, "profile.json")
        if (!fexProfile.isFile) return out
        val filesArray = JSONObject(fexProfile.readText()).optJSONArray("files") ?: return out
        val fexCanonical = fexDir.canonicalPath
        val prefixCanonical = winePrefix.canonicalPath
        for (i in 0 until filesArray.length()) {
            val item = filesArray.optJSONObject(i) ?: continue
            val sourceRel = item.optString("source", "")
            val targetRel = item.optString("target", "")
            val destFile = when {
                targetRel.startsWith("\${system32}/") -> File(system32, targetRel.removePrefix("\${system32}/"))
                targetRel.startsWith("\${syswow64}/") -> File(syswow64, targetRel.removePrefix("\${syswow64}/"))
                else -> null
            } ?: continue
            val sourceFile = File(fexDir, sourceRel)
            val sourceCanon = sourceFile.canonicalPath
            val destCanon = destFile.canonicalPath
            if (sourceCanon != fexCanonical && !sourceCanon.startsWith(fexCanonical + File.separator)) {
                throw SecurityException("FEX source path escapes fex directory: $sourceRel")
            }
            if (destCanon != prefixCanonical && !destCanon.startsWith(prefixCanonical + File.separator)) {
                throw SecurityException("FEX destination path escapes prefix directory: $targetRel")
            }
            out += sourceFile to destFile
        }
        return out
    }

    /** Copy FEX dlls into the prefix when missing or when a different FEXCore is installed (arm64ec wine needs libarm64ecfex.dll). */
    private fun ensureFex(ctx: Context) {
        val containerDir = File(ctx.filesDir, "container")
        val prefix = File(containerDir, ".wine")
        if (!prefix.isDirectory) return
        val fex = ContentManager.list(ctx).firstOrNull { it.type == "FEXCore" } ?: return
        val cj = File(containerDir, "container.json")
        val json = readJson(cj)
        if (File(prefix, "drive_c/windows/system32/libarm64ecfex.dll").exists() &&
            json.optString("fex") == fex.dir.absolutePath) return
        try {
            applyFex(fex.dir, prefix)
            json.put("fex", fex.dir.absolutePath)
            writeJson(cj, json)
        } catch (_: Exception) {}
    }

    internal val WOW64_EXT = setOf("dll", "exe", "sys", "drv", "ax", "ocx", "cpl", "acm", "tlb", "mui", "vxd", "msc", "tbc", "ds", "mfplat")

    /** Why 32-bit (i386) games cannot run with the installed components, or null when WoW64 is usable. */
    fun wow64Problem(ctx: Context): String? {
        val installed = ContentManager.list(ctx)
        val wine = installed.firstOrNull { it.type == "Proton" && it.dir.path == storedProton(ctx) }
            ?: ContentManager.protonFor(ContentManager.PANPLAY, installed)
            ?: return "32-bit games need Proton, which is not installed."
        if (!File(wine.dir, "lib/wine/i386-windows/kernel32.dll").isFile)
            return "This Proton build has no 32-bit (i386) support. Install a Proton with i386-windows."
        val fex = ContentManager.list(ctx).firstOrNull { it.type == "FEXCore" }
        val hasFex = File(ctx.filesDir, "container/.wine/drive_c/windows/system32/libwow64fex.dll").isFile ||
            (fex != null && File(fex.dir, "wine/aarch64-windows/libwow64fex.dll").isFile)
        if (!hasFex) return "32-bit games need FEXCore with libwow64fex.dll. Install FEXCore in Components."
        return null
    }

    /** Self-heal: container made win64-only has an empty syswow64. Copy Wine's i386 PE dlls in (never overwrites). Returns true if copied. */
    private fun ensureWow64(ctx: Context): Boolean {
        val containerDir = File(ctx.filesDir, "container")
        val prefix = File(containerDir, ".wine")
        val syswow64 = File(prefix, "drive_c/windows/syswow64")
        if (!prefix.isDirectory || File(syswow64, "kernel32.dll").isFile) return false
        val wine = getContainerConfig(ctx)?.first?.takeIf { File(it, "lib/wine/i386-windows").isDirectory }
            ?: ContentManager.list(ctx).firstOrNull { it.type == "Proton" }?.dir
            ?: return false
        val src = File(wine, "lib/wine/i386-windows")
        val files = src.listFiles { f -> f.isFile && f.extension.lowercase() in WOW64_EXT } ?: return false
        syswow64.mkdirs()
        try {
            for (f in files) {
                val d = File(syswow64, f.name)
                if (!d.exists()) f.copyTo(d)
            }
            // 32-bit exe needs libwow64fex.dll in system32 too (arm64 side hosts the emulator).
            ContentManager.list(ctx).firstOrNull { it.type == "FEXCore" }?.let { applyFex(it.dir, prefix) }
        } catch (_: Exception) { return false }
        return true
    }

    /**
     * Redistributable DLLs Wine does not ship (MFC 14 / vcomp: games bundle plugins importing mfc140u.dll,
     * e.g. Unity's Razer Chroma SDK; without it the game dies in Awake). Bundled in assets/deps/{x86,x64}
     * (extracted from Microsoft's vc_redist) and copied into the prefix when missing; bump DEPS_REV to re-copy.
     * deps/x86 also holds Wine 11.19's i386 d3dcompiler_43.dll + wined3d.dll (vkd3d-shader 2.1) with the
     * "Wine builtin DLL" stub tag renamed so Wine treats them as native: idle unless a game overrides them =n
     * (see HLSL_FIX_EXES); default builtin-first load order keeps Proton's own for everything else.
     */
    private const val DEPS_REV = "4"
    /** Internal launch-opts env key: per-game DLL overrides appended to WINEDLLOVERRIDES in env(). */
    private const val EXTRA_DLL_OVERRIDES = "PANPLAY_EXTRA_DLLOVERRIDES"
    /** Internal launch-opts env key: Mesa-Zink lib dir; env() adds it to LD_LIBRARY_PATH and sets the Zink/EGL env (RenderApi). */
    private const val GL_LIB_KEY = "PANPLAY_GL_LIB"
    /** API the last runExe() actually used (RenderApi.used), read by the UI after the run. */
    @Volatile var lastUsedApi: String = ""
    private val HLSL_FIX_EXES = setOf("burnoutparadise.exe")
    // Game shader caches built by Proton's broken compiler; wiped once (marker) when the fix first applies.
    private val HLSL_STALE_CACHES = mapOf("burnoutparadise.exe" to "AppData/Local/Criterion Games/Burnout Paradise/ShaderCache")

    private fun needsHlslFix(ctx: Context, exe: File): Boolean {
        val name = exe.name.lowercase()
        val fix = name in HLSL_FIX_EXES || (PeInfo.arch(exe.path) == "i386" &&
            PeInfo.imports(exe.path).any { it.startsWith("d3dx9_") || it.startsWith("d3dcompiler_") })
        if (!fix) return false
        val rel = HLSL_STALE_CACHES[name] ?: return true
        val users = File(ctx.filesDir, "container/.wine/drive_c/users")
        val marker = File(ctx.filesDir, "container/.hlsl-cache-cleared-$name")
        if (!marker.exists()) {
            users.listFiles()?.forEach { u -> runCatching { ContentManager.deleteTree(File(u, rel)) } }
            marker.writeText("1")
        }
        return true
    }
    private fun ensureRuntimeDeps(ctx: Context) {
        val win = File(ctx.filesDir, "container/.wine/drive_c/windows")
        if (!win.isDirectory) return
        val marker = File(ctx.filesDir, "container/.deps-rev")
        if (marker.isFile && marker.readText() == DEPS_REV && File(win, "system32/mfc140u.dll").isFile) return
        try {
            for ((dir, dst) in listOf("x64" to "system32", "x86" to "syswow64", "ddraw" to "cnc-ddraw")) {
                val out = File(win, dst).apply { mkdirs() }
                for (n in ctx.assets.list("deps/$dir") ?: emptyArray()) {
                    ctx.assets.open("deps/$dir/$n").use { i -> File(out, n).outputStream().use { i.copyTo(it) } }
                }
            }
            marker.writeText(DEPS_REV)
        } catch (_: Exception) {}
    }

    /**
     * files/glxstub/libGL.so.1 -> libglxstub.so (cpp/glxstub.c). The imagefs libgstgl-1.0 needs libGL.so.1, which no
     * component ships, so Proton's winegstreamer.so failed to dlopen and Wine had no WMA decoder: Fallout 4's xWMA
     * music, voices and effects were silent once gameplay started. Last on LD_LIBRARY_PATH so a real libGL wins.
     */
    private fun glxStubDir(ctx: Context): File? = try {
        val so = File(ctx.applicationInfo.nativeLibraryDir, "libglxstub.so")
        val dir = File(ctx.filesDir, "glxstub").apply { mkdirs() }
        val link = File(dir, "libGL.so.1").toPath()
        if (!so.isFile) null else {
            // nativeLibraryDir changes on every app update: relink when it moved.
            if (!java.nio.file.Files.isSymbolicLink(link) || java.nio.file.Files.readSymbolicLink(link).toString() != so.path) {
                java.nio.file.Files.deleteIfExists(link)
                java.nio.file.Files.createSymbolicLink(link, so.toPath())
            }
            dir
        }
    } catch (_: Exception) { null }

    fun env(ctx: Context, extra: Map<String, String>? = null): Map<String, String> {
        val containerDir = File(ctx.filesDir, "container")
        containerDir.mkdirs()
        ensureFex(ctx)
        val wowCopied = ensureWow64(ctx)
        ensureRuntimeDeps(ctx)
        ensureDxvk(ctx, force = wowCopied)
        val imagefs = File(ctx.filesDir, "contents/imagefs/bionic")
        val tmpDir = File(imagefs, "usr/tmp")
        tmpDir.mkdirs()

        val config = getContainerConfig(ctx)
        val wineDir = config?.first ?: run {
            val installed = ContentManager.list(ctx)
            installed.firstOrNull { it.type == "Proton" }?.dir ?: File(ctx.filesDir, "contents/Proton/default")
        }

        val drivers = DriverManager.getDrivers(ctx)
        val selectedDriver = launchOpts.get()?.driverId?.let { id -> DriverManager.find(ctx, drivers, id) }
            ?: DriverManager.getSelectedDriver(ctx, drivers)
        val icdJson = JSONObject().apply {
            put("file_format_version", "1.0.0")
            put("ICD", JSONObject().apply {
                put("library_path", selectedDriver.libPath)
                put("api_version", "1.4.0")
            })
        }
        val icdFile = File(containerDir, "panvk_icd.json")
        try {
            icdFile.writeText(icdJson.toString(2))
        } catch (_: Exception) {}

        val vklayersDir = File(containerDir, "vklayers")
        vklayersDir.mkdirs()
        val layerSoFile = File(ctx.applicationInfo.nativeLibraryDir, "libVkLayer_fbread.so")
        val layerJsonFile = File(vklayersDir, "VkLayer_panvk_fbread.json")
        val layerJson = JSONObject().apply {
            put("file_format_version", "1.0.0")
            put("layer", JSONObject().apply {
                put("name", "VK_LAYER_panvk_fbread")
                put("type", "GLOBAL")
                put("library_path", layerSoFile.absolutePath)
                put("api_version", "1.3.0")
                put("implementation_version", "1")
                put("description", "present readback")
                put("functions", JSONObject().apply {
                    put("vkGetInstanceProcAddr", "vkGetInstanceProcAddr")
                    put("vkGetDeviceProcAddr", "vkGetDeviceProcAddr")
                })
            })
        }
        try {
            layerJsonFile.writeText(layerJson.toString(2))
        } catch (_: Exception) {}

        val dxvk = isDxvkEnabled(ctx)
        // nsiproxy.sys=d: on Android the driver's netlink bind is denied (errno 13) and GetAdaptersAddresses /
        // GetBestRoute then block forever. Games probe the network at startup (UPnP, Steam API, Unity), so
        // they sat on a black screen. Without the driver those calls fail fast; services/winebus stay up.
        val dllOverrides = defaultDllOverrides(ctx)

        val envMap = mutableMapOf(
            "WINEPREFIX" to File(containerDir, ".wine").absolutePath,
            "HOME" to containerDir.absolutePath,
            "TMPDIR" to tmpDir.absolutePath,
            "PATH" to "${wineDir.absolutePath}/bin:${imagefs.absolutePath}/usr/bin:/system/bin",
            "LD_LIBRARY_PATH" to "${imagefs.absolutePath}/usr/lib:/system/lib64:${wineDir.absolutePath}/lib" +
                (glxStubDir(ctx)?.let { ":" + it.absolutePath } ?: ""),
            "WINEDLLOVERRIDES" to dllOverrides,
            "WINEDEBUG" to "fixme-all",
            "LC_ALL" to "en_US.UTF-8",
            "FONTCONFIG_PATH" to "${imagefs.absolutePath}/etc/fonts",
            "XDG_DATA_DIRS" to "${imagefs.absolutePath}/usr/share",
            "USER" to "xuser",
            // libandroid-sysvshm sysvshm_connect crashes on NULL getenv; /dev/null forces clean non-SHM fallback.
            "ANDROID_SYSVSHM_SERVER" to "/dev/null",
            // Proton's winegstreamer registers protonaudioconverterbin for audio/x-wma at a higher rank than gst-libav's
            // WMA decoders. Without Steam's transcoded-media fozdb it fails (MEDIACONV_* unset) or plays blank audio, so
            // XAudio2 xWMA (Fallout 4 music, voices, effects) was silent. Rank the real decoders first.
            "GST_PLUGIN_FEATURE_RANK" to "avdec_wmav1:MAX,avdec_wmav2:MAX,avdec_wmapro:MAX",
            "VK_ICD_FILENAMES" to icdFile.absolutePath,
            "VK_DRIVER_FILES" to icdFile.absolutePath
        )

        // DXVK/vkd3d logs go to one dir (Z: = /); SessionLogs.collect moves them into the session folder.
        val gfxLogs = SessionLogs.gfxLogDir(ctx)
        // Gaming mode skips SessionLogs.collect, so nothing moves these out: keep the newest 20.
        try { gfxLogs.listFiles { f -> f.isFile }?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.delete() } } catch (_: Exception) {}
        if (dxvk) {
            envMap["DXVK_LOG_LEVEL"] = if (PerfRecorder.gamingMode(ctx)) "warn" else "info"
            envMap["DXVK_LOG_PATH"] = "Z:" + gfxLogs.absolutePath
            DxvkHud.resolve(ctx, launchOpts.get()?.env?.get("DXVK_HUD"))?.let { envMap["DXVK_HUD"] = it }
            envMap.putAll(PerfRecorder.env()) // DXVK_STATS_FILE while a perf session is recording
        }
        envMap["VKD3D_LOG_FILE"] = "Z:" + File(gfxLogs, "vkd3d.log").absolutePath
        // Mesa disk cache in files/mesa_shader_cache: compiled shaders survive sessions
        // (keyed by driver BuildID + GPU id). Off by default on Android upstream.
        envMap["MESA_SHADER_CACHE_DIR"] = ctx.filesDir.absolutePath
        envMap["MESA_SHADER_CACHE_DISABLE"] = "false"
        envMap["MESA_SHADER_CACHE_MAX_SIZE"] = "1G"
        // 32-bit DXVK destroys each shader pipeline library after its background compile
        // and recompiles it on dxvk-cs at first draw (1-1.6 s freezes). That saves 32-bit
        // address space, which the 64-bit driver under wow64 does not use: keep them.
        if (dxvk) envMap["DXVK_CONFIG"] = "dxvk.trackPipelineLifetime = False"

        val fexDll = File(containerDir, ".wine/drive_c/windows/system32/libwow64fex.dll")
        if (fexDll.exists()) {
            envMap["HODLL"] = "libwow64fex.dll"
        }
        envMap.remove("DISPLAY")
        extra?.get("DISPLAY")?.let { envMap["DISPLAY"] = it }
        extra?.get("TMPDIR")?.let { envMap["TMPDIR"] = it }
        extra?.get("XKB_CONFIG_ROOT")?.let { envMap["XKB_CONFIG_ROOT"] = it }
        // Built-in X server publishes a real SysV shm broker socket here (replaces the /dev/null fallback).
        extra?.get("ANDROID_SYSVSHM_SERVER")?.let { envMap["ANDROID_SYSVSHM_SERVER"] = it }
        // Gamepad: LD_PRELOAD shim -> SDL virtual Xbox pad -> winebus. Graphical runs only.
        if (extra?.containsKey("DISPLAY") == true) envMap.putAll(GamepadBridge.env(ctx))
        // Android < 11 has no libc memfd_create: libxshmfence would not dlopen and X11 WSI fails with OOM.
        if (extra?.containsKey("DISPLAY") == true && android.os.Build.VERSION.SDK_INT < 30) {
            val shim = File(ctx.applicationInfo.nativeLibraryDir, "libmemfdshim.so")
            if (shim.exists()) envMap["LD_PRELOAD"] = listOfNotNull(shim.path, envMap["LD_PRELOAD"]).joinToString(":")
        }
        // X11 sw WSI (csf-v11/117) paces FIFO to this; X servers here give no real vblank.
        if (extra?.containsKey("DISPLAY") == true) {
            ctx.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
                ?.supportedModes?.maxOfOrNull { it.refreshRate }
                ?.let { envMap["MESA_VK_X11_SW_REFRESH_HZ"] = Math.round(it).toString() }
        }
        // FEX preset (default Intermediate); per-game env below may override single FEX_* keys.
        val emuMode = launchOpts.get()?.fexMode ?: ""
        if (Box64Presets.isBox(emuMode)) {
            envMap.putAll(Box64Presets.env(emuMode))
            envMap["HODLL"] = "wowbox64.dll"
        } else envMap.putAll(FexPresets.env(emuMode))
        // Per-game shortcut env wins over defaults (but not DISPLAY / display plumbing above).
        launchOpts.get()?.env?.forEach { (k, v) -> if (k != "DISPLAY" && k != "DXVK_HUD") envMap[k] = v }
        // Proton 11.0-3's winex11 unloads libXfixes when the X server has no XFIXES (ours has not), but SetCursorPos still
        // calls it. Preloaded it stays mapped, and without the extension its calls return at once.
        val xfixes = File(imagefs, "usr/lib/libXfixes.so.3")
        if (extra?.containsKey("DISPLAY") == true && xfixes.exists())
            envMap["LD_PRELOAD"] = listOfNotNull(envMap["LD_PRELOAD"], xfixes.path).joinToString(":")
        envMap.remove(EXTRA_DLL_OVERRIDES)?.let { envMap["WINEDLLOVERRIDES"] = envMap["WINEDLLOVERRIDES"] + it }
        // MangoHud Vulkan layer (graphical runs): global or per-game settings from the MangoHud page.
        // MangoHud is on by default for games; benchmark runs stay overlay-free.
        if (extra?.containsKey("DISPLAY") == true && !GameLoop.active) envMap.putAll(MangoHudSettings.env(ctx, launchOpts.get()?.gameId, containerDir))
        // OpenGL for Wine: winex11's EGL backend (HKCU X11 Driver UseEGL) loads libEGL.so.1 from the Mesa-Zink component,
        // which renders through Zink on PanVK. Appended last so imagefs libs (libexpat, libxcb...) keep priority.
        envMap.remove(GL_LIB_KEY)?.let { lib ->
            envMap["LD_LIBRARY_PATH"] = envMap["LD_LIBRARY_PATH"] + ":" + lib
            envMap["LIBGL_DRIVERS_PATH"] = "$lib/dri"
            envMap["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
            envMap["GALLIUM_DRIVER"] = "zink"
            // The built-in X server has no DRI3: without this Mesa EGL skips kopper (Zink's Vulkan WSI present) and falls
            // back to a swrast PutImage path that leaves the window black (glsmoke/Brotato rendered, nothing shown).
            envMap["LIBGL_KOPPER_DRI2"] = "1"
            envMap["WINE_USE_EGL"] = "1" // GameNative Wine's win32u only loads libEGL when this is set
            // run log then shows opengl32 / wined3d loads (RenderApi.used); a shortcut's own WINEDEBUG wins
            if (launchOpts.get()?.env?.containsKey("WINEDEBUG") != true) envMap["WINEDEBUG"] = "fixme-all,+loaddll"
        }
        // Game audio (graphical runs, set by run()): driver libs first on LD_LIBRARY_PATH, the other wine*.drv disabled.
        audioEnv.get()?.forEach { (k, v) ->
            when (k) {
                GameAudio.AUDIO_LIB_DIR -> envMap["LD_LIBRARY_PATH"] = "$v:${envMap["LD_LIBRARY_PATH"]}"
                GameAudio.AUDIO_DLL_OVERRIDES -> envMap["WINEDLLOVERRIDES"] = (envMap["WINEDLLOVERRIDES"] ?: "") + v
                else -> envMap[k] = v
            }
        }
        // FPS cap. DXVK 3.x dropped the DXVK_FRAME_RATE env (config option instead); vkd3d-proton reads VKD3D_FRAME_RATE.
        // A user-set DXVK_FRAME_RATE in the shortcut env means they manage it themselves.
        val fps = launchOpts.get()?.fpsLimit ?: 0
        if (fps in 1..1000 && launchOpts.get()?.env?.containsKey("DXVK_FRAME_RATE") != true) {
            envMap["DXVK_FRAME_RATE"] = "$fps"
            envMap["VKD3D_FRAME_RATE"] = "$fps"
            envMap["DXVK_CONFIG"] = (envMap["DXVK_CONFIG"]?.let { "$it; " } ?: "") + "dxvk.maxFrameRate = $fps"
        }
        return envMap
    }

    private fun pruneLogs(logsDir: File) {
        try {
            val files = logsDir.listFiles { f -> f.isFile && f.name.startsWith("run-") && f.name.endsWith(".log") }
            if (files != null && files.size >= 10) {
                val sorted = files.sortedBy { it.name }
                val toDelete = sorted.take(files.size - 9)
                for (f in toDelete) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }

    private fun runInternal(
        ctx: Context,
        args: List<String>,
        workingDirectory: File,
        onLine: (String) -> Unit,
        extraEnv: Map<String, String>? = null
    ): Int {
        val config = getContainerConfig(ctx)
        val wineDir = config?.first ?: run {
            val installed = ContentManager.list(ctx)
            installed.firstOrNull { it.type == "Proton" }?.dir
        }
        if (wineDir == null) {
            val msg = "Wine directory not found"
            onLine(msg)
            return -1
        }
        patchCntfrqLoop(wineDir)

        val wineBin = try {
            File(wineDir, "bin/wine").canonicalPath
        } catch (_: Exception) {
            File(wineDir, "bin/wine").absolutePath
        }

        val command = listOf(wineBin) + args

        val logsDir = File(ctx.filesDir, "logs")
        logsDir.mkdirs()
        pruneLogs(logsDir)

        val timestamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val logFile = File(logsDir, "run-$timestamp.log")

        val cmdStr = "$ " + command.joinToString(" ")
        try { logFile.appendText(cmdStr + "\n") } catch (_: Exception) {}
        onLine(cmdStr)

        val pb = ProcessBuilder(command)
        pb.directory(workingDirectory)
        val runEnv = env(ctx, extraEnv)
        pb.environment().putAll(runEnv)
        if (extraEnv == null || !extraEnv.containsKey("DISPLAY")) {
            pb.environment().remove("DISPLAY")
        }
        pb.redirectErrorStream(true)
        val info = RunInfo(logFile, System.currentTimeMillis(), command, runEnv)
        if (args.firstOrNull() != "reg") lastRun = info

        val process = try {
            pb.start()
        } catch (e: Exception) {
            val errMsg = e.message ?: e.toString()
            try { logFile.appendText(errMsg + "\n") } catch (_: Exception) {}
            onLine(errMsg)
            return -1
        }

        val aborted = synchronized(lifecycleLock) {
            if (LaunchGate.cancelled(stopRequested, state == State.STOPPING)) {
                true
            } else {
                if (state == State.RUNNING) currentProcess = process
                false
            }
        }
        if (aborted) {
            try {
                process.destroyForcibly()
            } catch (_: Exception) {}
            val cancelMsg = "Process start aborted: stop requested"
            try { logFile.appendText(cancelMsg + "\n") } catch (_: Exception) {}
            onLine(cancelMsg)
            return -1
        }

        // One buffered writer per run; flushed at most every ~1 s while lines arrive, and on exit.
        val logW = try { java.io.FileWriter(logFile, true).buffered() } catch (_: Exception) { null }
        var lastFlush = System.currentTimeMillis()
        fun log(s: String) {
            try {
                logW?.write(s); logW?.write("\n")
                val now = System.currentTimeMillis()
                if (now - lastFlush >= 1000) { logW?.flush(); lastFlush = now }
            } catch (_: Exception) {}
        }
        return try {
            process.inputStream.bufferedReader().use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val l = line!!
                    log(l)
                    onLine(l)
                }
            }
            val exitCode = process.waitFor()
            info.exit = exitCode; info.endMs = System.currentTimeMillis()
            val exitMsg = "exit=$exitCode"
            log(exitMsg)
            onLine(exitMsg)
            exitCode
        } catch (e: IOException) {
            val errMsg = e.message ?: e.toString()
            log(errMsg)
            onLine(errMsg)
            -1
        } catch (t: Throwable) {
            val errMsg = t.message ?: t.toString()
            log(errMsg)
            onLine(errMsg)
            -1
        } finally {
            try { logW?.close() } catch (_: Exception) {}
            synchronized(lifecycleLock) {
                if (currentProcess == process) {
                    currentProcess = null
                }
            }
        }
    }

    fun run(
        ctx: Context,
        args: List<String>,
        workDir: File? = null,
        onLine: (String) -> Unit = {},
        graphics: Boolean = false
    ): Int {
        synchronized(lifecycleLock) {
            if (state == State.SETTING_UP || state == State.STOPPING) {
                val msg = busyText()
                onLine(msg)
                return -1
            }
            if (state == State.RUNNING) {
                val msg = "A process is already running"
                onLine(msg)
                return -1
            }
        }

        if (!isSetup(ctx)) {
            val res = setup(ctx, onLine = onLine)
            if (res.isFailure) {
                val msg = "Container setup failed: ${res.exceptionOrNull()?.message}"
                onLine(msg)
                return -1
            }
        }
        // The screen has done this and asked already (canStart); here it is for starts without a person.
        followProton(ctx, onLine = onLine)?.let {
            onLine(it)
            return -1
        }
        if (updateFailed(ctx)) onLine("The Windows files could not be updated. Starting anyway; games may not work correctly.")

        synchronized(lifecycleLock) {
            if (state == State.SETTING_UP || state == State.STOPPING) {
                val msg = busyText()
                onLine(msg)
                return -1
            }
            if (state == State.RUNNING) {
                val msg = "A process is already running"
                onLine(msg)
                return -1
            }
            state = State.RUNNING
            stopRequested = false
            userStopped = false
            currentProcess = null
        }

        val containerDir = File(ctx.filesDir, "container")
        val x11Marker = File(containerDir, ".graphics-x11")
        var session: DisplayServer.Session? = null
        try {
            if (graphics) {
                session = DisplayServer.prepare(ctx, onLine, launchOpts.get()?.let { it.env["PANPLAY_PRESENT"] ?: it.present } ?: "")
                if (session == null || synchronized(lifecycleLock) {
                        LaunchGate.cancelled(stopRequested, state == State.STOPPING)
                    }
                ) {
                    return -1
                }
                if (!x11Marker.isFile) {
                    val regArgs = listOf(
                        "reg", "add", """HKCU\Software\Wine\Drivers""",
                        "/v", "Graphics", "/d", "x11", "/f"
                    )
                    val regCode = runInternal(ctx, regArgs, containerDir, onLine, session.env)
                    if (regCode != 0) {
                        onLine("Wine Graphics=x11 failed (exit=$regCode). Refusing graphical launch.")
                        return -1
                    }
                    wineserver(ctx, "-k", 10) // saves the registry; killPrefixProcesses below would lose the write
                    try {
                        x11Marker.createNewFile()
                        File(containerDir, ".graphics-null").delete()
                    } catch (_: Exception) {}
                }
                if (synchronized(lifecycleLock) {
                        LaunchGate.cancelled(stopRequested, state == State.STOPPING)
                    }
                ) return -1
            } else if (x11Marker.isFile) {
                val regArgs = listOf(
                    "reg", "add", """HKCU\Software\Wine\Drivers""",
                    "/v", "Graphics", "/d", "null", "/f"
                )
                val regCode = runInternal(ctx, regArgs, containerDir, onLine, null)
                if (regCode == 0) {
                    try { x11Marker.delete() } catch (_: Exception) {}
                } else {
                    onLine("Wine Graphics=null failed (exit=$regCode). Console launch continues.")
                }
            }
            if (!graphics) return runInternal(ctx, args, workDir ?: containerDir, onLine, session?.env)
            // A game from an earlier session (crashed launcher, detached child) must not keep its GPU and RAM.
            killPrefixProcesses(ctx)
            try { selectWow64Emulator(ctx, Box64Presets.isBox(launchOpts.get()?.fexMode ?: "")) } catch (e: Exception) {
                onLine("PanPlay could not switch between FEX and Box64: ${e.message}. The game was not started. Maybe the storage is full.")
                return -1
            }
            setX11Driver(ctx, onLine)
            audioEnv.set(GameAudio.start(ctx, GameAudio.resolve(ctx, launchOpts.get()?.audio),
                File(containerDir, ".wine").absolutePath, onLine))
            val code = runInternal(ctx, args, workDir ?: containerDir, onLine, session?.env)
            // The started exe can exit while the game it spawned keeps running (Fallout4Launcher, start.exe), and a
            // finished game can leave Wine processes behind that hold its memory into the next launch. Wait until
            // wineserver is gone (EXIT's "wineserver -k" ends this wait), then kill whatever is left.
            if (!synchronized(lifecycleLock) { stopRequested }) wineserver(ctx, "-w", 0)
            killPrefixProcesses(ctx)
            return code
        } finally {
            if (audioEnv.get() != null) { GameAudio.stop(ctx); audioEnv.remove() }
            if (session != null) DisplayServer.close(session)
            synchronized(lifecycleLock) {
                currentProcess = null
                if (state == State.RUNNING || state == State.STOPPING) {
                    state = State.IDLE
                    stopRequested = false
                }
            }
        }
    }

    fun run(ctx: Context, args: List<String>, onLine: (String) -> Unit): Int {
        return run(ctx, args, null, onLine)
    }

    // Per-launch shortcut overrides (args/env/driver); thread-local so run()/runInternal()/env() need no new params.
    private val launchOpts = ThreadLocal<LaunchOptions?>()
    // GameAudio.start() result for the current graphical run; read by env().
    private val audioEnv = ThreadLocal<Map<String, String>?>()

    fun runExe(ctx: Context, exePathIn: String, onLine: (String) -> Unit = {}, opts: LaunchOptions? = null): Int {
        if (isRunning()) { // before anything below changes files or settings of the running game
            onLine(updateText ?: "A process is already running")
            return -1
        }
        // A game folder (shortcut / intent / picker gave a directory) launches its main exe.
        val exePath = ShortcutStore.findExeIn(exePathIn) ?: exePathIn
        val exeFile = File(exePath).let { if (it.isFile) ShortcutStore.preferInner(it) else it }
        if (!exeFile.isFile) {
            val msg = "File not found: $exePath"
            onLine(msg)
            return -1
        }
        // Before all that follows writes into the container: what is there without a setup counts as the user's.
        if (!isSetup(ctx)) setup(ctx, onLine = onLine).onFailure {
            onLine("Container setup failed: ${it.message}")
            return -1
        }
        val fbFile = File(ctx.filesDir, "container/fb.bin")
        try { fbFile.delete() } catch (_: Exception) {}
        val workDir = exeFile.parentFile ?: File(ctx.filesDir, "container")
        applyGamePrefs(ctx, exeFile.name)
        // Native-first override is what makes Wine load the swapped-in cnc-ddraw instead of its builtin.
        // env PANPLAY_RENDER_API: game-loop env sets A/B the render API without a shortcut change.
        val api = RenderApi.norm(opts?.env?.get("PANPLAY_RENDER_API") ?: opts?.renderApi ?: RenderApi.AUTO)
        val det = RenderApi.detect(exeFile.path)
        val ddraw = swapDdraw(ctx, exeFile.path, api)
        val mesa = ContentManager.current(ctx, RenderApi.MESA_TYPE)?.takeIf { File(it.dir, "lib/libEGL.so.1").isFile }
        val gl = RenderApi.wantsGl(api, det) && mesa != null
        RenderApi.warning(api, det, mesa != null, ContentManager.current(ctx, "VKD3D") != null)?.let { onLine("Render API: $it") }
        onLine("Render API: ${RenderApi.label(api)}; detected ${det.text}" + (if (gl) "; OpenGL via Zink ${mesa?.versionName}" else ""))
        // Unity D3D11 games size their texture budget from the DXGI VRAM they see (5+ GB shared on this SoC) while the
        // device heap is ~2.4 GB: Silksong then exhausts it and dies in Mono ("Crash!!!") with a black screen.
        // Cap what DXGI reports unless the shortcut sets its own DXVK_CONFIG.
        val unity = exeFile.parentFile?.list()?.any { it.equals("UnityPlayer.dll", true) } == true
        // Fallout 4 gets the same cap (it sizes its texture budget from DXGI too) plus 2 shader compiler threads.
        val fo4 = exeFile.name.lowercase() in FO4_EXES
        val opts = if ((unity || fo4) && opts?.env?.containsKey("DXVK_CONFIG") != true) (opts ?: LaunchOptions()).let {
            it.copy(env = it.env + ("DXVK_CONFIG" to "dxvk.trackPipelineLifetime = False; dxgi.maxDeviceMemory = 2048; dxgi.maxSharedMemory = 1024" +
                (if (fo4) "; dxvk.numCompilerThreads = 2" else "")))
        } else opts
        // AoE2 (age2_x2 / empires2): the intro-video startup path ends in "undetectable problem in loading the specified
        // device driver" under Wine; its own "nostartup" switch skips it and the menu + games run.
        val aoe = exeFile.name.lowercase() in setOf("age2_x2.exe", "empires2.exe", "age2_x1.exe")
        val opts2 = if (aoe && opts?.args?.contains("nostartup") != true) (opts ?: LaunchOptions()).let { it.copy(args = it.args + "nostartup") } else opts
        val o = opts2 ?: LaunchOptions()
        // Burnout Paradise compiles its HLSL at runtime through d3dx9_37 -> d3dcompiler_43. Proton 11.0-2's bundled
        // vkd3d-shader 1.18 emits SM3 bytecode that renders the world black/garbage (same bytecode is wrong on desktop
        // RADV too); Wine 11.19's compiler (bundled in deps/x86) gives correct shaders.
        // Any 32-bit exe importing d3dx9_*/d3dcompiler_* gets it too (only x86 copies are bundled, so never x64).
        // Native wined3d is only for Burnout (HLSL_FIX_EXES): for other games it can make Wine's wined3d (GL, absent
        // on Android) initialise instead of DXVK (NFS: Most Wanted on a fresh G925 container: wined3d_adapter_gl_init).
        val hlsl = if (!needsHlslFix(ctx, exeFile)) ""
            else if (exeFile.name.lowercase() in HLSL_FIX_EXES) ";d3dcompiler_43,wined3d=n" else ";d3dcompiler_43=n"
        // GOG Fallout 4's Galaxy64.dll calls OpenSCManagerW, which crashes in the arm64ec rpcrt4 unless services.exe is
        // disabled. Only then: without services.exe there is no winedevice/winebus, so no XInput pad (Steam builds
        // without Galaxy64 run fine with services). Appended to the defaults (keeps nsiproxy.sys=d).
        if (fo4) ensureFo4Registry(ctx, exeFile, onLine)
        val galaxy = fo4 && exeFile.parentFile?.list()?.any { it.equals("Galaxy64.dll", true) } == true
        val extraOvr = (ddraw ?: "") + hlsl + (if (galaxy) ";services.exe=d" else "") + RenderApi.overrides(api)
        // Appended in env(), after ensureDxvk: reading defaultDllOverrides here on a fresh install (dxvk_enabled
        // not yet set) dropped d3d9=n, so wined3d loaded and crashed on first launch (NFS MW, G925/G720).
        val glEnv = if (gl && mesa != null) mapOf(GL_LIB_KEY to File(mesa.dir, "lib").absolutePath) else emptyMap()
        val args = (opts2?.args ?: emptyList()).let { a ->
            if (a.any { it.startsWith("--rendering-driver") }) a else a + RenderApi.godotArgs(api, det)
        }
        launchOpts.set(o.copy(env = o.env + glEnv + (if (extraOvr.isEmpty()) emptyMap() else mapOf(EXTRA_DLL_OVERRIDES to extraOvr)), args = args))
        lastUsedApi = ""
        val t0 = System.currentTimeMillis()
        try {
            return run(ctx, listOf(exeFile.absolutePath) + args, workDir = workDir, onLine = onLine, graphics = true)
        } finally {
            launchOpts.remove()
            swapDdraw(ctx, null)
            // Gfx logs are moved into the session folder later (SessionLogs.collect), so they are still here.
            val logs = SessionLogs.gfxLogDir(ctx).listFiles { f -> f.isFile && f.lastModified() >= t0 - 5000 }?.toList() ?: emptyList()
            val runLog = try { lastRun?.logFile?.takeIf { it.lastModified() >= t0 - 5000 }?.readText() ?: "" } catch (_: Exception) { "" }
            lastUsedApi = RenderApi.used(logs, runLog, gl, ddraw != null)
        }
    }

    private val FO4_EXES = setOf("fallout4.exe", "fallout4launcher.exe")
    private const val FO4_KEY = """HKLM\SOFTWARE\Wow6432Node\Bethesda Softworks\Fallout4"""

    /** Android path -> Windows path through the prefix drive links (c: prefix, d: Download, e: shared storage, else z:). */
    private fun toWinPath(ctx: Context, p: String): String {
        val c = File(ctx.filesDir, "container/.wine/drive_c").path + "/"
        val (drive, rest) = when {
            p.startsWith(c) -> "C" to p.removePrefix(c)
            p.startsWith("/storage/emulated/0/Download/") -> "D" to p.removePrefix("/storage/emulated/0/Download/")
            p.startsWith("/storage/emulated/0/") -> "E" to p.removePrefix("/storage/emulated/0/")
            else -> "Z" to p.removePrefix("/")
        }
        return "$drive:\\" + rest.replace('/', '\\')
    }

    /**
     * Fallout4.exe / Fallout4Launcher.exe read the install dir from HKLM\...\Wow6432Node\Bethesda Softworks\Fallout4
     * ("Installed Path"; the regfiles.net .reg leaves "InstalledPath" as the placeholder "Install directory"). A fresh prefix
     * has neither, so both are pointed at the exe's own folder before each launch (skipped when system.reg already has them).
     */
    private fun ensureFo4Registry(ctx: Context, exeFile: File, onLine: (String) -> Unit) {
        val dir = toWinPath(ctx, exeFile.parentFile?.path ?: return).trimEnd('\\') + "\\"
        try {
            val lines = File(ctx.filesDir, "container/.wine/system.reg").readLines()
            val at = lines.indexOfFirst { it.startsWith("""[Software\\Wow6432Node\\Bethesda Softworks\\Fallout4]""") }
            val sec = if (at < 0) emptyList() else lines.drop(at + 1).takeWhile { it.isNotBlank() }
            val want = "=\"" + dir.replace("\\", "\\\\") + "\""
            if (listOf("Installed Path", "InstalledPath").all { k -> sec.any { it == "\"$k\"$want" } }) return
        } catch (_: Exception) {}
        for (k in listOf("Installed Path", "InstalledPath"))
            run(ctx, listOf("reg", "add", FO4_KEY, "/v", k, "/d", dir, "/f"), onLine = onLine)
    }

    /**
     * Per-game config the game reads itself. Dark Souls PTDE renders its whole 3D scene black on panvk with the
     * default Blur/Antialiasing (MSAA) filter targets, so those are forced off in its ini before each launch.
     */
    private fun applyGamePrefs(ctx: Context, exeName: String) {
        if (!exeName.equals("DARKSOULS.exe", true)) return
        try {
            val ini = File(ctx.filesDir, "container/.wine/drive_c/users/xuser/AppData/Local/NBGI/DarkSouls/DarkSouls.ini")
            val want = mapOf("Blur" to "0", "Antialiasing" to "0", "ForceDisableAA" to "1")
            val lines = if (ini.isFile) ini.readLines().toMutableList() else mutableListOf("[DisplaySettingFilter]")
            val seen = mutableSetOf<String>()
            for (i in lines.indices) {
                val k = lines[i].substringBefore('=').trim()
                if (lines[i].contains('=') && k in want) { lines[i] = "$k=${want[k]}"; seen += k }
            }
            val miss = want.keys - seen
            if (miss.isEmpty() && ini.isFile && lines == ini.readLines()) return
            if (miss.isNotEmpty()) {
                val at = lines.indexOf("[DisplaySettingFilter]").let { if (it < 0) { lines += "[DisplaySettingFilter]"; lines.size } else it + 1 }
                lines.addAll(at, miss.map { "$it=${want[it]}" })
            }
            ini.parentFile?.mkdirs(); ini.writeText(lines.joinToString("\r\n") + "\r\n")
        } catch (_: Exception) {}
    }

    /**
     * DirectDraw-only games (AoE2, C&C...) need a ddraw implementation: Wine's goes through wined3d, which needs
     * OpenGL (absent on Android). For such exes the bundled cnc-ddraw (own GDI/D3D9 renderers) temporarily replaces
     * C:\\windows\\syswow64\\ddraw.dll (Wine's kept as ddraw.dll.wine) and is swapped back when the game ends and
     * before every other launch, so 3D ddraw games keep Wine's. Game folder stays untouched.
     */
    private fun swapDdraw(ctx: Context, exePath: String?, api: String = RenderApi.AUTO): String? {
        val dir = File(ctx.filesDir, "container/.wine/drive_c/windows/syswow64")
        val cnc = File(ctx.filesDir, "container/.wine/drive_c/windows/cnc-ddraw")
        val dll = File(dir, "ddraw.dll"); val keep = File(dir, "ddraw.dll.wine")
        try {
            val imp = exePath?.let { PeInfo.imports(it) } ?: emptySet()
            val sibling = exePath?.let { File(it).parentFile?.list()?.map { n -> n.lowercase() } } ?: emptyList()
            // A game folder that ships its own ddraw.dll keeps it. A windowed-mode shim (wndmode.dll) is disabled,
            // else cnc-ddraw refuses to run ("cannot combine with other DirectDraw wrappers").
            // Render API: cnc-ddraw forces the swap (even when ddraw is loaded at run time), any other explicit API skips it.
            val need = exePath != null && "ddraw.dll" !in sibling && File(cnc, "ddraw.dll").isFile && when (api) {
                RenderApi.CNC -> true
                RenderApi.AUTO -> "ddraw.dll" in imp && imp.none { it.startsWith("d3d") || it == "opengl32.dll" }
                else -> false
            }
            if (need) {
                if (!keep.isFile) dll.copyTo(keep)
                File(cnc, "ddraw.dll").copyTo(dll, overwrite = true)
                File(cnc, "ddraw.ini").copyTo(File(dir, "ddraw.ini"), overwrite = true)
                return ";ddraw=n,b" + sibling.filter { it == "wndmode.dll" }.joinToString("") { ";${it.removeSuffix(".dll")}=d" }
            } else if (keep.isFile) {
                keep.copyTo(dll, overwrite = true); keep.delete(); File(dir, "ddraw.ini").delete()
            }
        } catch (_: Exception) {}
        return null
    }

    fun runExplorer(ctx: Context, onLine: (String) -> Unit = {}): Int {
        return run(ctx, listOf("explorer", "/desktop=shell,1280x720"), onLine = onLine, graphics = true)
    }

    /** .reg header check: "Windows Registry Editor Version 5.00" (UTF-16LE or UTF-8, optional BOM) or "REGEDIT4". */
    fun isRegFile(head: ByteArray): Boolean {
        val text = when {
            head.size >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte() -> String(head, 2, head.size - 2, Charsets.UTF_16LE)
            head.size >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte() -> String(head, 3, head.size - 3, Charsets.UTF_8)
            else -> String(head, Charsets.ISO_8859_1)
        }
        return text.startsWith("Windows Registry Editor Version 5.00") || text.startsWith("REGEDIT4")
    }

    /**
     * Import a picked .reg into the (single) container prefix with "wine reg import" (handles REGEDIT4 and
     * UTF-16 v5 files as-is). Goes through run(), so it is refused while a game/wineserver owns the prefix.
     * Output lands in the normal logs/run-*.log. Returns a short result for a toast. Blocking.
     */
    fun importReg(ctx: Context, uri: Uri, onLine: (String) -> Unit = {}): String {
        val dst = File(ctx.filesDir, "container/.wine/drive_c/panplay-import.reg")
        try {
            val head = ctx.contentResolver.openInputStream(uri)?.use { s -> ByteArray(80).let { it.copyOf(s.readNBytesCompat(it)) } }
                ?: return "Import failed: cannot read file"
            if (!isRegFile(head)) return "Not a .reg file (bad header)" // short: Android toasts clip long text
            if (!isSetup(ctx)) return "Container is not set up"
            ctx.contentResolver.openInputStream(uri)?.use { i -> dst.outputStream().use { i.copyTo(it) } }
                ?: return "Import failed: cannot read file"
        } catch (e: Exception) { return "Import failed: ${e.message}" }
        val tail = ArrayDeque<String>()
        return try {
            val code = run(ctx, listOf("reg", "import", """C:\panplay-import.reg""")) { l ->
                onLine(l); tail.addLast(l); if (tail.size > 3) tail.removeFirst()
            }
            if (code == 0) "Registry file imported" else "Registry import failed (exit=$code): ${tail.joinToString(" | ")}"
        } finally { dst.delete() }
    }

    private fun java.io.InputStream.readNBytesCompat(b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }

    fun stop(ctx: Context) = synchronized(lifecycleLock) {
        if (state != State.RUNNING) {
            return
        }
        state = State.STOPPING
        stopRequested = true
        userStopped = true
        // Order matters for a clean exit: wineserver -k first (Wine tears its clients down while the X server
        // still answers), then the launcher process, then anything left, and only then the X server.

        try {
            wineserver(ctx, "-k", 10)
            currentProcess?.let { try { it.destroyForcibly() } catch (_: Exception) {} }
            killPrefixProcesses(ctx)
            DisplayServer.stopOwned()
        } finally {
            currentProcess = null
            // Latch and STOPPING stay until run() returns. Clearing them here
            // lets that owner start Wine after Stop during DisplayServer.prepare.
        }
    }

    /** Run "wineserver <flag>" for the container prefix; timeoutS 0 waits without limit. False: not started or timed out. */
    private fun wineserver(ctx: Context, flag: String, timeoutS: Long): Boolean {
        val wineDir = getContainerConfig(ctx)?.first
            ?: ContentManager.list(ctx).firstOrNull { it.type == "Proton" }?.dir ?: return false
        val wineServer = File(wineDir, "bin/wineserver")
        val bin = try { wineServer.canonicalPath } catch (_: Exception) { wineServer.absolutePath }
        try {
            val pb = ProcessBuilder(listOf(bin, flag))
            pb.directory(File(ctx.filesDir, "container"))
            pb.environment().putAll(env(ctx))
            pb.environment().remove("DISPLAY")
            pb.redirectErrorStream(true)
            val p = pb.start()
            p.inputStream.close()
            if (timeoutS == 0L) p.waitFor()
            else if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return false
            }
            return true
        } catch (_: Exception) { return false }
    }

    /** SIGKILL every process running in the container prefix, then drop the stale ntsync shm. */
    /**
     * 32-bit emulator Wine loads for WoW64 processes: HKLM\Software\Microsoft\Wow64\x86 default value. Edited in
     * system.reg directly (wineserver is dead here, and a reg.exe write would be lost to the SIGKILL cleanup).
     * Box64 = wowbox64.dll (from the Box64 content), FEX = libwow64fex.dll. Always rewritten so FEX games
     * switch back after a Box64 launch. Throws when that fails: the game must not start with half a change.
     */
    private fun selectWow64Emulator(ctx: Context, box: Boolean) {
        val reg = File(ctx.filesDir, "container/.wine/system.reg")
        if (!reg.isFile) return
        val want = if (box) "wowbox64.dll" else "libwow64fex.dll"
        if (box) ContentManager.list(ctx).firstOrNull { it.type == "Box64" && ContentManager.isComplete(it) }?.let {
            val dst = File(ctx.filesDir, "container/.wine/drive_c/windows/system32/wowbox64.dll")
            val src = File(it.dir, "system32/wowbox64.dll")
            restoreDlls(listOf(src to dst)) // by content: two builds can have the same size
        }
        val text = reg.readText(Charsets.ISO_8859_1)
        val re = Regex("""(\[Software\\\\Microsoft\\\\Wow64\\\\x86\][^\n]*\n(?:#[^\n]*\n)?@=")[^"\n]*(")""")
        val out = re.replace(text) { it.groupValues[1] + want + it.groupValues[2] }
        if (out != text) replaceText(reg, out, Charsets.ISO_8859_1)
    }

    // Wine's cursor clipping (ClipCursor / fullscreen clip) holds a pointer grab, and where it cannot grab, it resets
    // and retries in a tight loop on the game's input thread, so clicks and keys stall. GrabPointer=N makes
    // Wine skip clipping; mouse look still works through SetCursorPos warps.
    // No libGL on Android: OpenGL goes through winex11's EGL backend (Mesa-Zink component, see RenderApi).
    private const val X11_KEY = """[Software\\Wine\\X11 Driver]"""
    private val X11_VALUES = listOf("\"GrabPointer\"=\"N\"", "\"UseEGL\"=\"Y\"")

    /** True if this user.reg text has our winex11 values. The last line of a value counts, as when Wine loads the file. */
    fun hasX11Values(userReg: String): Boolean {
        var inKey = false
        val lines = userReg.lines().filter { l -> if (l.startsWith("[")) inKey = l.startsWith(X11_KEY, true); inKey }
        return X11_VALUES.all { v -> lines.lastOrNull { it.startsWith(v.substringBefore('=') + "=", true) } == v }
    }

    /** Appended to user.reg directly, for the same reason as in [selectWow64Emulator]; Wine merges a repeated key. */
    private fun setX11Driver(ctx: Context, onLine: (String) -> Unit) {
        try {
            val reg = File(ctx.filesDir, "container/.wine/user.reg")
            if (!hasX11Values(reg.readText(Charsets.ISO_8859_1))) reg.appendText("\n$X11_KEY\n" + X11_VALUES.joinToString("\n") + "\n")
        } catch (e: Exception) {
            onLine("Wine GrabPointer=N / UseEGL=Y not set (${e.message}); mouse clicks may stall in fullscreen games, OpenGL games will not render.")
        }
    }

    private fun prefixPids(winePrefix: File): List<Int> {
        val pids = mutableListOf<Int>()
        try {
            val prefixAbs = winePrefix.absolutePath
            val prefixCanon = try { winePrefix.canonicalPath } catch (_: Exception) { prefixAbs }
            val target1 = "WINEPREFIX=$prefixAbs"
            val target2 = "WINEPREFIX=$prefixCanon"
            val myPid = android.os.Process.myPid()
            for (f in File("/proc").listFiles() ?: emptyArray()) {
                val pid = f.name.toIntOrNull() ?: continue
                if (pid == myPid) continue
                try {
                    // A Wine process whose main thread exited is a zombie leader with an empty environ while its
                    // other threads live on (pipe_read on the dead wineserver), so also check each thread's environ.
                    val environs = sequenceOf(File(f, "environ")) +
                        (File(f, "task").listFiles() ?: emptyArray()).asSequence().map { File(it, "environ") }
                    val match = environs.any { environFile ->
                        val bytes = try { FileInputStream(environFile).use { it.readBytes() } } catch (_: Exception) { ByteArray(0) }
                        val entries = String(bytes, Charsets.UTF_8).split('\u0000')
                        entries.contains(target1) || entries.contains(target2)
                    }
                    if (match) pids += pid
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        return pids
    }

    private fun killPrefixProcesses(ctx: Context) {
        for (pid in prefixPids(File(ctx.filesDir, "container/.wine"))) try { Os.kill(pid, OsConstants.SIGKILL) } catch (_: Exception) {}
        // A killed Wine leaves its ntsync shm behind, which makes the next start hang.
        deleteNtsyncShm(File(ctx.filesDir, "contents/imagefs/bionic/usr/tmp"))
    }

    /** The name holds the layout version: v9 in Proton 11.0-2, v10 in 11.0-3. Only call this once no Wine process is left. */
    fun deleteNtsyncShm(tmp: File) {
        tmp.listFiles { f -> f.name.startsWith("ntsync_userspace.v") && f.name.endsWith(".shm") }?.forEach { it.delete() }
    }

    fun recentExes(ctx: Context): List<String> {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        return try {
            val jsonArray = JSONArray(raw)
            val list = mutableListOf<String>()
            for (i in 0 until jsonArray.length()) {
                list.add(jsonArray.getString(i))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addRecent(ctx: Context, path: String) {
        val current = recentExes(ctx).toMutableList()
        current.remove(path)
        current.add(0, path)
        val trimmed = if (current.size > 8) current.take(8) else current
        val jsonArray = JSONArray()
        for (item in trimmed) {
            jsonArray.put(item)
        }
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_RECENTS, jsonArray.toString()).apply()
    }

    /** Message for callers when a picked file has no real, readable path (a single-exe copy would lack its game data). */
    const val IMPORT_FAIL_MSG = "Game must be on accessible storage. Grant All files access in Settings and pick the exe from its real folder."

    /**
     * Picked document -> real filesystem path (needs All files access to be readable). Never copies:
     * a lone exe without its DLLs/data cannot run. Returns null when no readable path can be derived.
     */
    fun resolveUriToPath(ctx: Context, uri: Uri): String? {
        val cands = mutableListOf<String>()
        try {
            val docId = DocumentsContract.getDocumentId(uri)
            when (uri.authority) {
                "com.android.externalstorage.documents" -> {
                    val vol = docId.substringBefore(':')
                    val rel = docId.substringAfter(':', "")
                    val root = if (vol == "primary") "/storage/emulated/0" else "/storage/$vol"
                    cands.add("$root/$rel")
                }
                "com.android.providers.downloads.documents" ->
                    if (docId.startsWith("raw:")) cands.add(docId.removePrefix("raw:"))
                    // Downloads root lists MediaStore files as "msf:<id>"; their _data is readable with All files access.
                    else docId.removePrefix("msf:").toLongOrNull()?.let { id ->
                        ctx.contentResolver.query(
                            android.content.ContentUris.withAppendedId(android.provider.MediaStore.Files.getContentUri("external"), id),
                            arrayOf("_data"), null, null, null
                        )?.use { c -> if (c.moveToFirst()) c.getString(0)?.let { cands.add(it) } }
                    }
            }
        } catch (_: Exception) {}
        try {
            ctx.contentResolver.query(uri, arrayOf("_data"), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { cands.add(it) }
            }
        } catch (_: Exception) {}
        if (uri.scheme == "file") uri.path?.let { cands.add(it) }
        for (c in cands) {
            try {
                val f = File(c)
                if (c.split('/').none { it == ".." } && f.isFile && f.canRead()) return f.canonicalPath
            } catch (_: Exception) {}
        }
        return null
    }

    fun importUri(ctx: Context, uri: Uri): String? = resolveUriToPath(ctx, uri)

    /** Picked game folder (OpenDocumentTree) -> its main exe path, or null (needs All files access). */
    fun resolveTreeToExe(uri: Uri): String? = try {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        val vol = docId.substringBefore(':')
        val root = if (vol == "primary") "/storage/emulated/0" else "/storage/$vol"
        ShortcutStore.findExeIn(File(root, docId.substringAfter(':', "")).canonicalPath)
    } catch (_: Exception) { null }

    fun isDxvkEnabled(ctx: Context): Boolean {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("dxvk_enabled", false)
    }

    /** vkd3d-proton (D3D12) is its own VKD3D content; on by default, independent of the DXVK switch. */
    fun isVkd3dEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("vkd3d_enabled", true)

    /** d3d12 override: native vkd3d-proton when enabled, else Wine's builtin (ignores the copied dlls). */
    private fun defaultDllOverrides(ctx: Context): String =
        if (!isDxvkEnabled(ctx)) "mscoree,mshtml=d;nsiproxy.sys=d"
        else "mscoree,mshtml=d;d3d8,d3d9,d3d10core,d3d11,dxgi=n,b;d3d12,d3d12core=" +
            (if (isVkd3dEnabled(ctx)) "n,b" else "b") + ";nsiproxy.sys=d"

    private fun copyDlls(src: InstalledContent, dlls: List<String>, win: File) {
        for (d in listOf("system32", "syswow64")) {
            File(win, d).mkdirs()
            for (dll in dlls) File(src.dir, "$d/$dll").takeIf { it.isFile }?.copyTo(File(win, "$d/$dll"), overwrite = true)
        }
    }

    fun setVkd3dEnabled(ctx: Context, on: Boolean): String? {
        if (!isSetup(ctx)) return "Container is not set up"
        if (on) {
            val v = ContentManager.list(ctx).firstOrNull { it.type == "VKD3D" && ContentManager.isComplete(it) }
                ?: return "vkd3d-proton content is not installed"
            try { copyDlls(v, listOf("d3d12.dll", "d3d12core.dll"), File(ctx.filesDir, "container/.wine/drive_c/windows")) }
            catch (e: Exception) { return "Failed to copy vkd3d-proton DLLs: ${e.message}" }
        }
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean("vkd3d_enabled", on).apply()
        return null
    }

    /** DXVK defaults on (wined3d needs GL, which Android lacks); also restores DLLs wiped by a container rebuild. */
    private fun ensureDxvk(ctx: Context, force: Boolean = false) {
        if (!isSetup(ctx)) return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val win = File(ctx.filesDir, "container/.wine/drive_c/windows")
        val installed = ContentManager.list(ctx)
        val dxvk = installed.firstOrNull { it.type == "DXVK" }
        val vk = installed.firstOrNull { it.type == "VKD3D" }
        val vkMissing = isVkd3dEnabled(ctx) && vk != null && listOf("system32", "syswow64").any { d ->
            File(vk.dir, "$d/d3d12core.dll").let { it.isFile && it.length() != File(win, "$d/d3d12core.dll").length() }
        }
        val missing = !File(win, "system32/dxgi.dll").exists() || vkMissing ||
            (dxvk != null && listOf("system32", "syswow64").any { d ->
                File(dxvk.dir, "$d/d3d11.dll").let { it.isFile && it.length() != File(win, "$d/d3d11.dll").length() }
            }) ||
            (dxvk != null && prefs.getString("dxvk_applied", null) != dxvk.dir.name) // same-size DLL updates (3.1.1-4 -> -5)
        if (!prefs.contains("dxvk_enabled") || (isDxvkEnabled(ctx) && (missing || force))) setDxvkEnabled(ctx, true)
    }

    fun setDxvkEnabled(ctx: Context, on: Boolean): String? {
        if (!isSetup(ctx)) {
            return "Container is not set up"
        }
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (on) {
            val installed = ContentManager.list(ctx)
            val dxvk = installed.firstOrNull { it.type == "DXVK" }
                ?: return "DXVK content is not installed"

            val containerDir = File(ctx.filesDir, "container")
            val winePrefix = File(containerDir, ".wine")
            val dstSys32 = File(winePrefix, "drive_c/windows/system32")
            val dstSyswow64 = File(winePrefix, "drive_c/windows/syswow64")
            dstSys32.mkdirs()
            dstSyswow64.mkdirs()

            val dlls = DXVK_DLLS
            val srcSys32 = File(dxvk.dir, "system32")
            val srcSyswow64 = File(dxvk.dir, "syswow64")

            try {
                for (dll in dlls) {
                    val s32 = File(srcSys32, dll)
                    if (s32.isFile) {
                        s32.copyTo(File(dstSys32, dll), overwrite = true)
                    }
                    val swow64 = File(srcSyswow64, dll)
                    if (swow64.isFile) {
                        swow64.copyTo(File(dstSyswow64, dll), overwrite = true)
                    }
                }
            } catch (e: Exception) {
                return "Failed to copy DXVK DLLs: ${e.message}"
            }
            prefs.edit().putString("dxvk_applied", dxvk.dir.name).apply()
            prefs.edit().putBoolean("dxvk_enabled", true).apply()
            // Migration/restore: D3D12 dlls come from the separate VKD3D package.
            if (isVkd3dEnabled(ctx)) installed.firstOrNull { it.type == "VKD3D" && ContentManager.isComplete(it) }?.let {
                try { copyDlls(it, listOf("d3d12.dll", "d3d12core.dll"), File(winePrefix, "drive_c/windows")) }
                catch (e: Exception) { return "Failed to copy vkd3d-proton DLLs: ${e.message}" }
            }
        } else {
            prefs.edit().putBoolean("dxvk_enabled", false).apply()
        }
        return null
    }
}

typealias Containers = ContainerManager

/** DXVK HUD: global on/off + items (Settings > Graphics); a game's own DXVK_HUD env line wins ("0" / "off" / empty = off). */
object DxvkHud {
    const val DEFAULT = "full"
    private fun p(c: Context) = c.getSharedPreferences("dxvk_hud", Context.MODE_PRIVATE)
    fun enabled(c: Context) = p(c).getBoolean("on", true)
    fun params(c: Context): String = p(c).getString("params", null)?.trim()?.ifEmpty { null } ?: DEFAULT
    fun set(c: Context, on: Boolean, params: String) = p(c).edit().putBoolean("on", on).putString("params", params.trim()).apply()

    /** DXVK_HUD value to set, or null for no HUD. [perGame]: the game's DXVK_HUD env value, null = use the global setting. */
    fun resolve(c: Context, perGame: String?): String? {
        val v = perGame?.trim() ?: if (enabled(c)) params(c) else return null
        return v.takeUnless { it.isEmpty() || it == "0" || it.equals("off", true) }
    }
}
