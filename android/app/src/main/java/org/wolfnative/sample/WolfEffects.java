package org.wolfnative.sample;

/**
 * Effect timing and shapes measured on the original WOLF player (Game.exe ver2.23);
 * the measurements are kept and checked by
 * Frames are counted from the frame the command runs: elapsed 1 is that same frame (its result is already drawn).
 */
final class WolfEffects {
    private WolfEffects() { }

    /**
     * 290 Effect, Shake (pictures; manual: "Shakes ... a specific number of times, with extent Shake X / Shake Y.
     * The shorter the 1x Duration is, the faster"). Measured: each time is a swing out and back of 2*duration frames;
     * out: ceil(A*q/d), back: floor(A*(d-q)/d), q = 1..d. The last swing goes to +, earlier ones alternate. 0 times = none.
     * Returns the offset {x, y}.
     */
    static int[] shake(int ax, int ay, int duration, int times, long elapsed) {
        int d = Math.max(1, duration);
        if (times <= 0 || elapsed < 1 || elapsed > 2L * d * times) return new int[]{0, 0};
        long i = elapsed - 1;
        int swing = (int) (i / (2L * d)), q = (int) (i % (2L * d)) + 1;
        int sign = (times - 1 - swing) % 2 == 0 ? 1 : -1;
        return new int[]{sign * swingDistance(Math.abs(ax), d, q) * Integer.signum(ax == 0 ? 1 : ax),
                         sign * swingDistance(Math.abs(ay), d, q) * Integer.signum(ay == 0 ? 1 : ay)};
    }

    private static int swingDistance(int a, int d, int q) {
        return q <= d ? (int) ((a * (long) q + d - 1) / d) : (int) (a * (long) (2 * d - q) / d);
    }

    /**
     * 290 Effect, Flash (pictures: RGB added to "Color", range +-200). Measured: the added amount fades linearly over
     * `time` frames and the command frame already shows (time-1)/time of it; time 0 does nothing.
     */
    static float flash(int amount, int time, long elapsed) {
        if (time <= 0 || elapsed < 1 || elapsed >= time) return 0;
        return amount * (time - elapsed) / (float) time;
    }

    /** Linear change from `from` to `to` over `time` frames; the command frame shows 1/time of it (Color Correct). */
    static float ramp(float from, float to, int time, long elapsed) {
        if (elapsed < 1) return from;
        if (time <= 0 || elapsed >= time) return to;
        return from + (to - from) * elapsed / time;
    }

    /** Picture colour channel (manual: 100 = unchanged, 0..200) to the multiplier applied to the image. */
    static float colorScale(float percent) { return Math.max(0, Math.min(200, percent)) / 100f; }

    /**
     * 290 Effect, Blink A (Flicker): "transitions between pre-color-change and post-color-change". Measured: the share of
     * the RGB amount is |(elapsed mod 2i) - i| / i (full on the frame before the command, 0 after i frames, full again
     * after 2i). Interval 0 stops it (manual).
     */
    static float blinkA(int interval, long elapsed) {
        if (interval <= 0 || elapsed < 1) return 0;
        long m = elapsed % (2L * interval);
        return Math.abs(m - interval) / (float) interval;
    }

    /** 290 Effect, Blink B (Auto-Flash): a flash of `interval` frames restarted every interval: (i - elapsed mod i) / i. */
    static float blinkB(int interval, long elapsed) {
        if (interval <= 0 || elapsed < 1) return 0;
        return (interval - elapsed % interval) / (float) interval;
    }

    /** 290 Auto-Enlarge: grow over `interval`, shrink over the same span, rest, repeat (Game.exe 2.23). */
    static float pulse(int amount, int interval, int rest, long elapsed) {
        if (interval <= 0 || elapsed < 1) return 1;
        long period = 2L * interval + Math.max(0, rest);
        long phase = (elapsed - 1) % period + 1;
        float share = phase <= interval ? phase / (float) interval
            : phase <= 2L * interval ? (2L * interval - phase) / (float) interval : 0;
        return Math.max(0, 1 + amount * share / 100f);
    }

    /** Map shake displacement for the eight power/speed pairs captured on Game.exe 2.23. */
    /**
     * 280 Shake Screen, one axis, as Game.exe 2.22 runs it (set FUN_0044afb0, per frame FUN_0044b0a0, applied in
     * FUN_0044b650). P = 2^power, S = 2^speed (stored values 0..), timer = duration + 1. The offset moves by
     * P*S*dir*64/10 per frame in 1/128 units and turns back beyond +-128*P; once the timer is below 2 it stops at the
     * next zero crossing. Screen offset = offset * tileSize / 2048. Reproduces the earlier measurements (power 4 speed 1:
     * quarter 21 frames, 21 px at tile 40; power 5 speed 3: 6 frames, 48 px).
     */
    static final class Shake {
        int p, s, timer, offset, dir = 1;

        void start(int power, int speed, int duration) {
            p = 1 << Math.min(30, Math.max(0, power)); s = 1 << Math.min(30, Math.max(0, speed));
            timer = duration + 1; dir = 1;
        }

        void stop() { timer = 0; }

        void reset() { timer = 0; offset = 0; dir = 1; }

        void step() {
            if (timer <= 0 && offset == 0) return;
            int delta = p * s * dir * 64 / 10;
            if (timer < 2 && (long) (offset + delta) * offset < 1) offset = 0;
            else offset += delta;
            if (offset > p * 128) dir = -1;
            if (offset < -p * 128) dir = 1;
            if (timer > 0) timer--;
        }

        int pixels(int tileSize) { return offset * tileSize / 2048; }
    }

    /** Character flash is fully applied on the command frame (unlike the measured picture flash). */
    static float characterFlash(int duration, long elapsed) {
        return duration <= 0 || elapsed < 0 || elapsed >= duration ? 0 : (duration - elapsed) / (float) duration;
    }

    static float characterBlinkA(int interval, long elapsed) {
        if (interval <= 0 || elapsed < 0) return 0;
        long phase = elapsed % (2L * interval);
        return Math.abs(phase - interval) / (float) interval;
    }

    static float characterBlinkB(int interval, long elapsed) {
        if (interval <= 0 || elapsed < 0) return 0;
        return (interval - elapsed % interval) / (float) interval;
    }

    /** Manual p.93: One restores the picture's own pattern after a pass; Loop wraps; Round Trip reverses. */
    static int pattern(int mode, int original, int from, int to, int interval, long elapsed) {
        if (interval <= 0 || elapsed < 0) return original;
        int span = Math.abs(to - from) + 1;
        if (span <= 1) return mode == 8 && elapsed >= interval ? original : from;
        long step = elapsed / interval;
        if (mode == 8 && step >= span) return original;
        long offset;
        if (mode == 10) {
            long period = 2L * (span - 1);
            offset = step % period;
            if (offset >= span) offset = period - offset;
        } else offset = step % span;
        return from + Integer.signum(to - from) * (int) offset;
    }
}
