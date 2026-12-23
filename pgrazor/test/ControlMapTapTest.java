package dev.pgrazor;

import android.os.Handler;
import android.os.SystemClock;
import java.lang.reflect.Field;

/** Exercise real map tap dispatch with a controlled clock and separate UI timer queue. */
public final class ControlMapTapTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    private static void set(String field, Object value) throws Exception {
        Field f = Control.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(null, value);
    }
    private static void tap(double lat, int x, int y, int elapsed) {
        SystemClock.now += elapsed;
        Control.applyMapScreenTap(lat, -70, Control.mapTapEpoch(), SystemClock.now, ((x+1)<<16)|(y+1));
        Handler.drain();
    }
    private static void expire() {
        SystemClock.now += 300;
        while (!Handler.delayed.isEmpty()) Handler.delayed.remove(0).run();
    }
    public static void main(String[] args) throws Exception {
        Pad pad = new Pad(new android.app.Activity());
        set("pad", pad);
        set("foreground", true);
        Control.connect();
        Control.configureQuickBall(true);
        Control.setQuickBallReady(true, "Ready");
        Control.setMapTapReady(true);
        Control.setMapTapMode(3);
        check(Control.mapTapAllowed(), "Test setup");

        tap(40, 200, 300, 0);
        check(!Control.engine.walking && Handler.delayed.size()==1, "First tap must wait");
        tap(40, 200, 300, 15);
        check(Handler.delayed.size()==1 && pad.teleports==0, "Duplicate ignored");
        tap(40.001, 255, 350, 160); // Over 100 m away, inside the 80 px Android tolerance.
        check(pad.teleports==1 && pad.destination==40.001, "Teleport to second tap");
        tap(40.002, 255, 350, 100);
        Handler.delayed.remove(0).run();
        check(!Control.engine.walking && pad.teleports==1, "Old timer cannot consume third tap");
        expire();
        check(Control.engine.walking, "Third tap starts a separate walk");
        Control.engine.stop();

        tap(40, 200, 300, 0);
        tap(40, 260, 360, 150); // Same GPS point, outside the circular screen tolerance.
        Handler.delayed.remove(0).run();
        check(!Control.engine.walking && pad.teleports==1, "Second destination replaces first");
        expire();
        check(Control.engine.walking, "Latest single tap walks");
        Control.engine.stop();

        tap(40, 200, 300, 0);
        tap(40, 200, 300, 301); // A late UI timer must not extend the pairing window.
        Control.setMapTapMode(1);
        Control.setMapTapMode(3);
        tap(40, 200, 300, 120);
        Control.setAutoWalkPlanning(true);
        expire();
        check(!Control.engine.walking && pad.teleports==1, "Timeout, epoch and planning guards");
        Control.setAutoWalkPlanning(false);
        tap(40, 200, 300, 0);
        Control.engine.walkRoute(new double[][]{{41,-70}});
        long token = Control.engine.activeRouteToken();
        expire();
        check(token!=0 && token==Control.engine.activeRouteToken(), "Pending tap cannot override a route");
        Control.engine.stop();
        tap(40, 200, 300, 0);
        set("foreground", false);
        expire();
        check(!Control.engine.walking, "Background cancels pending walk");
        set("foreground", true);

        tap(40, -1, -1, 0);
        tap(40, -1, -1, 100);
        expire();
        check(Control.engine.walking && pad.teleports==1, "Missing screen positions only walk");
        Control.engine.stop();
        Control.setMapTapMode(1);
        Control.applyMapTap(40,-70,1,Control.mapTapEpoch(),SystemClock.now);
        Handler.drain();
        check(Control.engine.walking && Handler.delayed.isEmpty(), "Walk mode remains immediate");
        Control.engine.stop();
        Control.setMapTapMode(2);
        Control.applyMapTap(40,-70,2,Control.mapTapEpoch(),SystemClock.now);
        Handler.drain();
        check(pad.teleports==2 && Handler.delayed.isEmpty(), "Teleport mode remains immediate");
    }
}
