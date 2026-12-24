package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic nearest-neighbour route planning over loaded map POIs.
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
        List<double[]> kept = new ArrayList<>();
        if (points != null) for (double[] p : points) {
            if (p == null || p.length < 2) continue;
            double lat = p[0], lon = p[1];
            if (!valid(lat, lon)) continue;
            boolean duplicate = false;
            for (double[] k : kept) if (meters(k[0], k[1], lat, lon) <= DEDUPE_METERS) { duplicate = true; break; }
            if (!duplicate) kept.add(new double[]{lat, lon});
        }
        return kept.toArray(new double[kept.size()][]);
    }

    /** Convenience overload for callers holding a list of pairs. */
    public static Plan plan(double originLat, double originLon, List<double[]> points, int count) {
        return plan(originLat, originLon, points == null ? null : points.toArray(new double[points.size()][]), count);
    }

    /** As {@link #plan(double, double, double[][], int)}; stops flagged in {@code first} are all visited before the rest. */
    public static Plan plan(double originLat, double originLon, double[][] points, boolean[] first, int count) {
        if (!valid(originLat, originLon)) throw new IllegalArgumentException("Avatar position is not a valid coordinate.");
        if (count < 1 || count > MAX_STOPS) throw new IllegalArgumentException("Choose between 1 and " + MAX_STOPS + " stops.");
        // Same first-seen de-duplication as filter(), keeping each kept stop's flag.
        List<double[]> pool = new ArrayList<>();
        List<Boolean> flags = new ArrayList<>();
        if (points != null) for (int i = 0; i < points.length; i++) {
            double[] p = points[i];
            if (p == null || p.length < 2 || !valid(p[0], p[1])) continue;
            boolean duplicate = false;
            for (double[] k : pool) if (meters(k[0], k[1], p[0], p[1]) <= DEDUPE_METERS) { duplicate = true; break; }
            if (duplicate) continue;
            pool.add(new double[]{p[0], p[1]});
            flags.add(first != null && i < first.length && first[i]);
        }
        int target = Math.min(count, pool.size());
        double[][] route = new double[target][];
        boolean[] used = new boolean[pool.size()];
        double curLat = originLat, curLon = originLon;
        for (int step = 0; step < target; step++) {
            int best = -1;
            double bestDist = Double.POSITIVE_INFINITY;
            boolean bestFirst = false;
            for (int i = 0; i < used.length; i++) {
                if (used[i]) continue;
                boolean flagged = flags.get(i);
                if (bestFirst && !flagged) continue;
                double d = meters(curLat, curLon, pool.get(i)[0], pool.get(i)[1]);
                if ((flagged && !bestFirst) || d < bestDist) { bestDist = d; best = i; bestFirst = flagged; }
            }
            used[best] = true;
            route[step] = pool.get(best).clone();
            curLat = route[step][0]; curLon = route[step][1];
        }
        return new Plan(route, count, pool.size());
    }

    /** A stop this close to one already visited counts as that stop. */
    static final double VISITED_METERS = 5.0;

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
            if (p == null || p.length < 2 || !valid(p[0], p[1])) continue;
            if (skipSpun && spun != null && i < spun.length && spun[i]) continue;
            boolean seen = false;
            if (visited != null) for (double[] v : visited)
                if (v != null && v.length >= 2 && meters(v[0], v[1], p[0], p[1]) <= VISITED_METERS) { seen = true; break; }
            if (seen) continue;
            boolean flagged = lureFirst && lured != null && i < lured.length && lured[i];
            if (bestLured && !flagged) continue;
            double d = meters(lat, lon, p[0], p[1]);
            if ((flagged && !bestLured) || d < bestDist) { bestDist = d; best = i; bestLured = flagged; }
        }
        return best;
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
        double[][] tour = filter(points);
        int n = tour.length;
        if (n < 2) return tour;
        if (n >= 4 && n <= CIRCUIT_OPTIMIZE_LIMIT) {
            // Flat metres around the first stop: exact enough to order stops a walk apart.
            double scale = Math.cos(Math.toRadians(tour[0][0])) * EARTH_RADIUS_METERS, lon0 = tour[0][1];
            double[] x = new double[n], y = new double[n];
            for (int i = 0; i < n; i++) {
                double dLon = tour[i][1] - lon0;
                if (dLon > 180) dLon -= 360; else if (dLon < -180) dLon += 360;
                x[i] = Math.toRadians(dLon) * scale; y[i] = Math.toRadians(tour[i][0]) * EARTH_RADIUS_METERS;
            }
            int[] order = new int[n];
            for (int i = 0; i < n; i++) order[i] = i;
            boolean improved = true;
            for (int pass = 0; improved && pass < CIRCUIT_PASSES; pass++) {
                improved = false;
                for (int i = 0; i < n - 1; i++) for (int j = i + 2; j < n; j++) {
                    if (i == 0 && j == n - 1) continue; // the same two legs
                    int a = order[i], b = order[i + 1], c = order[j], d = order[(j + 1) % n];
                    double before = Math.hypot(x[a] - x[b], y[a] - y[b]) + Math.hypot(x[c] - x[d], y[c] - y[d]);
                    double after = Math.hypot(x[a] - x[c], y[a] - y[c]) + Math.hypot(x[b] - x[d], y[b] - y[d]);
                    if (after < before - 1e-6) {
                        for (int lo = i + 1, hi = j; lo < hi; lo++, hi--) { int t = order[lo]; order[lo] = order[hi]; order[hi] = t; }
                        improved = true;
                    }
                }
            }
            double[][] sorted = new double[n][];
            for (int i = 0; i < n; i++) sorted[i] = tour[order[i]];
            tour = sorted;
        }
        int here = 0;
        if (valid(lat, lon)) {
            double best = Double.POSITIVE_INFINITY;
            for (int i = 0; i < n; i++) { double d = meters(lat, lon, tour[i][0], tour[i][1]); if (d < best) { best = d; here = i; } }
        } else here = n - 1;
        double[][] route = new double[n][];
        for (int i = 0; i < n; i++) route[i] = tour[(here + 1 + i) % n];
        return route;
    }

    /**
     * Build a nearest-neighbour route of up to {@code count} unique POIs, starting from the avatar.
     * Ties break on first-seen (filtered) order, so identical inputs always yield the same route.
     * The route is never padded to {@code count}: it holds only POIs that were actually loaded.
     */
    public static Plan plan(double originLat, double originLon, double[][] points, int count) {
        if (!valid(originLat, originLon)) throw new IllegalArgumentException("Avatar position is not a valid coordinate.");
        if (count < 1 || count > MAX_STOPS) throw new IllegalArgumentException("Choose between 1 and " + MAX_STOPS + " stops.");
        double[][] pool = filter(points);
        int target = Math.min(count, pool.length);
        double[][] route = new double[target][];
        boolean[] used = new boolean[pool.length];
        double curLat = originLat, curLon = originLon;
        for (int step = 0; step < target; step++) {
            int best = -1;
            double bestDist = Double.POSITIVE_INFINITY;
            for (int i = 0; i < pool.length; i++) {
                if (used[i]) continue;
                double d = meters(curLat, curLon, pool[i][0], pool[i][1]);
                if (d < bestDist) { bestDist = d; best = i; } // strict < keeps the earliest index on ties
            }
            used[best] = true;
            route[step] = new double[]{pool[best][0], pool[best][1]};
            curLat = pool[best][0]; curLon = pool[best][1];
        }
        return new Plan(route, count, pool.length);
    }
}
