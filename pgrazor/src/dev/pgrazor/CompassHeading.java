package dev.pgrazor;

/** Whole degrees clockwise from north. Screen Y increases towards the south. */
final class CompassHeading {
    private static final String[] POINTS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private CompassHeading() {}

    static int degrees(double bearing) {
        return Double.isFinite(bearing) ? (int) Math.floorMod(Math.round(bearing), 360L) : 0;
    }

    static String point(int angle) { return POINTS[((angle + 22) / 45) % 8]; }

    /** Ignore the center dot. Tapping a label picks its exact bearing, dragging stays precise. */
    static int fromTouch(double dx, double dy, double radius, boolean tap) {
        double distance = Math.hypot(dx, dy);
        if (radius <= 0 || !Double.isFinite(distance) || distance <= radius * .12) return -1;
        int angle = degrees(Math.toDegrees(Math.atan2(dx, -dy)));
        if (tap && distance >= radius * .80) {
            int nearest = ((angle + 22) / 45) * 45;
            if (Math.abs(angle - nearest) <= 10) return nearest % 360;
        }
        return angle;
    }
}
