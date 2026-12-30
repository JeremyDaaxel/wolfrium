package org.wolfnative.sample;

import android.graphics.Bitmap;

/** Picture names that are made, not read: <CUT/X10-20/Y5-15>file, <XYN_IMAGE/A=../R=../G=../B=..> (named arrays of 255) and
 * <XY_IMAGE/A=0/.> (numbered). Measured on 3.717:, */
final class ImageTags {
    /** What a name asks for: the part to keep ({x, y, x end, y end}, ends not included; null = all) and the image itself. */
    final int[] cut; final String image;

    private ImageTags(int[] cut, String image) { this.cut = cut; this.image = image; }

    /** Null when the name is a plain file or another tag. */
    static ImageTags parse(String name) {
        int[] cut = null; String image = name;
        if (name.startsWith("<CUT/X")) {
            int end = name.indexOf('>'), y = name.indexOf("/Y");
            if (y < 0 || end < y) return null;
            int[] h = range(name.substring(6, y)), v = range(name.substring(y + 2, end));
            if (h == null || v == null) return null;
            cut = new int[]{h[0], v[0], h[1], v[1]}; image = name.substring(end + 1);
        }
        return cut != null || arrays(image) ? new ImageTags(cut, image) : null;
    }

    static boolean arrays(String name) { return name.startsWith("<XYN_IMAGE/") || name.startsWith("<XY_IMAGE/"); }

    private static int[] range(String s) {
        int dash = s.indexOf('-', 1);
        if (dash < 0) return null;
        try { return new int[]{Integer.parseInt(s.substring(0, dash).trim()), Integer.parseInt(s.substring(dash + 1).trim())}; }
        catch (NumberFormatException e) { return null; }
    }

    private String option(String key) {
        int at = image.indexOf("/" + key + "="), end;
        if (at < 0) return null;
        at += key.length() + 2; end = at;
        while (end < image.length() && image.charAt(end) != '/' && image.charAt(end) != '>') end++;
        return image.substring(at, end);
    }

    /** The picture of the arrays as they are now; only the kept part is made. Null when an array is missing or nothing is left. */
    Bitmap make(Memory m) {
        Memory.XyArray[] c = new Memory.XyArray[4]; String[] keys = {"A", "R", "G", "B"};
        boolean named = image.startsWith("<XYN_");
        for (int i = 0; i < 4; i++) {
            String name = option(keys[i]);
            c[i] = name == null ? null : named ? m.xyNamed.get(name) : m.xyNumbered.get(Memory.toNumber(name));
            if (c[i] == null) return null;
        }
        String w = option("XSIZE"), h = option("YSIZE");
        int[] p = part(w == null ? c[0].width() : Memory.toNumber(w), h == null ? c[0].height() : Memory.toNumber(h));
        if (p == null) return null;
        int width = p[2] - p[0], height = p[3] - p[1]; int[] pixels = new int[width * height];
        // Opacity stops at 0 and 255; a colour keeps its last 8 bits (300 is 44, -5 is 251). A missing cell is 0.
        for (int y = 0, i = 0; y < height; y++) for (int x = 0; x < width; x++, i++) {
            int a = Math.max(0, Math.min(255, c[0].get(p[0] + x, p[1] + y)));
            if (a != 0) pixels[i] = a << 24 | (c[1].get(p[0] + x, p[1] + y) & 255) << 16 | (c[2].get(p[0] + x, p[1] + y) & 255) << 8 | c[3].get(p[0] + x, p[1] + y) & 255;
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    }

    /** The kept part of a file's image. */
    Bitmap of(Bitmap whole) {
        int[] p = whole == null ? null : part(whole.getWidth(), whole.getHeight());
        if (p == null) return null;
        int w = p[2] - p[0], h = p[3] - p[1]; int[] pixels = new int[w * h];
        whole.getPixels(pixels, 0, w, p[0], p[1], w, h);
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
    }

    /** The cut inside a w x h image: beyond its edge there is no picture. */
    private int[] part(int w, int h) {
        int[] p = cut == null ? new int[]{0, 0, w, h} : new int[]{Math.max(0, cut[0]), Math.max(0, cut[1]), Math.min(w, cut[2]), Math.min(h, cut[3])};
        return p[2] <= p[0] || p[3] <= p[1] || (long) (p[2] - p[0]) * (p[3] - p[1]) > 1 << 26 ? null : p;
    }
}
