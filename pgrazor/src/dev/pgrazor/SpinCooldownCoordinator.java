package dev.pgrazor;

import android.app.Application;
import android.os.SystemClock;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Coordinates alternative activities (Auto-Raid, Auto Rocket, Auto Max, Auto Gym, In-game Routes,
 * and Auto-walk) while {@link SpinCooldownController} holds PokéStop spinning on cooldown.
 *
 * <p>Preserves any user-started planned Auto-walk route across the cooldown window when no external
 * manual takeover occurs, avoids blocking on battle automations that find no nearby targets when
 * another cooldown activity is enabled, and cleanly yields to user-started automations.</p>
 */
public final class SpinCooldownCoordinator {
    private static final int NONE = 0;
    private static final int ACT_RAID = SpinCooldownPreferences.ACT_RAID;
    private static final int ACT_ROCKET = SpinCooldownPreferences.ACT_ROCKET;
    private static final int ACT_MAX = SpinCooldownPreferences.ACT_MAX;
    private static final int ACT_GYM = SpinCooldownPreferences.ACT_GYM;
    private static final int ACT_ROUTES = SpinCooldownPreferences.ACT_ROUTES;
    private static final int ACT_WALK = SpinCooldownPreferences.ACT_WALK;

    private static final int[] PRIORITY = { ACT_RAID, ACT_ROCKET, ACT_MAX, ACT_GYM, ACT_ROUTES, ACT_WALK };

    private static final long IDLE_SWITCH_MS = 25_000L;
    private static final long BACKOFF_EMPTY_MS = 90_000L;
    private static final long BACKOFF_ERROR_MS = 300_000L;
    private static final long MIN_WALK_SLICE_MS = 30_000L;
    private static final long PREPARE_TIMEOUT_MS = 8_000L;
    private static final int NEARBY_WALK_STOPS = 50;

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pgrazor-spin-cd-gpx");
        t.setDaemon(true);
        return t;
    });

    private static final Object LOCK = new Object();

    private static boolean wasCoolingDown;
    private static long lastSessionSerial = -1L;
    private static String lastPrefKey = "";

    private static int activeKind = NONE;
    private static boolean stoppingOwned;
    private static long activeStartedMono;
    private static long lastProgressMono;
    private static String lastObservedStatus = "";
    private static String lastDetail = "";

    private static boolean preparingRoutes;
    private static long prepareRoutesAtMono;
    private static boolean preparingNearbyWalk;
    private static long prepareNearbyAtMono;

    private static long ownWalkToken;
    private static boolean existingUserWalk;
    private static String activeWalkLabel = "";
    private static boolean userTookOverMovement;
    private static MotionEngine.RouteSnapshot savedRoute;
    private static boolean pendingRestoreRoute;

    private static final long[] backoffUntilMono = new long[64];

    private static volatile String loadingGpxId = "";
    private static volatile String loadedGpxId = "";
    private static volatile double[][] loadedGpxPoints;
    private static volatile String gpxLoadError = "";

    private SpinCooldownCoordinator() {}

    static void tick(boolean manualJoystick) {
        boolean vgpOn = Control.vgpEnabled();
        boolean cooling = SpinCooldownController.tick(vgpOn);
        SpinCooldownPreferences prefs = SpinCooldownController.preferences();
        long serial = SpinCooldownController.sessionSerial();
        long nowMono = SystemClock.elapsedRealtime();

        if (!vgpOn || !prefs.enabled) {
            handleInactive(vgpOn && Control.foregroundActive());
            return;
        }

        String prefKey = prefs.key();
        if (!prefKey.equals(lastPrefKey) || serial != lastSessionSerial) {
            synchronized (LOCK) {
                if (!prefKey.equals(lastPrefKey)) {
                    clearBackoffsLocked();
                    gpxLoadError = "";
                    lastPrefKey = prefKey;
                }
                if (serial != lastSessionSerial) {
                    lastSessionSerial = serial;
                    clearBackoffsLocked();
                    userTookOverMovement = false;
                }
            }
        }

        if (!cooling) {
            handleCooldownEnded();
            return;
        }

        synchronized (LOCK) {
            wasCoolingDown = true;
            pendingRestoreRoute = false;
            if (manualJoystick) {
                if (activeKind == ACT_WALK) {
                    userTookOverMovement = true;
                    activeKind = NONE;
                    ownWalkToken = 0L;
                    lastDetail = "Manual movement took over";
                }
                savedRoute = null;
            }
            if (activeKind == ACT_WALK && !existingUserWalk && ownWalkToken != 0L && Control.engine.activeRouteToken() != ownWalkToken) {
                // Route ended (e.g. non-looping finish or user replaced movement).
                if (Control.engine.walking || manualJoystick) {
                    userTookOverMovement = true;
                    savedRoute = null;
                }
                ownWalkToken = 0L;
                activeKind = NONE;
            }
        }

        if (prefs.travelActivityMask() == 0) {
            stopOwnedIfNeeded(false);
            maybeRestoreSavedRoute();
            return;
        }

        if (stoppingOwned) {
            if (!anyOwnedRunning()) {
                synchronized (LOCK) {
                    stoppingOwned = false;
                    activeKind = NONE;
                }
            } else {
                return;
            }
        }

        if (activeKind != NONE) {
            monitorActive(prefs, nowMono);
            return;
        }

        if (preparingRoutes) {
            stepPrepareRoutes(prefs, nowMono);
            return;
        }
        if (preparingNearbyWalk) {
            stepPrepareNearbyWalk(prefs, nowMono);
            return;
        }

        if (!Control.foregroundActive() || otherAutomationRunning(NONE)) {
            return;
        }

        int next = pickCandidate(prefs, nowMono);
        if (next == NONE) return;
        startCandidate(next, prefs, nowMono);
    }

    static void reset() {
        stopOwnedImmediate();
        synchronized (LOCK) {
            wasCoolingDown = false;
            lastSessionSerial = -1L;
            activeKind = NONE;
            stoppingOwned = false;
            activeStartedMono = 0L;
            lastProgressMono = 0L;
            lastObservedStatus = "";
            lastDetail = "";
            preparingRoutes = false;
            preparingNearbyWalk = false;
            ownWalkToken = 0L;
            existingUserWalk = false;
            activeWalkLabel = "";
            userTookOverMovement = false;
            savedRoute = null;
            pendingRestoreRoute = false;
            clearBackoffsLocked();
        }
        Control.setGameRoutesPlanning(false);
    }

    static void stopForVgpDisable() {
        synchronized (LOCK) {
            wasCoolingDown = false;
            savedRoute = null;
            pendingRestoreRoute = false;
            userTookOverMovement = false;
        }
        stopOwnedIfNeeded(false);
    }

    static boolean isFinishingBattle() {
        int kind;
        boolean stopping;
        synchronized (LOCK) {
            stopping = stoppingOwned;
            kind = activeKind;
        }
        return stopping && kind != NONE && kind != ACT_WALK && kind != ACT_ROUTES && isActivityRunning(kind);
    }

    static String activeSummary() {
        synchronized (LOCK) {
            if (!wasCoolingDown && activeKind == NONE && !preparingRoutes && !preparingNearbyWalk) return "";
            if (stoppingOwned) return "Stopping " + kindLabel(activeKind);
            if (preparingRoutes) return "Checking nearby Routes";
            if (preparingNearbyWalk) return "Loading nearby POIs";
            switch (activeKind) {
                case ACT_RAID: return "Auto-Raid: " + AutoRaid.status();
                case ACT_ROCKET: return "Auto Rocket: " + AutoRocket.status();
                case ACT_MAX: return "Auto Max: " + AutoMax.status();
                case ACT_GYM: return "Auto Gym: " + AutoGym.status();
                case ACT_ROUTES: return "Routes: " + Control.gameRoutesStatus();
                case ACT_WALK: return activeWalkLabel.isEmpty() ? "Auto-walk" : activeWalkLabel;
                default: return lastDetail;
            }
        }
    }

    private static void handleInactive(boolean canRestore) {
        boolean needStartStop;
        synchronized (LOCK) {
            needStartStop = !stoppingOwned && (activeKind != NONE || preparingRoutes || preparingNearbyWalk);
            wasCoolingDown = false;
            if (!canRestore) {
                savedRoute = null;
                pendingRestoreRoute = false;
            } else if (savedRoute != null) {
                pendingRestoreRoute = true;
            }
        }
        if (needStartStop) {
            stopOwned(true);
        }
        if (stoppingOwned && !anyOwnedRunning()) {
            synchronized (LOCK) {
                stoppingOwned = false;
                activeKind = NONE;
            }
        }
        if (canRestore && !anyOwnedRunning()) {
            maybeRestoreSavedRoute();
        }
    }

    private static void handleCooldownEnded() {
        boolean justEnded;
        synchronized (LOCK) {
            justEnded = wasCoolingDown;
            wasCoolingDown = false;
            if (justEnded && savedRoute != null && !userTookOverMovement) {
                pendingRestoreRoute = true;
            }
        }
        stopOwnedIfNeeded(false);
        if (!anyOwnedRunning()) {
            maybeRestoreSavedRoute();
        }
    }

    private static void monitorActive(SpinCooldownPreferences prefs, long nowMono) {
        if ((prefs.travelActivityMask() & activeKind) == 0) {
            stopOwned(true);
            return;
        }
        if (activeKind == ACT_WALK) {
            // Periodically retry higher-priority battle/route activities when a backoff expires.
            if (nowMono - activeStartedMono >= MIN_WALK_SLICE_MS && hasHigherPriorityReady(prefs, nowMono)) {
                stopOwned(true);
                return;
            }
            if (existingUserWalk) {
                if (!Control.engine.walking) {
                    synchronized (LOCK) {
                        existingUserWalk = false;
                        activeKind = NONE;
                    }
                }
                return;
            }
            if (ownWalkToken == 0L || Control.engine.activeRouteToken() != ownWalkToken) {
                synchronized (LOCK) {
                    ownWalkToken = 0L;
                    activeKind = NONE;
                }
            }
            return;
        }

        if (!isActivityRunning(activeKind)) {
            long delay = BACKOFF_EMPTY_MS;
            String err = currentActivityStatus(activeKind);
            String lower = err.toLowerCase(Locale.US);
            if (lower.contains("error") || lower.contains("stopped") || lower.contains("refused") || lower.contains("enable ") || lower.contains("choose a walking speed")) {
                delay = BACKOFF_ERROR_MS;
            }
            synchronized (LOCK) {
                setBackoffLocked(activeKind, nowMono + delay);
                lastDetail = kindLabel(activeKind) + " idle";
                activeKind = NONE;
            }
            return;
        }

        if (activeKind == ACT_ROUTES) {
            // Let GameRoutesController handle its own rediscovery / completions.
            return;
        }

        String status = currentActivityStatus(activeKind);
        boolean activeProgress = isActiveBattleOrTravelStatus(status);
        synchronized (LOCK) {
            if (activeProgress || !status.equals(lastObservedStatus)) {
                if (activeProgress || !isInitialScanStatus(status)) {
                    lastProgressMono = nowMono;
                }
                lastObservedStatus = status;
            }
        }
        if (nowMono - lastProgressMono >= IDLE_SWITCH_MS && hasAlternativeReady(prefs, nowMono, activeKind)) {
            Control.event("spin-cooldown", kindLabel(activeKind) + " idle with no targets; switching cooldown activity");
            synchronized (LOCK) { setBackoffLocked(activeKind, nowMono + BACKOFF_EMPTY_MS); }
            stopOwned(false);
        }
    }

    private static void startCandidate(int kind, SpinCooldownPreferences prefs, long nowMono) {
        if (kind == ACT_ROUTES) {
            if (!Control.gameRoutesReady()) {
                synchronized (LOCK) { setBackoffLocked(ACT_ROUTES, nowMono + BACKOFF_EMPTY_MS); }
                return;
            }
            String snap = Control.gameRoutesSnapshot();
            if (snap == null || snap.isEmpty()) {
                if (Control.automationPlanning()) return;
                synchronized (LOCK) {
                    preparingRoutes = true;
                    prepareRoutesAtMono = nowMono;
                }
                Control.setGameRoutesPlanning(true);
                return;
            }
            launchGameRoutes(nowMono);
            return;
        }

        if (kind == ACT_WALK) {
            // Preserve any active Autowalk route ("autowalk as usual") when no higher battle activity needs movement.
            if (Control.engine.walking) {
                synchronized (LOCK) {
                    activeKind = ACT_WALK;
                    ownWalkToken = 0L;
                    existingUserWalk = true;
                    activeWalkLabel = "Auto-walk (continuing active walk)";
                    activeStartedMono = nowMono;
                    lastProgressMono = nowMono;
                    lastDetail = "";
                }
                return;
            }
            if (prefs.autoWalkMode == SpinCooldownPreferences.WALK_GPX && !prefs.autoWalkRouteId.isEmpty()) {
                launchGpxWalk(prefs, nowMono);
                return;
            }
            Control.leaseMapPoi();
            String snap = Control.mapPoiSnapshot();
            if (snap == null || snap.isEmpty()) {
                synchronized (LOCK) {
                    preparingNearbyWalk = true;
                    prepareNearbyAtMono = nowMono;
                }
                return;
            }
            launchNearbyWalk(snap, nowMono);
            return;
        }

        if (!Control.desiredEnabled() || !Control.automationReady()) return;

        snapshotAndClearWalkIfNeeded();
        try {
            if (kind == ACT_RAID) AutoRaid.start(AutoRaid.preferences());
            else if (kind == ACT_ROCKET) AutoRocket.start(AutoRocket.preferences());
            else if (kind == ACT_MAX) AutoMax.start(AutoMax.preferences());
            else if (kind == ACT_GYM) AutoGym.start(AutoGym.preferences());
            synchronized (LOCK) {
                activeKind = kind;
                stoppingOwned = false;
                activeStartedMono = nowMono;
                lastProgressMono = nowMono;
                lastObservedStatus = currentActivityStatus(kind);
                lastDetail = "";
            }
        } catch (IllegalStateException unavailable) {
            Control.event("spin-cooldown", kindLabel(kind) + " skipped: " + unavailable.getMessage());
            synchronized (LOCK) {
                setBackoffLocked(kind, nowMono + BACKOFF_ERROR_MS);
                lastDetail = unavailable.getMessage();
            }
        }
    }

    private static void stepPrepareRoutes(SpinCooldownPreferences prefs, long nowMono) {
        if ((prefs.travelActivityMask() & ACT_ROUTES) == 0 || !Control.vgpEnabled()) {
            synchronized (LOCK) { preparingRoutes = false; }
            Control.setGameRoutesPlanning(false);
            return;
        }
        String snap = Control.gameRoutesSnapshot();
        if (snap != null && !snap.isEmpty()) {
            synchronized (LOCK) { preparingRoutes = false; }
            Control.setGameRoutesPlanning(false);
            launchGameRoutes(nowMono);
            return;
        }
        if (nowMono - prepareRoutesAtMono >= PREPARE_TIMEOUT_MS) {
            synchronized (LOCK) {
                preparingRoutes = false;
                setBackoffLocked(ACT_ROUTES, nowMono + BACKOFF_EMPTY_MS);
                lastDetail = "No Route list returned";
            }
            Control.setGameRoutesPlanning(false);
        }
    }

    private static void launchGameRoutes(long nowMono) {
        snapshotAndClearWalkIfNeeded();
        try {
            Control.startGameRoutes(GameRoutesController.MAX_COMPLETIONS_CAP);
        } catch (IllegalArgumentException unavailable) {
            synchronized (LOCK) {
                setBackoffLocked(ACT_ROUTES, nowMono + BACKOFF_EMPTY_MS);
                lastDetail = unavailable.getMessage();
            }
            return;
        }
        if (Control.gameRoutesRunning()) {
            synchronized (LOCK) {
                activeKind = ACT_ROUTES;
                stoppingOwned = false;
                activeStartedMono = nowMono;
                lastProgressMono = nowMono;
                lastObservedStatus = Control.gameRoutesStatus();
                lastDetail = "";
            }
        } else {
            String reason = Control.gameRoutesStatus();
            synchronized (LOCK) {
                setBackoffLocked(ACT_ROUTES, nowMono + BACKOFF_EMPTY_MS);
                lastDetail = reason;
            }
        }
    }

    private static void stepPrepareNearbyWalk(SpinCooldownPreferences prefs, long nowMono) {
        if ((prefs.travelActivityMask() & ACT_WALK) == 0 || !Control.vgpEnabled()) {
            synchronized (LOCK) { preparingNearbyWalk = false; }
            return;
        }
        Control.leaseMapPoi();
        String snap = Control.mapPoiSnapshot();
        if (snap != null && !snap.isEmpty()) {
            synchronized (LOCK) { preparingNearbyWalk = false; }
            launchNearbyWalk(snap, nowMono);
            return;
        }
        if (nowMono - prepareNearbyAtMono >= PREPARE_TIMEOUT_MS) {
            synchronized (LOCK) {
                preparingNearbyWalk = false;
                setBackoffLocked(ACT_WALK, nowMono + BACKOFF_EMPTY_MS);
                lastDetail = "Waiting for nearby locations";
            }
        }
    }

    private static void launchNearbyWalk(String snapshot, long nowMono) {
        double[][] parsed = AutoWalkDialog.parse(snapshot);
        if (parsed == null || parsed.length == 0) {
            synchronized (LOCK) {
                setBackoffLocked(ACT_WALK, nowMono + BACKOFF_EMPTY_MS);
                lastDetail = "No nearby locations loaded";
            }
            return;
        }
        try {
            AutoWalkPlanner.Plan plan = AutoWalkPlanner.plan(Control.engine.latitude, Control.engine.longitude, parsed, NEARBY_WALK_STOPS);
            if (plan.empty()) {
                synchronized (LOCK) {
                    setBackoffLocked(ACT_WALK, nowMono + BACKOFF_EMPTY_MS);
                    lastDetail = "No valid nearby POIs";
                }
                return;
            }
            snapshotSavedRouteLocked();
            Control.walkRoute(plan.route, true);
            long tok = Control.engine.activeRouteToken();
            if (tok == 0L) return;
            synchronized (LOCK) {
                activeKind = ACT_WALK;
                ownWalkToken = tok;
                activeWalkLabel = "Auto-walk (Nearby " + plan.selected() + " POIs)";
                activeStartedMono = nowMono;
                lastProgressMono = nowMono;
                lastDetail = "";
            }
        } catch (IllegalArgumentException unavailable) {
            synchronized (LOCK) {
                setBackoffLocked(ACT_WALK, nowMono + BACKOFF_ERROR_MS);
                lastDetail = unavailable.getMessage();
            }
        }
    }

    private static void launchGpxWalk(SpinCooldownPreferences prefs, long nowMono) {
        final String id = prefs.autoWalkRouteId;
        if (!gpxLoadError.isEmpty() && id.equals(loadedGpxId)) {
            synchronized (LOCK) {
                setBackoffLocked(ACT_WALK, nowMono + BACKOFF_ERROR_MS);
                lastDetail = gpxLoadError;
            }
            return;
        }
        if (id.equals(loadedGpxId) && loadedGpxPoints != null && loadedGpxPoints.length > 0) {
            try {
                snapshotSavedRouteLocked();
                Control.walkRoute(loadedGpxPoints, true);
                long tok = Control.engine.activeRouteToken();
                if (tok == 0L) return;
                synchronized (LOCK) {
                    activeKind = ACT_WALK;
                    ownWalkToken = tok;
                    String label = prefs.autoWalkRouteName.isEmpty() ? "GPX route" : prefs.autoWalkRouteName;
                    activeWalkLabel = "Auto-walk (" + label + ")";
                    activeStartedMono = nowMono;
                    lastProgressMono = nowMono;
                    lastDetail = "";
                }
            } catch (IllegalArgumentException unavailable) {
                synchronized (LOCK) {
                    setBackoffLocked(ACT_WALK, nowMono + BACKOFF_ERROR_MS);
                    lastDetail = unavailable.getMessage();
                }
            }
            return;
        }

        if (!id.equals(loadingGpxId)) {
            loadingGpxId = id;
            final Application app = Control.application();
            if (app == null) {
                synchronized (LOCK) { setBackoffLocked(ACT_WALK, nowMono + BACKOFF_ERROR_MS); }
                loadingGpxId = "";
                return;
            }
            IO_EXECUTOR.execute(() -> {
                try {
                    GpxRoute route = new GpxStore(app).load(id);
                    double[][] pts = route.points();
                    loadedGpxPoints = pts;
                    gpxLoadError = "";
                    loadedGpxId = id;
                } catch (Exception e) {
                    loadedGpxPoints = null;
                    gpxLoadError = e.getMessage() == null ? "Saved GPX route missing" : e.getMessage();
                    loadedGpxId = id;
                    Control.event("spin-cooldown", "Could not load cooldown GPX route: " + gpxLoadError);
                } finally {
                    if (id.equals(loadingGpxId)) loadingGpxId = "";
                }
            });
        }
    }

    private static void snapshotAndClearWalkIfNeeded() {
        snapshotSavedRouteLocked();
        if (Control.engine.walking) {
            synchronized (LOCK) { ownWalkToken = 0L; }
            Control.engine.stop();
        }
    }

    private static void snapshotSavedRouteLocked() {
        synchronized (LOCK) {
            if (userTookOverMovement) return;
            long tok = Control.engine.activeRouteToken();
            if (tok != 0L && tok != ownWalkToken && savedRoute == null) {
                savedRoute = Control.engine.routeSnapshot();
            }
        }
    }

    private static void maybeRestoreSavedRoute() {
        MotionEngine.RouteSnapshot toRestore;
        synchronized (LOCK) {
            if (!pendingRestoreRoute || savedRoute == null || userTookOverMovement || !Control.foregroundActive()) {
                pendingRestoreRoute = false;
                return;
            }
            if (Control.engine.walking || Control.gameRoutesRunning() || otherAutomationRunning(NONE)) return;
            toRestore = savedRoute;
            savedRoute = null;
            pendingRestoreRoute = false;
        }
        double[][] pts = toRestore.points;
        if (pts == null || pts.length == 0) return;
        double[][] ordered;
        int visited = Math.max(0, toRestore.visited);
        if (visited == 0 || visited >= pts.length) {
            ordered = pts;
        } else if (toRestore.looping) {
            ordered = new double[pts.length][];
            int idx = 0;
            for (int i = visited; i < pts.length; i++) ordered[idx++] = pts[i];
            for (int i = 0; i < visited; i++) ordered[idx++] = pts[i];
        } else {
            ordered = new double[pts.length - visited][];
            for (int i = visited; i < pts.length; i++) ordered[i - visited] = pts[i];
        }
        try {
            Control.walkRoute(ordered, toRestore.looping);
            Control.event("spin-cooldown", "Resumed previous Auto-walk route");
        } catch (IllegalArgumentException ignored) {}
    }

    private static void stopOwnedIfNeeded(boolean immediateWalkStop) {
        boolean need;
        synchronized (LOCK) {
            need = activeKind != NONE || preparingRoutes || preparingNearbyWalk;
        }
        if (need) stopOwned(immediateWalkStop);
    }

    private static void stopOwned(boolean immediateWalkStop) {
        int kind;
        long walkTok;
        boolean wasPrepRoutes;
        boolean keepUserWalk;
        synchronized (LOCK) {
            kind = activeKind;
            walkTok = ownWalkToken;
            keepUserWalk = existingUserWalk;
            wasPrepRoutes = preparingRoutes;
            preparingRoutes = false;
            preparingNearbyWalk = false;
            activeWalkLabel = "";
            if (kind == ACT_WALK || kind == NONE) {
                activeKind = NONE;
                ownWalkToken = 0L;
                existingUserWalk = false;
                stoppingOwned = false;
            } else {
                stoppingOwned = true;
            }
        }
        if (wasPrepRoutes) Control.setGameRoutesPlanning(false);
        if (kind == ACT_RAID) AutoRaid.stop();
        else if (kind == ACT_ROCKET) AutoRocket.stop();
        else if (kind == ACT_MAX) AutoMax.stop();
        else if (kind == ACT_GYM) AutoGym.stop();
        else if (kind == ACT_ROUTES) Control.stopGameRoutes();
        else if (kind == ACT_WALK && !keepUserWalk && walkTok != 0L) Control.engine.stopRoute(walkTok);
        if (kind != ACT_WALK && !isActivityRunning(kind)) {
            synchronized (LOCK) {
                stoppingOwned = false;
                activeKind = NONE;
            }
        }
    }

    private static void stopOwnedImmediate() {
        int kind;
        long walkTok;
        boolean wasPrepRoutes;
        boolean keepUserWalk;
        synchronized (LOCK) {
            kind = activeKind;
            walkTok = ownWalkToken;
            keepUserWalk = existingUserWalk;
            wasPrepRoutes = preparingRoutes;
        }
        if (wasPrepRoutes) Control.setGameRoutesPlanning(false);
        if (kind == ACT_RAID) AutoRaid.stop();
        else if (kind == ACT_ROCKET) AutoRocket.stop();
        else if (kind == ACT_MAX) AutoMax.stop();
        else if (kind == ACT_GYM) AutoGym.stop();
        else if (kind == ACT_ROUTES) Control.stopGameRoutes();
        else if (kind == ACT_WALK && !keepUserWalk && walkTok != 0L) Control.engine.stopRoute(walkTok);
    }

    private static boolean anyOwnedRunning() {
        int kind;
        synchronized (LOCK) {
            if (!stoppingOwned && activeKind == NONE) return false;
            kind = activeKind;
        }
        return isActivityRunning(kind);
    }

    private static boolean isActivityRunning(int kind) {
        switch (kind) {
            case ACT_RAID: return AutoRaid.running();
            case ACT_ROCKET: return AutoRocket.running();
            case ACT_MAX: return AutoMax.running();
            case ACT_GYM: return AutoGym.running();
            case ACT_ROUTES: return Control.gameRoutesRunning();
            case ACT_WALK: return existingUserWalk ? Control.engine.walking : (ownWalkToken != 0L && Control.engine.activeRouteToken() == ownWalkToken);
            default: return false;
        }
    }

    private static String currentActivityStatus(int kind) {
        switch (kind) {
            case ACT_RAID: return AutoRaid.status();
            case ACT_ROCKET: return AutoRocket.status();
            case ACT_MAX: return AutoMax.status();
            case ACT_GYM: return AutoGym.status();
            case ACT_ROUTES: return Control.gameRoutesStatus();
            case ACT_WALK: return activeWalkLabel;
            default: return "";
        }
    }

    private static boolean isActiveBattleOrTravelStatus(String status) {
        if (status == null) return false;
        String s = status.toLowerCase(Locale.US);
        return s.contains("walking") || s.contains("teleport") || s.contains("approach")
            || s.contains("opening") || s.contains("lobby") || s.contains("join")
            || s.contains("challenge") || s.contains("party") || s.contains("battle")
            || s.contains("catching") || s.contains("deploy") || s.contains("feed")
            || s.contains("leaving") || s.contains("summary");
    }

    private static boolean isInitialScanStatus(String status) {
        if (status == null) return true;
        String s = status.toLowerCase(Locale.US);
        return s.contains("looking for") || s.contains("checking") || s.contains("scanning")
            || s.contains("0 matching") || s.contains("no ");
    }

    private static boolean otherAutomationRunning(int exceptKind) {
        if (EzDailies.running() || StampRally.running() || OneShotAutomation.enabled()
                || GiftBatchSettings.running() || Friends.running() || Trade.running()
                || BatchEvolutionSettings.enabled() || ShundoSniper.active()
                || GymAutomationSettings.running()) {
            return true;
        }
        if (exceptKind != ACT_RAID && AutoRaid.running()) return true;
        if (exceptKind != ACT_ROCKET && AutoRocket.running()) return true;
        if (exceptKind != ACT_MAX && AutoMax.running()) return true;
        if (exceptKind != ACT_GYM && AutoGym.running()) return true;
        if (exceptKind != ACT_ROUTES && Control.gameRoutesRunning()) return true;
        return false;
    }

    private static int pickCandidate(SpinCooldownPreferences prefs, long nowMono) {
        int mask = prefs.travelActivityMask();
        synchronized (LOCK) {
            for (int kind : PRIORITY) {
                if ((mask & kind) == 0) continue;
                if (nowMono < backoffUntilMono[kind]) continue;
                return kind;
            }
        }
        return NONE;
    }

    private static boolean hasHigherPriorityReady(SpinCooldownPreferences prefs, long nowMono) {
        int mask = prefs.travelActivityMask();
        synchronized (LOCK) {
            for (int kind : PRIORITY) {
                if (kind == ACT_WALK) return false;
                if ((mask & kind) != 0 && nowMono >= backoffUntilMono[kind]) return true;
            }
        }
        return false;
    }

    private static boolean hasAlternativeReady(SpinCooldownPreferences prefs, long nowMono, int current) {
        int mask = prefs.travelActivityMask();
        synchronized (LOCK) {
            for (int kind : PRIORITY) {
                if (kind == current) continue;
                if ((mask & kind) != 0 && nowMono >= backoffUntilMono[kind]) return true;
            }
        }
        return false;
    }

    private static void setBackoffLocked(int kind, long untilMono) {
        if (kind >= 0 && kind < backoffUntilMono.length) backoffUntilMono[kind] = untilMono;
    }

    private static void clearBackoffsLocked() {
        for (int i = 0; i < backoffUntilMono.length; i++) backoffUntilMono[i] = 0L;
    }

    private static String kindLabel(int kind) {
        switch (kind) {
            case ACT_RAID: return "Auto-Raid";
            case ACT_ROCKET: return "Auto Rocket";
            case ACT_MAX: return "Auto Max";
            case ACT_GYM: return "Auto Gym";
            case ACT_ROUTES: return "In-game Routes";
            case ACT_WALK: return "Auto-walk";
            default: return "Cooldown activity";
        }
    }
}
