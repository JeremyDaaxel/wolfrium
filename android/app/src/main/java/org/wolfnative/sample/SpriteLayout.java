package org.wolfnative.sample;

/** Character sheet layout from the WOLF 2.24 manual, pp. 124–125. */
final class SpriteLayout {
    final int patterns, directions, stride, idleMode;
    SpriteLayout(String filename, int patterns, int directions) {
        this.patterns = patterns == 5 ? 5 : 3;
        this.directions = directions == 4 ? 4 : 8;
        // The suffix is case-sensitive in Game.exe while the extension is not (
        // name_rule, Ane Kasegi 2.22): "xT.png"/"xT.PNG" and "xTX.png" switch layout, "xt", "xtx", "xTx" and "xtX" do
        // not. Ane Kasegi's 56_birgit.png was read as a "T" sheet: 18 px cells instead of 24, cutting her sprite.
        String stem = filename.replaceFirst("\\.[^./\\\\]*$", "");
        idleMode = stem.endsWith("TX") ? 2 : stem.endsWith("T") ? 1 : 0;
        stride = this.patterns + (idleMode == 2 ? this.patterns : idleMode);
    }
    int columns() { return stride * (directions == 8 ? 2 : 1); }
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
        int frame = Math.floorMod(pattern, patterns);
        if (idleMode == 1) frame = moving ? frame + 1 : 0;
        else if (idleMode == 2 && moving) frame += patterns;
        return frame;
    }
    /** Per-actor counter in quarter ticks. WOLF 2.20 (0083f3c0), 2.22 (00443270).
     * Crossing a tile boundary or turning does not restart the stride. */
    static final class Walk {
        private static final int[] THREE = {0, 6, 10, 16, 24, 60, 84};
        private static final int[] FIVE = {0, 3, 5, 8, 12, 40, 63};
        private int elapsed, phase, stopped = 2;
        private boolean cycling;
        void reset() { elapsed = phase = 0; stopped = 2; cycling = false; }
        boolean walking() { return stopped <= 1; }
        // Events can query the new target before advance() runs. The hero retains the
        // walking state on arrival and one tick later. A map event drops it earlier.
        boolean queryWalking(boolean travelling, boolean hero, int item) {
            return travelling || (hero ? walking() : item == 16 && stopped == 0);
        }
        void tick(int count, int frequency, boolean moving, boolean idleAnim, boolean moveAnim, int still) {
            stopped = moving ? 0 : Math.min(2, stopped + 1);
            if (moving && moveAnim) elapsed += 4;
            else if (idleAnim) elapsed += 3;
            else if (!moving && pattern(count, still) != still) elapsed += 4;
            else return;
            int[] limits = count == 5 ? FIVE : THREE;
            if (elapsed <= 4 * limits[Math.max(0, Math.min(6, frequency))]) return;
            elapsed = 0;
            cycling = idleAnim || walking();
            phase = cycling ? (phase + 1) % (count == 5 ? 8 : 4) : 0;
        }
        int pattern(int count, int still) {
            return cycling ? idleFrame(phase, 1, count) : still;
        }
    }
    static int idleFrame(long time, int interval, int patterns) {
        int n = patterns == 5 ? 5 : 3, period = 2 * (n - 1);
        int phase = (int) ((time / Math.max(1, interval) + n / 2) % period);
        return phase < n ? phase : period - phase;
    }
}
