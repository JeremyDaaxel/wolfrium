package org.wolfnative.sample;

import android.graphics.*;
import java.util.*;

/**
 * A canvas that paints nothing: it folds every drawing order into one number, so the game knows without painting whether
 * the next frame would look like the one on screen (GameView.unchanged). Two equal numbers mean the same orders with the
 * same values. What it cannot compare (a new shader, for example) gives a number never seen before, and is painted.
 * Orders the game does not use are not covered: add them here before using them in the drawing code.
 */
final class SceneProbe extends Canvas {
    private long h, never;
    private int depth;
    private boolean hardware;
    /** Bitmap whose content the caller already compares by itself (the map buffer). */
    Bitmap known;
    private final Matrix local = new Matrix();
    private final float[] nine = new float[9];

    void begin(boolean hardwareTarget) { h = 0x9E3779B97F4A7C15L; depth = 1; hardware = hardwareTarget; }
    /** Never 0: 0 means "not known" to the caller. */
    long end() { return h == 0 ? 1 : h; }
    void add(long v) { h ^= v; h *= 0xff51afd7ed558ccdL; h ^= h >>> 32; }
    void unknown() { add(++never); add(System.nanoTime()); }
    private void f(float v) { add(Float.floatToRawIntBits(v)); }
    private void f(float a, float b, float c, float d) { f(a); f(b); f(c); f(d); }
    private void id(Object o) { add(o == null ? 0 : System.identityHashCode(o) + 1L); }
    private void bitmap(Bitmap b) { id(b); if (b != null && b != known) add(b.getGenerationId()); }
    /** Letter by letter: String.hashCode is the same for "Aa" and "BB", and for many pairs of kana. */
    private void text(String s) { int n = s.length(); add(n); for (int i = 0; i < n; i++) add(s.charAt(i)); }
    private void path(Path p) { for (float v : p.approximate(.25f)) f(v); add(p.getFillType().ordinal()); }
    private void rect(RectF r) { if (r == null) add(3); else f(r.left, r.top, r.right, r.bottom); }
    private void rect(Rect r) { if (r == null) add(5); else { add(r.left); add(r.top); add(r.right); add(r.bottom); } }
    private void paint(Paint p, boolean text) {
        if (p == null) { add(7); return; }
        add(p.getColor()); add(p.getFlags()); add(p.getStyle().ordinal()); f(p.getStrokeWidth()); add(p.getStrokeCap().ordinal());
        add(p.getStrokeJoin().ordinal()); id(p.getColorFilter()); id(p.getXfermode()); id(p.getMaskFilter()); id(p.getPathEffect());
        if (android.os.Build.VERSION.SDK_INT >= 29) id(p.getBlendMode());
        Shader s = p.getShader(); id(s);
        if (s != null && s.getLocalMatrix(local)) { local.getValues(nine); for (float v : nine) f(v); }
        if (text) {
            id(p.getTypeface()); f(p.getTextSize(), p.getTextScaleX(), p.getTextSkewX(), p.getLetterSpacing());
            add(p.getTextAlign().ordinal()); add(p.getHinting());
        }
    }

    @Override public boolean isHardwareAccelerated() { return hardware; }
    @Override public int save() { add(11); return depth++; }
    @Override public int saveLayer(RectF r, Paint p) { add(12); rect(r); paint(p, false); return depth++; }
    @Override public int saveLayer(float l, float t, float r, float b, Paint p) { add(12); f(l, t, r, b); paint(p, false); return depth++; }
    @Override public int saveLayerAlpha(RectF r, int alpha) { add(13); rect(r); add(alpha); return depth++; }
    @Override public int saveLayerAlpha(float l, float t, float r, float b, int alpha) { add(13); f(l, t, r, b); add(alpha); return depth++; }
    @Override public void restore() { add(14); depth--; }
    @Override public void restoreToCount(int count) { add(15); add(count); depth = count; }
    @Override public int getSaveCount() { return depth; }
    @Override public void translate(float x, float y) { add(16); f(x); f(y); }
    @Override public void scale(float x, float y) { add(17); f(x); f(y); }
    @Override public void rotate(float d) { add(18); f(d); }
    @Override public void skew(float x, float y) { add(19); f(x); f(y); }
    @Override public void concat(Matrix m) { add(20); if (m != null) { m.getValues(nine); for (float v : nine) f(v); } }
    @Override public void setMatrix(Matrix m) { add(21); concat(m); }
    @Override public void setDrawFilter(DrawFilter d) { add(22); id(d); }
    @Override public boolean clipRect(float l, float t, float r, float b) { add(23); f(l, t, r, b); return true; }
    @Override public boolean clipRect(int l, int t, int r, int b) { return clipRect((float) l, t, r, b); }
    @Override public boolean clipRect(RectF r) { add(24); rect(r); return true; }
    @Override public boolean clipRect(Rect r) { add(24); rect(r); return true; }
    @Override public boolean clipPath(Path p) { add(25); path(p); return true; }
    @Override public boolean clipOutRect(float l, float t, float r, float b) { add(26); f(l, t, r, b); return true; }
    @Override public boolean clipOutPath(Path p) { add(27); path(p); return true; }

    @Override public void drawColor(int color) { add(30); add(color); }
    @Override public void drawColor(int color, PorterDuff.Mode mode) { add(31); add(color); add(mode.ordinal()); }
    @Override public void drawRGB(int r, int g, int b) { drawColor(Color.rgb(r, g, b)); }
    @Override public void drawARGB(int a, int r, int g, int b) { drawColor(Color.argb(a, r, g, b)); }
    @Override public void drawPaint(Paint p) { add(32); paint(p, false); }
    @Override public void drawRect(float l, float t, float r, float b, Paint p) { add(33); f(l, t, r, b); paint(p, false); }
    @Override public void drawRect(RectF r, Paint p) { add(34); rect(r); paint(p, false); }
    @Override public void drawRect(Rect r, Paint p) { add(34); rect(r); paint(p, false); }
    @Override public void drawRoundRect(RectF r, float x, float y, Paint p) { add(35); rect(r); f(x); f(y); paint(p, false); }
    @Override public void drawRoundRect(float l, float t, float r, float b, float x, float y, Paint p) { add(35); f(l, t, r, b); f(x); f(y); paint(p, false); }
    @Override public void drawCircle(float x, float y, float r, Paint p) { add(36); f(x); f(y); f(r); paint(p, false); }
    @Override public void drawOval(float l, float t, float r, float b, Paint p) { add(37); f(l, t, r, b); paint(p, false); }
    @Override public void drawOval(RectF r, Paint p) { add(37); rect(r); paint(p, false); }
    @Override public void drawLine(float a, float b, float c, float d, Paint p) { add(38); f(a, b, c, d); paint(p, false); }
    @Override public void drawLines(float[] v, Paint p) { unknown(); }
    @Override public void drawLines(float[] v, int o, int n, Paint p) { unknown(); }
    @Override public void drawPoint(float x, float y, Paint p) { add(39); f(x); f(y); paint(p, false); }
    @Override public void drawPoints(float[] v, Paint p) { unknown(); }
    @Override public void drawPoints(float[] v, int o, int n, Paint p) { unknown(); }
    @Override public void drawArc(RectF r, float a, float s, boolean c, Paint p) { unknown(); }
    @Override public void drawArc(float l, float t, float r, float b, float a, float s, boolean c, Paint p) { unknown(); }
    @Override public void drawPath(Path v, Paint p) { add(40); path(v); paint(p, false); }
    @Override public void drawPicture(Picture p) { unknown(); }
    @Override public void drawPicture(Picture p, Rect r) { unknown(); }
    @Override public void drawPicture(Picture p, RectF r) { unknown(); }
    @Override public void drawBitmap(Bitmap b, float x, float y, Paint p) { add(41); bitmap(b); f(x); f(y); paint(p, false); }
    @Override public void drawBitmap(Bitmap b, Rect s, RectF d, Paint p) { add(42); bitmap(b); rect(s); rect(d); paint(p, false); }
    @Override public void drawBitmap(Bitmap b, Rect s, Rect d, Paint p) { add(43); bitmap(b); rect(s); rect(d); paint(p, false); }
    @Override public void drawBitmap(Bitmap b, Matrix m, Paint p) { add(44); bitmap(b); concat(m); paint(p, false); }
    @Override public void drawBitmapMesh(Bitmap b, int w, int q, float[] v, int o, int[] c, int co, Paint p) { unknown(); }
    @Override public void drawVertices(VertexMode m, int n, float[] v, int vo, float[] t, int to, int[] c, int co, short[] i, int io, int ic, Paint p) {
        add(45); add(m.ordinal()); for (int k = 0; k < n; k++) { f(v[vo + k]); if (t != null) f(t[to + k]); }
        if (c != null) unknown();
        add(i == null ? 0 : ic); paint(p, false);
    }
    @Override public void drawText(String s, float x, float y, Paint p) { add(46); text(s); f(x); f(y); paint(p, true); }
    @Override public void drawText(String s, int a, int b, float x, float y, Paint p) { drawText(s.substring(a, b), x, y, p); }
    @Override public void drawText(CharSequence s, int a, int b, float x, float y, Paint p) { drawText(s.subSequence(a, b).toString(), x, y, p); }
    @Override public void drawText(char[] s, int a, int n, float x, float y, Paint p) { drawText(new String(s, a, n), x, y, p); }
    @Override public void drawTextRun(CharSequence s, int a, int b, int ca, int cb, float x, float y, boolean r, Paint p) { unknown(); }
    @Override public void drawTextRun(char[] s, int a, int n, int ca, int cn, float x, float y, boolean r, Paint p) { unknown(); }
    @Override public void drawTextOnPath(String s, Path v, float x, float y, Paint p) { unknown(); }

    /** Colour filters and transfer modes hold no state: one object per value lets two frames compare equal. */
    static final PorterDuffXfermode ADD = new PorterDuffXfermode(PorterDuff.Mode.ADD), DARKEN = new PorterDuffXfermode(PorterDuff.Mode.DARKEN),
        MULTIPLY = new PorterDuffXfermode(PorterDuff.Mode.MULTIPLY);
    private static final Map<List<Float>, ColorMatrixColorFilter> FILTERS = new LinkedHashMap<List<Float>, ColorMatrixColorFilter>(64, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<List<Float>, ColorMatrixColorFilter> e) { return size() > 64; }
    };
    static synchronized ColorMatrixColorFilter filter(ColorMatrix m) {
        List<Float> key = new ArrayList<>(20); for (float v : m.getArray()) key.add(v);
        ColorMatrixColorFilter f = FILTERS.get(key);
        if (f == null) FILTERS.put(key, f = new ColorMatrixColorFilter(m));
        return f;
    }
}
