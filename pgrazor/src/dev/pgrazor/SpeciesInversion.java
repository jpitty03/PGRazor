package dev.pgrazor;

import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;

/** The species picker's Invert shown rule, without Android so it can be tested off a device. */
final class SpeciesInversion {
    enum Outcome { APPLIED, NOTHING_SHOWN, OVER_LIMIT, EMPTY_MEANS_ALL }

    private SpeciesInversion() {}

    /**
     * Swaps ticked and unticked ids among {@code shown}; every other selected id stays as it is. All-or-nothing:
     * {@code selected} changes only on {@link Outcome#APPLIED}. A list where empty means "all species" cannot
     * express "none", so an inversion that would empty it is refused instead of silently selecting everything.
     */
    static Outcome apply(Set<Integer> selected, Collection<Integer> shown, int max, boolean emptyMeansAll) {
        if (shown.isEmpty()) return Outcome.NOTHING_SHOWN;
        TreeSet<Integer> result = new TreeSet<>(selected);
        // Different forms in a raid lineup can share a dex id.
        for (Integer id : new TreeSet<>(shown)) if (!result.remove(id)) result.add(id);
        if (result.size() > max) return Outcome.OVER_LIMIT;
        if (result.isEmpty() && emptyMeansAll) return Outcome.EMPTY_MEANS_ALL;
        selected.clear(); selected.addAll(result);
        return Outcome.APPLIED;
    }
}
