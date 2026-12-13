package dev.pgrazor;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import org.json.JSONException;
import org.json.JSONObject;

/** Last complete inventory of owned gym defenders. Feed responses can enrich an owned row. */
final class DefenderStore {
    static final long COIN_MS=10*60_000L;
    static final int DAILY_CAP=50;
    private static DefenderStore active;
    final File file;
    private JSONObject saved;
    private JSONObject pending=new JSONObject();
    private String batch="";
    private boolean scanning,inventoryChanged;
    private long lastInventory;
    private java.util.Map<String,NearbyItem.Fort> scanGyms;

    DefenderStore(File file) throws IOException,JSONException {
        this.file=file;
        saved=file.exists()?new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8)):new JSONObject();
    }

    private static DefenderStore open(Context c) throws IOException,JSONException {
        File file=AccountProfiles.file(c,"gym-defenders.json");
        if(active==null||!active.file.equals(file))active=new DefenderStore(file);
        return active;
    }

    static synchronized void receive(Context c,JSONObject event){
        if(c==null)return;
        String phase=event.optString("phase");
        if(!("scanning".equals(phase)||"defender".equals(phase)||"inventory".equals(phase)||"placement".equals(phase)))return;
        try{
            DefenderStore store=open(c);
            String name="";
            if("scanning".equals(phase))store.scanGyms=null;
            if("defender".equals(phase)){
                if(store.scanGyms==null)store.scanGyms=knownGyms();
                name=enrich(event,store.scanGyms);
            }
            store.accept(event,name);
        }
        catch(Exception e){android.util.Log.w("PGRazorGym","Could not update defender inventory",e);}
    }

    private static java.util.Map<String,NearbyItem.Fort> knownGyms(){
        java.util.Map<String,NearbyItem.Fort> gyms=new java.util.HashMap<>();
        for(NearbyItem item:Control.nearby.view(Control.engine.latitude,Control.engine.longitude,
                NearbyItem.parseGame(Control.mapPoiSnapshot())).items){
            NearbyItem.Fort f=item.fort;
            if(f!=null&&f.type==NearbyItem.Fort.Type.GYM)gyms.put(f.id,f);
        }
        return gyms;
    }

    private static String enrich(JSONObject event,java.util.Map<String,NearbyItem.Fort> gyms) throws JSONException {
        NearbyItem.Fort fort=gyms.get(event.getString("gym"));
        if(fort==null)return "";
        if(!event.has("lat"))event.put("lat",fort.lat).put("lon",fort.lon);
        return fort.name;
    }

    static synchronized GymBattleRequest request(Context c,String id,long install,long now) throws IOException,JSONException {
        DefenderStore store=open(c);
        JSONObject row=store.saved.optJSONObject(id);
        if(row==null)throw new IllegalArgumentException("This defender has returned.");
        long seen=Math.max(store.lastInventory,row.optLong("confirmed"));
        if(seen<=0||seen>now||now-seen>120_000L)throw new IllegalArgumentException("Wait for a fresh defender read before sharing.");
        return GymBattleRequest.create(row,install,seen);
    }

    static synchronized JSONObject snapshot(Context c) throws IOException,JSONException {return open(c).rows();}

    static synchronized void placed(Context c,String detail){
        if(c==null)return;
        try{
            JSONObject event=new JSONObject(detail);
            open(c).recordPlacement(event,enrich(event,knownGyms()));
        }catch(Exception e){android.util.Log.w("PGRazorGym","Could not save confirmed placement",e);}
    }

    private static void coordinates(JSONObject row,JSONObject source) throws JSONException {
        double lat=source.optDouble("lat"),lon=source.optDouble("lon");
        if(CooldownState.valid(lat,lon))row.put("lat",lat).put("lon",lon);
    }

    void recordPlacement(JSONObject event,String name) throws JSONException,IOException {
        String id=event.getString("id"),gym=event.getString("gym");
        long at=event.getLong("at");int species=event.getInt("species");
        if(id.isEmpty()||gym.isEmpty()||at<=0||species<=0)return;
        JSONObject copy=new JSONObject(saved.toString());
        JSONObject row=copy.optJSONObject(id);
        if(row!=null&&row.optLong("at")>at)return;
        if(row==null||!gym.equals(row.optString("gym")))row=new JSONObject();
        if(!name.isEmpty())row.put("name",name);
        coordinates(row,event);
        copy.put(id,row.put("gym",gym).put("species",species).put("at",at).put("confirmed",System.currentTimeMillis()));
        persist(copy);
        if(scanning)inventoryChanged=true;
    }

    void accept(JSONObject event,String name) throws JSONException,IOException {
        String token=event.getString("token"),phase=event.getString("phase");
        if(!token.equals(batch)){batch=token;pending=new JSONObject();scanning=true;inventoryChanged=false;}
        String id=event.optString("id"),gym=event.optString("gym");
        JSONObject old=saved.optJSONObject(id);
        boolean same=old!=null&&gym.equals(old.optString("gym"));
        if("defender".equals(phase)){
            JSONObject row=new JSONObject().put("gym",gym).put("species",event.getInt("species"))
                .put("name",name.isEmpty()&&same?old.optString("name"):name)
                .put("at",same?old.optLong("at"):0);
            if(same)coordinates(row,old);
            coordinates(row,event);pending.put(id,row);
        }else if("inventory".equals(phase)){
            scanning=false;
            if(!inventoryChanged&&event.getInt("count")==pending.length()){
                if(!file.exists()||!pending.toString().equals(saved.toString()))persist(pending);
                lastInventory=System.currentTimeMillis();
            }
            scanGyms=null;
        }else if("placement".equals(phase)&&same&&!inventoryChanged&&pending.has(id)){
            long at=event.getLong("at");
            if(at>0&&at<=System.currentTimeMillis()&&at!=old.optLong("at")){
                JSONObject copy=new JSONObject(saved.toString());
                copy.getJSONObject(id).put("at",at);
                persist(copy);
            }
        }
    }

    private void persist(JSONObject rows) throws IOException {
        Path tmp=Files.createTempFile(file.getParentFile().toPath(),"defenders-",".tmp");
        try{
            Files.write(tmp,rows.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp,file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            saved=rows;
        }finally{Files.deleteIfExists(tmp);}
    }

    static String age(long at,long install,long now){
        if(at<=0||at<install||at>now)return "age unknown";
        long seconds=(now-at)/1000;
        return String.format(java.util.Locale.US,"%dh %02dm %02ds",seconds/3600,seconds/60%60,seconds%60);
    }

    JSONObject rows(){return saved;}

    static String timer(JSONObject row,long install,long now){
        long at=row.optLong("at");
        return age(at,install,now)+" · estimated coins "+(at>0&&at>=install&&at<=now?
            Long.toString(Math.min(DAILY_CAP,(now-at)/COIN_MS)):"unknown");
    }

    static long estimatedReturn(JSONObject rows,long install,long now){
        long total=0;
        for(Iterator<String> it=rows.keys();it.hasNext();){
            long at=rows.optJSONObject(it.next()).optLong("at");
            if(at>0&&at>=install&&at<=now)total+=Math.min(DAILY_CAP,(now-at)/COIN_MS);
        }
        return Math.min(DAILY_CAP,total);
    }
}
