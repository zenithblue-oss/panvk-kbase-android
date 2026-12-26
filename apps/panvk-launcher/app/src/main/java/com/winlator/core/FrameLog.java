package com.winlator.core;

/** panvk-launcher: when the last frames came. One thread adds, any reads; no Android classes, so that it can be tested. */
public final class FrameLog {
    private static final int LOG = 1024;
    private final long[] log = new long[LOG];
    private volatile int logged;

    public void add(long now) {
        final int n = logged;
        log[n & (LOG - 1)] = now;
        logged = n + 1;
    }

    public void clear() {
        logged = 0;
    }

    /** Microseconds between the frames since [from] (System.nanoTime), oldest first. */
    public long[] times(long from) {
        final int end = logged;
        int i = end;
        while (i > 0 && end - i < LOG - 1 && log[(i - 1) & (LOG - 1)] - from >= 0) i--;
        final long[] times = new long[Math.max(0, end - i - 1)];
        for (int k = 0; k < times.length; k++) times[k] = (log[(i + k + 1) & (LOG - 1)] - log[(i + k) & (LOG - 1)]) / 1000;
        return times;
    }
}
