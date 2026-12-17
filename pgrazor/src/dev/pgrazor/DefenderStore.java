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
    private static Map<String,String> names(){
        Map<String,String> names=new HashMap<>();
        for(NearbyItem.Fort f:NearbyItem.parseGame(Control.mapPoiSnapshot()))
            if(f.type==NearbyItem.Fort.Type.GYM&&!f.name.isEmpty())names.put(f.id,f.name);
        return names;
    }
    static Scan start(Context c){return open(c).new Scan(names());}
    static void placed(Context c,JSONObject data){
        if(c==null)return;
        try{open(c).recordPlacement(data,names().get(data.optString("gym")));}
        catch(Exception e){android.util.Log.w("PGRazorGym","Could not save defender",e);}
    }

    synchronized void recordPlacement(JSONObject data,String name) throws JSONException,IOException {
        String id=data.getString("id"),gym=data.getString("gym");
        int species=data.getInt("species");long at=data.getLong("at");
        if(id.isEmpty()||gym.isEmpty()||species<=0||at<=0)return;
        JSONObject old=saved.optJSONObject(id);
        if(old!=null&&old.optLong("at")>=at)return;
        if(name==null&&old!=null&&gym.equals(old.optString("gym")))name=old.optString("name");
        JSONObject row=new JSONObject().put("gym",gym).put("name",name).put("species",species).put("at",at);
        persist(new JSONObject(saved.toString()).put(id,row));
    }

    final class Scan {
        private final JSONObject before=saved,rows=new JSONObject();
        private final Map<String,String> names;
        private int count=-1;
        private boolean invalid;
        Scan(Map<String,String> names){this.names=names;}
        void accept(JSONObject data){
            if(invalid||count>=0){invalid=true;return;}
            if(data.has("count")){count=data.optInt("count",-1);invalid=count<0;return;}
            String id=data.optString("id"),gym=data.optString("gym");
            int species=data.optInt("species");
            if(id.isEmpty()||gym.isEmpty()||species<=0||rows.has(id)){invalid=true;return;}
            JSONObject old=before.optJSONObject(id);
            boolean same=old!=null&&gym.equals(old.optString("gym"))&&species==old.optInt("species");
            String name=names.get(gym);
            if(name==null&&same)name=old.optString("name");
            try{
                rows.put(id,new JSONObject().put("gym",gym).put("name",name)
                    .put("species",species).put("at",same?old.optLong("at"):0));
            }catch(JSONException e){invalid=true;}
        }
        boolean commit(){
            synchronized(DefenderStore.this){
                if(invalid||rows.length()!=count||saved!=before)return false;
                invalid=true;
                try{
                    if(!rows.toString().equals(before.toString()))persist(rows);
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
    static String timer(JSONObject row,long install,long now){
        long at=row.optLong("at");
        if(at<=0||at<install||at>now)return "Time and coins unknown";
        long seconds=(now-at)/1000,coins=Math.min(DAILY_CAP,(now-at)/COIN_MS);
        return String.format(java.util.Locale.US,"%dh %02dm %02ds · ~%d %s",seconds/3600,seconds/60%60,seconds%60,coins,coins==1?"coin":"coins");
    }
}
