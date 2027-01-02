package dev.pgrazor;
import java.util.Properties;
public final class SmartCatchPreferencesTest {
    static int checks;
    static void eq(Object expected,Object actual){checks++;if(!expected.equals(actual))throw new AssertionError(expected+" != "+actual);}
    static void reject(Runnable action){checks++;try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Accepted invalid input");}
    public static void main(String[] args){
        SmartCatchPreferences p=new SmartCatchPreferences();
        String defaults="5;1;1;;1;1500;30;3;1;0;75;;;0";
        eq(defaults,p.config());
        {Properties off=new Properties();off.setProperty("smartCatchEnabled","false");p.read(off);eq(true,p.enabled());reject(()->p.set("Enabled","false"));p.read(new Properties());}
        eq(false,p.spinGyms());
        eq(true,p.premium());eq(true,p.premiumIv());eq(true,p.premiumRare());
        p.set("PremiumRare","false");eq(false,p.premiumRare());eq(true,p.premium());eq(true,p.premiumIv());
        {Properties saved=new Properties();p.write(saved);eq("false",saved.getProperty("smartCatchPremiumRare"));SmartCatchPreferences copy=new SmartCatchPreferences();copy.read(saved);eq(false,copy.premiumRare());}
        reject(()->p.set("PremiumRare","yes"));eq(false,p.premiumRare());
        p.read(new Properties());eq(true,p.premiumRare()); // missing (older accounts): on
        for(boolean on:new boolean[]{false,true}){
            Properties old=new Properties();old.setProperty("smartCatchPremium",String.valueOf(on));
            p.read(old);eq(on,p.premium());eq(on,p.premiumIv());
            p.set("Premium",String.valueOf(!on));eq(!on,p.premium());eq(on,p.premiumIv());
            p.read(old);
            p.set("PremiumIv",String.valueOf(!on));eq(on,p.premium());eq(!on,p.premiumIv());
            Properties split=new Properties();p.write(split);
            SmartCatchPreferences copy=new SmartCatchPreferences();copy.read(split);
            eq(on,copy.premium());eq(!on,copy.premiumIv());
            p.set("Premium",String.valueOf(!on));eq(!on,p.premiumIv());
            reject(()->p.set("PremiumIv","yes"));eq(!on,p.premiumIv());
            // Switching to a legacy account must not inherit the previous account's split flag.
            p.read(old);eq(on,p.premiumIv());
        }
        p.read(new Properties());
        eq(true,SmartCatchPreferences.matchesSpecies(25,"Pikachu","PIKA"));
        eq(true,SmartCatchPreferences.matchesSpecies(25,"Pikachu"," #25 "));
        eq(true,SmartCatchPreferences.matchesSpecies(25,"",""));
        eq(false,SmartCatchPreferences.matchesSpecies(25,"Pikachu","Eevee"));
        String[][] values={{"Enabled","true"},{"Ball","3"},{"Berry","708,701"},{"Premium","false"},{"HighCp","10000"},{"HighLevel","50"},{"Grade","0"},{"Curve","false"},{"CandySpecies"," 25,1,25,2000 "}};
        for(String[] v:values)p.set(v[0],v[1]);
        eq("5;1;3;708,701;0;10000;50;0;0;0;75;1,25,2000;;0",p.config());
        p.set("SpinGyms","true");eq(true,p.spinGyms());eq("5;1;3;708,701;0;10000;50;0;0;0;75;1,25,2000;;0",p.config());
        p.set("AutoBall","true");p.set("AutoBallTarget","85");eq(true,p.autoBall());eq(85,p.autoBallTarget());
        eq("5;1;3;708,701;0;10000;50;0;0;1;85;1,25,2000;;0",p.config());
        p.set("CatchSpecies"," 415,415 ");eq("415",p.catchSpecies());eq("5;1;3;708,701;0;10000;50;0;0;1;85;1,25,2000;415;0",p.config());
        p.set("CatchSpecies","");eq("",p.catchSpecies());p.set("CatchSpecies","415,25");eq("5;1;3;708,701;0;10000;50;0;0;1;85;1,25,2000;25,415;0",p.config());
        Properties saved=new Properties();p.write(saved);eq(20,saved.size());eq("3",saved.getProperty("smartCatchMaxBall"));p.set("MaxBall","2");eq(2,p.maxBall());eq("false",saved.getProperty("smartCatchBackgroundOnly"));p.set("BackgroundOnly","true");eq(true,p.backgroundOnly());p.set("BackgroundOnly","false");eq("false",saved.getProperty("smartCatchShinyOnly"));p.set("ShinyOnly","true");eq(true,p.shinyOnly());try{p.set("ShinyOnly","yes");throw new AssertionError("shiny-only yes accepted");}catch(IllegalArgumentException expected){}eq(true,p.shinyOnly());p.set("ShinyOnly","false");eq("0",saved.getProperty("smartCatchSpeed"));
        p.set("Speed","2");eq(2,p.speed());p.set("Speed","4");eq(4,p.speed());p.set("Speed","5");eq(5,p.speed());try{p.set("Speed","6");throw new AssertionError("speed 6 accepted");}catch(IllegalArgumentException expected){}eq(5,p.speed());p.set("Speed","0");eq("25,415",saved.getProperty("smartCatchCatchSpecies"));
        SmartCatchPreferences restored=new SmartCatchPreferences();restored.read(saved);eq(p.config(),restored.config());eq(true,restored.spinGyms());
        // Autoball suspends the two overrides without overwriting either value.
        eq(true,restored.autoBall());
        restored.set("AutoBall","false");eq(10000,restored.highCp());eq(50,restored.highLevel());
        restored.set("HighCp","0");restored.set("HighLevel","28");
        restored.set("AutoBall","true");restored.set("AutoBall","false");
        eq(0,restored.highCp());eq(28,restored.highLevel());
        Properties legacy=new Properties();legacy.setProperty("gymAutomationSpin","true");
        restored.read(legacy);eq(true,restored.spinGyms());
        restored.write(legacy);eq(false,legacy.containsKey("gymAutomationSpin"));eq("true",legacy.getProperty("smartCatchSpinGyms"));
        legacy.setProperty("smartCatchSpinGyms","false");legacy.setProperty("gymAutomationSpin","true");
        restored.read(legacy);eq(false,restored.spinGyms()); // New key wins over legacy.
        restored.read(new Properties());eq(defaults,restored.config());eq(false,restored.spinGyms());
        String[][] invalid={{"Enabled","yes"},{"Ball","4"},{"Berry","707,701"},{"Premium","TRUE"},{"HighCp","-1"},{"HighLevel","51"},{"Grade","4"},{"Variety","4"},{"Curve","1"},{"SpinGyms","1"},{"AutoBall","1"},{"AutoBallTarget","0"},{"CandySpecies","0"},{"CatchSpecies","2001"}};
        Properties bad=new Properties();for(String[] v:invalid)bad.setProperty("smartCatch"+v[0],v[1]);
        p.read(bad);eq(defaults,p.config());
        for(String[] v:invalid){String before=p.config();reject(()->p.set(v[0],v[1]));eq(before,p.config());}
        reject(()->p.set("Unknown","1"));
        reject(()->p.set(null,"1"));reject(()->p.set("Ball",null));
        eq(defaults,p.config());
        for(String value:new String[]{"1,,2","1,","x","0","2001","-1","1;2"})reject(()->SmartCatchPreferences.normalizeSpecies(value));
        eq("",SmartCatchPreferences.normalizeSpecies("  "));
        eq("1,25,2000",SmartCatchPreferences.normalizeSpecies("2000,25,1,25"));
        StringBuilder ids=new StringBuilder();for(int n=1;n<=200;n++){if(n>1)ids.append(',');ids.append(n);}
        eq(ids.toString(),SmartCatchPreferences.normalizeSpecies(ids.toString()));
        reject(()->SmartCatchPreferences.normalizeSpecies(ids+",201"));
        // Catch-only holds every dex id, so an inverted list survives set, save and restore; candy stays at 200.
        StringBuilder every=new StringBuilder(ids);for(int n=201;n<=2000;n++)every.append(',').append(n);
        SmartCatchPreferences full=new SmartCatchPreferences();full.set("CatchSpecies",every.toString());eq(every.toString(),full.catchSpecies());
        full.set("CandySpecies",ids.toString());eq(true,full.config().length()<12288-64); // PGR_SMART_CONFIG_MAX, less Control's suffix
        Properties fullSaved=new Properties();full.write(fullSaved);
        SmartCatchPreferences fullRestored=new SmartCatchPreferences();fullRestored.read(fullSaved);eq(full.config(),fullRestored.config());
        reject(()->full.set("CatchSpecies",every+",1"));reject(()->full.set("CandySpecies",ids+",201"));eq(every.toString(),full.catchSpecies());
        for(String berries:new String[]{"","701","703,705","706,708,701"}){p.set("Berry",berries);eq(berries,p.berries());}
        for(String invalidBerries:new String[]{"0","707","701,701","701,703,705,706","701,"," 701"})reject(()->p.set("Berry",invalidBerries));
        Properties single=new Properties();single.setProperty("smartCatchBerry","0");p.read(single);eq("",p.berries()); // single-berry off
        single.setProperty("smartCatchBerry","706");p.read(single);eq("706",p.berries());                              // single-berry choice
        for(int t:new int[]{1,50,99}){p.set("AutoBallTarget",String.valueOf(t));eq(t,p.autoBallTarget());}
        reject(()->p.set("AutoBallTarget","100"));
        p.set("HighCp","0");p.set("HighLevel","0");p.set("Grade","3");p.set("Ball","1");
        eq(0,p.highCp());eq(0,p.highLevel());eq(3,p.grade());eq(1,p.ball());
        p.set("Variety","2");eq(2,p.variety());eq(true,p.config().endsWith(";2"));p.set("Variety","0");eq(0,p.variety());
        System.out.println("SmartCatchPreferences: "+checks+" checks passed");
    }
}
