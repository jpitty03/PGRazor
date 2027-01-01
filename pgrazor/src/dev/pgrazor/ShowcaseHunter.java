package dev.pgrazor;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

/**
 * Showcase Hunter sessions: the native controller scans the PokéStop Showcases the game has loaded
 * (transport slot 12, "W1|...", job kind 1) and reports, per Showcase, the game's best eligible Pokémon and
 * whether it would place in the top 3 now. With "Find and enter", this then teleports to each qualifying
 * PokéStop, nearest first, and has the native side check again and enter (job kind 2). The run stops at
 * the entry limit, on any refused entry and on an entry whose outcome is unknown. VGP+ stays off while it
 * runs. Options are kept for the app session only.
 */
public final class ShowcaseHunter {
    private ShowcaseHunter() {}
    private enum Phase {SCAN, TRAVEL, ARRIVED, ENTER}
    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final double ARRIVE_M = 25;
    private static final long SETTLE_MS = 1500, SILENCE_MS = 60000;
    static final int KIND_SCAN = 1, KIND_ENTER = 2;
    static final int MIN_SCORE_LIMIT = 100000;

    /** One Showcase the scan reported. Numbers are -1 when unknown. */
    public static final class Finding {
        public final String fort, decision, contest, top;
        public final double lat, lon, estimate;
        public final int distance, total, dex, cp;
        public final boolean lowerWins;
        String outcome = "";
        Finding(JSONObject e) {
            fort = e.optString("fort", ""); decision = e.optString("decision", "none"); contest = e.optString("contest", ""); top = e.optString("top", "");
            lat = e.optDouble("lat", 0); lon = e.optDouble("lon", 0);
            estimate = e.optDouble("estimate", -1);
            distance = e.optInt("distance", 0); total = e.optInt("total", -1); dex = e.optInt("dex", 0); cp = e.optInt("cp", 0);
            lowerWins = e.optBoolean("lower", false);
            String why = e.optString("message", "");
            if ("none".equals(decision) && !why.isEmpty()) outcome = why;
        }
        public boolean qualifies() { return "enter".equals(decision); }
        public String outcome() { synchronized (LOCK) { return outcome; } }
    }

    private static boolean running, enterMode, estimate, favorites;
    private static int minScore;
    private static Phase phase = Phase.SCAN;
    private static long token = System.currentTimeMillis(), job, kind, travelSerial, motionGeneration, phaseAt, lastEvent;
    private static String message = "Not running";
    private static final List<Finding> findings = new ArrayList<>();
    private static final List<Finding> queue = new ArrayList<>();
    private static int next, entered;
    private static Finding target;

    public static boolean running() { synchronized (LOCK) { return running; } }
    /** VGP+ would catch or spin between teleports. */
    public static boolean pausesVgp() { return running(); }
    public static String status() {
        synchronized (LOCK) {
            String counts = findings.isEmpty() ? "" : " · " + findings.size() + " found, " + qualifying() + " top 3";
            return message + counts + (enterMode && running && phase != Phase.SCAN ? " · " + entered + " entered" : "");
        }
    }
    public static List<Finding> findings() { synchronized (LOCK) { return new ArrayList<>(findings); } }
    private static int qualifying() { int n = 0; for (Finding f : findings) if (f.qualifies()) n++; return n; }

    public static int minScore() { synchronized (LOCK) { return minScore; } }
    public static boolean estimate() { synchronized (LOCK) { return estimate; } }
    public static boolean favorites() { synchronized (LOCK) { return favorites; } }
    public static void setMinScore(int value) {
        if (value < 0 || value > MIN_SCORE_LIMIT) throw new IllegalArgumentException("Enter 0 to " + MIN_SCORE_LIMIT + " points.");
        synchronized (LOCK) { if (!running) minScore = value; }
    }
    public static void setEstimate(boolean on) { synchronized (LOCK) { if (!running) estimate = on; } }
    public static void setFavorites(boolean on) { synchronized (LOCK) { if (!running) favorites = on; } }

    /** Starts a scan of the loaded map; with {@code enter}, then enters the qualifying Showcases. */
    public static void start(boolean enter) {
        if (!Control.desiredEnabled()) throw new IllegalStateException(Control.NEEDS_SPOOFING);
        if (!Control.automationReady()) throw new IllegalStateException("Wait for the game and location to be ready.");
        if (MultiAccount.running() || EzDailies.running() || AutoRaid.running() || AutoRocket.running() || AutoMax.running() || AutoGym.running() || StampRally.running()
            || OneShotAutomation.enabled() || GiftBatchSettings.running() || Friends.running() || Trade.running() || BatchEvolutionSettings.enabled() || ShundoSniper.active() || GymAutomationSettings.running())
            throw new IllegalStateException("Stop the current automation before starting Showcase Hunter.");
        if (Control.engine.walking || Control.gameRoutesRunning() || Control.automationPlanning())
            throw new IllegalStateException("Stop the current walk or Route first.");
        synchronized (LOCK) {
            if (running) throw new IllegalStateException("Showcase Hunter is already running.");
            if (minScore > 0 && !estimate) throw new IllegalStateException("A minimum score needs \"Use estimated points\".");
            enterMode = enter; token++; job = 1; kind = KIND_SCAN; travelSerial = 0; next = 0; entered = 0; target = null;
            findings.clear(); queue.clear();
            phase = Phase.SCAN; phaseAt = lastEvent = SystemClock.elapsedRealtime();
            motionGeneration = Control.engine.routeGeneration();
            running = true; message = "Scanning the Showcases on the map";
        }
        Control.event("showcase-session", "Started " + (enter ? "find and enter" : "scan") + "; minimum " + minScore + "; estimate " + (estimate ? "on" : "off")
            + "; favorites " + (favorites ? "allowed" : "skipped"));
    }

    public static void stop() { synchronized (LOCK) { if (running) end("Stopped"); } }
    public static void reset() { synchronized (LOCK) { if (running) end("Not running"); token++; } }
    private static void end(String why) {
        running = false; message = why;
        Control.event("showcase-session", why + "; " + findings.size() + " found, " + entered + " entered");
    }

    /** Called by the main movement loop. Manual movement stops the session. */
    public static void tick(boolean manual) {
        synchronized (LOCK) {
            if (!running) return;
            long now = SystemClock.elapsedRealtime();
            if (manual || Control.engine.routeGeneration() != motionGeneration) { end("Stopped: movement changed"); return; }
            switch (phase) {
                case SCAN: case ENTER:
                    if (now - lastEvent > SILENCE_MS) end("Stopped: no answer from the game");
                    break;
                case TRAVEL:
                    if (StampRallyData.distanceM(Control.currentLatitude(), Control.currentLongitude(), target.lat, target.lon) <= ARRIVE_M) {
                        phase = Phase.ARRIVED; phaseAt = now; message = "Arriving at Showcase " + label(target);
                    } else if (now - phaseAt > SILENCE_MS) end("Stopped: could not reach the Showcase PokéStop");
                    break;
                case ARRIVED:
                    if (now - phaseAt < SETTLE_MS) break;
                    job++; kind = KIND_ENTER; phase = Phase.ENTER; phaseAt = lastEvent = now; message = "Entering Showcase " + label(target);
                    break;
            }
        }
    }

    private static String label(Finding f) { return f.distance >= 1000 ? String.format(Locale.US, "%.1f km away", f.distance / 1000.0) : f.distance + " m away"; }

    /** The next qualifying Showcase, or the end of the run. LOCK held. */
    private static void advance() {
        if (next >= queue.size()) { end(entered == 0 ? "Finished: nothing entered" : "Finished: entered " + entered); return; }
        target = queue.get(next++);
        phase = Phase.TRAVEL; phaseAt = SystemClock.elapsedRealtime();
        message = "Teleporting to Showcase " + label(target);
        final long session = token, serial = ++travelSerial;
        final double lat = target.lat, lon = target.lon;
        MAIN.post(() -> Control.showcaseTravel(session, serial, lat, lon));
    }

    // Control holds its state lock first, matching the other automations' lock order.
    static void travel(long session, long serial, double lat, double lon) {
        synchronized (LOCK) {
            if (session != token || !running || serial != travelSerial) return;
            if (!Control.automationReady()) { end("Stopped: game unavailable before travel"); return; }
            // A walk or route started while this teleport waited on the main thread wins.
            if (Control.engine.walking || Control.engine.routeGeneration() != motionGeneration) { end("Stopped: movement changed"); return; }
            try { Control.teleport(lat, lon); motionGeneration = Control.engine.routeGeneration(); }
            catch (IllegalArgumentException unavailable) { end("Stopped: " + unavailable.getMessage()); }
        }
    }

    /** The slot-12 command while a session runs, else null. */
    public static String config() {
        synchronized (LOCK) {
            if (!running) return null;
            boolean enterJob = kind == KIND_ENTER && target != null;
            long lat = enterJob ? Math.round((target.lat + 90) * 1e6) : 0, lon = enterJob ? Math.round((target.lon + 180) * 1e6) : 0;
            return "W1|" + token + "|1|" + job + "|" + kind + "|" + minScore + "|" + (estimate ? 1 : 0) + "|" + (favorites ? 1 : 0)
                + "|" + lat + "|" + lon + "|" + (enterJob ? target.fort : "");
        }
    }

    public static void publish(String detail) {
        try {
            JSONObject event = new JSONObject(detail);
            long received = event.getLong("token");
            synchronized (LOCK) {
                if (received != token || !running) return;
                String name = event.optString("phase", "");
                if (event.has("detail")) return;  // diagnostics only go to the log
                if ("stopped".equals(name) || "error".equals(name)) { end(event.optString("message", "Stopped")); return; }
                if (event.optLong("job", -1) != job) return;
                lastEvent = SystemClock.elapsedRealtime();
                if ("found".equals(name)) { if (phase == Phase.SCAN && findings.size() < 100) findings.add(new Finding(event)); return; }
                if (!"result".equals(name)) { message = event.optString("message", message); return; }
                String result = event.optString("result", ""), text = event.optString("message", "");
                if (phase == Phase.SCAN) {
                    if (!enterMode) { end("Finished: " + text); return; }
                    if (event.optBoolean("limit", false)) { end("Finished: you have reached the Showcase entry limit"); return; }
                    for (Finding f : findings) if (f.qualifies()) queue.add(f);
                    if (queue.isEmpty()) { end("Finished: no Showcase where you would place in the top 3"); return; }
                    advance();
                    return;
                }
                if (phase != Phase.ENTER) return;
                switch (result) {
                    case "entered": entered++; target.outcome = "Entered"; advance(); break;
                    case "skipped": target.outcome = "Skipped: " + reason(event.optString("decision", text)); advance(); break;
                    case "limit": target.outcome = "Entry limit reached"; end("Finished: you have reached the Showcase entry limit"); break;
                    default: target.outcome = text; end("Stopped: " + text); break;
                }
            }
        } catch (Exception invalid) {
            Control.event("showcase-diagnostic", "Invalid controller event: " + invalid.getClass().getSimpleName() + ": " + invalid.getMessage());
        }
    }

    /** A decision code from the native policy, in words. */
    public static String reason(String decision) {
        switch (decision) {
            case "enter": return "would place in the top 3";
            case "entered": return "already entered";
            case "no-pokemon": return "no eligible Pokémon";
            case "protected": return "best Pokémon is a favorite or defends a gym";
            case "in-other": return "best Pokémon is already in another Showcase";
            case "board-unknown": return "leaderboard unavailable";
            case "points-unknown": return "needs points (turn on estimated points)";
            case "below-min": return "below your minimum score";
            case "not-top3": return "would not place in the top 3";
            default: return decision;
        }
    }
}
