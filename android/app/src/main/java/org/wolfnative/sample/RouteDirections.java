package org.wolfnative.sample;

/** WOLF routes select a movement vector independently of the character sheet.
 * Measured. Game.exe 00485d00, 00485e20, 00485f80 and 0044e2e0. */
final class RouteDirections {
    private static final int[] STEPS = {2,4,6,8,1,3,7,9};
    private static final int[] LOOK = {8,6,4,2,1,3,7,9};
    private static final int[] CLOCKWISE = {0,4,1,2,7,0,3,8,9,6};
    private static final int[] COUNTER = {0,2,3,6,1,0,9,4,7,8};

    static int randomStep(Memory.WolfRandom random, int directions) {
        return STEPS[random.nextInt(directions == 4 ? 4 : 8)];
    }

    // Autonomous movement mode 2 (0044bba0). The forward step and the rest
    // consume only the first roll. The random step consumes a second one.
    static int autonomous(Memory.WolfRandom random) {
        int roll = random.nextInt(6);
        return roll < 4 ? 16 : roll == 4 ? 19 : -1;
    }

    static int facing(int from, int to, int spriteDirections) {
        if (spriteDirections != 4 || (to & 1) == 0) return to;
        // On a diagonal, reverse a facing horizontal component, otherwise use vertical.
        if ((to == 1 || to == 7) && from == 6) return 4;
        if ((to == 3 || to == 9) && from == 4) return 6;
        return to < 5 ? 2 : 8;
    }

    static int turn(int code, int from, int spriteDirections, int moveDirections, Memory.WolfRandom random) {
        if (code >= 8 && code <= 15) return facing(from, STEPS[code-8], spriteDirections);
        if (code == 25) return facing(from, LOOK[random.nextInt(moveDirections == 4 ? 4 : 8)], spriteDirections);
        if (code == 24) code = 22 + random.nextInt(2);
        if (from < 1 || from > 9 || from == 5) return from;
        int[] turns = code == 22 ? CLOCKWISE : COUNTER;
        return spriteDirections == 4 ? turns[turns[from]] : turns[from];
    }
}
