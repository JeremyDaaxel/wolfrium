package org.wolfnative.sample;

import android.graphics.Bitmap;
import java.io.File;
import java.nio.charset.StandardCharsets;

/** A video file read with FFmpeg (src/main/cpp/movie.c). */
final class MovieFile implements MovieFrames.Source<Bitmap> {
    private static Boolean ready;
    /** The libraries are loaded with the first video, not with the game. */
    private static synchronized boolean ready() {
        if (ready == null) try {
            for (String s : new String[]{"avutil", "avcodec", "avformat", "wolfmovie"}) System.loadLibrary(s);
            ready = true;
        } catch (UnsatisfiedLinkError | SecurityException e) { ready = false; }
        return ready;
    }

    final int width, height, length;
    final boolean hasSound;
    private final double step;
    private long file;

    static MovieFile open(File f) {
        if (!ready()) return null;
        int[] info = new int[5];
        long m = open(name(f), info);
        return m == 0 ? null : new MovieFile(m, info);
    }
    private MovieFile(long m, int[] info) { file = m; width = info[0]; height = info[1]; length = info[2]; hasSound = info[3] != 0; step = info[4] / 1000.0; }

    /** Writes the sound of a video as a WAV file; false when it has none. */
    static boolean sound(File f, File wav) { return ready() && sound(name(f), name(wav)); }
    private static byte[] name(File f) { return f.getAbsolutePath().getBytes(StandardCharsets.UTF_8); }

    @Override public double next() { return next(file); }
    @Override public void seek(int ms) { seek(file, ms); }
    @Override public Bitmap image(Bitmap old) {
        try {
            Bitmap b = old == null ? Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) : old;
            return pixels(file, b) ? b : null;
        } catch (OutOfMemoryError e) { return null; }
    }
    @Override public double step() { return step; }
    @Override public void close() { if (file != 0) close(file); file = 0; }

    private static native long open(byte[] path, int[] info);
    private static native void close(long m);
    private static native double next(long m);
    private static native int seek(long m, int ms);
    private static native boolean pixels(long m, Bitmap to);
    private static native boolean sound(byte[] path, byte[] wav);
}
