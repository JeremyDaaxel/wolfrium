package org.wolfnative.sample;

/** Packed WOLF command fields. Kept independent of Android for regression tests. */
final class CommandOptions {
    private CommandOptions() {}

    static int scrollOperation(int flags) { return flags & 15; }
    static boolean scrollWait(int flags) { return (flags & 0x100) != 0; }
    static int scrollUnit(int flags, int tileSize) { return (flags & 0x200) != 0 ? 1 : tileSize; }
    static boolean scrollInstant(int flags) { return ((flags >>> 4) & 15) == 8; }
    static int scrollFrames(int flags, float distance) {
        int speed = (flags >>> 4) & 15;
        if (speed == 8 || distance == 0) return 0;
        // Measured with isolated 281 probes in the original WOLF 2.22 player:
        // 16 px takes 32 frames at speed 0, 16 at 1, 8 at 2, 4 at 3, and 2 at 4.
        // Speeds 5-10 follow the same doubling progression (9/10: 32x/64x).
        float[] pixelsPerFrame = {.5f, 1, 2, 4, 8, 16, 32, 64, 0, 128, 256};
        if (speed >= pixelsPerFrame.length) throw new IllegalArgumentException("Scroll speed " + speed);
        return (int) Math.ceil(Math.abs(distance) / pixelsPerFrame[speed]);
    }

    /**
     * 281 speed of one axis: the speed's pixels per frame along the move, shared out in proportion to the axis's part
     * of its length and rounded down to quarter pixels. Measured on 2.2961 and 3.691 (
     *): 96x64 px at speed 3 moves 3.25 and 2 px per frame, 37x-13 at speed 4 moves 7.5 and 2.5.
     * Speed 8 is instant (0 = no animation).
     */
    static float scrollRate(int flags, float axis, float other) {
        int speed = (flags >>> 4) & 15;
        if (speed == 8 || axis == 0) return 0;
        float[] pixelsPerFrame = {.5f, 1, 2, 4, 8, 16, 32, 64, 0, 128, 256};
        if (speed >= pixelsPerFrame.length) throw new IllegalArgumentException("Scroll speed " + speed);
        double length = Math.hypot(axis, other);
        return (float) Math.max(.25, Math.floor(pixelsPerFrame[speed] * Math.abs(axis) / length * 4) / 4); // never still (case 17)
    }

    /** Frames one axis needs at that rate; never less than a quarter pixel. */
    static int scrollFrames(int flags, float distance, float rate) {
        if (distance == 0 || ((flags >>> 4) & 15) == 8) return 0;
        if (rate == 0) rate = .25f;
        return (int) Math.ceil(Math.abs(distance) / rate - 1e-4);
    }

    static int soundProcess(int flags) { return flags & 15; }
    static int soundKind(int flags) { return (flags >>> 4) & 15; }
    static int soundSource(int flags) { return (flags >>> 24) & 255; }
    static int soundEntry(int flags) { return (flags >>> 8) & 0xffff; }
}
