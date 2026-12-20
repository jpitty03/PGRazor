package dev.pgrazor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Session history is independent of the short queue for the dashboard ticker. */
final class AodCatches {
    private final ArrayDeque<Notice> queue=new ArrayDeque<>();
    private final ArrayList<Notice> history=new ArrayList<>();
    private final HashMap<String,Notice> byId=new HashMap<>();
    private final LinkedHashMap<String,String> early=new LinkedHashMap<>();
    private long next;
    private int revision;
    static final class Notice {
        final int dex,sum,atk,def,hp,cp;
        final boolean shiny;
        final String id;
        final long at;
        volatile String state;
        Notice(JSONObject o,long at)throws JSONException{
            dex=o.getInt("dex");cp=o.optInt("cp");
            JSONArray iv=o.getJSONArray("iv");
            if(dex<=0||iv.length()!=3)throw new JSONException("Invalid catch");
            atk=iv.getInt(0);def=iv.getInt(1);hp=iv.getInt(2);
            if(atk<0||atk>15||def<0||def>15||hp<0||hp>15)throw new JSONException("Invalid IV");
            sum=atk+def+hp;shiny=o.optBoolean("shiny");
            id=o.optString("caughtId","");this.at=at;
            state="not transferred";
        }
        String name(JSONObject names){
            String fallback="#"+dex;
            return (shiny?"★ ":"")+(names==null?fallback:names.optString(String.valueOf(dex),fallback));
        }
        String percent(){return sum==45?"100%":String.format(Locale.US,"%.1f%%",100.0*sum/45);}
        String label(JSONObject names){return "Caught "+name(names)+"  ·  "+percent()+" IV";}
        String status(){
            switch(state){
                case "transferred":return "Transferred";
                case "kept":return "Kept";
                case "pending":return "Transfer pending";
                case "unconfirmed":return "Transfer unconfirmed";
                default:return "Not transferred";
            }
        }
    }
    synchronized int size(){return history.size();}
    synchronized int revision(){return revision;}
    synchronized Notice entry(int index){return history.get(index);}

    synchronized void transfer(String kind,String detail){
        try{
            JSONObject o=new JSONObject(detail);
            String id=o.optString("id","");
            if(id.isEmpty()||id.equals("0"))return;
            String state;
            switch(kind){
                case "transfer-confirmed":state="transferred";break;
                case "transfer-requested":state="pending";break;
                case "transfer-kept":state="kept";break;
                case "transfer-error":state="unconfirmed";break;
                case "aod-transfer":state=o.getString("state");break;
                default:return;
            }
            Notice entry=byId.get(id);
            String old=entry==null?early.get(id):entry.state;
            if(state.equals(old)||"transferred".equals(old)||("pending".equals(state)&&"unconfirmed".equals(old)))return;
            if(entry!=null){entry.state=state;revision++;}
            else{
                early.put(id,state);
                if(early.size()>128)early.remove(early.keySet().iterator().next());
            }
        }catch(JSONException ignored){}
    }
    private boolean append(Notice item){
        if(!item.id.isEmpty()&&!item.id.equals("0")){
            if(byId.containsKey(item.id))return false;
            byId.put(item.id,item);
            String state=early.remove(item.id);
            if(state!=null)item.state=state;
        }
        history.add(item);revision++;return true;
    }
    synchronized void add(String detail,long now){
        if(detail==null)return;
        try{
            Notice item=new Notice(new JSONObject(detail),now);
            if(!append(item))return;
            if(queue.size()==5)queue.removeFirst();
            queue.addLast(item);
        }catch(JSONException ignored){}
    }
    synchronized JSONArray checkpoint()throws JSONException{
        JSONArray entries=new JSONArray();
        for(Notice n:history)entries.put(new JSONObject().put("caughtId",n.id).put("dex",n.dex)
            .put("iv",new JSONArray().put(n.atk).put(n.def).put(n.hp)).put("cp",n.cp)
            .put("shiny",n.shiny).put("state",n.state));
        return entries;
    }
    synchronized void restore(JSONArray entries){
        if(entries==null)return;
        for(int i=0;i<entries.length();i++)try{
            JSONObject raw=entries.getJSONObject(i);
            Notice item=new Notice(raw,0);
            item.state=raw.optString("state","unconfirmed");
            if("pending".equals(item.state))item.state="unconfirmed";
            append(item);
        }catch(JSONException ignored){}
    }
    synchronized Notice current(long now){
        while(!queue.isEmpty()&&now-queue.peekFirst().at>9000)queue.removeFirst();
        if(next>0&&now>=next){
            if(!queue.isEmpty()&&queue.peekFirst()==displayed)queue.removeFirst();
            displayed=null;next=0;
        }
        if(next==0&&!queue.isEmpty()){
            displayed=queue.peekFirst();
            next=now+1900;
        }
        return displayed;
    }
    private Notice displayed;
    synchronized void reset(){
        queue.clear();history.clear();byId.clear();early.clear();revision++;next=0;displayed=null;
    }
}
