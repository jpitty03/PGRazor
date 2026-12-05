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
        eq("Auto off: 1,000 encounters in 24 h, on below 900",p.heldStatus(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.DAY,1000));
        // Lowering off below on lowers on with it; setting on above off is rejected; 0 keeps off.
        p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,"Enabled","true");
        p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,"Off","250");
        eq(250,p.on(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR));
        reject(()->p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,"On","251"));
        p.set(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,"On","0");
        eq(true,p.holds(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,true,0));
        eq("Auto off: 250 encounters in 1 h, stays off",p.heldStatus(VgpTriggerPreferences.ENCOUNTERS,VgpTriggerPreferences.HOUR,250));
        // Two or more limiters active at once across different metrics and windows.
        p.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY,"Enabled","true");
        p.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY,"Off"," 500 ");
        p.set(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY,"On","400");
        p.set(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,"Enabled","true");
        p.set(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,"Off","2000");
        p.set(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,"On","1800");
        eq(true,p.holds(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.DAY,false,500));
        eq(false,p.holds(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,false,1999));
        eq(true,p.holds(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,true,1800));
        eq(false,p.holds(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,true,1799));
        eq("120 catches in the last 7 d",p.describe(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK,120));
        eq("1 catch in the last 7 d",p.describe(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK,1));
        eq("Auto off: 2,000 PokéStops spun in 7 d, on below 1,800",p.heldStatus(VgpTriggerPreferences.STOPS,VgpTriggerPreferences.WEEK,2000));
        for(String[] bad:new String[][]{{"EncountersDayOff","0"},{"CatchesWeekOff","100001"},{"StopsDayOff","x"},{"StopsHourOn","-1"},{"Enabled","yes"},{"StopsWeekEnabled","1"}}){
            String before=p.key();reject(()->p.set(bad[0],bad[1]));eq(before,p.key());}
        reject(()->p.set("Unknown","1"));reject(()->p.set(null,"1"));reject(()->p.set("EncountersDayOff",null));
        reject(()->p.set(3,0,"Off","100"));reject(()->p.set(0,3,"Off","100"));
        Properties saved=new Properties();p.write(saved);eq(28,saved.size());
        VgpTriggerPreferences restored=new VgpTriggerPreferences();restored.read(saved);eq(p.key(),restored.key());
        // Migration from old single-trigger format.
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
        // Invalid stored values fall back to defaults.
        Properties odd=new Properties();odd.setProperty("vgpTriggerCatchesWeekOff","0");
        restored.read(odd);eq(1000,restored.off(VgpTriggerPreferences.CATCHES,VgpTriggerPreferences.WEEK));
        restored.read(new Properties());eq(new VgpTriggerPreferences().key(),restored.key());
        System.out.println("VgpTriggerPreferencesTest passed");
    }
}
