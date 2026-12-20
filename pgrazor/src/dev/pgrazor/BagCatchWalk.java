package dev.pgrazor;

import android.os.SystemClock;
import java.util.ArrayList;

/** Supplies continuous AutoWalk and bag-priority movement without taking over manual walks or game Routes. */
final class BagCatchWalk {
    private static volatile int phase;
    private static volatile long seen;
    private static long owned, nextAttempt, tracked, progressAt;
    private static double progressLat, progressLon;
    private static volatile boolean stalled;
    private static volatile String waiting="";
    private static final int CONTINUOUS=3;
    private static int routePhase,routeCount;
    static boolean ownsWalk(){return owned!=0&&owned==Control.engine.routeGeneration();}
    static void rebind(long previous,long current){
        if(previous!=0&&owned==previous)owned=current;
    }
    private BagCatchWalk(){}
    static void observe(String value){phase="1".equals(value)?1:"2".equals(value)?2:0;seen=SystemClock.elapsedRealtime();}
    static boolean needed(){
        long age=SystemClock.elapsedRealtime()-seen;
        return SmartCatchSettings.bagPriority()&&phase!=0&&age>=0&&age<12000;
    }
    static boolean full(){return needed()&&phase==1;}
    static boolean low(){return needed()&&phase==2;}
    static boolean stalled(){return stalled;}
    static String status(){
        if(!Control.engine.walking&&!waiting.isEmpty())return waiting;
        if(!needed())return "";
        return phase==1?"Catching until ball reserves are reached":"Catching Pokémon and refilling balls at PokéStops";
    }
    static void stopOwned(){
        if(owned!=0)Control.engine.stopRoute(owned);
        owned=tracked=nextAttempt=0;
        stalled=false;
        waiting="";
    }
    private static boolean progressing(long now){
        MotionEngine e=Control.engine;
        long token=e.activeRouteToken();
        if(!e.walking){stalled=false;tracked=0;return false;}
        if(token==0||token!=tracked||NearbyData.distanceMeters(progressLat,progressLon,e.latitude,e.longitude)>=0.25){
            tracked=token;progressAt=now;progressLat=e.latitude;progressLon=e.longitude;
            stalled=false;
            return true;
        }
        stalled=now-progressAt>=6000;
        if(!stalled||e.speedKmh==0||!e.enabled)return true;
        // A user route belongs to the user, even while it is stationary.
        if(token!=owned)return true;
        stopOwned();
        return false;
    }
    static void tick(boolean joystick){
        if(!Control.foregroundActive()||!Control.backgroundActive()||joystick){
            stopOwned();
            return;
        }
        SpinCooldownPreferences prefs=SpinCooldownController.preferences();
        int mode=prefs.mode<0&&prefs.continuousWalk?CONTINUOUS:needed()?phase:prefs.continuousWalk?CONTINUOUS:0;
        int limit=prefs.walkAll?AutoWalkPlanner.MAX_STOPS:
            Math.max(1,Math.min(prefs.mode<0?prefs.limits[5]:prefs.nearbyCount,AutoWalkPlanner.MAX_STOPS));
        if(mode==0){stopOwned();return;}
        if(owned!=0&&(routePhase!=mode||routeCount!=limit))stopOwned();
        long now=SystemClock.elapsedRealtime();
        if(MapWalkDetour.canResume())return;
        if(SpinCooldownCoordinator.busy()||Control.gameRoutesRunning()){
            stopOwned();
            return;
        }
        // Catch readiness can drop briefly between encounters. Keep the walk independent.
        if(progressing(now))return;
        Control.leaseMapPoi();
        if(now<nextAttempt)return;
        nextAttempt=now+1500;
        double lat=Control.engine.latitude,lon=Control.engine.longitude;
        if(mode==CONTINUOUS&&Control.automationPlanning())return;
        if(mode==1){
            Control.nearby.touch();
            Control.nearby.observe(AccountProfiles.currentId(),lat,lon);
        }
        ArrayList<double[]> targets=new ArrayList<>();
        if(mode==1)for(NearbyData.NativeRow row:Control.nearby.nativeRows()){
            if(NearbyData.distanceMeters(lat,lon,row.lat,row.lon)>=15)
                targets.add(new double[]{row.lat,row.lon});
        }
        // With no visible Pokémon, keep exploring instead of oscillating between two stops.
        boolean exploring=targets.isEmpty();
        if(exploring){
            double[][] points=AutoWalkDialog.parse(Control.mapPoiSnapshot(),mode==2);
            if(points!=null)for(double[] point:points){
                if(NearbyData.distanceMeters(lat,lon,point[0],point[1])>=(mode==CONTINUOUS?1:3))targets.add(point);
            }
        }
        try{
            int count=exploring&&mode!=2?limit:1;
            AutoWalkPlanner.Plan plan=AutoWalkPlanner.plan(lat,lon,targets,count);
            if(plan.empty()){waiting="Waiting for nearby destinations";return;}
            Control.startAutoWalk(plan.route,false);
            owned=Control.engine.activeRouteToken();
            routePhase=mode;routeCount=limit;
            waiting="";
        }catch(IllegalArgumentException unavailable){waiting="AutoWalk unavailable · "+unavailable.getMessage();}
    }
}
