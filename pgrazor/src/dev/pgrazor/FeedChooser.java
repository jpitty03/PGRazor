package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;

/** The quick menu's Feeds entry: Nearby (the game's own map combined with supported feeds) a live feed service (each keeps its own sign-in) or Hot raids. */
final class FeedChooser {
    private FeedChooser() {}

    static void show(Activity activity) {
        java.util.List<String> items = new java.util.ArrayList<>();
        java.util.List<Runnable> actions = new java.util.ArrayList<>();
        FeedModule.Menu menu = (label, open) -> { items.add(label); actions.add(open); };
        menu.add("Nearby\nPokémon, raids and places from the game and active feeds", () -> NearbyDialog.show(activity));
        menu.add("Nests\nRecent community reports from PoGO Nest", () -> NestDialog.show(activity));
        menu.add("Hot raids\nBusy raids worldwide and community reports", () -> HotRaidsDialog.show(activity));
        FeedModule module = Modules.feeds();
        module.menu(activity, (label, open) -> menu.add(label, () -> {
            if (Modules.feeds() == module) open.run();
            else Modules.browse(activity);
        }));
        if (Modules.available()) menu.add(Modules.hasFeeds() ? "Manage modules" : "Load feed modules",
            () -> Modules.openFromFeeds(activity));
        AlertDialog choose = Theme.builder(Theme.wrap(activity)).setTitle("Feeds")
            .setNegativeButton("Cancel", null).create();
        android.widget.ScrollView scroll = ChoiceList.attachScrollable(choose, items.toArray(new String[0]),
            which -> actions.get(which).run());
        DialogNavigation.bind(activity, choose, DialogNavigation.Page.FEEDS, scroll, null);
        Modules.trackFeedWindow(choose);
        // The full dialog styling, not just the button colours: it is what gives the window its
        // rounded surface. Without it the chooser opened on the platform's grey dialog background,
        // alone among the map dialogs, which all sit on the app surface.
        choose.setOnShowListener(d -> { Theme.applyPanelMinimumWidth(choose); Theme.chrome(choose); });
        choose.show();
    }
}
