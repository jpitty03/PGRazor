package dev.pgrazor;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import org.json.JSONObject;

public final class DefenderStoreTest {
    private static JSONObject defender(String gym,long at) throws Exception {
        return new JSONObject().put("id","18446744073709551615").put("gym",gym).put("species",25).put("at",at);
    }
    private static JSONObject count(int n) throws Exception {return new JSONObject().put("count",n);}
    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("defenders").toFile(),file=new File(dir,"gym-defenders.json");
        try{
            DefenderStore store=new DefenderStore(file);
            String id=defender("A",1000).getString("id");
            store.recordPlacement(defender("A",1000),"Station");
            store=new DefenderStore(file);
            JSONObject row=store.rows().getJSONObject(id);
            assert row.getString("name").equals("Station")&&row.getInt("species")==25;
            assert DefenderStore.timer(row,1000,1000).equals("0h 00m 00s · ~0 coins");
            assert DefenderStore.timer(row,1000,601000).equals("0h 10m 00s · ~1 coin");
            assert DefenderStore.timer(row,1000,36001000).endsWith("~50 coins");
            assert DefenderStore.timer(row,1001,601000).contains("unknown");
            assert DefenderStore.timer(row,1000,999).contains("unknown");
            System.out.println("Reloaded "+row+" "+DefenderStore.timer(row,1000,601000));
            store.recordPlacement(defender("B",999),"Other");
            store.recordPlacement(defender("A",1000),null);
            assert store.rows().getJSONObject(id)==row;
            DefenderStore.Scan scan=store.new Scan(Collections.emptyMap());
            assert !scan.commit();
            scan.accept(count(1));assert !scan.commit();
            assert store.rows().getJSONObject(id)==row;
            scan=store.new Scan(Collections.emptyMap());
            scan.accept(defender("A",0));scan.accept(defender("A",0));scan.accept(count(1));
            assert !scan.commit();
            scan=store.new Scan(Collections.emptyMap());
            scan.accept(defender("A",0));scan.accept(count(1));assert scan.commit();
            assert store.rows().getJSONObject(id).getLong("at")==1000;
            scan=store.new Scan(Collections.emptyMap());
            store.recordPlacement(defender("B",2000),null);
            scan.accept(count(0));assert !scan.commit();
            assert store.rows().getJSONObject(id).getString("gym").equals("B");
            scan=store.new Scan(Collections.singletonMap("C","Park"));
            scan.accept(defender("C",0));scan.accept(count(1));assert scan.commit();
            row=store.rows().getJSONObject(id);
            assert row.getString("name").equals("Park")&&DefenderStore.timer(row,0,3000).contains("unknown");
            scan=store.new Scan(Collections.emptyMap());
            scan.accept(count(0));assert scan.commit();
            assert new DefenderStore(file).rows().length()==0;
            System.out.println("PASS defender return removed after complete read");
            store.recordPlacement(defender("A",4000),"Station");
            store.recordPlacement(defender("A",5000),null);
            store.recordPlacement(defender("A",4000),"Late report");
            row=new DefenderStore(file).rows().getJSONObject(id);
            assert row.getLong("at")==5000&&row.getString("name").equals("Station");
            assert DefenderStore.timer(row,1000,5000).equals("0h 00m 00s · ~0 coins");
            assert DefenderStore.timer(row,1000,5000+500*60000L-1).endsWith("~49 coins");
            assert DefenderStore.timer(row,1000,5000+500*60000L).endsWith("~50 coins");
            System.out.println("PASS same defender redeployed, stale report ignored, 8h 20m cap");
        }finally{file.delete();dir.delete();}
    }
}
