package org.wolfnative.sample;

/** Per-map chip commands and queries. The flags and cells are shared with the renderer and movement. */
final class MapChips {
    int revision;
    private final int[] tiles, flags, original, tags;
    private final int base, w, h, layers;
    private final boolean legacyNumbers;

    MapChips(int[] tiles, int[] flags, int[] tags, int base, int w, int h, int layers, WolfCompatibility compat) {
        this.tiles = tiles;
        this.flags = flags;
        original = flags.clone();
        this.tags = tags;
        this.base = base;
        this.w = w;
        this.h = h;
        this.layers = layers;
        legacyNumbers = base == 32 && compat.legacyChipNumbers;
    }

    /** Editor literals reserve 0..7, then use negative numbers for the extra autotiles.
     * Variables already contain public chip numbers. */
    int index(int raw, int value) {
        if (raw >= 1000000) {
            if (value < 0 || value >= flags.length) return -1;
            return legacyNumbers && value >= 16 ? value + 16 : value;
        }
        if (raw >= 8) return raw + base - 8;
        if (raw >= 0) return raw;
        if (raw <= -11 && raw >= -base - 2) return -raw - 3;
        return -1;
    }

    void configure(int raw, int value, int options) {
        // 2.0x 004601d0 and 3.69 009fd5b0 compare the raw operand BEFORE resolving a variable.
        if (raw == -1000000) {
            System.arraycopy(original, 0, flags, 0, flags.length);
            return;
        }
        int i = index(raw, value);
        if (i >= 0 && i < flags.length) flags[i] = options;
    }

    /** False only for an autotile that still needs its neighbour joins. */
    boolean overwrite(int layer, int x, int y, int width, int height, int raw, int value) {
        int i = index(raw, value);
        if (i < 0 || i >= flags.length || layer < 1 || layer > layers || x < 0 || y < 0 ||
                x >= w || y >= h || width <= 0 || height <= 0) return true;
        if (i > 0 && i < base) return false;
        int id = i == 0 ? 100000 : i - base;
        revision++;
        int right = x + Math.min(width, w - x), bottom = y + Math.min(height, h - y);
        for (int cx = x; cx < right; cx++) {
            int row = (layer - 1) * w * h + cx * h;
            java.util.Arrays.fill(tiles, row + y, row + bottom, id);
        }
        return true;
    }

    int position(int x, int y, int item) {
        int result = TileRules.positionTile(tiles, tags, base, w, h, layers, x, y, item);
        if (legacyNumbers && item >= 4 && item <= 7 && result >= 16)
            return result < 32 ? -1 : result - 16;
        return result;
    }

    /** Command 124, position 2/3. Precise coordinates query one quarter. A tile query
     * checks the feet and, for a square hero, the upper half too. */
    boolean blocked(int x, int y, boolean precise, boolean square) {
        int tx = precise ? x >> 1 : x, ty = precise ? y >> 1 : y;
        if (tx < 0 || ty < 0 || tx >= w || ty >= h) return true;
        int mask = precise ? 8 >> ((y & 1) * 2 + (x & 1)) : square ? 15 : 3;
        for (int l = layers - 1; l >= 0; l--) {
            int tile = tiles[l * w * h + tx * h + ty];
            if (l > 0 && TileRules.empty(tile)) continue;
            int f = TileRules.flag(tile, flags, base);
            if ((f & 15) == 15) return true;
            if (precise && (f & TileRules.LOWER) != 0) continue;
            if ((f & 32) != 0 && (f & mask) != 0) return true;
            if ((f & TileRules.LOWER) != 0 || (precise && (f & (TileRules.STAR | 32)) != 0)) continue;
            return false;
        }
        return false;
    }
}
