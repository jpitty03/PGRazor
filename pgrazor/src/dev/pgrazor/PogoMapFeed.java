package dev.pgrazor;

import org.json.JSONArray;

/**
 * PogoMap.fr behind the LivePokeMap screen ({@link LiveFeedDialog}): the same sign-in form, list, details and
 * filters, for Pokémon only. It reads through Nearby's client, so signing in or out here does it for Nearby too.
 */
final class PogoMapFeed extends LiveFeedClient {
    private final PogoMapClient map;
    // The request the site had too many Pokémon for, and until when it is answered here without asking again.
    // Only the screen's single network thread reads and writes these.
    private String heldRequest;
    private FeedException held;
    private long heldUntil;

    PogoMapFeed(PogoMapClient map) { super(null); this.map = map; }

    @Override public boolean signedIn() { return map.ready(); }
    @Override public void logout() { map.logout(); }
    /** Nothing: closing the screen must not drop a request Nearby is making with the same client. */
    @Override public void cancel() {}
    @Override long localWaitMs() { return 0; }

    @Override public void login(String username, String password) throws Exception {
        try { map.login(username, password); } catch (NearbyProvider.Failure e) { throw failure(e); }
    }

    /**
     * A radius asks the site for the filters' IV and level ranges around the location, so that it does the
     * filtering (the screen applies them again, and the species list); Global asks for every 100% IV Pokémon
     * the site has.
     */
    @Override public LiveFeedData.Snapshot fetch(double lat, double lon, double radiusKm, LiveFeedFilters filters) throws Exception {
        boolean global = Double.isInfinite(radiusKm);
        if (!global && !NearbyData.validPosition(lat, lon)) throw new FeedException("No location yet.");
        int[][] ranges = global ? new int[][]{{100, 100}, PogoMapClient.ANY_LEVEL} : ranges(filters.toStoredJson());
        // A smaller radius, other ranges or a move of about a kilometre is another request.
        String request = String.format(java.util.Locale.ROOT, "%s km, %s, %s, %.2f, %.2f", radiusKm,
            java.util.Arrays.toString(ranges[0]), java.util.Arrays.toString(ranges[1]), global ? 0 : lat, global ? 0 : lon);
        long now = System.currentTimeMillis();
        if (request.equals(heldRequest) && now < heldUntil) throw held;
        JSONArray rows;
        try {
            rows = map.search(global ? ShundoPacing.liveBox(ShundoPacing.LIVE_WORLD, 0, lat, lon) : PogoMapClient.box(lat, lon, radiusKm), ranges[0], ranges[1]);
        } catch (NearbyProvider.Failure e) {
            FeedException failed = failure(e);
            if (e.status == PogoMapClient.TOO_MANY) { heldRequest = request; held = failed; heldUntil = now + e.retryAfterMs; }
            throw failed;
        }
        return LiveFeedData.parse(PogoMapClient.viewport(rows, global), System.currentTimeMillis(), radiusKm, radiusKm);
    }

    /**
     * The IV and level ranges to ask the site for, given the screen's filters ({@link LiveFeedFilters#matches}
     * decides what is listed): {IV, level}. Only "Show everything" with the whole IV range lists Pokémon whose
     * stats are unknown, and those have no level to filter on, so that case asks for every Pokémon. Any other
     * lists known stats only: the level range then never goes up to the site's default maximum, which makes
     * the site leave out the Pokémon without stats, most of what it has.
     */
    static int[][] ranges(org.json.JSONObject f) {
        int minIv = f.optInt("min_iv"), maxIv = f.optInt("max_iv", 100), minLevel = f.optInt("min_level"), maxLevel = f.optInt("max_level", 50);
        if (f.optBoolean("show_all") && minIv == 0 && maxIv == 100) return new int[][]{PogoMapClient.ivFrom(0), PogoMapClient.ANY_LEVEL};
        return new int[][]{{minIv, maxIv}, {Math.max(PogoMapClient.ANY_LEVEL[0], minLevel), maxLevel < 50 ? maxLevel : PogoMapClient.ANY_LEVEL[1] - 1}};
    }

    private static FeedException failure(NearbyProvider.Failure e) { return new FeedException(e.getMessage(), e.status, e.retryAfterMs); }
}
