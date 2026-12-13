package dev.pgrazor;

import java.util.Iterator;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class GymRequestBook {
    private static final int HIDDEN_LIMIT=GymBattleRequest.LIMIT*4;
    JSONArray received;
    final JSONArray outgoing=new JSONArray();
    final JSONObject hidden=new JSONObject();

    GymRequestBook(String rows,String sent,String removed,long now) throws JSONException {
        JSONObject prior=new JSONObject(removed);
        for(Iterator<String> i=prior.keys();i.hasNext();){
            String key=i.next();long end=prior.optLong(key);
            if(end>now&&end-now<=GymBattleRequest.TTL&&key.matches("[A-Za-z0-9_-]{43}"))hidden.put(key,end);
        }
        JSONArray active=GymBattleRequest.update(new JSONArray(rows),null,now);
        received=new JSONArray();
        for(int i=0;i<active.length();i++){
            JSONObject row=active.getJSONObject(i);
            if(!hidden.has(row.optString("key")))received.put(row);
        }
        JSONArray drafts=new JSONArray(sent);
        for(int i=0;i<drafts.length()&&outgoing.length()<GymBattleRequest.LIMIT;i++){
            JSONObject row=drafts.optJSONObject(i);
            if(row==null||row.optLong("until")<=now||row.optLong("until")-now>GymBattleRequest.TTL)continue;
            if(!row.optString("cancel").matches("PGRazorCancel/1/[A-Za-z0-9_-]{43}")||row.optInt("species")<=0
                ||!(row.opt("name") instanceof String)||row.optLong("reported")<=0)continue;
            outgoing.put(row);
        }
    }

    void remember(GymBattleRequest r,String cancellation,long now) throws JSONException {
        if(r.key.isEmpty()||!r.key.equals(GymBattleRequest.cancellationKey(cancellation))||now>=r.expires||now<r.reported)
            throw new IllegalArgumentException("Request expired. Open the defender again.");
        if(outgoing.length()>=GymBattleRequest.LIMIT)throw new IllegalArgumentException("Too many active requests. Wait for one to expire.");
        outgoing.put(new JSONObject().put("name",r.name).put("species",r.species).put("until",r.expires)
            .put("reported",r.reported).put("cancel",cancellation));
    }

    boolean receive(GymBattleRequest r,long now) throws JSONException {
        if(hidden.has(r.key))throw new IllegalArgumentException("This request was removed or cancelled.");
        for(int i=0;i<received.length();i++){
            GymBattleRequest old=GymBattleRequest.stored(received.getJSONObject(i),now);
            if(old.same(r)&&(!r.key.isEmpty()||old.reported>=r.reported))return false;
        }
        received=GymBattleRequest.update(received,r,now);
        return true;
    }

    boolean cancel(String message,long now) throws JSONException {
        String key=GymBattleRequest.cancellationKey(message);
        if(key==null)return false;
        for(int i=0;i<received.length();i++){
            GymBattleRequest r=GymBattleRequest.stored(received.getJSONObject(i),now);
            if(key.equals(r.key))return remove(r,now);
        }
        return false;
    }

    boolean remove(GymBattleRequest selected,long now) throws JSONException {
        for(int i=0;i<received.length();i++){
            GymBattleRequest r=GymBattleRequest.stored(received.getJSONObject(i),now);
            if(!selected.same(r)||selected.reported!=r.reported)continue;
            if(!r.key.isEmpty()){
                if(hidden.length()>=HIDDEN_LIMIT)hidden.remove(hidden.keys().next());
                hidden.put(r.key,r.expires);
            }
            received.remove(i);
            return true;
        }
        return false;
    }
}
