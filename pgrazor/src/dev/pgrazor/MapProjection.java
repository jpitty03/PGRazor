package dev.pgrazor;

/** Normalized Web Mercator coordinates, independent of Android for testing. */
public final class MapProjection {
    public static final double MAX_LATITUDE = 85.0511287798066;
    private MapProjection() {}
    public static double wrap(double x) { return x - Math.floor(x); }
    public static double clampY(double y) { return Math.max(0, Math.min(1, y)); }
    public static double x(double longitude) { return wrap((longitude + 180) / 360); }
    public static double y(double latitude) {
        double lat = Math.toRadians(Math.max(-MAX_LATITUDE, Math.min(MAX_LATITUDE, latitude)));
        return clampY((1 - Math.log(Math.tan(lat) + 1 / Math.cos(lat)) / Math.PI) / 2);
    }
    public static double longitude(double x) { return wrap(x) * 360 - 180; }
    public static double latitude(double y) { return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * clampY(y))))); }
    public static double worldPixels(int zoom, double tilePixels) { return Math.scalb(tilePixels, zoom); }
    public static double offsetX(double center, double pixels, double worldPixels) { return wrap(center + pixels / worldPixels); }
    public static double offsetY(double center, double pixels, double worldPixels) { return clampY(center + pixels / worldPixels); }
    /**
     * World size for a pinch, from its size when the pinch began and the finger span since then. Zooming
     * in follows the fingers. Zooming out crosses half as many levels, or a few pinches show the whole world.
     */
    public static double pinchedWorld(double startWorld, double spanRatio, double min, double max) {
        double factor = spanRatio < 1 ? Math.sqrt(spanRatio) : spanRatio;
        return Math.max(min, Math.min(max, startWorld * factor));
    }
    /** MuMu puts both contacts down in the same input report, on opposite ends of a diagonal. */
    public static boolean wheelPinch(long elapsedMs, double dx, double dy) {
        return elapsedMs == 0 && dx * dy < 0 && Math.abs(dx + dy) <= 2 && Math.abs(dx) >= 8;
    }
    // MuMu starts the contacts about 13% (zoom in) or 45% (zoom out) of the short side apart.
    private static final double WHEEL_IN_SPAN = .13, WHEEL_OUT_SPAN = .446;

    /** When the upper-right contact falls outside the display, infer the midpoint from the other one. */
    public static double clippedWheelOffset(double x, double y, double dx, double dy, int width, int height) {
        if (dx * dy >= 0 || Math.abs(dx + dy) > 2 || Math.abs(dx) < 2) return 0;
        double span = Math.min(width, height) * (dx > 0 ? WHEEL_OUT_SPAN : WHEEL_IN_SPAN);
        double offset = span / Math.sqrt(8);
        if (x + 2 * offset < width - 2 && y - 2 * offset > 2) return 0;
        return offset;
    }
    /** A zoom-out can first become visible partway through, as the lower-left contact comes on screen. */
    static double initialWheelSpan(double span, double x, double y, int width, int height) {
        double side = Math.min(width, height);
        if ((x < side / 160 || height - y < side / 160) && span > .2 * side && span < WHEEL_OUT_SPAN * side)
            return WHEEL_OUT_SPAN * side;
        return span;
    }
    /**
     * Each MuMu wheel notch moves the contacts about 1/9 of the short side apart or together
     * over eight updates. The starting spans differ by direction, so use the distance travelled.
     * Count from the initial span to tolerate batched moves and round away pixel jitter.
     */
    public static double wheelSteps(double spanChange, double shortSide, boolean finished) {
        if (shortSide <= 0 || !Double.isFinite(spanChange)) return 0;
        double steps = Math.rint(spanChange * 9 * 8 / shortSide) / 8;
        // MuMu can stop a burst up to two updates short when its contacts reach their travel limit.
        if (finished && Math.abs(steps) >= .75 && Math.abs(Math.rint(steps) - steps) <= .25) return Math.rint(steps);
        return steps;
    }
    /** Two notches per zoom level, with the same response in both directions. */
    public static double wheelWorld(double startWorld, double steps, double min, double max) {
        if (!Double.isFinite(steps)) return startWorld;
        return Math.max(min, Math.min(max, startWorld * Math.pow(2, steps / 2)));
    }
    /** Shortest signed world offset so markers remain visible across the dateline. */
    public static double deltaX(double x, double center) { return wrap(x - center + .5) - .5; }
}
