package dev.pgrazor;

import java.util.Properties;

public final class GymAutomationPreferencesTest {
    static int checks;
    static void eq(Object expected,Object actual){checks++;if(!expected.equals(actual))throw new AssertionError(expected+" != "+actual);}
    static void reject(Runnable action){checks++;try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Accepted invalid input");}

    public static void main(String[] args){
        GymAutomationPreferences p=new GymAutomationPreferences();
        String defaults="3;0;0;0;50;50;0;0;Gym";
        eq(defaults,p.config());eq(false,p.running());eq(false,p.overlay());
        p.set("Overlay","true");eq(true,p.overlay());p.set("Overlay","false");
        eq(false,p.start());

        p.set("Deploy","true");p.set("Feed","true");p.set("Fallback","true");
        p.set("NanabReserve","1000");p.set("RazzReserve","0");
        eq(false,p.running());eq("3;0;0;1;1000;0;0;0;Gym",p.config());
        eq(true,p.start());eq("3;1;1;1;1000;0;0;0;Gym",p.config());
        eq("3;1;1;1;1000;0;1;0;Gym",p.config(true)); // VGP spin is independent of gym master.
        Properties saved=new Properties();p.write(saved);eq(8,saved.size());
        GymAutomationPreferences restored=new GymAutomationPreferences();restored.read(saved);
        eq(false,restored.running());eq(true,restored.deploy());eq(true,restored.feed());
        eq("3;0;0;1;1000;0;0;0;Gym",restored.config());
        eq("3;0;0;1;1000;0;1;0;Gym",restored.config(true));
        restored.read(new Properties());eq(defaults,restored.config());

        eq(false,p.stopForCooldown(false));eq(true,p.running());
        eq(true,p.stopForCooldown(true));eq(false,p.running());
        eq(true,p.deploy());eq(true,p.feed());eq("3;0;0;1;1000;0;0;0;Gym",p.config());
        eq(false,p.stopForCooldown(true));eq(false,p.running());
        eq(true,p.start());
        p.set("NanabReserve","123");eq(true,p.running());
        p.set("Fallback","false");eq(true,p.running());
        p.set("Overlay","false");eq(true,p.running());eq(false,p.overlay());
        p.set("Deploy","false");eq(true,p.running());eq("3;0;1;0;123;0;0;0;Gym",p.config());
        p.set("Feed","false");eq(false,p.running());eq("3;0;0;0;123;0;0;0;Gym",p.config());
        eq(false,p.start());
        eq("3;0;0;0;123;0;1;0;Gym",p.config(true));
        p.set("Overlay","true");eq(false,p.running());
        p.set("Feed","true");eq(false,p.running());eq(true,p.start());
        p.stop();eq(false,p.running());eq(true,p.feed());

        // Remote feeding goes out only while the run feeds, and never for Auto Gym.
        p.set("FeedRemote","true");eq("3;0;0;0;123;0;0;0;Gym",p.config());
        eq(true,p.start());eq("3;0;1;0;123;0;0;1;Gym",p.config());
        eq("3;1;1;0;123;0;0;0;Gym",p.autoGymConfig(true,true,false));
        p.set("Deploy","true");p.set("Feed","false");eq("3;1;0;0;123;0;0;0;Gym",p.config());
        p.set("Feed","true");p.stop();
        // The tag: stored without its #, last in the text so it may contain a semicolon.
        eq("g",GymAutomationPreferences.normalizedTag(" # g "));
        eq("\u00e9 \ud83d\udee1",GymAutomationPreferences.normalizedTag("#\u00e9 \ud83d\udee1"));
        p.set("Tag","a;b");eq("a;b",p.tag());eq("3;0;0;0;123;0;0;0;a;b",p.config());
        Properties tagSaved=new Properties();p.write(tagSaved);
        GymAutomationPreferences tagRestored=new GymAutomationPreferences();tagRestored.read(tagSaved);
        eq("a;b",tagRestored.tag());eq(true,tagRestored.feedRemote());
        StringBuilder longest=new StringBuilder();for(int i=0;i<64;i++)longest.append('x');
        eq(longest.toString(),GymAutomationPreferences.normalizedTag(longest.toString()));
        for(String bad:new String[]{null,"","#"," ","a|b","a\nb",longest+"x","\ud83d"}){
            final String value=bad;reject(()->GymAutomationPreferences.normalizedTag(value));
        }
        tagSaved.setProperty("gymAutomationTag","a|b");tagRestored.read(tagSaved);eq("Gym",tagRestored.tag());
        p.set("Tag","Gym");p.set("FeedRemote","false");p.set("Deploy","false");

        Properties overlaySaved=new Properties();p.write(overlaySaved);
        GymAutomationPreferences overlayRestored=new GymAutomationPreferences();overlayRestored.read(overlaySaved);
        eq(true,overlayRestored.overlay());eq(false,overlayRestored.running());
        String[][] invalid={{"Deploy","yes"},{"Feed","1"},{"Fallback","TRUE"},
            {"Overlay","yes"},{"FeedRemote","1"},{"Tag","#Gym"},{"Tag",""},{"NanabReserve","-1"},{"RazzReserve","1001"}};
        for(String[] value:invalid){String before=p.config();reject(()->p.set(value[0],value[1]));eq(before,p.config());}
        reject(()->p.set("Unknown","1"));reject(()->p.set(null,"1"));reject(()->p.set("Deploy",null));
        reject(()->p.set("NanabReserve"," 50 "));
        p.read(new Properties());eq(defaults,p.config());eq(false,p.running());eq(false,p.overlay());
        System.out.println("GymAutomationPreferences: "+checks+" checks passed");
    }
}
