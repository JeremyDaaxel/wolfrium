package org.wolfnative.sample;

import android.graphics.Bitmap;
import android.media.MediaPlayer;
import java.io.File;

/** A video being shown as a picture: its clock, its frames and its sound. */
final class Movie {
    final MovieClock clock;
    private final MovieFrames<Bitmap> frames;
    /** The sound arrives from its own thread, prepared. */
    private volatile MediaPlayer sound;
    private volatile boolean closed;
    private boolean playing;
    private int jump, laps, checked;
    private float speed = 1, volume = -1;

    static Movie open(File file, String name, File soundDir) {
        MovieFile source = MovieFile.open(file);
        if (source == null) return null;
        Movie m = of(source, source.length, name);
        if (m != null && source.hasSound) m.loadSound(file, soundDir);
        return m;
    }
    /** Without its sound. */
    static Movie of(MovieFrames.Source<Bitmap> source, int length, String name) {
        boolean loop = MovieClock.loops(name);
        MovieFrames<Bitmap> frames = MovieFrames.open(source, length, loop);
        return frames == null ? null : new Movie(new MovieClock(length, loop), frames);
    }
    private Movie(MovieClock clock, MovieFrames<Bitmap> frames) { this.clock = clock; this.frames = frames; }

    Bitmap image() { return frames.image(); }

    private void loadSound(File file, File dir) {
        Thread t = new Thread(() -> {
            MediaPlayer p = null;
            try {
                File wav = new File(dir, Integer.toHexString(file.getAbsolutePath().hashCode()) + "-" + file.length() + ".wav");
                synchronized (Movie.class) { // the same video on two pictures writes it once
                    if (!wav.isFile()) {
                        dir.mkdirs();
                        File part = new File(dir, "part.tmp");
                        if (closed || !MovieFile.sound(file, part) || !part.renameTo(wav)) return;
                    }
                }
                p = new MediaPlayer(); p.setDataSource(wav.getAbsolutePath()); p.prepare(); p.setVolume(0, 0);
                synchronized (this) { if (!closed) { sound = p; p = null; } }
            } catch (Exception | OutOfMemoryError ignored) { // the picture goes on without sound
            } finally { if (p != null) p.release(); }
        }, "MovieSound");
        t.setDaemon(true); t.start();
    }

    /** Once per screen refresh. gameSpeed: the player's fast mode. gain: volume from 0 to 1. */
    void tick(double ms, float gameSpeed, float gain) {
        clock.advance(ms * gameSpeed);
        frames.follow(clock);
        MediaPlayer p = sound;
        if (p == null) return;
        try {
            if (gain != volume) p.setVolume(volume = gain, gain);
            if (!clock.running()) { pause(); return; }
            float s = Math.max(.25f, Math.min(4, clock.speed / 100f * gameSpeed));
            boolean moved = jump != clock.jump || laps != clock.laps;
            if (!playing || moved || s != speed) {
                if (!playing || moved) {
                    if (clock.position() >= p.getDuration()) { jump = clock.jump; laps = clock.laps; pause(); return; } // the sound is shorter
                    p.seekTo(clock.position(), MediaPlayer.SEEK_CLOSEST);
                }
                p.setPlaybackParams(p.getPlaybackParams().setSpeed(s).setPitch(1));
                p.start();
                jump = clock.jump; laps = clock.laps; speed = s; playing = true; checked = 0;
            } else if (++checked >= 30) {
                // The sound starts a little late and has its own clock: the picture follows it.
                checked = 0;
                if (p.isPlaying()) {
                    double off = p.getCurrentPosition() - clock.position();
                    if (Math.abs(off) > 40 && Math.abs(off) < 1000) clock.nudge(off / 4);
                }
            }
        } catch (IllegalStateException | IllegalArgumentException ignored) {}
    }

    /** The game stands still or left the screen. The next tick goes on. */
    void pause() {
        if (!playing) return;
        playing = false;
        try { if (sound.isPlaying()) sound.pause(); } catch (IllegalStateException ignored) {}
    }

    void close() {
        frames.close();
        synchronized (this) { closed = true; if (sound != null) sound.release(); sound = null; }
    }
}
