package dev.pgrazor;

import java.util.ArrayDeque;
import java.util.Locale;
import org.json.JSONObject;

/** One battle at a time. Only observed actions enter the log, never tactical predictions. */
final class BattleFeed {
    private static final long EXPIRE=12000, FRESH=4000;
    private String kind="", message="";
    private long started, seen, sampleAt, lastActionAt, lastEnd=-1;
    private JSONObject sample;
    private final ArrayDeque<String> lines=new ArrayDeque<>();
    private String lastAction="";

    static float hpFraction(int hp,int max){
        return hp<0||max<=0?-1f:Math.min(hp,max)/(float)max;
    }
    static String gymTitle(int rounds){
        return rounds<0?"GYM BATTLE":"GYM BATTLE  ·  "+rounds+(rounds==1?" round done":" rounds done");
    }
    static String gymProgress(int won,int limit,int placed,boolean deploy){
        return "Gyms won: "+won+(limit>0?" / "+limit:" (no limit)")+" · Defenders: "+(deploy?placed+" placed":"off");
    }
    static String clock(long ms){
        return String.format(Locale.US,"%02d:%02d",ms/60000,(ms/1000)%60);
    }
    private static String mode(int id){
        return id==0?"raid":id==1?"gym":id==2?"max":"";
    }
    private void end(long now){
        kind=message=lastAction="";
        lines.clear();sample=null;lastEnd=now;
    }
    synchronized void reset(){end(0);lastEnd=-1;}
    private void note(long now,String text){
        if(text.isEmpty()||(text.equals(lastAction)&&now-lastActionAt<950))return;
        lastAction=text;lastActionAt=now;
        lines.addFirst(clock(now-started)+"   "+text);
        if(lines.size()>4)lines.removeLast();
    }
    private void changes(long now,String key,String who,JSONObject next){
        JSONObject a=sample==null?null:sample.optJSONObject(key), b=next.optJSONObject(key);
        if(a==null||b==null||now-sampleAt>FRESH)return;
        if(a.optInt("dex")!=b.optInt("dex")){note(now,who+" switched Pokémon");return;}
        int old=a.optInt("shields",-1), left=b.optInt("shields",-1);
        if(left>=0&&old>left)note(now,who+" used a shield");
        int hp=b.optInt("hp",-1),max=b.optInt("maxHp");
        if(hp<0||max<=0||max!=a.optInt("maxHp"))return;
        int lost=a.optInt("hp")-hp;
        if(lost>0)note(now,who+"  −"+lost+(percent(key,max)?"%":" HP")+(hp==0?" · Fainted":""));
    }
    private boolean percent(String key,int max){
        return "foe".equals(key)&&max==100&&("raid".equals(kind)||"max".equals(kind));
    }
    synchronized void accept(String event,String json,long now){
        if(event==null||json==null||!json.startsWith("{"))return;
        boolean auto=event.equals("auto-raid")||event.equals("auto-max")||event.equals("auto-gym")||event.equals("auto-rocket");
        boolean scope=event.equals("battle-scope")||event.equals("rocket-scope");
        boolean action=event.equals("battle-action")||event.equals("rocket-action");
        boolean fallback=event.equals("smart-battle");
        if(fallback&&(kind.isEmpty()||(sample!=null&&now-sampleAt<1500)))return;
        boolean live=fallback||event.equals("aod-battle");
        if(!auto&&!scope&&!action&&!live&&!event.equals("battle-ended")&&!event.equals("battle-dodge-cue"))return;
        try{
            JSONObject o=new JSONObject(json);
            String type=auto?event.substring(5):live?o.optString("battle"):
                event.startsWith("rocket-")?"rocket":mode(o.optInt("mode",-1));
            if(!type.matches("raid|rocket|gym|max|training"))return;
            String phase=o.optString("phase");
            if(auto&&(o.has("detail")||phase.equals("diagnostic")||phase.isEmpty()))return;
            if(event.equals("battle-ended")||(scope&&!o.optBoolean("active"))||(auto&&!phase.equals("battle"))){
                if(type.equals(kind))end(now);
                return;
            }
            if(action&&(!o.has("action")||!o.optBoolean("accepted",true)))return;
            if(live&&(!o.has("me")||!o.has("foe")))return;
            if(!scope&&!auto&&kind.isEmpty()&&lastEnd>=0&&now-lastEnd<1500)return;
            if(!kind.isEmpty()&&!type.equals(kind)&&!scope&&!auto)return;
            if(!type.equals(kind)||now-seen>EXPIRE){
                end(now);kind=type;started=now;
            }
            seen=now;
            if(auto)message=o.optString("message");
            if(live){
                changes(now,"me","You",o);changes(now,"foe","Opponent",o);
                sample=o;sampleAt=now;
            }else if(action){
                switch(o.optString("action")){
                    case "quick":note(now,"You · Fast attack");break;
                    case "charged":note(now,"You · Charged attack");break;
                    case "shield":note(now,"You · Shield activated");break;
                    case "dodge":note(now,"You · Dodge");break;
                    case "max-attack":note(now,"You · Max attack");break;
                    case "max-orb-move":note(now,"Moving toward a Max Orb");break;
                }
            }else if(event.equals("battle-dodge-cue"))note(now,"Incoming attack");
        }catch(org.json.JSONException ignored){}
    }

    static final class Frame {
        String title,elapsed,message;
        boolean gym;
        String activityLabel(){
            if(gym)return "Battling gym";
            return "Battling · "+title;
        }
        String[] log;
        JSONObject me,foe;
        boolean bossPercent;
        int balls=-1;
    }
    synchronized Frame frame(long now){
        if(kind.isEmpty())return null;
        if(now<seen||now-seen>EXPIRE){end(now);return null;}
        Frame f=new Frame();
        f.gym="gym".equals(kind);
        f.title=kind.equals("rocket")?"TEAM GO ROCKET":kind.toUpperCase(Locale.US)+" BATTLE";
        f.elapsed=clock(now-started);f.message=message;
        f.log=lines.toArray(new String[0]);
        if(sample!=null&&now-sampleAt<=FRESH){
            f.me=sample.optJSONObject("me");f.foe=sample.optJSONObject("foe");
            f.bossPercent=f.foe!=null&&percent("foe",f.foe.optInt("maxHp"));
            f.balls=sample.optInt("balls",-1);
        }
        return f;
    }
}
