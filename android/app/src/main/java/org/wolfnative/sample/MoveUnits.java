package org.wolfnative.sample;

/**
 * Character movement as Game.exe does it (2.22 FUN_00443770): positions are kept in units of a quarter pixel, the
 * target of a character is its precise (half tile) coordinate * 2 * tile size, and every frame each axis moves toward
 * the target by the amount of the character's move speed, taken from Game.dat (the 7 pairs after the first u16;
 * 1,2,4,8,16,32,64 for 16-pixel tiles, 2,5,10,20,40,80,160 for 40-pixel tiles). Measured in 2.0x and 2.20
 * (move_speed).
 */
final class MoveUnits {
    /** Units per frame for speeds 0..6. pairs: Game.dat values (two per speed), or null for the editor's defaults. */
    static int[] table(int[] pairs, int tile) {
        int[] t = new int[7];
        for (int s = 0; s < 7; s++) t[s] = pairs != null && pairs.length >= 14 ? pairs[s * 2] : (tile << s) / 16;
        return t;
    }

    /** Units of one precise (half tile) step. */
    static int perHalfTile(int tile) { return tile * 2; }

    // Route 47 uses the next N updates for the wait. The following operation runs on N+1.
    // N is time like any other wait, not turns (FrameStep; route-slow).
    static int turns(int frames) { return (Math.max(0, frames) + FrameStep.step - 1) / FrameStep.step; }
    static long afterWait(long now, int frames) { return now + 1 + turns(frames); }

    /** Route 21, WOLF 2.22 FUN_00485b50, 00478430 and the screen Y calculation preceding 00478410.
     * dx/dy are precise (half-tile) units. Even a stationary jump owns the actor until landing. */
    static final class Jump {
        private int peak, remaining;

        void start(int dx, int dy, int speed) {
            peak = (15 + (int) Math.hypot(dx, dy) - speed) / 2;
            remaining = 2 * peak;
        }

        void reset() { remaining = 0; }
        boolean active() { return remaining > 0; }
        void tick() { remaining = Math.max(0, remaining - FrameStep.step); }

        // Tick first. The last step lands exactly on the target, including for negative deltas.
        int position(int current, int target) {
            return (int) (((long) current * remaining + target) / (remaining + 1));
        }

        int lift(int tile) {
            if (remaining == 0) return 0;
            return 3 * remaining * (2 * peak - remaining) / Math.max(1, 160 / tile);
        }
    }

    /** One frame on one axis. */
    static int advance(int position, int target, int delta) {
        if (position < target) return Math.min(target, position + delta);
        if (position > target) return Math.max(target, position - delta);
        return position;
    }
}
