package com.winlator.xserver;

import android.util.SparseArray;

import com.winlator.core.Callback;
import com.winlator.renderer.GLRenderer;
import com.winlator.renderer.Texture;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

public class DrawableManager extends XResourceManager implements XResourceManager.OnResourceLifecycleListener {
    private final XServer xServer;
    private final SparseArray<Drawable> drawables = new SparseArray<>();
    /** panvk-launcher: every drawable that can hold a texture, cursor images (id 0) included. */
    private final Set<Drawable> textured = Collections.newSetFromMap(new WeakHashMap<>());

    public DrawableManager(XServer xServer) {
        this.xServer = xServer;
        xServer.pixmapManager.addOnResourceLifecycleListener(this);
    }

    public Drawable getDrawable(int id) {
        return drawables.get(id);
    }

    public Drawable createDrawable(int id, short width, short height, byte depth) {
        return createDrawable(id, width, height, xServer.pixmapManager.getVisualForDepth(depth));
    }

    public Drawable createDrawable(int id, short width, short height, Visual visual) {
        if (id != 0 && drawables.indexOfKey(id) >= 0) return null;
        Drawable drawable = new Drawable(id, width, height, visual);
        if (id != 0) drawables.put(id, drawable);
        synchronized (textured) { textured.add(drawable); }
        return drawable;
    }

    /** panvk-launcher: GL thread, new EGL context, before the first draw: texture names of the old context mean nothing here, so upload again. */
    public void resetTextures() {
        Drawable[] all;
        synchronized (textured) { all = textured.toArray(new Drawable[0]); }
        for (Drawable drawable : all) {
            synchronized (drawable.renderLock) { drawable.getTexture().destroy(); }
        }
    }

    public void removeDrawable(int id) {
        Drawable drawable = drawables.get(id);

        final Texture texture = drawable.getTexture();
        // AHB after its EGLImage texture, both on the GL thread. No renderer: the game's screen has not opened yet, so nothing is in GL.
        final GLRenderer renderer = xServer.getRenderer();
        if (texture != null && renderer != null) renderer.xServerView.queueEvent(() -> { texture.destroy(); drawable.releaseAhb(); });
        else drawable.releaseAhb();

        Callback<Drawable> onDestroyListener = drawable.getOnDestroyListener();
        if (onDestroyListener != null) onDestroyListener.call(drawable);

        drawable.setOnDrawListener(null);
        drawables.remove(id);
    }

    @Override
    public void onFreeResource(XResource resource) {
        if (resource instanceof Pixmap) removeDrawable(((Pixmap)resource).drawable.id);
    }

    public Visual getVisual() {
        return xServer.pixmapManager.visual;
    }
}
