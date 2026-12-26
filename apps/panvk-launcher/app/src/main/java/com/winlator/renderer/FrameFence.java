package com.winlator.renderer;

/** panvk-launcher: tells the X server thread when the GPU has finished a compositor frame. Shared by the windows of that frame. */
public final class FrameFence {
    private static final long TIMEOUT_NS = 100_000_000L;
    private final long sync;
    private int users = 1;

    private FrameFence(long sync) {
        this.sync = sync;
    }

    /**
     * GL thread, after the draws. [flush]: the X server may wait for this very frame, so its commands must reach the GPU
     * now. Null when the frame is already finished (no fence support: the native side waited).
     */
    static FrameFence create(boolean flush) {
        long sync = createSync(flush);
        return sync != 0 ? new FrameFence(sync) : null;
    }

    public synchronized FrameFence retain() {
        users++;
        return this;
    }

    public synchronized void release() {
        if (--users == 0) destroySync(sync);
    }

    /** Any thread that holds a reference. False after 100 ms without an answer. */
    public boolean await() {
        return waitSync(sync, TIMEOUT_NS);
    }

    /** As [await], but only asks. */
    boolean passed() {
        return waitSync(sync, 0);
    }

    private static native long createSync(boolean flush);
    private static native boolean waitSync(long sync, long timeoutNs);
    private static native void destroySync(long sync);
}
