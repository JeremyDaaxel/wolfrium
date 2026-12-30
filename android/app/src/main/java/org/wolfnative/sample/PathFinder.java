package org.wolfnative.sample;

import java.util.HashMap;

/**
 * Shortest way on the map's grid, as WOLF 3.5 and later find it (FIND_PATH_DIR4/8 and route commands 60 and 160). The next
 * square is the one with the least cost: 100 a step (101 a diagonal one) plus the distance to the goal, squared in eight
 * directions; a binary heap whose order among equals decides the way, neighbours from up on clockwise. The same way and the
 * same number of explored squares as GamePro 3.717, 3.691 and 3.739 (paths and walls).
 */
final class PathFinder {
    /** Whether one step from (x,y) towards (dx,dy) is possible. */
    interface Step { boolean open(int x, int y, int dx, int dy); }
    /** Explored squares of the last search, and whether it stopped at the limit. */
    int explored; boolean tooFar;

    private static final int[] FOUR = {8, 6, 2, 4}, EIGHT = {8, 9, 6, 3, 2, 1, 4, 7};
    static int dx(int d) { return (d - 1) % 3 - 1; }
    static int dy(int d) { return 1 - (d - 1) / 3; }

    private long[][] heap = new long[64][]; // {cost and distance, cost, x, y}
    private int size;
    private static boolean after(long[] a, long[] b) { return a[0] > b[0]; }
    private void up(int i, long[] v) {
        for (int p; i > 0 && after(heap[p = (i - 1) / 2], v); i = p) heap[i] = heap[p];
        heap[i] = v;
    }
    private void push(long[] v) { if (size == heap.length) heap = java.util.Arrays.copyOf(heap, size * 2); up(size++, v); }
    private long[] pop() {
        long[] top = heap[0], last = heap[--size]; heap[size] = null;
        if (size == 0) return top;
        int hole = 0, c = 0;
        while (c < (size - 1) / 2) {
            c = 2 * (c + 1);
            if (after(heap[c], heap[c - 1])) c--;
            heap[hole] = heap[c]; hole = c;
        }
        if (size % 2 == 0 && c == (size - 2) / 2) { c = 2 * (c + 1); heap[hole] = heap[c - 1]; hole = c - 1; }
        up(hole, last);
        return top;
    }

    static int round(int v, int size) { return size > 0 ? Math.floorMod(v, size) : v; }
    private static long at(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }

    /** Size of the map on the axes where it goes round, 0 where it ends. */
    int roundX, roundY;
    private long far(int x, int y, int gx, int gy, boolean eight) {
        long a = Math.abs(x - gx), b = Math.abs(y - gy);
        if (roundX > 0) a = Math.min(a, roundX - a);
        if (roundY > 0) b = Math.min(b, roundY - b);
        return eight ? a * a + b * b : a + b;
    }

    /** Directions as numeric-pad digits, "" when already there, null when there is no way. */
    String find(int sx, int sy, int gx, int gy, boolean eight, int limit, Step step) {
        size = 0; explored = 0; tooFar = false;
        HashMap<Long, long[]> seen = new HashMap<>(); // {cost, direction it was reached with}
        seen.put(at(sx, sy), new long[]{0, 0});
        push(new long[]{far(sx, sy, gx, gy, eight), 0, sx, sy});
        while (size > 0) {
            long[] c = pop(); int x = (int) c[2], y = (int) c[3];
            if (++explored > limit) { tooFar = true; return null; }
            if (x == gx && y == gy) {
                StringBuilder way = new StringBuilder();
                while (x != sx || y != sy) { int d = (int) seen.get(at(x, y))[1]; way.append(d); x = round(x - dx(d), roundX); y = round(y - dy(d), roundY); }
                return way.reverse().toString();
            }
            long here = seen.get(at(x, y))[0];
            for (int d : eight ? EIGHT : FOUR) {
                int nx = round(x + dx(d), roundX), ny = round(y + dy(d), roundY);
                long cost = here + (dx(d) != 0 && dy(d) != 0 ? 101 : 100); long[] old = seen.get(at(nx, ny));
                if (old != null && old[0] <= cost || !step.open(x, y, dx(d), dy(d))) continue;
                seen.put(at(nx, ny), new long[]{cost, d});
                push(new long[]{cost + far(nx, ny, gx, gy, eight), cost, nx, ny});
            }
        }
        return null;
    }
}
