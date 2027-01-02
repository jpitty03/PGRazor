package dev.pgrazor;

import java.io.File;
import java.nio.file.Files;

/** Slider and manual entry use the same engine limits and preserve route ownership. */
public final class WalkingSpeedTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        check(WalkingSpeed.fromProgress(0) == 0, "Pause");
        check(WalkingSpeed.fromProgress(1) == 0.5, "First step is the minimum walking speed");
        check(WalkingSpeed.fromProgress(WalkingSpeed.MAX_PROGRESS) == 100, "Full range");
        for (int i = 0; i <= WalkingSpeed.MAX_PROGRESS; i++) {
            double value = WalkingSpeed.fromProgress(i);
            check(MotionEngine.validSpeed(value) && WalkingSpeed.progress(value) == i, "Round trip at " + i);
        }
        for (String text : new String[]{"", ".", "1.2.3", "NaN", "Infinity", "-1", "0.49", "100.01"})
            check(Double.isNaN(WalkingSpeed.parse(text)), "Reject " + text);
        check(WalkingSpeed.parse("0") == 0 && WalkingSpeed.parse(".5") == .5, "Manual pause and minimum");
        check(WalkingSpeed.parse("12,75") == 12.75 && WalkingSpeed.parse("12.75") == 12.75, "Decimal entry");
        check("12.75 km/h".equals(WalkingSpeed.label(12.75)), "Show custom hundredths");
        check("9.3 km/h".equals(WalkingSpeed.label(9.3)), "Keep the usual preset format");

        ControlIdleWalkingTest.flag("foreground", true);
        Control.connect();
        File file = new File(args[0], "walking-speed.txt");
        java.lang.reflect.Field state = Control.class.getDeclaredField("stateFile");
        state.setAccessible(true);
        state.set(null, new android.util.AtomicFile(file));
        MotionEngine engine = Control.engine;
        engine.position(0, 0);
        engine.speed(9.3);
        Control.startAutoWalk(new double[][]{{0, .001}, {.001, .001}, {.001, 0}}, true);
        engine.step(.25);
        long token = engine.activeRouteToken();
        double lon = engine.longitude;
        Control.setWalkSpeed(WalkingSpeed.parse("12.75"));
        check(engine.speedKmh == 12.75 && engine.longitude == lon && engine.latitude == 0, "No jump or rounding");
        check(LocationState.decode(new String(Files.readAllBytes(file.toPath()), "UTF-8")).speedKmh == 12.75, "Speed saved");
        Control.setWalkSpeed(0);
        engine.step(.25);
        check(engine.longitude == lon && engine.walking, "Pause keeps the current leg");
        Control.setWalkSpeed(WalkingSpeed.fromProgress(WalkingSpeed.progress(16)));
        engine.step(.25);
        check(engine.longitude > lon && engine.routeSnapshot().looping, "Resume moves along the loop");
        check(Control.ownsAutoWalk() && engine.activeRouteToken() == token, "Same active Auto-walk");

        engine.stop();
        engine.position(0, 0);
        Control.startAutoWalk(new double[][]{{0, 0}, {0, .001}, {.001, .001}}, false);
        token = engine.activeRouteToken();
        Control.setWalkSpeed(9.3);
        check(engine.activeRouteToken() == token && engine.routeProgress().visited == 1, "One-way progress preserved");
        check(!engine.routeSnapshot().looping && engine.targetLongitude == .001, "Next waypoint preserved");

        engine.stop();
        AutoWalkDynamic.start(3, false, true);
        AutoWalkDynamicTest.refresh(-1, -1);
        AutoWalkDynamicTest.refresh(-1, -1);
        token = engine.activeRouteToken();
        Control.setWalkSpeed(0);
        Control.tickAutomations(false);
        Control.setWalkSpeed(12.75);
        Control.tickAutomations(false);
        check(token != 0 && engine.activeRouteToken() == token && AutoWalkDynamic.running()
            && AutoWalkDynamic.done() == 1, "Skip-spun loop keeps the active leg and lap");
        check(android.util.Log.lines.stream().noneMatch(s -> s.contains("teleport")), "No teleport events");
    }
}
