package org.wolfnative.sample;

/**
 * WOLF tile IDs and pass flags. Independent of Android for regression tests.
 * Flag bits (tilesetdata_dat.ksy): 0x0F blocked directions (8 up, 4 right, 2 left, 1 down) or quarter passability,
 * 0x10 ★ always above characters, 0x20 quarter-tile mode, 0x40 □ half translucent, 0x80 counter,
 * 0x100 ▲ hides characters behind it, 0x200 ↓ passability from the lower layer.
 * Flag index: 0 transparent chip, 1..autoCount autotiles, then base chips (base offset 16 in WOLF 2, 32 in WOLF 3).
 */
public final class TileRules {
    public static final int STAR = 0x10, TRIANGLE = 0x100, LOWER = 0x200, COUNTER = 0x80;
    private TileRules() {}
    public static boolean empty(int tile) { return tile>=100000 && tile<200000; }

    /**
     * Set Variable+ (124) "Position" items read from the chips, measured in the original Game.exe of WOLF 2.0x (Misao)
     * and 2.20 (Claire): 0 uppermost tile tag (layers whose tag is 0 are skipped), 4 uppermost chip
     * (transparent chips skipped), 5/6/7 chip of layer 1/2/3, 8/9/10 tag of layer 1/2/3, 11 returns 0. The manual lists
     * "Uppermost Tile Tag" after the layer chips, but its stored value is 0. Chip numbers are flag indices
     * (0 transparent, 1.. autotiles, then base chips). Outside the map: 0. Items 1-3 need events: see MainActivity.
     */
    public static int positionTile(int[] tiles, int[] tags, int baseOffset, int w, int h, int layers, int x, int y, int item) {
        if (x < 0 || y < 0 || x >= w || y >= h || item == 11) return 0;
        if (item == 0 || item == 4) {
            for (int l = layers - 1; l >= 0; l--) {
                int t = tiles[l * w * h + x * h + y];
                if (empty(t)) continue;
                int chip = flagIndex(t, baseOffset);
                if (item == 4) return chip;
                int tag = chip >= 0 && chip < tags.length ? tags[chip] : 0;
                if (tag != 0) return tag;
            }
            return 0;
        }
        int l = item <= 7 ? item - 5 : item - 8;
        if (l < 0 || l > 2) throw new IllegalArgumentException("Position item " + item);
        if (l >= layers) return 0;
        int chip = flagIndex(tiles[l * w * h + x * h + y], baseOffset);
        if (item <= 7) return chip;
        return chip >= 0 && chip < tags.length ? tags[chip] : 0;
    }
    public static int flagIndex(int tile, int baseOffset) { return tile>=100000?tile/100000-1:tile+baseOffset; }
    public static int flag(int tile,int[] flags,int baseOffset) {
        int i=flagIndex(tile,baseOffset);return i>=0&&i<flags.length?flags[i]:15;
    }
    public static boolean pass(int[] tiles,int[] flags,int baseOffset,int w,int h,int layers,int x,int y,int direction) {
        if(x<0||y<0||x>=w||y>=h)return false;
        for(int l=layers-1;l>=0;l--) {
            int tile=tiles[l*w*h+x*h+y];if(empty(tile)&&l>0)continue; // on the lowest layer its own flag counts
            int f=flag(tile,flags,baseOffset);
            // STAR changes draw order only. LOWER adds the lower layer's restrictions.
            if((f&32)!=0) {
                int edge=direction==8?12:direction==4?5:direction==2?10:direction==1?3:15;
                if((f&edge)!=0)return false;
            } else if((f&direction)!=0)return false;
            if((f&LOWER)==0)return true;
        }
        return true;
    }
    /**
     * Quarter-tile passability (quarter 0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right): 1 passable, 0 blocked,
     * -1 when the deciding chip is not in quarter mode (directional rules apply).
     */
    public static int quarter(int[] tiles,int[] flags,int baseOffset,int w,int h,int layers,int x,int y,int quarter) {
        if(x<0||y<0||x>=w||y>=h)return 0;
        boolean directions=false;
        for(int l=layers-1;l>=0;l--) {
            int tile=tiles[l*w*h+x*h+y];if(empty(tile)&&l>0)continue; // on the lowest layer its own flag counts
            int f=flag(tile,flags,baseOffset);
            // All four sides closed is a wall for every quarter, before "lower layer" (2.22 FUN_0044a350).
            if((f&47)==15)return 0;
            if((f&LOWER)!=0) {
                if((f&32)==0)directions=true;
                else if((f&(8 >> quarter))!=0)return 0;
                continue;
            }
            if((f&32)==0)return -1;
            return (f&(8 >> quarter))==0?1:0;
        }
        return directions?-1:1; // nothing below a "lower layer decides" chip: its own directions still count
    }
    public static int animationFrame(long elapsed,int period) {
        return new int[]{1,2,1,0}[(int)((elapsed/Math.max(1,period))%4)];
    }
}
