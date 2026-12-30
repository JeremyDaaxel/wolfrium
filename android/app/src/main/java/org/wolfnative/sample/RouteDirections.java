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

    // Autonomous movement mode 3, approach the hero (2.22 0044bc00). Closer than 20 half tiles (|dx|+|dy|): one roll,
    // 0..3 a step towards the hero (route 17), 4 a random step (16), 5 a step forward (19). Farther: only a random
    // step, without that roll. Measured: 32 half tiles away the event
    // wandered near its start on 2.22 and never closed in.
    static int approach(Memory.WolfRandom random, int dx, int dy) {
        if (Math.abs(dx) + Math.abs(dy) >= 20) return 16;
        int roll = random.nextInt(6);
        return roll < 4 ? 17 : roll == 4 ? 16 : 19;
    }

    /**
     * Route 17, a step towards the hero (2.22 0044e420, 3.69 009e2c70: the same rule). dx, dy = event - hero.
     * Not a path search: with 8 move directions a diagonal when both axes differ, otherwise the one that does, and no
     * second try when blocked. With 4, the axis with the larger distance, and the other one only if the first did not
     * move; on a tie one roll, even = horizontal. Returns the direction to try first and the fallback (0 = none).
     */
    static int[] toward(Memory.WolfRandom random, int dx, int dy, int moveDirections) {
        if (dx == 0 && dy == 0) return new int[]{0, 0};
        int horizontal = dx < 1 ? 6 : 4, vertical = dy < 1 ? 2 : 8;
        if (moveDirections == 8) {
            if (dx != 0 && dy != 0) return new int[]{dx < 1 ? (dy < 1 ? 3 : 9) : (dy < 1 ? 1 : 7), 0};
            return new int[]{dx != 0 ? horizontal : vertical, 0};
        }
        if (moveDirections != 4) return new int[]{0, 0};
        int ax = Math.abs(dx), ay = Math.abs(dy);
        if (ax == ay) { if ((random.nextInt(2)) == 0) ax++; else ay++; }
        if (ay < ax) return new int[]{horizontal, dy != 0 ? vertical : 0};
        return new int[]{vertical, dx != 0 ? horizontal : 0};
    }

    /**
     * Route 18, a step away from the hero (2.22 00485530, 3.69 009d1a90). dx, dy = event - hero. With 8 move directions
     * and a behaviour version above 219: one axis zero -> the other; otherwise a diagonal when neither distance is more
     * than 3 times the other, else the longer axis (vertical on equal doubles), no second try; both set the slide flag.
     * Otherwise as route 17 with 4 directions (tie roll, longer axis first, the other only if the first did not move).
     */
    static int[] away(Memory.WolfRandom random, int dx, int dy, int moveDirections, boolean modern) {
        if (dx == 0 && dy == 0) return new int[]{0, 0};
        int horizontal = dx < 1 ? 4 : 6, vertical = dy < 1 ? 8 : 2;
        int ax = Math.abs(dx), ay = Math.abs(dy);
        if (moveDirections == 8 && modern) {
            if (ax == 0 || ay == 0) return new int[]{ax == 0 ? vertical : horizontal, 0};
            if (ay <= ax * 3 && ax <= ay * 3) return new int[]{dx < 1 ? (dy < 1 ? 7 : 1) : (dy < 1 ? 9 : 3), 0};
            return new int[]{ax <= ay ? vertical : horizontal, 0};
        }
        if (ax == ay) { if (random.nextInt(2) == 0) ax++; else ay++; }
        if (ax <= ay) return new int[]{vertical, dx != 0 ? horizontal : 0};
        return new int[]{horizontal, dy != 0 ? vertical : 0};
    }

    /**
     * A diagonal step (2.22 00478ee0 and the other three, the same in 3.69). It moves only if both L paths are free:
     * vertical then horizontal and horizontal then vertical. Otherwise, when the actor slides (the hero always; an event
     * during routes 17/18 with 8 directions), one axis: vertical, unless the last move was vertical or it is blocked,
     * then horizontal, then vertical. `last` = direction of the actor's last move. Returns the direction moved, 0 = none.
     */
    static int diagonal(int dir, boolean slide, int last, boolean v, boolean vThenH, boolean h, boolean hThenV) {
        int vertical = dir <= 3 ? 2 : 8, horizontal = dir == 1 || dir == 7 ? 4 : 6;
        if (v && vThenH && h && hThenV) return dir;
        if (!slide) return 0;
        if (last != vertical && v) return vertical;
        if (h) return horizontal;
        return v ? vertical : 0;
    }

    /**
     * Where a character looks to face the hero (2.22 00443b30: route 26 and an event spoken to). dx, dy = event - hero. A
     * diagonal when neither distance is more than 3 times the other, else the longer axis (vertical on a tie). 0 = same spot.
     */
    static int face(int dx, int dy) {
        if (dx == 0 && dy == 0) return 0;
        int ax = Math.abs(dx), ay = Math.abs(dy), horizontal = dx < 1 ? 6 : 4, vertical = dy < 1 ? 2 : 8;
        if (ax > 0 && ay > 0 && ay <= ax * 3 && ax <= ay * 3) return dx < 1 ? (dy < 1 ? 3 : 9) : (dy < 1 ? 1 : 7);
        return ay < ax ? horizontal : vertical;
    }

    /** Route 27, its back to the hero (2.22 00443e40): diagonals only with 8 move directions and a player above 2.19. */
    static int back(int dx, int dy, boolean diagonals) {
        if (!diagonals && dx != 0 && dy != 0) { if (Math.abs(dy) < Math.abs(dx)) dy = 0; else dx = 0; }
        int face = face(dx, dy);
        return face == 0 ? 0 : 10 - face;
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
