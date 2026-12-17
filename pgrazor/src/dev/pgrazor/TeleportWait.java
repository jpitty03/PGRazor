package dev.pgrazor;

/**
 * When a teleporting PokéStop Tour in "Visit only" mode may go on to the next point: once the game has loaded the
 * map at the current one. The sign is a PokéStop or Gym in a map snapshot taken after the jump, close to
 * the point (the game only loads them once its own position has caught up). A short settle then lets
 * spawns appear. A point with nothing loaded nearby (open country) is left after a timeout.
 */
final class TeleportWait {
    private TeleportWait() {}

    /** A loaded stop or Gym this close to the point means the map there has loaded. */
    static final double LOADED_M = 700;
    /** A snapshot must be this much newer than the jump to count. */
    static final long SNAPSHOT_AFTER_MS = 1000;
    /** Time left after loading for spawns to show up. */
    static final long SETTLE_MS = 3000;
    /** Longest wait at a point where nothing loads. */
    static final long TIMEOUT_MS = 30000;

    static final int WAIT = 0, NEXT = 1, NEXT_TIMEOUT = 2;

    /** Whether a snapshot of loaded stops/Gyms ({lat, lon} pairs) shows the map loaded at the point. */
    static boolean loaded(double[][] pois, double lat, double lon) {
        if (pois == null) return false;
        for (double[] p : pois)
            if (p != null && p.length >= 2 && RouteStart.meters(lat, lon, p[0], p[1]) <= LOADED_M) return true;
        return false;
    }

    /** Whether a snapshot taken at {@code snapshotAt} is recent enough after a jump at {@code jumpedAt}. */
    static boolean fresh(long snapshotAt, long jumpedAt) {
        return snapshotAt != 0 && snapshotAt - jumpedAt >= SNAPSHOT_AFTER_MS;
    }

    /** {@code loadedAt} is 0 until the map has loaded at the point. */
    static int decide(long now, long jumpedAt, long loadedAt) {
        if (loadedAt != 0) return now - loadedAt >= SETTLE_MS ? NEXT : WAIT;
        return now - jumpedAt >= TIMEOUT_MS ? NEXT_TIMEOUT : WAIT;
    }
}
