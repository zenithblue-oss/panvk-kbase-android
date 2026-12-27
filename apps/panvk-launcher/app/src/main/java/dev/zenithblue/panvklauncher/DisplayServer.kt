package dev.zenithblue.panvklauncher

import android.content.Context
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.File

/**
 * Display backends, selected in settings (pref `display_mode`):
 *  - BUILTIN (default): in-process Winlator Java X server, surface in [XServerActivity].
 *  - TERMUX: external Termux:X11 (com.termux.x11). Surface and input live in that app.
 *    We publish DISPLAY and the TMPDIR of the live socket Wine's libX11 will open,
 *    and start the server when that directory is writable by us.
 */
object DisplayServer {
    const val PACKAGE = "com.termux.x11"
    private const val PREFS = "launcher"
    private val ownedLock = Any()
    private var ownedProc: Process? = null

    enum class Mode { BUILTIN, TERMUX }

    data class Session(
        val display: String,
        val socketPath: String,
        val env: Map<String, String>,
        val owned: Boolean
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(ctx: Context): Mode =
        if (prefs(ctx).getString("display_mode", "builtin") == "termux") Mode.TERMUX else Mode.BUILTIN

    fun setMode(ctx: Context, mode: Mode) {
        prefs(ctx).edit().putString("display_mode", if (mode == Mode.TERMUX) "termux" else "builtin").apply()
    }

    /** Per-launch X screen size (game's own resolution); does not touch the saved default. Cleared after the run. */
    @Volatile var launchOverride: String? = null

    private fun effectiveResolution(ctx: Context): String =
        launchOverride?.takeIf { Resolution.parse(it) != null } ?: resolution(ctx)

    fun resolution(ctx: Context): String =
        prefs(ctx).getString("display_res", BuiltinXServer.DEFAULT_RESOLUTION) ?: BuiltinXServer.DEFAULT_RESOLUTION

    fun setResolution(ctx: Context, res: String) {
        prefs(ctx).edit().putString("display_res", res).apply()
    }

    // MIT-SHM through the SysV broker. Off = plain PutImage over the socket.
    fun useShm(ctx: Context): Boolean = prefs(ctx).getBoolean("display_shm", true)

    fun setShm(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("display_shm", on).apply()
    }

    /**
     * Present path of the built-in X server. DEFAULT: window pixels in heap memory, uploaded with glTexSubImage2D per
     * frame. EGL: window pixels in AHardwareBuffers the compositor samples through an EGLImage (no upload), like the
     * "EGL renderer" of Winlator forks. Per game: Shortcut.present ("" = this global value) or env PANPLAY_PRESENT.
     */
    const val PRESENT_DEFAULT = "default"
    const val PRESENT_EGL = "egl"
    val presentOptions get() = listOf(PRESENT_DEFAULT to Lang.s(R.string.present_default), PRESENT_EGL to Lang.s(R.string.present_egl))

    fun present(ctx: Context): String = if (prefs(ctx).getString("display_present", PRESENT_EGL) == PRESENT_DEFAULT) PRESENT_DEFAULT else PRESENT_EGL

    fun setPresent(ctx: Context, p: String) {
        prefs(ctx).edit().putString("display_present", if (p == PRESENT_EGL) PRESENT_EGL else PRESENT_DEFAULT).apply()
    }

    /** [perGame]: "" / unknown = global setting. */
    fun eglPresent(ctx: Context, perGame: String): Boolean = when (perGame) {
        PRESENT_EGL -> true
        PRESENT_DEFAULT -> false
        else -> present(ctx) == PRESENT_EGL
    }

    fun describe(ctx: Context) = Lang.s(R.string.display_status, status(ctx))

    /** Without a word in front of it. */
    fun status(ctx: Context): String {
        if (mode(ctx) == Mode.BUILTIN) {
            return Lang.s(if (BuiltinXServer.isRunning()) R.string.display_builtin_running else R.string.display_builtin_idle, effectiveResolution(ctx))
        }
        if (!isInstalled(ctx)) return Lang.s(R.string.display_termux_missing)
        val live = findLive(ctx)
        return if (live != null) "${live.first} @ ${live.second}"
        else Lang.s(R.string.display_termux_idle)
    }

    /** Why it did not open, or null. */
    fun openBuiltin(ctx: Context): Words? {
        if (!BuiltinXServer.isRunning()) return Words(R.string.display_not_running)
        return try {
            ctx.startActivity(
                Intent(ctx, XServerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .addFlags(if (SessionFlow.waits) Intent.FLAG_ACTIVITY_NO_ANIMATION else 0) // the same page is on both screens
            )
            null
        } catch (t: Throwable) {
            Words(R.string.display_failed, t.message)
        }
    }

    /** Why it did not open, or null. */
    fun open(ctx: Context): Words? {
        if (mode(ctx) == Mode.BUILTIN) return openBuiltin(ctx)
        if (!isInstalled(ctx)) {
            return Words(R.string.display_termux_install, PACKAGE)
        }
        val intent = ctx.packageManager.getLaunchIntentForPackage(PACKAGE)
            ?: return Words(R.string.display_termux_no_page)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(intent)
            null
        } catch (t: Throwable) {
            Words(R.string.display_termux_failed, t.message)
        }
    }

    fun prepare(ctx: Context, onLine: (String) -> Unit, present: String = ""): Session? {
        if (mode(ctx) == Mode.BUILTIN) {
            val session = BuiltinXServer.start(ctx, effectiveResolution(ctx), useShm(ctx), eglPresent(ctx, present), onLine) ?: return null
            val err = openBuiltin(ctx) ?: if (BuiltinXServer.awaitScreen(30)) null
                else Words(R.string.display_no_screen)
            if (err != null) {
                val msg = Words(R.string.display_not_started, err)
                onLine(msg.english)
                ctx.mainExecutor.execute { android.widget.Toast.makeText(ctx, msg.text, android.widget.Toast.LENGTH_LONG).show() }
                BuiltinXServer.stop()
                return null
            }
            onLine("Display activity opened (surface and input).")
            return session
        }
        if (!isInstalled(ctx)) {
            onLine("Display server missing: install Termux:X11 ($PACKAGE).")
            onLine("The framebuffer view is not an X server and cannot serve DISPLAY.")
            return null
        }
        val templates = templates(ctx)
        var live = findLive(templates)
        var owned = false
        if (live == null) {
            owned = startOwned(ctx, templates, onLine)
            if (owned) live = findLive(templates)
        }
        if (live == null) {
            onLine("Termux:X11 is installed but not listening.")
            for (template in templates) {
                onLine("Wine libX11 looks for ${template}<0-9> (server TMPDIR=${DisplayPaths.tmpdirOf(template)}).")
            }
            onLine("Start the server, then relaunch. Example from Termux:")
            onLine("  termux-x11 :0")
            onLine("The X socket must be the path above. A framebuffer viewer is not enough.")
            return null
        }
        val (display, path) = live
        val openErr = open(ctx)
        if (openErr != null) onLine(openErr.english)
        else onLine("Termux:X11 activity opened (surface and input).")
        val env = linkedMapOf(
            "DISPLAY" to ":$display",
            "TMPDIR" to DisplayPaths.tmpdirOfSocket(path)
        )
        xkbRoot(ctx)?.let { env["XKB_CONFIG_ROOT"] = it }
        onLine("DISPLAY=:$display socket=$path TMPDIR=${env["TMPDIR"]}")
        return Session(":$display", path, env, owned)
    }

    fun stopOwned() {
        BuiltinXServer.stop()
        val proc = synchronized(ownedLock) {
            val p = ownedProc
            ownedProc = null
            p
        } ?: return
        try {
            proc.destroyForcibly()
        } catch (_: Exception) {}
    }

    fun close(session: Session) {
        if (session.owned) stopOwned()
    }

    private fun isInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(PACKAGE, 0)
        true
    } catch (_: Exception) {
        false
    }

    // libX11 joins getenv("TMPDIR") ?: "/tmp" with ".X11-unix/X<n>".
    // Container env defaults TMPDIR to imagefs usr/tmp. A /tmp socket needs
    // that overridden or Wine never sees the server we selected.
    private fun templates(ctx: Context): List<String> {
        val wineTmp = File(ctx.filesDir, "contents/imagefs/bionic/usr/tmp")
        return listOf(
            File(wineTmp, ".X11-unix/X").absolutePath,
            "/tmp/.X11-unix/X"
        )
    }

    private fun findLive(ctx: Context): Pair<String, String>? {
        val hit = findLive(templates(ctx)) ?: return null
        return ":${hit.first}" to hit.second
    }

    private fun findLive(templates: List<String>): Pair<Int, String>? =
        DisplayPaths.pick(templates) { isListening(it) }

    internal fun isListening(path: String): Boolean {
        if (!File(path).exists()) return false
        val socket = LocalSocket()
        return try {
            socket.connect(LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM))
            true
        } catch (_: Exception) {
            false
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {}
        }
    }

    private fun xkbRoot(ctx: Context): String? {
        val imagefs = File(ctx.filesDir, "contents/imagefs/bionic")
        val candidates = listOf(
            File(imagefs, "usr/share/X11/xkb"),
            File(imagefs, "usr/share/xkeyboard-config-2"),
            File("/data/data/com.termux/files/usr/share/X11/xkb"),
            File("/data/data/com.termux/files/usr/share/xkeyboard-config-2")
        )
        return candidates.firstOrNull { it.isDirectory }?.absolutePath
    }

    private fun startOwned(ctx: Context, templates: List<String>, onLine: (String) -> Unit): Boolean {
        val xkb = xkbRoot(ctx)
        if (xkb == null) {
            onLine("Not starting Termux:X11: XKB_CONFIG_ROOT missing (imagefs usr/share/X11/xkb or Termux xkeyboard-config).")
            return false
        }
        val apk = try {
            ctx.packageManager.getPackageInfo(PACKAGE, 0).applicationInfo?.sourceDir
        } catch (_: Exception) {
            null
        }
        if (apk.isNullOrEmpty()) {
            onLine("Not starting Termux:X11: apk path unavailable.")
            return false
        }
        for (template in templates) {
            val tmp = File(DisplayPaths.tmpdirOf(template))
            if (!tmp.isDirectory && !tmp.mkdirs()) continue
            if (!tmp.canWrite()) continue
            onLine("Starting Termux:X11 :0 TMPDIR=${tmp.absolutePath}")
            val proc = try {
                val pb = ProcessBuilder(
                    "/system/bin/app_process",
                    "/",
                    "--nice-name=termux-x11",
                    "com.termux.x11.CmdEntryPoint",
                    ":0"
                )
                val keep = arrayOf(
                    "ANDROID_ART_ROOT", "ANDROID_DATA", "ANDROID_I18N_ROOT",
                    "ANDROID_ROOT", "ANDROID_TZDATA_ROOT", "BOOTCLASSPATH"
                )
                val saved = keep.associateWith { pb.environment()[it] }
                val env = pb.environment()
                env.clear()
                for ((k, v) in saved) if (v != null) env[k] = v
                env["CLASSPATH"] = apk
                env["TMPDIR"] = tmp.absolutePath
                env["XKB_CONFIG_ROOT"] = xkb
                env["PATH"] = "/system/bin:/system/xbin"
                env["ANDROID_ROOT"] = "/system"
                env["ANDROID_DATA"] = "/data"
                env["HOME"] = tmp.absolutePath
                pb.redirectErrorStream(true)
                pb.start()
            } catch (t: Throwable) {
                onLine("Termux:X11 start failed: ${t.message}")
                continue
            }
            synchronized(ownedLock) { ownedProc = proc }
            Thread({
                try {
                    proc.inputStream.bufferedReader().use { reader ->
                        reader.lineSequence().forEach { onLine("x11: $it") }
                    }
                } catch (_: Exception) {}
            }, "termux-x11-log").apply { isDaemon = true }.start()
            val sock = File(tmp, ".X11-unix/X0")
            val deadline = System.currentTimeMillis() + 4000
            while (System.currentTimeMillis() < deadline) {
                if (!proc.isAlive) {
                    onLine("Termux:X11 exited before ${sock.absolutePath} appeared.")
                    synchronized(ownedLock) { if (ownedProc == proc) ownedProc = null }
                    break
                }
                if (isListening(sock.absolutePath)) return true
                try {
                    Thread.sleep(100)
                } catch (_: InterruptedException) {
                    break
                }
            }
            onLine("Termux:X11 did not listen on ${sock.absolutePath} within 4s.")
            try {
                proc.destroyForcibly()
            } catch (_: Exception) {}
            synchronized(ownedLock) { if (ownedProc == proc) ownedProc = null }
        }
        return false
    }
}
