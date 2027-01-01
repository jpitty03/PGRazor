package dev.pgrazor;

import java.util.Locale;
import java.util.Properties;

/**
 * Daily catch and spin limits for Autopilot (VGP+). Pure Java.
 *
 * Each limit is off by default. When enabled, Autopilot stops catching (or spinning)
 * for the rest of the local day once today's successful Autopilot catches (or spins)
 * reach the limit; the counters reset at local midnight. Only Autopilot's own
 * successful results count, so manual catching and spinning stay allowed and are
 * never counted. Power Spots are not limited.
 */
public final class DailyLimitPreferences {
    public static final int MAX = 100000;
    public static final int DEFAULT_CATCH_LIMIT = 4800;
    public static final int DEFAULT_SPIN_LIMIT = 2400;
    /** VGP+ lanes, the same bits as vgpOptions: 1 = Nearby Pokémon, 2 = Nearby PokéStops. */
    public static final int LANE_CATCH = 1, LANE_SPIN = 2;

    private boolean catchEnabled;
    private boolean spinEnabled;
    private int catchLimit = DEFAULT_CATCH_LIMIT;
    private int spinLimit = DEFAULT_SPIN_LIMIT;
    private String day = "";
    private int catches;
    private int spins;

    public DailyLimitPreferences() {}

    private static int number(Properties p, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(p.getProperty(key, "")); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException e) { return fallback; }
    }

    public synchronized void read(Properties p) {
        catchEnabled = "true".equals(p.getProperty("dailyLimitCatchEnabled"));
        spinEnabled = "true".equals(p.getProperty("dailyLimitSpinEnabled"));
        catchLimit = number(p, "dailyLimitCatch", DEFAULT_CATCH_LIMIT, 1, MAX);
        spinLimit = number(p, "dailyLimitSpin", DEFAULT_SPIN_LIMIT, 1, MAX);
        day = p.getProperty("dailyLimitDay", "");
        catches = number(p, "dailyLimitCatches", 0, 0, Integer.MAX_VALUE);
        spins = number(p, "dailyLimitSpins", 0, 0, Integer.MAX_VALUE);
    }

    public synchronized void write(Properties p) {
        p.setProperty("dailyLimitCatchEnabled", String.valueOf(catchEnabled));
        p.setProperty("dailyLimitSpinEnabled", String.valueOf(spinEnabled));
        p.setProperty("dailyLimitCatch", String.valueOf(catchLimit));
        p.setProperty("dailyLimitSpin", String.valueOf(spinLimit));
        p.setProperty("dailyLimitDay", day);
        p.setProperty("dailyLimitCatches", String.valueOf(catches));
        p.setProperty("dailyLimitSpins", String.valueOf(spins));
    }

    /** Applies a validated value; invalid values are ignored. Returns true when applied. */
    public synchronized boolean set(String suffix, String value) {
        if ("CatchEnabled".equals(suffix)) {
            if (!"true".equals(value) && !"false".equals(value)) return false;
            catchEnabled = "true".equals(value);
            return true;
        }
        if ("SpinEnabled".equals(suffix)) {
            if (!"true".equals(value) && !"false".equals(value)) return false;
            spinEnabled = "true".equals(value);
            return true;
        }
        if ("Catch".equals(suffix) || "Spin".equals(suffix)) {
            try {
                int n = Integer.parseInt(value.trim());
                if (n < 1 || n > MAX) return false;
                if ("Catch".equals(suffix)) catchLimit = n; else spinLimit = n;
                return true;
            } catch (NumberFormatException e) { return false; }
        }
        if ("Day".equals(suffix)) {
            day = value == null ? "" : value;
            return true;
        }
        if ("Catches".equals(suffix) || "Spins".equals(suffix)) {
            try {
                int n = Integer.parseInt(value.trim());
                if (n < 0) return false;
                if ("Catches".equals(suffix)) catches = n; else spins = n;
                return true;
            } catch (NumberFormatException e) { return false; }
        }
        return false;
    }

    public synchronized boolean catchEnabled() { return catchEnabled; }
    public synchronized boolean spinEnabled() { return spinEnabled; }
    public synchronized int catchLimit() { return catchLimit; }
    public synchronized int spinLimit() { return spinLimit; }
    public synchronized String day() { return day; }
    public synchronized int catches() { return catches; }
    public synchronized int spins() { return spins; }

    /** Resets today's counters when the local day changes. Returns true when reset. */
    public synchronized boolean rollover(String newDay) {
        if (newDay == null || newDay.isEmpty() || newDay.equals(day)) return false;
        day = newDay;
        catches = 0;
        spins = 0;
        return true;
    }

    /** Counts one successful Autopilot catch. Returns true when this catch reached the limit. */
    public synchronized boolean recordCatch() {
        catches++;
        return catchEnabled && catches == catchLimit;
    }

    /** Counts one successful Autopilot spin. Returns true when this spin reached the limit. */
    public synchronized boolean recordSpin() {
        spins++;
        return spinEnabled && spins == spinLimit;
    }

    public synchronized boolean catchLimitReached() { return catchEnabled && catches >= catchLimit; }
    public synchronized boolean spinLimitReached() { return spinEnabled && spins >= spinLimit; }

    /** The VGP+ lanes a daily limit holds now; 0 when none. */
    public synchronized int heldLanes() {
        int lanes = 0;
        if (catchLimitReached()) lanes |= LANE_CATCH;
        if (spinLimitReached()) lanes |= LANE_SPIN;
        return lanes;
    }

    /** Status while a daily limit holds a lane, or empty. */
    public synchronized String heldStatus(int wanted) {
        int held = heldLanes();
        if (held == 0) return "";
        int running = wanted & 3 & ~held;
        String reason = catchLimitReached()
            ? "Daily catch limit reached (" + grouped(catches) + " of " + grouped(catchLimit) + " catches today)"
            : "Daily spin limit reached (" + grouped(spins) + " of " + grouped(spinLimit) + " spins today)";
        if (held == 3) return "Paused: " + reason;
        if (running == LANE_SPIN) return "Spinning only: " + reason;
        if (running == LANE_CATCH) return "Catching only: " + reason;
        return "Paused: " + reason;
    }

    /** One-line summary of today's counts against the limits. */
    public synchronized String describeToday() {
        return "Today: " + grouped(catches) + " / " + grouped(catchLimit) + " catches · "
            + grouped(spins) + " / " + grouped(spinLimit) + " spins";
    }

    private static String grouped(int n) { return String.format(Locale.US, "%,d", n); }
}
