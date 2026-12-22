package dev.pgrazor;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * PokéStop Tour sessions (named Stamp Rally at first, hence the class name): teleports (or walks) to each point of an imported GPX file, nearest first, and
 * has the native controller stamp the PokéStop there (transport slot 12, "S1|..."). Results are saved
 * per point as they arrive, so a stopped rally resumes where it left off; a rally is complete once every
 * point has been visited. Quick spin is held off for the session, and VGP+ stays off while teleporting.
 * With "Spin PokéStops", each point first waits for the cooldown estimate to reach zero, then the
 * native side stamps and spins the PokéStop nearest the point (spins start a cooldown; stamps do not).
 * The game makes a collection reward be claimed before the stamp screen closes; its Pokémon is caught
 * (Auto throw on for the session) or run from (Auto throw off), as chosen.
 * With "Visit only" it just goes to every point, nearest first; a teleport waits for the game to load the
 * map there ({@link TeleportWait}). Nothing is stamped, spun or caught, and the tour's progress is kept.
 * A stamp tour first reads the player's stamp collections from the game and marks the stops that already
 * have their stamp, also those from before PGRazor; "Check stamps" does only that. A tour that spins too
 * still visits them. The status shows the time left ({@link TourEta}).
 */
public final class StampRally {
    private StampRally() {}
    private enum Phase {CHECK, NEXT, TRAVEL, ARRIVED, JOB}
    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final double ARRIVE_M = 25;
    private static final long TELEPORT_SETTLE_MS = 1500, WALK_SETTLE_MS = 500, JOB_TIMEOUT_MS = 90000, WALK_RETRY_MS = 10000, CHECK_TIMEOUT_MS = 25000;
    private static final int MAX_TIMEOUTS = 3;

    private static StampRallyStore store;
    private static StampRallyData rally;
    private static boolean running, walk, retryMissed, catchRewards;
    /** Read without LOCK by tick() to decide whether to consult the cooldown. */
    private static volatile boolean spinStops;
    private static boolean stampStops = true;
    private static boolean visitOnly;
    /** A run that only reads the stamps the game has and ends. */
    private static boolean checkOnly;
    private static final List<double[]> stamps = new ArrayList<>();
    /** The route ahead, planned in the background; planSerial drops an outdated answer. */
    private static TourEta.Plan plan;
    private static long planSerial, stopStarted, stopTotal;
    private static int stopsTimed;
    private static long loadedAt;
    private static int visitedNow;
    private static Phase phase = Phase.NEXT;
    private static long token = System.currentTimeMillis(), job, travelSerial, route, motionGeneration, phaseAt, lastEvent;
    /** The one point of a "Try this stop" run, else -1. */
    private static int only = -1;
    private static int point = -1, stampedNow, spunNow, timeouts;
    private static double targetLat, targetLon;
    private static String message = "Not running";
    /** After a stop that ran from rewards, Auto throw stays off briefly while the native side runs from an open encounter. */
    private static long holdThrowUntil;
    private static final Set<Integer> visited = new HashSet<>();

    public static boolean running() { synchronized (LOCK) { return running; } }
    public static String runningId() { synchronized (LOCK) { return running && rally != null ? rally.id : null; } }
    /** VGP+ would catch or spin between teleports; it may run only while walking. */
    public static boolean pausesVgp() { synchronized (LOCK) { return running && !walk; } }
    /** Auto throw for the session: on when reward Pokémon are caught, off when they are run from. */
    public static boolean catchesRewards() { synchronized (LOCK) { return running && catchRewards; } }
    public static boolean runsFromRewards() {
        synchronized (LOCK) { return (running && !visitOnly && !checkOnly && !catchRewards) || SystemClock.elapsedRealtime() < holdThrowUntil; }
    }
    /** "Not running", or what the last Check stamps found. */
    static String checkResult() { synchronized (LOCK) { return checkOnly && !running && rally != null ? rally.name() + ": " + message : "Not running"; } }
    public static String status() {
        synchronized (LOCK) {
            if (rally == null) return message;
            // The words of a finished run have the counts already.
            if (!running && (message.startsWith("Finished: ") || checkOnly)) return message;
            if (running && phase == Phase.CHECK) return message;
            String left = timeLeft();
            if (visitOnly) return message + left + " · " + visitedNow + " of " + rally.size() + " visited";
            return message + left + " · " + rally.visited() + " of " + rally.size() + " visited" + (spinStops ? " · " + spunNow + " spun" : "");
        }
    }

    /** " · about 12 min left" for the running tour, or empty. */
    private static String timeLeft() {
        if (!running || plan == null || point < 0) return "";
        int at = plan.indexOf(point);
        if (at < 0) return "";
        // This stop is counted from where the player is now; the ones after it as planned.
        double metres = StampRallyData.distanceM(Control.currentLatitude(), Control.currentLongitude(), targetLat, targetLon);
        double mps = walk ? Control.engine.speedKmh / 3.6 : -1;
        long stop = stopsTimed > 1 ? stopTotal / stopsTimed : TourEta.stopMs(walk, visitOnly, stampStops, spinStops);
        long rest = at + 1 >= plan.order.length ? 0
            : TourEta.remaining(plan, at + 1, mps, spinStops, stop, CooldownState.duration(plan.metres[at + 1] / 1000));
        if (rest < 0 || (walk && mps <= 0)) return "";
        long now = SystemClock.elapsedRealtime(), here = phase == Phase.TRAVEL ? stop : Math.max(0, stop - (now - phaseAt));
        long travel = walk && phase == Phase.TRAVEL ? Math.round(metres / mps * 1000) : 0;
        String label = TourEta.label(rest + here + Math.max(travel, phase == Phase.JOB ? 0 : cooldownLeft));
        return label.isEmpty() ? "" : " · " + label + " left";
    }
    private static long cooldownLeft;
    /** Plans the route ahead off the main thread. Call with LOCK held. */
    private static void planAhead() {
        plan = null;
        if (only >= 0 || checkOnly) return;
        final long serial = ++planSerial;
        final double lat = Control.currentLatitude(), lon = Control.currentLongitude();
        final double[][] points = rally.points(); final String states = rally.statesText(); final boolean any = visitOnly;
        new Thread(() -> {
            TourEta.Plan made = TourEta.plan(lat, lon, points, states, any);
            synchronized (LOCK) { if (serial == planSerial && running) plan = made; }
        }, "pgrazor-tour-eta").start();
    }
    /** Counts the finished stop's time into the average that the time left uses. */
    private static void timed(long now) { if (stopStarted > 0) { stopTotal += now - stopStarted; stopsTimed++; stopStarted = 0; } }

    /** Reads the stamps the game already has and marks their stops, without going anywhere. */
    public static void checkStamps(Context context, String id) { start(context, id, false, -1, true); }
    public static void start(Context context, String id, boolean walking) { start(context, id, walking, -1, false); }
    /** Runs the tour for one point only, whatever its state, with the tour's stamp and spin options. */
    public static void startStop(Context context, String id, boolean walking, int stop) {
        if (stop < 0) throw new IllegalArgumentException("Choose a stop.");
        start(context, id, walking, stop, false);
    }
    private static void start(Context context, String id, boolean walking, int stop, boolean check) {
        if (!check && !Control.desiredEnabled()) throw new IllegalStateException(Control.NEEDS_SPOOFING);
        if (!Control.automationReady()) throw new IllegalStateException("Wait for the game and location to be ready.");
        if (EzDailies.running() || AutoRaid.running() || AutoRocket.running() || AutoMax.running() || AutoGym.running() || OneShotAutomation.enabled() || GiftBatchSettings.running()||Friends.running()||Trade.running()
            || BatchEvolutionSettings.enabled() || ShundoSniper.active() || GymAutomationSettings.running())
            throw new IllegalStateException("Stop the current automation before starting PokéStop Tour.");
        if (Control.engine.walking || Control.gameRoutesRunning() || Control.automationPlanning())
            throw new IllegalStateException("Stop the current walk or Route first.");
        StampRallyStore s = StampRallyStore.get(context);
        StampRallyData r = s.find(id);
        if (r == null) throw new IllegalStateException("That tour no longer exists.");
        if (stop >= r.size()) throw new IllegalStateException("That stop no longer exists.");
        boolean single = stop >= 0, visit = !check && !single && s.visitOnly();  // one stop is always tried, never only visited
        if (!visit && !check && !s.stampStops() && !s.spinStops()) throw new IllegalStateException("Turn on Stamp PokéStops or Spin PokéStops.");
        boolean retry = !visit && !single && !check && r.complete();
        if (retry && r.count(StampRallyData.MISSED) == 0)
            throw new IllegalStateException("Already complete. Reset its progress to run it again.");
        synchronized (LOCK) {
            if (running) throw new IllegalStateException("PokéStop Tour is already running.");
            store = s; rally = r; walk = walking; retryMissed = retry; catchRewards = s.catchRewards(); spinStops = !visit && !check && s.spinStops(); stampStops = !visit && (check || s.stampStops());
            only = stop; visitOnly = visit; checkOnly = check; visitedNow = 0; loadedAt = 0;
            stamps.clear(); plan = null; planSerial++; stopStarted = stopTotal = 0; stopsTimed = 0; cooldownLeft = 0;
            token++; job = 0; travelSerial = 0; route = 0; point = -1; stampedNow = 0; spunNow = 0; timeouts = 0;
            visited.clear(); phase = check || (stampStops && !spinStops && !single) ? Phase.CHECK : Phase.NEXT; phaseAt = SystemClock.elapsedRealtime();
            motionGeneration = Control.engine.routeGeneration();
            running = true; message = single ? "Trying stop #" + (stop + 1) : phase == Phase.CHECK ? "Reading your stamps from the game" : retry ? "Retrying missed stops" : "Starting";
            if (phase == Phase.NEXT) planAhead();
        }
        if (check) { Control.event("stamp-rally-session", "Checking stamps of " + r.name()); return; }
        Control.event("stamp-rally-session", "Started " + r.name() + " (" + r.summary() + "); " + (walking ? "walking" : "teleporting")
            + (visit ? "; visit only" : (s.stampStops() ? (s.catchRewards() ? "; stamping, catching rewards" : "; stamping, running from rewards") : "; not stamping")
            + (s.spinStops() ? "; spinning PokéStops" : ""))
            + (single ? "; only stop #" + (stop + 1) : retry ? "; retrying missed" : ""));
    }

    public static void stop() { synchronized (LOCK) { if (running) end("Stopped"); } }
    public static void reset() { synchronized (LOCK) { if (running) end("Not running"); token++; } }
    private static void end(String why) {
        if (route != 0) { Control.engine.stopRoute(route); route = 0; }
        if (running && !visitOnly && !checkOnly && !catchRewards) holdThrowUntil = SystemClock.elapsedRealtime() + 15000;
        running = false; message = why;
        if (rally != null) Control.event("stamp-rally-session", why + "; " + rally.name() + " " + rally.summary());
    }

    /** Called by the main movement loop. Manual movement stops the rally. */
    public static void tick(boolean manual) {
        // Cooldown consults location/state; never acquire its lock while holding LOCK.
        long cooldown = spinStops ? Math.max(0, Cooldown.remaining()) : 0;
        synchronized (LOCK) {
            if (!running) return;
            long now = SystemClock.elapsedRealtime();
            if (manual || Control.engine.routeGeneration() != motionGeneration) { end("Stopped: movement changed"); return; }
            cooldownLeft = cooldown;
            switch (phase) {
                case CHECK: if (now - phaseAt >= CHECK_TIMEOUT_MS) checked("no answer"); break;
                case NEXT: next(now); break;
                case TRAVEL: {
                    double d = StampRallyData.distanceM(Control.currentLatitude(), Control.currentLongitude(), targetLat, targetLon);
                    if (d <= ARRIVE_M) { phase = Phase.ARRIVED; phaseAt = now; message = "Arriving at stop " + label(); break; }
                    if (walk && Control.engine.activeRouteToken() == 0 && now - phaseAt > WALK_RETRY_MS) { phaseAt = now; requestTravel(); }
                    else if (walk) message = "Walking to stop " + label() + " (" + distance(d) + ")";
                    break;
                }
                case ARRIVED:
                    if (visitOnly) { if (stopStarted == 0) stopStarted = phaseAt; visit(now); break; }
                    if (now - phaseAt < (walk ? WALK_SETTLE_MS : TELEPORT_SETTLE_MS)) break;
                    // The spin needs the cooldown over; the stamp (and a reward catch) waits with it.
                    if (spinStops && cooldown > 0) { message = "Waiting for cooldown " + clock(cooldown) + " to spin stop " + label(); break; }
                    stopStarted = now; job++; phase = Phase.JOB; phaseAt = lastEvent = now; message = (stampStops && spinStops ? "Stamping and spinning stop " : spinStops ? "Spinning stop " : "Stamping stop ") + label();
                    break;
                case JOB:
                    if (now - lastEvent < JOB_TIMEOUT_MS) break;
                    if (++timeouts >= MAX_TIMEOUTS) { end("Stopped: the PokéStop screen stopped responding; check the game before restarting."); break; }
                    record(StampRallyData.MISSED);
                    break;
            }
        }
    }

    /** The point's number in the GPX file (not progress: the tour goes nearest first). */
    private static String label() { return "#" + (point + 1); }
    private static String clock(long ms) {
        long s = (ms + 999) / 1000;
        return s >= 3600 ? String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
            : String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
    }
    private static String distance(double m) { return StampRallyData.distanceLabel(m); }

    private static void next(long now) {
        double lat = Control.currentLatitude(), lon = Control.currentLongitude();
        int i = only >= 0 ? (visited.contains(only) ? -1 : only) : visitOnly ? rally.nearestAny(lat, lon, visited) : rally.nearest(lat, lon, retryMissed, visited);
        // Pending points first; then, once per run, the ones missed before it.
        if (i < 0 && only >= 0) { end("Finished stop #" + (only + 1) + ": " + StampRallyData.stateLabel(rally.state(only)).toLowerCase(java.util.Locale.US)); return; }
        if (i < 0 && !retryMissed && !visitOnly) i = rally.nearest(lat, lon, true, visited);
        if (i < 0 && visitOnly) { end("Finished: visited " + visitedNow + " of " + rally.size()); return; }
        if (i < 0) {
            end(rally.complete() ? "Finished: " + rally.summary() : "Finished");
            return;
        }
        point = i; visited.add(i); loadedAt = 0;
        targetLat = rally.latitude(i); targetLon = rally.longitude(i);
        double d = StampRallyData.distanceM(lat, lon, targetLat, targetLon);
        phaseAt = now;
        if (d <= ARRIVE_M) { phase = Phase.ARRIVED; message = "Arriving at stop " + label(); return; }
        phase = Phase.TRAVEL;
        message = (walk ? "Walking to stop " : "Teleporting to stop ") + label() + " (" + distance(d) + ")";
        requestTravel();
    }

    /** Visit only: a walk moves on once there; a teleport once the game has loaded the map at the point. */
    private static void visit(long now) {
        if (walk) { if (now - phaseAt >= WALK_SETTLE_MS) visited(); return; }
        Control.leaseMapPoi();  // keeps the loaded-stop snapshot coming while waiting
        if (loadedAt == 0 && TeleportWait.fresh(Control.mapPoiAt(), phaseAt)
            && TeleportWait.loaded(pois(Control.mapPoiSnapshot()), targetLat, targetLon)) {
            loadedAt = now;
            Control.event("stamp-rally-visit", "Map loaded at stop " + label() + " after " + (now - phaseAt) + " ms");
        }
        int step = TeleportWait.decide(now, phaseAt, loadedAt);
        if (step == TeleportWait.WAIT) { message = (loadedAt == 0 ? "Waiting for the map at stop " : "Visiting stop ") + label(); return; }
        if (step == TeleportWait.NEXT_TIMEOUT) Control.event("stamp-rally-visit", "Nothing loaded at stop " + label() + "; moving on");
        visited();
    }
    private static void visited() { timed(SystemClock.elapsedRealtime()); visitedNow++; phase = Phase.NEXT; phaseAt = SystemClock.elapsedRealtime(); }
    /** PokéStops and Gyms in the native map snapshot, as {lat, lon}; empty when there is none. */
    private static double[][] pois(String snapshot) {
        if (snapshot == null || snapshot.isEmpty()) return new double[0][];
        try {
            org.json.JSONArray array = new JSONObject(snapshot).optJSONArray("points");
            if (array == null) return new double[0][];
            java.util.List<double[]> out = new java.util.ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null && o.has("lat") && o.has("lon")) out.add(new double[]{o.optDouble("lat"), o.optDouble("lon")});
            }
            return out.toArray(new double[0][]);
        } catch (Exception invalid) {
            return new double[0][];
        }
    }

    private static void requestTravel() {
        final long session = token, serial = ++travelSerial;
        final double lat = targetLat, lon = targetLon;
        MAIN.post(() -> Control.stampRallyTravel(session, serial, lat, lon));
    }

    // Control holds its state lock first, matching the other automations' lock order.
    static void travel(long session, long serial, double lat, double lon) {
        synchronized (LOCK) {
            if (session != token || !running || serial != travelSerial) return;
            if (!Control.automationReady()) { end("Stopped: game unavailable before travel"); return; }
            try {
                if (walk) { Control.walkRoute(new double[][]{{lat, lon}}); route = Control.engine.activeRouteToken(); }
                else { Control.teleport(lat, lon); route = 0; }
                motionGeneration = Control.engine.routeGeneration();
            } catch (IllegalArgumentException unavailable) { end("Stopped: " + unavailable.getMessage()); }
        }
    }

    /** The slot-12 command while a rally runs, else null. */
    public static String config() {
        synchronized (LOCK) {
            if (!running) return null;
            long lat = job > 0 ? Math.round((targetLat + 90) * 1e6) : 0, lon = job > 0 ? Math.round((targetLon + 180) * 1e6) : 0;
            return "S1|" + token + "|1|" + job + "|" + lat + "|" + lon + "|" + (catchRewards ? 1 : 0) + "|" + (spinStops ? 1 : 0) + "|" + (!stampStops ? 0 : phase == Phase.CHECK ? 2 : 1);
        }
    }

    public static void publish(String detail) {
        try {
            JSONObject event = new JSONObject(detail);
            long received = event.getLong("token");
            synchronized (LOCK) {
                if (received != token || !running) return;
                String phaseName = event.optString("phase", "");
                if (event.has("detail")) return;  // diagnostics only go to the log
                if ("stopped".equals(phaseName) || "error".equals(phaseName)) { end(event.optString("message", "Stopped")); return; }
                if ("stamps".equals(phaseName)) {
                    if (phase != Phase.CHECK) return;
                    JSONArray list = event.optJSONArray("list");
                    for (int i = 0; list != null && i + 2 < list.length(); i += 3)
                        stamps.add(new double[]{list.getDouble(i), list.getDouble(i + 1), list.getInt(i + 2)});
                    if (event.optBoolean("end")) checked(event.optString("problem", ""));
                    return;
                }
                if (phase != Phase.JOB || event.optLong("job", -1) != job) return;
                lastEvent = SystemClock.elapsedRealtime();
                if (!"result".equals(phaseName)) { message = event.optString("message", message) + " (stop " + label() + ")"; return; }
                String result = event.optString("result", "");
                boolean spun = "spun".equals(event.optString("spin", ""));
                timeouts = 0;
                if (spun) spunNow++;
                record("stamped".equals(result) ? StampRallyData.STAMPED : "already".equals(result) ? StampRallyData.ALREADY
                    : spun ? StampRallyData.SPUN : StampRallyData.MISSED);
                if ("stamped".equals(result)) stampedNow++;
            }
        } catch (Exception invalid) {
            Control.event("stamp-rally-diagnostic", "Invalid controller event: " + invalid.getClass().getSimpleName() + ": " + invalid.getMessage());
        }
    }

    private static void record(char state) {
        try { store.setState(rally.id, point, state); }
        catch (IOException e) { end("Stopped: " + e.getMessage()); return; }
        timed(SystemClock.elapsedRealtime());
        phase = Phase.NEXT; phaseAt = SystemClock.elapsedRealtime();
    }

    /** The stamps are read ({@code problem} empty), or could not be; the tour then goes on without them. */
    private static void checked(String problem) {
        int found = 0;
        if (problem.isEmpty()) {
            try { found = store.markStamped(rally.id, stamps.toArray(new double[0][])); }
            catch (IOException e) { end("Stopped: " + e.getMessage()); return; }
        }
        Control.event("stamp-rally-session", problem.isEmpty() ? "The game lists " + stamps.size() + " stamps; " + found + " stops of this tour had theirs already"
            : "Could not read the stamps: " + problem);
        if (checkOnly) {
            end(!problem.isEmpty() ? "Could not read your stamps from the game. Try again."
                : found == 0 ? "No new stamps found for this tour" : found == 1 ? "1 stop already has its stamp" : found + " stops already have their stamp");
            return;
        }
        phase = Phase.NEXT; phaseAt = SystemClock.elapsedRealtime();
        planAhead();
    }
}
