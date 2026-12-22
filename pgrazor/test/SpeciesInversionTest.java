package dev.pgrazor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

public final class SpeciesInversionTest {
    private static void eq(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) throw new AssertionError(message + ": expected " + expected + ", got " + actual);
    }
    private static TreeSet<Integer> set(Integer... ids) { return new TreeSet<>(Arrays.asList(ids)); }
    private static List<Integer> range(int from, int to) {
        List<Integer> out = new ArrayList<>(); for (int id = from; id <= to; id++) out.add(id); return out;
    }

    public static void main(String[] args) {
        // Tick the few unwanted species, then invert: everything else is selected.
        TreeSet<Integer> selected = set(16, 19, 41, 133, 161);
        eq(SpeciesInversion.Outcome.APPLIED, SpeciesInversion.apply(selected, range(1, 1025), 2000, false), "invert all");
        eq(1020, selected.size(), "all but five");
        eq(false, selected.contains(16) || selected.contains(161), "unwanted species are out");
        SpeciesInversion.apply(selected, range(1, 1025), 2000, false);
        eq(set(16, 19, 41, 133, 161), selected, "inverting twice restores the selection");

        // Only visible rows change; hidden picks and ids beyond the offered range stay.
        selected = set(1, 4, 150, 1999);
        SpeciesInversion.apply(selected, Arrays.asList(1, 2, 2, 3), 2000, false);
        eq(set(2, 3, 4, 150, 1999), selected, "hidden selection is kept");

        // No matches: nothing to invert.
        eq(SpeciesInversion.Outcome.NOTHING_SHOWN, SpeciesInversion.apply(selected, new ArrayList<>(), 2000, false), "empty view");
        eq(set(2, 3, 4, 150, 1999), selected, "empty view changes nothing");

        // Over the cap is refused as a whole; exactly the cap is fine.
        selected = set(1);
        eq(SpeciesInversion.Outcome.OVER_LIMIT, SpeciesInversion.apply(selected, range(1, 202), 200, true), "over the cap");
        eq(set(1), selected, "a refused inversion changes nothing");
        eq(SpeciesInversion.Outcome.APPLIED, SpeciesInversion.apply(selected, range(1, 201), 200, true), "exactly the cap");
        eq(200, selected.size(), "the cap itself is allowed");

        // Everything ticked: "none" would read as "all" in a filter, so it is refused there only.
        selected = new TreeSet<>(range(1, 1025));
        eq(SpeciesInversion.Outcome.EMPTY_MEANS_ALL, SpeciesInversion.apply(selected, range(1, 1025), 2000, true), "full filter");
        eq(1025, selected.size(), "a full filter stays full");
        eq(SpeciesInversion.Outcome.APPLIED, SpeciesInversion.apply(selected, range(1, 1025), 2000, false), "full keep list");
        eq(set(), selected, "a full keep list inverts to empty");

        // Auto Rocket takes only 30 species: inverting the whole Pokédex there is refused, a short list works.
        selected = set(1, 4);
        eq(SpeciesInversion.Outcome.OVER_LIMIT, SpeciesInversion.apply(selected, range(1, 1025), AutoRocketPreferences.MAX_SPECIES, true), "Auto Rocket cap");
        eq(set(1, 4), selected, "a refused Auto Rocket inversion keeps the picks");
        eq(SpeciesInversion.Outcome.APPLIED, SpeciesInversion.apply(selected, range(1, 9), AutoRocketPreferences.MAX_SPECIES, true), "short Auto Rocket list");
        eq(set(2, 3, 5, 6, 7, 8, 9), selected, "short Auto Rocket list inverts");

        // An empty filter inverts to every shown species, which still means all.
        selected = set();
        eq(SpeciesInversion.Outcome.APPLIED, SpeciesInversion.apply(selected, range(1, 1025), 2000, true), "empty filter");
        eq(1025, selected.size(), "empty filter selects every shown species");
        System.out.println("PASS: species inversion scope, limit, and empty-means-all handling");
    }
}
