package com.winlator.renderer;

public class ViewTransformation {
    public int viewOffsetX;
    public int viewOffsetY;
    public int viewWidth;
    public int viewHeight;
    public float aspect;
    public float sceneScaleX;
    public float sceneScaleY;
    public float sceneOffsetX;
    public float sceneOffsetY;

    /**
     * The smallest surface for a view of [outerWidth] x [outerHeight] that shows the inner picture pixel by pixel, with the bars
     * beside it unless [stretched]. Null: the view itself is not larger.
     */
    public static int[] smallSurface(int outerWidth, int outerHeight, int innerWidth, int innerHeight, boolean stretched) {
        int width = innerWidth, height = innerHeight;
        if (!stretched) { // rounded up, or update() would shrink the picture
            if ((long)outerWidth * innerHeight > (long)outerHeight * innerWidth) width = (int)Math.ceil((double)outerWidth * innerHeight / outerHeight);
            else height = (int)Math.ceil((double)outerHeight * innerWidth / outerWidth);
        }
        return width < outerWidth && height < outerHeight ? new int[]{width, height} : null;
    }

    public void update(int outerWidth, int outerHeight, int innerWidth, int innerHeight) {
        aspect = Math.min((float)outerWidth / innerWidth, (float)outerHeight / innerHeight);
        viewWidth = (int)Math.ceil(innerWidth * aspect);
        viewHeight = (int)Math.ceil(innerHeight * aspect);
        viewOffsetX = (int)((outerWidth - innerWidth * aspect) * 0.5f);
        viewOffsetY = (int)((outerHeight - innerHeight * aspect) * 0.5f);

        sceneScaleX = (innerWidth * aspect) / outerWidth;
        sceneScaleY = (innerHeight * aspect) / outerHeight;
        sceneOffsetX = (innerWidth - innerWidth * sceneScaleX) * 0.5f;
        sceneOffsetY = (innerHeight - innerHeight * sceneScaleY) * 0.5f;
    }
}
