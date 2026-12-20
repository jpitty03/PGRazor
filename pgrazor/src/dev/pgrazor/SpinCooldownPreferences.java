package dev.pgrazor;

import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Pure Java configuration for the rolling 24-hour PokéStop spin limit and cooldown routine.
 * Stored per account alongside Control's other properties.
 */
public final class SpinCooldownPreferences {
    public static final int MAX_LIMIT = 100000;
    public static final int DEFAULT_LIMIT = 1200;
    public static final int DEFAULT_ROTATION = 1;
    public static final int MAX_MIN_MINUTES = 1440;
    public static final int DEFAULT_MIN_MINUTES = 0;

    public static final int WALK_NEARBY = 0, WALK_GPX = 1;
    public static final int ACT_RAID = 1, ACT_ROCKET = 2, ACT_MAX = 4, ACT_GYM = 8, ACT_ROUTES = 16, ACT_WALK = 32;

    private static final Pattern ROUTE_ID = Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    public boolean enabled = false;
    static final String[] MODES={"Balanced Automation","Spin Priority","Catch Priority","Custom Sequence"};
    // Optional responses. A cleared bit means no intervention by Action.
    static final int FULL=1,LOW=2,EMPTY=4,ITEMS=8,POKEMON=16,CAP=32,RESTORE=64;
    int responses=127,walkShare;
    boolean responds(int condition){return (responses&condition)!=0;}
    int collectionLanes(){
        return lanes|(areaRadius>0?1:0)|(areaSpin?2:0);
    }
    boolean walkPriority(){return mode>=0&&walkShare>0&&continuousWalk&&(collectionLanes()&1)!=0;}
    static final class WalkBudget {
        long walk,other,last;
        boolean collecting;
        void reset(){last=walk=other=0;collecting=false;}
        void sample(long now,boolean active,boolean scheduled){
            long delta=last==0?0:Math.min(5000,Math.max(0,now-last));
            last=now;
            if(!active)return;
            if(scheduled)other+=delta;else walk+=delta;
        }
        long remaining(int share){
            if(share<=0||share>=100)return 0;
            // A five-minute opening block, then repay activity time between units.
            return Math.max(0,Math.max(300000L,other*share/(100-share))-walk);
        }
        boolean due(int share){
            long left=remaining(share);
            collecting=left>0&&(collecting||walk<300000L||left>=30000L);
            return collecting;
        }
    }
    static final int[] AREA_CATCH_RADII={0,15,30,50};
    static int validAreaRadius(int m){for(int r:AREA_CATCH_RADII)if(r==m)return m;return 0;}
    int areaRadius; boolean areaSpin;
    void setAreaRadius(int m){
        areaRadius=validAreaRadius(m);
        if(areaRadius>0){lanes|=1;catchPokemon=true;shinyScanner=false;}
    }
    boolean shinyScanner;
    int shinyMode=2; // 1 normal, 2 priority, 3 shiny only
    int scanMode(){return mode>=0&&shinyScanner&&(collectionLanes()&1)!=0?shinyMode:0;}
    int mode=-1, lanes=3, stopMinutes, finish, nearbyCount=100;
    boolean bag, movingOnly=true;
    String preset="";
    int[] boost=new int[6];
    // Minutes, spins, catches, metres, clock minute+1, dependency, cap, full, low, all, timeout, retries, delay, travel mask.
    int[][] rules=new int[7][14];
    {for(int[] r:rules){r[10]=25;r[12]=90;r[13]=3;}}
    boolean managed(){return enabled||mode>=0;}
    static SpinCooldownPreferences defaults(int m){
        SpinCooldownPreferences p=new SpinCooldownPreferences();
        p.walkShare=m==0?50:0;p.responses=m==3?0:127;
        p.mode=m;p.enabled=m!=3;p.blockManualSpin=true;p.immediate=m!=1;
        p.continuousWalk=p.walkAll=m!=3;p.bag=m==0||m==2;
        p.autoRocket=p.autoGym=p.gifts=m==0||m==1;
        p.gameRoutes=p.catchPokemon=m!=3;p.lanes=m==3?0:3;
        p.limits[1]=3;p.limits[4]=3;
        return p;
    }
    boolean eligible(int i,long seconds,long spins,long catches,long meters,int minute,int completed,boolean cap,boolean full,boolean low){
        int[] r=rules[i];
        boolean[] passed={seconds>=r[0]*60L,spins>=r[1],catches>=r[2],meters>=r[3],minute>=r[4]-1,
            (completed&r[5])!=0,cap,full,low};
        int required=0,met=0;
        for(int j=0;j<9;j++)if(r[j]!=0){required++;if(passed[j])met++;}
        return required==0||(r[9]==1?met==required:met>0);
    }
    String schedule(){
        StringBuilder b=new StringBuilder();
        for(int[] row:rules)for(int v:row)b.append(v).append(',');
        for(int v:boost)b.append(v).append(',');
        return b.toString();
    }
    void readSchedule(String raw){
        if(raw.isEmpty())return;
        String[] fields=raw.split(",");
        if(fields.length!=102&&fields.length!=104)return;
        int[][] temp=new int[7][14];int[] items=new int[6];int k=0;
        try{
            for(int[] row:temp)for(int j=0;j<14;j++){
                int n=Integer.parseInt(fields[k++]);if(n<0||n>100000)return;row[j]=n;
            }
            for(int j=0;k<fields.length;j++){int n=Integer.parseInt(fields[k++]);if(n<0||n>100000)return;items[j]=n;}
            rules=temp;boost=items;
        }catch(NumberFormatException ignored){}
    }
    public int[] order={2,8,16,32,1,4,64};
    public int[] limits={1,1,1,1,1,100,1};
    public int cycles=1, catches, throwsMax;
    public int[] reserve={0,0,0};
    public boolean gifts, waitOnly, immediate;
    public int breakEvery, breakMinutes=15;
    boolean sequenceDue(boolean cooling,boolean finished){
        return immediate ? !finished && travelActivityMask()!=0 : cooling&&responds(CAP);
    }
    long restMs(int completed){
        return breakEvery>0 && completed%breakEvery==0 && (cycles==0||completed<cycles)
            ? breakMinutes*60000L : 0;
    }
    void planFrom(SpinCooldownPreferences src){
        shinyScanner=src.shinyScanner;shinyMode=src.shinyMode;
        skipGymAtCoinCap=src.skipGymAtCoinCap;defenderTarget=src.defenderTarget;defenderGoal=src.defenderGoal;sessionMask=src.sessionMask;responses=src.responses;walkShare=src.walkShare;areaRadius=src.areaRadius;areaSpin=src.areaSpin;mode=src.mode;lanes=src.lanes;bag=src.bag;preset=src.preset;stopMinutes=src.stopMinutes;finish=src.finish;
        movingOnly=src.movingOnly;nearbyCount=src.nearbyCount;boost=src.boost.clone();
        for(int i=0;i<7;i++)rules[i]=src.rules[i].clone();
        order=src.order.clone(); limits=src.limits.clone(); reserve=src.reserve.clone();
        cycles=src.cycles; catches=src.catches; throwsMax=src.throwsMax;walkAll=src.walkAll;continuousWalk=src.continuousWalk;
        immediate=src.immediate;
        breakEvery=src.breakEvery;breakMinutes=src.breakMinutes;
        gifts=src.gifts; waitOnly=src.waitOnly;
    }
    String plan(){
        StringBuilder b=new StringBuilder();
        for(int[] a:new int[][]{order,limits,reserve}) for(int v:a)b.append(v).append(",");
        return b.toString()+cycles+","+catches+","+throwsMax+","+(gifts?1:0)+","+(waitOnly?1:0);
    }
    static SpinCooldownPreferences parsePlan(String encoded){
        SpinCooldownPreferences p=new SpinCooldownPreferences();
        String[] f=encoded.split(",",-1);
        if(f.length!=22)throw new IllegalArgumentException("Invalid sequence");
        int i=0,mask=0;
        for(int[] a:new int[][]{p.order,p.limits,p.reserve})for(int j=0;j<a.length;j++){
            int n=Integer.parseInt(f[i++]);
            if(n<(a==p.reserve?0:1)||n>100000)throw new IllegalArgumentException("Invalid count");
            if(a==p.order){if(Integer.bitCount(n)!=1||n>64)throw new IllegalArgumentException();mask|=n;}
            a[j]=n;
        }
        if(mask!=127)throw new IllegalArgumentException("Duplicate activity");
        p.cycles=Integer.parseInt(f[i++]);p.catches=Integer.parseInt(f[i++]);p.throwsMax=Integer.parseInt(f[i++]);
        p.gifts=f[i++].equals("1");p.waitOnly=f[i].equals("1");
        if(p.cycles<0||p.catches<0||p.throwsMax<0||!encoded.equals(p.plan()))throw new IllegalArgumentException();
        return p;
    }
    public int limit = DEFAULT_LIMIT;
    public int rotation = DEFAULT_ROTATION;
    public int minWaitMinutes = DEFAULT_MIN_MINUTES;
    public boolean catchPokemon = true;
    public boolean powerSpots = false;
    public boolean autoRaid = false;
    public boolean autoRocket = false;
    public boolean autoMax = false;
    boolean skipGymAtCoinCap=true;
    int defenderTarget=5,defenderGoal, sessionMask=ACT_RAID;
    public boolean autoGym = false;
    public boolean gameRoutes = false;
    public boolean autoWalk = false;
    public boolean walkAll = false;
    public boolean continuousWalk = false;
    public int autoWalkMode = WALK_NEARBY;
    public String autoWalkRouteId = "";
    public String autoWalkRouteName = "";
    public boolean blockManualSpin = false;

    public synchronized SpinCooldownPreferences copy() {
        SpinCooldownPreferences c = new SpinCooldownPreferences();
        c.planFrom(this); c.enabled = enabled;
        c.limit = limit;
        c.rotation = rotation;
        c.minWaitMinutes = minWaitMinutes;
        c.catchPokemon = catchPokemon;
        c.powerSpots = powerSpots;
        c.autoRaid = autoRaid;
        c.autoRocket = autoRocket;
        c.autoMax = autoMax;
        c.autoGym = autoGym;
        c.gameRoutes = gameRoutes;
        c.autoWalk = autoWalk;c.walkAll=walkAll;
        c.autoWalkMode = autoWalkMode;
        c.autoWalkRouteId = autoWalkRouteId;
        c.autoWalkRouteName = autoWalkRouteName;
        c.blockManualSpin = blockManualSpin;
        return c;
    }

    public synchronized int resumeTarget() { return Math.max(0, limit - rotation); }
    public synchronized long minWaitMs() { return Math.max(0, minWaitMinutes) * 60_000L; }
    boolean catchOnTravel(int activity,boolean walking,boolean held,boolean paused,boolean parking){
        int travel=ACT_WALK|ACT_ROUTES|ACT_GYM|ACT_RAID|ACT_ROCKET|ACT_MAX;
        return managed() && (catchPokemon||areaRadius>0) && held && !paused && walking && !parking
            && Integer.bitCount(activity)==1 && (activity & travel & travelActivityMask())!=0;
    }
    public synchronized int travelActivityMask() {
        if(waitOnly)return 0; int mask = gifts?64:0;
        if (autoRaid) mask |= ACT_RAID;
        if (autoRocket) mask |= ACT_ROCKET;
        if (autoMax) mask |= ACT_MAX;
        if (autoGym) mask |= ACT_GYM;
        if (gameRoutes) mask |= ACT_ROUTES;
        if (autoWalk) mask |= ACT_WALK;
        return mask;
    }
    // A unit is committed only on completion. A refill never advances this cursor.
    static final int REPEAT=-1, WAIT=0;
    int next(int[] done,int cycle,long[] backoff,long now){
        return next(done,cycle,backoff,now,0);
    }
    // Skips expire at the cycle boundary. Retry deadlines also protect an empty repeat loop.
    int next(int[] done,int cycle,long[] backoff,long now,int skipped){
        return next(done,cycle,backoff,now,skipped,127);
    }
    int completedMask(int[] done){
        int result=0;
        for(int i=0;i<limits.length;i++)if(done[i]>=limits[i])result|=1<<i;
        return result;
    }
    int pendingMask(int[] done,int excluded){
        return travelActivityMask()&~(excluded|completedMask(done));
    }
    // Unmet conditions are not skips. They must not exhaust a cycle.
    int next(int[] done,int cycle,long[] backoff,long now,int skipped,int ready){
        int mask=travelActivityMask(),pending=pendingMask(done,skipped);
        for(int kind:order)
            if((pending&ready&kind)!=0&&now>=backoff[kind])return kind;
        return pending==0&&(mask&~sessionMask)!=0&&(cycles==0||cycle<cycles)?REPEAT:WAIT;
    }
    boolean repeatBlockedByDailyCaps(int next,int capped){
        return next==REPEAT&&(travelActivityMask()&~sessionMask&~capped)==0;
    }
    boolean yieldWhileWaiting(int pending,int ready,int next){
        // Action can collect while waiting, even when its sequence was triggered by the spin cap.
        // The independent spin guard still holds the spin lane. Keep legacy Autopilot parking.
        return pending!=0&&next==WAIT&&(mode>=0||immediate||(pending&ready)==0);
    }
    long retryDelay(int pending,int ready,long[] backoff,long now){
        long earliest=Long.MAX_VALUE;
        for(int kind:order)if((pending&ready&kind)!=0)
            earliest=Math.min(earliest,Math.max(0,backoff[kind]-now));
        return earliest==Long.MAX_VALUE?0:earliest;
    }
    // A completed prerequisite remains satisfied even if it also reaches a daily cap.
    // Dependency is an ANY-of mask; optional conditions can still unlock an ANY rule.
    boolean prerequisiteBlocked(int i,int completed,int unavailable){
        int[] r=rules[i];
        int dependency=r[5];
        if(dependency==0||(dependency&completed)!=0||(dependency&~unavailable)!=0)return false;
        if(r[9]!=1)
            for(int j=0;j<9;j++)if(j!=5&&r[j]!=0)return false;
        return true;
    }
    int blockedDependencies(int[] done,int unavailable){
        int completed=completedMask(done),pending=pendingMask(done,unavailable);
        unavailable|=127&~travelActivityMask();
        int blocked=0,previous;
        do{
            previous=blocked;
            for(int i=0;i<limits.length;i++){
                int kind=1<<i;
                if((pending&kind)!=0&&done[i]==0&&prerequisiteBlocked(i,completed,unavailable|blocked))
                    blocked|=kind;
            }
        }while(previous!=blocked);
        return blocked;
    }
    public synchronized String key() {
        return shinyScanner+"|"+shinyMode+"|"+skipGymAtCoinCap+"|"+defenderTarget+"|"+defenderGoal+"|"+sessionMask+"|"+walkShare+"|"+responses+"|"+areaRadius+"|"+areaSpin+"|"+mode+"|"+lanes+"|"+bag+"|"+stopMinutes+"|"+finish+"|"+schedule()+"|"+continuousWalk+"|"+walkAll+"|"+nearbyCount+"|"+movingOnly+"|"+preset+"|"+plan()+"|"+immediate+"|"+breakEvery+"|"+breakMinutes+"|"+enabled + "|" + limit + "|" + rotation + "|" + minWaitMinutes + "|" + catchPokemon + "|"
            + powerSpots + "|" + travelActivityMask() + "|" + autoWalkMode + "|" + autoWalkRouteId + "|" + blockManualSpin;
    }

    public static boolean validRouteId(String id) { return id != null && (id.isEmpty() || ROUTE_ID.matcher(id).matches()); }
    public static String sanitizeRouteName(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length() && out.length() < 80; i++) {
            char c = raw.charAt(i);
            if (c >= 32 && c != '\u007f') out.append(c);
        }
        return out.toString().trim();
    }

    public synchronized void validate() {
        areaRadius=validAreaRadius(areaRadius);
        if(breakMinutes<1||breakMinutes>1440)throw new IllegalArgumentException("Choose 1–1440 minutes.");
        for(int n:limits)if(n<1||n>100000)throw new IllegalArgumentException("Choose at least one unit.");
        if (limit < 1 || limit > MAX_LIMIT)
            throw new IllegalArgumentException("Enter a 24-hour spin limit from 1 to " + MAX_LIMIT + ".");
        if (rotation < 0 || rotation > limit)
            throw new IllegalArgumentException("Rotation must be from 0 to " + limit + ".");
        if (minWaitMinutes < 0 || minWaitMinutes > MAX_MIN_MINUTES)
            throw new IllegalArgumentException("Minimum cooldown must be from 0 to " + MAX_MIN_MINUTES + " minutes.");
        if (autoWalkMode != WALK_NEARBY && autoWalkMode != WALK_GPX)
            throw new IllegalArgumentException("Invalid Autowalk mode.");
        if (!validRouteId(autoWalkRouteId))
            throw new IllegalArgumentException("Invalid saved GPX route ID.");
    }

    private static int number(Properties p, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(p.getProperty("spinCooldown" + key, "").trim()); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException ignored) { return fallback; }
    }
    private static boolean flag(Properties p, String key, boolean fallback) {
        String s = p.getProperty("spinCooldown" + key);
        return "true".equals(s) ? true : "false".equals(s) ? false : fallback;
    }

    public synchronized void read(Properties p) {
        try{planFrom(parsePlan(p.getProperty("spinCooldownPlan","")));}catch(IllegalArgumentException invalid){planFrom(new SpinCooldownPreferences());}
        skipGymAtCoinCap=flag(p,"SkipGymAtCoinCap",true);
        defenderGoal=number(p,"DefenderGoal",0,0,20);
        defenderTarget=number(p,"DefenderTarget",defenderGoal>0?defenderGoal:5,1,20);
        sessionMask=number(p,"SessionMask",1,0,11)&11;
        areaRadius=validAreaRadius(number(p,"AreaRadius",0,0,50));
        shinyScanner=flag(p,"ShinyScanner",false);
        shinyMode=number(p,"ShinyMode",2,1,3);
        areaSpin=flag(p,"AreaSpin",false);
        mode=number(p,"Mode",-1,-1,3);
        walkShare=number(p,"WalkShare",mode==0?50:0,0,90);
        responses=number(p,"Responses",mode==3?0:127,0,127);
        lanes=number(p,"Lanes",3,0,3);bag=flag(p,"Bag",false);
        preset=p.getProperty("spinCooldownPreset","");movingOnly=flag(p,"Moving",true);
        stopMinutes=number(p,"StopMinutes",0,0,100000);finish=number(p,"Finish",0,0,1);
        nearbyCount=number(p,"NearbyCount",limits[5],1,100000);
        readSchedule(p.getProperty("spinCooldownSchedule",""));
        immediate=flag(p,"Immediate",false);
        breakEvery=number(p,"BreakEvery",0,0,100000);
        breakMinutes=number(p,"BreakMinutes",15,1,1440);
        walkAll=flag(p,"WalkAll",false);
        continuousWalk=flag(p,"ContinuousWalk",false);
        enabled = flag(p, "Enabled", false);
        limit = number(p, "Limit", DEFAULT_LIMIT, 1, MAX_LIMIT);
        rotation = Math.min(limit, number(p, "Rotation", Math.min(DEFAULT_ROTATION, limit), 0, MAX_LIMIT));
        minWaitMinutes = number(p, "MinMinutes", DEFAULT_MIN_MINUTES, 0, MAX_MIN_MINUTES);
        catchPokemon = flag(p, "CatchPokemon", true);
        powerSpots = flag(p, "PowerSpots", false);
        autoRaid = flag(p, "AutoRaid", false);
        autoRocket = flag(p, "AutoRocket", false);
        autoMax = flag(p, "AutoMax", false);
        autoGym = flag(p, "AutoGym", false);
        gameRoutes = flag(p, "GameRoutes", false);
        autoWalk = flag(p, "AutoWalk", false);
        autoWalkMode = number(p, "AutoWalkMode", WALK_NEARBY, WALK_NEARBY, WALK_GPX);
        String routeId = p.getProperty("spinCooldownAutoWalkRouteId", "");
        autoWalkRouteId = ROUTE_ID.matcher(routeId).matches() ? routeId : "";
        autoWalkRouteName = autoWalkRouteId.isEmpty() ? "" : sanitizeRouteName(p.getProperty("spinCooldownAutoWalkRouteName", ""));
        if (autoWalkMode == WALK_GPX && autoWalkRouteId.isEmpty()) autoWalkMode = WALK_NEARBY;
        blockManualSpin = flag(p, "BlockManualSpin", false);
    }

    public synchronized void write(Properties p) {
        p.setProperty("spinCooldownAreaRadius",String.valueOf(areaRadius));
        p.setProperty("spinCooldownShinyScanner",String.valueOf(shinyScanner));
        p.setProperty("spinCooldownShinyMode",String.valueOf(shinyMode));
        p.setProperty("spinCooldownAreaSpin",String.valueOf(areaSpin));
        p.setProperty("spinCooldownMode",""+mode);p.setProperty("spinCooldownLanes",""+lanes);
        p.setProperty("spinCooldownBag",""+bag);p.setProperty("spinCooldownPreset",preset);
        p.setProperty("spinCooldownSchedule",schedule());p.setProperty("spinCooldownMoving",""+movingOnly);
        p.setProperty("spinCooldownStopMinutes",""+stopMinutes);p.setProperty("spinCooldownFinish",""+finish);
        p.setProperty("spinCooldownNearbyCount",""+nearbyCount);
        p.setProperty("spinCooldownImmediate",String.valueOf(immediate));
        p.setProperty("spinCooldownWalkShare",String.valueOf(walkShare));
        p.setProperty("spinCooldownResponses",String.valueOf(responses));
        p.setProperty("spinCooldownBreakEvery",String.valueOf(breakEvery));
        p.setProperty("spinCooldownBreakMinutes",String.valueOf(breakMinutes));
        p.setProperty("spinCooldownPlan",plan());
        p.setProperty("spinCooldownEnabled", String.valueOf(enabled));
        p.setProperty("spinCooldownLimit", String.valueOf(limit));
        p.setProperty("spinCooldownRotation", String.valueOf(rotation));
        p.setProperty("spinCooldownMinMinutes", String.valueOf(minWaitMinutes));
        p.setProperty("spinCooldownCatchPokemon", String.valueOf(catchPokemon));
        p.setProperty("spinCooldownPowerSpots", String.valueOf(powerSpots));
        p.setProperty("spinCooldownAutoRaid", String.valueOf(autoRaid));
        p.setProperty("spinCooldownAutoRocket", String.valueOf(autoRocket));
        p.setProperty("spinCooldownAutoMax", String.valueOf(autoMax));
        p.setProperty("spinCooldownSkipGymAtCoinCap",""+skipGymAtCoinCap);
        p.setProperty("spinCooldownDefenderTarget",""+defenderTarget);
        p.setProperty("spinCooldownDefenderGoal",""+defenderGoal);
        p.setProperty("spinCooldownSessionMask",""+sessionMask);
        p.setProperty("spinCooldownAutoGym", String.valueOf(autoGym));
        p.setProperty("spinCooldownGameRoutes", String.valueOf(gameRoutes));
        p.setProperty("spinCooldownAutoWalk", String.valueOf(autoWalk));
        p.setProperty("spinCooldownContinuousWalk",String.valueOf(continuousWalk));
        p.setProperty("spinCooldownWalkAll",String.valueOf(walkAll));
        p.setProperty("spinCooldownAutoWalkMode", String.valueOf(autoWalkMode));
        p.setProperty("spinCooldownAutoWalkRouteId", autoWalkRouteId == null ? "" : autoWalkRouteId);
        p.setProperty("spinCooldownAutoWalkRouteName", autoWalkRouteName == null ? "" : autoWalkRouteName);
        p.setProperty("spinCooldownBlockManualSpin", String.valueOf(blockManualSpin));
    }
}
