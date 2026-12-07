package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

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

    static <T> FeedPaneSnapshot fromEntries(List<T> entries, Function<T,String> displayName) {
        List<String> labels = new ArrayList<>(entries.size());
        for (T entry : entries) labels.add(displayName.apply(entry));
        return new FeedPaneSnapshot(labels);
    }

    static List<String> filter(List<String> ordered, String input) {
        String query = input.trim();
        if (query.isEmpty()) return ordered;
        List<String> matches = new ArrayList<>();
        for (String label : ordered) {
            for (int i = 0, end = label.length() - query.length(); i <= end; i++) {
                if (label.regionMatches(true, i, query, 0, query.length())) {
                    matches.add(label);
                    break;
                }
            }
        }
        return matches;
    }

    static boolean canShow(boolean enabled, int windowWidthDp, int resultCount) {
        return enabled && windowWidthDp >= MIN_WIDTH_DP && resultCount > 0;
    }
}
