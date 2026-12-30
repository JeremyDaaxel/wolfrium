package org.wolfnative.sample;

/** The frame rate a game asks for (Game.dat setting 4, 60 or 30). The original runs that many turns per second and takes
 *  60 / rate off its timers on each one (2.22 DAT_0084b244): waits, movement, pictures and screen tones keep their time, while
 * map scrolls, the 290 effects and system variable 28 count turns. */
final class FrameStep {
    /** Turns per second, and sixtieths of a second in a turn. The frame counters of the engine count sixtieths. */
    static int rate = 60, step = 1;
    private FrameStep() {}

    static void set(int fps) {
        rate = fps < 1 || fps > 60 ? 60 : fps;
        step = 60 / rate;
    }

    /** Turns that fit between two frames. */
    static long turns(long frames) { return Math.floorDiv(frames, step); }
}
