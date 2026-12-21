package dev.pgrazor;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;

/** Private-process coordinator: no game session is swapped while Unity is alive. */
final class AccountSessions {
    static boolean recover(Context context) throws IOException {return run(context,0);}
    static void switchPending(Context context) throws IOException {run(context,1);}
    static void switchPending(Context context,String expectedTarget) throws IOException {
        if(expectedTarget==null||expectedTarget.isEmpty())throw new IOException("Account switch target is missing");
        run(context,1,expectedTarget);
    }
    static void cancelSwitch(Context context) throws IOException {run(context,2);}
    static void deleteProfile(Context context,AccountProfileStore profiles,String id)throws IOException{
        File lockFile=new File(context.getNoBackupFilesDir(),"pgrazor-account-switch.lock");
        try(RandomAccessFile lock=new RandomAccessFile(lockFile,"rw");FileLock held=acquire(lock)){
            profiles.requireRemovable(id);
            if(new File(context.getNoBackupFilesDir(),"pgrazor-account-sessions-v1/switch-journal.bin").exists())throw new IOException("Finish switching before deleting an account");
            new AccountSessionVault(context).delete(id);
            AccountProfileData.delete(profiles,context.getFilesDir(),new File(context.getApplicationInfo().dataDir,"shared_prefs"),id);
            profiles.remove(id);
        }
    }
    private static boolean run(Context context,int action) throws IOException {return run(context,action,null);}
    private static boolean run(Context context,int action,String expectedTarget) throws IOException {
        File lockFile=new File(context.getNoBackupFilesDir(),"pgrazor-account-switch.lock");
        try(RandomAccessFile lock=new RandomAccessFile(lockFile,"rw");FileLock held=acquire(lock)){
            boolean journal=new File(context.getNoBackupFilesDir(),"pgrazor-account-sessions-v1/switch-journal.bin").exists();
            // Patched APK: a restart with no journal has nothing to finish. PGRazor Root has no
            // separate restart process, so a switch recorded before the cold restart is applied here,
            // in this fresh pre-Unity process, exactly where the restart helper would have applied it.
            if(action==0&&!journal&&!PgAssets.rooted())return true;
            if(action==0&&!journal&&new AccountProfileStore(context.getFilesDir()).pendingId().isEmpty())return true;
            AccountSessionVault vault=new AccountSessionVault(context);
            AccountSessionTransaction transaction=new AccountSessionTransaction(context.getFilesDir(),new File(context.getApplicationInfo().dataDir,"shared_prefs"),context.getPackageName(),new AccountSessionTransaction.Vault(){
                public byte[] read(String id)throws IOException{return vault.read(id);}
                public void save(String id,byte[] bytes)throws IOException{vault.save(id,bytes);}
                public void delete(String id)throws IOException{vault.delete(id);}
            });
            // Remember whose saved sign-in this switch applies, so the game's first identity check can tell
            // whether it really is that account's (see AccountProfiles).
            String target=action==2?"":new AccountProfileStore(context.getFilesDir()).pendingId();
            if(action!=2&&!target.isEmpty()){
                java.nio.file.Files.deleteIfExists(appliedFile(context).toPath());
                try{if(vault.read(target)==null)target="";}catch(IOException unreadable){target="";}
            }
            // An imported PTC account may be left before it was ever verified (see PtcImport).
            boolean importing=false;
            try{importing=PtcLogins.holds(vault.read(AccountSessionVault.PTC_ID),new AccountProfileStore(context.getFilesDir()).selected().id);}catch(Exception unreadable){}
            if(action==1){transaction.switchPending(importing,expectedTarget);markApplied(context,target);}else if(action==2)transaction.cancel();else {
                try{
                    // A leftover journal is a crash mid-swap to replay. Without one on PGRazor Root,
                    // switchPending() applies a pending switch (and is a no-op when none is queued).
                    if(journal)transaction.recover();else transaction.switchPending(importing);
                    markApplied(context,target);
                }
                catch(IOException damagedJournal){
                    if(!journal&&!new File(context.getNoBackupFilesDir(),"pgrazor-account-sessions-v1/switch-journal.bin").exists())throw damagedJournal;
                    // Keep saved profiles and encrypted evidence. A fresh login is safer
                    // than launching with a partially applied session or a crash loop.
                    transaction.resetForSignIn();vault.quarantineJournal();return false;
                }
            }
            return true;
        }
    }
    /**
     * The profile whose saved sign-in the last switch put in place, until the game confirms who signed in.
     * If the game then signs in as a different account, that saved sign-in is not this profile's.
     */
    private static File appliedFile(Context context){return new File(context.getNoBackupFilesDir(),"pgrazor-account-sessions-v1/applied-target");}
    private static void markApplied(Context context,String target){
        if(target==null||target.isEmpty())return;
        try{if(!new AccountProfileStore(context.getFilesDir()).selected().id.equals(target))return;
            AccountSessionTransaction.atomic(appliedFile(context),target.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
        catch(IOException ignored){}
    }
    static String appliedTarget(){
        try{File f=appliedFile(Control.application());return f.isFile()?new String(java.nio.file.Files.readAllBytes(f.toPath()),java.nio.charset.StandardCharsets.UTF_8).trim():"";}
        catch(Exception error){return "";}
    }
    static void clearApplied(){try{java.nio.file.Files.deleteIfExists(appliedFile(Control.application()).toPath());}catch(Exception ignored){}}
    private static final String NOTICE_PREFS="pgrazor-account-notice",NOTICE_KEY="text";
    /**
     * Drops a profile's saved sign-in that turned out to be another account's, so the next switch to it asks
     * to sign in, and keeps a notice to show after the restart.
     */
    static void discardWrong(String id,String label) throws IOException {
        Context context=Control.application();
        File lockFile=new File(context.getNoBackupFilesDir(),"pgrazor-account-switch.lock");
        try(RandomAccessFile lock=new RandomAccessFile(lockFile,"rw");FileLock held=acquire(lock)){
            if(new File(context.getNoBackupFilesDir(),"pgrazor-account-sessions-v1/switch-journal.bin").exists())throw new IOException("Switch in progress");
            new AccountSessionVault(context).delete(id);
        }
        clearApplied();
        context.getSharedPreferences(NOTICE_PREFS,Context.MODE_PRIVATE).edit().putString(NOTICE_KEY,label+" needs a new sign-in. Switch to it and sign in.").commit();
    }
    /**
     * The live account's Google sign-in renewal ({email, refresh token}), or null. It is kept in the
     * encrypted session vault and saved/restored with the account on every switch. Never logged.
     */
    static String[] savedGoogle(){
        try{byte[] plain=googleVault(vault->vault.read(AccountSessionTransaction.GOOGLE));if(plain==null)return null;
            try(java.io.DataInputStream in=new java.io.DataInputStream(new java.io.ByteArrayInputStream(plain))){
                if(in.readInt()!=1)return null;String email=in.readUTF(),token=in.readUTF();
                return email.isEmpty()||token.isEmpty()?null:new String[]{email,token};
            }
        }catch(Exception unreadable){return null;}
    }
    static void saveGoogle(String email,String token) throws IOException {
        java.io.ByteArrayOutputStream buffer=new java.io.ByteArrayOutputStream();
        try(java.io.DataOutputStream out=new java.io.DataOutputStream(buffer)){out.writeInt(1);out.writeUTF(email);out.writeUTF(token);}
        googleVault(vault->{vault.save(AccountSessionTransaction.GOOGLE,buffer.toByteArray());return null;});
    }
    static void clearGoogle(){try{googleVault(vault->{vault.delete(AccountSessionTransaction.GOOGLE);return null;});}catch(Exception ignored){}}
    /** The imported PTC logins blob (see PtcLogins), or null. Encrypted in the session vault; never logged. */
    static byte[] readPtc() throws IOException {return googleVault(vault->vault.read(AccountSessionVault.PTC_ID));}
    static void savePtc(byte[] plain) throws IOException {googleVault(vault->{vault.save(AccountSessionVault.PTC_ID,plain);return null;});}
    private interface VaultStep{byte[] run(AccountSessionVault vault) throws IOException;}
    private static byte[] googleVault(VaultStep step) throws IOException {
        Context context=Control.application();
        File lockFile=new File(context.getNoBackupFilesDir(),"pgrazor-account-switch.lock");
        try(RandomAccessFile lock=new RandomAccessFile(lockFile,"rw");FileLock held=acquire(lock)){return step.run(new AccountSessionVault(context));}
    }
    static String takeNotice(){
        Context context=Control.application();if(context==null)return "";
        android.content.SharedPreferences prefs=context.getSharedPreferences(NOTICE_PREFS,Context.MODE_PRIVATE);
        String text=prefs.getString(NOTICE_KEY,"");if(!text.isEmpty())prefs.edit().remove(NOTICE_KEY).apply();
        return text;
    }
    static void toast(android.app.Activity activity,String text){if(activity!=null)android.widget.Toast.makeText(activity,text,android.widget.Toast.LENGTH_LONG).show();}
    private static FileLock acquire(RandomAccessFile file) throws IOException {
        long deadline=android.os.SystemClock.elapsedRealtime()+1500;
        do{
            FileLock lock=file.getChannel().tryLock();if(lock!=null)return lock;
            try{Thread.sleep(25);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IOException("Account switch interrupted");}
        }while(android.os.SystemClock.elapsedRealtime()<deadline);
        throw new IOException("Another account switch is finishing; reopen the game");
    }
}
