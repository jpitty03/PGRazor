package dev.pgrazor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static dev.pgrazor.NearbyTest.*;

public final class FieldGuideTest {
    private static int checks;
    private static void check(boolean ok, String message) { checks++; if (!ok) throw new AssertionError(message); }

    private static NearbyItem sight(int id, int dex, int meters, int seconds, boolean exact) {
        double[] p = at(meters, 0);
        NearbyData.NativeRow n = new NearbyData.NativeRow(Integer.toString(id), dex, null, null, null, p[0], p[1],
            exact ? NearbyData.Accuracy.EXACT : NearbyData.Accuracy.CELL_APPROXIMATE,
            0, seconds == 0 ? 0 : NOW + seconds * 1000L, null);
        return NearbyItem.loaded(new NearbyData.Row(n, NearbyData.Match.NONE, null, false));
    }

    private static NearbyController.View snapshot(List<NearbyItem> items, boolean fresh) {
        List<NearbyData.Row> rows = new ArrayList<>();
        for (NearbyItem i : items) if (i.row != null) rows.add(i.row);
        return new NearbyController.View(rows, items, fresh ? NearbyController.NativeState.READY : NearbyController.NativeState.STALE,
            true, 0, "", 23, 0, 0, 0, Collections.emptyMap());
    }

    static SightingWalk plan(List<NearbyItem> items, boolean dust, double speed, boolean fresh) {
        return new SightingWalk(snapshot(items, fresh), items, LAT, LON, speed, 5, dust, NOW);
    }

    static void walk() {
        check(CatchDust.bonus(0) == 0 && CatchDust.bonus(99999) == 0 && CatchDust.bonus(25) == 0, "ordinary");
        check(CatchDust.bonus(415) == 650 && CatchDust.bonus(46) == 400 && CatchDust.bonus(531) == 2000, "bonus");
        List<NearbyItem> items = Arrays.asList(sight(1,25,30,300,true), sight(2,415,60,300,true), sight(3,415,61,300,true),
            sight(4,415,27,60,false), sight(5,415,10,0,true), sight(6,415,5,19,true), sight(7,415,450,500,true));
        SightingWalk walk = plan(items,false,3.6,true);
        check(walk.stops.size() == 2 && walk.stops.get(0).item == items.get(0), "nearest");
        check(walk.bonus == 650 && walk.seconds >= 90 && walk.seconds <= 92, "catch budget");
        check(walk.uncertain == 2 && walk.duplicates == 1 && walk.late == 1 && walk.distant == 1, "skip reasons");
        check(walk.route().size() == 2 && walk.route().points()[0][0] == items.get(0).lat, "draft order");
        double[][] points = walk.route().points();
        check(walk.reachable(snapshot(items,true),points,LAT,LON,3.6,63,0,NOW).size() == 2, "live draft");
        check(walk.reachable(snapshot(items,true),points,LAT,LON,3.6,63,0,NOW + 240000).size() == 1, "late second stop");
        check(walk.reachable(snapshot(items,false),points,LAT,LON,3.6,63,0,NOW).isEmpty(), "start after lease stale");
        check(walk.reachable(snapshot(items,true),points,LAT,LON,0,63,0,NOW).isEmpty(), "pause during review");
        List<NearbyItem> replaced = Arrays.asList(sight(9,25,30,300,true),items.get(1));
        List<double[]> live = walk.reachable(snapshot(replaced,true),points,LAT,LON,3.6,63,0,NOW);
        check(live.size() == 1 && live.get(0) == points[1], "new encounter at same position");
        double[][] edited = {at(1000,0),points[1]};
        check(walk.reachable(snapshot(items,true),edited,LAT,LON,3.6,63,0,NOW).size() == 1, "account for manual detour");
        SightingWalk bonus = plan(items,true,3.6,true);
        check(bonus.stops.get(0).item == items.get(1) && !walk.sameStops(bonus), "yield per second");
        check(walk.sameStops(plan(items,false,3.6,true)) && !walk.sameStops(plan(items,false,4,true)), "speed changed");
        check(plan(items,false,0,true).stops.isEmpty() && plan(items,false,3.6,false).stops.isEmpty(), "paused or stale");
        List<NearbyItem> filtered = new NearbyResults("#415",false,true).select(items, id -> "",NOW);
        check(filtered.size() == 6 && items.size() == 7, "combine search with bonus");
        check(new NearbyResults("",false,true).select(items,id -> "",NOW).size() == 6, "bonus only");
        List<NearbyItem> many = new ArrayList<>();
        for (int i = 1; i <= 40; i++) many.add(sight(i,415,i*20,5000,true));
        SightingWalk bounded = new SightingWalk(snapshot(many,true),many,LAT,LON,10,20,false,NOW);
        check(bounded.stops.size() == SightingWalk.MAX_STOPS, "stop limit");
    }

    public static void main(String[] args) throws Exception {
        walk();
        System.out.println(checks + " field guide checks passed");
    }
}
