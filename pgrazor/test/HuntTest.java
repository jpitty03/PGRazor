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
        for(String value:new String[]{"15.7","'15'","4294967311","-0.2","null","true"}){
            Inventory invalid=new Inventory();
            check(invalid.accept(0,2,false,a),"first valid chunk");
            check(!invalid.accept(1,2,true,new JSONArray("[{dex:415,atk:"+value+",def:15,hp:15}]")),"invalid IV "+value);
            check(invalid.captured==0,"rejected scan cannot qualify");
        }
        check(!new Inventory().accept(0,1,true,new JSONArray("[{dex:4294967297,atk:1,def:2,hp:3}]")),"wrapped species");
        check(new Inventory().accept(0,1,true,new JSONArray().put(new org.json.JSONObject()
            .put("dex",415L).put("atk",14L).put("def",15L).put("hp",15L))),"in-range long integers");
        check(!new Inventory().accept(0,1,true,new JSONArray()),"empty scan");
        NearbyData.Details details=new NearbyData.Details(NearbyData.Source.PROVIDER,null,null,null,true,100.0);
        NearbyItem report=NearbyItem.reported(new NearbyData.ProviderRecord("feed","record","1",415,null,null,1,2,
            null,50000,0,details),Arrays.asList("feed"));
        for(int flag:new int[]{LOADED,SHINY,PERFECT})check(!matches(ACTIVE|flag,report,null),"feed precision");
        Alerts alerts=new Alerts();
        List<NearbyItem> all=Arrays.asList(bee,report,plain);
        check(alerts.fresh(all,1000,true).size()==2,"one alert per encounter");
        check(alerts.fresh(all,12000,true).isEmpty(),"repeat");
        alerts.clear();check(alerts.fresh(all,13000,false).size()==1,"stale map ignored");
        check(alerts.fresh(all,51000,true).isEmpty(),"expired");
        NearbyItem anonymous=NearbyItem.reported(new NearbyData.ProviderRecord("feed","record",null,415,null,null,1,2,
            null,50000,0,details),Arrays.asList("feed"));
        NearbyData.Details nearDetails=new NearbyData.Details(NearbyData.Source.OWN_ENCOUNTER,null,null,
            NearbyData.Ivs.of(15,15,15),true,null);
        NearbyData.NativeRow nearRow=new NearbyData.NativeRow("6",415,null,4,null,1.00004,2.00004,null,0,50000,nearDetails);
        NearbyItem loadedNear=NearbyItem.loaded(new NearbyData.Row(nearRow,NearbyData.Match.NONE,null,false));
        Alerts transition=new Alerts();
        check(transition.fresh(Arrays.asList(anonymous),1000,true).size()==1,"anonymous feed alert");
        check(transition.fresh(Arrays.asList(loadedNear),12000,true).isEmpty(),"loaded encounter after anonymous feed alert");
        NearbyItem loadedOther=item(415,"11",15,true,4);
        check(transition.fresh(Arrays.asList(loadedOther),22000,true).size()==1,"new loaded spawn after feed alias match");
        NearbyData.NativeRow noIdRow=new NearbyData.NativeRow(null,415,null,4,null,1.00004,2.00004,null,0,50000,nearDetails);
        NearbyItem loadedNoId=NearbyItem.loaded(new NearbyData.Row(noIdRow,NearbyData.Match.NONE,null,false));
        Alerts noId=new Alerts();
        check(noId.fresh(Arrays.asList(anonymous),1000,true).size()==1,"feed alert before id-less loaded row");
        check(noId.fresh(Arrays.asList(loadedNoId),12000,true).isEmpty(),"id-less loaded encounter after anonymous feed alert");
        NearbyData.NativeRow firstRow=new NearbyData.NativeRow("7",415,null,4,null,1,2,null,0,90000,nearDetails);
        NearbyItem loadedFirst=NearbyItem.loaded(new NearbyData.Row(firstRow,NearbyData.Match.NONE,null,false));
        Alerts reverse=new Alerts();
        check(reverse.fresh(Arrays.asList(loadedFirst),1000,true).size()==1,"loaded encounter alert");
        check(reverse.fresh(Arrays.asList(anonymous),12000,true).isEmpty(),"anonymous feed after loaded encounter alert");
        NearbyItem anonymousOther=NearbyItem.reported(new NearbyData.ProviderRecord("feed","record",null,415,null,null,1.00008,2.00008,
            null,50000,0,details),Arrays.asList("feed"));
        check(reverse.fresh(Arrays.asList(anonymousOther),22000,true).size()==1,"new feed spawn after loaded alias match");
        NearbyData.NativeRow longRow=new NearbyData.NativeRow("10",415,null,4,null,1.00004,2.00004,null,0,90000,nearDetails);
        NearbyItem loadedLong=NearbyItem.loaded(new NearbyData.Row(longRow,NearbyData.Match.NONE,null,false));
        Alerts retained=new Alerts();
        check(retained.fresh(Arrays.asList(anonymous),1000,true).size()==1,"anonymous alert before retained id");
        check(retained.fresh(Arrays.asList(loadedLong),12000,true).isEmpty(),"loaded alias match");
        check(retained.fresh(Arrays.asList(loadedLong),60000,true).isEmpty(),"loaded id retained after feed alias expires");
        Alerts distinct=new Alerts();
        check(distinct.fresh(Arrays.asList(loadedFirst),1000,true).size()==1,"first distinct loaded alert");
        check(distinct.fresh(Arrays.asList(loadedOther),12000,true).size()==1,"second distinct loaded alert");
        NearbyItem trustedFeed=NearbyItem.reported(new NearbyData.ProviderRecord("feed","record","20",415,null,null,1,2,
            null,50000,0,details),Arrays.asList("feed"));
        Alerts trusted=new Alerts();
        check(trusted.fresh(Arrays.asList(trustedFeed),1000,true).size()==1,"trusted feed alert");
        check(trusted.fresh(Arrays.asList(loadedOther),12000,true).size()==1,"different trusted id after feed alert");
        Alerts trustedReverse=new Alerts();
        check(trustedReverse.fresh(Arrays.asList(loadedOther),1000,true).size()==1,"trusted loaded alert");
        check(trustedReverse.fresh(Arrays.asList(trustedFeed),12000,true).size()==1,"different trusted id after loaded alert");
        Alerts trustedNoId=new Alerts();
        check(trustedNoId.fresh(Arrays.asList(trustedFeed),1000,true).size()==1,"trusted feed alert before id-less loaded");
        check(trustedNoId.fresh(Arrays.asList(loadedNoId),12000,true).isEmpty(),"trusted feed to id-less loaded");
        NearbyItem longFeed=NearbyItem.reported(new NearbyData.ProviderRecord("feed","record",null,415,null,null,1,2,
            null,3600000,0,details),Arrays.asList("feed"));
        NearbyData.NativeRow noEndRow=new NearbyData.NativeRow(null,415,null,4,null,1.00004,2.00004,null,0,0,nearDetails);
        NearbyItem loadedNoEnd=NearbyItem.loaded(new NearbyData.Row(noEndRow,NearbyData.Match.NONE,null,false));
        Alerts aliasExpiry=new Alerts();
        check(aliasExpiry.fresh(Arrays.asList(longFeed),1000,true).size()==1,"long feed alert");
        check(aliasExpiry.fresh(Arrays.asList(loadedNoEnd),700000,true).size()==1,"feed alias capped at ten minutes");
        NearbyData.NativeRow farRow=new NearbyData.NativeRow("30",415,null,4,null,1.0002,2.0002,null,0,50000,nearDetails);
        NearbyItem far=NearbyItem.loaded(new NearbyData.Row(farRow,NearbyData.Match.NONE,null,false));
        Alerts radius=new Alerts();
        check(radius.fresh(Arrays.asList(anonymous),1000,true).size()==1,"alias radius baseline");
        check(radius.fresh(Arrays.asList(far),12000,true).size()==1,"outside alias radius");
        NearbyData.NativeRow otherRow=new NearbyData.NativeRow("31",25,null,4,null,1,2,null,0,50000,nearDetails);
        NearbyItem otherSpecies=NearbyItem.loaded(new NearbyData.Row(otherRow,NearbyData.Match.NONE,null,false));
        check(radius.fresh(Arrays.asList(otherSpecies),22000,true).size()==1,"different species after alias");
        check(Hunt.ALL==(Hunt.ACTIVE|Hunt.LOADED|Hunt.SHINY|Hunt.COSTUME|Hunt.PERFECT|Hunt.ZERO|Hunt.DUST|Hunt.MISSING|Hunt.UPGRADE|Hunt.ALERT|Hunt.MISSING_SHINY),"ALL covers every hunt flag");
        check(Hunt.sanitizeGoal(-3)==0&&Hunt.sanitizeGoal(42)==42&&Hunt.sanitizeGoal(99999)==Hunt.MAX_GOAL,"goal sanitize bounds");
        check(Hunt.goalLine(3,40,0,60000,60000).equals("3 caught, 40 encountered since this hunt began."),"goal line without goal keeps catches separate");
        check(Hunt.goalLine(3,40,5,60000,60000).equals("Goal: 5 caught. 3 caught, 40 encountered since this hunt began."),"goal line unmet");
        check(Hunt.goalLine(5,40,5,60000,60000).startsWith("Goal reached: 5 caught."),"goal line met");
        check(Hunt.goalLine(5,40,5,10000,60000).contains("at least 5 caught"),"goal line partial coverage is a lower bound");
        check(Hunt.sanitizeDustGoal(-1)==0&&Hunt.sanitizeDustGoal(50000)==50000&&Hunt.sanitizeDustGoal(99999999)==Hunt.MAX_DUST_GOAL,"dust goal sanitize bounds");
        check(Hunt.dustLine(1200,300,0,60000,60000).equals("1200 earned, 300 spent, 900 net since this hunt began."),"dust line separates earned spent net");
        check(Hunt.dustLine(300,1200,0,60000,60000).equals("300 earned, 1200 spent, -900 net since this hunt began."),"dust line negative net stays honest");
        check(Hunt.dustLine(1200,300,1000,60000,60000).startsWith("Dust goal reached: 1000 earned."),"dust line goal met on earned");
        check(Hunt.dustLine(900,300,1000,60000,60000).startsWith("Dust goal: 1000 earned."),"dust line goal unmet");
        check(Hunt.dustLine(1200,300,0,10000,60000).startsWith("Measured part only: "),"dust line partial coverage labelled");
        Inventory forms=new Inventory();
        JSONArray fr=new JSONArray("[{dex:26,atk:1,def:1,hp:1,form:'RAICHU_ALOLA'},{dex:26,atk:1,def:1,hp:1,form:'raichu_alola'},{dex:26,atk:1,def:1,hp:1,form:''},{dex:26,atk:1,def:1,hp:1,form:'RAICHU_NORMAL'},{dex:26,atk:1,def:1,hp:1}]");
        check(forms.accept(0,1,true,fr),"form chunk");
        check(forms.get(26).formsText().equals("RAICHU_ALOLA ×2 · default ×2 · form unknown ×1"),"form buckets: named, default, unknown");
        check(bag.get(415).formsText().equals("form unknown ×2"),"rows without a form field stay unknown");
        check(Hunt.goalLine(3,40,0,10000,60000).equals("at least 3 caught, 40 encountered since this hunt began."),"goal line no-goal partial coverage is a lower bound");
        NearbyItem.Fort kecFort=new NearbyItem.Fort(NearbyItem.Fort.Type.STOP,1,2,"feed");
        kecFort.id="stop:kec";kecFort.kecleonUntil=50000;
        check(kecFort.kecleonActive(49999)&&!kecFort.kecleonActive(50000)&&!kecFort.kecleonActive(50001),"kecleon active strictly before expiry");
        NearbyItem kecItem=NearbyItem.place(kecFort,1000);
        NearbyItem.KecleonSeen kecSeen=new NearbyItem.KecleonSeen();
        check(kecSeen.fresh(Arrays.asList(kecItem),1000).size()==1,"kecleon alert first seen");
        check(kecSeen.fresh(Arrays.asList(kecItem),12000).isEmpty(),"kecleon alert not repeated");
        check(kecSeen.fresh(Arrays.asList(kecItem),50000).isEmpty(),"expired kecleon not alerted");
        kecFort.kecleonUntil=90000;
        check(kecSeen.fresh(Arrays.asList(kecItem),51000).size()==1,"kecleon with new expiry alerts again");
        kecFort.kecleonUntil=0;
        check(kecSeen.fresh(Arrays.asList(kecItem),52000).isEmpty(),"stop without kecleon never alerts");
        System.out.println("PASS smart hunt: inventory chunks, unknowns, traits, upgrades, identity and stale reports");
    }
}
