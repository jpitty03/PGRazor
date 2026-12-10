package dev.pgrazor;

import java.io.File;
import java.nio.file.Files;
import org.json.JSONObject;

public class DefenderStoreTest {
    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("defender-test").toFile(), file=new File(dir,"placements.json");
        try{
            DefenderStore store=new DefenderStore(file);
            long now=System.currentTimeMillis(),at=now-DefenderStore.COIN_MS*53;
            JSONObject row=new JSONObject().put("token","10").put("id","987").put("gym","gym-A").put("species",25);
            store.accept(row.put("phase","defender"),"Station");
            store.accept(row.put("phase","inventory").put("count",1),"");
            store.accept(row.put("phase","placement").put("at",at),"");
            store=new DefenderStore(file);
            String panel=store.describe(now,at-1000,dex->"#"+dex);
            if(!panel.contains("Station · gym-A")||!panel.contains("#25")||!panel.contains("estimated coins 50"))throw new AssertionError(panel);
            if(!store.describe(now,at+1,dex->"#"+dex).contains("age unknown"))throw new AssertionError();
            store.accept(row.put("token","11").put("phase","inventory").put("count",1),"");
            if(!new DefenderStore(file).describe(now,at-1,dex->"#"+dex).equals(panel))throw new AssertionError("Partial scan replaced inventory");
            System.out.println("Round trip from disk: "+panel);
            store.accept(row.put("token","12").put("count",0),"");
            if(!new DefenderStore(file).describe(now,at-1,dex->"").startsWith("No defenders"))throw new AssertionError();
        }finally{Files.deleteIfExists(file.toPath());Files.deleteIfExists(dir.toPath());}
    }
}
