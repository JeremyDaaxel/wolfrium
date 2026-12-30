package org.wolfnative.sample;

import java.util.ArrayDeque;

/** Decodes a video on its own thread, a few frames ahead of its clock. F is the image (Bitmap; anything in the tests). */
final class MovieFrames<F> {
    interface Source<F> {
        /** Decodes the next frame: its time in milliseconds, or below 0 at the end. */
        double next();
        /** Goes back to the key frame at or before the time. */
        void seek(int ms);
        /** The frame just decoded, over an old image or a new one (null); null when it cannot be read. */
        F image(F old);
        /** Milliseconds each frame lasts. */
        double step();
        void close();
    }
    private static final class Frame<F> { F image; double time; int lap; }
    private static final int AHEAD = 2, REST = 3;

    private final Source<F> source;
    private final boolean loop;
    private final int length;
    private final ArrayDeque<Frame<F>> ready = new ArrayDeque<>();
    private final ArrayDeque<F> free = new ArrayDeque<>(), resting = new ArrayDeque<>();
    private final ArrayDeque<Integer> restUntil = new ArrayDeque<>();
    private int ticks;
    private F current;
    private Thread thread;
    // What the clock asks for, read by the thread.
    private int jump, laps;
    private double wanted;
    private boolean closed;
    /** Times the thread has reached the end since the last jump. */
    private int ends;

    /** The first frame is read at once: the picture has its size and its image from the frame it is shown. */
    static <F> MovieFrames<F> open(Source<F> source, int length, boolean loop) {
        if (source.next() >= 0) {
            F first = source.image(null);
            if (first != null) return new MovieFrames<>(source, length, loop, first);
        }
        source.close();
        return null;
    }
    private MovieFrames(Source<F> source, int length, boolean loop, F first) { this.source = source; this.length = length; this.loop = loop; current = first; }

    F image() { return current; }

    /** Game thread, once a frame: takes the last decoded frame that is due. */
    synchronized void follow(MovieClock clock) {
        if (closed) return;
        ticks++;
        while (!restUntil.isEmpty() && restUntil.peek() <= ticks) { restUntil.poll(); free.add(resting.poll()); }
        boolean moved = jump != clock.jump;
        jump = clock.jump; laps = clock.laps; wanted = clock.shown();
        if (moved) { for (Frame<F> f : ready) free.add(f.image); ready.clear(); ends = 0; }
        while (!ready.isEmpty() && due(ready.peek())) {
            // The image taken away may still be on its way to the screen: it is not written over for some frames.
            resting.add(current); restUntil.add(ticks + REST);
            current = ready.poll().image;
        }
        if (length == 0 && !clock.ended && ends > laps && (ready.isEmpty() || ready.peek().lap > laps)) clock.finish(); // a file without a length
        if (thread == null) { thread = new Thread(this::run, "Movie"); thread.setDaemon(true); thread.start(); }
        notifyAll();
    }
    private boolean due(Frame<F> f) { return f.lap < laps || f.lap == laps && f.time <= wanted + .5; }

    synchronized void close() { closed = true; notifyAll(); if (thread == null) source.close(); }

    private void run() {
        int at = 0, lap = 0, dropped = 0; double from = 0;
        boolean ended = false, any = true;
        try {
            for (;;) {
                F old; boolean back = false;
                synchronized (this) {
                    while (!closed && at == jump && (ended || ready.size() >= AHEAD)) wait();
                    if (closed) return;
                    if (at != jump) { at = jump; lap = 0; from = wanted; back = true; ended = false; any = true; }
                }
                if (back) source.seek((int) from);
                double time = source.next();
                if (time < 0) {
                    if (loop && any) { source.seek(0); lap++; from = 0; any = false; }
                    else ended = true;
                    synchronized (this) { if (at == jump) ends++; }
                    continue;
                }
                any = true;
                double next = time + source.step();
                if (next <= from + .5) continue; // on the way from the key frame to the time asked for
                synchronized (this) {
                    if (closed) return;
                    // Too slow a phone: frames whose time has gone are not turned into images. The last ones are: one stays.
                    boolean gone = at == jump && next + 2 * source.step() < length && (lap < laps || lap == laps && next <= wanted);
                    if (gone && ++dropped < 6) continue;
                    old = free.poll();
                }
                dropped = 0;
                F image = source.image(old);
                synchronized (this) {
                    if (image == null || at != jump) { if (image != null) free.add(image); else if (old != null) free.add(old); continue; }
                    Frame<F> f = new Frame<>(); f.image = image; f.time = time; f.lap = lap;
                    ready.add(f);
                }
            }
        } catch (InterruptedException ignored) {
        } finally { source.close(); }
    }
}
