package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * Small SVG path-data parser for the HUD rail icons. It knows M, L, H, V, C, S, A and Z (upper and lower
 * case) and turns every segment into move, line or cubic steps, so Android only needs moveTo, lineTo and
 * cubicTo. Pure Java with no Android types, so it can be tested on the JVM.
 */
final class SvgPath {
    static final float MOVE = 0, LINE = 1, CUBIC = 2, CLOSE = 3;

    private SvgPath() {}

    /** Returns steps as flat records: {MOVE,x,y}, {LINE,x,y}, {CUBIC,x1,y1,x2,y2,x,y} or {CLOSE}. */
    static List<float[]> parse(String d) {
        List<float[]> out = new ArrayList<>();
        Reader r = new Reader(d);
        float x = 0, y = 0, startX = 0, startY = 0, lastC2x = 0, lastC2y = 0;
        char cmd = 0, prev = 0;
        while (r.more()) {
            if (r.atCommand()) cmd = r.command();
            else if (cmd == 0) throw new IllegalArgumentException("Path must start with a command: " + d);
            boolean rel = Character.isLowerCase(cmd);
            char c = Character.toUpperCase(cmd);
            float ox = rel ? x : 0, oy = rel ? y : 0;
            switch (c) {
                case 'M':
                    x = ox + r.num(); y = oy + r.num(); startX = x; startY = y;
                    out.add(new float[]{MOVE, x, y});
                    cmd = rel ? 'l' : 'L'; // later pairs are implicit line-tos
                    break;
                case 'L': x = ox + r.num(); y = oy + r.num(); out.add(new float[]{LINE, x, y}); break;
                case 'H': x = ox + r.num(); out.add(new float[]{LINE, x, y}); break;
                case 'V': y = oy + r.num(); out.add(new float[]{LINE, x, y}); break;
                case 'C': {
                    float x1 = ox + r.num(), y1 = oy + r.num(), x2 = ox + r.num(), y2 = oy + r.num();
                    x = ox + r.num(); y = oy + r.num();
                    out.add(new float[]{CUBIC, x1, y1, x2, y2, x, y}); lastC2x = x2; lastC2y = y2;
                    break;
                }
                case 'S': {
                    boolean smooth = prev == 'C' || prev == 'S';
                    float x1 = smooth ? 2 * x - lastC2x : x, y1 = smooth ? 2 * y - lastC2y : y;
                    float x2 = ox + r.num(), y2 = oy + r.num();
                    x = ox + r.num(); y = oy + r.num();
                    out.add(new float[]{CUBIC, x1, y1, x2, y2, x, y}); lastC2x = x2; lastC2y = y2;
                    break;
                }
                case 'A': {
                    float rx = r.num(), ry = r.num(), rot = r.num();
                    boolean large = r.flag(), sweep = r.flag();
                    float ex = ox + r.num(), ey = oy + r.num();
                    arc(out, x, y, rx, ry, rot, large, sweep, ex, ey);
                    x = ex; y = ey;
                    break;
                }
                case 'Z': out.add(new float[]{CLOSE}); x = startX; y = startY; break;
                default: throw new IllegalArgumentException("Unsupported path command " + cmd);
            }
            prev = c;
        }
        return out;
    }

    /** Endpoint arc to cubic Béziers (SVG spec F.6), at most 90 degrees per piece. */
    private static void arc(List<float[]> out, float x0, float y0, float rx, float ry, float rotDeg,
                            boolean large, boolean sweep, float x, float y) {
        if (x0 == x && y0 == y) return;
        rx = Math.abs(rx); ry = Math.abs(ry);
        if (rx == 0 || ry == 0) { out.add(new float[]{LINE, x, y}); return; }
        double phi = Math.toRadians(rotDeg), cos = Math.cos(phi), sin = Math.sin(phi);
        double dx = (x0 - x) / 2.0, dy = (y0 - y) / 2.0;
        double x1p = cos * dx + sin * dy, y1p = -sin * dx + cos * dy;
        double lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry);
        if (lambda > 1) { double s = Math.sqrt(lambda); rx *= s; ry *= s; }
        double num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p;
        double den = rx * rx * y1p * y1p + ry * ry * x1p * x1p;
        double coef = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, num / den));
        double cxp = coef * rx * y1p / ry, cyp = -coef * ry * x1p / rx;
        double cx = cos * cxp - sin * cyp + (x0 + x) / 2.0, cy = sin * cxp + cos * cyp + (y0 + y) / 2.0;
        double t1 = angle(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry);
        double dt = angle((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry);
        if (!sweep && dt > 0) dt -= 2 * Math.PI; else if (sweep && dt < 0) dt += 2 * Math.PI;
        int pieces = (int) Math.ceil(Math.abs(dt) / (Math.PI / 2) - 1e-9);
        double step = dt / pieces, k = 4.0 / 3.0 * Math.tan(step / 4);
        double a = t1;
        for (int i = 0; i < pieces; i++) {
            double b = a + step;
            double ca = Math.cos(a), sa = Math.sin(a), cb = Math.cos(b), sb = Math.sin(b);
            double p1x = ca - k * sa, p1y = sa + k * ca, p2x = cb + k * sb, p2y = sb - k * cb;
            float[] seg = new float[]{CUBIC,
                (float) (cx + rx * cos * p1x - ry * sin * p1y), (float) (cy + rx * sin * p1x + ry * cos * p1y),
                (float) (cx + rx * cos * p2x - ry * sin * p2y), (float) (cy + rx * sin * p2x + ry * cos * p2y),
                (float) (cx + rx * cos * cb - ry * sin * sb), (float) (cy + rx * sin * cb + ry * cos * sb)};
            if (i == pieces - 1) { seg[5] = x; seg[6] = y; }
            out.add(seg);
            a = b;
        }
    }

    private static double angle(double ux, double uy, double vx, double vy) {
        return Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy);
    }

    private static final class Reader {
        private final String s; private int i;
        Reader(String s) { this.s = s == null ? "" : s; skip(); }
        private void skip() { while (i < s.length() && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == ',')) i++; }
        boolean more() { skip(); return i < s.length(); }
        boolean atCommand() { char c = s.charAt(i); return Character.isLetter(c) && c != 'e' && c != 'E'; }
        char command() { char c = s.charAt(i++); skip(); return c; }
        boolean flag() {
            skip();
            if (i >= s.length()) throw new IllegalArgumentException("Missing arc flag");
            char c = s.charAt(i++);
            if (c != '0' && c != '1') throw new IllegalArgumentException("Bad arc flag " + c);
            skip();
            return c == '1';
        }
        float num() {
            skip();
            int start = i;
            if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
            boolean dot = false, digits = false;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (Character.isDigit(c)) { digits = true; i++; }
                else if (c == '.' && !dot) { dot = true; i++; }
                else break;
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                i++;
                if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            if (!digits) throw new IllegalArgumentException("Expected a number at " + start + " in: " + s);
            float v = Float.parseFloat(s.substring(start, i));
            skip();
            return v;
        }
    }
}
