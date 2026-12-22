package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;

/** The quick menu's Feeds entry: Nearby (the game's own map combined with every feed) a live feed service (each keeps its own sign-in) or Hot raids. */
final class FeedChooser {
    /** The feeds in the order of the chooser. The settings search lists them too. */
    static final String[] NAMES = {"Nearby", "LivePokeMap", "PoGoCoordinates", "Hot raids"};

    private FeedChooser() {}

    static void open(Activity activity, int which) {
        if (which == 0) NearbyDialog.show(activity);
        else if (which == 1) LiveFeedDialog.show(activity);
        else if (which == 2) PogoFeedDialog.show(activity);
        else HotRaidsDialog.show(activity);
    }

    static void show(Activity activity) {
        String[] labels = {NAMES[0] + "\nPokémon, raids and places from the game and every feed; optional overlay",
                           NAMES[1] + "\nNearby Pokémon, stops, gyms, raids and power spots",
                           NAMES[2] + "\nPokémon search by IV, PvP rank and more; sign in with Discord",
                           NAMES[3] + "\nBusy raids worldwide, with PGRazor users' reports; Discord sign-in"};
        AlertDialog choose = ChoiceList.attach(new AlertDialog.Builder(Theme.wrap(activity)).setTitle("Feeds")
            .setNegativeButton("Cancel", null).create(), labels, which -> open(activity, which));
        DialogLifecycle.bind(activity, choose, null);
        // The full dialog styling, not just the button colours: it is what gives the window its
        // rounded surface. Without it the chooser opened on the platform's grey dialog background,
        // alone among the map dialogs, which all sit on the app surface.
        choose.setOnShowListener(d -> Theme.chrome(choose));
        choose.show();
    }
}
