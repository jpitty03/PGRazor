package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * Local, deterministic Nearby enrichment for development. Makes no network request.
 *
 * <p>It answers each request with one fixture record per native row that has no details of its own: the
 * same species, placed a few metres away, with IDs withheld (so only the position rules can match it) and
 * stats derived from a hash of the row's encounter ID. Fixed fixture records given to the constructor are
 * added too, positioned relative to the request centre, with lifetimes relative to the request time.
 * Enriched rows are labelled "Fixture"; the stats are not real.
 */
final class NearbyFixtureProvider implements NearbyProvider {
    /** A fixed record: offsets in metres from the request centre and a lifetime from the request time. */
    static final class Fixture {
        final int speciesId; final Integer form; final double northMeters, eastMeters; final long lifetimeMs;
        final String encounterId; final NearbyData.Details details;
        Fixture(int speciesId, Integer form, double northMeters, double eastMeters, long lifetimeMs, String encounterId, NearbyData.Details details) {
            this.speciesId = speciesId; this.form = form; this.northMeters = northMeters; this.eastMeters = eastMeters;
            this.lifetimeMs = lifetimeMs; this.encounterId = encounterId; this.details = details;
        }
    }

    static final String NAME = "Fixture";
    /** How far the derived record sits from its native row; inside the 12 m match radius. */
    static final double ECHO_OFFSET_METERS = 4.0;
    private final List<Fixture> fixed;
    private final boolean echo;

    NearbyFixtureProvider(boolean echoNativeRows, List<Fixture> fixed) {
        this.echo = echoNativeRows; this.fixed = fixed == null ? new ArrayList<>() : new ArrayList<>(fixed);
    }

    public String name() { return NAME; }
    public boolean networked() { return false; }
    public NearbyData.Capabilities capabilities() { return new NearbyData.Capabilities(false, false); }
    public void cancel() {}

    public NearbyData.ProviderSnapshot fetch(long generation, double lat, double lon, double radiusKm,
                                             List<NearbyData.NativeRow> natives, long nowUnixMs, long nowMonotonicMs) {
        List<NearbyData.ProviderRecord> out = new ArrayList<>();
        for (Fixture f : fixed) {
            if (out.size() >= MAX_RECORDS) break;
            double[] p = offset(lat, lon, f.northMeters, f.eastMeters);
            out.add(new NearbyData.ProviderRecord(NAME, "fixed-" + out.size(), f.encounterId, f.speciesId, f.form, null, p[0], p[1],
                NearbyData.Accuracy.EXACT, f.lifetimeMs > 0 ? nowUnixMs + f.lifetimeMs : 0, nowMonotonicMs, f.details));
        }
        if (echo && natives != null) {
            for (NearbyData.NativeRow row : natives) {
                if (out.size() >= MAX_RECORDS) break;
                if (row.own != null || row.encounterId == null) continue;
                long h = mix(Long.parseUnsignedLong(row.encounterId));
                int a = (int) (h & 15), d = (int) ((h >>> 4) & 15), s = (int) ((h >>> 8) & 15);
                int level = 1 + (int) ((h >>> 12) % 35);
                int cp = 10 + (int) ((h >>> 20) % 2500);
                double bearing = ((h >>> 32) % 360) * Math.PI / 180;
                double[] p = offset(row.lat, row.lon, Math.cos(bearing) * ECHO_OFFSET_METERS, Math.sin(bearing) * ECHO_OFFSET_METERS);
                out.add(new NearbyData.ProviderRecord(NAME, "echo-" + row.encounterId, null, row.speciesId, row.form, row.costume,
                    p[0], p[1], NearbyData.Accuracy.EXACT, row.expiresAtUnixMs, nowMonotonicMs,
                    new NearbyData.Details(NearbyData.Source.PROVIDER, cp, level, NearbyData.Ivs.of(a, d, s), null, null)));
            }
        }
        return new NearbyData.ProviderSnapshot(NAME, generation, nowMonotonicMs, lat, lon, radiusKm, capabilities(), out);
    }

    static double[] offset(double lat, double lon, double northMeters, double eastMeters) {
        double dLat = northMeters / 111320.0;
        double cos = Math.cos(Math.toRadians(lat));
        double dLon = cos < 1e-6 ? 0 : eastMeters / (111320.0 * cos);
        double nextLon = lon + dLon;
        if (nextLon > 180) nextLon -= 360; else if (nextLon < -180) nextLon += 360;
        return new double[]{Math.max(-90, Math.min(90, lat + dLat)), nextLon};
    }

    /** SplitMix64 finalizer: a fixed, well-spread hash. */
    static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
}
