package dev.pgrazor;

import java.util.Set;
import java.util.TreeSet;

/** Temporary picker state. The activity, windows and callbacks stay with the original panel. */
final class SpeciesPickerDraft {
    enum Setting {
        CATCH_ONLY(true), CANDY(false), KEEP(false), EVOLVE(false), SNIPER(true), SCANNER(true);

        /** The setting is a filter: saving no species means every species. */
        final boolean emptyMeansAll;
        Setting(boolean emptyMeansAll) { this.emptyMeansAll = emptyMeansAll; }
    }

    final Setting setting;
    private final Set<Integer> selected;
    final SearchDraft search;
    final int category, first, offset, categoryScroll;

    SpeciesPickerDraft(Setting setting, Set<Integer> selected, SearchDraft search, int category,
                       int first, int offset, int categoryScroll) {
        this.setting = setting;
        this.selected = new TreeSet<>(selected);
        this.search = search;
        this.category = category;
        this.first = first;
        this.offset = offset;
        this.categoryScroll = categoryScroll; // -1 when the category chooser is closed
    }

    void restoreSelection(Set<Integer> target) {
        // Replace the saved seed even if the user cleared every check before switching apps.
        target.clear();
        target.addAll(selected);
    }
}
