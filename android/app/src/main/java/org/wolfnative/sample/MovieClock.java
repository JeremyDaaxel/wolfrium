package org.wolfnative.sample;

/**
 * Where a video shown as a picture is. Measured frame by frame on Game.exe 3.69, 3.717 and 3.739: it runs
 * in real time, a video with "_loop." in its name starts again by itself and any other stays on its last frame.
 */
final class MovieClock {
    /** Milliseconds; 0 when the file does not say. */
    final int length;
    final boolean loop;
    /** Percent; 0 stops it. */
    int speed = 100, volume = 100;
    boolean ended;
    /** Changes with every seek; laps counts the times it started again since. */
    int jump, laps;
    private double at, shown;
    private boolean moved;

    MovieClock(int length, boolean loop) { this.length = Math.max(0, length); this.loop = loop; }

    static boolean isMovie(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        if (dot < 0) return false;
        String e = name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
        return e.equals("mp4") || e.equals("ogv") || e.equals("avi") || e.equals("mpg");
    }
    static boolean loops(String name) { return name.contains("_loop.") || name.contains("_LOOP."); }

    boolean running() { return speed > 0 && !ended; }

    void advance(double ms) {
        if (!running() || ms <= 0) return;
        if (moved) { moved = false; jump++; laps = 0; }
        at += ms * speed / 100;
        if (length > 0 && at >= length) finish();
        shown = at;
    }

    /** The end of the file. */
    void finish() {
        if (loop) { at = length > 0 ? at % length : 0; laps++; }
        else { at = length > 0 ? length : at; ended = true; }
        shown = at;
    }

    /** 290 0x130. A time outside the video does nothing. One that had ended shows that frame but does not go on. */
    void seek(int ms) {
        if (ms < 0 || length > 0 && ms >= length) return;
        at = ms;
        if (speed <= 0) { moved = true; return; } // the picture stays, 124 reads the new time
        shown = at; jump++; laps = 0;
    }

    /** Follows the sound, a little each time. */
    void nudge(double ms) {
        if (running() && at + ms >= 0 && (length == 0 || at + ms < length)) shown = at += ms;
    }

    /** 124 picture item 21. */
    int position() { return (int) at; }
    /** Time of the frame on screen. */
    double shown() { return shown; }
}
