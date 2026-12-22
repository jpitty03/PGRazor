package dev.pgrazor;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Looks up {@link PlaceName}s with Android's geocoder, one at a time, and remembers them for the session. */
final class Places {
    private Places() {}
    interface Found { void accept(PlaceName place); }
    private static final int KEEP = 300;
    private static final long RETRY_MS = 60_000, PAUSE_MS = 3_000;
    private static final PlaceName UNKNOWN = new PlaceName(null, null, null, null, null);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Map<String, PlaceName> CACHE = new LinkedHashMap<String, PlaceName>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, PlaceName> eldest) { return size() > KEEP; }
    };
    private static String asked = "";
    private static long askedAt;
    private static boolean busy;

    /**
     * The place's name for a line that is redrawn often: what is known now, or "" while the lookup runs.
     * While walking, lookups are a few seconds apart; a failed one is tried again after a minute.
     */
    static String label(Context context, double lat, double lon) {
        if (!CooldownState.valid(lat, lon)) return "";
        String key = PlaceName.key(lat, lon);
        synchronized (CACHE) {
            PlaceName place = CACHE.get(key);
            if (place != null) return place.label();
            long since = SystemClock.elapsedRealtime() - askedAt;
            if (busy || askedAt != 0 && since < (key.equals(asked) ? RETRY_MS : PAUSE_MS)) return "";
            busy = true; asked = key; askedAt = SystemClock.elapsedRealtime();
        }
        find(context, lat, lon, place -> { synchronized (CACHE) { busy = false; } });
        return "";
    }

    /** Reports the place on the main thread: at once when it is known, else after a lookup. */
    static void find(Context context, double lat, double lon, Found found) {
        final String key = PlaceName.key(lat, lon);
        PlaceName known;
        synchronized (CACHE) { known = CACHE.get(key); }
        if (known != null) { found.accept(known); return; }
        final Context app = context.getApplicationContext();
        WORKER.execute(() -> {
            PlaceName place;
            synchronized (CACHE) { place = CACHE.get(key); }
            if (place == null) {
                place = lookUp(app, lat, lon);
                if (place != UNKNOWN) synchronized (CACHE) { CACHE.put(key, place); }
            }
            final PlaceName result = place;
            MAIN.post(() -> found.accept(result));
        });
    }

    private static PlaceName lookUp(Context app, double lat, double lon) {
        try {
            if (!Geocoder.isPresent()) return UNKNOWN;
            List<Address> all = new Geocoder(app, Locale.US).getFromLocation(lat, lon, 1);
            if (all == null || all.isEmpty()) return new PlaceName(null, null, null, null, null);  // open sea: a real answer
            Address a = all.get(0);
            return new PlaceName(a.getLocality(), a.getSubAdminArea(), a.getAdminArea(), a.getCountryName(), a.getCountryCode());
        } catch (Exception failed) {
            return UNKNOWN;
        }
    }
}
