package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.widget.LinearLayout;
import java.util.Properties;

/** A local source of candidate sightings. No publishing or account credentials in this contract. */
interface FeedModule {
    interface Registration { void accept(NearbyProvider source, int layers); }
    interface Menu { void add(String label, Runnable open); }

    default void menu(Activity activity, Menu menu) {}
    default void nearby(Context app, Registration add) {}
    default void migrate(org.json.JSONObject settings) throws org.json.JSONException {}
    default void read(Properties p) {}
    default void write(Properties p) {}
    default void reset() {}
    default void start(Context app) {}
    default void stop() {}
    default boolean selected() { return false; }
    default boolean usesFloor(String source) { return false; }
    default void fetch(SniperSharing run, long now, double lat, double lon, long generation) {}
    default void reveal(ShundoSniper.Target target) {}
    default void status(StringBuilder text) {}
    default Runnable controls(Activity activity, Context ui, LinearLayout body, int padding) { return () -> {}; }
}
