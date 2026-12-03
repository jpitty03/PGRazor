package dev.pgrazor;
import java.util.Properties;
public final class VgpTriggerPreferencesTest {
    static void eq(Object expected,Object actual){if(!expected.equals(actual))throw new AssertionError(expected+" != "+actual);}
    static void reject(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Accepted invalid input");}
    public static void main(String[] args){
        VgpTriggerPreferences p=new VgpTriggerPreferences();
        eq(false,p.enabled());eq(false,p.anyMetricEnabled());eq(false,p.active());
        for(int m=0;m<VgpTriggerPreferences.METRICS;m++){eq(false,p.metricEnabled(m));eq(VgpTriggerPreferences.DAY,p.window(m));eq(1000,p.off(m));}
        eq(SessionStatsHistory.SEEN,p.counter(VgpTriggerPreferences.ENCOUNTERS));
        eq(SessionStatsHistory.CAUGHT,p.counter(VgpTriggerPreferences.CATCHES));
        eq(SessionStatsHistory.STOPS,p.counter(VgpTriggerPreferences.STOPS));
        eq(SessionStatsHistory.DAY_MS,p.windowMs(VgpTriggerPreferences.ENCOUNTERS));
        // Disabled metric never holds; enabled metric holds at >= off and releases below off.
        eq(false,p.holds(VgpTriggerPreferences.ENCOUNTERS,1000));
        p.set("Enabled","true");eq(false,p.active());
        p.set(VgpTriggerPreferences.ENCOUNTERS,"Enabled","true");eq(true,p.active());
        eq(false,p.holds(VgpTriggerPreferences.ENCOUNTERS,999));eq(true,p.holds(VgpTriggerPreferences.ENCOUNTERS,1000));
        eq("Auto off: 1,000 encounters in 24 h",p.heldStatus(VgpTriggerPreferences.ENCOUNTERS,1000));
        // All three metrics can be enabled and configured independently at once.
        p.set(VgpTriggerPreferences.CATCHES,"Enabled","true");
        p.set(VgpTriggerPreferences.CATCHES,"Window","0");
        p.set(VgpTriggerPreferences.CATCHES,"Off"," 500 ");
        p.set(VgpTriggerPreferences.STOPS,"Enabled","true");
        p.set(VgpTriggerPreferences.STOPS,"Window","0");
        p.set(VgpTriggerPreferences.STOPS,"Off","2000");
        eq(SessionStatsHistory.HOUR_MS,p.windowMs(VgpTriggerPreferences.CATCHES));
        eq(500,p.off(VgpTriggerPreferences.CATCHES));eq(2000,p.off(VgpTriggerPreferences.STOPS));
        eq(true,p.holds(VgpTriggerPreferences.CATCHES,500));eq(false,p.holds(VgpTriggerPreferences.CATCHES,499));
        eq(false,p.holds(VgpTriggerPreferences.STOPS,1999));eq(true,p.holds(VgpTriggerPreferences.STOPS,2000));
        eq("120 catches in the last hour",p.describe(VgpTriggerPreferences.CATCHES,120));
        eq("1 catch in the last hour",p.describe(VgpTriggerPreferences.CATCHES,1));
        eq("Auto off: 2,000 PokéStops spun in 1 h",p.heldStatus(VgpTriggerPreferences.STOPS,2000));
        for(String[] bad:new String[][]{{"EncountersOff","0"},{"CatchesOff","100001"},{"StopsOff","x"},{"CatchesWindow","2"},{"Enabled","yes"},{"StopsEnabled","1"}}){
            String before=p.key();reject(()->p.set(bad[0],bad[1]));eq(before,p.key());}
        reject(()->p.set("Unknown","1"));reject(()->p.set(null,"1"));reject(()->p.set("EncountersOff",null));
        reject(()->p.set(3,"Off","100"));reject(()->p.set(-1,"Off","100"));
        Properties saved=new Properties();p.write(saved);eq(10,saved.size());
        VgpTriggerPreferences restored=new VgpTriggerPreferences();restored.read(saved);eq(p.key(),restored.key());
        // Invalid stored values fall back to defaults.
        Properties odd=new Properties();odd.setProperty("vgpTriggerCatchesOff","0");odd.setProperty("vgpTriggerStopsWindow","9");
        restored.read(odd);eq(1000,restored.off(VgpTriggerPreferences.CATCHES));eq(VgpTriggerPreferences.DAY,restored.window(VgpTriggerPreferences.STOPS));
        restored.read(new Properties());eq(new VgpTriggerPreferences().key(),restored.key());
        System.out.println("VgpTriggerPreferencesTest passed");
    }
}
