package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Two read-only projections of the same already-rendered feed labels. */
final class FeedPaneSnapshot {
    private static final int MIN_WIDTH_DP = 600;

    final List<String> feedOrder;
    final List<String> nameOrder;

    FeedPaneSnapshot(List<String> names) {
        List<String> source = new ArrayList<>(names);
        feedOrder = Collections.unmodifiableList(source);
        List<String> ordered = new ArrayList<>(source);
        ordered.sort(String.CASE_INSENSITIVE_ORDER);
        nameOrder = Collections.unmodifiableList(ordered);
    }

    static boolean canShow(boolean enabled, int windowWidthDp, int resultCount) {
        return enabled && windowWidthDp >= MIN_WIDTH_DP && resultCount > 0;
    }
}
