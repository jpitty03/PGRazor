package dev.pgrazor;

import java.util.Locale;
import java.util.Properties;

/**
 * VGP+ auto off/on triggers. Pure Java. VGP+ is held off once any enabled rolling count (encounters,
 * catches or PokéStops spun over the last hour, 24 hours or 7 days, from Session stats) reaches its
 * off value, and runs again once all held triggers fall below their on values. An on value of 0 keeps
 * it off until the trigger is changed.
 */
public final class VgpTriggerPreferences {
    public static final int ENCOUNTERS = 0, CATCHES = 1, STOPS = 2, METRICS = 3;
    public static final int HOUR = 0, DAY = 1, WEEK = 2, WINDOWS = 3;
    public static final int MAX = 100000;
    /** VGP+ lanes, the same bits as vgpOptions: 1 = Nearby Pokémon, 2 = Nearby PokéStops. */
    public static final int LANE_CATCH = 1, LANE_SPIN = 2;
    static final String[] METRIC_NAMES = {"Encounters", "Catches", "PokéStops spun"};
    static final String[] METRIC_KEYS = {"Encounters", "Catches", "Stops"};
    static final String[] WINDOW_NAMES = {"1 h", "24 h", "7 d"};
    static final String[] WINDOW_KEYS = {"Hour", "Day", "Week"};
    private static final String[] LEGACY_KEYS = {"vgpTriggerMetric", "vgpTriggerWindow", "vgpTriggerOff", "vgpTriggerOn"};
    private static final String[] NOUNS = {"encounters", "catches", "PokéStops spun"}, NOUN = {"encounter", "catch", "PokéStop spun"};
    private static final String[] SPANS = {"the last hour", "the last 24 h", "the last 7 d"}, SHORT_SPANS = {"1 h", "24 h", "7 d"};
    private boolean enabled;
    private final boolean[][] metricEnabled = new boolean[METRICS][WINDOWS];
    private final int[][] off = new int[METRICS][WINDOWS];
    private final int[][] on = new int[METRICS][WINDOWS];

    public VgpTriggerPreferences() {
        for (int i = 0; i < METRICS; i++) {
            for (int w = 0; w < WINDOWS; w++) {
                off[i][w] = 1000;
                on[i][w] = 900;
            }
        }
    }
    private static int number(Properties p, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(p.getProperty("vgpTrigger" + key, "")); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException e) { return fallback; }
    }
    private static boolean hasLegacyKeys(Properties p) {
        for (String key : LEGACY_KEYS) if (p.containsKey(key)) return true;
        return false;
    }
    private static boolean hasPerLimiterKeys(Properties p) {
        for (int i = 0; i < METRICS; i++) {
            for (int w = 0; w < WINDOWS; w++) {
                String prefix = "vgpTrigger" + METRIC_KEYS[i] + WINDOW_KEYS[w];
                if (p.containsKey(prefix + "Enabled") || p.containsKey(prefix + "Off") || p.containsKey(prefix + "On")) {
                    return true;
                }
            }
        }
        return false;
    }
    /** Strips current per-limiter keys from {@code merged} when importing an older single-trigger backup. */
    public static void prepareImport(Properties incoming, Properties merged) {
        if (incoming == null || merged == null) return;
        if (hasLegacyKeys(incoming) && !hasPerLimiterKeys(incoming)) {
            for (int i = 0; i < METRICS; i++) {
                for (int w = 0; w < WINDOWS; w++) {
                    String prefix = "vgpTrigger" + METRIC_KEYS[i] + WINDOW_KEYS[w];
                    merged.remove(prefix + "Enabled");
                    merged.remove(prefix + "Off");
                    merged.remove(prefix + "On");
                }
            }
        }
    }
    public synchronized void read(Properties p) {
        enabled = "true".equals(p.getProperty("vgpTriggerEnabled"));
        boolean hasNewKeys = hasPerLimiterKeys(p);
        for (int i = 0; i < METRICS; i++) {
            for (int w = 0; w < WINDOWS; w++) {
                String prefix = METRIC_KEYS[i] + WINDOW_KEYS[w];
                metricEnabled[i][w] = "true".equals(p.getProperty("vgpTrigger" + prefix + "Enabled"));
                int offVal = number(p, prefix + "Off", 1000, 1, MAX);
                off[i][w] = offVal;
                on[i][w] = Math.min(number(p, prefix + "On", Math.min(900, offVal), 0, MAX), offVal);
            }
        }
        // One-time migration from the single-trigger format (vgpTriggerMetric, vgpTriggerWindow, vgpTriggerOff, vgpTriggerOn).
        if (!hasNewKeys && hasLegacyKeys(p)) {
            int oldMetric = number(p, "Metric", ENCOUNTERS, 0, METRICS - 1);
            int oldWindow = number(p, "Window", DAY, 0, DAY);
            int oldOff = number(p, "Off", 1000, 1, MAX);
            int oldOn = Math.min(number(p, "On", Math.min(900, oldOff), 0, MAX), oldOff);
            metricEnabled[oldMetric][oldWindow] = true;
            off[oldMetric][oldWindow] = oldOff;
            on[oldMetric][oldWindow] = oldOn;
        }
    }
    public synchronized void write(Properties p) {
        p.setProperty("vgpTriggerEnabled", String.valueOf(enabled));
        for (int i = 0; i < METRICS; i++) {
            for (int w = 0; w < WINDOWS; w++) {
                String prefix = METRIC_KEYS[i] + WINDOW_KEYS[w];
                p.setProperty("vgpTrigger" + prefix + "Enabled", String.valueOf(metricEnabled[i][w]));
                p.setProperty("vgpTrigger" + prefix + "Off", String.valueOf(off[i][w]));
                p.setProperty("vgpTrigger" + prefix + "On", String.valueOf(on[i][w]));
            }
        }
    }
    /** Sets one value (e.g. "Enabled", "EncountersDayEnabled", "StopsWeekOff", "CatchesHourOn").
     *  Lowering an off value below its on value lowers the on value with it; an on value above off is refused. */
    public synchronized void set(String suffix, String value) {
        if (suffix == null || value == null) throw new IllegalArgumentException("Setting key and value are required.");
        Properties p = new Properties(); write(p);
        if (!p.containsKey("vgpTrigger" + suffix)) throw new IllegalArgumentException("Unknown trigger setting " + suffix);
        String v = value.trim();
        if (suffix.endsWith("On")) {
            String prefix = suffix.substring(0, suffix.length() - 2);
            int currentOff = number(p, prefix + "Off", 1000, 1, MAX);
            try {
                if (Integer.parseInt(v) > currentOff) {
                    throw new IllegalArgumentException("Enter a number no higher than the off value (" + currentOff + ").");
                }
            } catch (NumberFormatException ignored) {}
        }
        p.setProperty("vgpTrigger" + suffix, v);
        VgpTriggerPreferences candidate = new VgpTriggerPreferences(); candidate.read(p);
        Properties normalized = new Properties(); candidate.write(normalized);
        if (!v.equals(normalized.getProperty("vgpTrigger" + suffix))) {
            if (suffix.endsWith("Off")) throw new IllegalArgumentException("Enter a whole number from 1 to " + MAX + ".");
            if (suffix.endsWith("On")) {
                String prefix = suffix.substring(0, suffix.length() - 2);
                int currentOff = number(p, prefix + "Off", 1000, 1, MAX);
                throw new IllegalArgumentException("Enter a whole number from 0 to " + currentOff + ".");
            }
            throw new IllegalArgumentException("Invalid trigger " + suffix);
        }
        read(normalized);
    }
    public synchronized void set(int metric, int window, String field, String value) {
        if (metric < 0 || metric >= METRICS || window < 0 || window >= WINDOWS || field == null) {
            throw new IllegalArgumentException("Unknown trigger metric or window");
        }
        set(METRIC_KEYS[metric] + WINDOW_KEYS[window] + field, value);
    }
    public synchronized boolean enabled() { return enabled; }
    public synchronized boolean anyMetricEnabled() {
        for (int i = 0; i < METRICS; i++) for (int w = 0; w < WINDOWS; w++) if (metricEnabled[i][w]) return true;
        return false;
    }
    public synchronized boolean active() { return enabled && anyMetricEnabled(); }
    public synchronized boolean metricEnabled(int metric, int window) {
        return metric >= 0 && metric < METRICS && window >= 0 && window < WINDOWS && metricEnabled[metric][window];
    }
    public synchronized int off(int metric, int window) { return off[metric][window]; }
    public synchronized int on(int metric, int window) { return on[metric][window]; }
    /** The Session stats counter this metric watches. */
    public synchronized int counter(int metric) { return metric == CATCHES ? SessionStatsHistory.CAUGHT : metric == STOPS ? SessionStatsHistory.STOPS : SessionStatsHistory.SEEN; }
    public long windowMs(int window) {
        return window == HOUR ? SessionStatsHistory.HOUR_MS : window == WEEK ? SessionStatsHistory.WEEK_MS : SessionStatsHistory.DAY_MS;
    }
    /** Identifies one limiter's settings so editing another limiter keeps this one's hold state. */
    public synchronized String limiterKey(int metric, int window) {
        return metricEnabled[metric][window] + ":" + off[metric][window] + ":" + on[metric][window];
    }
    /** Identifies all trigger settings. */
    public synchronized String key() {
        StringBuilder sb = new StringBuilder().append(enabled);
        for (int i = 0; i < METRICS; i++) for (int w = 0; w < WINDOWS; w++) sb.append('|').append(limiterKey(i, w));
        return sb.toString();
    }
    /** Whether VGP+ is held off for {@code metric}/{@code window} at {@code count}, given whether it was held already. */
    public synchronized boolean holds(int metric, int window, boolean held, long count) {
        return metricEnabled(metric, window) && count >= (held ? on[metric][window] : off[metric][window]);
    }
    private String counted(int metric, long count) { return String.format(Locale.US, "%,d %s", count, (count == 1 ? NOUN : NOUNS)[metric]); }
    /** "1,000 encounters in the last 24 h". */
    public synchronized String describe(int metric, int window, long count) { return counted(metric, count) + " in " + SPANS[window]; }
    private static final String[] LIMIT_NOUNS = {"encounter", "catch", "PokéStop"};
    /** The VGP status while held off, short enough for the two-line overlay: "Paused: 24 h encounter limit". The counts stay in the log and Settings. */
    public synchronized String heldStatus(int metric, int window, long count) {
        return "Paused: " + SHORT_SPANS[window] + " " + LIMIT_NOUNS[metric] + " limit";
    }

    /**
     * Tracks per-limiter hold state across updates so changing one limiter does not release others,
     * and stale readings carry each limiter's existing hold forward instead of dropping it.
     */
    public static final class HoldTracker {
        private final boolean[][] limiterHeld = new boolean[METRICS][WINDOWS];
        private final String[][] limiterKeys = new String[METRICS][WINDOWS];
        private boolean held, stale;
        private int triggeredMetric = -1, triggeredWindow = -1, lanes;
        private long triggeredCount = -1;
        private String status = "";

        public HoldTracker() { reset(); }

        public synchronized void reset() {
            for (int m = 0; m < METRICS; m++) {
                for (int w = 0; w < WINDOWS; w++) {
                    limiterHeld[m][w] = false;
                    limiterKeys[m][w] = "";
                }
            }
            held = false;
            stale = false;
            lanes = 0;
            triggeredMetric = -1;
            triggeredWindow = -1;
            triggeredCount = -1;
            status = "";
        }

        public synchronized boolean evaluate(VgpTriggerPreferences prefs, boolean vgpPlusEnabled, long[][] counts, boolean[] fresh) {
            if (!vgpPlusEnabled || !prefs.active()) {
                reset();
                return false;
            }
            boolean anyStale = false;
            int hitMetric = -1, hitWindow = -1;
            long hitCount = -1;
            for (int w = 0; w < WINDOWS; w++) {
                for (int m = 0; m < METRICS; m++) {
                    String lk = prefs.limiterKey(m, w);
                    boolean before = lk.equals(limiterKeys[m][w]) && limiterHeld[m][w];
                    limiterKeys[m][w] = lk;
                    if (!prefs.metricEnabled(m, w)) {
                        limiterHeld[m][w] = false;
                        continue;
                    }
                    if (!fresh[w]) {
                        limiterHeld[m][w] = before;
                        anyStale = true;
                        continue;
                    }
                    long count = counts[m][w];
                    boolean now = prefs.holds(m, w, before, count);
                    limiterHeld[m][w] = now;
                    if (now && hitMetric < 0) {
                        hitMetric = m;
                        hitWindow = w;
                        hitCount = count;
                    }
                }
            }
            stale = anyStale;
            // Encounter and catch limits pause catching only; a PokéStop limit pauses spinning only. Waiting
            // for the game's counts pauses both.
            int held_lanes = 0;
            for (int m = 0; m < METRICS; m++)
                for (int w = 0; w < WINDOWS; w++)
                    if (limiterHeld[m][w]) held_lanes |= m == STOPS ? LANE_SPIN : LANE_CATCH;
            if (anyStale) held_lanes = LANE_CATCH | LANE_SPIN;
            lanes = held_lanes;
            triggeredMetric = hitMetric;
            triggeredWindow = hitWindow;
            triggeredCount = hitCount;
            if (hitMetric >= 0) {
                held = true;
                status = prefs.heldStatus(hitMetric, hitWindow, hitCount);
            } else if (anyStale) {
                held = true;
                status = "Paused: waiting for the game's counts";
            } else {
                held = false;
                status = "";
            }
            return held;
        }

        public synchronized boolean isHeld() { return held; }
        /** The VGP+ lanes held now: {@link #LANE_CATCH} and/or {@link #LANE_SPIN} (the vgpOptions bits). */
        public synchronized int lanes() { return held ? lanes : 0; }
        public synchronized boolean isStale() { return stale; }
        public synchronized int triggeredMetric() { return triggeredMetric; }
        public synchronized int triggeredWindow() { return triggeredWindow; }
        public synchronized long triggeredCount() { return triggeredCount; }
        public synchronized String status() { return held ? status : ""; }
    }
}
