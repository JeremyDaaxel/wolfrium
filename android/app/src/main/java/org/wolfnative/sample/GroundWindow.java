package org.wolfnative.sample;

/**
 * A circular tile cache. Map cell (x,y) always lives in (x % cols,y % rows).
 * On a scroll only the entering strips change. The visible rectangle is split
 * at the two wrap points and needs at most four unscaled bitmap copies.
 */
final class GroundWindow {
    interface Target {
        void cell(int x, int y, int sx, int sy) throws Exception;
        void copy(int sx, int sy, int width, int height, int x, int y);
    }
    final int cols, rows;
    private int left, top, right, bottom;
    private boolean valid;
    private long tick;
    final java.util.BitSet animated = new java.util.BitSet();

    GroundWindow(int cols, int rows) { this.cols=cols; this.rows=rows; }
    void clear() { valid=false; animated.clear(); }
    private void strip(Target target, int x0, int y0, int x1, int y1) throws Exception {
        for (int y=y0; y<y1; y++) for (int x=x0; x<x1; x++) {
            int sx=x%cols, sy=y%rows;
            animated.clear(sy*cols+sx);
            target.cell(x,y,sx,sy);
        }
    }
    void update(Target target, int x0, int y0, int x1, int y1, long now) throws Exception {
        if (x0<0 || y0<0 || x1<=x0 || y1<=y0 || x1-x0>cols || y1-y0>rows)
            throw new IllegalArgumentException("Invalid visible rectangle");
        int l=Math.max(left,x0), r=Math.min(right,x1), t=Math.max(top,y0), b=Math.min(bottom,y1);
        boolean overlap=valid && l<r && t<b;
        valid=false; // a failed draw must retry the entire view on the next frame
        if (!overlap) {
            animated.clear();
            strip(target,x0,y0,x1,y1);
        } else {
            if (now!=tick) {
                for (int slot=animated.nextSetBit(0); slot>=0; slot=animated.nextSetBit(slot+1)) {
                    int sx=slot%cols, sy=slot/cols;
                    int x=left+Math.floorMod(sx-left,cols), y=top+Math.floorMod(sy-top,rows);
                    if (x>=l && x<r && y>=t && y<b) {
                        animated.clear(slot);
                        target.cell(x,y,sx,sy);
                    }
                }
            }
            if (y0<t) strip(target,x0,y0,x1,t);
            if (b<y1) strip(target,x0,b,x1,y1);
            if (x0<l) strip(target,x0,t,l,b);
            if (r<x1) strip(target,r,t,x1,b);
        }
        left=x0; top=y0; right=x1; bottom=y1; tick=now; valid=true;
        for (int y=y0; y<y1;) {
            int sy=y%rows, h=Math.min(y1-y,rows-sy);
            for (int x=x0; x<x1;) {
                int sx=x%cols, w=Math.min(x1-x,cols-sx);
                target.copy(sx,sy,w,h,x,y);
                x+=w;
            }
            y+=h;
        }
    }
}
