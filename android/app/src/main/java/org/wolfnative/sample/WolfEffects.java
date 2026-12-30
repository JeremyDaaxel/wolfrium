package org.wolfnative.sample;

/**
 * Effect timing and shapes measured on the original WOLF player (Game.exe ver2.23);
 * the measurements are kept and checked by
 * Frames are counted from the frame the command runs: elapsed 1 is that same frame (its result is already drawn).
 */
final class WolfEffects {
    // Picture 290/21 and 22 adjust hue in degrees, then saturation and lightness in 255ths.
    // 22 replaces hue instead of rotating it. 24 inverts only the colour channels.
    static int convertPixel(int argb, int effect, int hue, int saturation, int lightness) {
        if (effect == 24) return argb ^ 0x00ffffff;
        if ((argb >>> 24) == 0) return argb;
        int r = argb >> 16 & 255, g = argb >> 8 & 255, b = argb & 255;
        int hi = Math.max(r, Math.max(g, b)), lo = Math.min(r, Math.min(g, b)), d = hi - lo;
        float mid = (hi + lo) * .5f, h = 0;
        if (effect == 22) h = Math.max(0, Math.min(360, hue)) / 60f;
        else if (d != 0) {
            h = r == hi ? (g - b) / (float)d : g == hi ? 2 + (b - r) / (float)d : 4 + (r - g) / (float)d;
            h = (h + hue / 60f) % 6;
            if (h < 0) h += 6;
        }
        // The lightness first, towards black or white; then the saturation, of what that lightness allows (
        // filters, 21 and 22: 255 multiplies it by six, at most to a full colour).
        float light = Math.max(-255, Math.min(255, lightness)) / 255f, chroma = d * (1 - Math.abs(light));
        mid += light * (light < 0 ? mid : 255 - mid);
        chroma = saturation <= 0 ? chroma * Math.max(0, 255f + saturation) / 255f
                : Math.min(2 * Math.min(mid, 255 - mid), chroma * (1 + Math.min(255, saturation) * 5 / 255f));
        float low = mid - chroma * .5f;
        int a = Math.round(low + chroma), z = Math.round(low);
        int x = Math.round(low + chroma * (1 - Math.abs(h % 2 - 1)));
        switch ((int)h) {
            case 1: r = x; g = a; b = z; break;
            case 2: r = z; g = a; b = x; break;
            case 3: r = z; g = x; b = a; break;
            case 4: r = x; g = z; b = a; break;
            case 5: r = a; g = z; b = x; break;
            default: r = a; g = x; b = z; break;
        }
        return (argb & 0xff000000) | r << 16 | g << 8 | b;
    }

    private WolfEffects() { }

    /**
     * 290 Effect, Shake (pictures; manual: "Shakes ... a specific number of times, with extent Shake X / Shake Y.
     * The shorter the 1x Duration is, the faster"). Measured: each time is a swing out and back of 2*duration frames;
     * out: ceil(A*q/d), back: floor(A*(d-q)/d), q = 1..d. The last swing goes to +, earlier ones alternate. 0 times = none.
     * Returns the offset {x, y}.
     */
    private static final int[] STILL = {0, 0}; // only read
    static int[] shake(int ax, int ay, int duration, int times, long elapsed) {
        int d = Math.max(1, duration);
        if (times <= 0 || elapsed < 1 || elapsed > 2L * d * times) return STILL;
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
    static float pulseFlash(int amount, int time, long elapsed) {
        int half = time / 2;
        long left = time - elapsed;
        if (half <= 0 || elapsed < 1 || left <= 0) return 0;
        amount = Math.max(-200, Math.min(200, amount)); // 300 flashes like 200 (pulse)
        return amount / 2 * (half - Math.abs(left - half)) / (float) half;
    }

    /** 290 type 26 on pictures: [old minimum, old maximum] becomes [new minimum, new maximum] (3.69; levels). */
    static int[] levels(int oldLow, int oldHigh, int newLow, int newHigh) {
        int[] table = new int[256];
        int low = Math.min(oldLow, oldHigh), span = Math.max(1, oldHigh - low), base = Math.min(newLow, newHigh);
        for (int i = 0; i < 256; i++) {
            float t = Math.max(0, Math.min(1, (i - low) / (float) span));
            table[i] = Math.max(0, Math.min(255, (int) Math.floor(base + t * (newHigh - base) + .5f)));
        }
        return table;
    }

    /**
     * 290 type 23 on pictures: the Gaussian of the player's library, first along the rows and then along the columns, on
     * colours already multiplied by their opacity; the border repeats. 3 more pairs of neighbours up to 7, 7 up to 11 and
     * 15 from there. Within 1 of 3.69 for strengths 1 to 16 (blur).
     */
    static android.graphics.Bitmap blur(android.graphics.Bitmap source, int strength) {
        int w = source.getWidth(), h = source.getHeight(), pairs = strength < 8 ? 4 : strength < 12 ? 8 : 16;
        double c = 5.0 / (Math.min(strength, 16) * (strength + 1.0)), total = 1;
        double[] weight = new double[pairs];
        for (int i = 0; i < pairs; i++) { weight[i] = Math.exp(-c * i * i); if (i > 0) total += 2 * weight[i]; }
        int[] k = new int[pairs]; // of 1/65536, the outer ones for each of the two neighbours
        for (int i = 0; i < pairs; i++) k[i] = (int) Math.round(weight[i] / total * (i == 0 ? 65536 : 32768));
        int[] in = new int[w * h], out = new int[w * h];
        source.getPixels(in, 0, w, 0, 0, w, h);
        for (int i = 0; i < in.length; i++) {
            int v = in[i], a = v >>> 24;
            if (a < 255) in[i] = a << 24 | ((v >> 16 & 255) * a + 127) / 255 << 16 | ((v >> 8 & 255) * a + 127) / 255 << 8 | ((v & 255) * a + 127) / 255;
        }
        pass(in, out, w, h, 1, w, k);
        pass(out, in, h, w, w, 1, k);
        for (int i = 0; i < in.length; i++) {
            int v = in[i], a = v >>> 24;
            if (a > 0 && a < 255) in[i] = a << 24 | Math.min(255, ((v >> 16 & 255) * 255 + a / 2) / a) << 16 | Math.min(255, ((v >> 8 & 255) * 255 + a / 2) / a) << 8 | Math.min(255, ((v & 255) * 255 + a / 2) / a);
        }
        return android.graphics.Bitmap.createBitmap(in, w, h, android.graphics.Bitmap.Config.ARGB_8888);
    }

    /** One direction: `n` pixels apart `step`, on `lines` lines apart `next`. */
    private static void pass(int[] in, int[] out, int n, int lines, int step, int next, int[] k) {
        int m = 2 * k.length - 2;
        long[] row = new long[n + 2 * m]; // the four channels, 16 bits each
        for (int l = 0; l < lines; l++) {
            int at = l * next;
            for (int i = 0; i < n + 2 * m; i++) {
                int v = in[at + Math.max(0, Math.min(n - 1, i - m)) * step];
                row[i] = (long) (v >>> 24) << 48 | (long) (v >> 16 & 255) << 32 | (long) (v >> 8 & 255) << 16 | v & 255;
            }
            for (int i = 0; i < n; i++, at += step) {
                long v = row[i + m], w = k[0];
                long a = (v >>> 48) * w, r = (v >> 32 & 0xffff) * w, g = (v >> 16 & 0xffff) * w, b = (v & 0xffff) * w;
                for (int q = 1; q < k.length; q++) {
                    int o = 2 * q;
                    v = row[i + m - o] + row[i + m - o + 1] + row[i + m + o - 1] + row[i + m + o]; w = k[q];
                    a += (v >>> 48) * w; r += (v >> 32 & 0xffff) * w; g += (v >> 16 & 0xffff) * w; b += (v & 0xffff) * w;
                }
                out[at] = (int) Math.min(255, a + 32768 >> 16) << 24 | (int) Math.min(255, r + 32768 >> 16) << 16
                    | (int) Math.min(255, g + 32768 >> 16) << 8 | (int) Math.min(255, b + 32768 >> 16);
            }
        }
    }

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

    /** The same for shift, Zoom and Color Correct: without time they are there at once, also for what reads them in the frame of
     * their command. Angle, opacity and inner shift wait for the next one (instant, 3.739). */
    static float rampAtOnce(float from, float to, int time, long elapsed) { return time <= 0 && elapsed == 0 ? to : ramp(from, to, time, elapsed); }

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
        return Math.max(0, 1 + pulseAmount(amount, interval, rest, elapsed) / 100f);
    }

    /** Zoom points the pulse adds to the picture's own zoom: 150 % with +130 % draws at 280 % (cell 29). */
    static float pulseAmount(int amount, int interval, int rest, long elapsed) {
        if (interval <= 0 || elapsed < 1) return 0;
        long period = 2L * interval + Math.max(0, rest);
        long phase = (elapsed - 1) % period + 1;
        float share = phase <= interval ? phase / (float) interval
            : phase <= 2L * interval ? (2L * interval - phase) / (float) interval : 0;
        return amount * share;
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
            int delta = p * s * dir * 64 / FrameStep.step / 10;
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
