package dev.pgrazor;

public final class RoutePerformanceTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static SessionStatsHistory.Change change(long coveredMs) {
        double[] v = new double[SessionStatsHistory.DUST_SPENT + 1];
        v[SessionStatsHistory.XP] = 500; v[SessionStatsHistory.CAUGHT] = 9;
        v[SessionStatsHistory.KM] = 1.25; v[SessionStatsHistory.DUST] = 300; v[SessionStatsHistory.DUST_SPENT] = 50;
        return new SessionStatsHistory.Change(v, coveredMs, 0);
    }

    public static void main(String[] args) {
        long start = 1_700_000_000_000L, end = start + 845_000L; // 14m 05s
        RoutePerformance.Entry done = RoutePerformance.make(start, end, true, 2, RoutePerformance.MODE_ROUTE, change(845_000L));
        check(done.measured && done.caught == 9 && done.xp == 500 && done.dustEarned == 300
            && done.dustSpent == 50 && done.kmMilli == 1250, "measured counters from change");
        check(RoutePerformance.summary(done).equals(
            "In-game route · Completed · 2 routes · 14m 05s · 9 caught · 1.3 km · 500 XP · 300 dust earned (50 spent)"),
            "completed summary: " + RoutePerformance.summary(done));

        RoutePerformance.Entry unmeasured = RoutePerformance.make(start, end, false, 1, RoutePerformance.MODE_ROUTE, null);
        check(!unmeasured.measured && unmeasured.caught == -1 && unmeasured.coveredMs == 0, "null change stays unknown");
        check(RoutePerformance.summary(unmeasured).startsWith("In-game route · Incomplete · 1 route · 14m 05s · counters not measured"),
            "incomplete unmeasured summary: " + RoutePerformance.summary(unmeasured));

        RoutePerformance.Entry partial = RoutePerformance.make(start, end, false, 0, RoutePerformance.MODE_ROUTE, change(60_000L));
        check(RoutePerformance.summary(partial).endsWith("measured part only"), "partial coverage labelled");

        RoutePerformance.Entry gpxLoop = RoutePerformance.make(start, end, false, 0, RoutePerformance.MODE_GPX_LOOP, change(845_000L));
        check(gpxLoop.mode == RoutePerformance.MODE_GPX_LOOP && !gpxLoop.complete, "GPX loop entry keeps its mode and stays incomplete");
        check(RoutePerformance.summary(gpxLoop).equals(
            "GPX loop · Incomplete · 0 routes · 14m 05s · 9 caught · 1.3 km · 500 XP · 300 dust earned (50 spent)"),
            "GPX loop summary: " + RoutePerformance.summary(gpxLoop));
        check(RoutePerformance.summary(RoutePerformance.make(start, end, false, 0, RoutePerformance.MODE_GPX_LOOP, null))
            .equals("GPX loop · Incomplete · 0 routes · 14m 05s · counters not measured"), "GPX loop unmeasured summary");

        RoutePerformance performance = new RoutePerformance();
        long oldEnd = end - RoutePerformance.KEEP_MS - 1;
        check(performance.record(RoutePerformance.make(oldEnd - 1000, oldEnd, true, 1, RoutePerformance.MODE_ROUTE, null)), "old entry recorded");
        check(performance.record(done) && performance.record(unmeasured), "records kept");
        check(performance.entries().size() == 2, "retention prunes the expired entry");
        check(!performance.record(RoutePerformance.make(end, start, true, 0, RoutePerformance.MODE_ROUTE, null)), "end before start rejected");

        RoutePerformance restored = new RoutePerformance();
        restored.load(performance.save() + ";garbage|line", end);
        check(restored.entries().size() == 2, "roundtrip keeps entries, skips malformed");
        RoutePerformance.Entry again = restored.entries().get(0);
        check(again.startedAtMs == start && again.complete && again.completions == 2
            && again.caught == 9 && again.kmMilli == 1250 && again.measured
            && again.mode == RoutePerformance.MODE_ROUTE, "roundtrip fields preserved incl. mode");

        RoutePerformance modes = new RoutePerformance();
        check(modes.record(gpxLoop), "GPX loop recorded");
        RoutePerformance modesRestored = new RoutePerformance();
        modesRestored.load(modes.save(), end);
        check(modesRestored.entries().size() == 1 && modesRestored.entries().get(0).mode == RoutePerformance.MODE_GPX_LOOP,
            "GPX loop mode survives the codec");

        RoutePerformance legacy = new RoutePerformance();
        legacy.load(start + "|" + end + "|1|2|9|500|300|50|1250|845000|1", end);
        check(legacy.entries().size() == 1 && legacy.entries().get(0).mode == RoutePerformance.MODE_ROUTE
            && legacy.entries().get(0).completions == 2, "legacy 11-field line loads as an in-game route");
        System.out.println("PASS route performance: measured runs, incomplete runs, retention and roundtrip");
    }
}
