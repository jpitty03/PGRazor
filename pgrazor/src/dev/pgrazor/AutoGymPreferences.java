package dev.pgrazor;

import java.util.Properties;

/**
 * Pure Java Auto Gym configuration, held by {@link AutoGym} and edited as a detached copy by
 * {@link AutoGymDialog}. {@link #read(Properties)} repairs each persisted field on its own; no running
 * flag is stored.
 */
public final class AutoGymPreferences {
    /** Allowed area sizes in metres around where the session starts. */
    public static final int[] RADIUS_CHOICES_M = {250, 500, 1000, 2000, 5000};
    public static final int RADIUS_DEFAULT_M = 1000;
    /** Gyms to take down before stopping; 0 runs until stopped. */
    public static final int MAX_GYMS_MIN = 0, MAX_GYMS_MAX = 1000;

    /** Only gyms within this many metres of where the session started. */
    public int radiusM = RADIUS_DEFAULT_M;
    /** Stop after this many gyms are taken down; 0 runs until stopped. */
    public int maxGyms = 0;
    /** Walk between gyms (the default) instead of teleporting. */
    public boolean walk = true;
    /** Place a defender in defeated gyms and in nearby gyms with a free slot. */
    public boolean deploy = true;
    /** Feed berries to the player's defenders in gyms it comes near (the slotter's berry reserves apply). */
    public boolean feed = false;

    public static boolean validRadius(int m) {
        for (int choice : RADIUS_CHOICES_M) if (choice == m) return true;
        return false;
    }
    public static String radiusSummary(int m) { return m >= 1000 ? (m / 1000) + " km" : m + " m"; }

    // Transient progress for a one-gym dispatch. Never saved to account settings.
    int priorWins, priorPlacements, cycleLimit = -1;

    String cycleProgress(int wins, int placements) {
        return "Gyms won: " + (priorWins + wins) + (cycleLimit > 0 ? " / " + cycleLimit : " (no limit)")
            + " · Defenders: " + (deploy ? (priorPlacements + placements) + " placed" : "off");
    }

    public synchronized AutoGymPreferences copy() {
        AutoGymPreferences c = new AutoGymPreferences();
        c.radiusM = radiusM; c.maxGyms = maxGyms; c.walk = walk; c.deploy = deploy; c.feed = feed;
        c.priorWins = priorWins;
        c.priorPlacements = priorPlacements;
        c.cycleLimit = cycleLimit;
        return c;
    }

    /** Throws {@link IllegalArgumentException} describing the first field that cannot be launched. */
    public synchronized void validate() {
        if (!validRadius(radiusM)) throw new IllegalArgumentException("Choose an area of 250 m to 5 km.");
        if (maxGyms < MAX_GYMS_MIN || maxGyms > MAX_GYMS_MAX)
            throw new IllegalArgumentException("Gyms to take down must be 0-" + MAX_GYMS_MAX + ".");
    }

    private static int number(Properties p, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(p.getProperty("autoGym" + key, "")); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException e) { return fallback; }
    }
    private static boolean flag(Properties p, String key, boolean fallback) {
        String s = p.getProperty("autoGym" + key);
        return "true".equals(s) ? true : "false".equals(s) ? false : fallback;
    }

    public synchronized void read(Properties p) {
        radiusM = number(p, "RadiusM", RADIUS_DEFAULT_M, 0, 100000);
        if (!validRadius(radiusM)) radiusM = RADIUS_DEFAULT_M;
        maxGyms = number(p, "MaxGyms", 0, MAX_GYMS_MIN, MAX_GYMS_MAX);
        walk = flag(p, "Walk", true);
        deploy = flag(p, "Deploy", true);
        feed = flag(p, "Feed", false);
    }

    public synchronized void write(Properties p) {
        p.setProperty("autoGymRadiusM", String.valueOf(radiusM));
        p.setProperty("autoGymMaxGyms", String.valueOf(maxGyms));
        p.setProperty("autoGymWalk", String.valueOf(walk));
        p.setProperty("autoGymDeploy", String.valueOf(deploy));
        p.setProperty("autoGymFeed", String.valueOf(feed));
    }
}
