package dev.pgrazor;

import java.util.HashSet;
import java.util.Set;

public final class StampRallyDataTest {
    private static int failures;
    private static void check(boolean ok, String what) { if (!ok) { System.out.println("FAIL " + what); failures++; } }

    private static void eta(double[][] pts) {
        TourEta.Plan p = TourEta.plan(42.64, 141.6, pts, "000", false);
        check(java.util.Arrays.equals(p.order, new int[]{0, 2, 1}), "plan goes nearest first");
        check(Math.abs(p.metres[1] - StampRallyData.distanceM(pts[0][0], pts[0][1], pts[2][0], pts[2][1])) < 1, "plan leg length");
        check(java.util.Arrays.equals(TourEta.plan(42.64, 141.6, pts, "310", false).order, new int[]{2, 0}), "missed stops go last");
        check(TourEta.plan(42.64, 141.6, pts, "310", true).order.length == 3, "visit only takes every stop");
        TourEta.Plan far = TourEta.plan(Double.NaN, Double.NaN, pts, "000", false);
        check(far.order[0] == 0 && far.metres[0] == 0, "no location: from the first stop");
        check(TourEta.plan(0, 0, pts, "124", false).order.length == 0, "nothing left");
        // A real tour takes the same way as its plan.
        java.util.Random random = new java.util.Random(7); double[][] many = new double[60][];
        for (int i = 0; i < many.length; i++) many[i] = new double[]{35.6 + random.nextDouble() / 10, 139.7 + random.nextDouble() / 10};
        StampRallyData tour = new StampRallyData("m", "x", many, "", 0);
        TourEta.Plan plan = TourEta.plan(35.65, 139.75, many, tour.statesText(), false);
        double lat = 35.65, lon = 139.75; Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < many.length; i++) {
            int next = tour.nearest(lat, lon, false, seen);
            check(next == plan.order[i] && plan.indexOf(next) == i, "plan step " + i);
            seen.add(next); lat = many[next][0]; lon = many[next][1];
        }
        TourEta.Plan two = new TourEta.Plan(new int[]{0, 1}, new double[]{1000, 2000});
        check(TourEta.remaining(two, 0, -1, false, 10000, 0) == 20000, "teleport: only the stops");
        check(TourEta.remaining(two, 0, 2, false, 10000, 0) == 1520000, "walk: 3 km at 2 m/s");
        check(TourEta.remaining(two, 1, 2, false, 10000, 0) == 1010000, "from the second stop");
        check(TourEta.remaining(two, 0, -1, true, 10000, 30000) == 110000, "spin: the wait now, then 1 min for 2 km");
        check(TourEta.remaining(two, 1, 2, true, 10000, 0) == 1010000, "walking uses up the cooldown");
        check(TourEta.remaining(two, 0, 0, false, 1, 0) == -1 && TourEta.remaining(two, 2, 0, false, 1, 0) == 0, "no speed, no time");
        String[] labels = {TourEta.label(0), TourEta.label(-1), TourEta.label(20000), TourEta.label(720000), TourEta.label(3600000), TourEta.label(7800000), TourEta.label(4L * 3600000 + 240000), TourEta.label(3L * 86400000)};
        check(String.join("|", labels).equals("||under 1 min|about 12 min|about 1 h|about 2 h 10 min|about 4 h|about 3 days"), "labels " + String.join("|", labels));
    }

    public static void main(String[] args) {
        double[][] pts = {{42.635755, 141.61009}, {44.06884, 144.99062}, {42.966156, 141.166959}};
        StampRallyData r = new StampRallyData("a", "  Part 1  ", pts, "", 0);
        check(r.name().equals("Part 1") && r.size() == 3 && !r.complete(), "new rally");
        check(r.summary().equals("0 / 3 visited"), "summary " + r.summary());
        Set<Integer> skip = new HashSet<>();
        int first = r.nearest(42.64, 141.6, false, skip);
        check(first == 0, "nearest first");
        skip.add(0);
        check(r.nearest(42.64, 141.6, false, skip) == 2, "nearest skips visited");
        r.setState(0, StampRallyData.STAMPED, 100);
        r.setState(2, StampRallyData.ALREADY, 100);
        r.setState(1, StampRallyData.MISSED, 200);
        check(r.complete() && r.completedAt() == 200, "complete when none pending");
        check(r.summary().equals("3 / 3 visited · 2 stamped · 1 missed · Complete"), "summary " + r.summary());
        check(r.nearest(0, 0, false, null) == -1, "nothing pending");
        check(r.nearest(0, 0, true, null) == 1, "retry missed");
        check(r.nearestAny(42.64, 141.6, null) == 0, "visit only: any state, nearest first");
        check(r.nearestAny(42.64, 141.6, skip) == 2, "visit only skips this run's visits");
        java.util.Set<Integer> all = new java.util.HashSet<>(java.util.Arrays.asList(0, 1, 2));
        check(r.nearestAny(42.64, 141.6, all) == -1, "visit only: none left");
        r.setState(1, StampRallyData.PENDING, 300);
        check(!r.complete() && r.completedAt() == 0, "pending again clears completion");
        StampRallyData back = new StampRallyData("a", r.name(), pts, r.statesText(), 5);
        check(back.statesText().equals("102") && back.completedAt() == 0, "round trip, not complete");
        StampRallyData junk = new StampRallyData("b", "x", pts, "9z", 7);
        check(junk.statesText().equals("000") && junk.completedAt() == 0, "bad states repaired");
        r.setState(1, StampRallyData.SPUN, 400);
        check(r.complete() && r.summary().equals("3 / 3 visited · 2 stamped · 1 spun · Complete"), "spun summary " + r.summary());
        check(r.nearest(0, 0, true, null) == -1, "spun is not retried");
        check(new StampRallyData("a", "x", pts, "140", 0).statesText().equals("140"), "spun round trip");
        check(java.util.Arrays.equals(r.stops(StampRallyData.Filter.ALL), new int[]{0, 1, 2}), "all stops");
        check(java.util.Arrays.equals(r.stops(StampRallyData.Filter.STAMPED), new int[]{0, 2}), "stamped includes already stamped");
        check(java.util.Arrays.equals(r.stops(StampRallyData.Filter.SPUN), new int[]{1}), "spun stops");
        check(r.stops(StampRallyData.Filter.MISSED).length == 0 && r.stops(StampRallyData.Filter.PENDING).length == 0, "empty filters");
        for (char c : new char[]{StampRallyData.PENDING, StampRallyData.STAMPED, StampRallyData.ALREADY, StampRallyData.MISSED, StampRallyData.SPUN}) {
            int hits = 0;
            for (StampRallyData.Filter f : StampRallyData.Filter.values()) if (f != StampRallyData.Filter.ALL && f.takes(c)) hits++;
            check(hits == 1, "each state has one filter: " + c);
        }
        check(StampRallyData.stateLabel(StampRallyData.MISSED).equals("Missed"), "state label");
        check(StampRallyData.distanceLabel(999).equals("999 m") && StampRallyData.distanceLabel(1500).equals("1.5 km") && StampRallyData.distanceLabel(4130049).equals("4,130 km"), "distance label");
        StampRallyData own = new StampRallyData("s", "x", pts, "003", 0);
        double[][] stamps = {{42.635765, 141.61009, 1}, {44.06884, 144.99062, 0}, {42.966156, 141.166959, 1}};
        check(own.markStamped(stamps, 9) == 2 && own.statesText().equals("202"), "stamps the game has: " + own.statesText());
        check(own.markStamped(stamps, 9) == 0, "marked once");
        own.reset();
        check(own.markStamped(new double[][]{{42.635765, 141.61009, 1}, {42.635765, 141.61009, 0}}, 9) == 0, "a stop still open in another collection is visited");
        check(own.markStamped(new double[][]{{42.635765, 141.61009, 0}, {42.635955, 141.61009, 1}}, 9) == 0, "the nearest stamp decides, not a neighbour");
        check(own.markStamped(new double[][]{{42.636255, 141.61009, 1}}, 9) == 0 && own.markStamped(new double[0][], 9) == 0, "a stamp 55 m away is another stop");
        eta(pts);
        r.reset();
        check(r.statesText().equals("000"), "reset");
        r.rename("Renamed");
        check(r.name().equals("Renamed"), "rename");
        boolean threw = false;
        try { r.rename(" "); } catch (IllegalArgumentException e) { threw = true; }
        check(threw && r.name().equals("Renamed"), "blank name rejected");
        threw = false;
        try { new StampRallyData("c", "x", new double[][]{{91, 0}}, "", 0); } catch (IllegalArgumentException e) { threw = true; }
        check(threw, "bad coordinate rejected");
        check(Math.abs(StampRallyData.distanceM(42.635755, 141.61009, 42.636655, 141.61009) - 100) < 0.5, "distance");
        if (failures > 0) System.exit(1);
        System.out.println("StampRallyDataTest: ok");
    }
}
