package dev.pgrazor;

import android.os.SystemClock;
import java.util.Arrays;

/** Real snapshot parsing, arrival checks and handoff from individual legs to a repeating route. */
public final class AutoWalkDynamicTest {
    private static final MotionEngine engine = Control.engine;
    private static final double[][] STOPS = {{0, 0}, {0, .001}, {0, .002}, {.0006, .002}, {.0006, .001}, {.0006, 0}};

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    static void refresh(int spun, int lured) {
        SystemClock.now += 1600;
        Control.renewLease();
        Control.leaseMapPoi();
        StringBuilder snapshot = new StringBuilder("{\"points\":[");
        for (int i = 0; i < STOPS.length; i++) {
            if (i > 0) snapshot.append(',');
            snapshot.append("{\"lat\":").append(STOPS[i][0]).append(",\"lon\":").append(STOPS[i][1])
                .append(",\"spun\":").append(spun == i).append(",\"lure\":").append(lured == i ? 1 : 0).append('}');
        }
        Control.setMapPoiSnapshot(snapshot.append("]}").toString());
        Control.tickAutomations(false);
    }

    private static void arrive(int expected) {
        check(engine.targetLatitude == STOPS[expected][0] && engine.targetLongitude == STOPS[expected][1],
            "Unexpected leg to stop " + expected);
        for (int i = 0; i < 100 && engine.walking; i++) engine.step(.25);
        check(!engine.walking, "Each live target uses just one leg");
        Control.tickAutomations(false);
    }

    public static void main(String[] args) throws Exception {
        ControlIdleWalkingTest.flag("foreground", true);
        Control.connect();
        engine.position(0, 0);
        engine.speed(100);
        AutoWalkDynamic.start(6, false, true);
        refresh(-1, -1);
        check(AutoWalkDynamic.done() == 1, "Already at first stop");
        for (int i = 1; i < STOPS.length; i++) {
            refresh(-1, -1);
            arrive(i);
        }
        MotionEngine.RouteSnapshot lap = engine.routeSnapshot();
        check(!AutoWalkDynamic.running() && lap != null && lap.looping && Arrays.deepEquals(lap.points, STOPS),
            "First lap follows the perimeter and hands off to the same circuit");

        engine.stop();
        engine.position(0, 0);
        AutoWalkDynamic.start(3, true, true);
        refresh(-1, -1);
        refresh(1, 3);
        arrive(3);
        refresh(1, 5);
        arrive(5);
        lap = engine.routeSnapshot();
        check(lap.looping && Arrays.deepEquals(lap.points, new double[][]{STOPS[0], STOPS[3], STOPS[5]}),
            "Only stops actually reached are repeated, in live lure order");

        engine.stop();
        engine.position(0, 0);
        AutoWalkDynamic.start(2, false, false);
        refresh(-1, -1);
        refresh(-1, -1);
        arrive(5);
        check(!AutoWalkDynamic.running() && !engine.walking, "One-way mode picks the nearest and stops");

        engine.position(0, 0);
        AutoWalkDynamic.start(2, false, false);
        refresh(-1, -1);
        refresh(-1, -1);
        long token = engine.activeRouteToken();
        engine.holdRoute(token, true);
        for (int i = 0; i < 12; i++) refresh(-1, -1);
        check(token != 0 && token == engine.activeRouteToken(), "A held leg never times out");
        engine.holdRoute(token, false);
        for (int i = 0; i < 10; i++) refresh(-1, -1);
        check(AutoWalkDynamic.done() == 1 && engine.activeRouteToken() != token, "Stalled target skipped without arrival credit");
        arrive(1);
        check(!AutoWalkDynamic.running() && AutoWalkDynamic.done() == 2, "New target satisfies remaining stop limit");
    }
}
