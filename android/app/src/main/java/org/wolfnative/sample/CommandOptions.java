package org.wolfnative.sample;

/** Packed WOLF command fields. Kept independent of Android for regression tests. */
final class CommandOptions {
    private CommandOptions() {}

    static int scrollOperation(int flags) { return flags & 15; }
    static boolean scrollWait(int flags) { return (flags & 0x100) != 0; }
    static int scrollUnit(int flags, int tileSize) { return (flags & 0x200) != 0 ? 1 : tileSize; }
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

    static int soundProcess(int flags) { return flags & 15; }
    static int soundKind(int flags) { return (flags >>> 4) & 15; }
    static int soundSource(int flags) { return (flags >>> 24) & 255; }
    static int soundEntry(int flags) { return (flags >>> 8) & 0xffff; }
}
