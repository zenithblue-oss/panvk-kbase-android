package com.winlator.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.opengl.GLSurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.winlator.renderer.GLRenderer;
import com.winlator.renderer.ViewTransformation;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

@SuppressLint("ViewConstructor")
public class XServerView extends GLSurfaceView {
    private final GLRenderer renderer;
    private final XServer xServer;
    private boolean small;

    public XServerView(Context context, XServer xServer) {
        super(context);
        this.xServer = xServer;
        setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setEGLContextClientVersion(3);
        setEGLConfigChooser(8, 8, 8, 8, 0, 0);
        setPreserveEGLContextOnPause(true);
        // panvk-launcher: the renderer registers its listeners at once, but they need the GL thread that setRenderer() creates.
        try (XLock lock = lockListeners()) {
            renderer = new GLRenderer(this, xServer) {
                // panvk-launcher: the drawables outlive this view (activity recreated while the game runs), their textures do not.
                @Override
                public void onSurfaceCreated(GL10 gl, EGLConfig config) {
                    xServer.drawableManager.resetTextures();
                    super.onSurfaceCreated(gl, config);
                }
            };
            setRenderer(renderer);
        }
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    public GLRenderer getRenderer() {
        return renderer;
    }

    /** panvk-launcher: the surface gets the size of the X screen and the system scales it to the view: smaller buffers. */
    public void setSmall(boolean small) {
        this.small = small;
    }

    /** panvk-launcher: see GLRenderer.setFullscreen(). */
    public void setFullscreen(boolean fullscreen) {
        renderer.setFullscreen(fullscreen);
        if (getWidth() > 0) sizeSurface(getWidth(), getHeight());
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        sizeSurface(w, h);
    }

    private void sizeSurface(int w, int h) {
        if (!small) return;
        final int[] size = ViewTransformation.smallSurface(w, h, xServer.screenInfo.width, xServer.screenInfo.height, renderer.isFullscreen());
        if (size != null) getHolder().setFixedSize(size[0], size[1]);
        else getHolder().setSizeFromLayout();
    }

    /** panvk-launcher: whoever calls the window and pointer listeners holds one of these two locks. */
    private XLock lockListeners() {
        return xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER);
    }

    @Override
    public void onPause() {
        renderer.setPaused(true);
        super.onPause();
    }

    @Override
    public void onResume() {
        super.onResume();
        renderer.setPaused(false);
    }

    /** panvk-launcher: a recreated activity adds its own renderer. */
    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow(); // the GL thread has ended
        renderer.endFrameGen();
        com.winlator.xserver.Drawable.dropFences();
        try (XLock lock = lockListeners()) {
            xServer.windowManager.removeOnWindowModificationListener(renderer);
            xServer.pointer.removeOnPointerMotionListener(renderer);
        }
    }
}
