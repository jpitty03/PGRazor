import dev.pgrazor.SettingsBackupRules;
import dev.pgrazor.BerryPriority;
import dev.pgrazor.MapTapSequence;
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
    public static void main(String[] args)throws Exception{
        SettingsBackupRules.validate(valid());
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
        protect.getJSONObject("settings").put("transferProtect","8191");SettingsBackupRules.validate(protect);
        protect.getJSONObject("settings").put("transferProtect","8192");rejects(protect);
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
        MapTapSequence taps=new MapTapSequence();
        if(taps.doubleTap(40,-70,1000,1,300)||!taps.doubleTap(40.00001,-70,1200,1,300)||taps.doubleTap(40,-70,1300,1,300))throw new AssertionError("Tap pair/triple handling");
        if(taps.doubleTap(41,-70,1400,1,300)||taps.doubleTap(41,-70,1500,2,300)||taps.doubleTap(41,-70,1900,2,300))throw new AssertionError("Distant, expired, or old-generation tap paired");
        JSONObject tapSetting=valid();tapSetting.getJSONObject("settings").put("mapTap","3");SettingsBackupRules.validate(tapSetting);
        JSONObject areaSetting=valid();areaSetting.getJSONObject("settings").put("areaCatch","30");SettingsBackupRules.validate(areaSetting);
        areaSetting.getJSONObject("settings").put("areaCatch","0");SettingsBackupRules.validate(areaSetting);
        areaSetting.getJSONObject("settings").put("radiusSpin","true");areaSetting.getJSONObject("settings").put("showRewards","false");SettingsBackupRules.validate(areaSetting);
        JSONObject quickMenu=valid();quickMenu.getJSONObject("settings").put("quickMenuHidden","1048575");SettingsBackupRules.validate(quickMenu);
        quickMenu.getJSONObject("settings").put("quickMenuHidden","1048576");rejects(quickMenu);
        for(String order:new String[]{"","14,0,1","0,1,2,3,4,5,6,7,8,9,10,11,12,13,14","16,0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15","17,16,0","0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18","19,18,0","0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19"}){JSONObject ordered=valid();ordered.getJSONObject("settings").put("quickMenuOrder",order);SettingsBackupRules.validate(ordered);}
        for(String order:new String[]{"0,0","20","-1","1,","x","0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,0"}){JSONObject ordered=valid();ordered.getJSONObject("settings").put("quickMenuOrder",order);rejects(ordered);}
        for(int category:new int[]{-1,0,1,2,3}){JSONObject selected=valid();selected.getJSONObject("settings").put("quickMenuExpandedCategory",String.valueOf(category));SettingsBackupRules.validate(selected);}
        for(String category:new String[]{"-2","4","bad"}){JSONObject selected=valid();selected.getJSONObject("settings").put("quickMenuExpandedCategory",category);rejects(selected);}
        for(int size:new int[]{75,85,100,115,130}){JSONObject selected=valid();selected.getJSONObject("settings").put("quickMenuScalePercent",String.valueOf(size));SettingsBackupRules.validate(selected);}
        for(String size:new String[]{"50","74","110","131","bad"}){JSONObject selected=valid();selected.getJSONObject("settings").put("quickMenuScalePercent",size);rejects(selected);}
        for(int opacity:new int[]{50,60,70,80,90,100}){JSONObject selected=valid();selected.getJSONObject("settings").put("quickMenuOpacityPercent",String.valueOf(opacity));SettingsBackupRules.validate(selected);}
        for(String opacity:new String[]{"49","55","101","bad"}){JSONObject selected=valid();selected.getJSONObject("settings").put("quickMenuOpacityPercent",opacity);rejects(selected);}
        for(int mask:new int[]{0,1,64,127}){JSONObject selected=valid();selected.getJSONObject("settings").put("hudStatsVisible",String.valueOf(mask));SettingsBackupRules.validate(selected);}
        for(String mask:new String[]{"-1","128","bad"}){JSONObject selected=valid();selected.getJSONObject("settings").put("hudStatsVisible",mask);rejects(selected);}
        JSONObject expanded=valid();expanded.getJSONObject("settings").put("hudStatsExpanded","false");SettingsBackupRules.validate(expanded);
        expanded.getJSONObject("settings").put("hudStatsExpanded","yes");rejects(expanded);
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
        for(String bad:new String[]{"707","701,701","701,703,705,706","701,"}){vgpBerries.getJSONObject("settings").put("smartCatchBerry",bad);rejects(vgpBerries);}
        if(!BerryPriority.select("706,708",701,BerryPriority::validVgpId).equals("706,708,701"))throw new AssertionError("VGP+ berry order lost");
        rejects(valid().put("version",1.5));rejects(valid().put("speedKmh",99));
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
        v=valid();v.getJSONObject("settings").put("autoBall","yes");rejects(v);
        v=valid();v.getJSONObject("preferences").put("pgrazor-overlays",new JSONObject().put("vgp.fx",1.2));rejects(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationOverlay","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationOverlay","maybe");rejects(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationFeedRemote","true").put("gymAutomationTag","g; \u00e9\ud83d\udee1");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationFeedRemote","1");rejects(v);
        for(String tag:new String[]{"","#Gym"," Gym","a|b","a\nb"}){v=valid();v.getJSONObject("settings").put("gymAutomationTag",tag);rejects(v);}
        v=valid();v.getJSONObject("settings").put("ezBuddyCycle","true").put("ezBuddyTag","buddy");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("ezBuddyCycle","1");rejects(v);
        for(String tag:new String[]{"","#buddy","a|b","a\nb"}){v=valid();v.getJSONObject("settings").put("ezBuddyTag",tag);rejects(v);}
        v=valid();v.getJSONObject("settings").put("gymAutomationSpin","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationSpin","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymAutomationSpin","1");rejects(v);
        v=valid();v.getJSONObject("settings").put("gymRepeatEnabled","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymRepeatEnabled","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("gymRepeatEnabled","maybe");rejects(v);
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
        for(String ok:new String[]{"0","1","25","500"}){v=valid();v.getJSONObject("settings").put("shundoMaxKm",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"2","-1","1000","","5km"}){v=valid();v.getJSONObject("settings").put("shundoMaxKm",bad);rejects(v);}
        for(String ok:new String[]{"100","90","80","0"}){v=valid();v.getJSONObject("settings").put("shundoMinIv",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"50","101","-1","","any"}){v=valid();v.getJSONObject("settings").put("shundoMinIv",bad);rejects(v);}
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("shundoCatchAll",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shundoCatchAll","1");rejects(v);
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("shundoBackgrounds",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shundoBackgrounds","yes");rejects(v);
        for(String ok:new String[]{"true","false"}){v=valid();v.getJSONObject("settings").put("shundoWalk",ok);SettingsBackupRules.validate(v);}
        v=valid();v.getJSONObject("settings").put("shundoWalk","1");rejects(v);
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
        // Evolve before transferring: enable flag, mode (0/1), stages (1/2) and an independent species list.
        v=valid();v.getJSONObject("settings").put("evolveTransferEnabled","true").put("evolveTransferMode","1").put("evolveTransferStages","2").put("evolveTransferSpecies","1,4,25");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("evolveTransferEnabled","false").put("evolveTransferMode","0").put("evolveTransferStages","1").put("evolveTransferSpecies","");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("evolveTransferEnabled","maybe");rejects(v);
        for(String ok:new String[]{"0","12","25","200"}){v=valid();v.getJSONObject("settings").put("evolveTransferMaxCandy",ok);SettingsBackupRules.validate(v);}
        for(String bad:new String[]{"10","400","-1",""}){v=valid();v.getJSONObject("settings").put("evolveTransferMaxCandy",bad);rejects(v);}
        v=valid();v.getJSONObject("settings").put("evolveTransferMode","2");rejects(v);            // only 0 or 1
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
        String places="[{\"id\":\"a\",\"name\":\"Home\",\"latitude\":40,\"longitude\":-70}]";
        v=valid();v.getJSONObject("preferences").put("pgrazor-saved-places-v1",new JSONObject().put("places",places));SettingsBackupRules.validate(v);
        v.getJSONObject("preferences").getJSONObject("pgrazor-saved-places-v1").put("places",places.replace("40","400"));rejects(v);
        v=valid();v.getJSONObject("settings").put("vgpStatusOverlay","true");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("vgpStatusOverlay","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("vgpStatusOverlay","yes");rejects(v);
        v=valid();v.getJSONObject("settings").put("vgpAutoResumeCooldown","true").put("vgpResumeForeground","false");SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("vgpAutoResumeCooldown","yes");rejects(v);
        v=valid();v.getJSONObject("settings").put("vgpResumeForeground","yes");rejects(v);
        // Always Hit and field research automation travel with a backup.
        v=valid();v.getJSONObject("settings").put("throwAlwaysHit","true").put("researchClaim","true")
            .put("researchRemove","false").put("researchCatch","true").put("researchSelected","BONUS_BERRY_EASY,CHALLENGE_BASE_HATCH_EASY_JUNE23");
        SettingsBackupRules.validate(v);
        v=valid();v.getJSONObject("settings").put("researchClaimSpecial","true").put("researchClaimTimed","false").put("researchTasks","true").put("researchTaskSnapshot","true");
        SettingsBackupRules.validate(v);
        for(String key:new String[]{"researchClaimSpecial","researchClaimTimed","researchClaimOther","researchTasks","researchTaskSnapshot","researchTaskThrow","researchTaskBerry","researchTaskEvolve"}){v=valid();v.getJSONObject("settings").put(key,"yes");rejects(v);}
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
