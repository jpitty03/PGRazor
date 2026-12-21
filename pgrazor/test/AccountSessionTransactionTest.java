package dev.pgrazor;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
public final class AccountSessionTransactionTest {
    static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    static final class MemoryVault implements AccountSessionTransaction.Vault {
        Map<String,byte[]> blobs=new HashMap<>();boolean failDelete;
        public byte[] read(String id){return blobs.get(id);}
        public void save(String id,byte[] value){blobs.put(id,value.clone());}
        public void delete(String id)throws IOException{if(failDelete)throw new IOException("simulated interruption");blobs.remove(id);}
    }
    static File prefs,secrets;
    static void login(String marker)throws Exception{
        Files.write(prefs.toPath(),("<map><string name=\""+AccountSessionTransaction.PROVIDER+"\">"+marker+"</string><int name=\"unrelated\" value=\"17\"/></map>").getBytes(StandardCharsets.UTF_8));
        secrets.mkdirs();for(String key:AccountSessionTransaction.SECRETS)Files.write(new File(secrets,Integer.toString(key.hashCode())).toPath(),("encrypted-fixture-"+marker).getBytes(StandardCharsets.UTF_8));
    }
    static String provider()throws Exception{return new String(Files.readAllBytes(prefs.toPath()),StandardCharsets.UTF_8);}
    public static void main(String[] args)throws Exception{
        File root=new File(args[0]),files=new File(root,"files"),shared=new File(root,"shared_prefs");files.mkdirs();shared.mkdirs();
        prefs=new File(shared,"example.game.v2.playerprefs.xml");secrets=new File(files,"nia-client-secrets-manager");
        AccountProfileStore index=new AccountProfileStore(files);index.observeIdentity("synthetic-A","A");String a=index.selected().id,b=index.add("B").id;
        MemoryVault vault=new MemoryVault();AccountSessionTransaction tx=new AccountSessionTransaction(files,shared,"example.game",vault);
        try{tx.switchPending(b);throw new AssertionError("missing target treated as a completed switch");}catch(IOException expected){}
        check(new AccountProfileStore(files).selected().id.equals(a),"missing switch intent cannot launch a different saved account");
        login("A");File unrelated=new File(secrets,"unrelated");Files.write(unrelated.toPath(),new byte[]{7});
        index.prepareSwitch(b);tx.switchPending(b);
        check(!provider().contains(AccountSessionTransaction.PROVIDER),"new profile starts signed out");check(provider().contains("unrelated"),"unrelated preference kept");
        check(unrelated.exists(),"unrelated secret kept");check(!new File(secrets,Integer.toString(AccountSessionTransaction.SECRETS[0].hashCode())).exists(),"old refresh credential removed from live store");
        index=new AccountProfileStore(files);check(index.selected().id.equals(b),"target selected");index.observeIdentity("synthetic-B","B");login("B");
        vault.blobs.put(AccountSessionTransaction.GOOGLE,"google-B".getBytes(StandardCharsets.UTF_8));
        tx.switchPending(b);check(new AccountProfileStore(files).selected().id.equals(b),"retry accepts an already-activated target");
        index=new AccountProfileStore(files);index.prepareSwitch(a);
        try{tx.switchPending(b);throw new AssertionError("wrong target accepted");}catch(IOException expected){}
        check(provider().contains(">B<"),"wrong expected target cannot swap the live login");
        tx.switchPending(a);check(provider().contains(">A<"),"A restored without new login");
        check(!vault.blobs.containsKey(AccountSessionTransaction.GOOGLE),"A had no Google renewal: B's is not left live");
        vault.blobs.put(AccountSessionTransaction.GOOGLE,"google-A".getBytes(StandardCharsets.UTF_8));
        index=new AccountProfileStore(files);index.prepareSwitch(b);tx.switchPending();
        check(new String(vault.blobs.get(AccountSessionTransaction.GOOGLE),StandardCharsets.UTF_8).equals("google-B"),"B's Google renewal restored with B");
        index=new AccountProfileStore(files);index.prepareSwitch(a);tx.switchPending();
        check(new String(vault.blobs.get(AccountSessionTransaction.GOOGLE),StandardCharsets.UTF_8).equals("google-A"),"A's Google renewal restored with A");
        vault.blobs.remove(AccountSessionTransaction.GOOGLE);
        login("A-rotated");index=new AccountProfileStore(files);index.prepareSwitch(b);tx.switchPending();check(provider().contains(">B<"),"B restored");
        index=new AccountProfileStore(files);index.prepareSwitch(a);vault.failDelete=true;
        try{tx.switchPending();throw new AssertionError("interruption expected");}catch(IOException expected){}
        check(vault.blobs.containsKey("switch-journal"),"interrupted completion retained journal");
        vault.failDelete=false;tx.recover();check(provider().contains(">A-rotated<"),"rotated session survives replay");check(!vault.blobs.containsKey("switch-journal"),"journal cleared");tx.switchPending();
        index=new AccountProfileStore(files);index.prepareSwitch(b);vault.blobs.put(b,new byte[]{1,2,3});
        String before=provider();try{tx.switchPending();throw new AssertionError("corrupt target accepted");}catch(IOException expected){}
        check(before.equals(provider()),"bad destination cannot mutate live login");check(new AccountProfileStore(files).selected().id.equals(a),"bad destination cannot select account");
        tx.cancel();check(new AccountProfileStore(files).pendingId().isEmpty(),"cancel before swap restores normal startup");
        // A completed file swap with an uncleared journal can also be rolled back.
        vault.blobs.remove(b);index=new AccountProfileStore(files);index.prepareSwitch(b);vault.failDelete=true;
        try{tx.switchPending();throw new AssertionError("interruption expected");}catch(IOException expected){}
        vault.failDelete=false;tx.cancel();check(provider().contains(">A-rotated<"),"explicit return restores outgoing session");check(new AccountProfileStore(files).selected().id.equals(a),"explicit return restores account selection");
        vault.blobs.put(AccountSessionTransaction.GOOGLE,new byte[]{9});
        tx.resetForSignIn();check(!provider().contains(AccountSessionTransaction.PROVIDER),"recovery fallback cannot start mixed auth");check(!vault.blobs.containsKey(AccountSessionTransaction.GOOGLE),"fresh sign-in drops the Google renewal");check(provider().contains("unrelated"),"recovery fallback preserves unrelated settings");check(vault.blobs.containsKey(a),"recovery fallback preserves saved sessions");
        // An imported profile that was never verified can be left only by an import switch.
        login("A");index=new AccountProfileStore(files);String c=index.add("C").id;index.prepareSwitch(c);tx.switchPending();
        index=new AccountProfileStore(files);check(index.selected().id.equals(c)&&!index.selected().bound(),"imported profile selected, unverified");
        index.prepareSwitch(a);
        try{tx.switchPending();throw new AssertionError("unverified profile left by an ordinary switch");}catch(IOException expected){}
        tx.switchPending(true);check(provider().contains(">A<"),"import switch leaves a signed-out profile");check(!vault.blobs.containsKey(c),"nothing saved for a profile that never signed in");
        index=new AccountProfileStore(files);index.prepareSwitch(c);tx.switchPending();login("C");
        index=new AccountProfileStore(files);index.prepareSwitch(a);tx.switchPending(true);
        check(provider().contains(">A<")&&vault.blobs.containsKey(c),"import switch saves the new account's sign-in");
        index=new AccountProfileStore(files);index.prepareSwitch(c);tx.switchPending();check(provider().contains(">C<"),"the new account's sign-in is restored");
        index=new AccountProfileStore(files);index.prepareSwitch(a);tx.switchPending(true);check(provider().contains(">A<"),"and left again");
        System.out.println("PASS: session roundtrip, Google renewal follows its account, new-account isolation, rotation, interrupted recovery, corrupt destination");
    }
}
