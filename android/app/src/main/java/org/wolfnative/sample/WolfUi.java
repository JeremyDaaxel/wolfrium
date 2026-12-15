package org.wolfnative.sample;

import android.graphics.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Engine-skinned UI drawing: 9-slice window and cursor, animated pause icon and text with \c[n] colours.
 * Skin files and colours come from SysDataBase (type 10: pause icon, window, cursor; type 12: text colours).
 */
final class WolfUi {
    /** Layout factor relative to 320×240 and the resulting font and line sizes. */
    float k = 1;
    int font = 12, line = 16;

    Bitmap window, cursor, pause;
    /** Icon lookup for \i[n] (BasicData/iconNNN.png). */
    java.util.function.IntFunction<Bitmap> icons;
    int pauseFrames = 1;
    int[] colors = {Color.WHITE};
    final Paint paint = new Paint();
    final Typeface[] fonts = new Typeface[4];
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    WolfUi() {
        paint.setAntiAlias(true);
        paint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        setScreen(240);
    }

    /** Base font size set by the game (system variable 8) with the engine's line spacing. */
    void setFont(int px, int lineSpacing) {
        if (px <= 0) return;
        font = px;
        line = px + Math.max(0, lineSpacing);
        paint.setTextSize(font);
    }

    /** 12 px text at 240 lines; larger screens grow a little slower than the resolution, as WOLF fonts do. */
    void setScreen(int screenHeight) {
        k = Math.max(1, screenHeight / 240f);
        font = k <= 1 ? 12 : Math.round(12 * k * 0.8f);
        line = Math.round(font * 4 / 3f);
        paint.setTextSize(font);
    }

    /** Draws a 9-slice skin; the border is a third of the skin size (WindowBase 18 px → 6 px slices). */
    void nineSlice(Canvas c, Bitmap b, float x, float y, float w, float h, int alpha) { nineSlice(c, b, x, y, w, h, alpha, null); }

    void nineSlice(Canvas c, Bitmap b, float x, float y, float w, float h, int alpha, PorterDuff.Mode mode) {
        Paint p = new Paint();
        p.setAlpha(alpha);
        if (mode != null && b != null) p.setXfermode(new PorterDuffXfermode(mode));
        nineSlice(c, b, x, y, w, h, p);
    }

    /** Nine-slice with a prepared paint: a picture's blend mode, opacity and colour filter (290 flash and blink). */
    void nineSlice(Canvas c, Bitmap b, float x, float y, float w, float h, Paint p) {
        if (b == null) {
            p.setColor(Color.argb(p.getAlpha() * 220 / 255, 16, 24, 60));
            c.drawRect(x, y, x + w, y + h, p);
            return;
        }
        int bw = b.getWidth(), bh = b.getHeight(), sx = bw / 3, sy = bh / 3;
        float[] dx = {x, x + sx, x + w - sx, x + w};
        float[] dy = {y, y + sy, y + h - sy, y + h};
        int[] ux = {0, sx, bw - sx, bw};
        int[] uy = {0, sy, bh - sy, bh};
        for (int j = 0; j < 3; j++)
            for (int i = 0; i < 3; i++) {
                if (dx[i + 1] <= dx[i] || dy[j + 1] <= dy[j]) continue;
                src.set(ux[i], uy[j], ux[i + 1], uy[j + 1]);
                dst.set(dx[i], dy[j], dx[i + 1], dy[j + 1]);
                c.drawBitmap(b, src, dst, p);
            }
    }

    void window(Canvas c, float x, float y, float w, float h) { nineSlice(c, window, x, y, w, h, 255); }

    void cursor(Canvas c, float x, float y, float w, float h, long clock) {
        int alpha = 150 + (int) (105 * Math.abs(Math.sin(clock / 400.0)));
        if (cursor == null) {
            Paint p = new Paint(); p.setColor(Color.argb(alpha / 2, 255, 255, 255));
            c.drawRect(x, y, x + w, y + h, p);
            return;
        }
        // Additive, like the PC player: CursorBase's dark centre lightens the window a little, its light rim glows.
        nineSlice(c, cursor, x, y, w, h, alpha, PorterDuff.Mode.ADD);
    }

    void pauseIcon(Canvas c, float cx, float bottom, long clock) {
        if (pause == null) return;
        int fh = pause.getHeight() / Math.max(1, pauseFrames), frame = (int) (clock / 100) % Math.max(1, pauseFrames);
        src.set(0, frame * fh, pause.getWidth(), frame * fh + fh);
        dst.set(cx - pause.getWidth() / 2f, bottom - fh, cx + pause.getWidth() / 2f, bottom);
        c.drawBitmap(pause, src, dst, null);
    }

    /** Removes engine control codes for measuring. */
    static String plain(String text) {
        return CODE_ANY.matcher(text.replace("<C>", "").replace("<L>", "").replace("<R>", "")).replaceAll("");
    }

    /** Bracketed codes such as \c[n], \-[n], \ax[n]; then \A+ / \A- and single-character codes (\E, \., \!, \^). */
    static final java.util.regex.Pattern CODE = java.util.regex.Pattern.compile("\\\\([A-Za-z]+|-)\\[([^\\]]*)\\]");
    static final java.util.regex.Pattern CODE_ANY = java.util.regex.Pattern.compile("\\\\([A-Za-z]+|-)\\[[^\\]]*\\]|\\\\A[+-]|\\\\.");

    float width(String text) { return text(null, text, 0, 0, new int[]{0}, 255); }

    /** Word wrap keeping control codes; explicit newlines are preserved. */
    List<String> wrap(String text, float maxWidth) {
        ArrayList<String> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            if (width(line) <= maxWidth) { lines.add(line); continue; }
            StringBuilder current = new StringBuilder();
            for (String word : line.split(" ", -1)) {
                String candidate = current.length() == 0 ? word : current + " " + word;
                if (width(candidate) > maxWidth && current.length() > 0) { lines.add(current.toString()); current = new StringBuilder(word); }
                else { current.setLength(0); current.append(candidate); }
            }
            lines.add(current.toString());
        }
        return lines;
    }

    /**
     * Draws one line with a 1 px shadow, applying \c[n]. color[0] carries the active colour between lines.
     * Returns the drawn width.
     */
    float text(Canvas c, String line, float x, float baseline, int[] color, int alpha) {
        Typeface base = paint.getTypeface();
        float size = paint.getTextSize();
        try { return drawLine(c, line, x, baseline, color, alpha, base); }
        finally { paint.setTypeface(base); paint.setTextSize(size); }
    }

    private float drawLine(Canvas c, String line, float x, float baseline, int[] color, int alpha, Typeface base) {
        float cx = x;
        StringBuilder run = new StringBuilder();
        java.util.regex.Matcher cm = null;
        int i = 0;
        while (i < line.length()) {
            char ch = line.charAt(i);
            if (ch == '\\' && i + 1 < line.length()) {
                if (cm == null) cm = CODE.matcher(line);
                cm.region(i, line.length());
                if (cm.lookingAt()) {
                    cx = flush(c, run, cx, baseline, color[0], alpha);
                    String code = cm.group(1);
                    int n = -1, close = cm.end() - 1, j = cm.start(2) - 1;
                    try { n = Integer.parseInt(cm.group(2).trim()); } catch (NumberFormatException ignored) {}
                    if (code.equals("c") && n >= 0) color[0] = n < colors.length ? n : 0;
                    else if (code.equals("f") && n > 0) paint.setTextSize(n);
                    else if (code.equalsIgnoreCase("font") && n >= 0 && n < fonts.length) {
                        if (n == 0 || fonts[n] != null) paint.setTypeface(n == 0 ? base : fonts[n]);
                    }
                    else if (code.equals("i") && n >= 0 && icons != null) {
                        Bitmap icon = icons.apply(n);
                        if (icon != null) {
                            float size = paint.getTextSize() * 1.1f;
                            dst.set(cx, baseline - size * 0.85f, cx + size, baseline + size * 0.15f);
                            Paint p = new Paint(); p.setAlpha(alpha);
                            if (c != null) c.drawBitmap(icon, null, dst, p);
                            cx += size + 1;
                        }
                    } else if (code.equals("r")) {
                        String ruby = line.substring(j + 1, close);
                        int comma = ruby.indexOf(',');
                        run.append(comma >= 0 ? ruby.substring(0, comma) : ruby);
                    }
                    i = close + 1;
                } else if (line.charAt(i + 1) == 'A' && i + 2 < line.length() && (line.charAt(i + 2) == '+' || line.charAt(i + 2) == '-')) i += 3;
                else i += 2;
                continue;
            }
            if (ch == '<' && (line.startsWith("<C>", i) || line.startsWith("<L>", i) || line.startsWith("<R>", i))) { i += 3; continue; }
            run.append(ch);
            i++;
        }
        cx = flush(c, run, cx, baseline, color[0], alpha);
        return cx - x;
    }

    /**
     * Symbols that have an emoji form (U+2190-2BFF arrows, shapes, ♥ ♪ ☆ ✨ ..., U+3030/303D/3297/3299) get U+FE0E, the
     * text presentation selector: the PC player draws every character as a one-colour DxLib glyph in the text colour,
     * but Android fell back to the colour emoji font when the game font lacks the symbol (Chamber's "\\f[10]♥♥♥" hearts
     * came out as red emoji, Retrom draws them white like the PC).
     */
    static String plainGlyphs(String text) {
        StringBuilder b = null;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            boolean symbol = (ch >= 0x2190 && ch <= 0x2BFF) || ch == 0x3030 || ch == 0x303D || ch == 0x3297 || ch == 0x3299
                || ch == 0x203C || ch == 0x2049 || ch == 0x2122 || ch == 0x2139;
            boolean selected = i + 1 < text.length() && (text.charAt(i + 1) == '\uFE0E' || text.charAt(i + 1) == '\uFE0F');
            if (symbol && !selected) {
                if (b == null) b = new StringBuilder(text.length() + 4).append(text, 0, i);
                b.append(ch).append('\uFE0E');
            } else if (b != null) b.append(ch);
        }
        return b == null ? text : b.toString();
    }

    private float flush(Canvas c, StringBuilder run, float x, float baseline, int colorIndex, int alpha) {
        if (run.length() == 0) return x;
        String s = plainGlyphs(run.toString());
        run.setLength(0);
        if (c == null) return x + paint.measureText(s);
        paint.setColor(Color.argb(alpha * 200 / 255, 0, 0, 0));
        c.drawText(s, x + 1, baseline + 1, paint);
        int rgb = colors[Math.max(0, Math.min(colors.length - 1, colorIndex))];
        paint.setColor(Color.argb(alpha, Color.red(rgb), Color.green(rgb), Color.blue(rgb)));
        c.drawText(s, x, baseline, paint);
        return x + paint.measureText(s);
    }
}
