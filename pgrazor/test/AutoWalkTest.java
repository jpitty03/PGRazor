import dev.pgrazor.MotionEngine;
import dev.pgrazor.AutoWalkPlanner;

/** Real-engine loop behaviour and pure planner validation; no Android dependencies. */
public class AutoWalkTest {
    static final double EARTH = 6371008.8;
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    static void near(double actual, double expected, double tolerance, String message) {
        check(Double.isFinite(actual) && Math.abs(actual - expected) <= tolerance, message + ": " + actual + " expected " + expected);
    }
    static void rejects(Runnable body, String message) {
        try { body.run(); throw new AssertionError(message); } catch (IllegalArgumentException expected) {}
    }
    // Independent haversine, rather than the engine's/planner's own measurement.
    static double meters(double lat1, double lon1, double lat2, double lon2) {
        double a = Math.sin(Math.toRadians(lat2 - lat1) / 2), b = Math.sin(Math.toRadians(lon2 - lon1) / 2);
        double h = a * a + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * b * b;
        return 2 * EARTH * Math.asin(Math.sqrt(Math.min(1, Math.max(0, h))));
    }
    static MotionEngine at(double latitude, double longitude) {
        MotionEngine e = new MotionEngine(); e.position(latitude, longitude); e.speed(3.6); return e; // 1 m/s
    }
    static final double DEG = Math.toDegrees(1.0 / EARTH); // one metre expressed in degrees on the equator

    static void testLoopEndAndBudget() {
        // A one-shot route stops at its final stop; the same route looping keeps walking past it.
        double[][] route = {{0, 0}, {0, 0.3 * DEG}};
        MotionEngine one = at(0, 0); one.speed(7.2); one.walkRoute(route, false); // 2 m/s -> 0.5 m / frame
        one.step(.25);
        check(!one.walking, "One-shot route stops at the final stop");
        near(one.longitude, 0.3 * DEG, DEG * 1e-3, "One-shot ends exactly at the last stop");

        MotionEngine loop = at(0, 0); loop.speed(7.2); loop.walkRoute(route, true);
        check(loop.walking && loop.enabled, "Loop route starts walking");
        loop.step(.25);
        // Reaches the last stop (0.3 m east) then wraps and spends only the unused 0.2 m back toward the
        // first stop, ending 0.1 m east. A fresh per-leg budget would have carried it past the first stop.
        check(loop.walking, "Looping route keeps walking past the final stop");
        near(loop.latitude, 0, 1e-9, "Equator loop stays on the equator");
        near(loop.longitude, 0.1 * DEG, DEG * 1e-3, "Wrap keeps only the frame's unused distance, no extra budget");
        near(meters(0, 0.3 * DEG, loop.latitude, loop.longitude), 0.2, 1e-4, "Exactly the leftover 0.2 m is spent after the wrap");
        check(loop.routeProgress().total == 2 && loop.routeProgress().active, "Loop keeps its two-stop route active");
        MotionEngine.RouteSnapshot snap = loop.routeSnapshot();
        check(snap != null && snap.points.length == 2 && snap.looping && snap.visited == loop.routeProgress().visited,
            "Route snapshot copies the walked route and its progress");
        snap.points[0][0] = 45;
        check(loop.routeSnapshot().points[0][0] != 45, "Route snapshot is a copy");
        MotionEngine single = at(0, 0); single.walkTo(0, 1);
        check(single.routeSnapshot() == null, "A plain walk is not a planned route");

        // Long-run: it never stops on its own and stays bounded within the route span.
        MotionEngine run = at(0, 0); run.walkRoute(new double[][]{{0, 2 * DEG}, {0, 4 * DEG}}, true);
        for (int i = 0; i < 400; i++) run.step(.25); // 100 m of travel over many laps; must terminate each frame
        check(run.walking, "Loop runs indefinitely without stopping");
        near(run.latitude, 0, 1e-9, "Loop stays on the equator");
        check(run.longitude >= -1e-9 && run.longitude <= 4 * DEG + 1e-6, "Loop stays within its longitude span");
    }

    static void testZeroSpeedResume() {
        MotionEngine e = at(0, 0); e.walkTo(0, 1); e.step(.25);
        double lat = e.latitude, lon = e.longitude;
        check(lon > 0 && e.walking, "Route is under way before pausing");
        e.speed(0);
        check(e.speedKmh == 0 && e.metersPerSecond() == 0, "Zero speed pauses travel without an automatic positive speed");
        e.step(.25);
        check(e.latitude == lat && e.longitude == lon && e.walking, "Zero speed holds position without losing the route");
        MotionEngine.RouteProgress paused = e.routeProgress();
        check(paused.active && paused.total == 1, "Route stays intact while paused at zero speed");
        e.speed(1.8); e.step(.25);
        check(e.longitude > lon, "Positive speed resumes the same route from where it paused");
        // Zero is the only sub-0.5 value allowed.
        rejects(() -> at(0, 0).speed(0.3), "Rejects speed between 0 and 0.5");
        rejects(() -> at(0, 0).speed(-1), "Rejects negative speed");
        e.speed(100);
        check(Math.abs(e.metersPerSecond() - 100 / 3.6) < 1e-9, "100 km/h reaches the motion engine");
        rejects(() -> e.speed(100.01), "Rejects speed above 100");
        check(e.speedKmh == 100, "Invalid entry leaves the current speed intact");
        rejects(() -> at(0, 0).speed(Double.NaN), "Rejects NaN speed");
    }

    static void testCoincidentLoopBounded() {
        // A fully coincident looping route must settle and never spin (this test hangs if it does).
        MotionEngine e = at(0, 0);
        double[][] coincident = new double[MotionEngine.MAX_ROUTE_STOPS][2]; // all {0,0}
        e.walkRoute(coincident, true);
        check(e.walking && e.enabled, "Coincident loop starts walking with a bounded first lap");
        for (int i = 0; i < 20; i++) e.step(.25);
        check(e.latitude == 0 && e.longitude == 0, "Coincident loop never moves");
        check(e.walking, "Coincident loop keeps walking without spinning");

        // A zero-distance (duplicate) leg mixed with real legs keeps progressing and looping.
        MotionEngine d = at(0, 0);
        d.walkRoute(new double[][]{{0, 2 * DEG}, {0, 2 * DEG}, {0, 4 * DEG}}, true);
        for (int i = 0; i < 300; i++) d.step(.25);
        check(d.walking, "Loop with a duplicate stop keeps walking");
        near(d.latitude, 0, 1e-9, "Duplicate-stop loop stays on the equator");
        check(d.longitude >= -1e-9 && d.longitude <= 4 * DEG + 1e-6, "Duplicate-stop loop stays within its span");
    }

    static void testCancellationClearsLoop() {
        double[][] route = {{0, 2 * DEG}, {0, 4 * DEG}};
        MotionEngine e = at(0, 0); e.walkRoute(route, true); e.step(.25);
        check(e.walking, "Loop is under way");
        e.stop();
        check(!e.walking && e.routeProgress().total == 0, "Stop clears the looping route");
        double lat = e.latitude, lon = e.longitude; e.step(.25);
        check(e.latitude == lat && e.longitude == lon, "Stopped loop never resumes");
        // After cancelling a loop, a fresh one-shot route must not inherit looping and must stop at its end.
        e.speed(7.2); e.walkRoute(new double[][]{{0, 0}, {0, 0.3 * DEG}}, false); e.step(.25); e.step(.25);
        check(!e.walking, "A one-shot route started after a loop does not keep looping");

        e = at(0, 0); e.walkRoute(route, true); e.input(1, 0);
        check(!e.walking && e.routeProgress().total == 0, "Manual input cancels the looping route");
        e = at(0, 0); e.walkRoute(route, true); e.pause();
        check(!e.enabled && !e.walking && e.routeProgress().total == 0, "Pause cancels the looping route");
        e.enabled = true; double plat = e.latitude, plon = e.longitude; e.step(.25);
        check(e.latitude == plat && e.longitude == plon, "Re-enabling never resumes a cancelled loop");
    }

    static void testPlannerCountAndValidation() {
        double[][] pts = {{0, 10 * DEG}, {0, 30 * DEG}, {0, 20 * DEG}}; // A(10m), B(30m), C(20m) east of origin
        check(AutoWalkPlanner.MAX_STOPS == MotionEngine.MAX_ROUTE_STOPS, "Nearby planner supports the route engine capacity");
        rejects(() -> AutoWalkPlanner.plan(0, 0, pts, 0), "Rejects a zero stop count");
        rejects(() -> AutoWalkPlanner.plan(0, 0, pts, AutoWalkPlanner.MAX_STOPS + 1), "Rejects a count above the ceiling");
        rejects(() -> AutoWalkPlanner.plan(Double.NaN, 0, pts, 3), "Rejects a non-finite avatar position");
        rejects(() -> AutoWalkPlanner.plan(0, 181, pts, 3), "Rejects an out-of-range avatar position");

        AutoWalkPlanner.Plan empty = AutoWalkPlanner.plan(0, 0, new double[0][], 10);
        check(empty.empty() && empty.available == 0 && empty.selected() == 0, "No loaded POIs yields an empty plan");
        check(empty.fewerThanRequested(), "An empty plan is honestly fewer than requested");

        AutoWalkPlanner.Plan capped = AutoWalkPlanner.plan(0, 0, pts, 2);
        check(capped.available == 3 && capped.selected() == 2, "Plan never pads beyond available, and honours the count");
        check(!capped.fewerThanRequested(), "Two of three for a count of two is not fewer than requested");

        AutoWalkPlanner.Plan over = AutoWalkPlanner.plan(0, 0, pts, 5);
        check(over.available == 3 && over.selected() == 3 && over.fewerThanRequested(), "Requesting more than loaded selects all and reports fewer");
    }

    static void testPlannerNearestNeighbourDeterminism() {
        // From origin: A(10m) nearest, then C(20m) before B(30m).
        double[][] pts = {{0, 10 * DEG}, {0, 30 * DEG}, {0, 20 * DEG}};
        AutoWalkPlanner.Plan plan = AutoWalkPlanner.plan(0, 0, pts, 3);
        check(plan.selected() == 3, "All three unique POIs selected");
        near(plan.route[0][1], 10 * DEG, DEG * 1e-9, "First stop is the nearest POI");
        near(plan.route[1][1], 20 * DEG, DEG * 1e-9, "Nearest-neighbour continues to the next closest");
        near(plan.route[2][1], 30 * DEG, DEG * 1e-9, "Nearest-neighbour finishes at the farthest");
        // Determinism: identical inputs give identical routes.
        AutoWalkPlanner.Plan again = AutoWalkPlanner.plan(0, 0, pts, 3);
        for (int i = 0; i < 3; i++) check(again.route[i][1] == plan.route[i][1], "Repeat plans are identical");
        // Ties break on first-seen order (strict less-than keeps the earliest index).
        AutoWalkPlanner.Plan tie = AutoWalkPlanner.plan(0, 0, new double[][]{{0, -10 * DEG}, {0, 10 * DEG}}, 2);
        near(tie.route[0][1], -10 * DEG, DEG * 1e-9, "Equidistant tie resolves to the first-seen POI");
        near(tie.route[1][1], 10 * DEG, DEG * 1e-9, "Then the remaining equidistant POI");
    }

    static void testPlannerFilterAndDedupe() {
        // Exact duplicate and a sub-metre near-duplicate both collapse to one stop.
        double[][] dupes = {{0, 0}, {0, 0}, {1e-7, 0}}; // 1e-7 deg ~ 0.011 m, within the 1 m dedupe radius
        check(AutoWalkPlanner.filter(dupes).length == 1, "Exact and sub-metre duplicates collapse to one POI");
        // Points more than a metre apart are kept distinct.
        check(AutoWalkPlanner.filter(new double[][]{{0, 0}, {0, 2 * DEG}}).length == 2, "POIs over a metre apart stay distinct");
        // Invalid entries are dropped; the one valid point survives.
        double[][] mixed = {{Double.NaN, 0}, {0, Double.POSITIVE_INFINITY}, {91, 0}, {0, 181}, null, {1}, {0, 0}};
        double[][] kept = AutoWalkPlanner.filter(mixed);
        check(kept.length == 1 && kept[0][0] == 0 && kept[0][1] == 0, "Non-finite, out-of-range, null and malformed POIs are filtered out");
        // A plan over dirty input still routes only the clean, de-duplicated POIs.
        AutoWalkPlanner.Plan plan = AutoWalkPlanner.plan(0, 0, mixed, 5);
        check(plan.available == 1 && plan.selected() == 1, "Dirty input routes only its one valid POI");
        check(AutoWalkPlanner.filter(null).length == 0, "Null POI input filters to nothing");
    }

    static double closed(double[][] r) {
        double total = 0;
        for (int i = 0; i < r.length; i++) total += meters(r[i][0], r[i][1], r[(i + 1) % r.length][0], r[(i + 1) % r.length][1]);
        return total;
    }

    // Narrower across than along, so nearest-neighbour zigzags all the way to the far end.
    static double[][] twoRows() {
        double[][] points = new double[10][];
        for (int i = 0; i < 5; i++) {
            points[i] = new double[]{0, i * 100 * DEG};
            points[i + 5] = new double[]{75 * DEG, i * 100 * DEG};
        }
        return points;
    }

    static void testLoopPlanning() {
        double[][] points = twoRows();
        double[][] oneWay = AutoWalkPlanner.plan(-5 * DEG, 0, points, null, 10, false).route;
        double[][] loop = AutoWalkPlanner.plan(-5 * DEG, 0, points, null, 10, true).route;
        check(java.util.Arrays.deepEquals(oneWay, AutoWalkPlanner.plan(-5 * DEG, 0, points, 10).route),
            "One-way walks keep their nearest-neighbour order");
        near(closed(oneWay), 1182, 0.1, "Zigzag including its long return");
        near(closed(loop), 950, 0.1, "First lap follows the perimeter");
        check(loop.length == 10, "No artificial waypoint at the origin or duplicate closing stop");
        for (int i = 0; i < loop.length; i++)
            check(java.util.Arrays.equals(loop[i], points[i < 5 ? i : 14 - i]), "Starts at the nearest stop and visits each stop once");
        near(meters(loop[9][0], loop[9][1], loop[0][0], loop[0][1]), 75, 0.1, "Short closing leg");
        check(java.util.Arrays.deepEquals(points, twoRows()), "Planning leaves the source snapshot intact");
        check(java.util.Arrays.deepEquals(loop, AutoWalkPlanner.plan(-5 * DEG, 0, points, null, 10, true).route),
            "Loop planning is deterministic");

        boolean[] lures = {false, false, true, false, false, false, false, false, true};
        AutoWalkPlanner.Plan capped = AutoWalkPlanner.plan(0, 0, points, lures, 6, true);
        check(capped.available == 10 && capped.selected() == 6, "Loop honors the selected stop count");
        check(java.util.Arrays.equals(capped.route[0], points[2]) && java.util.Arrays.equals(capped.route[1], points[8]),
            "A shorter lap cannot displace either priority stop");
        double[][] dirty = {null, {Double.NaN, 0}, points[0], {0, DEG / 2}, points[1]};
        AutoWalkPlanner.Plan pair = AutoWalkPlanner.plan(0, 0, dirty, null, 5, true);
        check(pair.selected() == 2 && pair.fewerThanRequested(), "Short loops still drop duplicates and invalid points");
        check(AutoWalkPlanner.plan(0, 0, dirty, null, 1, true).selected() == 1, "Single stop remains a single waypoint");
        check(AutoWalkPlanner.plan(0, 0, null, null, 5, true).empty(), "Empty snapshot gives an empty loop");
        for (double[] p : points) p[1] += p[1] < 200 * DEG ? 180 - 200 * DEG : -180 - 200 * DEG;
        near(closed(AutoWalkPlanner.plan(0, points[0][1], points, null, 10, true).route), 950, 0.1,
            "Same circuit straddling the date line");
        double[][] street = java.util.Arrays.copyOf(twoRows(), 5);
        double[][] along = AutoWalkPlanner.plan(0, 0, street, null, 5, true).route;
        near(closed(along), 800, 0.1, "A single street still needs just one trip out and back");
        for (int i = 0; i < along.length; i++)
            check(Math.abs(along[i][1] - along[(i + 1) % along.length][1]) <= 201 * DEG, "Spread stops across both directions");
    }

    static void testLiveLoop() {
        double[][] points = twoRows();
        double[][] planned = AutoWalkPlanner.plan(0, 0, points, null, 10, true).route;
        AutoWalkPlanner.LiveLoop live = new AutoWalkPlanner.LiveLoop();
        double[][] seen = new double[0][];
        double[] here = points[0];
        for (int i = 0; i < 10; i++) {
            java.util.Collections.rotate(java.util.Arrays.asList(points), 1);
            int pick = live.next(here[0], here[1], points, null, null, seen, 10 - i);
            check(pick >= 0 && java.util.Arrays.equals(points[pick], planned[i]),
                "First skip-spun lap follows the circuit across reordered snapshots");
            here = points[pick];
            seen = java.util.Arrays.copyOf(seen, i + 1);
            seen[i] = here;
        }
        check(live.next(0, 0, points, null, null, seen, 1) == -1, "Exhausted lap ends without revisiting a stop");

        live = new AutoWalkPlanner.LiveLoop();
        boolean[] spun = new boolean[10], lured = new boolean[10];
        check(live.next(0, 0, points, spun, lured, null, 10) == 0, "First live stop is nearest");
        spun[1] = true;
        int replacement = live.next(0, 0, points, spun, lured, new double[][]{points[0]}, 9);
        check(replacement > 1, "Spun next stop triggers replanning without revisiting the start");
        here = points[replacement];
        int priority = replacement == 4 ? 6 : 4;
        lured[1] = lured[priority] = true;
        seen = new double[][]{points[0], here};
        check(live.next(here[0], here[1], points, spun, lured, seen, 8) == priority, "New live lure outranks the cached plan and a spun lure");
        java.util.Arrays.fill(spun, true);
        check(live.next(0, 0, points, spun, lured, seen, 7) == -1, "All spun returns control to the existing fallback");
        check(live.next(0, 0, new double[][]{points[0], {0, 3 * DEG}, points[3]}, null, null, new double[][]{points[0]}, 1) == 2,
            "Live plans exclude points within five metres of a visited stop");
    }

    static void testCircuit() {
        final double M = 1 / 111195.0;
        // Two rows of five stops visited in a zigzag that ends far from the start, plus one repeat.
        double[][] lap = new double[11][];
        for (int i = 0; i < 5; i++) { lap[i] = new double[]{0, i * 100 * M}; lap[5 + i] = new double[]{100 * M, i * 100 * M}; }
        lap[10] = new double[]{0, 0};
        double[][] circuit = AutoWalkPlanner.circuit(lap, lap[9][0], lap[9][1]);
        check(circuit.length == 10, "Circuit drops the repeated stop");
        for (int i = 0; i < 10; i++) {
            int found = 0;
            for (double[] p : circuit) if (meters(p[0], p[1], lap[i][0], lap[i][1]) < 0.5) found++;
            check(found == 1, "Circuit holds every stop once");
        }
        near(closed(circuit), 1000, 1, "Circuit is the 1 km ring, with no return leg across it");
        check(closed(circuit) < closed(java.util.Arrays.copyOf(lap, 10)) - 100, "Circuit is shorter than replaying the lap and walking back");
        check(meters(circuit[9][0], circuit[9][1], lap[9][0], lap[9][1]) < 0.5, "Circuit ends on the stop the walker stands on");
        check(meters(circuit[0][0], circuit[0][1], lap[9][0], lap[9][1]) < 101, "Circuit begins with a neighbouring stop");
        double[][] same = AutoWalkPlanner.circuit(lap, lap[9][0], lap[9][1]);
        for (int i = 0; i < 10; i++) check(same[i][0] == circuit[i][0] && same[i][1] == circuit[i][1], "Circuit is deterministic");
        check(AutoWalkPlanner.circuit(null, 0, 0).length == 0, "Circuit of nothing is empty");
        check(AutoWalkPlanner.circuit(new double[][]{{0, 0}}, 0, 0).length == 1, "Circuit of one stop is that stop");
        double[][] pair = AutoWalkPlanner.circuit(new double[][]{{0, 0}, {0, 50 * M}}, 0, 50 * M);
        check(pair.length == 2 && pair[0][1] == 0, "Two stops: begins with the other stop");
    }

    static void testLuredFirstAndNextStop() {
        final double DEG = 1 / 111195.0; // about one metre of longitude at the equator
        double[][] pts = {{0, 100 * DEG}, {0, 200 * DEG}, {0, 300 * DEG}, {0, 450 * DEG}};
        boolean[] none = new boolean[4];
        boolean[] lured = {false, false, true, false};
        // Fixed plan: the lured stop comes first, then the rest nearest-first from there.
        AutoWalkPlanner.Plan plan = AutoWalkPlanner.plan(0, 0, pts, lured, 4);
        check(plan.selected() == 4, "Lured-first plan keeps every stop");
        near(plan.route[0][1], 300 * DEG, 1e-12, "Lured stop is first");
        near(plan.route[1][1], 200 * DEG, 1e-12, "Then nearest to the lured stop");
        near(plan.route[2][1], 100 * DEG, 1e-12, "Then nearest to that one");
        near(plan.route[3][1], 450 * DEG, 1e-12, "Farthest last");
        AutoWalkPlanner.Plan plain = AutoWalkPlanner.plan(0, 0, pts, null, 4);
        for (int i = 0; i < 4; i++) near(plain.route[i][1], pts[i][1], 1e-12, "No flags gives the plain nearest-first route");
        check(AutoWalkPlanner.plan(0, 0, pts, lured, 1).route[0][1] == pts[2][1], "A one-stop lured-first plan picks the lured stop");

        // Next stop: nearest, skipping spun and visited stops.
        check(AutoWalkPlanner.next(0, 0, pts, none, none, null, true, false) == 0, "Nearest stop when nothing is spun");
        boolean[] spun = {true, true, false, false};
        check(AutoWalkPlanner.next(0, 0, pts, spun, none, null, true, false) == 2, "Spun stops are skipped");
        check(AutoWalkPlanner.next(0, 0, pts, spun, none, null, false, false) == 0, "Spun stops count when skipping is off");
        double[][] visited = {{0, 300 * DEG + 2 * DEG, 0}};
        check(AutoWalkPlanner.next(0, 0, pts, spun, none, visited, true, false) == 3, "A stop visited lately is not chosen again");
        check(AutoWalkPlanner.next(0, 0, pts, new boolean[]{true, true, true, true}, none, null, true, false) == -1, "Nothing left when every stop is spun");
        check(AutoWalkPlanner.next(0, 0, pts, none, none, new double[][]{pts[0], pts[1], pts[2], pts[3]}, true, false) == -1, "Nothing left when every stop was visited");
        // Lured first: a farther lured stop beats a nearer plain one, unless it is spun.
        boolean[] farLured = {false, false, false, true};
        check(AutoWalkPlanner.next(0, 0, pts, none, farLured, null, true, true) == 3, "Lured stop first");
        check(AutoWalkPlanner.next(0, 0, pts, none, farLured, null, true, false) == 0, "Lure ignored when the option is off");
        check(AutoWalkPlanner.next(0, 0, pts, new boolean[]{false, false, false, true}, farLured, null, true, true) == 0, "A spun lured stop is skipped");
        check(AutoWalkPlanner.next(0, 0, pts, none, new boolean[]{false, true, false, true}, null, true, true) == 1, "Nearest of two lured stops");
        // Bad input never throws and never selects an invalid point.
        check(AutoWalkPlanner.next(0, 0, null, null, null, null, true, true) == -1, "No stops");
        check(AutoWalkPlanner.next(Double.NaN, 0, pts, none, none, null, true, false) == -1, "Invalid position");
        check(AutoWalkPlanner.next(0, 0, new double[][]{null, {Double.NaN, 0}, {0, 5 * DEG}}, null, null, null, true, true) == 2, "Invalid points and missing flags are tolerated");
    }

    public static void main(String[] args) {
        MotionEngine tiny=at(0,0);tiny.speed(30);tiny.walkRoute(new double[][]{{0,0},{0,0.000001*DEG}},true);
        tiny.step(.25);check(tiny.walking&&Double.isFinite(tiny.longitude),"Tiny nonzero loop returns within bounded frame work");
        testLoopEndAndBudget();
        testZeroSpeedResume();
        testCoincidentLoopBounded();
        testCancellationClearsLoop();
        testPlannerCountAndValidation();
        double[][] nearby = new double[512][2];
        for (int i = 0; i < nearby.length; i++) nearby[i] = new double[]{0, (i + 1) * 2 * DEG};
        AutoWalkPlanner.Plan all = AutoWalkPlanner.plan(0, 0, nearby, nearby.length);
        check(all.selected() == nearby.length, "All 512 loaded POIs are included beyond the old 50 limit");
        for (int i = 0; i < nearby.length; i++) near(all.route[i][1], nearby[i][1], 1e-12, "Every stop visited once in nearest order");
        MotionEngine full = at(0, 0); full.walkRoute(all.route, false);
        check(full.routeProgress().total == nearby.length, "Engine accepts the full nearby route");
        testPlannerNearestNeighbourDeterminism();
        testPlannerFilterAndDedupe();
        testLuredFirstAndNextStop();
        testLoopPlanning();
        testLiveLoop();
        testCircuit();
        System.out.println("PASS: autowalk loop end and frame budget, zero-speed resume, bounded coincident/duplicate loops, "
            + "loop cancellation clears looping, planner count/validation, deterministic nearest-neighbour and filter/dedupe, lured-first plan and next-stop choice, fixed and live circuits");
    }
}
