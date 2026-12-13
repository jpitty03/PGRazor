package dev.pgrazor;

import java.io.File;
import java.nio.file.Files;
import org.json.JSONObject;

public class DefenderStoreTest {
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
            System.out.println("Confirmed placement 0h 00m 00s -> 0h 01m 01s; request round-tripped, distance-filtered and expired.");
            store.accept(row.put("token","12").put("phase","inventory").put("count",0),"");
            if(new DefenderStore(file).rows().length()!=0)throw new AssertionError("Returned defenders persisted");
            System.out.println("Next complete empty inventory removed both defenders.");
        }finally{Files.deleteIfExists(file.toPath());Files.deleteIfExists(dir.toPath());}
    }
}
