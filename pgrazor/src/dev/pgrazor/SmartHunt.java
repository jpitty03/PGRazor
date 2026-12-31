package dev.pgrazor;

import android.app.Activity;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import org.json.JSONArray;
import org.json.JSONObject;

/** One foreground hunt. Only a fresh, local encounter ID may own the catch channel. */
final class SmartHunt {
    private static final long POLL_MS=1000, TIMEOUT_MS=360000;
    enum Travel { LOCAL, WALK, TELEPORT, MIXED }
    private static final long ARRIVAL_MS=15000, MAP_LOAD_MS=8000, PREVIEW_MS=2000;
    private static final double PIN_METERS=20;
    private static volatile Travel travel=Travel.LOCAL;
    private static final HashSet<String> visited=new HashSet<>();
    private static NearbyItem destination;
    private static long movement,departAt;
    private static String pending;
    private static final java.util.BitSet completed=new java.util.BitSet();
    private static int collectionSize;
    static synchronized boolean collecting(){return running&&collectionSize>0;}
    private static long walkToken,arrived;
    private static double originLat,originLon;
    static Travel travel(){return running&&automatic?travel:Travel.LOCAL;}
    private static final int LIMIT=4096;
    private static final HashSet<String> tried=new HashSet<>();
    private static volatile boolean running;
    private static volatile String status="";
    private static String profile,name,id;
    private static int mask,caught,checked;
    private static volatile boolean automatic;
    private static boolean throwing,refreshStorage;
    private static long next,started,session,request=1L<<40;
    private static NearbyData.NativeRow target;
    private static Hunt.Inventory previous;

    static boolean running(){return running;}
    static boolean automatic(){return running&&automatic;}
    static String status(){return status;}
    private static void report(String text){
        status=text+"\n"+checked+" checked · "+caught+" caught"+(collectionSize>0?" · "+completed.cardinality()+"/"+collectionSize+" species":"");
    }
    static String conflict(){
        if(EzDailies.running())return "EZ Button Dailies";
        if(ShundoSniper.active())return "Shiny Sniper";
        if(ShinyScanner.enabled())return "Shiny Scanner";
        if(Control.vgpEnabled())return "Autopilot";
        if(AutoRaid.running())return "Auto-Raid";
        if(AutoRocket.running())return "Auto Rocket";
        if(AutoMax.running())return "Auto Max";
        if(AutoGym.running())return "Auto Gym";
        if(StampRally.running())return "PokéStop Tour";
        return "";
    }
    static synchronized void start(int rules,boolean auto){
        start(rules,auto,Travel.LOCAL);
    }
    static synchronized void start(int rules,boolean auto,Travel mode){
        start(rules,auto,mode,0);
    }
    static synchronized void start(int rules,boolean auto,Travel mode,int speciesGoal){
        cancelLeg();visited.clear();
        completed.clear();
        collectionSize=auto?speciesGoal:0;
        movement=Control.engine.routeGeneration();
        travel=auto?mode:Travel.LOCAL;
        originLat=Control.currentLatitude();originLon=Control.currentLongitude();
        if(!running){
            tried.clear();checked=caught=0;previous=null;
            profile=AccountProfiles.currentId();
        }
        resetTarget();mask=rules;automatic=auto;running=true;
        report(!auto?"Monitoring matches":travel==Travel.LOCAL?"Looking for local targets":"Checking feeds");
    }
    private static void resetTarget(){target=null;throwing=false;next=0;}
    static synchronized void stop(){
        cancelLeg();visited.clear();running=false;Control.nearbyHunt=0;refreshStorage=false;resetTarget();previous=null;tried.clear();status="";
    }
    private static boolean current(){
        return running&&mask==Control.nearbyHunt&&Objects.equals(profile,AccountProfiles.currentId());
    }
    private static boolean within(NearbyData.NativeRow row){
        return Hunt.inRange(row,Control.currentLatitude(),Control.currentLongitude(),System.currentTimeMillis());
    }
    private static boolean storageReady(){
        if(!Hunt.usesStorage(mask))return true;
        Hunt.Inventory bag=PokemonDumpSettings.inventory();
        return bag!=null&&bag!=previous;
    }
    static String travelBlock(){
        if(!Control.motionAllowed()||!NearbyData.validPosition(Control.currentLatitude(),Control.currentLongitude()))return "Enable location controls and wait for the map";
        if(Control.automationPlanning()||Control.gameRoutesRunning()||AutoWalkDynamic.running()||OneShotAutomation.incenseRunning()
            ||Control.engine.walking&&(walkToken==0||Control.engine.activeRouteToken()!=walkToken))return "Stop your walk or Route first";
        return "";
    }
    private static void cancelLeg(){
        if(Control.engine.stopRoute(walkToken))movement=Control.engine.routeGeneration();
        pending=null;
        walkToken=arrived=0;destination=null;
    }
    private static String encounter(NearbyItem item){
        return item.row!=null?item.row.base.encounterId:item.feed.encounterId;
    }
    private static String pin(NearbyItem item){
        return item.dexId()+"@"+Math.round(item.lat*100000)+","+Math.round(item.lon*100000);
    }
    private static boolean sameSpawn(NearbyItem item){
        if(destination==null)return true;
        String expected=encounter(destination);
        return item.dexId()==destination.dexId()&&(expected==null||expected.equals(encounter(item)))
            &&NearbyData.distanceMeters(item.lat,item.lon,destination.lat,destination.lon)<=PIN_METERS;
    }
    private static boolean walk(double meters){
        return travel==Travel.WALK||travel==Travel.MIXED&&meters<=NearbyController.TELEPORT_METERS;
    }
    private static long duration(double meters){
        double speed=Control.engine.speedKmh;
        return speed>0&&Double.isFinite(speed)?(long)Math.ceil(meters*3600/speed):Long.MAX_VALUE;
    }
    private static boolean pursuing(NearbyFeeds feeds,long now,long wall){
        if(destination==null)return false;
        double left=NearbyData.distanceMeters(Control.currentLatitude(),Control.currentLongitude(),destination.lat,destination.lon);
        long remaining=destination.endsAt(wall)-wall;
        if(remaining<=0||!feeds.huntSpecies(destination.dexId())){
            cancelLeg();report("Target expired or changed");return true;
        }
        if(left>Hunt.RANGE||left>PIN_METERS&&walkToken!=0&&Control.engine.walking){
            if(walkToken==0||Control.engine.activeRouteToken()!=walkToken){
                cancelLeg();travel=Travel.LOCAL;report("Movement changed · local only");return true;
            }
            if(duration(left)>=remaining||Cooldown.remainingAt(destination.lat,destination.lon)>=remaining){cancelLeg();report("Cannot reach before expiry");return true;}
            report("Walking to "+name+" · "+Math.round(left)+" m");return true;
        }
        if(arrived==0)arrived=now;
        if(now-arrived>=ARRIVAL_MS){cancelLeg();report("Spawn unavailable · searching");return true;}
        report("Waiting for "+name+" on the game map");
        return false;
    }
    private static void travelNext(NearbyFeeds feeds,NearbyController.View view,Hunt.Inventory bag,long now){
        if(view.state!=NearbyController.NativeState.READY&&view.state!=NearbyController.NativeState.EMPTY){
            pending=null;report("Waiting for the game map");return;
        }
        if(visited.size()>=LIMIT||tried.size()>=LIMIT){travel=Travel.LOCAL;report("Travel limit reached");return;}
        double lat=Control.currentLatitude(),lon=Control.currentLongitude(),best=Double.POSITIVE_INFINITY;
        NearbyItem pick=null;
        long wait=Long.MAX_VALUE;
        for(NearbyItem item:view.items){
            if(!item.isPokemon()||item.dexId()<=0||!feeds.huntSpecies(item.dexId())||completed.get(item.dexId()))continue;
            if(item.row!=null&&(item.row.base.accuracy!=NearbyData.Accuracy.EXACT||!Hunt.candidate(mask,item,bag)))continue;
            if(!Hunt.matches(mask&~Hunt.SHINY,item,bag))continue;
            double meters=NearbyData.distanceMeters(lat,lon,item.lat,item.lon);
            if(meters<=Hunt.RANGE||meters>=best||!Double.isFinite(meters)
                ||NearbyData.distanceMeters(originLat,originLon,item.lat,item.lon)>NearbyController.RADIUS_KM*1000)continue;
            long budget=item.endsAt(now)-now-MAP_LOAD_MS;
            if(budget<=0||tried.contains(encounter(item))||visited.contains(pin(item)))continue;
            long eta=walk(meters)?duration(meters):0;
            if(eta>=budget)continue;
            long cooldown=Cooldown.remainingAt(item.lat,item.lon);
            if(cooldown>=budget)continue;
            if(cooldown>eta){wait=Math.min(wait,cooldown-eta);continue;}
            best=meters;pick=item;
        }
        if(pick==null){
            pending=null;
            report(wait!=Long.MAX_VALUE?"Travel cooldown · "+((wait+999)/1000)+"s":"Searching for reachable matches · "+view.providerRecords+" feed reports");
            return;
        }
        if(!current()||!Control.nearby.current(view.session)||!storageReady()||!travelBlock().isEmpty()||Control.catchScreenVisible()){pending=null;report("Waiting for the map");return;}
        name=feeds.speciesName(pick.dexId());
        String key=pin(pick)+"/"+encounter(pick);
        long clock=SystemClock.elapsedRealtime();
        if(!key.equals(pending)||clock>departAt+POLL_MS*2){pending=key;departAt=clock+PREVIEW_MS;}
        if(clock<departAt){
            report((walk(best)?"Walk to ":"Teleport to ")+name+" · "+Math.round(best)+" m · "+((departAt-clock+999)/1000)+"s");
            return;
        }
        pending=null;destination=pick;visited.add(pin(pick));
        if(walk(best)){
            synchronized(Control.engine){
                Control.engine.walkRoute(new double[][]{{pick.lat,pick.lon}});
                movement=walkToken=Control.engine.activeRouteToken();
            }
            report("Walking to "+name+" · "+Math.round(best)+" m");
        }else{
            Control.teleport(pick.lat,pick.lon);movement=Control.engine.routeGeneration();
            report("Teleported to "+name+" · waiting for map");
        }
    }
    static synchronized void tick(Activity activity){
        long now=SystemClock.elapsedRealtime();
        if(!running||now<next)return;
        next=now+POLL_MS;
        if(!current()||!Control.nearbyLive()){stop();return;}
        NearbyFeeds feeds=NearbyFeeds.get(activity);
        if(automatic){
            String busy=conflict();
            if(!busy.isEmpty()||!SniperAccess.signedIn(activity)){
                stop();android.widget.Toast.makeText(activity,"Smart Hunt stopped · "+(busy.isEmpty()?"Sign in again":busy),android.widget.Toast.LENGTH_LONG).show();return;
            }
            if(target!=null&&now-started>TIMEOUT_MS){
                resetTarget();automatic=false;report("No catch response · monitoring only");return;
            }
            if(!Control.automationReady()){cancelLeg();resetTarget();report("Waiting for game readiness");return;}
        }
        if(travel()!=Travel.LOCAL&&(movement!=Control.engine.routeGeneration()||!travelBlock().isEmpty())){
            cancelLeg();travel=Travel.LOCAL;report("Movement changed · local only");return;
        }
        NearbyController.View view=feeds.huntView(travel()!=Travel.LOCAL||!automatic||(mask&Hunt.ALERT)!=0);
        if(refreshStorage){
            refreshStorage=false;
            if((Hunt.usesStorage(mask)||collectionSize>0)&&previous==PokemonDumpSettings.inventory())PokemonDumpSettings.scan(activity);
        }
        if(collectionSize>0&&completed.cardinality()>=collectionSize){
            stop();android.widget.Toast.makeText(activity,"Collection hunt finished",android.widget.Toast.LENGTH_LONG).show();return;
        }
        if(target!=null){
            if(session!=view.session){resetTarget();report("Map changed");}
            return;
        }
        if(!storageReady()){cancelLeg();report("Read storage to refresh matches");return;}
        Hunt.Inventory bag=PokemonDumpSettings.inventory();
        if(pursuing(feeds,now,System.currentTimeMillis()))return;
        ArrayList<NearbyItem> matches=new ArrayList<>();
        NearbyData.NativeRow nearest=null;
        double best=Double.POSITIVE_INFINITY;
        for(NearbyItem item:view.items){
            if(!item.isPokemon()||item.dexId()<=0||!feeds.huntSpecies(item.dexId())||completed.get(item.dexId()))continue;
            if(Hunt.matches(mask,item,bag))matches.add(item);
            if(!automatic||view.state!=NearbyController.NativeState.READY||item.row==null)continue;
            NearbyData.NativeRow row=item.row.base;
            if(!sameSpawn(item)||!within(row)||tried.contains(row.encounterId)||!Hunt.candidate(mask,item,bag))continue;
            double distance=NearbyData.distanceMeters(Control.currentLatitude(),Control.currentLongitude(),row.lat,row.lon);
            if(distance<best){best=distance;nearest=row;}
        }
        feeds.notifyMatches(view,matches);
        if(!automatic){report("Monitoring · "+matches.size()+" matches");return;}
        if(Cooldown.remaining()>0){pending=null;report("Cooldown · "+((Cooldown.remaining()+999)/1000)+"s");return;}
        if(nearest==null&&travel!=Travel.LOCAL){
            if(destination==null)travelNext(feeds,view,bag,System.currentTimeMillis());
            return;
        }
        if(nearest==null){report(view.state==NearbyController.NativeState.READY?"Searching within "+Hunt.RANGE+" m":"Waiting for wild Pokémon");return;}
        if(tried.size()>=LIMIT){automatic=false;report("Session full · monitoring only");return;}
        cancelLeg();target=nearest;session=view.session;id=nearest.encounterId;tried.add(id);
        request++;started=now;name=feeds.speciesName(nearest.speciesId);
        report("Checking "+name);
    }
    static synchronized String config(){
        if(target==null||!current()||!Control.automationReady()||!Control.nearby.current(session)
                ||SystemClock.elapsedRealtime()-started>TIMEOUT_MS)return null;
        if(!throwing&&(!within(target)||!storageReady()||Cooldown.remaining()>0)){
            resetTarget();report("Conditions changed · checking again");return null;
        }
        return "S1|"+request+"|"+id+"|"+(throwing?1:0)+"|1|0|0";
    }
    static synchronized boolean publish(JSONObject event){
        if(target==null||event.optLong("request")!=request)return false;
        if(!current())return true;
        String phase=event.optString("phase");
        switch(phase){
            case "shiny":case "keep":
                if(throwing)return true;
                checked++;
                JSONArray iv=event.optJSONArray("iv");
                if(iv==null||iv.length()!=3||event.optBoolean("zorua")||event.optInt("species")!=target.speciesId
                        ||!Hunt.confirmed(mask,target.speciesId,"shiny".equals(phase),iv.optInt(0,-1),iv.optInt(1,-1),iv.optInt(2,-1),PokemonDumpSettings.inventory())
                        ||config()==null||!conflict().isEmpty()){
                    report("Skipped "+name);break;
                }
                throwing=true;report("Catching "+name);return true;
            case "caught":
                if(!throwing)return true;
                if(collectionSize>0)completed.set(target.speciesId);
                caught++;report("Caught "+name);
                if(Hunt.usesStorage(mask)||collectionSize>0){previous=PokemonDumpSettings.inventory();refreshStorage=true;}
                break;
            case "checked":checked++;report("Skipped "+name);break;
            case "fled":case "missing":report(name+" got away");break;
            case "failed":case "error":
                automatic=false;report("Monitoring only · "+event.optString("message","Catch failed"));break;
            default:return true;
        }
        resetTarget();next=SystemClock.elapsedRealtime()+POLL_MS;
        return true;
    }
}
