package dev.pgrazor;

import java.util.Arrays;

public final class ShundoSpeciesFilterTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        ShundoSpeciesFilter f = new ShundoSpeciesFilter(500);
        check(f.wants(1) && f.wants(0) && !f.nothingLeft() && f.searchIds().isEmpty(), "no lists: every species");

        f.excluded.add(129);
        check(!f.wants(129) && f.wants(130) && !f.nothingLeft(), "all species except the excluded one");
        check(f.searchIds().isEmpty(), "an exclude list alone still asks the feeds for all species");

        f.chosen.addAll(Arrays.asList(129, 447, 448, 1500));
        check(!f.wants(129) && f.wants(447) && !f.wants(1), "excluded wins over chosen");
        check(f.searchIds().equals(Arrays.asList(447, 448)), "feeds are asked for the chosen species left");

        check(f.excludeFamily(447), "family excluded");
        check(!f.wants(447) && !f.wants(448), "catching Riolu drops Riolu and Lucario");
        check(f.chosen.contains(447) && f.chosen.contains(448), "the chosen list is kept, so removing the exclusion brings them back");
        check(f.remaining().equals(new java.util.TreeSet<>(Arrays.asList(1500))) && !f.nothingLeft(), "1500 is still wanted");
        check(f.searchIds() == null, "a list the feeds cannot search is not a search for all species");
        f.excluded.add(1500);
        check(f.nothingLeft() && f.searchIds() == null && !f.wants(1), "every chosen species excluded never means all species");
        f.excluded.remove(448);
        check(!f.nothingLeft() && f.searchIds().equals(Arrays.asList(448)), "an exclusion can be undone");

        ShundoSpeciesFilter small = new ShundoSpeciesFilter(2);
        small.excluded.add(1);
        check(!small.excludeFamily(133) && small.excluded.size() == 1, "a family over the limit is not half excluded");
        check(small.excludeFamily(150) && small.excluded.contains(150), "a species without relatives");
        check(small.excludeFamily(150), "excluding again is fine at the limit");

        check(ShundoSpeciesFilter.list(small.excluded).equals("1,150") && ShundoSpeciesFilter.list(new java.util.TreeSet<>()).isEmpty(), "saved form");
        System.out.println("PASS: Shiny Sniper species filter and family exclusion");
    }
}
