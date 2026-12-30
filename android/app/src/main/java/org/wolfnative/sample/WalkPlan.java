package org.wolfnative.sample;

import java.util.ArrayList;

/**
 * The way a character has planned with route commands 59 to 61 and 159 to 161, and how it follows it a step at a time.
 * Up to 3.70 as 3.69 FUN_009d44d0 and FUN_009d3f60; since 3.71 as 3.738 FUN_009f96f0: a wall can be the goal, one-way chips
 * count and characters of half a tile do not zigzag. Both checked frame by frame with walk60 and the rest.
 * Positions are half squares, waypoints whole ones.
 */
final class WalkPlan {
    static final int AROUND = 1, FAR = 16;
    interface World {
        /** The way from one square to another without the first one, or null; last = to the goal itself, not to a point on the way. */
        ArrayList<int[]> way(int sx, int sy, int gx, int gy, boolean last, boolean characters, int limit);
        /** Whether another character holds that square; the goal is free, -1 = without one. */
        boolean held(int x, int y, int gx, int gy);
        /** Whether the chips let a character be there. */
        boolean open(int x, int y);
        int roundX(int d);
        int roundY(int d);
    }
    /** What to do: nothing left, no way, a step towards target, the last step, only look that way (target = direction). */
    static final int DONE = 0, NONE = -1, STEP = 1, LAST = 2, LOOK = 3;

    final Object order; final int gx, gy, options; final boolean modern;
    final int[] target = new int[2];
    private ArrayList<int[]> way = new ArrayList<>();
    private int again;
    boolean started;

    WalkPlan(Object order, int gx, int gy, int options, boolean modern) { this.order = order; this.gx = gx; this.gy = gy; this.options = options; this.modern = modern; }

    private int aim(int[] square) { target[0] = square[0]; target[1] = square[1]; return STEP; }
    private int limit(int sx, int sy, int gx, int gy, boolean detour) {
        int d = 2 * (Math.abs(sx - gx) + Math.abs(sy - gy)) + 500, far = (options & FAR) != 0 ? 15000 : 0;
        return d + far - (detour ? 300 : 0);
    }
    private boolean near(int[] square, int x, int y) { return Math.abs(square[0] * 2 - x) < 2 && Math.abs(square[1] * 2 - y) < 2; }
    private static boolean at(int[] square, int x, int y) { return square[0] * 2 == x && square[1] * 2 == y; }

    /** One go of a character at (x,y): square = the 1x1 hitbox, heading = its last step as a number pad digit. */
    int go(World world, int x, int y, boolean square, int heading) {
        boolean first = !started; started = true;
        return modern ? follow(world, x, y, square, heading, first) : old(world, x, y, square, first);
    }

    // ---- up to 3.70
    private ArrayList<int[]> oldSearch(World world, int x, int y, boolean square, int tx, int ty, boolean characters, boolean detour) {
        int sx = x / 2, sy = y / 2 + (!square && (y & 1) != 0 ? 1 : 0);
        if (characters && ((x | y) & 1) != 0) { // between squares: the free one ahead, whatever the way it was going
            if ((x & 1) != 0 && !world.held(x / 2 + 1, y / 2, tx, ty)) sx = x / 2 + 1;
            else if ((y & 1) != 0 && !world.held(x / 2, y / 2 + 1, tx, ty)) sy = y / 2 + 1;
            else { sx = x / 2 + 1; sy = y / 2 + 1; }
        }
        return world.way(sx, sy, tx, ty, true, characters, limit(sx, sy, tx, ty, detour));
    }
    private int old(World world, int x, int y, boolean square, boolean first) {
        boolean far = (options & FAR) != 0; int[] goal = {gx, gy};
        if (at(goal, x, y)) return DONE;
        if (first) {
            if (!world.open(gx, gy)) return NONE;
            if (near(goal, x, y)) return aim(goal);
            way = oldSearch(world, x, y, square, gx, gy, far, false);
            if (way == null && far) { way = oldSearch(world, x, y, square, gx, gy, false, false); again = 0; }
            if (way == null) return NONE;
        }
        if (!way.isEmpty() && at(way.get(way.size() - 1), x, y)) return DONE;
        if (far && --again < 1) { // looks at the characters again now and then
            if (near(goal, x, y)) return aim(goal);
            ArrayList<int[]> found = oldSearch(world, x, y, square, gx, gy, true, false);
            if (found == null) {
                found = oldSearch(world, x, y, square, gx, gy, false, false);
                if (found == null) return NONE;
                way = found; again = 120; return way.isEmpty() ? aim(goal) : aim(way.get(0));
            }
            way = found; again = 300;
        }
        if (way.isEmpty()) return aim(goal);
        if ((options & AROUND) == 0) {
            if (at(way.get(0), x, y)) way.remove(0);
            return aim(way.isEmpty() ? goal : way.get(0));
        }
        if (way.size() > 1) { // forget what it has already left behind
            int passed = -1;
            for (int i = 0; i < Math.min(10, way.size()); i++) if (near(way.get(i), x, y)) passed = Math.min(i, way.size() - 2);
            if (passed >= 0) way.subList(0, passed + 1).clear();
        }
        int[] ahead = way.get(Math.min(5, way.size() - 1));
        ArrayList<int[]> detour = oldSearch(world, x, y, square, ahead[0], ahead[1], true, true);
        if (detour == null) {
            again = Math.min(again, 10);
            if (at(way.get(0), x, y)) way.remove(0);
            return aim(way.isEmpty() ? goal : way.get(0));
        }
        if (detour.isEmpty()) {
            if (way.size() > 1 && near(way.get(1), x, y)) way.remove(0);
            aim(way.get(0));
        } else {
            if (detour.size() > 1 && near(detour.get(1), x, y)) detour.remove(0);
            aim(detour.get(0));
        }
        if (at(way.get(0), x, y)) way.remove(0);
        return STEP;
    }

    // ---- since 3.71 (3.738 FUN_009f96f0, FUN_009fa930 and FUN_009f9350)
    /** The square it is entering when it is between two, by its last step. */
    private static int entering(int at, int heading) { return at / 2 + ((at & 1) != 0 && heading > 0 ? 1 : 0); }
    private boolean plan(World world, int x, int y, boolean square) {
        int sx = x / 2, sy = y / 2; boolean far = (options & FAR) != 0;
        if (!square) { if ((x & 1) != 0 && world.roundX(gx * 2 - x) >= 0) sx++; if ((y & 1) != 0 && world.roundY(gy * 2 - y) >= 0) sy++; }
        way = world.way(sx, sy, gx, gy, true, far, limit(sx, sy, gx, gy, false));
        if (way == null) {
            int bx = x / 2, by = y / 2 + (!square && (y & 1) != 0 ? 1 : 0);
            if (bx != sx || by != sy) { sx = bx; sy = by; way = world.way(sx, sy, gx, gy, true, far, limit(sx, sy, gx, gy, false)); }
            if (way == null) return false;
        }
        if (!at(new int[]{sx, sy}, x, y)) way.add(0, new int[]{sx, sy});
        int n = way.size();
        if (n > 0 && !world.open(gx, gy) && way.get(n - 1)[0] == gx && way.get(n - 1)[1] == gy) way.remove(--n); // a wall is only looked at
        while (n > 0 && world.held(way.get(n - 1)[0], way.get(n - 1)[1], gx, gy)) way.remove(--n);
        endX = n > 0 ? way.get(n - 1)[0] : sx; endY = n > 0 ? way.get(n - 1)[1] : sy;
        return true;
    }
    private int endX, endY;
    private int follow(World world, int x, int y, boolean square, int heading, boolean first) {
        if (first) {
            if (gx * 2 == x && gy * 2 == y) return DONE;
            if (!world.open(gx, gy)) { endX = -1; if (near(world, x, y)) return end(world, x, y); }
            if (!plan(world, x, y, square)) return NONE;
            if (near(world, x, y) && (endX != gx || endY != gy)) return end(world, x, y);
        } else if (endX * 2 == x && endY * 2 == y) return end(world, x, y);
        while (!way.isEmpty() && at(way.get(0), x, y)) way.remove(0);
        if (way.isEmpty()) return end(world, x, y);
        int[] entering = {entering(x, (heading - 1) % 3 - 1), entering(y, 1 - (heading - 1) / 3)};
        boolean half = ((x & 1) != 0 && heading % 3 != 2) || ((y & 1) != 0 && (heading - 1) / 3 != 1), around = (options & AROUND) != 0;
        if (half && !(first && (!world.open(entering[0], entering[1]) || around && trodden(world, x, y)))) return aim(entering);
        if (!around) return aim(kept(way.get(0), x, y, square));
        for (int i = 0; i < way.size(); i++) if (at(way.get(i), x, y)) { way.subList(0, i + 1).clear(); break; }
        if (way.isEmpty()) return end(world, x, y);
        int n = way.size(), look = Math.min(5, n - 1);
        if (held(world, look)) {
            int free = -1;
            for (int i = look + 1; i < Math.min(10, n) && free < 0; i++) if (!held(world, i)) free = i;
            for (int i = look - 1; i >= 0 && free < 0; i--) if (!held(world, i)) free = i;
            if (free >= 0) look = free;
        }
        int sx = x / 2, sy = y / 2; int[] to = way.get(look);
        ArrayList<int[]> detour = world.way(sx, sy, to[0], to[1], false, true, limit(sx, sy, to[0], to[1], true));
        if (detour != null && ((x | y) & 1) != 0) detour.add(0, new int[]{sx, sy});
        if (detour == null || detour.isEmpty()) return aim(kept(way.get(0), x, y, square));
        int[] head = detour.get(0), second = detour.size() > 1 ? detour.get(1) : null;
        if (half && second != null) {
            if (first && trodden(world, x, y) && head[0] >= sx && head[0] <= (x + 1) / 2 && head[1] >= sy && head[1] <= (y + 1) / 2) return aim(second);
            if ((head[0] != entering[0] || head[1] != entering[1]) && second[0] == entering[0] && second[1] == entering[1]) head = second;
        }
        return aim(kept(head, x, y, square));
    }
    private boolean near(World world, int x, int y) { return Math.abs(world.roundX(gx * 2 - x)) <= 2 && Math.abs(world.roundY(gy * 2 - y)) <= 2; }
    private boolean held(World world, int i) { return world.held(way.get(i)[0], way.get(i)[1], -1, -1); }
    /** The planned way is over: if it does not reach the goal, one more step against it from beside it or only a look that way. */
    private int end(World world, int x, int y) {
        if (endX == gx && endY == gy) return DONE;
        int dx = world.roundX(gx * 2 - x), dy = world.roundY(gy * 2 - y);
        target[0] = gx; target[1] = gy;
        if (near(world, x, y)) return LAST;
        target[0] = Math.abs(dy) > Math.abs(dx) || dx == 0 ? dy < 0 ? 8 : 2 : dx < 0 ? 4 : 6;
        return LOOK;
    }
    /** Whether another character holds one of the squares under it. */
    private static boolean trodden(World world, int x, int y) {
        for (int cx = x / 2; cx <= (x + 1) / 2; cx++) for (int cy = y / 2; cy <= (y + 1) / 2; cy++) if (world.held(cx, cy, -1, -1)) return true;
        return false;
    }
    /** A character of half a tile first ends the half step it is in. */
    private static int[] kept(int[] to, int x, int y, boolean square) {
        if (square) return to;
        if ((x & 1) != 0 && to[0] * 2 != x) return new int[]{to[0], y / 2};
        if ((y & 1) != 0 && to[1] * 2 != y) return new int[]{x / 2, to[1]};
        return to;
    }
}
