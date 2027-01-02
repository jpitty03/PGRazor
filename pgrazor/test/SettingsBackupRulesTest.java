import dev.pgrazor.SettingsBackupRules;
import dev.pgrazor.SavedPlaces;
import dev.pgrazor.AutoRocketPreferences;
import dev.pgrazor.BerryPriority;
import dev.pgrazor.MapTapSequence;
import dev.pgrazor.GpxRoute;
import dev.pgrazor.GpxStore;
import java.io.File;
import java.nio.file.*;
import java.util.*;
import org.json.*;

public class SettingsBackupRulesTest {
    private static JSONObject valid()throws Exception{
        return new JSONObject().put("format","PGRazor settings").put("version",1).put("speedKmh",9.3)
            .put("settings",new JSONObject().put("autoDismiss","true").put("transferProtect","63"))
            .put("preferences",new JSONObject().put("pgrazor-overlays",new JSONObject().put("vgp.fx",0.8)));
    }
    private static void rejects(JSONObject value)throws Exception{
        try{SettingsBackupRules.validate(value);}catch(JSONException expected){return;}throw new AssertionError("Accepted invalid backup");
    }
    private static void favoriteCapacity() throws Exception {
        android.content.Context context = new android.content.Context(null);
        SavedPlaces library = new SavedPlaces(context);
        List<SavedPlaces.Entry> rows = new ArrayList<>();
        for (int i = 0; i <= 200; i++)
            rows.add(new SavedPlaces.Entry(String.format(Locale.US, "%03d", i) + "\"".repeat(37),
                    89.12345678901234, -179.12345678901234, "\\".repeat(40)));
        if (library.addAll(rows.subList(0, 50)).added != 50) throw new AssertionError("old library");
        SavedPlaces.Added result = library.addAll(rows);
        if (result.added != 150 || result.duplicates != 50 || result.full != 1) throw new AssertionError("import counts");
        SavedPlaces.Snapshot snapshot = new SavedPlaces(context).read();
        if (snapshot.damaged || snapshot.entries.size() != 200 || !snapshot.entries.get(199).name.equals(rows.get(199).name))
            throw new AssertionError("full Favorites library did not reload");
        try { library.add(rows.get(200)); throw new AssertionError("accepted 201st favorite"); }
        catch (IllegalArgumentException expected) { if (!expected.getMessage().contains("200")) throw expected; }
        String encoded = context.places.getString("places", "");
        JSONObject backup = valid();
        JSONObject group = new JSONObject().put("places", encoded);
        backup.getJSONObject("preferences").put("pgrazor-saved-places-v1", group);
        SettingsBackupRules.validate(new JSONObject(backup.toString()));
        JSONArray extra = new JSONArray(encoded);
        extra.put(new JSONObject().put("id", "extra").put("name", "extra").put("latitude", 0).put("longitude", 0));
        group.put("places", extra.toString());
        rejects(backup);
        if (!library.remove(rows.get(199).id)) throw new AssertionError("remove at capacity");
        library.add(rows.get(200));
        if (library.read().entries.size() != 200) throw new AssertionError("refill");
    }
    private static void rocketCatchFilter()throws Exception{
        StringJoiner ids=new StringJoiner(",");
        for(int id=1;id<=AutoRocketPreferences.MAX_SPECIES;id++)ids.add(String.valueOf(id));
        for(String selection:new String[]{"","1,4,25",ids.toString()}){
            AutoRocketPreferences original=new AutoRocketPreferences();
            original.species=selection;
            original.skipTargetSpins=true;
            Properties saved=new Properties();
            original.write(saved);
            // Exercise the export allowlist too. An omitted key never reaches validation.
            JSONObject backup=valid(), settings=backup.getJSONObject("settings");
            for(String key:SettingsBackupRules.SETTINGS)if(saved.containsKey(key))settings.put(key,saved.getProperty(key));
            if(!SettingsBackupRules.removeInvalid(backup).isEmpty())throw new AssertionError("Dropped Auto Rocket setting");
            JSONObject parsed=new JSONObject(backup.toString());
            SettingsBackupRules.validate(parsed);
            if(!"true".equals(parsed.getJSONObject("settings").optString("autoRocketSkipTargetSpins","missing")))
                throw new AssertionError("Lost Auto Rocket skip spins setting");
            if(!selection.equals(parsed.getJSONObject("settings").optString("autoRocketSpecies","missing")))
                throw new AssertionError("Lost Auto Rocket catch filter: "+selection);
        }
        String tooMany=ids.add(String.valueOf(AutoRocketPreferences.MAX_SPECIES+1)).toString();
        for(String invalid:new String[]{"0","2001","1,,4","25,abc",tooMany}){
            JSONObject backup=valid();
            backup.getJSONObject("settings").put("autoRocketSpecies",invalid);
            rejects(backup);
        }
    }
    private static JSONObject withRoutes(Object routes)throws Exception{return valid().put("gpxRoutes",routes);}
    private static JSONObject route(Object name,Object points)throws Exception{return new JSONObject().put("name",name).put("points",points);}
    private static void savedRoutes()throws Exception{
        if(!SettingsBackupRules.routes(valid()).isEmpty())throw new AssertionError("A backup made before routes were included has none");
        // Export, through the file text, and back.
        double[][] path={{52.123456789012,-0.5},{-90,180},{1e-7,-0.0}};
        JSONObject backup=valid();
        List<String> skipped=SettingsBackupRules.putRoutes(backup,Arrays.asList(new GpxRoute("Park \"loop\" é",path),new GpxRoute("Beach",new double[][]{{1,2}}),new GpxRoute("BEACH",new double[][]{{3,4}})));
        if(!skipped.equals(Arrays.asList("BEACH")))throw new AssertionError("Duplicate name is left out and named: "+skipped);
        JSONObject read=new JSONObject(backup.toString(2));SettingsBackupRules.validate(read);
        List<GpxRoute> routes=SettingsBackupRules.routes(read);
        if(routes.size()!=2||!routes.get(0).name.equals("Park \"loop\" é")||routes.get(1).points()[0][1]!=2)throw new AssertionError("Routes changed");
        for(int i=0;i<path.length;i++)for(int j=0;j<2;j++)if(routes.get(0).points()[i][j]!=path[i][j])throw new AssertionError("Point changed");
        JSONArray labels=new JSONArray().put("Stop 3").put("").put("Stop 1");
        JSONObject marked=new JSONObject(backup.toString());
        marked.put("gpxStopNames",new JSONObject().put(routes.get(0).name,labels));
        List<GpxRoute> named=SettingsBackupRules.routes(marked);
        JSONObject roundtrip=valid();
        SettingsBackupRules.putRoutes(roundtrip,named);
        GpxRoute restored=SettingsBackupRules.routes(new JSONObject(roundtrip.toString(2))).get(0);
        if(!restored.pointName(0).equals("Stop 3")||!restored.pointName(1).isEmpty()||!restored.pointName(2).equals("Stop 1"))
            throw new AssertionError("Lost marked stops in backup");
        File root=Files.createTempDirectory("pgrazor-marked-routes").toFile(),folder=new File(root,"pgrazor-gpx-routes-v1");
        try{
            GpxStore store=new GpxStore(new android.content.Context(root));
            GpxStore.Entry original=store.save(routes.get(0));
            store.restore(Collections.singletonList(restored)).rollback();
            if(store.list().size()!=1||!store.load(original.id).pointName(0).isEmpty())
                throw new AssertionError("Rollback must retain the original route");
            store.restore(Collections.singletonList(restored)).commit();
            store.restore(Collections.singletonList(routes.get(0))).commit();
            if(store.list().size()!=1||!store.load(store.list().get(0).id).pointName(0).equals("Stop 3"))
                throw new AssertionError("Restore must add labels and older backups must not drop them");
        }finally{
            File[] files=folder.listFiles();if(files!=null)for(File f:files)f.delete();folder.delete();root.delete();
        }
        labels.put(0,false);rejects(marked);
        labels.put(0,"Stop 3");labels.put("extra");rejects(marked);
        rejects(valid().put("gpxStopNames",new JSONObject().put("Missing",labels)));
        // Limits: 100 routes, 5,000 points each, and a total size that leaves routes out instead of failing the export.
        double[][] full=new double[5000][];Arrays.fill(full,new double[]{-12.345678901234567,-123.45678901234567});
        List<GpxRoute> many=new ArrayList<>();for(int i=0;i<101;i++)many.add(new GpxRoute("R"+i,new double[][]{{0,0}}));
        backup=valid();if(!SettingsBackupRules.putRoutes(backup,many).equals(Arrays.asList("R100")))throw new AssertionError("Route count limit");
        SettingsBackupRules.validate(backup);backup.getJSONArray("gpxRoutes").put(route("Extra","0,0"));rejects(backup);
        many.clear();for(int i=0;i<100;i++)many.add(new GpxRoute("R"+i,full));
        backup=valid();skipped=SettingsBackupRules.putRoutes(backup,many);int kept=backup.getJSONArray("gpxRoutes").length();
        if(skipped.isEmpty()||kept==0||kept+skipped.size()!=100)throw new AssertionError("Size limit");
        SettingsBackupRules.validate(backup);
        if(backup.toString(2).length()>512*1024+8*1024*1024)throw new AssertionError("Full export exceeds the import limit");
        String points=backup.getJSONArray("gpxRoutes").getJSONObject(0).getString("points");
        backup.getJSONArray("gpxRoutes").put(route("Extra",points));rejects(backup);
        rejects(withRoutes(new JSONArray().put(route("Long",points+" 0,0"))));
        // Anything but a list of name and point text is refused.
        for(Object bad:new Object[]{"text",1,JSONObject.NULL,new JSONObject(),new JSONArray().put("x"),new JSONArray().put(new JSONObject().put("name","A"))})rejects(withRoutes(bad));
        for(Object bad:new Object[]{""," 0,0","0,0 ","0,0  1,1","0","0,0,0","91,0","0,-180.1","NaN,0","1e1,0","0x1,0","1d,0","+1,0",".5,0","0;0",7,new JSONArray()})rejects(withRoutes(new JSONArray().put(route("A",bad))));
        for(Object bad:new Object[]{""," ","A ","A\nB","x".repeat(81),5})rejects(withRoutes(new JSONArray().put(route(bad,"0,0"))));
        rejects(withRoutes(new JSONArray().put(route("A","0,0")).put(route("a","1,1"))));
        // Active route state is never part of a saved route.
        for(String key:new String[]{"active","index","loop"})rejects(withRoutes(new JSONArray().put(route("A","0,0").put(key,1))));
    }
    private static Set<String> names(GpxStore store)throws Exception{Set<String> out=new TreeSet<>();for(GpxStore.Entry e:store.list())out.add(e.name);return out;}
    /** Export as the backup screen does it, through the file text; {@code left} gets what the export left out. */
    private static JSONObject export(GpxStore store,List<String> left)throws Exception{
        JSONObject backup=valid();left.addAll(SettingsBackupRules.putRoutes(backup,store.all(left)));
        backup=new JSONObject(backup.toString(2));SettingsBackupRules.validate(backup);return backup;
    }
    private static void restoreKeepsWhatTheBackupLacks()throws Exception{
        File root=Files.createTempDirectory("pgrazor-backup-routes").toFile(),folder=new File(root,"pgrazor-gpx-routes-v1");
        try{
            GpxStore store=new GpxStore(new android.content.Context(root));
            GpxStore.Entry a=store.save(new GpxRoute("A",new double[][]{{1,1}}));
            // An empty list, written by hand or by a device without routes, removes nothing.
            JSONObject empty=withRoutes(new JSONArray());SettingsBackupRules.validate(empty);
            store.restore(SettingsBackupRules.routes(empty)).commit();
            if(!names(store).equals(Collections.singleton("A")))throw new AssertionError("An empty list removed a route");
            // B cannot be read during the export. It is readable again when that backup is restored.
            GpxStore.Entry b=store.save(new GpxRoute("B",new double[][]{{2,2}}));
            Path file=new File(folder,b.id+".gpx").toPath();byte[] good=Files.readAllBytes(file);
            Files.write(file,new byte[]{'x'});List<String> left=new ArrayList<>();JSONObject backup=export(store,left);
            if(!left.equals(Collections.singletonList(b.id))||backup.getJSONArray("gpxRoutes").length()!=1)throw new AssertionError("Unreadable file not reported: "+left);
            store.delete(a.id);a=store.save(new GpxRoute("A",new double[][]{{5,5}}));
            store.restore(SettingsBackupRules.routes(backup)).commit();
            if(!Arrays.equals(Files.readAllBytes(file),new byte[]{'x'}))throw new AssertionError("Restore touched the unreadable file");
            Files.write(file,good);store.restore(SettingsBackupRules.routes(backup)).commit();
            if(!names(store).equals(new TreeSet<>(Arrays.asList("A","B"))))throw new AssertionError("Restore removed the route its export could not read");
            for(GpxStore.Entry e:store.list())if(e.name.equals("A")&&store.load(e.id).points()[0][0]!=1)throw new AssertionError("A was not restored");
            // Z no longer fits. Tiny coordinates have long decimals, so a few routes fill the size limit.
            double[][] big=new double[2800][];Arrays.fill(big,new double[]{Double.MIN_VALUE,Double.MIN_VALUE});
            for(int i=1;i<=4;i++)store.save(new GpxRoute("Big "+i,big));
            GpxStore.Entry z=store.save(new GpxRoute("Z",big));
            left.clear();backup=export(store,left);
            if(!left.equals(Collections.singletonList("Z")))throw new AssertionError("Expected only Z to be left out: "+left);
            store.restore(SettingsBackupRules.routes(backup)).commit();
            if(names(store).size()!=7||store.load(z.id).size()!=big.length)throw new AssertionError("Restore removed the route that did not fit its export");
        }finally{
            File[] files=folder.listFiles();if(files!=null)for(File f:files)f.delete();folder.delete();root.delete();
        }
    }
    public static void main(String[] args)throws Exception{
        SettingsBackupRules.validate(valid());
        for(String count:new String[]{"1","10","15","20"}){
            JSONObject backup=valid();
            backup.getJSONObject("settings").put("quickMenuRows",count);
            if(!SettingsBackupRules.removeInvalid(backup).isEmpty())throw new AssertionError("Lost quick menu row count");
            SettingsBackupRules.validate(new JSONObject(backup.toString()));
        }
        for(String bad:new String[]{"-1","0","21","1.5","all"}){
            JSONObject backup=valid();
            backup.getJSONObject("settings").put("quickMenuRows",bad);
            rejects(backup);
        }
        for(String acrylic:new String[]{"true","false"})for(String iconsOnly:new String[]{"true","false"}){
            JSONObject backup=valid();JSONObject settings=backup.getJSONObject("settings");
            settings.put("acrylicUi",acrylic).put("quickMenuIconsOnly",iconsOnly);
            if(!SettingsBackupRules.removeInvalid(backup).isEmpty())throw new AssertionError("Export dropped Acrylic or quick menu setting");
            SettingsBackupRules.validate(new JSONObject(backup.toString()));
            if(!acrylic.equals(settings.getString("acrylicUi"))||!iconsOnly.equals(settings.getString("quickMenuIconsOnly")))
                throw new AssertionError("Acrylic or quick menu setting changed during backup");
        }
        savedRoutes();
        restoreKeepsWhatTheBackupLacks();
        for(int mask=0;mask<=15;mask++){
            JSONObject backup=valid();
            backup.getJSONObject("settings").put("vgpOptions",String.valueOf(mask));
            if(!SettingsBackupRules.removeInvalid(backup).isEmpty())throw new AssertionError("Lost Autopilot mask "+mask);
            SettingsBackupRules.validate(backup);
        }
        for(String bad:new String[]{"-1","16","255"}){
            JSONObject backup=valid();backup.getJSONObject("settings").put("vgpOptions",bad);rejects(backup);
        }
        JSONObject itinerary=valid(),gyms=new JSONObject().put("entries","1.0,2.0,Station\n");
        itinerary.getJSONObject("preferences").put("gym-itinerary-v1",gyms);SettingsBackupRules.validate(itinerary);
        gyms.put("due",1);rejects(itinerary);gyms.remove("due");
        for(Object bad:new Object[]{42,"NaN,0,X\n","91.0,2.0,X\n","bad","0,0,Unfinished"}){
            gyms.put("entries",bad);rejects(itinerary);
        }
        JSONObject conceal=valid();conceal.getJSONObject("settings").put("concealUsername","true").put("concealUsernameText","Player42");SettingsBackupRules.validate(conceal);
        for(String name:new String[]{"","bad name","bad|name","1234567890123456789012345"}){JSONObject invalid=valid();invalid.getJSONObject("settings").put("concealUsernameText",name);rejects(invalid);}
        JSONObject protect=valid();protect.getJSONObject("settings").put("transferProtect","255").put("transferProtectSplit","1");
        SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","2047").put("transferProtectShadow","1").put("transferProtectMax","1");
        SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","16383");SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","16384");SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","32767");SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","32768");SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","65535");SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","65536");SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","131071");SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","131072");rejects(protect);
        protect.getJSONObject("settings").put("transferProtect","2047").put("transferProtectMeltan","1");
        SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtectMeltan","2");rejects(protect);
        protect.getJSONObject("settings").put("transferProtect","2047").put("transferProtectShadow","2");rejects(protect);
        protect.getJSONObject("settings").put("transferProtectShadow","1").put("transferProtectMax","2");rejects(protect);
        JSONObject autoThrow=valid();autoThrow.getJSONObject("settings").put("autoThrow","true").put("autoThrowOnMap","true");
        SettingsBackupRules.validate(autoThrow);
        autoThrow.getJSONObject("settings").put("autoThrowOnMap","false");SettingsBackupRules.validate(autoThrow);
        autoThrow.getJSONObject("settings").put("autoThrowOnMap","yes");rejects(autoThrow);
        JSONObject gifts=valid();gifts.getJSONObject("settings").put("giftBatchFullBag","false").put("giftBatchPinPostcards","true");
        SettingsBackupRules.validate(gifts);
        gifts.getJSONObject("settings").put("giftBatchPinPostcards","1");rejects(gifts);

        JSONObject pocket=valid();pocket.getJSONObject("settings").put("proximityPocketMode","true");SettingsBackupRules.validate(pocket);
        pocket.getJSONObject("settings").put("proximityPocketMode","false");SettingsBackupRules.validate(pocket);
        pocket.getJSONObject("settings").put("proximityPocketMode","yes");rejects(pocket);

        JSONObject legacyTrigger=valid();legacyTrigger.getJSONObject("settings").put("vgpTriggerEnabled","true").put("vgpTriggerMetric","2").put("vgpTriggerWindow","0").put("vgpTriggerOff","100000").put("vgpTriggerOn","0");
        SettingsBackupRules.validate(legacyTrigger);

        JSONObject trigger=valid();trigger.getJSONObject("settings").put("vgpTriggerEnabled","true")
            .put("vgpTriggerEncountersHourEnabled","true").put("vgpTriggerEncountersHourOff","500").put("vgpTriggerEncountersHourOn","0")
            .put("vgpTriggerEncountersDayEnabled","true").put("vgpTriggerEncountersDayOff","100000").put("vgpTriggerEncountersDayOn","90000")
            .put("vgpTriggerCatchesWeekEnabled","true").put("vgpTriggerCatchesWeekOff","500").put("vgpTriggerCatchesWeekOn","400")
            .put("vgpTriggerStopsDayEnabled","false").put("vgpTriggerStopsDayOff","200").put("vgpTriggerStopsDayOn","100");
        SettingsBackupRules.validate(trigger);
        trigger.getJSONObject("settings").put("vgpTriggerEnabled","1");rejects(trigger);
        trigger.getJSONObject("settings").put("vgpTriggerEnabled","false").put("vgpTriggerCatchesWeekEnabled","yes");rejects(trigger);
        trigger.getJSONObject("settings").put("vgpTriggerCatchesWeekEnabled","true").put("vgpTriggerStopsDayOff","0");rejects(trigger);
        trigger.getJSONObject("settings").put("vgpTriggerStopsDayOff","100001");rejects(trigger);
        trigger.getJSONObject("settings").put("vgpTriggerStopsDayOff","200").put("vgpTriggerStopsDayOn","100001");rejects(trigger);
        JSONObject rocket=valid();rocket.getJSONObject("settings").put("autoRocketMaxBattles","999");SettingsBackupRules.validate(rocket);
        rocketCatchFilter();
        rocket.getJSONObject("settings").put("autoRocketMaxBattles","1000");rejects(rocket);
        rocket.getJSONObject("settings").put("autoRocketMaxBattles","0");rejects(rocket);
        JSONObject max=valid();max.getJSONObject("settings").put("autoMaxTierMask","7").put("autoMaxBosses","6,849").put("autoMaxMaxBattles","999")
            .put("autoMaxMinPlayers","40").put("autoMaxWalk","true").put("autoMaxMaxDistanceKm","5").put("autoMaxStation","false");
        SettingsBackupRules.validate(max);
        max.getJSONObject("settings").put("autoMaxTierMask","0");rejects(max);
        max.getJSONObject("settings").put("autoMaxTierMask","128");rejects(max);
        max.getJSONObject("settings").put("autoMaxTierMask","127").put("autoMaxMinPlayers","41");rejects(max);
        max.getJSONObject("settings").put("autoMaxMinPlayers","1").put("autoMaxMaxDistanceKm","3");rejects(max);
        max.getJSONObject("settings").put("autoMaxMaxDistanceKm","0").put("autoMaxBosses","6,6");SettingsBackupRules.validate(max);
        max.getJSONObject("settings").put("autoMaxBosses","2001");rejects(max);
        max.getJSONObject("settings").put("autoMaxBosses","").put("autoMaxStation","yes");rejects(max);

        JSONObject raids=valid();raids.getJSONObject("settings").put("autoRaidTierMask","127").put("autoRaidBosses","150,384")
            .put("autoRaidMaxRaids","5").put("autoRaidMinPlayers","3").put("autoRaidWaitSeconds","60")
            .put("autoRaidFreePass","true").put("autoRaidPremiumPass","false")
            .put("autoRaidRazzBerry","true").put("autoRaidGoldenRazzBerry","false").put("autoRaidMaxDistanceKm","5");SettingsBackupRules.validate(raids);
        raids.getJSONObject("settings").put("autoRaidRazzBerry","false").put("autoRaidGoldenRazzBerry","true");SettingsBackupRules.validate(raids);
        raids.getJSONObject("settings").put("autoRaidBossLimits","150:2,384:1");SettingsBackupRules.validate(raids);
        for(String[] invalid:new String[][]{{"autoRaidTierMask","128"},{"autoRaidBosses","0"},{"autoRaidMaxRaids","0"},
                {"autoRaidMinPlayers","21"},{"autoRaidMaxDistanceKm","3"},{"autoRaidWaitSeconds","121"},{"autoRaidPremiumPass","yes"},
                {"autoRaidRazzBerry","yes"},{"autoRaidGoldenRazzBerry","701"},{"autoRaidRunning","true"},{"autoRaidBossLimits","150:0"},{"autoRaidBossLimits","150"},{"autoRaidBossLimits","150:2,150:3"}}){
            JSONObject badRaid=valid();badRaid.getJSONObject("settings").put(invalid[0],invalid[1]);rejects(badRaid);
        }
        JSONObject gym=valid();gym.getJSONObject("settings").put("autoGymRadiusM","500").put("autoGymMaxGyms","0")
            .put("autoGymWalk","false").put("autoGymDeploy","true").put("autoGymFeed","true");SettingsBackupRules.validate(gym);
        for(String[] invalid:new String[][]{{"autoGymRadiusM","300"},{"autoGymMaxGyms","1001"},{"autoGymWalk","yes"},{"autoGymDeploy","1"},{"autoGymFeed","on"}}){
            JSONObject badGym=valid();badGym.getJSONObject("settings").put(invalid[0],invalid[1]);rejects(badGym);
        }
        JSONObject buddyOrder=valid();buddyOrder.getJSONObject("settings").put("buddyEmotionBerries","708,703,701");SettingsBackupRules.validate(buddyOrder);
        for(String bad:new String[]{"703,703","707","703,","1201"}){buddyOrder.getJSONObject("settings").put("buddyEmotionBerries",bad);rejects(buddyOrder);}
        buddyOrder.getJSONObject("settings").put("buddyEmotionBerries","");SettingsBackupRules.validate(buddyOrder);
        JSONObject tapSetting=valid();tapSetting.getJSONObject("settings").put("mapTap","3");SettingsBackupRules.validate(tapSetting);
        JSONObject areaSetting=valid();areaSetting.getJSONObject("settings").put("areaCatch","30");SettingsBackupRules.validate(areaSetting);
        areaSetting.getJSONObject("settings").put("areaCatch","0");SettingsBackupRules.validate(areaSetting);
        areaSetting.getJSONObject("settings").put("radiusSpin","true");areaSetting.getJSONObject("settings").put("showRewards","false");SettingsBackupRules.validate(areaSetting);
        JSONObject quickMenu=valid();quickMenu.getJSONObject("settings").put("quickMenuHidden","524287");SettingsBackupRules.validate(quickMenu);
        quickMenu.getJSONObject("settings").put("quickMenuHidden","524288");rejects(quickMenu);
        for(String order:new String[]{"","14,0,1","0,1,2,3,4,5,6,7,8,9,10,11,12,13,14","16,0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15","17,16,0","0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18"}){JSONObject ordered=valid();ordered.getJSONObject("settings").put("quickMenuOrder",order);SettingsBackupRules.validate(ordered);}
        for(String order:new String[]{"0,0","19","-1","1,","x","0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,0"}){JSONObject ordered=valid();ordered.getJSONObject("settings").put("quickMenuOrder",order);rejects(ordered);}
        // One bad value is left out of an export; everything else stays, and the result can be imported.
        JSONObject partly=valid();partly.getJSONObject("settings").put("quickMenuOrder","0,99").put("grade","x").put("curve","true");
        partly.getJSONObject("preferences").getJSONObject("pgrazor-overlays").put("vgp.fy",7);rejects(partly);
        java.util.List<String> removed=SettingsBackupRules.removeInvalid(partly);
        if(removed.size()!=3||!removed.contains("quickMenuOrder")||!removed.contains("grade")||!removed.contains("vgp.fy"))throw new AssertionError("Removed "+removed);
        SettingsBackupRules.validate(partly);
        if(!partly.getJSONObject("settings").getString("curve").equals("true")||!partly.getJSONObject("preferences").getJSONObject("pgrazor-overlays").has("vgp.fx"))throw new AssertionError("Dropped valid values");
        if(!SettingsBackupRules.removeInvalid(valid()).isEmpty())throw new AssertionError("Removed from a valid backup");
        JSONObject premium=valid();premium.getJSONObject("settings").put("smartCatchPremium","false").put("smartCatchPremiumIv","true");SettingsBackupRules.validate(premium);
        premium.getJSONObject("settings").put("smartCatchPremiumIv","yes");rejects(premium);
        JSONObject rare=valid();rare.getJSONObject("settings").put("smartCatchPremiumRare","false");SettingsBackupRules.validate(rare);
        rare.getJSONObject("settings").put("smartCatchPremiumRare","1");rejects(rare);
        tapSetting.getJSONObject("settings").put("mapTap","4");rejects(tapSetting);
        areaSetting.getJSONObject("settings").put("areaCatch","20");rejects(areaSetting);
        areaSetting.getJSONObject("settings").put("areaCatch","-15");rejects(areaSetting);
        areaSetting.getJSONObject("settings").put("areaCatch","0");areaSetting.getJSONObject("settings").put("radiusSpin","80");rejects(areaSetting);areaSetting.getJSONObject("settings").put("radiusSpin","true");areaSetting.getJSONObject("settings").put("showRewards","1");rejects(areaSetting);
        for(int scale:new int[]{100,75,50,25}){JSONObject scaled=valid();scaled.getJSONObject("settings").put("uiScalePercent",String.valueOf(scale));SettingsBackupRules.validate(scaled);}
        for(int scale:new int[]{70,80,90,100,110,120}){
            JSONObject scaled=valid();
            scaled.getJSONObject("settings").put("uiScalePercent","25").put("settingsScalePercent",String.valueOf(scale));
            SettingsBackupRules.validate(scaled);
        }
        for(String scale:new String[]{"25","69","75","101","125","80.5","bad"}){
            JSONObject scaled=valid();
            scaled.getJSONObject("settings").put("settingsScalePercent",scale);
            rejects(scaled);
        }
        for(String scale:new String[]{"0","24","101","50.5","bad"}){JSONObject scaled=valid();scaled.getJSONObject("settings").put("uiScalePercent",scale);rejects(scaled);}
        for(int extra:new int[]{0,1,2,3,5}){JSONObject padded=valid();padded.getJSONObject("settings").put("cooldownExtraMin",String.valueOf(extra));SettingsBackupRules.validate(padded);}
        for(int extra:new int[]{0,1,2,3,5}){JSONObject padded=valid();padded.getJSONObject("settings").put("shundoExtraMin",String.valueOf(extra));SettingsBackupRules.validate(padded);}
        for(String extra:new String[]{"-1","4","bad"}){JSONObject padded=valid();padded.getJSONObject("settings").put("shundoExtraMin",extra);rejects(padded);}
        for(String extra:new String[]{"-1","4","6","1.5","bad"}){JSONObject padded=valid();padded.getJSONObject("settings").put("cooldownExtraMin",extra);rejects(padded);}
        for(int radius:new int[]{0,32,56,96}){JSONObject sized=valid();sized.getJSONObject("settings").put("joystickRadius",String.valueOf(radius));SettingsBackupRules.validate(sized);}
        for(String radius:new String[]{"-1","1","31","97","56.5","bad"}){JSONObject sized=valid();sized.getJSONObject("settings").put("joystickRadius",radius);rejects(sized);}
        String choices="";
        choices=BerryPriority.select(choices,707);choices=BerryPriority.select(choices,705);choices=BerryPriority.select(choices,701);
        if(!choices.equals("707,705,701"))throw new AssertionError("Selection order lost");
        if(!BerryPriority.select(choices,706).equals("706"))throw new AssertionError("Fourth choice must reset");
        if(!BerryPriority.select(choices,0).isEmpty())throw new AssertionError("Off must clear all");
        if(!BerryPriority.select("707,705",707).equals("707,705"))throw new AssertionError("Duplicate priority");
        if(!BerryPriority.migrate("705,707").equals("705,708"))throw new AssertionError("Old Silver Pinap id kept");
        if(!BerryPriority.migrate("708,707,701").equals("708,701"))throw new AssertionError("Migrated duplicate kept");
        if(!BerryPriority.migrate("").isEmpty())throw new AssertionError("Empty list changed");
        if(!BerryPriority.select("701",708).equals("701,708"))throw new AssertionError("Silver Pinap not selectable");
        JSONObject berries=valid();berries.getJSONObject("settings").put("berryPriority",choices);SettingsBackupRules.validate(berries);
        berries.getJSONObject("settings").put("berryPriority","");SettingsBackupRules.validate(berries);
        for(String bad:new String[]{"701,701","701,703,705,706","702","701,","701, 703","0"}){berries.getJSONObject("settings").put("berryPriority",bad);rejects(berries);}
        JSONObject vgpBerries=valid();
        for(String good:new String[]{"708,701,706","","706","0"}){vgpBerries.getJSONObject("settings").put("smartCatchBerry",good);SettingsBackupRules.validate(vgpBerries);}
        for(String bad:new String[]{"none","707","701,701","701,703,705,706","701,"}){vgpBerries.getJSONObject("settings").put("smartCatchBerry",bad);rejects(vgpBerries);}
        JSONObject sniperBerries=valid();
        sniperBerries.getJSONObject("settings").put("smartCatchBerry","706,701").put("berryPriority","701");
        for(String good:new String[]{"","none","705","708,705","705,708,706","701,703"}){
            sniperBerries.getJSONObject("settings").put("shundoBerries",good);
            SettingsBackupRules.validate(sniperBerries);
        }
        for(String bad:new String[]{"0","none,701","701,none","707","705,705","705,708,701,706","705,","705, 701","705|706"}){
            sniperBerries.getJSONObject("settings").put("shundoBerries",bad);
            rejects(sniperBerries);
        }
        if(!BerryPriority.select("706,708",701,BerryPriority::validVgpId).equals("706,708,701"))throw new AssertionError("VGP+ berry order lost");
        rejects(valid().put("version",1.5));
        for(double speed:new double[]{0,0.5,30,31,99.9,100}) SettingsBackupRules.validate(valid().put("speedKmh",speed));
        for(double speed:new double[]{-1,0.25,100.1}) rejects(valid().put("speedKmh",speed));
        JSONObject v=valid();v.getJSONObject("settings").put("vgpEnabled","true");rejects(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-livefeed-session",new JSONObject().put("token","secret"));rejects(v);
        v=valid();v.getJSONObject("settings").put("itemRules","1:100001;");rejects(v);
        v=valid();v.getJSONObject("settings").put("idleWalking","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("idleWalking","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("localTimeOverlay","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("localTimeOverlay","maybe");rejects(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("local-time.fx",0.3).put("local-time.fy",0.6));SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("local-time.fx",1.2));rejects(v);
        v=valid();v.getJSONObject("settings").put("locationSpoofing","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("locationSpoofing","invalid");rejects(v);
        v=valid();v.getJSONObject("settings").put("ivCatch","false").put("ivOwned","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("ivOwned","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("storageIv","3");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("storageIv","4");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("storageIv","5");rejects(v);
        v=valid();v.getJSONObject("settings").put("storageIvFormat","2");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("storageIvFormat","9");rejects(v);
        v=valid();v.getJSONObject("settings").put("ivCatchFormat","3");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("ivOwnedFormat","5");rejects(v);
        v=valid();v.getJSONObject("settings").put("catchChance","false").put("autoBall","true").put("autoBallTarget","85");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("autoBallTarget","100");rejects(v);
        v=valid();v.getJSONObject("settings").put("pvpKeepLeagues","7").put("pvpGreatRank","100").put("pvpUltraRank","10").put("pvpMasterRank","25");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("pvpKeepLeagues","8");rejects(v);
        v=valid();v.getJSONObject("settings").put("pvpUltraRank","0");rejects(v);
        v=valid();v.getJSONObject("settings").put("pvpOptions","0");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("pvpOptions","1");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("pvpOptions","2");rejects(v);
        v=valid();v.getJSONObject("settings").put("pvpOptions","7");rejects(v);
        v=valid();v.getJSONObject("settings").put("pvpOptions","-1");rejects(v);
        v=valid();v.getJSONObject("settings").put("autoBall","yes");rejects(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("vgp.fx",1.2));rejects(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationOverlay","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationOverlay","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationFeedRemote","true").put("gymAutomationTag","g; \u00e9\ud83d\udee1");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationFeedRemote","1");rejects(v);
        for(String tag:new String[]{"","#Gym"," Gym","a|b","a\nb"}){v=valid();v.getJSONObject("settings").put("gymAutomationTag",tag);rejects(v);}
        v=valid();v.getJSONObject("settings").put("ezBuddyCycle","true").put("ezBuddyBattle","true").put("ezLeaderFast","true").put("ezBuddyTag","buddy").put("buddyEmotionBattle","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("ezBuddyBattle","false").put("ezLeaderFast","false").put("buddyEmotionBattle","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("ezBuddyCycle","1");rejects(v);
        v=valid();v.getJSONObject("settings").put("ezBuddyBattle","1");rejects(v);
        v=valid();v.getJSONObject("settings").put("ezLeaderFast","yes");rejects(v);
        for(String battles:new String[]{"1","3","999"}){v=valid();v.getJSONObject("settings").put("ezLeaderBattles",battles);SettingsBackupRules.validate(v);}
        for(String battles:new String[]{"","0","-1","1000","2.5","true"}){v=valid();v.getJSONObject("settings").put("ezLeaderBattles",battles);rejects(v);}
        v=valid();v.getJSONObject("settings").put("buddyEmotionBattle","1");rejects(v);
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("ezIncludeMaxMegas",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("ezIncludeMaxMegas","1");rejects(v);
        for(String tag:new String[]{"","#buddy","a|b","a\nb"}){v=valid();v.getJSONObject("settings").put("ezBuddyTag",tag);rejects(v);}
        v=valid();v.getJSONObject("settings").put("gymAutomationSpin","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationSpin","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationSpin","1");rejects(v);
        v=valid();v.getJSONObject("settings").put("gymRepeatEnabled","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymRepeatEnabled","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymRepeatEnabled","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("raidPremiumCatch","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("pinapGuaranteedCatches","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("pinapGuaranteedCatches","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("pinapGuaranteedCatches","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("scatterbugPinap","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("scatterbugPinap","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("scatterbugPinap","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("raidPremiumCatch","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("raidPremiumCatch","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("smartCatchSpinGyms","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("smartCatchSpinGyms","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("smartCatchSpinGyms","1");rejects(v);
        v=valid();v.getJSONObject("settings").put("smartCatchAutoBall","true").put("smartCatchAutoBallTarget","90");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("smartCatchAutoBall","1");rejects(v);
        v=valid();v.getJSONObject("settings").put("smartCatchAutoBallTarget","0");rejects(v);
        v=valid();v.getJSONObject("settings").put("smartCatchAutoBallTarget","100");rejects(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("gym-feed.fx",0.4).put("gym-feed.fy",0.6));SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("gym-feed.fx",1.1));rejects(v);
        // Transfer keep list and Keep All / overlay settings.
        v=valid();v.getJSONObject("settings").put("transferKeepAll","true").put("transferOverlay","false").put("transferKeepSpecies","1,4,25,2000");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("transferKeepSpecies","");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("shundoSpecies","1,129,2000");SettingsBackupRules.validate(v);
        // An inverted catch-only list (all but a few) stays importable; the candy list keeps its own cap.
        StringBuilder inverted=new StringBuilder("1");for(int n=2;n<=1025;n++)if(n!=16)inverted.append(',').append(n);
        v=valid();v.getJSONObject("settings").put("smartCatchCatchSpecies",inverted.toString());SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("smartCatchCandySpecies",inverted.toString());rejects(v);
        v=valid();v.getJSONObject("settings").put("shundoSpecies","");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("shundoSpecies","129,129");rejects(v);           // duplicate dex id
        v=valid();v.getJSONObject("settings").put("shundoGap","60");SettingsBackupRules.validate(v);
        for(String ok:new String[]{"30","60","180","300","600"}){v=valid();v.getJSONObject("settings").put("shundoLiveInterval",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shinyScan","true").put("shinyScanSpeed","2").put("shinyScanSpecies","25,129")
            .put("shinyScanDailyLimit","5000").put("encounterCounter","false").put("encounterOverlay","true");SettingsBackupRules.validate(v);
        for(String[] bad:new String[][]{{"shinyScan","yes"},{"shinyScanSpeed","3"},{"shinyScanSpecies","0"},{"shinyScanDailyLimit","123"},{"shinyScanDay","20261115"},{"encounterOverlay","yes"}}){
            v=valid();v.getJSONObject("settings").put(bad[0],bad[1]);rejects(v);}
        v=valid();v.getJSONObject("settings").put("shundoGap","45");rejects(v);                    // not an offered gap
        for(String ok:new String[]{"0","1","30","50"}){v=valid();v.getJSONObject("settings").put("transferKeepLevel",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"-1","51","x",""}){v=valid();v.getJSONObject("settings").put("transferKeepLevel",bad);rejects(v);}
        for(String ok:new String[]{"0","1","90","100"}){v=valid();v.getJSONObject("settings").put("transferShinyMinIv",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"-1","101","x",""}){v=valid();v.getJSONObject("settings").put("transferShinyMinIv",bad);rejects(v);}
        for(String ok:new String[]{"0","1","25","500"}){v=valid();v.getJSONObject("settings").put("shundoMaxKm",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"2","-1","1000","","5km"}){v=valid();v.getJSONObject("settings").put("shundoMaxKm",bad);rejects(v);}
        for(String ok:new String[]{"100","90","80","0"}){v=valid();v.getJSONObject("settings").put("shundoMinIv",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"50","101","-1","","any"}){v=valid();v.getJSONObject("settings").put("shundoMinIv",bad);rejects(v);}
        for(String key:new String[]{"shundoCatchAll","shundoUseTransferRules"}){
            for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put(key,ok);SettingsBackupRules.validate(v);}
            v=valid();v.getJSONObject("settings").put(key,"1");rejects(v);
        }
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("shundoBackgrounds",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shundoBackgrounds","yes");rejects(v);
        for(String ok:new String[]{"","129","447,448,2000"}){v=valid();v.getJSONObject("settings").put("shundoExcludeSpecies",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"129,129","2001","riolu"}){v=valid();v.getJSONObject("settings").put("shundoExcludeSpecies",bad);rejects(v);}
        {StringBuilder many=new StringBuilder("1");for(int i=2;i<=501;i++)many.append(',').append(i);
         v=valid();v.getJSONObject("settings").put("shundoExcludeSpecies",many.toString());rejects(v);}   // over 500 species
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("shundoExcludeCaught",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shundoExcludeCaught","1");rejects(v);
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("shundoWalk",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shundoWalk","1");rejects(v);
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("shundoEncounterIdOnly",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shundoEncounterIdOnly","1");rejects(v);
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("shundoModuleMap",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shundoModuleMap","1");rejects(v);
        for(String bad:new String[]{"0","15","45","900","","5m"}){v=valid();v.getJSONObject("settings").put("shundoLiveInterval",bad);rejects(v);}
        for(String ok:new String[]{"world","na","oc","na,eu","na,sa,eu,af,as"}){v=valid();v.getJSONObject("settings").put("shundoLiveArea",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"","EU","moon","0","na,","na,moon","world,eu","na,sa,eu,af,as,oc"}){v=valid();v.getJSONObject("settings").put("shundoLiveArea",bad);rejects(v);}
        {StringBuilder many=new StringBuilder();for(int i=1;i<=501;i++){if(i>1)many.append(',');many.append(i);}
         v=valid();v.getJSONObject("settings").put("shundoSpecies",many.toString());rejects(v);}   // over 500 species
        v=valid();v.getJSONObject("settings").put("transferKeepSpecies","1,4,2001");rejects(v);   // out of range (>2000)
        v=valid();v.getJSONObject("settings").put("transferKeepSpecies","0");rejects(v);           // zero is not positive
        v=valid();v.getJSONObject("settings").put("transferKeepSpecies","1,4,abc");rejects(v);      // non-numeric token
        v=valid();v.getJSONObject("settings").put("transferKeepSpecies","1,1");rejects(v);          // duplicate dex id
        v=valid();v.getJSONObject("settings").put("transferKeepSpecies","1,,4");rejects(v);         // empty token
        v=valid();v.getJSONObject("settings").put("transferKeepSpecies","01");rejects(v);           // leading zero
        v=valid();v.getJSONObject("settings").put("transferKeepSpecies",new String(new char[11000]).replace('\0','1'));rejects(v); // over length bound
        v=valid();v.getJSONObject("settings").put("transferKeepAll","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("transferOverlay","yes");rejects(v);
        // Evolve before transferring: enable flag, mode (0-2), stages (1/2) and an independent species list.
        v=valid();v.getJSONObject("settings").put("evolveTransferEnabled","true").put("evolveTransferMode","1").put("evolveTransferStages","2").put("evolveTransferSpecies","1,4,25");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("evolveTransferEnabled","false").put("evolveTransferMode","0").put("evolveTransferStages","1").put("evolveTransferSpecies","");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("evolveTransferEnabled","maybe");rejects(v);
        for(String ok:new String[]{"0","12","25","200"}){v=valid();v.getJSONObject("settings").put("evolveTransferMaxCandy",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"10","400","-1",""}){v=valid();v.getJSONObject("settings").put("evolveTransferMaxCandy",bad);rejects(v);}
        v=valid();v.getJSONObject("settings").put("evolveTransferMode","2");SettingsBackupRules.validate(v); // new Pokedex entries only
        v=valid();v.getJSONObject("settings").put("evolveTransferMode","3");rejects(v);            // only 0 to 2
        v=valid();v.getJSONObject("settings").put("evolveTransferStages","0");rejects(v);           // only 1 or 2
        v=valid();v.getJSONObject("settings").put("evolveTransferStages","3");rejects(v);
        v=valid();v.getJSONObject("settings").put("evolveTransferSpecies","1,1");rejects(v);         // duplicate dex id
        v=valid();v.getJSONObject("settings").put("evolveTransferSpecies","2001");rejects(v);        // out of range (>2000)
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("transfer.fx",0.5).put("transfer.fy",0.25));SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("transfer.fx",1.5));rejects(v);
        for(int r:new int[]{0,1,2,3}){v=valid();v.getJSONObject("preferences").put("pgrazor-livefeed",new JSONObject().put("radius",r));SettingsBackupRules.validate(v);}
        for(Object bad:new Object[]{-1,4,1.5,"2",true}){v=valid();v.getJSONObject("preferences").put("pgrazor-livefeed",new JSONObject().put("radius",bad));rejects(v);}
        v=valid();v.getJSONObject("preferences").put("pgrazor-livefeed",new JSONObject().put("nearbySources",7).put("nearbyShow",63).put("nearbyMinIv",100).put("nearbyOverlay",2).put("nearbyOverlayAlpha",50).put("nearbyOverlayTap",2).put("nearbyOverlayW1",130).put("nearbyOverlayH1",166).put("nearbyOverlayW2",292).put("nearbyOverlayH2",52));SettingsBackupRules.validate(v);
        for(String[] bad:new String[][]{{"nearbySources","8"},{"nearbyShow","64"},{"nearbyMinIv","101"},{"nearbyOverlay","3"},{"nearbyOverlay","-1"},{"nearbyOverlayAlpha","101"},{"nearbyOverlayTap","3"},{"nearbyOverlayW1","4001"},{"nearbyOverlayH2","-1"}}){
            v=valid();v.getJSONObject("preferences").put("pgrazor-livefeed",new JSONObject().put(bad[0],Integer.parseInt(bad[1])));rejects(v);
        }
        v=valid();v.getJSONObject("preferences").put("pgrazor-livefeed",new JSONObject().put("nearbyShow",1.5));rejects(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("nearby.fx",0.5).put("nearby.fy",0.25));SettingsBackupRules.validate(v);
        favoriteCapacity();
        String places="[{\"id\":\"a\",\"name\":\"Home\",\"latitude\":40,\"longitude\":-70}]";
        v=valid();v.getJSONObject("preferences").put("pgrazor-saved-places-v1",new JSONObject().put("places",places));SettingsBackupRules.validate(v);
        v.getJSONObject("preferences").getJSONObject("pgrazor-saved-places-v1").put("places",places.replace("40","400"));rejects(v);
        v=valid();v.getJSONObject("settings").put("vgpStatusOverlay","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("vgpStatusOverlay","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("vgpStatusOverlay","yes");rejects(v);
        // Always Hit and field research automation travel with a backup.
        v=valid();v.getJSONObject("settings").put("throwAlwaysHit","true").put("researchClaim","true")
            .put("researchRemove","false").put("researchCatch","true").put("researchSelected","BONUS_BERRY_EASY,CHALLENGE_BASE_HATCH_EASY_JUNE23");
        SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("researchClaimSpecial","true").put("researchClaimTimed","false").put("researchTasks","true").put("researchTaskSnapshot","true");
        SettingsBackupRules.validate(v);
        for(String key:new String[]{"researchClaimSpecial","researchClaimTimed","researchClaimOther","researchTasks","researchTaskSnapshot","researchTaskThrow","researchTaskBerry","researchTaskEvolve"}){v=valid();v.getJSONObject("settings").put(key,"yes");rejects(v);}
        v=valid();v.getJSONObject("settings").put("incenseBirdAuto","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("incenseBirdAuto","maybe");rejects(v);
        for(String choice:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("incenseRoutes",choice);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("incenseRoutes","yes");rejects(v);
        for(String angle:new String[]{"-1","0","137","359"}){v=valid();v.getJSONObject("settings").put("incenseHeading",angle);SettingsBackupRules.validate(v);}
        for(String angle:new String[]{"-2","360","1.5","north"}){v=valid();v.getJSONObject("settings").put("incenseHeading",angle);rejects(v);}
        for(String meters:new String[]{"0","250","5000"}){v=valid();v.getJSONObject("settings").put("ezPassMeters",meters);SettingsBackupRules.validate(v);}
        for(String meters:new String[]{"-1","5001","1.5"}){v=valid();v.getJSONObject("settings").put("ezPassMeters",meters);rejects(v);}
        v=valid();v.getJSONObject("settings").put("researchSelected","");SettingsBackupRules.validate(v);
        for(String bad:new String[]{"lower_case","A,A","A,,B","A B","A|B"}){v=valid();v.getJSONObject("settings").put("researchSelected",bad);rejects(v);}
        // The seen-task list travels too, so imported picks still show up (issue #117).
        v=valid();v.getJSONObject("settings").put("researchCatalogFormat","2")
            .put("researchCatalog","BONUS_BERRY_EASY\tUse 5 berries\t3 Great Balls\ti\nCHALLENGE_BASE_HATCH_EASY_JUNE23\tHatch an Egg\tEncounter");
        SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("researchCatalog","");SettingsBackupRules.validate(v);
        for(String bad:new String[]{"lower\ta\tb","A\ta","A\ta\tb\nA\tc\td","A\ta\tb\tc\td","A\t"+"x".repeat(161)+"\tb"}){v=valid();v.getJSONObject("settings").put("researchCatalog",bad);rejects(v);}
        v=valid();v.getJSONObject("settings").put("researchCatalogFormat","1");rejects(v);
        // Autopilot's Highest ball and auto-off timer.
        for(String ok:new String[]{"1","2","3"}){v=valid();v.getJSONObject("settings").put("smartCatchMaxBall",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"0","4","x"}){v=valid();v.getJSONObject("settings").put("smartCatchMaxBall",bad);rejects(v);}
        for(String ok:new String[]{"0","15","30","60","90","120","180","240"}){v=valid();v.getJSONObject("settings").put("vgpTimerMinutes",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"1","45","300","-15"}){v=valid();v.getJSONObject("settings").put("vgpTimerMinutes",bad);rejects(v);}
        v=valid();v.getJSONObject("settings").put("throwAlwaysHit","1");rejects(v);
        // Fast ball follows Quick Catch (autoDismiss) on load, so it is not a backup setting of its own.
        v=valid();v.getJSONObject("settings").put("fastBall","true");rejects(v);
        v=valid();v.getJSONObject("settings").put("researchCatch","yes");rejects(v);
        // Every draggable overlay's position is kept.
        v=valid();for(String key:new String[]{"automation","buddy-emotion","catch-chance","encounters","game-routes","shiny","shundo"})
            v.getJSONObject("preferences").getJSONObject("pgrazor-overlays").put(key+".fx",0.4).put(key+".fy",0.6);
        SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("preferences").getJSONObject("pgrazor-overlays").put("shiny.fx",1.5);rejects(v);
        System.out.println("PASS settings backup: valid settings/favorites, schema, credential and VGP exclusion, bounds, IV display booleans, transfer keep list/Keep All/overlay validation, evolve-before-transfer enable/mode/stages/species validation, Always Hit/research automation, every overlay position and preference types");
    }
}
