package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;

/** The quick menu's Feeds entry: Nearby (the game's own map combined with supported feeds) a live feed service (each keeps its own sign-in) or Hot raids. */
final class FeedChooser {
    private FeedChooser() {}

    static void show(Activity activity) {
        String[] labels = {"Nearby\nPokémon, raids and places from the game and supported feeds; optional overlay",
                           "LivePokeMap\nNearby Pokémon, stops, gyms, raids and power spots",
                           "PoGoCoordinates\nPokémon search by IV, PvP rank and more; sign in with Discord",
                           "iPlateau\nWorld map and Hundo Monitor · sign in with Discord",
                           "Hot raids\nBusy raids worldwide, with PGRazor users' reports; Discord sign-in",
                           "PogoMap.fr\nPokémon in France, with IVs; sign in to list them and add them to Nearby"};
        AlertDialog choose = Theme.builder(Theme.wrap(activity)).setTitle("Feeds")
            .setNegativeButton("Cancel", null).create();
        android.widget.ScrollView scroll = ChoiceList.attachScrollable(choose, labels, which -> {
                if (which == 0) NearbyDialog.show(activity);
                else if (which == 1) LiveFeedDialog.show(activity);
                else if (which == 2) PogoFeedDialog.show(activity);
                else if (which == 3) IPlateauDialog.show(activity);
                else if (which == 4) HotRaidsDialog.show(activity);
                else LiveFeedDialog.show(activity, PogoMapClient.NAME, new PogoMapFeed(NearbyFeeds.get(activity).pogoMap));
            });
        DialogNavigation.bind(activity, choose, DialogNavigation.Page.FEEDS, scroll, null);
        // The full dialog styling, not just the button colours: it is what gives the window its
        // rounded surface. Without it the chooser opened on the platform's grey dialog background,
        // alone among the map dialogs, which all sit on the app surface.
        choose.setOnShowListener(d -> { Theme.applyPanelMinimumWidth(choose); Theme.chrome(choose); });
        choose.show();
    }
}
