package dev.pgrazor;

import android.os.SystemClock;
import java.util.List;
import org.json.JSONObject;

/** Drives the real controller and hunt through game snapshots and correlated encounter responses. */
public final class SmartHuntTest {
    static long seq;
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    static void snapshot(String rows){
        Control.nearby.touch();
        check(Control.nearby.accept("{session:"+Control.nearby.session()+",seq:"+(++seq)+",status:'"+(rows.isEmpty()?"empty":"ready")+"',rows:["+rows+"]}"),"snapshot");
    }
    static void tick(){SystemClock.now+=1100;SmartHunt.tick(null);}
    static void start(int rules,boolean auto){
        SmartHunt.stop();Control.nearbyHunt=Hunt.ACTIVE|rules;SmartHunt.start(Control.nearbyHunt,auto);
    }
    static JSONObject event(long request,String phase)throws Exception{
        return new JSONObject().put("request",request).put("phase",phase).put("species",25)
            .put("iv",new org.json.JSONArray("[15,15,15]"));
    }
    static long request(){
        String config=SmartHunt.config();
        check(config!=null&&config.endsWith("|88|0|1|0|0"),"check exact nearest eligible ID before spending: "+config);
        return Long.parseLong(config.split("[|]")[1]);
    }
    static void feed(double lat,long life){feed(lat,life,"88");}
    static void feed(double lat,long life,String encounter){
        NearbyData.ProviderRecord report=new NearbyData.ProviderRecord("Test","report",encounter,25,null,null,lat,2,
            NearbyData.Accuracy.EXACT,System.currentTimeMillis()+life,SystemClock.now,null);
        check(Control.nearby.acceptProvider(new NearbyData.ProviderSnapshot("Test",Control.nearby.session(),
            SystemClock.now,Control.currentLatitude(),2,2,null,java.util.Collections.singletonList(report))),"feed accepted");
    }
    static void depart(){tick();tick();tick();}
    static void runTravel(SmartHunt.Travel mode){
        SmartHunt.stop();Control.engine.stop();Control.engine.position(1,2);
        Control.nearby.clearProvider();Control.nearbyHunt=Hunt.ACTIVE|Hunt.SHINY;
        SmartHunt.start(Control.nearbyHunt,true,mode);
        snapshot("");feed(1.002,300000);
    }
    static void travel()throws Exception{
        runTravel(SmartHunt.Travel.LOCAL);tick();check(Control.jumps==0&&!Control.engine.walking,"local stays put");
        runTravel(SmartHunt.Travel.TELEPORT);
        Cooldown.away=600000;tick();check(Control.jumps==0,"cooldown exceeds lifetime");
        Cooldown.away=0;feed(1.002,1000);tick();check(Control.jumps==0,"expires before arrival");
        snapshot("");feed(1.002,300000);tick();check(Control.jumps==0&&SmartHunt.status().contains("Teleport"),"preview before moving");
        tick();tick();
        check(Control.jumps==1&&Control.currentLatitude()==1.002&&SmartHunt.config()==null,"feed directs movement only");
        snapshot("{species:25,id:'89',lat:1.002,lon:2}");tick();
        check(SmartHunt.config()==null,"wrong encounter at same pin");
        snapshot("{species:25,id:'88',lat:1.002,lon:2}");tick();
        long req=request();SmartHunt.publish(event(req,"shiny"));SmartHunt.publish(event(req,"caught"));
        tick();check(Control.jumps==1&&SmartHunt.config()==null,"no repeat");
        runTravel(SmartHunt.Travel.MIXED);depart();
        check(Control.engine.walking&&Control.engine.targetLatitude==1.002,"walk short leg");
        SmartHunt.stop();check(!Control.engine.walking,"stop releases own walk");
        runTravel(SmartHunt.Travel.WALK);depart();
        for(int i=0;i<700;i++)Control.engine.step(.25);
        check(!Control.engine.walking&&Math.abs(Control.currentLatitude()-1.002)<.00001,"walk arrived");
        snapshot("{species:25,id:'88',lat:1.002,lon:2}");tick();request();
        runTravel(SmartHunt.Travel.WALK);feed(1.002,30000);tick();check(!Control.engine.walking,"walk too slow");
        feed(1.002,300000);depart();Control.engine.walkTo(1.003,2);tick();
        check(Control.engine.walking&&Control.engine.targetLatitude==1.003,"replacement walk survives");
        runTravel(SmartHunt.Travel.MIXED);feed(1.01,300000);depart();
        check(Control.jumps==2,"mixed jumps farther");
        runTravel(SmartHunt.Travel.TELEPORT);tick();Control.nearby.clearProvider();tick();tick();
        check(Control.jumps==2,"withdrawn report cancels travel");
        runTravel(SmartHunt.Travel.TELEPORT);tick();Control.engine.input(1,0);tick();tick();
        check(Control.jumps==2&&SmartHunt.travel()==SmartHunt.Travel.LOCAL,"manual movement cancels travel");
        runTravel(SmartHunt.Travel.LOCAL);SmartHunt.start(Control.nearbyHunt,true,SmartHunt.Travel.LOCAL,1);
        snapshot("{species:25,id:'88',lat:1.0001,lon:2}");tick();req=request();
        SmartHunt.publish(event(req,"shiny"));SmartHunt.publish(event(req,"caught"));tick();
        check(!SmartHunt.running(),"collection stops on confirmed goal");
        runTravel(SmartHunt.Travel.TELEPORT);feed(1.012,300000,null);depart();
        check(Control.jumps==3,"reports without an encounter ID can guide travel");
        snapshot("{species:25,id:'88',lat:1.012,lon:2}");tick();req=request();
        SmartHunt.publish(event(req,"checked"));
        snapshot("");feed(1.022,300000,null);depart();
        check(Control.jumps==3,"second leg cannot drift outside original radius");
        snapshot("");feed(1.015,300000,null);depart();
        check(Control.jumps==4,"another reachable sighting starts the next leg automatically");
        runTravel(SmartHunt.Travel.TELEPORT);tick();SmartHunt.stop();tick();tick();
        check(Control.jumps==4,"stop during countdown cancels departure");
        SmartHunt.stop();
    }
    public static void main(String[] args)throws Exception{
        String local="{species:25,id:'88',lat:1.0001,lon:2}";
        start(Hunt.PERFECT,true);
        snapshot("{species:25,lat:1,lon:2},{species:9,id:'99',lat:1,lon:2},{species:25,id:'25',lat:1.01,lon:2},"+
            "{species:25,id:'72',lat:1.0004,lon:2},"+local);
        tick();long req=request();
        check(!SmartHunt.publish(event(req-1,"keep")),"stale response ignored");request();
        SmartHunt.publish(event(req,"shiny").put("iv",new org.json.JSONArray("[15,15,14]")));
        check(SmartHunt.config()==null,"a shiny never bypasses perfect IVs");
        snapshot(local);tick();check(SmartHunt.config()==null,"no repeat after mismatch");
        start(Hunt.SHINY,true);snapshot(local);tick();req=request();
        SmartHunt.publish(event(req,"keep"));check(SmartHunt.config()==null,"ordinary catch blocked");
        start(Hunt.SHINY,true);snapshot(local);tick();req=request();
        SmartHunt.publish(event(req,"shiny"));check(SmartHunt.config().endsWith("|88|1|1|0|0"),"confirmed match throws");
        SmartHunt.publish(event(req,"caught"));SmartHunt.publish(event(req,"caught"));
        check(SmartHunt.status().contains("1 caught"),"one confirmed outcome");
        start(Hunt.MISSING,true);snapshot(local);tick();check(SmartHunt.config()==null,"missing snapshot");
        PokemonDumpSettings.bag=new Hunt.Inventory();PokemonDumpSettings.bag.captured=1;
        tick();req=request();SmartHunt.publish(event(req,"keep"));SmartHunt.publish(event(req,"caught"));
        tick();tick();check(PokemonDumpSettings.scans==1&&SmartHunt.config()==null,"refresh once before reusing storage");
        start(0,true);snapshot(local);Cooldown.wait=5000;tick();check(SmartHunt.config()==null,"cooldown");
        Cooldown.wait=0;tick();req=request();AccountProfiles.id="other";
        check(SmartHunt.config()==null,"profile changed");tick();check(!SmartHunt.running(),"account stop");
        start(0,false);snapshot(local);tick();check(SmartHunt.config()==null,"monitor only");
        start(0,true);snapshot(local);tick();req=request();SmartHunt.stop();
        check(!SmartHunt.publish(event(req,"shiny"))&&SmartHunt.config()==null,"stopped before throw");
        start(0,true);snapshot(local);tick();req=request();Control.ready=false;
        check(SmartHunt.config()==null,"readiness lost");tick();Control.ready=true;
        start(0,true);snapshot(local);SystemClock.now+=NearbyController.NATIVE_FRESH_MS;tick();
        check(SmartHunt.config()==null,"no stale map catch");
        travel();
        System.out.println("PASS Smart Hunt encounter selection, validation, confirmed catches, stop and recovery");
    }
}
class AccountProfiles {static String id="test";static String currentId(){return id;}}
class Cooldown {static long wait,away;static long remainingAt(double x,double y){return away;}static long remaining(){return wait;}}
class Control {
    static final MotionEngine engine=new MotionEngine();
    static {engine.position(1,2);}
    static int jumps;
    static boolean automationPlanning(){return false;}
    static boolean motionAllowed(){return true;}
    static boolean gameRoutesRunning(){return false;}
    static boolean catchScreenVisible(){return false;}
    static void teleport(double lat,double lon){jumps++;engine.position(lat,lon);engine.stop();}
    static boolean ready=true;
    static int nearbyHunt;
    static final NearbyController nearby=new NearbyController(new NearbyController.Clock(){
        public long monotonicMs(){return SystemClock.now;}
        public long unixMs(){return System.currentTimeMillis();}
    });
    static double currentLatitude(){return engine.latitude;}
    static double currentLongitude(){return engine.longitude;}
    static boolean automationReady(){return ready;}
    static boolean nearbyLive(){return true;}
    static boolean vgpEnabled(){return false;}
}
class NearbyFeeds {
    static NearbyFeeds get(Object a){return new NearbyFeeds();}
    NearbyController.View huntView(boolean reports){Control.nearby.touch();return Control.nearby.view(Control.currentLatitude(),Control.currentLongitude());}
    boolean huntSpecies(int dex){return dex==25;}
    String speciesName(int dex){return "Pikachu";}
    void notifyMatches(NearbyController.View v,List<NearbyItem> items){}
}
class SniperAccess {static boolean signedIn(Object a){return true;}}
class PokemonDumpSettings {
    static Hunt.Inventory inventory(){return bag;}
    static Hunt.Inventory bag;static int scans;
    static void scan(Object a){scans++;}
    static boolean snapshotStale(){return false;}
}
class ShundoSniper {static boolean active(){return false;}}
class ShinyScanner {static boolean enabled(){return false;}}
class AutoWalkDynamic extends AutoRaid {}
class OneShotAutomation {static boolean incenseRunning(){return false;}}
class AutoRaid {static boolean running(){return false;}}
class AutoRocket extends AutoRaid {}
class EzDailies extends AutoRaid {}
class AutoGym extends AutoRaid {}
class AutoMax extends AutoRaid {}
class StampRally extends AutoRaid {}
