package dev.pgrazor;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.Properties;
import org.json.JSONObject;

/**
 * Auto Gym sessions: stay inside an area around where the session started, battle every enemy gym there
 * (eggs are fine, raid bosses are not), place a defender once a gym falls, and fill gyms with a free
 * slot. The native controller finds gyms and presses the game's own screens; this class owns the session,
 * its settings and the movement. While a session runs, Battle until defeated, the gym auto attacks and
 * Gym automation's defender placement are on for the game, whatever their own switches say.
 */
public final class AutoGym {
    private AutoGym() {}
    /** Gym auto quick and charged attack and auto dodge (battle option bits 2, 3 and 8). */
    public static final int BATTLE_OPTIONS = 4 | 8 | 256;
    private static final Object LOCK=new Object();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static AutoGymPreferences preferences=new AutoGymPreferences(), session;
    private static long token=System.currentTimeMillis(), lastEvent, route, travelSerial, motionGeneration;
    private static boolean running,stopping;
    private static String message="Not running";
    private static final DefenderGoal goal=new DefenderGoal();
    private static volatile int expected=-1;
    private static volatile long retryAt,checkAt;
    private static boolean resumeAfterGoal;
    private static String day(){
        try{
            String zone=LocalTimeClock.known(TimeZoneLookup.zoneId(Control.engine.latitude,Control.engine.longitude));
            if(zone==null)return "";
            java.text.SimpleDateFormat date=new java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.US);
            date.setTimeZone(java.util.TimeZone.getTimeZone(zone));
            return AccountProfiles.currentId()+"|"+date.format(new java.util.Date());
        }catch(IllegalArgumentException e){return "";}
    }
    static DefenderGoal.Display defenderDisplay(){
        return goal.display(day(),SystemClock.elapsedRealtime());
    }
    static String goalStatus(int target){
        return goal.summary(day(),target,SystemClock.elapsedRealtime());
    }
    static boolean coinGoalReached(long now){
        return goal.coinGoalReached(day(),now);
    }
    static DefenderGoal.CoinState coinState(long now){
        return goal.coinState(day(),now);
    }
    static boolean tryMaintain(int target,long now){
        if(now<retryAt||running()||!Control.foregroundActive()||Cooldown.remaining()>0)return false;
        retryAt=now+5000;
        String key=day();
        int count;
        synchronized(goal){
            if(key.isEmpty()||goal.needed(key,target,now,SpinCooldownController.preferences().skipGymAtCoinCap)==0)return false;
            count=goal.count();
        }
        AutoGymPreferences p=preferences();
        p.walk=true;p.deploy=true;p.feed=false;p.maxGyms=1;
        try{start(p,false,"",count);return true;}
        catch(IllegalStateException|IllegalArgumentException unavailable){return false;}
    }
    private static String targetId="";
    private static MotionEngine.RouteSnapshot interruptedWalk;
    private static boolean resumePending;
    static boolean selectedActive(){synchronized(LOCK){return (expected>=0||!targetId.isEmpty())&&(running||stopping||resumePending);}}
    // Only manager-owned defender maintenance, not a manually selected gym.
    static boolean maintenanceActive(){synchronized(LOCK){return expected>=0&&(running||stopping||resumePending);}}
    private static int defeated,deployed,completedRounds=-1;
    public static AutoGymPreferences preferences(){synchronized(LOCK){return preferences.copy();}}
    public static void configure(AutoGymPreferences value){
        AutoGymPreferences copy=value.copy();copy.validate();
        synchronized(LOCK){if(running||stopping)throw new IllegalStateException("Stop Auto Gym before changing its settings.");preferences=copy;}
        Control.saveSettings();
    }
    public static void read(Properties p){synchronized(LOCK){preferences=new AutoGymPreferences();preferences.read(p);running=stopping=false;session=null;interruptedWalk=null;resumePending=false;targetId="";expected=-1;goal.clear();retryAt=0;token++;route=travelSerial=0;message="Not running";}}
    public static void write(Properties p){synchronized(LOCK){preferences.write(p);}}
    public static boolean running(){synchronized(LOCK){return running||stopping;}}
    /** Placing defenders for the session; Gym automation's own switches still apply otherwise. */
    public static boolean deploys(){synchronized(LOCK){return (running||stopping)&&session!=null&&session.deploy;}}
    public static boolean feeds(){synchronized(LOCK){return running&&session!=null&&session.feed;}}
    /** VGP+ stays off for a teleporting session; a walking one may catch and spin between gyms. */
    public static boolean pausesVgp(){synchronized(LOCK){return (running||stopping)&&(session==null||!session.walk||!targetId.isEmpty());}}
    static int placedThisRun(){synchronized(LOCK){return deployed;}}
    static int completedRounds(){synchronized(LOCK){
        return running||stopping?completedRounds:-1;
    }}
    static String battleProgress(){
        int won,placed,limit;
        boolean deploy;
        synchronized(LOCK){
            if((!running&&!stopping)||session==null)return "";
            won=defeated;
            placed=deployed;
            limit=targetId.isEmpty()?session.maxGyms:1;
            deploy=session.deploy;
        }
        String cycle=SpinCooldownCoordinator.gymProgress(won,placed,deploy);
        return cycle.isEmpty()?BattleFeed.gymProgress(won,limit,placed,deploy):cycle;
    }
    static volatile String lastScan="",defenderScan="";
    public static String status(){synchronized(LOCK){
        if(session==null)return message;
        return message+" · "+defeated+(session.maxGyms>0?"/"+session.maxGyms:"")+" won"+(session.deploy?" · "+deployed+" placed":"");
    }}
    public static void start(AutoGymPreferences value){start(value,true);}
    /** save=false: a multi-account run uses its own settings without writing them into this account's. */
    static void start(AutoGymPreferences value,boolean save){start(value,save,"");}
    static void startSelected(String id,double lat,double lon){
        if(id==null||id.contains("|")||!id.matches("[!-~]{1,192}")||id.equals("null"))
            throw new IllegalArgumentException("Gym ID unavailable. Refresh the map.");
        AutoGymPreferences saved=preferences();
        if(NearbyData.distanceMeters(Control.engine.latitude,Control.engine.longitude,lat,lon)>saved.radiusM)
            throw new IllegalArgumentException("This gym is outside your Auto Gym radius.");
        start(saved,false,id);
    }
    private static void start(AutoGymPreferences value,boolean save,String id){start(value,save,id,-1);}
    static void validateStart(AutoGymPreferences value){validateStart(value,"",-1);}
    private static void validateStart(AutoGymPreferences value,String id,int count){
        if(!Control.desiredEnabled())throw new IllegalStateException(Control.NEEDS_SPOOFING);
        if(!Control.automationReady())throw new IllegalStateException("Wait for the game and location to be ready.");
        if(MultiAccount.blocks(MultiAccount.Kind.GYM)||EzDailies.running()||AutoRaid.running()||AutoRocket.running()||AutoMax.running()||StampRally.running()||OneShotAutomation.enabled()||GiftBatchSettings.running()||Friends.running()||Trade.running()||BatchEvolutionSettings.enabled()||ShundoSniper.active())
            throw new IllegalStateException("Stop the current automation before starting Auto Gym.");
        if((count<0&&id.isEmpty()&&Control.engine.walking)||Control.gameRoutesRunning()||Control.automationPlanning())throw new IllegalStateException("Stop the current walk or Route first.");
        value.validate();
    }
    private static void start(AutoGymPreferences value,boolean save,String id,int count){
        AutoGymPreferences copy=value.copy();validateStart(copy,id,count);
        if(save)configure(copy);
        copy.maxGyms=Math.min(AutoGymPreferences.MAX_GYMS_MAX,DailyLimits.capped(3,copy.maxGyms));
        synchronized(LOCK){
            if(running||stopping||resumePending)throw new IllegalStateException("Already running.");
            interruptedWalk=count<0&&id.isEmpty()?null:Control.engine.routeSnapshot();
            if(interruptedWalk!=null&&!Control.engine.stopRoute(interruptedWalk.generation))
                throw new IllegalStateException("The walk changed. Try again.");
            expected=count;resumeAfterGoal=false;targetId=id;
            session=copy.copy();token++;defeated=deployed=0;completedRounds=-1;travelSerial=route=0;motionGeneration=Control.engine.routeGeneration();lastEvent=SystemClock.elapsedRealtime();running=true;stopping=false;message="Looking for gyms";}
        Control.event("auto-gym-session","Started; within "+AutoGymPreferences.radiusSummary(value.radiusM)+(value.walk?"; walking":"; teleporting")
            +(value.deploy?"; placing defenders":"")+(value.maxGyms>0?"; up to "+value.maxGyms+" gyms":""));
    }
    static boolean unitDone(){synchronized(LOCK){return defeated>0;}}
    public static void stop(){synchronized(LOCK){if(!running&&!stopping)return;running=false;stopping=true;message="Stopping after the current gym";stopMovement();}}
    private static void stopMovement(){if(route!=0){Control.engine.stopRoute(route);route=0;}}
    public static void reset(){synchronized(LOCK){lastScan=defenderScan="";stopMovement();running=stopping=false;token++;session=null;interruptedWalk=null;resumePending=false;targetId="";expected=-1;goal.clear();retryAt=0;travelSerial=0;message="Not running";}}
    /** Called by the main movement loop. Manual movement ends the session's travel. */
    public static void tick(boolean manual){
        if(expected>=0&&running()&&(!SpinCooldownController.managing()||SpinCooldownCoordinator.paused||
            !SpinCooldownController.preferences().autoGym||SpinCooldownController.preferences().defenderGoal==0))stop();
        long now=SystemClock.elapsedRealtime();
        if(expected>=0&&running()&&now>=checkAt){
            checkAt=now+3000;
            if(goal.needed(day(),SpinCooldownController.preferences().defenderGoal,now,SpinCooldownController.preferences().skipGymAtCoinCap)==0){
                synchronized(LOCK){
                    if(running&&expected>=0&&!manual){
                        resumeAfterGoal=true;
                        stop();
                        motionGeneration=Control.engine.routeGeneration();
                    }
                }
            }
        }
        MotionEngine.RouteSnapshot restore=null;
        synchronized(LOCK){
            if(resumePending){
                if(!manual&&motionGeneration==Control.engine.routeGeneration())restore=interruptedWalk;
                resumePending=false;interruptedWalk=null;
            }
        }
        if(restore!=null&&Control.automationReady()){
            try{MapWalkDetour.restore(restore);}
            catch(IllegalArgumentException e){Control.event("auto-gym-session","Could not resume walk: "+e.getMessage());}
        }
        synchronized(LOCK){
        if(!running&&!stopping)return;
        if(running&&(manual||Control.engine.routeGeneration()!=motionGeneration)){stopMovement();running=false;stopping=true;message="Stopping: movement changed";}
        if(SystemClock.elapsedRealtime()-lastEvent>45000){stopMovement();running=stopping=false;token++;message="Stopped: Auto Gym stopped responding; check the game before restarting.";}
    }}
    /** The slot-12 command while a session runs, else null. */
    public static String config(){
        if(!running())return null;
        // Cooldown consults location/state; never acquire its lock while holding LOCK.
        long cooldown=Math.max(0,Math.min(7200000L,Cooldown.remaining()));
        synchronized(LOCK){
            if((!running&&!stopping)||session==null)return null;
            AutoGymPreferences p=session;
            return (expected>=0?"A3|"+expected+"|":targetId.isEmpty()?"A1|":"A2|"+targetId+"|")+token+"|"+(running?1:0)+"|"+(p.walk?1:0)+"|"+p.radiusM+"|"+cooldown+"|"+p.maxGyms+"|"+(p.deploy?1:0);
        }
    }
    public static void publish(String detail){
        try{
            JSONObject event=new JSONObject(detail);
            if("today-goal".equals(event.optString("phase"))){
                String key=day();
                if(key.isEmpty())return;
                long now=SystemClock.elapsedRealtime();
                int coins=event.getInt("coins");
                boolean direct=event.optInt("direct")==1;
                synchronized(goal){
                    if(event.optInt("bagRead",1)==1)
                        goal.observe(key,event.getString("ids"),coins,event.getString("timers"),now,direct,event.optString("roster",""));
                    else goal.observeCoins(key,coins,now);
                    // A coin-only response says nothing about whether defenders returned.
                    if(event.optInt("gymsRead")==1||!event.optString("todayTimers").isEmpty())
                        goal.displayTimers(key,event.optString("todayTimers"),event.optString("todaySpecies"),now);
                    else if(!event.optString("timers").isEmpty()&&event.optString("ids").isEmpty())
                        goal.displayTimers(key,event.optString("timers"),"",now);
                }
                return;
            }
            long received=event.getLong("token");
            synchronized(LOCK){
                if(received!=token||(!running&&!stopping))return;
                String phase=event.optString("phase","");
                if(phase.isEmpty())throw new IllegalArgumentException("Missing phase");
                lastEvent=SystemClock.elapsedRealtime();
                if(event.has("detail")){
                    if("scan".equals(phase))lastScan=event.optString("detail");
                    if("defenders".equals(phase))defenderScan=event.optString("detail");
                    return;
                }
                long serial=0;double lat=0,lon=0;
                if("travel".equals(phase)){
                    serial=event.getLong("travel");lat=event.getDouble("latitude");lon=event.getDouble("longitude");
                    if(serial<=0||!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)
                        throw new IllegalArgumentException("Invalid travel");
                }
                completedRounds=event.optInt("completedRounds",-1);
                message=event.optString("message",message);
                int previousCount=defeated;
                defeated=Math.max(defeated,event.optInt("defeated",defeated));
                DailyLimits.completed(3,defeated-previousCount);
                deployed=Math.max(deployed,event.optInt("deployed",deployed));
                if("done".equals(phase)||"stopped".equals(phase)||"error".equals(phase)){
                    if(expected>=0)retryAt=lastEvent+60000;
                    resumePending=(resumeAfterGoal||running&&(expected>=0||"done".equals(phase)))&&interruptedWalk!=null
                        &&motionGeneration==Control.engine.routeGeneration();
                    stopMovement();motionGeneration=Control.engine.routeGeneration();
                    running=stopping=false;return;
                }
                // Never keep walking once a gym is opened, whatever the travel state.
                if("opening".equals(phase)||"battle".equals(phase)||"leaving".equals(phase)||"deploying".equals(phase)){
                    // Our own stop changes the route generation; record it so tick() doesn't read it as manual movement.
                    if(route!=0&&motionGeneration==Control.engine.routeGeneration()){stopMovement();motionGeneration=Control.engine.routeGeneration();}
                }
                if("travel".equals(phase)&&running){
                    if(serial<=travelSerial)return;travelSerial=serial;
                    final long sequence=serial;final double latitude=lat,longitude=lon;
                    MAIN.post(()->Control.autoGymTravel(received,sequence,latitude,longitude));
                }
            }
        }catch(Exception invalid){Control.event("auto-gym-diagnostic","Invalid controller event: "+invalid.getClass().getSimpleName()+": "+invalid.getMessage());}
    }
    // Control holds its state lock first, matching preference reload/export lock order.
    static void travel(long received,long serial,double lat,double lon){synchronized(LOCK){
        if(received!=token||!running||serial!=travelSerial||motionGeneration!=Control.engine.routeGeneration())return;
        if(!Control.automationReady()){stop();message="Stopping: game unavailable before travel";return;}
        try{
            if(session.walk){Control.walkRoute(new double[][]{{lat,lon}});route=Control.engine.activeRouteToken();}
            else {Control.teleport(lat,lon);route=0;}
            motionGeneration=Control.engine.routeGeneration();
        }catch(IllegalArgumentException unavailable){stop();message="Stopping: "+unavailable.getMessage();}
    }}
}
