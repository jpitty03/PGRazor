package dev.pgrazor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class FeedPaneSnapshotTest {
    public static void main(String[] args) {
        check(!FeedPaneSnapshot.canShow(false, 720, 3), "default-off keeps one list");
        check(!FeedPaneSnapshot.canShow(true, 599, 3), "narrow windows keep one list");
        check(!FeedPaneSnapshot.canShow(true, 720, 0), "empty results keep one list");
        check(FeedPaneSnapshot.canShow(true, 600, 3), "both panes fit at the boundary");

        List<String> input = new ArrayList<>(Arrays.asList("beta", "alpha", "Alpha", "beta"));
        FeedPaneSnapshot snapshot = new FeedPaneSnapshot(input);
        check(input.equals(Arrays.asList("beta", "alpha", "Alpha", "beta")), "projection does not reorder source");
        input.clear();
        check(snapshot.feedOrder.equals(Arrays.asList("beta", "alpha", "Alpha", "beta")),
                "first pane freezes the original visible labels and order");
        check(snapshot.nameOrder.equals(Arrays.asList("alpha", "Alpha", "beta", "beta")),
                "second pane sorts the same labels, preserving duplicates and case-insensitive tie order");
        immutable(snapshot.feedOrder);
        immutable(snapshot.nameOrder);

        FeedPaneSnapshot panes = FeedPaneSnapshot.fromEntries(Arrays.asList(25, 1, 25, 7),
            id -> id == 25 ? "Pikachu" : id == 1 ? "Bulbasaur" : "Squirtle");
        check(panes.feedOrder.equals(Arrays.asList("Pikachu", "Bulbasaur", "Pikachu", "Squirtle")),
            "snapshot uses the display labels and keeps duplicates");
        check(FeedPaneSnapshot.filter(panes.feedOrder, "  PIKA ").equals(Arrays.asList("Pikachu", "Pikachu")),
            "left search filters only its labels");
        check(FeedPaneSnapshot.filter(panes.nameOrder, "bulba").equals(Arrays.asList("Bulbasaur")),
            "right search can use its own query");
        check(panes.nameOrder.equals(Arrays.asList("Bulbasaur", "Pikachu", "Pikachu", "Squirtle")),
            "the other pane and both source orders remain intact");
        check(FeedPaneSnapshot.filter(panes.feedOrder, " ").equals(panes.feedOrder),
            "clearing restores original order");
        check(FeedPaneSnapshot.filter(panes.nameOrder, "no match").isEmpty(),"zero matches");

    }

    private static void immutable(List<String> labels) {
        try {
            labels.clear();
            throw new AssertionError("pane exposed mutable rows");
        } catch (UnsupportedOperationException expected) {
            // Immutable local display state.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
