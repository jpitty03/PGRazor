"""Exercise the production account restart handoff across a paused/resumed activity gap."""
from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]
STUBS = {
    'android/content/Context.java': '''package android.content;
public class Context { public static final int MODE_PRIVATE=0;
public java.io.File getFilesDir(){return null;}
public SharedPreferences getSharedPreferences(String n,int m){return null;}
public Context getApplicationContext(){return this;}}''',
    'android/content/Intent.java': 'package android.content; public class Intent {}',
    'android/content/SharedPreferences.java': '''package android.content;
public interface SharedPreferences {Editor edit(); String getString(String k,String d); interface Editor {void apply(); boolean commit(); Editor putString(String k,String v); Editor remove(String k);}}''',
    'android/app/Application.java': 'package android.app; public class Application extends android.content.Context {}',
    'android/app/Activity.java': '''package android.app; public class Activity extends android.content.Context {
public boolean finishing,destroyed; public boolean isFinishing(){return finishing;}
public boolean isDestroyed(){return destroyed;}}''',
    'android/os/Looper.java': 'package android.os; public class Looper {public static Looper getMainLooper(){return null;}}',
    'android/os/Handler.java': '''package android.os; public class Handler {
public static final java.util.ArrayDeque<Runnable> queue=new java.util.ArrayDeque<>();
public Handler(Looper l){} public boolean post(Runnable r){queue.add(r);return true;}
public boolean postDelayed(Runnable r,long ms){if(ms!=250&&ms!=20000)throw new AssertionError(ms);queue.add(r);return true;}
public static void next(){queue.remove().run();}}''',
    'android/os/StrictMode.java': '''package android.os; public class StrictMode {
public static class ThreadPolicy{} public static ThreadPolicy allowThreadDiskWrites(){return null;}
public static void setThreadPolicy(ThreadPolicy p){}}''',
    'dev/pgrazor/Control.java': '''package dev.pgrazor; public class Control {
static android.app.Activity activity; static java.util.List<String> events=new java.util.ArrayList<>();
static android.app.Activity accountActivity(){return activity;}
static void event(String k,String d){events.add(k+":"+d);}
static void retargetSettings(java.io.File f){}
static void retargetState(java.io.File f){}
static void flushAccountWrites() throws java.io.IOException{}
static Runnable endLoop;
static void quiesceAccounts() throws java.io.IOException{if(endLoop!=null)endLoop.run();}}''',
    'dev/pgrazor/AccountProfileStore.java': '''package dev.pgrazor; class AccountProfileStore {
static class Profile {String id="default",label="Default";}
AccountProfileStore(java.io.File f){} Profile selected(){return new Profile();}
void cancelPending() throws java.io.IOException{} String pendingId(){return "";}
java.util.List<Profile> list(){return java.util.Collections.emptyList();}
Profile get(String id){return new Profile();} Profile observeIdentity(String id,String trainer){return new Profile();}
void rename(String id,String name){} void selectVerified(String id){} void activatePending(){}
static final int MAX_LEVEL=100; void setLevel(String id,int level){} void reorder(java.util.List<String> ids){}
static class ProfileLimitException extends java.io.IOException {}
void prepareSwitch(String id){} Profile add(String name) throws ProfileLimitException{return new Profile();}
java.io.File dataFile(String id,String name) throws java.io.IOException{return null;}
String preferenceName(String id,String scope){return scope;}
static final String DEFAULT_ID="default";boolean globalSettings(){return false;}boolean globalLocation(){return false;}String mainId(){return DEFAULT_ID;}
String settingsOwner(String id){return id;}String locationOwner(String id){return id;}void setGlobalSettings(boolean on,boolean loc,String main){}}''',
    'dev/pgrazor/AccountSessions.java': '''package dev.pgrazor; class AccountSessions {
static void deleteProfile(android.content.Context c,AccountProfileStore s,String id){}
static String appliedTarget(){return "";} static void clearApplied(){} static void discardWrong(String id,String label){}
static String takeNotice(){return "";} static void toast(android.app.Activity a,String t){}}''',
    'dev/pgrazor/PtcImport.java': 'package dev.pgrazor; class PtcImport {static void startup(android.app.Application a,AccountProfileStore s){} static boolean imported(String id){return false;} static boolean leavable(AccountProfileStore s,String id){return false;} static void forgetDeleted(String id){}}',
    'dev/pgrazor/AccountRestartActivity.java': '''package dev.pgrazor; class AccountRestartActivity {
static int launches; static boolean result=true,lastSwitch;
static boolean launch(android.app.Activity a,boolean s){launches++;lastSwitch=s;return result;}}''',
    'dev/pgrazor/RestartLifecycleTest.java': '''package dev.pgrazor;
import android.os.Handler; import android.app.Activity; import java.lang.reflect.*;
public class RestartLifecycleTest {
static void require(boolean ok){if(!ok)throw new AssertionError();}
static void field(String name,boolean value)throws Exception{Field f=AccountProfiles.class.getDeclaredField(name);f.setAccessible(true);f.set(null,value);}
static void restart(boolean session)throws Exception{Method m=AccountProfiles.class.getDeclaredMethod("restart",boolean.class);m.setAccessible(true);m.invoke(null,session);}
static void reset()throws Exception{field("initialized",true);field("verified",false);field("switching",true);field("restarting",false);Handler.queue.clear();Control.activity=null;Control.events.clear();AccountRestartActivity.launches=0;AccountRestartActivity.result=true;}
static class Prefs extends android.content.Context implements android.content.SharedPreferences, android.content.SharedPreferences.Editor {
    String queued="",memory="",disk=""; boolean fail;
    public Prefs getSharedPreferences(String n,int mode){return this;}
    public Prefs edit(){return this;}
    public String getString(String key,String fallback){return memory;}
    public Prefs putString(String key,String value){require("default".equals(key));queued=value;return this;}
    public Prefs remove(String key){queued="";return this;}
    public void apply(){memory=queued;}
    public boolean commit(){if(fail)return false;disk=memory;return true;}
}
static void checkHistory()throws Exception{
    Method flush=AccountProfiles.class.getDeclaredMethod("flush");flush.setAccessible(true);
    flush.invoke(null);
    long now=System.currentTimeMillis();
    Prefs routes=new Prefs();RoutePerformanceStore.prepare(routes);
    require(RoutePerformanceStore.record(RoutePerformance.make(now-60000,now,true,1,RoutePerformance.MODE_ROUTE,null)));
    require(routes.disk.isEmpty());flush.invoke(null);
    require(!routes.disk.isEmpty()&&routes.disk.equals(routes.memory));
    routes.fail=true;
    try{flush.invoke(null);throw new AssertionError("restart after failed history write");}
    catch(InvocationTargetException e){require(e.getCause() instanceof java.io.IOException);}
    routes.fail=false;
}
public static void main(String[] args)throws Exception{
checkHistory();
reset();restart(true);require(!AccountProfiles.allowed()&&AccountRestartActivity.launches==0&&Handler.queue.size()==1);
restart(false);require(Handler.queue.size()==1); // duplicate request cannot replace session intent
Control.activity=new Activity();Handler.next();require(AccountRestartActivity.launches==1&&AccountRestartActivity.lastSwitch&&Handler.queue.isEmpty());
require(!AccountProfiles.allowed()); // only the fresh process may verify the new namespace
reset();restart(false);for(int i=0;i<20;i++)Handler.next();
require(Handler.queue.isEmpty()&&AccountRestartActivity.launches==0&&AccountProfiles.status().contains("Close and reopen"));
require(!AccountProfiles.allowed()&&Control.events.size()==2); // bounded retry/logging
reset();Control.activity=new Activity();Control.activity.destroyed=true;restart(false);
require(AccountRestartActivity.launches==0);Control.activity=new Activity();Handler.next();require(AccountRestartActivity.launches==1);
reset();Control.activity=new Activity();AccountRestartActivity.result=false;restart(false);
require(AccountRestartActivity.launches==1&&Handler.queue.isEmpty()&&!AccountProfiles.allowed()&&AccountProfiles.status().contains("Close and reopen"));
reset();Control.activity=new Activity();restart(false);require(AccountRestartActivity.launches==1&&!AccountRestartActivity.lastSwitch&&Handler.queue.isEmpty());
reset();restart(true);Field generation=AccountProfiles.class.getDeclaredField("generation");generation.setAccessible(true);generation.setLong(null,generation.getLong(null)+1);
Control.activity=new Activity();Handler.next();require(AccountRestartActivity.launches==0&&Handler.queue.isEmpty()&&!AccountProfiles.allowed());
reset();restart(false);generation.setLong(null,generation.getLong(null)+1);restart(true);require(Handler.queue.size()==2);
Handler.next();Field restarting=AccountProfiles.class.getDeclaredField("restarting");restarting.setAccessible(true);require(restarting.getBoolean(null));
Control.activity=new Activity();Handler.next();require(AccountRestartActivity.launches==1&&AccountRestartActivity.lastSwitch&&Handler.queue.isEmpty());
// Account switching could not start this session: gameplay runs on the startup profile, but never mid-switch or mid-restart.
reset();field("switching",false);field("supportKnown",false);field("available",false);require(!AccountProfiles.allowed());
Method support=AccountProfiles.class.getDeclaredMethod("support",boolean.class);support.setAccessible(true);
support.invoke(null,false);require(AccountProfiles.allowed());
field("switching",true);require(!AccountProfiles.allowed());field("switching",false);
field("restarting",true);require(!AccountProfiles.allowed());field("restarting",false);
support.invoke(null,true);require(!AccountProfiles.allowed()); // supported: wait for the verified identity as before
field("verified",true);require(AccountProfiles.allowed());
Field store=AccountProfiles.class.getDeclaredField("store");store.setAccessible(true);store.set(null,new AccountProfileStore(null));
Prefs loop=new Prefs();AccountProfiles.trackPreferences(loop);
Control.endLoop=()->loop.putString("default","interrupted").apply();
AccountProfiles.setGlobalSettings(false,true,"main",()->{});
Field executor=AccountProfiles.class.getDeclaredField("io");executor.setAccessible(true);
java.util.concurrent.ExecutorService io=(java.util.concurrent.ExecutorService)executor.get(null);
io.shutdown();require(io.awaitTermination(5,java.util.concurrent.TimeUnit.SECONDS));
require("interrupted".equals(loop.disk));
System.out.println("PASS account restart lifecycle: resume gap, duplicate request, timeout, destroyed activity, unavailable helper, immediate handoff");
}}
''',
}


class AccountRestartLifecycleTests(unittest.TestCase):
    def test_restart_during_activity_transition(self):
        javac, java = java_tools()
        with tempfile.TemporaryDirectory(prefix='pgrazor-restart-lifecycle-') as directory:
            temp = Path(directory)
            sources = []
            for name, content in STUBS.items():
                path = temp / name
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content, encoding='utf-8')
                sources.append(path)
            sources += [ROOT / 'src/dev/pgrazor/AccountProfiles.java', ROOT / 'src/dev/pgrazor/AccountCommandState.java']
            sources += [ROOT / 'src/dev/pgrazor' / (name + '.java') for name in ['SessionStatsHistory', 'RoutePerformance', 'RoutePerformanceStore']]
            result = subprocess.run([str(javac), '-encoding', 'UTF-8', '-d', directory, *map(str, sources)], capture_output=True, text=True)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            result = subprocess.run([str(java), '-cp', directory, 'dev.pgrazor.RestartLifecycleTest'], capture_output=True, text=True, timeout=20)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertIn('PASS account restart lifecycle', result.stdout)
