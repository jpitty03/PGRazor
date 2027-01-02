package dev.pgrazor;

import java.util.List;
import java.util.Random;

/** Offline checks for the dependency-free S2 cell ids, boundaries and viewport covers. */
public final class S2CellGridTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void near(double expected, double actual, double tolerance, String message) {
        if (!Double.isFinite(actual) || Math.abs(expected - actual) > tolerance) {
            throw new AssertionError(message + ": expected " + expected + " got " + actual);
        }
    }

    public static void main(String[] args) {
        // Face centres are level-0 cell centres. These values are the canonical S2 encodings:
        // face << 61 | (1 << 60), with face 0 at (0,0), 1 at (0,90), 2 at the north pole, etc.
        check(S2CellGrid.cellId(0, 0, 0) == 0x1000000000000000L, "face 0 at (0,0)");
        check(S2CellGrid.cellId(0, 0, 90) == 0x3000000000000000L, "face 1 at (0,90)");
        check(S2CellGrid.cellId(0, 90, 0) == 0x5000000000000000L, "face 2 at the north pole");
        check(S2CellGrid.cellId(0, 0, 180) == 0x7000000000000000L, "face 3 at (0,180)");
        check(S2CellGrid.cellId(0, 0, -90) == 0x9000000000000000L, "face 4 at (0,-90)");
        check(S2CellGrid.cellId(0, -90, 0) == 0xB000000000000000L, "face 5 at the south pole");
        for (int face = 0; face < 6; face++) {
            long faceCell = ((long) face << 61) | (1L << 60);
            check(S2CellGrid.face(faceCell) == face, "face bits for face " + face);
            check(S2CellGrid.level(faceCell) == 0, "level of face " + face);
        }

        // Every level must be encoded correctly and round-trip through parent().
        long leaf = S2CellGrid.cellId(30, 51.5074, -0.1278);
        check(S2CellGrid.level(leaf) == 30, "leaf level");
        for (int level = 0; level <= 30; level++) {
            long cell = S2CellGrid.parent(leaf, level);
            check(S2CellGrid.level(cell) == level, "parent level " + level);
            check(S2CellGrid.parent(cell, level) == cell, "parent is idempotent " + level);
            check(S2CellGrid.cellId(level, 51.5074, -0.1278) == cell, "cellId at level " + level);
        }

        // A cell boundary must contain its own point, including at the dateline and near a pole.
        double[][] points = {
            {0, 0}, {51.5074, -0.1278}, {-33.8688, 151.2093}, {35.6762, 139.6503},
            {64.1466, -21.9426}, {-54.8019, -68.3030}, {10, 179.9999}, {10, -179.9999},
            {89.5, 45}, {89.9, -170}, {-89.5, 20},
        };
        for (double[] point : points) {
            long id = S2CellGrid.cellId(17, point[0], point[1]);
            double[][] ring = S2CellGrid.boundary(id);
            check(ring.length == 4, "four boundary vertices");
            double minLat = 90, maxLat = -90, minLng = 180, maxLng = -180;
            for (double[] vertex : ring) {
                minLat = Math.min(minLat, vertex[0]);
                maxLat = Math.max(maxLat, vertex[0]);
                minLng = Math.min(minLng, vertex[1]);
                maxLng = Math.max(maxLng, vertex[1]);
            }
            check(point[0] >= minLat - 1e-7 && point[0] <= maxLat + 1e-7,
                "latitude inside boundary for " + point[0] + "," + point[1]);
            check(insideLongitude(point[1], minLng, maxLng),
                "longitude inside boundary for " + point[0] + "," + point[1]);
            double[][] polygon = S2CellGrid.polygon(id);
            check(polygon.length == 5, "closed boundary");
            near(polygon[0][0], polygon[4][0], 1e-12, "polygon closes latitude");
            near(polygon[0][1], polygon[4][1], 1e-12, "polygon closes longitude");
            check(S2CellGrid.level(id) == 17, "requested level 17");
        }

        // The cover includes the cell of every sampled point in a normal viewport.
        Random random = new Random(20261211L);
        for (double[] pair : new double[][]{{10,170},{10,-170},{-36.85,174.76},{0,179.9999}}) {
            double y = pair[0], x = pair[1];
            check(S2CellGrid.cells(17,y-.0001,x-.0001,y+.0001,x+.0001,4096)
                    .contains(S2CellGrid.cellId(17,y,x)), "cover at " + x);
        }
        List<Long> london = S2CellGrid.cells(14, 51.45, -0.20, 51.55, -0.05, 4096);
        check(!london.isEmpty(), "London level-14 cover");
        for (Long id : london) check(S2CellGrid.level(id) == 14, "cover uses level 14");
        for (int i = 0; i < 200; i++) {
            double lat = 51.45 + random.nextDouble() * 0.10;
            double lng = -0.20 + random.nextDouble() * 0.15;
            check(london.contains(S2CellGrid.cellId(14, lat, lng)), "covered point " + lat + "," + lng);
        }

        // A viewport that crosses the antimeridian still covers both sides.
        List<Long> dateline = S2CellGrid.cells(17, 9.995, 179.995, 10.005, -179.995, 4096);
        check(!dateline.isEmpty(), "dateline cover");
        for (int i = 0; i < 40; i++) {
            double lat = 9.995 + random.nextDouble() * 0.01;
            double lng = i % 2 == 0
                ? 179.995 + random.nextDouble() * 0.005
                : -180 + random.nextDouble() * 0.005;
            check(dateline.contains(S2CellGrid.cellId(17, lat, lng)), "dateline point " + lat + "," + lng);
        }

        // A polar viewport works even though level-0/1 cells touch the pole.
        List<Long> polar = S2CellGrid.cells(10, 89.5, -180, 90, 180, 4096);
        check(!polar.isEmpty(), "polar cover");
        check(polar.contains(S2CellGrid.cellId(10, 89.99, 20)), "polar point covered");
        check(polar.contains(S2CellGrid.cellId(10, 89.99, -170)), "polar point across dateline covered");

        check(S2CellGrid.cells(14,81,-180,85,180).isEmpty(), "full longitude span respects cell cap");
        List<Long> all = S2CellGrid.cells(8,81,-180,85,180,4096);
        check(!all.isEmpty(), "full longitude span under cap");
        for (int longitude=-180;longitude<180;longitude+=10)
            check(all.contains(S2CellGrid.cellId(8,83,longitude)), "full longitude sample " + longitude);

        // Exceeding the cap returns no cells rather than a partial grid.
        check(S2CellGrid.cells(17, -60, -170, 60, 170, 8).isEmpty(), "cap exceeded returns empty");

        System.out.println("PASS: S2 face ids, levels, boundaries, viewport covers, dateline and poles");
    }

    private static boolean insideLongitude(double longitude, double min, double max) {
        if (max - min > 180) {
            return longitude >= min || longitude <= max;
        }
        return longitude >= min && longitude <= max;
    }
}
