package org.wolfnative.sample;

import android.graphics.*;

/**
 * The screen mask of command 290 with target 3 (WOLF 3): what of a masked picture, character or map is seen. It has the
 * pixels of the player's own surface (640x480 for a 320x240 game) and two tones only. Measured on 3.69 with
 *, group mask: only pure black (0,0,0) counts as black, whatever its transparency.
 */
final class ScreenMask {
    private boolean[] seen;
    private int width, height, revision;
    private float unit = 1;
    private Path shape;
    /** The map is masked (types 9 and 10); type 0 leaves it as it is, and the characters too. */
    boolean map;

    void size(int screenWidth, int screenHeight) {
        int factor = screenWidth == 320 && screenHeight == 240 ? 2 : 1;
        if (seen != null && width == screenWidth * factor && height == screenHeight * factor) return;
        width = screenWidth * factor; height = screenHeight * factor; unit = factor;
        seen = new boolean[width * height]; // nothing is seen until something says so
        shape = null;
    }

    void clear() { seen = null; shape = null; map = false; revision++; }

    /** For a save: the map flag and the lengths of the runs, hidden first; null without a mask. */
    org.json.JSONArray save() {
        if (seen == null) return null;
        org.json.JSONArray out = new org.json.JSONArray().put(map ? 1 : 0).put(width).put(height);
        boolean now = false; int run = 0;
        for (boolean v : seen) { if (v == now) run++; else { out.put(run); now = v; run = 1; } }
        return out.put(run);
    }
    void load(org.json.JSONArray a) {
        clear();
        if (a == null || a.optInt(1) != width || a.optInt(2) != height || width == 0) return;
        map = a.optInt(0) == 1; seen = new boolean[width * height];
        for (int i = 3, at = 0; i < a.length(); i++) { int end = Math.min(seen.length, at + a.optInt(i)); if (i % 2 == 0) java.util.Arrays.fill(seen, at, end, true); at = end; }
    }

    void fill(boolean visible) { java.util.Arrays.fill(seen, visible); shape = null; revision++; }

    /** Type 5 (shows): the black of the image becomes visible. Type 6: all that is not black is hidden. The rest stays. */
    void image(Bitmap b, int x, int y, boolean centred, boolean shows) {
        int w = b.getWidth(), h = b.getHeight(), left = (int) (x * unit) - (centred ? w / 2 : 0), top = (int) (y * unit) - (centred ? h / 2 : 0);
        int[] row = new int[w];
        for (int r = Math.max(0, -top); r < h && top + r < height; r++) {
            b.getPixels(row, 0, w, 0, r, w, 1);
            for (int q = Math.max(0, -left); q < w && left + q < width; q++) {
                boolean black = (row[q] & 0xffffff) == 0;
                if (black == shows) seen[(top + r) * width + left + q] = shows;
            }
        }
        shape = null; revision++;
    }

    boolean at(int x, int y) { return seen != null && x >= 0 && y >= 0 && x < width && y < height && seen[y * width + x]; }

    /** Limits what follows to the visible part; the canvas is in game pixels from the screen's corner. */
    void clip(Canvas c) {
        if (seen == null) { c.clipRect(0f, 0f, 0f, 0f); return; }
        if (shape == null) {
            shape = new Path();
            int[] open = new int[width + 1]; // first row of the run that starts at this column, by its end
            int[] end = new int[width];
            for (int y = 0; y <= height; y++) for (int x = 0; x < width; ) {
                int stop = x;
                if (y < height && seen[y * width + x]) while (stop < width && seen[y * width + stop]) stop++;
                if (end[x] != stop && end[x] > x) { shape.addRect(x / unit, open[x] / unit, end[x] / unit, y / unit, Path.Direction.CW); end[x] = 0; }
                if (stop > x) {
                    if (end[x] == 0) { open[x] = y; end[x] = stop; }
                    for (int q = x + 1; q < stop; q++) if (end[q] > q) { shape.addRect(q / unit, open[q] / unit, end[q] / unit, y / unit, Path.Direction.CW); end[q] = 0; }
                    x = stop;
                } else { end[x] = 0; x++; }
            }
        }
        if (c instanceof SceneProbe) { ((SceneProbe) c).add(revision); return; }
        c.clipPath(shape);
    }
}
