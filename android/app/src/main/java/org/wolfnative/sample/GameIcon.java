package org.wolfnative.sample;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * The icon of a Windows program (Game.exe): the largest image of its first icon group, as a one-image .ico file
 * (Android's BitmapFactory decodes .ico, with PNG or BMP images inside). PE layout: Microsoft PE/COFF specification,
 * resource section (types 14 RT_GROUP_ICON and 3 RT_ICON).
 */
public final class GameIcon {
    private GameIcon() {}

    private static final int RT_ICON = 3, RT_GROUP_ICON = 14, LIMIT = 96 << 20;

    /**
     * SHA-256 of the image data of WOLF RPG Editor's own icons (the red wolf of the free players 2.x/3.x, and the Pro
     * one with a "P"), measured on the 22 test games' programs: a game that kept it has no icon of its own.
     */
    private static final java.util.Set<String> EDITOR_ICONS = new java.util.HashSet<>(java.util.Arrays.asList(
        "230b5810cac3cd9110109976a660f0ec0e4794c9a106acaf1eec518cd35620cb",
        "d848109a0f19a2776835ec500bbdde0a6f1b2ba373b9de54018e8a371cf2854e"));

    /** The game's own icon: as {@link #fromExe(byte[])}, but null when it is WOLF RPG Editor's default icon. */
    public static byte[] custom(InputStream in) throws IOException {
        byte[] ico = fromExe(in);
        if (ico == null) return null;
        try {
            byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(java.util.Arrays.copyOfRange(ico, 22, ico.length));
            StringBuilder s = new StringBuilder();
            for (byte x : h) s.append(String.format(java.util.Locale.ROOT, "%02x", x));
            return EDITOR_ICONS.contains(s.toString()) ? null : ico;
        } catch (java.security.NoSuchAlgorithmException e) { return ico; }
    }

    /** Reads the program (up to 96 MB) and returns its icon as .ico bytes, or null. */
    public static byte[] fromExe(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) { buf.write(b, 0, n); if (buf.size() > LIMIT) return null; }
        return fromExe(buf.toByteArray());
    }

    public static byte[] fromExe(byte[] pe) {
        try {
            if (pe.length < 0x40 || pe[0] != 'M' || pe[1] != 'Z') return null;
            int h = i32(pe, 0x3C);
            if (i32(pe, h) != 0x00004550) return null; // "PE\0\0"
            int sections = u16(pe, h + 6), optSize = u16(pe, h + 20), opt = h + 24;
            int magic = u16(pe, opt);
            int dirs = opt + (magic == 0x20B ? 112 : 96);
            int resRva = i32(pe, dirs + 2 * 8);
            if (resRva == 0) return null;
            int table = opt + optSize;
            int[][] sec = new int[sections][];
            for (int i = 0; i < sections; i++) {
                int s = table + i * 40;
                sec[i] = new int[]{i32(pe, s + 12), Math.max(i32(pe, s + 8), i32(pe, s + 16)), i32(pe, s + 20)};
            }
            int root = offset(sec, resRva);
            if (root < 0) return null;
            Res res = new Res(pe, root, sec);
            int[] group = res.first(RT_GROUP_ICON);
            if (group == null) return null;
            // Sizes come from each image itself: some programs' group entries do not match their images (Aika's says
            // 32x32 32-bit for a 24x24 8-bit image).
            int g = group[0], count = u16(pe, g + 4);
            int[] best = null; long bestScore = -1;
            for (int i = 0; i < count; i++) {
                int[] image = res.find(RT_ICON, u16(pe, g + 6 + i * 14 + 12));
                int[] dims = image == null ? null : dims(pe, image[0], image[1]);
                if (dims == null) continue;
                long score = (long) dims[0] * dims[1] * 64 + dims[2];
                if (score > bestScore) { bestScore = score; best = new int[]{image[0], image[1], dims[0], dims[1], dims[2]}; }
            }
            if (best == null) return null;
            ByteArrayOutputStream ico = new ByteArrayOutputStream();
            ico.write(new byte[]{0, 0, 1, 0, 1, 0}, 0, 6);
            ico.write(best[2] >= 256 ? 0 : best[2]);
            ico.write(best[3] >= 256 ? 0 : best[3]);
            ico.write(best[4] < 8 ? 1 << best[4] : 0);    // palette size
            ico.write(0);
            ico.write(1); ico.write(0);                   // planes
            ico.write(best[4]); ico.write(0);             // bit count
            le32(ico, best[1]);                           // bytes in resource
            le32(ico, 22);                                // image offset
            ico.write(pe, best[0], best[1]);
            return ico.toByteArray();
        } catch (RuntimeException e) { return null; } // a malformed program has no usable icon
    }

    /** Resource directory walker: type → name/id → language → data entry. */
    private static final class Res {
        final byte[] pe; final int root; final int[][] sec;
        Res(byte[] pe, int root, int[][] sec) { this.pe = pe; this.root = root; this.sec = sec; }

        int[] first(int type) { return find(type, -1); }

        /** {file offset, size} of the resource of this type with this id (-1: the first one), first language. */
        int[] find(int type, int id) {
            int types = sub(root, type);
            if (types < 0) return null;
            int names = id < 0 ? firstChild(types) : sub(types, id);
            if (names < 0) return null;
            int lang = firstChild(names);
            if (lang < 0 || (lang & 0x80000000) != 0) return null;
            int data = root + lang;
            int off = offset(sec, i32(pe, data)), size = i32(pe, data + 4);
            return off < 0 || size <= 0 || off + size > pe.length ? null : new int[]{off, size};
        }

        /** Directory offset (relative) of the child with this id, as a directory; -1 when absent. */
        private int sub(int dir, int id) {
            int named = u16(pe, dir + 12), ids = u16(pe, dir + 14);
            for (int i = named; i < named + ids; i++) {
                int e = dir + 16 + i * 8;
                if (i32(pe, e) == id) { int t = i32(pe, e + 4); return (t & 0x80000000) != 0 ? root + (t & 0x7FFFFFFF) : -1; }
            }
            return -1;
        }

        /** First child: a directory's absolute offset, or a data entry's relative offset (bit 31 clear). */
        private int firstChild(int dir) {
            int total = u16(pe, dir + 12) + u16(pe, dir + 14);
            if (total == 0) return -1;
            int t = i32(pe, dir + 16 + 4);
            if ((t & 0x80000000) != 0) return root + (t & 0x7FFFFFFF);
            return t;
        }
    }

    /** {width, height, bits} of an icon image: PNG (IHDR) or BMP (BITMAPINFOHEADER, height doubled for the mask). */
    static int[] dims(byte[] d, int o, int size) {
        if (size >= 33 && (d[o] & 0xFF) == 0x89 && d[o + 1] == 'P' && d[o + 2] == 'N' && d[o + 3] == 'G')
            return new int[]{be32(d, o + 16), be32(d, o + 20), 32};
        if (size >= 40 && i32(d, o) == 40) {
            int w = i32(d, o + 4), h = Math.abs(i32(d, o + 8)) / 2, bits = u16(d, o + 14);
            return w > 0 && h > 0 && w <= 1024 && h <= 1024 ? new int[]{w, h, bits} : null;
        }
        return null;
    }

    private static int be32(byte[] d, int o) { return (d[o] & 0xFF) << 24 | (d[o + 1] & 0xFF) << 16 | (d[o + 2] & 0xFF) << 8 | (d[o + 3] & 0xFF); }

    private static int offset(int[][] sec, int rva) {
        for (int[] s : sec) if (rva >= s[0] && rva < s[0] + s[1]) return rva - s[0] + s[2];
        return -1;
    }

    private static int u16(byte[] d, int o) { return (d[o] & 0xFF) | (d[o + 1] & 0xFF) << 8; }
    private static int i32(byte[] d, int o) { return u16(d, o) | u16(d, o + 2) << 16; }
    private static void le32(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); o.write(v >> 16); o.write(v >> 24); }
}
