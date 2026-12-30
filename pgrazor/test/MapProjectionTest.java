import dev.pgrazor.MapProjection;

public final class MapProjectionTest {
    static void near(double expected, double actual, String name) {
        if (!Double.isFinite(actual) || Math.abs(expected - actual) > 1e-8) throw new AssertionError(name + ": " + actual);
    }
    public static void main(String[] args) {
        for (double latitude : new double[] {-85, -45.25, 0, 12.5, 85})
            near(latitude, MapProjection.latitude(MapProjection.y(latitude)), "latitude round trip");
        for (double longitude : new double[] {-180, -179.99, 0, 45.25, 179.99})
            near(longitude, MapProjection.longitude(MapProjection.x(longitude)), "longitude round trip");
        near(-180, MapProjection.longitude(MapProjection.x(180)), "east dateline canonicalized");
        near(MapProjection.MAX_LATITUDE, MapProjection.latitude(MapProjection.y(90)), "north pole clipped");
        near(-MapProjection.MAX_LATITUDE, MapProjection.latitude(MapProjection.y(-90)), "south pole clipped");
        near(.02, MapProjection.deltaX(.01, .99), "marker across east dateline");
        near(-.02, MapProjection.deltaX(.99, .01), "marker across west dateline");
        double world = MapProjection.worldPixels(2, 256);
        near(90, MapProjection.longitude(MapProjection.offsetX(.5, 256, world)), "tap east of center");
        near(0, MapProjection.latitude(MapProjection.offsetY(.5, 0, world)), "center tap");
        near(-90, MapProjection.longitude(MapProjection.offsetX(.5, -256, world)), "drag east pans west");
        near(.01, MapProjection.offsetX(.99, .02 * world, world), "pan wraps");
        near(0, MapProjection.offsetY(.1, -world, world), "pan north clamps");
        near(1, MapProjection.offsetY(.9, world, world), "pan south clamps");
        near(45, MapProjection.longitude(MapProjection.offsetX(.5, 256, MapProjection.worldPixels(3, 256))), "zoom halves longitude span");
        near(4000, MapProjection.pinchedWorld(1000, 4, 100, 1e6), "zooming in follows the fingers");
        near(500, MapProjection.pinchedWorld(1000, .25, 100, 1e6), "pinching two levels zooms out one");
        near(1000, MapProjection.pinchedWorld(1000, 1, 100, 1e6), "returning to the first span restores the zoom");
        near(900, MapProjection.pinchedWorld(1000, .01, 900, 1e6), "whole world is the smallest view");
        near(2000, MapProjection.pinchedWorld(1000, 4, 100, 2000), "deepest zoom is the largest view");
        // MuMu, 1080 x 1920 at 480 dpi. Both contacts arrive together and move in eight short steps.
        if (!MapProjection.wheelPinch(0, 99.91, -99.95) || !MapProjection.wheelPinch(0, 340.68, -340.82)
                || MapProjection.wheelPinch(18, 100, -100) || MapProjection.wheelPinch(0, 50, 0)
                || MapProjection.wheelPinch(0, 120, -100)) throw new AssertionError("wheel vs finger pinch");
        near(.125, MapProjection.wheelSteps(155.6 - 141.4, 1080, false), "first wheel move is visible");
        near(1, MapProjection.wheelSteps(260.9 - 141.4, 1080, true), "one notch in");
        near(-1, MapProjection.wheelSteps(362.0 - 482.2, 1080, true), "one notch out");
        near(2, MapProjection.wheelSteps(240, 1080, false), "batched wheel moves");
        near(-1, MapProjection.wheelSteps(-80, 720, true), "smaller display");
        near(-3, MapProjection.wheelSteps(149.9 - 482.2, 1080, true), "truncated zoom-out burst");
        near(0, MapProjection.clippedWheelOffset(500, 800, 5, -5, 1080, 1920), "ordinary diagonal pan");
        near(0, MapProjection.clippedWheelOffset(810, 800, 0, 10, 1080, 1920), "ordinary edge swipe");
        if (MapProjection.clippedWheelOffset(813, 1130, 5, -5, 1080, 1920) <= 0)
            throw new AssertionError("wheel pinch crossing the right edge");
        double closer = MapProjection.wheelWorld(world, 1, 256, 8192);
        near(world * Math.sqrt(2), closer, "two notches per level");
        near(world, MapProjection.wheelWorld(closer, -1, 256, 8192), "equal wheel steps undo one another");
        near(256, MapProjection.wheelWorld(world, -50, 256, 8192), "wheel minimum");
        near(8192, MapProjection.wheelWorld(world, 50, 256, 8192), "wheel maximum");
        near(world, MapProjection.wheelWorld(world, Double.NaN, 256, 8192), "ignore invalid wheel value");
        System.out.println("PASS: map projection round trips, dateline, poles, taps, pan, pinch and wheel zoom");
    }
}
