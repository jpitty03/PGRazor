package dev.pgrazor;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A process owns one immutable storage namespace. Switching always starts a new process. */
final class AccountProfiles {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ExecutorService io = Executors.newSingleThreadExecutor(r -> new Thread(r,"pgrazor-accounts"));
    private static AccountProfileStore store;
    private static final java.util.Set<SharedPreferences> openPreferences=java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<SharedPreferences,Boolean>());
    private static String startupId = "default";
    private static volatile boolean initialized, verified, available, switching, restarting, deleting;
    // Whether the game has reported account-switch support yet, and whether the "storage missing"
    // reason has already been logged this episode, so prerequisite diagnostics stay bounded.
    private static volatile boolean supportKnown, storageMissingNoted;
    private static volatile long generation;
    private static long restartGeneration = -1;
    private static volatile String message = "Waiting for game account";
    private static final AccountCommandState commands = new AccountCommandState();
    private static String observed = "";

    /**
     * Bounded account-lifecycle diagnostics. Routed through the shared event log so a user report
     * stuck on "Waiting for game account" shows which prerequisite is missing and which transition
     * or command last ran. Carries no account id, trainer name, label or secret, and swallows any
     * sink failure so a logging problem can never alter account handling. Kinds are kept few and
     * stable ("account-storage" / "account-support" / "account-state" / "account-command") so the
     * last line of each can be retained across log rotation.
     */
    private static void diag(String kind, String detail) { try { Control.event(kind, detail); } catch (Throwable ignored) {} }

    static synchronized void init(Application app) {
        if(initialized)return;
        initialized=true;
        // Startup must know the namespace before any feature reads its settings.
        StrictMode.ThreadPolicy policy=StrictMode.allowThreadDiskWrites();
        try {
            store=new AccountProfileStore(app.getFilesDir()); startupId=store.selected().id;
            SharedPreferences daily=preferences(app,DailyLimits.SCOPE);
            DailyLimits.store=new DailyLimits.Store(){
                public int limit(String key){return daily.getInt(key,0);}
                public long tally(String key){return daily.getLong(key+".used",0);}
                public void record(String key,long value){daily.edit().putLong(key+".used",value).apply();}
                public void setLimit(String key,int value){daily.edit().putInt(key,value).apply();}
            };
            // A switch still queued here was never applied by the restart step. Counts only: no id or label.
            boolean unapplied=!store.pendingId().isEmpty();
            store.cancelPending();
            // The PTC sign-in page fills in an imported login for this profile; its vault read stays off this thread.
            PtcImport.startup(app,store);
            diag("account-storage","opened profiles="+store.list().size()+" namespace="+("default".equals(startupId)?"default":"profile")+" unappliedSwitch="+unapplied);
        }
        catch(Exception error) { message="Account data could not be opened. Existing data has been kept."; diag("account-storage","unavailable; existing data kept"); }
        finally { StrictMode.setThreadPolicy(policy); }
    }
    // When account switching could not start this session there is no identity to wait for. Gameplay
    // features then run on the profile chosen at startup instead of staying off until a restart.
    static boolean allowed(){return !initialized || (supportKnown && !available && !switching && !restarting) || verified && !switching && !restarting;}
    static String command(){return commands.current();}
    static String[] commandSnapshot(){return commands.snapshot();}
    static String status(){return message;}
    static String currentId(){return startupId;}
    /** The signed-in account is known to be this session's profile. */
    static boolean verified(){return verified;}
    static boolean verifiedProfile(){return verified&&!switching&&!restarting&&!deleting;}
    static boolean matchesAutomationIdentity(String id){return verified&&!switching&&!restarting&&id!=null&&id.equals(observed);}
    static AccountProfileStore store(){return store;}
    static boolean canSwitch(){return store!=null&&available&&verified&&!switching&&!restarting&&!deleting;}
    static boolean canDelete(String id){return canSwitch()&&!startupId.equals(id)&&store.get(id)!=null;}
    static boolean canResetSignIn(){return store!=null&&available&&!verified&&!switching&&!restarting&&!deleting;}
    static void resetSignIn(){
        if(!canResetSignIn())return;
        switching=true;commands.issue("reset-login:"+java.util.UUID.randomUUID());message="Restoring sign-in choices...";
        final String request=commands.current();diag("account-command","issued "+AccountCommandState.kind(request));
        main.postDelayed(()->{if(request.equals(commands.current())&&!restarting){diag("account-command","timed out "+AccountCommandState.kind(request));logoutFailed();}},20000);
    }
    static void signInResetComplete(){main.post(()->{
        if(!commands.current().startsWith("reset-login:"))return;
        commands.clear();message="Reopening date-of-birth screen";diag("account-command","sign-in reset; reopening");
        io.execute(()->{try{flush();main.post(AccountProfiles::restart);}catch(IOException error){main.post(()->fail("Close and reopen the game to finish resetting sign-in."));}});
    });}
    /** The PGRazor settings file: the main account's while global settings are on. */
    static final String SETTINGS_FILE="pgrazor-settings-v1.properties";
    /** The PGRazor location file: the main account's while sync location is on. */
    static final String LOCATION_FILE="pgrazor-location-state-v1.txt";
    /** The saved GPX routes folder: the main account's while global settings are on. */
    static final String GPX_FOLDER="pgrazor-gpx-routes-v1";
    /** This account's own copy of a file, whoever file() gives it to. */
    static File ownFile(Context context,String name){
        if(store==null)return new File(context.getFilesDir(),name);
        try{return store.dataFile(startupId,name);}
        catch(IOException error){throw new IllegalStateException("Cannot open account storage",error);}
    }
    static File file(Context context,String name){
        if(store==null)return new File(context.getFilesDir(),name);
        try{
            String owner=SETTINGS_FILE.equals(name)||GPX_FOLDER.equals(name)?store.settingsOwner(startupId)
                :LOCATION_FILE.equals(name)?store.locationOwner(startupId)
                :startupId;
            return store.dataFile(owner,name);
        }
        catch(IOException error){throw new IllegalStateException("Cannot open account storage",error);}
    }
    static boolean globalSettings(){return store!=null&&store.globalSettings();}
    static boolean globalLocation(){return store!=null&&store.globalLocation();}
    static String mainId(){return store==null?AccountProfileStore.DEFAULT_ID:store.mainId();}
    /** Whether turning global settings on/off or choosing main would change this session's settings file. */
    static boolean settingsOwnerChanges(boolean on,String mainProfile){
        if(store==null)return false;
        String now=store.settingsOwner(startupId),next=on?mainProfile:startupId;
        return !now.equals(next);
    }
    /** Whether turning sync location on/off or choosing main would change this session's location file. */
    static boolean locationOwnerChanges(boolean syncLocation,String mainProfile){
        if(store==null)return false;
        String now=store.locationOwner(startupId),next=syncLocation?mainProfile:startupId;
        return !now.equals(next);
    }
    /** Whether changing global settings/location or choosing main would change this session's files. */
    static boolean settingsChangeNeedsRestart(boolean on,boolean syncLocation,String mainProfile){
        return settingsOwnerChanges(on,mainProfile)||locationOwnerChanges(syncLocation,mainProfile);
    }
    /**
     * Saves the global-settings and sync-location choices (on/off and the main account). When either
     * changes which settings or location file this session uses, current state is flushed to the old
     * file and the game restarts so the right ones load; each account's own files are never overwritten.
     */
    static void setGlobalSettings(boolean on,boolean syncLocation,String mainProfile,Runnable saved){
        if(store==null||!canSwitch())return;
        final boolean restartNeeded=settingsChangeNeedsRestart(on,syncLocation,mainProfile);
        if(restartNeeded)switching=true;
        io.execute(()->{
            try{
                if(restartNeeded)flush();
                store.setGlobalSettings(on,syncLocation,mainProfile);
                diag("account-settings",(on?"global settings on":"global settings off")
                    +(syncLocation?"; sync location on":"; sync location off")
                    +(restartNeeded?"; restarting to load them":""));
                main.post(()->{switching=false;saved.run();if(restartNeeded){message="Restarting to load settings...";restart();}});
            }catch(Exception error){main.post(()->{switching=false;message="Could not save the global settings choice";diag("account-settings","save failed");});}
        });
    }
    /** Favorites follow the settings: the main account's list while global settings are on. */
    static final String FAVORITES_SCOPE="pgrazor-saved-places-v1";
    static SharedPreferences preferences(Context context,String scope){
        SharedPreferences prefs=context.getSharedPreferences(store==null?scope
            :store.preferenceName(FAVORITES_SCOPE.equals(scope)?store.settingsOwner(startupId):startupId,scope),Context.MODE_PRIVATE);
        openPreferences.add(prefs);return prefs;
    }
    private static void flush() throws IOException {
        Control.flushAccountWrites();
        for(SharedPreferences prefs:openPreferences)if(!prefs.edit().commit())throw new IOException("Preferences save did not finish");
    }
    static void support(boolean value){
        boolean changed=!supportKnown||available!=value;supportKnown=true;
        available=value;if(!value)message="Account switching could not start this session. Restart the game to try again; other features are not affected.";
        if(changed)diag("account-support",value?"switching supported":"switching unavailable this session; other features continue on the startup profile");
    }
    static void identity(String id,String trainer) {
        if(id==null||id.isEmpty()||id.length()>256||trainer==null||trainer.isEmpty()||trainer.length()>128)return;
        main.post(()->{
            if(store==null){if(!storageMissingNoted){storageMissingNoted=true;diag("account-storage","identity ignored: storage unavailable");}return;}
            if(switching||restarting||deleting||id.equals(observed))return;
            storageMissingNoted=false;
            verified=false; observed=id;
            final long epoch=generation;
            io.execute(()->{
                try {
                    final int known=store.list().size();
                    AccountProfileStore.Profile found=store.observeIdentity(id,trainer);
                    // A profile created here starts with default settings; a matched one keeps its own.
                    final boolean created=store.list().size()>known;
                    if(found.label.equals("Default")||found.label.equals("New account")){
                        store.rename(found.id,trainer);found=store.get(found.id);
                    }
                    final AccountProfileStore.Profile actual=found;
                    main.post(()->{
                        if(epoch!=generation)return;
                        if(actual.id.equals(startupId)){verified=true;message=actual.label;diag("account-state","active account verified");saveLevel();showNotice();io.execute(AccountSessions::clearApplied);return;}
                        switching=true;message="Restoring " + actual.label;diag("account-state",created?"new account profile created; restarting with default settings":"restoring a saved account");
                        // Switched into startupId with its saved sign-in, yet the game signed in as another
                        // account: that saved sign-in is not startupId's. Drop it, so the next switch asks to sign in
                        // instead of landing on the other account every time.
                        final String wrong=AccountSessions.appliedTarget().equals(startupId)?startupId:"";
                        try{Control.quiesceAccounts();}catch(IOException error){fail("Could not save outgoing location. Reopen the game.");return;}
                        io.execute(()->{
                            try{
                                if(!wrong.isEmpty())discardWrongSession(wrong);
                                flush();store.selectVerified(actual.id);main.post(AccountProfiles::restart);
                            }
                            catch(Exception error){main.post(()->fail("Could not restore account. Reopen the game."));}
                        });
                    });
                }catch(Exception error){main.post(()->{observed="";verified=false;message="Could not save this account. Automation is paused.";diag("account-state","identity save failed; automation paused");});}
            });
        });
    }
    private static void discardWrongSession(String id){
        try{
            AccountProfileStore.Profile p=store.get(id);
            AccountSessions.discardWrong(id,p==null?"That account":p.label);
            diag("account-state","saved sign-in belonged to another account; cleared");
        }catch(Exception error){diag("account-state","could not clear a wrong saved sign-in");}
    }
    /** Shows, once, why the last switch landed on another account. */
    private static void showNotice(){
        String text=AccountSessions.takeNotice();if(text.isEmpty())return;
        message=text;AccountSessions.toast(Control.accountActivity(),text);
    }
    private static int seenLevel;  // main thread
    /** The trainer level the game reports; saved for the signed-in account once it is verified. */
    static void level(int value){
        if(value<1||value>AccountProfileStore.MAX_LEVEL)return;
        main.post(()->{seenLevel=value;saveLevel();});
    }
    private static void saveLevel(){
        final int value=seenLevel;final String id=startupId;
        if(store==null||value<1||!verified||switching||restarting||deleting)return;
        io.execute(()->{try{store.setLevel(id,value);}catch(Exception error){diag("account-state","level save failed");}});
    }
    /** Saves the order the accounts are listed in. */
    static void reorder(java.util.List<String> ids){
        if(store==null)return;
        io.execute(()->{try{store.reorder(ids);}catch(Exception error){main.post(()->diag("account-command","reorder failed"));}});
    }
    static void sessionEnded(){
        verified=false;generation++;
        main.post(()->{observed="";try{Control.quiesceAccounts();}catch(IOException ignored){}message="Signed out; choose Google or PTC to continue";diag("account-state","session ended; sign-in required");});
    }
    static void logoutComplete(){
        main.post(()->{
            if(store==null||restarting||!switching)return;
            try{Control.quiesceAccounts();}catch(IOException error){logoutFailed();return;}
            io.execute(()->{
                try{
                    if(store.pendingId().isEmpty()){logoutFailed();return;}
                    flush();store.activatePending();
                    main.post(()->{commands.clear();message="Opening sign-in";diag("account-command","logout complete; opening sign-in");restart();});
                }catch(Exception error){logoutFailed();}
            });
        });
    }
    static void sessionSaved(){main.post(()->{
        if(!switching||restarting||!commands.current().startsWith("save-session:"))return;
        commands.clear();message="Restoring saved session...";diag("account-command","saved session captured; restoring");
        io.execute(()->{try{flush();main.post(()->restart(true));}catch(IOException error){logoutFailed();}});
    });}
    static void switchTo(Activity activity,String id) {
        if(!canSwitch())return;
        switching=true;verified=false;generation++;diag("account-command","switch requested");
        try{Control.quiesceAccounts();}catch(IOException error){fail("Could not save outgoing location. Reopen the game.");return;}
        message="Saving account...";
        io.execute(()->{
            try{
                flush();store.prepareSwitch(id);
                main.post(()->{
                    commands.issue("save-session:"+java.util.UUID.randomUUID());message="Saving sign-in...";
                    final String request=commands.current();diag("account-command","issued "+AccountCommandState.kind(request));
                    main.postDelayed(()->{if(request.equals(commands.current())&&!restarting){diag("account-command","timed out "+AccountCommandState.kind(request));logoutFailed();}},20000);
                });
            }catch(Exception error){logoutFailed();}
        });
    }
    /**
     * Leaves an imported PTC profile that never became verified (a new account with no trainer yet, or a
     * sign-in that did not finish) for another profile. Its sign-in is saved by the restart step when
     * there is one. Main thread.
     */
    static void leaveUnverified(String id){
        if(store==null||!available||verified||switching||restarting||deleting||id==null||id.equals(startupId)||store.get(id)==null)return;
        // Only a profile that has never been tied to a trainer: a verified one's saved sign-in is never replaced this way.
        if(!PtcImport.leavable(store,startupId))return;
        switching=true;generation++;message="Switching account...";diag("account-command","leaving an unverified imported account");
        try{Control.quiesceAccounts();}catch(IOException ignored){}
        io.execute(()->{
            try{flush();store.prepareSwitch(id);main.post(()->restart(true));}
            catch(Exception error){main.post(()->{switching=false;diag("account-command","could not leave the imported account");});}
        });
    }
    /** Restarts the game on the same, not yet signed-in, imported profile (to try its sign-in another way). Main thread. */
    static void restartSignIn(){
        if(store==null||!available||verified||switching||restarting||deleting||!PtcImport.imported(startupId))return;
        diag("account-command","restarting to retry an imported account's sign-in");restart();
    }
    static void logoutFailed(){main.post(()->{
        commands.clear(); observed="";
        io.execute(()->{
            try{if(store!=null)store.cancelPending();main.post(()->{
                switching=false;message="Sign-out did not finish. Return to the map to retry, or sign in if prompted.";diag("account-command","sign-out did not finish");
            });}catch(IOException error){main.post(()->fail("Could not cancel switching. Reopen the game."));}
        });
    });}
    static void add(Activity activity,String label){
        if(!canSwitch())return;
        io.execute(()->{
            try{AccountProfileStore.Profile profile=store.add(label);main.post(()->switchTo(activity,profile.id));}
            catch(Exception error){main.post(()->{message="Could not add account";diag("account-command","add account failed");});}
        });
    }
    static void rename(String id,String label,Runnable updated){io.execute(()->{
        try{store.rename(id,label);main.post(updated);}
        catch(Exception error){main.post(()->{message="Could not rename account";diag("account-command","rename account failed");});}
    });}
    /** Whether deleting this account removes the settings file this session is using (the main, with global settings on). */
    static boolean deleteTakesSettings(String id){return store!=null&&!startupId.equals(id)&&store.settingsOwner(startupId).equals(id);}
    /** Whether deleting this account removes the location file this session is using (the main, with sync location on). */
    static boolean deleteTakesLocation(String id){return store!=null&&!startupId.equals(id)&&store.locationOwner(startupId).equals(id);}
    static void delete(Activity activity,String id,Runnable removed){
        if(!canDelete(id))return;
        deleting=true;message="Deleting saved account...";
        Context context=activity.getApplicationContext();
        final boolean takeSettings=deleteTakesSettings(id),takeLocation=deleteTakesLocation(id);
        io.execute(()->{
            byte[] previousSettings=null,previousLocation=null;boolean movedSettings=false,movedLocation=false;
            String previousPlaces=null;boolean movedPlaces=false;SharedPreferences ownPlaces=null;
            try{
                // The current account becomes main (store.remove), so it keeps the shared settings/location in use now.
                if(takeSettings){
                    File own=store.dataFile(startupId,SETTINGS_FILE);
                    previousSettings=own.isFile()?java.nio.file.Files.readAllBytes(own.toPath()):null;
                    Control.retargetSettings(own);movedSettings=true;
                    // The shared Favorites are the deleted main's list: carry them over with the settings.
                    String shared=context.getSharedPreferences(store.preferenceName(id,FAVORITES_SCOPE),Context.MODE_PRIVATE).getString("places",null);
                    ownPlaces=context.getSharedPreferences(store.preferenceName(startupId,FAVORITES_SCOPE),Context.MODE_PRIVATE);
                    previousPlaces=ownPlaces.getString("places",null);
                    if(shared!=null){if(!ownPlaces.edit().putString("places",shared).commit())throw new IOException("Favorites save did not finish");movedPlaces=true;}
                }
                if(takeLocation){
                    File own=store.dataFile(startupId,LOCATION_FILE);
                    previousLocation=own.isFile()?java.nio.file.Files.readAllBytes(own.toPath()):null;
                    Control.retargetState(own);movedLocation=true;
                }
                // The login goes first: a failed delete then leaves a profile without one, never a login without a profile.
                PtcImport.forgetDeleted(id);
                AccountSessions.deleteProfile(context,store,id);
                final boolean kept=movedSettings||movedLocation;
                main.post(()->{deleting=false;message=store.selected().label;diag("account-command","account removed"+(kept?"; current account is main with shared data in use":""));removed.run();});
            }
            catch(Exception error){
                if(movedLocation)restoreLocation(id,previousLocation);
                if(movedSettings)restoreSettings(id,previousSettings);
                if(movedPlaces){SharedPreferences.Editor e=ownPlaces.edit();if(previousPlaces==null)e.remove("places");else e.putString("places",previousPlaces);e.commit();}
                main.post(()->{deleting=false;message="Could not finish deleting the account. Please retry.";diag("account-command","account delete failed");});
            }
        });
    }
    // A failed delete leaves the main account in place: point settings/location back at it and put back
    // this account's own files as they were.
    private static void restoreSettings(String mainProfile,byte[] previous){
        try{
            File own=store.dataFile(startupId,SETTINGS_FILE);
            Control.retargetSettings(store.dataFile(mainProfile,SETTINGS_FILE));
            restoreOwnedBytes(own,previous);
        }catch(Exception error){diag("account-settings","could not restore settings after a failed delete");}
    }
    private static void restoreLocation(String mainProfile,byte[] previous){
        try{
            File own=store.dataFile(startupId,LOCATION_FILE);
            Control.retargetState(store.dataFile(mainProfile,LOCATION_FILE));
            restoreOwnedBytes(own,previous);
        }catch(Exception error){diag("account-settings","could not restore location after a failed delete");}
    }
    private static void restoreOwnedBytes(File own,byte[] previous) throws IOException {
        java.nio.file.Path path=own.toPath();
        if(previous==null){java.nio.file.Files.deleteIfExists(path);return;}
        java.nio.file.Path temp=path.resolveSibling(own.getName()+".restore");
        java.nio.file.Files.write(temp,previous);
        java.nio.file.Files.move(temp,path,java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE);
    }
    private static void fail(String value){verified=false;message=value;diag("account-state","blocked: "+value);}
    private static void restart() {
        restart(false);
    }
    private static void restart(boolean switchSession) {
        if(restarting&&restartGeneration==generation)return;
        restartGeneration=generation;
        restarting=true;
        restartWhenResumed(switchSession,0,generation);
    }
    // Identity can arrive between the sign-in activity pausing and the game resuming.
    // Keep the account gate closed, but let that short lifecycle gap finish before handing off.
    private static void restartWhenResumed(boolean switchSession,int attempt,long epoch) {
        if(epoch!=generation){
            if(restartGeneration==epoch)restarting=false;
            diag("account-command","deferred restart cancelled: account session changed");return;
        }
        Activity activity=Control.accountActivity();
        if(activity==null||activity.isFinishing()||activity.isDestroyed()){
            if(attempt<20){
                if(attempt==0)diag("account-command","restart deferred: waiting for foreground activity");
                main.postDelayed(()->restartWhenResumed(switchSession,attempt+1,epoch),250);
                return;
            }
            restarting=false;
            fail("Account saved. Close and reopen the game to finish switching.");return;
        }
        diag("account-command","restarting app to apply account change");
        if(!AccountRestartActivity.launch(activity,switchSession)){
            restarting=false;fail("Account saved. Close and reopen the game to finish switching.");
        }
    }
}
