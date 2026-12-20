package dev.pgrazor;

import java.util.ArrayDeque;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Only retain what the short-lived AOD notice displays. */
final class AodCatches {
    private final ArrayDeque<Notice> queue=new ArrayDeque<>();
    private long next;
    static final class Notice {
        final int dex, sum;
        final boolean shiny;
        final long at;
        Notice(int dex,int sum,boolean shiny,long at){
            this.dex=dex;this.sum=sum;this.shiny=shiny;this.at=at;
        }
        String label(JSONObject names){
            String fallback="#"+dex;
            String name=names==null?fallback:names.optString(String.valueOf(dex),fallback);
            String iv=sum==45?"100%":String.format(Locale.US,"%.1f%%",100.0*sum/45);
            return "Caught "+(shiny?"★ ":"")+name+"  ·  "+iv+" IV";
        }
    }
    synchronized void add(String detail,long now){
        if(detail==null)return;
        try{
            JSONObject o=new JSONObject(detail);
            int dex=o.getInt("dex");
            JSONArray iv=o.getJSONArray("iv");
            if(dex<=0||iv.length()!=3)return;
            int sum=0;
            for(int i=0;i<3;i++){
                int stat=iv.getInt(i);
                if(stat<0||stat>15)return;
                sum+=stat;
            }
            if(queue.size()==5)queue.removeFirst();
            queue.addLast(new Notice(dex,sum,o.optBoolean("shiny"),now));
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
    synchronized void reset(){queue.clear();next=0;displayed=null;}
}
