package dev.pgrazor;

import android.content.SharedPreferences;
import java.util.*;

class AccountProfileStore {
    static final int MAX_PROFILES = 500;
    static class Profile { String id; Profile(String id){this.id=id;} }
    List<Profile> list(){return Arrays.asList(new Profile("first"),new Profile("second"));}
}
class AccountProfiles {
    static boolean globalLocation(){return true;}
    static AccountProfileStore store(){return new AccountProfileStore();}
}
class AccountRestartActivity {
    static boolean launch(Object ignored,boolean switchAccount){throw new AssertionError("unexpected restart");}
}
class TrainerTeamUi {
    static int prompts;
    static void ask(TrainerTeam t) { prompts++; }
    static void close() {}
    static void notice(String message) {}
}
class AccountSwitcher {
    static String account="first",target="";
    static int switches;
    static final SharedPreferences store=new SharedPreferences();
    static SharedPreferences runStore(String name){return store;}
    static String current(){return account;}
    static String trainer(String id){return id;}
    static boolean usable(String id){return true;}
    static boolean ready(){return true;}
    static void cancel(String owner){target="";}
    static boolean pending(String owner){return !target.isEmpty();}
    static void tick(){}
    static boolean request(String owner,String id){switches++;target=id;return true;}
}
class OtherAutomation {
    static void start(Object ignored,boolean save){start(ignored);}
    static void start(Object ignored){throw new AssertionError("unexpected start");}
    static String status(){return "";}
    static void stop(){}
}
class AutoGymPreferences { int maxGyms; void read(Properties p){maxGyms=Integer.parseInt(p.getProperty("maxGyms","0"));} }
class AutoRocketPreferences extends AutoGymPreferences {}
class AutoMaxPreferences extends AutoGymPreferences {}
