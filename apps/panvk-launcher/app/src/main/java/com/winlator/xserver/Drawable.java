package com.winlator.xserver;

import android.graphics.Bitmap;

import com.winlator.core.Callback;
import com.winlator.core.XLog;
import com.winlator.core.XTiming;
import com.winlator.math.Mathf;
import com.winlator.renderer.FrameFence;
import com.winlator.renderer.Texture;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class Drawable extends XResource {
    public final short width;
    public final short height;
    public final Visual visual;
    private Texture texture = new Texture();
    private ByteBuffer data;
    private Runnable onDrawListener;
    private Callback<Drawable> onDestroyListener;
    public final Object renderLock = new Object();

    static {
        System.loadLibrary("winlator");
    }

    public Drawable(int id, int width, int height, Visual visual) {
        super(id);
        this.width = (short)width;
        this.height = (short)height;
        this.visual = visual;
        this.data = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
    }

    public static Drawable fromBitmap(Bitmap bitmap) {
        Drawable drawable = new Drawable(0, bitmap.getWidth(), bitmap.getHeight(), null);
        fromBitmap(bitmap, drawable.data);
        return drawable;
    }

    public Texture getTexture() {
        return texture;
    }

    public void setTexture(Texture texture) {
        this.texture = texture;
    }

    public ByteBuffer getData() {
        return data;
    }

    public void setData(ByteBuffer data) {
        this.data = data;
    }

    private short getStride() {
        return ahbStride > 0 ? ahbStride : width;
    }

    /** panvk-launcher "EGL" present path (BuiltinXServer.start): window contents in AHardwareBuffers, sampled via EGLImage. */
    public static volatile boolean eglPresent = false;
    private static final java.util.Set<Drawable> ahbDrawables = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    /** For windows created from now on; the game loop sets it for each pass (PANPLAY_EGL_SYNC). */
    public static volatile BufferTurn.Mode ahbMode = BufferTurn.Mode.THREE;
    // All under renderLock. data is always the mapping with the newest content.
    private long[] ahbs;
    private ByteBuffer[] ahbMaps;
    private FrameFence[] ahbFences; // the last frame that samples the buffer
    private BufferTurn turn;
    private BufferTurn.Mode mode;
    private final BufferTurn.Pace pace = new BufferTurn.Pace();
    private int drawn; // the buffer of the last frame that sampled one
    private boolean fullWrite; // the last write replaced every pixel
    private int ahbSet; // counts replaceAhbs()
    private boolean drawing; // sampled by the frame that is being recorded: its fence does not exist yet
    private short ahbStride = 0;

    public int getAhbCount() {
        final long[] b = ahbs; // also read without renderLock
        return b != null ? b.length : 0;
    }

    /** Whether a write waits for the frame that samples this window. A window that waits for its other buffers gets them instead. */
    public boolean waitsForFrame() {
        return getAhbCount() == 1 && mode != BufferTurn.Mode.THREE;
    }

    public long getAhb(int index) {
        return ahbs[index];
    }

    public int getShownAhb() {
        return turn.shown();
    }

    public int getAhbSet() {
        return ahbSet;
    }

    public boolean isAhbRebind() {
        return mode == BufferTurn.Mode.TWO_REBIND;
    }

    /**
     * Window content only (the compositor samples these); a failed allocation keeps the heap buffer. THREE starts with one buffer:
     * around the window of a game lie others of its size that are drawn once, see grow().
     */
    public void attachAhb() {
        if (!eglPresent || ahbs != null || width < 64 || height < 64) return;
        BufferTurn.Mode m = ahbMode;
        long[] b = new long[m == BufferTurn.Mode.THREE ? 1 : m.buffers];
        ByteBuffer[] maps = new ByteBuffer[b.length];
        final int n = allocateAhbs(b, maps);
        if (n == 0) return;
        if (n < b.length) { // no memory for all of them: a write waits more often, with one buffer always
            m = n == 1 ? BufferTurn.Mode.FENCE : BufferTurn.Mode.TWO;
            b = java.util.Arrays.copyOf(b, n);
            maps = java.util.Arrays.copyOf(maps, n);
        }
        synchronized (renderLock) {
            mode = m;
            turn = new BufferTurn(n);
            ahbStride = ahbGetStride(b[0]);
            ahbMaps = maps;
            ahbFences = new FrameFence[n];
            data = maps[turn.write()];
            ahbs = b;
        }
        ahbDrawables.add(this);
        XLog.log("EGL window " + width + "x" + height + ": " + m + ", " + n + " buffer(s)");
    }

    /** How many of [b] and [maps] there was memory for. */
    private int allocateAhbs(long[] b, ByteBuffer[] maps) {
        int n = 0;
        while (n < b.length) {
            long buffer = ahbAllocate(width, height);
            if (buffer == 0) break;
            ByteBuffer map = ahbLock(buffer);
            if (map == null || (n > 0 && ahbGetStride(buffer) != ahbGetStride(b[0]))) { ahbRelease(buffer); break; }
            b[n] = buffer;
            maps[n++] = map.order(ByteOrder.LITTLE_ENDIAN);
        }
        return n;
    }

    /**
     * Frame generation, which reads older frames too: [count] new buffers in place of the present ones, 0: as many as at the
     * start. Null, and nothing changes: no memory, or the window is gone.
     */
    public long[] replaceAhbs(int count) {
        synchronized (renderLock) {
            if (ahbs == null) return null;
            final long[] b = new long[count > 0 ? count : mode.buffers];
            final ByteBuffer[] maps = new ByteBuffer[b.length];
            final int n = allocateAhbs(b, maps);
            if (n < b.length) {
                for (int i = 0; i < n; i++) ahbRelease(b[i]);
                return null;
            }
            final BufferTurn t = new BufferTurn(n);
            t.begin(true);
            final short stride = ahbGetStride(b[0]);
            copyArea((short)0, (short)0, (short)0, (short)0, width, height, ahbStride, stride, data, maps[t.write()]);
            freeAhbs();
            ahbs = b;
            ahbMaps = maps;
            ahbFences = new FrameFence[n];
            ahbStride = stride;
            data = maps[t.write()];
            turn = t;
            drawn = 0;
            ahbSet++;
            texture.setNeedsUpdate(true);
            return b;
        }
    }

    /** Under renderLock, before a write: the buffers that THREE is about, once the window is one of a game or the write would wait for a frame. */
    private void grow() {
        if (ahbs.length > 1 || mode != BufferTurn.Mode.THREE || (!pace.isGame(System.nanoTime()) && !drawing)) return;
        if (replaceAhbs(0) == null) mode = BufferTurn.Mode.FENCE; // no memory: it stays with one
        XLog.log("EGL window " + width + "x" + height + ": " + mode + ", now " + ahbs.length + " buffer(s)");
    }

    private void freeAhbs() {
        for (int i = 0; i < ahbs.length; i++) {
            if (ahbFences[i] != null) ahbFences[i].release();
            ahbRelease(ahbs[i]);
        }
    }

    /**
     * Under renderLock, before every change of the content: afterwards data is a buffer the GPU does not read. [full]: all
     * pixels get replaced. False when the content is gone. Call it before taking the renderLock of another drawable: it can
     * wait for the GL thread, which takes the renderLock of every window.
     */
    private boolean beginWrite(boolean full) {
        fullWrite = full;
        if (ahbs == null || mode == BufferTurn.Mode.OLD) return data != null;
        grow();
        if (ahbs.length == 1 && drawing) {
            final long end = System.nanoTime() + 100_000_000L;
            try {
                for (long left; drawing && (left = end - System.nanoTime()) > 0; ) renderLock.wait(left / 1_000_000L + 1);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (ahbs == null) return false; // released meanwhile
        }

        final int w = turn.write();
        if (ahbFences[w] != null) {
            final long t0 = System.nanoTime();
            if (!ahbFences[w].await()) XLog.log("EGL window " + width + "x" + height + ": no answer from the GPU after 100 ms, writing anyway");
            if (XTiming.on) XTiming.ahbWait(System.nanoTime() - t0);
            ahbFences[w].release();
            ahbFences[w] = null;
        }
        if (turn.begin(full)) {
            final long t0 = System.nanoTime();
            copyArea((short)0, (short)0, (short)0, (short)0, width, height, ahbStride, ahbStride, data, ahbMaps[w]);
            if (XTiming.on) XTiming.ahbCopy(System.nanoTime() - t0);
        }
        data = ahbMaps[w];
        return true;
    }

    private boolean isFull(int x, int y, int width, int height) {
        return x == 0 && y == 0 && width == this.width && height == this.height;
    }

    /** GL thread, under renderLock, before sampling new content: makes the CPU writes visible to the GPU. Returns the buffer to sample. */
    public int takeAhb() {
        final int i = turn.take();
        ByteBuffer moved = ahbSync(ahbs[i], ahbMaps[i]);
        if (moved != null) {
            moved.order(ByteOrder.LITTLE_ENDIAN);
            if (data == ahbMaps[i]) data = moved;
            ahbMaps[i] = moved;
        }
        return i;
    }

    /** Frame generation, X server thread, under renderLock: takeAhb() for a whole new frame. -1: only a part of it changed. */
    public int takeFrame() {
        return ahbs != null && fullWrite ? takeAhb() : -1;
    }

    /** GL thread, under renderLock, after the draw call. [buffer]: what it sampled, -1: the shown one. True: this frame needs a fence, see endFrame(). */
    public boolean markDrawn(int buffer) {
        if (ahbs != null) drawn = buffer < 0 ? turn.shown() : buffer;
        return drawing = ahbs != null && mode != BufferTurn.Mode.OLD;
    }

    /** GL thread, after the draws of the frame. [fence] null: the GPU has already finished it. */
    public void endFrame(FrameFence fence) {
        synchronized (renderLock) {
            drawing = false;
            if (ahbs != null) {
                final int i = drawn;
                if (ahbFences[i] != null) ahbFences[i].release();
                ahbFences[i] = fence != null ? fence.retain() : null;
            }
            renderLock.notifyAll();
        }
    }

    /** After the texture (and its EGLImage) is gone, or when the X server stops. */
    public void releaseAhb() {
        synchronized (renderLock) {
            if (ahbs == null) return;
            ahbDrawables.remove(this);
            data = null;
            freeAhbs();
            ahbs = null;
            ahbMaps = null;
            ahbFences = null;
            ahbStride = 0;
            renderLock.notifyAll();
        }
    }

    public static void releaseAllAhb() {
        for (Drawable d : ahbDrawables.toArray(new Drawable[0])) d.releaseAhb();
    }

    /** After the GL thread has ended: it may have shut down EGL, and the fences with it. */
    public static void dropFences() {
        for (Drawable d : ahbDrawables.toArray(new Drawable[0])) {
            synchronized (d.renderLock) {
                if (d.ahbs == null) continue;
                for (int i = 0; i < d.ahbFences.length; i++) {
                    if (d.ahbFences[i] != null) d.ahbFences[i].release();
                    d.ahbFences[i] = null;
                }
            }
        }
    }

    private static native long ahbAllocate(int width, int height);
    private static native short ahbGetStride(long ahb);
    private static native ByteBuffer ahbLock(long ahb);
    private static native ByteBuffer ahbSync(long ahb, ByteBuffer data);
    private static native void ahbRelease(long ahb);

    public Runnable getOnDrawListener() {
        return onDrawListener;
    }

    public void setOnDrawListener(Runnable onDrawListener) {
        this.onDrawListener = onDrawListener;
    }

    public Callback<Drawable> getOnDestroyListener() {
        return onDestroyListener;
    }

    public void setOnDestroyListener(Callback<Drawable> onDestroyListener) {
        this.onDestroyListener = onDestroyListener;
    }

    public void drawImage(short srcX, short srcY, short dstX, short dstY, short width, short height, byte depth, ByteBuffer data, short totalWidth, short totalHeight) {
        synchronized (renderLock) {
            if (this.data == null) return;
            if (depth == 1) {
                if (!beginWrite(false)) return;
                drawBitmap(width, height, data, this.data);
            }
            else if (depth == 24 || depth == 32) {
                dstX = (short)Mathf.clamp(dstX, 0, this.width-1);
                dstY = (short)Mathf.clamp(dstY, 0, this.height-1);
                if ((dstX + width) > this.width) width = (short)((this.width - dstX));
                if ((dstY + height) > this.height) height = (short)((this.height - dstY));

                if (!beginWrite(isFull(dstX, dstY, width, height))) return;
                copyArea(srcX, srcY, dstX, dstY, width, height, totalWidth, this.getStride(), data, this.data);
            }

            this.data.rewind();
            data.rewind();
            texture.setNeedsUpdate(true);
        }
        if (onDrawListener != null) onDrawListener.run();
    }

    public ByteBuffer getImage(short x, short y, short width, short height) {
        ByteBuffer dstData = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);

        x = (short)Mathf.clamp(x, 0, this.width-1);
        y = (short)Mathf.clamp(y, 0, this.height-1);
        if ((x + width) > this.width) width = (short)(this.width - x);
        if ((y + height) > this.height) height = (short)(this.height - y);

        synchronized (renderLock) {
            if (this.data == null) return dstData;
            copyArea(x, y, (short)0, (short)0, width, height, this.getStride(), width, this.data, dstData);
            this.data.rewind();
        }
        dstData.rewind();
        return dstData;
    }

    public void copyArea(short srcX, short srcY, short dstX, short dstY, short width, short height, Drawable drawable) {
        copyArea(srcX, srcY, dstX, dstY, width, height, drawable, GraphicsContext.Function.COPY);
    }

    public void copyArea(short srcX, short srcY, short dstX, short dstY, short width, short height, Drawable drawable, GraphicsContext.Function gcFunction) {
        dstX = (short)Mathf.clamp(dstX, 0, this.width-1);
        dstY = (short)Mathf.clamp(dstY, 0, this.height-1);
        if ((dstX + width) > this.width) width = (short)(this.width - dstX);
        if ((dstY + height) > this.height) height = (short)(this.height - dstY);

        final boolean copy = gcFunction == GraphicsContext.Function.COPY;
        synchronized (renderLock) {
            // Full only from another drawable: after beginWrite a copy within this one reads the new buffer.
            if (!beginWrite(copy && drawable != this && isFull(dstX, dstY, width, height))) return;
            synchronized (drawable.renderLock) {
                if (drawable.data == null) return;
                if (copy) copyArea(srcX, srcY, dstX, dstY, width, height, drawable.getStride(), this.getStride(), drawable.data, this.data);
                else copyAreaOp(srcX, srcY, dstX, dstY, width, height, drawable.getStride(), this.getStride(), drawable.data, this.data, gcFunction.ordinal());
                drawable.data.rewind();
            }
            this.data.rewind();
            texture.setNeedsUpdate(true);
        }
        if (onDrawListener != null) onDrawListener.run();
    }

    public void fillColor(int color) {
        fillRect(0, 0, width, height, color);
    }

    public void fillRect(int x, int y, int width, int height, int color) {
        x = (short)Mathf.clamp(x, 0, this.width-1);
        y = (short)Mathf.clamp(y, 0, this.height-1);
        if ((x + width) > this.width) width = (short)((this.width - x));
        if ((y + height) > this.height) height = (short)((this.height - y));

        synchronized (renderLock) {
            if (!beginWrite(isFull(x, y, width, height))) return;
            fillRect((short)x, (short)y, (short)width, (short)height, color, this.getStride(), this.data);
            this.data.rewind();
            texture.setNeedsUpdate(true);
        }
        if (onDrawListener != null) onDrawListener.run();
    }

    public void drawLines(int color, int lineWidth, short... points) {
        for (int i = 2; i < points.length; i += 2) {
            drawLine(points[i-2], points[i-1], points[i+0], points[i+1], color, (short)lineWidth);
        }
    }

    public void drawLine(int x0, int y0, int x1, int y1, int color, int lineWidth) {
        x0 = Mathf.clamp(x0, 0, width-lineWidth);
        y0 = Mathf.clamp(y0, 0, height-lineWidth);
        x1 = Mathf.clamp(x1, 0, width-lineWidth);
        y1 = Mathf.clamp(y1, 0, height-lineWidth);

        synchronized (renderLock) {
            if (!beginWrite(false)) return;
            drawLine((short)x0, (short)y0, (short)x1, (short)y1, color, (short)lineWidth, this.getStride(), this.data);
            this.data.rewind();
            texture.setNeedsUpdate(true);
        }
        if (onDrawListener != null) onDrawListener.run();
    }

    public void drawAlphaMaskedBitmap(byte foreRed, byte foreGreen, byte foreBlue, byte backRed, byte backGreen, byte backBlue, Drawable srcDrawable, Drawable maskDrawable) {
        synchronized (renderLock) {
            if (!beginWrite(false)) return;
            drawAlphaMaskedBitmap(foreRed, foreGreen, foreBlue, backRed, backGreen, backBlue, srcDrawable.data, maskDrawable.data, this.data);
            this.data.rewind();
            texture.setNeedsUpdate(true);
        }
        if (onDrawListener != null) onDrawListener.run();
    }

    private static native void drawBitmap(short width, short height, ByteBuffer srcData, ByteBuffer dstData);

    private static native void drawAlphaMaskedBitmap(byte foreRed, byte foreGreen, byte foreBlue, byte backRed, byte backGreen, byte backBlue, ByteBuffer srcData, ByteBuffer maskData, ByteBuffer dstData);

    private static native void copyArea(short srcX, short srcY, short dstX, short dstY, short width, short height, short srcStride, short dstStride, ByteBuffer srcData, ByteBuffer dstData);

    private static native void copyAreaOp(short srcX, short srcY, short dstX, short dstY, short width, short height, short srcStride, short dstStride, ByteBuffer srcData, ByteBuffer dstData, int gcFunction);

    private static native void fillRect(short x, short y, short width, short height, int color, short stride, ByteBuffer data);

    private static native void drawLine(short x0, short y0, short x1, short y1, int color, short lineWidth, short stride, ByteBuffer data);

    private static native void fromBitmap(Bitmap bitmap, ByteBuffer data);
}