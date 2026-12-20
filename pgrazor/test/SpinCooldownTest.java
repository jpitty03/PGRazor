package dev.pgrazor;

import java.util.Properties;

/** Host-JVM unit tests for {@link SpinCooldownPreferences} and {@link SpinCooldownState}. */
public final class SpinCooldownTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("Failed: " + what);
        checks++;
    }

    public static void main(String[] args) {
        // Every Area Catch choice survives validation, copying, and storage.
        for(int radius:SpinCooldownPreferences.AREA_CATCH_RADII){
            SpinCooldownPreferences area=SpinCooldownPreferences.defaults(0);
            area.lanes=0;area.catchPokemon=false;area.shinyScanner=true;
            area.setAreaRadius(radius);
            area.validate();
            check(area.areaRadius==radius&&area.copy().areaRadius==radius,"preserve Area Catch "+radius);
            check(radius==0?area.lanes==0&&!area.catchPokemon&&area.shinyScanner:(area.lanes&1)!=0&&area.catchPokemon&&!area.shinyScanner,
                    "Area Catch choice keeps expected background lanes and scanner");
            Properties stored=new Properties();area.write(stored);
            SpinCooldownPreferences restored=new SpinCooldownPreferences();restored.read(stored);
            check(restored.areaRadius==radius,"reload Area Catch "+radius);
            if(radius>0){
                area.setAreaRadius(0);
                check((area.lanes&1)!=0&&area.catchPokemon,"Area Catch Off leaves background catching enabled");
            }
        }
        for(int invalid:new int[]{-1,20,51}){
            SpinCooldownPreferences area=SpinCooldownPreferences.defaults(0);
            area.areaRadius=invalid;area.validate();
            check(area.areaRadius==0,"invalid Area Catch validation");
            Properties stored=new Properties();
            stored.setProperty("spinCooldownAreaRadius",String.valueOf(invalid));
            area.read(stored);
            check(area.areaRadius==0,"invalid stored Area Catch");
        }
        // Preferences read/write roundtrip + validation/sanitization.
        SpinCooldownPreferences prefs = new SpinCooldownPreferences();
        check(!prefs.enabled && prefs.limit == 1200 && prefs.rotation == 1 && prefs.catchPokemon && !prefs.blockManualSpin, "defaults");
        check(!prefs.continuousWalk,"continuous walking requires opt-in");
        prefs.continuousWalk = prefs.walkAll = true;
        prefs.enabled = true;
        prefs.limit = 1150;
        prefs.rotation = 100;
        prefs.minWaitMinutes = 90;
        prefs.catchPokemon = false;
        prefs.powerSpots = true;
        prefs.autoRaid = true;
        prefs.autoRocket = true;
        prefs.autoMax = true;
        prefs.autoGym = true;
        prefs.gameRoutes = true;
        prefs.autoWalk = true;
        prefs.autoWalkMode = SpinCooldownPreferences.WALK_GPX;
        prefs.autoWalkRouteId = "12345678-1234-1234-1234-1234567890ab";
        prefs.autoWalkRouteName = " Downtown\nLoop ";
        prefs.blockManualSpin = true;
        prefs.validate();

        Properties p = new Properties();
        prefs.write(p);
        SpinCooldownPreferences reloaded = new SpinCooldownPreferences();
        reloaded.read(p);
        check(reloaded.copy().continuousWalk && reloaded.walkAll,"continuous walk and All survive reload");
        check(reloaded.enabled && reloaded.limit == 1150 && reloaded.rotation == 100 && reloaded.minWaitMinutes == 90, "reloaded numeric prefs");
        check(!reloaded.catchPokemon && reloaded.powerSpots && reloaded.autoRaid && reloaded.autoRocket && reloaded.autoMax && reloaded.autoGym && reloaded.gameRoutes && reloaded.autoWalk, "reloaded activity flags");
        check(reloaded.autoWalkMode == SpinCooldownPreferences.WALK_GPX && reloaded.autoWalkRouteId.equals(prefs.autoWalkRouteId), "reloaded gpx route");
        check(reloaded.blockManualSpin, "reloaded manual spin block");

        // Corrupt route id in storage falls back safely to Nearby mode.
        Properties corrupt = new Properties();
        corrupt.setProperty("spinCooldownEnabled", "true");
        corrupt.setProperty("spinCooldownAutoWalkMode", "1");
        corrupt.setProperty("spinCooldownAutoWalkRouteId", "../etc/passwd");
        reloaded.read(corrupt);
        check(reloaded.autoWalkMode == SpinCooldownPreferences.WALK_NEARBY && reloaded.autoWalkRouteId.isEmpty(), "invalid route id sanitized");

        // Rotation cooldown state machine with hysteresis and calculated ETA.
        long baseWall = 1_700_000_000_000L;
        long baseMono = 10_000L;
        SpinCooldownPreferences rotPrefs = new SpinCooldownPreferences();
        rotPrefs.enabled = true;
        rotPrefs.limit = 1150;
        rotPrefs.rotation = 100; // resumeTarget = 1050
        rotPrefs.minWaitMinutes = 0;
        rotPrefs.catchPokemon = true;
        rotPrefs.powerSpots = true;

        SpinCooldownState state = new SpinCooldownState();
        // Below limit -> normal operation.
        check(!state.evaluate(baseWall, baseMono, rotPrefs, true, true, 1149, 2149.0, null), "below limit stays active");
        check(state.heldVgpLanes(rotPrefs) == 0 && state.extraVgpLanes(rotPrefs) == 0, "no lanes held below limit");

        // At limit -> enters cooldown, holds spin lane, adds powerSpots/catch extras.
        SessionStatsHistory.SpinRefreshEstimate est = new SessionStatsHistory.SpinRefreshEstimate(
            1150, SessionStatsHistory.DAY_MS, baseWall, baseWall - 20 * 3_600_000L, baseWall + 5_100_000L, 5_100_000L, false);
        check(state.evaluate(baseWall, baseMono, rotPrefs, true, true, 1150, 2150.0, est), "enters cooldown at 1150");
        check(state.heldVgpLanes(rotPrefs) == VgpTriggerPreferences.LANE_SPIN, "only spin lane held when catchPokemon=true");
        check(state.extraVgpLanes(rotPrefs) == (VgpTriggerPreferences.LANE_CATCH | SpinCooldownState.LANE_POWER_SPOTS), "extra catch + power spots enabled");
        check("1h 25m".equals(state.shortRemaining()), "formatted wait remaining: " + state.shortRemaining());

        // Hysteresis: stays in cooldown at 1051, exits cleanly at 1050.
        check(state.evaluate(baseWall + 60_000L, baseMono + 60_000L, rotPrefs, true, true, 1051, 2150.0, est), "hysteresis stays cooling at 1051");
        check(!state.evaluate(baseWall + 5_100_000L, baseMono + 5_100_000L, rotPrefs, true, true, 1050, 2150.0, null), "exits cooldown at 1050");
        check(state.heldVgpLanes(rotPrefs) == 0 && !state.isCoolingDown(), "resumed after target reached");

        // Minimum wait overrides early drop when both minWaitMinutes and rotation are set.
        SpinCooldownState minState = new SpinCooldownState();
        SpinCooldownPreferences both = new SpinCooldownPreferences();
        both.enabled = true;
        both.limit = 1150;
        both.rotation = 100;
        both.minWaitMinutes = 60;
        both.catchPokemon = false; // pause catching too
        check(minState.evaluate(baseWall, baseMono, both, true, true, 1150, 2150.0, null), "enters cooldown with minWait");
        check(minState.heldVgpLanes(both) == (VgpTriggerPreferences.LANE_SPIN | VgpTriggerPreferences.LANE_CATCH), "both spin & catch held when catchPokemon=false");
        check(minState.evaluate(baseWall + 30 * 60_000L, baseMono + 30 * 60_000L, both, true, true, 1000, 2150.0, null), "still waiting at 30m despite 1000 stops");
        check(!minState.evaluate(baseWall + 60 * 60_000L, baseMono + 60 * 60_000L, both, true, true, 1000, 2150.0, null), "resumes at 60m when target met");

        // Timer-only mode (rotation = 0, minWaitMinutes = 120): resumes after 120m even if stops still 1150, and only re-arms after another spin!
        SpinCooldownState timerOnly = new SpinCooldownState();
        SpinCooldownPreferences timerPrefs = new SpinCooldownPreferences();
        timerPrefs.enabled = true;
        timerPrefs.limit = 1150;
        timerPrefs.rotation = 0;
        timerPrefs.minWaitMinutes = 120;
        check(timerOnly.evaluate(baseWall, baseMono, timerPrefs, true, true, 1150, 2150.0, null), "timer-only enters at 1150");
        check(timerOnly.evaluate(baseWall + 119 * 60_000L, baseMono + 119 * 60_000L, timerPrefs, true, true, 1150, 2150.0, null), "still cooling at 119m");
        check(!timerOnly.evaluate(baseWall + 120 * 60_000L, baseMono + 120 * 60_000L, timerPrefs, true, true, 1150, 2150.0, null), "exits at 120m");
        check(!timerOnly.evaluate(baseWall + 121 * 60_000L, baseMono + 121 * 60_000L, timerPrefs, true, true, 1150, 2150.0, null), "stays open before next spin");
        check(timerOnly.evaluate(baseWall + 122 * 60_000L, baseMono + 122 * 60_000L, timerPrefs, true, true, 1151, 2151.0, null), "re-arms on next spin");

        // Stale stats hold spin defensively before first reading and never prematurely drop an active cooldown.
        SpinCooldownState staleState = new SpinCooldownState();
        check(!staleState.evaluate(baseWall, baseMono, rotPrefs, true, false, 0, -1, null), "stale startup not cooling");
        check(staleState.isWaitingForStats() && staleState.heldVgpLanes(rotPrefs) == VgpTriggerPreferences.LANE_SPIN, "stale holds spin lane until reading arrives");

        SpinCooldownPreferences goals=new SpinCooldownPreferences();
        goals.autoGym=goals.autoRaid=true;
        check(goals.defenderTarget==5,"default defender target");goals.defenderTarget=goals.defenderGoal=7;check(goals.skipGymAtCoinCap,"coin cap default");goals.skipGymAtCoinCap=false;
        check(goals.travelActivityMask()==9,"defender target keeps scheduled gyms");
        goals.autoGym=false;
        check(goals.travelActivityMask()==1,"Auto Gym controls scheduled gyms");
        int[] completed=new int[7];completed[0]=goals.limits[0];goals.cycles=0;
        check(goals.next(completed,1,new long[65],100)==0,"session raids stop repeating");
        goals.sessionMask=0;
        check(goals.next(completed,1,new long[65],100)==-1,"cycle raids can repeat");
        goals.sessionMask=11;
        Properties goalSettings=new Properties();goals.write(goalSettings);
        SpinCooldownPreferences loadedGoal=new SpinCooldownPreferences();loadedGoal.read(goalSettings);
        check(!loadedGoal.skipGymAtCoinCap&&loadedGoal.defenderTarget==7&&loadedGoal.defenderGoal==7&&loadedGoal.sessionMask==11,"goal settings persist");
        SpinCooldownPreferences plan=new SpinCooldownPreferences();
        plan.order=new int[]{2,8,16,64,1,4,32};plan.limits[1]=2;plan.cycles=3;
        plan.catches=50;plan.reserve=new int[]{1,5,10};plan.gifts=true;
        Properties saved=new Properties();plan.write(saved);
        SpinCooldownPreferences restored=new SpinCooldownPreferences();restored.read(saved);
        check(plan.plan().equals(restored.plan()),"priority, repeats, budget and reserves round trip");
        check(restored.travelActivityMask()==64,"combined gifts");
        restored.waitOnly=true;check(restored.travelActivityMask()==0,"wait only suppresses sequence");
        plan.gifts=false;plan.autoRocket=plan.autoGym=plan.gameRoutes=true;plan.limits[4]=2;
        int[] done=new int[7];long[] backoff=new long[65];
        for(int kind:new int[]{2,2,8,16,16}){
            check(plan.next(done,1,backoff,50)==kind,"next unit "+kind);
            check(plan.next(done,1,backoff,100)==kind,"refill keeps cursor");
            done[Integer.numberOfTrailingZeros(kind)]++;
        }
        check(plan.next(done,1,backoff,100)==-1,"repeat after full cycle");
        check(plan.next(done,3,backoff,100)==0,"wait after last cycle");
        plan.cycles=0;check(plan.next(done,30,backoff,100)==-1,"repeat indefinitely");
        backoff[2]=200;check(plan.next(new int[7],1,backoff,100)==8,"skip unavailable Rocket");
        int[] partial={0,1,0,0,0,0,0};
        check(plan.next(partial,1,backoff,300,2)==8,"expired timer cannot interrupt later activities");
        partial[3]=1;partial[4]=2;
        check(plan.next(partial,1,backoff,100,2)==SpinCooldownPreferences.REPEAT,"skip remaining Rocket runs");
        check(partial[1]==1,"a skip is not a win");
        check(plan.next(new int[7],2,backoff,300,0)==2,"retry next cycle");
        plan.cycles=1;
        check(plan.next(partial,1,backoff,300,2)==SpinCooldownPreferences.WAIT,"final cycle parks");
        plan.cycles=0;
        check(plan.next(new int[7],1,backoff,100,26)==SpinCooldownPreferences.REPEAT,"all unavailable");
        backoff[8]=backoff[16]=200;
        check(plan.next(new int[7],2,backoff,100,0)==SpinCooldownPreferences.WAIT,"empty loop throttled");
        // A ready task on backoff must not make the remaining trigger-gated tasks look skipped.
        check(plan.next(new int[7],2,backoff,100,0,2)==SpinCooldownPreferences.WAIT,"retry wait with other unmet triggers");
        check(plan.next(new int[7],2,backoff,100,0,0)==SpinCooldownPreferences.WAIT,"unmet triggers never repeat a cycle");
        check(plan.next(new int[7],2,backoff,200,0,8)==8,"only eligible activity dispatches");
        check(plan.retryDelay(26,2,backoff,100)==100,"retry countdown");
        check(!plan.yieldWhileWaiting(26,2,SpinCooldownPreferences.WAIT),"legacy cooldown keeps parking policy");
        plan.immediate=true;
        check(plan.yieldWhileWaiting(26,2,SpinCooldownPreferences.WAIT),"immediate plan collects while retry pending");
        check(!plan.yieldWhileWaiting(26,2,2),"ready task dispatches rather than collecting");
        check(!plan.yieldWhileWaiting(0,0,SpinCooldownPreferences.WAIT),"finished plan does not wait for a trigger");
        plan.immediate=false;
        check(plan.yieldWhileWaiting(26,0,SpinCooldownPreferences.WAIT),"legacy trigger can progress during collection");
        plan.mode=1;
        check(plan.yieldWhileWaiting(26,2,SpinCooldownPreferences.WAIT),"spin-triggered Action collects during retry");
        plan.mode=-1;
        check(plan.retryDelay(26,0,backoff,100)==0,"unknown trigger wait has no retry deadline");
        check(plan.next(new int[7],2,backoff,100,26,0)==SpinCooldownPreferences.REPEAT,"true skips still repeat");
        check(plan.repeatBlockedByDailyCaps(SpinCooldownPreferences.REPEAT,26),"all repeatable activities capped: keep collecting");
        check(!plan.repeatBlockedByDailyCaps(SpinCooldownPreferences.REPEAT,2),"uncapped repeatable task can start next cycle");
        check(!plan.repeatBlockedByDailyCaps(2,26),"ready unit is not a repeat");
        SpinCooldownPreferences dependencies=new SpinCooldownPreferences();
        dependencies.autoRocket=dependencies.autoGym=dependencies.gameRoutes=true;
        dependencies.rules[3][5]=2;
        dependencies.rules[4][5]=8;
        int[] dependencyCounts=new int[7];
        check(dependencies.blockedDependencies(dependencyCounts,2)==24,"unavailable prerequisite propagates");
        dependencyCounts[1]=dependencies.limits[1];
        check(dependencies.blockedDependencies(dependencyCounts,2)==0,"completed prerequisite at daily cap remains satisfied");
        dependencyCounts[1]=0;
        dependencies.rules[3][1]=10;
        check(dependencies.blockedDependencies(dependencyCounts,2)==0,"ANY rule may still become eligible");
        dependencies.rules[3][9]=1;
        check(dependencies.blockedDependencies(dependencyCounts,2)==24,"ALL rule requires prerequisite");
        dependencies.autoMax=true;
        dependencies.rules[3][5]=2|4;
        check(dependencies.blockedDependencies(dependencyCounts,2)==0,"another prerequisite remains possible");
        dependencies.limits[3]=2;dependencyCounts[3]=1;dependencies.rules[3][5]=2;
        check(dependencies.blockedDependencies(dependencyCounts,2)==0,"already-started multi-unit activity stays eligible");
        dependencyCounts[3]=0;dependencies.autoRocket=false;
        check(dependencies.blockedDependencies(dependencyCounts,0)==24,"disabled prerequisite cannot deadlock a cycle");
        check(!plan.sequenceDue(false,false),"legacy trigger waits for cap");
        plan.immediate=true;plan.breakEvery=2;plan.breakMinutes=30;
        plan.write(saved);restored.read(saved);
        check(restored.sequenceDue(false,false)&&!restored.sequenceDue(true,true),"start before cap once");
        check(restored.restMs(1)==0&&restored.restMs(2)==1800000,"infinite cycle breaks");
        restored.cycles=2;
        check(restored.restMs(2)==0,"no final break");
        plan.enabled=plan.autoRaid=plan.autoWalk=plan.autoMax=true;
        for(int kind:new int[]{1,2,4,8,16,32}){
            check(plan.catchOnTravel(kind,true,true,false,false),"catch on foot "+kind);
            check(!plan.catchOnTravel(kind,false,true,false,false),"no stationary catch "+kind);
            check(!plan.catchOnTravel(kind,true,true,true,false),"manual pause "+kind);
        }
        check(!plan.catchOnTravel(32,true,true,false,true),"parking stays idle");
        check(!plan.catchOnTravel(64,true,true,false,false),"no gift catches");
        plan.catchPokemon=false;
        check(!plan.catchOnTravel(16,true,true,false,false),"disabled on Route");
        SpinCooldownPreferences balanced=SpinCooldownPreferences.defaults(0);
        check(balanced.sequenceDue(false,false)&&balanced.enabled&&balanced.limit==1200,"balanced before cap");
        check(!SpinCooldownPreferences.defaults(1).sequenceDue(false,false),"spin priority");
        SpinCooldownPreferences custom=SpinCooldownPreferences.defaults(3);
        check(custom.travelActivityMask()==0&&custom.lanes==0&&!custom.enabled&&!custom.continuousWalk,"blank custom");
        check(balanced.walkPriority()&&balanced.walkShare==50,"balanced defaults");
        SpinCooldownPreferences.WalkBudget budget=new SpinCooldownPreferences.WalkBudget();
        check(budget.due(50),"collect before Rocket");
        for(int t=1;t<=301;t++)budget.sample(t*1000L,true,false);
        check(!budget.due(50),"five-minute opening complete");
        for(int t=302;t<=661;t++)budget.sample(t*1000L,true,true);
        check(budget.due(50)&&budget.remaining(50)==60000,"repay one minute after six-minute battle");
        budget.sample(662000,false,false);
        check(budget.remaining(50)==60000,"pause excluded");
        for(int t=663;t<=722;t++)budget.sample(t*1000L,true,false);
        check(!budget.due(50)&&budget.walk==budget.other,"equal time");
        SpinCooldownPreferences quiet=SpinCooldownPreferences.defaults(1);
        quiet.responses=0;quiet.write(saved);saved.setProperty("spinCooldownEzOnce","true");
        restored.read(saved);
        check(!restored.sequenceDue(true,false)&&restored.responses==0,"no-op and old session flag");
        balanced.reserve[2]=20;
        check(balanced.sequenceDue(679>=balanced.limit,false)&&balanced.continuousWalk&&balanced.bag,
            "679/1200 spins with continuous walking and bag priority");
        check(balanced.eligible(1,0,679,0,0,0,0,false,true,false)&&
            balanced.next(new int[7],1,new long[128],0)==2,"full bag cannot block Rocket");
        balanced.rules[1][1]=100;balanced.rules[1][2]=10;
        check(balanced.eligible(1,0,100,0,0,0,0,false,false,false),"any trigger");
        balanced.rules[1][9]=1;
        check(!balanced.eligible(1,0,100,0,0,0,0,false,false,false),"all triggers wait");
        check(balanced.eligible(1,0,100,10,0,0,0,false,false,false),"all triggers ready");
        balanced.write(saved);restored.read(saved);
        check(restored.schedule().equals(balanced.schedule())&&restored.mode==0,"preset roundtrip");
        System.out.println("SpinCooldown: " + checks + " checks passed");
    }
}
