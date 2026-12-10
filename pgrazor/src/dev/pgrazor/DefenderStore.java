package dev.pgrazor;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Date;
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
        if(!("defender".equals(phase)||"inventory".equals(phase)||"placement".equals(phase)))return;
        try{
            String name="";
            if("defender".equals(phase)){
                String gym=event.getString("gym");
                for(NearbyItem item:Control.nearby.view(Control.engine.latitude,Control.engine.longitude,
                        NearbyItem.parseGame(Control.mapPoiSnapshot())).items){
                    NearbyItem.Fort fort=item.fort;
                    if(fort!=null&&fort.type==NearbyItem.Fort.Type.GYM&&gym.equals(fort.id)&&!fort.name.isEmpty()){name=fort.name;break;}
                }
            }
            open(c).accept(event,name);
        }catch(Exception e){android.util.Log.w("PGRazorGym","Could not update defender inventory",e);}
    }

    void accept(JSONObject event,String name) throws JSONException,IOException {
        String token=event.getString("token"),phase=event.getString("phase");
        if(!token.equals(batch)){batch=token;pending=new JSONObject();}
        String id=event.optString("id"),gym=event.optString("gym");
        JSONObject old=saved.optJSONObject(id);
        boolean same=old!=null&&gym.equals(old.optString("gym"));
        if("defender".equals(phase)){
            JSONObject row=new JSONObject().put("gym",gym).put("species",event.getInt("species"))
                .put("name",name.isEmpty()&&same?old.optString("name"):name)
                .put("at",same?old.optLong("at"):0);
            pending.put(id,row);
        }else if("inventory".equals(phase)&&event.getInt("count")==pending.length()){
            persist(pending);
        }else if("placement".equals(phase)&&same&&pending.has(id)){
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

    static synchronized String summary(Context c){
        try{
            long install=c.getPackageManager().getPackageInfo(c.getPackageName(),0).firstInstallTime;
            return open(c).describe(System.currentTimeMillis(),install,dex->ShundoSniper.speciesName(dex,"#"+dex));
        }catch(Exception e){return "Defender inventory unavailable";}
    }

    String describe(long now,long install,java.util.function.IntFunction<String> species) throws JSONException {
        if(!file.exists())return "Defenders · Refresh to read your placements.";
        if(saved.length()==0)return "No defenders in the last completed gym read.";
        StringBuilder out=new StringBuilder("Defenders at last gym read");
        long total=0;
        for(Iterator<String> it=saved.keys();it.hasNext();){
            JSONObject row=saved.getJSONObject(it.next());
            long at=row.optLong("at");int dex=row.getInt("species");
            String name=row.optString("name");
            out.append("\n\n").append(name.isEmpty()?"Gym name unknown":name).append(" · ").append(row.getString("gym"))
                .append("\n").append(species.apply(dex));
            if(at<=0||at<install||at>now){out.append(" · age unknown · coin estimate unknown");continue;}
            long age=now-at,coins=Math.min(DAILY_CAP,age/COIN_MS);
            out.append(" · placed ").append(new Date(at)).append(" · age ").append(age/3_600_000).append("h ")
                .append(age/60_000%60).append("m · estimated coins ").append(coins);
            total+=coins;
        }
        return out.append("\n\nEstimated coins if all return today (known ages): ").append(Math.min(DAILY_CAP,total))
            .append(". Daily cap 50 across defenders, before coins already received today.").toString();
    }
}
