package dev.pgrazor;

/** Auto incubation must reach the screen policy even when the current screen is not the map. */
public final class ControlEggInventoryTest {
    private static void set(String name,boolean value)throws Exception{
        java.lang.reflect.Field f=Control.class.getDeclaredField(name);f.setAccessible(true);f.set(null,value);
    }
    public static void main(String[] args)throws Exception{
        for(boolean skip:new boolean[]{false,true})for(boolean incubate:new boolean[]{false,true})for(boolean egg:new boolean[]{false,true}){
            set("skipCutscenes",skip);set("autoIncubate",incubate);set("friendLevelUpLuckyEgg",egg);
            String expected=(incubate?"K6|":"K3|")+(skip?1:0)+"|"+(incubate?1:0)+"|"+(egg?1:0)+(incubate?"|0|1":"");
            if(!Control.cutsceneSkipConfig().equals(expected))throw new AssertionError(expected+" got "+Control.cutsceneSkipConfig());
            if(Control.incubatorAllowed())throw new AssertionError("Fixture must not be map-ready");
        }
        set("skipCutscenes",false);set("autoIncubate",false);set("friendLevelUpLuckyEgg",false);
        MultiAccount.busy=true;prompts(true);
        MultiAccount.paused=true;prompts(false);
        MultiAccount.busy=MultiAccount.paused=false;
        ShinyScanner.scanning=true;prompts(true);ShinyScanner.scanning=false;
        set("vgpEnabled",true);prompts(true);set("vgpEnabled",false);
        java.util.Properties p=new java.util.Properties();
        p.setProperty("researchClaimSpecial","true");ResearchSettings.read(p);prompts(true);
        ResearchSettings.read(new java.util.Properties());prompts(false);
        System.out.println("PASS egg policy transport: all three raw setting flags preserved, no map-ready dependency");
    }
    private static void prompts(boolean on){
        String value=Control.cutsceneSkipConfig();
        if(!value.equals(on?"K6|0|0|0|0|1":"K3|0|0|0"))throw new AssertionError(value);
    }
}
