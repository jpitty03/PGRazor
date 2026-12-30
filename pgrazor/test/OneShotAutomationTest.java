package dev.pgrazor;

import android.os.SystemClock;

public final class OneShotAutomationTest {
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static void rejects(Class<? extends RuntimeException> type,Runnable action){
        try{action.run();}catch(RuntimeException e){if(type.isInstance(e))return;throw e;}
        throw new AssertionError("Expected "+type.getSimpleName());
    }
    private static void clean(){
        OneShotAutomation.reset();Control.engine=new MotionEngine();Control.ready=true;
        Control.gameRoute=Control.planning=false;Control.vgp=true;Control.saves=Control.walks=0;
        AutoRaid.active=BatchEvolutionSettings.active=GymAutomationSettings.active=SmartCatchSettings.active=false;
        Control.covered=Control.birdAuto=Control.catchScreen=false;Control.mapShown=true;SystemClock.now=1000;
    }
    private static String token(){return OneShotAutomation.config().split("\\|")[1];}
    private static void event(String kind,String id,String phase,String message){
        OneShotAutomation.publish(kind,"{\"token\":\""+id+"\",\"phase\":\""+phase+"\",\"message\":\""+message+"\"}");
    }
    private static void incenseWalk(boolean standalone,int saved,double atWalk,int expected){
        clean();
        Control.engine.latitude=Control.engine.longitude=0;
        Control.engine.bearing=41;
        EzDailies.setIncenseHeading(saved);
        int checklist=EzDailies.steps();
        if(standalone)EzDailies.startIncense();
        else EzDailies.start(EzDailies.Step.INCENSE.bit());
        require(EzDailies.standaloneIncenseRunning()==standalone,"distinguish standalone from an incense-only checklist");
        if(standalone)require(EzDailies.steps()==checklist,"standalone preserves the checklist");
        EzDailies.tick(false);
        String id=EzDailies.config().split("\\|")[1];
        // Simulate confirmation from the game. The direction can change before the walk starts.
        Control.engine.bearing=atWalk;
        EzDailies.publish("{\"token\":\""+id+"\",\"step\":\"7\",\"phase\":\"done\",\"message\":\"900 s\"}");
        EzDailies.tick(false);
        require(OneShotAutomation.incenseRunning()&&Control.walks==1,"confirmed incense starts exactly one walk");
        require(EzDailies.overlayStatus().startsWith(standalone?"Incense ":"Dailies | "),"overlay identifies the selected mode");
        double angle=Math.toDegrees(Math.atan2(Control.engine.targetLongitude,Control.engine.targetLatitude));
        require(Math.abs(Math.IEEEremainder(angle-expected,360))<0.001,"wrong destination for heading "+expected);
        require(EzDailies.displayedHeading()==expected&&EzDailies.incenseHeading()==saved,"resolved heading leaves preference intact");
        EzDailies.stop();
        require(!Control.engine.walking&&!EzDailies.standaloneIncenseRunning()&&EzDailies.displayedHeading()==saved,"restore saved heading after stop");
    }
    private static void compass(){
        String[] points={"N","NE","E","SE","S","SW","W","NW"};
        for(int angle=0;angle<360;angle++){
            double radians=Math.toRadians(angle);
            double dx=90*Math.sin(radians),dy=-90*Math.cos(radians);
            require(CompassHeading.fromTouch(dx,dy,100,false)==angle,"drag to "+angle);
            require(CompassHeading.fromTouch(dx/2,dy/2,100,true)==angle,"map tap at "+angle);
            if(angle%45==0){
                require(CompassHeading.point(angle).equals(points[angle/45]),"compass label "+angle);
                for(int offset:new int[]{-8,8}){
                    double tap=Math.toRadians(angle+offset);
                    require(CompassHeading.fromTouch(90*Math.sin(tap),-90*Math.cos(tap),100,true)==angle,"label tap near "+angle);
                }
            }
        }
        require(CompassHeading.fromTouch(-.1,-100,100,false)==0,"round through north");
        require(CompassHeading.fromTouch(0,0,100,true)==-1&&CompassHeading.fromTouch(4,5,100,false)==-1,"center ignores jitter");
        require(CompassHeading.point(359).equals("N")&&CompassHeading.point(22).equals("N")&&CompassHeading.point(23).equals("NE"),"nearest point");
    }
    private static void incenseHeadings(){
        java.util.Properties p=new java.util.Properties();
        EzDailies.read(p);
        require(EzDailies.incenseHeading()==-1,"old settings default to current direction");
        for(String bad:new String[]{"-2","360","bad","1.5"}){
            p.setProperty("incenseHeading",bad);
            require(EzDailies.readHeading(p)==-1,"ignore invalid stored heading");
        }
        rejects(IllegalArgumentException.class,()->EzDailies.setIncenseHeading(-2));
        rejects(IllegalArgumentException.class,()->EzDailies.setIncenseHeading(360));
        for(int h:new int[]{-1,0,45,90,135,180,225,270,315,137,359}){
            EzDailies.setIncenseHeading(h);
            EzDailies.write(p);
            EzDailies.read(new java.util.Properties());
            EzDailies.read(p);
            require(EzDailies.incenseHeading()==h,"heading survives settings reload");
            for(boolean standalone:new boolean[]{true,false})
                incenseWalk(standalone,h,-89.7,h==-1?270:h);
        }
        incenseWalk(false,-1,359.8,0);
        incenseWalk(true,-1,Double.NaN,0);
    }
    public static void main(String[] args){
        compass();
        incenseHeadings();
        clean();
        for(double h:new double[]{Double.NaN,Double.POSITIVE_INFINITY,-1,360})
            rejects(IllegalArgumentException.class,()->OneShotAutomation.startIncense(h));
        require(Control.walks==0&&!OneShotAutomation.enabled(),"invalid headings must not mutate movement");
        Control.ready=false;rejects(IllegalStateException.class,()->OneShotAutomation.startIncense(0));
        rejects(IllegalStateException.class,()->OneShotAutomation.startRemoteFeed(0,0,false,0));
        Control.ready=true;AutoRaid.active=true;
        rejects(IllegalStateException.class,()->OneShotAutomation.startIncense(0));
        rejects(IllegalStateException.class,()->OneShotAutomation.startRemoteFeed(0,0,false,0));
        AutoRaid.active=false;BatchEvolutionSettings.active=true;
        rejects(IllegalStateException.class,()->OneShotAutomation.startIncense(0));
        rejects(IllegalStateException.class,()->OneShotAutomation.startRemoteFeed(0,0,false,0));
        BatchEvolutionSettings.active=false;Control.gameRoute=true;
        rejects(IllegalStateException.class,()->OneShotAutomation.startIncense(0));
        Control.gameRoute=false;Control.planning=true;
        rejects(IllegalStateException.class,()->OneShotAutomation.startIncense(0));Control.planning=false;
        Control.engine.walkTo(38,-122);rejects(IllegalStateException.class,()->OneShotAutomation.startIncense(0));

        clean();Control.engine.speed(7);OneShotAutomation.startIncense(90);
        require(OneShotAutomation.incenseRunning()&&Control.engine.walking&&Control.engine.speedKmh==10.5,"session starts owned walk");
        require(Math.abs(Control.engine.routeProgress().remainingMeters-2625)<0.01,"route is 2625m");
        rejects(IllegalStateException.class,()->OneShotAutomation.startRemoteFeed(0,0,false,0));
        rejects(IllegalStateException.class,()->OneShotAutomation.startIncense(0));
        SystemClock.now+=899999;OneShotAutomation.tick(false);require(OneShotAutomation.incenseRunning(),"not early");
        SystemClock.now++;OneShotAutomation.tick(false);
        require(!OneShotAutomation.incenseRunning()&&!Control.engine.walking&&Control.engine.speedKmh==7,"timeout stops owned walk and restores speed");
        require(OneShotAutomation.idleBlocked(),"completion holds idle walking");

        clean();rejects(IllegalArgumentException.class,()->OneShotAutomation.startIncense(0,20));
        OneShotAutomation.startIncense(90,30);
        require(Math.abs(Control.engine.routeProgress().remainingMeters-5250)<0.01,"30-minute route is 5250m");
        SystemClock.now+=1799999;OneShotAutomation.tick(false);require(OneShotAutomation.incenseRunning(),"30 minutes: not early");
        SystemClock.now++;OneShotAutomation.tick(false);require(!OneShotAutomation.incenseRunning(),"30 minutes: ends on time");
        OneShotAutomation.tick(true);require(!OneShotAutomation.idleBlocked(),"manual movement releases idle hold");

        clean();OneShotAutomation.startIncense(180);Control.engine.walkRoute(new double[][]{{38,-122}});
        long replacement=Control.engine.activeRouteToken();Control.engine.speed(8);OneShotAutomation.tick(false);
        require(!OneShotAutomation.incenseRunning()&&Control.engine.activeRouteToken()==replacement&&Control.engine.walking,"replacement route survives");
        require(Control.engine.speedKmh==8&&!OneShotAutomation.idleBlocked(),"replacement speed survives");
        clean();OneShotAutomation.startIncense(0);Control.engine.speed(9);OneShotAutomation.tick(false);
        require(!Control.engine.walking&&Control.engine.speedKmh==9,"changed speed is not overwritten");

        clean();OneShotAutomation.startIncense(0);String first=token();OneShotAutomation.stopIncense();
        OneShotAutomation.startIncense(0);String second=token();
        event("incense-bird",first,"","old");require(OneShotAutomation.incenseRunning()&&Control.vgp,"stale bird ignored");
        event("incense-bird",second,"","bird");
        require(OneShotAutomation.incenseRunning()&&!Control.vgp&&Control.engine.walking&&OneShotAutomation.birdPausesWalk(),"manual bird pauses route and stops VGP");
        require(android.widget.Toast.count>0,"bird notification requested");
        require(OneShotAutomation.birdPending(),"bird pending before its encounter opens");
        Control.catchScreen=true;require(OneShotAutomation.birdPending(),"bird pending on the catch screen");
        Control.catchScreen=false;Control.mapShown=false;SystemClock.now+=600000;require(OneShotAutomation.birdPending(),"bird pending until the map is back");
        Control.mapShown=true;require(OneShotAutomation.birdPending(),"map just back");SystemClock.now+=9999;require(OneShotAutomation.birdPending(),"map back under 10 s");
        SystemClock.now++;require(!OneShotAutomation.birdPending()&&!OneShotAutomation.birdPending(),"bird handled");
        OneShotAutomation.tick(false);require(!OneShotAutomation.birdPausesWalk()&&OneShotAutomation.incenseRunning(),"manual catch resumes remaining walk");
        clean();OneShotAutomation.startIncense(0);String third=token();event("incense-bird",third,"","bird");OneShotAutomation.reset();require(!OneShotAutomation.birdPending(),"reset clears the bird");
        OneShotAutomation.startIncense(0);second=token();event("incense-bird",second,"","bird");
        event("incense-open",second,"requested","Opening requested");require(OneShotAutomation.birdPausesWalk(),"tap alone does not finish the walk");
        OneShotAutomation.reset();require(!OneShotAutomation.idleBlocked(),"reset clears hold");
        // Run-scoped Auto Throw does not depend on Autopilot or this profile's saved choice.
        clean();Control.vgp=false;OneShotAutomation.startDailiesIncense(0,60000,true);String auto=token();
        require(OneShotAutomation.config().endsWith("|2"),"auto mode with Autopilot off");
        OneShotAutomation.publish("incense-bird","{\"token\":\""+auto+"\",\"auto\":true}");
        require(OneShotAutomation.birdPausesWalk()&&!Control.vgp&&Control.engine.walking,"pause route in place");
        Control.catchScreen=true;Control.mapShown=false;OneShotAutomation.tick(false);
        event("incense-open",auto,"resolved","Done");
        SystemClock.now+=20000;OneShotAutomation.tick(false);
        require(OneShotAutomation.birdPausesWalk(),"wait for encounter exit");
        Control.catchScreen=false;Control.mapShown=true;OneShotAutomation.tick(false);
        SystemClock.now+=9999;OneShotAutomation.tick(false);require(OneShotAutomation.birdPausesWalk(),"map not stable");
        SystemClock.now++;OneShotAutomation.tick(false);
        require(!OneShotAutomation.birdPausesWalk()&&OneShotAutomation.incenseRunning()&&!auto.equals(token())&&!Control.vgp,"resume without Autopilot");
        event("incense-bird",auto,"","late");require(!OneShotAutomation.birdPausesWalk()&&OneShotAutomation.incenseRunning(),"old event ignored");
        auto=token();OneShotAutomation.publish("incense-bird","{\"token\":\""+auto+"\",\"auto\":true}");
        Control.catchScreen=true;SystemClock.now+=90000;OneShotAutomation.tick(false);
        require(OneShotAutomation.incenseRunning()&&OneShotAutomation.birdPausesWalk(),"incense expiry waits for second bird");
        Control.catchScreen=false;OneShotAutomation.tick(false);SystemClock.now+=10000;OneShotAutomation.tick(false);
        require(!OneShotAutomation.incenseRunning()&&!Control.engine.walking,"expired session finishes on map");
        clean();Control.birdAuto=true;OneShotAutomation.startIncense(0);
        OneShotAutomation.publish("incense-bird","{\"token\":\""+token()+"\",\"auto\":true}");
        event("incense-open",token(),"error","Cannot open");
        require(OneShotAutomation.birdPausesWalk()&&OneShotAutomation.birdPending(),"failed open waits for map");
        SystemClock.now+=3000;OneShotAutomation.tick(false);
        require(OneShotAutomation.incenseRunning()&&!OneShotAutomation.birdPausesWalk(),"failed managed call is not replayed");
        for(boolean on:new boolean[]{false,true}){
            // MuMu: 899 s of incense, 74 s elapsed, tap accepted but a game error replaces the catch screen.
            clean();Control.vgp=false;OneShotAutomation.startDailiesIncense(90,899000,on);
            long end=SystemClock.now+899000;
            SystemClock.now+=73751;String id=token();
            OneShotAutomation.publish("incense-bird","{\"token\":\""+id+"\",\"auto\":"+on+"}");
            event("incense-open",id,"requested","Opening requested");
            Control.mapShown=false;OneShotAutomation.birdGameError();
            SystemClock.now+=9000;OneShotAutomation.tick(false);
            require(OneShotAutomation.birdPausesWalk()&&!OneShotAutomation.config().endsWith("|3"),"no retry off map");
            Control.mapShown=true;Control.covered=true;OneShotAutomation.tick(false);SystemClock.now+=10000;
            require(OneShotAutomation.birdPausesWalk()&&!OneShotAutomation.config().endsWith("|3"),"recap covers a visible map");
            Control.covered=false;OneShotAutomation.tick(false);SystemClock.now+=2999;
            require(!OneShotAutomation.config().endsWith("|3"),"wait for stable map");
            SystemClock.now++;require(OneShotAutomation.config().endsWith("|3"),"one recheck on game error");
            event("incense-open",id,"missing","Bird gone");
            OneShotAutomation.tick(false);SystemClock.now+=3000;OneShotAutomation.tick(false);
            require(!OneShotAutomation.birdPausesWalk()&&Control.engine.walking&&!Control.vgp&&!token().equals(id),"resume after bird disappears");
            event("incense-open",id,"error","stale");
            require(OneShotAutomation.config().endsWith(on?"|2":"|1"),"preserve run mode");
            SystemClock.now=end-1;OneShotAutomation.tick(false);require(OneShotAutomation.incenseRunning(),"not early");
            SystemClock.now=end;OneShotAutomation.tick(false);require(!OneShotAutomation.incenseRunning(),"original deadline");
        }
        clean();OneShotAutomation.startDailiesIncense(0,60000,true);
        String delayed=token();OneShotAutomation.publish("incense-bird","{\"token\":\""+delayed+"\",\"auto\":true}");
        event("incense-open",delayed,"requested","Opening");OneShotAutomation.tick(false);
        SystemClock.now+=8000;require(OneShotAutomation.config().endsWith("|3"),"silent failure rechecked");
        event("incense-open",delayed,"requested","Retry requested");OneShotAutomation.tick(false);
        SystemClock.now+=8000;require(OneShotAutomation.config().endsWith("|2")&&!OneShotAutomation.birdPausesWalk(),"never a second retry");
        delayed=token();OneShotAutomation.publish("incense-bird","{\"token\":\""+delayed+"\",\"auto\":true}");
        event("incense-open",delayed,"requested","Opening");OneShotAutomation.tick(false);
        Control.catchScreen=true;SystemClock.now+=9000;
        require(OneShotAutomation.config().endsWith("|2")&&OneShotAutomation.birdPausesWalk(),"late catch screen cancels retry");
        Control.catchScreen=false;Control.mapShown=false;SystemClock.now+=180001;OneShotAutomation.tick(false);
        require(OneShotAutomation.birdPending()&&OneShotAutomation.incenseRunning(),"no switch with unknown screen after expiry");
        clean();Control.birdAuto=true;OneShotAutomation.startDailiesIncense(0,60000,false);
        require(OneShotAutomation.config().endsWith("|1"),"manual run overrides profile");
        clean();OneShotAutomation.startIncense(0);Control.ready=false;OneShotAutomation.tick(false);
        require(!OneShotAutomation.incenseRunning()&&!Control.engine.walking&&OneShotAutomation.idleBlocked(),"readiness loss stops own route");
        clean();OneShotAutomation.startIncense(0);event("incense-session",token(),"error","Detector unavailable");
        require(!OneShotAutomation.incenseRunning()&&!Control.vgp&&OneShotAutomation.idleBlocked(),"observer error stops safely");

        clean();
        for(int bad:new int[]{-1,1001}){
            rejects(IllegalArgumentException.class,()->OneShotAutomation.startRemoteFeed(bad,0,false,0));
            rejects(IllegalArgumentException.class,()->OneShotAutomation.startRemoteFeed(0,bad,false,0));
            rejects(IllegalArgumentException.class,()->OneShotAutomation.startRemoteFeed(0,0,false,bad));
        }
        GymAutomationSettings.active=true;rejects(IllegalStateException.class,()->OneShotAutomation.startRemoteFeed(0,0,false,0));GymAutomationSettings.active=false;
        SmartCatchSettings.active=true;rejects(IllegalStateException.class,()->OneShotAutomation.startRemoteFeed(0,0,false,0));SmartCatchSettings.active=false;
        OneShotAutomation.startRemoteFeed(0,1000,true,1000);String remote=token();
        require(OneShotAutomation.config().equals("1|"+remote+"|1|0|1000|1|1000|0"),"remote config preserves limits and choice");
        rejects(IllegalStateException.class,()->OneShotAutomation.startIncense(0));
        require(!Control.engine.walking&&!OneShotAutomation.idleBlocked(),"remote feeding does not own movement");
        event("remote-gym",Long.toString(Long.parseLong(remote)-1),"done","stale");require(OneShotAutomation.remoteFeedRunning(),"stale remote completion ignored");
        OneShotAutomation.stopRemoteFeed();require(!OneShotAutomation.remoteFeedRunning()&&OneShotAutomation.config().split("\\|")[2].equals("0"),"cancel revokes remote config");
        OneShotAutomation.startRemoteFeed(0,0,false,0);SystemClock.now+=1800000;OneShotAutomation.tick(false);require(!OneShotAutomation.remoteFeedRunning(),"remote deadline");
        OneShotAutomation.startRemoteFeed(0,0,false,0);Control.ready=false;OneShotAutomation.tick(false);require(!OneShotAutomation.remoteFeedRunning(),"remote readiness loss");
        Control.ready=true;OneShotAutomation.startRemoteFeed(0,0,false,0);event("remote-gym",token(),"done","Complete");
        require(!OneShotAutomation.remoteFeedRunning()&&OneShotAutomation.remoteFeedStatus().equals("Complete"),"remote completion");
        clean();AutoRaid.active=true;
        rejects(IllegalStateException.class,OneShotAutomation::readDefenders);
        AutoRaid.active=false;GymAutomationSettings.active=true;
        rejects(IllegalStateException.class,OneShotAutomation::readDefenders);
        GymAutomationSettings.active=false;OneShotAutomation.readDefenders();
        String scan=token();
        require(OneShotAutomation.config().startsWith("1|"+scan+"|2|")&&!OneShotAutomation.remoteFeedRunning(),"local read only");
        rejects(IllegalStateException.class,OneShotAutomation::readDefenders);
        event("gym-inventory","old","","");event("gym-inventory",scan,"","");
        event("remote-gym","old","done","");require(OneShotAutomation.readingDefenders(),"stale end ignored");
        event("remote-gym",scan,"done","");event("remote-gym",scan,"done","");
        require(DefenderStore.rows==1&&DefenderStore.commits==1&&!OneShotAutomation.enabled(),"commit once and release");
        OneShotAutomation.publish("gym-placement","{}");require(DefenderStore.placements==1,"placement independent of scan");
        SystemClock.now+=120000;OneShotAutomation.tick(false);
        require(token().equals(scan)&&!OneShotAutomation.enabled(),"no periodic restart");
        OneShotAutomation.readDefenders();event("remote-gym",token(),"error","");
        require(DefenderStore.commits==1&&!OneShotAutomation.enabled(),"failed read discarded");
        OneShotAutomation.readDefenders();SystemClock.now+=60000;OneShotAutomation.tick(false);
        event("remote-gym",token(),"done","");
        require(DefenderStore.commits==1&&!OneShotAutomation.enabled(),"late completion discarded");
        OneShotAutomation.reset();require(!OneShotAutomation.enabled(),"final reset");
        System.out.println("PASS OneShotAutomation: lifecycle, route ownership, token gates, remote bounds, idle hold");
    }
}
