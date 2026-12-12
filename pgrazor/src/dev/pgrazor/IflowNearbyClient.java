package dev.pgrazor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Nearby enrichment from iFlowGo's public spawn list ({@code /api/v1/nearby}, no sign-in).
 *
 * <p>Response contract, from a captured response (2026-12-02): a top-level {@code spawns} array, nearest
 * first, each with a string {@code id}, {@code lat}/{@code lon}, {@code pokemon_id}, {@code cp},
 * {@code level}, {@code attack_iv}/{@code defense_iv}/{@code stamina_iv}, {@code percent_iv},
 * {@code gender} (the game's values) and an ISO-8601 {@code expires_at} with an offset. There is no
 * form, costume or shiny. The {@code raids} layer (same response) lists, per gym: string {@code id},
 * {@code lat}/{@code lon}, {@code gym_name}, {@code raid_level}, {@code raid_battle_at} (hatch) and
 * {@code raid_end_at} (ISO-8601), and {@code raid_pokemon_id} (null for an egg or an unknown boss).
 *
 * <p>The {@code id} values are the provider's own (19-digit, nearly sequential), not the game's random
 * 64-bit encounter IDs, so they are kept as record IDs only and rows are matched by position. CP and IVs
 * were seen by another account, so they are shown as unverified. Sends only the map location and radius.
 */
final class IflowNearbyClient implements NearbyProvider {
    static final String NAME = "iFlowGo";
    private static final String ENDPOINT = "https://pokecoords.iflowgo.com/iflowgopokecoords/api/v1/nearby";
    private static final String USER_AGENT = "PGRazor-Nearby/1";
    private static final int CONNECT_TIMEOUT_MS = 10_000, READ_TIMEOUT_MS = 15_000;
    private static final int MAX_RESPONSE_BYTES = 1024 * 1024;
    /** The service's per-layer limit; the list is nearest first, so this covers everything the game loads. */
    static final int LIMIT = 100;
    /** An expiry further ahead than this is not believed (wrong offset or units) and is treated as unknown. */
    static final long MAX_EXPIRY_AHEAD_MS = 2 * 60 * 60 * 1000L;
    /** A raid can be announced about an hour before it hatches and lasts 45 minutes; later times are not believed. */
    static final long MAX_RAID_AHEAD_MS = 3 * 60 * 60 * 1000L;

    private final Object lock = new Object();
    private HttpURLConnection connection;
    private long epoch;

    public String name() { return NAME; }
    public boolean networked() { return true; }
    public NearbyData.Capabilities capabilities() { return new NearbyData.Capabilities(false, false); }

    public void cancel() {
        HttpURLConnection current;
        synchronized (lock) { epoch++; current = connection; }
        if (current != null) { try { current.disconnect(); } catch (Exception ignored) {} }
    }

    static String url(double lat, double lon, double radiusKm) {
        double radius = Math.max(0.1, Math.min(2.0, radiusKm));
        return String.format(Locale.ROOT, "%s?lat=%.6f&lon=%.6f&radius_km=%s&layers=spawns,raids&limit=%d",
            ENDPOINT, lat, lon, trim(radius), LIMIT);
    }
    private static String trim(double v) { return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.2f", v); }

    public NearbyData.ProviderSnapshot fetch(long generation, double lat, double lon, double radiusKm,
                                             List<NearbyData.NativeRow> natives, long nowUnixMs, long nowMonotonicMs) throws Exception {
        if (!NearbyData.validPosition(lat, lon)) throw new Failure("No location yet", 0, 0);
        long mine;
        synchronized (lock) { mine = epoch; }
        String body = get(url(lat, lon, radiusKm), mine);
        return parse(body, generation, nowUnixMs, nowMonotonicMs, lat, lon, Math.min(2.0, radiusKm));
    }

    private String get(String address, long mine) throws Failure {
        HttpURLConnection http;
        try { http = (HttpURLConnection) new URL(address).openConnection(); }
        catch (IOException e) { throw new Failure("Could not reach iFlowGo", 0, 0); }
        synchronized (lock) { if (mine != epoch) throw new Failure("Cancelled", 0, 0); connection = http; }
        try {
            http.setConnectTimeout(CONNECT_TIMEOUT_MS);
            http.setReadTimeout(READ_TIMEOUT_MS);
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setRequestProperty("Accept", "application/json");
            http.setRequestProperty("User-Agent", USER_AGENT);
            int code = http.getResponseCode();
            if (code == 429) throw new Failure("iFlowGo asked to slow down", 429, retryAfterMs(http.getHeaderField("Retry-After")));
            if (code == 401 || code == 403) throw new Failure("iFlowGo refused the request (HTTP " + code + ")", code, 0);
            if (code != 200) throw new Failure("iFlowGo is unavailable (HTTP " + code + ")", code, 0);
            byte[] bytes;
            try (InputStream in = http.getInputStream()) { bytes = readBounded(in); }
            synchronized (lock) { if (mine != epoch) throw new Failure("Cancelled", 0, 0); }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (SocketTimeoutException e) {
            throw new Failure("iFlowGo timed out", 0, 0);
        } catch (IOException e) {
            throw new Failure("Could not reach iFlowGo", 0, 0);
        } finally {
            try { http.disconnect(); } catch (Exception ignored) {}
            synchronized (lock) { if (connection == http) connection = null; }
        }
    }

    /** Seconds form only, capped at an hour; anything else means "unspecified" (0). */
    static long retryAfterMs(String header) {
        if (header == null) return 0;
        try {
            long seconds = Long.parseLong(header.trim());
            return seconds > 0 ? Math.min(seconds, 3600) * 1000L : 0;
        } catch (NumberFormatException e) { return 0; }
    }

    private static byte[] readBounded(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) != -1; ) {
            if (out.size() + n > MAX_RESPONSE_BYTES) throw new IOException("Response too large");
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    /**
     * Parses one response. The envelope must hold a {@code spawns} array; records with a missing or
     * mistyped species, position or ID are skipped, and stats are kept only as whole valid groups.
     */
    static NearbyData.ProviderSnapshot parse(String body, long generation, long nowUnixMs, long fetchedMs,
                                             double lat, double lon, double radiusKm) throws Failure {
        JSONArray spawns;
        try { spawns = new JSONObject(body).optJSONArray("spawns"); }
        catch (JSONException | RuntimeException e) { throw new Failure("iFlowGo sent an unexpected response", 0, 0); }
        if (spawns == null) throw new Failure("iFlowGo sent an unexpected response", 0, 0);
        List<NearbyData.ProviderRecord> out = new ArrayList<>();
        for (int i = 0; i < spawns.length() && out.size() < MAX_RECORDS; i++) {
            NearbyData.ProviderRecord r = record(spawns.optJSONObject(i), nowUnixMs, fetchedMs);
            if (r != null) out.add(r);
        }
        List<NearbyItem.Fort> forts = new ArrayList<>();
        JSONArray raids = null;
        try { raids = new JSONObject(body).optJSONArray("raids"); } catch (JSONException | RuntimeException ignored) {}
        if (raids != null) for (int i = 0; i < raids.length() && forts.size() < MAX_RECORDS; i++) {
            NearbyItem.Fort f = raid(raids.optJSONObject(i), nowUnixMs);
            if (f != null) forts.add(f);
        }
        return new NearbyData.ProviderSnapshot(NAME, generation, fetchedMs, lat, lon, radiusKm, new NearbyData.Capabilities(false, false), out, forts);
    }

    /** One raid, as a gym carrying it; null when malformed, over, or with implausible times. */
    static NearbyItem.Fort raid(JSONObject r, long nowUnixMs) {
        if (r == null) return null;
        Double la = number(r.opt("lat")), lo = number(r.opt("lon"));
        Integer level = integer(r.opt("raid_level"));
        if (la == null || lo == null || !NearbyData.validPosition(la, lo) || level == null || level < 1 || level > 20) return null;
        long start = time(r.opt("raid_battle_at")), end = time(r.opt("raid_end_at"));
        if (end <= nowUnixMs || end > nowUnixMs + MAX_RAID_AHEAD_MS || (start > 0 && start >= end)) return null;
        NearbyItem.Fort f = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, la, lo, NAME);
        Object id = r.opt("id");
        if (id instanceof String && ((String) id).length() <= 64) f.id = (String) id;
        Object name = r.opt("gym_name");
        if (name instanceof String) f.name = ((String) name).length() > 80 ? ((String) name).substring(0, 80) : (String) name;
        f.raidTier = Integer.toString(level);
        f.raidStart = start; f.raidEnd = end;
        Integer boss = integer(r.opt("raid_pokemon_id"));
        f.raidBoss = boss != null && boss >= 1 && boss <= NearbyData.MAX_SPECIES ? boss : 0;
        f.raidEggFlag = f.raidBoss == 0;
        return f;
    }

    private static long time(Object value) {
        if (!(value instanceof String)) return 0;
        try { return OffsetDateTime.parse((String) value).toInstant().toEpochMilli(); }
        catch (DateTimeParseException | ArithmeticException e) { return 0; }
    }

    static NearbyData.ProviderRecord record(JSONObject s, long nowUnixMs, long fetchedMs) {
        if (s == null) return null;
        Object id = s.opt("id");
        Integer species = integer(s.opt("pokemon_id"));
        Double la = number(s.opt("lat")), lo = number(s.opt("lon"));
        if (!(id instanceof String) || ((String) id).isEmpty() || ((String) id).length() > 64 || species == null || la == null || lo == null) return null;
        Integer cp = integer(s.opt("cp")), level = integer(s.opt("level"));
        Integer a = integer(s.opt("attack_iv")), d = integer(s.opt("defense_iv")), st = integer(s.opt("stamina_iv"));
        NearbyData.Ivs ivs = a != null && d != null && st != null ? NearbyData.Ivs.of(a, d, st) : null;
        Double percent = ivs == null ? number(s.opt("percent_iv")) : null;
        NearbyData.Details details = new NearbyData.Details(NearbyData.Source.PROVIDER, cp, level, ivs, null, percent);
        return new NearbyData.ProviderRecord(NAME, (String) id, null, species, null, null, integer(s.opt("gender")),
            la, lo, NearbyData.Accuracy.EXACT, expiry(s.opt("expires_at"), nowUnixMs), fetchedMs, details.empty() ? null : details);
    }

    /** Epoch ms from an ISO-8601 time with an offset; 0 (unknown) when absent, unparseable or implausibly far ahead. */
    static long expiry(Object value, long nowUnixMs) {
        if (!(value instanceof String)) return 0;
        long ms;
        try { ms = OffsetDateTime.parse((String) value).toInstant().toEpochMilli(); }
        catch (DateTimeParseException | ArithmeticException e) { return 0; }
        return ms > nowUnixMs + MAX_EXPIRY_AHEAD_MS ? 0 : Math.max(1, ms);
    }

    private static Integer integer(Object v) {
        if (!(v instanceof Number)) return null;
        double d = ((Number) v).doubleValue();
        return d == Math.rint(d) && Math.abs(d) <= Integer.MAX_VALUE ? (int) d : null;
    }
    private static Double number(Object v) {
        if (!(v instanceof Number)) return null;
        double d = ((Number) v).doubleValue();
        return Double.isFinite(d) ? d : null;
    }
}
