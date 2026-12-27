package dev.zenithblue.panvklauncher

import android.content.Context
import com.winlator.sysvshm.SysVSHMConnectionHandler
import com.winlator.sysvshm.SysVSHMRequestHandler
import com.winlator.sysvshm.SysVSharedMemory
import com.winlator.xconnector.UnixSocketConfig
import com.winlator.xconnector.XConnectorEpoll
import com.winlator.xserver.SHMSegmentManager
import com.winlator.xserver.ScreenInfo
import com.winlator.xserver.XClientConnectionHandler
import com.winlator.xserver.XClientRequestHandler
import com.winlator.xserver.XServer
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** "WxH" X screen sizes: presets plus validated custom sizes. */
object Resolution {
    const val MIN_W = 320; const val MIN_H = 240; const val MAX_W = 3840; const val MAX_H = 2160

    fun parse(s: String): Pair<Int, Int>? {
        val m = Regex("^(\\d{1,5})x(\\d{1,5})$").matchEntire(s.trim()) ?: return null
        val w = m.groupValues[1].toInt(); val h = m.groupValues[2].toInt()
        return if (error(w, h) == null) w to h else null
    }

    /** Why a size is not allowed, or null. Even sizes only (YUV / scaler friendly). */
    fun error(w: Int?, h: Int?): String? = when {
        w == null || h == null -> Lang.s(R.string.resolution_enter)
        w < MIN_W || h < MIN_H -> Lang.s(R.string.resolution_at_least, MIN_W, MIN_H)
        w > MAX_W || h > MAX_H -> Lang.s(R.string.resolution_at_most, MAX_W, MAX_H)
        w % 2 != 0 || h % 2 != 0 -> Lang.s(R.string.resolution_even)
        else -> null
    }

    /** "16:9", "4:3", or "1.85:1". */
    fun aspect(w: Int, h: Int): String {
        tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        val g = gcd(w, h)
        return if (w / g <= 32) "${w / g}:${h / g}" else "${Lang.number("%.2f", w / h.toDouble())}:1"
    }
}

/**
 * In-process X server (Winlator's Java X server, LGPL-2.1, see third_party/winlator).
 * One instance per graphical Wine run. Listens on `<imagefs>/usr/tmp/.X11-unix/X0`,
 * which is the directory Wine's TMPDIR already points at. MIT-SHM backed by a
 * SysV shm broker socket (`ANDROID_SYSVSHM_SERVER`) so Wine/libxcb can hand us
 * pixel buffers without pushing them through the socket.
 */
object BuiltinXServer {
    private const val X_SOCKET = "/tmp/.X11-unix/X0"
    private const val SHM_SOCKET = "/tmp/.sysvshm/SM0"
    const val DEFAULT_RESOLUTION = "1280x720"
    val RESOLUTIONS = listOf("800x600", "1280x720", "1600x900", "1920x1080")

    private val lock = Any()

    @Volatile
    var xServer: XServer? = null
        private set
    private var xConnector: XConnectorEpoll? = null
    private var shmConnector: XConnectorEpoll? = null
    private var shm: SysVSharedMemory? = null
    private var activity: WeakReference<XServerActivity>? = null
    /** Open once the running server has a screen, and when it stops. */
    @Volatile private var screen = CountDownLatch(1)

    fun isRunning(): Boolean = xServer != null

    fun usrDir(ctx: Context): File = File(ctx.filesDir, "contents/imagefs/bionic/usr")

    fun start(ctx: Context, resolution: String, useShm: Boolean, egl: Boolean, onLine: (String) -> Unit): DisplayServer.Session? =
        synchronized(lock) {
            stopLocked()
            screen = CountDownLatch(1)
            com.winlator.xserver.Drawable.eglPresent = egl
            killStaleTermuxX11(onLine)
            val usr = usrDir(ctx)
            if (!File(usr, "tmp").isDirectory && !File(usr, "tmp").mkdirs()) {
                onLine("Built-in X server: cannot create ${usr}/tmp")
                return null
            }
            val xs: XServer
            try {
                xs = XServer(ScreenInfo(resolution))
            } catch (t: Throwable) {
                onLine("Built-in X server init failed: $t")
                return null
            }
            xs.windowManager.addOnWindowModificationListener(PictureWatch()) // no client yet: nobody calls the listeners
            com.winlator.core.XLog.open(File(ctx.filesDir, "xserver.log"))
            val env = linkedMapOf<String, String>()
            try {
                if (useShm) {
                    val sysv = SysVSharedMemory()
                    val shmCfg = UnixSocketConfig.createSocket(usr.absolutePath, SHM_SOCKET)
                    val c = XConnectorEpoll(shmCfg, SysVSHMConnectionHandler(sysv), SysVSHMRequestHandler())
                    c.start()
                    xs.setSHMSegmentManager(SHMSegmentManager(sysv))
                    shm = sysv
                    shmConnector = c
                    env["ANDROID_SYSVSHM_SERVER"] = shmCfg.path
                }
                val cfg = UnixSocketConfig.createSocket(usr.absolutePath, X_SOCKET)
                val c = XConnectorEpoll(cfg, XClientConnectionHandler(xs), XClientRequestHandler())
                c.setInitialInputBufferCapacity(262144)
                c.setCanReceiveAncillaryMessages(true)
                c.start()
                xConnector = c
                env["DISPLAY"] = ":0"
                env["TMPDIR"] = File(usr, "tmp").absolutePath
                xServer = xs
                GamepadBridge.start(ctx)
                ControllerInput.start()
                if (PerfRecorder.recording(ctx)) startDumpThread(ctx, xs)
                onLine("Built-in X server $resolution on ${cfg.path}${if (useShm) " (MIT-SHM via SysV broker)" else ""}; present path ${if (egl) "EGL (AHardwareBuffer + EGLImage)" else "default (GL upload)"}")
                DisplayServer.Session(":0", cfg.path, env, true)
            } catch (t: Throwable) {
                onLine("Built-in X server start failed: $t")
                stopLocked()
                null
            }
        }

    // A leaked Termux:X11 child we started in Termux mode still owns the abstract socket
    // @/tmp/.X11-unix/X0, and libX11 tries the abstract name first: Wine would then render
    // into that invisible server (black built-in display). Kill our own leftovers.
    private fun killStaleTermuxX11(onLine: (String) -> Unit) {
        val me = android.os.Process.myPid()
        File("/proc").listFiles()?.forEach { d ->
            val pid = d.name.toIntOrNull() ?: return@forEach
            if (pid == me) return@forEach
            try {
                val cmd = File(d, "cmdline").readBytes().toString(Charsets.UTF_8)
                if (cmd.contains("termux-x11")) {
                    onLine("Killing stale termux-x11 pid $pid")
                    android.os.Process.killProcess(pid)
                }
            } catch (_: Exception) {}
        }
    }

    fun stop() = synchronized(lock) { stopLocked() }

    private fun stopLocked() {
        val a = activity?.get()
        activity = null
        screen.countDown()
        xConnector?.stop()
        xConnector = null
        shmConnector?.stop()
        shmConnector = null
        shm?.deleteAll()
        shm = null
        com.winlator.xserver.Drawable.releaseAllAhb() // no X client writes once the connectors are down
        xServer?.cursorLocker?.stop()
        if (xServer != null) { GamepadBridge.stop(); ControllerInput.stop() }
        xServer = null
        a?.runOnUiThread { a.serverStopped() }
    }

    /** Whether a Windows program has a window on the screen. */
    fun hasWindow(): Boolean {
        val xs = xServer ?: return false
        return xs.lock(XServer.Lockable.WINDOW_MANAGER).use {
            xs.windowManager.rootWindow.children.any { it.attributes.isMapped && it.isInputOutput && it.width > 1 && it.height > 1 }
        }
    }

    /** Window tree + pixel stats, for debugging blank displays. adb: run-as ... cat files/xdump.txt */
    fun dump(): String {
        val xs = xServer ?: return "no server"
        val sb = StringBuilder("renderer: ${xs.renderer?.debugState()}\n")
        sb.append("focus=${xs.windowManager.focusedWindow?.id} pointer=${xs.pointer.x},${xs.pointer.y}\n")
        fun walk(w: com.winlator.xserver.Window, depth: Int) {
            val d = w.content
            if (d == null) { // InputOnly
                sb.append("  ".repeat(depth)).append("win ${w.id} ${w.x},${w.y} ${w.width}x${w.height} mapped=${w.attributes.isMapped} inputonly\n")
                for (c in w.children) walk(c, depth + 1)
                return
            }
            var nz = 0
            synchronized(d.renderLock) { // the buffers can be replaced, see Drawable.replaceAhbs
                val data = d.data ?: return@synchronized
                val n = data.capacity()
                var i = 0
                val step = maxOf(1, n / 4096)
                var seen = 0
                while (i < n) { seen++; if (data.get(i).toInt() != 0) nz++; i += step }
                nz = if (seen > 0) nz * 100 / seen else 0
            }
            sb.append("  ".repeat(depth)).append("win ${w.id} ${w.x},${w.y} ${w.width}x${w.height} mapped=${w.attributes.isMapped} ")
                .append("cls=${w.className} name=${w.name} app=${w.isApplicationWindow} content=${d.width}x${d.height} nonzero%=$nz\n")
            for (c in w.children) walk(c, depth + 1)
        }
        walk(xs.windowManager.rootWindow, 0)
        return sb.toString()
    }

    /** Runs only while [xs] is the live server; exits on stop or restart. */
    private fun startDumpThread(ctx: Context, xs: XServer) {
        val f = File(ctx.filesDir, "xdump.txt")
        Thread({
            while (xServer === xs) {
                try { f.writeText(dump()) } catch (_: Throwable) {}
                try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
            }
        }, "xdump").apply { isDaemon = true }.start()
    }

    /** [xs]: the server that [a] shows. It may have ended while the activity was created. */
    fun attach(a: XServerActivity, xs: XServer) = synchronized(lock) {
        if (xServer !== xs) a.finish() else { activity = WeakReference(a); screen.countDown() }
    }

    /**
     * X clients need the renderer, which comes with the activity. Android creates that late or never when another page covers it
     * or the app is in the background. False: not within [seconds]. True also when the server was stopped meanwhile.
     */
    fun awaitScreen(seconds: Long): Boolean = screen.await(seconds, TimeUnit.SECONDS)

    fun detach(a: XServerActivity) = synchronized(lock) {
        if (activity?.get() === a) activity = null
    }
}
