package org.wolfnative.sample;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

/**
 * Where a BGM or BGS starts again when it ends (140 argument 7 with a file, field 3 of the sound database, fourth line
 * of a file name), in milliseconds of the file. With 0 the file's LOOPSTART= and LOOPLENGTH= comments count (in samples,
 * looked for in its first 1000 bytes); any other value replaces both. Measured on 2.22 and 3.69;
 */
final class AudioLoop {
    static final AudioLoop WHOLE = new AudioLoop(0, 0, false);
    private static final int HEAD = 1000;
    /** end 0: the end of the file. once: it does not start again. */
    final int start, end;
    final boolean once;

    private AudioLoop(int start, int end, boolean once) { this.start = start; this.end = end; this.once = once; }

    /**
     * length: duration of the track; a loop point outside it does not count (DxLib refuses it).
     * row: -1 when it was asked for by file name.
     */
    static AudioLoop of(int asked, File file, int length, int kind, int row, WolfCompatibility rules) {
        if (asked < -1 && rules.negativeLoopOnce) return new AudioLoop(0, 0, true);
        if (asked != 0) return asked < 0 || asked >= length ? WHOLE : new AudioLoop(asked, 0, false);
        if (kind == 1 && row < 0 && !rules.namedBgsLoopComments) return WHOLE;
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            byte[] head = new byte[HEAD];
            int n = Math.max(0, in.read(head));
            String text = new String(head, 0, n, StandardCharsets.ISO_8859_1);
            long start = tag(text, "LOOPSTART="), size = kind == 0 && rules.loopLengthComment ? tag(text, "LOOPLENGTH=") : 0;
            if (start == 0 && size == 0) return WHOLE;
            int rate = sampleRate(in, head, n);
            if (rate <= 0) return WHOLE;
            long from = start * 1000 / rate, to = size == 0 ? 0 : (start + size) * 1000 / rate;
            return new AudioLoop(from < length ? (int) from : 0, to < length ? (int) to : 0, false);
        } catch (IOException e) { return WHOLE; }
    }

    boolean whole() { return start == 0 && end == 0 && !once; }

    private static long tag(String text, String name) {
        int at = text.lastIndexOf(name);
        long v = 0;
        if (at >= 0) for (int i = at + name.length(); i < text.length() && text.charAt(i) >= '0' && text.charAt(i) <= '9' && v < 1L << 40; i++)
            v = v * 10 + text.charAt(i) - '0';
        return v;
    }

    /** OGG Vorbis or Opus, WAV and MPEG audio (after its ID3 tag); 0 when it is none of them. */
    static int sampleRate(RandomAccessFile in, byte[] head, int n) throws IOException {
        String text = new String(head, 0, n, StandardCharsets.ISO_8859_1);
        int at = text.indexOf("\u0001vorbis");
        if (at >= 0) return le32(head, at + 12);
        if (text.startsWith("OggS") && text.contains("OpusHead")) return 48000;
        if (text.startsWith("RIFF")) { at = text.indexOf("fmt "); return at < 0 ? 0 : le32(head, at + 12); }
        long pos = 0;
        if (text.startsWith("ID3") && n >= 10) pos = 10 + ((head[6] & 127) << 21 | (head[7] & 127) << 14 | (head[8] & 127) << 7 | head[9] & 127);
        byte[] b = new byte[4096];
        in.seek(pos);
        int got = in.read(b);
        for (int i = 0; i + 3 < got; i++) {
            int version = b[i + 1] >> 3 & 3, layer = b[i + 1] >> 1 & 3, rate = b[i + 2] >> 2 & 3;
            if ((b[i] & 0xff) != 0xff || (b[i + 1] & 0xe0) != 0xe0 || version == 1 || layer == 0 || rate == 3 || (b[i + 2] & 0xf0) == 0xf0) continue;
            return new int[]{44100, 48000, 32000}[rate] >> (version == 3 ? 0 : version == 2 ? 1 : 2);
        }
        return 0;
    }
    private static int le32(byte[] b, int i) {
        return i + 4 > b.length ? 0 : b[i] & 0xff | (b[i + 1] & 0xff) << 8 | (b[i + 2] & 0xff) << 16 | (b[i + 3] & 0xff) << 24;
    }
}
