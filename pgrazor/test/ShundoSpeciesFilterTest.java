package dev.pgrazor;

import java.util.Arrays;

public final class ShundoSpeciesFilterTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    private static java.util.TreeSet<Integer> set(Integer... ids) { return new java.util.TreeSet<>(Arrays.asList(ids)); }

    private static void pickerEdits() {
        ShundoSpeciesFilter f = new ShundoSpeciesFilter(6);
        f.excluded.addAll(set(129, 447, 448));

        java.util.TreeSet<Integer> opened = set(129, 447, 448);
        check(f.excludeFamily(25), "Pikachu caught while the picker is open");
        check(f.editExcluded(opened, set(447, 448)), "saved");
        check(f.excluded.equals(set(25, 26, 172, 447, 448)), "saving the picker keeps a family caught while it was open: " + f.excluded);

        opened = set(25, 26, 172, 447, 448);
        check(f.editExcluded(opened, set(447, 448, 150)), "saved");
        check(f.excluded.equals(set(150, 447, 448)), "a family that was already listed can be removed on purpose: " + f.excluded);

        opened = set(150, 447, 448);
        check(f.excludeFamily(25), "Pikachu caught again");
        check(f.editExcluded(opened, set(25, 150, 447, 448)) && f.excluded.equals(set(25, 26, 150, 172, 447, 448)), "ticking a species just caught is no conflict");
        check(f.editExcluded(opened, set()) && f.excluded.equals(set(25, 26, 172)), "Clear all removes what the picker showed");

        f.excluded.addAll(set(1, 2, 3));
        check(!f.editExcluded(set(1, 2, 3), set(1, 2, 4, 5)) && f.excluded.equals(set(1, 2, 3, 25, 26, 172)), "an edit over the limit changes nothing");
    }

    public static void main(String[] args) {
        ShundoSpeciesFilter targets = new ShundoSpeciesFilter(5);
        check(targets.hasTarget(false, 570), "all species still searches");
        targets.chosen.addAll(set(415, 570));
        targets.excluded.add(415);
        check(!targets.hasTarget(false, 570) && targets.hasTarget(true, 570), "only Zorua left");
        targets.excluded.add(570);
        check(!targets.hasTarget(true, 570), "no polling with every target excluded");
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

        pickerEdits();

        check(ShundoSpeciesFilter.list(small.excluded).equals("1,150") && ShundoSpeciesFilter.list(new java.util.TreeSet<>()).isEmpty(), "saved form");
        System.out.println("PASS: Shiny Sniper species filter and family exclusion");
    }
}
