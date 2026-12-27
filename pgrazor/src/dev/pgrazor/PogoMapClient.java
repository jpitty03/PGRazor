package dev.pgrazor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Nearby enrichment from pogomap.fr (a ReactMap site), with the user's own pogomap.fr account. Skipped (no
 * request) while signed out.
 *
 * <p>Contract, from the site on 2026-12-23: {@code POST /auth/local/callback} with a JSON username and
 * password answers with a redirect that sets the {@code reactmap1} session cookie (to {@code /blocked/…}
 * when refused). {@code POST /graphql} with that cookie answers the {@code pokemon} query for a box, or
 * HTTP 511 once the session has ended. With no per-species filter and {@code onlyLinkGlobal} off, the
 * global filter applies to every Pokémon, and {@code iv: [-1, 100]} lets them all through (a higher floor,
 * as Shiny Sniper asks for, keeps only those at or above it); its other values are the server's defaults and
 * must be sent as they are. Each Pokémon has a string {@code id} (the game's
 * encounter ID), {@code lat}/{@code lon}, {@code pokemon_id}, {@code gender} (the game's values),
 * {@code expire_timestamp} in seconds with {@code expire_timestamp_verified}, and {@code cp}, {@code level},
 * {@code atk_iv}/{@code def_iv}/{@code sta_iv}.
 *
 * <p>CP and IVs were seen by another account, so they are shown as unverified. Sends only the map location.
 * The password is never stored; the session cookie is, encrypted.
 */
final class PogoMapClient implements NearbyProvider {
    static final String NAME = "PogoMap.fr";
    private static final String BASE = "https://www.pogomap.fr", COOKIE = "reactmap1=";
    private static final String USER_AGENT = "PGRazor-Nearby/1";
    private static final int CONNECT_TIMEOUT_MS = 10_000, READ_TIMEOUT_MS = 15_000;
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private static final String BODY = "{\"variables\":{\"minLat\":%.6f,\"maxLat\":%.6f,\"minLon\":%.6f,\"maxLon\":%.6f,\"filters\":{\"onlyLinkGlobal\":false,"
        + "\"onlyIvOr\":{\"all\":false,\"adv\":\"\",\"iv\":[%d,100],\"atk_iv\":[0,15],\"def_iv\":[0,15],\"sta_iv\":[0,15],\"level\":[1,55],\"cp\":[10,5000],"
        + "\"gender\":0,\"xxs\":false,\"xxl\":false,\"little\":[1,100],\"great\":[1,100],\"ultra\":[1,100]}}},"
        + "\"query\":\"query Pokemon($minLat: Float!, $minLon: Float!, $maxLat: Float!, $maxLon: Float!, $filters: JSON!) { pokemon(minLat: $minLat, minLon: $minLon, "
        + "maxLat: $maxLat, maxLon: $maxLon, filters: $filters) { id lat lon pokemon_id gender expire_timestamp expire_timestamp_verified cp level atk_iv def_iv sta_iv } }\"}";

    private final LiveFeedSession session;
    private final Object lock = new Object();
    private HttpURLConnection connection;
    private long epoch;
    /** The box's half side. A city centre holds thousands of Pokémon in 2 km, so it follows what comes back. */
    private double radius = 1;

    PogoMapClient(LiveFeedSession session) { this.session = session; }

    public String name() { return NAME; }
    public boolean networked() { return true; }
    public NearbyData.Capabilities capabilities() { return new NearbyData.Capabilities(true, false); }
    public boolean ready() { return session.signedIn(); }
    public String notReadyReason() { return "sign in under Feeds > PogoMap.fr"; }

    public void cancel() {
        HttpURLConnection current;
        synchronized (lock) { epoch++; current = connection; }
        if (current != null) { try { current.disconnect(); } catch (Exception ignored) {} }
    }

    void logout() { cancel(); session.clear(); }

    /** Signs in and stores the session cookie. Call off the main thread. */
    void login(String username, String password) throws Exception {
        HttpURLConnection http = null;
        try {
            http = open("/auth/local/callback", null);
            http.setRequestProperty("Origin", BASE);
            http.setRequestProperty("Referer", BASE + "/login");
            write(http, new JSONObject().put("username", username).put("password", password).put("showPassword", false).toString());
            int code = http.getResponseCode();
            if (code == 429) throw new Failure("Too many attempts. Wait a moment and try again.", 429, 0);
            if (code == 403 || code >= 500) throw new Failure("PogoMap.fr is unavailable (HTTP " + code + ")", code, 0);
            String cookie = null, location = http.getHeaderField("Location");
            for (Map.Entry<String, List<String>> header : http.getHeaderFields().entrySet())
                if ("Set-Cookie".equalsIgnoreCase(header.getKey())) for (String value : header.getValue())
                    if (value.startsWith(COOKIE)) cookie = value.split(";", 2)[0];
            if (cookie == null || (location != null && location.contains("/blocked"))) throw new Failure("Incorrect username or password.", 401, 0);
            session.save(cookie);
            synchronized (lock) { radius = 1; }
        } catch (SocketTimeoutException e) {
            throw new Failure("PogoMap.fr timed out", 0, 0);
        } catch (IOException e) {
            throw new Failure("Could not reach PogoMap.fr", 0, 0);
        } finally {
            if (http != null) { try { http.disconnect(); } catch (Exception ignored) {} }
        }
    }

    public NearbyData.ProviderSnapshot fetch(long generation, double lat, double lon, double radiusKm,
                                             List<NearbyData.NativeRow> natives, long nowUnixMs, long nowMonotonicMs) throws Exception {
        if (!NearbyData.validPosition(lat, lon)) throw new Failure("No location yet", 0, 0);
        long mine; double km;
        synchronized (lock) { mine = epoch; km = radius = Math.min(radius, radiusKm); }
        String cookie = session.token();
        if (cookie == null) throw new Failure("Signed out", 401, 0);
        NearbyData.ProviderSnapshot snap = parse(post(body(lat, lon, km), cookie, mine), generation, nowUnixMs, nowMonotonicMs, lat, lon, km);
        // A full answer halves the next box; a sparse one doubles it, up to what was asked.
        int count = snap.records.size();
        synchronized (lock) { if (mine == epoch) radius = count >= MAX_RECORDS ? Math.max(0.25, km / 2) : count < MAX_RECORDS / 8 ? km * 2 : km; }
        return snap;
    }

    /**
     * Shiny Sniper's read: the site's own records for every Pokémon of at least {@code minIv} percent (0: all
     * of them, unknown IVs included) in a box {min lat, max lat, min lon, max lon}. The site does the filtering.
     */
    JSONArray search(double[] box, int minIv) throws Failure {
        long mine;
        synchronized (lock) { mine = epoch; }
        String cookie = session.token();
        if (cookie == null) throw new Failure("Signed out", 401, 0);
        return list(post(body(box, minIv), cookie, mine));
    }

    static String body(double lat, double lon, double radiusKm) {
        double dLat = radiusKm / 111.0, dLon = Math.min(radiusKm / (111.0 * Math.max(Math.cos(Math.toRadians(lat)), 1e-6)), 45);
        return body(new double[]{Math.max(-90, lat - dLat), Math.min(90, lat + dLat), Math.max(-180, lon - dLon), Math.min(180, lon + dLon)}, 0);
    }

    static String body(double[] box, int minIv) {
        return String.format(Locale.ROOT, BODY, box[0], box[1], box[2], box[3], minIv > 0 ? Math.min(minIv, 100) : -1);
    }

    private static HttpURLConnection open(String path, String cookie) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(BASE + path).openConnection();
        http.setConnectTimeout(CONNECT_TIMEOUT_MS);
        http.setReadTimeout(READ_TIMEOUT_MS);
        http.setInstanceFollowRedirects(false);  // the sign-in answers with a redirect, and the cookie must not follow one
        http.setUseCaches(false);
        http.setRequestMethod("POST");
        http.setDoOutput(true);
        http.setRequestProperty("Content-Type", "application/json");
        http.setRequestProperty("Accept", "*/*");
        http.setRequestProperty("User-Agent", USER_AGENT);
        if (cookie != null) http.setRequestProperty("Cookie", cookie);
        return http;
    }

    private static void write(HttpURLConnection http, String body) throws IOException {
        try (OutputStream out = http.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
    }

    private String post(String body, String cookie, long mine) throws Failure {
        HttpURLConnection http = null;
        try {
            http = open("/graphql", cookie);
            synchronized (lock) { if (mine != epoch) throw new Failure("Cancelled", 0, 0); connection = http; }
            write(http, body);
            int code = http.getResponseCode();
            if (code == 511 || code == 401) {  // the session ended: back to signed out, as LivePokeMap does on a 401
                synchronized (lock) { if (mine == epoch) session.clear(); }
                throw new Failure("Signed out", 401, 0);
            }
            if (code == 429) throw new Failure("PogoMap.fr asked to slow down", 429, IflowNearbyClient.retryAfterMs(http.getHeaderField("Retry-After")));
            if (code != 200) throw new Failure("PogoMap.fr is unavailable (HTTP " + code + ")", code, 0);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = http.getInputStream()) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1; ) {
                    if (bytes.size() + n > MAX_RESPONSE_BYTES) throw new IOException("Response too large");
                    bytes.write(buffer, 0, n);
                }
            }
            synchronized (lock) { if (mine != epoch) throw new Failure("Cancelled", 0, 0); }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        } catch (SocketTimeoutException e) {
            throw new Failure("PogoMap.fr timed out", 0, 0);
        } catch (IOException e) {
            throw new Failure("Could not reach PogoMap.fr", 0, 0);
        } finally {
            if (http != null) { try { http.disconnect(); } catch (Exception ignored) {} }
            synchronized (lock) { if (connection == http) connection = null; }
        }
    }

    /** Parses one answer, keeping the nearest {@link #MAX_RECORDS}; records with a missing ID, species or position are skipped. */
    static NearbyData.ProviderSnapshot parse(String body, long generation, long nowUnixMs, long fetchedMs,
                                             double lat, double lon, double radiusKm) throws Failure {
        JSONArray list = list(body);
        List<NearbyData.ProviderRecord> out = new ArrayList<>();
        for (int i = 0; i < list.length(); i++) {
            NearbyData.ProviderRecord r = record(list.optJSONObject(i), fetchedMs);
            if (r != null) out.add(r);
        }
        if (out.size() > MAX_RECORDS) {
            Collections.sort(out, (a, b) -> Double.compare(NearbyData.distanceMeters(lat, lon, a.lat, a.lon), NearbyData.distanceMeters(lat, lon, b.lat, b.lon)));
            out = out.subList(0, MAX_RECORDS);
        }
        return new NearbyData.ProviderSnapshot(NAME, generation, fetchedMs, lat, lon, radiusKm, new NearbyData.Capabilities(true, false), out);
    }

    /** The {@code data.pokemon} array of an answer; anything else (an error answer) is a failure. */
    static JSONArray list(String body) throws Failure {
        JSONArray list = null;
        try {
            JSONObject data = new JSONObject(body).optJSONObject("data");
            if (data != null) list = data.optJSONArray("pokemon");
        } catch (JSONException | RuntimeException ignored) {}
        if (list == null) throw new Failure("PogoMap.fr sent an unexpected response", 0, 0);
        return list;
    }

    static NearbyData.ProviderRecord record(JSONObject p, long fetchedMs) {
        if (p == null) return null;
        Object id = p.opt("id");
        Integer species = integer(p.opt("pokemon_id"));
        double la = p.optDouble("lat"), lo = p.optDouble("lon");
        if (!(id instanceof String) || ((String) id).isEmpty() || ((String) id).length() > 64 || species == null || !NearbyData.validPosition(la, lo)) return null;
        Integer a = integer(p.opt("atk_iv")), d = integer(p.opt("def_iv")), s = integer(p.opt("sta_iv"));
        NearbyData.Details details = new NearbyData.Details(NearbyData.Source.PROVIDER, integer(p.opt("cp")), integer(p.opt("level")),
            a != null && d != null && s != null ? NearbyData.Ivs.of(a, d, s) : null, null, null);
        // An unverified timer is the site's guess: unknown here, so the Pokémon stays listed for as long as the site reports it.
        long expires = p.optBoolean("expire_timestamp_verified") ? Math.max(0, p.optLong("expire_timestamp")) * 1000 : 0;
        return new NearbyData.ProviderRecord(NAME, (String) id, (String) id, species, null, null, integer(p.opt("gender")), la, lo,
            NearbyData.Accuracy.EXACT, expires, fetchedMs, details.empty() ? null : details);
    }

    private static Integer integer(Object v) { return v instanceof Number ? ((Number) v).intValue() : null; }
}
