package dev.pgrazor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Nearby state, free of Android so it is tested offline: whether anything is showing Nearby (the dialog or
 * the overlay), the session number the native reader echoes back, the latest native snapshot and feed
 * responses, and the freshness rules that decide what is shown.
 *
 * <p>Showing is a lease: {@link #touch()} renews it, and it lapses {@link #LEASE_MS} after the last touch,
 * which also turns the native reader off. The session number goes up when the lease starts or ends, the
 * account changes or the player teleports. A native snapshot or feed response tagged with an older session
 * is rejected, so a late answer never lands after one of those changes. Native snapshots must also arrive
 * in order (seq).
 *
 * <p>Freshness: a valid empty snapshot clears the loaded rows at once. An "unavailable" snapshot, or silence
 * from the reader, keeps the last rows for {@link #STALE_KEEP_MS} marked stale, then clears them. Feed
 * responses older than {@link #PROVIDER_FRESH_MS} are dropped, which removes their rows and enrichment
 * without touching the loaded rows. Nothing here starts an encounter, a catch, movement or a scan.
 */
final class NearbyController {
    interface Clock { long monotonicMs(); long unixMs(); }

    static final long NATIVE_FRESH_MS = 5_000, STALE_KEEP_MS = 10_000, PROVIDER_FRESH_MS = 60_000;
    static final long FETCH_INTERVAL_MS = 30_000;
    /** Showing lapses this long after the last touch (the dialog and the overlay touch about once a second). */
    static final long LEASE_MS = 4_000;
    /** Longest wait between failed feed requests. */
    static final long MAX_RETRY_MS = 300_000;
    /** Feeds in the order they enrich loaded Pokémon (their NAME constants; a test pins them); unknown names come after. */
    static final List<String> PRIORITY = Collections.unmodifiableList(Arrays.asList("PGRazor Live", "iFlowGo", "LivePokeMap"));

    /**
     * Wait before the next feed request after the given number of failures in a row: the fetch interval
     * doubling per failure up to {@link #MAX_RETRY_MS}, or the server's Retry-After when longer.
     */
    static long retryDelayMs(int failures, long retryAfterMs) {
        long delay = FETCH_INTERVAL_MS;
        for (int i = 1; i < failures && delay < MAX_RETRY_MS; i++) delay *= 2;
        return Math.max(Math.min(delay, MAX_RETRY_MS), retryAfterMs);
    }

    /** The list and overlay share one clock per source. Discarding rows never resets that clock. */
    static final class Poll {
        private final int layers;
        private long next;
        private int failures;

        Poll(int layers) { this.layers = layers; }
        boolean needed(int show) { return (show & layers) != 0; }
        boolean due(long now) { return now >= next; }
        void sent(long start, long interval) {
            next = Math.max(next, start + Math.max(FETCH_INTERVAL_MS, interval));
        }
        void success() { failures = 0; }
        void failed(long now, long retryAfter) {
            next = Math.max(next, now + retryDelayMs(++failures, retryAfter));
        }
    }
    /** A location jump at least this far between two looks is treated as a teleport. */
    static final double TELEPORT_METERS = 300;
    static final double RADIUS_KM = 2;

    enum NativeState { WAITING, READY, EMPTY, STALE, UNAVAILABLE }

    /** What the list and the overlay draw. */
    static final class View {
        /** Loaded Pokémon, sorted, each with any enrichment. */
        final List<NearbyData.Row> rows;
        /** Everything: loaded and reported Pokémon and places, sorted by distance. Unfiltered. */
        final List<NearbyItem> items;
        final NativeState state;
        final boolean complete;
        final long nativeAgeMs;          // -1 when nothing has arrived
        final String message;
        final long session;
        final int providerRecords, enriched;
        final long providerAgeMs;        // age of the newest feed response; -1 when there is none
        /** Age of each feed's response, by feed name. */
        final Map<String, Long> feedAges;
        View(List<NearbyData.Row> rows, List<NearbyItem> items, NativeState state, boolean complete, long nativeAgeMs, String message, long session,
             int providerRecords, int enriched, long providerAgeMs, Map<String, Long> feedAges) {
            this.rows = Collections.unmodifiableList(rows); this.items = Collections.unmodifiableList(items);
            this.state = state; this.complete = complete; this.nativeAgeMs = nativeAgeMs;
            this.message = message == null ? "" : message; this.session = session;
            this.providerRecords = providerRecords; this.enriched = enriched; this.providerAgeMs = providerAgeMs;
            this.feedAges = Collections.unmodifiableMap(feedAges);
        }
    }

    private final Clock clock;
    private long session;
    private boolean open;
    private long touchedAt;
    private NearbyData.NativeSnapshot latest, lastGood;
    private final Map<String, NearbyData.ProviderSnapshot> providers = new HashMap<>();
    private long lastSeq;
    private String account;
    private double anchorLat = Double.NaN, anchorLon = Double.NaN;

    NearbyController(Clock clock) {
        this.clock = clock;
        // Distinct per process so a native reader left over from before a restart cannot match.
        session = (clock.unixMs() & 0x3fffffffL) + 1;
    }

    /** Transport string slot 28: "Y1|session|on". on is 1 only while something shows Nearby and the game is live. */
    synchronized String config(boolean allowed) { return "Y1|" + session + "|" + (active() && allowed ? 1 : 0); }

    synchronized long session() { return session; }
    synchronized boolean isOpen() { return active(); }

    private boolean active() {
        if (open && clock.monotonicMs() - touchedAt > LEASE_MS) { open = false; reset(); account = null; anchorLat = anchorLon = Double.NaN; }
        return open;
    }

    /** Renews the lease; starts a new session when nothing was showing. */
    synchronized void touch() {
        if (!active()) { open = true; reset(); }
        touchedAt = clock.monotonicMs();
    }
    /** Same as {@link #touch()}. */
    synchronized void open() { touch(); }
    /** Ends the lease now: the reader stops and everything is forgotten. */
    synchronized void close() { open = false; reset(); account = null; anchorLat = anchorLon = Double.NaN; }

    /** Bumps the session and forgets every row and feed answer (account switch, teleport, logout). */
    synchronized void invalidate() { reset(); }

    private void reset() { session++; latest = lastGood = null; providers.clear(); lastSeq = 0; }

    /**
     * Called whenever the dialog or the overlay looks at the location and account. A different account, or a
     * jump of {@link #TELEPORT_METERS} or more, invalidates; ordinary movement does not. True when it invalidated.
     */
    synchronized boolean observe(String accountId, double lat, double lon) {
        boolean showing = active();
        boolean changed = false;
        if (account != null && accountId != null && !account.equals(accountId)) changed = true;
        if (NearbyData.validPosition(lat, lon) && NearbyData.validPosition(anchorLat, anchorLon)
            && NearbyData.distanceMeters(anchorLat, anchorLon, lat, lon) >= TELEPORT_METERS) changed = true;
        if (accountId != null) account = accountId;
        if (NearbyData.validPosition(lat, lon)) { anchorLat = lat; anchorLon = lon; }
        if (changed && showing) reset();
        return changed && showing;
    }

    /** One "nearby" event from the native reader. False when it is malformed, late or out of order. */
    synchronized boolean accept(String json) {
        if (!active() || json == null || json.length() > 400_000) return false;
        NearbyData.NativeSnapshot snap;
        try { snap = NearbyData.NativeSnapshot.parse(json, clock.monotonicMs()); }
        catch (Exception malformed) { return false; }
        if (snap.session != session || snap.seq <= lastSeq) return false;
        lastSeq = snap.seq;
        latest = snap;
        if (snap.status != NearbyData.Status.UNAVAILABLE) lastGood = snap;
        return true;
    }

    /** The session to tag a feed request with; its answer is accepted only while this is still current. */
    synchronized long beginFetch() { return session; }

    synchronized boolean acceptProvider(NearbyData.ProviderSnapshot snap) {
        if (!active() || snap == null || snap.generation != session || snap.providerName == null) return false;
        providers.put(snap.providerName, snap);
        return true;
    }

    /** Drops every feed answer. */
    synchronized void clearProvider() { providers.clear(); }
    /** Drops one feed's answer (that feed switched off). */
    synchronized void clearProvider(String name) { providers.remove(name); }

    /** Loaded rows to hand an offline fixture feed; empty when the snapshot is not fresh. */
    synchronized List<NearbyData.NativeRow> nativeRows() {
        long now = clock.monotonicMs();
        NearbyData.NativeSnapshot good = lastGood;
        return good != null && now - good.receivedMs <= NATIVE_FRESH_MS ? good.rows : new ArrayList<>();
    }

    synchronized View view(double lat, double lon) { return view(lat, lon, null); }

    /** The combined list around (lat, lon); gameForts are the game's own nearby places (may be null). */
    synchronized View view(double lat, double lon, List<NearbyItem.Fort> gameForts) {
        long now = clock.monotonicMs(), unix = clock.unixMs();
        active();
        NativeState state;
        NearbyData.NativeSnapshot shown = null;
        String message = latest == null ? "" : latest.message;
        long age = latest == null ? -1 : now - latest.receivedMs;
        if (latest == null) state = NativeState.WAITING;
        else if (latest.status != NearbyData.Status.UNAVAILABLE && age <= NATIVE_FRESH_MS) {
            shown = latest; state = latest.status == NearbyData.Status.EMPTY ? NativeState.EMPTY : NativeState.READY;
        } else if (lastGood != null && now - lastGood.receivedMs <= STALE_KEEP_MS) {
            shown = lastGood; state = NativeState.STALE;
        } else state = NativeState.UNAVAILABLE;

        List<NearbyData.ProviderSnapshot> feeds = new ArrayList<>();
        Map<String, Long> ages = new HashMap<>();
        long newest = -1;
        int records = 0;
        for (String name : ordered()) {
            NearbyData.ProviderSnapshot feed = providers.get(name);
            if (now - feed.fetchedMs > PROVIDER_FRESH_MS) { providers.remove(name); continue; }
            ages.put(name, now - feed.fetchedMs);
            newest = newest < 0 ? now - feed.fetchedMs : Math.min(newest, now - feed.fetchedMs);
            NearbyData.ProviderSnapshot usable = inside(feed, lat, lon);
            records += usable.records.size();
            feeds.add(usable);
        }
        List<NearbyData.Row> rows = shown == null ? new ArrayList<>() : NearbyCombiner.enrich(shown, feeds, unix);
        int enriched = 0;
        for (NearbyData.Row r : rows) if (r.usesProvider()) enriched++;
        sort(rows, lat, lon);

        List<NearbyData.NativeRow> loaded = new ArrayList<>();
        for (NearbyData.Row r : rows) loaded.add(r.base);
        List<NearbyItem> items = new ArrayList<>();
        for (NearbyData.Row r : rows) items.add(NearbyItem.loaded(r));
        items.addAll(NearbyCombiner.reported(loaded, feeds, unix));
        for (NearbyItem.Fort f : NearbyCombiner.places(gameForts, feeds, unix)) {
            if (f.type == NearbyItem.Fort.Type.STATION && f.stationEnded(unix)) continue;
            if (NearbyData.validPosition(lat, lon) && NearbyData.distanceMeters(lat, lon, f.lat, f.lon) > RADIUS_KM * 1000) continue;
            items.add(NearbyItem.place(f, unix));
        }
        sortItems(items, lat, lon);
        return new View(rows, items, state, shown != null && shown.complete, age, message, session, records, enriched, newest, ages);
    }

    private List<String> ordered() {
        List<String> names = new ArrayList<>();
        for (String name : PRIORITY) if (providers.containsKey(name)) names.add(name);
        List<String> rest = new ArrayList<>();
        for (String name : providers.keySet()) if (!PRIORITY.contains(name)) rest.add(name);
        Collections.sort(rest);
        names.addAll(rest);
        return names;
    }

    /** After ordinary movement keep only what is still inside the feed's radius of the current location. */
    private static NearbyData.ProviderSnapshot inside(NearbyData.ProviderSnapshot feed, double lat, double lon) {
        if (!NearbyData.validPosition(lat, lon)) return feed;
        double limit = feed.radiusKm * 1000;
        List<NearbyData.ProviderRecord> records = new ArrayList<>();
        for (NearbyData.ProviderRecord r : feed.records) if (NearbyData.distanceMeters(lat, lon, r.lat, r.lon) <= limit) records.add(r);
        List<NearbyItem.Fort> forts = new ArrayList<>();
        for (NearbyItem.Fort f : feed.forts) if (NearbyData.distanceMeters(lat, lon, f.lat, f.lon) <= limit) forts.add(f);
        return new NearbyData.ProviderSnapshot(feed.providerName, feed.generation, feed.fetchedMs, feed.centerLat, feed.centerLon,
            feed.radiusKm, feed.capabilities, records, forts);
    }

    /** Distances are compared in steps of this many metres, so rows do not swap places on every step of a walk. */
    static final double SORT_STEP_METERS = 25;

    /** By distance from the current location in {@link #SORT_STEP_METERS} steps; within a step, a stable encounter-ID order. */
    static void sort(List<NearbyData.Row> rows, double lat, double lon) {
        boolean located = NearbyData.validPosition(lat, lon);
        Collections.sort(rows, (a, b) -> {
            if (located) {
                int c = Long.compare(step(NearbyData.distanceMeters(lat, lon, a.base.lat, a.base.lon)),
                    step(NearbyData.distanceMeters(lat, lon, b.base.lat, b.base.lon)));
                if (c != 0) return c;
            }
            String x = a.base.encounterId == null ? "" : a.base.encounterId, y = b.base.encounterId == null ? "" : b.base.encounterId;
            if (x.length() != y.length()) return Integer.compare(x.length(), y.length());
            return x.compareTo(y);
        });
    }

    /** The same distance steps for the combined list; within a step, a stable key order. */
    static void sortItems(List<NearbyItem> items, double lat, double lon) {
        boolean located = NearbyData.validPosition(lat, lon);
        Collections.sort(items, (a, b) -> {
            if (located) {
                int c = Long.compare(step(NearbyData.distanceMeters(lat, lon, a.lat, a.lon)), step(NearbyData.distanceMeters(lat, lon, b.lat, b.lon)));
                if (c != 0) return c;
            }
            return a.key().compareTo(b.key());
        });
    }
    private static long step(double meters) { return Double.isFinite(meters) ? (long) Math.floor(meters / SORT_STEP_METERS) : Long.MAX_VALUE; }
}
