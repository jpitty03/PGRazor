package dev.pgrazor;
import java.util.Properties;
public final class VgpTriggerPreferencesTest {
    static void eq(Object expected,Object actual){if(!expected.equals(actual))throw new AssertionError(expected+" != "+actual);}
    static void reject(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Accepted invalid input");}
    public static void main(String[] args){
        VgpTriggerPreferences p=new VgpTriggerPreferences();
        eq(false,p.enabled());eq(false,p.anyMetricEnabled());eq(false,p.active());
        for(int m=0;m<VgpTriggerPreferences.METRICS;m++)for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++){
            eq(false,p.metricEnabled(m,w));eq(1000,p.off(m,w));eq(900,p.on(m,w));
        }
        eq(SessionStatsHistory.SEEN,p.counter(VgpTriggerPreferences.ENCOUNTERS));
        eq(SessionStatsHistory.CAUGHT,p.counter(VgpTriggerPreferences.CATCHES));
        eq(SessionStatsHistory.STOPS,p.counter(VgpTriggerPreferences.STOPS));
        eq(SessionStatsHistory.HOUR_MS,p.windowMs(VgpTriggerPreferences.HOUR));
        eq(SessionStatsHistory.DAY_MS,p.windowMs(VgpTriggerPreferences.DAY));
        eq(SessionStatsHistory.WEEK_MS,p.windowMs(VgpTriggerPreferences.WEEK));
        // Disabled metric never holds; enabled metric holds at >= off and releases below on.
        eq(false,p.holds(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,false,1000));
        p.set("Enabled","true");eq(false,p.active());
        p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,"Enabled","true");eq(true,p.active());
        eq(false,p.holds(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,false,999));
        eq(true,p.holds(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,false,1000));
        eq(true,p.holds(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,true,900));
        eq(false,p.holds(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,true,899));
        eq("Paused: 24 h encounter limit",p.heldStatus(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,1000));
        // Lowering off below on lowers on with it; setting on above off is rejected; 0 keeps off.
        p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,"Enabled","true");
        p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,"Off","250");
        eq(250,p.on(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR));
        reject(()->p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,"On","251"));
        p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,"On","0");
        eq(true,p.holds(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,true,0));
        eq("Paused: 1 h encounter limit",p.heldStatus(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,250));
        // Several limiters together via HoldTracker: held if any limiter is over, released only when all are back under.
        VgpTriggerPreferences multi=new VgpTriggerPreferences();
        multi.set("Enabled","true");
        multi.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,"Enabled","true");
        multi.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,"Off","1000");
        multi.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,"On","900");
        multi.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK,"Enabled","true");
        multi.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK,"Off","500");
        multi.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK,"On","400");
        VgpTriggerPreferences.HoldTracker tracker=new VgpTriggerPreferences.HoldTracker();
        long[][] counts=new long[VgpTriggerPreferences.METRICS][VgpTriggerPreferences.WINDOWS];
        boolean[] fresh={true,true,true};
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=999;
        counts[VgpTriggerPreferences.CATCHES][VgpTriggerPreferences.WEEK]=499;
        eq(false,tracker.evaluate(multi,true,counts,fresh));
        // Encounters hits 1000 while Catches is under -> held by Encounters.
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=1000;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        eq(VgpTriggerPreferences.ENCOUNTERS,tracker.triggeredMetric());
        eq(VgpTriggerPreferences.LANE_CATCH,tracker.lanes());  // an encounter limit pauses catching only
        // Encounters drops to 950 (still >= 900) and Catches hits 500 -> held; then Encounters drops below 900 while Catches stays >= 400 -> STILL held by Catches.
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=950;
        counts[VgpTriggerPreferences.CATCHES][VgpTriggerPreferences.WEEK]=500;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=899;
        counts[VgpTriggerPreferences.CATCHES][VgpTriggerPreferences.WEEK]=450;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        eq(VgpTriggerPreferences.CATCHES,tracker.triggeredMetric());
        // Both drop below their on thresholds -> released.
        counts[VgpTriggerPreferences.CATCHES][VgpTriggerPreferences.WEEK]=399;
        eq(false,tracker.evaluate(multi,true,counts,fresh));
        // Stale readings preserve an active hold: trip Encounters (off=1000, on=900), drop to 950, go stale, return at 950 -> still held!
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=1000;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=950;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        fresh[VgpTriggerPreferences.DAY]=false;
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=0;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        eq("Paused: waiting for the game's counts",tracker.status());
        eq(VgpTriggerPreferences.LANE_CATCH|VgpTriggerPreferences.LANE_SPIN,tracker.lanes());
        fresh[VgpTriggerPreferences.DAY]=true;
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=950;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        eq(VgpTriggerPreferences.ENCOUNTERS,tracker.triggeredMetric());
        // Changing a different limiter does not release Encounters' hold at 950.
        multi.set(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.HOUR,"Enabled","true");
        multi.set(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.HOUR,"Off","100");
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        eq(VgpTriggerPreferences.ENCOUNTERS,tracker.triggeredMetric());
        // Editing Encounters itself resets its hold so 950 < 1000 releases it.
        multi.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,"On","850");
        eq(false,tracker.evaluate(multi,true,counts,fresh));
        eq(0,tracker.lanes());
        // A PokéStop limit pauses spinning only; with the encounter limit too, both lanes.
        counts[VgpTriggerPreferences.STOPS][VgpTriggerPreferences.HOUR]=100;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        eq(VgpTriggerPreferences.LANE_SPIN,tracker.lanes());
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=1000;
        eq(true,tracker.evaluate(multi,true,counts,fresh));
        eq(VgpTriggerPreferences.LANE_CATCH|VgpTriggerPreferences.LANE_SPIN,tracker.lanes());
        counts[VgpTriggerPreferences.STOPS][VgpTriggerPreferences.HOUR]=0;
        counts[VgpTriggerPreferences.ENCOUNTERS][VgpTriggerPreferences.DAY]=0;
        eq(false,tracker.evaluate(multi,true,counts,fresh));

        p.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY,"Enabled","true");
        p.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY,"Off"," 500 ");
        p.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY,"On","400");
        p.set(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,"Enabled","true");
        p.set(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,"Off","2000");
        p.set(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,"On","1800");
        eq("120 catches in the last 7 d",p.describe(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK,120));
        eq("1 catch in the last 7 d",p.describe(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK,1));
        eq("Paused: 7 d PokéStop limit",p.heldStatus(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,2000));
        for(String[] bad:new String[][]{{"EncountersDayOff","0"},{"CatchesWeekOff","100001"},{"StopsDayOff","x"},{"StopsHourOn","-1"},{"Enabled","yes"},{"StopsWeekEnabled","1"}}){
            String before=p.key();reject(()->p.set(bad[0],bad[1]));eq(before,p.key());}
        reject(()->p.set("Unknown","1"));reject(()->p.set(null,"1"));reject(()->p.set("EncountersDayOff",null));
        reject(()->p.set(3,0,"Off","100"));reject(()->p.set(0,3,"Off","100"));
        Properties saved=new Properties();p.write(saved);eq(28,saved.size());
        VgpTriggerPreferences restored=new VgpTriggerPreferences();restored.read(saved);eq(p.key(),restored.key());
        // Migration from old single-trigger format (enabled, disabled, invalid old values, and prepareImport over existing new keys).
        Properties legacy=new Properties();
        legacy.setProperty("vgpTriggerEnabled","true");
        legacy.setProperty("vgpTriggerMetric","1");
        legacy.setProperty("vgpTriggerWindow","0");
        legacy.setProperty("vgpTriggerOff","300");
        legacy.setProperty("vgpTriggerOn","200");
        VgpTriggerPreferences migrated=new VgpTriggerPreferences();migrated.read(legacy);
        eq(true,migrated.enabled());eq(true,migrated.active());
        eq(true,migrated.metricEnabled(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.HOUR));
        eq(false,migrated.metricEnabled(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY));
        eq(300,migrated.off(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.HOUR));
        eq(200,migrated.on(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.HOUR));
        Properties migratedOut=new Properties();migrated.write(migratedOut);
        eq(false,migratedOut.containsKey("vgpTriggerMetric"));
        eq("true",migratedOut.getProperty("vgpTriggerCatchesHourEnabled"));
        // Disabled legacy trigger keeps its chosen metric/window/values while master switch stays off.
        Properties legacyDisabled=new Properties();
        legacyDisabled.setProperty("vgpTriggerEnabled","false");
        legacyDisabled.setProperty("vgpTriggerMetric","2");
        legacyDisabled.setProperty("vgpTriggerWindow","1");
        legacyDisabled.setProperty("vgpTriggerOff","800");
        legacyDisabled.setProperty("vgpTriggerOn","600");
        VgpTriggerPreferences migratedDisabled=new VgpTriggerPreferences();migratedDisabled.read(legacyDisabled);
        eq(false,migratedDisabled.enabled());eq(false,migratedDisabled.active());
        eq(true,migratedDisabled.metricEnabled(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.DAY));
        eq(800,migratedDisabled.off(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.DAY));
        eq(600,migratedDisabled.on(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.DAY));
        migratedDisabled.set("Enabled","true");eq(true,migratedDisabled.active());
        // Invalid old values fall back safely to defaults (and on > off clamps to off).
        Properties legacyBad=new Properties();
        legacyBad.setProperty("vgpTriggerEnabled","true");
        legacyBad.setProperty("vgpTriggerMetric","9");
        legacyBad.setProperty("vgpTriggerWindow","5");
        legacyBad.setProperty("vgpTriggerOff","0");
        legacyBad.setProperty("vgpTriggerOn","bad");
        VgpTriggerPreferences migratedBad=new VgpTriggerPreferences();migratedBad.read(legacyBad);
        eq(true,migratedBad.active());
        eq(true,migratedBad.metricEnabled(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY));
        eq(1000,migratedBad.off(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY));
        eq(900,migratedBad.on(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY));
        Properties legacyClamp=new Properties();
        legacyClamp.setProperty("vgpTriggerEnabled","true");
        legacyClamp.setProperty("vgpTriggerMetric","1");
        legacyClamp.setProperty("vgpTriggerWindow","1");
        legacyClamp.setProperty("vgpTriggerOff","300");
        legacyClamp.setProperty("vgpTriggerOn","500");
        VgpTriggerPreferences migratedClamp=new VgpTriggerPreferences();migratedClamp.read(legacyClamp);
        eq(300,migratedClamp.off(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY));
        eq(300,migratedClamp.on(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY));
        // Simulating backup import onto a fresh install whose exported settings already have all new keys.
        Properties freshInstall=new Properties();new VgpTriggerPreferences().write(freshInstall);
        freshInstall.putAll(legacy);
        VgpTriggerPreferences.prepareImport(legacy,freshInstall);
        VgpTriggerPreferences imported=new VgpTriggerPreferences();imported.read(freshInstall);
        eq(true,imported.active());
        eq(true,imported.metricEnabled(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.HOUR));
        eq(300,imported.off(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.HOUR));
        eq(200,imported.on(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.HOUR));
        // Invalid stored values fall back to defaults.
        Properties odd=new Properties();odd.setProperty("vgpTriggerCatchesWeekOff","0");
        restored.read(odd);eq(1000,restored.off(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK));
        restored.read(new Properties());eq(new VgpTriggerPreferences().key(),restored.key());
        System.out.println("VgpTriggerPreferencesTest passed");
    }
}
