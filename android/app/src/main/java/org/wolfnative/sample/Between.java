package org.wolfnative.sample;

/**
 * "Unlock FPS" (options, off by default): the game keeps its own turns per second, and a screen with a higher refresh rate
 * shows the way from the turn before to this one. Only what is painted changes, never the state of the game.
 */
final class Between {
    private Between() {}
    /** Whole pixels to go back from `now`, `behind` (0 to 1) of the turn short of it; a longer way than `limit` is a jump. */
    static int pixels(float now, float was, float behind, float limit) {
        float d = now - was;
        if (behind <= 0 || !(Math.abs(d) <= limit)) return 0; // also when `was` is not known (NaN)
        int back = (int) (Math.abs(d) * behind + .5f);
        return d < 0 ? -back : back;
    }
    /** The same without rounding, for sizes and angles. */
    static float part(float now, float was, float behind, float limit) {
        float d = now - was;
        return behind <= 0 || !(Math.abs(d) <= limit) ? 0 : d * behind;
    }
}
