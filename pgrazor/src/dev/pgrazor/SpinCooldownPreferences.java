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
    public int[] order={2,8,16,32,1,4,64};
    public int[] limits={1,1,1,1,1,100,1};
    public int cycles=1, catches, throwsMax;
    public int[] reserve={0,0,0};
    public boolean gifts, waitOnly;
    void planFrom(SpinCooldownPreferences src){
        order=src.order.clone(); limits=src.limits.clone(); reserve=src.reserve.clone();
        cycles=src.cycles; catches=src.catches; throwsMax=src.throwsMax;walkAll=src.walkAll;continuousWalk=src.continuousWalk;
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
        return enabled && catchPokemon && held && !paused && walking && !parking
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
        int mask=travelActivityMask();
        boolean pending=false;
        for(int kind:order){
            int i=Integer.numberOfTrailingZeros(kind);
            if((mask&kind)==0||done[i]>=limits[i])continue;
            pending=true;
            if(now>=backoff[kind])return kind;
        }
        return !pending&&mask!=0&&(cycles==0||cycle<cycles)?REPEAT:WAIT;
    }
    public synchronized String key() {
        return plan()+"|"+enabled + "|" + limit + "|" + rotation + "|" + minWaitMinutes + "|" + catchPokemon + "|"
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
