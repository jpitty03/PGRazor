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

    private static final int[] PRIORITY = { ACT_RAID, ACT_ROCKET, ACT_MAX, ACT_GYM, ACT_ROUTES, ACT_WALK, 64 };

    private static final long IDLE_SWITCH_MS = 25_000L;
    private static final long BACKOFF_EMPTY_MS = 90_000L;
    private static final long BACKOFF_ERROR_MS = 300_000L;
    private static final long PREPARE_TIMEOUT_MS = 8_000L;

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pgrazor-spin-cd-gpx");
        t.setDaemon(true);
        return t;
    });

    private static final Object LOCK = new Object();

    private static boolean wasCoolingDown;
    private static long lastSessionSerial = -1L;
    private static String lastPrefKey = "";

    private static volatile int activeKind = NONE;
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

    private static final long[] backoffUntilMono = new long[65];

    private static volatile String loadingGpxId = "";
    private static volatile String loadedGpxId = "";
    private static volatile double[][] loadedGpxPoints;
    private static volatile String gpxLoadError = "";

    private SpinCooldownCoordinator() {}

    static volatile boolean paused, held, waiting;
    static volatile int cycle=1;
    static volatile int budgetId=1;
    static boolean catching(){
        return held && SpinCooldownController.preferences().catchOnTravel(
            activeKind,Control.engine.walking,held,paused,parking);
    }
    static int[] done=new int[7];
    private static int defendersPlaced;
    static String lastDone="";
    private static volatile boolean parking, parked;
    private static final java.util.HashSet<String> visited=new java.util.HashSet<>();
    static org.json.JSONObject checkpoint() throws org.json.JSONException {
        return new org.json.JSONObject().put("cycle",cycle).put("done",new org.json.JSONArray(done))
            .put("defendersPlaced",defendersPlaced).put("last",lastDone).put("parked",parked);
    }
    static void restore(org.json.JSONObject state) throws org.json.JSONException {
        defendersPlaced=state.optInt("defendersPlaced",0);
        cycle=state.getInt("cycle");lastDone=state.getString("last");parked=state.getBoolean("parked");
        for(int i=0;i<done.length;i++)done[i]=state.getJSONArray("done").getInt(i);
        lastPrefKey=SpinCooldownController.preferences().key();
    }
    static boolean atRest(){return waiting&&parked&&activeKind==NONE&&!paused;}
    static boolean busy(){return activeKind!=NONE||preparingNearbyWalk||preparingRoutes||otherAutomationRunning(NONE);}
    static void manual(int kind){
        if(activeKind==kind || (kind==32&&preparingNearbyWalk)||(kind==16&&preparingRoutes))pause();
    }
    static void pause(){
        paused=true;
        stopOwnedImmediate();
        activeKind=NONE; preparingRoutes=preparingNearbyWalk=false;
        savedRoute=null; ownWalkToken=0; parking=false;
    }
    static void resume(){paused=false; if(!Control.spinArmed())Control.setVgpEnabled(true);}
    static String currentAction(){
        String action=paused?"Paused":waiting&&activeKind==NONE?(parked?"Waiting at PokéStop":"Waiting for a spin"):activeSummary();
        if(!held&&!paused){
            action=Control.vgpStatus();
            if(Control.engine.walking){
                String motion=Control.engine.metersPerSecond()==0?"Walk paused":
                    BagCatchWalk.stalled()?"Waiting for movement":"Walking";
                action=motion+" · "+action;
            }
        }
        return action.isEmpty()?"Checking activity":action;
    }
    static String plannedAction(){
        if(paused)return "Paused";
        if(!held)return Control.autopilotOn()?"Autopilot":"—";
        SpinCooldownPreferences p=SpinCooldownController.preferences();
        int[] projected=done.clone();
        int kind=activeKind;
        if(kind>0 && kind<=64)projected[Integer.numberOfTrailingZeros(kind)]++;
        int next=p.next(projected,cycle,backoffUntilMono,android.os.SystemClock.elapsedRealtime());
        if(next>0)return kindLabel(next);
        return next==SpinCooldownPreferences.REPEAT?"Repeat sequence":"Wait for a spin";
    }
    static String progress(){
        return currentAction()+(held?" · Cycle "+cycle:"")+
            (lastDone.isEmpty()?"":"\nCompleted · "+lastDone);
    }
    private static boolean success(int kind){
        switch(kind){
            case ACT_RAID:return AutoRaid.unitDone();
            case ACT_GYM:return AutoGym.unitDone();
            case ACT_MAX:return AutoMax.unitDone();
            case ACT_ROCKET:return AutoRocket.unitDone();
            case ACT_ROUTES:return Control.gameRoutesStatus().startsWith("Done:");
            case ACT_WALK:return !Control.engine.walking;
            case 64:return GiftBatchSettings.status().startsWith("Done:");
            default:return false;
        }
    }
    static void tick(boolean manualJoystick) {
        boolean armed=Control.spinArmed();
        boolean cooling=SpinCooldownController.tick(armed);
        SpinCooldownPreferences prefs=SpinCooldownController.preferences();
        long nowMono=SystemClock.elapsedRealtime();
        if(!armed||!prefs.enabled){
            if(held||paused||activeKind!=NONE||preparingRoutes||preparingNearbyWalk)reset();
            return;
        }
        if(paused)return;
        if(manualJoystick&&held){pause();return;}
        if(!prefs.key().equals(lastPrefKey)){
            clearBackoffsLocked();lastPrefKey=prefs.key(); parked=false;
        }
        if(activeKind==ACT_WALK&&ownWalkToken!=0&&Control.engine.routeGeneration()!=ownWalkToken){
            pause();return;
        }
        if(activeKind!=NONE){
            int kind=activeKind;
            if(isActivityRunning(kind)){
                if(parking&&!cooling){stopOwnedImmediate();activeKind=NONE;parking=false;return;}
                if(kind!=64&&kind!=ACT_WALK&&kind!=ACT_ROUTES)monitorActive(prefs,nowMono);
                return;
            }
            if(kind==ACT_GYM)defendersPlaced+=AutoGym.placedThisRun();
            if(parking){parked=success(kind);parking=false;}
            else if(!stoppingOwned&&success(kind)){
                int i=Integer.numberOfTrailingZeros(kind);
                lastDone=kindLabel(kind)+" "+(++done[i])+"/"+prefs.limits[i];
            }else setBackoffLocked(kind,nowMono+BACKOFF_EMPTY_MS);
            activeKind=NONE;ownWalkToken=0;existingUserWalk=stoppingOwned=false;
            return; // Re-evaluate with fresh stats before dispatching another unit.
        }
        if(!cooling){
            if(SpinCooldownController.isSpinHeld())return;
            held=waiting=parked=false;
            if(preparingRoutes)Control.setGameRoutesPlanning(false);
            preparingRoutes=preparingNearbyWalk=parking=false;
            handleCooldownEnded();
            return;
        }
        if(!held){
            BagCatchWalk.stopOwned();
            held=true;budgetId++;
            if(!otherAutomationRunning(NONE))snapshotAndClearWalkIfNeeded();
        }
        wasCoolingDown=true;
        if(!Control.foregroundActive()||otherAutomationRunning(NONE)||MultiAccount.running())return;
        if(Control.engine.walking){pause();return;}
        if(preparingRoutes){stepPrepareRoutes(prefs,nowMono);return;}
        if(preparingNearbyWalk){stepPrepareNearbyWalk(prefs,nowMono);return;}
        int next=prefs.next(done,cycle,backoffUntilMono,nowMono);
        if(next>0){
            waiting=parking=false;
            startCandidate(next,prefs,nowMono);
            return;
        }
        if(next==SpinCooldownPreferences.REPEAT){
            cycle++;budgetId++;visited.clear();defendersPlaced=0;java.util.Arrays.fill(done,0);return;
        }
        waiting=true;
        if(!parked&&!Control.engine.walking&&nowMono>=backoffUntilMono[ACT_WALK]){
            parking=true;
            Control.leaseMapPoi();
            preparingNearbyWalk=true;prepareNearbyAtMono=nowMono;
        }
    }
    static void rebindWalk(long previous,long current){
        BagCatchWalk.rebind(previous,current);
        synchronized(LOCK){if(activeKind==ACT_WALK&&ownWalkToken==previous)ownWalkToken=current;}
    }

    static void reset() {
        held=paused=waiting=parking=parked=false;cycle=1;lastDone="";
        visited.clear();defendersPlaced=0;java.util.Arrays.fill(done,0);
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
        held=paused=waiting=parking=parked=false;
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
                case 64:return GiftBatchSettings.status();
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
        String status = currentActivityStatus(activeKind);
        boolean activeProgress = isActiveBattleOrTravelStatus(status);
        synchronized (LOCK) {
            if ((activeProgress && !isInitialScanStatus(status)) || !status.equals(lastObservedStatus)) {
                if (activeProgress || !isInitialScanStatus(status)) {
                    lastProgressMono = nowMono;
                }
                lastObservedStatus = status;
            }
        }
        if (nowMono - lastProgressMono >= IDLE_SWITCH_MS && isInitialScanStatus(status) && (hasAlternativeReady(prefs, nowMono, activeKind)||!SpinCooldownController.isCoolingDown())) {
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
            if(kind==64)GiftBatchSettings.start(GiftBatchSettings.fullBagDefault(),GiftBatchSettings.pinPostcardsDefault());
            else if (kind == ACT_RAID) { AutoRaidPreferences p=AutoRaid.preferences(); p.maxRaids=1; AutoRaid.start(p,false); }
            else if (kind == ACT_ROCKET) { AutoRocketPreferences p=AutoRocket.preferences(); p.maxBattles=1; AutoRocket.start(p,false); }
            else if (kind == ACT_MAX) { AutoMaxPreferences p=AutoMax.preferences(); p.maxBattles=1; AutoMax.start(p,false); }
            else if (kind == ACT_GYM) {
                AutoGymPreferences p=AutoGym.preferences();
                int index=Integer.numberOfTrailingZeros(ACT_GYM);
                synchronized(LOCK){
                    p.maxGyms=1;
                    p.priorWins=done[index];
                    p.priorPlacements=defendersPlaced;
                    p.cycleLimit=prefs.limits[index];
                }
                AutoGym.start(p,false);
            }
            synchronized (LOCK) {
                activeKind = kind;
                stoppingOwned = false;
                activeStartedMono = nowMono;
                lastProgressMono = nowMono;
                lastObservedStatus = currentActivityStatus(kind);
                lastDetail = "";
            }
        } catch (IllegalStateException | IllegalArgumentException unavailable) {
            Control.event("spin-cooldown", kindLabel(kind) + " skipped: " + unavailable.getMessage());
            synchronized (LOCK) {
                setBackoffLocked(kind, nowMono + BACKOFF_ERROR_MS);
                lastDetail = unavailable.getMessage();
            }
        }
    }

    private static void stepPrepareRoutes(SpinCooldownPreferences prefs, long nowMono) {
        if ((prefs.travelActivityMask() & ACT_ROUTES) == 0 || !Control.spinArmed()) {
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
            Control.startGameRoutes(1);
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
        if ((!parking && (prefs.travelActivityMask() & ACT_WALK) == 0) || !Control.spinArmed()) {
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
        double[][] parsed = AutoWalkDialog.parse(snapshot,parking);
        if (parsed == null || parsed.length == 0) {
            synchronized (LOCK) {
                setBackoffLocked(ACT_WALK, nowMono + BACKOFF_EMPTY_MS);
                lastDetail = "No nearby locations loaded";
            }
            return;
        }
        try {
            int count=parking?1:Math.min(AutoWalkPlanner.MAX_STOPS,SpinCooldownController.preferences().limits[5]);
            AutoWalkPlanner.Plan plan = AutoWalkPlanner.plan(Control.engine.latitude, Control.engine.longitude, parsed, count);
            if (plan.empty()) {
                synchronized (LOCK) {
                    setBackoffLocked(ACT_WALK, nowMono + BACKOFF_EMPTY_MS);
                    lastDetail = "No valid nearby POIs";
                }
                return;
            }
            snapshotSavedRouteLocked();
            double[] point=plan.route[0];
            if(!parking){
                point=null;
                for(double[] pt:plan.route){
                    if(visited.contains(java.util.Arrays.toString(pt)))continue;
                    if(Math.abs(pt[0]-Control.engine.latitude)+Math.abs(pt[1]-Control.engine.longitude)<0.000001)continue;
                    point=pt;break;
                }
                if(point==null){
                    // The loaded route is exhausted for this cycle, including in All mode.
                    synchronized(LOCK){done[5]=SpinCooldownController.preferences().limits[5];}
                    return;
                }
                visited.add(java.util.Arrays.toString(point));
            }
            Control.startAutoWalk(new double[][]{point},false);
            long tok = Control.engine.activeRouteToken();
            if (tok == 0L){
                if(parking){parked=true;parking=false;}
                else setBackoffLocked(ACT_WALK,nowMono+BACKOFF_EMPTY_MS);
                return;
            }
            synchronized (LOCK) {
                activeKind = ACT_WALK;
                ownWalkToken = tok;
                activeWalkLabel = parking?"Approaching PokéStop":"Walking to POI "+(done[5]+1);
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
                Control.startAutoWalk(loadedGpxPoints, false);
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
        if(kind==64)GiftBatchSettings.stop();
        else if (kind == ACT_RAID) AutoRaid.stop();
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
        if(kind==64)GiftBatchSettings.stop();
        else if (kind == ACT_RAID) AutoRaid.stop();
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
            case 64:return GiftBatchSettings.running();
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

    static String kindLabel(int kind) {
        switch (kind) {
            case 64:return "Send & Open Gifts";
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
