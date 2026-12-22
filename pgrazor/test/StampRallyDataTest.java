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
