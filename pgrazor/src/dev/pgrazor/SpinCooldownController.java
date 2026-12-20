package dev.pgrazor;

import android.os.SystemClock;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Properties;

/**
 * Policy controller for rolling 24-hour PokéStop spin limit management. Evaluates
 * {@link SpinCooldownState} from persisted {@link SessionStats} readings so Autopilot can pause
 * spinning (and optionally Pokémon catching) at the user's threshold and resume once rotated spins
 * and/or minimum cooldown time expire.
 *
 * <p>Kept independent of UI and heavy Android automation classes so {@code Control} and host-JVM
 * unit tests can exercise it directly. Activity switching during cooldown is owned by
 * {@link SpinCooldownCoordinator}.</p>
 */
public final class SpinCooldownController {
    private static final Object LOCK = new Object();
    private static final long CHECK_MS = 1000L;
    private static final long FRESH_MS = 120_000L;

    // Only the running session selects the effective policy. Editing Action never
    // changes the policy used by ordinary Autopilot or its persisted settings.
    private static SpinCooldownPreferences autopilot = new SpinCooldownPreferences();
    private static SpinCooldownPreferences action = new SpinCooldownPreferences();
    private static SpinCooldownPreferences prefs = autopilot;
    private static volatile boolean managing;

    static SpinCooldownPreferences autopilotSettings(){
        synchronized(LOCK){return autopilot.copy();}
    }
    static boolean allows(int response){
        synchronized(LOCK){return !managing||prefs.responds(response);}
    }
    static boolean managing(){ return managing; }
    static boolean scannerConfigured(){synchronized(LOCK){return action.mode>=0&&action.shinyScanner;}}
    static int scanMode(){synchronized(LOCK){return managing?prefs.scanMode():0;}}
    static SpinCooldownPreferences draft(){
        synchronized(LOCK){ return action.copy(); }
    }
    static void saveDraft(SpinCooldownPreferences input){
        SpinCooldownPreferences copy=input.copy();
        copy.validate();
        synchronized(LOCK){
            action=copy;
            if(managing){prefs=action;checkedAt=0;}
        }
        Control.saveSettings();
    }
    static void beginManager(){
        synchronized(LOCK){
            if(managing||action.mode<0)return;
            prefs=action;
            state.reset();
            checkedAt=0;
            managing=true;
        }
    }
    static void endManager(){
        synchronized(LOCK){
            managing=false;
            prefs=autopilot;
            state.reset();
            checkedAt=0;
        }
    }
    private static final SpinCooldownState state = new SpinCooldownState();

    private static long checkedAt;
    private static volatile long lastSpin,lastCatch;
    private static double observedMinimum=-1;
    static void completed(String action){
        long now=System.currentTimeMillis();
        if("catch".equals(action)){lastCatch=now;return;}
        if(!"spin".equals(action))return;
        lastSpin=now;
        double stops=SessionStats.latestStops();
        synchronized(LOCK){
            if(prefs.enabled&&stops>=0){
                observedMinimum=Math.max(observedMinimum,stops)+1;
                checkedAt=0;
            }
        }
    }
    private static String age(long now,long at){
        if(at==0)return "—";
        long sec=Math.max(0,(now-at)/1000);
        return sec<60?sec+"s ago":sec<3600?sec/60+"m ago":sec/3600+"h ago";
    }
    static String recentActions(long now){
        return "Last catch "+age(now,lastCatch)+"\nLast spin "+age(now,lastSpin);
    }
    static String diagnostics(){
        return "Last catch "+(lastCatch==0?"—":formatTime(lastCatch))+" · Last spin "+(lastSpin==0?"—":formatTime(lastSpin))
            +"\n"+Control.vgpStatus();
    }
    private static long checkedStatsVersion = -1L;
    private static String checkedKey = "";
    private static boolean lastCoolingDown;
    private static boolean lastWaiting;

    private SpinCooldownController() {}

    public static SpinCooldownPreferences preferences() {
        synchronized (LOCK) { return prefs.copy(); }
    }

    private static String refusedStop="", refusedAccount="";
    private static long refusedAt;

    static synchronized void noteInRangeRefusal(String stop){
        if(stop==null||stop.isEmpty()||!enabled()||Cooldown.remaining()>0)return;
        String account=AccountProfiles.currentId();
        long now=SystemClock.elapsedRealtime();
        if(refusedAt>0&&account.equals(refusedAccount)&&now-refusedAt<=120000&&!refusedStop.equals(stop)){
            refusedAt=0;
            refusedStop="";
            int estimate=preferences().limit;
            if(SpinCounter.total()<estimate){
                SessionStats.correctSpins(estimate);
                Control.event("spin-limit-estimate","Estimated spin limit reached after two nearby stops refused spins.");
            }
            return;
        }
        refusedAccount=account;
        refusedStop=stop;
        refusedAt=now;
    }

    public static boolean enabled() {
        synchronized (LOCK) { return prefs.enabled; }
    }

    public static void configure(SpinCooldownPreferences value) {
        SpinCooldownPreferences copy = value.copy();
        copy.validate();
        synchronized (LOCK) {
            boolean was = autopilot.enabled;
            if(copy.mode>=0)throw new IllegalArgumentException("Use Action for manager presets");
            autopilot=copy;
            if(!managing)prefs=autopilot;
            checkedAt = 0L;
            checkedStatsVersion = -1L;
            if (!managing && was && !copy.enabled) {
                state.reset();
                lastCoolingDown = false;
                lastWaiting = false;
            }
        }
        Control.saveSettings();
    }

    public static void read(Properties p) {
        synchronized (LOCK) {
            managing=false;
            prefs=autopilot=new SpinCooldownPreferences();
            action=new SpinCooldownPreferences();
            Properties plan=new Properties();
            for(String key:p.stringPropertyNames())if(key.startsWith("action."))
                plan.setProperty(key.substring(7),p.getProperty(key));
            action.read(plan);
            lastCatch=lastSpin=0;observedMinimum=-1; prefs.read(p);
            if(prefs.mode>=0){
                if(plan.isEmpty())action=prefs;
                prefs=autopilot=new SpinCooldownPreferences();
            }
             prefs.rotation=1; prefs.minWaitMinutes=0; prefs.powerSpots=false; prefs.blockManualSpin=true;
            state.reset();
            checkedAt = 0L;
            checkedStatsVersion = -1L;
            checkedKey = "";
            lastCoolingDown = false;
            lastWaiting = false;
        }
    }

    public static void write(Properties p) {
        synchronized (LOCK) {
            autopilot.write(p);
            Properties plan=new Properties();
            action.write(plan);
            for(String key:plan.stringPropertyNames())p.setProperty("action."+key,plan.getProperty(key));
        }
    }

    public static void reset() {
        boolean wasCooling;
        synchronized (LOCK) {
            wasCooling = lastCoolingDown;
            state.reset();
            checkedAt = 0L;
            checkedStatsVersion = -1L;
            checkedKey = "";
            lastCoolingDown = false;
            lastWaiting = false;
        }
        if (wasCooling) {
            Control.event("spin-cooldown", "Reset (Autopilot off or backgrounded)");
        }
    }

    /** Re-evaluates cooldown state if needed and returns whether spin cooldown is active. */
    static boolean tick(boolean vgpEnabled) {
        SpinCooldownPreferences snapshot;
        String key;
        long nowMono = SystemClock.elapsedRealtime();
        boolean cacheHit = false;
        boolean cachedCooling = false;
        synchronized (LOCK) {
            snapshot = prefs.copy();
            if (!snapshot.enabled || !vgpEnabled) {
                boolean was = lastCoolingDown;
                state.reset();
                checkedAt = 0L;
                checkedStatsVersion = -1L;
                checkedKey = "";
                lastCoolingDown = false;
                lastWaiting = false;
                if (was) {
                    // Log outside LOCK below.
                } else {
                    return false;
                }
            }
            key = snapshot.key();
            if (key.equals(checkedKey) && checkedAt > 0L && nowMono - checkedAt >= 0L && nowMono - checkedAt < CHECK_MS) {
                long ver = SessionStats.version();
                if (ver == checkedStatsVersion) {
                    cacheHit = true;
                    cachedCooling = state.isCoolingDown();
                }
            }
        }
        if (!snapshot.enabled || !vgpEnabled) {
            Control.event("spin-cooldown", "Ended (disabled)");
            return false;
        }
        if (cacheHit) return cachedCooling;

        long wallNow = System.currentTimeMillis();
        long statsVersion = SessionStats.version();
        SessionStatsHistory.Change day = SessionStats.change(SessionStatsHistory.DAY_MS);
        SessionStatsHistory.SpinRefreshEstimate estimate = SessionStats.stopsRefreshEstimate(snapshot.resumeTarget());
        double latestStops = SessionStats.latestStops();
        boolean fresh = day != null
            && latestStops >= 0.0
            && wallNow - day.updatedAt >= -FRESH_MS
            && wallNow - day.updatedAt <= FRESH_MS;
        long stops24h = day == null ? 0L : Math.max(0L, Math.round(day.get(SessionStatsHistory.STOPS)));

        String logMessage = null;
        boolean coolingNow;
        synchronized (LOCK) {
            // Hold the spin lane immediately while the sampled lifetime counter catches up.
            if(latestStops>=observedMinimum||wallNow-lastSpin>30000)observedMinimum=-1;
            if(observedMinimum>latestStops&&fresh)stops24h+=Math.round(observedMinimum-latestStops);
            boolean wasCooling = lastCoolingDown;
            boolean wasWaiting = lastWaiting;
            coolingNow = state.evaluate(wallNow, nowMono, snapshot, true, fresh, stops24h, latestStops, estimate);
            boolean waitingNow = state.isWaitingForStats();
            checkedAt = nowMono;
            checkedStatsVersion = statsVersion;
            checkedKey = key;
            lastCoolingDown = coolingNow;
            lastWaiting = waitingNow;
            if (coolingNow && !wasCooling) {
                String rem = state.shortRemaining();
                logMessage = String.format(Locale.US,
                    "ON: 24h stops %d >= %d (target %d%s)",
                    stops24h, snapshot.limit, snapshot.resumeTarget(),
                    rem.isEmpty() ? "" : ", ~" + rem);
            } else if (!coolingNow && wasCooling) {
                logMessage = String.format(Locale.US,
                    "OFF: 24h stops %d (resuming spinning)", stops24h);
            } else if (waitingNow && !wasWaiting) {
                logMessage = "Paused spin lane until fresh 24h stats arrive";
            }
        }
        if (logMessage != null) Control.event("spin-cooldown", logMessage);
        return coolingNow;
    }

    /** VGP+ lanes currently held by spin cooldown ({@code LANE_SPIN}, and {@code LANE_CATCH} when paused). */
    public static int heldVgpLanes() {
        tick(Control.spinArmed());
        synchronized (LOCK) { return state.heldVgpLanes(prefs); }
    }

    /** Extra VGP+ lanes temporarily enabled during spin cooldown (catching and/or Power Spots). */
    public static int extraVgpLanes() {
        tick(Control.spinArmed());
        synchronized (LOCK) { return state.extraVgpLanes(prefs); }
    }

    /** True while active spin cooldown is configured to pause manual Quick spin and Area spin. */
    public static boolean blocksManualSpin() {
        if (!Control.spinArmed()) return false;
        tick(true);
        synchronized (LOCK) { return state.isCoolingDown() && prefs.enabled && prefs.blockManualSpin; }
    }

    public static boolean isCoolingDown() {
        tick(Control.spinArmed());
        synchronized (LOCK) { return state.isCoolingDown(); }
    }

    public static boolean isSpinHeld() {
        tick(Control.spinArmed());
        synchronized (LOCK) { return state.isSpinHeld(); }
    }

    public static long sessionSerial() {
        synchronized (LOCK) { return state.sessionSerial(); }
    }

    /** Compact remaining cooldown text such as {@code "1h 25m"}, or empty when not cooling down. */
    public static String shortRemaining() {
        synchronized (LOCK) { return state.shortRemaining(); }
    }

    /** Autopilot status line while spin cooldown holds spinning/all lanes, else empty. */
    static String vgpStatus(int userOptions, int effectiveOptions) {
        boolean enabled;
        boolean cooling;
        boolean waiting;
        String rem;
        long eta;
        boolean catchOn;
        boolean powerOn;
        synchronized (LOCK) {
            enabled = prefs.enabled;
            cooling = state.isCoolingDown();
            waiting = state.isWaitingForStats();
            rem = state.shortRemaining();
            eta = state.resumeEtaWallMs();
            catchOn = prefs.catchPokemon;
            powerOn = prefs.powerSpots;
        }
        if (!enabled || (!cooling && !waiting)) return "";
        if (waiting) {
            return (effectiveOptions & VgpTriggerPreferences.LANE_CATCH) != 0
                ? "Catching only: waiting for 24h spin stats"
                : "Paused: waiting for 24h spin stats";
        }
        String coord = SpinCooldownCoordinator.activeSummary();
        String timeNote = rem.isEmpty() ? "" : " " + rem;
        if (eta > 0 && timeNote.isEmpty()) timeNote = " until " + formatTime(eta);
        if (!coord.isEmpty()) {
            return "Spin cooldown" + timeNote + " · " + coord;
        }
        if (catchOn && (effectiveOptions & VgpTriggerPreferences.LANE_CATCH) != 0) {
            return powerOn
                ? "Catch & Power Spots (spin cooldown" + timeNote + ")"
                : "Catching only (spin cooldown" + timeNote + ")";
        }
        if (powerOn && (effectiveOptions & Control.VGP_POWER_SPOTS) != 0) {
            return "Power Spots only (spin cooldown" + timeNote + ")";
        }
        return "Paused (spin cooldown" + timeNote + (eta > 0 ? ", at " + formatTime(eta) : "") + ")";
    }

    /** Rich multi-line status summary displayed in Autopilot settings. */
    public static String settingsStatusSummary() {
        SpinCooldownPreferences copy;
        boolean cooling;
        long eta;
        long pausedAt;
        long remMs;
        synchronized (LOCK) {
            copy = prefs.copy();
            cooling = state.isCoolingDown();
            eta = state.resumeEtaWallMs();
            pausedAt = state.pausedAtWallMs();
            remMs = state.waitRemainingMs();
        }
        SessionStatsHistory.SpinRefreshEstimate estimate = SessionStats.stopsRefreshEstimate(copy.resumeTarget());
        if (estimate == null) {
            return "24h PokéStops: waiting for first reading from the game (takes up to ~1 minute after connecting).";
        }
        StringBuilder sb = new StringBuilder();
        int cap = copy.enabled ? copy.limit : SpinCounter.DEFAULT_CAP;
        sb.append(String.format(Locale.US, "24h PokéStops: %,d / %,d", estimate.currentStops24h, cap));
        if (copy.enabled) {
            sb.append(String.format(Locale.US, " (resume target: %,d)", copy.resumeTarget()));
        }
        sb.append("\nRolling log: 1h ").append(formatStops(SessionStatsHistory.HOUR_MS))
            .append(" · 6h ").append(formatStops(6L * SessionStatsHistory.HOUR_MS))
            .append(" · 12h ").append(formatStops(12L * SessionStatsHistory.HOUR_MS))
            .append(" · 24h ").append(String.format(Locale.US, "%,d", estimate.currentStops24h));
        double lifetime = SessionStats.latestStops();
        if (lifetime >= 0) {
            sb.append(String.format(Locale.US, " (lifetime: %,d)", Math.round(lifetime)));
        }
        if (estimate.earliestSpinAt > 0) {
            sb.append("\nEarliest recorded spin in 24h window: ").append(formatTime(estimate.earliestSpinAt));
        } else {
            sb.append("\nNo PokéStop spins recorded in the current 24h window yet.");
        }
        if (copy.enabled && copy.rotation > 0) {
            if (estimate.currentStops24h > copy.resumeTarget() && estimate.refreshAt > 0) {
                long untilMs = Math.max(0L, estimate.refreshAt - System.currentTimeMillis());
                String untilStr = SpinCooldownState.formatShortDuration(untilMs);
                sb.append("\nOldest ").append(String.format(Locale.US, "%,d", estimate.currentStops24h - copy.resumeTarget()))
                    .append(" spins clear in ")
                    .append(untilStr.isEmpty() ? "<1m" : "~" + untilStr)
                    .append(" (at ").append(formatTime(estimate.refreshAt)).append(")");
            } else if (estimate.currentStops24h >= copy.limit) {
                sb.append("\nRolling history is below target calculation; minimum timer controls resume.");
            }
        }
        if (cooling) {
            String remStr = SpinCooldownState.formatShortDuration(remMs);
            sb.append("\nActive cooldown");
            if (!remStr.isEmpty()) sb.append(": ").append(remStr).append(" remaining");
            if (eta > 0) sb.append(" (resumes around ").append(formatTime(eta)).append(")");
            if (pausedAt > 0) sb.append(" · paused at ").append(formatTime(pausedAt));
            String coord = SpinCooldownCoordinator.activeSummary();
            if (!coord.isEmpty()) sb.append("\nCooldown routine: ").append(coord);
        }
        if (estimate.partialHistory) {
            sb.append("\nCovered window: ").append(formatCovered(estimate.coveredMs))
                .append(" (full 24h accuracy builds automatically as PGRazor keeps running).");
        }
        return sb.toString();
    }

    static String formatTime(long wallMs) {
        if (wallMs <= 0) return "--:--";
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(wallMs));
    }

    private static String formatStops(long windowMs) {
        SessionStatsHistory.Change change = SessionStats.change(windowMs);
        if (change == null) return "–";
        long count = Math.max(0L, Math.round(change.get(SessionStatsHistory.STOPS)));
        return String.format(Locale.US, "%,d", count);
    }

    private static String formatCovered(long coveredMs) {
        if (coveredMs >= SessionStatsHistory.DAY_MS) return "24 h";
        if (coveredMs >= SessionStatsHistory.HOUR_MS) {
            long h = coveredMs / SessionStatsHistory.HOUR_MS;
            long m = (coveredMs % SessionStatsHistory.HOUR_MS) / 60_000L;
            return m > 0 ? h + "h " + m + "m" : h + " h";
        }
        return Math.max(1L, coveredMs / 60_000L) + " min";
    }
}
