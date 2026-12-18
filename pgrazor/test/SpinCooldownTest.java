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
        System.out.println("SpinCooldown: " + checks + " checks passed");
    }
}
