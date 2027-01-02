package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Dependency-free S2 cell geometry for the world map's optional grid layers.
 *
 * <p>The face/uv/st/ij projections and the Hilbert lookup tables are the standard S2 algorithm from
 * Google's s2geometry (Apache License 2.0): {@code s2coords.h}, {@code s2coords_internal.h} and
 * {@code s2cell_id.cc}. The constants below are copied from those files:
 * <ul>
 *   <li>{@code kMaxLevel = 30}, {@code kPosBits = 2 * 30 + 1 = 61}.</li>
 *   <li>{@code kSwapMask = 0x01}, {@code kInvertMask = 0x02}.</li>
 *   <li>{@code kPosToIJ} and {@code kPosToOrientation}.</li>
 *   <li>The quadratic st/uv projection ({@code S2_PROJECTION == S2_QUADRATIC_PROJECTION}).</li>
 * </ul>
 * Only conversion in, boundary vertices and a bounded bounding-box cover are exposed; no other S2
 * feature (union, metric, indexing) is needed by the map.
 */
public final class S2CellGrid {
    /** S2's maximum subdivision level. */
    public static final int MAX_LEVEL = 30;
    /** Default cap for a viewport cover; callers draw nothing rather than a misleading partial grid. */
    public static final int DEFAULT_LIMIT = 2048;

    private static final double PI = Math.PI;
    /** S2CellId: 3 face bits (61..63) plus 61 position bits; bit 0 is set only for leaf cells. */
    private static final int POS_BITS = 2 * MAX_LEVEL + 1;
    private static final int MAX_SIZE = 1 << MAX_LEVEL;
    private static final int SWAP_MASK = 0x01;
    private static final int INVERT_MASK = 0x02;

    // kPosToIJ[orientation][pos] -> ij, from s2coords_internal.h.
    private static final int[][] POS_TO_IJ = {
        {0, 1, 3, 2},
        {0, 2, 3, 1},
        {3, 2, 0, 1},
        {3, 1, 0, 2},
    };
    // kPosToOrientation from s2coords_internal.h.
    private static final int[] POS_TO_ORIENTATION = {SWAP_MASK, 0, 0, INVERT_MASK | SWAP_MASK};

    // kLookup.pos / kLookup.ij built exactly as in s2cell_id.cc. Each key is
    // (4 bits of i << 6) | (4 bits of j << 2) | 2 orientation bits.
    private static final int[] LOOKUP_POS = new int[1 << 10];
    private static final int[] LOOKUP_IJ = new int[1 << 10];

    static {
        initLookupCell(0, 0, 0, 0, 0, 0);
        initLookupCell(0, 0, 0, SWAP_MASK, 0, SWAP_MASK);
        initLookupCell(0, 0, 0, INVERT_MASK, 0, INVERT_MASK);
        initLookupCell(0, 0, 0, SWAP_MASK | INVERT_MASK, 0, SWAP_MASK | INVERT_MASK);
    }

    private S2CellGrid() {}

    private static void initLookupCell(int level, int i, int j, int originalOrientation, int position,
                                       int orientation) {
        if (level == 4) {
            int ij = (i << 4) + j;
            LOOKUP_POS[(ij << 2) + originalOrientation] = (position << 2) + orientation;
            LOOKUP_IJ[(position << 2) + originalOrientation] = (ij << 2) + orientation;
            return;
        }
        level++;
        i <<= 1;
        j <<= 1;
        position <<= 2;
        int[] order = POS_TO_IJ[orientation];
        for (int child = 0; child < 4; child++) {
            int ij = order[child];
            initLookupCell(level, i + (ij >> 1), j + (ij & 1), originalOrientation,
                position + child, orientation ^ POS_TO_ORIENTATION[child]);
        }
    }

    /** S2CellId for {@code latitude}/{@code longitude} at {@code level}; the input is clamped to the poles. */
    public static long cellId(int level, double latitude, double longitude) {
        checkLevel(level);
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)) {
            throw new IllegalArgumentException("Invalid coordinates");
        }
        double lat = Math.max(-90, Math.min(90, latitude));
        double phi = Math.toRadians(lat), theta = Math.toRadians(longitude);
        double cos = Math.cos(phi);
        double x = cos * Math.cos(theta), y = cos * Math.sin(theta), z = Math.sin(phi);
        double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
        int face;
        if (ax >= ay && ax >= az) face = x >= 0 ? 0 : 3;
        else if (ay >= az) face = y >= 0 ? 1 : 4;
        else face = z >= 0 ? 2 : 5;
        double u, v;
        switch (face) {
            case 0: u = y / x; v = z / x; break;
            case 1: u = -x / y; v = z / y; break;
            case 2: u = -x / z; v = -y / z; break;
            case 3: u = z / x; v = y / x; break;
            case 4: u = z / y; v = -x / y; break;
            default: u = -y / z; v = -x / z; break;
        }
        long leaf = fromFaceIJ(face, stToIJ(uvToST(u)), stToIJ(uvToST(v)));
        return level == MAX_LEVEL ? leaf : parent(leaf, level);
    }

    /** The ancestor of {@code cellId} at {@code level}; the cell itself for a leaf. */
    public static long parent(long cellId, int level) {
        checkLevel(level);
        checkValid(cellId);
        long lsb = 1L << (2 * (MAX_LEVEL - level));
        return (cellId & -lsb) | lsb;
    }

    /** The subdivision level encoded in {@code cellId}. */
    public static int level(long cellId) {
        checkValid(cellId);
        return MAX_LEVEL - (Long.numberOfTrailingZeros(cellId) >>> 1);
    }

    /** The cube face (0..5) encoded in {@code cellId}. */
    public static int face(long cellId) {
        return (int) ((cellId >>> POS_BITS) & 7);
    }

    /**
     * The four boundary vertices of {@code cellId} as {@code {latitude, longitude}} pairs, in S2
     * order (south-west, south-east, north-east, north-west). Edges are geodesics; at the small cell
     * sizes used by the map the straight segments between these vertices are visually exact.
     */
    public static double[][] boundary(long cellId) {
        checkValid(cellId);
        int level = level(cellId);
        int[] ij = new int[2];
        int face = toFaceIJ(cellId, ij);
        int size = 1 << (MAX_LEVEL - level);
        int i = ij[0] & -size;
        int j = ij[1] & -size;
        int[][] corners = {{i, j}, {i + size, j}, {i + size, j + size}, {i, j + size}};
        double[][] ring = new double[4][];
        for (int k = 0; k < 4; k++) ring[k] = vertex(face, corners[k][0], corners[k][1]);
        return ring;
    }

    /** The boundary ring closed back to its first vertex, ready for a filled map path. */
    public static double[][] polygon(long cellId) {
        double[][] ring = boundary(cellId);
        double[][] closed = new double[5][];
        System.arraycopy(ring, 0, closed, 0, 4);
        closed[4] = new double[] {ring[0][0], ring[0][1]};
        return closed;
    }

    /** All cells at {@code level} that may intersect the viewport, capped by {@link #DEFAULT_LIMIT}. */
    public static List<Long> cells(int level, double south, double west, double north, double east) {
        return cells(level, south, west, north, east, DEFAULT_LIMIT);
    }

    /**
     * Cells at {@code level} whose area intersects the latitude range and the eastward longitude
     * arc from {@code west} to {@code east}. {@code east} may be less than {@code west} when the
     * viewport crosses the antimeridian. Returns an empty list when the cover would exceed
     * {@code limit}, so a caller never draws a partial or misleading grid.
     */
    public static List<Long> cells(int level, double south, double west, double north, double east,
                                   int limit) {
        checkLevel(level);
        if (limit < 1) throw new IllegalArgumentException("limit must be positive");
        if (!Double.isFinite(south) || !Double.isFinite(west) || !Double.isFinite(north)
            || !Double.isFinite(east)) {
            throw new IllegalArgumentException("Invalid bounds");
        }
        if (south > north) throw new IllegalArgumentException("south must not exceed north");
        if (west < -180 || west > 180 || east < -180 || east > 180) {
            throw new IllegalArgumentException("Invalid longitude");
        }
        double lowLat = Math.max(-90, south), highLat = Math.min(90, north);
        if (lowLat > highLat) return Collections.emptyList();
        List<double[]> longitudes = longitudeIntervals(west, east);
        List<Long> out = new ArrayList<>();
        for (int face = 0; face < 6; face++) {
            long faceCell = ((long) face << POS_BITS) | (1L << (POS_BITS - 1));
            if (!cover(faceCell, 0, level, lowLat, highLat, longitudes, limit, out)) {
                return Collections.emptyList();
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static boolean cover(long cell, int cellLevel, int targetLevel, double south,
                                 double north, List<double[]> longitudes, int limit, List<Long> out) {
        // Level 0/1 cells touch the poles, where a corner latitude/longitude rectangle does not
        // describe the cell. They are cheap to keep, so only prune from level 2 onwards.
        if (cellLevel > 1 && !intersects(cell, south, north, longitudes)) return true;
        if (cellLevel == targetLevel) {
            out.add(cell);
            return out.size() <= limit;
        }
        long halfLsb = Long.lowestOneBit(cell) >> 2;
        for (int child = 0; child < 4; child++) {
            long next = cell + (2L * child - 3) * halfLsb;
            if (!cover(next, cellLevel + 1, targetLevel, south, north, longitudes, limit, out)) {
                return false;
            }
        }
        return true;
    }

    private static boolean intersects(long cell, double south, double north,
                                      List<double[]> longitudes) {
        double[][] ring = boundary(cell);
        double minLat = 90, maxLat = -90, minLng = Double.POSITIVE_INFINITY, maxLng = Double.NEGATIVE_INFINITY;
        // Compare samples in one continuous longitude interval around the first vertex.
        double origin = ring[0][1];
        double[] point = new double[3];
        double[][] vectors = new double[4][];
        for (int k = 0; k < 4; k++) {
            minLat = Math.min(minLat, ring[k][0]);
            maxLat = Math.max(maxLat, ring[k][0]);
            double lng = origin + Math.IEEEremainder(ring[k][1] - origin, 360);
            minLng = Math.min(minLng, lng);
            maxLng = Math.max(maxLng, lng);
            toVector(ring[k][0], ring[k][1], point);
            vectors[k] = point.clone();
        }
        // Sample edge midpoints and the cell centre: a geodesic edge can bulge poleward of both
        // corners, and the centre keeps small polar cells from being pruned.
        for (int k = 0; k < 4; k++) {
            double[] a = vectors[k], b = vectors[(k + 1) & 3];
            if (sample(a, b, point)) {
                minLat = Math.min(minLat, point[0]);
                maxLat = Math.max(maxLat, point[0]);
                minLng = Math.min(minLng, origin + Math.IEEEremainder(point[1] - origin, 360));
                maxLng = Math.max(maxLng, origin + Math.IEEEremainder(point[1] - origin, 360));
            }
        }
        double cx = 0, cy = 0, cz = 0;
        for (double[] v : vectors) { cx += v[0]; cy += v[1]; cz += v[2]; }
        if (sample(new double[] {cx, cy, cz}, null, point)) {
            minLat = Math.min(minLat, point[0]);
            maxLat = Math.max(maxLat, point[0]);
            minLng = Math.min(minLng, origin + Math.IEEEremainder(point[1] - origin, 360));
            maxLng = Math.max(maxLng, origin + Math.IEEEremainder(point[1] - origin, 360));
        }
        if (maxLat < south || minLat > north) return false;
        if (maxLat >= 90 || minLat <= -90) return true;
        List<double[]> cellLongitudes = longitudeIntervals(minLng, maxLng);
        for (double[] a : cellLongitudes) {
            for (double[] b : longitudes) {
                if (a[0] <= b[1] && b[0] <= a[1]) return true;
            }
        }
        return false;
    }

    private static boolean sample(double[] a, double[] b, double[] latLng) {
        double x = a[0], y = a[1], z = a[2];
        if (b != null) { x += b[0]; y += b[1]; z += b[2]; }
        double length = Math.sqrt(x * x + y * y + z * z);
        if (!(length > 1e-12)) return false;
        latLng[0] = Math.toDegrees(Math.atan2(z, Math.sqrt(x * x + y * y)));
        latLng[1] = Math.toDegrees(Math.atan2(y, x));
        return true;
    }

    private static void toVector(double latitude, double longitude, double[] out) {
        double phi = Math.toRadians(latitude), theta = Math.toRadians(longitude);
        double cos = Math.cos(phi);
        out[0] = cos * Math.cos(theta);
        out[1] = cos * Math.sin(theta);
        out[2] = Math.sin(phi);
    }

    /** Non-wrapping longitude intervals covering the eastward arc from {@code west} to {@code east}. */
    private static List<double[]> longitudeIntervals(double west, double east) {
        List<double[]> out = new ArrayList<>(2);
        double span = east - west;
        if (Math.abs(span) >= 360.0 - 1e-9) {
            out.add(new double[] {-180, 180});
            return out;
        }
        span -= Math.floor(span / 360.0) * 360.0;
        if (span < 1e-9) {
            out.add(new double[] {west, west});
            return out;
        }
        if (span >= 360.0 - 1e-9) {
            out.add(new double[] {-180, 180});
            return out;
        }
        double low = wrapLongitude(west);
        double high = low + span;
        if (high <= 180) {
            out.add(new double[] {low, high});
        } else {
            out.add(new double[] {low, 180});
            out.add(new double[] {-180, high - 360});
        }
        return out;
    }

    private static double wrapLongitude(double longitude) {
        return longitude - 360.0 * Math.floor((longitude + 180.0) / 360.0);
    }

    private static double[] vertex(int face, int i, int j) {
        double u = stToUV(i / (double) MAX_SIZE);
        double v = stToUV(j / (double) MAX_SIZE);
        double[] p = faceUVtoXYZ(face, u, v);
        double radius = Math.sqrt(p[0] * p[0] + p[1] * p[1]);
        return new double[] {
            Math.toDegrees(Math.atan2(p[2], radius)),
            Math.toDegrees(Math.atan2(p[1], p[0])),
        };
    }

    private static double[] faceUVtoXYZ(int face, double u, double v) {
        switch (face) {
            case 0: return new double[] {1, u, v};
            case 1: return new double[] {-u, 1, v};
            case 2: return new double[] {-u, -v, 1};
            case 3: return new double[] {-1, -v, -u};
            case 4: return new double[] {v, -1, -u};
            default: return new double[] {v, u, -1};
        }
    }

    private static double stToUV(double s) {
        return s >= 0.5 ? (4 * s * s - 1) / 3.0 : (1 - 4 * (1 - s) * (1 - s)) / 3.0;
    }

    private static double uvToST(double u) {
        return u >= 0 ? 0.5 * Math.sqrt(1 + 3 * u) : 1 - 0.5 * Math.sqrt(1 - 3 * u);
    }

    private static int stToIJ(double s) {
        if (!(s > 0)) return 0;
        long index = (long) Math.floor(MAX_SIZE * s);
        return (int) Math.min(MAX_SIZE - 1, index);
    }

    private static long fromFaceIJ(int face, int i, int j) {
        long n = ((long) face) << (POS_BITS - 1);
        int bits = face & SWAP_MASK;
        for (int k = 7; k >= 0; k--) {
            int mask = (1 << 4) - 1;
            bits += ((i >> (k * 4)) & mask) << (4 + 2);
            bits += ((j >> (k * 4)) & mask) << 2;
            bits = LOOKUP_POS[bits];
            n |= ((long) (bits >> 2)) << (k * 2 * 4);
            bits &= SWAP_MASK | INVERT_MASK;
        }
        return n * 2 + 1;
    }

    /** Decodes the leaf (i,j) containing the cell; the cell's own level is encoded in the id. */
    private static int toFaceIJ(long cellId, int[] ij) {
        int i = 0, j = 0;
        int face = face(cellId);
        int bits = face & SWAP_MASK;
        for (int k = 7; k >= 0; k--) {
            int count = (k == 7) ? (MAX_LEVEL - 7 * 4) : 4;
            bits += (int) ((cellId >>> (k * 2 * 4 + 1)) & ((1L << (2 * count)) - 1)) << 2;
            bits = LOOKUP_IJ[bits];
            i += (bits >> (4 + 2)) << (k * 4);
            j += ((bits >> 2) & ((1 << 4) - 1)) << (k * 4);
            bits &= SWAP_MASK | INVERT_MASK;
        }
        ij[0] = i;
        ij[1] = j;
        return face;
    }

    private static void checkLevel(int level) {
        if (level < 0 || level > MAX_LEVEL) throw new IllegalArgumentException("Invalid S2 level");
    }

    private static void checkValid(long cellId) {
        if (cellId == 0 || face(cellId) > 5) throw new IllegalArgumentException("Invalid S2 cell id");
    }
}
