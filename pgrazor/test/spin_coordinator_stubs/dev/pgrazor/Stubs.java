package dev.pgrazor;
// Narrow boundary shells: no native/game actions. The real coordinator owns all scheduling decisions.
import android.app.Application;
class MotionEngine {
 boolean walking; double latitude,longitude; long generation=1;
 long routeGeneration(){return generation;} long activeRouteToken(){return walking?generation:0;}
 double metersPerSecond(){return 1;} boolean stopRoute(long token){if(token!=generation)return false;stop();return true;}
 void stop(){walking=false;generation++;}
 RouteSnapshot routeSnapshot(){return new RouteSnapshot();}
 static class RouteSnapshot { double[][] points={{1,1}}; int visited; boolean looping; }
}
class Control {
 static MotionEngine engine=new MotionEngine();
 static boolean spinArmed(){return true;} static boolean foregroundActive(){return true;} static boolean automationReady(){return true;}
 static boolean desiredEnabled(){return true;} static boolean autopilotOn(){return false;} static boolean automationPlanning(){return routePlanning;}
 static boolean routesFresh,routesRunning,routePlanning; static int routeStarts,routeRequests; static String routeStatus="";
 static boolean gameRoutesReady(){return true;} static boolean gameRoutesRunning(){return routesRunning;}
 static String gameRoutesSnapshot(){return "cached Route list";} static boolean gameRoutesSnapshotFresh(){return routesFresh;}
 static String gameRoutesStatus(){return routeStatus;}
 static void startGameRoutes(int n){routeStarts++;routesRunning=routesFresh;routeStatus=routesFresh?"Walking the route":"Waiting for a fresh Route list.";}
 static void stopGameRoutes(){routesRunning=false;routeStatus="Stopped";}
 static void setGameRoutesPlanning(boolean b){if(b&&!routePlanning)routeRequests++;routePlanning=b;}
 static void setVgpEnabled(boolean b){} static int actionStops; static void stopAction(){actionStops++;SpinCooldownCoordinator.reset();} static int vgpOptionsSetting(){return 3;}
 static final java.util.ArrayList<String> events=new java.util.ArrayList<>();
 static String vgpStatus(){return "";} static void event(String a,String b){events.add(a+": "+b);} static Application application(){return null;}
 static void leaseMapPoi(){} static String mapPoiSnapshot(){return "points";}
 static void startAutoWalk(double[][] p,boolean l){engine.walking=true;engine.generation++;}
 static void walkRoute(double[][] p,boolean l){startAutoWalk(p,l);}
}
class SpinCooldownController {
 static SpinCooldownPreferences p=new SpinCooldownPreferences(); static boolean cooling; static boolean managing(){return p.mode>=0;}
 static SpinCooldownPreferences preferences(){return p;} static boolean tick(boolean a){return cooling;}
 static boolean isCoolingDown(){return cooling;} static boolean isSpinHeld(){return cooling;}
 static String formatTime(long t){return "";}
}
class DailyLimits { static int capped; static int blocked(int m){return m&capped;} }
class Cooldown { static long remaining(){return 0;} }
class SessionStats { static double[] snapshotLatest(){return new double[7];} }
class MapWalkDetour { static boolean canResume(){return false;} }
class BagCatchWalk {
 static boolean low(){return false;} static boolean full(){return false;} static boolean stalled(){return false;}
 static boolean ownsWalk(){return false;} static void rebind(long a,long b){} static int stops; static void stopOwned(){stops++;}
}
class AutoGymPreferences { boolean walk,deploy,feed; int maxGyms; }
class AutoGym {
 static boolean maintenance,running;
 static boolean maintenanceActive(){return maintenance;} static boolean running(){return running;}
 static boolean tryMaintain(int target,long now){return false;} static DefenderGoal.CoinState coinState(long now){return DefenderGoal.CoinState.BELOW_CAP;}
 static AutoGymPreferences preferences(){return new AutoGymPreferences();} static void start(AutoGymPreferences p,boolean b){}
 static String status(){return "";} static boolean unitDone(){return false;} static int placedThisRun(){return 0;} static void stop(){running=false;maintenance=false;}
}
class AutoRaidPreferences { int maxRaids; }
class AutoRocketPreferences { int maxBattles; }
class AutoMaxPreferences { int maxBattles; }
class AutoRaid { static boolean running(){return false;} static void stop(){} static boolean unitDone(){return false;} static String status(){return "";} static AutoRaidPreferences preferences(){return new AutoRaidPreferences();} static void start(AutoRaidPreferences p,boolean b,int t){} }
class AutoRocket { static boolean running(){return false;} static void stop(){} static boolean unitDone(){return false;} static String status(){return "";} static AutoRocketPreferences preferences(){return new AutoRocketPreferences();} static void start(AutoRocketPreferences p,boolean b){} }
class AutoMax { static boolean running(){return false;} static void stop(){} static boolean unitDone(){return false;} static String status(){return "";} static AutoMaxPreferences preferences(){return new AutoMaxPreferences();} static void start(AutoMaxPreferences p,boolean b){} }
class GiftBatchSettings { static boolean running(){return false;} static void stop(){} static String status(){return "";} static boolean fullBagDefault(){return false;} static boolean pinPostcardsDefault(){return false;} static void start(boolean x,boolean y){} }
class EzDailies { static boolean running(){return false;} } class Friends { static boolean running(){return false;} } class Trade { static boolean running(){return false;} }
class StampRally { static boolean running(){return false;} } class GymAutomationSettings { static boolean running(){return false;} }
class BatchEvolutionSettings { static boolean enabled(){return false;} } class OneShotAutomation { static boolean enabled(){return false;} }
class ShundoSniper { static boolean active(){return false;} } class MultiAccount { static boolean running(){return false;} }
class BattleFeed { static String gymProgress(int a,int b,int c,boolean d){return "";} }
class AutoWalkDialog { static double[][] parse(String s,boolean b){return new double[][]{{1,1}};} }
class AutoWalkPlanner { static final int MAX_STOPS=100; static Plan plan(double a,double b,double[][] p,int c){return new Plan();} static class Plan { double[][] route={{1,1}}; boolean empty(){return false;} } }
class GpxRoute { double[][] points(){return new double[0][];} } class GpxStore { GpxStore(Application a){} GpxRoute load(String s){return new GpxRoute();} }
