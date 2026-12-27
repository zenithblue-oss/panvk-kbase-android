package dev.zenithblue.panvklauncher

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import com.winlator.renderer.FrameGen
import com.winlator.xserver.FramePacer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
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
    /** SETTING_UP makes a new prefix. Unlike an update it can be stopped: the half-made prefix is deleted. */
    private var creating = false
    private var currentProcess: Process? = null

    /** Last real (non-registry) Wine run: log file, env, exit code. Read by [SessionLogs] after the run returns. */
    class RunInfo(val logFile: File, val startMs: Long, val command: List<String>, val env: Map<String, String>) { // command: as shown, see SecretArgs
        @Volatile var exit: Int = Int.MIN_VALUE
        @Volatile var deviceLost = false
        @Volatile private var crashed: Pair<Long, String>? = null
        private val missing = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
        fun line(s: String) {
            wineCrash(s)?.let { crashed = System.currentTimeMillis() to it }
            if (missing.size < 200) missingDll(s)?.let { missing += it }
        }
        /** The DLL that the program did not start without, "" when the log names none. */
        fun missing() = if (exit == NO_DLL) missingRoot(missing) else ""
        /** The crash that ended the session. Not one long before the end: that was a helper, the game went on. */
        fun crash(endMs: Long) = crashed?.takeIf { endMs - it.first < 60_000 }?.second.orEmpty()
    }
    @Volatile var lastRun: RunInfo? = null

    /** True when the current/last run was ended by Stop / the overlay EXIT button (not by the game itself). */
    @Volatile var userStopped = false

    /** Overlay EXIT: stop Wine + wineserver, then the X server (finishes the display activity). Blocking, call off the UI thread. */
    fun exitSession(ctx: Context) {
        stop(ctx) // no-op unless a run is active
        DisplayServer.stopOwned()
    }

    val WAIT = Words(R.string.windows_wait)

    fun isSettingUp(): Boolean = synchronized(lifecycleLock) { state == State.SETTING_UP }

    private fun busy() = if (state == State.SETTING_UP) UserMessage(WAIT.id) else UserMessage(R.string.windows_busy, state.name)

    /** Why the last [runExe] or [install] did not get to Wine, for the screen. The log has it in English. */
    @Volatile var refused: UserMessage? = null; private set
    private fun refuse(why: UserMessage, onLine: (String) -> Unit): Int {
        refused = why
        onLine(why.message!!)
        return -1
    }

    fun isRunning(): Boolean = synchronized(lifecycleLock) {
        state != State.IDLE // SETTING_UP too: a tap while the prefix is made or updated must not start a second run
    }

    /** Prefix folder of a start (see [ProtonPrefix]), the Proton that it belongs to ([ContentManager.PANPLAY] or a version), and the game's choices. */
    private class Prefix(val dir: File, val use: String, val game: Map<String, String> = emptyMap())
    /** The prefix that this thread prepares or runs. */
    private val launchPrefix = ThreadLocal<Prefix?>()
    /** The prefix of the running Wine, for stop() and other threads. */
    @Volatile private var runningPrefix: Prefix? = null
    /** Folder of the last start, for the logs. */
    @Volatile var lastPrefix: File? = null; private set

    private fun original(ctx: Context) = File(ctx.filesDir, "container")
    private fun prefixDir(ctx: Context): File = (launchPrefix.get() ?: runningPrefix)?.dir ?: original(ctx)

    /** Whose Proton the original prefix belongs to: [ContentManager.PANPLAY] or the version of the user's own. */
    fun originalUse(ctx: Context): String {
        val json = readJson(File(original(ctx), "container.json"))
        return if (json.optString(USE_PROTON) == ContentManager.PANPLAY) ContentManager.PANPLAY else originalUse(json, ContentManager.list(ctx))
    }

    private fun prefixOf(ctx: Context, game: Map<String, String>): Prefix {
        val use = game["Proton"].orEmpty().ifEmpty { ComponentChoice.global(ctx)["Proton"] ?: ContentManager.PANPLAY }
        val own = originalUse(ctx)
        return if (use == own || !separate(ctx)(use)) Prefix(original(ctx), own, game) else Prefix(extraPrefix(ctx, use), use, game)
    }

    /**
     * Whether Proton [use] has other Windows files than the original prefix. The exact version of ours that the original prefix
     * runs now is no reason for a second one. With a newer one installed it is: the original prefix goes on to that.
     * [exists]: it has some already, and a game must never go from them to others by itself.
     */
    internal fun isSeparate(use: String, originalUse: String, stored: String, installed: List<InstalledContent>, exists: Boolean): Boolean =
        use != originalUse && (exists || !(originalUse == ContentManager.PANPLAY &&
            ContentManager.protonExact(ContentManager.PANPLAY, installed)?.let { it.versionName == use && it.dir.path == stored } == true))

    /** Not only when they are complete: damaged ones can hold saves too. */
    private fun hasExtra(ctx: Context, use: String) = ContainerCheck.of(extraPrefix(ctx, use)).state != ContainerCheck.State.UNUSED

    /** [isSeparate] for the present state, for a list of versions. */
    fun separate(ctx: Context): (String) -> Boolean {
        val own = originalUse(ctx)
        val stored = storedProton(ctx)
        val installed = ContentManager.list(ctx)
        return { isSeparate(it, own, stored, installed, hasExtra(ctx, it)) }
    }

    /** Folders of the prefixes where a path on C: of [game] can be: its own, then the original one. */
    fun prefixesOf(ctx: Context, game: Map<String, String>): List<File> = listOf(prefixOf(ctx, game).dir, original(ctx)).distinct()

    /** True when the prefix of this start has a users folder of its own in place of the link to the shared one. */
    fun hasOwnUsers(ctx: Context, game: Map<String, String>): Boolean =
        prefixOf(ctx, game).dir.let { it != original(ctx) && ProtonPrefix.ownUsers(it) != null }

    /** Moves that folder into the original container, where the Files app shows it. */
    fun moveOwnUsers(ctx: Context, game: Map<String, String>) {
        val dir = prefixOf(ctx, game).dir
        if (!endLeftovers(ctx) || claim { ProtonPrefix.moveOwnUsers(ctx.filesDir, dir); true } == null) throw UserMessage(R.string.common_busy)
    }

    /** The Windows files that are there: whose Proton they belong to, and their folder. */
    fun containers(ctx: Context): List<Pair<String, File>> = if (!isSetup(ctx)) emptyList() else
        listOf(originalUse(ctx) to original(ctx)) + extraPrefixes(ctx).filter { isSetup(it) }.map { readJson(File(it, "container.json")).optString(USE_PROTON).ifEmpty { it.name } to it }

    /** Whose Windows files a game with these choices uses, see [containers]. */
    fun containerOf(ctx: Context, game: Map<String, String>): String = prefixOf(ctx, game).use

    /** Folder of the prefix for Proton [version], when the original one does not belong to it. */
    fun extraPrefix(ctx: Context, version: String): File =
        ProtonPrefix.folder(ctx.filesDir, version.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.'), "")

    private fun <T> at(prefix: Prefix, block: () -> T): T {
        val before = launchPrefix.get()
        launchPrefix.set(prefix)
        try { return block() } finally { launchPrefix.set(before) }
    }

    /** What to tell the user before a start with [game]'s choices that creates a new prefix; null = nothing new. */
    fun newPrefixNotice(ctx: Context, game: Map<String, String>): UserMessage? {
        val p = prefixOf(ctx, game)
        return if (p.dir == original(ctx) || hasExtra(ctx, p.use)) null else noticeText(p.use, originalUse(ctx))
    }

    /** Name of a Proton, as an argument of a sentence. */
    private fun protonName(use: String): Any = if (use == ContentManager.PANPLAY) Words(R.string.prefix_panplay) else "Proton ${versionLabel(use)}"

    internal fun noticeText(use: String, originalUse: String): UserMessage {
        val name = protonName(use)
        // The original prefix goes from one version of ours to the next, so this version can have used it before.
        val before = if (use != ContentManager.PANPLAY && use in ContentManager.SHIPPED_PROTON && originalUse == ContentManager.PANPLAY)
            Words(R.string.windows_notice_before, name, Words(R.string.component_own)) else null
        return UserMessage(listOfNotNull(before, Words(R.string.windows_notice_new, name), Words(R.string.windows_notice_shared), Words(R.string.windows_notice_separate)))
    }

    /** An extra prefix that is damaged. The whole sentence, with the name of its Proton. */
    private class ExtraDamaged(use: String) :
        UserMessage(R.string.windows_extra_damaged, use, Words(R.string.settings_title), Words(R.string.settings_tab_components))

    /** Why a setup has failed, as an argument of a sentence. */
    private fun reason(t: Throwable): Any = t as? UserMessage ?: "${t.message}"

    /** Creates the prefix of this start when needed and makes sure that it shares the saves. Returns why Wine must not start, or null. */
    private fun preparePrefix(ctx: Context, onLine: (String) -> Unit): UserMessage? {
        var p = launchPrefix.get() ?: return null
        if (!isSetup(ctx)) {
            setup(ctx, onLine = onLine).exceptionOrNull()?.let { return UserMessage(R.string.windows_setup_failed, reason(it)) }
            p = prefixOf(ctx, p.game) // only now it is known which Proton the original prefix belongs to
            launchPrefix.set(p)
        }
        if (p.dir == original(ctx)) return null
        if (!isSetup(p.dir)) return setup(ctx, p, Fix.NONE, false, onLine).exceptionOrNull()?.let {
            it as? ExtraDamaged ?: UserMessage(R.string.windows_extra_failed, p.use, reason(it))
        }
        return try { claim { ProtonPrefix.linkUsers(ctx.filesDir, p.dir) }; null } catch (e: Exception) { e as? UserMessage ?: UserMessage(listOf(e.message ?: "$e")) }
    }

    /** Makes everything ready that a start with [game]'s choices would do first. Returns why Wine must not start, or null. */
    fun makeReady(ctx: Context, game: Map<String, String>, onLine: (String) -> Unit): UserMessage? =
        at(prefixOf(ctx, game)) { preparePrefix(ctx, onLine) ?: followHere(ctx, false, onLine) }

    /** Folders of all extra prefixes. Each has the name of its Proton, or [ContentManager.PANPLAY]. */
    fun extraPrefixes(ctx: Context): List<File> =
        File(ctx.filesDir, "containers").listFiles { f -> f.isDirectory }?.sortedBy { it.name } ?: emptyList()

    /** Which Protons the extra prefixes need. An update must keep them. */
    fun extraVersions(ctx: Context): List<String> = extraPrefixes(ctx).flatMap { versionsOf(readJson(File(it, "container.json"))) }

    /** The chosen version, and the one that made the Windows files: with [ContentManager.PANPLAY] it stays needed until they are updated. */
    internal fun versionsOf(json: JSONObject): List<String> =
        listOf(json.optString(USE_PROTON), File(json.optString("wine")).name).filter { it.isNotEmpty() && it != ContentManager.PANPLAY }.distinct()

    /** Deletes an extra prefix, never the saves: a users folder of its own moves away first. False while Wine runs. */
    fun deletePrefix(ctx: Context, folder: File): Boolean = whenIdle(ctx.filesDir) { } != null && claim {
        ProtonPrefix.moveOwnUsers(ctx.filesDir, folder)
        ProtonPrefix.delete(ctx.filesDir, folder)
    } != null

    /** True when the original prefix exists. */
    fun isSetup(ctx: Context): Boolean = ContainerRescue.isReady(ctx.filesDir)

    private fun isSetup(containerDir: File): Boolean = ContainerCheck.isReady(containerDir)

    private fun getContainerConfig(ctx: Context): Pair<File, File?>? {
        val jsonFile = File(prefixDir(ctx), "container.json")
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
                if (ticks >= 120 && !hung.getAndSet(true)) onLine("Wine took more than 20 minutes for the Windows files and was stopped.")
                if (ticks >= 120 || stopped()) killPrefixProcesses(ctx)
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
        return installed.firstOrNull { it.type == "Proton" && ContentManager.isComplete(it) && it.dir.path == old.optString("wine") }
            ?: if (old.length() == 0) firstProton(installed) else ContentManager.protonExact(originalUse(old, installed), installed)
    }

    /**
     * Makes the original prefix. Without [fix], the user's answer, it never touches one that was used: then it fails and says what
     * is wrong. New Windows files that were chosen before and are not finished go on without asking again.
     * [ours]: the user agreed to PanPlay's Proton, because the one of the container is missing.
     */
    fun setup(ctx: Context, fix: Fix = Fix.NONE, ours: Boolean = false, onLine: (String) -> Unit = {}): Result<Unit> =
        setup(ctx, Prefix(original(ctx), ContentManager.PANPLAY), fix, ours, onLine)

    private fun setup(ctx: Context, prefix: Prefix, fix: Fix, ours: Boolean, onLine: (String) -> Unit): Result<Unit> =
        at(prefix) { setupHere(ctx, prefix, fix, ours, onLine) }

    private fun setupHere(ctx: Context, prefix: Prefix, fix: Fix, ours: Boolean, onLine: (String) -> Unit): Result<Unit> {
        val dir = prefix.dir
        val extra = dir != original(ctx)
        // Also what a killed first setup has left, up to 834 MB: else a check that fails before it is made again would never free it.
        var made = ContainerCheck.isHalfMade(dir)
        var repair = false
        var slow = false
        fun discard() = if (extra) ProtonPrefix.delete(ctx.filesDir, dir) else ContentManager.deleteTree(dir)
        fun finish() {
            if (extra) return
            if (ContainerRescue.isPending(ctx.filesDir)) {
                wineserver(ctx, "-k", 10) // saves the registry; nothing may use the users folder while it moves
                killPrefixProcesses(ctx)
                ContainerRescue.finish(ctx.filesDir) { OldContainerNote.add(ctx, it); onLine(it.message.message!!) }
            }
            ContainerProblem.solved()
        }
        // Only what this run or a killed one before it has made, and not when the user has put something into it meanwhile.
        fun undo() {
            val pending = !extra && ContainerRescue.isPending(ctx.filesDir)
            if (!made && !repair && !pending) return
            killPrefixProcesses(ctx) // they could write there meanwhile
            if ((made || pending) && ContainerCheck.of(dir).state == ContainerCheck.State.UNUSED) discard()
        }

        fun stopHere() {
            if (stopped()) throw UserMessage(if (repair || (!extra && ContainerRescue.isPending(ctx.filesDir))) R.string.windows_stopped else R.string.windows_stopped_again)
        }

        fun refuse(found: ContainerCheck.Result): Nothing {
            if (extra) throw ExtraDamaged(prefix.use)
            val why = found.message
            ContainerProblem.report(why, found)
            throw why
        }

        synchronized(lifecycleLock) {
            if (if (extra) isSetup(dir) else isSetup(ctx)) {
                return Result.success(Unit)
            }
            if (state != State.IDLE) {
                val why = busy()
                onLine(why.message!!)
                return Result.failure(why)
            }
            state = State.SETTING_UP
            creating = true
            stopRequested = false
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
            if (!damaged && !extra) ContainerProblem.solved()
            val installed = ContentManager.list(ctx)
            val imagefs = File(ctx.filesDir, "contents/imagefs/bionic")
            if (!imagefs.isDirectory || !installed.any { it.type == "imagefs" && it.versionName == "bionic" }) {
                throw UserMessage(R.string.component_is_missing, "imagefs_bionic rootfs")
            }

            // The original prefix stays with its Proton when it is repaired or made again.
            val old = (if (!extra && (damaged || ContainerRescue.isPending(ctx.filesDir))) ContainerRescue.settings(ctx.filesDir) else emptyList())
                .map { readJson(it) }.firstOrNull { it.optString("wine").isNotEmpty() } ?: JSONObject()
            val wine = (if (extra) ContentManager.protonExact(prefix.use, installed) else protonAfter(if (ours) JSONObject() else old, installed)) ?: run {
                val use = if (extra || ours) ContentManager.PANPLAY else originalUse(old, installed)
                if (use == ContentManager.PANPLAY) {
                    val why = noProton()
                    if (damaged) ContainerProblem.report(why)
                    throw why
                }
                val own = ContentManager.protonExact(ContentManager.PANPLAY, installed)
                val why = ContainerRescue.protonMissing(use, own?.versionName)
                // A pending container is put back below: then it has to be put aside again.
                ContainerProblem.report(why, instead = (if (damaged) fix else Fix.RENEW).takeIf { own != null })
                throw why
            }
            // Setup always uses PanPlay's FEX. run() puts the chosen one in place.
            val fex = ComponentChoice.pick("FEXCore", emptyMap(), emptyMap(), installed).content
            if (made) { // before the free space is measured
                killPrefixProcesses(ctx)
                if (ContainerCheck.of(dir).state == ContainerCheck.State.UNUSED) discard()
            }
            // wineboot returns 0 with full storage
            ContainerRescue.spaceProblem(ctx.filesDir.usableSpace, damaged && fix == Fix.REPAIR, wine.dir, dir)?.let { why ->
                if (!extra) ContainerProblem.report(why, found)
                throw why
            }
            progress = CREATING
            part = Words(R.string.first_prepare_copy)
            updating = true
            // Left by a killed launcher, they could still write there.
            stopOtherPrefixes(ctx)
            killPrefixProcesses(ctx)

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
                    discard()
                }
                dir.mkdirs() // false when ContainerDocumentsProvider was faster
                if (!File(dir, ContainerCheck.STARTED).createNewFile()) {
                    throw IOException("Failed to create container directory: ${dir.absolutePath}")
                }
                made = true
                if (extra) {
                    onLine("PanPlay is creating the Windows files for Proton ${prefix.use}. This happens once.")
                    // The pack has empty user folders of its own. They go before the prefix gets its place, so a real users folder there is never ours.
                    val stage = File(ContentManager.staging(ctx.filesDir), "prefix_${System.nanoTime()}")
                    try {
                        if (!stage.mkdirs()) throw IOException("Failed to create ${stage.path}")
                        if (prefixPack.exists()) ContentManager.extractTar(prefixPack, stage, lenient = true)
                        ContentManager.deleteTree(File(stage, ".wine/drive_c/users"))
                        val unpacked = File(stage, ".wine")
                        if (unpacked.exists() && !unpacked.renameTo(File(dir, ".wine"))) throw IOException("Failed to move ${unpacked.path}")
                    } finally { ContentManager.deleteTree(stage) }
                    ProtonPrefix.linkUsers(ctx.filesDir, dir) // before Wine sees the prefix, or it creates its own users folder
                } else if (prefixPack.exists()) {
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

            if (fex != null) ComponentPrefix.apply("FEXCore", fex.dir, File(winePrefix, "drive_c/windows"), wine.dir)
            File(wine.dir, "lib/wine/i386-windows").listFiles { f -> f.isFile && f.extension.lowercase() in WOW64_EXT }
                ?.forEach { f -> File(syswow64, f.name).let { if (!it.exists()) f.copyTo(it) } }

            val containerJson = readJson(File(dir, "container.json")).apply {
                put("wine", wine.dir.absolutePath)
                put("fex", fex?.dir?.absolutePath ?: "")
                put(USE_PROTON, if (extra) prefix.use else ContentManager.protonUse(wine))
                // An update that did not finish is done by the wineboot below. If that fails, markUnfinished() or the missing mark of a finished setup tells it.
                remove("updating")
                remove("update_failed")
            }
            writeJson(File(dir, "container.json"), containerJson)

            if (repair) removeCutOff(winePrefix, wine.dir).forEach(onLine)
            // -r leaves out the Run keys and the StartUp folder: a launcher there would stay open, and this would never end.
            part = Words(R.string.first_prepare_start)
            val result = boot(ctx, listOf("-u", "-r"), dir, wine.dir, CREATING_LONG, onLine)
            stopHere()
            slow = result.slow
            var done = result.done
            part = Words(R.string.first_prepare_settings)
            val pending = !extra && ContainerRescue.isPending(ctx.filesDir)
            if (setupFailed(ContainerCheck.hasWindowsFiles(dir), done, repair, pending, result.wineFailed))
                throw UserMessage(if (slow) R.string.windows_too_slow else R.string.windows_not_finished)
            if (done) { // else a hanging Wine would cost the 20 minutes once more
                File(dir, ".graphics-x11").delete() // the next line undoes what this mark of a repaired container says
                val regArgs = listOf("reg", "add", """HKCU\Software\Wine\Drivers""", "/v", "Graphics", "/d", "null", "/f")
                var regCode = -1
                slow = !limited(ctx, onLine) { regCode = runInternal(ctx, regArgs, dir, onLine) }
                stopHere()
                if (slow && repair) throw UserMessage(R.string.windows_too_slow)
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
            sync()
            if (repair) ContainerRescue.repaired(dir)
            else if (!File(dir, ContainerCheck.STARTED).renameTo(File(dir, ContainerCheck.DONE))) throw UserMessage(R.string.windows_not_saved)
            finish()
            Result.success(Unit)
        } catch (t: Throwable) {
            try {
                undo()
            } catch (_: Exception) {}
            // Else the Files app would not show the saves until a later try succeeds.
            val back = !extra && runCatching { ContainerRescue.putBack(ctx.filesDir) }.isSuccess
            if (ContainerProblem.open && ContainerProblem.instead != null) Unit // that question stays
            else if (repair || back) ContainerCheck.of(dir).let {
                ContainerProblem.report(UserMessage(listOf(reason(t), it.message)), it)
            } else if (!extra && ContainerRescue.isPending(ctx.filesDir) && !ContainerProblem.open) {
                ContainerProblem.report(UserMessage(listOf(Words(R.string.windows_new_unfinished, reason(t)), Words(R.string.windows_new_unfinished_saves), ContainerCheck.KEEP)))
            } else if (slow && !extra) ContainerProblem.report(UserMessage(listOf(reason(t))), again = true)
            Result.failure(t)
        } finally {
            updating = false
            part = null
            synchronized(lifecycleLock) {
                state = State.IDLE
                creating = false
                stopRequested = false
            }
        }
    }

    private fun stopped() = synchronized(lifecycleLock) { stopRequested }

    val UPDATING = Words(R.string.windows_updating)
    private val UPDATING_LONG = Words(R.string.windows_updating_long)
    private val CREATING = Words(R.string.windows_creating)
    private val CREATING_LONG = Words(R.string.windows_creating_long)
    /** What the screen asks after an update that failed, with the names of its two buttons. */
    val UPDATE_FAILED = Words(R.string.windows_update_failed, Words(R.string.common_try_again), Words(R.string.common_start_anyway))
    internal fun noProton() = UserMessage(R.string.windows_no_proton, Words(R.string.settings_title), Words(R.string.settings_tab_components))
    internal fun noSpaceToUpdate() = UserMessage(R.string.windows_update_no_space, Words(R.string.unit_mb, UPDATE_BYTES shr 20))
    private const val UPDATE_BYTES = 300L shl 20
    /** container.json: whose Proton the container uses, [ContentManager.PANPLAY] or the exact version of another one. */
    const val USE_PROTON = "use_Proton"

    /** What to show while a prefix is created or updated, else null. */
    val updateText: Words? get() = if (updating) progress else null
    /** True while a prefix is created or updated. Apart from [progress], which a last tick of the watchdog can still set. */
    @Volatile var updating = false; private set
    @Volatile private var progress = UPDATING
    /** What a set-up does now, for the pages of the first start. */
    @Volatile var part: Words? = null; private set

    /** Runs [block] as the only user of the container, or returns null when it is busy. */
    internal fun <T> claim(block: () -> T): T? {
        synchronized(lifecycleLock) {
            if (state != State.IDLE) return null
            state = State.SETTING_UP
        }
        try { return block() } finally { synchronized(lifecycleLock) { state = State.IDLE } }
    }

    /** Deletes what a killed first setup left. Never a used container, nor an unfinished repair or new Windows files. */
    fun clearHalfMade(ctx: Context) {
        val dir = original(ctx)
        fun halfMade() = !ContainerRescue.isPending(ctx.filesDir) && ContainerCheck.isHalfMade(dir)
        if (halfMade()) claim {
            killPrefixProcesses(ctx) // they could write there meanwhile
            if (halfMade()) try { ContentManager.deleteTree(dir) } catch (_: Exception) {} // setup() deletes the rest, or says why not
        }
    }

    /** Ends Wine processes that a killed launcher left. False while a Windows program or an update of this launcher runs. */
    fun endLeftovers(ctx: Context): Boolean = claim {
        val running = prefixPids(ctx.filesDir).values.toSet()
        for (d in running) at(Prefix(d, "")) { wineserver(ctx, "-k", 10) } // saves the registry
        if (running.isNotEmpty()) killPrefixProcesses(ctx)
    } != null

    /** Runs the short [block] while nothing can start Wine, or returns null when a Windows program or an update runs. */
    fun <T> whenIdle(filesDir: File, block: () -> T): T? {
        if (prefixPids(filesDir).isNotEmpty()) return null // left by a killed launcher
        return synchronized(lifecycleLock) { if (state == State.IDLE) block() else null }
    }

    /**
     * Whose Proton the original prefix [json] belongs to. A prefix never goes from one Proton to another one's, so the files in it
     * decide: a prefix that PanPlay's Proton has updated is PanPlay's. Before the entry existed, the stored path tells it, also
     * when that Proton is damaged or gone.
     */
    internal fun originalUse(json: JSONObject, installed: List<InstalledContent>): String {
        val use = json.optString(USE_PROTON, "")
        val stored = json.optString("wine", "")
        val now = installed.firstOrNull { it.type == "Proton" && it.dir.path == stored }
        return when {
            use == ContentManager.PANPLAY || (now != null && ContentManager.ours(now)) -> ContentManager.PANPLAY
            use.isNotEmpty() -> use
            now != null -> now.versionName
            // Of a folder that is gone only the name can tell; no path counts as ours.
            stored.isEmpty() || File(stored).name in ContentManager.SHIPPED_PROTON -> ContentManager.PANPLAY
            else -> File(stored).name
        }
    }

    private fun json(p: Prefix) = readJson(File(p.dir, "container.json"))

    /** The last update of the prefix for the present Proton ended without success. After a kill this is false: it just runs again. */
    internal fun updateFailed(json: JSONObject, installed: List<InstalledContent>, use: String): Boolean =
        json.has("update_failed") && ContentManager.protonExact(use, installed)?.dir?.path == json.optString("wine", "")

    /** [game]: the choices of the game that is about to start, here and below. */
    fun updateFailed(ctx: Context, game: Map<String, String> = emptyMap()): Boolean =
        prefixOf(ctx, game).let { updateFailed(json(it), ContentManager.list(ctx), it.use) }

    /** The Proton that creates the original prefix: ours. The user's own only when ours is not there at all, not when it is damaged. */
    internal fun firstProton(installed: List<InstalledContent>): InstalledContent? = ContentManager.protonFor(ContentManager.PANPLAY, installed)
        ?.takeUnless { p -> !ContentManager.ours(p) && installed.any { it.type == "Proton" && ContentManager.ours(it) } }

    /** This start needs PanPlay's Proton, which is missing or damaged. A missing one of the user's choice is a [ComponentChoice.Problem]. */
    fun needsProton(ctx: Context, game: Map<String, String> = emptyMap()): Boolean {
        val installed = ContentManager.list(ctx)
        if (!isSetup(ctx) && firstProton(installed) == null) return true
        return isSetup(ctx) && prefixOf(ctx, game).use == ContentManager.PANPLAY && ContentManager.protonExact(ContentManager.PANPLAY, installed) == null
    }

    /** The next [followProton] has to switch the Proton of [use] or update its [prefix]. */
    internal fun updatePending(json: JSONObject, installed: List<InstalledContent>, use: String, prefix: File): Boolean {
        val proton = ContentManager.protonExact(use, installed) ?: return false
        return proton.dir.path != json.optString("wine", "") || json.has("updating") || prefixStale(prefix, proton.dir)
    }

    fun updatePending(ctx: Context, game: Map<String, String> = emptyMap()): Boolean =
        prefixOf(ctx, game).let { isSetup(it.dir) && updatePending(json(it), ContentManager.list(ctx), it.use, File(it.dir, ".wine")) }

    /**
     * Points container.json [cj] at the installed Proton for [use]; [update] then brings the prefix up to date and
     * returns true when that finished. "updating" stays until then, so a start after a kill does it again. After a failure
     * only a start with [confirmed] does: any other one goes on without the update, the screen asks before ([updateFailed]).
     * Returns why Wine must not start, or null. Another Proton never takes over: that would be another prefix.
     * [confirmed]: the user wants to try again. [free]: free storage in bytes.
     */
    internal fun switchProton(
        cj: File, installed: List<InstalledContent>, use: String, confirmed: Boolean, free: Long, update: () -> Boolean
    ): UserMessage? {
        val json = readJson(cj)
        val stored = json.optString("wine", "")
        if (json.optString(USE_PROTON, "") != use) writeJson(cj, json.put(USE_PROTON, use)) // first, while the old path still tells it
        val proton = ContentManager.protonExact(use, installed)
            ?: return if (use == ContentManager.PANPLAY) noProton() else UserMessage(R.string.windows_proton_gone, versionLabel(use))
        val prefix = File(cj.parentFile, ".wine")
        if (!confirmed && updateFailed(json, installed, use)) {
            skipUpdate(prefix, proton.dir) // again: with full storage the first try could not write it
            return null
        }
        if (!updatePending(json, installed, use, prefix)) return null
        if (free < UPDATE_BYTES) {
            // The Proton in use still works: stay on it until there is room.
            val works = proton.dir.path != stored && !json.has("updating") &&
                installed.any { it.type == "Proton" && it.dir.path == stored && ContentManager.isComplete(it) }
            return if (works) null else noSpaceToUpdate()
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

    /** [done]: all its work. [slow]: stopped at the time limit. [wineFailed]: ended by itself with an error. */
    private class Boot(val done: Boolean, val slow: Boolean, val wineFailed: Boolean)

    /** Runs wineboot with [args] in the prefix of [dir], for 20 minutes at most. */
    private fun boot(ctx: Context, args: List<String>, dir: File, proton: File, long: Words, onLine: (String) -> Unit): Boot {
        val log = BootLog()
        var code = -1
        var ended = false
        val inTime = limited(ctx, onLine, long = { progress = long; onLine(long.english) }) {
            code = runInternal(ctx, listOf("wineboot") + args, dir, { log.add(it); onLine(it) })
            // Wine can stop waiting while it still writes. An update says so in its log ("late"); a setup always waits for the end.
            ended = (!log.late && "-u" !in args) || wineserver(ctx, "-w", 900)
            wineserver(ctx, "-k", 10) // saves the registry; killPrefixProcesses would lose it
        }
        // Without its new stamp the prefix was not updated at all.
        return Boot(updateDone(code, ended, log.writeError, !inTime, prefixStale(File(dir, ".wine"), proton)),
            slow = !log.writeError && (!inTime || (code == 0 && !ended)), wineFailed = code != 0 && inTime)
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

    /** Brings the prefix that a start with [game]'s choices uses to the newest Proton of its choice. Returns why Wine must not start, or null. */
    fun followProton(ctx: Context, game: Map<String, String> = emptyMap(), confirmed: Boolean = false, onLine: (String) -> Unit = {}): UserMessage? =
        at(prefixOf(ctx, game)) { followHere(ctx, confirmed, onLine) }

    private fun followHere(ctx: Context, confirmed: Boolean, onLine: (String) -> Unit): UserMessage? {
        val prefix = launchPrefix.get() ?: return null
        if (!isSetup(prefix.dir)) return null
        return claim {
            try {
                switchProton(File(prefix.dir, "container.json"), ContentManager.list(ctx), prefix.use, confirmed, prefix.dir.usableSpace) {
                    updatePrefix(ctx, prefix.dir, onLine)
                }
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
        progress = UPDATING
        updating = true
        onLine(UPDATING.english)
        val opts = launchOpts.get()
        launchOpts.remove() // the prefix serves every game: no DLL overrides, driver or emulator of the one being started
        val prefix = File(dir, ".wine")
        val proton = File(readJson(File(dir, "container.json")).optString("wine", ""))
        try {
            stopOtherPrefixes(ctx)
            killPrefixProcesses(ctx) // a wineserver of the old Proton refuses the new one
            removeCutOff(prefix, proton).forEach(onLine)
            File(prefix, ".update-timestamp").delete()
            // The first Wine process updates a prefix without a current stamp (wineboot --init); -r itself adds nothing.
            val done = boot(ctx, listOf("-r"), dir, proton, UPDATING_LONG, onLine).done
            // Wine's own DLLs are back now. Before "updating" is cleared, the versions for all games; the start then adds what its game chose.
            val notCopied = syncComponents(ctx)?.also { onLine(it.message!!) }
            val ok = notCopied == null && done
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

    /** Proton folder that container.json of the original prefix names, or "". */
    fun storedProton(ctx: Context): String = readJson(File(original(ctx), "container.json")).optString("wine", "")

    /** PanPlay's old Protons that can go: none while the container still uses one or its prefix update is not finished. */
    internal fun obsoleteProtons(json: JSONObject, installed: List<InstalledContent>, used: Set<String> = emptySet()): List<InstalledContent> {
        if (json.has("updating")) return emptyList()
        val new = ContentManager.protonExact(ContentManager.PANPLAY, installed) ?: return emptyList()
        return ContentManager.superseded(installed, new, json.optString("wine", ""), used)
    }

    /**
     * After an install: switches the original prefix first, then deletes PanPlay's old Protons. False when something is left to do.
     * An extra prefix of PanPlay's Proton follows at its next start; one of an exact version keeps that Proton ([extraVersions]).
     */
    fun updateProton(ctx: Context, onLine: (String) -> Unit = {}): Boolean {
        at(Prefix(original(ctx), originalUse(ctx))) { followHere(ctx, false, onLine) }
        return deleteObsolete(ctx.filesDir, ComponentChoice.usedVersions(ctx, "Proton"))
    }

    internal fun deleteObsolete(filesDir: File, used: Set<String> = emptySet()): Boolean {
        // The container that names the Proton is put aside then, and the new one is not finished: it needs that Proton.
        if (ContainerRescue.isPending(filesDir)) return false
        val json = readJson(File(filesDir, "container/container.json"))
        if (json.has("updating")) return false
        obsoleteProtons(json, ContentManager.list(filesDir), used).forEach { ContentManager.delete(filesDir, it) }
        // What a cut-off deletion of an older app version left. It is not listed, so the user cannot remove it.
        File(filesDir, "contents/Proton").listFiles { d -> d.isDirectory && !File(d, "profile.json").exists() }
            ?.forEach { ContentManager.delete(filesDir, InstalledContent("Proton", it.name, "", it)) }
        return obsoleteProtons(JSONObject(), ContentManager.list(filesDir), used).isEmpty()
    }

    /**
     * Puts the versions of DXVK, vkd3d-proton, FEX and Box64 that this start uses into the prefix. Only while
     * the container is claimed (run(), updatePrefix()): env() is also called by stop() on another thread. Returns a text for the user on failure.
     */
    private fun syncComponents(ctx: Context): UserMessage? {
        val win = File(prefixDir(ctx), ".wine/drive_c/windows")
        val wine = getContainerConfig(ctx)?.first ?: return null // runInternal reports the missing Wine
        ensureWow64(ctx)
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // DXVK defaults on (wined3d needs GL, which Android lacks).
        if (!prefs.contains("dxvk_enabled") && ContentManager.current(ctx, "DXVK") != null) prefs.edit().putBoolean("dxvk_enabled", true).apply()
        for (type in ComponentPrefix.DLLS.keys) {
            val use = when (type) {
                "DXVK" -> isDxvkEnabled(ctx)
                "VKD3D" -> isDxvkEnabled(ctx) && isVkd3dEnabled(ctx)
                "Box64" -> Box64Presets.isBox(launchOpts.get()?.fexMode ?: "")
                else -> true
            }
            // Null: not installed, or a choice that is gone; run() has already refused a game with such a choice.
            val c = (if (use) ContentManager.current(ctx, type) else null) ?: continue
            try { ComponentPrefix.apply(type, c.dir, win, wine) }
            catch (e: IOException) { return UserMessage(R.string.component_not_copied, ComponentChoice.titleIn(type), versionLabel(c.versionName), e.message) }
        }
        return null
    }

    internal val WOW64_EXT = setOf("dll", "exe", "sys", "drv", "ax", "ocx", "cpl", "acm", "tlb", "mui", "vxd", "msc", "tbc", "ds", "mfplat")

    /** Why 32-bit (i386) games cannot run with the installed components, or null when WoW64 is usable. */
    fun wow64Problem(ctx: Context, game: Map<String, String> = emptyMap()): Words? {
        val wine = ContentManager.current(ctx, "Proton", game) ?: return Words(R.string.windows_32_no_proton)
        if (!File(wine.dir, "lib/wine/i386-windows/kernel32.dll").isFile)
            return Words(R.string.windows_32_not_in_proton)
        val fex = ContentManager.current(ctx, "FEXCore", game)
        val hasFex = File(prefixOf(ctx, game).dir, ".wine/drive_c/windows/system32/libwow64fex.dll").isFile ||
            (fex != null && "system32/libwow64fex.dll" in ComponentPrefix.files("FEXCore", fex.dir))
        if (!hasFex) return Words(R.string.windows_32_no_fex, Words(R.string.settings_title), Words(R.string.settings_tab_components))
        return null
    }

    /** Self-heal: container made win64-only has an empty syswow64. Copy Wine's i386 PE dlls in (never overwrites). */
    private fun ensureWow64(ctx: Context) {
        val containerDir = prefixDir(ctx)
        val prefix = File(containerDir, ".wine")
        val syswow64 = File(prefix, "drive_c/windows/syswow64")
        if (!prefix.isDirectory || File(syswow64, "kernel32.dll").isFile) return
        val wine = getContainerConfig(ctx)?.first?.takeIf { File(it, "lib/wine/i386-windows").isDirectory }
            ?: ContentManager.protonFor(ContentManager.PANPLAY, ContentManager.list(ctx))?.dir
            ?: return
        val src = File(wine, "lib/wine/i386-windows")
        val files = src.listFiles { f -> f.isFile && f.extension.lowercase() in WOW64_EXT } ?: return
        syswow64.mkdirs()
        try {
            for (f in files) {
                val d = File(syswow64, f.name)
                if (!d.exists()) f.copyTo(d)
            }
        } catch (_: Exception) {}
    }

    /**
     * Redistributable DLLs Wine does not ship (MFC 14: games bundle plugins importing mfc140u.dll,
     * e.g. Unity's Razer Chroma SDK; without it the game dies in Awake). Bundled in assets/deps/{x86,x64}
     * (extracted from Microsoft's vc_redist) and copied into the prefix when missing; bump DEPS_REV to re-copy.
     * deps/x86 also holds Wine 11.19's i386 d3dcompiler_43.dll + wined3d.dll (vkd3d-shader 2.1) with the
     * "Wine builtin DLL" stub tag renamed so Wine treats them as native: idle unless a game overrides them =n
     * (see HLSL_FIX_EXES); default builtin-first load order keeps Proton's own for everything else.
     */
    private const val DEPS_REV = "4"
    /** Internal launch-opts env key: per-game DLL overrides appended to WINEDLLOVERRIDES in env(). */
    internal const val EXTRA_DLL_OVERRIDES = "PANPLAY_EXTRA_DLLOVERRIDES"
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
        val win = File(prefixDir(ctx), ".wine/drive_c/windows")
        if (!win.isDirectory) return
        val marker = File(prefixDir(ctx), ".deps-rev")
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
        val containerDir = prefixDir(ctx)
        containerDir.mkdirs()
        ensureRuntimeDeps(ctx)
        val imagefs = File(ctx.filesDir, "contents/imagefs/bionic")
        val tmpDir = File(imagefs, "usr/tmp")
        tmpDir.mkdirs()

        val config = getContainerConfig(ctx)
        val wineDir = config?.first ?: run {
            val installed = ContentManager.list(ctx)
            ContentManager.protonFor(ContentManager.PANPLAY, installed)?.dir ?: File(ctx.filesDir, "contents/Proton/default")
        }

        val drivers = DriverManager.getDrivers(ctx)
        // The fallback is only for commands without graphics: run() refuses a game whose chosen driver is missing.
        val selectedDriver = DriverManager.chosen(ctx, drivers, launchOpts.get()?.driverId ?: "") ?: DriverManager.bundledDriver(ctx)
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
        // Not while Wine updates the prefix: that must not depend on what was installed into it.
        val dllOverrides = defaultDllOverrides(ctx) + if (updating) "" else Requirements.overrides(containerDir)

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
            // Else Proton puts its bridge to a Steam client outside Wine in place of Valve's steamclient.dll, and steam.exe ends at once.
            NO_LSTEAMCLIENT to "1",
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
        launchOpts.get()?.let { addGameEnv(envMap, it) }
        // Proton 11.0-3's winex11 unloads libXfixes when the X server has no XFIXES (ours has not), but SetCursorPos still
        // calls it. Preloaded it stays mapped, and without the extension its calls return at once.
        val xfixes = File(imagefs, "usr/lib/libXfixes.so.3")
        if (extra?.containsKey("DISPLAY") == true && xfixes.exists())
            envMap["LD_PRELOAD"] = listOfNotNull(envMap["LD_PRELOAD"], xfixes.path).joinToString(":")
        if (envMap[FILE_READS] == "1") {
            PerfRecorder.fileReads()?.let { envMap["PANPLAY_FILE_READS_COUNT"] = it.path }
            envMap["LD_PRELOAD"] = listOfNotNull(envMap["LD_PRELOAD"], File(ctx.applicationInfo.nativeLibraryDir, "libfilereads.so").path).joinToString(":")
        }
        envMap.remove(EXTRA_DLL_OVERRIDES)?.let { envMap["WINEDLLOVERRIDES"] = envMap["WINEDLLOVERRIDES"] + it }
        // MangoHud Vulkan layer (graphical runs): global or per-game settings from the MangoHud page.
        // Off by default; benchmark runs stay overlay-free.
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
        // FPS limit on the other display server (Termux:X11). The built-in one paces the game itself, see FramePacer.
        // DXVK 3.x dropped the DXVK_FRAME_RATE env (config option instead); vkd3d-proton reads VKD3D_FRAME_RATE.
        val fps = launchOpts.get()?.startLimit ?: 0
        if (fps > 0 && !BuiltinXServer.isRunning()) {
            envMap["DXVK_FRAME_RATE"] = "$fps"
            envMap["VKD3D_FRAME_RATE"] = "$fps"
            envMap["DXVK_CONFIG"] = (envMap["DXVK_CONFIG"]?.let { "$it; " } ?: "") + "dxvk.maxFrameRate = $fps"
        }
        return envMap
    }

    internal const val NO_LSTEAMCLIENT = "PROTON_DISABLE_LSTEAMCLIENT"

    internal fun addGameEnv(env: MutableMap<String, String>, o: LaunchOptions) {
        o.env.forEach { (k, v) -> if (k != "DISPLAY" && k != "DXVK_HUD") env[k] = v }
        if (o.game.isNotEmpty()) env["WINEDEBUG"] = SteamHost.quiet(env["WINEDEBUG"].orEmpty())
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

    /** Reads what the last game and everything that it started print, until the last of them has ended. */
    @Volatile private var output: Thread? = null

    private fun runInternal(
        ctx: Context,
        args: List<String>,
        workingDirectory: File,
        onLine: (String) -> Unit,
        extraEnv: Map<String, String>? = null,
        secret: SecretArgs = SecretArgs.NONE,
        game: Boolean = false
    ): Int {
        val config = getContainerConfig(ctx)
        val wineDir = config?.first ?: run {
            val installed = ContentManager.list(ctx)
            ContentManager.protonFor(ContentManager.PANPLAY, installed)?.dir
        }
        if (wineDir == null) {
            return refuse(UserMessage(R.string.windows_wine_not_found), onLine)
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

        val runEnv = env(ctx, extraEnv)
        val info = RunInfo(logFile, System.currentTimeMillis(), command + secret.shown, runEnv)
        if (args.firstOrNull() != "reg") lastRun = info

        // Java closes its own pipe when the started exe ends. Many games come from a small starter that ends at once (Epic's
        // EOSBootstrapper), and the output of the game itself, with its web links, would be lost: so a game gets a pipe of ours.
        val pipe = if (game) try { android.os.ParcelFileDescriptor.createPipe() } catch (_: IOException) { null } else null
        val process = secret.start(command, { s ->
            try { logFile.appendText(s + "\n") } catch (_: Exception) {}
            onLine(s)
        }) {
            pipe?.let { redirectOutput(ProcessBuilder.Redirect.appendTo(File("/proc/self/fd/${it[1].fd}"))) }
            directory(workingDirectory)
            environment().putAll(runEnv)
            if (extraEnv == null || !extraEnv.containsKey("DISPLAY")) environment().remove("DISPLAY")
            redirectErrorStream(true)
        }
        pipe?.get(1)?.close() // only Wine writes: the output ends with its last process
        if (process == null) { pipe?.get(0)?.close(); return -1 }

        val aborted = synchronized(lifecycleLock) {
            if (LaunchGate.cancelled(stopRequested, state == State.STOPPING)) {
                true
            } else {
                if (state == State.RUNNING) currentProcess = process
                false
            }
        }
        if (!aborted && args.firstOrNull() !in setOf("reg", "wineboot")) SessionFlow.step(if (File(args.firstOrNull().orEmpty()).name == SteamHost.EXE) LoadStep.STEAM else LoadStep.GAME)
        if (aborted) {
            try {
                process.destroyForcibly()
                pipe?.get(0)?.close()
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
                logW?.write(s + "\n")
                val now = System.currentTimeMillis()
                if (now - lastFlush >= 1000) { logW?.flush(); lastFlush = now }
            } catch (_: Exception) {}
        }
        fun read(from: InputStream) = from.bufferedReader().forEachLine {
            val l = secret.clean(EpicPage.take(it))
            log(l)
            info.line(l)
            onLine(l)
        }
        if (pipe != null) output = Thread({
            try { read(android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe[0])) } catch (_: IOException) {}
            try { logW?.close() } catch (_: Exception) {}
        }, "wine-output").apply { isDaemon = true; start() }
        return try {
            if (pipe == null) read(process.inputStream)
            val exitCode = process.waitFor()
            info.exit = exitCode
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
            if (pipe == null) try { logW?.close() } catch (_: Exception) {}
            synchronized(lifecycleLock) {
                if (currentProcess == process) {
                    currentProcess = null
                }
            }
        }
    }

    /** Runs in the prefix of the caller (runExe, importReg), else in the one of the Proton for all games. */
    fun run(
        ctx: Context,
        args: List<String>,
        workDir: File? = null,
        onLine: (String) -> Unit = {},
        graphics: Boolean = false
    ): Int = at(launchPrefix.get() ?: prefixOf(ctx, emptyMap())) { runHere(ctx, args, workDir, onLine, graphics) }

    /**
     * Runs [steps] as the only user of the Windows files of Proton [use]. It gets their folder and a function that runs one Windows program
     * until it and what it started have ended. Returns what [steps] says, or why it could not run or finish. [BUSY]: something else runs.
     */
    fun install(ctx: Context, use: String, overrides: String, onLine: (String) -> Unit, steps: (File, (List<String>) -> Int) -> UserMessage?): UserMessage? {
        refused = null
        var ran = false
        var why: UserMessage? = null
        at(prefixOf(ctx, mapOf("Proton" to use))) {
            launchOpts.set(LaunchOptions(env = mapOf(EXTRA_DLL_OVERRIDES to overrides)))
            try {
                val code = runHere(ctx, emptyList(), null, onLine, false) { run -> ran = true; why = steps(prefixDir(ctx), run) }
                if (ran && why != null) why = if (userStopped) UserMessage(R.string.req_stopped)
                    else if (code != 0) UserMessage(R.string.req_too_slow) else why
            } finally { launchOpts.remove() }
        }
        return if (ran) why else if (isRunning()) BUSY else refused ?: UserMessage(R.string.windows_wine_not_started)
    }
    val BUSY = UserMessage(R.string.common_busy)

    private fun runSteps(ctx: Context, dir: File, onLine: (String) -> Unit, steps: ((List<String>) -> Int) -> Unit): Int {
        wineserver(ctx, "-k", 10) // else it writes system.reg again, over the next change
        killPrefixProcesses(ctx)
        selectWow64Emulator(ctx, false) // the last game may have used Box64
        val inTime = limited(ctx, onLine) {
            steps { args ->
                if (stopped()) -1 else runInternal(ctx, args, dir, onLine).also {
                    // An installer can go on in a second program after the first one has ended.
                    val watch = watchEnd(ctx)
                    wineserver(ctx, "-w", 0)
                    watch.interrupt()
                }
            }
            wineserver(ctx, "-k", 10) // saves the registry
        }
        killPrefixProcesses(ctx)
        return if (inTime) 0 else -1
    }

    private fun runHere(
        ctx: Context, args: List<String>, workDir: File?, onLine: (String) -> Unit, graphics: Boolean, steps: (((List<String>) -> Int) -> Unit)? = null
    ): Int {
        synchronized(lifecycleLock) {
            if (state == State.SETTING_UP || state == State.STOPPING) {
                return refuse(busy(), onLine)
            }
            if (state == State.RUNNING) {
                return refuse(UserMessage(R.string.windows_already_running), onLine)
            }
        }

        // The screen has done this and asked already (canStart); here it is for starts without a person.
        (preparePrefix(ctx, onLine) ?: followHere(ctx, false, onLine))?.let {
            return refuse(it, onLine)
        }
        if (launchPrefix.get()?.let { updateFailed(json(it), ContentManager.list(ctx), it.use) } == true) onLine("The Windows files could not be updated. Starting anyway; games may not work correctly.")

        synchronized(lifecycleLock) {
            if (state == State.SETTING_UP || state == State.STOPPING) {
                return refuse(busy(), onLine)
            }
            if (state == State.RUNNING) {
                return refuse(UserMessage(R.string.windows_already_running), onLine)
            }
            state = State.RUNNING
            stopRequested = SessionFlow.stopped // cancelled while the start was still being prepared: stop() had nothing to stop
            userStopped = stopRequested
            currentProcess = null
            runningPrefix = launchPrefix.get()
        }

        val containerDir = prefixDir(ctx)
        val x11Marker = File(containerDir, ".graphics-x11")
        var session: DisplayServer.Session? = null
        try {
            lastPrefix = containerDir
            if (synchronized(lifecycleLock) { stopRequested }) return -1
            stopOtherPrefixes(ctx)
            Requirements.cleanUp(containerDir) // of an installation that was killed
            val opts = launchOpts.get() ?: LaunchOptions()
            if (graphics) {
                val problems = ComponentChoice.problems(ctx, opts)
                if (problems.isNotEmpty()) return refuse(UserMessage(problems.map { it.words }), onLine)
            }
            syncComponents(ctx)?.let { return refuse(it, onLine) }
            if (graphics) {
                lastComponents = ComponentChoice.used(ctx, opts, GL_LIB_KEY in opts.env) + ("Proton" to (getContainerConfig(ctx)?.first?.name ?: "none"))
                onLine("Components: " + lastComponents.entries.joinToString { "${it.key} ${it.value}" })
                GameService.start(ctx, opts)
            }
            if (graphics) {
                FramePacer.start(opts.startLimit)
                FrameGen.start(opts.frameGen, opts.frameGenQuality)
                MangoHudSettings.live = null // env() sets it when this session loads MangoHud
                SessionFlow.step(LoadStep.WINE)
                session = DisplayServer.prepare(ctx, onLine, launchOpts.get()?.let { it.env["PANPLAY_PRESENT"] ?: it.present } ?: "")
                if (session == null || synchronized(lifecycleLock) {
                        LaunchGate.cancelled(stopRequested, state == State.STOPPING)
                    }
                ) {
                    return -1
                }
                if (DisplayServer.mode(ctx) != DisplayServer.Mode.BUILTIN) SessionFlow.picture() // that app does not tell
                if (!x11Marker.isFile) {
                    val regArgs = listOf(
                        "reg", "add", """HKCU\Software\Wine\Drivers""",
                        "/v", "Graphics", "/d", "x11", "/f"
                    )
                    val regCode = runInternal(ctx, regArgs, containerDir, onLine, session.env)
                    if (regCode != 0) {
                        return refuse(UserMessage(R.string.windows_no_graphics, regCode), onLine)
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
            if (steps != null) return runSteps(ctx, containerDir, onLine, steps)
            if (!graphics) return runInternal(ctx, args, workDir ?: containerDir, onLine, session?.env)
            // A game from an earlier session (crashed launcher, detached child) must not keep its GPU and RAM.
            killPrefixProcesses(ctx)
            try { selectWow64Emulator(ctx, Box64Presets.isBox(launchOpts.get()?.fexMode ?: "")) } catch (e: Exception) {
                return refuse(UserMessage(R.string.windows_no_switch, e.message), onLine)
            }
            setUserReg(ctx, onLine)
            audioEnv.set(GameAudio.start(ctx, GameAudio.resolve(ctx, launchOpts.get()?.audio),
                File(containerDir, ".wine").absolutePath, onLine))
            val secret = SteamHost.signIn(ctx, args.first()) ?: if (opts.signIn) EpicApi.startArgs(ctx, File(args.first()), onLine) else SecretArgs.NONE
            val code = runInternal(ctx, args, workDir ?: containerDir, onLine, session?.env, secret, game = true)
            // The started exe can exit while the game it spawned keeps running (Fallout4Launcher, start.exe), and a
            // finished game can leave Wine processes behind that hold its memory into the next launch. Wait until
            // wineserver is gone (EXIT's "wineserver -k" ends this wait), then kill whatever is left.
            // Not after SteamHost: it waits for all of the game itself, and Valve's library leaves a helper that never ends.
            if (File(args.first()).name != SteamHost.EXE && !synchronized(lifecycleLock) { stopRequested }) {
                val watch = if (SessionFlow.view.value != null) watchEnd(ctx) else null
                wineserver(ctx, "-w", 0)
                watch?.interrupt()
            }
            killPrefixProcesses(ctx)
            return code
        } finally {
            SessionFlow.closing()
            if (graphics) GameService.stop(ctx) // before IDLE below, so that it never ends the next session's one
            // Before the logs are collected. Not without a limit: a process that did not die would hold the pipe.
            if (graphics) output?.join(3000)
            EpicApi.forgetStart(ctx)
            EpicPage.forget()
            if (audioEnv.get() != null) { GameAudio.stop(ctx); audioEnv.remove() }
            if (session != null) DisplayServer.close(session)
            synchronized(lifecycleLock) {
                currentProcess = null
                runningPrefix = null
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
    /** Component versions of the game that this thread is starting ([Shortcut.components]). */
    val launchComponents: Map<String, String> get() = launchOpts.get()?.components ?: emptyMap()
    /** What the last game start really used: component type to version, "Proton" and [ComponentChoice.DRIVER]. */
    @Volatile var lastComponents: Map<String, String> = emptyMap(); private set
    // GameAudio.start() result for the current graphical run; read by env().
    private val audioEnv = ThreadLocal<Map<String, String>?>()

    fun runExe(ctx: Context, exePathIn: String, onLine: (String) -> Unit = {}, opts: LaunchOptions? = null): Int {
        refused = null
        if (isRunning()) // before anything below changes files or settings of the running game
            return refuse(UserMessage(updateText?.id ?: R.string.windows_already_running), onLine)
        return at(prefixOf(ctx, opts?.components ?: emptyMap())) {
            // Before all that follows writes into the prefix: what is there without a setup counts as the user's.
            val why = preparePrefix(ctx, onLine)
            if (why != null) refuse(why, onLine) else runExeHere(ctx, exePathIn, onLine, opts)
        }
    }

    private fun runExeHere(ctx: Context, exePathIn: String, onLine: (String) -> Unit, opts: LaunchOptions?): Int {
        // A game folder (shortcut / intent / picker gave a directory) launches its main exe.
        val exePath = ShortcutStore.findExeIn(exePathIn) ?: exePathIn
        val exeFile = File(exePath).let { if (it.isFile) ShortcutStore.preferInner(it) else it }
        if (!exeFile.isFile) {
            return refuse(UserMessage(R.string.windows_file_not_found, exePath), onLine)
        }
        val fbFile = File(ctx.filesDir, "container/fb.bin")
        try { fbFile.delete() } catch (_: Exception) {}
        val workDir = exeFile.parentFile ?: File(ctx.filesDir, "container")
        // What starts can be Steam: the settings are for the game.
        val game = opts?.game?.takeIf { it.isNotEmpty() }?.let(::File) ?: exeFile
        applyGamePrefs(ctx, game.name)
        // Native-first override is what makes Wine load the swapped-in cnc-ddraw instead of its builtin.
        // env PANPLAY_RENDER_API: game-loop env sets A/B the render API without a shortcut change.
        val api = RenderApi.norm(opts?.env?.get("PANPLAY_RENDER_API") ?: opts?.renderApi ?: RenderApi.AUTO)
        val det = RenderApi.detect(game.path)
        val ddraw = swapDdraw(ctx, game.path, api)
        val chosen = opts?.components ?: emptyMap()
        lastComponents = emptyMap()
        val mesa = ContentManager.current(ctx, RenderApi.MESA_TYPE, chosen)?.takeIf { File(it.dir, "lib/libEGL.so.1").isFile }
        val gl = RenderApi.wantsGl(api, det) && mesa != null
        RenderApi.warning(api, det, mesa != null, ContentManager.current(ctx, "VKD3D", chosen) != null)?.let { onLine("Render API: ${it.english}") }
        onLine("Render API: $api; detected ${det.english}" + (if (gl) "; OpenGL via Zink ${mesa?.versionName}" else ""))
        // Unity D3D11 games size their texture budget from the DXGI VRAM they see (5+ GB shared on this SoC) while the
        // device heap is ~2.4 GB: Silksong then exhausts it and dies in Mono ("Crash!!!") with a black screen.
        // Cap what DXGI reports unless the shortcut sets its own DXVK_CONFIG.
        val unity = game.parentFile?.list()?.any { it.equals("UnityPlayer.dll", true) } == true
        // Fallout 4 gets the same cap (it sizes its texture budget from DXGI too) plus 2 shader compiler threads.
        val fo4 = game.name.lowercase() in FO4_EXES
        val cap = (unity || fo4) && opts?.env?.containsKey("DXVK_CONFIG") != true
        val opts = withShownGpu(ctx, opts ?: LaunchOptions(), game, gl && api != RenderApi.WINED3D, if (cap) 2048 else null,
            if (cap && fo4) listOf("dxvk.numCompilerThreads = 2") else emptyList(), onLine)
        // AoE2 (age2_x2 / empires2): the intro-video startup path ends in "undetectable problem in loading the specified
        // device driver" under Wine; its own "nostartup" switch skips it and the menu + games run.
        val aoe = game.name.lowercase() in setOf("age2_x2.exe", "empires2.exe", "age2_x1.exe")
        val o = if (aoe && "nostartup" !in opts.args) opts.copy(args = opts.args + "nostartup") else opts
        // Burnout Paradise compiles its HLSL at runtime through d3dx9_37 -> d3dcompiler_43. Proton 11.0-2's bundled
        // vkd3d-shader 1.18 emits SM3 bytecode that renders the world black/garbage (same bytecode is wrong on desktop
        // RADV too); Wine 11.19's compiler (bundled in deps/x86) gives correct shaders.
        // Any 32-bit exe importing d3dx9_*/d3dcompiler_* gets it too (only x86 copies are bundled, so never x64).
        // Native wined3d is only for Burnout (HLSL_FIX_EXES): for other games it can make Wine's wined3d (GL, absent
        // on Android) initialise instead of DXVK (NFS: Most Wanted on a fresh G925 container: wined3d_adapter_gl_init).
        val hlsl = if (!needsHlslFix(ctx, game)) ""
            else if (game.name.lowercase() in HLSL_FIX_EXES) ";d3dcompiler_43,wined3d=n" else ";d3dcompiler_43=n"
        // GOG Fallout 4's Galaxy64.dll calls OpenSCManagerW, which crashes in the arm64ec rpcrt4 unless services.exe is
        // disabled. Only then: without services.exe there is no winedevice/winebus, so no XInput pad (Steam builds
        // without Galaxy64 run fine with services). Appended to the defaults (keeps nsiproxy.sys=d).
        if (fo4) ensureFo4Registry(ctx, game, onLine)
        // Only test versions: a few lines each 10 s, in a folder that adb can read.
        val memLog = if (fo4 && "-test" in getAppVersion(ctx)) ctx.getExternalFilesDir(null)?.let { "${it.path}/mem-%p.txt" } else null
        val fo4Env = if (fo4) fo4Env(com.winlator.renderer.FrameGen.gpu(), memLog) else emptyMap()
        val galaxy = fo4 && game.parentFile?.list()?.any { it.equals("Galaxy64.dll", true) } == true
        val extraOvr = (ddraw ?: "") + hlsl + (if (galaxy) ";services.exe=d" else "") + RenderApi.overrides(api)
        // Appended in env(), after syncComponents: reading defaultDllOverrides here on a fresh install (dxvk_enabled
        // not yet set) dropped d3d9=n, so wined3d loaded and crashed on first launch (NFS MW, G925/G720).
        val glEnv = if (gl && mesa != null) mapOf(GL_LIB_KEY to File(mesa.dir, "lib").absolutePath) else emptyMap()
        val args = o.args.let { a ->
            if (a.any { it.startsWith("--rendering-driver") }) a else a + RenderApi.godotArgs(api, det)
        }
        val program = gameExe(ctx, o, game) // not of exeFile: that can be our program that starts Steam
        val folder = GameFolder.find(program, o.args)?.first ?: GameFolder.of(program)
        val runBefore = GameFolder.started(ctx, folder, System.currentTimeMillis())
        val large = FILE_READS !in o.env && program.name.lowercase() !in FO4_EXES && GameFolder.atStart(ctx, program, o.args)
        launchOpts.set(o.copy(env = fo4Env + o.env + fileReadsEnv(o.env, program, large, folder, runBefore) + glEnv + (if (extraOvr.isEmpty()) emptyMap() else mapOf(EXTRA_DLL_OVERRIDES to o.env[EXTRA_DLL_OVERRIDES].orEmpty() + extraOvr)), args = args))
        lastUsedApi = ""
        val t0 = System.currentTimeMillis()
        try {
            return run(ctx, listOf(exeFile.absolutePath) + args, workDir = workDir, onLine = onLine, graphics = true)
        } finally {
            launchOpts.remove()
            GameFolder.ended(ctx, folder, t0, System.currentTimeMillis())
            swapDdraw(ctx, null)
            // Gfx logs are moved into the session folder later (SessionLogs.collect), so they are still here.
            val logs = SessionLogs.gfxLogDir(ctx).listFiles { f -> f.isFile && f.lastModified() >= t0 - 5000 }?.toList() ?: emptyList()
            val runLog = try { lastRun?.logFile?.takeIf { it.lastModified() >= t0 - 5000 }?.readText() ?: "" } catch (_: Exception) { "" }
            lastUsedApi = RenderApi.used(logs, runLog, gl, ddraw != null)
            lastRun?.takeIf { it.startMs >= t0 }?.deviceLost = lostGpu(runLog) || logs.any { f -> runCatching { f.useLines { it.any(::lostGpu) } }.getOrDefault(false) }
        }
    }

    /** [o] with the variables for "GPU shown to games", see [ShownGpu.env]. [exe]: the program of the game; if that is Steam, the one of the shortcut counts. */
    private fun withShownGpu(ctx: Context, o: LaunchOptions, exe: File?, gl: Boolean, capMb: Int?, more: List<String>, onLine: (String) -> Unit): LaunchOptions {
        val choice = ShownGpu.choice(ctx, o)
        val game = exe?.let { gameExe(ctx, o, it) }
        val conf = ShownGpu.conf(game?.parentFile, o.env["DXVK_CONFIG_FILE"].orEmpty(), File(prefixDir(ctx), ".wine/dosdevices"))
        val add = ShownGpu.env(choice, o.env, conf, game?.let { ShownGpu.exes(it) } ?: emptyList(), gl, capMb, more)
        if (choice.card != null || choice.gb != null) onLine("GPU shown to the game: ${choice.english}")
        val settings = add["DXVK_CONFIG"] ?: return o.copy(env = o.env + add)
        // A DXVK_CONFIG of the user stays a variable, which wins over the file.
        // shortcut: a dxvk.conf in another folder than the game's is not read, look for it if a game ships one there.
        val file = File(prefixDir(ctx), "dxvk.conf").apply { writeText(ShownGpu.file(settings, conf)) }
        return o.copy(env = o.env + (add - "DXVK_CONFIG") + ("DXVK_CONFIG_FILE" to toWinPath(ctx, file.path)))
    }

    /** The game's own program, also if Steam ([exe]) starts it. */
    private fun gameExe(ctx: Context, o: LaunchOptions, exe: File): File =
        if (o.gameId.isNotEmpty() && SteamClient.isSteam(exe.path)) ShortcutStore.find(ctx, o.gameId)?.let { File(ShortcutStore.resolveExe(ctx, it.exe, it.components)) } ?: exe else exe

    internal const val FILE_READS = "PANPLAY_FILE_READS"

    /** Whether the data files that a game keeps in memory are mapped, see filereads.c: what [env] of the game says, else for a [large] one ([GameFolder]) and Fallout 4. */
    internal fun fileReads(env: Map<String, String>, exe: File, large: Boolean) = (env[FILE_READS] ?: if (large || exe.name.lowercase() in FO4_EXES) "1" else "0") == "1"

    /** [lastRun]: see [GameFolder.started]. */
    internal fun fileReadsEnv(env: Map<String, String>, exe: File, large: Boolean, folder: File, lastRun: String?): Map<String, String> = if (!fileReads(env, exe, large)) emptyMap() else buildMap {
        put(FILE_READS, "1")
        put("PANPLAY_FILE_READS_DIR", folder.path)
        lastRun?.let { put("PANPLAY_FILE_READS_LAST", it) }
    }

    internal val FO4_EXES = setOf("fallout4.exe", "fallout4launcher.exe")

    /** Variables for Fallout 4; those of the game's page win. On Mali v11, BC textures below 64 KiB get their PC size too. */
    internal fun fo4Env(gpu: String, memLog: String?): Map<String, String> = buildMap {
        if (Regex("G[67]15\\b").containsMatchIn(gpu)) put("PANVK_BC_RAW_MIN", "0")
        if (memLog != null) put("PANVK_MEM_LOG", memLog)
    }

    private const val FO4_KEY = """HKLM\SOFTWARE\Wow6432Node\Bethesda Softworks\Fallout4"""

    /** Android path -> Windows path through the prefix drive links (c: prefix, d: Download, e: shared storage, else z:). */
    internal fun toWinPath(ctx: Context, p: String): String {
        val c = File(prefixDir(ctx), ".wine/drive_c").path + "/"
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
            val lines = File(prefixDir(ctx), ".wine/system.reg").readLines()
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
        val dir = File(prefixDir(ctx), ".wine/drive_c/windows/syswow64")
        val cnc = File(prefixDir(ctx), ".wine/drive_c/windows/cnc-ddraw")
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
        launchOpts.set(withShownGpu(ctx, LaunchOptions(), null, false, null, emptyList(), onLine))
        try {
            // The second explorer is the file window. Wine closes a desktop that no program uses after a second.
            return run(ctx, listOf("explorer", "/desktop=shell,1280x720", "explorer", """C:\"""), onLine = onLine, graphics = true)
        } finally {
            launchOpts.remove()
        }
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
     * Import a picked .reg into the prefix of the Proton for all games with "wine reg import" (handles REGEDIT4 and
     * UTF-16 v5 files as-is). Goes through run(), so it is refused while a game/wineserver owns the prefix.
     * Output lands in the normal logs/run-*.log. Returns a short result for a toast. Blocking.
     */
    fun importReg(ctx: Context, uri: Uri, onLine: (String) -> Unit = {}): Words = at(prefixOf(ctx, emptyMap())) {
        preparePrefix(ctx, onLine)?.let { Words(R.string.tools_reg_failed, it) } ?: importRegHere(ctx, uri, onLine)
    }

    private fun importRegHere(ctx: Context, uri: Uri, onLine: (String) -> Unit): Words {
        val dst = File(prefixDir(ctx), ".wine/drive_c/panplay-import.reg")
        try {
            val head = ctx.contentResolver.openInputStream(uri)?.use { s -> ByteArray(80).let { it.copyOf(s.readNBytesCompat(it)) } }
                ?: return Words(R.string.tools_reg_unreadable)
            if (!isRegFile(head)) return Words(R.string.tools_reg_not_one) // short: Android toasts clip long text
            if (!isSetup(ctx)) return Words(R.string.tools_reg_no_container)
            ctx.contentResolver.openInputStream(uri)?.use { i -> dst.outputStream().use { i.copyTo(it) } }
                ?: return Words(R.string.tools_reg_unreadable)
        } catch (e: Exception) { return Words(R.string.tools_reg_failed, e.message) }
        val tail = ArrayDeque<String>()
        return try {
            val code = run(ctx, listOf("reg", "import", """C:\panplay-import.reg""")) { l ->
                onLine(l); tail.addLast(l); if (tail.size > 3) tail.removeFirst()
            }
            if (code == 0) Words(R.string.tools_reg_done, protonName(launchPrefix.get()?.use ?: ContentManager.PANPLAY))
            else Words(R.string.tools_reg_wine_failed, code, tail.joinToString(" | "))
        } finally { dst.delete() }
    }

    private fun java.io.InputStream.readNBytesCompat(b: ByteArray): Int {
        var n = 0
        while (n < b.size) { val r = read(b, n, b.size - n); if (r < 0) break; n += r }
        return n
    }

    fun stop(ctx: Context) {
        SessionFlow.closing(byUser = true)
        stopNow(ctx)
    }

    private fun stopNow(ctx: Context) = synchronized(lifecycleLock) {
        if (creating) { // setupHere() sees it and deletes the half-made prefix; boot() kills again what starts meanwhile
            stopRequested = true
            userStopped = true
            killPrefixProcesses(ctx)
            return
        }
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

    /** Ends the programs of the running step of [install]. The step then returns, and the installation goes on. */
    fun endPrograms(ctx: Context) { wineserver(ctx, "-k", 10) }

    /** Run "wineserver <flag>" for the container prefix; timeoutS 0 waits without limit. False: not started or timed out. */
    private fun wineserver(ctx: Context, flag: String, timeoutS: Long): Boolean {
        val wineDir = getContainerConfig(ctx)?.first
            ?: ContentManager.protonFor(ContentManager.PANPLAY, ContentManager.list(ctx))?.dir ?: return false
        val wineServer = File(wineDir, "bin/wineserver")
        val bin = try { wineServer.canonicalPath } catch (_: Exception) { wineServer.absolutePath }
        try {
            val pb = ProcessBuilder(listOf(bin, flag))
            pb.directory(prefixDir(ctx))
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
     * Box64 = wowbox64.dll (put in place by [syncComponents]), FEX = libwow64fex.dll. Always rewritten so FEX games
     * switch back after a Box64 launch. Throws when that fails: the game must not start with half a change.
     */
    private fun selectWow64Emulator(ctx: Context, box: Boolean) {
        val reg = File(prefixDir(ctx), ".wine/system.reg")
        if (!reg.isFile) return
        val text = reg.readText(Charsets.ISO_8859_1)
        val out = withWow64Emulator(text, if (box) "wowbox64.dll" else "libwow64fex.dll")
        if (out != text) replaceText(reg, out, Charsets.ISO_8859_1)
    }

    /** The text of system.reg with [dll] as the 32-bit emulator. */
    internal fun withWow64Emulator(systemReg: String, dll: String): String =
        Regex("""(\[Software\\\\Microsoft\\\\Wow64\\\\x86\][^\n]*\n(?:#[^\n]*\n)?@=")[^"\n]*(")""").replace(systemReg) { it.groupValues[1] + dll + it.groupValues[2] }

    // Wine's cursor clipping (ClipCursor / fullscreen clip) holds a pointer grab, and where it cannot grab, it resets
    // and retries in a tight loop on the game's input thread, so clicks and keys stall. GrabPointer=N makes
    // Wine skip clipping; mouse look still works through SetCursorPos warps.
    // No libGL on Android: OpenGL goes through winex11's EGL backend (Mesa-Zink component, see RenderApi).
    private const val X11_KEY = """[Software\\Wine\\X11 Driver]"""
    private val X11_VALUES = listOf("\"GrabPointer\"=\"N\"", "\"UseEGL\"=\"Y\"")

    // Wine's winebrowser.exe gets every web link that a program opens. It runs the first of "Browsers" that starts, else its own Internet
    // Explorer: an empty window over the game with only the link, because mshtml is off ([defaultDllOverrides]). This one gives the link
    // to [EpicPage.take] through the output of Wine; stderr, because Wine closes stdout of some programs. "-" replaces a link that is
    // too long or has a character that no link has: a space, a line break, a backslash. No comma here: it separates browsers.
    private const val BROWSER_KEY = """[Software\\Wine\\WineBrowser]"""
    internal const val BROWSER_VALUE = """"Browsers"="/system/bin/sh -c \"case ${'$'}1 in *[!!-~]*|*\\\\*) set -- -;; esac; [ ${'$'}{#1} -gt ${EpicPage.MAX} ] && set -- -; echo \\\"${EpicPage.MARK}${'$'}1\\\" >&2\" sh""""

    /** True if this user.reg text has our winex11 values. The last line of a value counts, as when Wine loads the file. */
    fun hasX11Values(userReg: String) = hasValues(userReg, X11_KEY, X11_VALUES)

    private fun hasValues(userReg: String, key: String, values: List<String>): Boolean {
        var inKey = false
        val lines = userReg.lines().filter { l -> if (l.startsWith("[")) inKey = l.startsWith(key, true); inKey }
        return values.all { v -> lines.lastOrNull { it.startsWith(v.substringBefore('=') + "=", true) } == v }
    }

    /** Appended to user.reg directly, for the same reason as in [selectWow64Emulator]; Wine merges a repeated key. */
    private fun setUserReg(ctx: Context, onLine: (String) -> Unit) {
        try {
            val reg = File(prefixDir(ctx), ".wine/user.reg")
            val text = reg.readText(Charsets.ISO_8859_1)
            for ((key, values) in listOf(X11_KEY to X11_VALUES, BROWSER_KEY to listOf(BROWSER_VALUE)))
                if (!hasValues(text, key, values)) reg.appendText("\n$key\n" + values.joinToString("\n") + "\n")
        } catch (e: Exception) {
            onLine("Wine GrabPointer=N / UseEGL=Y not set (${e.message}); mouse clicks may stall in fullscreen games, OpenGL games will not render, web links open an empty window.")
        }
    }

    /** Every Wine process of any of our prefixes, with the folder of its prefix (absolute, as [prefixDir] gives it). */
    private fun prefixPids(filesDir: File): Map<Int, File> {
        val pids = LinkedHashMap<Int, File>()
        try {
            val canon = try { filesDir.canonicalPath } catch (_: Exception) { filesDir.absolutePath }
            val roots = listOf(filesDir.absolutePath, canon).distinct().map { "WINEPREFIX=$it/" }
            val myPid = android.os.Process.myPid()
            for (f in File("/proc").listFiles() ?: emptyArray()) {
                val pid = f.name.toIntOrNull() ?: continue
                if (pid == myPid) continue
                try {
                    // A Wine process whose main thread exited is a zombie leader with an empty environ while its
                    // other threads live on (pipe_read on the dead wineserver), so also check each thread's environ.
                    val environs = sequenceOf(File(f, "environ")) +
                        (File(f, "task").listFiles() ?: emptyArray()).asSequence().map { File(it, "environ") }
                    val prefix = environs.firstNotNullOfOrNull { environFile ->
                        val bytes = try { FileInputStream(environFile).use { it.readBytes() } } catch (_: Exception) { ByteArray(0) }
                        String(bytes, Charsets.UTF_8).split('\u0000').firstNotNullOfOrNull { e ->
                            roots.firstOrNull { e.startsWith(it) && e.endsWith("/.wine") }?.let { e.removePrefix(it).removeSuffix("/.wine") }
                        }
                    }
                    if (prefix != null) pids[pid] = File(filesDir, prefix)
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
        return pids
    }

    /**
     * After the started exe is back: shows the exit page once no game is left, and ends Wine's own programs when they do not end by
     * themselves. A launcher that has started the game is back early too, so this looks for windows first and then for processes.
     */
    private fun watchEnd(ctx: Context) = Thread({
        var quiet = 0
        try {
            while (true) {
                Thread.sleep(500)
                quiet = if (!BuiltinXServer.hasWindow() && prefixPids(ctx.filesDir).keys.none { isGame(commandLine(it)) }) quiet + 1 else 0
                if (quiet == 2) SessionFlow.closing()
                if (quiet == 30) wineserver(ctx, "-k", 10)
            }
        } catch (_: InterruptedException) {}
    }, "session-end").apply { isDaemon = true; start() }

    private fun commandLine(pid: Int) = try { File("/proc/$pid/cmdline").readText() } catch (_: IOException) { "" }

    private val EXE = Regex("""[^\\/\u0000]+\.exe""", RegexOption.IGNORE_CASE)
    private val WINE_OWN = setOf(
        "services.exe", "explorer.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "rpcss.exe", "conhost.exe", "tabtip.exe", "wineboot.exe"
    )

    /** Whether the process with this /proc command line can be a game. An unknown one can; one without a line has ended. */
    internal fun isGame(cmdline: String): Boolean {
        val exe = EXE.find(cmdline)?.value?.lowercase() ?: return cmdline.isNotEmpty() && "wineserver" !in cmdline
        return exe !in WINE_OWN
    }

    private fun killPrefixProcesses(ctx: Context) {
        for (pid in prefixPids(ctx.filesDir).keys) try { Os.kill(pid, OsConstants.SIGKILL) } catch (_: Exception) {}
        // A killed Wine leaves its ntsync shm behind, which makes the next start hang.
        deleteNtsyncShm(File(ctx.filesDir, "contents/imagefs/bionic/usr/tmp"))
    }

    /** Two prefixes never run at the same time. "wineserver -k" first, because it saves the registry of the other one. */
    private fun stopOtherPrefixes(ctx: Context) {
        val here = prefixDir(ctx)
        fun others() = prefixPids(ctx.filesDir).filterValues { it != here }
        for (d in others().values.toSet()) at(Prefix(d, "")) { wineserver(ctx, "-k", 10) }
        val left = others().keys
        for (pid in left) try { Os.kill(pid, OsConstants.SIGKILL) } catch (_: Exception) {}
        // A killed Wine leaves its ntsync shm behind, which makes the next start hang.
        if (left.isNotEmpty() && prefixPids(ctx.filesDir).values.none { it == here }) deleteNtsyncShm(File(ctx.filesDir, "contents/imagefs/bionic/usr/tmp"))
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
    val IMPORT_FAIL_MSG = Words(R.string.games_no_path)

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

    /** Like [isDxvkEnabled], but true before the first start has turned it on. */
    fun wantsDxvk(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("dxvk_enabled", true)

    /** vkd3d-proton (D3D12) is its own VKD3D content; on by default, independent of the DXVK switch. */
    fun isVkd3dEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean("vkd3d_enabled", true)

    /** d3d12 override: native vkd3d-proton when enabled, else Wine's builtin (ignores the copied dlls). */
    private fun defaultDllOverrides(ctx: Context): String =
        if (!isDxvkEnabled(ctx)) "mscoree,mshtml=d;nsiproxy.sys=d"
        else "mscoree,mshtml=d;d3d8,d3d9,d3d10core,d3d11,dxgi=n,b;d3d12,d3d12core=" +
            (if (isVkd3dEnabled(ctx)) "n,b" else "b") + ";nsiproxy.sys=d"

    /** The DLLs are put in place at the next start ([syncComponents]). */
    fun setVkd3dEnabled(ctx: Context, on: Boolean): String? = setSwitch(ctx, "vkd3d_enabled", on, "VKD3D", "vkd3d-proton")

    fun setDxvkEnabled(ctx: Context, on: Boolean): String? = setSwitch(ctx, "dxvk_enabled", on, "DXVK", "DXVK")

    /** Returns a line for the log on failure. */
    private fun setSwitch(ctx: Context, key: String, on: Boolean, type: String, name: String): String? {
        if (!isSetup(ctx)) return Lang.en(R.string.tools_reg_no_container)
        if (on && ContentManager.current(ctx, type, emptyMap()) == null) return Lang.en(R.string.component_is_missing, name)
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(key, on).apply()
        return null
    }
}

typealias Containers = ContainerManager

/** DXVK HUD, off by default: global on/off + items (Settings > Graphics); a game's own DXVK_HUD env line wins ("0" / "off" / empty = off). */
object DxvkHud {
    const val DEFAULT = "full"
    const val DEFAULT_ON = false
    private fun p(c: Context) = c.getSharedPreferences("dxvk_hud", Context.MODE_PRIVATE)
    fun enabled(c: Context) = p(c).getBoolean("on", DEFAULT_ON)
    fun params(c: Context): String = p(c).getString("params", null)?.trim()?.ifEmpty { null } ?: DEFAULT
    fun set(c: Context, on: Boolean, params: String) = p(c).edit().putBoolean("on", on).putString("params", params.trim()).apply()

    /** DXVK_HUD value to set, or null for no HUD. [perGame]: the game's DXVK_HUD env value, null = use the global setting. */
    fun resolve(c: Context, perGame: String?): String? = resolve(enabled(c), params(c), perGame)

    fun resolve(on: Boolean, params: String, perGame: String?): String? {
        val v = perGame?.trim() ?: if (on) params else return null
        return v.takeUnless { it.isEmpty() || it == "0" || it.equals("off", true) }
    }
}
