package org.wolfnative.library;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/**
 * A game handed out as one .exe. Two kinds are read: programs made with Enigma Virtual Box, which carry their files in a
 * table after "EVB\0" (new and old layout, stored or compressed with aPLib), and self-extracting .7z, .rar and .zip.
 * The program is never run. The layout of the table is the one described by evbunpack (Apache 2.0).
 */
final class SingleExe {
    private SingleExe() { }

    static final class Entry {
        final String path; final long offset, stored, size;
        Entry(String path, long offset, long stored, long size) { this.path = path; this.offset = offset; this.stored = stored; this.size = size; }
    }
    /** The files of a box and where it begins: before it is the program itself. */
    static final class Box {
        final long start; final List<Entry> files;
        Box(long start, List<Entry> files) { this.start = start; this.files = files; }
    }
    private static final int FILE = 2, FOLDER = 3, LIMIT = 200_000;
    /** Folders of the box: the one of the program, and the ones that belong to Windows. */
    private static final String OWN = "%DEFAULT FOLDER%";

    // ---------------------------------------------------------------- the program

    /** {name as 8 bytes, offset, size} of the sections; null: not a Windows program. */
    private static List<Object[]> sections(FileChannel ch) throws IOException {
        if (ch.size() < 256) return null;
        ByteBuffer h = read(ch, 0, (int) Math.min(ch.size(), 1 << 16));
        if (h.getShort(0) != 0x5a4d) return null;
        int pe = h.getInt(60);
        if (pe < 0 || pe > h.limit() - 24 || h.getInt(pe) != 0x4550) return null;
        int n = h.getShort(pe + 6) & 0xffff, at = pe + 24 + (h.getShort(pe + 20) & 0xffff);
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < n && at + 40 <= h.limit(); i++, at += 40) {
            StringBuilder name = new StringBuilder();
            for (int k = 0; k < 8 && h.get(at + k) != 0; k++) name.append((char) (h.get(at + k) & 255));
            out.add(new Object[]{name.toString(), h.getInt(at + 20) & 0xffffffffL, h.getInt(at + 16) & 0xffffffffL});
        }
        return out;
    }

    private static ByteBuffer read(FileChannel ch, long at, int n) throws IOException {
        if (at < 0 || n < 0 || at + n > ch.size()) throw new EOFException();
        ByteBuffer b = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
        while (b.hasRemaining()) if (ch.read(b, at + b.position()) <= 0) throw new EOFException();
        b.flip();
        return b;
    }

    // ---------------------------------------------------------------- Enigma Virtual Box

    /** The files inside; null: it is not one of these programs. */
    static Box box(FileChannel ch) throws IOException {
        List<Object[]> sections = sections(ch);
        if (sections == null) return null;
        long from = 0, to = Math.min(ch.size(), 64L << 20);
        for (Object[] s : sections) if (((String) s[0]).startsWith(".enigma")) { from = (long) s[1]; to = ch.size(); break; }
        // The mark may also appear by chance: the table that follows has to make sense.
        byte[] block = new byte[1 << 16];
        for (long at = from; at < to; ) {
            int n = ch.read(ByteBuffer.wrap(block), at);
            if (n < 4) break;
            for (int i = 0; i + 4 <= n; i++) {
                if (block[i] != 'E' || block[i + 1] != 'V' || block[i + 2] != 'B' || block[i + 3] != 0) continue;
                for (boolean old : new boolean[]{false, true}) try {
                    List<Entry> files = new Table(ch, at + i, old).files();
                    if (!files.isEmpty()) return new Box(at + i, files);
                } catch (IOException | IllegalArgumentException notThis) { }
            }
            at += n - 3;
        }
        return null;
    }

    /** The tree of names. New layout: the whole tree and then the contents. Old one (up to 7.80): each file after its name. */
    private static final class Table {
        final FileChannel ch; final boolean old; final long size;
        final List<Entry> out = new ArrayList<>();
        long at, content;
        int seen;
        Table(FileChannel ch, long start, boolean old) throws IOException { this.ch = ch; this.old = old; size = ch.size(); at = start + 64; }

        List<Entry> files() throws IOException {
            int count;
            long first = 0;
            if (old) {
                long node = at; int length = small(4 + word(node));
                count = objects(node);
                name(node + 16);
                if (type() != 0) throw new IOException("root");
                at = node + length;
            } else {
                content = first = at + 16 + word(at) - 12;
                count = objects(at);
                at += 15;
            }
            for (int i = 0; i < count; i++) node("", 0, true);
            if (!old && at > first) throw new IOException("contents before the end of the table");
            return out;
        }
        private long word(long p) throws IOException { return read(ch, p, 4).getInt() & 0xffffffffL; }
        private int objects(long node) throws IOException {
            long n = word(node + 12);
            if (n > LIMIT) throw new IOException("count");
            return (int) n;
        }
        private int small(long n) throws IOException { if (n < 19 || n > 1 << 16) throw new IOException("size"); return (int) n; }
        /** Leaves `at` on the byte of the type. */
        private String name(long p) throws IOException {
            StringBuilder s = new StringBuilder();
            ByteBuffer b = read(ch, p, (int) Math.min(1024, size - p));
            for (int i = 0; i + 2 <= b.limit(); i += 2) {
                char c = b.getChar(i);
                if (c == 0) { at = p + i + 2; return s.toString(); }
                if (c < 32 || c == '/' || c == '\\' || c == ':') throw new IOException("name");
                s.append(c);
            }
            throw new IOException("name");
        }
        private int type() throws IOException { return read(ch, at, 1).get(0); }

        private void node(String folder, int depth, boolean top) throws IOException {
            if (++seen > LIMIT || depth > 64) throw new IOException("count");
            long node = at;
            int count = objects(node);
            String name = name(node + 16);
            int type = type();
            at++;
            if (type == FOLDER) {
                at = old ? node + 4 + small(word(node)) : at + 25;
                String inside = folder == null || top && name.startsWith("%") && !name.equalsIgnoreCase(OWN) ? null
                    : top && name.equalsIgnoreCase(OWN) ? "" : folder + safe(name) + "/";
                for (int i = 0; i < count; i++) node(inside, depth + 1, false);
            } else if (type == FILE) {
                long original, stored, start;
                if (old) {
                    long details = node + 4 + small(word(node)) - 49;
                    if (details < at) throw new IOException("size");
                    original = word(details + 2); stored = word(details + 41); start = details + 49;
                    at = start + stored;
                } else {
                    original = word(at + 2); stored = word(at + 49); at += 53;
                    start = content; content += stored;
                }
                if (start + stored > size) throw new IOException("outside");
                if (folder != null) out.add(new Entry(folder + safe(name), start, stored, original));
            } else throw new IOException("type");
        }
        private static String safe(String name) throws IOException {
            if (name.isEmpty() || name.equals(".") || name.equals("..")) throw new IOException("name");
            return name;
        }
    }

    static void copy(FileChannel ch, Entry e, OutputStream out) throws IOException {
        if (e.stored == e.size) { copy(ch, e.offset, e.size, out); return; }
        // Blocks compressed one by one: a list of their sizes, twelve bytes apart, and then the blocks.
        long list = read(ch, e.offset, 4).getInt() & 0xffffffffL;
        if (list < 12 || list > e.stored || list > 1 << 28) throw new IOException("Damaged file: " + e.path);
        ByteBuffer sizes = read(ch, e.offset + 8, (int) list - 8);
        long at = e.offset + list, end = e.offset + e.stored, written = 0;
        for (int i = 0; i + 4 <= sizes.limit() && at < end; i += 12) {
            long n = Math.min(sizes.getInt(i) & 0xffffffffL, end - at);
            if (n == 0 || n > 1 << 28) throw new IOException("Damaged file: " + e.path);
            byte[] block = unpack(read(ch, at, (int) n).array(), (int) Math.min(e.size - written, 1 << 28));
            out.write(block);
            written += block.length; at += n;
        }
        if (written != e.size) throw new IOException("Damaged file: " + e.path + " (" + written + "/" + e.size + ")");
    }
    static void copy(FileChannel ch, long at, long n, OutputStream out) throws IOException {
        for (long left = n; left > 0; ) {
            int part = (int) Math.min(left, 1 << 16);
            out.write(read(ch, at, part).array());
            at += part; left -= part;
        }
    }

    /** aPLib. max: the most it may give. */
    static byte[] unpack(byte[] in, int max) throws IOException {
        int start = 0;
        if (in.length > 24 && in[0] == 'A' && in[1] == 'P' && in[2] == '3' && in[3] == '2')
            start = ByteBuffer.wrap(in).order(ByteOrder.LITTLE_ENDIAN).getInt(4); // with its own header
        try { return new Unpacker(in, start, max).run(); }
        catch (ArrayIndexOutOfBoundsException damaged) { throw new IOException("Damaged block"); }
    }
    private static final class Unpacker {
        final byte[] in; byte[] out; int from, to, tag, bits; final int max;
        Unpacker(byte[] in, int from, int max) { this.in = in; this.from = from; this.max = max; out = new byte[Math.min(max, 1 << 16)]; }
        int bit() {
            if (bits-- == 0) { tag = in[from++] & 255; bits = 7; }
            int b = tag >> 7 & 1; tag <<= 1; return b;
        }
        int gamma() throws IOException {
            int n = 1;
            do { n = n * 2 + bit(); if (n > 1 << 28) throw new IOException("Damaged block"); } while (bit() == 1);
            return n;
        }
        void put(int b) throws IOException {
            if (to >= max) throw new IOException("Damaged block");
            if (to == out.length) out = java.util.Arrays.copyOf(out, (int) Math.min(max, out.length * 2L));
            out[to++] = (byte) b;
        }
        void again(int back, int n) throws IOException {
            if (back <= 0 || back > to) throw new IOException("Damaged block");
            while (n-- > 0) put(out[to - back]);
        }
        byte[] run() throws IOException {
            int last = -1; boolean pair = false; // after a copy the next one cannot repeat its distance
            put(in[from++]);
            for (;;) {
                if (bit() == 0) { put(in[from++]); pair = false; continue; }
                if (bit() == 0) {
                    int high = gamma();
                    if (!pair && high == 2) again(last, gamma());
                    else {
                        last = (high - (pair ? 2 : 3) << 8) + (in[from++] & 255);
                        int n = gamma();
                        if (last >= 32000) n++;
                        if (last >= 1280) n++;
                        if (last < 128) n += 2;
                        again(last, n);
                    }
                    pair = true;
                } else if (bit() == 0) {
                    int b = in[from++] & 255, n = 2 + (b & 1);
                    last = b >> 1;
                    if (last == 0) return java.util.Arrays.copyOf(out, to);
                    again(last, n);
                    pair = true;
                } else {
                    int back = 0;
                    for (int i = 0; i < 4; i++) back = back * 2 + bit();
                    if (back == 0) put(0); else again(back, 1);
                    pair = false;
                }
            }
        }
    }

    // ---------------------------------------------------------------- self-extracting archives

    /** Where a .7z, .rar or .zip begins after the program; -1: there is none. */
    static long archive(FileChannel ch) throws IOException {
        List<Object[]> sections = sections(ch);
        if (sections == null) return -1;
        long end = 0;
        for (Object[] s : sections) end = Math.max(end, (long) s[1] + (long) s[2]);
        if (end >= ch.size()) return -1;
        // 7-Zip may put its settings before the archive.
        byte[] b = read(ch, end, (int) Math.min(ch.size() - end, 1 << 16)).array();
        for (int i = 0; i + 8 <= b.length; i++) {
            boolean seven = b[i] == '7' && b[i + 1] == 'z' && (b[i + 2] & 255) == 0xbc && (b[i + 3] & 255) == 0xaf && b[i + 4] == 0x27 && b[i + 5] == 0x1c;
            boolean rar = b[i] == 'R' && b[i + 1] == 'a' && b[i + 2] == 'r' && b[i + 3] == '!' && b[i + 4] == 0x1a && b[i + 5] == 7;
            boolean zip = b[i] == 'P' && b[i + 1] == 'K' && b[i + 2] == 3 && b[i + 3] == 4;
            if (seven || rar || zip) return end + i;
        }
        return -1;
    }

    // ---------------------------------------------------------------- to a folder

    /** Unpacks the files `wanted` accepts into root, and the program without its box under `program`. */
    static int unpack(FileChannel ch, Box box, File root, String program, Predicate<String> wanted, IntConsumer percent) throws IOException {
        long total = 1, done = 0;
        for (Entry e : box.files) if (wanted.test(e.path)) total += e.size;
        int named = 0;
        // Its version and its icon are read from here (PlayerVersion, GameIcon).
        File exe = org.wolfnative.sample.WolfImporter.resolve(root, program);
        exe.getParentFile().mkdirs();
        try (OutputStream o = new java.io.FileOutputStream(exe)) { copy(ch, 0, Math.min(box.start, 64L << 20), o); }
        for (Entry e : box.files) {
            if (!wanted.test(e.path)) { named = GameImport.nameOnly(root, e.path, named); continue; }
            File f = org.wolfnative.sample.WolfImporter.resolve(root, e.path);
            f.getParentFile().mkdirs();
            try (OutputStream o = new java.io.BufferedOutputStream(new java.io.FileOutputStream(f), 1 << 16)) { copy(ch, e, o); }
            done += e.size;
            percent.accept((int) Math.min(100, done * 100 / total));
        }
        return box.files.size();
    }
}
