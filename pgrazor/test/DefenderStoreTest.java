package dev.pgrazor;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import org.json.JSONObject;

public final class DefenderStoreTest {
    private static void requestLifecycle(GymBattleRequest source,long now) throws Exception {
        String cancel=GymBattleRequest.newCancellation();
        GymBattleRequest limited=source.share(GymBattleRequest.HOUR,false,cancel);
        String text="Gym battle request\n"+limited.code();
        GymBattleRequest r=GymBattleRequest.parse(text,now+1);
        if(r.placed!=0||r.json().has("gym")||r.json().has("id")||r.json().has("cancel")||text.contains(cancel)
            ||r.expires!=now+GymBattleRequest.HOUR||!r.name.equals(source.name))throw new AssertionError(r.json());
        GymBattleRequest detailed=source.share(GymBattleRequest.TTL,true,GymBattleRequest.newCancellation());
        if(GymBattleRequest.parse(detailed.code(),now).placed!=source.placed)throw new AssertionError("placement missing");
        GymRequestBook inbox=new GymRequestBook("[]","[]","{}",now);
        inbox.remember(r,cancel,now);
        try{inbox.remember(detailed,cancel,now);throw new AssertionError("mismatched cancellation");}
        catch(IllegalArgumentException expected){}
        JSONObject draft=inbox.outgoing.getJSONObject(0);
        if(draft.has("gym")||draft.has("lat")||draft.has("lon")||draft.has("at"))throw new AssertionError("extra private data");
        String mixed=new org.json.JSONArray().put(new JSONObject(draft.toString()).put("cancel","bad")).put(draft).toString();
        if(new GymRequestBook("[]",mixed,"{}",now).outgoing.length()!=1)throw new AssertionError("damaged draft");
        if(!inbox.receive(r,now)||inbox.receive(r,now)||!inbox.receive(detailed,now))throw new AssertionError("duplicate");
        if(inbox.cancel(GymBattleRequest.newCancellation(),now))throw new AssertionError("unrelated cancellation");
        inbox=new GymRequestBook(inbox.received.toString(),inbox.outgoing.toString(),"{}",now+1);
        if(!inbox.cancel("Cancel request\n"+inbox.outgoing.getJSONObject(0).getString("cancel"),now+2)
            ||inbox.received.length()!=1||inbox.cancel(cancel,now+3))throw new AssertionError("cancel after restart");
        inbox=new GymRequestBook(inbox.received.toString(),inbox.outgoing.toString(),inbox.hidden.toString(),now+4);
        try{inbox.receive(r,now+4);throw new AssertionError("cancelled request resurrected");}catch(IllegalArgumentException expected){}
        if(!inbox.remove(detailed,now+5)||inbox.received.length()!=0)throw new AssertionError("dismiss");
        if(new GymRequestBook("[]",inbox.outgoing.toString(),inbox.hidden.toString(),now+GymBattleRequest.TTL)
            .outgoing.length()!=0)throw new AssertionError("expired cancellation retained");
        for(String bad:new String[]{text+"\n"+cancel,text+"\n"+text,"PGRazorGym/2/!","PGRazorGym/9/test",
                text+new String(new char[GymBattleRequest.MAX_TEXT]),limited.code().replace("Gym/2/","Gym/1/")}){
            try{GymBattleRequest.parse(bad,now);throw new AssertionError("ambiguous or malformed code");}
            catch(IllegalArgumentException|org.json.JSONException expected){}
        }
        try{GymBattleRequest.parse(text,r.expires);throw new AssertionError("expiry boundary");}catch(IllegalArgumentException expected){}
        try{GymBattleRequest.parse(text,now-1);throw new AssertionError("future");}catch(IllegalArgumentException expected){}
        try{inbox.receive(r,r.expires);throw new AssertionError("expired while previewing");}catch(IllegalArgumentException expected){}
        GymRequestBook full=new GymRequestBook("[]","[]","{}",now);
        for(int i=0;i<GymBattleRequest.LIMIT;i++)full.receive(source.share(GymBattleRequest.HOUR,false,GymBattleRequest.newCancellation()),now);
        try{full.receive(r,now);throw new AssertionError("overflow replaced inbox");}catch(IllegalArgumentException expected){}
        if(full.received.length()!=GymBattleRequest.LIMIT)throw new AssertionError("inbox size");
        System.out.println("PASS gym requests: private fields, opt-in time, legacy reads, expiry, duplicates, capacity, cancel and replay");
    }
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
            assert DefenderStore.nextCoin(1000,1000,1000).equals("Next coin in 10:00");
            assert DefenderStore.nextCoin(1000,1000,600999).equals("Next coin in 0:01");
            assert DefenderStore.nextCoin(1000,1000,601000).equals("Next coin in 10:00");
            assert DefenderStore.nextCoin(1000,1000,30000999).equals("Next coin in 0:01");
            assert DefenderStore.nextCoin(1000,1000,30001000).equals("50-coin estimate reached");
            assert DefenderStore.nextCoin(1000,1001,601000).isEmpty();
            assert DefenderStore.nextCoin(1000,1000,999).isEmpty();
            assert DefenderStore.nextCoin(0,0,601000).isEmpty();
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
            store.recordPlacement(defender("B",2000).put("lat",12.3).put("lon",45.6),null);
            scan.accept(count(0));assert !scan.commit();
            assert store.rows().getJSONObject(id).getString("gym").equals("B");
            scan=store.new Scan(Collections.emptyMap());
            scan.accept(defender("B",0));scan.accept(count(1));assert scan.commit();
            JSONObject placed=store.rows().getJSONObject(id);
            long now=System.currentTimeMillis(),at=2000;
            assert placed.getDouble("lat")==12.3&&placed.getDouble("lon")==45.6;
            assert store.request(id,at-1,now).placed==at;
            try{store.request(id,at-1,now+121000);throw new AssertionError("stale share");}
            catch(IllegalArgumentException expected){}
            GymBattleRequest request=GymBattleRequest.create(placed,at-1,now);
            GymBattleRequest received=GymBattleRequest.parse("Please battle this gym\n"+request.code(),now);
            JSONObject shared=received.json();
            requestLifecycle(request,now);
            try{
                GymBattleRequest.create(new JSONObject(placed.toString()).put("species",25.5),at-1,now);
                throw new AssertionError("fractional species accepted");
            }catch(IllegalArgumentException|org.json.JSONException expected){}
            try{
                GymBattleRequest.create(new JSONObject(placed.toString()).put("name","Gym\nSecond line"),at-1,now);
                throw new AssertionError("multiline gym name accepted");
            }catch(IllegalArgumentException|org.json.JSONException expected){}
            if(shared.has("id")||!GymBattleRequest.within(shared,12.31,45.60,5)||GymBattleRequest.within(shared,13.30,45.60,5))throw new AssertionError(shared);
            org.json.JSONArray inbox=GymBattleRequest.update(new org.json.JSONArray(),received,now);
            if(GymBattleRequest.update(inbox,received,now).length()!=1||
                GymBattleRequest.update(inbox,null,now+GymBattleRequest.TTL).length()!=0)throw new AssertionError();

            scan=store.new Scan(Collections.emptyMap());
            scan.accept(defender("C",0));scan.accept(count(1));assert scan.commit();
            row=store.rows().getJSONObject(id);
            assert row.optString("name").isEmpty()&&!row.has("lat")&&DefenderStore.timer(row,0,3000).contains("unknown");
            scan=store.new Scan(Collections.emptyMap());
            scan.accept(count(0));assert scan.commit();
            assert new DefenderStore(file).rows().length()==0;
            System.out.println("PASS defender return removed after complete read");
        }finally{file.delete();dir.delete();}
    }
}
