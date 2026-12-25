package dev.pgrazor;

import java.util.HashSet;
import java.util.Set;

public final class StampRallyDataTest {
    private static int failures;
    private static void check(boolean ok, String what) { if (!ok) { System.out.println("FAIL " + what); failures++; } }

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
        check(r.summary(true).equals("0 / 3 visited"), "visit count starts independent of stamps");
        r.setVisitOnlyCount(2);
        check(r.summary(true).equals("2 / 3 visited"), "partial visit-only run");
        check(r.summary(false).equals("3 / 3 visited · 2 stamped · 1 missed · Complete"), "normal mode keeps progress");
        r.setVisitOnlyCount(0);
        check(r.completedAt() == 200 && r.nearest(0, 0, true, null) == 1, "visit reset preserves retries");
        StampRallyData tour = new StampRallyData("tour", "32 stops", new double[32][2], "", 0);
        tour.setVisitOnlyCount(32);
        check(tour.summary(true).equals("32 / 32 visited · Complete"), "visit-only completion");
        check(tour.summary(false).equals("0 / 32 visited") && !tour.complete() && tour.completedAt() == 0,
            "visits do not claim stamps or spins");
        check(tour.nearest(0, 0, false, null) == 0 && tour.nearestAny(0, 0, null) == 0, "both modes can still start");
        tour.reset();
        check(tour.visitOnlyCount() == 32, "regular reset preserves visit count");
        tour.setVisitOnlyCount(33);
        check(tour.visitOnlyCount() == 0, "invalid saved count ignored");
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
