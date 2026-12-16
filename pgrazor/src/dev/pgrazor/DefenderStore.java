package dev.pgrazor;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/** A placement or a complete local inventory replaces the snapshot. Never mutate published rows. */
final class DefenderStore {
    private static final long COIN_MS=10*60_000L;
    private static final int DAILY_CAP=50;
    private static DefenderStore active;
    private final File file;
    private volatile JSONObject saved;
    private long lastInventory;

    DefenderStore(File file) throws IOException,JSONException {
        this.file=file;
        saved=file.exists()?new JSONObject(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8)):new JSONObject();
    }
    static synchronized DefenderStore open(Context c){
        try{
            File file=AccountProfiles.file(c,"gym-defenders.json");
            if(active==null||!active.file.equals(file))active=new DefenderStore(file);
            return active;
        }catch(Exception e){throw new IllegalStateException("Cannot open saved defenders.",e);}
    }
    private static Map<String,NearbyItem.Fort> knownGyms(){
        Map<String,NearbyItem.Fort> gyms=new HashMap<>();
        for(NearbyItem item:Control.nearby.view(Control.engine.latitude,Control.engine.longitude,
                NearbyItem.parseGame(Control.mapPoiSnapshot())).items){
            NearbyItem.Fort f=item.fort;
            if(f!=null&&f.type==NearbyItem.Fort.Type.GYM)gyms.put(f.id,f);
        }
        return gyms;
    }

    private static String enrich(JSONObject event,Map<String,NearbyItem.Fort> gyms) throws JSONException {
        NearbyItem.Fort fort=gyms.get(event.getString("gym"));
        if(fort==null)return "";
        if(!event.has("lat"))event.put("lat",fort.lat).put("lon",fort.lon);
        return fort.name;
    }

    static GymBattleRequest request(Context c,String id,long install,long now) throws JSONException {
        return open(c).request(id,install,now);
    }
    synchronized GymBattleRequest request(String id,long install,long now) throws JSONException {
        JSONObject row=saved.optJSONObject(id);
        if(row==null)throw new IllegalArgumentException("This defender has returned.");
        long seen=Math.max(lastInventory,row.optLong("confirmed"));
        if(seen<=0||seen>now||now-seen>120_000L)throw new IllegalArgumentException("Refresh defenders before sharing.");
        return GymBattleRequest.create(row,install,seen);
    }
    static Scan start(Context c){return open(c).new Scan(knownGyms());}
    static void placed(Context c,JSONObject data){
        if(c==null)return;
        try{open(c).recordPlacement(data,enrich(data,knownGyms()));}
        catch(Exception e){android.util.Log.w("PGRazorGym","Could not save defender",e);}
    }
    private static void coordinates(JSONObject row,JSONObject source) throws JSONException {
        double lat=source.optDouble("lat"),lon=source.optDouble("lon");
        if(CooldownState.valid(lat,lon))row.put("lat",lat).put("lon",lon);
    }

    synchronized void recordPlacement(JSONObject data,String name) throws JSONException,IOException {
        String id=data.getString("id"),gym=data.getString("gym");
        int species=data.getInt("species");long at=data.getLong("at");
        if(id.isEmpty()||gym.isEmpty()||species<=0||at<=0)return;
        JSONObject old=saved.optJSONObject(id);
        if(old!=null&&old.optLong("at")>=at)return;
        boolean same=old!=null&&gym.equals(old.optString("gym"));
        if((name==null||name.isEmpty())&&same)name=old.optString("name");
        JSONObject row=new JSONObject().put("gym",gym).put("name",name).put("species",species).put("at",at);
        if(same)coordinates(row,old);
        coordinates(row,data);
        persist(new JSONObject(saved.toString()).put(id,row.put("confirmed",System.currentTimeMillis())));
    }

    final class Scan {
        private final JSONObject before=saved,rows=new JSONObject();
        private final Map<String,NearbyItem.Fort> gyms;
        private int count=-1;
        private boolean invalid;
        Scan(Map<String,NearbyItem.Fort> gyms){this.gyms=gyms;}
        void accept(JSONObject data){
            if(invalid||count>=0){invalid=true;return;}
            if(data.has("count")){count=data.optInt("count",-1);invalid=count<0;return;}
            String id=data.optString("id"),gym=data.optString("gym");
            int species=data.optInt("species");
            if(id.isEmpty()||gym.isEmpty()||species<=0||rows.has(id)){invalid=true;return;}
            JSONObject old=before.optJSONObject(id);
            boolean same=old!=null&&gym.equals(old.optString("gym"))&&species==old.optInt("species");
            try{
                String name=enrich(data,gyms);
                if(name.isEmpty()&&same)name=old.optString("name");
                JSONObject row=new JSONObject().put("gym",gym).put("name",name)
                    .put("species",species).put("at",same?old.optLong("at"):0);
                if(same)coordinates(row,old);
                coordinates(row,data);
                rows.put(id,row);
            }catch(JSONException e){invalid=true;}
        }
        boolean commit(){
            synchronized(DefenderStore.this){
                if(invalid||rows.length()!=count||saved!=before)return false;
                invalid=true;
                try{
                    if(!rows.toString().equals(before.toString()))persist(rows);
                    lastInventory=System.currentTimeMillis();
                    return true;
                }catch(IOException e){return false;}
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

    JSONObject rows(){return saved;}
    static String age(long at,long install,long now){
        if(at<=0||at<install||at>now)return "age unknown";
        long seconds=(now-at)/1000;
        return String.format(java.util.Locale.US,"%dh %02dm %02ds",seconds/3600,seconds/60%60,seconds%60);
    }

    static String nextCoin(long at,long install,long now){
        if(at<=0||at<install||at>now)return "";
        long elapsed=now-at;
        if(elapsed/COIN_MS>=DAILY_CAP)return "50-coin estimate reached";
        long seconds=(COIN_MS-elapsed%COIN_MS+999)/1000;
        return String.format(java.util.Locale.US,"Next coin in %d:%02d",seconds/60,seconds%60);
    }

    static String timer(JSONObject row,long install,long now){
        long at=row.optLong("at");
        if(at<=0||at<install||at>now)return "Time and coins unknown";
        long coins=Math.min(DAILY_CAP,(now-at)/COIN_MS);
        return age(at,install,now)+" · ~"+coins+(coins==1?" coin":" coins");
    }
}
