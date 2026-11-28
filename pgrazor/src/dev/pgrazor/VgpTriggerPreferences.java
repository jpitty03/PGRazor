package dev.pgrazor;

import java.util.Locale;
import java.util.Properties;

/**
 * VGP+ auto off/on triggers. Pure Java. VGP+ is held off once a rolling count (encounters, catches or
 * PokéStops spun over the last hour or 24 hours, from Session stats) reaches the off value, and runs again
 * once the count falls below the on value. An on value of 0 keeps it off until the trigger is changed.
 */
public final class VgpTriggerPreferences {
    public static final int ENCOUNTERS = 0, CATCHES = 1, STOPS = 2;
    public static final int HOUR = 0, DAY = 1;
    public static final int MAX = 100000;
    static final String[] METRIC_NAMES = {"Encounters", "Catches", "PokéStops spun"};
    static final String[] WINDOW_NAMES = {"Last hour", "Last 24 hours"};
    private static final String[] NOUNS = {"encounters", "catches", "PokéStops spun"}, NOUN = {"encounter", "catch", "PokéStop spun"};
    private static final String[] SPANS = {"the last hour", "the last 24 h"}, SHORT_SPANS = {"1 h", "24 h"};
    private boolean enabled;
    private int metric = ENCOUNTERS, window = DAY, off = 1000, on = 900;

    private static int number(Properties p, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(p.getProperty("vgpTrigger" + key, "")); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException e) { return fallback; }
    }
    public synchronized void read(Properties p) {
        enabled = "true".equals(p.getProperty("vgpTriggerEnabled"));
        metric = number(p, "Metric", ENCOUNTERS, 0, 2);
        window = number(p, "Window", DAY, 0, 1);
        off = number(p, "Off", 1000, 1, MAX);
        on = Math.min(number(p, "On", Math.min(900, off), 0, MAX), off);
    }
    public synchronized void write(Properties p) {
        p.setProperty("vgpTriggerEnabled", String.valueOf(enabled));
        p.setProperty("vgpTriggerMetric", String.valueOf(metric));
        p.setProperty("vgpTriggerWindow", String.valueOf(window));
        p.setProperty("vgpTriggerOff", String.valueOf(off));
        p.setProperty("vgpTriggerOn", String.valueOf(on));
    }
    /** Sets one value. Lowering the off value below the on value lowers the on value with it; an on value
     *  above the off value is refused. */
    public synchronized void set(String suffix, String value) {
        if (suffix == null || value == null) throw new IllegalArgumentException("Setting key and value are required.");
        Properties p = new Properties(); write(p);
        if (!p.containsKey("vgpTrigger" + suffix)) throw new IllegalArgumentException("Unknown trigger setting " + suffix);
        String v = value.trim();
        if ("On".equals(suffix)) {
            try { if (Integer.parseInt(v) > off) throw new IllegalArgumentException("Enter a number no higher than the off value (" + off + ")."); }
            catch (NumberFormatException ignored) {}
        }
        p.setProperty("vgpTrigger" + suffix, v);
        VgpTriggerPreferences candidate = new VgpTriggerPreferences(); candidate.read(p);
        Properties normalized = new Properties(); candidate.write(normalized);
        if (!v.equals(normalized.getProperty("vgpTrigger" + suffix))) {
            if ("Off".equals(suffix)) throw new IllegalArgumentException("Enter a whole number from 1 to " + MAX + ".");
            if ("On".equals(suffix)) throw new IllegalArgumentException("Enter a whole number from 0 to " + off + ".");
            throw new IllegalArgumentException("Invalid trigger " + suffix);
        }
        read(normalized);
    }
    public synchronized boolean enabled() { return enabled; }
    public synchronized int metric() { return metric; }
    public synchronized int window() { return window; }
    public synchronized int off() { return off; }
    public synchronized int on() { return on; }
    /** The Session stats counter this trigger watches. */
    public synchronized int counter() { return metric == CATCHES ? SessionStatsHistory.CAUGHT : metric == STOPS ? SessionStatsHistory.STOPS : SessionStatsHistory.SEEN; }
    public synchronized long windowMs() { return window == HOUR ? SessionStatsHistory.HOUR_MS : SessionStatsHistory.DAY_MS; }
    /** Identifies the settings, so a change starts the off/on decision again. */
    public synchronized String key() { return enabled + "|" + metric + "|" + window + "|" + off + "|" + on; }
    /** Whether VGP+ is held off at {@code count}, given whether it was held off already. */
    public synchronized boolean holds(boolean held, long count) { return count >= (held ? on : off); }
    private String counted(long count) { return String.format(Locale.US, "%,d %s", count, (count == 1 ? NOUN : NOUNS)[metric]); }
    /** "1,000 encounters in the last 24 h". */
    public synchronized String describe(long count) { return counted(count) + " in " + SPANS[window]; }
    /** The VGP status while held off, short enough for the overlay: "Auto off: 1,000 encounters in 24 h, on below 900". */
    public synchronized String heldStatus(long count) {
        return "Auto off: " + counted(count) + " in " + SHORT_SPANS[window] + (on > 0 ? String.format(Locale.US, ", on below %,d", on) : ", stays off");
    }
}
