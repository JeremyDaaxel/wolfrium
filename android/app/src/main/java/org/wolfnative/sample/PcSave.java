package org.wolfnative.sample;

import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Reads a save of the PC player (Save/SaveDataNN.sav) into the save of this engine (Memory.snapshot plus
 * MainActivity.saveGame "state"). Layout:, checked on 123 saves of WOLF 2 (versions 0x7D, 0x7F and
 * 0x80) and on saves of WOLF 3 (0x8C, 0x8E, 0x92, 0x99, 0x9E, 0x9F and 0xA0; the ones between follow the loader of 3.69). What each field means was measured by saving in the original players
 *.
 * The whole file has to be understood, up to its last byte: anything else is refused rather than half loaded.
 */
public final class PcSave {
    /** The file is not a save, or it is damaged; `unknown`: it comes from a player whose saves are not read. */
    public static final class Refused extends IOException {
        public final boolean unknown;
        Refused(String why) { this(why, false); }
        Refused(String why, boolean unknown) { super(why); this.unknown = unknown; }
    }

    /** Snapshot for loadGame, which adds the number of the save (Sys25): the file does not have it. */
    public static JSONObject read(byte[] file) throws IOException, JSONException { return new PcSave(file).snapshot(); }

    /** System variables kept in the second part: field, number. */
    private static final int[][] SYSTEM = {{8, 0}, {9, 1}, {10, 2}, {11, 3}, {12, 4}, {13, 17}, {14, 18}, {15, 19}, {16, 7}, {28, 8},
        {29, 66}, {30, 67}, {31, 68}, {32, 61}, {33, 62}, {34, 63}, {35, 64}, {36, 65}, {38, 36}, {39, 15}, {40, 16}, {41, 5}, {42, 6},
        {43, 40}, {44, 41}, {45, 9}, {46, 11}, {47, 10}, {50, 21}, {51, 73}, {62, 59}, {63, 60}, {70, 37}, {74, 100}, {75, 101},
        {76, 102}, {95, 23}};
    /** Bytes of each field of the second part; 0 = text, -1 = list of numbers (count first), -2 = no field. */
    private static final int[] SIZES = new int[97];
    static {
        Arrays.fill(SIZES, 4);
        for (int f : new int[]{0, 1, 37, 48, 54, 87, 88}) SIZES[f] = 1;
        for (int f : new int[]{21, 22, 23, 25, 26, 27, 38, 41, 42, 43, 44, 70}) SIZES[f] = 2;
        for (int f : new int[]{71, 72, 77, 81, 85, 86, 89, 90, 91}) SIZES[f] = 0;
        SIZES[55] = SIZES[57] = -1; SIZES[56] = SIZES[58] = -2;
    }

    private byte[] data;
    private int at;
    /** Texts as stored; the code page is known only when all of them were seen. */
    private final List<byte[]> texts = new ArrayList<>();
    private Charset charset;
    private int version;
    /** WOLF 3 plays several background sounds: channel, row. */
    private final Map<Integer, Integer> bgsRows = new HashMap<>();
    /** What plays on them: channel, file, volume, frequency, pan. */
    private final List<int[]> bgsPlaying = new ArrayList<>();
    /** System variables that only WOLF 3 keeps: number, value. */
    private final Map<Integer, Integer> added = new HashMap<>();
    private static final int[][] SYSTEM3 = {{48, 14}, {59, 22}, {93, 42}};
    /** Saved by a WOLF 3 player. */
    private boolean v3;

    private PcSave(byte[] file) throws Refused {
        data = file.clone();
        if (data.length < 32) throw new Refused("too short");
        charset = data[6] == 'U' ? StandardCharsets.UTF_8 : null;
        if (data[8] != 0) { decrypt3(); return; }
        // The header holds the seeds of three passes of the C runtime's rand() over every 1st, 2nd and 5th byte.
        int[][] passes = {{0, 1}, {3, 2}, {9, 5}};
        for (int[] pass : passes) {
            int seed = data[pass[0]] & 0xff;
            for (int i = 20; i < data.length; i += pass[1]) {
                seed = seed * 214013 + 2531011;
                data[i] ^= (byte) ((seed >>> 16 & 0x7fff) >>> 12);
            }
        }
        at = 20;
    }

    /**
     * WOLF 3 (byte 8 of the header): 3 changes every byte with one of 128 of MT19937, then an LZ4 block; 2 is the same
     * without the exchange of 20 bytes; 255 uses ChaCha20 (games packed with that cipher). 2 and 3 keep a check of each step.
     */
    private void decrypt3() throws Refused {
        int cipher = data[8] & 0xff;
        if (cipher == 255) {
            chacha();
            at = 20;
            unpack();
            at = 0;
            return;
        }
        if (cipher != 2 && cipher != 3) throw new Refused("cipher " + cipher, cipher == 1);
        if (cipher == 3) {
            int a = (data[11] & 0xff) % 30 + 20, b = (data[14] & 0xff) % 40 + 80;
            if (data.length < b + 20) throw new Refused("too short");
            for (int i = 0; i < 20; i++) { byte t = data[a + i]; data[a + i] = data[b + i]; data[b + i] = t; }
        }
        int seed = (data[0] & 0xff) << 16 | (data[1] & 0xff) << 8 | data[5] & 0xff;
        seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5;
        byte[] key = twister(seed);
        int sum = 0;
        for (int i = 20; i < data.length; i++) { data[i] ^= key[i % 128]; sum += data[i]; }
        if ((byte) sum != data[3]) throw new Refused("damaged: sum");
        int head = data[9] & 0xff, expected = (data[4] & 0xff) << 8 | data[7] & 0xff;
        at = 20;
        unpack();
        int x = 0;
        for (byte v : data) x ^= v & 0xff;
        int check = head % 3 == 0 ? (head ^ x) * 7 + 0x11 : head % 3 == 1 ? (((head >> 4 | head << 4) ^ x ^ 0x55) + head) : ((~head ^ x) + 0x33) * 3 ^ head;
        if ((check & 0xffff) != expected) throw new Refused("damaged: check");
        at = 0;
    }
    private void unpack() throws Refused {
        int size = int4(), packed = int4();
        if (packed != data.length - 28 || size < 32 || size > 1 << 28) throw new Refused("sizes " + size + ", " + packed);
        try { data = WolfConverter.lz4Block(Arrays.copyOfRange(data, 28, data.length), size); }
        catch (Exception e) { throw new Refused("damaged: " + e.getMessage()); }
    }
    /** ChaCha20 from byte 20 on (byte 0 is the start of block 6). Bytes 0 and 5 of the header make the key and the nonce. */
    private void chacha() {
        int a = data[0] & 0xff, b = data[5] & 0xff;
        byte[] made = new byte[64];
        for (int i = 0; i < 64; i++) {
            int x = (((i + b) * (a ^ 0xaa) ^ (a | 1) * i + b) + (a & b)) & 0xff;
            x = x << i % 5 | x >> 8 - i % 5;
            made[i] = (byte) (x ^ i * b + a);
        }
        java.nio.ByteBuffer from = java.nio.ByteBuffer.wrap(made).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int[] start = new int[16];
        start[0] = 0x61707865; start[1] = 0x3320646e; start[2] = 0x79622d32; start[3] = 0x6b206574;
        for (int i = 0; i < 8; i++) start[4 + i] = from.getInt(4 * i);
        for (int i = 0; i < 3; i++) start[13 + i] = from.getInt(42 + 4 * i);
        for (int block = 0; block * 64 < data.length; block++) {
            start[12] = 6 + block;
            int[] w = start.clone();
            for (int round = 0; round < 10; round++) {
                for (int i = 0; i < 4; i++) quarter(w, i, 4 + i, 8 + i, 12 + i);
                for (int i = 0; i < 4; i++) quarter(w, i, 4 + (i + 1) % 4, 8 + (i + 2) % 4, 12 + (i + 3) % 4);
            }
            for (int i = 0; i < 64 && block * 64 + i < data.length; i++)
                if (block * 64 + i >= 20) data[block * 64 + i] ^= (byte) (w[i / 4] + start[i / 4] >>> 8 * (i % 4));
        }
    }
    private static void quarter(int[] w, int a, int b, int c, int d) {
        w[a] += w[b]; w[d] = Integer.rotateLeft(w[d] ^ w[a], 16); w[c] += w[d]; w[b] = Integer.rotateLeft(w[b] ^ w[c], 12);
        w[a] += w[b]; w[d] = Integer.rotateLeft(w[d] ^ w[a], 8); w[c] += w[d]; w[b] = Integer.rotateLeft(w[b] ^ w[c], 7);
    }
    /** The low bytes of the first 128 numbers of MT19937. */
    private static byte[] twister(int seed) {
        int[] s = new int[624];
        s[0] = seed;
        for (int i = 1; i < 624; i++) s[i] = 1812433253 * (s[i - 1] ^ s[i - 1] >>> 30) + i;
        byte[] out = new byte[128];
        for (int k = 0; k < 128; k++) {
            int y = s[k] & 0x80000000 | s[k + 1] & 0x7fffffff;
            y = s[k + 397] ^ y >>> 1 ^ ((y & 1) != 0 ? 0x9908b0df : 0);
            y ^= y >>> 11; y ^= y << 7 & 0x9d2c5680; y ^= y << 15 & 0xefc60000;
            out[k] = (byte) (y ^ y >>> 18);
        }
        return out;
    }

    // ---- reading

    private int need(int n) throws Refused { if (n < 0 || n > data.length - at) throw new Refused("ends at " + at); int from = at; at += n; return from; }
    private int number(int size) throws Refused {
        int from = need(size), v = 0;
        for (int i = 0; i < size; i++) v |= (data[from + i] & 0xff) << (8 * i);
        return size == 2 ? (short) v : v;
    }
    private int int4() throws Refused { return number(4); }
    /** A count of things that take at least `size` bytes each: a wrong one cannot ask for more than the file has. */
    private int count(int size) throws Refused {
        int n = int4();
        if (n < 0 || (long) n * size > data.length - at) throw new Refused("count " + n + " at " + at);
        return n;
    }
    private int[] numbers(int n, int size) throws Refused { int[] v = new int[n]; for (int i = 0; i < n; i++) v[i] = number(size); return v; }
    /** A text: length with the final 0. Returns its place in `texts`. */
    private int text(int lengthSize) throws Refused {
        int n = lengthSize == 2 ? number(2) & 0xffff : int4(), from = need(n);
        if (n > 0 && data[from + n - 1] != 0) throw new Refused("text at " + from);
        texts.add(Arrays.copyOfRange(data, from, from + Math.max(0, n - 1)));
        return texts.size() - 1;
    }
    private void none(String what) throws Refused { if (int4() != 0) throw new Refused(what + " at " + at); }

    private String string(int text) {
        byte[] b = texts.get(text);
        if (charset == null) charset = codePage();
        StringBuilder out = null;
        int from = 0;
        for (int i = 0; i < b.length; i++) {
            if (b[i] != 1 || i + 2 >= b.length) continue;
            if (out == null) out = new StringBuilder();
            int size = b[i + 1] & 0xff, op = b[i + 2] & 0xff, end = i + 1 + size;
            out.append(plain(Arrays.copyOfRange(b, from, i)));
            // A stray 1 (a game that cut a text in the middle of a code) shows nothing.
            boolean whole = end <= b.length && op < LENGTHS.length && (size == LENGTHS[op] || op == 3 && size == 4);
            if (whole) { out.append(code(b, i + 2, end)); i = end - 1; }
            from = i + 1;
        }
        return out == null ? plain(b) : out.append(plain(Arrays.copyOfRange(b, from, b.length))).toString();
    }
    /**
     * The special codes of a text are kept compiled: 1, bytes that follow, code, arguments.
     * Numbers are written in base 64 from byte 14 on; positions and spaces add 5000 or 1000 so that they can be negative.
     */
    private static final int[] LENGTHS = {0, 2, 6, 5, 5, 2, 2, 3, 0, 2, 0, 2, 6, 0, 2, 2, 2, 4, 4, 2, 2, 2, 5, 2, 5, 5, 2, 2, 0, 5, 5, 0, 2};
    private String code(byte[] b, int at, int end) {
        int offset = version == 0x7D ? 1000 : 5000;
        switch (b[at] & 0xff) {
            case 0x01: // a backslash: doubled only when what follows would make it a code
                return after(b, end) ? "\\\\" : "\\";
            case 0x02: return "\\c[" + digits(b, at + 1, 3, end) + "]";
            case 0x03: return "\\f[" + digits(b, at + 1, end - at - 2, end) + "]";
            case 0x04: return "\\m[" + digits(b, at + 1, 2, end) + "]";
            case 0x05: return "\\E";
            case 0x06: return "\\N";
            case 0x07: return "\\-[" + (at + 1 < end ? (b[at + 1] & 0xff) - 120 : 0) + "]";
            case 0x09: return "\\r["; // the rest is plain text, with its ]
            case 0x0b: return "\\<";
            case 0x0c: { int n = digits(b, at + 1, 3, end); return "\\sp[" + (n == 65535 ? 0 : n) + "]"; }
            case 0x0e: return "\\.";
            case 0x0f: return "\\!";
            case 0x10: return "\\^";
            case 0x11: return "\\font[" + digits(b, at + 1, 1, end) + "]";
            case 0x12: return "\\space[" + (digits(b, at + 1, 2, end) - 1000) + "]";
            case 0x13: return "<L>";
            case 0x14: return "<C>";
            case 0x15: return "<R>";
            case 0x16: return "\\i[" + digits(b, at + 1, 3, end) + "]";
            case 0x17: return "\\img[";
            case 0x18: return "\\mx[" + (digits(b, at + 1, 2, end) - offset) + "]";
            case 0x19: return "\\my[" + (digits(b, at + 1, 2, end) - offset) + "]";
            case 0x1a: return "\\A+";
            case 0x1b: return "\\A-";
            case 0x1d: return "\\ax[" + (digits(b, at + 1, 2, end) - offset) + "]";
            case 0x1e: return "\\ay[" + (digits(b, at + 1, 2, end) - offset) + "]";
            case 0x20: return "\\>";
            default: return "";
        }
    }
    private static int digits(byte[] b, int at, int n, int end) {
        int v = 0;
        for (int i = at; i < at + n && i < end; i++) v = v * 64 + (b[i] & 0xff) - 14;
        return v;
    }
    private static boolean after(byte[] b, int at) {
        if (at >= b.length) return false;
        if ("EN!.^><\\-A".indexOf((char) (b[at] & 0xff)) >= 0) return true;
        int i = at;
        while (i < b.length && (b[i] >= 'a' && b[i] <= 'z' || b[i] >= 'A' && b[i] <= 'Z')) i++;
        return i > at && i < b.length && b[i] == '[';
    }
    private String plain(byte[] b) {
        if (charset == WolfConverter.WIN1252) return WolfConverter.decode1252(b);
        String s = strict(b, charset);
        return s != null ? s : new String(b, charset);
    }
    /** WOLF 2 keeps the bytes of the PC's code page: Japanese, or Western in some translations (see WolfConverter.codePage). */
    private Charset codePage() {
        for (byte[] b : texts) {
            if (WolfConverter.foreignCp932(b)) return WolfConverter.WIN1252;
            String s = strict(b, WolfConverter.CP932);
            // Accented letters also form cp932's private characters, which no Japanese text has.
            for (int i = 0; s != null && i < s.length(); i++) if (s.charAt(i) >= 0xE000 && s.charAt(i) < 0xF900) return WolfConverter.WIN1252;
        }
        return WolfConverter.CP932;
    }
    private static String strict(byte[] b, Charset cs) {
        try { return cs.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString(); }
        catch (CharacterCodingException e) { return null; }
    }

    // ---- the parts of the file

    /** A character record: map event, hero or party member. */
    private static final class Character { int id, x, y, height, graphic, opacity, pattern, direction, speed, moveFrequency, animFrequency, index, routeFlags; boolean idle, walk, fixed, slip, above, erased, forced, full; int[] blink; JSONArray route; }

    private Character character() throws Refused, JSONException {
        Character c = new Character();
        c.id = int4(); c.x = int4(); c.y = int4(); c.height = int4(); c.erased = number(1) != 0; need(version > 0x9D ? 12 : 4); c.graphic = text(2);
        c.opacity = number(2); need(2); c.direction = number(2); c.pattern = number(2); c.forced = number(1) != 0; c.slip = number(1) != 0;
        for (int k = 0; k < 2; k++) { // the route under way (the one of a 201 while it lasts) and the other one
            need(5); int flags = number(1); JSONArray route = new JSONArray();
            for (int n = count(3); n > 0; n--) {
                JSONObject step = new JSONObject().put("code", number(1) & 0xff); JSONArray args = new JSONArray();
                for (int i = number(1) & 0xff; i > 0; i--) args.put(int4());
                need(number(1) & 0xff); route.put(step.put("args", args));
            }
            if (k == 0) { c.route = route; c.routeFlags = flags; }
        }
        need(2); c.speed = number(2); c.moveFrequency = number(2); c.animFrequency = number(2); c.index = number(2); need(2);
        c.fixed = number(1) != 0; c.above = number(1) != 0; need(1);
        if (v3) need(4 * count(4)); else none("character list");
        c.walk = number(1) != 0; c.idle = number(1) != 0;
        c.blink = numbers(4, 4); c.full = int4() != 1; // blink: colour, interval, counter, kind
        if (version > 0x84) need(12);
        if (version > 0x89) {
            for (int n = number(2) & 0xffff; n > 0; n--) { if (version > 0x92) need(4); text(2); } // more graphics
            need(13);
        }
        if (version > 0x8A) need(4);
        if (version > 0x8B) need(4);
        if (version > 0x92) for (int n = count(4); n > 0; n--) need(8 * count(8));
        if (version > 0x93) need(4);
        if (version > 0x95 && int4() == 1) need(24); // an event made while playing
        if (version > 0x97) need(4);
        if (version > 0x9C && number(1) != 0) need(32);
        return c;
    }

    private JSONObject snapshot() throws IOException, JSONException {
        if (number(1) != 0x19) throw new Refused("not a save");
        text(2);
        version = number(2);
        if (version != 0x7D && (version < 0x7F || version > 0xA0)) throw new Refused("version " + Integer.toHexString(version), true);
        v3 = version > 0x80;
        JSONObject xy = version > 0x92 ? new JSONObject().put("numbered", arrays(false)).put("named", arrays(true)) : null; // names: their place in `texts`

        // 1: the map on screen and the screen zoom.
        int map = int4(); int[] camera = numbers(2, 4);
        int w = int4(), h = int4(), layers = version > 0x92 ? int4() : 3;
        int[] cells = null;
        boolean unchanged = v3 && int4() == -1; // the chips are the ones of the map file
        if (!unchanged) {
            if (v3) at -= 4;
            if (w < 0 || h < 0 || layers < 0 || layers > 99 || (double) w * h * layers * 4 > data.length - at) throw new Refused("map " + w + "x" + h);
            cells = numbers(w * h * layers, 4);
        }
        int tileset = text(4);
        for (int i = 0; i < (version > 0x89 ? 31 : 15); i++) text(4);
        int[] chips = numbers(count(4), 4);
        Character[] events = new Character[count(60)];
        for (int i = 0; i < events.length; i++) { events[i] = character(); if (version > 0x9B && number(1) != 0) text(2); }
        int[] screen = numbers(11, 4);
        if (v3) need(4 * count(4)); else none("map list");

        // 2: system variables, sound and screen tone.
        int[] system = new int[SIZES.length];
        for (int f = 0; f < SIZES.length; f++) {
            if (f == 95 && version < 0x7F || f == 96 && version < 0x80) break;
            if (v3 && (f == 55 || f == 57) || version > 0x92 && (f == 5 || f >= 81 && f <= 84)) { system3(f, system); continue; }
            if (SIZES[f] == -1) need(4 * count(4));
            else if (SIZES[f] >= 0) system[f] = SIZES[f] == 0 ? text(2) : number(SIZES[f]);
        }

        if (v3) more();

        // 3: variables. Map events keep a different amount each, the rest up to its last one in use.
        JSONObject numbers = new JSONObject();
        need(4);
        for (int m = 0, maps = count(4); m < maps; m++) for (int e = 0, all = count(1); e < all; e++)
            for (int n = 0, own = number(1); n < own; n++) put(numbers, 1L << 40 | (long) m << 24 | e * 10L + n, int4());
        for (int s = 0, sets = count(4); s < sets; s++) for (int n = 0, all = count(4); n < all; n++) put(numbers, 2000000L + s * 100000L + n, int4());
        List<long[]> strings = new ArrayList<>(); // variable, text
        for (int n = 0, all = count(4); n < all; n++) strings.add(new long[]{3000000L + n, text(4)});
        for (int e = 0, commons = count(1); e < commons; e++) for (int n = 0, own = number(1); n < own; n++) {
            int v = int4();
            if (n < 5 || n > 9) put(numbers, Memory.CE_SELF_BASE + e * 100L + n, v); // 5-9 are the texts
        }
        for (int e = 0, commons = count(1); e < commons; e++) for (int n = 0, own = number(1); n < own; n++)
            strings.add(new long[]{Memory.CE_SELF_BASE + e * 100L + 5 + n, text(4)});
        if (version > 0x94) need(5 * count(5));

        // 4: the hero and the party.
        Character hero = character();
        if (hero.id != -2) throw new Refused("hero " + hero.id);
        Character[] party = new Character[count(60)];
        for (int i = 0; i < party.length; i++) party[i] = character();
        need(2); int[] steps = numbers(count(4), 4);
        if (version > 0x89) need(8 * count(8));

        // 5: pictures.
        List<int[][]> pictures = new ArrayList<>();
        for (int n = number(2); n > 0; n--) pictures.add(v3 ? picture3() : picture());
        if (version > 0x92) for (int n = count(16); n > 0; n--) { text(4); need(12); }

        // 6: the variable database. Per type its fields (1000 + i the i-th number, 2000 + j the j-th text) and its rows.
        need(1);
        List<int[]> fields = new ArrayList<>(); List<List<int[]>> rows = new ArrayList<>();
        for (int n = count(16); n > 0; n--) {
            if (int4() != -2) throw new Refused("database at " + at);
            need(4);
            int[] type = numbers(count(4), 4);
            int[] order = type.clone(); Arrays.sort(order);
            List<int[]> data = new ArrayList<>();
            for (int d = count(type.length * 4); d > 0; d--) {
                int[] row = new int[type.length];
                for (int k : order) {
                    int where = 0; while (type[where] != k) where++;
                    if (k / 1000 != 1 && k / 1000 != 2) throw new Refused("field " + k);
                    row[where] = k < 2000 ? int4() : text(4);
                }
                data.add(row);
            }
            fields.add(type); rows.add(data);
        }
        need(1);
        if (number(1) != 0x19 || at != data.length) throw new Refused((data.length - at) + " bytes left");

        // The snapshot. Missing system variables take the engine's start values, so a stored 0 is written too.
        JSONObject named = new JSONObject();
        for (long[] s : strings) if (texts.get((int) s[1]).length > 0) named.put(String.valueOf(s[0]), string((int) s[1]));
        for (int[] s : SYSTEM) if (s[0] < 95 || version >= 0x7F) numbers.put(String.valueOf(9000000L + s[1]), system[s[0]]);
        if (v3) for (int[] s : SYSTEM3) added.put(s[1], system[s[0]]);
        for (Map.Entry<Integer, Integer> e : added.entrySet()) numbers.put(String.valueOf(9000000L + e.getKey()), e.getValue());
        for (int k = 0; k < 2; k++) if (texts.get(system[71 + k]).length > 0) named.put(String.valueOf(9900026L + k), string(system[71 + k]));
        numbers.put("9000029", Math.max(0, system[2])).put("9000030", Math.max(0, system[2]) * 1000L);
        JSONArray cdb = new JSONArray();
        for (int t = 0; t < rows.size(); t++) {
            JSONArray type = new JSONArray();
            for (int[] row : rows.get(t)) {
                JSONArray values = new JSONArray();
                for (int k = 0; k < row.length; k++) if (fields.get(t)[k] < 2000) values.put(row[k]); else values.put(string(row[k]));
                type.put(values);
            }
            cdb.put(type);
        }
        JSONObject snap = new JSONObject().put("numbers", numbers).put("strings", named).put("cdb", cdb)
            .put("defaultsVersion", 2 /* MainActivity.SAVE_DEFAULTS_VERSION */).put("title", string(0));
        if (xy != null) {
            JSONObject found = xy.getJSONObject("named"), arrays = new JSONObject();
            for (Iterator<String> it = found.keys(); it.hasNext(); ) { String k = it.next(); arrays.put(string(Integer.parseInt(k)), found.get(k)); }
            snap.put("xy", xy.put("named", arrays));
        }
        if (map < 0) return snap;

        JSONObject state = new JSONObject().put("map", map).put("x", hero.x).put("y", hero.y).put("direction", hero.direction)
            .put("heroGraphic", string(hero.graphic)).put("hero", new JSONObject().put("flagMask", 31)
                .put("flagBits", flags(hero))
                .put("speed", hero.speed).put("moveFrequency", hero.moveFrequency).put("animFrequency", hero.animFrequency)
                .put("opacity", hero.opacity).put("height", hero.height));
        // The map as the player takes it back (MapState); the camera is in quarters of a pixel.
        JSONArray records = new JSONArray(), places = new JSONArray();
        for (Character c : events) records.put(record(c));
        for (Character c : party) places.put(new JSONArray().put(c.x).put(c.y).put(c.direction));
        state.put("events", records).put("party", places).put("steps", new JSONArray(steps)).put("moveDuringEvents", system[37] != 0)
            .put("camera", new JSONArray().put(camera[0] / 4.0).put(camera[1] / 4.0).put(system[49] != 0 ? 1 : 0))
            .put("size", new JSONArray().put(w).put(h).put(layers)).put("tilesetImage", string(tileset)).put("allChipFlags", new JSONArray(chips));
        if (cells != null) state.put("allCells", new JSONArray(cells));
        int last = party.length;
        while (last > 0 && texts.get(party[last - 1].graphic).length == 0) last--;
        JSONArray followers = new JSONArray();
        for (int i = 0; i < last; i++) followers.put(string(party[i].graphic));
        state.put("followers", followers);
        if (party.length > 0) state.put("followerOpacity", party[0].opacity);
        // Zoom: fields 12, 14 and 16 are where it ends; 13, 15 and 17 where it started; 20-22 where it is.
        state.put("zoom", new JSONArray().put(screen[4] / 100.0).put(screen[0]).put(screen[2]));
        // Tone: nine 16-bit numbers from field 17 on, now, target and start, as the amount added to each colour.
        state.put("tone", new JSONArray().put(percent(system[18] >> 16)).put(percent((short) system[19])).put(percent(system[19] >> 16)));
        sound(state, "bgm", system[4], system[77], system[78], system[79], system[80]);
        sound(state, "bgs", system[5], system[81], system[82], system[83], system[84]);
        state.put("bgmPan", added.getOrDefault(93, 0));
        JSONArray channels = new JSONArray();
        for (int[] b : bgsPlaying) {
            JSONObject one = b[0] == 0 ? state : new JSONObject().put("channel", b[0]);
            if (b[0] != 0) { sound(one, "bgs", bgsRows.getOrDefault(b[0], -1), b[1], b[2], b[3], 0); channels.put(one); }
            one.put("bgsPan", b[4]);
        }
        state.put("bgsChannels", channels);
        JSONArray shown = new JSONArray();
        for (int[][] p : pictures) if (p[1][0] == 0) shown.put(picture(p)); // 1: erased, or on its way out
        return snap.put("state", state.put("pictures", shown));
    }

    /** The parts of the second section that WOLF 3 writes in another way. */
    private void system3(int f, int[] system) throws Refused {
        if (f == 5) for (int n = count(8); n > 0; n--) { int channel = int4(); bgsRows.put(channel, int4()); }
        else if (f == 55) texts4();
        else if (f == 57) {
            int[] v = numbers(count(4), 4);
            for (int k = 0; k < v.length && k < 5; k++) added.put(87 + k, v[k]);
            if (v.length > 0) { added.put(75, v[0]); added.put(83, v[0]); } // one value under three numbers
        }
        else if (f == 81) {
            added.put(93, int4()); system[81] = texts.size(); texts.add(new byte[0]);
            for (int n = count(22); n > 0; n--) {
                int channel = int4(), file = text(2), volume = int4(), pitch = int4(), pan = int4(); need(4);
                if (texts.get(file).length == 0) continue;
                bgsPlaying.add(new int[]{channel, file, volume, pitch, pan});
                if (channel == 0) { system[81] = file; system[82] = volume; system[83] = pitch; system[5] = bgsRows.getOrDefault(0, -1); }
            }
        }
    }
    /** What WOLF 3 adds at the end of the second section. */
    private void more() throws Refused {
        keep(123, 125);
        if (version > 0x81) keep(122);
        if (version > 0x82) keep(127);
        if (version > 0x83) keep(129, 130, 131, 132);
        if (version > 0x85) need(1);
        if (version > 0x87) need(1);
        if (version > 0x88) need(112);
        if (version > 0x89) { need(4); keep(26, 27); need(4); text(4); texts4(); }
        if (version > 0x8C) need(272);
        if (version > 0x8D) need(4);
        if (version > 0x91) for (int n = count(4); n > 0; n--) { if (version > 0x92) need(4); text(4); }
        if (version > 0x92) { for (int n = count(8); n > 0; n--) { text(4); text(4); } keep(99); }
        if (version > 0x96) keep(140);
        if (version > 0x98) keep(38);
        if (version > 0x9E) need(4);
        if (version > 0x92) { int[] v = numbers(count(4), 4); if (v.length > 0) added.put(150, v[0]); }
    }
    private void keep(int... variables) throws Refused { for (int n : variables) added.put(n, int4()); }
    private void texts4() throws Refused { for (int n = count(4); n > 0; n--) text(4); }

    private JSONObject record(Character c) throws JSONException {
        JSONObject r = new JSONObject().put("id", c.id).put("x", c.x).put("y", c.y).put("height", c.height).put("direction", c.direction)
            .put("graphic", string(c.graphic)).put("opacity", c.opacity).put("pattern", c.pattern).put("flags", flags(c)).put("speed", c.speed)
            .put("moveFrequency", c.moveFrequency).put("animFrequency", c.animFrequency).put("full", c.full);
        if (c.erased) r.put("erased", true);
        if (c.forced) r.put("forced", c.route).put("forcedIndex", c.index).put("forcedFlags", c.routeFlags);
        else if (c.index > 0) r.put("route", c.index);
        int rgb = c.blink[0]; // each colour is kept plus 100 (290 0x21 and 0x31)
        if (c.blink[1] > 0 && rgb != 0x646464) r.put("blink", new JSONArray().put((rgb >> 16 & 255) - 100).put((rgb >> 8 & 255) - 100).put((rgb & 255) - 100).put(c.blink[1]).put(c.blink[3] == 0 ? 2 : 3));
        return r;
    }
    private static int flags(Character c) { return (c.idle ? 1 : 0) | (c.walk ? 2 : 0) | (c.fixed ? 4 : 0) | (c.slip ? 8 : 0) | (c.above ? 16 : 0); }

    private static void put(JSONObject numbers, long key, int value) throws JSONException { if (value != 0) numbers.put(String.valueOf(key), value); }
    /** Colours are kept as the amount over normal, (value - 100) * 2.55 without decimals; 100 is normal. */
    private static int percent(int added) { return Math.max(0, Math.min(200, (int) Math.round(100 + added / 2.55))); }
    private void sound(JSONObject state, String name, int row, int file, int volume, int pitch, int loop) throws JSONException {
        String f = string(file);
        state.put(name, f);
        if (f.isEmpty()) return; // volume and frequency are not set then
        state.put(name + "Number", Math.max(-1, row)).put(name + "Volume", volume).put(name + "Pitch", pitch / 100.0).put(name + "Loop", loop); // -3: played by file name
    }

    /** One picture, 67 fields; the lists are 19 (colour), 41 and 42 (corners of a free deform). */
    private int[][] picture() throws Refused {
        int[][] f = new int[67][];
        for (int i = 0; i < 67; i++) {
            if (i == 6) f[i] = new int[]{text(2)};
            else if (i == 19) f[i] = numbers(6, 4);
            else if (i == 41 || i == 42) f[i] = numbers(4, 4);
            else f[i] = numbers(1, i == 1 || i == 2 || i == 4 || i == 5 || i >= 38 && i <= 40 ? 1 : i == 3 ? 2 : 4);
        }
        return f;
    }

    /** WOLF 3 keeps the fields of WOLF 2 in the same order, with start values and more effects among them. */
    private int[][] picture3() throws Refused {
        int[][] f = new int[67][];
        for (int i = 0; i < 6; i++) f[i] = numbers(1, i == 0 ? 4 : i == 3 ? 2 : 1);
        f[6] = new int[]{text(version > 0x9F ? 4 : 2)};
        for (int i = 7; i < 19; i++) {
            f[i] = numbers(1, 4);
            if (i == 8 && version > 0x99 || i == 17 && version > 0x9A) need(8);
            if ((i == 12 || i == 18) && version > 0x9A) need(4);
        }
        f[19] = numbers(6, 4);
        for (int i = 20; i < 41; i++) f[i] = numbers(1, i >= 38 ? 1 : 4);
        f[41] = numbers(4, 4); f[42] = numbers(4, 4);
        if (version > 0x99) need(32);
        for (int i = 43; i < 67; i++) f[i] = numbers(1, 4);
        need(84);
        if (version > 0x86) need(20);
        if (version > 0x88) { for (int n = count(4); n > 0; n--) need(4 * count(4)); need(28); }
        if (version > 0x8E) need(4);
        if (version > 0x90) need(4);
        if (version > 0x9C && number(1) != 0) need(52);
        return f;
    }
    /** XY arrays, by number or by name: columns of numbers. */
    private JSONObject arrays(boolean named) throws Refused, JSONException {
        JSONObject all = new JSONObject();
        for (int n = count(6); n > 0; n--) {
            String key = String.valueOf(named ? text(4) : int4());
            JSONArray columns = new JSONArray();
            for (int c = number(2) & 0xffff; c > 0; c--) {
                int size = number(2) & 0xffff;
                if (size * 4 > data.length - at) throw new Refused("array at " + at);
                columns.put(new JSONArray(numbers(size, 4)));
            }
            all.put(key, columns);
        }
        return all;
    }

    /** As Pictures.snapshot writes it. A picture still moving is restored where it was going, as in this engine's saves. */
    private JSONObject picture(int[][] f) throws JSONException {
        int type = f[4][0] != 0 ? 2 : f[5][0] != 0 ? 3 : 0;
        JSONArray color = new JSONArray();
        for (int k = 0; k < 3; k++) color.put(percent(f[19][k]));
        JSONObject p = new JSONObject().put("n", f[0][0]).put("type", type).put("anchor", f[3][0]).put("blend", f[13][0]).put("source", string(f[6][0]))
            .put("divX", type == 0 ? Math.max(1, f[9][0]) : 1).put("divY", type == 0 ? Math.max(1, f[10][0]) : 1).put("pattern", f[11][0])
            .put("w", type == 3 ? f[9][0] : 0).put("h", type == 3 ? f[10][0] : 0).put("color", color)
            .put("to", new JSONArray().put(f[7][0]).put(f[8][0]).put(f[16][0]).put(f[17][0]).put(f[12][0]).put(f[18][0]));
        if (f[38][0] != 0) p.put("mapRelative", true).put("originX", 0).put("originY", 0); // kept in map pixels
        if (f[40][0] != 0) {
            JSONArray corners = new JSONArray();
            for (int k = 0; k < 4; k++) corners.put(f[41][k]).put(f[42][k]);
            p.put("corners", corners);
        }
        JSONObject fx = new JSONObject();
        if (f[24][0] != 0 || f[25][0] != 0) fx.put("shift", new JSONArray().put(f[24][0]).put(f[25][0]));
        if (f[20][0] != 0x646464) fx.put("correct", half(f[20][0]));
        if (f[36][0] != 100) fx.put("zoom", new JSONArray().put(f[30][0]).put(f[32][0]).put(f[36][0]));
        if (f[44][0] > 0) fx.put("blink", half(f[43][0]).put(f[46][0] == 0 ? 5 : 6).put(f[44][0]));
        if (f[50][0] > 0) fx.put("pulse", new JSONArray().put(f[47][0]).put(f[48][0]).put(f[50][0]).put(f[51][0]));
        // Pattern animation: from, to, frames; mode 0 once, 1 loop, 2 there and back (negative on the way back).
        if (f[55][0] > 0) fx.put("anim", new JSONArray().put(f[52][0]).put(f[53][0]).put(f[55][0]).put(8 + Math.min(2, Math.abs(f[56][0]))));
        if (fx.length() > 0) p.put("fx", fx);
        return p;
    }
    /** Effect colours are kept halved over 100, packed as 0xRRGGBB. */
    private static JSONArray half(int packed) { return new JSONArray().put(((packed >> 16 & 255) - 100) * 2).put(((packed >> 8 & 255) - 100) * 2).put(((packed & 255) - 100) * 2); }
}
