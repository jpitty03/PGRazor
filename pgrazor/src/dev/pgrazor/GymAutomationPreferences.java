package dev.pgrazor;

import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** Pure Java account configuration and native wire serialization for the Gym Slotter & Berry Feeder. */
public final class GymAutomationPreferences {
    // The map overlay is opt-in; a saved choice, on or off, is kept.
    private boolean deploy, feed, feedRemote, fallback, overlay, running;
    private int nanabReserve=50, razzReserve=50;
    /** The storage tag that marks gym defenders, without its #. */
    static final String DEFAULT_TAG="Gym";
    private String tag=DEFAULT_TAG;

    /** A tag as the native side accepts it: no leading #, 1 to 64 UTF-8 bytes, no pipe or control characters. */
    static String normalizedTag(String input){
        String value=input==null?"":input.trim();
        if(value.startsWith("#"))value=value.substring(1).trim();
        if(value.isEmpty())throw new IllegalArgumentException("Enter a tag name.");
        if(value.getBytes(StandardCharsets.UTF_8).length>64)throw new IllegalArgumentException("That tag is too long.");
        for(int i=0;i<value.length();i++){
            char c=value.charAt(i);
            boolean pair=Character.isHighSurrogate(c)&&i+1<value.length()&&Character.isLowSurrogate(value.charAt(i+1));
            if(c=='|'||Character.isISOControl(c)||(Character.isSurrogate(c)&&!pair))
                throw new IllegalArgumentException("That tag has a character that cannot be used.");
            if(pair)i++;
        }
        return value;
    }
    private static String tag(Properties p){
        try{return normalizedTag(p.getProperty("gymAutomationTag",DEFAULT_TAG));}catch(IllegalArgumentException e){return DEFAULT_TAG;}
    }

    private static int number(Properties p,String key,int fallback,int min,int max){
        try{int n=Integer.parseInt(p.getProperty("gymAutomation"+key,""));return n>=min&&n<=max?n:fallback;}
        catch(NumberFormatException e){return fallback;}
    }
    private static boolean flag(Properties p,String key,boolean fallback){
        String s=p.getProperty("gymAutomation"+key);return "true".equals(s)?true:"false".equals(s)?false:fallback;
    }
    public synchronized void read(Properties p){
        running=false;
        deploy=flag(p,"Deploy",false);feed=flag(p,"Feed",false);fallback=flag(p,"Fallback",false);
        feedRemote=flag(p,"FeedRemote",false);tag=tag(p);
        overlay=flag(p,"Overlay",false);
        nanabReserve=number(p,"NanabReserve",50,0,1000);razzReserve=number(p,"RazzReserve",50,0,1000);
    }
    public synchronized void write(Properties p){
        p.setProperty("gymAutomationDeploy",String.valueOf(deploy));p.setProperty("gymAutomationFeed",String.valueOf(feed));
        p.setProperty("gymAutomationFallback",String.valueOf(fallback));
        p.setProperty("gymAutomationFeedRemote",String.valueOf(feedRemote));p.setProperty("gymAutomationTag",tag);
        p.setProperty("gymAutomationOverlay",String.valueOf(overlay));
        p.setProperty("gymAutomationNanabReserve",String.valueOf(nanabReserve));
        p.setProperty("gymAutomationRazzReserve",String.valueOf(razzReserve));
    }
    public synchronized String config(){return config(false);}
    public synchronized String config(boolean gymSpinActive){
        return wire(running&&deploy,running&&feed,gymSpinActive,running&&feed&&feedRemote);
    }
    /** Auto Gym's own deploy and feed choices, whatever this feature's switches say. It feeds nearby gyms only. */
    public synchronized String autoGymConfig(boolean deploy,boolean feed,boolean gymSpinActive){
        return wire(deploy,feed,gymSpinActive,false);
    }
    /** Read by pgr_gym::parse; the tag is last because it may contain a semicolon. */
    private String wire(boolean deploy,boolean feed,boolean spin,boolean remote){
        return "3;"+(deploy?1:0)+";"+(feed?1:0)+";"+(fallback?1:0)+";"+nanabReserve+";"+razzReserve+";"+(spin?1:0)+";"+(remote?1:0)+";"+tag;
    }
    public synchronized boolean deploy(){return deploy;}
    public synchronized boolean feed(){return feed;}
    public synchronized boolean feedRemote(){return feedRemote;}
    public synchronized String tag(){return tag;}
    public synchronized boolean fallback(){return fallback;}
    public synchronized boolean overlay(){return overlay;}
    public synchronized boolean running(){return running;}
    public synchronized boolean effectiveDeploy(){return running&&deploy;}
    public synchronized boolean effectiveFeed(){return running&&feed;}
    /** Starting requires at least one selected action; no selection is changed. */
    public synchronized boolean start(){
        if(!deploy&&!feed)return false;
        running=true;return true;
    }
    public synchronized void stop(){running=false;}
    /** Cooldown trips the whole run once and keeps its selected actions. */
    public synchronized boolean stopForCooldown(boolean active){
        if(!active||!running)return false;
        running=false;return true;
    }
    public synchronized int nanabReserve(){return nanabReserve;}
    public synchronized int razzReserve(){return razzReserve;}
    /** Validates a complete prospective snapshot before replacing any state. */
    public synchronized void set(String suffix,String value){
        if(suffix==null||value==null)throw new IllegalArgumentException("Setting key and value are required.");
        Properties p=new Properties();write(p);p.setProperty("gymAutomation"+suffix,value);
        GymAutomationPreferences candidate=new GymAutomationPreferences();candidate.read(p);
        Properties normalized=new Properties();candidate.write(normalized);
        if(!value.equals(normalized.getProperty("gymAutomation"+suffix)))
            throw new IllegalArgumentException("Invalid gym automation "+suffix);
        boolean wasRunning=running;
        read(p);
        running=wasRunning&&(deploy||feed);
    }
}
