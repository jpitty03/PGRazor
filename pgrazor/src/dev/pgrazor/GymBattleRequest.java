package dev.pgrazor;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** An owner-shared observation, valid for a day. Contains gym coordinates, never player coordinates. */
final class GymBattleRequest {
    private static final String PREFIX="PGRazorGym/1/";
    static final long TTL=24*60*60_000L;
    static final int LIMIT=50;
    final String gym,name;
    final int species;
    final long placed,reported;
    final double lat,lon;

    private GymBattleRequest(JSONObject o,long now) throws JSONException {
        gym=o.getString("gym");name=o.optString("name");species=o.getInt("species");
        placed=o.getLong("at");reported=o.getLong("reported");
        lat=o.getDouble("lat");lon=o.getDouble("lon");
        if(gym.trim().isEmpty()||gym.length()>512||name.length()>160||species<=0
            ||!CooldownState.valid(lat,lon)||reported<=0||reported>now||now-reported>=TTL||placed<0||placed>reported)
            throw new IllegalArgumentException("Invalid or expired gym request.");
    }

    static GymBattleRequest create(JSONObject row,long install,long now) throws JSONException {
        JSONObject o=new JSONObject(row.toString());
        if(o.optLong("at")<install)o.put("at",0);
        return new GymBattleRequest(o.put("reported",now),now);
    }
    JSONObject json() throws JSONException {
        return new JSONObject().put("gym",gym).put("name",name).put("species",species).put("at",placed)
            .put("reported",reported).put("lat",lat).put("lon",lon);
    }
    String code() throws JSONException {
        return PREFIX+Base64.getUrlEncoder().withoutPadding().encodeToString(json().toString().getBytes(StandardCharsets.UTF_8));
    }
    static GymBattleRequest parse(String text,long now) throws JSONException {
        int i=text.indexOf(PREFIX);
        if(i<0||text.length()>8192)throw new IllegalArgumentException("Paste a PGRazor gym request.");
        String encoded=text.substring(i+PREFIX.length()).trim().split("\\s+",2)[0];
        byte[] bytes=Base64.getUrlDecoder().decode(encoded);
        return new GymBattleRequest(new JSONObject(new String(bytes,StandardCharsets.UTF_8)),now);
    }
    static JSONArray update(JSONArray previous,GymBattleRequest incoming,long now) throws JSONException {
        JSONArray result=new JSONArray();
        if(incoming!=null){
            for(int i=0;i<previous.length();i++){
                JSONObject old=previous.optJSONObject(i);
                if(old!=null&&incoming.gym.equals(old.optString("gym"))&&incoming.species==old.optInt("species")&&old.optLong("reported")>incoming.reported)
                    try{incoming=new GymBattleRequest(old,now);}catch(IllegalArgumentException|JSONException ignored){}
            }
            result.put(incoming.json());
        }
        for(int i=0;i<previous.length()&&result.length()<LIMIT;i++){
            try{
                GymBattleRequest old=new GymBattleRequest(previous.getJSONObject(i),now);
                if(incoming==null||!old.gym.equals(incoming.gym)||old.species!=incoming.species)result.put(old.json());
            }catch(IllegalArgumentException|JSONException ignored){}
        }
        return result;
    }
    static boolean within(JSONObject row,double lat,double lon,double km){
        return CooldownState.valid(lat,lon)&&CooldownState.distance(lat,lon,row.optDouble("lat"),row.optDouble("lon"))<=km;
    }
}
