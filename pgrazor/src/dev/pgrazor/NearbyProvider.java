package dev.pgrazor;

import java.util.List;

/**
 * An optional Nearby enrichment source. Implementations return bounded, normalized records tagged with
 * the request they answer; authentication and schemas stay inside each adapter. {@link #fetch} runs on a
 * background worker and may be cancelled.
 */
interface NearbyProvider {
    /** A failed request with a user-safe message (no server text). */
    final class Failure extends Exception {
        final int status;          // HTTP status when known, else 0
        final long retryAfterMs;   // the server's Retry-After for a 429, else 0
        Failure(String message, int status, long retryAfterMs) { super(message); this.status = status; this.retryAfterMs = retryAfterMs; }
        /** Sign-in or permission refusals: not retried automatically. */
        boolean refused() { return status == 401 || status == 403; }
    }

    /** At most this many records are kept from one response. */
    int MAX_RECORDS = 512;

    /** Short label shown on enriched rows, e.g. "Fixture". */
    String name();
    /** False for adapters that never touch the network (local fixtures). */
    boolean networked();
    /** The shortest useful interval, including any cadence supplied with the last response. */
    default long refreshMs() { return NearbyController.FETCH_INTERVAL_MS; }
    NearbyData.Capabilities capabilities();
    /**
     * One request around (lat, lon). natives is the latest native snapshot's rows, for offline fixtures
     * only; networked adapters must ignore it. Throws on failure; never returns null.
     */
    NearbyData.ProviderSnapshot fetch(long generation, double lat, double lon, double radiusKm,
                                      List<NearbyData.NativeRow> natives, long nowUnixMs, long nowMonotonicMs) throws Exception;
    void cancel();
    /** False while the feed cannot be asked at all (e.g. not signed in); it is then skipped without a request. */
    default boolean ready() { return true; }
    /** Why {@link #ready()} is false, for the status line. */
    default String notReadyReason() { return ""; }
}
