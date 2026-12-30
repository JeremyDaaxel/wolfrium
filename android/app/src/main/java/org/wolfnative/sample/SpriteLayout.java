package org.wolfnative.sample;

/** Character sheet layout from the WOLF 2.24 manual, pp. 124–125. */
final class SpriteLayout {
    final int patterns, directions, stride, idleMode;
    /** "x$.png": the whole image is the only cell (2.22 FUN_004787b0). */
    final boolean single;
    SpriteLayout(String filename, int patterns, int directions) {
        this.patterns = patterns == 5 ? 5 : 3;
        this.directions = directions == 4 ? 4 : 8;
        // The suffix is case-sensitive in Game.exe while the extension is not (
        // name_rule, Ane Kasegi 2.22): "xT.png"/"xT.PNG" and "xTX.png" switch layout, "xt", "xtx", "xTx" and "xtX" do
        // not. Ane Kasegi's 56_birgit.png was read as a "T" sheet: 18 px cells instead of 24, cutting her sprite.
        String stem = filename.replaceFirst("\\.[^./\\\\]*$", "");
        single = stem.endsWith("$");
        idleMode = stem.endsWith("TX") ? 2 : stem.endsWith("T") ? 1 : 0;
        stride = this.patterns + (idleMode == 2 ? this.patterns : idleMode);
    }
    /**
     * Left edge of the cell relative to the tile, in game pixels. The player centres in raster pixels with integer
     * halves: a 25 px cell on 32 px tiles starts at 4 in WOLF 2 at 640x480, and at -4.5
     * on 16 px tiles in WOLF 3 at 320x240, whose raster is doubled (factor 2).
     */
    static float left(int tile, int cellWidth, int factor) { return ((tile * factor) / 2 - (cellWidth * factor) / 2) / (float) factor; }
    /**
     * Character position in game pixels from movement units (4 per pixel): the player rounds up. A jump of one tile
     * (9 units a frame on 32 px tiles) is drawn at 3, 5, 7, 9, 12 ... pixels in both directions (frames-*.json).
     */
    static float snap(float pixels) { return (float) Math.ceil(pixels - 1e-3f); }
    /** Top edge of the cell relative to the tile: the feet stand on the tile's bottom edge. */
    static int top(int tile, int cellHeight) { return tile - cellHeight; }
    /**
     * Precise-unit offset applied when the event is placed, from the flags of its first page only:
     * 64 half a tile up; 128 half a tile left, only in WOLF 3 (2.2961 and Ane Kasegi ignore it). Later page changes do
     * not move the event, and the sprite is drawn at the position.
     */
    static int[] placement(int firstPageFlags, boolean wolf3) {
        return new int[]{wolf3 && (firstPageFlags & 128) != 0 ? -1 : 0, (firstPageFlags & 64) != 0 ? -1 : 0};
    }
    int columns() { return single ? 1 : stride * (directions == 8 ? 2 : 1); }
    int rows() { return single ? 1 : 4; }
    // 124/20 is the one-based cell in the whole sheet. 124/16 omits the direction bank.
    int cell(int direction, int pattern, boolean moving) {
        if (single) return 1;
        return row(direction) * columns() + column(direction, pattern, moving) + 1;
    }

    /** Route and 290 changes share the same movement settings. 124/26 reads only base opacity. */
    static class ActorSettings {
        int speed = -1, moveFrequency = -1, animFrequency = -1, opacity = 255;
        int direction = 2, flagMask, flagBits;
        private int offsetFrom, offsetTo, offsetDuration;
        private long offsetStart;

        void option(int bit, boolean on) { flagMask |= bit; flagBits = on ? flagBits | bit : flagBits & ~bit; }
        int flags(int base) { return (base & ~flagMask) | flagBits; }

        void setEffect(int flags, int value, int duration, long frame) {
            switch (flags) {
                case 0x41:
                    offsetFrom = offset(frame);
                    offsetTo = Math.max(-255, Math.min(255, value));
                    offsetStart = frame;
                    offsetDuration = duration;
                    break;
                case 0x91:
                    if (value >= 1 && value <= 9 && value != 5) direction = value;
                    break;
                case 0xd1: option(8, value != 0); break;
                case 0xf1: speed = Math.max(0, Math.min(6, value)); break;
                case 0x101: moveFrequency = Math.max(0, Math.min(6, value)); break;
                case 0x111: animFrequency = Math.max(0, Math.min(6, value)); break;
                default: throw new IllegalArgumentException("Actor effect " + flags);
            }
        }

        private int offset(long frame) {
            long elapsed = Math.max(0, frame - offsetStart);
            if (elapsed >= offsetDuration) return offsetTo;
            return offsetTo + (int)((offsetFrom - offsetTo) * (offsetDuration - elapsed) / offsetDuration);
        }

        int drawOpacity(int base, long frame) { return Math.max(0, Math.min(255, base + offset(frame))); }
    }
    int row(int direction) {
        if (directions == 4 && (direction & 1) != 0) return direction <= 3 ? 0 : 3;
        switch (direction) { case 4: case 3: return 1; case 6: case 7: return 2; case 8: case 9: return 3; default: return 0; }
    }
    int column(int direction, int pattern, boolean moving) {
        int bank = directions == 8 && (direction == 1 || direction == 3 || direction == 7 || direction == 9) ? stride : 0;
        return bank + patternIndex(pattern, moving);
    }
    // 124/16 reports the pattern within the strip, excluding the diagonal direction bank.
    int patternIndex(int pattern, boolean moving) {
        // Patterns 4 and 5 (route 56/57) on a 3-pattern sheet draw columns 3 and 4 as they are (frames-*.json).
        // The cells run on through the whole sheet: a page's pattern 6 is the next row's first cell.
        // T and TX sheets add their offset to the raw pattern too (2.22 FUN_00458580, 124/16); a T sheet stands on column 0.
        int frame = pattern >= 0 ? pattern : Math.floorMod(pattern, patterns);
        if (idleMode == 1) frame = moving ? frame + 1 : 0;
        else if (idleMode == 2 && moving) frame += patterns;
        return frame;
    }
    /** Per-actor counter in quarter ticks. WOLF 2.20 (0083f3c0), 2.22 (00443270).
     * Crossing a tile boundary or turning does not restart the stride. */
    static final class Walk {
        private static final int[] THREE = {0, 6, 10, 16, 24, 60, 84};
        private static final int[] FIVE = {0, 3, 5, 8, 12, 40, 63};
        private int elapsed, phase, stopped = 2, shown = -1;
        void reset() { elapsed = phase = 0; stopped = 2; shown = -1; }
        boolean walking() { return stopped <= 1; }
        // Events can query the new target before advance() runs. The hero retains the
        // walking state on arrival and one tick later. A map event drops it earlier.
        boolean queryWalking(boolean travelling, boolean hero, int item) {
            return travelling || (hero ? walking() : item == 16 && stopped == 0);
        }
        /** A route pattern drawn at once (WOLF 3, WolfCompatibility.immediateRoutePattern). */
        void show(int pattern) { shown = pattern; }
        int shown() { return shown; }
        /**
         * One frame of the animation timer (2.22 FUN_00443270, +0x140). standing is the frames-standing counter (+0x64)
         * after this frame's movement, which counts the arrival frame. At each step the drawn pattern (+0x4a) is latched:
         * the next cycle frame while walking or idle-animating, otherwise the still pattern (+0x4c) of that moment.
         */
        void tick(int count, int frequency, boolean moving, boolean idleAnim, boolean moveAnim, int still, int standing) {
            stopped = moving ? 0 : Math.min(2, stopped + 1);
            if (shown < 0) shown = still; // the page's pattern, drawn until the first animation step
            if (moving && moveAnim) elapsed += 4 * FrameStep.step;
            else if (idleAnim) elapsed += 3 * FrameStep.step;
            else if (!moving && pattern(count, still) != still) elapsed += 4 * FrameStep.step;
            else return;
            int[] limits = count == 5 ? FIVE : THREE;
            if (elapsed <= 4 * limits[Math.max(0, Math.min(6, frequency))]) return;
            elapsed = 0;
            boolean cycling = idleAnim || standing <= FrameStep.step;
            phase = cycling ? (phase + 1) % (count == 5 ? 8 : 4) : 0;
            shown = cycling ? idleFrame(phase, 1, count) : still;
        }
        int pattern(int count, int still) {
            return shown >= 0 ? shown : still;
        }
    }
    static int idleFrame(long time, int interval, int patterns) {
        int n = patterns == 5 ? 5 : 3, period = 2 * (n - 1);
        int phase = (int) ((time / Math.max(1, interval) + n / 2) % period);
        return phase < n ? phase : period - phase;
    }
}
