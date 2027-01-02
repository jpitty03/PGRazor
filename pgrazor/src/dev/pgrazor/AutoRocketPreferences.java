package dev.pgrazor;

import java.util.Properties;

/**
 * Pure Java Auto Rocket configuration, held by {@link AutoRocket} and edited as a detached copy by
 * {@link AutoRocketDialog}. {@link #read(Properties)} repairs each persisted field on its own; no
 * running flag is stored.
 */
public final class AutoRocketPreferences {
    public static final int TARGETS_GRUNTS = 0, TARGETS_GRUNTS_AND_LEADERS = 1;
    public static final String[] TARGET_LABELS = {"Grunts only", "Grunts and leaders"};
    public static final int MAX_BATTLES_DEFAULT = 20, MAX_BATTLES_MIN = 1, MAX_BATTLES_MAX = 999;
    /** Allowed distance limits in kilometres; 0 is no limit. */
    public static final int[] DISTANCE_CHOICES_KM = {0, 1, 2, 5, 10};
    /** Grunt types: bit 0 mixed (untyped) grunts, bit t the HoloPokemonType t (1 Normal .. 18 Fairy). */
    public static final int GRUNTS_ALL = (1 << 19) - 1;
    /** At most this many species to catch (the native command caps the list). */
    public static final int MAX_SPECIES = 30;

    /** Which Rocket battles to take on: {@link #TARGETS_GRUNTS} or {@link #TARGETS_GRUNTS_AND_LEADERS}. */
    public int targets = TARGETS_GRUNTS;
    /** Stop after this many won or lost battles that reached the end. */
    public int maxBattles = MAX_BATTLES_DEFAULT;
    /** Walk to each stop (the default) instead of teleporting. */
    public boolean walk = true;
    public boolean skipTargetSpins = false;
    /** Only battle within this many kilometres of where the session started; 0 is no limit. */
    public int maxDistanceKm = 2;
    /** Hand each caught shadow Pokémon to the transfer rules; false keeps every catch. */
    public boolean useTransferRules = false;
    /** Which grunts to battle ({@link #GRUNTS_ALL} for every grunt); leaders are not affected. */
    public int gruntTypes = GRUNTS_ALL;
    /**
     * Pokédex IDs to catch, comma-separated and sorted; empty means any. A grunt whose first Pokémon (the
     * shadow reward) is not listed is left as soon as the battle opens and the next stop is tried.
     */
    public String species = "";

    /** The canonical species list; throws {@link IllegalArgumentException} for bad IDs or too many. */
    public static String normalizeSpecies(String value) {
        String out = AutoRaidPreferences.normalizeBosses(value);
        if (!out.isEmpty() && out.split(",").length > MAX_SPECIES)
            throw new IllegalArgumentException("Choose at most " + MAX_SPECIES + " Pokémon to catch.");
        return out;
    }

    /** "All", one or two type names, or "N types". */
    /** Picker ticks (index = type 1..18) to a mask: none or every type ticked means all grunts. */
    static int gruntMask(boolean[] ticks) {
        int mask = 0, ticked = 0;
        for (int t = 1; t <= 18 && t < ticks.length; t++) if (ticks[t]) { mask |= 1 << t; ticked++; }
        return ticked == 0 || ticked == 18 ? GRUNTS_ALL : mask;
    }
    public static String gruntSummary(int mask) {
        if ((mask & GRUNTS_ALL) == GRUNTS_ALL) return "All";
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int t = 1; t <= 18; t++) if ((mask >> t & 1) != 0) names.add(PokemonTypes.name(t));
        if (names.isEmpty()) return "All";
        return names.size() <= 2 ? String.join(", ", names) : names.size() + " types";
    }

    public static boolean validDistance(int km) {
        for (int choice : DISTANCE_CHOICES_KM) if (choice == km) return true;
        return false;
    }
    public static String distanceSummary(int km) { return km <= 0 ? "No limit" : km + " km"; }

    public synchronized AutoRocketPreferences copy() {
        AutoRocketPreferences c = new AutoRocketPreferences();
        c.targets = targets;
        c.maxBattles = maxBattles;
        c.walk = walk;
        c.skipTargetSpins = skipTargetSpins;
        c.maxDistanceKm = maxDistanceKm;
        c.useTransferRules = useTransferRules;
        c.gruntTypes = gruntTypes;
        c.species = species;
        return c;
    }

    /** Throws {@link IllegalArgumentException} describing the first field that cannot be launched. */
    public synchronized void validate() {
        if (targets != TARGETS_GRUNTS && targets != TARGETS_GRUNTS_AND_LEADERS)
            throw new IllegalArgumentException("Choose grunts only, or grunts and leaders.");
        if (maxBattles < MAX_BATTLES_MIN || maxBattles > MAX_BATTLES_MAX)
            throw new IllegalArgumentException("Maximum battles must be " + MAX_BATTLES_MIN + "-" + MAX_BATTLES_MAX + ".");
        if (!validDistance(maxDistanceKm))
            throw new IllegalArgumentException("Choose a distance limit of 1, 2, 5 or 10 km, or no limit.");
        if (gruntTypes <= 0 || gruntTypes > GRUNTS_ALL)
            throw new IllegalArgumentException("Choose at least one grunt type.");
        if (!normalizeSpecies(species).equals(species)) throw new IllegalArgumentException("Choose the Pokémon to catch again.");
    }

    private static int number(Properties p, String key, int fallback, int min, int max) {
        try { int n = Integer.parseInt(p.getProperty("autoRocket" + key, "")); return n >= min && n <= max ? n : fallback; }
        catch (NumberFormatException e) { return fallback; }
    }
    private static boolean flag(Properties p, String key, boolean fallback) {
        String s = p.getProperty("autoRocket" + key);
        return "true".equals(s) ? true : "false".equals(s) ? false : fallback;
    }

    public synchronized void read(Properties p) {
        targets = number(p, "Targets", TARGETS_GRUNTS, TARGETS_GRUNTS, TARGETS_GRUNTS_AND_LEADERS);
        maxBattles = number(p, "MaxBattles", MAX_BATTLES_DEFAULT, MAX_BATTLES_MIN, MAX_BATTLES_MAX);
        walk = flag(p, "Walk", true);
        skipTargetSpins = flag(p, "SkipTargetSpins", false);
        maxDistanceKm = number(p, "MaxDistanceKm", 2, 0, 10);
        if (!validDistance(maxDistanceKm)) maxDistanceKm = 2;
        useTransferRules = flag(p, "TransferRules", false);
        gruntTypes = number(p, "GruntTypes", GRUNTS_ALL, 1, GRUNTS_ALL);
        if ((gruntTypes & ~1) == 0) gruntTypes = GRUNTS_ALL;  // no type chosen means every grunt
        try { species = normalizeSpecies(p.getProperty("autoRocketSpecies", "")); }
        catch (IllegalArgumentException e) { species = ""; }
    }

    public synchronized void write(Properties p) {
        p.setProperty("autoRocketTargets", String.valueOf(targets));
        p.setProperty("autoRocketMaxBattles", String.valueOf(maxBattles));
        p.setProperty("autoRocketWalk", String.valueOf(walk));
        p.setProperty("autoRocketSkipTargetSpins", String.valueOf(skipTargetSpins));
        p.setProperty("autoRocketMaxDistanceKm", String.valueOf(maxDistanceKm));
        p.setProperty("autoRocketTransferRules", String.valueOf(useTransferRules));
        p.setProperty("autoRocketGruntTypes", String.valueOf(gruntTypes));
        p.setProperty("autoRocketSpecies", species);
    }
}
