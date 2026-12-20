from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools


class BagCatchWalkTest(unittest.TestCase):
    def test_exploration_and_route_ownership(self):
        javac, java = java_tools()
        src = Path(__file__).resolve().parents[1] / 'src/dev/pgrazor'
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder / 'SystemClock.java').write_text("""package android.os;
public class SystemClock {
 public static long now=100;
 public static long elapsedRealtime(){return now;}
}""")
            (folder / 'Test.java').write_text("""package dev.pgrazor;
import android.os.SystemClock;
class Control {
 static MotionEngine engine=new MotionEngine();
 static NearbyData nearby=new NearbyData();
 static boolean foregroundActive(){return true;}
 static boolean on=true;
 static boolean backgroundActive(){return on;}
 static boolean automationPlanning(){return false;}
 static boolean gameRoutesRunning(){return false;}
 static String mapPoiSnapshot(){return "";}
 static void leaseMapPoi(){}
 static void startAutoWalk(double[][] p,boolean loop){engine.walkRoute(p,loop);}
}
class NearbyData {
 static class NativeRow {double lat,lon;}
 void touch(){}
 void observe(String account,double a,double b){}
 NativeRow[] nativeRows(){return new NativeRow[0];}
 static double distanceMeters(double a,double b,double c,double d){return Math.hypot(a-c,b-d)*111000;}
}
class AutoWalkDialog {
 static double[][] parse(String s,boolean stops){return new double[][]{{1,1.0001},{1,1.001},{1,1.002}};}
}
class SmartCatchSettings {static boolean bagPriority(){return true;}}
class SpinCooldownPreferences {int mode=-1,nearbyCount=100;boolean walkAll,continuousWalk; int[] limits={0,0,0,0,0,2};}
class SpinCooldownController {static SpinCooldownPreferences prefs=new SpinCooldownPreferences(); static SpinCooldownPreferences preferences(){return prefs;}}
class SpinCooldownCoordinator {static boolean busy(){return false;}}
class MapWalkDetour {static boolean canResume(){return false;}}
class AccountProfiles {static String currentId(){return "test";}}
public class Test {
 static void check(boolean ok){if(!ok)throw new AssertionError();}
 public static void main(String[] args){
  MotionEngine e=Control.engine;
  e.position(1,1);
  BagCatchWalk.observe("1");
  BagCatchWalk.tick(false);
  check(e.routeSnapshot().points.length==2);
  e.step(.2);check(e.longitude>1);
  BagCatchWalk.tick(false);
  long first=e.activeRouteToken();
  SystemClock.now+=6500;
  BagCatchWalk.tick(false);
  check(e.activeRouteToken()!=first&&e.walking);
  BagCatchWalk.tick(true);check(!e.walking);
  e.walkRoute(new double[][]{{1,1.005}},false);
  long manual=e.activeRouteToken();
  BagCatchWalk.tick(false);
  SystemClock.now+=6500;
  BagCatchWalk.observe("1");BagCatchWalk.tick(false);
  check(BagCatchWalk.stalled()&&e.activeRouteToken()==manual);
  BagCatchWalk.observe("0");BagCatchWalk.tick(false);
  check(e.activeRouteToken()==manual);
  e.stop();
  SpinCooldownPreferences p=SpinCooldownController.preferences();
  p.continuousWalk=p.walkAll=true;
  BagCatchWalk.tick(false);
  check(e.routeSnapshot().points.length==3);
  long token=e.activeRouteToken();
  BagCatchWalk.observe("1");BagCatchWalk.tick(false);
  check(e.activeRouteToken()==token);
  for(int i=0;i<1000&&e.walking;i++)e.step(.25);
  check(!e.walking);
  SystemClock.now+=2000;
  BagCatchWalk.tick(false);
  check(e.walking&&e.activeRouteToken()!=token);
  p.walkAll=false;p.limits[5]=1;
  BagCatchWalk.tick(false);check(e.routeSnapshot().points.length==1);
  Control.on=false;BagCatchWalk.tick(false);check(!e.walking);
  Control.on=true;BagCatchWalk.tick(false);check(e.walking);
  BagCatchWalk.observe("0");p.continuousWalk=false;
  BagCatchWalk.tick(false);check(!e.walking);
 }
}""")
            subprocess.run([javac,'-d',tmp,src/'BagCatchWalk.java',src/'MotionEngine.java',
                            src/'AutoWalkPlanner.java',*folder.glob('*.java')],check=True)
            subprocess.run([java,'-cp',tmp,'dev.pgrazor.Test'],check=True)
