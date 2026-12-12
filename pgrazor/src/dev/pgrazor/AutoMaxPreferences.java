package dev.pgrazor;

import java.util.Properties;

/**
 * Pure Java Auto Max configuration, held by {@link AutoMax} and edited as a detached copy by
 * {@link AutoMaxDialog}. {@link #read(Properties)} repairs each persisted field on its own; no running
 * flag is stored.
 */
public final class AutoMaxPreferences {
    /** Tier bits, in display order (the native controller uses the same order). */
    public static final int TIER_1 = 1, TIER_2 = 2, TIER_3 = 4, TIER_4 = 8, TIER_5 = 16, TIER_GIGANTAMAX = 32, TIER_SPECIAL = 64;
    public static final int TIER_MASK_ALL = 127, TIER_DEFAULT = TIER_1 | TIER_2 | TIER_3;
    public static final String[] TIER_LABELS =
        {"1-star", "2-star", "3-star", "4-star", "5-star (Legendary)", "Gigantamax (6-star)", "Other special battles"};
    public static final int MAX_BATTLES_DEFAULT = 10, MAX_BATTLES_MIN = 1, MAX_BATTLES_MAX = 999;
    public static final int MIN_PLAYERS_DEFAULT = 1, MIN_PLAYERS_MIN = 1, MIN_PLAYERS_MAX = 40;
    /** Allowed distance limits in kilometres; 0 is no limit. */
    public static final int[] DISTANCE_CHOICES_KM = {0, 1, 2, 5, 10};

    /** Which battle tiers to join; at least one. */
    public int tierMask = TIER_DEFAULT;
    /** Canonical comma-separated National Dex IDs (see {@link AutoRaidPreferences#normalizeBosses}); empty is any boss. */
    public String bosses = "";
    /** Stop after this many battles that reached a result. */
    public int maxBattles = MAX_BATTLES_DEFAULT;
    /** Trainers, including you, needed in the lobby before readying up. */
    public int minPlayers = MIN_PLAYERS_DEFAULT;
    /** Walk to each Power Spot (the default) instead of teleporting. */
    public boolean walk = true;
    /** Only battle within this many kilometres of where the session started; 0 is no limit. */
    public int maxDistanceKm = 2;
    /** After a win, add one of the battle Pokémon to the Power Spot when the game offers it. */
    public boolean station = false;
    /** Also visit nearby Power Spots showing Max Particles to collect them. */
    public boolean collect = true;

    public static boolean validDistance(int km) {
        for (int choice : DISTANCE_CHOICES_KM) if (choice == km) return true;
        return false;
    }
    public static String distanceSummary(int km) { return km <= 0 ? "No limit" : km + " km"; }

    /** The chosen tiers, e.g. "1-star, 2-star, 3-star". */
    public static String tierSummary(int mask) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < TIER_LABELS.length; i++)
            if ((mask & (1 << i)) != 0) { if (out.length() > 0) out.append(", "); out.append(TIER_LABELS[i]); }
        return out.length() == 0 ? "None" : out.toString();
    }

    public synchronized AutoMaxPreferences copy() {
        AutoMaxPreferences c = new AutoMaxPreferences();
        c.tierMask = tierMask;
        c.bosses = bosses;
        c.maxBattles = maxBattles;
        c.minPlayers = minPlayers;
        c.walk = walk;
        c.maxDistanceKm = maxDistanceKm;
        c.station = station;
        c.collect = collect;
        return c;
    }

    /** Throws {@link IllegalArgumentException} describing the first field that cannot be launched. */
    public synchronized void validate() {
        if (tierMask <= 0 || (tierMask & ~TIER_MASK_ALL) != 0)
            throw new IllegalArgumentException("Choose at least one kind of Max Battle.");
        if (bosses == null || !AutoRaidPreferences.normalizeBosses(bosses).equals(bosses))
            throw new IllegalArgumentException("Boss list must be comma-separated Dex IDs (1-2000), sorted and unique.");
        if (maxBattles < MAX_BATTLES_MIN || maxBattles > MAX_BATTLES_MAX)
            throw new IllegalArgumentException("Maximum battles must be " + MAX_BATTLES_MIN + "-" + MAX_BATTLES_MAX + ".");
        if (minPlayers < MIN_PLAYERS_MIN || minPlayers > MIN_PLAYERS_MAX)
            throw new IllegalArgumentException("Minimum trainers must be " + MIN_PLAYERS_MIN + "-" + MIN_PLAYERS_MAX + ".");
        if (!validDistance(maxDistanceKm))
            throw new IllegalArgumentException("Choose a distance limit of 1, 2, 5 or 10 km, or no limit.");
    }

    private static int number(Properties p, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(p.getProperty("autoMax" + key, "")); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException e) { return fallback; }
    }
    private static boolean flag(Properties p, String key, boolean fallback) {
        String s = p.getProperty("autoMax" + key);
        return "true".equals(s) ? true : "false".equals(s) ? false : fallback;
    }

    public synchronized void read(Properties p) {
        tierMask = number(p, "TierMask", TIER_DEFAULT, 1, TIER_MASK_ALL);
        try { bosses = AutoRaidPreferences.normalizeBosses(p.getProperty("autoMaxBosses", "")); }
        catch (IllegalArgumentException e) { bosses = ""; }
        maxBattles = number(p, "MaxBattles", MAX_BATTLES_DEFAULT, MAX_BATTLES_MIN, MAX_BATTLES_MAX);
        minPlayers = number(p, "MinPlayers", MIN_PLAYERS_DEFAULT, MIN_PLAYERS_MIN, MIN_PLAYERS_MAX);
        walk = flag(p, "Walk", true);
        maxDistanceKm = number(p, "MaxDistanceKm", 2, 0, 10);
        if (!validDistance(maxDistanceKm)) maxDistanceKm = 2;
        station = flag(p, "Station", false);
        collect = flag(p, "Collect", true);
    }

    public synchronized void write(Properties p) {
        p.setProperty("autoMaxTierMask", String.valueOf(tierMask));
        p.setProperty("autoMaxBosses", bosses == null ? "" : bosses);
        p.setProperty("autoMaxMaxBattles", String.valueOf(maxBattles));
        p.setProperty("autoMaxMinPlayers", String.valueOf(minPlayers));
        p.setProperty("autoMaxWalk", String.valueOf(walk));
        p.setProperty("autoMaxMaxDistanceKm", String.valueOf(maxDistanceKm));
        p.setProperty("autoMaxStation", String.valueOf(station));
        p.setProperty("autoMaxCollect", String.valueOf(collect));
    }
}
