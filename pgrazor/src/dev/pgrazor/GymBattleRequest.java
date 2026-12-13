package dev.pgrazor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

final class GymBattleRequest {
    private static final String LEGACY="PGRazorGym/1/",PREFIX="PGRazorGym/2/",CANCEL="PGRazorCancel/1/";
    static final long HOUR=3600000L,TTL=24*HOUR;
    static final int LIMIT=50,MAX_TEXT=8192;
    final String gym,name,key;
    final int species;
    final long placed,reported,expires;
    final double lat,lon;

    private static long integer(JSONObject o,String field){
        Object n=o.opt(field);
        if(!(n instanceof Integer||n instanceof Long))throw invalid();
        return ((Number)n).longValue();
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid or expired gym request.");}
    private static String label(JSONObject o,String field,int limit){
        Object value=o.opt(field);
        if(!(value instanceof String))throw invalid();
        String s=(String)value;
        if(s.length()>limit||s.matches("(?s).*[\\p{Cc}\\p{Zl}\\p{Zp}\u202a-\u202e\u2066-\u2069].*")
            ||s.contains("PGRazorGym/")||s.contains("PGRazorCancel/"))throw invalid();
        return s;
    }
    private GymBattleRequest(JSONObject o,long now) throws JSONException {
        boolean modern=o.has("key");
        key=modern?label(o,"key",43):"";
        if(modern&&(!key.matches("[A-Za-z0-9_-]{43}")||o.has("gym")))throw invalid();
        gym=modern?"":label(o,"gym",512);
        name=o.has("name")?label(o,"name",160):"";
        long dex=integer(o,"species");
        if(dex<=0||dex>Integer.MAX_VALUE)throw invalid();
        species=(int)dex;
        placed=integer(o,"at");reported=integer(o,"reported");
        if(reported<=0||reported>now||reported>Long.MAX_VALUE-TTL||placed<0||placed>reported)throw invalid();
        expires=modern?integer(o,"until"):reported+TTL;
        if(expires<=now||expires<=reported||expires-reported>TTL)throw invalid();
        if(!(o.opt("lat") instanceof Number)||!(o.opt("lon") instanceof Number))throw invalid();
        lat=o.getDouble("lat");lon=o.getDouble("lon");
        if(!modern&&gym.trim().isEmpty()||!CooldownState.valid(lat,lon))throw invalid();
    }

    static GymBattleRequest create(JSONObject row,long install,long now) throws JSONException {
        JSONObject o=new JSONObject(row.toString());
        if(!o.has("at")||integer(o,"at")<install)o.put("at",0);
        return new GymBattleRequest(o.put("reported",now),now);
    }
    static String newCancellation(){
        byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);
        return CANCEL+encode(bytes);
    }
    private static String encode(byte[] data){return Base64.getUrlEncoder().withoutPadding().encodeToString(data);}
    static String cancellationKey(String text){
        String token=token(text);
        if(!token.startsWith(CANCEL))return null;
        String code=token.substring(CANCEL.length());
        if(!code.matches("[A-Za-z0-9_-]{43}"))throw invalid();
        try{return encode(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.US_ASCII)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    GymBattleRequest share(long lifetime,boolean includeAge,String cancellation) throws JSONException {
        if(lifetime<=0||lifetime>TTL||!key.isEmpty())throw invalid();
        String hash=cancellationKey(cancellation);
        if(hash==null)throw invalid();
        JSONObject out=json();out.remove("gym");
        return new GymBattleRequest(out.put("key",hash).put("until",reported+lifetime)
            .put("at",includeAge?placed:0),reported);
    }
    JSONObject json() throws JSONException {
        JSONObject out=new JSONObject().put("name",name).put("species",species).put("at",placed)
            .put("reported",reported).put("lat",lat).put("lon",lon);
        return key.isEmpty()?out.put("gym",gym):out.put("key",key).put("until",expires);
    }
    String code() throws JSONException {
        return (key.isEmpty()?LEGACY:PREFIX)+encode(json().toString().getBytes(StandardCharsets.UTF_8));
    }
    private static String token(String text){
        if(text==null||text.length()>MAX_TEXT)throw invalid();
        String found=null;
        for(String part:text.trim().split("\\s+")){
            if(!part.startsWith("PGRazorGym/")&&!part.startsWith("PGRazorCancel/"))continue;
            if(found!=null)throw invalid();
            found=part;
        }
        if(found==null)throw invalid();
        return found;
    }
    static GymBattleRequest parse(String text,long now) throws JSONException {
        String raw=token(text);
        boolean modern=raw.startsWith(PREFIX);
        if(!modern&&!raw.startsWith(LEGACY))throw invalid();
        String data=raw.substring((modern?PREFIX:LEGACY).length());
        byte[] bytes=Base64.getUrlDecoder().decode(data);
        String decoded=new String(bytes,StandardCharsets.UTF_8);
        if(!java.util.Arrays.equals(bytes,decoded.getBytes(StandardCharsets.UTF_8)))throw invalid();
        int depth=0;
        boolean quoted=false;
        for(int i=0;i<decoded.length();i++){
            char c=decoded.charAt(i);
            if(quoted&&c=='\\'){i++;continue;}
            if(c=='"')quoted=!quoted;
            if(c<32||!quoted&&(c=='['||c=='/'||c=='#'||c=='\''||c=='{'&&++depth>1))throw invalid();
        }
        JSONTokener parser=new JSONTokener(decoded);
        JSONObject object=new JSONObject(parser);
        if(parser.nextClean()!=0||object.has("key")!=modern)throw invalid();
        return new GymBattleRequest(object,now);
    }
    static GymBattleRequest stored(JSONObject o,long now) throws JSONException {return new GymBattleRequest(o,now);}
    boolean same(GymBattleRequest other){
        return key.isEmpty()?other.key.isEmpty()&&gym.equals(other.gym)&&species==other.species:key.equals(other.key);
    }
    static JSONArray update(JSONArray previous,GymBattleRequest incoming,long now) throws JSONException {
        JSONArray result=new JSONArray();
        if(incoming!=null&&(incoming.expires<=now||incoming.reported>now))throw invalid();
        for(int i=0;i<previous.length()&&result.length()<LIMIT;i++){
            try{
                GymBattleRequest old=stored(previous.getJSONObject(i),now);
                if(incoming!=null&&old.same(incoming)){
                    if(!old.key.isEmpty()||old.reported>=incoming.reported)incoming=old;
                }else result.put(old.json());
            }catch(IllegalArgumentException|JSONException ignored){}
        }
        if(incoming==null)return result;
        if(result.length()>=LIMIT)throw new IllegalArgumentException("Inbox full. Remove a request first.");
        JSONArray ordered=new JSONArray().put(incoming.json());
        for(int i=0;i<result.length();i++)ordered.put(result.get(i));
        return ordered;
    }
    static boolean within(JSONObject row,double lat,double lon,double km){
        return CooldownState.valid(lat,lon)&&CooldownState.distance(lat,lon,row.optDouble("lat"),row.optDouble("lon"))<=km;
    }
}
