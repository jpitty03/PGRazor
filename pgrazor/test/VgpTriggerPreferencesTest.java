package dev.pgrazor;
import java.util.Properties;
public final class VgpTriggerPreferencesTest {
    static void eq(Object expected,Object actual){if(!expected.equals(actual))throw new AssertionError(expected+" != "+actual);}
    static void reject(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Accepted invalid input");}
    public static void main(String[] args){
        VgpTriggerPreferences p=new VgpTriggerPreferences();
        eq(false,p.enabled());eq(VgpTriggerPreferences.ENCOUNTERS,p.metric());eq(VgpTriggerPreferences.DAY,p.window());eq(1000,p.off());eq(900,p.on());
        eq(SessionStatsHistory.SEEN,p.counter());eq(SessionStatsHistory.DAY_MS,p.windowMs());
        // Off at 1,000; back on below 900.
        eq(false,p.holds(false,999));eq(true,p.holds(false,1000));
        eq(true,p.holds(true,950));eq(true,p.holds(true,900));eq(false,p.holds(true,899));
        eq("Auto off: 1,000 encounters in 24 h, on below 900",p.heldStatus(1000));
        p.set("Enabled","true");p.set("Metric","1");p.set("Window","0");
        eq(SessionStatsHistory.CAUGHT,p.counter());eq(SessionStatsHistory.HOUR_MS,p.windowMs());
        eq("120 catches in the last hour",p.describe(120));eq("1 catch in the last hour",p.describe(1));
        p.set("Metric","2");eq(SessionStatsHistory.STOPS,p.counter());
        // Lowering the off value lowers the on value with it; an on value above off is refused.
        p.set("Off","500");eq(500,p.off());eq(500,p.on());
        reject(()->p.set("On","501"));eq(500,p.on());
        p.set("On"," 400 ");eq(400,p.on());
        p.set("Off","2000");eq(400,p.on());
        // On 0: never comes back on.
        p.set("On","0");eq(true,p.holds(true,0));eq(false,p.holds(false,1999));
        eq("Auto off: 2,000 PokéStops spun in 1 h, stays off",p.heldStatus(2000));
        for(String[] bad:new String[][]{{"Off","0"},{"Off","100001"},{"Off","x"},{"On","-1"},{"Metric","3"},{"Window","2"},{"Enabled","yes"}}){
            String before=p.key();reject(()->p.set(bad[0],bad[1]));eq(before,p.key());}
        reject(()->p.set("Unknown","1"));reject(()->p.set(null,"1"));reject(()->p.set("Off",null));
        Properties saved=new Properties();p.write(saved);eq(5,saved.size());
        VgpTriggerPreferences restored=new VgpTriggerPreferences();restored.read(saved);eq(p.key(),restored.key());
        // A stored on value above the off value is lowered; invalid values fall back to the defaults.
        Properties odd=new Properties();odd.setProperty("vgpTriggerOff","300");odd.setProperty("vgpTriggerOn","800");odd.setProperty("vgpTriggerMetric","9");
        restored.read(odd);eq(300,restored.off());eq(300,restored.on());eq(0,restored.metric());
        restored.read(new Properties());eq(new VgpTriggerPreferences().key(),restored.key());
        System.out.println("VgpTriggerPreferencesTest passed");
    }
}
