package dev.pgrazor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

// The offline harness substitutes only credential storage and the HTTP connection.
final class LiveFeedSession {
    private String value = "fixture";
    String token() { return value; }
    boolean signedIn() { return value != null; }
    void clear() { value = null; }
    void save(String token) { value = token; }
}

public final class LiveFeedClientTest {
    private static long now = 1000;
    private static int calls, status = 200;
    private static String reply;
    private static ByteArrayOutputStream body;
    private static final LiveFeedFilters FILTERS = new LiveFeedFilters();
    private static final LiveFeedClient client = new LiveFeedClient(new LiveFeedSession(), () -> now);

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void fakeHttps() {
        URL.setURLStreamHandlerFactory(protocol -> new URLStreamHandler() {
            protected HttpURLConnection openConnection(URL url) {
                check("https".equals(protocol), "HTTPS required");
                calls++;
                body = new ByteArrayOutputStream();
                return new HttpURLConnection(url) {
                    public void connect() {}
                    public void disconnect() {}
                    public boolean usingProxy() { return false; }
                    public int getResponseCode() { return status; }
                    public String getHeaderField(String key) { return "Retry-After".equals(key) ? "72" : null; }
                    public OutputStream getOutputStream() { return body; }
                    public InputStream getInputStream() {
                        return new ByteArrayInputStream(reply.getBytes(StandardCharsets.UTF_8));
                    }
                };
            }
        });
    }

    private static LiveFeedData.Snapshot poll(double expected, String tier) throws Exception {
        reply = new JSONObject().put("data", new JSONObject().put("span_tier", tier)
                .put("viewport_refresh_seconds", 17).put("pokemon", new org.json.JSONArray())).toString();
        int before = calls;
        double lat = 40 + calls * 0.01;
        LiveFeedData.Snapshot snap = client.fetch(lat, 3, 5, FILTERS);
        check(calls == before + 1, "one request per refresh");
        JSONObject sent = new JSONObject(body.toString("UTF-8"));
        check(Math.abs(sent.getDouble("max_lat") - lat - expected / 111) < 1e-9, "radius and current center");
        check(Math.abs(sent.getDouble("min_lon") - 3 + expected / (111 * Math.cos(Math.toRadians(lat)))) < 1e-9,
                "longitude scaled to current latitude");
        check(snap.requestedKm == 5 && snap.effectiveKm == expected, "effective radius " + expected);
        check(snap.radiusLabel().startsWith(expected == 4.9 ? "4.9 km" : (int) expected + " km"), "UI label");
        check(client.localWaitMs() == 17_000, "honor the provider interval");
        now += 17_000;
        return snap;
    }

    private static void expectFailure(int code, long delay, int requests) throws Exception {
        int before = calls;
        try {
            client.fetch(40, 3, 5, FILTERS);
            throw new AssertionError("expected failure " + code);
        } catch (LiveFeedClient.FeedException e) {
            check(e.status == code && e.retryAfterMs == delay && calls == before + requests, "retry gate " + code);
        }
    }

    public static void main(String[] args) throws Exception {
        fakeHttps();
        poll(5, "all"); // Empty does not imply a restriction.
        poll(5, null);
        check("unknown".equals(poll(5, "new-tier").spanTier), "ignore unknown tiers");
        check(poll(5, "size").restricted(), "size restriction");
        now--;
        expectFailure(0, 1, 0);
        now++;
        poll(4.9, "all");
        poll(4.9, "zero");
        poll(3, "perfect");
        poll(3, "all");

        // Explicit selections, global, perfect-IV boxes and Nearby do not learn or apply fallback.
        for (double km : new double[]{1, 3, LiveFeedClient.GLOBAL})
            check(client.fetch(40, 3, km, FILTERS).effectiveKm == km, "independent selection");
        LiveFeedFilters perfect = LiveFeedFilters.fromJson(FILTERS.toViewportJson().put("min_iv", 100));
        check(client.fetch(40, 3, 5, perfect).effectiveKm == 5, "perfect-IV filter");
        client.fetchBox(new double[]{35, 45, 2, 4}, 100);
        check(new JSONObject(body.toString("UTF-8")).getDouble("max_lat") == 45, "hundo box unchanged");
        client.fetch(40, 3, 5, 0);
        check(Math.abs(new JSONObject(body.toString("UTF-8")).getDouble("max_lat") - 40 - 5.0/111) < 1e-9, "Nearby");
        poll(3, "all");
        now += 30 * 60_000;
        poll(5, "size");
        poll(3, "all"); // A failed recheck returns to the last working radius directly.
        status = 429;
        expectFailure(429, 72_000, 1);
        int limitedCalls = calls;
        LiveFeedClient other = new LiveFeedClient(new LiveFeedSession(), () -> now);
        try {
            other.fetch(40, 3, 2, 0);
            throw new AssertionError("Nearby bypassed rate limit");
        } catch (LiveFeedClient.FeedException e) {
            check(e.status == 429 && e.retryAfterMs == 72000 && calls == limitedCalls, "shared cooldown across screens");
        }
        status = 200;
        expectFailure(0, 72_000, 0);
        now += 72_000;
        poll(3, "all");
        now += 30 * 60_000;
        poll(5, "all");
        poll(5, "perfect");
        poll(4.9, "all");
        client.logout();
        reply = "{\"token\":\"fixture\"}";
        client.login("local", "fixture");
        poll(5, "all");
        reply = "{\"span_tier\":\"size\",\"pokemon\":[{\"encounter_id\":\"123\",\"lat\":40,\"lon\":3},{}]}";
        LiveFeedData.Snapshot s = client.fetch(40, 3, 5, FILTERS);
        check(s.pokemonReceived == 2 && s.entries.size() == 1 && s.restricted(), "nonempty restricted response");
        LiveFeedFilters changed = LiveFeedFilters.fromJson(FILTERS.toViewportJson().put("min_iv", 80));
        int before = calls;
        try {
            client.fetch(40, 3, 5, changed);
            throw new AssertionError("changing filters bypassed refresh interval");
        } catch (LiveFeedClient.FeedException e) {
            check(calls == before && e.retryAfterMs == s.refreshSeconds * 1000L, "refresh deferred locally");
        }
        check(client.fetch(40, 3, 5, perfect).effectiveKm == 5, "local wait does not block perfect-IV search");
        now += s.refreshSeconds * 1000L;
        status = 503;
        expectFailure(503, 72_000, 1);
        expectFailure(0, 72_000, 0);
        now += 72_000;
        status = 200;
        reply = "{\"span_tier\":\"all\",\"pokemon\":[]}";
        check(client.fetch(40, 3, 5, changed).effectiveKm == 4.9, "error did not change the fallback");
        check(new JSONObject(body.toString("UTF-8")).getJSONObject("display_filters").getInt("min_iv") == 80,
                "new filters are applied to the reduced viewport");
        reply = "{\"data\":[]}";
        int first = calls;
        MoonaniFeed.fetch(now);
        MoonaniFeed.fetch(now + 1000);
        check(calls == first + 1, "changing filters reuses the same Moonani list");

        // New screens and the Sniper create separate clients. A refused request must cool down both.
        status = 429;
        int attempts = calls;
        for (int i = 0; i < 2; i++) {
            try {
                new PogoFeedClient(new LiveFeedSession()).postJson("/search", new JSONObject());
                throw new AssertionError("Expected PoGoCoordinates limit");
            } catch (PogoFeedClient.FeedException e) {
                check(e.status == 429 && e.retryAfterMs > 60_000 && calls == attempts + 1,
                    "one PoGoCoordinates request across clients");
            }
        }
        attempts = calls;
        for (int i = 0; i < 2; i++) {
            PogoMapClient map = new PogoMapClient(new LiveFeedSession());
            try {
                if (i == 0) map.search(PogoMapClient.box(48, 2, 1), 100);
                else map.fetch(1, 48, 2, 1, null, now, now);
                throw new AssertionError("Expected PogoMap.fr limit");
            } catch (NearbyProvider.Failure e) {
                check(e.status == 429 && e.retryAfterMs > 60_000 && calls == attempts + 1,
                    "PogoMap.fr Nearby and Sniper share the server cooldown");
            }
        }
    }
}
