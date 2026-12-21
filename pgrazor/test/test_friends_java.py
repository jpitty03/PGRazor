"""Exercise the Friends controller (queue, pacing, pool gating, results) with boundary-only shells.

Android, the pool client and JSON are narrow shells; native friend actions are covered by
native/friends_test.cpp and the server by the pgrazor-live tests.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]

AUTOMATIONS = ['EzDailies', 'AutoRaid', 'AutoRocket', 'AutoMax', 'AutoGym', 'StampRally', 'GiftBatchSettings', 'Trade']
STUBS = {
    'android/os/SystemClock.java': 'package android.os; public class SystemClock {public static long now=1000; public static long elapsedRealtime(){return now;}}',
    'android/content/SharedPreferences.java': r'''package android.content;
public interface SharedPreferences {
 boolean getBoolean(String k,boolean d); long getLong(String k,long d); String getString(String k,String d); Editor edit();
 interface Editor {Editor putBoolean(String k,boolean v); Editor putLong(String k,long v); Editor putString(String k,String v); void apply();}
}''',
    'android/content/Context.java': r'''package android.content;
public class Context {
 public static final int MODE_PRIVATE=0;
 public final java.util.Map<String,Object> saved=new java.util.HashMap<>();
 public SharedPreferences getSharedPreferences(String name,int mode){
  return new SharedPreferences(){
   public boolean getBoolean(String k,boolean d){Object v=saved.get(k);return v==null?d:(Boolean)v;}
   public long getLong(String k,long d){Object v=saved.get(k);return v==null?d:(Long)v;}
   public String getString(String k,String d){Object v=saved.get(k);return v==null?d:(String)v;}
   public Editor edit(){return new Editor(){
    public Editor putBoolean(String k,boolean v){saved.put(k,v);return this;}
    public Editor putLong(String k,long v){saved.put(k,v);return this;}
    public Editor putString(String k,String v){saved.put(k,v);return this;}
    public void apply(){}
   };}
  };
 }
}''',
    'android/app/Application.java': 'package android.app; public class Application extends android.content.Context {}',
    'org/json/JSONObject.java': r'''package org.json;
// Boundary shell: flat objects with string or number values.
public class JSONObject {
 private final java.util.Map<String,String> values=new java.util.HashMap<>();
 public JSONObject(String text){
  if(!text.startsWith("{")||!text.endsWith("}"))throw new IllegalArgumentException("object");
  java.util.regex.Matcher m=java.util.regex.Pattern.compile("\"([^\"]*)\"\\s*:\\s*(?:\"([^\"]*)\"|(-?\\d+))").matcher(text);
  while(m.find())values.put(m.group(1),m.group(2)!=null?m.group(2):m.group(3));
 }
 public long optLong(String key,long fallback){try{return Long.parseLong(values.get(key));}catch(Exception e){return fallback;}}
 public String optString(String key){return optString(key,"");}
 public String optString(String key,String fallback){return values.getOrDefault(key,fallback);}
}''',
    'org/json/JSONArray.java': r'''package org.json;
public class JSONArray {
 private final java.util.List<String> items=new java.util.ArrayList<>();
 public JSONArray(java.util.Collection<String> c){items.addAll(c);}
 public int length(){return items.size();}
 public String optString(int i){return i<items.size()?items.get(i):"";}
}''',
    'dev/pgrazor/Control.java': r'''package dev.pgrazor;
public class Control {
 public static android.app.Application app=new android.app.Application();
 public static boolean ready=true;
 static android.app.Application application(){return app;}
 public static boolean giftsAllowed(){return ready;}
 static String giftsDiagnostic(){return "";}
}''',
    'dev/pgrazor/SniperAccess.java': 'package dev.pgrazor; final class SniperAccess {static boolean signed; static boolean signedIn(android.content.Context c){return signed;}}',
    'dev/pgrazor/FriendPool.java': r'''package dev.pgrazor;
import java.util.*;
import java.util.function.*;
final class FriendPool {
 static final String SHARE_FIRST=new String("Share your friend code first.");
 static List<String> sharedCodes=new ArrayList<>(),unshared=new ArrayList<>(),full=new ArrayList<>(),batchCodes=new ArrayList<>();
 static List<String> lastExclude=new ArrayList<>();
 static boolean shareOk=true; static String batchError; static int batches;
 static void share(android.content.Context c,String code,Consumer<Boolean> done){sharedCodes.add(code);done.accept(shareOk);}
 static void unshare(android.content.Context c,List<String> codes,Consumer<Boolean> done){unshared.addAll(codes);done.accept(true);}
 static void batch(android.content.Context c,int count,List<String> exclude,BiConsumer<List<String>,String> done){batches++;lastExclude=new ArrayList<>(exclude);String e=batchError;batchError=null;done.accept(new ArrayList<>(batchCodes),e);}
 static void reportFull(android.content.Context c,String code){full.add(code);}
}''',
    'dev/pgrazor/OneShotAutomation.java': 'package dev.pgrazor; public class OneShotAutomation {public static boolean active; public static boolean enabled(){return active;}}',
    'dev/pgrazor/BatchEvolutionSettings.java': 'package dev.pgrazor; public class BatchEvolutionSettings {public static boolean active; public static boolean enabled(){return active;}}',
    'dev/pgrazor/BatchShowcaseSettings.java': 'package dev.pgrazor; public class BatchShowcaseSettings {public static boolean active; public static boolean enabled(){return active;}}',
}
for name in AUTOMATIONS:
    STUBS['dev/pgrazor/%s.java' % name] = 'package dev.pgrazor; public class %s {public static boolean active; public static boolean running(){return active;}}' % name


class FriendsJavaTests(unittest.TestCase):
    def test_friends_controller(self):
        compiler, runtime = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-friends-') as directory:
            work = Path(directory)
            sources = []
            for relative, text in STUBS.items():
                path = work / relative
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(text, encoding='utf-8')
                sources.append(path)
            sources += [ROOT / 'src/dev/pgrazor/Friends.java', ROOT / 'test/FriendsTest.java']
            compiled = subprocess.run([str(compiler), '-encoding', 'UTF-8', '-d', str(work), *map(str, sources)],
                                      capture_output=True, text=True, timeout=45)
            self.assertEqual(compiled.returncode, 0, compiled.stdout + compiled.stderr)
            tested = subprocess.run([str(runtime), '-ea', '-cp', str(work), 'dev.pgrazor.FriendsTest'],
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(tested.returncode, 0, tested.stdout + tested.stderr)
            self.assertIn('PASS Friends:', tested.stdout)


if __name__ == '__main__':
    unittest.main()
