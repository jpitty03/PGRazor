package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;

/** The quick menu's Feeds entry: Nearby (the game's own map combined with every feed) a live feed service (each keeps its own sign-in) or Hot raids. */
final class FeedChooser {
    private FeedChooser() {}

    static void show(Activity activity) {
        String[] labels = {"Nearby\nPokémon, raids and places from the game and every feed; optional overlay",
                           "LivePokeMap\nNearby Pokémon, stops, gyms, raids and power spots",
                           "PoGoCoordinates\nPokémon search by IV, PvP rank and more; sign in with Discord",
                           "Hot raids\nBusy raids worldwide, with PGRazor users' reports; Discord sign-in",
                           "Nests\nDated reports from this release and your imports"};
        AlertDialog choose = ChoiceList.attach(new AlertDialog.Builder(MapTheme.wrap(activity)).setTitle("Feeds")
            .setNegativeButton("Cancel", null).create(), labels, which -> {
                if (which == 0) NearbyDialog.show(activity);
                else if (which == 1) LiveFeedDialog.show(activity);
                else if (which == 2) PogoFeedDialog.show(activity);
                else if (which == 3) HotRaidsDialog.show(activity);
                else NestDialog.show(activity);
            });
        DialogLifecycle.bind(activity, choose, null);
        choose.setOnShowListener(d -> MapTheme.styleButtons(choose));
        choose.show();
    }
}
