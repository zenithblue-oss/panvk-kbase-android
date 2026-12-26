package com.winlator.renderer;

import java.util.ArrayDeque;
import java.util.function.IntPredicate;

/**
 * panvk-launcher: when the real and the generated frames go to the screen, and when frame generation gives up. Only the
 * arithmetic; no Android classes, so that it can be tested. One thread. All times in ns.
 */
public final class FramePlan {
    /** On its way to the screen. */
    public static final class Picture {
        public final boolean real;
        public final int buffer; // of the window, or the slot of a generated frame
        public final long sequence; // of the real frame, or of the later one of the two it lies between
        final long due;

        Picture(boolean real, int buffer, long sequence, long due) {
            this.real = real;
            this.buffer = buffer;
            this.sequence = sequence;
            this.due = due;
        }
    }

    /** No new frame for so long: a pause or a loading page. Nothing is generated across it. */
    static final long GAP = 250_000_000L;
    private static final int KNOWN = 8;
    static final long WARM_UP = 2_000_000_000L, WINDOW = 3_000_000_000L;

    private final ArrayDeque<Picture> queue = new ArrayDeque<>();
    private final long[] intervals = new long[KNOWN];
    private int count;
    private long last, period;
    private long from, due; // when the last two real frames are due
    private long lead; // how long a generated frame takes, rather too much than too little

    private long windowStart, cost;
    private int real, made, late, badWindows;
    private int allMade, allShown;

    /** Steps from one real frame to the next, 1: nothing between them. The display shows no more than its refresh rate. */
    static int steps(int wanted, long period, long refresh) {
        return Math.max(1, (int)Math.min(wanted, (period + refresh / 8) / refresh));
    }

    /** A real frame came. Returns the steps that lead to it; with 1 it is due at once. */
    public int arrive(long now, int wanted, long refresh) {
        final long interval = now - last;
        last = now;
        if (interval > GAP || interval <= 0) {
            count = 0;
            due = 0;
        }
        else intervals[count++ % KNOWN] = interval;
        if (count < KNOWN) {
            from = due = now;
            return 1;
        }

        long sum = 0;
        for (long i : intervals) sum += i;
        period = sum / KNOWN;
        final int steps = steps(wanted, period, refresh);
        if (steps == 1) {
            from = due = now;
            return 1;
        }
        lead = Math.min(period, Math.max(lead, refresh / 2));
        // The first generated frame needs this one, so this one waits for the others: the least delay with even steps.
        final long target = now + period - period / steps + lead;
        final long next = due + period;
        if (Math.abs(next - target) > period / 2) {
            due = target;
            from = target - period;
        }
        else {
            from = due;
            due = next + (target - next) / 8;
        }
        return steps;
    }

    private long dueAt(int step, int steps) {
        return from + (due - from) * step / steps;
    }

    /** Whether a frame that is generated from now on can still be there in time. If not, the next ones get more time, for a game with uneven frames. */
    public boolean inTime(int step, int steps, long now) {
        if (dueAt(step, steps) >= now + lead / 2) return true;
        lead += (due - from) / steps / 8;
        return false;
    }

    public void addGenerated(int slot, long sequence, int step, int steps) {
        made++;
        allMade++;
        queue.add(new Picture(false, slot, sequence, dueAt(step, steps)));
    }

    public void addReal(int buffer, long sequence) {
        queue.add(new Picture(true, buffer, sequence, due));
    }

    /** No slot was free for a generated frame: the ones before it are not finished. */
    public void missed() {
        made++;
        late++;
    }

    /** A generated frame is finished [took] after its order, with [gpu] of work. */
    public void finished(long took, long gpu) {
        cost += gpu;
        took = Math.min(took, period);
        lead += (took - lead) / (took > lead ? 2 : 32);
    }

    /** The next refresh of the display shows this, null: the same as before. [ready]: whether a slot is finished; if not, its frame is dropped. */
    public Picture refresh(long now, long refresh, IntPredicate ready) {
        Picture show = null;
        while (!queue.isEmpty() && queue.peek().due <= now + refresh / 2) {
            final Picture p = queue.poll();
            if (!p.real && !ready.test(p.buffer)) {
                late++;
                continue;
            }
            show = p;
            if (!p.real) allShown++;
            // One picture for each refresh. Only what is more than a whole one behind is left out.
            if (p.due > now - refresh * 3 / 2) break;
        }
        return show;
    }

    public boolean isEmpty() {
        return queue.isEmpty();
    }

    public boolean holds(int slot) {
        for (Picture p : queue) if (!p.real && p.buffer == slot) return true;
        return false;
    }

    /** Nothing of before counts any more. */
    public void clear() {
        queue.clear();
        count = 0;
        due = 0;
    }

    /**
     * Whether it costs more than it brings, asked at every real frame. In two windows of 3 s one after the other either more than
     * a third of the generated frames were not ready in time, or they took more than a quarter of the GPU's time: a game that
     * needs all of it loses as much in real frames. The second does not count while the game reaches its FPS [limit], short
     * breaks aside: then the GPU has that time to spare.
     */
    public boolean tooSlow(long now, int limit) {
        if (windowStart == 0) windowStart = now + WARM_UP;
        real++;
        if (now - windowStart >= WINDOW) {
            final boolean held = limit > 0 && real * 1_000_000_000L >= (now - windowStart) * limit * 4 / 5;
            final boolean bad = made >= 10 && (late * 3 > made || (!held && cost * 4 > now - windowStart));
            badWindows = bad ? badWindows + 1 : 0;
            report = real + " real, " + made + " generated, " + late + " late, GPU " + cost * 100 / (now - windowStart) + " %, " + lead / 100_000 / 10f + " ms each";
            windowStart = now;
            real = made = late = 0;
            cost = 0;
        }
        else if (now < windowStart) {
            real = made = late = 0;
            cost = 0;
        }
        return badWindows >= 2;
    }

    /** Of the whole time. A shown one may still give way to a newer picture before the screen takes it. */
    String total() {
        return allMade + " generated, " + allShown + " shown, " + (allMade - allShown) + " dropped";
    }

    private String report;

    /** The numbers of a window that has just ended, else null. */
    String report() {
        final String r = report;
        report = null;
        return r;
    }
}
