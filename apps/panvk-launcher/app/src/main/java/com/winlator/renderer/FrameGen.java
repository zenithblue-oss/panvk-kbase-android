package com.winlator.renderer;

import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Display;

import com.winlator.core.FrameLog;
import com.winlator.core.XLog;
import com.winlator.xserver.Drawable;
import com.winlator.xserver.FramePacer;

import dev.zenithblue.panvklauncher.Lang;
import dev.zenithblue.panvklauncher.R;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * panvk-launcher: frame generation for one window with one factor. ZeroFG (framegen.cc) makes frames between the real ones on a
 * thread and a Vulkan device of its own; this class says which picture GLRenderer draws at which refresh. The game never waits
 * for it: a generated frame that is late is dropped, and a failure ends it for the session.
 */
public final class FrameGen implements Choreographer.FrameCallback {
    // Texts are resources, so that the menu shows them in its language.
    public static final Integer TOO_SLOW = R.string.framegen_too_slow;
    private static final Integer FAILED = R.string.framegen_failed;
    /** Both frames of a pair stay unchanged while the X server writes the next ones. */
    private static final int BUFFERS = 5;

    /** 0 = off, else 2 to 4 pictures for each real frame. Any thread; counts from the next frame on. */
    public static volatile int factor;
    /** 1 fast, 2 balanced, 3 high; 0 = what suits the GPU. Any thread, like [factor]. */
    public static volatile int quality;
    private static volatile int suits = 1; // see missing()
    /** Why it is off for the rest of the session, null while it is not. */
    public static volatile Integer stopped;
    /** The pictures that went to the screen while [factor] is on, real and generated. */
    public static final FrameLog shown = new FrameLog();

    /** A new session. Not on the main thread, see missing(). */
    public static void start(int f, int q) {
        if (f > 1) missing();
        quality = q;
        choose(f);
        shown.clear();
    }

    /** By the user, who may also start it again after it has stopped. */
    public static void choose(int f) {
        factor = f;
        stopped = null;
        idle = false;
    }

    /** 1 to 3. */
    public static int quality() {
        return quality > 0 ? quality : suits;
    }

    private static volatile boolean idle; // no frame fits between the real ones
    static volatile boolean small; // the window on top is no game window

    /** Why there are no more pictures although it is on, or why it is off. Null: nothing to say. */
    public static Integer hint() {
        return stopped != null ? stopped : !on() ? null : small ? (Integer)R.string.framegen_small : idle ? (Integer)R.string.framegen_limit : null;
    }

    public static boolean on() {
        return factor > 1 && stopped == null;
    }

    private static String phone;
    private static String gpu = "";

    /** Like "Mali-G615 MC6", empty if not known. Not on the main thread, see missing(). */
    public static synchronized String gpu() {
        missing();
        return gpu;
    }

    /** Why the GPU driver of this phone cannot do it, null: it can. Not on the main thread, the first call loads the driver. */
    public static synchronized Integer missing() {
        if (phone == null) {
            try {
                System.loadLibrary("framegen");
                phone = check();
                if (phone == null) gpu = note();
                // shortcut: only Mali GPUs with 6 or more cores, a measured choice when other GPUs matter
                final Matcher cores = Pattern.compile("MC(\\d+)").matcher(gpu);
                if (phone == null && cores.find() && Integer.parseInt(cores.group(1)) >= 6) suits = 2;
            }
            catch (UnsatisfiedLinkError e) {
                phone = e.toString();
            }
            if (phone == null) phone = "";
        }
        return phone.isEmpty() ? null : (Integer)(phone.startsWith("Needs Vulkan") ? R.string.framegen_needs_vulkan : R.string.framegen_not_supported); // see check() in framegen.cc
    }

    final Drawable window;
    final int steps, level;
    volatile boolean ended;
    private final GLRenderer renderer;
    private final HandlerThread thread = new HandlerThread("framegen", Process.THREAD_PRIORITY_URGENT_DISPLAY);
    private final Handler handler;
    private final FramePlan plan = new FramePlan();
    private volatile boolean ready;
    private volatile long latest; // the newest real frame
    private volatile FramePlan.Picture picture; // what the screen shows, null: the newest content of the window

    // Of the own thread.
    private Choreographer choreographer;
    private boolean waiting; // for the next refresh
    private long refresh;
    private int nextSlot, before; // before: the buffer of the last real frame
    private long beforeSequence = -1;
    private final long[] orderedAt; // 0: this slot is finished

    // Under this.
    private long gen;
    private final long[] outputs;
    private Texture[] textures;
    private final FrameFence[] fences; // the last draw of a slot

    /** [old]: the one before, whose end comes first. */
    FrameGen(GLRenderer renderer, Drawable window, int steps, int level, FrameGen old) {
        this.renderer = renderer;
        this.window = window;
        this.steps = steps;
        this.level = level;
        orderedAt = new long[steps + 1];
        outputs = new long[steps + 1];
        textures = new Texture[steps + 1];
        fences = new FrameFence[steps + 1];
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(() -> {
            if (old != null) old.join(0);
            open();
        });
    }

    private void open() {
        final Integer why = missing();
        if (why != null) {
            stop(why);
            return;
        }
        final long g = create(window.width, window.height, steps, level);
        final String device = note();
        if (g == 0) {
            stop(FAILED);
            return;
        }
        for (int i = 0; i < outputs.length; i++) outputs[i] = output(g, i);
        final boolean ok;
        synchronized (window.renderLock) {
            final long[] buffers = window.replaceAhbs(BUFFERS);
            ok = buffers != null && importWindow(g, buffers);
        }
        synchronized (this) {
            gen = g;
        }
        // One frame of each kind for nobody: the driver makes some programs only with the first one, which takes up to a second.
        if (!ok || !tryOut(0.5f) || (steps > 2 && !tryOut(1f / steps))) {
            stop(FAILED);
            return;
        }
        choreographer = Choreographer.getInstance();
        XLog.log("frame generation " + steps + "x, quality " + level + ", for a window of " + window.width + "x" + window.height + " on " + Build.MODEL + ": " + device);
        ready = true;
    }

    private boolean tryOut(float phase) {
        if (!generate(gen, 0, 1, 0, 0, phase, 0)) return false;
        long t;
        while ((t = done(gen, 0)) == -1) SystemClock.sleep(2);
        return t >= 0;
    }

    /** X server thread, after a write into the window. True: this class shows the frame and asks for the draws. */
    boolean frame() {
        if (!ready) return false;
        final long now = System.nanoTime();
        final int buffer;
        final long sequence;
        synchronized (window.renderLock) {
            buffer = window.takeFrame();
            sequence = latest + 1;
            if (buffer >= 0) latest = sequence;
        }
        if (buffer < 0) {
            pause();
            return false;
        }
        handler.post(() -> arrived(buffer, sequence, now));
        return true;
    }

    /** Any thread: the window shows its newest content, until the next whole frame. */
    void pause() {
        handler.post(() -> {
            plan.clear();
            beforeSequence = -1;
            picture = null;
            renderer.xServerView.requestRender();
        });
    }

    private void arrived(int buffer, long sequence, long now) {
        if (!ready) return;
        final Display display = renderer.xServerView.getDisplay();
        if (display != null) refresh = (long)(1e9 / display.getRefreshRate());
        if (refresh == 0) refresh = 16_666_667L;
        collect();
        final int n = plan.arrive(now, steps, refresh);
        if (n > 1 && beforeSequence == sequence - 1 && unchanged(beforeSequence)) {
            for (int k = 1; k < n; k++) {
                final long t = System.nanoTime();
                if (!plan.inTime(k, n, t)) continue;
                if (!isFree(nextSlot)) {
                    plan.missed();
                    break;
                }
                if (!generate(gen, before, buffer, beforeSequence, sequence, (float)k / n, nextSlot)) {
                    stop(FAILED);
                    return;
                }
                orderedAt[nextSlot] = t;
                plan.addGenerated(nextSlot, sequence, k, n);
                nextSlot = (nextSlot + 1) % outputs.length;
            }
        }
        plan.addReal(buffer, sequence);
        before = buffer;
        beforeSequence = sequence;
        final boolean slow = plan.tooSlow(now, FramePacer.limit);
        final String report = plan.report();
        if (report != null) {
            idle = n == 1;
            XLog.log("frame generation " + n + "x: " + report);
        }
        if (slow && level > 1) {
            if (quality() == level) {
                XLog.log("frame generation: too slow, one quality lower");
                quality = level - 1; // GLRenderer starts anew with it
            }
        }
        else if (slow) stop(TOO_SLOW);
        if (ready && !waiting) {
            waiting = true;
            choreographer.postFrameCallback(this);
        }
    }

    /** The X server writes the buffers in turn. It has not come back to the one of this real frame yet. */
    private boolean unchanged(long sequence) {
        return latest - sequence < BUFFERS - 1;
    }

    private boolean isFree(int slot) {
        final FramePlan.Picture p = picture;
        if (orderedAt[slot] != 0 || plan.holds(slot) || (p != null && !p.real && p.buffer == slot)) return false;
        synchronized (this) {
            if (fences[slot] == null) return true;
            if (!fences[slot].passed()) return false;
            fences[slot].release();
            fences[slot] = null;
            return true;
        }
    }

    /** Asks the GPU which generated frames are finished. */
    private void collect() {
        for (int i = 0; i < orderedAt.length && ready; i++) {
            if (orderedAt[i] == 0) continue;
            final long gpu = done(gen, i);
            if (gpu >= 0) {
                plan.finished(System.nanoTime() - orderedAt[i], gpu);
                orderedAt[i] = 0;
            }
            else if (gpu < -1) stop(FAILED);
        }
    }

    @Override
    public void doFrame(long now) {
        waiting = false;
        if (!ready) return;
        collect();
        final FramePlan.Picture p = plan.refresh(now, refresh, slot -> orderedAt[slot] == 0);
        if (p != null && ready && (p.real || unchanged(p.sequence - 1))) {
            picture = p;
            renderer.xServerView.requestRender();
        }
        if (!plan.isEmpty() && ready) {
            waiting = true;
            choreographer.postFrameCallback(this);
        }
    }

    // ---- GL thread ----

    /** What to draw for the window, null: its newest content. */
    FramePlan.Picture picture() {
        final FramePlan.Picture p = picture;
        return p == null || (p.real && !unchanged(p.sequence)) ? null : p;
    }

    /** 0: not possible. */
    synchronized int texture(int slot) {
        if (gen == 0) return 0;
        if (textures[slot] == null) {
            textures[slot] = new Texture();
            if (!textures[slot].allocateAhb(window.width, window.height, outputs[slot])) {
                handler.post(() -> stop(FAILED));
                return 0;
            }
        }
        return textures[slot].getTextureId();
    }

    synchronized void drawn(int slot, FrameFence fence) {
        if (fences[slot] != null) fences[slot].release();
        fences[slot] = fence != null ? fence.retain() : null;
    }

    /** A new EGL context: the old textures went with the last one. */
    synchronized void forgetTextures() {
        textures = new Texture[outputs.length];
    }

    // ---- end ----

    private void stop(Integer why) {
        XLog.log("frame generation off: " + Lang.INSTANCE.en(why) + (why == FAILED ? ", " + note() : ""));
        stopped = why;
        ended = true;
        end();
    }

    /** Any thread. */
    void close() {
        ready = false;
        picture = null;
        handler.post(() -> {
            end();
            thread.quitSafely();
        });
    }

    /** [ms]: at most so long, 0: until it has ended. */
    void join(long ms) {
        try {
            thread.join(ms);
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void end() {
        ready = false;
        picture = null;
        plan.clear();
        final long g;
        final Texture[] old;
        synchronized (this) {
            g = gen;
            if (g == 0) return;
            gen = 0;
            old = textures;
            textures = new Texture[outputs.length];
            for (int i = 0; i < fences.length; i++) {
                if (fences[i] != null) fences[i].release();
                fences[i] = null;
            }
        }
        XLog.log("frame generation ends: " + plan.total());
        destroy(g);
        window.replaceAhbs(0);
        renderer.xServerView.queueEvent(() -> {
            for (Texture t : old) if (t != null) t.destroy();
        });
        renderer.xServerView.requestRender();
    }

    private static native String check();
    private static native String note();
    private static native long create(int width, int height, int factor, int quality);
    private static native boolean importWindow(long gen, long[] buffers);
    private static native long output(long gen, int slot);
    private static native boolean generate(long gen, int a, int b, long sequenceA, long sequenceB, float phase, int slot);
    private static native long done(long gen, int slot);
    private static native void destroy(long gen);
}
