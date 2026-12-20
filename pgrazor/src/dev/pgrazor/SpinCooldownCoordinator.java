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

    private static int skipped,manuallySkipped;
    private static long emptyCycleRetryUntil;
    private static int pastCompleted,pastSkipped;
    // Scheduler quotas can be exhausted without a success (e.g. no more POIs).
    private static final int[] sessionRuns=new int[7], cycleRuns=new int[7];
    private static void recordRun(int i){
        sessionRuns[i]++;
        cycleRuns[i]++;
        done[i]++;
    }
    private static int successfulUnits(){
        int total=0;
        for(int count:cycleRuns)total+=count;
        return total;
    }
    private static String activityNames(int mask){
        StringBuilder b=new StringBuilder();
        for(int i=0;i<7;i++)if((mask&(1<<i))!=0){
            if(b.length()>0)b.append(", ");
            b.append(kindLabel(1<<i));
        }
        return b.length()==0?"none":b.toString();
    }
    private static void cycleEvent(String result,int capped,long breakMs){
        String message="Cycle "+cycle+" "+result+"; units="+successfulUnits()+"; defenders placed="+defendersPlaced
            +"; skipped="+activityNames(skipped)+"; daily limited="+activityNames(capped)
            +"; break="+(breakMs/60000)+"m";
        Control.event("action-cycle",message);note(message);
    }
    // An unlimited Action plan with no successful units is still in the same cycle.
    // Reset the retry round, not the time/stat trigger baseline or the session-wide quotas.
    private static boolean deferEmptyCycle(SpinCooldownPreferences p,int capped,long now){
        int manualBlocked=manuallySkipped==0?0:p.blockedDependencies(done,manuallySkipped);
        if(p.mode<0||p.cycles!=0||successfulUnits()!=0||defendersPlaced!=0||
            (p.travelActivityMask()&~p.sessionMask&~capped&~(manuallySkipped|manualBlocked))==0)return false;
        cycleEvent("had no successful activity; retrying without a break",capped,0);
        pastSkipped+=Integer.bitCount(skipped&~manuallySkipped);
        skipped=manuallySkipped;
        java.util.Arrays.fill(attempts,0);
        for(int i=0;i<done.length;i++)if((p.sessionMask&(1<<i))==0)done[i]=0;
        visited.clear();
        emptyCycleRetryUntil=now+BACKOFF_EMPTY_MS;
        awaiting=true;
        waitReason="No activity completed · retry in "+SpinCooldownState.formatShortDuration(BACKOFF_EMPTY_MS);
        if(held){held=waiting=parked=false;handleCooldownEnded();}
        return true;
    }
    static String cycleProgress(SpinCooldownPreferences p){
        return cycle+" / "+(p.cycles==0?"∞":p.cycles)+" · "+(cycle-1+(finished?1:0))+" completed";
    }
    static int completedCount(){
        int total=pastCompleted;
        for(int count:sessionRuns)total+=count;
        return total;
    }
    static int skippedCount(){return pastSkipped+Integer.bitCount(skipped);}
    static String skipReason(){return lastSkip.isEmpty()?"—":lastSkip;}
    static String destination(){
        if(parking)return "PokéStop";
        if(activeKind==ACT_ROCKET)return "Rocket";
        if(activeKind==ACT_GYM)return "Gym";
        if(activeKind==ACT_RAID)return "Raid";
        if(activeKind==ACT_MAX)return "Power Spot";
        if(activeKind==ACT_ROUTES)return "Route";
        return BagCatchWalk.low()?"Refill":BagCatchWalk.full()?"Pokémon":"Nearby points";
    }
    private static String unit(int kind,SpinCooldownPreferences p,int[] counts){
        int index=Integer.numberOfTrailingZeros(kind);
        return kindLabel(kind)+" · "+counts[index]+"/"+p.limits[index];
    }
    static String dashboardActivity(SpinCooldownPreferences p){
        if(paused||resting()||walkOnly())return currentAction();
        if(finished)return "Background collection";
        if(activeKind>0&&!parking)return unit(activeKind,p,done);
        return currentAction();
    }
    static String cycleEstimate(SpinCooldownPreferences p){
        int[] minutes={6,2,5,6,4,1,2};
        long remaining=0;
        int pending=p.pendingMask(done,skipped|DailyLimits.blocked(p.travelActivityMask()));
        for(int i=0;i<minutes.length;i++){
            if((pending&(1<<i))==0)continue;
            long units=Math.max(0,p.limits[i]-done[i]);
            remaining+=i==5?(units+2)/3:units*minutes[i];
        }
        if(finished||remaining==0)return "—";
        if(p.walkPriority())remaining+=remaining*p.walkShare/(100-p.walkShare);
        return "~"+remaining+" min";
    }
    static String nextBreak(SpinCooldownPreferences p){
        if(resting())return currentAction();
        if(p.breakEvery<=0||finished)return "—";
        long next=((cycle-1L)/p.breakEvery+1)*p.breakEvery;
        return p.cycles>0&&next>=p.cycles?"—":"After cycle "+next+" · "+p.breakMinutes+" min";
    }
    static String dashboardNext(SpinCooldownPreferences p){
        if(finished)return "Sequence complete";
        if(activeKind==NONE&&awaiting)return waitReason;
        if(!p.immediate&&!held&&p.mode>=0&&!SpinCooldownController.isCoolingDown())return "At spin limit";
        int[] projected=done.clone();
        int kind=activeKind;
        if(kind>0&&!parking)projected[Integer.numberOfTrailingZeros(kind)]++;
        int next=previewNext(p,projected);
        if(next>0)return unit(next,p,projected);
        if(next==SpinCooldownPreferences.REPEAT)return "Cycle "+(cycle+1);
        return activeKind==NONE&&awaiting?waitReason:"—";
    }
    private static final int[] attempts=new int[7];
    private static long sessionStart,cycleStart;
    private static final SpinCooldownPreferences.WalkBudget budget=new SpinCooldownPreferences.WalkBudget();
    private static volatile long walkRemaining;
    private static double[] baseline;
    private static int readyMask=127;
    private static boolean awaiting,walkingGifts;
    private static String waitReason="Waiting for activity trigger";
    private static final java.util.ArrayDeque<String> history=new java.util.ArrayDeque<>();
    static synchronized String history(){return history.isEmpty()?"No activity recorded":android.text.TextUtils.join("\n",history);}
    private static synchronized void note(String text){
        if(history.size()>=30)history.removeLast();
        history.addFirst(SpinCooldownController.formatTime(System.currentTimeMillis())+" · "+text);
    }
    private static void closeGifts(){
        if(walkingGifts&&GiftBatchSettings.running())GiftBatchSettings.stop();
        walkingGifts=false;
    }
    private static String lastSkip="";
    static long elapsed(){return sessionStart==0?0:Math.max(0,SystemClock.elapsedRealtime()-sessionStart);}
    static String details(){
        SpinCooldownPreferences p=SpinCooldownController.preferences();
        StringBuilder b=new StringBuilder("Cycle "+cycleProgress(p)+" · "+elapsed()/60000+" min");
        long now=SystemClock.elapsedRealtime();
        int capped=DailyLimits.blocked(p.travelActivityMask());
        for(int k:p.order)if((p.travelActivityMask()&k)!=0){
            int i=Integer.numberOfTrailingZeros(k);
            boolean perSession=(p.sessionMask&k)!=0;
            b.append("\n").append(kindLabel(k)).append("  ");
            if(perSession)b.append(sessionRuns[i]).append("/").append(p.limits[i]).append(" session · ").append(cycleRuns[i]).append(" this cycle");
            else b.append(cycleRuns[i]).append("/").append(p.limits[i]).append(" · ").append(sessionRuns[i]).append(" total");
            if((skipped&k)!=0)b.append(" · skipped");
            else if(activeKind==k)b.append(" · active");
            else if(done[i]<p.limits[i]&&(capped&k)!=0)b.append(" · daily limit reached");
            else if(k==ACT_GYM&&done[i]<p.limits[i]&&p.skipGymAtCoinCap&&SpinCooldownController.managing()
                    &&AutoGym.coinState(SystemClock.elapsedRealtime())==DefenderGoal.CoinState.WAITING)
                b.append(" · waiting for PokéCoin status");
            else if(done[i]<p.limits[i]&&(readyMask&k)==0)b.append(" · waiting for trigger");
            else if(done[i]<p.limits[i]&&backoffUntilMono[k]>now)b.append(" · retry in ").append(SpinCooldownState.formatShortDuration(backoffUntilMono[k]-now));
        }
        if(!lastSkip.isEmpty())b.append("\nLast skipped · ").append(lastSkip);
        return b.toString();
    }
    static void skipCurrent(){
        int k=activeKind;
        if(k==0||parking)return;
        skipped|=k;manuallySkipped|=k;lastSkip=kindLabel(k)+" (manual)";note(lastSkip);stopOwned(false);
    }
    private static void resetTiming(){
        java.util.Arrays.fill(sessionRuns,0);
        java.util.Arrays.fill(cycleRuns,0);
        pastCompleted=pastSkipped=0;budget.reset();walkRemaining=0;closeGifts();awaiting=false;waitReason="Waiting for activity trigger";sessionStart=cycleStart=0;baseline=null;readyMask=127;lastSkip="";
        java.util.Arrays.fill(attempts,0);manuallySkipped=0;emptyCycleRetryUntil=0;
    }
    private static long delta(double[] values,int index,double scale){
        if(values==null||baseline==null||index>=values.length||index>=baseline.length||baseline[index]<0||values[index]<0)return 0;
        return Math.max(0,(long)((values[index]-baseline[index])*scale));
    }
    private static int ready(SpinCooldownPreferences p,long now,boolean cap){
        double[] latest=SessionStats.snapshotLatest();
        if(baseline==null&&latest!=null)baseline=latest.clone();
        return ready(p,now,cap,done,latest);
    }
    private static int ready(SpinCooldownPreferences p,long now,boolean cap,int[] counts,double[] latest){
        long spins=delta(latest,SessionStatsHistory.STOPS,1),caught=delta(latest,SessionStatsHistory.CAUGHT,1);
        long meters=delta(latest,SessionStatsHistory.KM,1000);
        java.util.Calendar c=java.util.Calendar.getInstance();
        int minute=c.get(java.util.Calendar.HOUR_OF_DAY)*60+c.get(java.util.Calendar.MINUTE),completed=p.completedMask(counts);
        int result=0;
        long seconds=cycleStart==0?0:Math.max(0,now-cycleStart)/1000;
        for(int i=0;i<7;i++)if(counts[i]>0||p.eligible(i,seconds,spins,caught,meters,minute,completed,cap,BagCatchWalk.full(),BagCatchWalk.low()))result|=1<<i;
        return result;
    }
    private static boolean keepCoveredGymPending(SpinCooldownPreferences p){
        return (p.travelActivityMask()&~p.sessionMask)==ACT_GYM&&(p.cycles==0||cycle<p.cycles);
    }
    private static int previewNext(SpinCooldownPreferences p,int[] projected){
        long now=SystemClock.elapsedRealtime();
        int capped=DailyLimits.blocked(p.travelActivityMask()),excluded=skipped|capped;
        int ready=ready(p,now,SpinCooldownController.isCoolingDown(),projected,SessionStats.snapshotLatest());
        if(p.autoGym&&p.skipGymAtCoinCap&&SpinCooldownController.managing()){
            DefenderGoal.CoinState coins=AutoGym.coinState(now);
            if(coins==DefenderGoal.CoinState.COVERED&&!keepCoveredGymPending(p))excluded|=ACT_GYM;
            else if(coins!=DefenderGoal.CoinState.BELOW_CAP)ready&=~ACT_GYM;
        }
        excluded|=p.blockedDependencies(projected,excluded);
        int next=p.next(projected,cycle,backoffUntilMono,now,excluded,ready);
        return p.repeatBlockedByDailyCaps(next,capped)?SpinCooldownPreferences.WAIT:next;
    }
    private static boolean finished;
    private static volatile long restUntil;
    static boolean resting(){return restUntil>SystemClock.elapsedRealtime();}
    static void endBreak(){
        long now=SystemClock.elapsedRealtime();
        if(restUntil>now){
            cycleStart=now;restUntil=0;
            Control.event("action-cycle","Break ended early; resuming cycle "+cycle);note("Break ended early");
        }
    }
    static boolean walkOnly(){return walkRemaining>0&&!paused&&!resting();}
    static boolean spinning(){
        if(!held||paused||parking||!Control.engine.walking||Cooldown.remaining()>0)return false;
        int kind=activeKind;
        return kind>0 && kind!=64 && (SpinCooldownController.preferences().rules[Integer.numberOfTrailingZeros(kind)][13]&2)!=0 && !SpinCooldownController.isSpinHeld()
            && ((SpinCooldownController.preferences().mode<0?Control.vgpOptionsSetting():SpinCooldownController.preferences().collectionLanes())&2)!=0;
    }
    private static long parkingRetryAt;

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
        return held && activeKind>0 && (SpinCooldownController.preferences().rules[Integer.numberOfTrailingZeros(activeKind)][13]&1)!=0 && Cooldown.remaining()<=0 && SpinCooldownController.preferences().catchOnTravel(
            activeKind,Control.engine.walking,held,paused,parking);
    }
    static int[] done=new int[7];
    private static int defendersPlaced;
    // Each cooldown dispatch runs a single gym. Keep the cycle totals for the dashboard.
    static String gymProgress(int won,int placed,boolean deploy){
        if(activeKind!=ACT_GYM)return "";
        int index=Integer.numberOfTrailingZeros(ACT_GYM);
        return BattleFeed.gymProgress(done[index]+won,SpinCooldownController.preferences().limits[index],
            defendersPlaced+placed,deploy);
    }
    private static int raidStarts;
    static String lastDone="";
    private static volatile boolean parking, parked;
    private static final java.util.HashSet<String> visited=new java.util.HashSet<>();
    static org.json.JSONObject checkpoint() throws org.json.JSONException {
        return new org.json.JSONObject().put("raidStarts",raidStarts).put("cycle",cycle).put("done",new org.json.JSONArray(done))
            .put("sessionRuns",new org.json.JSONArray(sessionRuns)).put("cycleRuns",new org.json.JSONArray(cycleRuns))
            .put("pastCompleted",pastCompleted).put("pastSkipped",pastSkipped).put("lastSkip",lastSkip)
            .put("walkMs",budget.walk).put("otherMs",budget.other).put("finished",finished).put("skipped",skipped).put("manuallySkipped",manuallySkipped).put("defendersPlaced",defendersPlaced).put("last",lastDone).put("parked",parked);
    }
    static void restore(org.json.JSONObject state) throws org.json.JSONException {
        pastCompleted=state.optInt("pastCompleted");pastSkipped=state.optInt("pastSkipped");lastSkip=state.optString("lastSkip");
        budget.reset();budget.walk=Math.max(0,state.optLong("walkMs"));budget.other=Math.max(0,state.optLong("otherMs"));
        finished=state.optBoolean("finished");
        skipped=state.optInt("skipped",0);manuallySkipped=state.optInt("manuallySkipped",0)&skipped;
        defendersPlaced=state.optInt("defendersPlaced",0);
        raidStarts=state.optInt("raidStarts");cycle=state.getInt("cycle");lastDone=state.getString("last");parked=state.getBoolean("parked");
        for(int i=0;i<done.length;i++){
            done[i]=state.getJSONArray("done").getInt(i);
            sessionRuns[i]=state.has("sessionRuns")?state.getJSONArray("sessionRuns").getInt(i):done[i];
            cycleRuns[i]=state.has("cycleRuns")?state.getJSONArray("cycleRuns").getInt(i):done[i];
        }
        lastPrefKey=SpinCooldownController.preferences().key();
    }
    static boolean atRest(){return waiting&&parked&&activeKind==NONE&&!paused;}
    static boolean busy(){return activeKind!=NONE||preparingNearbyWalk||preparingRoutes||otherAutomationRunning(NONE);}
    static void manual(int kind){
        if(activeKind==kind || (kind==32&&preparingNearbyWalk)||(kind==16&&preparingRoutes))pause();
    }
    static void pause(){
        closeGifts();
        paused=true;
        stopOwnedImmediate();
        activeKind=NONE; preparingRoutes=preparingNearbyWalk=false;
        savedRoute=null; ownWalkToken=0; parking=false;
    }
    static void resume(){paused=false; if(!Control.spinArmed())Control.setVgpEnabled(true);}
    static String currentAction(){
        if(!paused&&resting())return "Break · "+SpinCooldownState.formatShortDuration(restUntil-SystemClock.elapsedRealtime())+" left";
        if(!paused&&walkRemaining>0)return "Walk & catch · "+SpinCooldownState.formatShortDuration(walkRemaining)+" left";
        String action=paused?"Paused":waiting&&activeKind==NONE?(parked?"Waiting at PokéStop":"Waiting for a spin"):activeSummary();
        if(!held&&!paused){
            action=awaiting?waitReason:SpinCooldownController.managing()?"Background collection":Control.vgpStatus();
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
        if(resting())return "Resume cycle "+cycle;
        if(!held&&SpinCooldownController.managing())return awaiting?waitReason:"Action";
        if(!held)return Control.autopilotOn()?"Autopilot":"—";
        SpinCooldownPreferences p=SpinCooldownController.preferences();
        int[] projected=done.clone();
        int kind=activeKind;
        if(kind>0&&kind<=64&&!parking)projected[Integer.numberOfTrailingZeros(kind)]++;
        int next=previewNext(p,projected);
        if(next>0)return kindLabel(next);
        return next==SpinCooldownPreferences.REPEAT?"Repeat sequence":awaiting?waitReason:p.immediate?"—":"Wait for a spin";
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
        if(MapWalkDetour.canResume()&&!manualJoystick)return;
        boolean armed=Control.spinArmed();
        boolean cooling=SpinCooldownController.tick(armed);
        SpinCooldownPreferences prefs=SpinCooldownController.preferences();
        long nowMono=SystemClock.elapsedRealtime();
        if(!armed||!prefs.managed()){
            if(sessionStart!=0||finished||held||paused||activeKind!=NONE||preparingRoutes||preparingNearbyWalk)reset();
            return;
        }
        boolean maintaining=AutoGym.maintenanceActive();
        budget.sample(nowMono,prefs.walkPriority()&&!paused&&!resting()&&!manualJoystick&&
            Control.foregroundActive()&&Control.automationReady()&&Cooldown.remaining()==0,
            held||activeKind!=NONE||preparingRoutes||preparingNearbyWalk||maintaining);
        if(sessionStart==0){synchronized(SpinCooldownCoordinator.class){history.clear();}note("Started");sessionStart=cycleStart=nowMono;baseline=SessionStats.snapshotLatest();}
        if(paused)return;
        if(prefs.stopMinutes>0&&elapsed()>=prefs.stopMinutes*60000L&&activeKind==NONE&&!maintaining){if(SpinCooldownController.managing())Control.stopAction();else Control.setVgpEnabled(false);return;}
        if(manualJoystick&&held){pause();return;}
        // AutoGym owns movement during the temporary defender detour. Its return path
        // rebinds the scheduled/background route; do not mistake the detour for manual movement.
        if(maintaining)return;
        if(!prefs.key().equals(lastPrefKey)){
            clearBackoffsLocked();lastPrefKey=prefs.key(); parked=false;
        }
        if(activeKind==ACT_WALK&&ownWalkToken!=0&&Control.engine.routeGeneration()!=ownWalkToken){
            pause();return;
        }
        if(prefs.autoGym&&prefs.defenderGoal>0&&DailyLimits.blocked(ACT_GYM)==0&&SpinCooldownController.managing()&&!manualJoystick&&!parking&&!resting()&&!walkingGifts&&
            Control.engine.walking&&(activeKind==ACT_WALK||activeKind==NONE&&BagCatchWalk.ownsWalk())&&
            !preparingRoutes&&!preparingNearbyWalk&&!otherAutomationRunning(NONE)&&AutoGym.tryMaintain(prefs.defenderGoal,nowMono))return;
        if(walkingGifts&&!GiftBatchSettings.running()){
            walkingGifts=false;
            if(success(64)){recordRun(6);lastDone="Send & Open Gifts";note(lastDone);}
            else setBackoffLocked(64,nowMono+BACKOFF_EMPTY_MS);
        }
        if(activeKind==ACT_WALK&&!parking&&Control.engine.walking&&prefs.gifts&&prefs.mode>=0&&!walkingGifts&&
            !GiftBatchSettings.running()&&done[6]<prefs.limits[6]&&(skipped&64)==0&&nowMono>=backoffUntilMono[64]&&
            (ready(prefs,nowMono,cooling)&64)!=0){
            try{
                GiftBatchSettings.start(GiftBatchSettings.fullBagDefault(),GiftBatchSettings.pinPostcardsDefault());
                walkingGifts=true;note("Gifts while walking");
            }catch(IllegalStateException unavailable){setBackoffLocked(64,nowMono+BACKOFF_EMPTY_MS);}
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
                recordRun(i);
                lastDone=kindLabel(kind)+" "+done[i]+"/"+prefs.limits[i];note(lastDone);
            }else if(!stoppingOwned)setBackoffLocked(kind,nowMono+BACKOFF_EMPTY_MS);
            if(kind==ACT_RAID&&(prefs.sessionMask&ACT_RAID)!=0&&raidStarts>=prefs.limits[0]&&done[0]<prefs.limits[0])skipped|=ACT_RAID;
            activeKind=NONE;ownWalkToken=0;existingUserWalk=stoppingOwned=false;
            return; // Re-evaluate with fresh stats before dispatching another unit.
        }
        if((prefs.sessionMask&ACT_RAID)!=0&&raidStarts>=prefs.limits[0]&&done[0]<prefs.limits[0])
            skipped|=ACT_RAID;
        if(walkingGifts)return;
        if(resting()){BagCatchWalk.stopOwned();return;}
        if(restUntil!=0){
            restUntil=0;
            Control.event("action-cycle","Scheduled break ended; resuming cycle "+cycle);note("Scheduled break ended");
        }
        // Yield only between complete units. No battle or in-flight route is interrupted.
        walkRemaining=0;
        if(prefs.walkPriority()&&Cooldown.remaining()==0&&!finished&&!preparingRoutes&&!preparingNearbyWalk&&
                !BagCatchWalk.low()&&budget.due(prefs.walkShare)){
            walkRemaining=budget.remaining(prefs.walkShare);
            if(held){held=waiting=parked=false;handleCooldownEnded();}
            return;
        }
        if(!prefs.sequenceDue(cooling,finished)){
            awaiting=false;
            if(!cooling&&SpinCooldownController.isSpinHeld())return;
            held=waiting=parked=false;
            if(preparingRoutes)Control.setGameRoutesPlanning(false);
            preparingRoutes=preparingNearbyWalk=parking=false;
            handleCooldownEnded();
            return;
        }
        if(nowMono<emptyCycleRetryUntil){
            awaiting=true;
            waitReason="No activity completed · retry in "+SpinCooldownState.formatShortDuration(emptyCycleRetryUntil-nowMono);
            if(held){held=waiting=parked=false;handleCooldownEnded();}
            return;
        }
        emptyCycleRetryUntil=0;
        int capped=DailyLimits.blocked(prefs.travelActivityMask());
        if(!preparingRoutes&&!preparingNearbyWalk){
            DefenderGoal.CoinState coins=null;
            readyMask=ready(prefs,nowMono,cooling);
            if(prefs.autoGym&&prefs.skipGymAtCoinCap&&SpinCooldownController.managing()
                    &&(skipped&ACT_GYM)==0&&done[3]<prefs.limits[3]){
                coins=AutoGym.coinState(nowMono);
                if(coins==DefenderGoal.CoinState.WAITING){
                    // Do not spend the activity allowance or spin empty cycles while Today is loading.
                    readyMask&=~ACT_GYM;
                }else if(coins==DefenderGoal.CoinState.COVERED){
                    // With only gyms left to repeat, wait for the projection to change instead of looping empty cycles.
                    if(keepCoveredGymPending(prefs)){
                        readyMask&=~ACT_GYM;
                    }else{
                        skipped|=ACT_GYM;
                        lastSkip="Auto Gym · coin goal covered today";
                        note(lastSkip);
                    }
                }
            }
            for(int i=0;i<4;i++)if((capped&(1<<i))!=0&&done[i]<prefs.limits[i]){
                lastSkip=kindLabel(1<<i)+" · Maximum per day reached";
            }
            int blocked=prefs.blockedDependencies(done,skipped|capped);
            skipped|=blocked;
            for(int i=0;i<7;i++)if((blocked&(1<<i))!=0){
                lastSkip=kindLabel(1<<i)+" · prerequisite skipped";note(lastSkip);
            }
            int pending=prefs.pendingMask(done,skipped|capped);
            int next=prefs.next(done,cycle,backoffUntilMono,nowMono,skipped|capped,readyMask);
            // If every repeatable activity is capped, do not repeatedly stop and restart collection.
            if(prefs.repeatBlockedByDailyCaps(next,capped)){
                awaiting=true;waitReason="Daily limit reached";
                if(held){held=waiting=parked=false;handleCooldownEnded();}
                return;
            }
            if(prefs.yieldWhileWaiting(pending,readyMask,next)){
                awaiting=true;
                long retry=prefs.retryDelay(pending,readyMask,backoffUntilMono,nowMono);
                waitReason=retry>0?"Waiting for retry · "+SpinCooldownState.formatShortDuration(retry):
                    pending==ACT_GYM&&coins==DefenderGoal.CoinState.WAITING?"Waiting for PokéCoin status":
                    pending==ACT_GYM&&coins==DefenderGoal.CoinState.COVERED?"PokéCoin goal covered today":"Waiting for activity trigger";
                if(held){held=waiting=parked=false;handleCooldownEnded();}
                return;
            }
            if(next==SpinCooldownPreferences.REPEAT&&deferEmptyCycle(prefs,capped,nowMono))return;
            awaiting=false;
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
        int next=prefs.next(done,cycle,backoffUntilMono,nowMono,skipped|capped,readyMask);
        if(next>0){
            waiting=parking=parked=false;
            startCandidate(next,prefs,nowMono);
            return;
        }
        if(prefs.repeatBlockedByDailyCaps(next,capped)){
            awaiting=true;
            waitReason="Daily limit reached";
            if(held){held=waiting=parked=false;handleCooldownEnded();}
            return;
        }
        if(next==SpinCooldownPreferences.REPEAT){
            boolean productive=successfulUnits()>0||defendersPlaced>0;
            long breakMs=productive?prefs.restMs(cycle):0;
            cycleEvent(productive?"finished":"exhausted without a successful activity; no break",capped,breakMs);
            restUntil=breakMs>0?nowMono+breakMs:0;
            cycleStart=nowMono+breakMs;baseline=SessionStats.snapshotLatest();java.util.Arrays.fill(attempts,0);
            java.util.Arrays.fill(cycleRuns,0);
            pastSkipped=skippedCount();
            cycle++;
            skipped=manuallySkipped=0;
            if(breakMs>0)Control.event("action-cycle","Scheduled break started; next cycle "+cycle+"; duration="+(breakMs/60000)+"m");
            budgetId++;visited.clear();defendersPlaced=0;
            for(int i=0;i<done.length;i++){
                if((prefs.sessionMask&(1<<i))==0)done[i]=0;
            }
            return;
        }
        if(prefs.immediate){
            int remaining=prefs.pendingMask(done,skipped|capped);
            if(remaining==0){
                cycleEvent("sequence ended",capped,0);
                finished=true;
                if(prefs.finish==1){if(SpinCooldownController.managing())Control.stopAction();else Control.setVgpEnabled(false);return;}
                held=waiting=parked=false;
                handleCooldownEnded();
                return;
            }
            waiting=true;
            return;
        }
        waiting=true;
        if(prefs.responds(SpinCooldownPreferences.CAP)&&!parked&&!Control.engine.walking&&nowMono>=parkingRetryAt){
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
        resetTiming();finished=false;restUntil=0;
        held=paused=waiting=parking=parked=false;raidStarts=0;cycle=1;lastDone="";
        visited.clear();defendersPlaced=0;java.util.Arrays.fill(done,0);
        stopOwnedImmediate();
        synchronized (LOCK) {
            wasCoolingDown = false;
            lastSessionSerial = -1L;
            activeKind = NONE;
            stoppingOwned = false;
            activeStartedMono = 0L;
            lastProgressMono = 0L;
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
        raidStarts=0;cycle=1;lastDone="";visited.clear();defendersPlaced=0;java.util.Arrays.fill(done,0);clearBackoffsLocked();
        resetTiming();finished=false;restUntil=0;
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
        // AutoRaid enforces its own phase-aware deadline. A stopped search follows
        // the normal failed-unit retry path after the controller acknowledges stop.
        if(activeKind==ACT_RAID)return;
        String status = currentActivityStatus(activeKind);
        if (stoppingOwned) return;
        if (!isInitialScanStatus(status) || Control.engine.walking) {
            lastProgressMono = nowMono;
            return;
        }
        if (nowMono - lastProgressMono >= Math.max(1,prefs.rules[Integer.numberOfTrailingZeros(activeKind)][10])*1000L) {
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
            if (!Control.gameRoutesSnapshotFresh()) {
                if (Control.automationPlanning()) return;
                synchronized (LOCK) {
                    preparingRoutes = true;
                    prepareRoutesAtMono = nowMono;
                }
                Control.setGameRoutesPlanning(true);
                lastDetail="Waiting for a fresh Route list";
                Control.event("action-routes","Cycle "+cycle+" requesting a fresh Route list");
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
        // Re-check immediately before dispatch, including an account or date change since ready().
        if(kind==ACT_GYM&&prefs.skipGymAtCoinCap&&SpinCooldownController.managing()
                &&AutoGym.coinState(SystemClock.elapsedRealtime())!=DefenderGoal.CoinState.BELOW_CAP)return;

        snapshotAndClearWalkIfNeeded();
        try {
            if(kind==64)GiftBatchSettings.start(GiftBatchSettings.fullBagDefault(),GiftBatchSettings.pinPostcardsDefault());
            else if (kind == ACT_RAID) { AutoRaidPreferences p=AutoRaid.preferences(); p.maxRaids=1; AutoRaid.start(p,false,Math.max(1,prefs.rules[0][10]));raidStarts++; }
            else if (kind == ACT_ROCKET) { AutoRocketPreferences p=AutoRocket.preferences(); p.maxBattles=1; AutoRocket.start(p,false); }
            else if (kind == ACT_MAX) { AutoMaxPreferences p=AutoMax.preferences(); p.maxBattles=1; AutoMax.start(p,false); }
            else if (kind == ACT_GYM) { AutoGymPreferences p=AutoGym.preferences(); p.maxGyms=1; AutoGym.start(p,false); }
            synchronized (LOCK) {
                activeKind = kind;
                stoppingOwned = false;
                activeStartedMono = nowMono;
                lastProgressMono = nowMono;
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
        if (Control.gameRoutesSnapshotFresh()) {
            synchronized (LOCK) { preparingRoutes = false; }
            Control.setGameRoutesPlanning(false);
            Control.event("action-routes","Cycle "+cycle+" received a fresh Route list");
            launchGameRoutes(nowMono);
            return;
        }
        if (nowMono - prepareRoutesAtMono >= PREPARE_TIMEOUT_MS) {
            synchronized (LOCK) {
                preparingRoutes = false;
                setBackoffLocked(ACT_ROUTES, nowMono + BACKOFF_EMPTY_MS);
                lastDetail = "No fresh Route list returned";
            }
            Control.setGameRoutesPlanning(false);
            Control.event("action-routes","Cycle "+cycle+" timed out waiting for a fresh Route list; activity deferred");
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
                if (tok == 0L) { setBackoffLocked(ACT_WALK,nowMono+BACKOFF_EMPTY_MS); return; }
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

    private static boolean isInitialScanStatus(String status) {
        if (status == null) return true;
        String s = status.toLowerCase(Locale.US);
        return s.startsWith("looking for") || s.startsWith("checking") || s.startsWith("scanning")
            || s.startsWith("waiting for the map") || s.contains("raids here end sooner")
            || (s.startsWith("no ") && s.contains("waiting"));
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

    private static void setBackoffLocked(int kind, long untilMono) {
        if (parking && kind == ACT_WALK) {
            parkingRetryAt = untilMono;
            parking = false;
            return;
        }
        int i=Integer.numberOfTrailingZeros(kind);
        int[] rule=SpinCooldownController.preferences().rules[i];
        if((skipped&kind)==0&&attempts[i]++<rule[11]){
            backoffUntilMono[kind]=SystemClock.elapsedRealtime()+Math.max(1,rule[12])*1000L;
            return;
        }
        skipped |= kind;
        lastSkip=kindLabel(kind)+" · unavailable";note(lastSkip);
        backoffUntilMono[kind] = untilMono;
    }

    private static void clearBackoffsLocked() {
        skipped=manuallySkipped=0;emptyCycleRetryUntil=0;
        parkingRetryAt=0;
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
