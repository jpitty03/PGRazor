package dev.pgrazor;

import java.util.Set;
import java.util.TreeSet;

/** Temporary picker state. The activity, windows and callbacks stay with the original panel. */
final class SpeciesPickerDraft {
    enum Setting {
        CATCH_ONLY(true), CANDY(false), KEEP(false), EVOLVE(false), SNIPER(true), SNIPER_EXCLUDE(false), SCANNER(true);

        /** The setting is a filter: saving no species means every species. */
        final boolean emptyMeansAll;
        Setting(boolean emptyMeansAll) { this.emptyMeansAll = emptyMeansAll; }
    }

    final Setting setting;
    private final String opened;
    private final Set<Integer> selected;
    final SearchDraft search;
    final int category, first, offset, categoryScroll;

    SpeciesPickerDraft(Setting setting, String opened, Set<Integer> selected, SearchDraft search, int category,
                       int first, int offset, int categoryScroll) {
        this.setting = setting;
        this.opened = opened;
        this.selected = new TreeSet<>(selected);
        this.search = search;
        this.category = category;
        this.first = first;
        this.offset = offset;
        this.categoryScroll = categoryScroll; // -1 when the category chooser is closed
    }

    /**
     * The list Save compares the selection against to find the user's edits. A restored picker keeps the one it
     * first opened with: the saved list may have changed while the app was in the background.
     */
    static String opened(SpeciesPickerDraft draft, String saved) { return draft == null ? saved : draft.opened; }

    void restoreSelection(Set<Integer> target) {
        // Replace the saved seed even if the user cleared every check before switching apps.
        target.clear();
        target.addAll(selected);
    }
}
