package com.winlator.xserver;

/**
 * panvk-launcher "EGL" present path: which AHardwareBuffer of a window the X server writes and which one the compositor
 * samples. Only the order; no Android classes, so that it can be tested. Every call under Drawable.renderLock.
 */
public final class BufferTurn {
    /** How writes stay away from a buffer the GPU still reads. The game loop chooses with PANPLAY_EGL_SYNC. */
    public enum Mode {
        /** One buffer, no fence: the next frame can overwrite the picture while it is sampled. For comparison only. */
        OLD(1),
        /** One buffer, every write waits for the GPU. */
        FENCE(1),
        /** Two buffers in turn; a write waits only when the GPU is still busy with the older picture. */
        TWO(2),
        /** TWO, and the EGLImage is bound to its texture again at each turn (drops what the GPU may have cached). */
        TWO_REBIND(2),
        /**
         * Three buffers in turn: the next write goes to the one that was shown longest ago. With two, a game faster than
         * the display waits at nearly every turn (5 ms on a Mali-G615 at 120 Hz).
         */
        THREE(3);

        public final int buffers;

        Mode(int buffers) {
            this.buffers = buffers;
        }
    }

    private final int buffers;
    private int write;
    private int shown = 0;
    private boolean current = true; // the write buffer holds the newest content (at the start both are zero)
    private boolean dirty = false;  // written since the last take()

    public BufferTurn(int buffers) {
        this.buffers = buffers;
        write = buffers - 1;
    }

    /** The buffer the X server writes next. */
    public int write() {
        return write;
    }

    /** The buffer the compositor samples. */
    public int shown() {
        return shown;
    }

    /** Before a write to write(). True: copy shown() to write() first, because only a part of the old content gets replaced. */
    public boolean begin(boolean full) {
        boolean copy = !current && !full;
        current = true;
        dirty = true;
        return copy;
    }

    /** The compositor takes the newest content: the buffer to sample from now on. */
    public int take() {
        if (dirty && write != shown) {
            shown = write;
            write = (write + 1) % buffers;
            current = false;
        }
        dirty = false;
        return shown;
    }
}
