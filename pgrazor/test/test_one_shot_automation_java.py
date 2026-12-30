"""Exercise actual one-shot lifecycle and MotionEngine with boundary-only shells.

Android notifications and JSONObject are deliberately narrow boundary shells;
these tests do not validate Android rendering or general JSON parsing.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]
STUBS = {
    "dev/pgrazor/AutoRaid.java": "package dev.pgrazor; public class AutoRaid {public static boolean active;public static boolean running(){return active;}}",
    "dev/pgrazor/AutoRocket.java": "package dev.pgrazor; public class AutoRocket {public static boolean active;public static boolean running(){return active;}}",
    "dev/pgrazor/AutoMax.java": "package dev.pgrazor; public class AutoMax {public static boolean active;public static boolean running(){return active;}}",
    "dev/pgrazor/AutoGym.java": "package dev.pgrazor; public class AutoGym {public static boolean active;public static boolean running(){return active;}}",
    "dev/pgrazor/AccountProfiles.java": 'package dev.pgrazor; class AccountProfiles {static String currentId(){return "test";}}',
    "dev/pgrazor/MultiAccount.java": """package dev.pgrazor; class MultiAccount {
        enum Kind { DAILIES }
        static boolean blocks(Kind kind){return false;}
        static boolean running(){return false;}
    }""",
    "dev/pgrazor/ShundoSniper.java": "package dev.pgrazor; class ShundoSniper {static boolean active(){return false;}}",
    "dev/pgrazor/GymAutomationPreferences.java": "package dev.pgrazor; class GymAutomationPreferences {static String normalizedTag(String tag){return tag;}}",
    "dev/pgrazor/StampRally.java": "package dev.pgrazor; public class StampRally {public static boolean running(){return false;}}",
    'android/os/SystemClock.java': 'package android.os; public class SystemClock {public static long now=1000; public static long elapsedRealtime(){return now;}}',
    'android/os/Looper.java': 'package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();}}',
    'android/os/Handler.java': 'package android.os; public class Handler {public Handler(Looper l){} public boolean post(Runnable r){r.run();return true;} public boolean postDelayed(Runnable r,long ms){r.run();return true;}}',
    'android/content/Context.java': 'package android.content; public class Context {public static final String VIBRATOR_SERVICE="vibrator"; public Object getSystemService(String s){return null;}}',
    'android/app/Activity.java': 'package android.app; public class Activity extends android.content.Context {public boolean isFinishing(){return false;}}',
    'android/widget/Toast.java': 'package android.widget; public class Toast {public static final int LENGTH_LONG=1; public static int count; public static Toast makeText(android.content.Context c,String t,int n){return new Toast();} public void show(){count++;}}',
    'android/media/AudioManager.java': 'package android.media; public class AudioManager {public static final int STREAM_NOTIFICATION=1;}',
    'android/media/ToneGenerator.java': 'package android.media; public class ToneGenerator {public static final int TONE_PROP_BEEP2=1;public ToneGenerator(int s,int v){} public void startTone(int n,int ms){} public void release(){}}',
    'android/os/Vibrator.java': 'package android.os; public class Vibrator {public boolean hasVibrator(){return false;} public void vibrate(long ms){}}',
    'org/json/JSONObject.java': r'''package org.json;
// Boundary shell: only flat JSON objects containing unescaped string pairs.
public class JSONObject {
 private final java.util.Map<String,String> values=new java.util.HashMap<>();
 private final String raw;
 public JSONObject(String text){
  if(!text.startsWith("{")||!text.endsWith("}"))throw new IllegalArgumentException("object");
  raw=text;
  java.util.regex.Matcher m=java.util.regex.Pattern.compile("\"([^\"]*)\"\\s*:\\s*\"([^\"]*)\"").matcher(text);
  while(m.find())values.put(m.group(1),m.group(2));
 }
 public long optLong(String key,long fallback){try{return Long.parseLong(values.get(key));}catch(Exception e){return fallback;}}
 public String getString(String key){return values.get(key);}
 public boolean has(String key){return values.containsKey(key);}
 public Object opt(String key){return values.get(key);}
 public int optInt(String key){return (int)optLong(key,0);}
 public double optDouble(String key,double fallback){try{return Double.parseDouble(values.get(key));}catch(Exception e){return fallback;}}
 public String optString(String key){return optString(key,"");}
 public boolean optBoolean(String key){return java.util.regex.Pattern.compile("\""+key+"\"\s*:\s*true").matcher(raw).find();}
 public String optString(String key,String fallback){return values.getOrDefault(key,fallback);}
}''',
    'dev/pgrazor/BatchEvolutionSettings.java': 'package dev.pgrazor; public class BatchEvolutionSettings {public static boolean active;public static boolean enabled(){return active;}}',
    'dev/pgrazor/Friends.java': 'package dev.pgrazor; public class Friends {public static boolean active;public static boolean running(){return active;}}',
    'dev/pgrazor/DefenderStore.java': """package dev.pgrazor;
class DefenderStore {
 static int commits,rows,placements;
 static class Scan {void accept(org.json.JSONObject data){rows++;}boolean commit(){commits++;return true;}}
 static Scan start(android.content.Context c){return new Scan();}
 static void placed(android.content.Context c,org.json.JSONObject data){placements++;}
}""",
    'dev/pgrazor/Trade.java': 'package dev.pgrazor; public class Trade {public static boolean active;public static boolean running(){return active;}}',
    'dev/pgrazor/GymAutomationSettings.java': 'package dev.pgrazor; public class GymAutomationSettings {public static boolean active;public static boolean running(){return active;}}',
    'dev/pgrazor/SmartCatchSettings.java': 'package dev.pgrazor; public class SmartCatchSettings {public static boolean active;public static boolean gymSpinActive(){return active;}}',
    'dev/pgrazor/Control.java': '''package dev.pgrazor;
public class Control {
 public static MotionEngine engine=new MotionEngine();
 public static boolean ready=true,gameRoute,planning,vgp=true;
 public static int saves,walks;
 public static boolean automationReady(){return ready;}
 public static boolean automationMapReady(){return ready&&mapShown;}
 public static boolean locationKnown(){return ready;}
 public static boolean motionAllowed(){return ready;}
 public static void setGameRoutesPlanning(boolean on){planning=on;}
 public static void startGameRoutes(int count){gameRoute=true;}
 public static void stopGameRoutes(){gameRoute=false;}
 public static String gameRoutesStatus(){return "";}
 public static boolean catchScreen,mapShown=true,covered;
 public static boolean catchScreenVisible(){return catchScreen;}
 public static boolean vgpMapVisible(){return mapShown;}
 public static boolean incenseMapReady(){return mapShown&&!covered;}
 public static boolean desiredEnabled(){return true;}
 public static final String NEEDS_SPOOFING="Turn on Location spoofing to use this.";
 public static boolean giftsAllowed(){return ready;}
 static String giftsDiagnostic(){return "";}
 public static void event(String kind,String detail){}
 public static boolean gameRoutesRunning(){return gameRoute;}
 public static boolean automationPlanning(){return planning;}
 public static double currentLatitude(){return engine.latitude;}
 public static double currentLongitude(){return engine.longitude;}
 public static void walkRoute(double[][] points){walks++;engine.walkRoute(points);}
 public static void saveState(){saves++;}
 public static int settingsSaves;
 public static void saveSettings(){settingsSaves++;}
 public static void setVgpEnabled(boolean value){vgp=value;}
 public static android.content.Context application(){return new android.content.Context();}
 public static boolean vgpEnabled(){return vgp;}
 public static boolean birdAuto;
 public static boolean incenseBirdAuto(){return birdAuto;}
 public static android.app.Activity accountActivity(){return new android.app.Activity();}
 public static boolean overlaysHidden(){return false;}
}''',
}


class OneShotAutomationJavaTests(unittest.TestCase):
    def test_lifecycle(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-one-shot-') as directory:
            work = Path(directory)
            sources = []
            for relative, text in STUBS.items():
                path = work / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(text, encoding='utf-8')
                sources.append(path)
            sources += [ROOT / 'src/dev/pgrazor/GiftBatchSettings.java', ROOT / 'test/GiftBatchSettingsTest.java', ROOT / 'src/dev/pgrazor/OneShotAutomation.java',
                        ROOT / 'src/dev/pgrazor/MotionEngine.java', ROOT / 'src/dev/pgrazor/EzDailies.java',
                        ROOT / 'src/dev/pgrazor/FreePassWalk.java', ROOT / 'src/dev/pgrazor/AutoWalkPlanner.java',
                        ROOT / 'src/dev/pgrazor/DailyProgress.java', ROOT / 'src/dev/pgrazor/TimeZoneLookup.java',
                        ROOT / 'src/dev/pgrazor/LocalTimeClock.java', ROOT / 'src/dev/pgrazor/CompassHeading.java',
                        ROOT / 'test/OneShotAutomationTest.java']
            compiled = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work),
                                       *map(str, sources)], capture_output=True, text=True, timeout=45)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            tested = subprocess.run([str(runtime), '-ea', '-cp', str(work),
                                     'dev.pgrazor.OneShotAutomationTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(tested.returncode, 0, tested.stdout + tested.stderr)
            self.assertIn('PASS OneShotAutomation:', tested.stdout)
            tested = subprocess.run([str(runtime), '-ea', '-cp', str(work), 'dev.pgrazor.GiftBatchSettingsTest'], capture_output=True, text=True, timeout=30)
            self.assertEqual(tested.returncode, 0, tested.stdout + tested.stderr)



if __name__ == '__main__':
    unittest.main()
