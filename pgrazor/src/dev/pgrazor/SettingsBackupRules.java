package dev.pgrazor;

import java.util.*;
import org.json.*;

/** Validation is completed before any settings are written. No credential stores are accepted. */
public final class SettingsBackupRules {
    public static final String[] SETTINGS=("incenseBirdAuto incenseHeading incenseRoutes skipTeleportConfirm concealUsername bulkTransferSpecials concealUsernameText autoRocketTargets autoRocketGruntTypes autoRocketSpecies autoRocketMaxBattles autoRocketWalk autoRocketSkipTargetSpins autoRocketMaxDistanceKm autoRocketTransferRules autoMaxTierMask autoMaxBosses autoMaxMaxBattles autoMaxMinPlayers autoMaxWalk autoMaxMaxDistanceKm autoMaxStation autoMaxCollect autoGymRadiusM autoGymMaxGyms autoGymWalk autoGymDeploy autoGymFeed ezDailiesSteps ezPassMeters ezBuddyCycle ezBuddyBattle ezIncludeMaxMegas ezLeaderFast ezLeaderBattles ezBuddyTag giftBatchFullBag giftBatchPinPostcards autoRaidTierMask autoRaidBosses autoRaidBossLimits autoRaidMaxRaids autoRaidStopOnShiny autoRaidMinPlayers autoRaidWaitSeconds autoRaidMaxDistanceKm autoRaidWalk autoRaidFreePass autoRaidPremiumPass autoRaidRazzBerry autoRaidGoldenRazzBerry quickMenuHidden quickMenuRows quickMenuOrder uiScalePercent settingsScalePercent locationSpoofing idleWalking darkTheme joystickVisible spawnBooster giftOptions vgpOverlay vgpStatusOverlay vgpStopOnCooldown vgpTimerMinutes vgpOptions buddyBerry autoIncubate incubateLongest eggPreview cooldownOverlay cooldownExtraMin localTimeOverlay encounterCounter encounterOverlay autoBerry berryPriority encounterBerry battleOptions gymRepeatEnabled raidPremiumCatch pinapGuaranteedCatches scatterbugPinap acrylicUi quickMenuIconsOnly rocketOptions pvpOptions itemTransfer itemRules itemLimits quickSpin autoLuckyEgg autoStarPiece autoTransfer transferProtect transferProtectSplit transferProtectShadow transferProtectMax transferProtectMeltan transferKeepIv transferKeepLevel transferShinyMinIv transferKeepAll transferOverlay transferKeepSpecies evolveTransferEnabled evolveTransferMode evolveTransferStages evolveTransferMaxCandy evolveTransferSpecies autoDismiss throwAr curve grade throwVariety mapTap ivCatch ivOwned ivCatchFormat ivOwnedFormat storageIv storageIvFormat catchChance catchPreview autoBall autoBallTarget autoThrow autoThrowOnMap blockNonShiny areaCatch radiusSpin showRewards pvpKeepLeagues pvpGreatRank pvpUltraRank pvpMasterRank skipCutscenes friendLevelUpLuckyEgg routeGiftExchange batteryLowRes batteryFps20 batteryLowQuality batteryNoWorld proximityPocketMode shundoWalk shundoEncounterIdOnly shundoFeed shundoLive shundoModuleSearch shundoModuleMap shundoSpecies shundoExcludeSpecies shundoExcludeCaught shundoGap shundoMaxKm shundoMinIv shundoCatchAll shundoUseTransferRules shundoBerries shundoBackgrounds shundoExtraMin shundoLiveInterval shundoLiveArea shinyScan shinyScanSpeed shinyScanSpecies shinyScanDailyLimit shinyScanNotify shinyScanStopWalk shinyScanHold smartBattle smartHealEnabled smartHealWhen smartHealThreshold smartHealRevive smartHealFull smartCatchEnabled smartCatchBall smartCatchMaxBall smartCatchBerry smartCatchPremium smartCatchPremiumIv smartCatchPremiumRare smartCatchHighCp smartCatchHighLevel smartCatchGrade smartCatchVariety smartCatchSpeed smartCatchShinyOnly smartCatchBackgroundOnly smartCatchCurve smartCatchSpinGyms smartCatchAutoBall smartCatchAutoBallTarget smartCatchCandySpecies smartCatchCatchSpecies vgpTriggerEnabled vgpTriggerMetric vgpTriggerWindow vgpTriggerOff vgpTriggerOn gymAutomationDeploy gymAutomationFeed gymAutomationSpin gymAutomationOverlay gymAutomationFallback gymAutomationFeedRemote gymAutomationTag gymAutomationNanabReserve gymAutomationRazzReserve buddyEmotionOverlay buddyEmotionEnabled buddyEmotionBerry buddyEmotionBerries buddyEmotionReserve buddyEmotionGifts buddyEmotionBattle throwAlwaysHit researchClaim researchRemove researchCatch researchClaimSpecial researchClaimTimed researchClaimOther researchTasks researchTaskSnapshot researchTaskThrow researchTaskBerry researchTaskEvolve researchSelected researchCatalog researchCatalogFormat joystickRadius vgpTriggerEncountersHourEnabled vgpTriggerEncountersHourOff vgpTriggerEncountersHourOn vgpTriggerEncountersDayEnabled vgpTriggerEncountersDayOff vgpTriggerEncountersDayOn vgpTriggerEncountersWeekEnabled vgpTriggerEncountersWeekOff vgpTriggerEncountersWeekOn vgpTriggerCatchesHourEnabled vgpTriggerCatchesHourOff vgpTriggerCatchesHourOn vgpTriggerCatchesDayEnabled vgpTriggerCatchesDayOff vgpTriggerCatchesDayOn vgpTriggerCatchesWeekEnabled vgpTriggerCatchesWeekOff vgpTriggerCatchesWeekOn vgpTriggerStopsHourEnabled vgpTriggerStopsHourOff vgpTriggerStopsHourOn vgpTriggerStopsDayEnabled vgpTriggerStopsDayOff vgpTriggerStopsDayOn vgpTriggerStopsWeekEnabled vgpTriggerStopsWeekOff vgpTriggerStopsWeekOn").split(" ");
    private static final Set<String> BOOLEANS=new HashSet<>(Arrays.asList(("ezBuddyCycle ezBuddyBattle ezIncludeMaxMegas ezLeaderFast incenseBirdAuto incenseRoutes skipTeleportConfirm concealUsername bulkTransferSpecials giftBatchFullBag giftBatchPinPostcards autoRocketWalk autoRocketSkipTargetSpins autoRocketTransferRules autoMaxWalk autoMaxStation autoMaxCollect autoGymWalk autoGymDeploy autoGymFeed autoRaidStopOnShiny autoRaidWalk autoRaidFreePass autoRaidPremiumPass autoRaidRazzBerry autoRaidGoldenRazzBerry locationSpoofing idleWalking darkTheme joystickVisible spawnBooster vgpOverlay vgpStatusOverlay vgpStopOnCooldown autoIncubate incubateLongest eggPreview cooldownOverlay localTimeOverlay encounterCounter encounterOverlay encounterBerry gymRepeatEnabled raidPremiumCatch pinapGuaranteedCatches scatterbugPinap acrylicUi quickMenuIconsOnly itemTransfer quickSpin autoLuckyEgg autoStarPiece autoTransfer transferKeepAll transferOverlay evolveTransferEnabled autoDismiss throwAr curve ivCatch ivOwned catchChance catchPreview autoBall autoThrow autoThrowOnMap blockNonShiny radiusSpin showRewards skipCutscenes friendLevelUpLuckyEgg routeGiftExchange batteryLowRes batteryFps20 batteryLowQuality batteryNoWorld proximityPocketMode shundoWalk shundoEncounterIdOnly shundoFeed shundoLive shundoModuleSearch shundoModuleMap shundoExcludeCaught shundoCatchAll shundoUseTransferRules shundoBackgrounds shinyScan shinyScanNotify shinyScanStopWalk shinyScanHold smartBattle smartHealEnabled smartHealRevive smartHealFull smartCatchEnabled smartCatchPremium smartCatchPremiumIv smartCatchPremiumRare smartCatchCurve smartCatchSpinGyms smartCatchAutoBall smartCatchShinyOnly smartCatchBackgroundOnly vgpTriggerEnabled gymAutomationDeploy gymAutomationFeed gymAutomationSpin gymAutomationOverlay gymAutomationFallback gymAutomationFeedRemote buddyEmotionOverlay buddyEmotionEnabled buddyEmotionGifts buddyEmotionBattle throwAlwaysHit researchClaim researchRemove researchCatch researchClaimSpecial researchClaimTimed researchClaimOther researchTasks researchTaskSnapshot researchTaskThrow researchTaskBerry researchTaskEvolve vgpTriggerEncountersHourEnabled vgpTriggerEncountersDayEnabled vgpTriggerEncountersWeekEnabled vgpTriggerCatchesHourEnabled vgpTriggerCatchesDayEnabled vgpTriggerCatchesWeekEnabled vgpTriggerStopsHourEnabled vgpTriggerStopsDayEnabled vgpTriggerStopsWeekEnabled").split(" ")));
    private static void require(boolean yes,String message)throws JSONException{if(!yes)throw new JSONException(message);}
    private static double number(Object o,double min,double max,String label)throws JSONException{
        require(o instanceof Number,"Invalid "+label);double n=((Number)o).doubleValue();require(Double.isFinite(n)&&n>=min&&n<=max,"Invalid "+label);return n;
    }
    private static void integer(Object o,int max,String label)throws JSONException{double n=number(o,0,max,label);require(n==Math.rint(n),"Invalid "+label);}
    private static void bool(Object o,String label)throws JSONException{require(o instanceof Boolean,"Invalid "+label);}
    /** Quick menu entries that can be hidden and reordered; equals Control.QUICK_MENU_ENTRIES (checked by the tests). */
    static final int QUICK_MENU_ENTRIES=19;
    // Comma-separated quick menu entry IDs, each at most once. Missing IDs are filled in on load.
    private static void quickMenuOrder(String value)throws JSONException{
        if(value.isEmpty())return;
        String[] parts=value.split(",",-1);require(parts.length<=QUICK_MENU_ENTRIES,"Invalid quick menu order");
        boolean[] seen=new boolean[QUICK_MENU_ENTRIES];
        for(String part:parts){
            int id;try{id=Integer.parseInt(part);}catch(NumberFormatException e){throw new JSONException("Invalid quick menu order");}
            require(id>=0&&id<QUICK_MENU_ENTRIES&&!seen[id],"Invalid quick menu order");seen[id]=true;
        }
    }
    public static void validate(JSONObject root)throws JSONException{
        require("PGRazor settings".equals(root.optString("format")),"Unsupported settings backup");
        require(number(root.get("version"),1,1,"backup version")==1,"Unsupported settings backup");
        double speed=number(root.get("speedKmh"),0,MotionEngine.MAX_SPEED_KMH,"speed");require(MotionEngine.validSpeed(speed),"Invalid speed");
        JSONObject settings=root.getJSONObject("settings");
        for(String key:keys(settings))setting(key,settings.get(key));
        JSONObject preferences=root.getJSONObject("preferences");
        for(String scope:keys(preferences)){JSONObject group=preferences.getJSONObject(scope);
            require(Arrays.asList("pgrazor-map","pgrazor-overlays","pgrazor-saved-places-v1","pgrazor-livefeed","gym-itinerary-v1").contains(scope),"Unknown settings group");
            for(String key:keys(group))preference(scope,key,group.get(key));
        }
        routes(root);
    }
    /** Saved GPX routes sit beside the settings groups, where versions that do not know them ignore them. */
    static final String ROUTES="gpxRoutes";
    // Keep the two-field route format readable by older builds. Labels follow visit order.
    private static final String STOP_NAMES="gpxStopNames";
    /** Most point text one backup carries for all its routes together. */
    static final int ROUTE_CHARS=8*1024*1024;
    private static final java.util.regex.Pattern COORDINATE=java.util.regex.Pattern.compile("-?[0-9]{1,3}(\\.[0-9]+)?");
    /**
     * Adds the saved routes to a new backup as {"name":..., "points":"lat,lon lat,lon ..."} and returns
     * the names of those left out, because an import would refuse them or they no longer fit.
     */
    public static List<String> putRoutes(JSONObject root,List<GpxRoute> routes)throws JSONException{
        List<String> skipped=new ArrayList<>();Set<String> names=new HashSet<>();JSONArray out=new JSONArray();JSONObject labels=new JSONObject();int chars=0;
        for(GpxRoute route:routes){
            StringBuilder points=new StringBuilder();
            for(double[] p:route.points()){if(points.length()>0)points.append(' ');points.append(GpxCodec.coord(p[0])).append(',').append(GpxCodec.coord(p[1]));}
            JSONArray marks=route.hasPointNames()?new JSONArray(Arrays.asList(route.pointNames())):null;
            int cost=points.length()+(marks==null?0:labelBytes(marks));
            if(out.length()>=GpxStore.MAX_FILES||cost>ROUTE_CHARS-chars||!names.add(route.name.toLowerCase(Locale.ROOT))){skipped.add(route.name);continue;}
            if(marks!=null)labels.put(route.name,marks);
            chars+=cost;out.put(new JSONObject().put("name",route.name).put("points",points.toString()));
        }
        if(labels.length()>0)root.put(STOP_NAMES,labels);else root.remove(STOP_NAMES);
        root.put(ROUTES,out);return skipped;
    }
    private static int labelBytes(JSONArray labels)throws JSONException{
        // Include indentation in SettingsBackup's pretty-printed JSON and the nested object.
        return labels.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8).length+4*(labels.length()+1);
    }
    /** The checked saved routes of a backup, none for one made before backups had them. */
    public static List<GpxRoute> routes(JSONObject root)throws JSONException{
        if(!root.has(ROUTES)){require(!root.has(STOP_NAMES),"Missing GPX routes");return Collections.emptyList();}
        JSONObject labels=root.has(STOP_NAMES)?root.getJSONObject(STOP_NAMES):new JSONObject();
        int labeled=0;
        require(root.get(ROUTES) instanceof JSONArray,"Invalid GPX routes");
        JSONArray list=root.getJSONArray(ROUTES);require(list.length()<=GpxStore.MAX_FILES,"Too many GPX routes");
        List<GpxRoute> out=new ArrayList<>();Set<String> names=new HashSet<>();int chars=0;
        for(int i=0;i<list.length();i++){
            require(list.get(i) instanceof JSONObject,"Invalid GPX route");JSONObject route=list.getJSONObject(i);
            // Only a name and its points: nothing about a walk in progress is accepted.
            require(route.length()==2&&route.opt("name") instanceof String&&route.opt("points") instanceof String,"Invalid GPX route");
            String name=route.getString("name"),text=route.getString("points");
            require(text.length()<=ROUTE_CHARS-chars,"GPX routes are too large");chars+=text.length();
            String[] parts=text.split(" ",GpxCodec.MAX_POINTS+1);require(parts.length<=GpxCodec.MAX_POINTS,"Too many points in a GPX route");
            double[][] points=new double[parts.length][];
            for(int j=0;j<parts.length;j++){
                String[] pair=parts[j].split(",",3);
                require(pair.length==2&&COORDINATE.matcher(pair[0]).matches()&&COORDINATE.matcher(pair[1]).matches(),"Invalid GPX route point");
                points[j]=new double[]{Double.parseDouble(pair[0]),Double.parseDouble(pair[1])};
            }
            String[] marks=null;
            if(labels.has(name)){
                JSONArray values=labels.getJSONArray(name);
                require(values.length()==parts.length,"Wrong number of GPX stop names");
                marks=new String[parts.length];
                for(int j=0;j<marks.length;j++){
                    require(values.get(j) instanceof String,"Invalid GPX stop name");
                    marks[j]=values.getString(j);
                    require(marks[j].equals(GpxRoute.cleanLabel(marks[j])),"Invalid GPX stop name");
                }
                chars+=labelBytes(values);require(chars<=ROUTE_CHARS,"GPX routes are too large");
                labeled++;
            }
            GpxRoute checked;
            try{checked=new GpxRoute(name,points,marks);}catch(IllegalArgumentException invalid){throw new JSONException("Invalid GPX route: "+invalid.getMessage());}
            require(checked.name.equals(name)&&names.add(name.toLowerCase(Locale.ROOT)),"Invalid GPX route name");
            out.add(checked);
        }
        require(labeled==labels.length(),"Unknown GPX route for stop names");
        return out;
    }
    /**
     * Takes every value an import would refuse out of a new backup and returns their names, so that one bad
     * value costs only itself and not the whole export.
     */
    public static List<String> removeInvalid(JSONObject root)throws JSONException{
        List<String> removed=new ArrayList<>();
        JSONObject settings=root.getJSONObject("settings"),preferences=root.getJSONObject("preferences");
        for(String key:keys(settings))try{setting(key,settings.get(key));}catch(JSONException|RuntimeException bad){settings.remove(key);removed.add(key);}
        for(String scope:keys(preferences)){JSONObject group=preferences.getJSONObject(scope);
            for(String key:keys(group))try{preference(scope,key,group.get(key));}catch(JSONException|RuntimeException bad){group.remove(key);removed.add(key);}
        }
        return removed;
    }
    private static List<String> keys(JSONObject object){List<String> out=new ArrayList<>();for(Iterator<String> it=object.keys();it.hasNext();)out.add(it.next());return out;}
    private static final Set<String> ALLOWED=new HashSet<>(Arrays.asList(SETTINGS));
    private static void setting(String key,Object raw)throws JSONException{
        require(ALLOWED.contains(key),"Unknown setting: "+key);require(raw instanceof String,"Invalid setting: "+key);String value=(String)raw;
        if(BOOLEANS.contains(key)){require(value.equals("true")||value.equals("false"),"Invalid "+key);return;}
        if(key.equals("buddyEmotionBerries")){require(BuddyEmotionPreferences.validBerries(value),"Invalid buddy berry priority");return;}
        if(key.equals("itemRules")||key.equals("itemLimits")){itemRules(value);return;}
        if(key.equals("transferKeepSpecies")||key.equals("evolveTransferSpecies")){keepSpecies(value);return;}
        if(key.equals("shinyScanSpecies")){try{AutoRaidPreferences.normalizeBosses(value);}catch(IllegalArgumentException invalid){throw new JSONException("Invalid Shiny Scanner species");}return;}
        if(key.equals("autoRocketSpecies")){try{AutoRocketPreferences.normalizeSpecies(value);}catch(IllegalArgumentException invalid){throw new JSONException("Invalid Auto Rocket species");}return;}
        if(key.equals("autoMaxBosses")){try{AutoRaidPreferences.normalizeBosses(value);}catch(IllegalArgumentException invalid){throw new JSONException(invalid.getMessage());}return;}
        if(key.equals("autoRaidBosses")){try{AutoRaidPreferences.normalizeBosses(value);}catch(IllegalArgumentException invalid){throw new JSONException(invalid.getMessage());}return;}
        if(key.equals("autoRaidBossLimits")){try{AutoRaidPreferences.normalizeBossLimits(value,null);}catch(IllegalArgumentException invalid){throw new JSONException(invalid.getMessage());}return;}
        if(key.equals("shundoMaxKm")){require(java.util.Arrays.asList("0","1","5","10","25","50","100","500").contains(value),"Invalid Shiny Sniper max distance");return;}
        if(key.equals("shundoMinIv")){require(value.equals("100")||value.equals("90")||value.equals("80")||value.equals("0"),"Invalid Shiny Sniper min IV");return;}
        if(key.equals("shundoGap")){require(value.equals("0")||value.equals("10")||value.equals("30")||value.equals("60")||value.equals("90"),"Invalid Shiny Sniper teleport gap");return;}
        if(key.equals("shundoLiveInterval")){require(value.equals("30")||value.equals("60")||value.equals("180")||value.equals("300")||value.equals("600"),"Invalid Shiny Sniper feed refresh");return;}
        if(key.equals("shundoLiveArea")){require(value.equals("world")||value.matches("(na|sa|eu|af|as|oc)(,(na|sa|eu|af|as|oc)){0,4}"),"Invalid Shiny Sniper feed area");return;}
        if(key.equals("shundoExcludeSpecies")){keepSpecies(value);require(value.isEmpty()||value.split(",").length<=500,"Too many excluded Shiny Sniper species");return;}
        if(key.equals("shundoSpecies")){keepSpecies(value);require(value.isEmpty()||value.split(",").length<=500,"Too many Shiny Sniper species");return;}
        if(key.equals("smartCatchCandySpecies")){keepSpecies(value);require(value.isEmpty()||value.split(",").length<=SmartCatchPreferences.MAX_CANDY_SPECIES,"Too many candy species");return;}
        if(key.equals("smartCatchCatchSpecies")){keepSpecies(value);require(value.isEmpty()||value.split(",").length<=SmartCatchPreferences.MAX_CATCH_SPECIES,"Too many catch-only species");return;}
        if(key.equals("quickMenuOrder")){quickMenuOrder(value);return;}
        if(key.equals("ezBuddyTag")){try{require(GymAutomationPreferences.normalizedTag(value).equals(value),"Invalid buddy tag");}catch(IllegalArgumentException invalid){throw new JSONException("Invalid buddy tag");}return;}
        if(key.equals("gymAutomationTag")){try{require(GymAutomationPreferences.normalizedTag(value).equals(value),"Invalid defender tag");}catch(IllegalArgumentException invalid){throw new JSONException("Invalid defender tag");}return;}
        if(key.equals("researchSelected")){researchTemplates(value);return;}
        if(key.equals("researchCatalog")){researchCatalog(value);return;}
        if(key.equals("researchCatalogFormat")){require(value.equals("2"),"Invalid research task list");return;}
        if(key.equals("berryPriority")){try{BerryPriority.parse(value);}catch(IllegalArgumentException invalid){throw new JSONException("Invalid berry priorities");}return;}
        if(key.equals("concealUsernameText")){require(!value.isEmpty()&&value.length()<=24,"Invalid replacement name");for(int i=0;i<value.length();i++){char c=value.charAt(i);require((c>='0'&&c<='9')||(c>='A'&&c<='Z')||(c>='a'&&c<='z'),"Invalid replacement name");}return;}
        // "0" is the off value of backups made before VGP+ took an ordered berry list.
        if(key.equals("smartCatchBerry")&&value.equals("0"))return;
        if(key.equals("shundoBerries")&&BerryPriority.SNIPER_NONE.equals(value))return;
        if(key.equals("smartCatchBerry")||key.equals("shundoBerries")){
            try{BerryPriority.parse(value,BerryPriority::validVgpId);}
            catch(IllegalArgumentException invalid){throw new JSONException("Invalid berry priorities for "+key);}
            return;
        }
        int n;try{n=Integer.parseInt(value);}catch(NumberFormatException e){throw new JSONException("Invalid "+key);}
        if(key.equals("shinyScanSpeed")){require(n>=0&&n<=2,"Invalid Shiny Scanner speed");return;}
        if(key.equals("shinyScanDailyLimit")){require(n==0||n==2000||n==5000||n==8000,"Invalid Shiny Scanner daily limit");return;}
        if(key.equals("autoRocketTargets")){require(n==0||n==1,"Invalid Auto Rocket battles");return;}
        if(key.equals("autoRocketGruntTypes")){require(n>=1&&n<=AutoRocketPreferences.GRUNTS_ALL,"Invalid Auto Rocket grunt types");return;}
        if(key.equals("autoRocketMaxBattles")){require(n>=AutoRocketPreferences.MAX_BATTLES_MIN&&n<=AutoRocketPreferences.MAX_BATTLES_MAX,"Invalid Auto Rocket battle count");return;}
        if(key.equals("autoRocketMaxDistanceKm")){require(n==0||n==1||n==2||n==5||n==10,"Invalid Auto Rocket distance limit");return;}
        if(key.equals("ezDailiesSteps")){require(n>=0&&n<=511,"Invalid EZ Button Dailies choice");return;}
        if(key.equals("ezPassMeters")){require(n>=0&&n<=5000,"Invalid free pass distance");return;}
        if(key.equals("ezLeaderBattles")){require(n>=1&&n<=999,"Invalid Team Leader battle count");return;}
        if(key.equals("incenseHeading")){require(n>=-1&&n<360,"Invalid Daily Incense heading");return;}
        if(key.equals("autoMaxTierMask")){require(n>=1&&n<=AutoMaxPreferences.TIER_MASK_ALL,"Invalid Auto Max battles");return;}
        if(key.equals("autoMaxMaxBattles")){require(n>=AutoMaxPreferences.MAX_BATTLES_MIN&&n<=AutoMaxPreferences.MAX_BATTLES_MAX,"Invalid Auto Max battle count");return;}
        if(key.equals("autoMaxMinPlayers")){require(n>=AutoMaxPreferences.MIN_PLAYERS_MIN&&n<=AutoMaxPreferences.MIN_PLAYERS_MAX,"Invalid Auto Max trainers");return;}
        if(key.equals("autoMaxMaxDistanceKm")){require(AutoMaxPreferences.validDistance(n),"Invalid Auto Max distance limit");return;}
        if(key.equals("autoGymRadiusM")){require(AutoGymPreferences.validRadius(n),"Invalid Auto Gym area");return;}
        if(key.equals("autoGymMaxGyms")){require(n>=AutoGymPreferences.MAX_GYMS_MIN&&n<=AutoGymPreferences.MAX_GYMS_MAX,"Invalid Auto Gym count");return;}
        if(key.equals("autoRaidTierMask")){require(n>=0&&n<=127,"Invalid raid tiers");return;}
        if(key.equals("autoRaidMaxRaids")){require(n>=1&&n<=300,"Invalid raid count");return;}
        if(key.equals("autoRaidMinPlayers")){require(n>=1&&n<=20,"Invalid raid players");return;}
        if(key.equals("autoRaidWaitSeconds")){require(n>=15&&n<=120,"Invalid raid wait");return;}
        if(key.equals("autoRaidMaxDistanceKm")){require(AutoRaidPreferences.validDistance(n),"Invalid raid distance limit");return;}
        if(key.equals("quickMenuHidden")){require(n>=0&&n<(1<<QUICK_MENU_ENTRIES),"Invalid quick menu visibility");return;}
        if(key.equals("quickMenuRows")){require(n>=1&&n<=QUICK_MENU_ENTRIES+1,"Invalid quick menu row limit");return;}
        if(key.equals("settingsScalePercent")){require(n>=70&&n<=120&&n%10==0,"Invalid settings scale");return;}
        if(key.equals("uiScalePercent")){require(n==25||n==50||n==75||n==100,"Invalid UI scale");return;}
        // cooldownExtraMin: v0.3.21 only, kept so its backups still import (nothing reads it now).
        if(key.equals("cooldownExtraMin")||key.equals("shundoExtraMin")){require(n==0||n==1||n==2||n==3||n==5,"Invalid extra wait");return;}
        if(key.equals("areaCatch")){require(n==0||n==15||n==30||n==50,"Invalid area catch radius");return;}
        if(key.equals("joystickRadius")){require(n==0||(n>=32&&n<=96),"Invalid joystick radius");return;}
        if(key.equals("buddyBerry")||key.equals("autoBerry")){require(n==0||n==701||n==703||n==705||n==706||n==707||(n==708&&key.equals("autoBerry")),"Invalid berry");return;}
        if(key.equals("buddyEmotionBerry")){require(n==0||n==701||n==703||n==705,"Invalid buddy emotion berry");return;}
        if(key.equals("buddyEmotionReserve")){require(n>=0&&n<=1000,"Invalid buddy emotion reserve");return;}
        if(key.equals("gymAutomationNanabReserve")||key.equals("gymAutomationRazzReserve")){require(n>=0&&n<=1000,"Invalid gym berry reserve");return;}
        if(key.equals("vgpOptions")){require(n>=0&&n<=15,"Invalid Autopilot options");return;}
        if(key.equals("vgpTimerMinutes")){require(n==0||n==15||n==30||n==60||n==90||n==120||n==180||n==240,"Invalid Autopilot timer");return;}
        if(key.equals("smartCatchBall")||key.equals("smartCatchMaxBall")){require(n>=1&&n<=3,"Invalid smart catch ball");return;}
        if(key.equals("smartCatchHighCp")){require(n>=0&&n<=10000,"Invalid high CP threshold");return;}
        if(key.equals("smartCatchHighLevel")){require(n>=0&&n<=50,"Invalid high level threshold");return;}
        if(key.equals("autoBallTarget")||key.equals("smartCatchAutoBallTarget")){require(n>=1&&n<=99,"Invalid auto ball target");return;}
        if(key.equals("vgpTriggerMetric")){require(n>=0&&n<=2,"Invalid Autopilot trigger count");return;}
        if(key.equals("vgpTriggerWindow")){require(n==0||n==1,"Invalid Autopilot trigger period");return;}
        if(key.startsWith("vgpTrigger")&&key.endsWith("Off")){require(n>=1&&n<=VgpTriggerPreferences.MAX,"Invalid Autopilot trigger off value");return;}
        if(key.startsWith("vgpTrigger")&&key.endsWith("On")){require(n>=0&&n<=VgpTriggerPreferences.MAX,"Invalid Autopilot trigger on value");return;}
        if(key.equals("smartCatchSpeed")){require(n>=0&&n<=5,"Invalid smart catch speed");return;}
        if(key.equals("smartCatchGrade")){require(n>=0&&n<=3,"Invalid smart catch throw grade");return;}
        if(key.equals("throwVariety")||key.equals("smartCatchVariety")){require(n>=0&&n<=3,"Invalid throw variety");return;}
        if(key.equals("smartHealWhen")){require(n>=0&&n<=2,"Invalid smart healing schedule");return;}
        if(key.equals("smartHealThreshold")){require(n==25||n==50||n==75||n==100,"Invalid smart healing threshold");return;}
        if(key.equals("transferKeepIv")){require(n>=0&&n<=100,"Invalid transfer IV cutoff");return;}
        if(key.equals("transferKeepLevel")){require(n>=0&&n<=50,"Invalid transfer keep level");return;}
        if(key.equals("transferShinyMinIv")){require(n>=0&&n<=100,"Invalid shiny minimum IV");return;}
        if(key.equals("evolveTransferMode")){require(n>=0&&n<=2,"Invalid evolve transfer mode");return;}
        if(key.equals("evolveTransferStages")){require(n==1||n==2,"Invalid evolve transfer stages");return;}
        if(key.equals("evolveTransferMaxCandy")){require(n==0||n==12||n==25||n==50||n==100||n==200,"Invalid evolve transfer candy limit");return;}
        if(key.equals("pvpKeepLeagues")){require(n>=0&&n<=7,"Invalid PvP leagues");return;}
        if(key.equals("pvpOptions")){require(n==0||n==1,"Invalid PvP auto attack option");return;}
        if(key.equals("pvpGreatRank")||key.equals("pvpUltraRank")||key.equals("pvpMasterRank")){require(n>=1&&n<=4096,"Invalid PvP rank");return;}
        int max=key.equals("battleOptions")?1023:key.equals("transferProtect")?131071:key.equals("transferProtectSplit")||key.equals("transferProtectShadow")||key.equals("transferProtectMax")||key.equals("transferProtectMeltan")?1:key.equals("grade")?3:key.equals("mapTap")?3:key.equals("storageIv")||key.equals("storageIvFormat")||key.equals("ivCatchFormat")||key.equals("ivOwnedFormat")?4:7;
        require(n>=0&&n<=max,"Invalid "+key);
    }
    private static void preference(String scope,String key,Object value)throws JSONException{
        if(scope.equals("gym-itinerary-v1")){
            require(key.equals("entries")&&value instanceof String,"Invalid gym list");
            try{GymItinerary.saved((String)value);}catch(IllegalArgumentException e){throw new JSONException("Invalid gym list");}
        }
        else if(scope.equals("pgrazor-map")){require(Arrays.asList("Stops","Gyms","Raids").contains(key),"Unknown map setting");bool(value,key);}
        else if(scope.equals("pgrazor-overlays")){require(Arrays.asList("cooldown.fx","cooldown.fy","vgp.fx","vgp.fy","transfer.fx","transfer.fy","gym-feed.fx","gym-feed.fy","local-time.fx","local-time.fy","nearby.fx","nearby.fy","automation.fx","automation.fy","buddy-emotion.fx","buddy-emotion.fy","catch-chance.fx","catch-chance.fy","encounters.fx","encounters.fy","game-routes.fx","game-routes.fy","shiny.fx","shiny.fy","shundo.fx","shundo.fy").contains(key),"Unknown overlay setting");number(value,0,1,key);}
        else if(scope.equals("pgrazor-saved-places-v1")){require(key.equals("places")&&value instanceof String,"Invalid favorites");places((String)value);}
        else if(key.equals("category"))integer(value,5,key);
        else if(key.equals("radius"))integer(value,3,key);
        else if(key.equals("minIv"))integer(value,3,key);
        else if(key.equals("myShinies"))bool(value,key);
        else if(key.equals("nearbySources"))integer(value,7,key);
        else if(key.equals("nearbyShow"))integer(value,63,key);
        else if(key.equals("nearbyMinIv"))integer(value,100,key);
        else if(key.equals("nearbyOverlay"))integer(value,2,key);
        else if(key.equals("nearbyOverlayAlpha"))integer(value,100,key);
        else if(key.equals("nearbyOverlayTap"))integer(value,2,key);
        else if(key.matches("nearbyOverlay[WH][12]"))integer(value,4000,key);
        else if(key.equals("filters_v1")||key.equals("filter_presets_v1")){
            require(value instanceof String&&((String)value).length()<=150000,"Invalid feed filters");
            Object parsed=new JSONTokener((String)value).nextValue();require(parsed instanceof JSONObject||parsed instanceof JSONArray,"Invalid feed filters");
            require(parsed instanceof JSONObject,"Invalid feed filters");
            if(key.equals("filters_v1"))LiveFeedFilters.fromJson((JSONObject)parsed);
            else{
                JSONObject presets=(JSONObject)parsed;require(presets.length()<=25,"Too many filter presets");
                for(Iterator<String> names=presets.keys();names.hasNext();){String name=names.next();require(!name.trim().isEmpty()&&name.length()<=40,"Invalid preset name");LiveFeedFilters.fromJson(presets.getJSONObject(name));}
            }
        }else throw new JSONException("Unknown feed setting");
    }
    // Field research task templates picked for auto-delete (as ResearchPreferences keeps them).
    private static void researchTemplates(String value)throws JSONException{
        if(value.isEmpty())return;
        String[] parts=value.split(",",-1);require(parts.length<=ResearchPreferences.MAX_TEMPLATES,"Too many research tasks");Set<String> seen=new HashSet<>();
        for(String t:parts)require(ResearchPreferences.validTemplate(t)&&seen.add(t),"Invalid research task");
    }
    // The research tasks seen so far ("template<TAB>task<TAB>reward[<TAB>category]" lines), so an import
    // lists the picked tasks without visiting stops to see them again (issue #117).
    private static void researchCatalog(String value)throws JSONException{
        if(value.isEmpty())return;
        String[] lines=value.split("\n",-1);require(lines.length<=ResearchPreferences.MAX_TEMPLATES,"Too many research tasks");
        Set<String> seen=new HashSet<>();
        for(String line:lines){
            String[] parts=line.split("\t",-1);
            require((parts.length==3||parts.length==4)&&ResearchPreferences.validTemplate(parts[0])&&seen.add(parts[0]),"Invalid research task list");
            for(int i=1;i<parts.length;i++)require(parts[i].length()<=ResearchPreferences.MAX_TEXT&&parts[i].indexOf('\r')<0,"Invalid research task list");
        }
    }
    private static void keepSpecies(String value)throws JSONException{
        require(value.length()<=10000,"Keep list too large");Set<Integer> ids=new HashSet<>();
        if(value.isEmpty())return;
        for(String token:value.split(",",-1)){require(token.matches("[1-9][0-9]{0,3}"),"Invalid keep species");int id=Integer.parseInt(token);require(id>=1&&id<=2000&&ids.add(id),"Invalid keep species");}
        require(ids.size()<=2000,"Too many keep species");
    }
    private static void itemRules(String value)throws JSONException{
        require(value.length()<=30000,"Item limits too large");Set<Integer> ids=new HashSet<>();
        for(String row:value.split(";")){if(row.isEmpty())continue;require(row.matches("[0-9]{1,7}:[0-9]{1,6}"),"Invalid item limit");String[] pair=row.split(":");int id=Integer.parseInt(pair[0]),cap=Integer.parseInt(pair[1]);require(id>0&&cap<=100000&&ids.add(id),"Invalid item limit");}
    }
    private static void places(String value)throws JSONException{
        require(value.length() <= SavedPlaces.JSON_LIMIT, "Favorites data too large");
        JSONArray list = new JSONArray(value);
        require(list.length() <= SavedPlaces.LIMIT, "Too many favorites");
        Set<String> ids = new HashSet<>(), names = new HashSet<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject p = list.getJSONObject(i);
            String id = p.getString("id"), name = p.getString("name");
            require(!id.isEmpty() && id.length() <= 64 && ids.add(id), "Invalid favorite ID");
            require(!name.trim().isEmpty() && name.length() <= SavedPlaces.NAME_LIMIT
                    && names.add(name.trim().toLowerCase(Locale.ROOT)), "Invalid favorite name");
            require(p.optString("folder", "").length() <= SavedPlaces.NAME_LIMIT, "Invalid favorite folder");
            number(p.get("latitude"), -90, 90, "favorite latitude");
            number(p.get("longitude"), -180, 180, "favorite longitude");
        }
    }
}
