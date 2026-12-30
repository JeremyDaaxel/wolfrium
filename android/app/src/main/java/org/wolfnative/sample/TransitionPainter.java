package org.wolfnative.sample;

import android.graphics.*;

/** Android compositor shared by the player, screen captures and the device probe. */
final class TransitionPainter {
    // Premultiply to RGBA8888 before blending. A flat Paint rounded down in
    // 26 PC flash samples on SDK 34. Reuse the texel across frames.
    private static final ThreadLocal<Bitmap> flashTile = new ThreadLocal<>();
    static void flash(Canvas c, ScreenTone tone, long frame, int width, int height) {
        int alpha = tone.flashOpacity(frame);
        if (alpha == 0) return;
        Paint paint = new Paint();
        Bitmap tile = flashTile.get();
        if (tile==null) {
            tile=Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888);
            flashTile.set(tile);
        }
        tile.setPixel(0,0,Color.argb(alpha, Math.round(tone.flashColor(0)),
                Math.round(tone.flashColor(1)), Math.round(tone.flashColor(2))));
        paint.setShader(new BitmapShader(tile,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP));
        c.drawRect(0, 0, width, height, paint);
    }

    /**
     * Frozen screen over the live one. Regular fade: uniform opacity. Graphic: the frozen screen stays where the
     * grayscale value is above the progress threshold (darker pixels reveal first), with a 64-level soft edge
     * (2.22 FUN_004c28d0: DxLib DrawBlendGraph, border 255 - left * 255 / frames, range 0x40).
     */
    static void drawFrozen(Canvas c, Bitmap frozenScreen, Bitmap transitionMask, int opacity, boolean black,
                           int width, int height, float offsetX, float offsetY, float scale, float scaleY) {
        if (transitionMask == null) {
            if (black) c.drawColor(Color.argb(opacity, 0, 0, 0));
            else {
                // Paint.setAlpha differed by one level on the Honor. Apply the PC
                // byte to the source alpha before blending instead.
                Paint p = new Paint();
                ColorMatrix alpha = new ColorMatrix();
                alpha.setScale(1, 1, 1, opacity / 255f);
                p.setColorFilter(new ColorMatrixColorFilter(alpha));
                c.drawBitmap(frozenScreen, 0, 0, p);
            }
            return;
        }
        RectF screen = new RectF(offsetX, offsetY, offsetX + width * scale, offsetY + height * scaleY);
        int save = c.save();
        c.clipRect(screen);
        c.saveLayer(screen, null);
        if (black) c.drawColor(Color.BLACK);
        else c.drawBitmap(frozenScreen, 0, 0, null);
        // One texel per PC output pixel. Smaller masks keep their last row/column.
        BitmapShader shader = new BitmapShader(transitionMask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        int factor = ScreenTransition.maskScale(width, height);
        Matrix matrix = new Matrix();
        matrix.setScale(scale / factor, scaleY / factor);
        matrix.postTranslate(offsetX, offsetY);
        shader.setLocalMatrix(matrix);
        float threshold = ScreenTransition.maskThreshold(opacity), k = ScreenTransition.MASK_GAIN;
        Paint m = new Paint(0);
        m.setShader(shader);
        m.setFilterBitmap(false);
        m.setColorFilter(new ColorMatrixColorFilter(new float[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, k, 0, 0, 0, -threshold * k}));
        m.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        c.drawRect(screen, m);
        c.restoreToCount(save);
    }
}
