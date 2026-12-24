package com.winlator.xserver;

import com.winlator.xserver.extensions.MITSHMExtension;
import com.winlator.xserver.extensions.PresentExtension;

import java.util.HashMap;

/**
 * panvk-launcher: the FPS limit of the running game, for every graphics API, and the times of its frames. One pacer per X
 * client, on the X server thread; no Android classes, so that it can be tested.
 *
 * Mesa's X11 present (Vulkan, and OpenGL through Zink) sends a frame as PutImage into the window and asks for the geometry
 * of the window once per frame. It has at most two frames on the way and waits for the answers. So a request that stays
 * unread until its frame is due stops the game itself, and its GPU work with it, not only the picture. Dialogs drawn by Wine
 * do not ask for the geometry, and are never held.
 */
public final class FramePacer {
    /** Frames per second, 0 = off. Any thread; counts from the next frame on. */
    public static volatile int limit;

    private static final int LOG = 1024;
    // When the last frames came. shortcut: all windows in one list, split it by window if a game presents into two at once.
    private static final long[] log = new long[LOG];
    private static volatile int logged;

    private static final class Clock {
        private boolean asked; // the geometry, since the last frame: the next picture is a new frame
        private boolean started;
        private long last; // when the last frame was due, not when it came: so the pace does not drift
    }

    private final HashMap<Integer, Clock> windows = new HashMap<>();

    /** Before a request is handled. 0: go on. Else the time (System.nanoTime) at which to ask again; the request stays unread until then. */
    public long hold(byte opcode, byte data, int drawable, long now) {
        final boolean present = opcode == PresentExtension.MAJOR_OPCODE && data == 1; // PresentPixmap: a frame each
        if (opcode == ClientOpcodes.GET_GEOMETRY || present) {
            windows.computeIfAbsent(drawable, id -> new Clock()).asked = true;
            if (!present) return 0;
        }
        else if (opcode != ClientOpcodes.PUT_IMAGE && !(opcode == MITSHMExtension.MAJOR_OPCODE && data == 3)) return 0;

        final Clock c = windows.get(drawable);
        if (c == null || !c.asked) return 0;
        final int fps = limit;
        long due = now;
        if (fps > 0 && c.started) {
            final long interval = 1_000_000_000L / fps;
            due = c.last + interval;
            if (now - due < 0) return due;
            if (now - due >= interval) due = now; // a slow frame or a pause: no burst to catch up
        }
        c.last = due;
        c.started = true;
        c.asked = false;
        final int n = logged;
        log[n & (LOG - 1)] = now;
        logged = n + 1;
        return 0;
    }

    public void remove(int drawable) {
        windows.remove(drawable);
    }

    /** A new session. */
    public static void start(int fps) {
        limit = fps;
        logged = 0;
    }

    /** Microseconds between the frames since [from] (System.nanoTime), oldest first. Any thread. */
    public static long[] frameTimes(long from) {
        final int end = logged;
        int i = end;
        while (i > 0 && end - i < LOG - 1 && log[(i - 1) & (LOG - 1)] - from >= 0) i--;
        final long[] times = new long[Math.max(0, end - i - 1)];
        for (int k = 0; k < times.length; k++) times[k] = (log[(i + k + 1) & (LOG - 1)] - log[(i + k) & (LOG - 1)]) / 1000;
        return times;
    }
}
