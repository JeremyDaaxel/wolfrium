package org.wolfnative.sample;

/**
 * Effect "Change Screen Color" (151), measured on the original player (screen_flash.json):
 * - Colour change: each channel (0..200, 100 = normal) moves linearly from the current value to the target over
 *   duration + 1 frames: progress (frame - command frame) / (duration + 1), so it first shows on the frame after the
 *   command and completes duration + 1 frames later (duration 0 = the next frame).
 * - Below 100 the map layer (tiles and characters) is multiplied by value/100; negative pictures are not darkened.
 * - Above 100, (value - 100) * 2.55 is added to everything under the positive pictures (background, map, negative
 *   pictures). Pictures numbered 0 or more are not affected (manual).
 * - Flash: the whole screen, positive pictures included, is blended towards min(255, 2.55 * value); the share is
 *   (duration + 1 - e) / (duration + 1) with e = 1 on the command frame, reaching 0 after `duration` frames.
 */
final class ScreenTone {
    private final float[] from = {100, 100, 100}, to = {100, 100, 100};
    private final int[] flash = {0, 0, 0};
    private long start, flashStart;
    private int time, flashTime;

    void reset() {
        java.util.Arrays.fill(from, 100); java.util.Arrays.fill(to, 100);
        start = flashStart = 0; time = flashTime = 0;
    }

    /** Colours the screen has or is going to, as a save keeps them (0..200). */
    int[] target() { return new int[]{Math.round(to[0]), Math.round(to[1]), Math.round(to[2])}; }
    void set(int channel, int value) { from[channel] = to[channel] = Math.max(0, Math.min(200, value)); }

    /** packed: byte 0 red, 1 green, 2 blue, 3 flash flag (editor: "Adjust Color: (Flash) R G B / n Frames"). */
    void command(int packed, int duration, long frame) {
        boolean isFlash = (packed >>> 24) != 0;
        for (int i = 0; i < 3; i++) {
            int value = Math.min(200, (packed >>> (i * 8)) & 255);
            if (isFlash) flash[i] = value;
            else { from[i] = tone(i, frame); to[i] = value; }
        }
        if (isFlash) { flashStart = frame; flashTime = Math.max(0, duration); }
        else { start = frame; time = Math.max(0, duration); }
    }

    /** Current channel value, 0..200. */
    float tone(int channel, long frame) {
        if (frame <= start) return from[channel];
        float p = Math.min(1, (frame - start) / (float) (time + 1));
        return from[channel] + (to[channel] - from[channel]) * p;
    }

    /** Multiplier for the map layer. */
    float multiply(int channel, long frame) { return Math.min(100, tone(channel, frame)) / 100f; }

    /** Amount (0..255) added under the positive pictures. */
    float add(int channel, long frame) { return Math.max(0, tone(channel, frame) - 100) * 2.55f; }

    /** The original renderer truncates the opacity before blending, even on the command tick. */
    int flashOpacity(long frame) {
        long e = frame - flashStart + FrameStep.step;
        if (flashTime <= 0 || e < 1 || e > flashTime) return 0;
        return (int) ((flashTime + 1L - e) * 255 / (flashTime + 1L));
    }

    float flashShare(long frame) { return flashOpacity(frame) / 255f; }

    /** Flash colour channel, 0..255. */
    float flashColor(int channel) { return Math.min(255, flash[channel] * 2.55f); }

    boolean multiplies(long frame) { for (int i = 0; i < 3; i++) if (tone(i, frame) < 100) return true; return false; }
    boolean adds(long frame) { for (int i = 0; i < 3; i++) if (tone(i, frame) > 100) return true; return false; }
}
