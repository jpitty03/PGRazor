package dev.pgrazor;

import java.util.Locale;
import java.util.Properties;

/**
 * VGP+ auto off triggers. Pure Java. VGP+ is held off once any enabled rolling count (encounters,
 * catches or PokéStops spun over the last hour or 24 hours, from Session stats) reaches its max
 * value, and runs again once all enabled counts drop below their max values.
 */
public final class VgpTriggerPreferences {
    public static final int ENCOUNTERS = 0, CATCHES = 1, STOPS = 2, METRICS = 3;
    public static final int HOUR = 0, DAY = 1;
    public static final int MAX = 100000;
    static final String[] METRIC_NAMES = {"Encounters", "Catches", "PokéStops spun"};
    static final String[] METRIC_KEYS = {"Encounters", "Catches", "Stops"};
    static final String[] WINDOW_NAMES = {"Last hour", "Last 24 hours"};
    private static final String[] NOUNS = {"encounters", "catches", "PokéStops spun"}, NOUN = {"encounter", "catch", "PokéStop spun"};
    private static final String[] SPANS = {"the last hour", "the last 24 h"}, SHORT_SPANS = {"1 h", "24 h"};
    private boolean enabled;
    private final boolean[] metricEnabled = new boolean[METRICS];
    private final int[] window = {DAY, DAY, DAY};
    private final int[] off = {1000, 1000, 1000};

    private static int number(Properties p, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(p.getProperty("vgpTrigger" + key, "")); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException e) { return fallback; }
    }
    public synchronized void read(Properties p) {
        enabled = "true".equals(p.getProperty("vgpTriggerEnabled"));
        for (int i = 0; i < METRICS; i++) {
            metricEnabled[i] = "true".equals(p.getProperty("vgpTrigger" + METRIC_KEYS[i] + "Enabled"));
            window[i] = number(p, METRIC_KEYS[i] + "Window", DAY, 0, 1);
            off[i] = number(p, METRIC_KEYS[i] + "Off", 1000, 1, MAX);
        }
    }
    public synchronized void write(Properties p) {
        p.setProperty("vgpTriggerEnabled", String.valueOf(enabled));
        for (int i = 0; i < METRICS; i++) {
            p.setProperty("vgpTrigger" + METRIC_KEYS[i] + "Enabled", String.valueOf(metricEnabled[i]));
            p.setProperty("vgpTrigger" + METRIC_KEYS[i] + "Window", String.valueOf(window[i]));
            p.setProperty("vgpTrigger" + METRIC_KEYS[i] + "Off", String.valueOf(off[i]));
        }
    }
    /** Sets one value (e.g. "Enabled", "EncountersEnabled", "CatchesWindow", "StopsOff"). */
    public synchronized void set(String suffix, String value) {
        if (suffix == null || value == null) throw new IllegalArgumentException("Setting key and value are required.");
        Properties p = new Properties(); write(p);
        if (!p.containsKey("vgpTrigger" + suffix)) throw new IllegalArgumentException("Unknown trigger setting " + suffix);
        String v = value.trim();
        p.setProperty("vgpTrigger" + suffix, v);
        VgpTriggerPreferences candidate = new VgpTriggerPreferences(); candidate.read(p);
        Properties normalized = new Properties(); candidate.write(normalized);
        if (!v.equals(normalized.getProperty("vgpTrigger" + suffix))) {
            if (suffix.endsWith("Off")) throw new IllegalArgumentException("Enter a whole number from 1 to " + MAX + ".");
            throw new IllegalArgumentException("Invalid trigger " + suffix);
        }
        read(normalized);
    }
    public synchronized void set(int metric, String field, String value) {
        if (metric < 0 || metric >= METRICS || field == null) throw new IllegalArgumentException("Unknown trigger metric");
        set(METRIC_KEYS[metric] + field, value);
    }
    public synchronized boolean enabled() { return enabled; }
    public synchronized boolean anyMetricEnabled() {
        for (int i = 0; i < METRICS; i++) if (metricEnabled[i]) return true;
        return false;
    }
    public synchronized boolean active() { return enabled && anyMetricEnabled(); }
    public synchronized boolean metricEnabled(int metric) { return metric >= 0 && metric < METRICS && metricEnabled[metric]; }
    public synchronized int window(int metric) { return window[metric]; }
    public synchronized int off(int metric) { return off[metric]; }
    /** The Session stats counter this metric watches. */
    public synchronized int counter(int metric) { return metric == CATCHES ? SessionStatsHistory.CAUGHT : metric == STOPS ? SessionStatsHistory.STOPS : SessionStatsHistory.SEEN; }
    public synchronized long windowMs(int metric) { return window[metric] == HOUR ? SessionStatsHistory.HOUR_MS : SessionStatsHistory.DAY_MS; }
    /** Identifies the settings, so a change starts the decision again. */
    public synchronized String key() {
        StringBuilder sb = new StringBuilder().append(enabled);
        for (int i = 0; i < METRICS; i++) sb.append('|').append(metricEnabled[i]).append(':').append(window[i]).append(':').append(off[i]);
        return sb.toString();
    }
    /** Whether VGP+ is held off for {@code metric} at {@code count}. */
    public synchronized boolean holds(int metric, long count) { return metricEnabled(metric) && count >= off[metric]; }
    private String counted(int metric, long count) { return String.format(Locale.US, "%,d %s", count, (count == 1 ? NOUN : NOUNS)[metric]); }
    /** "1,000 encounters in the last 24 h". */
    public synchronized String describe(int metric, long count) { return counted(metric, count) + " in " + SPANS[window[metric]]; }
    /** The VGP status while held off, short enough for the overlay: "Auto off: 1,000 encounters in 24 h". */
    public synchronized String heldStatus(int metric, long count) {
        return "Auto off: " + counted(metric, count) + " in " + SHORT_SPANS[window[metric]];
    }
}
