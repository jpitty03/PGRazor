package dev.pgrazor;

import java.util.Arrays;
import java.util.List;
import org.json.JSONArray;
import static dev.pgrazor.Hunt.*;

public final class HuntTest {
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    static NearbyItem item(int species,String id,int stat,Boolean shiny,Integer costume){
        NearbyData.Details own=new NearbyData.Details(NearbyData.Source.OWN_ENCOUNTER,null,null,
            NearbyData.Ivs.of(stat,stat,stat),shiny,null);
        NearbyData.NativeRow row=new NearbyData.NativeRow(id,species,null,costume,null,1,2,null,0,50000,own);
        return NearbyItem.loaded(new NearbyData.Row(row,NearbyData.Match.NONE,null,false));
    }
    public static void main(String[] args)throws Exception{
        Inventory bag=new Inventory();
        JSONArray a=new JSONArray("[{dex:415,atk:11,def:11,hp:11,shiny:false},{dex:25,atk:15,def:15,hp:15,shiny:true,background:'GO',size:'XXS'}]");
        for(String value:new String[]{"15.7","'15'","4294967311","-0.2","null","true"}){
            Inventory invalid=new Inventory();
            check(invalid.accept(0,2,false,a),"first valid chunk");
            check(!invalid.accept(1,2,true,new JSONArray("[{dex:415,atk:"+value+",def:15,hp:15}]")),"invalid IV "+value);
            check(invalid.captured==0,"rejected scan cannot qualify");
        }
        check(!new Inventory().accept(0,1,true,new JSONArray("[{dex:4294967297,atk:1,def:2,hp:3}]")),"wrapped species");
        check(new Inventory().accept(0,1,true,new JSONArray().put(new org.json.JSONObject()
            .put("dex",415L).put("atk",14L).put("def",15L).put("hp",15L))),"in-range long integers");
        JSONArray b=new JSONArray("[{dex:415,atk:14,def:14,hp:14,shiny:false},{dex:99,atk:1,def:1,hp:1}]");
        NearbyItem bee=item(415,"1",15,true,4),plain=item(25,"2",0,false,0),unknown=item(99,"3",-1,null,null);
        check(bag.accept(0,2,false,a),"first chunk");
        check(!matches(ACTIVE|MISSING,item(42,"4",5,false,null),bag),"partial snapshot");
        check(bag.accept(1,2,true,b),"final chunk");bag.captured=12;
        check(bag.size()==3&&bag.total==4&&bag.get(415).best==42&&bag.get(25).xxs==1&&bag.get(25).background==1,"aggregate");
        check(matches(ACTIVE|DUST|PERFECT|SHINY|COSTUME|UPGRADE|LOADED,bee,bag),"and conditions");
        check(!matches(ACTIVE|UPGRADE,item(415,"5",14,null,null),bag),"equal is not an upgrade");
        check(matches(ACTIVE|ZERO,plain,bag)&&!matches(ACTIVE|SHINY,plain,bag),"zero");
        check(matches(ACTIVE|MISSING_SHINY,bee,bag)&&!matches(ACTIVE|MISSING_SHINY,plain,bag),"missing shiny");
        for(int flag:new int[]{SHINY,MISSING_SHINY,ZERO,COSTUME,PERFECT,UPGRADE})
            check(!matches(ACTIVE|flag,unknown,bag),"unknown trait "+flag);
        check(matches(ACTIVE|MISSING,item(42,"4",5,false,null),bag)&&!matches(ACTIVE|MISSING,plain,bag),"absent");
        check(!new Inventory().accept(1,2,true,b)&&!new Inventory().accept(0,2,true,a),"out of order");
        check(!new Inventory().accept(0,1,true,new JSONArray("[{dex:1}]")),"incomplete stats");
        check(!new Inventory().accept(0,2,false,new JSONArray()),"empty non-final chunk");
        check(!new Inventory().accept(0,1,true,null),"missing rows");
        Inventory tail=new Inventory();
        check(tail.accept(0,2,false,a)&&tail.accept(1,2,true,new JSONArray()),"tag-only final chunk");
        check(tail.total==2&&tail.size()==2&&tail.get(415).best==33,"final chunk retains prior rows");
        check(!tail.accept(1,2,true,new JSONArray()),"duplicate final chunk");
        Inventory eggs=new Inventory();
        check(eggs.accept(0,1,true,new JSONArray())&&eggs.total==0&&eggs.size()==0,"egg-only scan");
        check(!matches(ACTIVE|MISSING,bee,eggs),"unpublished empty scan is unknown");
        eggs.captured=1;
        check(matches(ACTIVE|MISSING,bee,eggs),"completed egg-only scan has no species");
        NearbyData.Details details=new NearbyData.Details(NearbyData.Source.PROVIDER,null,null,null,true,100.0);
        NearbyItem report=NearbyItem.reported(new NearbyData.ProviderRecord("feed","record","1",415,null,null,1,2,
            null,50000,0,details),Arrays.asList("feed"));
        for(int flag:new int[]{LOADED,SHINY,PERFECT})check(!matches(ACTIVE|flag,report,null),"feed precision");
        Alerts alerts=new Alerts();
        NearbyItem anonymous=NearbyItem.reported(new NearbyData.ProviderRecord("feed","record",null,415,null,null,1,2,
            null,50000,0,details),Arrays.asList("feed"));
        check(alerts.fresh(Arrays.asList(anonymous),1000,true).size()==1,"initial report");
        check(alerts.fresh(Arrays.asList(bee),12000,true).isEmpty(),"same spawn loaded");
        check(alerts.fresh(Arrays.asList(item(415,"4",15,true,4)),23000,true).size()==1,"distinct encounter");
        alerts.clear();
        List<NearbyItem> all=Arrays.asList(bee,report,plain);
        check(alerts.fresh(all,1000,true).size()==2,"one alert per encounter");
        check(alerts.fresh(all,12000,true).isEmpty(),"repeat");
        alerts.clear();check(alerts.fresh(all,13000,false).size()==1,"stale map ignored");
        check(alerts.fresh(all,51000,true).isEmpty(),"expired");
        System.out.println("PASS smart hunt: inventory chunks, unknowns, traits, upgrades, identity and stale reports");
    }
}
