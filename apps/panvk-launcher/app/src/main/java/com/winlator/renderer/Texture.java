package com.winlator.renderer;

import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLES30;

import com.winlator.xserver.Drawable;

import java.nio.ByteBuffer;

public class Texture {
    protected int textureId = 0;
    private int wrapS = GLES20.GL_CLAMP_TO_EDGE;
    private int wrapT = GLES20.GL_CLAMP_TO_EDGE;
    private int magFilter = GLES20.GL_LINEAR;
    private int minFilter = GLES20.GL_LINEAR;
    private int format = GLES11Ext.GL_BGRA;
    protected boolean needsUpdate = true;

    public void allocateTexture(short width, short height, ByteBuffer data) {
        int[] textureIds = new int[1];
        GLES20.glGenTextures(1, textureIds, 0);
        textureId = textureIds[0];

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);

        if (data != null) {
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, format, width, height, 0, format, GLES20.GL_UNSIGNED_BYTE, data);
        }

        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapS);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapT);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, magFilter);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, minFilter);

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
    }

    public int getWrapS() {
        return wrapS;
    }

    public void setWrapS(int wrapS) {
        this.wrapS = wrapS;
    }

    public int getWrapT() {
        return wrapT;
    }

    public void setWrapT(int wrapT) {
        this.wrapT = wrapT;
    }

    public int getMagFilter() {
        return magFilter;
    }

    public void setMagFilter(int magFilter) {
        this.magFilter = magFilter;
    }

    public int getMinFilter() {
        return minFilter;
    }

    public void setMinFilter(int minFilter) {
        this.minFilter = minFilter;
    }

    public int getFormat() {
        return format;
    }

    public void setFormat(int format) {
        this.format = format;
    }

    public boolean isNeedsUpdate() {
        return needsUpdate;
    }

    public void setNeedsUpdate(boolean needsUpdate) {
        this.needsUpdate = needsUpdate;
    }

    /** panvk-launcher EGL present path: one texture with an EGLImage per AHardwareBuffer of the drawable; eglFailed falls back to uploads. */
    private int[] ahbTextures;
    private long[] eglImages;
    private int ahbSet; // of the drawable, see Drawable.replaceAhbs()
    private boolean eglFailed = false;

    private boolean createAhbTextures(Drawable drawable) {
        final int count = drawable.getAhbCount();
        int[] textures = new int[count];
        long[] images = new long[count];
        boolean ok = true;
        for (int i = 0; i < count; i++) {
            allocateTexture(drawable.width, drawable.height, null);
            textures[i] = textureId;
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
            images[i] = bindAhb(drawable.getAhb(i));
            if (images[i] != 0) {
                // X11 BGRA bytes in an RGBA8 buffer.
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_SWIZZLE_R, 0x1905 /* GL_BLUE */);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES30.GL_TEXTURE_SWIZZLE_B, GLES30.GL_RED);
            }
            else ok = false;
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        }
        ahbTextures = textures;
        eglImages = images;
        ahbSet = drawable.getAhbSet();
        textureId = textures[drawable.getShownAhb()];
        return ok;
    }

    /** Frame generation: samples buffer [i] of the drawable, which can be older than the newest one. False: not possible. */
    boolean showAhb(Drawable drawable, int i) {
        if (ahbTextures != null && ahbSet != drawable.getAhbSet()) destroy();
        if (eglFailed || i >= drawable.getAhbCount()) return false;
        if (ahbTextures == null && !createAhbTextures(drawable)) {
            eglFailed = true;
            destroy();
            return false;
        }
        textureId = ahbTextures[i];
        return true;
    }

    /** Frame generation: a texture for one AHardwareBuffer with a generated frame. False: not possible. */
    boolean allocateAhb(short width, short height, long ahb) {
        allocateTexture(width, height, null);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        ahbTextures = new int[]{textureId};
        eglImages = new long[]{bindAhb(ahb)};
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        return eglImages[0] != 0;
    }

    public void updateFromDrawable(Drawable drawable) {
        ByteBuffer data = drawable.getData();
        if (data == null) return;

        if (drawable.getAhbCount() > 0 && !eglFailed) {
            if (ahbTextures != null && ahbSet != drawable.getAhbSet()) destroy();
            if (ahbTextures == null && !createAhbTextures(drawable)) {
                eglFailed = true;
                destroy();
                updateFromDrawable(drawable);
                return;
            }
            if (needsUpdate) {
                final int i = drawable.takeAhb();
                textureId = ahbTextures[i];
                if (drawable.isAhbRebind()) {
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
                    targetImage(eglImages[i]);
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
                }
            }
            needsUpdate = false;
            return;
        }

        if (!isAllocated()) {
            allocateTexture(drawable.width, drawable.height, data);
        }
        else if (needsUpdate) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, drawable.width, drawable.height, format, GLES20.GL_UNSIGNED_BYTE, data);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
            needsUpdate = false;
        }
    }

    public boolean isAllocated() {
        return textureId > 0;
    }

    public int getTextureId() {
        return textureId;
    }

    public void copyFromFramebuffer(int framebuffer, short width, short height) {
        if (!isAllocated()) allocateTexture(width, height, null);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId);
        GLES20.glCopyTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 0, 0, width, height, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
    }

    private static native long bindAhb(long ahb);
    private static native void targetImage(long image);
    private static native void destroyImage(long image);

    public void destroy() {
        if (ahbTextures != null) {
            for (long image : eglImages) if (image != 0) destroyImage(image);
            GLES20.glDeleteTextures(ahbTextures.length, ahbTextures, 0);
            ahbTextures = null;
            eglImages = null;
            textureId = 0;
        }
        if (textureId > 0) {
            int[] textureIds = new int[]{textureId};
            GLES20.glDeleteTextures(textureIds.length, textureIds, 0);
            textureId = 0;
        }
    }
}
