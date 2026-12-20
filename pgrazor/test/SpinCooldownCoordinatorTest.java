package dev.pgrazor;
import android.os.SystemClock;
public class SpinCooldownCoordinatorTest {
 static int checks;
 static void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
 static SpinCooldownPreferences plan(){
  SpinCooldownCoordinator.reset();Control.engine.stop();DailyLimits.capped=0;AutoGym.maintenance=false;AutoGym.running=false;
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
  System.out.println("Coordinator integration: "+checks+" checks passed");
 }
}
