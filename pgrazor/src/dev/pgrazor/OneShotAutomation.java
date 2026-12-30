package dev.pgrazor;

import android.os.SystemClock;
import org.json.JSONObject;

/** Explicit, session-only tasks. No saved enabled flag and no automatic restart. */
public final class OneShotAutomation {
    private OneShotAutomation() {}
    private static long token=System.currentTimeMillis(),route,deadline,remoteDeadline;
    private static double previousSpeed,incenseMeters=2625;
    private static boolean remote,hold;
    // The movement clock must see a bird immediately, even when the UI is busy. It reads
    // these flags with the engine locked, so it must never take the automation lock.
    private static volatile boolean incense,awaitingBird;
    private static int nanab,razz,pinapReserve;
    private static boolean pinap;
    private static DefenderStore.Scan scan;
    private static String defenderMessage="";
    static synchronized String defenderStatus(){return defenderMessage;}
    static synchronized boolean readingDefenders(){return scan!=null;}
    static synchronized void readDefenders(){
        ready();
        if(GymAutomationSettings.running())throw new IllegalStateException("Gym automation is running.");
        scan=DefenderStore.start(Control.application());
        token++;remoteDeadline=SystemClock.elapsedRealtime()+60_000L;
        defenderMessage="Reading defenders…";
    }
    private static String incenseMessage="Not running",remoteMessage="Ready";
    public static synchronized boolean incenseRunning(){return incense;}
    public static synchronized boolean remoteFeedRunning(){return remote;}
    public static synchronized boolean idleBlocked(){return incense||hold;}
    // The game can reject a tap after returning the Pokémon's CP. A tap is never a confirmed open.
    private static final long OPEN_WAIT=8000, ERROR_WAIT=3000, RETURN_WAIT=10000;
    private static long birdAt,birdMapAt;
    private static boolean birdSeen,autoBird,openRequested,openFailed,gameError,retried,retryCommand;
    private static void birdScreenSeen(){
        if(!birdSeen)Control.event("incense-walk","Catch screen confirmed");
        birdSeen=true;birdMapAt=0;retryCommand=false;
    }
    static synchronized void birdGameError(){
        if(!awaitingBird||birdSeen||gameError)return;
        gameError=true;birdMapAt=0;
        Control.event("incense-walk","Game displayed GlobalErrorController while opening the bird");
    }
    /** Hold the account until the encounter is over and the map has settled. */
    public static synchronized boolean birdPending(){
        if(birdAt==0)return false;
        long now=SystemClock.elapsedRealtime();
        if(Control.catchScreenVisible()){
            birdScreenSeen();
            incenseMessage=autoBird?"Galarian bird encounter open":"Catch the bird manually to continue";
            return true;
        }
        if(!Control.incenseMapReady()||!Control.automationReady()){birdMapAt=0;return true;}
        if(birdMapAt==0)birdMapAt=now;
        long wait=birdSeen?RETURN_WAIT:(gameError||openFailed?ERROR_WAIT:OPEN_WAIT);
        if(now-birdMapAt<wait)return true;
        if(awaitingBird&&!birdSeen&&!retried&&openRequested&&!openFailed&&now<deadline){
            // Mode 3 is consumed once on the Unity thread. It rechecks the original encounter ID.
            retried=true;retryCommand=true;gameError=false;birdMapAt=0;
            incenseMessage="Checking whether the same bird is still on the map";
            Control.event("incense-walk","No catch screen. Rechecking the same bird once");
            return true;
        }
        birdAt=0;retryCommand=false;return false;
    }
    public static boolean birdPausesWalk(){return incense&&awaitingBird;}
    public static synchronized boolean enabled(){return incense||remote||scan!=null;}
    public static synchronized boolean overlayVisible(){return incense||remote||hold;}
    public static synchronized String overlayStatus(){
        if(birdPausesWalk())return incenseMessage;
        if(incense){
            long seconds=Math.max(0,(deadline-SystemClock.elapsedRealtime())/1000);
            long meters=Math.round(Math.max(0,incenseMeters-Control.engine.routeProgress().remainingMeters));
            return "Incense "+(seconds/60)+":"+String.format(java.util.Locale.US,"%02d",seconds%60)+" · "+meters+" m";
        }
        return remote?remoteMessage:incenseMessage;
    }
    public static synchronized String incenseStatus(){
        if(!incense)return incenseMessage;
        long seconds=Math.max(0,(deadline-SystemClock.elapsedRealtime())/1000);
        return incenseMessage+" · "+(seconds/60)+":"+String.format(java.util.Locale.US,"%02d",seconds%60)+" remaining";
    }
    public static synchronized String remoteFeedStatus(){return remoteMessage;}
    private static void ready(){ready(false);}
    /** forDailies: EZ Button Dailies itself starts the walk as its incense step. */
    private static void ready(boolean forDailies){
        if(!Control.automationReady())throw new IllegalStateException("Wait for the game and location to be ready.");
        if((!forDailies&&EzDailies.running())||AutoRaid.running()||AutoRocket.running()||AutoMax.running()||AutoGym.running()||StampRally.running()||incense||remote||scan!=null||BatchEvolutionSettings.enabled()||GiftBatchSettings.running()||Friends.running()||Trade.running())throw new IllegalStateException("Finish or stop the current automation first.");
    }
    public static synchronized void startIncense(double heading){startIncense(heading,15);}
    /** Walks a straight line at 10.5 km/h for 15 or 30 minutes (30 for events that double the incense). */
    public static synchronized void startIncense(double heading,int minutes){
        if(minutes!=15&&minutes!=30)throw new IllegalArgumentException("A session is 15 or 30 minutes.");
        startIncense(heading,minutes*60000L,false,Control.incenseBirdAuto());
    }
    /** EZ Button Dailies' incense step: the incense is already active and has `ms` left (from the game). */
    public static synchronized void startDailiesIncense(double heading,long ms,boolean catchBirds){
        if(ms<1000||ms>3600000L)throw new IllegalArgumentException("The incense has under a second left.");
        startIncense(heading,ms,true,catchBirds);
    }
    private static void startIncense(double heading,long ms,boolean forDailies,boolean catchBirds){
        if(!Double.isFinite(heading)||heading<0||heading>=360)throw new IllegalArgumentException("Heading must be 0–359 degrees.");
        if(!Control.desiredEnabled())throw new IllegalStateException(Control.NEEDS_SPOOFING);
        ready(forDailies);
        if(Control.engine.walking||Control.gameRoutesRunning()||Control.automationPlanning())throw new IllegalStateException("Stop your current walk or Route first.");
        double lat=Math.toRadians(Control.currentLatitude()),lon=Math.toRadians(Control.currentLongitude());
        double b=Math.toRadians(heading),meters=10500.0*ms/3600000.0,d=meters/6371008.8;
        double target=Math.asin(Math.sin(lat)*Math.cos(d)+Math.cos(lat)*Math.sin(d)*Math.cos(b));
        double dest=lon+Math.atan2(Math.sin(b)*Math.sin(d)*Math.cos(lat),Math.cos(d)-Math.sin(lat)*Math.sin(target));
        previousSpeed=Control.engine.speedKmh;
        Control.walkRoute(new double[][]{{Math.toDegrees(target),(Math.toDegrees(dest)+540)%360-180}});
        Control.engine.speed(10.5);route=Control.engine.activeRouteToken();
        token++;hold=false;incense=true;birdAt=0;autoBird=catchBirds;awaitingBird=false;
        incenseMeters=meters;deadline=SystemClock.elapsedRealtime()+ms;
        incenseMessage="Walking; starting bird observer";
        Control.event("incense-walk","Started autoBird="+autoBird+" remainingMs="+ms);
    }
    private static void finishIncense(String message,boolean birdHold){
        if(incense&&Control.engine.routeGeneration()==route){
            Control.engine.stopRoute(route);
            if(Control.engine.speedKmh==10.5)Control.engine.speed(previousSpeed);
        }
        incense=false;awaitingBird=false;hold=birdHold;incenseMessage=message;Control.saveState();
    }
    public static synchronized void stopIncense(){finishIncense("Session stopped",false);}
    public static synchronized void startRemoteFeed(int n,int r,boolean p,int pr){
        if(n<0||r<0||pr<0||n>1000||r>1000||pr>1000)throw new IllegalArgumentException("Reserves must be 0–1000.");
        ready();
        if(GymAutomationSettings.running()||SmartCatchSettings.gymSpinActive())throw new IllegalStateException("Stop Gym automation and Autopilot gym spinning before starting this batch.");
        token++;nanab=n;razz=r;pinap=p;pinapReserve=pr;remote=true;remoteDeadline=SystemClock.elapsedRealtime()+1800000;
        remoteMessage="Finding your deployed defenders";
    }
    public static synchronized void stopRemoteFeed(){remote=false;remoteMessage="Stopping; any submitted feed will finish once.";}
    public static synchronized String config(){
        tick(false);
        int mode=!incense?0:awaitingBird&&retryCommand?3:autoBird?2:1;
        return "1|"+token+"|"+(scan!=null?2:remote?1:0)+"|"+nanab+"|"+razz+"|"+(pinap?1:0)+"|"+pinapReserve+"|"+mode;
    }
    public static synchronized void tick(boolean manual){
        if(incense){
            if(manual||Control.engine.routeGeneration()!=route)finishIncense("Session stopped: movement changed",false);
            else if(awaitingBird){
                // The incense clock keeps running. Never walk away, or switch accounts, during a throw.
                if(birdPending())return;
                awaitingBird=false;
                if(SystemClock.elapsedRealtime()>=deadline){finishIncense("Session complete",true);return;}
                if(Control.engine.speedKmh!=10.5){finishIncense("Session stopped: speed changed",false);return;}
                token++;
                Control.event("incense-walk",(birdSeen?"Encounter ended":"No catch screen confirmed")+
                    ". Resuming walk with "+(deadline-SystemClock.elapsedRealtime())+" ms left");
                incenseMessage="Walking; watching for Galarian birds";
            }
            else if(!Control.automationReady())finishIncense("Session stopped: game or location unavailable",true);
            else if(SystemClock.elapsedRealtime()>=deadline||!Control.engine.walking)finishIncense("Session complete",true);
            else if(Control.engine.speedKmh!=10.5)finishIncense("Session stopped: speed changed",false);
        }else if(manual)hold=false;
        if(scan!=null&&(!Control.automationReady()||SystemClock.elapsedRealtime()>=remoteDeadline)){
            scan=null;defenderMessage="Read interrupted. Showing saved defenders.";
        }
        if(remote&&(!Control.automationReady()||SystemClock.elapsedRealtime()>=remoteDeadline))stopRemoteFeed();
    }
    public static synchronized void reset(){if(incense)finishIncense("Session stopped",false);remote=false;hold=false;birdAt=0;token++;remoteMessage="Ready";}
    public static synchronized void publish(String kind,String detail){
        try{
            JSONObject data=new JSONObject(detail);
            if("gym-placement".equals(kind)){DefenderStore.placed(Control.application(),data);return;}
            if(!Long.toString(token).equals(data.optString("token")))return;
            if("gym-inventory".equals(kind)){
                if(scan!=null)scan.accept(data);
            }else if("remote-gym".equals(kind)&&scan!=null){
                String phase=data.optString("phase");
                if("done".equals(phase)||"stopped".equals(phase)||"error".equals(phase)){
                    DefenderStore.Scan read=scan;scan=null;
                    defenderMessage="Read incomplete. Showing saved defenders.";
                    if("done".equals(phase)&&read.commit())defenderMessage="Refresh to check for returns.";
                }
            }else if("remote-gym".equals(kind)&&remote){
                remoteMessage=data.optString("message","Waiting");
                String phase=data.optString("phase");
                if("done".equals(phase)||"stopped".equals(phase)||"error".equals(phase))remote=false;
            }else if("incense-open".equals(kind)&&awaitingBird&&birdAt!=0){
                String phase=data.optString("phase");
                retryCommand=false;
                if("resolved".equals(phase))birdScreenSeen();
                else if(!birdSeen){
                    openRequested="requested".equals(phase);
                    openFailed="error".equals(phase)||"missing".equals(phase);
                    birdMapAt=0;
                }
                incenseMessage=data.optString("message","Waiting for the encounter");
            }else if(incense&&!awaitingBird&&"incense-bird".equals(kind)){
                birdAt=SystemClock.elapsedRealtime();birdSeen=false;birdMapAt=0;
                awaitingBird=true;openRequested=openFailed=gameError=retried=retryCommand=false;
                boolean automatic=autoBird&&data.optBoolean("auto");
                if(!automatic)Control.setVgpEnabled(false);
                incenseMessage=automatic?"Opening Galarian bird for Auto Throw":"Opening Galarian bird for a manual catch";
                notifyBird(automatic);
            }else if(incense&&"incense-session".equals(kind)){
                if("error".equals(data.optString("phase"))){Control.setVgpEnabled(false);finishIncense(data.optString("message","Observer unavailable"),true);}
                else if(!awaitingBird)incenseMessage="Walking; watching for Galarian birds";
            }
        }catch(Exception ignored){}
    }
    private static void notifyBird(boolean auto){
        new android.os.Handler(android.os.Looper.getMainLooper()).post(()->{
            android.app.Activity activity=Control.accountActivity();
            if(activity==null||activity.isFinishing())return;
            if(!Control.overlaysHidden())android.widget.Toast.makeText(activity,auto?"Galarian bird found — opening for Auto Throw":"Galarian bird found — walking and Autopilot stopped",android.widget.Toast.LENGTH_LONG).show();
            try{
                final android.media.ToneGenerator tone=new android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION,90);
                tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2,1000);
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(tone::release,1200);
                android.os.Vibrator vibrator=(android.os.Vibrator)activity.getSystemService(android.content.Context.VIBRATOR_SERVICE);
                if(vibrator!=null&&vibrator.hasVibrator())vibrator.vibrate(700);
            }catch(RuntimeException ignored){}
        });
    }
}
