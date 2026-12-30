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

    /** Marks of the chip on a layer (0 first): 1 star, 2 triangle, 4 lower layer decides, 8 square, 16 counter; and its number and tag. */
    int marks(int x, int y, int layer) {
        if (x < 0 || y < 0 || x >= w || y >= h || layer >= layers) return 0;
        int f = TileRules.flag(tiles[layer * w * h + x * h + y], flags, base);
        return ((f & TileRules.STAR) != 0 ? 1 : 0) | ((f & TileRules.TRIANGLE) != 0 ? 2 : 0) | ((f & TileRules.LOWER) != 0 ? 4 : 0) | ((f & 0x40) != 0 ? 8 : 0) | ((f & TileRules.COUNTER) != 0 ? 16 : 0);
    }
    int layerChip(int x, int y, int layer) { return x < 0 || y < 0 || x >= w || y >= h ? 0 : TileRules.flagIndex(tiles[layer * w * h + x * h + y], base); }
    int layerTag(int x, int y, int layer) { int c = layerChip(x, y, layer); return c >= 0 && c < tags.length ? tags[c] : 0; }
    /** Whether the tile's own chips let one leave (or enter) by that side; a chip by quarters with any closed lets none. */
    boolean leaves(int x, int y, int side) {
        if (x < 0 || y < 0 || x >= w || y >= h) return false;
        int bit = side == 8 ? 8 : side == 4 ? 2 : side == 6 ? 4 : 1;
        for (int l = layers - 1; l >= 0; l--) {
            int tile = tiles[l * w * h + x * h + y]; if (TileRules.empty(tile) && l > 0) continue;
            int f = TileRules.flag(tile, flags, base);
            if ((f & 32) != 0 ? (f & 15) != 0 : (f & bit) != 0) return false;
            if ((f & TileRules.LOWER) == 0) return true;
        }
        return true;
    }
    /** Half a step by the feet of a 1x1 character at half squares (x,y) towards d, as 3.69 FUN_009ddd40 asks it (ways, 480 places). */
    private boolean feet(int x, int y, int d, boolean full, boolean aroundX, boolean aroundY) {
        if (!aroundX && (x < 0 || x > 2 * w - 2) || !aroundY && (y < (full ? 0 : -1) || y > 2 * h - 2)) return false;
        int row = Math.floorMod(y + 1, 2 * h);
        for (int c = 0; c < 2; c++) {
            int column = Math.floorMod(x + c, 2 * w);
            for (int l = layers - 1; l >= 0; l--) {
                int tile = tiles[l * w * h + (column >> 1) * h + (row >> 1)]; if (TileRules.empty(tile) && l > 0) continue;
                int f = TileRules.flag(tile, flags, base);
                if ((f & 32) != 0) { if ((f & (8 >> ((row & 1) * 2 + (column & 1)))) != 0) return false; }
                else {
                    boolean odd = (x & 1) != 0;
                    if (d == 6 && (f & 4) != 0 && c == 0 || d == 4 && (f & 2) != 0 && (odd ? c == 1 : c == 0) || d == 2 && (f & 1) != 0 && (y & 1) == 0 || d == 8 && (f & 8) != 0 && (y & 1) != 0 || (f & 15) == 15) return false;
                }
                if ((f & TileRules.LOWER) == 0) break;
            }
        }
        return true;
    }
    int waysOut(int x, int y, boolean aroundX, boolean aroundY) {
        int out = 0;
        if (feet(x, y - 1, 8, true, aroundX, aroundY) && feet(x, y - 2, 2, false, aroundX, aroundY)) out |= 1; // one row higher than the rest
        if (feet(x, y, 4, true, aroundX, aroundY) && feet(x - 1, y, 6, true, aroundX, aroundY)) out |= 2;
        if (feet(x, y, 6, true, aroundX, aroundY) && feet(x + 1, y, 4, true, aroundX, aroundY)) out |= 4;
        if (feet(x, y, 2, true, aroundX, aroundY) && feet(x, y + 1, 8, true, aroundX, aroundY)) out |= 8;
        return out;
    }
    /** A character standing whole on the square is on a closed chip (3.69 FUN_009ddd40 with no direction). */
    boolean shut(int x, int y) { return !feet(x * 2, y * 2, 0, false, false, false); }
    /** Sides the tile's own chips leave open: 1 up, 2 left, 4 right, 8 down. */
    int sides(int x, int y) { return (leaves(x, y, 8) ? 1 : 0) | (leaves(x, y, 4) ? 2 : 0) | (leaves(x, y, 6) ? 4 : 0) | (leaves(x, y, 2) ? 8 : 0); }
    int position(int x, int y, int item) {
        int result = TileRules.positionTile(tiles, tags, base, w, h, layers, x, y, item);
        if (legacyNumbers && item >= 4 && item <= 7 && result >= 16)
            return result < 32 ? -1 : result - 16;
        return result;
    }

    /** Command 124, character item 9: tag of the ground under a character's feet (its lower half, two quarter tiles wide).
     *  From the top layer down, the larger tag of both quarters; the first layer with one wins (2.22 FUN_0047eba0). */
    int footTag(int preciseX, int preciseY) {
        for (int l = Math.min(layers, 3) - 1; l >= 0; l--) {
            int tag = Math.max(tag(preciseX >> 1, preciseY + 1 >> 1, l), tag(preciseX + 1 >> 1, preciseY + 1 >> 1, l));
            if (tag != 0) return tag;
        }
        return 0;
    }

    private int tag(int x, int y, int layer) {
        if (x < 0 || y < 0 || x >= w || y >= h) return 0;
        int chip = TileRules.flagIndex(tiles[layer * w * h + x * h + y], base);
        return chip >= 0 && chip < tags.length ? tags[chip] : 0;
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
