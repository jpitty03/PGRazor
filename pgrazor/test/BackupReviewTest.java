package dev.pgrazor;

import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

public class BackupReviewTest {
    static void check(boolean value,String name){if(!value)throw new AssertionError(name);}
    interface Action {void run()throws Exception;}
    static void rejects(Action action)throws Exception{
        try{action.run();throw new AssertionError("Unexpected acceptance");}
        catch(IOException|JSONException expected){}
    }
    static JSONObject doc()throws Exception{
        JSONObject groups=new JSONObject();
        for(String key:BackupReview.SCOPES)groups.put(key,new JSONObject());
        return new JSONObject().put("format","PGRazor settings").put("version",1).put("speedKmh",5)
            .put("settings",new JSONObject()).put("preferences",groups);
    }
    static JSONObject group(JSONObject root,String key)throws Exception{return root.getJSONObject("preferences").getJSONObject(key);}
    static JSONObject place(String name,String id)throws Exception{
        return new JSONObject().put("name",name).put("id",id).put("latitude",1).put("longitude",-2).put("folder","Places");
    }
    static void places(JSONObject root,JSONArray data)throws Exception{group(root,BackupReview.FAVORITES).put("places",data.toString());}
    static JSONObject read(String data)throws Exception{
        return BackupReview.read(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
    }
    public static void main(String[] args)throws Exception{
        JSONObject oldBackup=doc(),current=doc();
        oldBackup.getJSONObject("settings").put("transferProtect","63");
        current.getJSONObject("settings").put("transferProtect","63").put("transferShinyMinIv","90");
        BackupReview legacy=new BackupReview(current,oldBackup);
        check(legacy.changes.get(BackupReview.SETTINGS)==2,"legacy protection change offered");
        check(!oldBackup.getJSONObject("settings").has("transferShinyMinIv"),"preview leaves selected bytes unchanged");
        JSONObject restored=legacy.selected(current,Collections.singleton(BackupReview.SETTINGS),BackupReview.Places.KEEP);
        check(restored.getJSONObject("settings").getString("transferShinyMinIv").equals("0"),"restore legacy keep-every-shiny default");
        check(legacy.selected(current,Collections.emptySet(),BackupReview.Places.KEEP).getJSONObject("settings").length()==0,"unchecked legacy feature remains unchanged");
        current.getJSONObject("settings").put("transferShinyMinIv","0");
        check(new BackupReview(current,oldBackup).changes.get(BackupReview.SETTINGS)==1,"legacy protection mask changes independently");
        check(restored.getJSONObject("settings").getString("transferProtect").equals("67519"),"costume, shadow, Max and Meltan migrate");
        current.getJSONObject("settings").put("transferProtect","67519");
        check(!new BackupReview(current,oldBackup).changes.containsKey(BackupReview.SETTINGS),"legacy default already applied");
        oldBackup.getJSONObject("settings").put("transferShinyMinIv","75");
        check(new BackupReview(current,oldBackup).selected(current,Collections.singleton(BackupReview.SETTINGS),BackupReview.Places.KEEP)
            .getJSONObject("settings").getString("transferShinyMinIv").equals("75"),"explicit cutoff retained");
        oldBackup.getJSONObject("settings").remove("transferProtect");
        oldBackup.getJSONObject("settings").remove("transferShinyMinIv");
        check(!new BackupReview(current,oldBackup).backup.getJSONObject("settings").has("transferShinyMinIv"),"unrelated backup leaves cutoff alone");
        JSONObject local=doc(),incoming=doc();
        JSONObject withRoute=doc();
        SettingsBackupRules.putRoutes(withRoute,Collections.singletonList(new GpxRoute("Walk",new double[][]{{1,2}})));
        BackupReview routes=new BackupReview(local,withRoute);
        check(routes.changes.containsKey(SettingsBackupRules.ROUTES),"offer GPX section");
        check(SettingsBackupRules.routes(routes.selected(local,Collections.singleton(SettingsBackupRules.ROUTES),BackupReview.Places.KEEP)).size()==1,"apply GPX");
        check(SettingsBackupRules.routes(routes.selected(local,Collections.emptySet(),BackupReview.Places.KEEP)).isEmpty(),"omit GPX");
        String map="pgrazor-map";
        group(local,map).put("Stops",true).put("Gyms",true);
        group(incoming,map).put("Stops",false).put("Raids",true);
        incoming.put("speedKmh",9.3).getJSONObject("settings").put("darkTheme","true");
        places(local,new JSONArray().put(place("Park","a")).put(place("Beach","b")));
        places(incoming,new JSONArray().put(place("park","c")).put(place("New name","b")).put(place("Tower","d")));
        String payload=incoming.toString();
        BackupReview review=new BackupReview(local,read(payload));
        check(review.changes.get(map)==2 && review.changes.size()==3,"changed sections");
        check(review.duplicates==2 && review.added==1 && review.saved==2 && review.offered==3,"collisions");
        JSONObject selected=review.selected(local,Collections.singleton(map),BackupReview.Places.MERGE);
        check(!group(selected,map).has("Gyms")&&!group(selected,map).getBoolean("Stops"),"no writes for omitted keys");
        check(selected.getJSONObject("settings").length()==0&&selected.getDouble("speedKmh")==5,"unchecked settings and speed");
        JSONArray merged=new JSONArray(group(selected,BackupReview.FAVORITES).getString("places"));
        check(merged.length()==3&&merged.getJSONObject(2).getString("name").equals("Tower")&&merged.getJSONObject(0).getString("name").equals("Park"),"preserve original");
        check(!review.selected(local,Collections.emptySet(),BackupReview.Places.KEEP).getJSONObject("preferences").has(BackupReview.FAVORITES),"keep");
        JSONObject changed=new JSONObject(local.toString());places(changed,new JSONArray());
        rejects(()->review.selected(changed,review.changes.keySet(),BackupReview.Places.REPLACE));
        group(changed,map).put("Stops",false);
        rejects(()->review.selected(changed,Collections.singleton(map),BackupReview.Places.KEEP));
        changed.put("speedKmh",12);
        rejects(()->review.selected(changed,Collections.singleton(BackupReview.SPEED),BackupReview.Places.KEEP));
        check(review.selected(changed,Collections.emptySet(),BackupReview.Places.KEEP).getDouble("speedKmh")==12,"ignore unselected changes");
        check(!new BackupReview(local,doc()).hasFavorites(),"absent list");
        places(incoming,new JSONArray());
        BackupReview empty=new BackupReview(local,incoming);
        check(empty.hasFavorites()&&empty.added==0,"explicit empty list");
        check(group(empty.selected(local,Collections.emptySet(),BackupReview.Places.REPLACE),BackupReview.FAVORITES).getString("places").equals("[]"),"clear");
        JSONArray full=new JSONArray();
        for(int i=0;i<SavedPlaces.LIMIT-1;i++)full.put(place("local"+i,"l"+i));
        places(local,full);
        BackupReview capped=new BackupReview(local,read(payload));
        check(capped.added==1&&capped.overflow==2,"capacity");
        rejects(()->read(payload+"{}"));
        rejects(()->read("[]"));
        rejects(()->read(payload.substring(0,payload.length()-5)));
        rejects(()->BackupReview.read(new ByteArrayInputStream(new byte[]{(byte)0xff})));
        rejects(()->BackupReview.read(new ByteArrayInputStream(new byte[BackupReview.LIMIT+1])));
        group(incoming,BackupReview.FAVORITES).put("places","[] trailing");
        rejects(()->read(incoming.toString()));
        System.out.println("PASS: preview, selection, stale edits, Favorites collisions, empty and missing lists, limits and malformed input");
    }
}
