package org.wolfnative.sample;

import android.graphics.Path;

/** Minimal SVG path-data parser (M L H V C S Q T A Z, absolute and relative) for the pad's icons. */
final class SvgPath {
    private final String d;
    private int i;
    private SvgPath(String d) { this.d = d; }

    static Path parse(String data) {
        Path p = new Path();
        p.setFillType(Path.FillType.EVEN_ODD);
        new SvgPath(data).run(p);
        return p;
    }

    private void run(Path p) {
        float x = 0, y = 0, sx = 0, sy = 0, cx = 0, cy = 0;
        char cmd = 0, prev = 0;
        while (true) {
            skip();
            if (i >= d.length()) break;
            char ch = d.charAt(i);
            if (Character.isLetter(ch)) { cmd = ch; i++; }
            else if (cmd == 'M') cmd = 'L';
            else if (cmd == 'm') cmd = 'l';
            boolean rel = Character.isLowerCase(cmd);
            float ox = rel ? x : 0, oy = rel ? y : 0;
            switch (Character.toUpperCase(cmd)) {
                case 'M': x = ox + num(); y = oy + num(); p.moveTo(x, y); sx = x; sy = y; break;
                case 'L': x = ox + num(); y = oy + num(); p.lineTo(x, y); break;
                case 'H': x = ox + num(); p.lineTo(x, y); break;
                case 'V': y = oy + num(); p.lineTo(x, y); break;
                case 'C': {
                    float x1 = ox + num(), y1 = oy + num(), x2 = ox + num(), y2 = oy + num();
                    x = ox + num(); y = oy + num(); p.cubicTo(x1, y1, x2, y2, x, y); cx = x2; cy = y2; break;
                }
                case 'S': {
                    boolean smooth = "CcSs".indexOf(prev) >= 0;
                    float x1 = smooth ? 2 * x - cx : x, y1 = smooth ? 2 * y - cy : y;
                    float x2 = ox + num(), y2 = oy + num();
                    x = ox + num(); y = oy + num(); p.cubicTo(x1, y1, x2, y2, x, y); cx = x2; cy = y2; break;
                }
                case 'Q': {
                    float x1 = ox + num(), y1 = oy + num();
                    x = ox + num(); y = oy + num(); p.quadTo(x1, y1, x, y); cx = x1; cy = y1; break;
                }
                case 'T': {
                    boolean smooth = "QqTt".indexOf(prev) >= 0;
                    float x1 = smooth ? 2 * x - cx : x, y1 = smooth ? 2 * y - cy : y;
                    x = ox + num(); y = oy + num(); p.quadTo(x1, y1, x, y); cx = x1; cy = y1; break;
                }
                case 'A': {
                    float rx = num(), ry = num(), rot = num(); boolean large = flag(), sweep = flag();
                    float ex = ox + num(), ey = oy + num();
                    arc(p, x, y, ex, ey, rx, ry, rot, large, sweep);
                    x = ex; y = ey; break;
                }
                case 'Z': p.close(); x = sx; y = sy; break;
                default: return;
            }
            prev = cmd;
        }
    }

    private void skip() { while (i < d.length() && (d.charAt(i) == ' ' || d.charAt(i) == ',' || d.charAt(i) == '\n' || d.charAt(i) == '\t')) i++; }

    private boolean flag() { skip(); return d.charAt(i++) == '1'; }

    private float num() {
        skip();
        int start = i;
        if (i < d.length() && (d.charAt(i) == '-' || d.charAt(i) == '+')) i++;
        boolean dot = false, exp = false;
        while (i < d.length()) {
            char c = d.charAt(i);
            if (Character.isDigit(c)) i++;
            else if (c == '.' && !dot && !exp) { dot = true; i++; }
            else if ((c == 'e' || c == 'E') && !exp) { exp = true; i++; if (i < d.length() && (d.charAt(i) == '-' || d.charAt(i) == '+')) i++; }
            else break;
        }
        return Float.parseFloat(d.substring(start, i));
    }

    /** SVG elliptical arc (endpoint form, W3C implementation notes F.6) as cubic Béziers. */
    private static void arc(Path p, float x1, float y1, float x2, float y2, float rx, float ry, float angle, boolean large, boolean sweep) {
        if (rx == 0 || ry == 0) { p.lineTo(x2, y2); return; }
        double phi = Math.toRadians(angle), cos = Math.cos(phi), sin = Math.sin(phi);
        double dx = (x1 - x2) / 2.0, dy = (y1 - y2) / 2.0;
        double xp = cos * dx + sin * dy, yp = -sin * dx + cos * dy;
        double rxs = Math.abs(rx), rys = Math.abs(ry);
        double lambda = xp * xp / (rxs * rxs) + yp * yp / (rys * rys);
        if (lambda > 1) { rxs *= Math.sqrt(lambda); rys *= Math.sqrt(lambda); }
        double num = rxs * rxs * rys * rys - rxs * rxs * yp * yp - rys * rys * xp * xp;
        double den = rxs * rxs * yp * yp + rys * rys * xp * xp;
        double coef = Math.sqrt(Math.max(0, num / den)) * (large == sweep ? -1 : 1);
        double cxp = coef * rxs * yp / rys, cyp = -coef * rys * xp / rxs;
        double cx = cos * cxp - sin * cyp + (x1 + x2) / 2.0, cy = sin * cxp + cos * cyp + (y1 + y2) / 2.0;
        double t1 = Math.atan2((yp - cyp) / rys, (xp - cxp) / rxs);
        double t2 = Math.atan2((-yp - cyp) / rys, (-xp - cxp) / rxs);
        double dt = t2 - t1;
        if (sweep && dt < 0) dt += 2 * Math.PI;
        else if (!sweep && dt > 0) dt -= 2 * Math.PI;
        int segs = (int) Math.ceil(Math.abs(dt) / (Math.PI / 2));
        double step = dt / segs, k = 4.0 / 3.0 * Math.tan(step / 4);
        double t = t1;
        for (int s = 0; s < segs; s++) {
            double c1 = Math.cos(t), s1 = Math.sin(t), c2 = Math.cos(t + step), s2 = Math.sin(t + step);
            double ax = c1 - k * s1, ay = s1 + k * c1, bx = c2 + k * s2, by = s2 - k * c2;
            p.cubicTo((float) (cx + rxs * (cos * ax) - rys * (sin * ay)), (float) (cy + rxs * (sin * ax) + rys * (cos * ay)),
                (float) (cx + rxs * (cos * bx) - rys * (sin * by)), (float) (cy + rxs * (sin * bx) + rys * (cos * by)),
                (float) (cx + rxs * (cos * c2) - rys * (sin * s2)), (float) (cy + rxs * (sin * c2) + rys * (cos * s2)));
            t += step;
        }
    }
}
