package org.wolfnative.library;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.view.View;

/** The border of a favourite's picture: the colours of Wolfrium's fox going round it. It stays still if the phone has animations off. */
final class FavoriteBorder extends View {
    private static final int[] FOX = {0xFFFF7800, 0xFFFF5F00, 0xFFFF4A26, 0xFFFF4D5A, 0xFFFF6A90, 0xFFFF4D5A, 0xFFFF4A26, 0xFFFF7800};
    private static final long TURN = 4000, STEP = 33; // ms: one turn, and between frames
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix turned = new Matrix();
    private final float radius, width;
    private boolean moving;
    private final Runnable tick = new Runnable() {
        @Override public void run() { if (!moving) return; invalidate(); postDelayed(this, STEP); }
    };

    FavoriteBorder(Context c, float radius, float width) {
        super(c);
        this.radius = radius; this.width = width;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (android.os.Build.VERSION.SDK_INT >= 29) setForceDarkAllowed(false);
    }

    private void move(boolean on) {
        on &= ValueAnimator.areAnimatorsEnabled();
        if (on == moving) return;
        moving = on;
        removeCallbacks(tick);
        if (on) postDelayed(tick, STEP);
    }
    @Override protected void onWindowVisibilityChanged(int visibility) { super.onWindowVisibilityChanged(visibility); move(visibility == VISIBLE); }
    @Override protected void onDetachedFromWindow() { move(false); super.onDetachedFromWindow(); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { paint.setShader(new SweepGradient(w / 2f, h / 2f, FOX, null)); }

    @Override protected void onDraw(Canvas c) {
        if (paint.getShader() == null) return;
        turned.setRotate(moving ? SystemClock.uptimeMillis() % TURN * 360f / TURN : 0, getWidth() / 2f, getHeight() / 2f);
        paint.getShader().setLocalMatrix(turned);
        float in = width / 2, r = radius - in;
        c.drawRoundRect(in, in, getWidth() - in, getHeight() - in, r, r, paint);
    }
}
