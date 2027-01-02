package dev.pgrazor;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Pure, independently testable brain for automatic in-game Route walking. Owns route selection,
 * the one-session-at-a-time lifecycle, the movement-ownership token and the native-command queue;
 * it reuses {@link MotionEngine} for physical movement and never loops it (each game Route must be
 * completed and restarted individually — movement completion alone is not a game completion).
 *
 * <h3>API the coordinator wires (stable)</h3>
 * <ul>
 *   <li>{@code GameRoutesController(MotionEngine engine, LongSupplier monotonic, LongSupplier wallClock)}
 *       — monotonic is elapsed-ms for timeouts/staleness; wallClock is epoch-ms for cooldowns.</li>
 *   <li>{@link #setReady(boolean)} / {@link #ready()} — native Route support gate.</li>
 *   <li>{@link #setPlanning(boolean)} — dialog visible; queues a discovery request on enable.</li>
 *   <li>{@link #acceptSnapshot(String)} — latest native {@code {routes:[…],current:…|null}} JSON.</li>
 *   <li>{@link #acceptAction(String)} — native ack {@code {seq,status:'submitted'|'error'}}.</li>
 *   <li>{@link #tick(boolean hostAllowed)} — drive one step; hostAllowed is the hook/foreground lease.</li>
 *   <li>{@link #start(int)} / {@link #stop(String)} / {@link #running()} / {@link #status()}.</li>
 *   <li>{@link #snapshot()} — last accepted native snapshot (for the nearby list UI).</li>
 *   <li>{@link #command()} — returns the pending command until acknowledged (seq is monotonic).</li>
 * </ul>
 *
 * <p>Conservative MVP: skips routes already completed this session, stops after a bounded number of
 * confirmed completions, never claims endpoint arrival is success (completion is requested only when
 * native reports eligibility and is counted only when native reports {@code acquiredReward}), never
 * blind-retries a timed-out async request, and never auto-resumes after a cancellation, lost host lease or manual takeover.
 * Only a Daily Incense bird encounter can request a resume of its own paused Route.</p>
 */
final class GameRoutesController {
    static final int DEFAULT_MAX_COMPLETIONS = 5;
    static final int MAX_COMPLETIONS_CAP = 50;
    /** Async native requests get a bounded wait, then stop (no blind retry). */
    static final long REQUEST_TIMEOUT_MS = 30_000L;
    /** Discovery and the active Route have separate freshness clocks. */
    static final long SNAPSHOT_STALE_MS = 20_000L;
    static final long RECOVERY_MS = 15_000L;
    /** A Route whose start is farther than this is never picked. Right after a teleport the game still lists the
     *  previous place's Routes until its nearby request answers; this keeps Start from walking back to them. */
    static final double MAX_START_M = 3_000;
    /** While Start finds no near Route, the nearby list is asked for again this often. */
    static final long REDISCOVER_MS = 15_000L;
    /** Brief endpoint settle wait for Mateo to spawn/be tapped before completing the Route. */
    static final long MATEO_DISCOVER_WAIT_MS = 8_000L;
    /** Upper bound for an active Mateo gift exchange + postcard pin/unpin (180 s encounter + 2x20 s postcard). */
    static final long MATEO_EXCHANGE_LIMIT_MS = 225_000L;

    private enum Phase { IDLE, INCENSE_SEARCH, AWAIT_LIST, WALK_TO_START, AWAIT_START, TRAVERSE, AWAIT_ELIGIBLE, AWAIT_MATEO, AWAIT_COMPLETE }
    private enum Move { WALKING, ARRIVED, LOST }

    private static final class RouteInfo {
        final String id, name; final boolean reversible;
        final double distanceMeters; final long cooldownFinishMs; final double[][] points;
        RouteInfo(String id, String name, boolean reversible, double distanceMeters, long cooldownFinishMs, double[][] points) {
            this.id = id; this.name = name; this.reversible = reversible;
            this.distanceMeters = distanceMeters; this.cooldownFinishMs = cooldownFinishMs; this.points = points;
        }
    }
    private static final class CurrentRoute {
        final String id; final boolean started, paused, completedWalk, acquiredReward, inRangeOfEnd, inRangeToResume, isCompleting, reversed;
        CurrentRoute(String id, boolean started, boolean paused, boolean completedWalk, boolean acquiredReward,
                     boolean inRangeOfEnd, boolean inRangeToResume, boolean isCompleting, boolean reversed) {
            this.id = id; this.started = started; this.paused = paused; this.completedWalk = completedWalk;
            this.acquiredReward = acquiredReward; this.inRangeOfEnd = inRangeOfEnd; this.inRangeToResume = inRangeToResume;
            this.isCompleting = isCompleting; this.reversed=reversed;
        }
    }

    private final Object lock = new Object();
    private final MotionEngine engine;
    private final LongSupplier monotonic, wallClock;
    private final BooleanSupplier waitForMateo;
    private final Deque<String> pending = new ArrayDeque<>();
    private final Set<String> visited = new HashSet<>();

    private volatile boolean ready;
    private boolean planning;
    private boolean running;
    private Phase phase = Phase.IDLE;
    private String status = "Route automation idle.";

    private String rawSnapshot = "";
    private RouteInfo[] routes = new RouteInfo[0];
    private long discoverAt;
    private CurrentRoute current;
    private boolean hasCurrent;
    private String rewardedId=""; private int rewardedSeq=-1;
    private long currentAt = -1, listAt = -1, recoveryUntil;
    private String priorStatus, snapshotProblem = "";

    private int maxCompletions = DEFAULT_MAX_COMPLETIONS;
    private int completions;
    private String lastReward="", pendingReward="";
    private String selectedId; private boolean selectedReversed; private double[][] selectedPoints;
    private long ownedToken; private int ownedTotal;
    private int seq; private int outstandingSeq = -1; private String outstandingAction = ""; private long requestDeadline;
    private boolean mateoActive, mateoDoneForRoute;
    private long mateoDeadline;
    private String mateoEncounterId = "", retiredMateoEncounterId = "";

    /** A session handle stays bound to this walk even after another Route takes over. */
    final class IncenseWalk {
        private final long deadline;
        private final double heading, previousSpeed;
        private String result;
        private boolean completed;
        private long birdAt = -1, mapAt = -1, resumeAt = -1;
        private boolean resumeRejected;

        private IncenseWalk(long deadline, double heading) {
            this.deadline = deadline;
            this.heading = heading;
            previousSpeed = engine.speedKmh;
        }
        boolean running() { synchronized (lock) { return incense == this; } }
        boolean completed() { synchronized (lock) { return completed; } }
        String status() { synchronized (lock) { return result == null ? status : result; } }
        void stop() { synchronized (lock) { if (incense == this) halt("Session stopped"); } }

        // Arm only for a bird that interrupted our own unpaused Route. Hold the same movement
        // token across the catch and the later map refresh, including the gap between UI ticks.
        void pauseForBird() {
            synchronized (lock) {
                if (incense != this || birdAt >= 0 || (phase != Phase.TRAVERSE && phase != Phase.AWAIT_ELIGIBLE
                        && phase != Phase.AWAIT_MATEO && phase != Phase.AWAIT_START)) return;
                if (phase != Phase.AWAIT_START && (current == null || current.paused || !current.started
                        || !selectedId.equals(current.id) || selectedReversed != current.reversed)) return;
                birdAt = monotonic.getAsLong();
                engine.holdRoute(ownedToken, true);
                status = "Route on hold for a Galarian bird";
            }
        }

        // A submitted request is not proof of a resumed Route. Require a new snapshot on the map.
        private boolean waitingAfterBird(long now, boolean mapReady) {
            if (birdAt < 0) return false;
            if (mapAt < 0) {
                mapAt = now;
                status = "Checking the Route after the bird encounter…";
            }
            if (now - mapAt >= 2 * REQUEST_TIMEOUT_MS) {
                halt("Stopped: the game did not confirm the Route resumed.");
                return true;
            }
            if (!mapReady || currentAt < mapAt || !fresh(currentAt)) return true;
            CurrentRoute c = current;
            if (c == null && phase == Phase.AWAIT_START && !timedOut()) return true;
            if (c == null || !selectedId.equals(c.id) || c.reversed != selectedReversed || !c.started) {
                halt("Stopped: active Route changed during the bird encounter.");
                return true;
            }
            if (!c.paused) {
                if (resumeAt >= 0 && currentAt <= resumeAt) return true;
                if ("resume".equals(outstandingAction)) {
                    pending.clear();
                    outstandingSeq = -1;
                }
                if (phase == Phase.AWAIT_ELIGIBLE) requestDeadline += now - birdAt;
                if (phase == Phase.AWAIT_MATEO) mateoDeadline += now - birdAt;
                recoveryUntil = 0;
                birdAt = mapAt = resumeAt = -1;
                resumeRejected = false;
                engine.holdRoute(ownedToken, false);
                status = "Continuing the Route after the bird encounter";
                return false;
            }
            if (c.acquiredReward || c.isCompleting) return true;
            if (resumeRejected || (resumeAt >= 0 && now - resumeAt >= REQUEST_TIMEOUT_MS)) {
                status = "Route still paused. Tap Resume in the game to continue.";
            } else if (!c.inRangeToResume) {
                status = "Waiting to be in range to resume this Route…";
            } else if (resumeAt < 0) {
                // A started snapshot supersedes an outstanding start acknowledgement.
                pending.clear();
                queue("resume", selectedId, selectedReversed);
                resumeAt = now;
                status = "Resuming the Route after the bird encounter…";
            }
            return true;
        }
    }
    private IncenseWalk incense;
    private long checkedListAt;

    GameRoutesController(MotionEngine engine, LongSupplier monotonic, LongSupplier wallClock) {
        this(engine, monotonic, wallClock, () -> false);
    }

    GameRoutesController(MotionEngine engine, LongSupplier monotonic, LongSupplier wallClock, BooleanSupplier waitForMateo) {
        if (engine == null || monotonic == null || wallClock == null || waitForMateo == null) throw new IllegalArgumentException("null dependency");
        this.engine = engine; this.monotonic = monotonic; this.wallClock = wallClock; this.waitForMateo = waitForMateo;
    }

    void setReady(boolean value) {
        synchronized(lock) {
            ready=value;
            if(!value) {
                if (phase != Phase.INCENSE_SEARCH) halt("Waiting for Route support.");
                currentAt=listAt=-1;
            }
        }
    }
    boolean ready() { return ready; }
    boolean running() { synchronized (lock) { return running; } }
    /** Routes confirmed completed in the current/last run. */
    int completions() { synchronized (lock) { return completions; } }
    /** The completion target of the current/last run. */
    int maxCompletions() { synchronized (lock) { return maxCompletions; } }
    String status() { synchronized (lock) { return status; } }
    String lastReward() { synchronized(lock) { return lastReward; } }
    String takeRewardNotice() { synchronized(lock) { String value=pendingReward; pendingReward=""; return value; } }
    String snapshot() { synchronized (lock) { return rawSnapshot; } }

    /**
     * A compact, immutable JSON description of the active run for the details UI. Everything is copied
     * under the lock; no mutable engine or controller array is handed out. The polyline is downsampled
     * so even a multi-thousand-point GPX Route stays cheap to poll once a second. {@code walkVisited}/
     * {@code walkTotal} describe our own local walking position along the selected geometry — they are
     * not the game's route-completion progress and the UI must label them as such.
     */
    String details() {
        synchronized (lock) {
            JSONObject o = new JSONObject();
            try {
                o.put("running", running);
                  o.put("lastReward", lastReward);
                o.put("status", status);
                o.put("phase", phase.name());
                o.put("completions", completions);
                if (incense == null) o.put("maxCompletions", maxCompletions);
                JSONArray pos = new JSONArray();
                pos.put(engine.latitude); pos.put(engine.longitude);
                o.put("currentPosition", pos);
                if (selectedId != null && selectedPoints != null && selectedPoints.length > 0) {
                    o.put("id", selectedId);
                    o.put("reversed", selectedReversed);
                    RouteInfo info = routeById(selectedId);
                    o.put("name", info != null ? label(info) : selectedId);
                    if (info != null) o.put("distanceMeters", info.distanceMeters);
                    o.put("points", downsample(selectedPoints, 120));
                    // Local walking progress only — never the game's completion state.
                    MotionEngine.RouteProgress p = engine.routeProgress();
                    if (ownedToken != 0 && engine.activeRouteToken() == ownedToken && p.total > 0) {
                        o.put("walkVisited", Math.min(p.visited, p.total));
                        o.put("walkTotal", p.total);
                    }
                }
            } catch (JSONException ignored) { /* fixed keys with finite numbers never throw */ }
            return o.toString();
        }
    }

    String command() {
        synchronized (lock) { String c = pending.peek(); return c == null ? "" : c; }
    }

    /** Dialog visibility toggle; enabling queues one discovery so native starts streaming nearby routes. */
    void setPlanning(boolean value) {
        synchronized (lock) {
            if (value && !planning && !running) { queue("discover", null, null); discoverAt = monotonic.getAsLong(); }
            planning = value;
        }
    }

    private boolean rejected(String reason) { snapshotProblem=reason; return false; }
    String snapshotProblem() { synchronized (lock) { return snapshotProblem; } }

    /** A small heartbeat carries current state even when no nearby list could be built. */
    boolean acceptSnapshot(String json) {
        synchronized (lock) {
            try {
                if(json==null||json.length()>700000)return rejected("missing or oversized payload");
                JSONObject root = new JSONObject(json);
                boolean stateOnly = Boolean.TRUE.equals(root.opt("stateOnly"));
                JSONArray list = root.optJSONArray("routes");
                if(!root.has("current") || (stateOnly ? root.has("routes") : list==null))
                    return rejected("invalid snapshot fields");
                // Native ts and Android elapsedRealtime both use CLOCK_BOOTTIME. Queued old
                // updates must not release a held walk or overwrite a newer pause.
                long now = monotonic.getAsLong();
                long at = root.has("ts") || stateOnly ? root.optLong("ts", -1L) : now;
                if(at<0 || at>now || now-at>SNAPSHOT_STALE_MS || at<currentAt
                        || (recoveryUntil!=0 && at<recoveryUntil-RECOVERY_MS))
                    return rejected("outdated timestamp, ageMs="+(now-at));
                JSONObject cur = root.optJSONObject("current");
                if(!root.isNull("current") && (cur==null || cur.optString("id","").isEmpty()))
                    return rejected("invalid current Route");
                if ((stateOnly || recoveryUntil!=0 || (incense!=null && incense.birdAt>=0)) && cur!=null
                        && (!(cur.opt("started") instanceof Boolean)
                        || !(cur.opt("paused") instanceof Boolean) || !(cur.opt("reversed") instanceof Boolean)))
                    return rejected("incomplete current Route");
                if (!stateOnly) {
                    routes = parseRoutes(list);
                    rawSnapshot = json;
                    listAt = at;
                }
                JSONObject reward=root.optJSONObject("completion");
                rewardedId=reward==null?"":reward.optString("id","");
                rewardedSeq=reward==null?-1:reward.optInt("seq",-1);
                if (cur == null) { current = null; hasCurrent = false; }
                else {
                    current = new CurrentRoute(cur.optString("id", ""), cur.optBoolean("started"),
                        cur.optBoolean("paused"), cur.optBoolean("completedWalk"), cur.optBoolean("acquiredReward"),
                        cur.optBoolean("inRangeOfEnd"), Boolean.TRUE.equals(cur.opt("inRangeToResume")),
                        cur.optBoolean("isCompleting"), cur.optBoolean("reversed"));
                    hasCurrent = true;
                }
                currentAt = at;
                return true;
            } catch (JSONException malformed) { return rejected("invalid JSON"); }
        }
    }

    /** Native ack for a queued command; an error ends automation, a submit just means it was received. */
    void acceptAction(String json) {
        synchronized (lock) {
            try {
                JSONObject o = new JSONObject(json);
                int ackSeq = o.optInt("seq", -1);
                String st = o.optString("status", "");
                if(!"submitted".equals(st)&&!"error".equals(st))return;
                String head=pending.peek();
                if(head!=null&&new JSONObject(head).optInt("seq",-2)==ackSeq)pending.poll();
                // Discovery is advisory. Native still polls current state and the list on its own.
                if (running && ackSeq == outstandingSeq && "error".equals(st) && !"discover".equals(outstandingAction)) {
                    if (incense != null && "resume".equals(outstandingAction)) {
                        incense.resumeRejected = true;
                        status = "Route still paused. Tap Resume in the game to continue.";
                    } else halt("Game rejected " + outstandingAction + ": " + o.optString("reason","unknown error"));
                }
            } catch (JSONException ignored) { /* ignore unparsable acks */ }
        }
    }

    /** Native route-gift lifecycle updates from route_gift.cpp; lets completion wait for Mateo. */
    void acceptRouteGiftEvent(String json) {
        if (json == null || json.isEmpty()) return;
        synchronized (lock) {
            if (!running || (phase != Phase.TRAVERSE && phase != Phase.AWAIT_ELIGIBLE && phase != Phase.AWAIT_MATEO)) return;
            if (mateoDoneForRoute) return;
            try {
                JSONObject o = new JSONObject(json);
                String p = o.optString("phase", "");
                String enc = o.optString("encounter", "");
                if (!enc.isEmpty() && enc.equals(retiredMateoEncounterId)) return;
                if ("starting".equals(p) || "exchanging".equals(p)) {
                    if (!mateoActive) {
                        mateoActive = true;
                        mateoDeadline = monotonic.getAsLong() + MATEO_EXCHANGE_LIMIT_MS;
                    }
                    if (!enc.isEmpty() && mateoEncounterId.isEmpty()) mateoEncounterId = enc;
                    if (phase == Phase.AWAIT_MATEO) status = "Exchanging gifts with Mateo…";
                } else if ("pinned".equals(p) || "unpinned".equals(p)) {
                    if (!mateoActive) return;
                    if (!enc.isEmpty() && !mateoEncounterId.isEmpty() && !enc.equals(mateoEncounterId)) return;
                    if (phase == Phase.AWAIT_MATEO) {
                        status = "pinned".equals(p)
                            ? "Pinned Mateo's postcard; finishing exchange…"
                            : "Finishing Mateo's gift exchange…";
                    }
                } else if ("finished".equals(p) || "stopped".equals(p) || "error".equals(p) || "off".equals(p)) {
                    if (!mateoActive && phase != Phase.AWAIT_MATEO) return;
                    if (!enc.isEmpty() && !mateoEncounterId.isEmpty() && !enc.equals(mateoEncounterId)) return;
                    mateoActive = false;
                    mateoDoneForRoute = true;
                    if (!enc.isEmpty()) retiredMateoEncounterId = enc;
                    else if (!mateoEncounterId.isEmpty()) retiredMateoEncounterId = mateoEncounterId;
                }
            } catch (JSONException ignored) { /* ignore malformed native events */ }
        }
    }

    /** Use the incense clock as the limit. Only a confirmed reward can end a started Route. */
    IncenseWalk startIncense(long deadline, double heading) {
        synchronized (lock) {
            if (running || engine.walking || planning) throw new IllegalStateException("Stop your current walk or Route first.");
            if (fresh(currentAt) && hasCurrent && !current.acquiredReward)
                throw new IllegalStateException("Finish or cancel your current game Route first.");
            incense = new IncenseWalk(deadline, heading);
            engine.speed(10.5);
            running = true;
            completions = 0;
            visited.clear();
            beginIncenseSearch();
            return incense;
        }
    }

    private void beginIncenseSearch() {
        selectedId = null;
        selectedPoints = null;
        ownedToken = engine.routeGeneration();
        ownedTotal = 0;
        phase = Phase.INCENSE_SEARCH;
        checkedListAt = -1;
        pending.clear();
        queue("discover", null, null);
        discoverAt = monotonic.getAsLong();
        status = "Looking for a nearby Route…";
    }

    private void searchForIncenseRoute(long now, boolean mapReady) {
        if (fresh(currentAt) && hasCurrent && !current.acquiredReward) {
            halt("A game Route is already active. Finish or cancel it first.");
            return;
        }
        if (!mapReady) { status = "Waiting for the map…"; return; }
        if (ready && fresh(currentAt) && fresh(listAt) && listAt != checkedListAt) {
            checkedListAt = listAt;
            pending.clear();
            selectNext();
            if (phase != Phase.INCENSE_SEARCH) return;
        }
        if (now - discoverAt >= REDISCOVER_MS && pending.isEmpty()) {
            queue("discover", null, null);
            discoverAt = now;
        }
        // Cover ground during discovery, including when every nearby Route is on cooldown.
        if (!engine.walking) {
            double meters = engine.speedKmh * (incense.deadline - now) / 3600.0;
            if (!issueWalk(new double[][]{engine.headingTarget(incense.heading, meters)})) {
                halt("Could not start the heading walk.");
                return;
            }
        }
        status = "Following your heading while looking for a Route…";
    }

    private void completeIncense() {
        incense.completed = true;
        finish("Session complete");
    }

    /** Begin automation; refuses if support is not ready or a game Route is already active. */
    void start(int max) {
        synchronized (lock) {
            if (running) return;
            if (!ready) { status = "Route support is not ready yet."; return; }
            if(!fresh(currentAt)||!fresh(listAt)) { status="Waiting for a fresh Route list."; return; }
            if(engine.walking) { status="Stop the current walk first."; return; }
            if(engine.speedKmh<=0) { status="Choose a walking speed first."; return; }
            if (hasCurrent && !current.acquiredReward) {
                // Explicit Start can recover a completed walk that still needs its end/reward.
                if(current.started && current.completedWalk && !current.paused && !current.isCompleting) {
                    for(RouteInfo r:routes) if(r.id.equals(current.id)) {
                        maxCompletions=max<=0?DEFAULT_MAX_COMPLETIONS:Math.min(max,MAX_COMPLETIONS_CAP);
                        pending.clear();completions=0;visited.clear();running=true;selectedId=r.id;selectedReversed=current.reversed;
                        resetMateoState();
                        selectedPoints=current.reversed?reversed(r.points):copy(r.points);
                        if(!issueWalk(new double[][]{selectedPoints[selectedPoints.length-1]})){halt("Could not reach the Route endpoint.");return;}
                        phase=Phase.TRAVERSE;status="Returning to the completed Route's endpoint…";return;
                    }
                }
                status = "A game Route is already active. Finish or cancel it first."; return;
            }
            maxCompletions = max <= 0 ? DEFAULT_MAX_COMPLETIONS : Math.min(max, MAX_COMPLETIONS_CAP);
            pending.clear(); completions = 0; visited.clear(); running = true; selectedId = null; selectedPoints = null;
            status = "Selecting a route…";
            selectNext();
            // Just after a teleport the list may still be the previous place's: ask the game again.
            long now = monotonic.getAsLong();
            if (!running && planning && status.startsWith("No Route within") && now - discoverAt >= REDISCOVER_MS) {
                queue("discover", null, null); discoverAt = now;
            }
        }
    }

    void stop(String reason) { synchronized (lock) { halt(reason == null ? "Automation stopped." : reason); } }

    void tick(boolean hostAllowed) { tick(hostAllowed, true, false); }

    void tick(boolean hostAllowed, boolean mapReady, boolean birdPaused) {
        synchronized (lock) {
            if (!running) return;
            if (!hostAllowed) { halt("Automation stopped: host or hooks unavailable."); return; }
            // A different planned route taking over MotionEngine means a manual/other-route takeover.
            if (phase != Phase.IDLE && (ownedToken != 0 || incense != null) && engine.routeGeneration() != ownedToken) { halt("Stopped: movement was taken over."); return; }
            if (incense != null) {
                if (engine.speedKmh != 10.5) { halt("Stopped: speed changed."); return; }
                if (birdPaused) return;
                long now = monotonic.getAsLong();
                if (incense.waitingAfterBird(now, mapReady)) return;
                // Once a start has been requested it may already be accepted by the game.
                // Finish that Route, but never submit a new start after the incense expires.
                if (phase == Phase.INCENSE_SEARCH || phase == Phase.WALK_TO_START) {
                    if (now >= incense.deadline) { completeIncense(); return; }
                    if (phase == Phase.INCENSE_SEARCH) { searchForIncenseRoute(now, mapReady); return; }
                }
            }
            if (!ready) { halt("Route support became unavailable."); return; }
            if (!stateReady()) return;
            switch (phase) {
                case AWAIT_LIST:
                    if (timedOut()) halt("Stopped waiting for nearby Routes to refresh.");
                    else if (hasCurrent && !current.acquiredReward) halt("Stopped: a game Route is already active.");
                    else if (fresh(listAt)) {
                        pending.clear();
                        selectNext();
                    }
                    break;
                case WALK_TO_START: pumpWalkToStart(); break;
                case AWAIT_START: pumpAwaitStart(); break;
                case TRAVERSE: pumpTraverse(); break;
                case AWAIT_ELIGIBLE: pumpAwaitEligible(); break;
                case AWAIT_MATEO: pumpAwaitMateo(); break;
                case AWAIT_COMPLETE: pumpAwaitComplete(); break;
                default: break;
            }
        }
    }

    // --- phases -------------------------------------------------------------

    private void selectNext() {
        if (incense == null && completions >= maxCompletions) { finish("Done: " + completions + " route(s) completed."); return; }
        if (!fresh(listAt)) {
            ownedToken = engine.routeGeneration();
            phase = Phase.AWAIT_LIST;
            status = "Waiting for nearby Routes to refresh…";
            requestDeadline = monotonic.getAsLong() + RECOVERY_MS;
            queue("discover", null, null);
            return;
        }
        long now = wallClock.getAsLong();
        RouteInfo best = null; boolean bestReversed = false, tooFar = false; double bestDistance = Double.MAX_VALUE, bestWalk = 0, nearest = Double.MAX_VALUE;
        for (RouteInfo r : routes) {
            if (visited.contains(r.id)) continue;
            if (r.cooldownFinishMs > now) continue; // still cooling down
            double routeLength=Math.max(0,r.distanceMeters);
            double walk = distance(r.points[0]);
            nearest = Math.min(nearest, walk);
            if (walk > MAX_START_M) tooFar = true;
            else if (walk + routeLength < bestDistance) { best = r; bestReversed = false; bestDistance = walk + routeLength; bestWalk = walk; }
            if (r.reversible) {
                walk = distance(r.points[r.points.length - 1]);
                nearest = Math.min(nearest, walk);
                if (walk > MAX_START_M) tooFar = true;
                else if (walk + routeLength < bestDistance) { best = r; bestReversed = true; bestDistance = walk + routeLength; bestWalk = walk; }
            }
        }
        if (best == null && incense != null) return;
        if (best == null) { finish(tooFar ? String.format(java.util.Locale.US, "No Route within %d km (nearest %.0f km).", Math.round(MAX_START_M / 1000), nearest / 1000) : "No eligible routes available."); return; }
        resetMateoState();
        selectedId = best.id; selectedReversed = bestReversed;
        selectedPoints = bestReversed ? reversed(best.points) : copy(best.points);
        status = String.format(java.util.Locale.US, "Walking %.1f km to the start of %s…", bestWalk / 1000, label(best));
        if (!issueWalk(new double[][]{selectedPoints[0]})) { halt("Could not walk to the route start."); return; }
        phase = Phase.WALK_TO_START;
    }

    private void pumpWalkToStart() {
        if (hasCurrent && !current.acquiredReward) { halt("Stopped: a game Route is already active."); return; }
        switch (observeMovement()) {
            case WALKING: return;
            case LOST: halt("Stopped before reaching the route start."); return;
            case ARRIVED:
                queue("start", selectedId, selectedReversed);
                requestDeadline = monotonic.getAsLong() + REQUEST_TIMEOUT_MS;
                status = "Requesting the game to start the route…";
                phase = Phase.AWAIT_START;
        }
    }

    private void pumpAwaitStart() {
        CurrentRoute c = freshCurrent();
        if (c != null && selectedId.equals(c.id) && c.started) {
            if(c.paused){halt("Route is paused in game.");return;}
            pending.clear(); // The game confirmed start even if the command acknowledgement was lost.
            outstandingSeq=-1;
            if (!issueWalk(selectedPoints)) { halt("Could not begin the route walk."); return; }
            status = "Walking the route…";
            phase = Phase.TRAVERSE;
            return;
        }
        if (timedOut()) halt("The game did not confirm the route start in time.");
    }

    private void pumpTraverse() {
        CurrentRoute c = freshCurrent();
        if(c==null||!selectedId.equals(c.id)){halt("Stopped: active game Route changed.");return;}
        if (c.paused) { halt("Route paused. Finish or cancel it in game before restarting."); return; }
        if (c.started && c.completedWalk && c.inRangeOfEnd && !c.isCompleting) {
            if (!waitForMateo.getAsBoolean() || mateoDoneForRoute) { requestCompletion(); return; }
            if (mateoActive) { beginMateoWait(); return; }
            // Keep walking to the endpoint anchor so narrower Gym NPC range is reached before checking for Mateo.
        }
        switch (observeMovement()) {
            case WALKING: return;
            case LOST: halt("Stopped mid-route before the end."); return;
            case ARRIVED:
                if (c.started && c.completedWalk && c.inRangeOfEnd && !c.isCompleting) {
                    if (waitForMateo.getAsBoolean() && !mateoDoneForRoute) beginMateoWait();
                    else requestCompletion();
                    return;
                }
                status = "At the end — waiting for the game to allow completion…";
                requestDeadline = monotonic.getAsLong() + REQUEST_TIMEOUT_MS;
                phase = Phase.AWAIT_ELIGIBLE;
        }
    }

    private void pumpAwaitEligible() {
        CurrentRoute c = freshCurrent();
        boolean holdingForMateo = mateoActive && waitForMateo.getAsBoolean() && !mateoDoneForRoute && monotonic.getAsLong() < mateoDeadline;
        if (c == null || !selectedId.equals(c.id)) {
            if (holdingForMateo) { requestDeadline = monotonic.getAsLong() + REQUEST_TIMEOUT_MS; status = "Exchanging gifts with Mateo…"; return; }
            if (timedOut()) halt("Lost the active route before completion.");
            return;
        }
        if (c.paused) { halt("Route paused. Finish or cancel it in game before restarting."); return; }
        if (c.inRangeOfEnd && c.completedWalk && !c.isCompleting) {
            if (waitForMateo.getAsBoolean() && !mateoDoneForRoute) beginMateoWait();
            else requestCompletion();
            return;
        }
        if (holdingForMateo) {
            requestDeadline = monotonic.getAsLong() + REQUEST_TIMEOUT_MS;
            status = "Exchanging gifts with Mateo…";
            return;
        }
        if (timedOut()) halt("The route did not become eligible for completion in time.");
    }

    private void beginMateoWait() {
        engine.stop(); ownedToken = engine.routeGeneration(); ownedTotal = 0;
        phase = Phase.AWAIT_MATEO;
        if (mateoActive) {
            if (mateoDeadline == 0) mateoDeadline = monotonic.getAsLong() + MATEO_EXCHANGE_LIMIT_MS;
            status = "Exchanging gifts with Mateo…";
        } else {
            mateoDeadline = monotonic.getAsLong() + MATEO_DISCOVER_WAIT_MS;
            status = "Checking for Mateo before completing route…";
        }
    }

    private void pumpAwaitMateo() {
        CurrentRoute c = freshCurrent();
        if (c == null || !selectedId.equals(c.id)) { halt("Lost the active route while waiting for Mateo."); return; }
        if (c.acquiredReward) { completeConfirmedRoute(); return; }
        if (c.paused) { halt("Route paused. Finish or cancel it in game before restarting."); return; }
        if (waitForMateo.getAsBoolean() && !mateoDoneForRoute && monotonic.getAsLong() < mateoDeadline) return;
        mateoActive = false; mateoDoneForRoute = true;
        if (c.started && c.completedWalk && c.inRangeOfEnd && !c.isCompleting) {
            requestCompletion();
            return;
        }
        if (c.isCompleting) { halt("Route is already completing in game."); return; }
        status = "At the end — waiting for the game to allow completion…";
        requestDeadline = monotonic.getAsLong() + REQUEST_TIMEOUT_MS;
        phase = Phase.AWAIT_ELIGIBLE;
    }

    private void requestCompletion() {
        engine.stop(); ownedToken=engine.routeGeneration(); ownedTotal=0;
        queue("complete",selectedId,null);
        requestDeadline=monotonic.getAsLong()+REQUEST_TIMEOUT_MS;
        status="Requesting route completion…";phase=Phase.AWAIT_COMPLETE;
    }

    private void completeConfirmedRoute() {
        pending.clear();
        outstandingSeq=-1;
        completions++; visited.add(selectedId);
        RouteInfo rewardedRoute = routeById(selectedId);
        lastReward = rewardedRoute == null ? "Route" : label(rewardedRoute);
        pendingReward = "Route rewards received: " + lastReward;
        engine.stop(); ownedToken = 0; ownedTotal = 0;
        if (incense != null) {
            if (monotonic.getAsLong() >= incense.deadline) completeIncense();
            else beginIncenseSearch();
            return;
        }
        status = "Completed " + completions + " route(s). Selecting the next…";
        phase = Phase.IDLE;
        selectNext();
    }

    private void pumpAwaitComplete() {
        CurrentRoute c = freshCurrent();
        if ((c != null && selectedId.equals(c.id) && c.acquiredReward) ||
            (selectedId.equals(rewardedId) && rewardedSeq==outstandingSeq)) {
            completeConfirmedRoute();
            return;
        }
        if (timedOut()) halt("The game did not confirm the reward in time.");
    }

    // --- helpers ------------------------------------------------------------

    /** Issues a one-shot (never looping) planned walk and records the ownership token/length. */
    private boolean issueWalk(double[][] pts) {
        try { engine.walkRoute(pts, false); } catch (IllegalArgumentException invalid) { return false; }
        ownedToken = engine.routeGeneration(); ownedTotal = pts.length;
        return true;
    }

    private Move observeMovement() {
        if(engine.routeGeneration()!=ownedToken)return Move.LOST;
        MotionEngine.RouteProgress p = engine.routeProgress();
        if (ownedTotal > 0 && !p.active && p.total == ownedTotal && p.visited >= ownedTotal) return Move.ARRIVED;
        long token = engine.activeRouteToken();
        if (token != 0 && token == ownedToken) return Move.WALKING;
        return Move.LOST;
    }

    private boolean fresh(long at) {
        long age = monotonic.getAsLong()-at;
        return at>=0 && age>=0 && age<=SNAPSHOT_STALE_MS;
    }

    // Keep the lease alive so native keeps polling once a second. Only movement phases
    // may request discovery: never replace or replay a start/completion command.
    private boolean stateReady() {
        long now = monotonic.getAsLong();
        if (recoveryUntil!=0 && now>=recoveryUntil) {
            halt("Stopped: Route state did not refresh in time.");
            return false;
        }
        if (!fresh(currentAt)) {
            if (phase!=Phase.TRAVERSE && phase!=Phase.WALK_TO_START) {
                halt("Stopped: Route state is stale.");
                return false;
            }
            if (recoveryUntil==0) {
                engine.holdRoute(ownedToken,true);
                priorStatus=status;
                status="Waiting for Route state to refresh (last update "+((now-currentAt)/1000)+"s ago)…";
                recoveryUntil=now+RECOVERY_MS;
                if(pending.isEmpty()) queue("discover",null,null);
            }
            return false;
        }
        if (recoveryUntil!=0) {
            if (phase==Phase.TRAVERSE && (!hasCurrent || !selectedId.equals(current.id)
                    || !current.started || current.paused || current.acquiredReward || current.isCompleting
                    || current.reversed!=selectedReversed)) {
                halt("Stopped: the active Route changed or paused during refresh.");
                return false;
            }
            if (phase==Phase.WALK_TO_START && hasCurrent && !current.acquiredReward) {
                halt("Stopped: a game Route is already active.");
                return false;
            }
            if ("discover".equals(outstandingAction)) {
                pending.clear(); outstandingSeq=-1; outstandingAction="";
            }
            engine.holdRoute(ownedToken,false);
            recoveryUntil=0;
            status=priorStatus;
        }
        return true;
    }

    private CurrentRoute freshCurrent() {
        if (!hasCurrent || current == null) return null;
        if (!fresh(currentAt)) return null;
        return current;
    }

    private boolean timedOut() { return monotonic.getAsLong() >= requestDeadline; }

    private void finish(String message) { halt(message); }

    private void resetMateoState() {
        if (!mateoEncounterId.isEmpty()) retiredMateoEncounterId = mateoEncounterId;
        mateoActive = false; mateoDoneForRoute = false; mateoDeadline = 0; mateoEncounterId = "";
    }

    private void halt(String message) {
        recoveryUntil=0;
        if (incense != null) {
            incense.result = message;
            if (engine.speedKmh == 10.5 && (engine.routeGeneration() == ownedToken || incense.completed))
                engine.speed(incense.previousSpeed);
            incense = null;
        }
        // Release movement only if we still own it, so we never cancel a manual takeover.
        engine.stopRoute(ownedToken);
        ownedToken = 0; ownedTotal = 0; pending.clear(); outstandingSeq=-1; running = false; phase = Phase.IDLE; status = message;
        resetMateoState();
    }

    private void queue(String action, String id, Boolean reversed) {
        try {
            JSONObject o = new JSONObject();
            o.put("seq", ++seq); o.put("action", action);
            if (id != null) o.put("id", id);
            if (reversed != null) o.put("reversed", reversed.booleanValue());
            pending.add(o.toString());
            outstandingSeq = seq; outstandingAction = action;
        } catch (JSONException ignored) { /* fixed keys never throw */ }
    }

    private RouteInfo[] parseRoutes(JSONArray array) {
        if (array == null) return new RouteInfo[0];
        java.util.List<RouteInfo> out = new java.util.ArrayList<>();
        for (int i = 0; i < Math.min(100,array.length()); i++) {
            JSONObject r = array.optJSONObject(i);
            if (r == null) continue;
            String id = r.optString("id", "");
            if (id.isEmpty()||id.length()>128) continue;
            double[][] pts = parsePoints(r.optJSONArray("points"));
            if (pts == null) continue; // malformed or out-of-bounds geometry: skip this route
            double[] start=parseAnchor(r.optJSONArray("start")),end=parseAnchor(r.optJSONArray("end"));
            int extra=(start==null?0:1)+(end==null?0:1);
            if(pts.length+extra>MotionEngine.MAX_ROUTE_STOPS)continue;
            if(extra>0){double[][] anchored=new double[pts.length+extra][];int at=0;
                if(start!=null)anchored[at++]=start;for(double[] point:pts)anchored[at++]=point;if(end!=null)anchored[at]=end;pts=anchored;}
            out.add(new RouteInfo(id, r.optString("name", id), r.optBoolean("reversible"),
                r.optDouble("distanceMeters", 0), r.optLong("cooldownFinishMs", 0), pts));
        }
        return out.toArray(new RouteInfo[0]);
    }

    private static double[] parseAnchor(JSONArray a) {
        if(a==null||a.length()!=2)return null;
        double lat=a.optDouble(0,Double.NaN),lon=a.optDouble(1,Double.NaN);
        return Double.isFinite(lat)&&Double.isFinite(lon)&&Math.abs(lat)<=90&&Math.abs(lon)<=180?new double[]{lat,lon}:null;
    }

    /** Null means invalid: empty, over the engine bound, or any non-finite/out-of-range coordinate. */
    private double[][] parsePoints(JSONArray pts) {
        if (pts == null || pts.length() < 2 || pts.length() > MotionEngine.MAX_ROUTE_STOPS) return null;
        double[][] out = new double[pts.length()][2];
        for (int i = 0; i < pts.length(); i++) {
            JSONArray pair = pts.optJSONArray(i);
            if (pair == null || pair.length() < 2) return null;
            double lat = pair.optDouble(0, Double.NaN), lon = pair.optDouble(1, Double.NaN);
            if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) return null;
            out[i][0] = lat; out[i][1] = lon;
        }
        return out;
    }

    private double distance(double[] p) {
        double r = 6371008.8, dLat = Math.toRadians(p[0] - engine.latitude), dLon = Math.toRadians(p[1] - engine.longitude);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
            + Math.cos(Math.toRadians(engine.latitude)) * Math.cos(Math.toRadians(p[0])) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    private static double[][] copy(double[][] in) {
        double[][] out = new double[in.length][2];
        for (int i = 0; i < in.length; i++) { out[i][0] = in[i][0]; out[i][1] = in[i][1]; }
        return out;
    }
    private static double[][] reversed(double[][] in) {
        double[][] out = new double[in.length][2];
        for (int i = 0; i < in.length; i++) { out[i][0] = in[in.length - 1 - i][0]; out[i][1] = in[in.length - 1 - i][1]; }
        return out;
    }
    private static String label(RouteInfo r) { return r.name == null || r.name.isEmpty() ? r.id : r.name; }

    private RouteInfo routeById(String id) { for (RouteInfo r : routes) if (r.id.equals(id)) return r; return null; }

    /** Even sampling that always keeps the first and last point, so the preview still spans start→end. */
    private static JSONArray downsample(double[][] pts, int max) throws JSONException {
        JSONArray arr = new JSONArray();
        int n = pts.length;
        if (n <= max) { for (double[] p : pts) arr.put(pair(p)); return arr; }
        for (int i = 0; i < max; i++) arr.put(pair(pts[(int) Math.round((double) i * (n - 1) / (max - 1))]));
        return arr;
    }
    private static JSONArray pair(double[] p) throws JSONException { JSONArray a = new JSONArray(); a.put(p[0]); a.put(p[1]); return a; }
}
