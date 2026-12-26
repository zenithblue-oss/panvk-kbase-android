package dev.zenithblue.ahbpresent;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;

/**
 * Runs the test modes one after another, each with a fresh child process. Extras: driver (path, copied into the app),
 * out (directory name), modes (cpuwait,fence,copy,copyu), target (auto,image,buffer), fps, secs, load, check (0 = first frames only).
 */
public class MainActivity extends Activity implements SurfaceHolder.Callback {
    private static final int W = 1280, H = 720;
    private static final List<String> MODES = Arrays.asList("cpuwait", "fence", "copy", "copyu"), TARGETS = Arrays.asList("auto", "image", "buffer");

    static { if (Build.VERSION.SDK_INT >= 29) System.loadLibrary("ahbpresent"); }
    private static native int listen(String path);
    private static native String present(int listenFd, Surface s, int w, int h, int mode, int target, int fps, int frames, int load, int every, String csv);

    private boolean started;
    private File dir;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Display.Mode now = getWindowManager().getDefaultDisplay().getMode(), best = now;
        for (Display.Mode m : getWindowManager().getDefaultDisplay().getSupportedModes())
            if (m.getPhysicalWidth() == now.getPhysicalWidth() && m.getPhysicalHeight() == now.getPhysicalHeight() && m.getRefreshRate() > best.getRefreshRate()) best = m;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.preferredDisplayModeId = best.getModeId();
        getWindow().setAttributes(lp);
        SurfaceView v = new SurfaceView(this);
        v.getHolder().addCallback(this);
        setContentView(v);
        v.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override public void surfaceCreated(SurfaceHolder h) {}
    @Override public void surfaceDestroyed(SurfaceHolder h) { if (started) log("surface destroyed: results after this do not count"); }
    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) {
        if (started || w < ht) return; // wait for landscape
        started = true;
        new Thread(() -> { try { runAll(h.getSurface()); } catch (Throwable t) { log("FAIL " + Log.getStackTraceString(t)); } log("DONE"); }, "test").start();
    }

    private synchronized void log(String s) {
        Log.i("ahbpresent", s);
        if (dir != null) try (FileWriter w = new FileWriter(new File(dir, "results.txt"), true)) { w.write(s + "\n"); } catch (IOException e) { Log.e("ahbpresent", "results.txt", e); }
    }

    private int num(String key, int def) { return Math.max(0, getIntent().getIntExtra(key, def)); }

    private String str(String key, String def) { String s = getIntent().getStringExtra(key); return s == null ? def : s; }

    private void runAll(Surface surface) throws Exception {
        dir = new File(getExternalFilesDir(null), str("out", "manual").replaceAll("[^A-Za-z0-9_-]", "_"));
        dir.mkdirs();
        new File(dir, "results.txt").delete();
        log("device " + Build.MODEL + " SDK " + Build.VERSION.SDK_INT + " " + Build.HARDWARE);
        if (Build.VERSION.SDK_INT < 29) { log("FAIL needs Android 10"); return; }

        File drv = new File(getFilesDir(), "driver.so"), child = new File(getFilesDir(), "ahbchild");
        String src = str("driver", "");
        if (!src.isEmpty()) copy(new File(src), drv);
        if (!drv.isFile()) { log("FAIL no driver: pass --es driver <path>"); return; }
        copy(new File(getApplicationInfo().nativeLibraryDir, "libahbchild.so"), child);
        if (!child.setExecutable(true)) log("cannot make the child executable");
        log("driver sha256 " + sha256(drv));

        Process probe = start(child, "probe");
        pump(probe);
        log("probe exit " + probe.waitFor());

        int fps = Math.max(1, num("fps", 60)), secs = Math.max(4, num("secs", 30)), load = num("load", 4), every = num("check", 0);
        int target = TARGETS.indexOf(str("target", "auto"));
        if (target < 0) { log("FAIL unknown target"); return; }
        for (String m : str("modes", "cpuwait,fence,copy,copyu").split(",")) {
            int mode = MODES.indexOf(m);
            if (mode < 0) { log("FAIL unknown mode " + m); continue; }
            Thread.sleep(2000);
            log("MODE " + m + " target=" + TARGETS.get(target) + " fps=" + fps + " secs=" + secs + " load=" + load + " check=" + every
                    + " display_hz=" + getWindowManager().getDefaultDisplay().getRefreshRate());
            File sock = new File(getFilesDir(), "s");
            int fd = listen(sock.getPath());
            if (fd < 0) { log("FAIL listen"); continue; }
            Process p = start(child, drv.getPath(), sock.getPath());
            Thread out = new Thread(() -> pump(p));
            out.start();
            Power power = new Power();
            power.start();
            String res = present(fd, surface, W, H, mode, target, fps, fps * secs, load, every, new File(dir, m + ".csv").getPath());
            power.interrupt();
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); log("child killed"); }
            out.join(2000);
            log(res.trim());
            log("child exit " + p.waitFor() + ", " + power.text());
        }
    }

    /** Same kind of process as PanPlay's Wine: exec from the data directory, /system/lib64 on LD_LIBRARY_PATH. */
    private Process start(File exe, String... args) throws IOException {
        String[] cmd = new String[args.length + 1];
        cmd[0] = exe.getPath();
        System.arraycopy(args, 0, cmd, 1, args.length);
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(getFilesDir()).redirectErrorStream(true);
        pb.environment().put("LD_LIBRARY_PATH", "/system/lib64");
        pb.environment().put("HOME", getFilesDir().getPath());
        pb.environment().put("TMPDIR", getCacheDir().getPath());
        pb.environment().put("MESA_SHADER_CACHE_DIR", getCacheDir().getPath());
        return pb.start();
    }

    private void pump(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String l; (l = r.readLine()) != null; ) log(l);
        } catch (IOException ignored) {} // the stream closes with the process
    }

    private static void copy(File from, File to) throws IOException {
        to.delete();
        try (InputStream i = new FileInputStream(from); OutputStream o = new FileOutputStream(to)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n);
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream i = new FileInputStream(f)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = i.read(b)) > 0; ) md.update(b, 0, n);
        }
        StringBuilder s = new StringBuilder();
        for (byte x : md.digest()) s.append(String.format("%02x", x));
        return s.toString();
    }

    /** Battery current once a second. Only means something with the charger unplugged. */
    private final class Power extends Thread {
        private long sum; private int n, plugged;

        @Override public void run() {
            BatteryManager bm = getSystemService(BatteryManager.class);
            try {
                while (true) {
                    Thread.sleep(1000);
                    Intent i = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    if (i != null && i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) plugged++;
                    sum += bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    n++;
                }
            } catch (InterruptedException ignored) {} // normal end
        }

        String text() throws InterruptedException {
            join();
            return "battery current mean " + (n == 0 ? "n/a" : sum / n) + " (raw unit, usually uA), plugged in " + plugged + " of " + n + " samples";
        }
    }
}
