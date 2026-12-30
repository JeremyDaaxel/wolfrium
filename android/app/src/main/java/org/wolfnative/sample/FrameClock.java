package org.wolfnative.sample;

/** Fixed simulation (FrameStep.rate, 60 Hz unless the game asks for less) on a display of any refresh rate. Timestamp the vsync, not the callback.
 * Balance is in nanoseconds times the rate, with a half-step bias to round to the nearest tick. */
final class FrameClock {
    private static final long SECOND = 1_000_000_000L;
    private long last = -1, balance;
    void reset() { last = -1; balance = 0; }
    /** Part of the turn under way that the screen has not reached yet: 1 just after a turn, near 0 before the next. */
    float behind() { return Math.min(1, Math.max(0, .5f - balance / (float) SECOND)); }
    int advance(long vsync, int multiplier) {
        if (last < 0) { last = vsync; return 0; }
        if (vsync <= last) return 0;
        long elapsed = Math.min(100_000_000L, vsync - last);
        last = vsync;
        balance += elapsed * FrameStep.rate * Math.min(4, Math.max(1, multiplier));
        int steps = (int)((balance + SECOND/2) / SECOND);
        balance -= steps * SECOND;
        return steps;
    }
}
