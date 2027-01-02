package dev.pgrazor;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** A preview uses the exact bytes selected, even if the source file changes before confirmation. */
final class BackupReview {
    static final int LIMIT=512*1024+SettingsBackupRules.ROUTE_CHARS;
    static final String SETTINGS="settings", SPEED="speedKmh", FAVORITES="pgrazor-saved-places-v1";
    static final String[] SCOPES={"pgrazor-map","pgrazor-overlays","pgrazor-saved-places-v1","pgrazor-livefeed","gym-itinerary-v1"};
    static final String[][] KEYS={{"Stops","Gyms","Raids"},{"cooldown.fx","cooldown.fy","vgp.fx","vgp.fy","transfer.fx","transfer.fy","gym-feed.fx","gym-feed.fy","local-time.fx","local-time.fy","nearby.fx","nearby.fy","automation.fx","automation.fy","buddy-emotion.fx","buddy-emotion.fy","catch-chance.fx","catch-chance.fy","encounters.fx","encounters.fy","game-routes.fx","game-routes.fy","shiny.fx","shiny.fy","shundo.fx","shundo.fy"},{"places"},{"category","radius","minIv","myShinies","filters_v1","filter_presets_v1","nearbyShow","nearbyMinIv","nearbyOverlay","nearbyOverlayAlpha","nearbyOverlayTap","nearbyOverlayW2","nearbyOverlayH2"},{"entries"}};
    enum Places { KEEP, MERGE, REPLACE }
    final JSONObject before,backup;
    final Map<String,Integer> changes=new LinkedHashMap<>();
    final List<String> features=new ArrayList<>();
    final double oldSpeed,newSpeed;
    final String incoming;
    String merged;
    int saved,offered,added,duplicates,overflow;
    boolean damaged;

    static JSONObject read(InputStream in)throws IOException,JSONException{
        if(in==null)throw new IOException("Cannot open backup");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buffer=new byte[8192];int count;
        while((count=in.read(buffer))!=-1){
            if(out.size()+count>LIMIT)throw new IOException("Backup is too large");
            out.write(buffer,0,count);
        }
        String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
        Object value=SettingsBackupRules.parse(text);
        if(!(value instanceof JSONObject))throw new JSONException("Choose a PGRazor settings backup");
        JSONObject document=(JSONObject)value;
        SettingsBackupRules.validate(document);
        return document;
    }

    BackupReview(JSONObject current,JSONObject document)throws JSONException{
        // Match the legacy transfer-protection migrations applied by Control.importSettings.
        // Keep the source document untouched so the same selected bytes can be reviewed again.
        document=new JSONObject(document.toString());
        JSONObject settings=document.getJSONObject(SETTINGS);
        if(settings.has("transferProtect")){
            int mask=Integer.parseInt(settings.getString("transferProtect"));
            if(!settings.has("transferProtectShadow"))mask|=256;
            if(!settings.has("transferProtectMax"))mask|=1536;
            if(!settings.has("transferProtectSplit")&&(mask&4)!=0)mask|=128;
            if(!settings.has("transferProtectMeltan")&&(mask&1)!=0)mask|=1<<16;
            settings.put("transferProtect",String.valueOf(mask));
            if(!settings.has("transferShinyMinIv"))settings.put("transferShinyMinIv","0");
        }
        before=current;backup=document;
        List<GpxRoute> routes=SettingsBackupRules.routes(document);
        if(!routes.isEmpty())changes.put(SettingsBackupRules.ROUTES,routes.size());
        oldSpeed=current.getDouble(SPEED);newSpeed=document.getDouble(SPEED);
        compare(SETTINGS,current.getJSONObject(SETTINGS),document.getJSONObject(SETTINGS),SettingsBackupRules.SETTINGS);
        if(oldSpeed!=newSpeed)changes.put(SPEED,1);
        JSONObject local=current.getJSONObject("preferences"),prefs=document.getJSONObject("preferences");
        for(int i=0;i<SCOPES.length;i++){
            String scope=SCOPES[i];
            if(!FAVORITES.equals(scope) && prefs.has(scope))
                compare(scope,local.getJSONObject(scope),prefs.getJSONObject(scope),KEYS[i]);
        }
        JSONObject group=prefs.optJSONObject(FAVORITES);
        incoming=group==null?null:group.optString("places",null);
        if(incoming==null)return;
        JSONArray incomingList=new JSONArray(incoming);
        offered=incomingList.length();
        String raw=local.getJSONObject(FAVORITES).optString("places","[]");
        try{SettingsBackupRules.places(raw);}
        catch(JSONException bad){damaged=true;return;}
        JSONArray result=new JSONArray(raw);
        saved=result.length();
        Set<String> names=new HashSet<>(),ids=new HashSet<>();
        for(int i=0;i<saved;i++){
            JSONObject place=result.getJSONObject(i);
            names.add(name(place));ids.add(place.getString("id"));
        }
        for(int i=0;i<offered;i++){
            JSONObject place=incomingList.getJSONObject(i);
            if(names.contains(name(place))||ids.contains(place.getString("id"))){duplicates++;continue;}
            if(result.length()>=SettingsBackupRules.PLACE_LIMIT){overflow++;continue;}
            result.put(place);added++;
        }
        merged=result.toString();
        if(merged==null||merged.length()>SettingsBackupRules.PLACE_CHARS){overflow+=added;added=0;merged=null;}
    }
    private static String name(JSONObject place)throws JSONException{
        return place.getString("name").trim().toLowerCase(Locale.ROOT);
    }
    private static boolean same(Object a,Object b){
        if(a instanceof Float && b instanceof Number)return ((Float)a).floatValue()==((Number)b).floatValue();
        if(a instanceof Number && b instanceof Number)return ((Number)a).doubleValue()==((Number)b).doubleValue();
        return Objects.equals(a,b);
    }
    private void compare(String group,JSONObject local,JSONObject data,String[] keys){
        int count=0;
        for(String key:keys)if(data.has(key)&&!same(local.opt(key),data.opt(key))){
            count++;
            if(SETTINGS.equals(group)){
                String label=key.replaceAll("([a-z])([A-Z])","$1 $2").toLowerCase(Locale.ROOT);
                label=Character.toUpperCase(label.charAt(0))+label.substring(1);
                String value=data.optString(key);
                if("true".equals(value)||"false".equals(value))label+=Boolean.parseBoolean(value)?"  →  On":"  →  Off";
                features.add(label);
            }
        }
        if(count!=0)changes.put(group,count);
    }
    boolean hasFavorites(){
        return incoming!=null && (damaged||!incoming.equals(before.optJSONObject("preferences").optJSONObject(FAVORITES).optString("places","[]")));
    }
    private void check(boolean unchanged)throws IOException{
        if(!unchanged)throw new IOException("Your settings changed during review. Open the backup again.");
    }
    JSONObject selected(JSONObject current,Set<String> sections,Places places)throws Exception{
        JSONObject settings=new JSONObject(),groups=new JSONObject();
        double speed=current.getDouble(SPEED);
        if(sections.contains(SPEED)){check(oldSpeed==speed);speed=newSpeed;}
        if(sections.contains(SETTINGS)){
            settings=backup.getJSONObject(SETTINGS);
            for(String key:SettingsBackupRules.SETTINGS)if(settings.has(key))
                check(same(before.getJSONObject(SETTINGS).opt(key),current.getJSONObject(SETTINGS).opt(key)));
        }
        for(int i=0;i<SCOPES.length;i++){
            String scope=SCOPES[i];
            JSONObject group=new JSONObject();
            if(FAVORITES.equals(scope)){
                if(places==Places.KEEP||incoming==null)continue;
                if(places==Places.MERGE && added==0)continue;
                group.put("places",places==Places.REPLACE?incoming:merged);
            }else{
                if(!sections.contains(scope))continue;
                JSONObject source=backup.getJSONObject("preferences").getJSONObject(scope);
                for(String key:KEYS[i])if(source.has(key))group.put(key,source.get(key));
            }
            JSONObject old=before.getJSONObject("preferences").getJSONObject(scope);
            JSONObject now=current.getJSONObject("preferences").getJSONObject(scope);
            for(String key:KEYS[i])if(group.has(key))check(same(old.opt(key),now.opt(key)));
            groups.put(scope,group);
        }
        JSONObject result=new JSONObject().put("format","PGRazor settings").put("version",1)
            .put(SPEED,speed).put(SETTINGS,settings).put("preferences",groups);
        if(sections.contains(SettingsBackupRules.ROUTES)&&backup.has(SettingsBackupRules.ROUTES))
            result.put(SettingsBackupRules.ROUTES,backup.getJSONArray(SettingsBackupRules.ROUTES));
        SettingsBackupRules.validate(result);
        return result;
    }
}
