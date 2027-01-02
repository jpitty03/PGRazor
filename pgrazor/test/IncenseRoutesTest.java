package dev.pgrazor;

import android.os.SystemClock;
import java.util.Properties;
import org.json.JSONObject;

/** Drive the real daily, observer, Route and movement controllers with a simulated game clock. */
public final class IncenseRoutesTest {
    private static final EzDailies.Step INCENSE = EzDailies.Step.INCENSE;
    private static final String A = "{\"id\":\"A\",\"points\":[[37.775,-122.42],[37.77505,-122.42]]}";
    private static final String B = "{\"id\":\"B\",\"points\":[[37.77505,-122.42],[37.7751,-122.42]]}";
    private static final String BOTH = A + "," + B;
    private static final String STARTED = ",\"started\":true";
    private static final String ELIGIBLE = STARTED + ",\"completedWalk\":true,\"inRangeOfEnd\":true";
    private static final String REWARD = ",\"acquiredReward\":true";
    private static final long END = 61000;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message + " [" + Control.routes.status() + ", " + EzDailies.status() + "]");
    }

    private static void begin(boolean standalone) { begin(standalone, 60); }

    private static void begin(boolean standalone, int seconds) {
        EzDailies.stop();
        OneShotAutomation.reset();
        SystemClock.now = 1000;
        Control.engine = new MotionEngine();
        Control.engine.position(37.775, -122.42);
        Control.engine.speed(7);
        Control.ready = Control.mapShown = true;
        Control.catchScreen = false;
        Control.routes = new GameRoutesController(Control.engine, SystemClock::elapsedRealtime, () -> 2000);
        Control.routes.setReady(true);
        EzDailies.read(new Properties());
        EzDailies.setIncenseHeading(90);
        if (standalone) EzDailies.startIncense();
        else EzDailies.start(INCENSE.bit());
        EzDailies.tick(false);
        String id = EzDailies.config().split("\\|")[1];
        EzDailies.publish("{\"token\":\""+id+"\",\"step\":7,\"phase\":\"done\",\"message\":\""+seconds+" s\"}");
        EzDailies.tick(false);
        // Late delivery of the same activation must never reset the deadline or start a second walk.
        EzDailies.publish("{\"token\":\""+id+"\",\"step\":7,\"phase\":\"done\",\"message\":\"900 s\"}");
        check(Control.routes.running() && Control.engine.speedKmh == 10.5 && EzDailies.config() == null, "single activation");
        check(!DailyProgress.localDay(Control.engine.latitude, Control.engine.longitude, System.currentTimeMillis()).isEmpty(), "known day");
    }

    private static void pump() {
        OneShotAutomation.tick(false);
        EzDailies.tick(false);
        Control.routes.tick(true, Control.mapShown, OneShotAutomation.birdPausesWalk());
    }

    private static boolean marked() {
        Properties p = new Properties();
        EzDailies.write(p);
        String record = p.getProperty("ezDailiesDoneBy");
        check(record.isEmpty() || record.endsWith(":" + INCENSE.bit()), "independent daily Route record");
        return !record.isEmpty();
    }

    private static void snapshot(String list, String id, String fields) {
        // The game sends explicit pause and direction flags on every current Route.
        if (!fields.contains("\"paused\"")) fields += ",\"paused\":false";
        if (!fields.contains("\"reversed\"")) fields += ",\"reversed\":false";
        String current = id == null ? "null" : "{\"id\":\""+id+"\""+fields+"}";
        check(Control.routes.acceptSnapshot("{\"current\":"+current+",\"routes\":["+list+"]}"), "valid game snapshot");
    }

    private static int command(String action, String id) throws Exception {
        JSONObject cmd = new JSONObject(Control.routes.command());
        check(cmd.getString("action").equals(action) && id.equals(cmd.optString("id")), "expected " + action + " " + id);
        int seq = cmd.getInt("seq");
        Control.routes.acceptAction("{\"seq\":"+seq+",\"status\":\"submitted\"}");
        return seq;
    }

    private static void arrive() {
        for (int i=0; i<200 && Control.engine.walking; i++) Control.engine.step(.25);
        check(!Control.engine.walking, "arrive");
    }

    private static void startA() throws Exception {
        snapshot(BOTH, null, "");
        pump(); pump();
        command("start", "A");
        snapshot(BOTH, "A", STARTED);
        pump();
        check(Control.engine.walking, "traversing first Route");
    }

    private static void end(boolean done) {
        pump(); pump();
        check(!EzDailies.running() && !OneShotAutomation.incenseRunning() && !Control.routes.running(), "session retired");
        check(!Control.engine.walking && Control.engine.speedKmh == 7, "release walk and restore speed");
        check(marked() == done, "daily completion");
    }

    private static void finishAfterExpiry(boolean standalone) throws Exception {
        begin(standalone);
        startA();
        SystemClock.now = END;
        snapshot(BOTH, "A", STARTED);
        pump();
        check(OneShotAutomation.config().endsWith("|0") && OneShotAutomation.incenseStatus().contains("Finishing"), "observer off during final Route");
        check(Control.engine.walking && !marked() && EzDailies.running(), "expiry keeps the Route and account");
        arrive(); pump();
        check(Control.routes.command().isEmpty() && !marked(), "endpoint alone is insufficient");
        snapshot(BOTH, "A", ELIGIBLE); pump();
        int seq = command("complete","A"); pump();
        check(!marked() && EzDailies.running(), "submitted is not confirmed");
        if (standalone) snapshot(BOTH, "A", REWARD);
        else check(Control.routes.acceptSnapshot("{\"current\":null,\"routes\":["+B+"],\"completion\":{\"id\":\"A\",\"seq\":"+seq+"}}"), "reward receipt");
        pump(); end(true);
        check(Control.routes.command().isEmpty(), "no extra Route");
    }

    private static void chain() throws Exception {
        begin(false);
        startA();
        arrive(); snapshot(BOTH, "A", ELIGIBLE); pump(); command("complete","A");
        snapshot(BOTH, "A", REWARD); pump();
        check(EzDailies.running() && !marked(), "first reward before expiry keeps session active");
        pump(); pump(); command("start","B");
        // The start was submitted before expiry. A late confirmation must still be honored.
        SystemClock.now = END;
        snapshot(BOTH, "B", STARTED); pump();
        check(Control.engine.walking && !marked(), "follow second Route through expiry");
        arrive(); snapshot(BOTH, "B", ELIGIBLE); pump(); command("complete","B");
        snapshot(BOTH, "B", REWARD); pump(); end(true);
    }

    private static void fallback() throws Exception {
        begin(true);
        snapshot("", null, ""); pump();
        check(Control.engine.walking && Control.engine.targetLongitude > Control.engine.longitude, "heading east while searching");
        long old = Control.engine.routeGeneration();
        Control.engine.step(.25);
        SystemClock.now += 15000;
        pump(); command("discover", "");
        check(old == Control.engine.routeGeneration(), "keep moving between discovery requests");
        SystemClock.now++;
        snapshot(A,null,""); pump();
        check(old != Control.engine.routeGeneration(), "switch when a Route appears");
        arrive();
        SystemClock.now = END;
        pump(); end(true);
        check(Control.routes.command().isEmpty(), "no start after expiry while approaching");
        begin(false);
        Control.routes.setReady(false); pump();
        check(Control.engine.walking, "missing Route support falls back to heading");
        SystemClock.now = END; pump(); end(true);
    }

    private static final String REVERSE = "{\"id\":\"C\",\"reversible\":true,\"points\":[[37.77512,-122.42],[37.775,-122.42]]}";
    private static final String REVERSE_ACTIVE = STARTED + ",\"reversed\":true,\"paused\":false";
    private static final String REVERSE_PAUSED = STARTED + ",\"reversed\":true,\"paused\":true,\"inRangeToResume\":true";

    // A reversed Route was already in progress when the game paused it during a long bird encounter.
    private static long interruptedRoute(boolean standalone) throws Exception {
        begin(standalone, 1800);
        snapshot(REVERSE,null,""); pump(); pump();
        check(new JSONObject(Control.routes.command()).getBoolean("reversed"), "select reversed Route");
        command("start","C");
        snapshot(REVERSE,"C",REVERSE_ACTIVE); pump();
        Control.engine.step(.25);
        long leg = Control.engine.activeRouteToken();
        String id = OneShotAutomation.config().split("\\|")[1];
        OneShotAutomation.publish("incense-bird","{\"token\":\""+id+"\"}");
        Control.catchScreen=true; pump();
        SystemClock.now+=64000;
        snapshot(REVERSE,"C",REVERSE_PAUSED); pump();
        check(Control.routes.command().isEmpty() && OneShotAutomation.birdPausesWalk(), "never resume on catch screen");
        SystemClock.now+=199000;
        Control.catchScreen=false; pump();
        SystemClock.now+=10000; pump();
        check(!OneShotAutomation.birdPausesWalk() && Control.routes.command().isEmpty(), "wait for current map state");
        check(Control.engine.metersPerSecond()==0 && !marked(), "keep the leg frozen after the bird fled");
        snapshot(REVERSE,"C",REVERSE_PAUSED); pump();
        JSONObject cmd = new JSONObject(Control.routes.command());
        check(cmd.getBoolean("reversed") && "C".equals(cmd.getString("id")) && "resume".equals(cmd.getString("action")),
                "resume the paused Route in the same direction");
        return leg;
    }

    private static void resumeAfterBird() throws Exception {
        long leg = interruptedRoute(true);
        int seq = command("resume","C");
        double lat = Control.engine.latitude;
        for (int i=0; i<3; i++) {
            SystemClock.now+=1000;
            snapshot(REVERSE,"C",REVERSE_PAUSED); pump(); Control.engine.step(.25);
            check(Control.engine.latitude==lat && Control.routes.command().isEmpty() && !marked(), "no movement or resubmit before confirmation");
        }
        SystemClock.now++;
        snapshot(REVERSE,"C",REVERSE_ACTIVE); pump();
        Control.routes.acceptAction("{\"seq\":"+seq+",\"status\":\"error\"}");
        Control.engine.step(.25);
        check(Control.engine.latitude>lat && Control.engine.activeRouteToken()==leg, "same leg resumes after a fresh unpaused update");
        check(OneShotAutomation.config().endsWith("|1"), "manual bird observer rearmed while time remains");
        arrive(); snapshot(REVERSE,"C",ELIGIBLE+",\"reversed\":true"); pump(); command("complete","C");
        snapshot(REVERSE,"C",REWARD); pump();
        check(EzDailies.running() && !marked(), "more time remains after the resumed Route");
        SystemClock.now=1801000; pump(); end(true);

        leg=interruptedRoute(false);
        int rejected = new JSONObject(Control.routes.command()).getInt("seq");
        Control.routes.acceptAction("{\"seq\":"+rejected+",\"status\":\"error\",\"reason\":\"not-eligible\"}");
        SystemClock.now++; snapshot(REVERSE,"C",REVERSE_PAUSED); pump();
        check(Control.routes.status().contains("Tap Resume") && Control.routes.command().isEmpty(), "allow manual resume without retrying");
        SystemClock.now++; snapshot(REVERSE,"C",REVERSE_ACTIVE); pump();
        check(Control.engine.activeRouteToken()==leg && Control.engine.metersPerSecond()>0, "manual resume unblocks same session");
        EzDailies.stop();

        interruptedRoute(false); command("resume","C");
        SystemClock.now+=60001; snapshot(REVERSE,"C",REVERSE_PAUSED); pump(); end(false);
        interruptedRoute(true); command("resume","C");
        SystemClock.now++; snapshot(BOTH,"A",STARTED); pump(); end(false);
        interruptedRoute(false); EzDailies.stop();
        check(!Control.routes.running() && Control.routes.command().isEmpty() && !marked(), "stop retires a pending resume");
    }

    private static void expiredWhilePaused() throws Exception {
        begin(true); startA();
        String id = OneShotAutomation.config().split("\\|")[1];
        OneShotAutomation.publish("incense-bird","{\"token\":\""+id+"\"}");
        Control.catchScreen=true; pump();
        SystemClock.now=END;
        snapshot(A,"A",STARTED+",\"paused\":true,\"inRangeToResume\":true"); pump();
        Control.catchScreen=false; pump(); SystemClock.now+=10000; pump();
        snapshot(A,"A",STARTED+",\"paused\":true,\"inRangeToResume\":true"); pump();
        command("resume","A");
        check(OneShotAutomation.config().endsWith("|0") && !marked(), "resume confirmed Route only after expiry");
        SystemClock.now++; snapshot(A,"A",STARTED); pump(); arrive();
        snapshot(A,"A",ELIGIBLE); pump(); command("complete","A");
        check(EzDailies.running() && !marked(), "await final reward");
        snapshot(A,"A",REWARD); pump(); end(true);
    }

    private static void birdWithNoResumePermission() throws Exception {
        begin(false); startA();
        String id = OneShotAutomation.config().split("\\|")[1];
        OneShotAutomation.publish("incense-bird","{\"token\":\""+id+"\"}");
        Control.catchScreen=true; pump();
        Control.catchScreen=false; pump(); SystemClock.now+=10000;
        snapshot(A,"A",STARTED+",\"paused\":true,\"inRangeToResume\":false"); pump();
        check(Control.routes.command().isEmpty() && Control.engine.metersPerSecond()==0, "no resume outside allowed range");
        check(!Control.routes.acceptSnapshot("{\"current\":{\"id\":\"A\",\"started\":true},\"routes\":[]}"),
                "missing pause flag cannot release the leg");
        SystemClock.now++;
        snapshot(A,"A",STARTED+",\"paused\":true,\"inRangeToResume\":true"); pump();
        command("resume","A");
        SystemClock.now++;
        snapshot(A,"A",STARTED+",\"reversed\":true"); pump(); end(false);
    }

    private static void interruptions() throws Exception {
        begin(false); startA();
        EzDailies.stop();
        check(!Control.routes.running() && !Control.engine.walking && !marked(), "stop cancels owned Route");
        begin(true); startA();
        Control.engine.walkTo(37.8,-122.5); pump(); pump();
        check(Control.engine.walking && Control.engine.targetLatitude==37.8 && !marked(), "manual walk wins");
        begin(true); startA();
        SystemClock.now = END;
        snapshot(A,"A",STARTED+",\"paused\":true"); pump(); end(false);
        begin(false); startA();
        arrive(); snapshot(A,"A",ELIGIBLE); pump(); command("complete","A");
        SystemClock.now = END;
        snapshot(A,"A",ELIGIBLE); pump(); end(false);
        begin(true); startA();
        String id = OneShotAutomation.config().split("\\|")[1];
        OneShotAutomation.publish("incense-bird","{\"token\":\""+id+"\"}");
        Control.catchScreen=true;
        SystemClock.now=END;
        snapshot(A,"A",STARTED); pump();
        check(OneShotAutomation.birdPausesWalk() && !marked(), "bird at expiry holds account");
        Control.catchScreen=false; pump(); SystemClock.now+=10000; pump();
        snapshot(A,"A",STARTED); pump();
        check(Control.routes.command().isEmpty() && !OneShotAutomation.birdPausesWalk() && Control.engine.metersPerSecond()>0 && !marked(),
                "an unpaused Route continues without a resume command even after incense expiry");
        arrive(); snapshot(A,"A",ELIGIBLE); pump(); command("complete","A");
        snapshot(A,"A",REWARD); pump(); end(true);
    }

    public static void main(String[] args) throws Exception {
        finishAfterExpiry(true);
        finishAfterExpiry(false);
        chain();
        fallback();
        interruptions();
        resumeAfterBird();
        expiredWhilePaused();
        birdWithNoResumePermission();
        System.out.println("PASS Daily Incense Routes, heading fallback, rewards, interruptions and account holds");
    }
}
