package dev.pgrazor;
import android.os.SystemClock;
public class SpinCooldownCoordinatorTest {
 static int checks;
 static void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
 static SpinCooldownPreferences plan(){
  SpinCooldownCoordinator.reset();Control.engine.stop();DailyLimits.capped=0;AutoGym.maintenance=false;AutoGym.running=false;
  Control.routesFresh=Control.routesRunning=Control.routePlanning=false;Control.routeStatus="";Control.events.clear();SpinCooldownController.cooling=false;
  SpinCooldownPreferences p=new SpinCooldownPreferences();p.mode=3;p.immediate=true;p.enabled=true;p.sessionMask=0;
  SpinCooldownController.p=p;SystemClock.now+=1000;return p;
 }
 static void tick(){SystemClock.now+=1000;SpinCooldownCoordinator.tick(false);}
 public static void main(String[] args){
  SpinCooldownPreferences p=plan();p.autoRocket=true;p.rules[1][11]=1;
  tick();check(SpinCooldownCoordinator.held,"initial Rocket holds collection");
  tick();tick();check(!SpinCooldownCoordinator.held,"retry delay releases immediate collection");
  check(SpinCooldownCoordinator.currentAction().contains("Waiting for retry"),"explicit retry reason");
  SystemClock.now+=90000;tick();check(SpinCooldownCoordinator.held,"retry starts after deadline");

  p=plan();p.autoRocket=true;p.cycles=0;DailyLimits.capped=2;
  int stops=BagCatchWalk.stops;tick();tick();
  check(!SpinCooldownCoordinator.held&&BagCatchWalk.stops==stops,"all daily caps leave collection uninterrupted");
  check(SpinCooldownCoordinator.currentAction().contains("Daily limit reached"),"daily limit reason");

  p=plan();p.autoRocket=p.autoGym=true;p.skipGymAtCoinCap=false;p.rules[3][5]=2;
  SpinCooldownCoordinator.done[1]=p.limits[1];DailyLimits.capped=2;
  tick();check(SpinCooldownCoordinator.dashboardActivity(p).startsWith("Auto Gym"),"completion satisfies capped prerequisite");

  p=plan();p.autoWalk=p.autoGym=true;p.skipGymAtCoinCap=false;p.defenderGoal=5;p.order=new int[]{32,8,1,2,4,16,64};
  tick();check(SpinCooldownCoordinator.held&&Control.engine.walking,"scheduled walk starts");
  long before=Control.engine.routeGeneration();
  AutoGym.maintenance=true;AutoGym.running=true;Control.engine.stop();
  tick();check(!SpinCooldownCoordinator.paused,"maintenance detour does not pause Action");
  check(SpinCooldownCoordinator.done[5]==0,"detour is not a completed walk");
  Control.startAutoWalk(new double[][]{{1,1}},false);
  SpinCooldownCoordinator.rebindWalk(before,Control.engine.routeGeneration());AutoGym.maintenance=false;AutoGym.running=false;
  tick();check(!SpinCooldownCoordinator.paused&&Control.engine.walking,"rebound walk resumes");
  Control.engine.stop();tick();check(SpinCooldownCoordinator.paused,"unowned movement still pauses");
  p=plan();p.autoGym=true;p.stopMinutes=1;p.rules[3][0]=10;
  tick();int stopped=Control.actionStops;AutoGym.maintenance=true;AutoGym.running=true;
  SystemClock.now+=60000;tick();check(Control.actionStops==stopped,"time limit lets maintenance finish");
  AutoGym.maintenance=false;AutoGym.running=false;tick();
  check(Control.actionStops==stopped+1,"time limit stops after maintenance returns");
  // A useful cycle earns its break. After 15 minutes the previous nonempty Route list is stale.
  p=plan();p.gameRoutes=true;p.cycles=0;p.breakEvery=1;p.breakMinutes=15;Control.routesFresh=true;
  int starts=Control.routeStarts;
  tick();check(Control.routesRunning&&Control.routeStarts==starts+1,"fresh Route starts");
  Control.routesRunning=false;Control.routeStatus="Done: 1 route(s) completed.";
  tick();tick();check(SpinCooldownCoordinator.resting()&&SpinCooldownCoordinator.cycle==2,"successful cycle earns a break");
  int requests=Control.routeRequests;
  Control.routesFresh=false;SystemClock.now+=15*60000L;
  tick();check(Control.routePlanning&&Control.routeRequests==requests+1&&Control.routeStarts==starts+1,"expired break requests a fresh list rather than starting cached Routes");
  tick();check(Control.routeStarts==starts+1,"nonempty stale list cannot dispatch");
  Control.routesFresh=true;tick();
  check(Control.routesRunning&&!Control.routePlanning&&Control.routeStarts==starts+2,"fresh discovery resumes Route activity");
  check(Control.events.stream().anyMatch(x->x.contains("Scheduled break ended")),"break resume logged");

  // Reproduce the log: spin-cap-triggered unlimited Action, stale list never becomes fresh.
  p=plan();p.mode=1;p.immediate=false;p.gameRoutes=true;p.cycles=0;p.breakEvery=1;p.breakMinutes=15;
  SpinCooldownController.cooling=true;starts=Control.routeStarts;
  tick();check(Control.routePlanning,"spin-cap Action requests discovery");
  SystemClock.now+=8000;tick();tick();
  check(!SpinCooldownCoordinator.resting()&&SpinCooldownCoordinator.cycle==1,"failed-only unlimited cycle neither advances nor schedules a break");
  check(!SpinCooldownCoordinator.held&&SpinCooldownController.isSpinHeld(),"collection released without bypassing spin guard");
  check(SpinCooldownCoordinator.currentAction().contains("No activity completed"),"empty-cycle retry reason shown");
  check(Control.events.stream().anyMatch(x->x.contains("timed out waiting for a fresh Route list")),"discovery timeout logged");
  check(Control.events.stream().anyMatch(x->x.contains("retrying without a break")),"failed-cycle reason logged");
  stops=BagCatchWalk.stops;tick();tick();
  check(BagCatchWalk.stops==stops&&!SpinCooldownCoordinator.held,"does not repeatedly cancel background walks during retry");
  SystemClock.now+=90000;Control.routesFresh=true;tick();
  check(Control.routesRunning&&Control.routeStarts==starts+1&&SpinCooldownCoordinator.cycle==1,"same cycle resumes after retry when Routes arrive");

  // A finite plan stays bounded, but an unsuccessful attempt does not earn a break.
  p=plan();p.autoRocket=true;p.cycles=2;p.breakEvery=1;
  tick();tick();tick();
  check(SpinCooldownCoordinator.cycle==2&&!SpinCooldownCoordinator.resting(),"finite failed cycle advances without taking a break");
  check(Control.events.stream().anyMatch(x->x.contains("exhausted without a successful activity")),"finite failed-cycle reason logged");

  // Explicitly skipping the only prerequisite must not trap the user in the same cycle.
  p=plan();p.autoRocket=p.gameRoutes=true;p.rules[4][5]=2;p.cycles=0;p.breakEvery=1;
  tick();SpinCooldownCoordinator.skipCurrent();tick();
  check(SpinCooldownCoordinator.cycle==2&&!SpinCooldownCoordinator.resting(),"manual skip and its dependent move to next cycle without a break");

  // A retry on a spin-triggered Action is not forced into legacy PokéStop parking.
  p=plan();p.mode=1;p.immediate=false;p.autoRocket=true;p.rules[1][11]=1;SpinCooldownController.cooling=true;
  tick();tick();tick();
  check(!SpinCooldownCoordinator.held&&SpinCooldownController.isSpinHeld(),"spin-triggered Action collects during activity retry");
  check(SpinCooldownCoordinator.dashboardNext(p).contains("Waiting for retry"),"dashboard explains retry instead of showing at spin limit");
  System.out.println("Coordinator integration: "+checks+" checks passed");
 }
}
