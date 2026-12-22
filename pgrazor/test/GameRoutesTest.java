package dev.pgrazor;

import org.json.JSONObject;

/**
 * Source-grounded tests for {@link GameRoutesController}: the full select→walk→start→traverse→
 * complete lifecycle, reversed-route selection, cooldown filtering, malformed-snapshot resilience,
 * no duplicate completion, manual-takeover cancellation, stale/timed-out async requests, lost host
 * lease and refusal to start over an existing active game Route. Runs as pure Java (injected clocks
 * and MotionEngine) with Android's real org.json parser; no device, network or Android runtime.
 */
public final class GameRoutesTest {
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }

    // Alpha is reversible with its reverse start at the engine origin (0,0); Bravo sits far away.
    private static String snap(String current) {
        String routes = "\"routes\":[" +
            "{\"id\":\"A\",\"name\":\"Alpha\",\"reversible\":true,\"cooldownFinishMs\":0,\"points\":[[0.01,0.0],[0.0,0.0]]}," +
            "{\"id\":\"B\",\"reversible\":false,\"cooldownFinishMs\":0,\"points\":[[0.02,0.0],[0.03,0.0]]}]";
        return "{" + routes + (current == null ? ",\"current\":null" : "," + current) + "}";
    }
    private static final String STARTED = "\"current\":{\"id\":\"A\",\"started\":true}";
    private static final String ELIGIBLE = "\"current\":{\"id\":\"A\",\"started\":true,\"completedWalk\":true,\"inRangeOfEnd\":true}";
    private static final String REWARD = "\"current\":{\"id\":\"A\",\"acquiredReward\":true}";

    private static void stepUntilIdle(MotionEngine e) {
        for (int i = 0; i < 500_000 && e.routeProgress().active; i++) e.step(0.25);
    }
    private static JSONObject lastCommand(GameRoutesController c) throws Exception {
        String last = "", next;
        while (!(next = c.command()).isEmpty()) { last = next; c.acceptAction("{\"seq\":"+new JSONObject(next).getInt("seq")+",\"status\":\"submitted\"}"); }
        return last.isEmpty() ? null : new JSONObject(last);
    }

    public static void main(String[] args) throws Exception {
        happyPathReversedAndNoDuplicate();
        malformedSnapshotKept();
        cooldownBlocksSelection();
        farRoutesNotPicked();
        listAskedAgainAtStart();
        manualTakeoverCancels();
        cameraInvalidationPreservesArrival();
        lostHostLeaseStops();
        refusesOverActiveRoute();
        asyncTimeoutStops();
        mateoDiscoveryTimeoutAndExchangeLifecycle();
        mateoEarlyEligibilityWaitsForEndpointAndMultiRouteReset();
        mateoFailureAndInterruptConditions();
        System.out.println("PASS: game-routes lifecycle, reversal, cooldown, malformed, takeover, host, active, timeout, mateo");
    }

    /** Full lifecycle with a reversed selection, one bounded completion and no double counting. */
    private static void cameraInvalidationPreservesArrival() throws Exception {
        MotionEngine engine = new MotionEngine();
        engine.position(0, 0);
        GameRoutesController c = new GameRoutesController(engine, () -> 0L, () -> 0L);
        c.setReady(true); c.acceptSnapshot(snap(null)); c.start(1);
        long arrivedToken = engine.routeGeneration();
        check(!engine.walking && engine.routeProgress().visited == 1, "Start waypoint already reached");
        engine.stopManualMotion();
        c.tick(true);
        JSONObject command = lastCommand(c);
        check(c.running() && command != null && "start".equals(command.optString("action")), "Camera invalidation at arrival permits start");
        for (int i = 0; i < 3; i++) { engine.stopManualMotion(); c.tick(true); }
        check(c.running() && engine.routeGeneration() == arrivedToken, "Camera invalidation while waiting preserves route ownership");
        c.acceptSnapshot(snap(STARTED)); c.tick(true);
        check(c.running() && engine.walking, "Server confirmation begins traversal");
        long walkingToken = engine.routeGeneration(); engine.stopManualMotion(); c.tick(true);
        check(c.running() && engine.walking && engine.routeGeneration() == walkingToken, "Camera invalidation preserves active traversal");
        engine.stop(); c.tick(true);
        check(!c.running(), "Explicit stop still revokes route ownership");
    }

    /** Full lifecycle with a reversed selection, one bounded completion and no double counting. */
    private static void happyPathReversedAndNoDuplicate() throws Exception {
        long[] clock = {0, 0};
        MotionEngine engine = new MotionEngine();
        engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1]);
        c.setReady(true);
        check(c.acceptSnapshot(snap(null)), "Snapshot accepted");

        c.start(1);
        check(c.running(), "Automation running after start");

        // WALK_TO_START: Alpha's reverse start (0,0) is coincident, so arrival is immediate.
        c.tick(true);
        JSONObject startCmd = lastCommand(c);
        check(startCmd != null && "start".equals(startCmd.optString("action")), "Start requested");
        check("A".equals(startCmd.optString("id")) && startCmd.optBoolean("reversed"), "Reversed Alpha selected");
        check(startCmd.optInt("seq") == 1, "First command seq is 1");

        // Game confirms the session; controller begins walking the ordered geometry once.
        check(c.acceptSnapshot(snap(STARTED)), "Started snapshot accepted");
        c.tick(true);
        check(engine.routeProgress().active, "Walking the route after start confirmation");
        stepUntilIdle(engine);

        // Endpoint arrival alone is not success; completion is requested only once eligible.
        c.tick(true);
        check(lastCommand(c) == null, "No completion before eligibility");
        check(c.acceptSnapshot(snap(ELIGIBLE)), "Eligible snapshot accepted");
        c.tick(true);
        JSONObject doneCmd = lastCommand(c);
        check(doneCmd != null && "complete".equals(doneCmd.optString("action")), "Completion requested when eligible");

        check(c.takeRewardNotice().isEmpty(), "No reward notice before server confirmation");
        // Reward confirmation counts the completion; max=1 then finishes.
        check(c.acceptSnapshot(snap(REWARD)), "Reward snapshot accepted");
        c.tick(true);
        check(!c.running(), "Stopped after the bounded completion");
        check(c.status().contains("Done"), "Done status after completion");

        check(c.takeRewardNotice().startsWith("Route rewards received:"), "Confirmed reward has a notice");
        check(c.takeRewardNotice().isEmpty(), "Reward notice consumed once");
        check(!c.lastReward().isEmpty(), "Last reward retained for details");
        // A repeated reward snapshot must not re-trigger or double count.
        String finished = c.status();
        c.acceptSnapshot(snap(REWARD)); c.tick(true);
        check(!c.running() && c.status().equals(finished), "No duplicate completion after finish");
        check(c.takeRewardNotice().isEmpty(), "Repeated snapshot does not notify again");
    }

    private static void malformedSnapshotKept() {
        long[] clock = {0, 0};
        GameRoutesController c = new GameRoutesController(new MotionEngine(), () -> clock[0], () -> clock[1]);
        check(c.acceptSnapshot(snap(null)), "Valid snapshot accepted");
        String good = c.snapshot();
        check(!c.acceptSnapshot("{not valid json"), "Malformed snapshot rejected");
        check(c.snapshot().equals(good), "Previous snapshot retained after malformed input");
    }

    private static void cooldownBlocksSelection() {
        long[] clock = {0, 10_000}; // wall clock = 10s
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1]);
        c.setReady(true);
        String cooling = "\"routes\":[" +
            "{\"id\":\"A\",\"reversible\":true,\"cooldownFinishMs\":999999,\"points\":[[0.0,0.0],[0.01,0.0]]}]";
        c.acceptSnapshot("{" + cooling + ",\"current\":null}");
        c.start(3);
        check(!c.running(), "No eligible route while on cooldown");
        check(c.status().contains("No eligible"), "Reports no eligible routes");
    }

    /** A list still holding the previous place's Routes (after a teleport) is not walked to. */
    private static void farRoutesNotPicked() throws Exception {
        long[] clock = {0, 10_000};
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1]);
        c.setReady(true);
        // About 4.4 km and 5.6 km away (0.04 and 0.05 degrees of latitude).
        c.acceptSnapshot("{\"routes\":[{\"id\":\"F\",\"reversible\":true,\"cooldownFinishMs\":0,\"points\":[[0.04,0.0],[0.05,0.0]]}],\"current\":null}");
        c.start(1);
        check(!c.running() && c.status().contains("No Route within 3 km (nearest 4 km)"), "Far Routes are not picked: " + c.status());
        c.setPlanning(true); while (!c.command().isEmpty()) c.acceptAction("{\"seq\":" + new org.json.JSONObject(c.command()).optInt("seq") + ",\"status\":\"submitted\"}");
        c.start(1); check(c.command().isEmpty(), "No repeat request right away");
        clock[0] += GameRoutesController.REDISCOVER_MS;
        c.start(1); check(c.command().contains("\"discover\""), "Asks for nearby Routes again while none is near");
        while (!c.command().isEmpty()) c.acceptAction("{\"seq\":" + new org.json.JSONObject(c.command()).optInt("seq") + ",\"status\":\"submitted\"}");
        // The game empties the list while it loads the new place: that asks again too.
        clock[0] += GameRoutesController.REDISCOVER_MS;
        c.acceptSnapshot("{\"routes\":[],\"current\":null}");
        c.start(1); check(!c.running() && c.command().contains("\"discover\""), "Asks again while the list is empty: " + c.status());
        while (!c.command().isEmpty()) c.acceptAction("{\"seq\":" + new org.json.JSONObject(c.command()).optInt("seq") + ",\"status\":\"submitted\"}");
        // The fresh list arrives; a near Route is picked even though the far one would be shorter overall.
        c.acceptSnapshot("{\"routes\":[{\"id\":\"F\",\"reversible\":true,\"cooldownFinishMs\":0,\"points\":[[0.04,0.0],[0.0401,0.0]]}," +
            "{\"id\":\"N\",\"reversible\":false,\"distanceMeters\":5000,\"cooldownFinishMs\":0,\"points\":[[0.001,0.0],[0.02,0.0]]}],\"current\":null}");
        c.start(1);
        check(c.running() && c.status().startsWith("Walking 0.1 km to the start of"), "Near Route picked once listed: " + c.status());
        check(c.startAhead(200) == null && Math.abs(c.startAhead(100)[0] - 0.001) < 1e-9, "Start ahead only when far");
        // The screen text counts down while the logged step stays the same.
        String step = c.status(), first = c.liveStatus();
        check(first.startsWith("111 m (about 1 min) to the start of"), "Live distance: " + first);
        engine.step(1);engine.step(1);
        check(c.status().equals(step) && !c.liveStatus().equals(first) && c.liveStatus().contains(" to the start of"), "Live distance counts down: " + c.liveStatus());
        c.stop("Stopped"); check(c.liveStatus().equals("Stopped"), "A stopped run shows its reason: " + c.liveStatus());
        check(c.startAhead(0) == null, "No start ahead once stopped");
    }

    private static void acknowledge(GameRoutesController c, String status, String reason) throws Exception {
        c.acceptAction("{\"seq\":" + new JSONObject(c.command()).optInt("seq") + ",\"status\":\"" + status + "\",\"reason\":\"" + reason + "\"}");
    }
    private static String action(GameRoutesController c) throws Exception { return c.command().isEmpty() ? "" : new JSONObject(c.command()).optString("action"); }
    /** After a long walk the game refused the start, "route-not-discovered". */
    private static void listAskedAgainAtStart() throws Exception {
        long[] clock = {0, 10_000};
        String near = "{\"id\":\"N\",\"distanceMeters\":500,\"cooldownFinishMs\":0,\"points\":[[0.001,0.0],[0.004,0.0]]}",
            other = "{\"id\":\"O\",\"distanceMeters\":500,\"cooldownFinishMs\":0,\"points\":[[0.002,0.0],[0.005,0.0]]}";
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1]);
        c.setReady(true); c.acceptSnapshot("{\"routes\":[" + near + "],\"current\":null}"); c.start(1);
        stepUntilIdle(engine); clock[0] += 15_000;
        c.tick(true); check(action(c).equals("discover"), "A long walk asks for the list again: " + c.status());
        acknowledge(c, "submitted", "");
        c.acceptSnapshot("{\"routes\":[" + near + "],\"current\":null}"); c.tick(true);
        check(c.command().isEmpty(), "The list may still be the old one right after asking");
        clock[0] += GameRoutesController.LIST_SETTLE_MS; c.acceptSnapshot("{\"routes\":[" + near + "],\"current\":null}"); c.tick(true);
        check(action(c).equals("start"), "Starts once the fresh list has the Route");
        // The game refuses it anyway: ask again; the Route is gone, so another one is walked to.
        acknowledge(c, "error", "route-not-discovered"); check(c.running() && action(c).equals("discover"), "A refused start asks again");
        acknowledge(c, "submitted", "");
        clock[0] += GameRoutesController.LIST_WAIT_MS; c.acceptSnapshot("{\"routes\":[" + other + "],\"current\":null}"); c.tick(true);
        check(c.running() && c.status().contains("start of O"), "Takes another Route: " + c.status());
        stepUntilIdle(engine); c.tick(true); check(action(c).equals("start"), "A short walk starts at once");
        // Refused every time: it ends with a reason instead of asking for ever.
        for (int i = 0; i < 4 && c.running(); i++) {
            acknowledge(c, "error", "route-not-discovered"); if (!c.running()) break;
            acknowledge(c, "submitted", ""); clock[0] += GameRoutesController.LIST_SETTLE_MS;
            c.acceptSnapshot("{\"routes\":[" + other + "],\"current\":null}"); c.tick(true);
        }
        check(!c.running() && c.status().contains("does not offer"), "Ends with a reason: " + c.status());
    }

    /** Manual joystick input replaces the engine route; automation must cancel, not forge progress. */
    private static void manualTakeoverCancels() {
        long[] clock = {0, 0};
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1]);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true);                 // -> AWAIT_START
        c.acceptSnapshot(snap(STARTED)); c.tick(true); // -> TRAVERSE
        check(engine.routeProgress().active, "Traversing before takeover");
        engine.input(1, 0);                        // user grabs the joystick
        c.tick(true);
        check(!c.running(), "Automation cancelled on manual takeover");
        check(c.status().toLowerCase().contains("stopped") || c.status().toLowerCase().contains("took over"),
            "Takeover reported in status");
    }

    private static void lostHostLeaseStops() {
        long[] clock = {0, 0};
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1]);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1);
        c.tick(false);
        check(!c.running(), "Automation stops when the host lease is lost");
        check(c.status().toLowerCase().contains("host"), "Host-unavailable status");
    }

    private static void refusesOverActiveRoute() {
        long[] clock = {0, 0};
        GameRoutesController c = new GameRoutesController(new MotionEngine(), () -> clock[0], () -> clock[1]);
        c.setReady(true);
        c.acceptSnapshot(snap(STARTED)); // a game Route is already active
        c.start(2);
        check(!c.running(), "Does not start over an active game Route");
        check(c.status().toLowerCase().contains("finish") || c.status().toLowerCase().contains("cancel"),
            "Asks the user to finish or cancel first");
    }

    /** An async start request that the game never confirms times out without a blind retry. */
    private static void asyncTimeoutStops() throws Exception {
        long[] clock = {0, 0};
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1]);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true);                 // -> AWAIT_START, start requested
        lastCommand(c);
        clock[0] += GameRoutesController.REQUEST_TIMEOUT_MS + 1;
        c.acceptSnapshot(snap(null)); // native heartbeat continues, but start was never confirmed
        c.tick(true);
        check(!c.running(), "Stops after the start request times out");
        check(lastCommand(c) == null, "No blind retry command after timeout");
    }

    /** Mateo discovery timeout, active exchange + pin/unpin hold, sticky terminal, and pre-arrival finish. */
    private static void mateoDiscoveryTimeoutAndExchangeLifecycle() throws Exception {
        // 1. No Mateo spawns: waits MATEO_DISCOVER_WAIT_MS, then completes once.
        long[] clock = {1_000, 1_000};
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true);
        stepUntilIdle(engine);
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        check(lastCommand(c) == null && c.status().contains("Mateo"), "Holds completion to check for Mateo");
        clock[0] += GameRoutesController.MATEO_DISCOVER_WAIT_MS - 1;
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        check(lastCommand(c) == null, "Still waiting before Mateo discovery deadline");
        clock[0] += 1;
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        JSONObject cmd = lastCommand(c);
        check(cmd != null && "complete".equals(cmd.optString("action")), "Completes once after Mateo discovery wait expires");
        c.acceptSnapshot(snap(REWARD)); c.tick(true);
        check(!c.running() && c.status().contains("Done"), "Finishes after reward");

        // 2. Active exchange + pin/unpin holds past discovery wait, fixed deadline, sticky terminal.
        clock[0] = 1_000;
        engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true);
        stepUntilIdle(engine);
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true); // enters AWAIT_MATEO
        c.acceptRouteGiftEvent("{\"phase\":\"starting\",\"seq\":1,\"encounter\":\"enc-1\",\"message\":\"Starting\"}");
        clock[0] += GameRoutesController.MATEO_DISCOVER_WAIT_MS + 5_000;
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        check(lastCommand(c) == null && c.status().contains("Exchanging"), "Holds completion while Mateo exchange is active");
        c.acceptRouteGiftEvent("{\"phase\":\"pinned\",\"seq\":2,\"encounter\":\"enc-1\",\"message\":\"Pinned\"}");
        c.acceptRouteGiftEvent("{\"phase\":\"unpinned\",\"seq\":3,\"encounter\":\"enc-1\",\"message\":\"Unpinned\"}");
        clock[0] += 5_000;
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        check(lastCommand(c) == null, "Still holds after pin/unpin until finished");
        c.acceptRouteGiftEvent("{\"phase\":\"finished\",\"seq\":4,\"encounter\":\"enc-1\",\"message\":\"Done\"}");
        // Late postcard event after finished must not reopen exchange.
        c.acceptRouteGiftEvent("{\"phase\":\"pinned\",\"seq\":5,\"encounter\":\"enc-1\",\"message\":\"Late\"}");
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        cmd = lastCommand(c);
        check(cmd != null && "complete".equals(cmd.optString("action")), "Completes immediately once Mateo finishes");
        c.acceptSnapshot(snap(REWARD)); c.tick(true);
        check(!c.running(), "Completed cleanly");

        // 3. Exchange completes during TRAVERSE before arrival -> completes immediately on arrival.
        clock[0] = 1_000;
        engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true);
        c.acceptRouteGiftEvent("{\"phase\":\"starting\",\"seq\":10,\"encounter\":\"enc-pre\"}");
        c.acceptRouteGiftEvent("{\"phase\":\"finished\",\"seq\":11,\"encounter\":\"enc-pre\"}");
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        cmd = lastCommand(c);
        check(cmd != null && "complete".equals(cmd.optString("action")), "Skips extra wait when Mateo already finished");

        // 4. Mateo active during AWAIT_ELIGIBLE does not time out eligibility while Mateo runs.
        clock[0] = 1_000;
        engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true);
        c.acceptRouteGiftEvent("{\"phase\":\"starting\",\"seq\":12,\"encounter\":\"enc-elig\"}");
        stepUntilIdle(engine);
        c.acceptSnapshot(snap(STARTED)); c.tick(true); // ARRIVED, not yet eligible -> AWAIT_ELIGIBLE
        clock[0] += GameRoutesController.REQUEST_TIMEOUT_MS + 10_000;
        c.acceptSnapshot(snap(STARTED)); c.tick(true);
        check(c.running() && lastCommand(c) == null && c.status().contains("Mateo"),
            "AWAIT_ELIGIBLE holds past request timeout while Mateo is active");
        c.acceptRouteGiftEvent("{\"phase\":\"finished\",\"seq\":13,\"encounter\":\"enc-elig\"}");
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        cmd = lastCommand(c);
        check(cmd != null && "complete".equals(cmd.optString("action")),
            "Completes immediately once Mateo finishes and route is eligible");

        // 5. Stuck Mateo exchange expires cleanly at MATEO_EXCHANGE_LIMIT_MS and completes route.
        clock[0] = 1_000;
        engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true);
        stepUntilIdle(engine);
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        c.acceptRouteGiftEvent("{\"phase\":\"starting\",\"seq\":14,\"encounter\":\"enc-stuck\"}");
        clock[0] += GameRoutesController.MATEO_EXCHANGE_LIMIT_MS - 1;
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        check(lastCommand(c) == null, "Still holds just before MATEO_EXCHANGE_LIMIT_MS");
        clock[0] += 1;
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        cmd = lastCommand(c);
        check(cmd != null && "complete".equals(cmd.optString("action")),
            "Completes deterministically when MATEO_EXCHANGE_LIMIT_MS expires");
    }

    /** Early eligibility during TRAVERSE finishes walking to endpoint for Gym NPC range; Route 2 ignores Route 1 stale events. */
    private static void mateoEarlyEligibilityWaitsForEndpointAndMultiRouteReset() throws Exception {
        long[] clock = {1_000, 1_000};
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(2); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true);
        // Eligible mid-walk: with Mateo wait enabled, keep walking to the endpoint anchor first.
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        check(engine.walking && lastCommand(c) == null, "Walks to endpoint before Mateo discovery window");
        stepUntilIdle(engine);
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true); // ARRIVED -> AWAIT_MATEO
        c.acceptRouteGiftEvent("{\"phase\":\"starting\",\"seq\":20,\"encounter\":\"enc-r1\"}");
        c.acceptRouteGiftEvent("{\"phase\":\"finished\",\"seq\":21,\"encounter\":\"enc-r1\"}");
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        JSONObject cmd = lastCommand(c);
        check(cmd != null && "complete".equals(cmd.optString("action")), "Route 1 completes after Mateo");
        c.acceptSnapshot(snap(REWARD)); c.tick(true);
        check(c.running(), "Proceeds to Route 2");
        stepUntilIdle(engine);
        c.tick(true); lastCommand(c); // start Route B
        String bStarted = "\"current\":{\"id\":\"B\",\"started\":true}";
        String bEligible = "\"current\":{\"id\":\"B\",\"started\":true,\"completedWalk\":true,\"inRangeOfEnd\":true}";
        c.acceptSnapshot(snap(bStarted)); c.tick(true);
        stepUntilIdle(engine);
        c.acceptSnapshot(snap(bEligible)); c.tick(true); // Route 2 enters AWAIT_MATEO
        // Stale finished event from Route 1's encounter must be ignored on Route 2.
        c.acceptRouteGiftEvent("{\"phase\":\"finished\",\"seq\":22,\"encounter\":\"enc-r1\"}");
        c.acceptSnapshot(snap(bEligible)); c.tick(true);
        check(lastCommand(c) == null, "Route 2 ignores stale encounter event from Route 1");
    }

    /** Manual takeover, pause, disappearance, host loss, and external completion during AWAIT_MATEO. */
    private static void mateoFailureAndInterruptConditions() throws Exception {
        // Manual takeover during AWAIT_MATEO cancels cleanly.
        long[] clock = {1_000, 1_000};
        MotionEngine engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        GameRoutesController c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true); stepUntilIdle(engine);
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        engine.input(1, 0); c.tick(true);
        check(!c.running(), "Manual takeover cancels during AWAIT_MATEO");

        // Route pause during AWAIT_MATEO halts.
        engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true); stepUntilIdle(engine);
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        c.acceptSnapshot(snap("\"current\":{\"id\":\"A\",\"started\":true,\"paused\":true,\"completedWalk\":true,\"inRangeOfEnd\":true}"));
        c.tick(true);
        check(!c.running() && c.status().contains("paused"), "Paused route halts during AWAIT_MATEO");

        // External completion (acquiredReward) during AWAIT_MATEO counts without issuing duplicate complete.
        engine = new MotionEngine(); engine.position(0, 0); engine.speed(30);
        c = new GameRoutesController(engine, () -> clock[0], () -> clock[1], () -> true);
        c.setReady(true); c.acceptSnapshot(snap(null));
        c.start(1); c.tick(true); lastCommand(c);
        c.acceptSnapshot(snap(STARTED)); c.tick(true); stepUntilIdle(engine);
        c.acceptSnapshot(snap(ELIGIBLE)); c.tick(true);
        c.acceptSnapshot(snap(REWARD)); c.tick(true);
        check(!c.running() && lastCommand(c) == null && c.status().contains("Done"), "External completion handled without duplicate command");
    }
}
