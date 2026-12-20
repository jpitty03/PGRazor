package dev.pgrazor;

import java.util.Arrays;
import org.json.JSONObject;

public class BattleFeedTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        check(BattleFeed.gymProgress(2,5,1,true).equals("Gyms won: 2 / 5 · Defenders: 1 placed"));
        check(BattleFeed.gymProgress(3,0,0,false).equals("Gyms won: 3 (no limit) · Defenders: off"));
        check(BattleFeed.hpFraction(0,100)==0f);
        check(BattleFeed.hpFraction(65,100)==0.65f);
        check(BattleFeed.hpFraction(200,150)==1f);
        check(BattleFeed.hpFraction(-1,100)<0&&BattleFeed.hpFraction(10,0)<0);
        check(BattleFeed.gymTitle(-1).equals("GYM BATTLE"));
        check(BattleFeed.gymTitle(0).endsWith("0 rounds done"));
        check(BattleFeed.gymTitle(1).endsWith("1 round done"));
        check(BattleFeed.gymTitle(2).endsWith("2 rounds done"));
        BattleFeed b=new BattleFeed();
        String start="{\"mode\":0,\"active\":true}";
        String sample="{\"battle\":\"raid\",\"me\":{\"dex\":1,\"shields\":2},\"foe\":{\"dex\":2,\"hp\":80,\"maxHp\":100},\"balls\":42}";
        b.accept("smart-battle",sample,0);
        check(b.frame(0)==null);
        b.accept("battle-scope",start,100);
        b.accept("aod-battle",sample,200);
        b.accept("battle-action","{\"mode\":0,\"action\":\"charged\"}",500);
        b.accept("aod-battle",sample.replace("80","73").replace("shields\":2","shields\":1"),1200);
        BattleFeed.Frame f=b.frame(1250);
        String log=Arrays.toString(f.log);
        check(f.bossPercent&&f.balls==42&&log.contains("−7%")&&log.contains("shield")&&log.contains("Charged"));
        check(b.frame(5300).me==null);
        b.accept("battle-ended","{\"mode\":0}",5400);
        check(b.frame(5400)==null);
        for(String type:new String[]{"gym","max","rocket","raid"}){
            b.accept("auto-"+type,"{\"phase\":\"battle\"}",6000);
            check(b.frame(6100).log.length==0);
            check(b.frame(6100).activityLabel().equals("Battling gym")==type.equals("gym"));
            b.accept("auto-"+type,"{\"phase\":\"done\"}",6200);
            check(b.frame(6200)==null);
        }
        b.accept("rocket-scope","{\"active\":true}",7000);
        check(b.frame(7000)!=null&&b.frame(20000)==null);
        AodCatches c=new AodCatches();
        c.add("{\"dex\":1,\"iv\":[16,2,0]}",0);
        check(c.current(0)==null);
        c.add("{\"dex\":1,\"iv\":[15,15,15],\"shiny\":true}",10);
        check(c.current(10).label(new JSONObject("{\"1\":\"Bulbasaur\"}")).contains("★ Bulbasaur  ·  100% IV"));
        c.add("{\"dex\":2,\"iv\":[15,14,15]}",1000);
        check(c.current(1010).dex==1&&c.current(2010).label(null).contains("97.8%"));
        check(c.current(4010)==null);
        c.add("{\"dex\":2,\"iv\":[15,14,15]}",4100);
        c.reset();
        check(c.current(4200)==null&&c.size()==0);
        c.transfer("aod-transfer","{\"id\":\"12\",\"state\":\"transferred\"}");
        for(int id=10;id<=20;id++){
            String data="{\"dex\":25,\"cp\":456,\"iv\":[15,13,14],\"caughtId\":\""+id+"\"}";
            c.add(data,id);c.add(data,id);
        }
        check(c.size()==11&&c.current(20000)==null);
        check(c.entry(2).status().equals("Transferred")&&c.entry(1).status().equals("Not transferred"));
        c.transfer("transfer-kept","{\"id\":\"11\"}");
        c.transfer("transfer-requested","{\"id\":\"10\"}");
        check(c.entry(1).status().equals("Kept")&&c.entry(0).status().equals("Transfer pending"));
        c.transfer("transfer-confirmed","{\"id\":\"10\"}");
        c.transfer("transfer-error","{\"id\":\"10\"}");
        check(c.entry(0).status().equals("Transferred"));
        AodCatches restored=new AodCatches();
        restored.restore(c.checkpoint());
        check(restored.size()==11&&restored.entry(0).status().equals("Transferred"));
        check(restored.entry(1).cp==456&&restored.entry(1).def==13&&restored.entry(1).percent().equals("93.3%"));
        c.reset();check(c.size()==0);
        System.out.println("AOD catch history passed");
    }
}
