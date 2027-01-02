package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic one-way walks and closed circuits over loaded map POIs.
 *
 * Pure coordinate logic with no Android or JSON dependency, so it unit-tests in plain
 * Java and is reusable by {@link AutoWalkDialog}. The dialog converts the game's POI
 * snapshot into plain latitude/longitude pairs and hands them here; this class only ever
 * reads coordinates and never moves the avatar.
 */
public final class AutoWalkPlanner {
    /** Safety ceiling shared with the route engine; the UI maximum is the loaded POI count. */
    public static final int MAX_STOPS = MotionEngine.MAX_ROUTE_STOPS;
    private static final double EARTH_RADIUS_METERS = 6371008.8;
    /** POIs within this many metres of one already kept are treated as the same stop. */
    static final double DEDUPE_METERS = 1.0;

    private AutoWalkPlanner() {}

    /** A plan plus the counts needed to explain honestly how many stops were really loaded. */
    public static final class Plan {
        /** Ordered [lat,lon] waypoints in visit order; length is 0..min(requested, available). */
        public final double[][] route;
        /** Stops the user asked for (already validated to 1..MAX_STOPS). */
        public final int requested;
        /** Unique valid POIs that were actually loaded. */
        public final int available;
        Plan(double[][] route, int requested, int available) {
            this.route = route; this.requested = requested; this.available = available;
        }
        public int selected() { return route.length; }
        public boolean empty() { return route.length == 0; }
        /** True when fewer stops were loaded than the user asked for; the caller must not pretend otherwise. */
        public boolean fewerThanRequested() { return route.length < requested; }
    }

    static boolean valid(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    }

    /** Independent great-circle distance in metres; only its ordering is relied on. */
    static double meters(double lat1, double lon1, double lat2, double lon2) {
        double a = Math.sin(Math.toRadians(lat2 - lat1) / 2), b = Math.sin(Math.toRadians(lon2 - lon1) / 2);
        double h = a * a + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * b * b;
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.sqrt(Math.min(1, Math.max(0, h))));
    }

    /** Finite, in-range, de-duplicated POIs in first-seen order; deterministic for identical input. */
    public static double[][] filter(double[][] points) {
        return filter(points, null, null);
    }

    private static double[][] filter(double[][] points, boolean[] first, boolean[] keptFlags) {
        List<double[]> kept = new ArrayList<>();
        if (points != null) for (int i = 0; i < points.length; i++) {
            double[] p = points[i];
            if (p == null || p.length < 2) continue;
            double lat = p[0], lon = p[1];
            if (!valid(lat, lon)) continue;
            boolean duplicate = false;
            for (double[] k : kept) if (meters(k[0], k[1], lat, lon) <= DEDUPE_METERS) { duplicate = true; break; }
            if (duplicate) continue;
            if (keptFlags != null) keptFlags[kept.size()] = i < first.length && first[i];
            kept.add(new double[]{lat, lon});
        }
        return kept.toArray(new double[kept.size()][]);
    }

    /** Convenience overload for callers holding a list of pairs. */
    public static Plan plan(double originLat, double originLon, List<double[]> points, int count) {
        return plan(originLat, originLon, points == null ? null : points.toArray(new double[points.size()][]), count);
    }

    /** As {@link #plan(double, double, double[][], int)}; stops flagged in {@code first} are all visited before the rest. */
    public static Plan plan(double originLat, double originLon, double[][] points, boolean[] first, int count) {
        return plan(originLat, originLon, points, first, count, false);
    }

    /** Select the same nearby stops in either mode. Loops also account for the leg back to the first stop. */
    public static Plan plan(double originLat, double originLon, double[][] points, boolean[] first, int count, boolean loop) {
        return plan(originLat, originLon, points, first, count, loop, null);
    }

    private static Plan plan(double originLat, double originLon, double[][] points, boolean[] first,
                             int count, boolean loop, double[][] visited) {
        if (!valid(originLat, originLon)) throw new IllegalArgumentException("Avatar position is not a valid coordinate.");
        if (count < 1 || count > MAX_STOPS) throw new IllegalArgumentException("Choose between 1 and " + MAX_STOPS + " stops.");
        boolean[] flags = first == null || points == null ? null : new boolean[points.length];
        double[][] pool = filter(points, first, flags);
        int target = Math.min(count, pool.length);
        // When replanning mid-lap, pin the start and the current stop. Only the unwalked part can move.
        int prefix = visited == null ? 0 : Math.min(2, visited.length);
        double[][] route = new double[prefix + target][];
        if (prefix > 0) route[0] = visited[0];
        if (prefix == 2) route[1] = visited[visited.length - 1];
        int priorityEnd = prefix;
        boolean[] used = new boolean[pool.length];
        double curLat = originLat, curLon = originLon;
        for (int step = prefix; step < route.length; step++) {
            int best = -1;
            double bestDist = Double.POSITIVE_INFINITY;
            boolean bestFirst = false;
            for (int i = 0; i < used.length; i++) {
                if (used[i]) continue;
                boolean flagged = flags != null && flags[i];
                if (bestFirst && !flagged) continue;
                double d = meters(curLat, curLon, pool[i][0], pool[i][1]);
                if ((flagged && !bestFirst) || d < bestDist) { bestDist = d; best = i; bestFirst = flagged; }
            }
            used[best] = true;
            if (bestFirst) priorityEnd++;
            route[step] = pool[best];
            curLat = route[step][0]; curLon = route[step][1];
        }
        if (loop) route = improveCircuit(route, Math.max(1, prefix), priorityEnd);
        if (prefix > 0) route = java.util.Arrays.copyOfRange(route, prefix, route.length);
        return new Plan(route, count, pool.length);
    }

    /** A stop this close to one already visited counts as that stop. */
    static final double VISITED_METERS = 5.0;

    private static boolean eligible(double[] p, boolean spun, double[][] visited) {
        if (spun || p == null || p.length < 2 || !valid(p[0], p[1])) return false;
        if (visited != null) for (double[] v : visited)
            if (v != null && v.length >= 2 && meters(v[0], v[1], p[0], p[1]) <= VISITED_METERS) return false;
        return true;
    }

    /**
     * The next stop for a walk that chooses one stop at a time: the nearest valid stop that is not
     * near a {@code visited} point, leaving out spun stops when {@code skipSpun}, and taking lured
     * stops before all others when {@code lureFirst}. Returns its index in {@code points}, or -1.
     */
    public static int next(double lat, double lon, double[][] points, boolean[] spun, boolean[] lured,
                           double[][] visited, boolean skipSpun, boolean lureFirst) {
        if (!valid(lat, lon) || points == null) return -1;
        int best = -1;
        double bestDist = Double.POSITIVE_INFINITY;
        boolean bestLured = false;
        for (int i = 0; i < points.length; i++) {
            double[] p = points[i];
            if (!eligible(p, skipSpun && spun != null && i < spun.length && spun[i], visited)) continue;
            boolean flagged = lureFirst && lured != null && i < lured.length && lured[i];
            if (bestLured && !flagged) continue;
            double d = meters(lat, lon, p[0], p[1]);
            if ((flagged && !bestLured) || d < bestDist) { bestDist = d; best = i; bestLured = flagged; }
        }
        return best;
    }

    /** First lap of a skip-spun loop. A new snapshot may change the order or eligibility of its stops. */
    public static final class LiveLoop {
        private double[][] route = new double[0][];
        private int cursor;

        /** Returns an index in the current snapshot. Pass null for lured to ignore lure priority. */
        public int next(double lat, double lon, double[][] points, boolean[] spun, boolean[] lured,
                        double[][] visited, int remaining) {
            if (!valid(lat, lon) || points == null || remaining < 1) return -1;
            double[] wanted = cursor < route.length ? route[cursor] : null;
            double[][] available = new double[points.length][];
            int match = -1;
            boolean hasLure = false;
            for (int i = 0; i < points.length; i++) {
                double[] p = points[i];
                if (!eligible(p, spun != null && i < spun.length && spun[i], visited)) continue;
                available[i] = p;
                if (lured != null && i < lured.length && lured[i]) hasLure = true;
                if (wanted != null && p[0] == wanted[0] && p[1] == wanted[1]) match = i;
            }
            // Keep the planned order across arrivals, unless the next stop is gone, spun or outranked.
            if (match >= 0 && (!hasLure || (match < lured.length && lured[match]))) {
                cursor++;
                return match;
            }
            route = plan(lat, lon, available, lured, Math.min(remaining, MAX_STOPS), true, visited).route;
            cursor = 0;
            if (route.length == 0) return -1;
            double[] next = route[cursor++];
            for (int i = 0; i < available.length; i++) {
                double[] p = available[i];
                if (p != null && p[0] == next[0] && p[1] == next[1]) return i;
            }
            return -1;
        }
    }

    /** Above this many stops the circuit keeps the given order; the improvement pass is quadratic. */
    static final int CIRCUIT_OPTIMIZE_LIMIT = 1000;
    private static final int CIRCUIT_PASSES = 30;

    /**
     * Reorders visited stops into a closed circuit for looping, so the last stop leads back to the
     * first without a long return leg. Duplicates are dropped, then crossing legs are uncrossed
     * (2-opt) until none improve; the result is a good circuit, not a guaranteed shortest one.
     * The route begins with the stop after the one nearest ({@code lat}, {@code lon}) and ends on it,
     * so a walker standing on its last stop carries straight on.
     */
    public static double[][] circuit(double[][] points, double lat, double lon) {
        double[][] tour = improveCircuit(filter(points), 1, 0);
        int n = tour.length;
        if (n < 2) return tour;
        int here = 0;
        if (valid(lat, lon)) {
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < n; i++) { double d = meters(lat, lon, tour[i][0], tour[i][1]); if (d < best) { best = d; here = i; } }
        } else here = n - 1;
        double[][] route = new double[n][];
        for (int i = 0; i < n; i++) route[i] = tour[(here + 1 + i) % n];
        return route;
    }

    /** Bounded 2-opt. Keep the entry fixed and reverse only stops within the same priority group. */
    private static double[][] improveCircuit(double[][] tour, int fixed, int priorityEnd) {
        int n = tour.length;
        if (n < 3 || n > CIRCUIT_OPTIMIZE_LIMIT) return tour;
        // Precompute 3D positions for cheap local distances, including crossings of the date line.
        double[][] xyz = new double[n][3];
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            double lat = Math.toRadians(tour[i][0]), lon = Math.toRadians(tour[i][1]);
            double radius = EARTH_RADIUS_METERS * Math.cos(lat);
            xyz[i][0] = radius * Math.cos(lon);
            xyz[i][1] = radius * Math.sin(lon);
            xyz[i][2] = EARTH_RADIUS_METERS * Math.sin(lat);
            order[i] = i;
        }
        boolean improved = true;
        for (int pass = 0; improved && pass < CIRCUIT_PASSES; pass++) {
            improved = false;
            for (int i = fixed; i < n - 1; i++) {
                int end = i < priorityEnd ? priorityEnd : n;
                for (int j = i + 1; j < end; j++) {
                    if (i == 1 && j == n - 1) continue; // same circuit in reverse
                    double[] a = xyz[order[i - 1]], b = xyz[order[i]], c = xyz[order[j]], d = xyz[order[(j + 1) % n]];
                    double ab = chord(a, b), cd = chord(c, d), ac = chord(a, c), bd = chord(b, d);
                    double saved = (ab + cd) - (ac + bd);
                    // On a straight street several orders can tie. Split a long leg across both directions.
                    if (saved > 1e-6 || (Math.abs(saved) <= 1e-6 && Math.max(ac, bd) < Math.max(ab, cd) - 1e-6)) {
                        reverse(order, i, j);
                        improved = true;
                    }
                }
            }
        }
        // When either direction is valid, leave the shorter edge at the start for the return trip.
        if (fixed == 1 && (priorityEnd <= 1 || priorityEnd == n)
                && chord(xyz[0], xyz[order[1]]) + 1e-6 < chord(xyz[0], xyz[order[n - 1]])) {
            reverse(order, 1, n - 1);
        }
        double[][] sorted = new double[n][];
        for (int i = 0; i < n; i++) sorted[i] = tour[order[i]];
        return sorted;
    }

    private static double chord(double[] a, double[] b) {
        double x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
        return Math.sqrt(x * x + y * y + z * z);
    }

    private static void reverse(int[] order, int lo, int hi) {
        while (lo < hi) {
            int tmp = order[lo];
            order[lo++] = order[hi];
            order[hi--] = tmp;
        }
    }

    /**
     * Build a nearest-neighbour route of up to {@code count} unique POIs, starting from the avatar.
     * Ties break on first-seen (filtered) order, so identical inputs always yield the same route.
     * The route is never padded to {@code count}: it holds only POIs that were actually loaded.
     */
    public static Plan plan(double originLat, double originLon, double[][] points, int count) {
        return plan(originLat, originLon, points, null, count);
    }
}
