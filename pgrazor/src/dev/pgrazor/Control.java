package dev.pgrazor;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.util.Log;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Module interface shared by the standalone preview and an instrumented host. */
public final class Control {
    private static Application hostApplication;
    static Application application(){return hostApplication;}
    static boolean routeRunning(){return gameRoutes.running();}
    public static boolean eventBoxesAllowed() {
        Application app=hostApplication;
        return app!=null && hostLive() && active() && !catchScreenVisible()
            && dev.pgrazor.events.EventSettings.boxCollectorEnabled(app);
    }
    public static String accountCommand(){return AccountProfiles.command();}
    public static String[] accountCommandSnapshot(){return AccountProfiles.commandSnapshot();}
    public static boolean accountManagementAllowed(){return foreground && backendReady && connected();}
    public static void accountIdentity(String id,String name){AccountProfiles.identity(id,name);}
    public static void setAccountsReady(boolean ready){AccountProfiles.support(ready);}
    public static void accountSessionEnded(){AccountProfiles.sessionEnded();}
    public static void accountLogoutComplete(){AccountProfiles.logoutComplete();}
    public static void accountLogoutFailed(){AccountProfiles.logoutFailed();}
    public static void accountSignInResetComplete(){AccountProfiles.signInResetComplete();}
    public static void accountSessionSaved(){AccountProfiles.sessionSaved();}
    static Activity accountActivity(){return pad==null?null:pad.activity;}
    static void quiesceAccounts() throws IOException {
        TrainerTeam.reset();
        EzDailies.accountChanged();
        OneShotAutomation.reset();
        AutoRaid.reset();
        AutoRocket.reset();
        AutoMax.reset();
        AutoGym.reset();
        StampRally.reset();
        GiftBatchSettings.reset();Friends.reset();Trade.reset();AccountSwitcher.reset();
        EzDailies.reset();
        gameRoutes.stop("Account switch"); gameRoutesPlanning=false; gameRoutes.setPlanning(false); autoWalkPlanning=false;
        vgp.suspend();
        mapTapEpoch++; invalidateQuickBallOutcome();
        engine.stop(); updateRouteHistory(true); saveState();
        if(stateWriteFailed)throw new IOException("Location save did not finish");
    }
    static void flushAccountWrites() throws IOException {
        saveState();
        if(stateWriteFailed)throw new IOException("Location save did not finish");
        flushSettings(2500); Cooldown.flush();
    }
    public static boolean adventureSyncDismissAllowed() {
        Application app=hostApplication;
        // Spoofing owns this policy. Real Android location grants do not enable Adventure Sync.
        return app!=null && hostLive() && desiredEnabled;
    }
    private static volatile boolean mapPoiOpen,autoWalkPlanning;
    private static volatile String mapPoiSnapshot="";
    private static volatile long mapPoiAt;
    // Nearby (its list or overlay) leases the game's nearby places; the lease lapses 4 s after the last renewal.
    private static volatile long mapPoiLeaseAt;
    private static boolean mapPoiLeased(){long at=mapPoiLeaseAt;return at!=0&&SystemClock.elapsedRealtime()-at<4000;}
    public static void leaseMapPoi(){mapPoiLeaseAt=SystemClock.elapsedRealtime();}
    public static void setMapPoiOpen(boolean open){mapPoiOpen=open;if(!open&&!autoWalkPlanning&&!mapPoiLeased()){mapPoiSnapshot="";mapPoiAt=0;}}
    public static void setAutoWalkPlanning(boolean open){autoWalkPlanning=open;if(!open&&!mapPoiOpen&&!mapPoiLeased()){mapPoiSnapshot="";mapPoiAt=0;}}
    public static boolean mapPoiAllowed(){return (mapPoiOpen||autoWalkPlanning||mapPoiLeased())&&hostLive();}
    public static void setMapPoiSnapshot(String value){if((mapPoiOpen||autoWalkPlanning||mapPoiLeased())&&value!=null&&value.length()<160000){mapPoiSnapshot=value;mapPoiAt=SystemClock.elapsedRealtime();}}
    public static String mapPoiSnapshot(){return SystemClock.elapsedRealtime()-mapPoiAt<10000?mapPoiSnapshot:"";}
    /** When the current map snapshot arrived (elapsedRealtime), 0 for none. */
    public static long mapPoiAt(){return mapPoiAt;}
    // Nearby Pokemon: a read-only list of the wild Pokemon the game has loaded, read natively only while the
    // Nearby view is open and the game is live. Slot 28, "Y1|<session>|<on>"; snapshots come back as
    // "nearby" events, which are not logged.
    static final NearbyController nearby = new NearbyController(new NearbyController.Clock(){
        public long monotonicMs(){return SystemClock.elapsedRealtime();}
        public long unixMs(){return System.currentTimeMillis();}
    });
    public static String nearbyConfig(){return nearby.config(hostLive());}
    /** True while the game is up and usable; the Nearby overlay shows (and keeps feeds running) only then. */
    static boolean nearbyLive(){return hostLive();}
    public static final MotionEngine engine = new MotionEngine();
    private static final GameRoutesController gameRoutes = new GameRoutesController(
        engine, SystemClock::elapsedRealtime, System::currentTimeMillis, Control::mateoEnabled);
    private static volatile boolean gameRoutesPlanning;
    private static volatile long gameRoutesRunStartedAt;
    private static volatile boolean gameRoutesWasRunning;
    private static volatile long gpxLoopStartedAt;
    private static String gameRoutesLastStatus="";
    private static volatile String gameRoutesReadiness="Waiting for Route support";
    public static void setGameRoutesPlanning(boolean open) { gameRoutesPlanning=open; gameRoutes.setPlanning(open); }
    public static boolean gameRoutesReady() { return gameRoutes.ready(); }
    public static boolean gameRoutesRunning() { return gameRoutes.running(); }
    public static String gameRoutesStatus() { return gameRoutes.ready()?gameRoutes.status():gameRoutesReadiness; }
    public static String gameRoutesSnapshot() { return gameRoutes.snapshot(); }
    public static String gameRoutesLastReward() { return gameRoutes.lastReward(); }
    public static String takeGameRoutesRewardNotice() { return gameRoutes.takeRewardNotice(); }
    public static String gameRoutesDetails() { return gameRoutes.details(); }
    public static String gameRoutesCommand() { return gameRoutes.command(); }
    public static boolean gameRoutesAllowed() { return hostLive() && desiredEnabled && (gameRoutesPlanning || gameRoutes.running()); }
    public static void setGameRoutesReady(boolean value,String reason) {
        gameRoutesReadiness=reason==null||reason.isEmpty()?"Waiting for Route support":reason;
        gameRoutes.setReady(value);
    }
    private static long nextRouteWarning;
    public static void setGameRoutesSnapshot(String value) {
        if (gameRoutes.acceptSnapshot(value)) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= nextRouteWarning) {
            nextRouteWarning = now + 5000;
            event("game-routes", "Rejected update: " + gameRoutes.snapshotProblem() + ", chars=" + (value==null?0:value.length()));
        }
    }
    public static void gameRoutesAction(String value) { gameRoutes.acceptAction(value); }
    public static void startGameRoutes(int count) {
        if(!hostLive()||!canEnable())throw new IllegalArgumentException("Location adapter is not ready");
        gameRoutes.start(count); saveState();
        updateRouteHistory(false);
    }
    public static void stopGameRoutes() { gameRoutes.stop("Stopped"); saveState(); }
    static GameRoutesController.IncenseWalk startIncenseRoutes(long deadline, double heading) {
        if (!motionAllowed()) throw new IllegalStateException("Location adapter is not ready");
        return gameRoutes.startIncense(deadline, heading);
    }
    public static void tickGameRoutes() {
        gameRoutes.tick(hostLive()&&canEnable(), automationMapReady(), OneShotAutomation.birdPausesWalk());
        String status=gameRoutes.status();
        if(!status.equals(gameRoutesLastStatus)){gameRoutesLastStatus=status;event("game-routes",status);}
        updateRouteHistory(false);
    }
    private static synchronized void updateRouteHistory(boolean background) {
        boolean runningNow=!background&&gameRoutes.running();
        if(gameRoutesWasRunning&&!runningNow){
            // The run has ended (completed, stopped or halted): keep its measured performance, complete or not.
            long now=System.currentTimeMillis();
            boolean complete=gameRoutes.completions()>=gameRoutes.maxCompletions()&&gameRoutes.maxCompletions()>0;
            SessionStatsHistory.Change change=gameRoutesRunStartedAt>0?SessionStats.finishRun(gameRoutesRunStartedAt,now,false):null;
            RoutePerformanceStore.record(RoutePerformance.make(gameRoutesRunStartedAt,now,complete,gameRoutes.completions(),RoutePerformance.MODE_ROUTE,change));
            gameRoutesWasRunning=false; gameRoutesRunStartedAt=0;
        }else if(!gameRoutesWasRunning&&runningNow){
            gameRoutesRunStartedAt=System.currentTimeMillis(); gameRoutesWasRunning=true;
            SessionStats.beginRun(gameRoutesRunStartedAt,false);
        }
        if(gpxLoopStartedAt>0){
            if(background||!engine.walkingLoop())finishGpxLoop(System.currentTimeMillis());
        }
    }
    /** Stamps a user/GPX loop so its measured performance is kept when it stops; a new loop first ends the old one. */
    private static synchronized void stampGpxLoop(boolean loop,double[][] waypoints) {
        if(!loop||waypoints==null||waypoints.length<=1)return;
        long now=System.currentTimeMillis();
        if(gpxLoopStartedAt>0)finishGpxLoop(now);
        gpxLoopStartedAt=now;
        SessionStats.beginRun(now,true);
    }
    private static void finishGpxLoop(long now) {
        long startedAt=gpxLoopStartedAt;
        gpxLoopStartedAt=0;
        if(startedAt<=0)return;
        // A user/GPX loop has no game-confirmed completion, so it is kept as incomplete with 0 routes.
        SessionStatsHistory.Change change=SessionStats.finishRun(startedAt,now,true);
        RoutePerformanceStore.record(RoutePerformance.make(startedAt,now,false,0,RoutePerformance.MODE_GPX_LOOP,change));
    }
    public static volatile String connection = "PREVIEW - game not connected";
    public static volatile long latitudeReads, longitudeReads;
    private static PrintWriter log;
    private static File logFile;
    private static long logBytes;
    private static int logSegment;
    private static Pad pad;
    private static boolean registered;
    private static volatile long leaseDeadline;
    private static volatile boolean instrumented;
    private static volatile boolean leaseExpired;
    private static volatile boolean preview = true, backendReady;
    private static volatile boolean desiredEnabled = true;
    private static volatile double[] realLocation;
    private static double realLatitude=Double.NaN,realLongitude=Double.NaN;
    private static volatile boolean foreground;
    private static volatile boolean cameraDiagnosticsConfigured;
    private static volatile boolean cameraDiagnosticRunning;
    private static volatile String cameraDiagnosticStatus = "";
    private static final AtomicBoolean cameraSampleRequest = new AtomicBoolean();
    private static volatile boolean interactionDiagnosticsConfigured, interactionDiagnosticRunning;
    private static volatile String interactionDiagnosticStatus="";
    private static final AtomicBoolean interactionTraceRequest=new AtomicBoolean(), interactionStopRequest=new AtomicBoolean();
    private static final Object quickSummaryLock=new Object();
    private static volatile boolean quickSummaryConfigured, quickSummaryReady, quickSummaryEnabled;
    private static volatile boolean quickSummaryAutoDismiss;
    private static volatile boolean autoTransferEnabled, autoTransferReady;
    static final int TRANSFER_PROTECTION_COUNT=17;
    private static final int TRANSFER_PROTECTION_MASK=(1<<TRANSFER_PROTECTION_COUNT)-1;
    /** Protect bit 16: Meltan only. Bit 0 covers every other legendary/mythical/Ultra Beast. */
    static final int TRANSFER_KEEP_MELTAN=1<<16;
    private static final int DEFAULT_TRANSFER_PROTECT=2047|TRANSFER_KEEP_MELTAN;
    private static volatile int transferProtect=DEFAULT_TRANSFER_PROTECT;
    /** Auto transfer keeps every catch at or above this IV percent (0..100). */
    public static final int TRANSFER_KEEP_IV_DEFAULT=90;
    private static volatile int transferKeepIv=TRANSFER_KEEP_IV_DEFAULT;
    /** Auto transfer keeps every catch at or above this level (1..50); 0 is off. */
    private static volatile int transferKeepLevel;
    /** "Keep shiny Pokemon" protects only shinies whose IV percent, as storage shows it, is at or above this (1..100); 0 protects every shiny. */
    private static volatile int transferShinyMinIv;
    private static volatile String transferStatus="Waiting for transfer support";
    // Custom keep list (canonical, sorted/de-duplicated positive dex IDs) plus the persistent Keep All
    // overlay. Keep All holds every catch regardless of the other rules; the keep list protects the
    // listed species. Both persist; Keep All active state is a normal saved preference (unlike VGP).
    private static volatile String transferKeepSpecies="";
    private static volatile boolean transferKeepAll, transferOverlayEnabled;
    // Evolve before transferring (new catches only). Off by default; requires the auto-transfer
    // master. Mode 0 uses the current transfer rules, 1 restricts the behavior to a separate
    // selected-species list, 2 evolves only into a species the Pokedex does not have yet. Stages 1 evolves once, 2 evolves through all available candy-only
    // stages. evolveTransferSpecies is a canonical keep-species string (same validation/format as
    // the custom keep list, but an independent list). Existing favorites/keep/IV/PvP protections
    // always apply; this never auto-enables the master and never changes the keep list.
    private static volatile boolean evolveTransferEnabled;
    private static volatile int evolveTransferMode, evolveTransferStages=1;
    /** Evolve first skips an evolution costing more candy than this (0 = no limit); the Pokemon is then transferred as is. */
    public static final int[] EVOLVE_TRANSFER_MAX_CANDY={0,12,25,50,100,200};
    private static volatile int evolveTransferMaxCandy;
    private static volatile String evolveTransferSpecies="";
    private static volatile String quickSummaryStatus="";
    private static final Object quickBallLock=new Object();
    private static volatile boolean quickBallConfigured, quickBallReady, quickBallEnabled;
    private static volatile String quickBallStatus="";
    private static volatile boolean throwReady, throwCurve, throwAr, throwArReady;
    // Independent of throw rating, curveball and Quick Catch. Defaults off.
    private static volatile boolean throwAlwaysHit, throwAlwaysHitReady;
    private static volatile int throwGrade, throwVariety;
    // Optional IV/level overlays rendered by the ball-animation agent. Catch screen
    // defaults ON (prior behavior); owned Pokemon details defaults OFF. ivOwnedReady
    // is runtime only: whether the agent resolved the owned-details metadata.
    private static volatile boolean ivCatchEnabled=true, ivOwnedEnabled, ivOwnedReady;
    // What the encounter and details IV panels show, chosen like storageIvFormat: 1 level and
    // attack/defense/stamina, 2 level and percent, 3 all three. Kept while that display is off.
    private static volatile int ivCatchFormat=2, ivOwnedFormat=2;
    // Pokemon storage list IVs: 0 off, 1 level and attack/defense/stamina, 2 level and percent, 3 all three. storageIvFormat is
    // the chosen format (1-3), kept while the display is off. storageIvStatus is the native module's
    // last error, runtime only.
    private static volatile int storageIvMode, storageIvFormat=3;
    private static volatile String storageIvStatus="";
    private static volatile int mapTapMode, mapTapEpoch;
    private static final MapTapSequence mapTapSequence=new MapTapSequence();
    private static volatile boolean mapTapReady;
    private static volatile boolean spawnBooster,spawnReady;
    private static volatile long spawnRangeAt;
    private static volatile double spawnOriginal,spawnEffective;
    public static void setSpawnRange(double original,double effective){if(!spawnBooster||!spawnAllowed()||!Double.isFinite(original)||!Double.isFinite(effective)||original<=0||effective<original)return;spawnOriginal=original;spawnEffective=effective;spawnRangeAt=SystemClock.elapsedRealtime();}
    public static String spawnStatus(){
        if(!spawnBooster)return "Off";
        if(!spawnAllowed())return "Waiting for map support";
        if(spawnRangeAt==0||SystemClock.elapsedRealtime()-spawnRangeAt>5000)return "Waiting for a range check; move a few steps on the map";
        return String.format(java.util.Locale.US,"Range check: %.0f to %.0f m (local)",spawnOriginal,spawnEffective);
    }
    public static boolean spawnBooster(){return spawnBooster;}
    public static void setSpawnBooster(boolean enabled){spawnRangeAt=0;spawnBooster=enabled;saveSettings();}
    public static void setSpawnReady(boolean ready){spawnReady=ready;if(!ready)spawnRangeAt=0;}
    public static boolean spawnAllowed(){return spawnReady&&quickSummaryReady()&&hostLive();}
    private static volatile int giftOptions;
    private static volatile boolean giftsReady;
    private static volatile String giftStatus="Waiting for gift support";
    public static int giftOptions(){return giftOptions;}
    // The same preference applies to the friend screen, Send & Open Gifts and EZ Dailies.
    public static boolean giftStickers(){return (giftOptions&4)!=0;}
    public static void setGiftStickers(boolean enabled){setGiftOptions(enabled?giftOptions|4:giftOptions&~4);}
    public static void setGiftOptions(int value){if(value<0||value>7)return;giftOptions=value;saveSettings();}
    public static void setGiftsReady(boolean ready,String status){giftsReady=ready;giftStatus=status;}
    public static void setGiftStatus(String status){giftStatus=status;}
    public static String giftStatus(){return giftStatus;}
    public static boolean giftsAllowed(){return giftsReady&&quickSummaryReady()&&hostLive();}
    static String giftsDiagnostic(){return "gifts="+giftsReady+" summary="+quickSummaryReady()+" foreground="+foreground+" backend="+backendReady+" connected="+connected()+" account="+AccountProfiles.allowed();}
    private static volatile boolean vgpEnabled,vgpReady,vgpOverlay,vgpStatusOverlay=true;
    /** Persistent safety preference; when armed a live cooldown keeps VGP off. */
    private static volatile boolean vgpStopOnCooldown;
    /** Autopilot switches itself off this many minutes after it is turned on; 0 is off. */
    private static volatile int vgpTimerMinutes;
    public static final int[] VGP_TIMER_MINUTES={0,15,30,60,90,120,180,240};
    private static volatile int vgpOptions=3;
    /**
     * Runtime-only VGP state (guard reason, status text, on-screen target), the enable/cooldown
     * guard decision and the result notification live in {@link VgpController}. The persistent
     * overlay/stop-on-cooldown/option preferences and the {@code vgpEnabled}/{@code vgpReady} flags
     * stay here and feed the controller through the accessors below, so the runtime state is owned
     * in one place only. These flags remain at the bridge boundary with the other readiness gates.
     */
    private static final VgpController vgp = new VgpController(
        () -> vgpEnabled, value -> vgpEnabled=value,
        () -> vgpOverlay, value -> vgpOverlay=value,
        () -> vgpStopOnCooldown, value -> vgpStopOnCooldown=value,
        () -> foreground, () -> vgpOptions,
        () -> Cooldown.remaining(), Control::cooldownAction,
        Control::event, Control::saveSettings);
    public static boolean vgpEnabled(){guardVgpCooldown();return vgpOverlay&&vgpEnabled;}
    public static boolean vgpOverlay(){return vgpOverlay;}
    public static void setVgpOverlay(boolean value){vgp.setOverlay(value);}
    public static boolean vgpOverlayVisible(){return vgpOverlay&&hostLive();}
    public static boolean vgpStatusOverlay(){return vgpStatusOverlay;}
    public static void setVgpStatusOverlay(boolean value){if(vgpStatusOverlay==value)return;vgpStatusOverlay=value;saveSettings();}
    /** The VGP+ options native runs with: the user's choice minus any lane an auto off trigger holds. */
    public static int vgpOptions(){return vgpOptions&~SmartCatchSettings.vgpHeldLanes();}
    /** VGP+ option bit 8: collect Max Particles at Power Spots in reach. An auto off trigger never holds it. */
    public static final int VGP_POWER_SPOTS=8;
    /** The lanes VGP+ acts on: catching (1), spinning (2) and Power Spots (8); push notifications (4) is not one. */
    public static final int VGP_LANES=3|VGP_POWER_SPOTS;
    /** The VGP+ lanes running now (bit 1 catching, bit 2 spinning, bit 8 Power Spots): none while VGP+ is off or paused. */
    public static int vgpRunningLanes(){return vgpAllowed()?vgpOptions()&VGP_LANES:0;}
    /** The user's VGP+ options, for Settings. */
    public static int vgpOptionsSetting(){return vgpOptions;}
    public static boolean vgpStopOnCooldown(){return vgpStopOnCooldown;}
    public static int vgpTimerMinutes(){return vgpTimerMinutes;}
    static boolean validVgpTimer(int minutes){for(int m:VGP_TIMER_MINUTES)if(m==minutes)return true;return false;}
    /** Takes effect now: a running Autopilot counts down from this change. */
    public static void setVgpTimerMinutes(int minutes){if(!validVgpTimer(minutes))return;vgpTimerMinutes=minutes;vgp.setTimer(minutes);saveSettings();}
    /**
     * VGP active state is runtime only (never persisted). Turning it on while the cooldown
     * guard is armed and a cooldown is live is refused with a visible reason; turning it off
     * clears any guard reason.
     */
    public static void setVgpEnabled(boolean value){vgp.setEnabled(value);}
    /**
     * Arms or disarms the optional cooldown safety. Arming it while VGP is already active and a
     * cooldown is live switches VGP off immediately; disarming clears any lingering guard reason.
     */
    public static void setVgpStopOnCooldown(boolean value){vgp.setStopOnCooldown(value);}
    public static void setVgpOptions(int value){vgpOptions=value&15;saveSettings();}
    /** Cycle Pokémon & PokéStops (3) -> Pokémon only (1) -> PokéStops only (2) -> 3, keeping Power Spot and notification bits. */
    public static int cycleVgpMode(){int opts=vgpOptions,cur=opts&3,nextMode=cur==3?1:cur==1?2:3;setVgpOptions((opts&~3)|nextMode);return nextMode;}
    public static void setVgpReady(boolean ready,String status){vgpReady=ready;vgp.setStatus(status);}
    public static void setVgpStatus(String status){vgp.setStatus(status);}
    /** A guard reason (cooldown pause/refusal), or the VGP+ auto off trigger's reason, is shown in place of a generic native status. */
    /** True while VGP+ is refused, paused or held for a reason the player needs to see. */
    public static boolean vgpStatusNeedsAttention(){return vgp.hasGuardReason()||(vgpEnabled&&!SmartCatchSettings.vgpHeldStatus().isEmpty());}
    public static String vgpStatus(){String held=vgpEnabled?SmartCatchSettings.vgpHeldStatus(vgpOptions):"";return held.isEmpty()?vgp.status():held;}
    /**
     * When the guard is armed, a live cooldown trips VGP off before the next request and it stays
     * off (no auto-resume). Driven by the vgpEnabled()/vgpAllowed() heartbeat; the Cooldown read
     * happens with no lock held and logs only on the single off transition.
     */
    private static void guardVgpCooldown(){vgp.guardCooldown();}
    public static void setVgpTarget(boolean visible,double x,double y,boolean spin){vgp.setTarget(visible,x,y,spin);}
    public static boolean vgpMapVisible(){long age=SystemClock.elapsedRealtime()-buddyMapSample;return buddyMapSample>0&&age>=0&&age<1500;}
    // Keep vgpMapVisible camera-based for projection and Autopilot's hidden-map scan mode.
    static boolean automationMapReady(){
        if(!batteryNoWorld)return vgpMapVisible();
        return hostLive()&&!catchScreenVisible()&&joystickMapState.controlsSettled(SystemClock.elapsedRealtime());
    }
    // The same icon marks a Pokemon being caught by a map tap, which works with VGP+ off as well.
    public static boolean vgpTargetVisible(){return vgp.targetVisible(vgpAllowed()||mapCatching(),vgpMapVisible());}
    private static boolean mapCatching(){return autoThrow&&autoThrowOnMap&&hostLive()&&mapCatchStatus.catching(SystemClock.elapsedRealtime());}
    public static float vgpTargetX(){return vgp.targetX();}
    public static float vgpTargetY(){return vgp.targetY();}
    public static boolean vgpTargetSpin(){return vgp.targetSpin();}

    // An auto off trigger stops VGP+ only once every lane the user has on is held (a catch limit keeps spinning,
    // and Power Spots, which no trigger holds, keep collecting).
    private static boolean vgpTriggerHoldsAll(){int held=SmartCatchSettings.vgpHeldLanes();return held!=0&&(vgpOptions&VGP_LANES&~held)==0;}
    public static boolean vgpAllowed(){if(!locationKnown())return false;guardVgpCooldown();return vgpEnabled&&vgpReady&&itemAccessAllowed()&&!ShundoSniper.pausesVgp()&&!AutoRaid.running()&&!AutoRocket.pausesVgp()&&!AutoMax.pausesVgp()&&!AutoGym.pausesVgp()&&!StampRally.pausesVgp()&&!vgpTriggerHoldsAll();}
    public static void vgpResult(String action,boolean success){vgp.result(action,success);}
    private static volatile boolean autoIncubate, incubateLongest, incubatorReady;
    private static volatile String incubatorStatus="Waiting for incubation support";
    public static boolean autoIncubate(){return autoIncubate;}
    public static boolean incubateLongest(){return incubateLongest;}
    public static void setAutoIncubate(boolean v){autoIncubate=v;saveSettings();}
    public static void setIncubateLongest(boolean v){incubateLongest=v;saveSettings();}
    public static void setIncubatorReady(boolean ready,String status){incubatorReady=ready;incubatorStatus=status;}
    public static void setIncubatorStatus(String status){incubatorStatus=status;}
    public static String incubatorStatus(){return incubatorStatus;}
    public static boolean incubatorAvailable(){return incubatorReady&&itemAccessAllowed();}
    public static boolean incubatorAllowed(){return autoIncubate&&incubatorAvailable()&&automationMapReady();}
    private static volatile int buddyBerry;
    private static volatile boolean buddyReady;
    private static volatile long buddyMapSample;
    private static volatile String buddyStatus="Waiting for buddy support";
    public static int buddyBerry(){return buddyBerry;}
    public static void setBuddyBerry(int id){if(id!=0&&id!=701&&id!=703&&id!=705&&id!=706&&id!=707)return;buddyBerry=id;saveSettings();}
    public static void setBuddyReady(boolean ready,String status){buddyReady=ready;buddyStatus=status;}
    public static void setBuddyStatus(String status){buddyStatus=status;}
    public static String buddyStatus(){return buddyStatus;}
    public static boolean buddyAvailable(){return buddyReady&&itemAccessAllowed();}
    public static boolean buddySamplingRequested(){return (MultiAccount.raidPaused()||buddyBerry!=0||vgpEnabled||autoIncubate||healEnabled||ShundoSniper.active()||GymAutomationSettings.enabled()||AutoGym.running()||BatchEvolutionSettings.enabled()||OneShotAutomation.enabled())&&hostLive();}
    // Legacy wire slot remains for ABI compatibility; Buddy Emotion owns all feeding.
    public static boolean buddyAllowed(){return false;}
    private static volatile boolean encounterBerryActive,encounterBerryBusy;
    private static volatile long encounterBerrySeen;
    public static void setEncounterBerry(boolean active,boolean busy){encounterBerryActive=active;encounterBerryBusy=busy;encounterBerrySeen=SystemClock.elapsedRealtime();}
    public static boolean catchScreenVisible(){long age=SystemClock.elapsedRealtime()-encounterBerrySeen;return encounterBerryActive&&age>=0&&age<2000&&foreground&&quickSummaryReady();}
    // Wrap SmartCatchPreferences' version-5 line (ordered berry list) as version 10: append the Go Wild November 2026
    // "Use Safari Balls in VGP+" flag (0/1). The flag applies only to Mighty Pokemon and is validated
    // independently by the native smart-catch owner, which falls back to the normal VGP+ ball rules
    // when a permitted Safari Ball is unavailable. Null host application => flag off. Then append the
    // VGP+ catch speed (0 normal, 1 fast, 2 fastest, 3 slow, 4 slowest, 5 ludicrous), then the catch-only-shinies flag (0/1), then the
    // catch-only-backgrounds flag (0/1), then independent high-IV premium catching, then legendary/mythical/Ultra Beast
    // premium catching. Version 11 is emitted.
    public static String smartCatchConfig(){
        String base=SmartCatchSettings.config();
        if(base.startsWith("5;"))base="12;"+base.substring(2);
        Application app=hostApplication;
        return base+";"+(app!=null&&dev.pgrazor.events.EventSettings.wildVgpSafari(app)?1:0)+";"+SmartCatchSettings.speed()+";"+(SmartCatchSettings.shinyOnly()?1:0)+";"+(SmartCatchSettings.backgroundOnly()?1:0)+";"+(SmartCatchSettings.premiumIv()?1:0)+";"+(SmartCatchSettings.premiumRare()?1:0)+";"+SmartCatchSettings.maxBall();
    }
    /** Auto Gym places defenders through Gym automation, only while no cooldown is running. */
    public static String gymAutomationConfig(){boolean deploy=AutoGym.deploys(),feed=AutoGym.feeds();return (deploy||feed)&&Cooldown.remaining()<=0?GymAutomationSettings.autoGymConfig(deploy,feed):GymAutomationSettings.config();}
    public static String buddyEmotionConfig(){return BuddyEmotionSettings.config();}
    public static boolean automationReady(){return hostLive()&&active()&&itemAccessAllowed();}
    /** For automations that walk or teleport: they need Location spoofing. */
    public static boolean travelReady(){return desiredEnabled&&automationReady();}
    public static final String NEEDS_SPOOFING="Turn on Location spoofing to use this.";
    public static boolean automationPlanning(){return autoWalkPlanning||gameRoutesPlanning;}
    public static String oneShotAutomationConfig(){String raid=AutoRaid.config();if(raid!=null)return raid;String rocket=AutoRocket.config();if(rocket!=null)return rocket;String max=AutoMax.config();if(max!=null)return max;String gym=AutoGym.config();if(gym!=null)return gym;String stamp=StampRally.config();if(stamp!=null)return stamp;String dailies=EzDailies.config();if(dailies!=null)return dailies;String gift=GiftBatchSettings.config();if(gift!=null)return gift;String trade=Trade.config();if(trade!=null)return trade;String friends=Friends.config();if(friends!=null)return friends;
        String team=TrainerTeam.config();
        return team!=null&&!OneShotAutomation.enabled()?team:OneShotAutomation.config();}
    public static String batchEvolutionConfig(){return BatchEvolutionSettings.config();}
    public static String pokemonDumpConfig(){return PokemonDumpSettings.config();}
    public static String researchConfig(){return ResearchSettings.config();}
    public static String shundoConfig(){return ShundoSniper.config();}
    public static String shinyScanConfig(){return ShinyScanner.config();}
    /** Where the found shiny is on the screen (0..1 each way), from the native scanner ten times a second. */
    public static void setShinyTarget(boolean visible,double x,double y){ShinyScanner.setTarget(visible,x,y);}
    public static String buddyEmotionHistory(){return BuddyEmotionSettings.history();}
    public static boolean encounterBerryVisible(){return encounterBerryEnabled&&catchScreenVisible();}
    public static boolean encounterBerryBusy(){return encounterBerryBusy;}
    private static volatile boolean cooldownOverlay;
    private static volatile String cooldownEncounter="";
    public static boolean cooldownOverlay(){return cooldownOverlay;}
    public static void setCooldownOverlay(boolean value){cooldownOverlay=value;saveSettings();}
    /** Allow encounter Auto Throw for verified Galarian birds during a Daily Incense walk. */
    private static volatile boolean incenseBirdAuto;
    public static boolean incenseBirdAuto(){return incenseBirdAuto;}
    public static void setIncenseBirdAuto(boolean value){incenseBirdAuto=value;saveSettings();event("incense-bird-auto",value?"ON":"OFF");}
    // Skip the teleport cooldown confirmation: teleports start right away (a toast shows the cooldown).
    private static volatile boolean skipTeleportConfirm;
    public static boolean skipTeleportConfirm(){return skipTeleportConfirm;}
    public static void setSkipTeleportConfirm(boolean value){skipTeleportConfirm=value;saveSettings();event("skip-teleport-confirm",value?"ON":"OFF");}
    // Small draggable overlay showing the local wall-clock time at the spoofed coordinates (never the
    // device time). Off by default; the overlay view reads engine coordinates and formats time offline.
    private static volatile boolean localTimeOverlay;
    public static boolean localTimeOverlay(){return localTimeOverlay;}
    public static void setLocalTimeOverlay(boolean value){localTimeOverlay=value;saveSettings();}
    // Encounter counter (rolling 24 hours, per account) and its optional map badge.
    private static volatile boolean encounterCounter=true,encounterOverlay;
    public static boolean encounterCounter(){return encounterCounter;}
    public static void setEncounterCounter(boolean value){encounterCounter=value;saveSettings();}
    public static boolean encounterOverlay(){return encounterOverlay;}
    public static void setEncounterOverlay(boolean value){encounterOverlay=value;saveSettings();}
    public static void setCooldownEncounter(String value){cooldownEncounter=value==null?"":value.toLowerCase(java.util.Locale.US);}
    public static void cooldownAction(String action){
        if(action.equals("Ball throw"))LiveShare.noteThrow(cooldownEncounter);  // names a hand-thrown catch's encounter
        if(!foreground||!backendReady||!connected())return;
        if(action.equals("Ball throw")||action.equals("Ball drop")||action.equals("Berry feeding")){
            // Wild catches, and raid boss and Team GO Rocket (incident) catches, so Auto-Raid and Auto Rocket
            // wait out the cooldown before the next battle; quest and other encounters are left out.
            String e=cooldownEncounter;
            if(!e.contains("wild")&&!e.contains("raid")&&!e.contains("incident"))return;
        }
        Cooldown.record(action);
    }
    private static volatile String berryPriority="";
    private static volatile boolean encounterBerryEnabled;
    private static volatile boolean berryReady;
    /** Effective choice the native feeder reads: 0 (no feeding) whenever the overlay master is off. */
    public static int autoBerry(){return encounterBerryEnabled?autoBerrySelected():0;}
    /** Raw user selection shown in the overlay; retained while the master is off so it can be re-enabled. */
    public static int autoBerrySelected(){int[] ids=BerryPriority.parse(berryPriority);for(int id:ids)if(berryCount(id)>0)return id;return ids.length==0?0:ids[0];}
    public static String berryPriority(){return berryPriority;}
    public static String effectiveBerryPriority(){return encounterBerryEnabled?berryPriority:"";}
    public static boolean encounterBerryEnabled(){return encounterBerryEnabled;}
    public static void setEncounterBerryEnabled(boolean enabled){encounterBerryEnabled=enabled;saveSettings();event("encounter-berry-overlay",enabled?"ON":"OFF; feeding stopped, choice retained");}
    public static void setAutoBerry(int id){if(id!=0&&!BerryPriority.validId(id))return;berryPriority=id==0?"":String.valueOf(id);saveSettings();}
    public static void selectBerryPriority(int id){if(id!=0&&!BerryPriority.validId(id))return;berryPriority=BerryPriority.select(berryPriority,id);saveSettings();}
    public static void setBerryReady(boolean ready){berryReady=ready;}
    public static boolean berriesAllowed(){return encounterBerryEnabled&&berryReady&&itemAccessAllowed();}
    /** Item counts parsed from one catalog string; replaced whole when the catalog changes. */
    private static final class CatalogCounts {final String catalog;final java.util.Map<Integer,Integer> counts=new java.util.HashMap<>();
        CatalogCounts(String catalog){this.catalog=catalog;
            for(String row:catalog.split("\n")){String[] b=row.split("\\|",-1);try{if(b.length==3)counts.putIfAbsent(Integer.parseInt(b[0]),Integer.parseInt(b[2]));}catch(NumberFormatException ignored){}}}}
    private static volatile CatalogCounts catalogCounts=new CatalogCounts("");
    // Read by the 50 ms transport through autoBerry(); the catalog is parsed once per change, not per call.
    public static int berryCount(int id){String c=itemCatalog;CatalogCounts counted=catalogCounts;if(counted.catalog!=c)catalogCounts=counted=new CatalogCounts(c);Integer n=counted.counts.get(id);return n==null?0:n;}
    private static volatile int battleOptions;
    private static volatile boolean battlesReady;
    private static volatile String battleStatus="Waiting for battle support";
    /** Combine the user's battle choices with those supplied by the active automation. */
    public static int battleOptions(){return battleOptions|AutoRaid.battleOptions()|(AutoMax.running()?AutoMax.BATTLE_OPTIONS:0)|(AutoGym.running()?AutoGym.BATTLE_OPTIONS:0);}
    /** The user's own battle choices, for the settings screen. */
    public static int battleOptionsSetting(){return battleOptions;}
    public static String battleStatus(){return battleStatus;}
    public static void setBattleOptions(int value){if(value<0||value>1023)return;battleOptions=value;saveSettings();event("battle-options",String.valueOf(value));}
    public static void setBattlesReady(boolean ready,String status){battlesReady=ready;battleStatus=status;}
    public static void setBattleStatus(String status){battleStatus=status;}
    public static boolean battlesAllowed(){return battlesReady&&quickSummaryReady()&&hostLive();}
    private static volatile boolean gymRepeatEnabled;
    /** For the game: Auto Gym turns Battle until defeated on for its session. */
    public static boolean gymRepeatEnabled(){return gymRepeatEnabled||AutoGym.running();}
    /** The user's own switch. */
    public static boolean gymRepeatSetting(){return gymRepeatEnabled;}
    public static void setGymRepeatEnabled(boolean enabled){gymRepeatEnabled=enabled;saveSettings();event("gym-repeat",enabled?"ON":"OFF");}
    // Raid premium catch: legendary, mythical and Ultra Beast raid bosses get an Excellent
    // throw. When berry use is enabled, they also get a Golden Razz Berry; otherwise the
    // existing berry permission gate is respected and no berry is used.
    // Defaults off.
    private static volatile boolean raidPremiumCatch;
    public static boolean raidPremiumCatch(){return raidPremiumCatch;}
    public static void setRaidPremiumCatch(boolean enabled){raidPremiumCatch=enabled;saveSettings();event("raid-premium-catch",enabled?"ON":"OFF");}
    // Pinap feeding for guaranteed catches: legendary, mythical and Ultra Beast research rewards
    // and shiny rare raid bosses get Silver Pinap first, then Pinap. Defaults off, and is
    // independent of the Scatterbug toggle and the Raid premium catch toggle.
    private static volatile boolean pinapGuaranteedCatches=false;
    public static boolean pinapGuaranteedCatches(){return pinapGuaranteedCatches;}
    public static void setPinapGuaranteedCatches(boolean enabled){pinapGuaranteedCatches=enabled;saveSettings();event("pinap-guaranteed-catches",enabled?"ON":"OFF");}
    // Scatterbug Pinap feeding: every Scatterbug (#664) gets Silver Pinap first, then
    // Pinap, to maximize candies across its regional forms. Defaults off, and is
    // independent of the Pinap feeding toggle and the Raid premium catch toggle.
    private static volatile boolean scatterbugPinap=false;
    public static boolean scatterbugPinap(){return scatterbugPinap;}
    public static void setScatterbugPinap(boolean enabled){scatterbugPinap=enabled;saveSettings();event("scatterbug-pinap",enabled?"ON":"OFF");}
    private static volatile int rocketOptions;
    private static volatile boolean rocketReady;
    private static volatile String rocketStatus="Waiting for battle support";
    /** What the game uses: every Rocket attack while Auto Rocket runs, else the user's choice. */
    // Auto Rocket turns every Rocket battle option on; a Team Leader training step (EZ Button Dailies)
    // turns on the charged-attack minigame help (bit 2) for its battle.
    public static int rocketOptions(){return AutoRocket.running()?7:EzDailies.trainingRunning()?rocketOptions|2:rocketOptions;}
    /** The user's own Team Rocket choices, for the settings screen. */
    public static int rocketOptionsSetting(){return rocketOptions;}
    public static String rocketStatus(){return rocketStatus;}
    public static void setRocketOptions(int value){if(value<0||value>7)return;rocketOptions=value;saveSettings();event("rocket-options",String.valueOf(value));}
    public static void setRocketReady(boolean ready,String status){rocketReady=ready;rocketStatus=status;}
    public static void setRocketStatus(String status){rocketStatus=status;}
    public static boolean rocketAllowed(){return rocketReady&&quickSummaryReady()&&hostLive();}
    private static volatile int pvpOptions;
    private static volatile boolean pvpReady;
    private static volatile String pvpStatus="Waiting for battle support";
    public static int pvpOptions(){return pvpOptions;}
    public static int pvpOptionsSetting(){return pvpOptions;}
    public static String pvpStatus(){return pvpStatus;}
    public static void setPvpOptions(int value){if(value!=0&&value!=1)return;pvpOptions=value;saveSettings();event("pvp-options",String.valueOf(value));}
    public static void setPvpReady(boolean ready,String status){pvpReady=ready;pvpStatus=status==null?"":status;}
    public static void setPvpStatus(String status){pvpStatus=status==null?"":status;}
    public static boolean pvpAllowed(){return pvpReady&&quickSummaryReady()&&hostLive();}
    public static String pvpConfig(){return "P1|"+pvpOptions;}
    private static volatile boolean itemTransferEnabled,itemTransferReady;
    private static volatile String itemRules="",itemLimits="",itemCatalog="",itemStatus="Waiting for item bag";
    public static boolean itemTransferEnabled(){return itemTransferEnabled;}
    public static String itemRules(){return itemRules;}
    public static String itemLimits(){return itemLimits;}
    public static String itemCatalog(){return itemCatalog;}
    public static String itemStatus(){return itemStatus;}
    public static boolean itemAccessAllowed(){return itemTransferReady&&quickSummaryReady()&&hostLive();}
    private static volatile long itemCatalogUntil,berryCatalogUntil;
    public static void requestItemCatalog(){itemCatalogUntil=SystemClock.elapsedRealtime()+5000;}
    public static void requestBerryCatalog(){berryCatalogUntil=SystemClock.elapsedRealtime()+5000;}
    /** 0: idle, 1: six berry counts only, 2: explicit inventory settings catalog. */
    public static int itemCatalogMode(){
        if(!hostLive())return 0;
        long now=SystemClock.elapsedRealtime();
        if(now<itemCatalogUntil)return 2;
        return now<berryCatalogUntil||encounterBerryVisible()?1:0;
    }
    public static void setItemReady(boolean ready,String status){
        boolean changed=itemTransferReady!=ready;
        itemTransferReady=ready;itemStatus=status;
        if(changed)event("gameplay-readiness","component=item-bag ready="+ready);
    }
    public static void setItemStatus(String status){itemStatus=status==null?"":status;}
    public static void setItemCatalog(String value){
        if(value==null||value.length()>100000)return;
        TreeMap<Integer,String> rows=new TreeMap<>();
        for(String row:itemCatalog.split("\n")){String[] bits=row.split("\\|",-1);try{if(bits.length==3)rows.put(Integer.parseInt(bits[0]),bits[0]+"|"+bits[1]+"|0");}catch(NumberFormatException ignored){}}
        for(String row:value.split("\n")){String[] bits=row.split("\\|",-1);try{if(bits.length==3&&Integer.parseInt(bits[0])>0&&Integer.parseInt(bits[2])>=0)rows.put(Integer.parseInt(bits[0]),row);}catch(NumberFormatException ignored){}}
        itemCatalog=String.join("\n",rows.values());itemStatus="Ready: "+rows.size()+" recyclable item types";
    }
    private static boolean validItemRules(String value){
        if(value==null||value.length()>30000)return false;HashSet<Integer> seen=new HashSet<>();
        for(String row:value.split(";")){if(row.isEmpty())continue;if(!row.matches("[0-9]{1,7}:[0-9]{1,6}"))return false;String[] b=row.split(":");int id=Integer.parseInt(b[0]),cap=Integer.parseInt(b[1]);if(id<=0||cap>100000||!seen.add(id))return false;}return true;
    }
    public static void saveItemRules(boolean enabled,String rules,String limits){
        if(!validItemRules(rules)||!validItemRules(limits))throw new IllegalArgumentException("Invalid item limit");
        itemRules=rules;itemLimits=limits;itemTransferEnabled=enabled;saveSettings();event("item-rules",enabled?"Enabled":"Disabled");
    }
    private static volatile boolean quickSpinEnabled, quickSpinReady;
    private static volatile String quickSpinStatus="Waiting for game";
    public static boolean quickSpinEnabled() { return quickSpinEnabled; }
    public static String quickSpinStatus() { return quickSpinStatus; }
    public static void setQuickSpinEnabled(boolean value) { quickSpinEnabled=value; saveSettings(); event("quick-spin-setting",value?"ON":"OFF"); }
    public static void setQuickSpinReady(boolean value,String status) { quickSpinReady=value; quickSpinStatus=status; }
    public static boolean quickSpinAllowed() { return quickSpinEnabled && quickSpinReady && quickSummaryReady() && hostLive() && !StampRally.running(); }  // a Stamp Rally never spins the stamp PokéStop
    private static volatile boolean cameraSteeringConfigured;
    private static final CameraHeadingState cameraHeading = new CameraHeadingState();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final CatchOutcomeController catchOutcome = new CatchOutcomeController(
        main, () -> pad==null ? null : pad.activity,
        () -> catchPreview() && quickBallReady() && hostLive(), Control::autoTransferAllowed,
        detail -> event("quick-ball-toast",detail));
    private static final CatchOutcomeController mapThrowOutcome = new CatchOutcomeController(
        main, () -> pad==null ? null : pad.activity,
        () -> catchPreview() && autoThrow() && autoThrowOnMap() && hostLive(), () -> false,
        detail -> event("map-throw-toast",detail));
    private static final Object stateLock = new Object();
    private static final Object logLock = new Object();
    private static AtomicFile stateFile, settingsFile;
    private static String lastSaved;
    private static long lastCheckpoint;
    private static boolean stateWriteFailed;
    private static final AtomicBoolean checkpointPending = new AtomicBoolean();
    private static final ExecutorService stateWriter = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "pgrazor-state-writer"); thread.setDaemon(true); return thread;
    });
    // One daemon worker per burst: SettingsWriter only schedules a drain when idle, so at most one
    // drain writes at a time, and it exits once the queue empties. Nothing permanent blocks JVM exit.
    private static final Executor settingsIo = task -> {
        Thread thread = new Thread(task, "pgrazor-settings-writer"); thread.setDaemon(true); thread.start();
    };
    private static SettingsWriter settingsWriter;
    // Explicit export/import block until durable; a shorter bound keeps a background flush from stalling.
    private static final long SETTINGS_FLUSH_MS = 5000, SETTINGS_BACKGROUND_FLUSH_MS = 1000;
    public static void embedded(String status) {
        setGameRoutesReady(false,"Waiting for game");
        engine.pause(); preview = false; backendReady = false; connection = status;
        setQuickSummaryReady(false,"Waiting for catch summary support");
        setQuickBallReady(false,"Waiting for ball animation support");
        invalidateCameraHeading("Adapter initializing");
        cameraSampleRequest.set(false);
        cameraDiagnosticRunning = false;
        saveState();
    }
    public static boolean preview() { return preview; }
    /** Saved user choices survive readiness and lifecycle changes. */
    public static void configureQuickSummary(boolean configured) {
        boolean wasReady;
        synchronized(quickSummaryLock) {
            wasReady=quickSummaryReady;
            quickSummaryConfigured=configured; quickSummaryReady=false; autoTransferReady=false;
            quickSummaryStatus=configured ? "Checking catch summary support" : "";
        }
        if(wasReady)event("gameplay-readiness","component=catch-summary ready=false reason=reconfigured configured="+configured);
    }
    public static boolean quickSummaryConfigured() { return quickSummaryConfigured; }
    public static void configureQuickSummaryAutoDismiss(boolean enabled) { quickSummaryAutoDismiss=enabled; }
    public static boolean quickSummaryAutoDismiss() { return quickSummaryAutoDismiss; }
    public static boolean quickSummaryReady() { return quickSummaryConfigured && quickSummaryReady; }
    public static boolean quickSummaryEnabled() { return quickSummaryEnabled; }
    public static String quickSummaryStatus() { return quickSummaryStatus; }
    public static void setQuickSummaryReady(boolean ready,String status) {
        boolean disabled,changed,actual,configured;
        synchronized(quickSummaryLock) {
            boolean previous=quickSummaryReady;
            quickSummaryReady=quickSummaryConfigured && ready;
            changed=previous!=quickSummaryReady;actual=quickSummaryReady;configured=quickSummaryConfigured;
            if(!quickSummaryReady)autoTransferReady=false;
            disabled=quickSummaryEnabled && !quickSummaryReady;

            String text=status==null || status.length()==0 ? (quickSummaryReady ? "Ready" : "Unavailable") : status;
            quickSummaryStatus=quickSummaryConfigured ? text.substring(0,Math.min(text.length(),320)) : "";
        }
        if(changed)event("gameplay-readiness","component=catch-summary ready="+actual+" configured="+configured);
        if(disabled)event("quick-summary-setting","Suspended; saved choice retained");
    }
    public static void setQuickSummaryEnabled(boolean enabled) {
        boolean changed,actual;
        synchronized(quickSummaryLock) {
            actual=enabled;
            changed=quickSummaryEnabled!=actual; quickSummaryEnabled=actual;
        }
        // One Quick Catch choice controls dismissal and the 20x animation.
        setQuickBallEnabled(actual);
        if(changed)event("quick-summary-setting",actual ? (quickSummaryAutoDismiss ? "ON; summary and details auto-dismiss; new-species screens remain" : "ON; shorter post-catch wait; summary stays open") : "OFF");
    }
    /** Auto Rocket and Auto Max keep the summary step on: its OK press is the game's own exit back to the map. */
    public static boolean quickSummaryAllowed() {
        return (quickSummaryEnabled || AutoRocket.running() || AutoMax.running()) && quickSummaryReady && hostLive();
    }
    public static boolean autoTransferEnabled(){return autoTransferEnabled;}
    public static boolean autoTransferReady(){return quickSummaryReady()&&autoTransferReady;}
    public static int transferProtect(){return transferProtect;}
    public static String transferStatus(){return transferStatus;}
    public static void setAutoTransferEnabled(boolean enabled){invalidateQuickBallOutcome();autoTransferEnabled=enabled;saveSettings();event("auto-transfer-setting",enabled?"ON; new catches below "+transferKeepIv+"% IV only":"OFF");}
    public static int transferKeepIv(){return transferKeepIv;}
    public static boolean validTransferKeepIv(int percent){return percent>=0&&percent<=100;}
    public static void setTransferKeepIv(int percent){if(!validTransferKeepIv(percent)||percent==transferKeepIv)return;invalidateQuickBallOutcome();transferKeepIv=percent;saveSettings();event("auto-transfer-keep-iv",String.valueOf(percent));}
    public static int transferKeepLevel(){return transferKeepLevel;}
    public static boolean validTransferKeepLevel(int level){return level>=0&&level<=50;}
    public static void setTransferKeepLevel(int level){if(!validTransferKeepLevel(level)||level==transferKeepLevel)return;invalidateQuickBallOutcome();transferKeepLevel=level;saveSettings();event("auto-transfer-keep-level",level==0?"off":String.valueOf(level));}
    public static int transferShinyMinIv(){return transferShinyMinIv;}
    public static boolean validTransferShinyMinIv(int percent){return percent>=0&&percent<=100;}
    public static void setTransferShinyMinIv(int percent){if(!validTransferShinyMinIv(percent)||percent==transferShinyMinIv)return;invalidateQuickBallOutcome();transferShinyMinIv=percent;saveSettings();event("auto-transfer-shiny-min-iv",percent==0?"off":String.valueOf(percent));}
    /**
     * Transport string slot 25, read by every native transfer path: "K1|<percent>", "K2|<percent>|<level>" with a
     * keep-level, or "K3|<percent>|<level>|<shiny percent>" with a shiny minimum IV.
     */
    public static String transferKeepIvConfig(){int level=transferKeepLevel,shiny=transferShinyMinIv;if(shiny>0)return "K3|"+transferKeepIv+"|"+level+"|"+shiny;return level>0?"K2|"+transferKeepIv+"|"+level:"K1|"+transferKeepIv;}
    public static void setTransferProtect(int mask){transferProtect=mask>=0&&mask<=TRANSFER_PROTECTION_MASK?mask:DEFAULT_TRANSFER_PROTECT;saveSettings();event("auto-transfer-protection",String.valueOf(transferProtect));}
    public static void setAutoTransferReady(boolean ready,String status){autoTransferReady=ready&&quickSummaryReady();transferStatus=status==null?"":status;}
    public static void transferResult(String status){transferStatus=status==null?"":status;}
    /** Main transfer permission; manual Keep All is applied only by the encounter consumer. */
    public static boolean autoTransferAllowed(){return autoTransferEnabled&&autoTransferReady()&&hostLive()&&!PtcImport.settingUp();}  // a new account keeps its starter
    /** Canonical keep list: sorted, de-duplicated positive dex IDs (1..2000), comma-separated; empty when none. */
    public static String transferKeepSpecies(){return transferKeepSpecies;}
    public static void setTransferKeepSpecies(String value){
        boolean[] damaged={false};
        String canonical=normalizeKeepSpecies(value,damaged);
        if(damaged[0]){event("transfer-keep-list","Invalid selection ignored; existing keep list preserved");return;}
        if(canonical.equals(transferKeepSpecies))return;
        transferKeepSpecies=canonical;saveSettings();
        event("transfer-keep-species",(canonical.isEmpty()?0:canonical.split(",").length)+" species kept");
    }
    // Evolve before transferring. All setters ignore invalid input; a corrupt loaded config disables
    // the feature (see loadSettings). The feature never enables the auto-transfer master on its own.
    public static boolean evolveTransferEnabled(){return evolveTransferEnabled;}
    public static int evolveTransferMode(){return evolveTransferMode;}
    public static int evolveTransferStages(){return evolveTransferStages;}
    public static int evolveTransferMaxCandy(){return evolveTransferMaxCandy;}
    public static boolean validEvolveTransferMaxCandy(int candy){for(int c:EVOLVE_TRANSFER_MAX_CANDY)if(c==candy)return true;return false;}
    public static void setEvolveTransferMaxCandy(int candy){
        if(!validEvolveTransferMaxCandy(candy)||candy==evolveTransferMaxCandy)return;
        evolveTransferMaxCandy=candy;saveSettings();
        event("evolve-transfer-max-candy",candy==0?"No limit":candy+" candy");
    }
    /** Canonical selected-species list: sorted, de-duplicated positive dex IDs; empty when none. Independent of the keep list. */
    public static String evolveTransferSpecies(){return evolveTransferSpecies;}
    public static void setEvolveTransferEnabled(boolean enabled){
        if(enabled==evolveTransferEnabled)return;
        // Never flips the auto-transfer master; the UI explains the master is required.
        evolveTransferEnabled=enabled;saveSettings();
        event("evolve-transfer",enabled?"ON; new catches only; requires auto transfer master":"OFF");
    }
    public static void setEvolveTransferMode(int mode){
        if(mode<0||mode>2||mode==evolveTransferMode)return;
        evolveTransferMode=mode;saveSettings();
        event("evolve-transfer-mode",mode==1?"Selected species only":mode==2?"New Pokédex entries only":"Current transfer rules");
    }
    public static void setEvolveTransferStages(int stages){
        if(stages!=1&&stages!=2||stages==evolveTransferStages)return;
        evolveTransferStages=stages;saveSettings();
        event("evolve-transfer-stages",stages==2?"All available stages":"Once");
    }
    public static void setEvolveTransferSpecies(String value){
        boolean[] damaged={false};
        String canonical=normalizeKeepSpecies(value,damaged);
        if(damaged[0]){event("evolve-transfer-species","Invalid selection ignored; existing list preserved");return;}
        if(canonical.equals(evolveTransferSpecies))return;
        evolveTransferSpecies=canonical;saveSettings();
        event("evolve-transfer-species",(canonical.isEmpty()?0:canonical.split(",").length)+" species selected");
    }
    /** "2|enabled|mode|stages|maxCandy|species" for the native evolve-before-transfer path (transport slot 22). */
    public static String evolveTransferConfig(){return "2|"+(evolveTransferEnabled?1:0)+"|"+evolveTransferMode+"|"+evolveTransferStages+"|"+evolveTransferMaxCandy+"|"+evolveTransferSpecies;}
    /** Keep All holds manual encounter catches; background catches use the main settings. */
    public static boolean transferKeepAll(){return transferKeepAll;}
    public static void setTransferKeepAll(boolean value){
        if(value==transferKeepAll)return;
        // Keep All never enables the auto-transfer master; turning it off only resumes the saved rules.
        transferKeepAll=value;invalidateQuickBallOutcome();saveSettings();
        event("transfer-keep-all",value?"ON; manual catches kept":"OFF; manual transfer rules resume; master unchanged");
    }
    public static boolean transferOverlayEnabled(){return transferOverlayEnabled;}
    public static void setTransferOverlayEnabled(boolean value){
        if(value==transferOverlayEnabled)return;
        transferOverlayEnabled=value;
        // Keep all is only shown by its button, so hiding the button turns it off too.
        if(!value&&transferKeepAll){transferKeepAll=false;invalidateQuickBallOutcome();}
        saveSettings();event("transfer-overlay",value?"ON":"OFF");
    }
    public static boolean transferOverlayVisible(){return transferOverlayEnabled&&autoTransferEnabled&&catchScreenVisible()&&backendReady&&connected();}
    /**
     * Canonical keep-species string from arbitrary input: positive dex IDs 1..2000, de-duplicated and
     * sorted, bounded to 2000 entries and 10000 characters. Invalid or out-of-range tokens are dropped;
     * when {@code damaged} is supplied, {@code damaged[0]} is set true if any token was rejected or a
     * bound was exceeded, so a loader can fail safe rather than trust a partially valid list.
     */
    private static String normalizeKeepSpecies(String raw,boolean[] damaged){
        boolean bad=false;
        if(raw==null){bad=true;raw="";}
        if(raw.length()>10000){bad=true;raw=raw.substring(0,10000);}
        java.util.TreeSet<Integer> ids=new java.util.TreeSet<>();
        for(String token:raw.isEmpty()?new String[0]:raw.split(",",-1)){
            if(!token.matches("[1-9][0-9]{0,3}")){bad=true;continue;}
            int id;
            try{id=Integer.parseInt(token);}catch(NumberFormatException invalid){bad=true;continue;}
            if(id<1||id>2000){bad=true;continue;}
            if(ids.size()>=2000){bad=true;break;}
            if(!ids.add(id))bad=true;
        }
        StringBuilder out=new StringBuilder();
        for(int id:ids){if(out.length()>0)out.append(',');out.append(id);}
        if(damaged!=null)damaged[0]=bad;
        return out.toString();
    }
    // IV/level overlay preferences. The stored choice is surfaced to the UI and the
    // agent; the agent itself fails closed when owned-details metadata is absent.
    // "Hide overlay" (Pad) makes the game look stock: the in-game IV text is off while it is set. These
    // getters feed the native transport; the saved preferences are unchanged.
    private static volatile boolean overlaysHidden;
    public static boolean overlaysHidden(){return overlaysHidden;}
    public static void setOverlaysHidden(boolean hidden){overlaysHidden=hidden;}
    public static boolean ivCatchEnabled(){return ivCatchEnabled&&!overlaysHidden;}
    public static boolean ivOwnedEnabled(){return ivOwnedEnabled&&!overlaysHidden;}
    public static boolean ivOwnedReady(){return ivOwnedReady;}
    public static boolean ivDisplayAllowed(){return quickBallReady&&hostLive();}
    public static void setIvCatchEnabled(boolean enabled){ivCatchEnabled=enabled;saveSettings();event("iv-catch-overlay",enabled?"ON":"OFF");}
    public static void setIvOwnedEnabled(boolean enabled){ivOwnedEnabled=enabled;saveSettings();event("iv-owned-overlay",enabled?"ON":"OFF");}
    public static void setIvOwnedReady(boolean ready){ivOwnedReady=ready;}
    public static String ivDisplayStatus(){return (quickBallConfigured&&ivOwnedEnabled&&!ivOwnedReady)?"Details overlay unsupported on this app version":"";}
    public static int storageIvMode(){return storageIvMode;}
    public static void setStorageIvMode(int mode){storageIvMode=mode>=0&&mode<=4?mode:0;if(storageIvMode>0)storageIvFormat=storageIvMode;saveSettings();event("storage-iv-mode",""+storageIvMode);}
    public static boolean storageIvEnabled(){return storageIvMode!=0;}
    public static int storageIvFormat(){return storageIvFormat;}
    public static void setStorageIvEnabled(boolean enabled){setStorageIvMode(enabled?storageIvFormat:0);}
    public static void setStorageIvFormat(int format){
        storageIvFormat=format>=1&&format<=4?format:3;
        if(storageIvMode!=0)setStorageIvMode(storageIvFormat);else saveSettings();
    }
    // One tap-to-cycle mode per screen: 0 off, else the format above.
    public static int ivCatchMode(){return ivCatchEnabled?ivCatchFormat:0;}
    public static int ivOwnedMode(){return ivOwnedEnabled?ivOwnedFormat:0;}
    // Format 4 is all three plus the best PvP rank (on the storage list, on a second row).
    public static void setIvCatchMode(int mode){if(mode>=1&&mode<=4)ivCatchFormat=mode;setIvCatchEnabled(mode>=1&&mode<=4);}
    public static void setIvOwnedMode(int mode){if(mode>=1&&mode<=4)ivOwnedFormat=mode;setIvOwnedEnabled(mode>=1&&mode<=4);}
    /** Off, then all three with PvP, all three, level and percent, level and attack/defense/stamina, back to off. */
    public static int nextIvMode(int mode){return (mode+4)%5;}
    // "S2|<storage mode>|<encounter format>|<details format>"; whether the encounter and details
    // panels show at all travels separately as ivCatchEnabled/ivOwnedEnabled.
    public static String storageIvConfig(){return "S2|"+(overlaysHidden?0:storageIvMode)+"|"+ivCatchFormat+"|"+ivOwnedFormat;}
    public static String storageIvStatus(){return storageIvMode==0?"":storageIvStatus;}
    // Egg Preview (off by default): native labels each egg in the egg list with the species, and from
    // trainer level 30 the IVs, it will hatch into, worked out from the egg's own data. Hidden with the
    // other overlays. Slot 27, "E1|0/1". eggPreviewStatus is the native module's last error, if any.
    private static volatile boolean eggPreview;
    private static volatile String eggPreviewStatus="";
    public static boolean eggPreview(){return eggPreview;}
    public static void setEggPreview(boolean on){eggPreview=on;saveSettings();event("egg-preview-setting",on?"ON":"OFF");}
    public static String eggPreviewConfig(){return "E1|"+(eggPreview&&!overlaysHidden?1:0);}
    public static String eggPreviewStatus(){return eggPreview?eggPreviewStatus:"";}
    // Catch chance overlay (on by default) and auto ball (off by default) for manual encounters.
    // autoBallTarget is the chance the cheapest ball must reach, in percent.
    private static volatile boolean catchChanceShown=true, autoBall;
    private static volatile int autoBallTarget=75;
    static final int[] AUTO_BALL_TARGETS={50,65,75,85,95};
    // Auto Throw (off by default) uses the current Throws preferences and selected ball,
    // with Always Hit intrinsic. Auto-Raid keeps its own Excellent/curve policy.
    // Persisted; surfaced to the native owner via C4. Never uses a Master Ball.
    private static volatile boolean autoThrow, autoThrowOnMap, blockNonShiny;
    // Catch preview (on by default): the Caught / broke free / fled toast as soon as the result is
    // known, during Quick catch and Auto throw on the map.
    private static volatile boolean catchPreview=true;
    public static boolean catchPreview(){return catchPreview;}
    public static void setCatchPreview(boolean on){catchPreview=on;if(!on){catchOutcome.invalidate();mapThrowOutcome.invalidate();}saveSettings();event("catch-preview",on?"ON":"OFF");}
    // Auto Lucky Egg / Auto Star Piece (off by default): native uses one whenever that boost is not
    // running and the bag has one, while the map shows. Slot 26, "B1|egg|star".
    private static volatile boolean autoLuckyEgg, autoStarPiece;
    public static boolean autoLuckyEgg(){return autoLuckyEgg;}
    public static void setAutoLuckyEgg(boolean on){autoLuckyEgg=on;saveSettings();event("auto-lucky-egg",on?"ON":"OFF");}
    public static boolean autoStarPiece(){return autoStarPiece;}
    public static void setAutoStarPiece(boolean on){autoStarPiece=on;saveSettings();event("auto-star-piece",on?"ON":"OFF");}
    public static String autoBoostConfig(){return "B1|"+(autoLuckyEgg?1:0)+"|"+(autoStarPiece?1:0);}
    // Conceal username (off by default): replaces the active account's trainer name in game UI text
    // with "PGRazor" or a custom 1..24 alphanumeric name. Slot 30, "U2|enabled|name".
    static final String CONCEAL_USERNAME_DEFAULT="PGRazor";
    static final int CONCEAL_USERNAME_MAX_LEN=24;
    private static volatile boolean concealUsername;
    private static volatile String concealUsernameText=CONCEAL_USERNAME_DEFAULT;
    public static boolean validConcealUsernameText(String value){
        if(value==null||value.isEmpty()||value.length()>CONCEAL_USERNAME_MAX_LEN)return false;
        for(int i=0;i<value.length();i++){char c=value.charAt(i);if(!((c>='0'&&c<='9')||(c>='A'&&c<='Z')||(c>='a'&&c<='z')))return false;}
        return true;
    }
    public static boolean concealUsername(){return concealUsername;}
    public static void setConcealUsername(boolean on){concealUsername=on;saveSettings();event("conceal-username",on?"ON ("+concealUsernameText+")":"OFF");}
    public static String concealUsernameText(){return concealUsernameText;}
    public static void setConcealUsernameText(String value){if(!validConcealUsernameText(value)||value.equals(concealUsernameText))return;concealUsernameText=value;saveSettings();event("conceal-username-text",value);}
    public static String concealUsernameConfig(){return "U2|"+(concealUsername?1:0)+"|"+concealUsernameText;}
    // Bulk transfer any Pokemon (off by default): lets the game's storage multi-select pick shiny, lucky,
    // legendary, mythical and Mega-levelled Pokemon. Native bulk_transfer.cpp, slot 31, "B1|enabled".
    private static volatile boolean bulkTransferSpecials;
    public static boolean bulkTransferSpecials(){return bulkTransferSpecials;}
    public static void setBulkTransferSpecials(boolean on){bulkTransferSpecials=on;saveSettings();event("bulk-transfer",on?"ON":"OFF");}
    public static String bulkTransferConfig(){return "B1|"+(bulkTransferSpecials?1:0);}
    public static boolean catchChanceShown(){return catchChanceShown;}
    public static void setCatchChanceShown(boolean shown){catchChanceShown=shown;saveSettings();event("catch-chance-overlay",shown?"ON":"OFF");}
    public static boolean autoBall(){return autoBall;}
    public static void setAutoBall(boolean on){autoBall=on;saveSettings();event("auto-ball",on?"ON":"OFF");}
    public static int autoBallTarget(){return autoBallTarget;}
    public static void setAutoBallTarget(int percent){autoBallTarget=percent>=1&&percent<=99?percent:75;saveSettings();}
    public static boolean autoThrow(){return autoThrow;}
    public static void setAutoThrow(boolean on){autoThrow=on;if(!on){mapThrowOutcome.invalidate();mapCatchStatus.clear();}saveSettings();event("auto-throw",on?"ON":"OFF");}
    public static boolean autoThrowOnMap(){return autoThrowOnMap;}
    public static void setAutoThrowOnMap(boolean on){autoThrowOnMap=on;if(!on){mapThrowOutcome.invalidate();mapCatchStatus.clear();}saveSettings();event("auto-throw-map",on?"ON":"OFF");}
    /** Block non-shiny: a tapped map Pokémon opens only when its encounter says it is shiny (native shiny_gate.inc). */
    public static boolean blockNonShiny(){return blockNonShiny;}
    public static void setBlockNonShiny(boolean on){blockNonShiny=on;saveSettings();event("block-non-shiny",on?"ON":"OFF");}
    /** Area catch radii in metres; 0 is off. Tapping a Pokémon also catches every Pokémon within it (needs Catch on map). */
    public static final int[] AREA_CATCH_RADII={0,15,30,50};
    private static volatile int areaCatch;
    public static int areaCatch(){return areaCatch;}
    static int validAreaCatch(int m){for(int r:AREA_CATCH_RADII)if(r==m)return m;return 0;}
    public static void setAreaCatch(int m){areaCatch=validAreaCatch(m);saveSettings();event("area-catch",areaCatch+" m");}
    /** Area spin: tapping a PokéStop in range spins it and every other PokéStop in range (the game's 80 m), without opening it. */
    public static final int RADIUS_SPIN_M=80;
    private static volatile boolean radiusSpin;
    public static boolean radiusSpin(){return radiusSpin;}
    public static void setRadiusSpin(boolean on){radiusSpin=on;saveSettings();event("radius-spin-setting",on?"ON":"OFF");}
    /** Show rewards: a short pop-up of what a Area spin batch or a run of catches on the map gave (RewardToast). On by default. */
    private static volatile boolean showRewards=true;
    public static boolean showRewards(){return showRewards;}
    public static void setShowRewards(boolean on){showRewards=on;saveSettings();event("show-rewards",on?"ON":"OFF");}
    /**
     * "C9|show|autoBall|target|berry|safari|autoThrow|cooldownMs|onMap|preview|blockNonShiny|areaM|spinM|rewards". The first six fields keep their C2
     * meaning: berry is the one PGRazor's berry picker will feed on the next throw (0 when the picker is
     * off); the game only sees it at release, so the chance needs it from here. While the overlay is
     * hidden the chance line is off; auto ball keeps running. The safari flag (0/1) is the Go Wild
     * November 2026 "Use Safari Balls in Auto Ball" toggle; it applies only to Mighty Pokemon and the
     * native owner falls back to the normal Auto Ball rules when a permitted Safari Ball is unavailable
     * (null host application => flag off). autoThrow (0/1) is the Auto Throw preference. cooldownMs is
     * the live throw cooldown remaining in milliseconds (Math.max(0, Cooldown.remaining())). onMap applies only while Auto Throw is enabled.
     * preview (0/1) is Catch preview: the native catch observer reports caught/broke-free/fled on its own,
     * independent of Quick catch (off while the overlay is hidden). blockNonShiny (0/1) keeps a tapped
     * non-shiny map Pokémon from opening. areaM is the Area catch radius in metres (0 off); spinM the Area spin reach in metres (0 off, 80 on); rewards is Show rewards (the game's bubbles over spun stops). C9 is always emitted.
     */
    public static String catchChanceConfig(){
        Application app=hostApplication;
        boolean safari=app!=null&&dev.pgrazor.events.EventSettings.wildAutoBallSafari(app);
        // A PokéStop Tour's reward Pokémon is caught where the Tour teleported to: its Auto throw does not wait for the cooldown.
        long cooldownMs=StampRally.catchesRewards()?0:Math.max(0,Cooldown.remaining());
        // Keep global Auto Throw from taking over during a multi-account raid or manual review.
        boolean manualThrow = autoThrow && !StampRally.runsFromRewards() && !MultiAccount.running(MultiAccount.Kind.RAID)
            && !OneShotAutomation.birdPausesWalk();
        return "C9|"+(catchChanceShown&&!overlaysHidden?1:0)+"|"+(autoBall?1:0)+"|"+autoBallTarget+"|"+autoBerry()+"|"+(safari?1:0)+"|"+(manualThrow||PtcImport.settingUp()||AutoRocket.running()||AutoMax.running()||StampRally.catchesRewards()?1:0)+"|"+cooldownMs+"|"+(autoThrowOnMap?1:0)+"|"+(catchPreview&&!overlaysHidden?1:0)+"|"+(blockNonShiny?1:0)+"|"+areaCatch+"|"+(radiusSpin?RADIUS_SPIN_M:0)+"|"+(showRewards?1:0);
    }
    // PvP keep for auto-transfer, per league (0 Great, 1 Ultra, 2 Master): a catch is kept when its
    // stat-product rank is at or below that league's rank for a species in PvPoke's top PVP_META.
    // pvpKeepLeagues has a bit per league that is on; each league keeps its rank while off.
    static final String[] PVP_LEAGUES={"Great League","Ultra League","Master League"};
    static final String[] PVP_RANK_KEYS={"pvpGreatRank","pvpUltraRank","pvpMasterRank"};
    static final int[] PVP_RANKS={10,25,50,100}, PVP_DEFAULT_RANKS={50,10,10};
    static final int PVP_META=150;
    private static volatile int pvpKeepLeagues=3;
    private static final int[] pvpRanks=PVP_DEFAULT_RANKS.clone();
    public static boolean pvpKeep(int league){return league>=0&&league<3&&(pvpKeepLeagues&(1<<league))!=0;}
    public static void setPvpKeep(int league,boolean on){if(league<0||league>=3)return;pvpKeepLeagues=on?pvpKeepLeagues|(1<<league):pvpKeepLeagues&~(1<<league);saveSettings();event("pvp-keep",PVP_LEAGUES[league]+(on?" ON":" OFF"));}
    public static int pvpRank(int league){return league>=0&&league<3?pvpRanks[league]:0;}
    public static void setPvpRank(int league,int rank){if(league<0||league>=3)return;pvpRanks[league]=rank>=1&&rank<=4096?rank:PVP_DEFAULT_RANKS[league];saveSettings();}
    /** "P2|great|ultra|master|meta" for the native transfer check (transport slot 16); 0 = league off. */
    public static String pvpKeepConfig(){return "P2|"+(pvpKeep(0)?pvpRanks[0]:0)+"|"+(pvpKeep(1)?pvpRanks[1]:0)+"|"+(pvpKeep(2)?pvpRanks[2]:0)+"|"+PVP_META;}
    // Skip cutscenes (off by default): the native module bypasses the Pokemon cutscenes and the Team GO
    // Rocket dialogue so they are never drawn. cutsceneSkipStatus is the module's last error, if any.
    private static volatile boolean skipCutscenes;
    private static volatile String cutsceneSkipStatus="";
    public static boolean skipCutscenes(){return skipCutscenes;}
    public static void setSkipCutscenes(boolean on){skipCutscenes=on;saveSettings();event("skip-cutscenes",on?"ON":"OFF");}
    private static volatile boolean friendLevelUpLuckyEgg;
    /** Use a Lucky Egg when a friend level-up to Ultra or Best Friends offers one. */
    public static boolean friendLevelUpLuckyEgg(){return friendLevelUpLuckyEgg;}
    public static void setFriendLevelUpLuckyEgg(boolean on){friendLevelUpLuckyEgg=on;saveSettings();event("friend-level-up-lucky-egg",on?"ON":"OFF");}
    public static String cutsceneSkipStatus(){return skipCutscenes?cutsceneSkipStatus:"";}
    // Account switches can open a prompt before the next task starts or the map becomes usable.
    // Keep this independent of map readiness and the user's general cutscene preference.
    private static boolean automationPrompts(boolean battle) {
        if (MultiAccount.raidPaused()) return false;
        return battle || TrainerTeam.pending()!=null || MultiAccount.running() || EzDailies.running() || AutoGym.running()
            || StampRally.running() || OneShotAutomation.enabled() || GiftBatchSettings.running()
            || Friends.running() || Trade.running() || BatchEvolutionSettings.enabled()
            || ShundoSniper.active() || ShinyScanner.enabled() || GymAutomationSettings.enabled()
            || vgpEnabled || gameRoutesRunning() || engine.walking || autoWalkPlanning || gameRoutesPlanning
            || (autoThrow && autoThrowOnMap) || areaCatch > 0 || radiusSpin || ResearchSettings.automating()
            || autoIncubate || autoTransferEnabled || evolveTransferEnabled || itemTransferEnabled
            || healEnabled || buddyBerry != 0 || autoLuckyEgg || autoStarPiece;
    }
    /**
     * Raw settings for slot 17; native egg presentation uses skipCutscenes OR autoIncubate. Auto Rocket,
     * Auto-Raid and Auto Max skip while they run whatever the setting: their XP and speech screens would
     * otherwise sit over the game until tapped.
     */
    public static String cutsceneSkipConfig(){
        boolean battle = AutoRocket.running() || AutoRaid.running() || AutoMax.running();
        String base=(skipCutscenes||battle?1:0)+"|"+(autoIncubate?1:0)+"|"+(friendLevelUpLuckyEgg?1:0);
        // K5 keeps the onboarding name in its existing slot. K6 enables automation prompt
        // dismissals and preserves the sign-in mode and all three independent settings.
        int signIn=PtcImport.signInMode();String setup=PtcImport.setupName();
        if(!setup.isEmpty())return "K5|"+base+"|"+signIn+"|"+setup;
        if(signIn>0||automationPrompts(battle))return "K6|"+base+"|"+signIn+"|1";
        return "K3|"+base;}
    private static volatile boolean routeGiftExchange;
    public static boolean routeGiftExchange(){return routeGiftExchange;}
    public static void setRouteGiftExchange(boolean on){routeGiftExchange=on;saveSettings();event("route-gift-setting",on?"ON":"OFF");}
    /** True when Mateo gift exchange is active (explicit setting or EZ Button Dailies Daily Route). */
    static boolean mateoEnabled(){return routeGiftExchange||EzDailies.routeRunning();}
    /** Raw setting for transport string slot 24 (native route_gift). */
    // The pin flag follows Send & Open Gifts' "Pin postcards for Vivillon medal" choice.
    public static String routeGiftConfig(){return "M1|"+(mateoEnabled()?1:0)+"|"+(GiftBatchSettings.pinPostcardsDefault()?1:0);}
    // Battery usage (each off by default): the native module draws the 3D view at a lower resolution, caps
    // the game at 20 fps, and turns off shadows, anti-aliasing and far detail, putting the game's own
    // values back when a setting is turned off.
    private static volatile boolean batteryLowRes, batteryFps20, batteryLowQuality, proximityPocketMode, pocketBlackout;
    private static volatile boolean batteryNoWorld;
    public static boolean batteryNoWorld(){return batteryNoWorld;}
    public static void setBatteryNoWorld(boolean on){batteryNoWorld=on;saveSettings();event("battery","hide 3D world "+(on?"ON":"OFF"));}
    public static boolean batteryLowRes(){return batteryLowRes;}
    public static boolean batteryFps20(){return batteryFps20;}
    public static boolean batteryLowQuality(){return batteryLowQuality;}
    public static boolean proximityPocketMode(){return proximityPocketMode;}
    public static boolean pocketBlackout(){return pocketBlackout;}
    public static void setBatteryLowRes(boolean on){batteryLowRes=on;saveSettings();event("battery","lower resolution "+(on?"ON":"OFF"));}
    public static void setBatteryFps20(boolean on){batteryFps20=on;saveSettings();event("battery","20 fps cap "+(on?"ON":"OFF"));}
    public static void setBatteryLowQuality(boolean on){batteryLowQuality=on;saveSettings();event("battery","minimal graphics "+(on?"ON":"OFF"));}
    public static void setProximityPocketMode(boolean on){proximityPocketMode=on;if(!on)pocketBlackout=false;saveSettings();event("battery","proximity pocket mode "+(on?"ON":"OFF"));}
    static void setPocketBlackout(boolean on){pocketBlackout=on;}
    /** "B3|lowRes|fps20|minimalGraphics|blackScreen|noWorld" for the native graphics module (transport slot 20). */
    public static String batteryConfig(){
        StringBuilder s=new StringBuilder("B3|").append(batteryLowRes?1:0).append('|').append(batteryFps20?1:0).append('|').append(batteryLowQuality?1:0).append('|').append((ShundoSniper.dark()||pocketBlackout)?1:0);
        s.append('|').append(batteryNoWorld?1:0);
        return s.toString();}
    // Smart healing (off by default): the native module heals with the cheapest mix of potions and
    // revives. healWhen: 0 after battles, 1 periodically, 2 both. healThreshold: heal below this percent
    // of max HP, 100 = any missing HP. healStatus is the module's last problem or this session's items.
    public static final String[] HEAL_WHEN_LABELS={"After battles","Periodically","After battles & periodically"};
    private static volatile boolean healEnabled,healRevive=true,healFull;
    private static volatile int healWhen,healThreshold=50;
    private static volatile String healStatus="";
    public static boolean healEnabled(){return healEnabled;}
    public static void setHealEnabled(boolean on){healEnabled=on;if(!on)healStatus="";saveSettings();event("smart-heal",(on?"ON ":"OFF ")+healConfig());}
    public static int healWhen(){return healWhen;}
    public static void setHealWhen(int when){healWhen=when>=0&&when<=2?when:0;saveSettings();event("smart-heal","settings "+healConfig());}
    public static int healThreshold(){return healThreshold;}
    /** Next threshold in the cycle 25 -> 50 -> 75 -> 100 (Always) -> 25. */
    public static void cycleHealThreshold(){healThreshold=healThreshold>=100?25:healThreshold+25;saveSettings();event("smart-heal","settings "+healConfig());}
    public static boolean healRevive(){return healRevive;}
    public static void setHealRevive(boolean on){healRevive=on;saveSettings();event("smart-heal","settings "+healConfig());}
    /** Heal fully: use whatever items it takes, instead of saving big potions and revives for big wounds. */
    public static boolean healFull(){return healFull;}
    public static void setHealFull(boolean on){healFull=on;saveSettings();event("smart-heal","settings "+healConfig());}
    public static String healStatus(){return healEnabled?healStatus:"";}
    // Smart battling: one switch, off by default. Native smart_battle.cpp owns all of the behaviour.
    private static volatile boolean smartBattle;
    private static volatile String smartBattleStatus="";
    public static boolean smartBattle(){return smartBattle;}
    public static void setSmartBattle(boolean on){smartBattle=on;if(!on)smartBattleStatus="";saveSettings();event("smart-battle",on?"ON":"OFF");}
    public static String smartBattleStatus(){return smartBattle?smartBattleStatus:"";}
    /** "F2|mode|lineups" for native Smart battling (transport slot 21): 0 off, 1 on, 2 Smart battling off
     *  but Auto Rocket running, so only a short Rocket party is filled to three. lineups: RocketLineups.
     *  Polled while the game runs, so it is also what keeps the line-ups up to date. */
    public static String smartBattleConfig(){
        int mode=smartBattle?1:AutoRocket.running()?2:0;
        if(mode==0)return "F2|0|";
        Application app=hostApplication;
        if(app!=null)RocketLineups.SHARED.refresh(app.getCacheDir());
        return "F2|"+mode+"|"+RocketLineups.SHARED.config();
    }
    /** "H2|enabled|when|threshold|revive|full" for the native healer (transport slot 18). */
    public static String healConfig(){return "H2|"+(healEnabled?1:0)+"|"+healWhen+"|"+healThreshold+"|"+(healRevive?1:0)+"|"+(healFull?1:0);}
    public static void configureQuickBall(boolean configured) {
        synchronized(quickBallLock) {
            quickBallConfigured=configured; quickBallReady=false; ivOwnedReady=false; setThrowReady(false);setMapTapReady(false);
            quickBallStatus=configured ? "Checking successful ball animation support" : "";
        }
        invalidateQuickBallOutcome();
    }
    public static boolean quickBallConfigured() { return quickBallConfigured; }
    public static boolean quickBallReady() { return quickBallConfigured && quickBallReady; }
    public static boolean quickBallEnabled() { return quickBallEnabled; }
    public static String quickBallStatus() { return quickBallStatus; }
    public static void setQuickBallReady(boolean ready,String status) {
        boolean disabled;
        synchronized(quickBallLock) {
            quickBallReady=quickBallConfigured && ready;
            disabled=quickBallEnabled && !quickBallReady;
            if(!quickBallReady){setThrowReady(false);setMapTapReady(false);}
            String text=status==null || status.length()==0 ? (quickBallReady ? "Ready" : "Unavailable") : status;
            quickBallStatus=quickBallConfigured ? text.substring(0,Math.min(text.length(),320)) : "";
        }
        if(!ready)invalidateQuickBallOutcome();
        if(disabled)event("quick-ball-setting","Suspended; saved choice retained");
    }
    public static void setQuickBallEnabled(boolean enabled) {
        boolean changed,actual;
        synchronized(quickBallLock) {
            actual=enabled;
            changed=quickBallEnabled!=actual; quickBallEnabled=actual;
        }
        if(!actual)invalidateQuickBallOutcome();
        saveSettings();
        if(changed)event("quick-ball-setting",actual ? "ON; experimental 20x catch and break-free ball animation; summary screens remain" : "OFF");
    }
    public static boolean quickBallAllowed() {
        return quickBallEnabled && quickBallReady && hostLive();
    }
    public static boolean mapTapReady() { return quickBallReady() && mapTapReady; }
    public static void setMapTapReady(boolean ready) { mapTapReady=ready; if(!ready)mapTapEpoch++; }
    public static int mapTapMode() { return mapTapMode; }
    public static int mapTapEpoch() { return mapTapEpoch; }
    public static void setMapTapMode(int mode) { mapTapEpoch++; mapTapMode=mode>=0 && mode<=3 ? mode : 0; saveSettings(); event("map-tap-mode",""+mapTapMode); }
    public static boolean mapTapAllowed() { return desiredEnabled && mapTapMode!=0 && mapTapReady() && hostLive(); }
    public static void applyMapTap(double latitude,double longitude,int mode,int epoch,double sampledAt) {
        dispatchMapTap(latitude,longitude,mode,epoch,sampledAt,0);
    }
    public static void applyMapScreenTap(double latitude,double longitude,int epoch,long sampledAt,int screenXY) {
        dispatchMapTap(latitude,longitude,3,epoch,sampledAt,screenXY);
    }
    private static void dispatchMapTap(double latitude,double longitude,int mode,int epoch,double sampledAt,int screenXY) {
        double age=SystemClock.elapsedRealtime()-sampledAt;
        if(!Double.isFinite(age)||age<0||age>750)return;
        if(!Double.isFinite(latitude)||!Double.isFinite(longitude)||Math.abs(latitude)>90||Math.abs(longitude)>180)return;
        final long received=SystemClock.elapsedRealtime();
        main.post(() -> {
            if(!mapTapAllowed()||mode!=mapTapMode||epoch!=mapTapEpoch||SystemClock.elapsedRealtime()-received>750)return;
            if(engine.activeRouteToken()!=0){
                mapTapEpoch++; // discard queued taps and any pre-dialog double-tap pairing
                if(pad!=null)pad.confirmStopRoute();
                return; // the accidental tap never becomes a walk or teleport
            }
            if(mode==1){walkFromTap(latitude,longitude,mode);return;}
            if(pad==null)return;
            if(mode==2){pad.confirmMapTeleport(latitude,longitude,mode,epoch);return;}
            if(mode!=3||automationPlanning()||gameRoutesRunning()||catchScreenVisible())return;
            int timeout=android.view.ViewConfiguration.getDoubleTapTimeout();
            int slop=android.view.ViewConfiguration.get(pad.activity).getScaledDoubleTapSlop();
            MapTapSequence.Tap tap=new MapTapSequence.Tap(screenXY,(long)sampledAt,epoch,engine.routeGeneration());
            MapTapSequence.Result result=mapTapSequence.offer(tap,timeout,slop);
            if(result==MapTapSequence.Result.IGNORE)return;
            if(result==MapTapSequence.Result.TELEPORT){pad.confirmMapTeleport(latitude,longitude,mode,epoch);return;}
            // Let the second tap cancel this walk before it can move the camera.
            main.postDelayed(() -> {
                if(!mapTapSequence.consume(tap)||!mapTapAllowed()||mode!=mapTapMode||epoch!=mapTapEpoch||
                        engine.routeGeneration()!=tap.motion||engine.activeRouteToken()!=0||automationPlanning()||
                        gameRoutesRunning()||catchScreenVisible()||SystemClock.elapsedRealtime()-received>750)return;
                walkFromTap(latitude,longitude,mode);
            },timeout);
        });
    }
    private static void walkFromTap(double latitude,double longitude,int mode) {
        walkTo(latitude,longitude);
        event("map-tap-applied",String.format(Locale.US,"mode=%d lat=%.7f lon=%.7f",mode,latitude,longitude));
    }
    public static boolean throwReady() { return quickBallReady() && throwReady; }
    public static void setThrowReady(boolean ready) { throwReady=ready; }
    /** The grade the native throw layer applies: the rating 0-3, or 4-6 while throw variety is on. */
    public static int throwGrade() { return throwVariety>0 ? 3+throwVariety : throwGrade; }
    /** The Throw rating setting: 0 off, 1 Nice, 2 Great, 3 Excellent. */
    public static int throwRating() { return throwGrade; }
    /** Throw variety: 0 off, 1 Excellent & Great, 2 Excellent, Great & Nice, 3 all (with a plain throw). */
    public static int throwVariety() { return throwVariety; }
    public static final String[] THROW_VARIETY_LABELS={"Off","Excellent & Great","Excellent, Great & Nice","All"};
    public static boolean throwCurve() { return throwCurve; }
    public static boolean throwAr() { return throwAr; }
    public static boolean throwArReady() { return throwArReady && throwReady(); }
    public static void setThrowArReady(boolean value) { throwArReady=value; }
    public static void setThrowAr(boolean value) { throwAr=value; saveSettings(); }

    public static void setThrowGrade(int grade) { throwGrade=grade>=0 && grade<=3 ? grade : 0; saveSettings(); event("throw-grade",""+throwGrade); }
    public static void setThrowVariety(int variety) { throwVariety=variety>=0 && variety<=3 ? variety : 0; saveSettings(); event("throw-variety",THROW_VARIETY_LABELS[throwVariety]); }
    public static void setThrowCurve(boolean enabled) { throwCurve=enabled; saveSettings(); event("throw-curve",""+throwCurve); }
    public static boolean throwAlwaysHitReady() { return throwReady() && throwAlwaysHitReady; }
    public static void setThrowAlwaysHitReady(boolean ready) { throwAlwaysHitReady=ready; }
    public static boolean throwAlwaysHit() { return throwAlwaysHit; }
    public static void setThrowAlwaysHit(boolean enabled) { throwAlwaysHit=enabled; saveSettings(); event("throw-always-hit",""+throwAlwaysHit); }
    public static boolean throwAllowed() { return throwReady() && hostLive(); }
    /** Visible text for a natively confirmed outcome; anything else is rejected. */
    static String quickBallOutcomeText(String outcome) { return CatchOutcomeController.text(outcome); }
    /**
     * Queues one short post-catch toast; the queue, its cancellation token and the main-thread
     * display gate are owned by {@link CatchOutcomeController}. A newer outcome or any OFF,
     * readiness, background or connection change discards queued work via {@link #invalidateQuickBallOutcome()}.
     */
    public static boolean quickBallOutcome(String outcome) {
        // One "Transferred" per catch would keep replacing the count of a run of quick map catches.
        long now=SystemClock.elapsedRealtime();
        if("transferred".equals(outcome)&&(mapCatchStatus.streak(now)>=2||mapCatchStatus.catching(now)))return true;
        return catchOutcome.request(outcome);
    }
    private static void invalidateQuickBallOutcome() { catchOutcome.invalidate(); mapThrowOutcome.invalidate(); mapCatchStatus.clear(); }
    public static void configureInteractionDiagnostics(boolean configured) {
        interactionDiagnosticsConfigured=configured; interactionDiagnosticRunning=false;
        interactionTraceRequest.set(false); interactionStopRequest.set(false);
        interactionDiagnosticStatus=configured ? "Catch/spin diagnostics: checking metadata shortly" : "";
    }
    public static boolean interactionDiagnosticsConfigured() { return interactionDiagnosticsConfigured; }
    public static boolean interactionDiagnosticsReady() { return interactionDiagnosticsConfigured && hostLive(); }
    public static boolean interactionDiagnosticRunning() { return interactionDiagnosticRunning; }
    public static boolean interactionTracePending() { return interactionTraceRequest.get(); }
    public static String interactionDiagnosticStatus() { return interactionDiagnosticStatus; }
    public static void interactionDiagnostic(String text) {
        if (!interactionDiagnosticsConfigured) return;
        interactionDiagnosticStatus=text==null ? "" : text.substring(0,Math.min(text.length(),320));
    }
    public static void setInteractionDiagnosticRunning(boolean running) { interactionDiagnosticRunning=running && interactionDiagnosticsConfigured; }
    public static boolean requestInteractionTrace() {
        if (!interactionDiagnosticsReady() || interactionDiagnosticRunning || interactionTraceRequest.get()) return false;
        engine.stop(); saveState(); interactionStopRequest.set(false); interactionTraceRequest.set(true);
        interactionDiagnosticStatus="Capture requested; waiting for observer";
        event("interaction-trace-requested","Stationary capture for60s; fasterSummary="+quickSummaryEnabled());
        return true;
    }
    public static boolean takeInteractionTraceRequest() { return interactionTraceRequest.getAndSet(false) && interactionDiagnosticsReady() && !interactionDiagnosticRunning; }
    public static void requestInteractionStop() { interactionTraceRequest.set(false); interactionStopRequest.set(true); }
    public static boolean takeInteractionStopRequest() { return interactionStopRequest.getAndSet(false) || (interactionDiagnosticRunning && !interactionDiagnosticsReady()); }
    public static boolean desiredEnabled() { return desiredEnabled; }
    public static synchronized void setLocationSpoofing(boolean enabled) {
        gameRoutes.stop("Location mode changed");
        desiredEnabled=enabled; if(!enabled){realLocation=null;realLatitude=Double.NaN;realLongitude=Double.NaN;} mapTapEpoch++; autoWalkPlanning=false;
        engine.pause(); invalidateCameraHeading("Location mode changed");
        restoreRuntime("location-setting"); saveSettings(); saveState();
        event("location-spoofing",enabled?"ON":"OFF; using device location");
    }
    public static synchronized void observeRealCoordinate(boolean latitude,double value) {
        if(desiredEnabled||!Double.isFinite(value)||Math.abs(value)>(latitude?90:180))return;
        if(latitude)realLatitude=value;else realLongitude=value;
        if(Double.isFinite(realLatitude)&&Double.isFinite(realLongitude))
            realLocation=new double[]{realLatitude,realLongitude};
    }
    public static boolean locationKnown(){return desiredEnabled||realLocation!=null;}
    public static double currentLatitude(){double[] fix=realLocation;return desiredEnabled?engine.latitude:fix==null?Double.NaN:fix[0];}
    public static double currentLongitude(){double[] fix=realLocation;return desiredEnabled?engine.longitude:fix==null?Double.NaN:fix[1];}
    public static void configureCameraSteering(boolean configured) {
        synchronized (cameraHeading) {
            cameraSteeringConfigured=configured;
            cameraHeading.invalidate(); stopManualMotion();
        }
    }
    public static boolean cameraSteeringConfigured() { return cameraSteeringConfigured; }
    /** Camera-relative is the only joystick mode; unavailable headings stop input. */
    public static boolean cameraRelative() { return true; }
    public static boolean cameraSteeringRequested() {
        return cameraSteeringConfigured && hostLive();
    }
    public static void updateCameraHeading(double yawDegrees, int cameraId, boolean mapVisible, long ageMillis) {
        synchronized (cameraHeading) {
            long now=SystemClock.elapsedRealtime();
            long sampledAt=ageMillis>=0 && ageMillis<=now ? now-ageMillis : -1;
            updateCameraHeadingLocked(yawDegrees,cameraId,mapVisible,sampledAt,now);
        }
    }
    /** Native CLOCK_BOOTTIME timestamp, rounded down; includes bridge and heading-lock delay. */
    public static void updateCameraHeadingAt(double yawDegrees, int cameraId, boolean mapVisible, long sampledAtMillis) {
        synchronized (cameraHeading) {
            updateCameraHeadingLocked(yawDegrees,cameraId,mapVisible,sampledAtMillis,SystemClock.elapsedRealtime());
        }
    }
    private static void updateCameraHeadingLocked(double yawDegrees,int cameraId,boolean mapVisible,long sampledAtMillis,long now) {
        buddyMapSample=mapVisible&&sampledAtMillis>0&&sampledAtMillis<=now&&now-sampledAtMillis<1500?sampledAtMillis:0;
        joystickMapState.map(mapVisible,sampledAtMillis,now);
        // Expiry is checked before replacement, even if no UI tick observed the gap.
        CameraHeadingState.Sample previous=cameraHeading.sample(now);
        boolean accepted=cameraSteeringRequested() && cameraHeading.updateAt(yawDegrees,cameraId,mapVisible,sampledAtMillis,now);
        if (!accepted) cameraHeading.invalidate();
        CameraHeadingState.Sample current=cameraHeading.sample(now);
        if (cameraRelative() && (!previous.valid || !current.valid || previous.generation!=current.generation)) stopManualMotion();
    }
    public static void invalidateCameraHeading(String reason) {
        buddyMapSample=0;
        joystickMapState.reset();
        synchronized (cameraHeading) {
            cameraHeading.invalidate();
            if (cameraRelative()) stopManualMotion();
        }
    }
    private static void stopManualMotion() { engine.stopManualMotion(); }
    static long beginCameraGesture() {
        synchronized (cameraHeading) {
            return cameraSteeringRequested() ? cameraHeading.beginGesture(SystemClock.elapsedRealtime()) : -1;
        }
    }
    /** Heading validation and input assignment share a lock with asynchronous invalidation. */
    static boolean applyCameraInput(long gesture, double right, double up, long now) {
        synchronized (cameraHeading) {
            CameraSteering.Direction direction=cameraHeading.direction(gesture,right,up,now);
            if (!cameraSteeringRequested() || !direction.valid) { stopManualMotion(); return false; }
            engine.input(direction.east,direction.north); return true;
        }
    }
    static String cameraSteeringStatus() {
        synchronized (cameraHeading) {
            CameraHeadingState.Sample sample=cameraHeading.sample(SystemClock.elapsedRealtime());
            if (!cameraSteeringRequested() || !sample.valid) {
                if (cameraRelative()) stopManualMotion();
                return "Waiting for camera; release and drag again";
            }
            return String.format(Locale.US,"Camera heading %.0f\u00b0; up follows the view",sample.heading);
        }
    }
    public static void configureCameraDiagnostics(boolean configured) {
        cameraDiagnosticsConfigured = configured;
        cameraSampleRequest.set(false);
        cameraDiagnosticRunning = false;
        cameraDiagnosticStatus = configured ? "Camera diagnostic ready" : "";
    }
    public static boolean cameraDiagnosticsConfigured() { return cameraDiagnosticsConfigured; }
    public static boolean cameraDiagnosticsReady() { return cameraDiagnosticsConfigured && hostLive(); }
    public static boolean cameraSamplePending() { return cameraSampleRequest.get() || cameraDiagnosticRunning; }
    public static boolean cameraDiagnosticRunning() { return cameraDiagnosticRunning; }
    public static void setCameraDiagnosticRunning(boolean running) { cameraDiagnosticRunning = running && cameraDiagnosticsConfigured; }
    public static String cameraDiagnosticStatus() { return cameraDiagnosticStatus; }
    public static boolean requestCameraSample() {
        if (!cameraDiagnosticsReady() || cameraSamplePending()) return false;
        if (engine.walking) event("walk-cancelled", "Camera diagnostic requested");
        engine.stop(); saveState();
        cameraDiagnosticStatus = "Camera sample requested (10s)";
        cameraSampleRequest.set(true);
        event("camera-sample-requested", "Stationary sample; desiredEnabled=" + desiredEnabled + "; location override preference unchanged");
        return true;
    }
    public static boolean takeCameraSampleRequest() {
        boolean requested = cameraSampleRequest.getAndSet(false);
        return requested && cameraDiagnosticsReady() && !cameraDiagnosticRunning;
    }
    public static void cameraDiagnostic(String text) {
        if (!cameraDiagnosticsConfigured) return;
        if (text == null || text.length() == 0) text = "Camera diagnostic ready";
        cameraDiagnosticStatus = text.length() > 320 ? text.substring(0, 320) : text;
    }
    public static boolean canEnable() { return desiredEnabled && connected() && (preview || backendReady); }
    public static void connect() {
        engine.pause();
        invalidateCameraHeading("Adapter reconnecting");
        preview = false; backendReady = true;
        instrumented = true;
        connection = "Java location adapter - game acceptance unverified";
        renewLease();
        main.post(() -> restoreRuntime("backend-ready"));
    }
    public static void renewLease() {
        leaseDeadline = android.os.SystemClock.elapsedRealtime() + 8000;
        if(leaseExpired) {
            leaseExpired=false; connection="Java location adapter - game acceptance unverified";
            main.post(() -> { restoreRuntime("heartbeat-restored"); event("heartbeat-restored","Saved preference restored stationary; desiredEnabled="+desiredEnabled); });
        }
    }
    public static void checkLease() {
        if(!connected() && !leaseExpired) { leaseExpired=true; cameraSampleRequest.set(false); invalidateQuickBallOutcome(); invalidateCameraHeading("Connection lost"); engine.pause(); saveState(); connection="Adapter heartbeat late - suspended"; event("heartbeat-expired","Runtime suspended; saved enabled preference unchanged"); }
    }
    public static boolean connected() { return !instrumented || android.os.SystemClock.elapsedRealtime() <= leaseDeadline; }
    /** Shared host gate: foreground, with a ready backend whose connection lease is still live. */
    private static boolean hostLive() { return foreground && backendReady && connected() && AccountProfiles.allowed(); }
    static boolean motionAllowed() {
        return foreground && canEnable() && (preview || AccountProfiles.allowed());
    }
    public static synchronized void begin(Application app) {
        if (registered) return;
        registered = true;
        hostApplication=app;
        vgp.setApplication(app);
        try {
            File dir = new File(app.getFilesDir(), "pgrazor-logs");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create log folder");
            logFile = new File(dir, new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date()) + ".txt");
            log = new PrintWriter(new FileOutputStream(logFile), true);
        } catch (IOException error) { Log.e("PGRazor", "File logging unavailable", error); }
        // Recover recent run tails after a crash without changing or deleting private originals.
        new Thread(() -> recoverRunLogs(app),"pgrazor-log-recovery").start();
        event("session-start", connection);
        AccountProfiles.init(app);
        loadState(app);
        loadSettings(app);
        Cooldown.init(app);
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            // Keep only navigation data, scoped to the same live activity. The old views and
            // their background workers still shut down on pause.
            private final java.util.WeakHashMap<Activity,Pad.Screen> screens=new java.util.WeakHashMap<>();
            public void onActivityResumed(Activity activity) {
                GoogleBrowserAuth.onHostResumed(activity);
                attach(activity);
                Pad.Screen screen=screens.remove(activity);
                if(screen!=null && pad!=null && pad.activity==activity) {
                    try { pad.restoreScreen(screen); }
                    catch(RuntimeException e) { event("screen-restore-error",e.getClass().getSimpleName()); }
                }
            }
            public void onActivityPaused(Activity activity) {
                GoogleBrowserAuth.onHostPaused(activity);
                // The mini window pauses the game's activity but keeps it on screen and running: PGRazor stays on.
                if (PipMode.keeps(activity)) return;
                if (pad != null && pad.activity == activity) {
                    foreground = false; // Stop the independent movement clock before saving any windows.
                    try {
                        Pad.Screen screen=pad.saveScreen();
                        if(screen!=null) screens.put(activity,screen);
                    } catch(RuntimeException e) { event("screen-save-error",e.getClass().getSimpleName()); }
                    pad.close(); pad = null;
                }
            }
            public void onActivityDestroyed(Activity activity) {
                screens.remove(activity);
                if (pad != null && pad.activity == activity) { pad.close(); pad = null; }
            }
            public void onActivityCreated(Activity a, Bundle b) {}
            public void onActivityStarted(Activity a) {}
            // A closed mini window stops the activity without another pause.
            public void onActivityStopped(Activity activity) {
                if (pad != null && pad.activity == activity) { pad.close(); pad = null; }
            }
            public void onActivitySaveInstanceState(Activity a, Bundle b) {}
        });
    }
    /** Opens the attached overlay's settings panel; the standalone preview shortcut uses this. */
    static void openSettings() { if (pad != null) pad.openSettings(); }
    /**
     * Replays a resume that already happened. The rooted injector usually lands after the game's
     * Application - and often after its main activity is already resumed - so the lifecycle
     * callbacks registered in begin() would otherwise stay silent until the next resume and the
     * panel would never appear. Walks the ActivityThread's live activities on a few delays and
     * attaches to whichever host is currently resumed; a no-op when the callbacks catch it first.
     */
    public static void replayMissedResume() {
        Handler main = new Handler(Looper.getMainLooper());
        for (long delay : new long[]{0L, 750L, 2500L}) main.postDelayed(Control::attachResumedActivity, delay);
    }
    private static boolean lateAttachReported;
    private static void attachResumedActivity() {
        try {
            if (pad != null) return;
            Class<?> threadClass = Class.forName("android.app.ActivityThread");
            Object thread = threadClass.getDeclaredMethod("currentActivityThread").invoke(null);
            if (thread == null) { reportLateAttach("no-activity-thread"); return; }
            java.lang.reflect.Field listField = threadClass.getDeclaredField("mActivities");
            listField.setAccessible(true);
            Object list = listField.get(thread);
            Iterable<?> entries;
            if (list instanceof java.util.Map) {
                // ActivityThread.mActivities is an ArrayMap (a Map, not Iterable) on modern Android;
                // values() yields the ActivityClientRecords.
                entries = ((java.util.Map<?, ?>) list).values();
            } else if (list instanceof Iterable) {
                entries = (Iterable<?>) list;
            } else {
                reportLateAttach("mActivities-not-iterable:"+(list==null?"null":list.getClass().getName())); return;
            }
            int records = 0;
            for (Object record : entries) {
                if (record == null) continue;
                records++;
                java.lang.reflect.Field activityField = record.getClass().getDeclaredField("activity");
                activityField.setAccessible(true);
                Object value = activityField.get(record);
                if (!(value instanceof Activity)) continue;
                // Only attach to a host the framework reports as resumed; without the flag we skip
                // the record rather than risk covering a backgrounded activity.
                boolean paused = true;
                for (String name : new String[]{"paused", "isPaused", "mPaused"}) {
                    try {
                        java.lang.reflect.Field flag = record.getClass().getDeclaredField(name);
                        flag.setAccessible(true);
                        paused = flag.getBoolean(record);
                        break;
                    } catch (NoSuchFieldException ignored) { }
                }
                if (paused) continue;
                Activity host = (Activity) value;
                if (host.isFinishing() || host.isDestroyed()) continue;
                if (host instanceof LogActivity || host instanceof GoogleAuthActivity) continue;
                event("late-attach", host.getClass().getName());
                attach(host);
                return;
            }
            reportLateAttach("no-resumed-host records="+records);
        } catch (Throwable failure) {
            // Hidden APIs can shift between releases; the lifecycle callbacks still cover later resumes.
            reportLateAttach("error:"+failure.getClass().getSimpleName()+":"+String.valueOf(failure.getMessage()));
        }
    }
    /** One-shot diagnostic for the late-attach scan; retries would otherwise spam the event log. */
    private static synchronized void reportLateAttach(String detail) {
        if (pad != null || lateAttachReported) return;
        lateAttachReported = true;
        event("late-attach-scan", detail);
    }
    static Pad panelFor(Activity owner) { return pad != null && pad.activity == owner ? pad : null; }
    /** Both Automation entry points and the on-map card use the foreground panel's window. */
    static void openSniper(Activity owner) {
        Pad panel = panelFor(owner);
        if (panel != null) panel.openSniper();
    }
    public static void attach(Activity activity) {
        if (activity instanceof LogActivity || activity instanceof GoogleAuthActivity) return;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (pad != null && pad.activity == activity) return;
        if (pad != null) pad.close();
        foreground = true;
        restoreRuntime("foreground");
        try { pad = new Pad(activity); event("panel-ready", activity.getClass().getName()); }
        catch (RuntimeException error) { suspendForBackground(); event("panel-error", error.toString()); }
    }
    public static void disconnect() {
        engine.pause(); backendReady = false;
        setQuickSummaryReady(false,"Catch summary support disconnected");
        setQuickBallReady(false,"Ball animation support disconnected");
        invalidateCameraHeading("Adapter disconnected");
        cameraSampleRequest.set(false);
        cameraDiagnosticRunning = false;
        if (cameraDiagnosticsConfigured) cameraDiagnosticStatus = "Camera diagnostic unavailable: adapter disconnected";
        saveState();
        connection = "DISCONNECTED - location override off";
        event("disconnected", "Runtime suspended; saved enabled preference unchanged");
    }

    static void autoRaidTravel(long session,long travel,double latitude,double longitude) {
        synchronized(stateLock) { AutoRaid.travel(session,travel,latitude,longitude); }
    }
    static void autoRocketTravel(long session,long travel,double latitude,double longitude) {
        synchronized(stateLock) { AutoRocket.travel(session,travel,latitude,longitude); }
    }
    static void autoMaxTravel(long session,long travel,double latitude,double longitude) {
        synchronized(stateLock) { AutoMax.travel(session,travel,latitude,longitude); }
    }
    static void autoGymTravel(long session,long travel,double latitude,double longitude) {
        synchronized(stateLock) { AutoGym.travel(session,travel,latitude,longitude); }
    }
    static void stampRallyTravel(long session,long travel,double latitude,double longitude) {
        synchronized(stateLock) { StampRally.travel(session,travel,latitude,longitude); }
    }
    public static void teleport(double latitude, double longitude) {
        gameRoutes.stop("Destination changed");
        synchronized (engine) {
            engine.position(latitude, longitude); engine.stop();
            engine.enabled = foreground && canEnable();
        }
        saveState();
    }
    public static void walkTo(double latitude, double longitude) {
        gameRoutes.stop("Manual walking started");
        engine.walkTo(latitude, longitude);
        if (!foreground || !canEnable()) engine.pause();
        saveState();
    }
    public static void walkRoute(double[][] waypoints) { walkRoute(waypoints, false); }
    /** As {@link #walkRoute(double[][])}, but a looping route repeats from its first stop; same lifecycle/save/readiness. */
    public static void walkRoute(double[][] waypoints, boolean loop) {
        gameRoutes.stop("Another route started");
        engine.walkRoute(waypoints, loop);
        stampGpxLoop(loop,waypoints);
        if (!foreground || !canEnable()) engine.pause();
        saveState();
    }
    // Only an explicit Auto Walk may keep advancing without fresh UI decisions. A replacement
    // walk, joystick input, teleport or cancellation changes the engine generation.
    private static long autoWalkToken;
    static boolean ownsAutoWalk() {
        synchronized (engine) { return autoWalkToken != 0 && autoWalkToken == engine.activeRouteToken(); }
    }
    static void startAutoWalkLeg(double[][] waypoints,boolean loop) {
        if(!motionAllowed())throw new IllegalArgumentException("Location adapter is not ready");
        gameRoutes.stop("Autowalk started");
        synchronized (engine) {
            engine.walkRoute(waypoints,loop);
            autoWalkToken=engine.activeRouteToken();
        }
        stampGpxLoop(loop,waypoints);
        saveState();
    }
    public static void startAutoWalk(double[][] waypoints,boolean loop) {
        startAutoWalkLeg(waypoints,loop);
        event("autowalk-started","stops="+waypoints.length+" loop="+loop+" speed="+engine.speedKmh);
    }
    /** An explicit speed change must preserve the active route and its owner, including at zero. */
    static void setWalkSpeed(double kmh) {
        engine.speed(kmh);
        saveState();
        event("walking-speed", kmh + " km/h");
    }
    public static double cycleWalkSpeed() {
        double[] presets={0,9.3,16,30};double next=0;
        synchronized(engine){for(int i=0;i<presets.length;i++)if(Math.abs(engine.speedKmh-presets[i])<0.001){next=presets[(i+1)%presets.length];break;}engine.speed(next);}
        saveState();return next;
    }
    public static void suspendForBackground() {
        TrainerTeam.reset();
        gameRoutes.stop("App left foreground; check the active in-game Route before restarting");
        updateRouteHistory(true);
        gameRoutesPlanning=false;gameRoutes.setPlanning(false);
        requestInteractionStop();
        OneShotAutomation.reset();
        AutoRaid.reset();
        AutoRocket.reset();
        AutoMax.reset();
        AutoGym.reset();
        StampRally.reset();
        GiftBatchSettings.reset();Friends.reset();Trade.reset();AccountSwitcher.reset();
        EzDailies.reset();
        foreground = false; autoWalkPlanning=false;mapPoiOpen=false;mapPoiLeaseAt=0;mapPoiSnapshot="";mapPoiAt=0; mapTapEpoch++; invalidateQuickBallOutcome(); cameraSampleRequest.set(false); invalidateCameraHeading("App backgrounded");
        // Losing the foreground switches VGP off, clears any target, and never auto-resumes.
        vgp.suspend();
        engine.pause(); saveState();
        // Best effort: give any queued settings a bounded window to reach disk before a possible kill.
        // Writes already run off-thread, so this only waits briefly; failures are logged, never thrown.
        try { flushSettings(SETTINGS_BACKGROUND_FLUSH_MS); }
        catch (IOException pending) { event("settings-save-error",pending.toString()); }
    }
    private static void restoreRuntime(String reason) {
        if (!registered) return;
        LocationState.capture(engine, desiredEnabled).restoreStationary(engine, canEnable(), foreground);
        event("state-activation", reason + "; desiredEnabled=" + desiredEnabled + "; runtimeEnabled=" + engine.enabled + "; stationary");
    }

    /** A moving checkpoint is queued at most once per second; explicit controls call saveState directly. */
    public static void checkpoint(long now) {
        if (now - lastCheckpoint < 1000) return;
        lastCheckpoint = now;
        if (!checkpointPending.compareAndSet(false, true)) return;
        stateWriter.execute(() -> { try { saveState(); } finally { checkpointPending.set(false); } });
    }
    public static void saveState() {
        synchronized (stateLock) {
            if (stateFile == null) return;
            FileOutputStream out = null;
            StrictMode.ThreadPolicy policy = StrictMode.allowThreadDiskWrites();
            try {
                String encoded = LocationState.capture(engine, desiredEnabled).encode();
                if (encoded.equals(lastSaved)) return;
                out = stateFile.startWrite();
                out.write(encoded.getBytes(StandardCharsets.UTF_8));
                stateFile.finishWrite(out); out = null;
                lastSaved = encoded;
                if (stateWriteFailed) { stateWriteFailed = false; event("state-save-restored", "Location checkpoints are being saved again"); }
            } catch (IOException | RuntimeException error) {
                if (out != null) stateFile.failWrite(out);
                if (!stateWriteFailed) { stateWriteFailed = true; event("state-save-error", error.toString()); }
            } finally { StrictMode.setThreadPolicy(policy); }
        }
    }
    private static void loadState(Application app) {
        synchronized (stateLock) {
            stateFile = new AtomicFile(AccountProfiles.file(app, AccountProfiles.LOCATION_FILE));
            LocationState state = LocationState.defaults();
            String source = "defaults";
            StrictMode.ThreadPolicy policy = StrictMode.allowThreadDiskReads();
            try (FileInputStream in = stateFile.openRead()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[LocationState.MAX_RECORD_LENGTH + 1];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    bytes.write(buffer, 0, read);
                    if (bytes.size() > LocationState.MAX_RECORD_LENGTH) throw new IOException("Oversized location state");
                }
                state = LocationState.decode(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                lastSaved = state.encode(); source = "saved";
            } catch (FileNotFoundException missing) {
                // First install has an enabled preference, but runtime remains gated by readiness.
            } catch (IOException | RuntimeException error) {
                event("state-load-error", "Using defaults: " + error);
            } finally { StrictMode.setThreadPolicy(policy); }
            // The spoofing preference is loaded from settings; coordinates restore stationary.
            state.restoreStationary(engine, false, false);
            event("state-restored", String.format(Locale.US,"source=%s lat=%.7f lon=%.7f speedKmh=%.2f bearing=%.2f desiredEnabled=%s; awaiting ready foreground; movement stopped",source,state.latitude,state.longitude,state.speedKmh,state.bearing,desiredEnabled));
        }
        saveState();
    }
    private static boolean darkTheme=true, acrylicUi=false, quickMenuIconsOnly=false, joystickVisible=true;
    // Visibility only. Bits are stable menu-entry IDs, independent of feature settings.
    private static volatile int quickMenuHidden;
    public static boolean acrylicUi(){return acrylicUi;}
    public static void setAcrylicUi(boolean value){if(acrylicUi==value)return;acrylicUi=value;saveSettings();}
    public static boolean quickMenuIconsOnly(){return quickMenuIconsOnly;}
    public static void setQuickMenuIconsOnly(boolean value){if(quickMenuIconsOnly==value)return;quickMenuIconsOnly=value;saveSettings();}
    public static int quickMenuHidden(){return quickMenuHidden;}
    public static boolean quickMenuVisible(int bit){return (quickMenuHidden&bit)==0;}
    public static void setQuickMenuVisible(int bit,boolean visible){
        if(bit<=0||bit>262144||(bit&(bit-1))!=0)return;
        quickMenuHidden=visible?quickMenuHidden&~bit:quickMenuHidden|bit;
        saveSettings();
    }
    // Entry order as entry IDs (bit positions above), each once. Settings always stays last.
    public static final int QUICK_MENU_ENTRIES=19;
    // The fixed Settings shortcut also occupies a row.
    public static final int QUICK_MENU_DEFAULT_ROWS=10, QUICK_MENU_MAX_ROWS=QUICK_MENU_ENTRIES+1;
    private static volatile int quickMenuRows=QUICK_MENU_DEFAULT_ROWS;
    public static int quickMenuRows(){return quickMenuRows;}
    public static void setQuickMenuRows(int value){
        if(value<1||value>QUICK_MENU_MAX_ROWS||value==quickMenuRows)return;
        quickMenuRows=value;
        saveSettings();
    }
    private static volatile int[] quickMenuOrder=parseQuickMenuOrder("");
    public static int[] quickMenuOrder(){return quickMenuOrder.clone();}
    public static void setQuickMenuOrder(int[] order){quickMenuOrder=normalQuickMenuOrder(order);saveSettings();}
    /** Parses a saved order. Unknown or repeated IDs are dropped; missing ones (new entries) follow in default order. */
    static int[] parseQuickMenuOrder(String saved){
        int[] parsed=new int[QUICK_MENU_ENTRIES];int n=0;
        if(saved!=null&&!saved.isEmpty())for(String part:saved.split(",",-1)){
            if(n==parsed.length)break;
            try{parsed[n]=Integer.parseInt(part.trim());n++;}catch(NumberFormatException skip){}
        }
        return normalQuickMenuOrder(java.util.Arrays.copyOf(parsed,n));
    }
    private static int[] normalQuickMenuOrder(int[] order){
        int[] out=new int[QUICK_MENU_ENTRIES];boolean[] seen=new boolean[QUICK_MENU_ENTRIES];int n=0;
        if(order!=null)for(int id:order)if(id>=0&&id<QUICK_MENU_ENTRIES&&!seen[id]){seen[id]=true;out[n++]=id;}
        for(int id=0;id<QUICK_MENU_ENTRIES;id++)if(!seen[id])out[n++]=id;
        return out;
    }
    private static String quickMenuOrderText(){
        StringBuilder s=new StringBuilder();for(int id:quickMenuOrder){if(s.length()>0)s.append(',');s.append(id);}
        return s.toString();
    }
    private static volatile int uiScalePercent=100;
    private static volatile int settingsScalePercent=100;
    public static int settingsScalePercent(){return settingsScalePercent;}
    private static boolean validSettingsScale(int value){return value>=70&&value<=120&&value%10==0;}
    public static void setSettingsScalePercent(int value){
        if(!validSettingsScale(value)||value==settingsScalePercent)return;
        settingsScalePercent=value;
        saveSettings();
    }
    public static int uiScalePercent(){return uiScalePercent;}
    public static void setUiScalePercent(int value){if(value!=25&&value!=50&&value!=75&&value!=100)return;uiScalePercent=value;saveSettings();}
    static final int JOYSTICK_RADIUS_AUTO=0, JOYSTICK_RADIUS_MIN=32, JOYSTICK_RADIUS_MAX=96, JOYSTICK_RADIUS_DEFAULT=56;
    private static volatile int joystickRadius=JOYSTICK_RADIUS_AUTO;
    public static boolean validJoystickRadius(int dp){return dp==JOYSTICK_RADIUS_AUTO||(dp>=JOYSTICK_RADIUS_MIN&&dp<=JOYSTICK_RADIUS_MAX);}
    public static int joystickRadius(){return joystickRadius;}
    public static boolean joystickScalesWithUi(){return joystickRadius==JOYSTICK_RADIUS_AUTO;}
    public static int effectiveJoystickRadius(){return joystickRadius==JOYSTICK_RADIUS_AUTO?JOYSTICK_RADIUS_DEFAULT:joystickRadius;}
    public static void setJoystickRadius(int dp){if(!validJoystickRadius(dp)||dp==joystickRadius)return;joystickRadius=dp;saveSettings();event("joystick-radius",dp==JOYSTICK_RADIUS_AUTO?"auto":dp+"dp");}
    public static boolean darkTheme(){return darkTheme;}
    private static volatile boolean idleWalking;
    public static boolean idleWalking(){return idleWalking;}
    public static void setIdleWalking(boolean value){
        idleWalking=value;engine.setIdleWalking(value);saveSettings();
    }
    /** UI-facing decisions stay on the main thread. Only MotionLoop advances the position. */
    static void tickAutomations(boolean joystickHeld){
        OneShotAutomation.tick(joystickHeld);
        AutoRaid.tick(joystickHeld);
        AutoRocket.tick(joystickHeld);
        AutoMax.tick(joystickHeld);
        AutoGym.tick(joystickHeld);
        AutoWalkDynamic.tick(joystickHeld);
        StampRally.tick(joystickHeld);
        EzDailies.tick(joystickHeld);
        MultiAccount.tick();
        PtcImport.tick();
        LiveShare.tick();
        engine.setIdleWalkingAllowed(hostLive()&&desiredEnabled&&!joystickHeld&&!OneShotAutomation.idleBlocked()&&!MultiAccount.running(MultiAccount.Kind.RAID)&&!AutoRaid.running()&&!AutoRocket.running()&&!AutoMax.running()&&!AutoGym.running()&&!StampRally.running()
            &&!autoWalkPlanning&&!gameRoutesPlanning&&!gameRoutes.running()&&!EzDailies.passActive()
            &&!cameraSamplePending()&&!interactionDiagnosticRunning());
    }
    public static boolean joystickVisible(){return joystickVisible;}
    /** Preserve the preference across menus; transient map frames must not reveal the overlay. */
    private static final JoystickVisibilityState joystickMapState=new JoystickVisibilityState();
    // The map's own buttons showed at least once in this process. A boot that stalls behind the loading
    // screen never shows them, although location, items and the map camera all report ready.
    private static volatile boolean mapShownOnce,mapShownUnknown;
    static boolean mapShown(){return mapShownOnce||mapShownUnknown;}
    // The camera can still see the world behind a full-screen recap. Require fresh menu evidence
    // as well, independently of whether the player chose to display the joystick.
    static boolean incenseMapReady(){
        return batteryNoWorld||mapShownUnknown?automationMapReady():joystickMapState.visible(SystemClock.elapsedRealtime());
    }
    static boolean joystickOnMap(){
        return joystickVisible&&desiredEnabled&&(preview||(hostLive()&&joystickMapState.visible(SystemClock.elapsedRealtime())));
    }
    public static void setDarkTheme(boolean value){darkTheme=value;saveSettings();}
    public static void setJoystickVisible(boolean value){joystickVisible=value;saveSettings();}
    private static void loadSettings(Application app) {
        TrainerTeam.reset();
        OneShotAutomation.reset();
        AutoRaid.reset();
        AutoRocket.reset();
        AutoMax.reset();
        AutoGym.reset();
        StampRally.reset();
        GiftBatchSettings.reset();Friends.reset();Trade.reset();AccountSwitcher.reset();
        EzDailies.reset();
        BatchEvolutionSettings.reset();
        synchronized(stateLock) {
            if(settingsFile==null) {
                // Create the destination and its writer once so the sink can close over a stable
                // target; only retargetSettings (deleting the main account) changes it within a process.
                settingsFile=new AtomicFile(AccountProfiles.file(app,"pgrazor-settings-v1.properties"));
                final AtomicFile target=settingsFile;
                settingsWriter=new SettingsWriter(settingsIo,snapshot->writeSettings(target,snapshot),
                                                  error->event("settings-save-error",error.toString()));
            }
            // A reload must reflect every queued write for this file, never a half-finished one.
            try { settingsWriter.flush(SETTINGS_FLUSH_MS); }
            catch(IOException pending) { event("settings-load-error","Pending save not flushed: "+pending); return; }
            StrictMode.ThreadPolicy policy=StrictMode.allowThreadDiskReads();
            quickMenuHidden=0;quickMenuOrder=parseQuickMenuOrder("");acrylicUi=false;quickMenuIconsOnly=false;
            quickMenuRows=QUICK_MENU_DEFAULT_ROWS;
            joystickRadius=JOYSTICK_RADIUS_AUTO;
            idleWalking=false;engine.setIdleWalking(false);
            incenseBirdAuto=false; // A profile with no settings file starts with manual throws.
            SmartCatchSettings.read(new Properties());
            GymAutomationSettings.read(new Properties());
            AutoRaid.read(new Properties());
            AutoRocket.read(new Properties());
            AutoMax.read(new Properties());
            AutoGym.read(new Properties());
            EzDailies.read(new Properties());
            GiftBatchSettings.read(new Properties());
            BuddyEmotionSettings.read(new Properties());
            ResearchSettings.read(new Properties());
            ShundoSniper.read(new Properties());
            ShinyScanner.read(new Properties());
            PokemonDumpSettings.reset();
            try(FileInputStream in=settingsFile.openRead()) {
                Properties p=new Properties(); p.load(in);
                SmartCatchSettings.read(p);
                GymAutomationSettings.read(p);
                AutoRaid.read(p);
                AutoRocket.read(p);
                AutoMax.read(p);
                AutoGym.read(p);
                EzDailies.read(p);
                GiftBatchSettings.read(p);
                BuddyEmotionSettings.read(p);
                ResearchSettings.read(p);
                ShundoSniper.read(p);
                ShinyScanner.read(p);
                desiredEnabled=Boolean.parseBoolean(p.getProperty("locationSpoofing","true"));
                darkTheme=Boolean.parseBoolean(p.getProperty("darkTheme","true"));
                acrylicUi=Boolean.parseBoolean(p.getProperty("acrylicUi","false"));
                quickMenuIconsOnly=Boolean.parseBoolean(p.getProperty("quickMenuIconsOnly","false"));
                quickMenuHidden=boundedSetting(p,"quickMenuHidden",524287);
                quickMenuRows=boundedSetting(p,"quickMenuRows",QUICK_MENU_MAX_ROWS);
                if(quickMenuRows==0)quickMenuRows=QUICK_MENU_DEFAULT_ROWS;
                quickMenuOrder=parseQuickMenuOrder(p.getProperty("quickMenuOrder",""));
                try{uiScalePercent=Integer.parseInt(p.getProperty("uiScalePercent","100"));}catch(NumberFormatException invalid){uiScalePercent=100;}
                if(uiScalePercent!=25&&uiScalePercent!=50&&uiScalePercent!=75&&uiScalePercent!=100)uiScalePercent=100;
                int scale;
                try{scale=Integer.parseInt(p.getProperty("settingsScalePercent","100"));}catch(NumberFormatException invalid){scale=100;}
                settingsScalePercent=validSettingsScale(scale)?scale:100;
                try{joystickRadius=Integer.parseInt(p.getProperty("joystickRadius",String.valueOf(JOYSTICK_RADIUS_AUTO)));}catch(NumberFormatException invalid){joystickRadius=JOYSTICK_RADIUS_AUTO;}
                if(!validJoystickRadius(joystickRadius))joystickRadius=JOYSTICK_RADIUS_AUTO;
                joystickVisible=Boolean.parseBoolean(p.getProperty("joystickVisible","true"));
                idleWalking=Boolean.parseBoolean(p.getProperty("idleWalking","false"));engine.setIdleWalking(idleWalking);
                cooldownOverlay=Boolean.parseBoolean(p.getProperty("cooldownOverlay","false"));
                skipTeleportConfirm=Boolean.parseBoolean(p.getProperty("skipTeleportConfirm","false"));
                incenseBirdAuto=Boolean.parseBoolean(p.getProperty("incenseBirdAuto","false"));
                localTimeOverlay=Boolean.parseBoolean(p.getProperty("localTimeOverlay","false"));
                encounterCounter=Boolean.parseBoolean(p.getProperty("encounterCounter","true"));encounterOverlay=Boolean.parseBoolean(p.getProperty("encounterOverlay","false"));
                quickSummaryEnabled=Boolean.parseBoolean(p.getProperty("autoDismiss","false"));
                spawnBooster=Boolean.parseBoolean(p.getProperty("spawnBooster","false"));
                try{giftOptions=Integer.parseInt(p.getProperty("giftOptions","0"));}catch(NumberFormatException ignored){giftOptions=0;}
                if(giftOptions<0||giftOptions>7)giftOptions=0;
                // VGP active state is runtime only: always start OFF, ignoring any legacy persisted vgpEnabled.
                autoIncubate=Boolean.parseBoolean(p.getProperty("autoIncubate","false"));
                incubateLongest=Boolean.parseBoolean(p.getProperty("incubateLongest","false"));
                vgpEnabled=false;vgp.clearTarget();
                vgpOverlay=Boolean.parseBoolean(p.getProperty("vgpOverlay","false"));
                vgpStatusOverlay=Boolean.parseBoolean(p.getProperty("vgpStatusOverlay","true"));
                vgpStopOnCooldown=Boolean.parseBoolean(p.getProperty("vgpStopOnCooldown","false"));
                try{int m=Integer.parseInt(p.getProperty("vgpTimerMinutes","0"));vgpTimerMinutes=validVgpTimer(m)?m:0;}catch(NumberFormatException ignored){vgpTimerMinutes=0;}
                vgp.setTimer(vgpTimerMinutes);
                try{vgpOptions=Integer.parseInt(p.getProperty("vgpOptions","3"))&15;}catch(NumberFormatException ignored){vgpOptions=3;}
                try{buddyBerry=Integer.parseInt(p.getProperty("buddyBerry","0"));}catch(NumberFormatException ignored){buddyBerry=0;}
                if(buddyBerry!=701&&buddyBerry!=703&&buddyBerry!=705&&buddyBerry!=706&&buddyBerry!=707)buddyBerry=0;
                int legacyBerry;try{legacyBerry=Integer.parseInt(p.getProperty("autoBerry","0"));}catch(NumberFormatException ignored){legacyBerry=0;}
                if(!BerryPriority.validId(legacyBerry))legacyBerry=0;
                berryPriority=BerryPriority.migrate(p.getProperty("berryPriority",legacyBerry==0?"":String.valueOf(legacyBerry)));
                try{BerryPriority.parse(berryPriority);}catch(IllegalArgumentException invalid){berryPriority="";}
                // Migration: installs that had an active berry keep the overlay enabled; otherwise it defaults off.
                encounterBerryEnabled=Boolean.parseBoolean(p.getProperty("encounterBerry",String.valueOf(!berryPriority.isEmpty())));
                try{battleOptions=Integer.parseInt(p.getProperty("battleOptions","0"));}catch(NumberFormatException ignored){battleOptions=0;}
                if(battleOptions<0||battleOptions>1023)battleOptions=0;
                gymRepeatEnabled=Boolean.parseBoolean(p.getProperty("gymRepeatEnabled","false"));
                raidPremiumCatch=Boolean.parseBoolean(p.getProperty("raidPremiumCatch","false"));
                pinapGuaranteedCatches=Boolean.parseBoolean(p.getProperty("pinapGuaranteedCatches","false"));
                scatterbugPinap=Boolean.parseBoolean(p.getProperty("scatterbugPinap","false"));
                try{rocketOptions=Integer.parseInt(p.getProperty("rocketOptions","0"));}catch(NumberFormatException ignored){rocketOptions=0;}
                if(rocketOptions<0||rocketOptions>7)rocketOptions=0;
                try{pvpOptions=Integer.parseInt(p.getProperty("pvpOptions","0"));}catch(NumberFormatException ignored){pvpOptions=0;}
                if(pvpOptions!=0&&pvpOptions!=1)pvpOptions=0;
                itemTransferEnabled=Boolean.parseBoolean(p.getProperty("itemTransfer","false"));
                itemRules=p.getProperty("itemRules","");itemLimits=p.getProperty("itemLimits","");itemCatalog=p.getProperty("itemCatalog","");
                if(!validItemRules(itemRules)||!validItemRules(itemLimits)){itemTransferEnabled=false;itemRules="";itemLimits="";}
                quickSpinEnabled=Boolean.parseBoolean(p.getProperty("quickSpin","false"));
                autoTransferEnabled=Boolean.parseBoolean(p.getProperty("autoTransfer","false"));
                try { transferProtect=Integer.parseInt(p.getProperty("transferProtect",String.valueOf(DEFAULT_TRANSFER_PROTECT))); if(transferProtect<0||transferProtect>TRANSFER_PROTECTION_MASK)transferProtect=DEFAULT_TRANSFER_PROTECT; } catch(NumberFormatException e){transferProtect=DEFAULT_TRANSFER_PROTECT;}
                // Keep shadow Pokemon (bit 256) arrived later: settings saved before it keep shadows too.
                if(p.getProperty("transferProtectShadow")==null)transferProtect|=256;
                // Keep Dynamax (512) and Keep Gigantamax (1024) arrived later still: older settings keep both.
                if(p.getProperty("transferProtectMax")==null)transferProtect|=1536;
                // "Keep event / costume" (bit 2) was one option before costume got its own bit (7):
                // settings saved before the split keep costumes whenever they kept events.
                if(p.getProperty("transferProtectSplit")==null&&(transferProtect&4)!=0)transferProtect|=128;
                // Before the split, the legendary rule also protected Meltan.
                if(p.getProperty("transferProtectMeltan")==null&&(transferProtect&1)!=0)transferProtect|=TRANSFER_KEEP_MELTAN;
                try { transferKeepIv=Integer.parseInt(p.getProperty("transferKeepIv",String.valueOf(TRANSFER_KEEP_IV_DEFAULT))); if(!validTransferKeepIv(transferKeepIv))transferKeepIv=TRANSFER_KEEP_IV_DEFAULT; } catch(NumberFormatException e){transferKeepIv=TRANSFER_KEEP_IV_DEFAULT;}
                try { transferKeepLevel=Integer.parseInt(p.getProperty("transferKeepLevel","0")); if(!validTransferKeepLevel(transferKeepLevel))transferKeepLevel=0; } catch(NumberFormatException e){transferKeepLevel=0;}
                try { transferShinyMinIv=Integer.parseInt(p.getProperty("transferShinyMinIv","0")); if(!validTransferShinyMinIv(transferShinyMinIv))transferShinyMinIv=0; } catch(NumberFormatException e){transferShinyMinIv=0;}
                transferKeepAll=Boolean.parseBoolean(p.getProperty("transferKeepAll","false"));
                transferOverlayEnabled=Boolean.parseBoolean(p.getProperty("transferOverlay","false"));
                if(!transferOverlayEnabled)transferKeepAll=false; // no button, no hidden Keep all
                boolean[] keepDamaged=new boolean[1];
                transferKeepSpecies=normalizeKeepSpecies(p.getProperty("transferKeepSpecies",""),keepDamaged);
                // Fail safe: a corrupt keep list must not let auto transfer drop a species the user meant
                // to keep. Disable the master even with Keep All on, so toggling it off stays safe.
                if(keepDamaged[0])autoTransferEnabled=false;
                // Evolve before transferring. A corrupt mode/stages/species disables the feature so a
                // damaged config can never auto-evolve or transfer against the user's intent.
                evolveTransferEnabled=Boolean.parseBoolean(p.getProperty("evolveTransferEnabled","false"));
                String evolveEnabledText=p.getProperty("evolveTransferEnabled","false");
                boolean evolveCorrupt=!(evolveEnabledText.equals("true")||evolveEnabledText.equals("false"));
                try{evolveTransferMode=Integer.parseInt(p.getProperty("evolveTransferMode","0"));}catch(NumberFormatException invalid){evolveTransferMode=0;evolveCorrupt=true;}
                if(evolveTransferMode<0||evolveTransferMode>2){evolveTransferMode=0;evolveCorrupt=true;}
                try{evolveTransferStages=Integer.parseInt(p.getProperty("evolveTransferStages","1"));}catch(NumberFormatException invalid){evolveTransferStages=1;evolveCorrupt=true;}
                if(evolveTransferStages!=1&&evolveTransferStages!=2){evolveTransferStages=1;evolveCorrupt=true;}
                try{evolveTransferMaxCandy=Integer.parseInt(p.getProperty("evolveTransferMaxCandy","0"));}catch(NumberFormatException invalid){evolveTransferMaxCandy=0;evolveCorrupt=true;}
                if(!validEvolveTransferMaxCandy(evolveTransferMaxCandy)){evolveTransferMaxCandy=0;evolveCorrupt=true;}
                boolean[] evolveDamaged=new boolean[1];
                evolveTransferSpecies=normalizeKeepSpecies(p.getProperty("evolveTransferSpecies",""),evolveDamaged);
                if(evolveCorrupt||evolveDamaged[0]){evolveTransferEnabled=false;autoTransferEnabled=false;}
                ivCatchEnabled=Boolean.parseBoolean(p.getProperty("ivCatch","true"));
                ivOwnedEnabled=Boolean.parseBoolean(p.getProperty("ivOwned","false"));
                int catchFormat=boundedSetting(p,"ivCatchFormat",4),ownedFormat=boundedSetting(p,"ivOwnedFormat",4);
                ivCatchFormat=catchFormat>0?catchFormat:2;ivOwnedFormat=ownedFormat>0?ownedFormat:2;
                storageIvMode=boundedSetting(p,"storageIv",4);
                catchChanceShown=Boolean.parseBoolean(p.getProperty("catchChance","true"));catchPreview=Boolean.parseBoolean(p.getProperty("catchPreview","true"));
                autoLuckyEgg=Boolean.parseBoolean(p.getProperty("autoLuckyEgg","false"));autoStarPiece=Boolean.parseBoolean(p.getProperty("autoStarPiece","false"));eggPreview=Boolean.parseBoolean(p.getProperty("eggPreview","false"));autoBall=Boolean.parseBoolean(p.getProperty("autoBall","false"));
                autoThrow=Boolean.parseBoolean(p.getProperty("autoThrow","false"));
                autoThrowOnMap=Boolean.parseBoolean(p.getProperty("autoThrowOnMap","false"));
                blockNonShiny=Boolean.parseBoolean(p.getProperty("blockNonShiny","false"));
                areaCatch=validAreaCatch(boundedSetting(p,"areaCatch",100));
                radiusSpin=Boolean.parseBoolean(p.getProperty("radiusSpin","false"));showRewards=Boolean.parseBoolean(p.getProperty("showRewards","true"));
                int target=boundedSetting(p,"autoBallTarget",99);autoBallTarget=target>0?target:75;
                pvpKeepLeagues=p.getProperty("pvpKeepLeagues")==null?3:boundedSetting(p,"pvpKeepLeagues",7);
                skipCutscenes=Boolean.parseBoolean(p.getProperty("skipCutscenes","false"));
                friendLevelUpLuckyEgg=Boolean.parseBoolean(p.getProperty("friendLevelUpLuckyEgg","false"));
                concealUsername=Boolean.parseBoolean(p.getProperty("concealUsername","false"));
                bulkTransferSpecials=Boolean.parseBoolean(p.getProperty("bulkTransferSpecials","false"));
                String savedConceal=p.getProperty("concealUsernameText",CONCEAL_USERNAME_DEFAULT);
                concealUsernameText=validConcealUsernameText(savedConceal)?savedConceal:CONCEAL_USERNAME_DEFAULT;
                routeGiftExchange=Boolean.parseBoolean(p.getProperty("routeGiftExchange","false"));
                batteryLowRes=Boolean.parseBoolean(p.getProperty("batteryLowRes","false"));
                batteryFps20=Boolean.parseBoolean(p.getProperty("batteryFps20","false"));
                batteryLowQuality=Boolean.parseBoolean(p.getProperty("batteryLowQuality","false"));
                batteryNoWorld=Boolean.parseBoolean(p.getProperty("batteryNoWorld","false"));
                proximityPocketMode=Boolean.parseBoolean(p.getProperty("proximityPocketMode","false"));
                healEnabled=Boolean.parseBoolean(p.getProperty("smartHealEnabled","false"));
                smartBattle=Boolean.parseBoolean(p.getProperty("smartBattle","false"));
                healRevive=Boolean.parseBoolean(p.getProperty("smartHealRevive","true"));
                healFull=Boolean.parseBoolean(p.getProperty("smartHealFull","false"));
                healWhen=boundedSetting(p,"smartHealWhen",2);
                int threshold=boundedSetting(p,"smartHealThreshold",100);healThreshold=threshold==25||threshold==50||threshold==75||threshold==100?threshold:50;
                for(int i=0;i<3;i++){int rank=boundedSetting(p,PVP_RANK_KEYS[i],4096);pvpRanks[i]=rank>0?rank:PVP_DEFAULT_RANKS[i];}
                int format=boundedSetting(p,"storageIvFormat",4);storageIvFormat=format>0?format:storageIvMode>0?storageIvMode:3;
                // Migrate the former independent animation preference to Quick Catch.
                quickBallEnabled=quickSummaryEnabled;
                throwCurve=Boolean.parseBoolean(p.getProperty("curve","false"));
                throwAlwaysHit=Boolean.parseBoolean(p.getProperty("throwAlwaysHit","false"));
                throwAr=Boolean.parseBoolean(p.getProperty("throwAr","false"));
                throwGrade=boundedSetting(p,"grade",3); throwVariety=boundedSetting(p,"throwVariety",3); mapTapMode=boundedSetting(p,"mapTap",3);
                event("settings-restored","dismiss="+quickSummaryEnabled+" fastBall="+quickBallEnabled+" grade="+throwGrade+" variety="+throwVariety+" curve="+throwCurve+" mapTap="+mapTapMode+" cameraRelative=true heal="+healConfig());
            } catch(FileNotFoundException missing) {
                // Defaults apply only until the user first saves a choice.
                event("settings-defaults","No saved settings for this account profile yet");
            } catch(IOException | RuntimeException error) { event("settings-load-error",error.toString()); }
            finally { StrictMode.setThreadPolicy(policy); }
        }
    }
    private static int boundedSetting(Properties p,String key,int max) {
        try { int n=Integer.parseInt(p.getProperty(key,"0")); return n>=0&&n<=max?n:0; }
        catch(NumberFormatException invalid) { return 0; }
    }
    /** Constructed preference snapshot only: no account stores, saved places or location state. */
    static Properties diagnosticSettings() {
        synchronized(stateLock) {
            Properties result=settingsSnapshot();
            result.remove("itemCatalog"); // Derived inventory catalog, not a user preference.
            result.remove("researchCatalog");
            result.remove("researchCatalogFormat");
            return result;
        }
    }
    static Properties exportSettings() throws IOException {
        synchronized(stateLock) {
            if(settingsFile==null)throw new IOException("Settings are not ready");
            // Persist the live snapshot and wait for it so the read reflects current choices; a failed
            // write surfaces synchronously here rather than silently returning stale settings.
            settingsWriter.submit(settingsSnapshot());
            settingsWriter.flush(SETTINGS_FLUSH_MS);
            Properties p=new Properties();
            try(FileInputStream in=settingsFile.openRead()){p.load(in);}
            return p;
        }
    }
    static void importSettings(Application app,Properties incoming,double speed) throws IOException {
        synchronized(stateLock) {
            // exportSettings drained every queued write; holding stateLock blocks new submissions, so the
            // atomic replacement below cannot race the background writer for this destination.
            Properties merged=exportSettings();merged.putAll(incoming);
            if(incoming.containsKey("autoBerry")&&!incoming.containsKey("berryPriority"))merged.remove("berryPriority");
            // A backup from before costume had its own option carries it inside "event / costume".
            if(incoming.containsKey("transferProtect")&&!incoming.containsKey("transferProtectSplit"))merged.remove("transferProtectSplit");
            if(incoming.containsKey("transferProtect")&&!incoming.containsKey("transferProtectShadow"))merged.remove("transferProtectShadow");
            if(incoming.containsKey("transferProtect")&&!incoming.containsKey("transferProtectMax"))merged.remove("transferProtectMax");
            // A backup from before Meltan had its own option keeps Meltan via the legendary rule.
            if(incoming.containsKey("transferProtect")&&!incoming.containsKey("transferProtectMeltan"))merged.remove("transferProtectMeltan");
            // A backup from before the shiny minimum IV kept every shiny; a current minimum must not weaken it.
            if(incoming.containsKey("transferProtect")&&!incoming.containsKey("transferShinyMinIv"))merged.remove("transferShinyMinIv");
            VgpTriggerPreferences.prepareImport(incoming,merged);
            FileOutputStream out=null;
            try{out=settingsFile.startWrite();merged.store(out,"PGRazor settings");settingsFile.finishWrite(out);out=null;}
            finally{if(out!=null)settingsFile.failWrite(out);}
            loadSettings(app); // Restores preferences and explicitly leaves VGP off.
            engine.stop();engine.speed(speed);mapTapEpoch++;restoreRuntime("settings-import");saveState(); // Keep current coordinates; never resume a route.
        }
    }
    // Capture current preferences under stateLock; serialization and AtomicFile IO run off the main thread.
    static void saveSettings() {
        synchronized(stateLock) {
            if(settingsFile==null)return;
            settingsWriter.submit(settingsSnapshot());
        }
    }
    /** Snapshot of every persisted preference; must be built while holding stateLock. */
    private static Properties settingsSnapshot() {
        Properties p=new Properties();
        SmartCatchSettings.write(p);
        GymAutomationSettings.write(p);
        AutoRaid.write(p);
        AutoRocket.write(p);
        AutoMax.write(p);
        AutoGym.write(p);
        EzDailies.write(p);
        GiftBatchSettings.write(p);
        BuddyEmotionSettings.write(p);
        ResearchSettings.write(p);
        ShundoSniper.write(p);
        ShinyScanner.write(p);
        p.setProperty("locationSpoofing",String.valueOf(desiredEnabled));
        p.setProperty("darkTheme",String.valueOf(darkTheme));p.setProperty("acrylicUi",String.valueOf(acrylicUi));p.setProperty("quickMenuIconsOnly",String.valueOf(quickMenuIconsOnly));p.setProperty("uiScalePercent",String.valueOf(uiScalePercent));
        p.setProperty("settingsScalePercent",String.valueOf(settingsScalePercent));
        p.setProperty("joystickRadius",String.valueOf(joystickRadius));
        p.setProperty("joystickVisible",String.valueOf(joystickVisible));
        p.setProperty("quickMenuHidden",String.valueOf(quickMenuHidden));
        p.setProperty("quickMenuRows",String.valueOf(quickMenuRows));
        p.setProperty("quickMenuOrder",quickMenuOrderText());
        p.setProperty("idleWalking",String.valueOf(idleWalking));
        p.setProperty("spawnBooster",String.valueOf(spawnBooster));
        p.setProperty("giftOptions",String.valueOf(giftOptions));
        p.setProperty("vgpOverlay",String.valueOf(vgpOverlay));
        p.setProperty("vgpStatusOverlay",String.valueOf(vgpStatusOverlay));
        p.setProperty("vgpStopOnCooldown",String.valueOf(vgpStopOnCooldown));
        p.setProperty("vgpTimerMinutes",String.valueOf(vgpTimerMinutes));
        p.setProperty("vgpOptions",String.valueOf(vgpOptions));
        p.setProperty("buddyBerry",String.valueOf(buddyBerry));
        p.setProperty("autoIncubate",String.valueOf(autoIncubate));
        p.setProperty("incubateLongest",String.valueOf(incubateLongest));
        p.setProperty("cooldownOverlay",String.valueOf(cooldownOverlay));p.setProperty("skipTeleportConfirm",String.valueOf(skipTeleportConfirm));p.setProperty("incenseBirdAuto",String.valueOf(incenseBirdAuto));p.setProperty("localTimeOverlay",String.valueOf(localTimeOverlay));p.setProperty("encounterCounter",String.valueOf(encounterCounter));p.setProperty("encounterOverlay",String.valueOf(encounterOverlay));p.setProperty("berryPriority",berryPriority);
        p.setProperty("encounterBerry",String.valueOf(encounterBerryEnabled));
        p.setProperty("battleOptions",String.valueOf(battleOptions));
        p.setProperty("gymRepeatEnabled",String.valueOf(gymRepeatEnabled));
        p.setProperty("raidPremiumCatch",String.valueOf(raidPremiumCatch));
        p.setProperty("pinapGuaranteedCatches",String.valueOf(pinapGuaranteedCatches));
        p.setProperty("scatterbugPinap",String.valueOf(scatterbugPinap));
        p.setProperty("rocketOptions",String.valueOf(rocketOptions));
        p.setProperty("pvpOptions",String.valueOf(pvpOptions));
        p.setProperty("itemTransfer",String.valueOf(itemTransferEnabled));p.setProperty("itemRules",itemRules);p.setProperty("itemLimits",itemLimits);p.setProperty("itemCatalog",itemCatalog);
        p.setProperty("quickSpin",String.valueOf(quickSpinEnabled));
        p.setProperty("autoTransfer",String.valueOf(autoTransferEnabled)); p.setProperty("transferProtect",String.valueOf(transferProtect));p.setProperty("transferProtectSplit","1");p.setProperty("transferProtectShadow","1");p.setProperty("transferProtectMax","1");p.setProperty("transferProtectMeltan","1");p.setProperty("transferKeepIv",String.valueOf(transferKeepIv));p.setProperty("transferKeepLevel",String.valueOf(transferKeepLevel));p.setProperty("transferShinyMinIv",String.valueOf(transferShinyMinIv));
        p.setProperty("transferKeepAll",String.valueOf(transferKeepAll)); p.setProperty("transferOverlay",String.valueOf(transferOverlayEnabled)); p.setProperty("transferKeepSpecies",transferKeepSpecies);
        p.setProperty("evolveTransferEnabled",String.valueOf(evolveTransferEnabled)); p.setProperty("evolveTransferMode",String.valueOf(evolveTransferMode)); p.setProperty("evolveTransferStages",String.valueOf(evolveTransferStages));p.setProperty("evolveTransferMaxCandy",String.valueOf(evolveTransferMaxCandy)); p.setProperty("evolveTransferSpecies",evolveTransferSpecies);
        p.setProperty("ivCatch",String.valueOf(ivCatchEnabled)); p.setProperty("ivOwned",String.valueOf(ivOwnedEnabled)); p.setProperty("ivCatchFormat",String.valueOf(ivCatchFormat)); p.setProperty("ivOwnedFormat",String.valueOf(ivOwnedFormat)); p.setProperty("storageIv",String.valueOf(storageIvMode)); p.setProperty("storageIvFormat",String.valueOf(storageIvFormat));
        p.setProperty("catchChance",String.valueOf(catchChanceShown)); p.setProperty("catchPreview",String.valueOf(catchPreview)); p.setProperty("autoLuckyEgg",String.valueOf(autoLuckyEgg)); p.setProperty("autoStarPiece",String.valueOf(autoStarPiece)); p.setProperty("eggPreview",String.valueOf(eggPreview)); p.setProperty("autoBall",String.valueOf(autoBall)); p.setProperty("autoBallTarget",String.valueOf(autoBallTarget)); p.setProperty("autoThrow",String.valueOf(autoThrow)); p.setProperty("autoThrowOnMap",String.valueOf(autoThrowOnMap)); p.setProperty("blockNonShiny",String.valueOf(blockNonShiny)); p.setProperty("areaCatch",String.valueOf(areaCatch)); p.setProperty("radiusSpin",String.valueOf(radiusSpin)); p.setProperty("showRewards",String.valueOf(showRewards));
        p.setProperty("pvpKeepLeagues",String.valueOf(pvpKeepLeagues)); p.setProperty("skipCutscenes",String.valueOf(skipCutscenes)); p.setProperty("friendLevelUpLuckyEgg",String.valueOf(friendLevelUpLuckyEgg)); p.setProperty("concealUsername",String.valueOf(concealUsername)); p.setProperty("bulkTransferSpecials",String.valueOf(bulkTransferSpecials)); p.setProperty("concealUsernameText",concealUsernameText); p.setProperty("routeGiftExchange",String.valueOf(routeGiftExchange));
        p.setProperty("batteryLowRes",String.valueOf(batteryLowRes)); p.setProperty("batteryFps20",String.valueOf(batteryFps20)); p.setProperty("batteryLowQuality",String.valueOf(batteryLowQuality)); p.setProperty("batteryNoWorld",String.valueOf(batteryNoWorld)); p.setProperty("proximityPocketMode",String.valueOf(proximityPocketMode));
        p.setProperty("smartBattle",String.valueOf(smartBattle));
        p.setProperty("smartHealEnabled",String.valueOf(healEnabled)); p.setProperty("smartHealRevive",String.valueOf(healRevive)); p.setProperty("smartHealFull",String.valueOf(healFull));
        p.setProperty("smartHealWhen",String.valueOf(healWhen)); p.setProperty("smartHealThreshold",String.valueOf(healThreshold));
        for(int i=0;i<3;i++)p.setProperty(PVP_RANK_KEYS[i],String.valueOf(pvpRanks[i]));
        p.setProperty("autoDismiss",String.valueOf(quickSummaryEnabled)); p.setProperty("fastBall",String.valueOf(quickBallEnabled));
        p.setProperty("throwAr",String.valueOf(throwAr)); p.setProperty("curve",String.valueOf(throwCurve)); p.setProperty("grade",String.valueOf(throwGrade)); p.setProperty("throwVariety",String.valueOf(throwVariety));
        p.setProperty("throwAlwaysHit",String.valueOf(throwAlwaysHit));
        p.setProperty("mapTap",String.valueOf(mapTapMode));
        return p;
    }
    /** Writer sink: serializes to the captured AtomicFile off-thread, rolling back on failure. Never takes stateLock. */
    private static void writeSettings(AtomicFile file,Properties snapshot) throws IOException {
        FileOutputStream out=null;
        try { out=file.startWrite(); snapshot.store(out,"PGRazor settings"); file.finishWrite(out); out=null; }
        finally { if(out!=null)file.failWrite(out); }
    }
    /**
     * Points this session's settings at another file, first writing the current settings there. Used when
     * the main account is deleted while global settings are on: the account that becomes main keeps the
     * settings in use, and later saves stop going to the deleted account's folder.
     */
    static void retargetSettings(File file) throws IOException {
        synchronized(stateLock) {
            if(settingsFile==null)throw new IOException("Settings are not ready");
            settingsWriter.flush(SETTINGS_FLUSH_MS);
            final AtomicFile next=new AtomicFile(file);
            writeSettings(next,settingsSnapshot());
            settingsFile=next;
            settingsWriter=new SettingsWriter(settingsIo,snapshot->writeSettings(next,snapshot),
                                              error->event("settings-save-error",error.toString()));
        }
    }
    /**
     * Points this session's location state at another file, first writing the current coordinates there.
     * Used when the main account is deleted while sync location is on: the account that becomes main
     * keeps the spoofed location in use, and later checkpoints stop going to the deleted account's folder.
     */
    static void retargetState(File file) throws IOException {
        synchronized(stateLock) {
            if(stateFile==null)throw new IOException("Location state is not ready");
            AtomicFile next=new AtomicFile(file);
            String encoded=LocationState.capture(engine,desiredEnabled).encode();
            FileOutputStream out=null;
            StrictMode.ThreadPolicy policy=StrictMode.allowThreadDiskWrites();
            try {
                out=next.startWrite();
                out.write(encoded.getBytes(StandardCharsets.UTF_8));
                next.finishWrite(out); out=null;
            } finally {
                if(out!=null)next.failWrite(out);
                StrictMode.setThreadPolicy(policy);
            }
            stateFile=next;
            lastSaved=encoded;
            stateWriteFailed=false;
        }
    }
    /** Blocks until queued settings writes are durable; IO failures reach the caller synchronously. */
    static void flushSettings(long timeoutMillis) throws IOException {
        SettingsWriter writer;
        synchronized(stateLock) { writer=settingsWriter; }
        // Flush off stateLock: the writer never needs it, so a timed wait must not pin it either.
        if(writer!=null) writer.flush(timeoutMillis);
    }
    // Small fixed-key startup summary survives rotation; original timestamps distinguish it from new events.
    private static final Map<String,String> logContext=new LinkedHashMap<>();
    private static boolean retainLogContext(String kind) {
        switch(kind) {
            case "account-native-gate":case "account-storage":case "account-support":case "account-state":case "account-command":
            case "rooted-native-state":case "native-runtime-health":case "native-bootstrap-pending":case "native-scheduler-pending":
            case "runtime-gates":case "session-start":case "session-root":case "session-environment":case "bootstrap":case "native-process-abi":
            case "native-bootstrap-ready":case "native-bootstrap-unavailable":
            case "native-scheduler-ready":case "native-scheduler-unavailable":
            case "compiled-gameplay-armed":case "native-transport-error":case "native-runtime-start":return true;
            default:return false;
        }
    }
    // Fixed keys retain the latest hatch outcome across rotation without retaining every GUI trace.
    private static String eggLogContextKey(String kind,String detail) {
        if(!"cutscene-skip".equals(kind))return null;
        try {
            org.json.JSONObject o=new org.json.JSONObject(detail);
            String phase=o.optString("phase"),item=o.optString("kind");
            if("skipped".equals(phase)) {
                switch(item) {
                    case "egg-hatch-intro":case "egg-hatch":case "hatched-pokemon":case "egg-inventory":return "egg/"+item;
                    default:return null;
                }
            }
            switch(phase) {
                case "post-hatch-eggs-ready":case "post-hatch-eggs-tracked":
                case "post-hatch-eggs-waiting":case "post-hatch-eggs-released":return "egg/"+phase;
                case "warning":case "error":
                    String message=o.optString("message","").toLowerCase(Locale.US);
                    return message.contains("hatch")||message.contains("egg inventory")?"egg/"+phase:null;
                default:return null;
            }
        }catch(Exception ignored){return null;}
    }
    private static final MapCatchStatus mapCatchStatus = new MapCatchStatus();
    public static String mapCatchLabel(){return autoThrow && autoThrowOnMap && hostLive() ? mapCatchStatus.label(android.os.SystemClock.elapsedRealtime()) : "";}
    /** The current encounter's class (lowercased), for naming a hand-thrown catch's kind on the live map. */
    static String encounterClass(){return cooldownEncounter;}
    public static void event(String kind, String detail) {
        if("catch-record".equals(kind)){Cooldown.noteCatch(detail);LiveShare.recordCatchJson(detail);return;}  // not logged: one per catch, sent on only when sharing; Cooldown history shows the Pokémon
        if("encounter-record".equals(kind)){LiveShare.recordEncounterJson(detail);return;}  // not logged: wild/scanned encounters, sent only when sharing
        if("raid-lobby".equals(kind)){LiveShare.recordRaidLobby(detail);return;}  // not logged: Auto-Raid lobby size, sent only when sharing
        if("nearby".equals(kind)){nearby.accept(detail);return;}  // not logged: a snapshot every 1.5 s while Nearby is open
        if("shiny-marks".equals(kind)){ShinyGate.marks(detail);return;}  // not logged: mark positions several times a second
        if("rewards".equals(kind)){RewardToast.show(detail);return;}  // not logged: the batch's own event says what happened
        if("area-ring".equals(kind)){AreaRing.show(detail);return;}  // not logged: one ring per Area catch tap
        if("area-sound".equals(kind)){AreaRing.scooped(detail);return;}  // not logged: the "area" catch event says it
        if("joystick-visibility".equals(kind)&&detail!=null&&detail.startsWith("unsupported"))mapShownUnknown=true;  // can't tell: don't wait on it
        if(("joystick-visibility".equals(kind)||"cutscene-skip".equals(kind))&&detail!=null&&detail.contains("GlobalErrorController"))
            OneShotAutomation.birdGameError();
        if("joystick-menu".equals(kind)){
            long sampled=0;boolean clear=false;
            try{
                String[] parts=detail.split("\\|",-1);
                if(parts.length==2&&"1".equals(parts[1])){
                    sampled=Long.parseLong(parts[0]);clear=true;
                }
            }catch(Exception ignored){}
            if(clear)mapShownOnce=true;
            // Publish once, after parsing: clearing first races the UI on every heartbeat.
            joystickMapState.menu(clear,sampled,SystemClock.elapsedRealtime());
            return;
        }
        if("auto-raid".equals(kind))AutoRaid.publish(detail);
        if("auto-rocket".equals(kind))AutoRocket.publish(detail);
        if("auto-max".equals(kind))AutoMax.publish(detail);
        if("auto-gym".equals(kind))AutoGym.publish(detail);
        if("trainer-level".equals(kind))try{AccountProfiles.level(Integer.parseInt(detail.trim()));}catch(RuntimeException ignored){}
        if("trainer-team".equals(kind))TrainerTeam.publish(detail);
        if("ez-dailies".equals(kind))EzDailies.publish(detail);
        if("route-gift".equals(kind))gameRoutes.acceptRouteGiftEvent(detail);
        if("stamp-rally".equals(kind))StampRally.publish(detail);
        if("map-auto-throw".equals(kind)){
            try{org.json.JSONObject result=new org.json.JSONObject(detail);
                long caughtAt=android.os.SystemClock.elapsedRealtime();
                String phase=result.optString("phase");
                if("hold-ready".equals(phase)){Pad p=pad;if(p!=null)p.holdReady();}
                if("not-caught".equals(phase)&&result.optString("message").contains("No supported balls"))phase="no-balls";
                mapCatchStatus.event(result.optString("encounterId"),phase,result.optInt("value"),caughtAt);
                if("catch-result".equals(result.optString("phase"))){
                    int status=result.optInt("value");
                    int streak=mapCatchStatus.streak(caughtAt);
                    if(status==1)mapThrowOutcome.request("caught",streak);
                    // During a streak the count stays up; the Pokemon pops back onto the map by itself.
                    else if(status==2&&streak<2)mapThrowOutcome.request("broke-free");
                    else if(status==3)mapThrowOutcome.request("fled");
                }
            }catch(Exception ignored){}
        }
        if("gym-automation".equals(kind))GymAutomationSettings.publish(detail);
        if("gym-spin".equals(kind)&&SmartCatchSettings.gymSpinActive()){
            try{setVgpStatus(new org.json.JSONObject(detail).optString("message","Waiting for gym disc"));}catch(Exception ignored){}
        }
        if("vgp-max-particles".equals(kind)){  // a line with no message is only logged
            try{String message=new org.json.JSONObject(detail).optString("message","");if(!message.isEmpty())setVgpStatus(message);}catch(Exception ignored){}
        }
        if("buddy-emotion".equals(kind))detail=BuddyEmotionSettings.publish(detail);
        if("remote-gym".equals(kind)||"incense-bird".equals(kind)||"incense-session".equals(kind)||"incense-open".equals(kind))OneShotAutomation.publish(kind,detail);
        if("batch-evolution".equals(kind))BatchEvolutionSettings.publish(detail);
        if("gift-batch".equals(kind))GiftBatchSettings.publish(detail);
        if("friends".equals(kind)&&detail.startsWith("{"))Friends.publish(detail);
        if("trade".equals(kind)&&detail.startsWith("{"))Trade.publish(detail);
        if("research".equals(kind))ResearchSettings.publish(detail);
        if("session-stats".equals(kind))SessionStats.publish(detail);
        if("shundo-sniper".equals(kind)&&detail.startsWith("{"))ShundoSniper.publish(detail);
        if("shiny-scan".equals(kind)&&detail.startsWith("{"))ShinyScanner.publish(detail);
        if("catch-chance".equals(kind))CatchChance.publish(detail);
        if("smart-battle".equals(kind)&&detail.startsWith("{")){
            try{org.json.JSONObject o=new org.json.JSONObject(detail);String phase=o.optString("phase");
                if("error".equals(phase)||"no-lineup".equals(phase))smartBattleStatus=o.optString("message","");
                else if("ready".equals(phase))smartBattleStatus="";
                else if("team".equals(phase)&&o.optBoolean("rocket"))smartBattleStatus=o.optBoolean("lineup")?"Team set to counter this Rocket line-up":"No current Rocket line-up; team set to counter the grunt's type";
                else if("team".equals(phase))smartBattleStatus="Team set to counter "+o.optInt("foes")+(o.optInt("foes")==1?" opponent":" opponents");
                else if("filled".equals(phase))smartBattleStatus="Filled the empty party slots";
                else if("swapped".equals(phase))smartBattleStatus="Swapped to your best counter";
                else if("swap-refused".equals(phase))smartBattleStatus="The game refused a swap; staying in";
            }catch(Exception ignored){}
        }
        if("smart-heal".equals(kind)){
            try{org.json.JSONObject o=new org.json.JSONObject(detail);String phase=o.optString("phase");
                if("error".equals(phase)||"warning".equals(phase))healStatus=o.optString("message","");
                else if("ready".equals(phase))healStatus="";
                else if("healed".equals(phase)){
                    org.json.JSONArray used=o.optJSONArray("used");String[] names={"Potion","Super Potion","Hyper Potion","Max Potion","Revive","Max Revive"};
                    StringBuilder sb=new StringBuilder();
                    for(int i=0;used!=null&&i<names.length&&i<used.length();i++){int n=used.optInt(i);if(n>0)sb.append(sb.length()==0?"":", ").append(n).append(' ').append(names[i]);}
                    healStatus=sb.length()==0?"":"Used this session: "+sb;
                }}
            catch(Exception ignored){}
        }
        if("auto-throw".equals(kind)&&detail!=null&&detail.contains("catch-result")&&detail.contains("Confirmed capture"))PtcImport.caught();
        if("account-native-gate".equals(kind)&&detail!=null)PtcImport.signedInWithoutTrainer(detail.contains("identity-incomplete"));
        if("cutscene-skip".equals(kind)){
            try{org.json.JSONObject o=new org.json.JSONObject(detail);String phase=o.optString("phase");if("login-modal".equals(phase))PtcImport.signInMessage();if("setup".equals(o.optString("kind")))PtcImport.setupEvent(detail);if("error".equals(phase))cutsceneSkipStatus=o.optString("message","");else if("ready".equals(phase))cutsceneSkipStatus="";}
            catch(Exception ignored){}
        }
        if("egg-preview".equals(kind)){
            try{org.json.JSONObject o=new org.json.JSONObject(detail);String phase=o.optString("phase");
                if("error".equals(phase))eggPreviewStatus=o.optString("message","");else if("ready".equals(phase))eggPreviewStatus="";}
            catch(Exception ignored){}
        }
        if("pokemon-dump".equals(kind))PokemonDumpSettings.publish(detail);
        if("storage-iv".equals(kind)){
            try{org.json.JSONObject o=new org.json.JSONObject(detail);storageIvStatus="error".equals(o.optString("phase"))?o.optString("message",""):"";}
            catch(Exception ignored){}
        }
        if("event-boxes".equals(kind)) {
            boolean available=false;
            try { available=new org.json.JSONObject(detail).optBoolean("available",false); }
            catch(Exception ignored) {}
            dev.pgrazor.events.EventSettings.publishBoxCollectorCapability(available);
        }
        if("runtime-gates".equals(kind)||"state-activation".equals(kind)||"panel-closed".equals(kind)||"disconnected".equals(kind)||"heartbeat-expired".equals(kind))
            detail+="; foreground="+foreground+" backendReady="+backendReady+" connected="+connected()+" accountAllowed="+AccountProfiles.allowed();
        synchronized (logLock) {
            String line = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(new Date()) + " [" + kind + "] " + detail;
            byte[] encoded=(line+"\n").getBytes(StandardCharsets.UTF_8);
            // Apply the same bound to logcat and disk before deciding whether to rotate.
            if(encoded.length>65536){line=line.substring(0,Math.min(line.length(),16000))+" [truncated]";encoded=(line+"\n").getBytes(StandardCharsets.UTF_8);}
            if(retainLogContext(kind))logContext.put(kind,line.substring(0,Math.min(line.length(),2048)));
            String eggKey=eggLogContextKey(kind,detail);
            if(eggKey!=null)logContext.put(eggKey,line.substring(0,Math.min(line.length(),2048)));
            Log.i("PGRazor", line);
            if (log != null && !interactionMetadataRow(kind,detail)) {
                try {
                    if(logBytes+encoded.length>1048576L){
                        log.close();
                        logFile=new File(logFile.getParentFile(),new SimpleDateFormat("yyyyMMdd-HHmmss-SSS",Locale.US).format(new Date())+"-"+(++logSegment)+".txt");
                        log=new PrintWriter(new FileOutputStream(logFile),true);logBytes=0;
                        for(String retained:logContext.values()) {
                            String contextLine="[retained-context] "+retained;
                            log.println(contextLine);logBytes+=(contextLine+"\n").getBytes(StandardCharsets.UTF_8).length;
                        }
                        pruneLogs(logFile.getParentFile(),logFile,6);
                    }
                    log.println(line);logBytes+=encoded.length;
                    if(log.checkError()){log.close();throw new IOException("File logging write failed");}
                }catch(IOException error){log=null;Log.e("PGRazor","File logging unavailable",error);}
            }
        }
    }
    // The interaction probe lists every class, field and method it inspects, about 2 MB per launch: a third
    // of the six kept log files. Those rows stay in logcat; its summaries and results stay in the file.
    private static boolean interactionMetadataRow(String kind,String detail) {
        return "interaction-probe".equals(kind)&&detail!=null&&(detail.startsWith("{\"type\":\"class\"")
            ||detail.startsWith("{\"type\":\"field\"")||detail.startsWith("{\"type\":\"method\""));
    }
    private static void pruneLogs(File directory,File active,int keep) {
        File[] files=directory.listFiles((dir,name)->name.matches("[0-9]{8}-[0-9]{6}-[0-9]{3}(-[0-9]+)?\\.txt"));
        if(files==null)return;
        java.util.Arrays.sort(files,(a,b)->b.getName().compareTo(a.getName()));
        int retained=active==null?0:1;
        for(File f:files){if(f.equals(active))continue;if(retained++>=keep&&!f.delete())Log.w("PGRazor","Unable to prune log "+f.getName());}
    }
    private static void recoverRunLogs(Application app) {
      synchronized(logLock) {
        try {
            File[] files=new File(app.getFilesDir(),"pgrazor-logs").listFiles((dir,name)->name.endsWith(".txt"));
            File destination=app.getExternalFilesDir("pgrazor-diagnostics");
            if(files==null||destination==null)return;
            if(!destination.isDirectory()&&!destination.mkdirs())return;
            java.util.Arrays.sort(files,(a,b)->b.getName().compareTo(a.getName()));
            int count=0;
            for(File source:files){
                if(source.equals(logFile))continue;
                if(count++>=6)break;
                try(RandomAccessFile in=new RandomAccessFile(source,"r");FileOutputStream out=new FileOutputStream(new File(destination,source.getName()))){
                    long remaining=Math.min(in.length(),524288L);in.seek(in.length()-remaining);
                    byte[] buffer=new byte[8192];
                    while(remaining>0){int n=in.read(buffer,0,(int)Math.min(buffer.length,remaining));if(n<0)break;out.write(buffer,0,n);remaining-=n;}
                }
                // Bound retained legacy sessions after their recent tail is exported.
                if(source.length()>1048576L){
                    try(RandomAccessFile old=new RandomAccessFile(source,"rw")){
                        byte[] tail=new byte[524288];old.seek(old.length()-tail.length);old.readFully(tail);
                        old.seek(0);old.write(tail);old.setLength(tail.length);
                    }
                }
            }
            synchronized(logLock){pruneLogs(new File(app.getFilesDir(),"pgrazor-logs"),logFile,6);}
            pruneLogs(destination,null,6);
            event("log-recovery","Recent run tails saved; retaining six log segments and six diagnostic tails");
        }catch(Exception error){event("log-recovery-error",error.toString());}
      }
    }
    public static File currentLog() { return logFile; }
    // The staged profile's stationary fix is needed before login/map identity is available.
    /** PGRazor is supplying the player location. */
    public static boolean spoofing() { return desiredEnabled && foreground && backendReady && connected() && engine.enabled; }
    /** The game is in front with a known player position: the spoofed one, or the device fix when spoofing is off. */
    public static boolean active() { return desiredEnabled ? spoofing() : foreground && backendReady && connected() && realLocation != null; }
    public static double latitude() { latitudeReads++; return currentLatitude(); }
    public static double longitude() { longitudeReads++; return currentLongitude(); }
    public static float speed() { return (float)engine.metersPerSecond(); }
    public static float bearing() { return (float)engine.bearing; }
}
