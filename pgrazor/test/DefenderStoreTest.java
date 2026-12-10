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
            JSONObject station=store.rows().getJSONObject("987");
            String panel=DefenderStore.timer(station,at-1000,now);
            if(!"Station".equals(station.getString("name"))||!"gym-A".equals(station.getString("gym"))||station.getInt("species")!=25
                ||!panel.equals("8h 50m 00s · estimated coins 50"))throw new AssertionError(station+" "+panel);
            if(!DefenderStore.timer(station,at+1,now).contains("age unknown"))throw new AssertionError();
            store.accept(row.put("token","11").put("phase","inventory").put("count",1),"");
            if(!new DefenderStore(file).rows().has("987"))throw new AssertionError("Partial scan replaced inventory");
            System.out.println("Round trip from disk: "+station+" "+panel);
            JSONObject placed=new JSONObject().put("id","654").put("gym","gym-B").put("species",1)
                .put("at",now).put("lat",12.30).put("lon",45.60);
            store.accept(row.put("token","overlap").put("phase","scanning"),"");
            store.recordPlacement(placed,"Central Gym");
            store.accept(row.put("phase","inventory").put("count",0),"");
            JSONObject restored=new DefenderStore(file).rows().getJSONObject("654");
            if(!"Central Gym".equals(restored.getString("name"))||!DefenderStore.timer(restored,at-1,now).startsWith("0h 00m 00s"))throw new AssertionError(restored);
            if(!DefenderStore.timer(restored,at-1,now+61000).startsWith("0h 01m 01s"))throw new AssertionError();
            if(DefenderStore.estimatedReturn(store.rows(),at-1,now+DefenderStore.COIN_MS)!=50)throw new AssertionError();
            GymBattleRequest request=GymBattleRequest.create(placed,at-1,now);
            GymBattleRequest received=GymBattleRequest.parse("Please battle this gym\n"+request.code(),now);
            JSONObject shared=received.json();
            if(shared.has("id")||!GymBattleRequest.within(shared,12.31,45.60,5)||GymBattleRequest.within(shared,13.30,45.60,5))throw new AssertionError(shared);
            org.json.JSONArray inbox=GymBattleRequest.update(new org.json.JSONArray(),received,now);
            if(GymBattleRequest.update(inbox,received,now).length()!=1||
                GymBattleRequest.update(inbox,null,now+GymBattleRequest.TTL).length()!=0)throw new AssertionError();
            System.out.println("Confirmed placement 0h 00m 00s -> 0h 01m 01s; request round-tripped, distance-filtered and expired.");
            store.accept(row.put("token","12").put("phase","inventory").put("count",0),"");
            if(new DefenderStore(file).rows().length()!=0)throw new AssertionError("Returned defenders persisted");
            System.out.println("Next complete empty inventory removed both defenders.");
        }finally{Files.deleteIfExists(file.toPath());Files.deleteIfExists(dir.toPath());}
    }
}
