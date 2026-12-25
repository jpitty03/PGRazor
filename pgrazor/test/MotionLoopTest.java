package dev.pgrazor;

import android.os.SystemClock;
import android.util.Log;

/** Real Control and MotionEngine, with the Android test clock and a deliberately silent UI. */
public final class MotionLoopTest {
    static final MotionEngine engine = Control.engine;
    static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
    static long logged(String text) {
        return Log.lines.stream().filter(line -> line.contains(text)).count();
    }
    static void pulse(MotionLoop loop) {
        SystemClock.now += 100;
        Control.renewLease();
        loop.run();
    }
    static void walk() {
        engine.stop();
        engine.position(0,0);
        engine.speed(30);
        double[][] stops = new double[50][2];
        for (int i=0; i<50; i++) stops[i][1] = (i+1)*.0005;
        Control.startAutoWalk(stops, true);
    }
    public static void main(String[] args) throws Exception {
        ControlIdleWalkingTest.flag("foreground",true);
        Control.connect();
        MotionLoop loop = new MotionLoop();
        loop.run();
        walk();
        loop.uiUpdated();
        // Recreate the 137.615 s gap between UI position reports at 30 km/h.
        for (int i=0; i<1376; i++) pulse(loop);
        double meters = engine.longitude * 111195;
        check(meters>1145 && meters<1148, "wrong distance during stall: "+meters);
        check(engine.routeProgress().visited==20 && engine.walking, "loop lost progress");
        check(logged("UI update overdue")==1 && logged("MotionLoopTest.main")==1,"one bounded UI trace");
        check(logged("[position]")>=26,"position samples should continue");
        loop.uiUpdated();pulse(loop);
        check(logged("UI updates resumed")==1,"recovery logged");
        double lon=engine.longitude;
        SystemClock.now+=6000; pulse(loop);
        check((engine.longitude-lon)*111195<2.1 && logged("step delayed")==1,"no jump after timer delay");

        engine.input(1,0);
        pulse(loop);
        check(!Control.ownsAutoWalk(),"joystick takeover");
        loop.uiUpdated();pulse(loop);
        lon=engine.longitude;
        for(int i=0;i<10;i++)pulse(loop);
        check(engine.longitude>lon,"fresh manual input");
        lon=engine.longitude;pulse(loop);
        check(engine.longitude==lon,"stale joystick cannot drive");
        Control.walkRoute(new double[][]{{0,.05}});
        pulse(loop);
        check(engine.longitude==lon,"new destination cannot inherit Auto Walk");
        loop.uiUpdated();OneShotAutomation.birdHold=true;pulse(loop);
        check(engine.longitude==lon,"bird hold");
        OneShotAutomation.birdHold=false;loop.uiUpdated();pulse(loop);
        check(engine.longitude>lon,"bird release");
        walk(); SystemClock.now+=9000;loop.run();
        check(!engine.walking && !engine.enabled,"lease loss must cancel even without UI callbacks");
        Control.renewLease();pulse(loop);
        check(!engine.walking,"lease renewal cannot restart");
        walk();Control.suspendForBackground();pulse(loop);
        check(!engine.walking && engine.longitude==0,"background cancels");
        loop.close();
        ControlIdleWalkingTest.flag("foreground",true);
        walk();pulse(loop);
        check(engine.longitude==0,"old panel cannot advance new walk");

        MotionLoop recording=new MotionLoop();
        walk();
        engine.speed(MotionEngine.MAX_SPEED_KMH);
        Control.recorder.start(engine.latitude,engine.longitude);
        recording.uiUpdated();
        recording.step(SystemClock.now);
        check(Control.recorder.active() && Control.recorder.distance()>6 && Control.recorder.distance()<7,
            "a delayed motion tick at maximum speed must not end recording or step twice");
        pulse(recording);
        check(Control.recorder.distance()>9 && Control.recorder.distance()<10,"one sample per tick");
        double recorded=Control.recorder.distance();
        Control.teleport(1,2);
        check(!Control.recorder.active() && Control.recorder.distance()==recorded,"exclude teleport destination");
        Control.recorder.clear();
        walk();
        Control.recorder.start(engine.latitude,engine.longitude);
        pulse(recording);
        Control.suspendForBackground();
        check(!Control.recorder.active() && Control.recorder.size()==2,"retain endpoint on background");
        Control.recorder.clear();
        ControlIdleWalkingTest.flag("foreground",true);
        walk();
        Control.recorder.start(engine.latitude,engine.longitude);
        SystemClock.now+=9000;
        recording.run();
        check(!Control.recorder.active() && Control.recorder.size()==1,"lease loss stops the recorder");
        Control.recorder.clear();
        recording.close();
        Control.renewLease();
        walk();

        // Start the actual scheduled worker. No UI message loop is running.
        MotionLoop live=new MotionLoop();
        live.uiUpdated();live.start();
        try {
            SystemClock.now+=100;
            long deadline=System.nanoTime()+2_000_000_000L;
            while (engine.longitude==0 && System.nanoTime()<deadline) Thread.sleep(10);
            check(engine.longitude>0,"worker did not advance independently");
        } finally { live.close(); }
        lon=engine.longitude;
        SystemClock.now+=100; Thread.sleep(250);
        check(engine.longitude==lon,"worker leaked past close");
        System.out.println("PASS foreground motion clock, UI stall, gates and ownership");
    }
}
