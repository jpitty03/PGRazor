package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Which species Shiny Sniper searches for: the chosen ones (none chosen means every species) minus the
 * excluded ones. Pure Java. Not thread-safe: ShundoSniper uses it under its lock.
 */
final class ShundoSpeciesFilter {
    /** The highest dex number the feeds accept in a species list. */
    private static final int MAX_SEARCH_DEX = 1025;
    private final int maxExcluded;
    final TreeSet<Integer> chosen = new TreeSet<>(), excluded = new TreeSet<>();

    ShundoSpeciesFilter(int maxExcluded) { this.maxExcluded = maxExcluded; }

    /** Whether a spawn of this species is wanted (an unknown species is not, once species are chosen). */
    boolean wants(int dex) { return !excluded.contains(dex) && (chosen.isEmpty() || chosen.contains(dex)); }

    /** Species are chosen, but every one of them is excluded. This must never widen to all species. */
    boolean nothingLeft() { return !chosen.isEmpty() && excluded.containsAll(chosen); }

    boolean hasTarget(boolean catchAll, int disguisedSpecies) {
        if (chosen.isEmpty()) return true;
        for (int dex : chosen) if ((catchAll || dex != disguisedSpecies) && !excluded.contains(dex)) return true;
        return false;
    }

    /** The chosen species still wanted; empty for all species, and also when {@link #nothingLeft}. */
    TreeSet<Integer> remaining() {
        TreeSet<Integer> ids = new TreeSet<>(chosen); ids.removeAll(excluded);
        return ids;
    }

    /** The species list to send to a feed: empty for all species, null when there is nothing to ask for. */
    List<Integer> searchIds() {
        List<Integer> ids = new ArrayList<>();
        for (int dex : remaining()) if (dex >= 1 && dex <= MAX_SEARCH_DEX) ids.add(dex);
        return ids.isEmpty() && !chosen.isEmpty() ? null : ids;
    }

    /**
     * Excludes the species and its whole evolution family. All or nothing: false, with the list unchanged,
     * when the family would not fit the limit a saved list may have.
     */
    boolean excludeFamily(int dex) {
        TreeSet<Integer> next = new TreeSet<>(excluded);
        for (int id : PokemonCategories.family(dex)) next.add(id);
        if (next.size() > maxExcluded) return false;
        excluded.addAll(next);
        return true;
    }

    /**
     * Applies what the player changed in the exclude picker, from the list it opened with to the one saved.
     * A family excluded by a catch in between stays. All or nothing: false, with the list unchanged, when the
     * result would not fit the limit a saved list may have.
     */
    boolean editExcluded(Set<Integer> opened, Set<Integer> saved) {
        TreeSet<Integer> removed = new TreeSet<>(opened), next = new TreeSet<>(excluded);
        removed.removeAll(saved);
        next.removeAll(removed);
        for (int id : saved) if (!opened.contains(id)) next.add(id);
        if (next.size() > maxExcluded) return false;
        excluded.clear(); excluded.addAll(next);
        return true;
    }

    static String list(Set<Integer> ids) {
        StringBuilder b = new StringBuilder();
        for (int id : ids) { if (b.length() > 0) b.append(','); b.append(id); }
        return b.toString();
    }
}
