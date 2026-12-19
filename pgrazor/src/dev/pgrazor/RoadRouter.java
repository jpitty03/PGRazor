package dev.pgrazor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Pure-Java OSRM road router: tries FOSSGIS foot, bike, and car graphs then OSRM demo,
 * with bounded /nearest snapping, per-backend 429/5xx cooldowns, LRU caching, single-split
 * bisection, and point decimation capped at {@link MotionEngine#MAX_ROUTE_STOPS}.
 */
public final class RoadRouter {
    static final String FOSSGIS_BASE = "https://routing.openstreetmap.de";
    static final String DEMO_BASE = "https://router.project-osrm.org";
    static final String[] PROFILES = {"foot", "bike", "driving"};
    static final String[] SINGLE_GRAPH_PROFILES = {"driving"};

    static final int ATTEMPT_TIMEOUT_MS = 2500;
    static final long TOTAL_BUDGET_MS = 12_000L;
    static final long MIN_REQUEST_GAP_MS = 1000L;
    static final double MAX_ROUTE_METERS = 50_000.0;
    static final double MAX_SNAP_METERS = 500.0;
    static final double MAX_DETOUR_FACTOR = 4.0;
    static final double MAX_DETOUR_SLACK_METERS = 1000.0;
    static final double BISECTION_MIN_METERS = 2500.0;
    static final double BISECTION_MAX_METERS = 25_000.0;
    static final int BISECTION_MAX_DEPTH = 1;
    static final int BISECTION_MAX_REQUESTS = 4;
    static final int CACHE_MAX = 64;
    static final long CACHE_TTL_MS = 3_600_000L;
    static final long COOLDOWN_RATE_LIMIT_MS = 60_000L;
    static final long COOLDOWN_SERVER_ERROR_MS = 30_000L;
    static final long COOLDOWN_MAX_MS = 300_000L;
    static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final double EARTH_RADIUS_METERS = 6371008.8;
    private static final String USER_AGENT = "PGRazor-RoadRouter/1.0 (+https://github.com/jpitty03/PGRazor)";

    /** Injectable HTTP seam so router policy tests run without network access. */
    public interface Transport {
        Response get(String url) throws IOException;
    }

    /** Clock seam in milliseconds. */
    public interface Clock {
        long nowMs();
    }

    /** Listener notified on completion of an async route lookup. */
    public interface Callback {
        void onComplete(Result result);
    }

    /** Cancel probe checked between ladder steps and during bisection. */
    public interface CancelProbe {
        boolean isCancelled();
    }

    /** Pacing sleep seam so tests can verify request spacing without real wall-clock waits. */
    interface Sleeper {
        boolean sleep(long ms, CancelProbe cancelled);
    }

    public static final class Response {
        public final int code;
        public final String retryAfter;
        public final String body;

        public Response(int code, String body) { this(code, null, body); }
        public Response(int code, String retryAfter, String body) {
            this.code = code; this.retryAfter = retryAfter; this.body = body;
        }
    }

    public static final class Result {
        public final double[][] waypoints;
        public final boolean viaRoads;
        public final String failureReason;

        Result(double[][] waypoints, boolean viaRoads, String failureReason) {
            this.waypoints = waypoints; this.viaRoads = viaRoads; this.failureReason = failureReason;
        }

        static Result road(double[][] waypoints) { return new Result(waypoints, true, null); }
        static Result straightFallback(double toLat, double toLon, String reason) {
            return new Result(new double[][]{{toLat, toLon}}, false, reason);
        }
    }

    static final class Backend {
        final String id;
        final boolean singleGraph;
        private final boolean fossgis;

        Backend(String id, boolean singleGraph, boolean fossgis) {
            this.id = id; this.singleGraph = singleGraph; this.fossgis = fossgis;
        }

        String baseUrl(String profile) {
            if (!fossgis) return id;
            String graph = "bike".equals(profile) ? "bike" : "driving".equals(profile) ? "car" : "foot";
            return id + "/routed-" + graph;
        }
    }

    private static final Backend[] DEFAULT_BACKENDS = {
        new Backend(FOSSGIS_BASE, false, true),
        new Backend(DEMO_BASE, true, false),
    };

    private static final class CachedRoute {
        final double[][] waypoints;
        final long storedAt;
        CachedRoute(double[][] waypoints, long storedAt) { this.waypoints = waypoints; this.storedAt = storedAt; }
    }

    private static final class RouteFailure extends IOException {
        final String reason;
        final boolean noSegment;

        RouteFailure(String reason, boolean noSegment) {
            super(reason);
            this.reason = reason; this.noSegment = noSegment;
        }
    }

    private static final RoadRouter SHARED = new RoadRouter();

    private final Transport transport;
    private final Clock clock;
    private final Sleeper sleeper;
    private final Backend[] backends;
    private final Map<String, Long> cooldownUntil = new HashMap<>();
    private final Map<String, Long> lastRequestAt = new HashMap<>();
    private final Map<String, CachedRoute> cache = new LinkedHashMap<String, CachedRoute>(CACHE_MAX, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, CachedRoute> eldest) { return size() > CACHE_MAX; }
    };
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "PGRazor-RoadRouter");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService disconnectPool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "PGRazor-RoadDisconnect");
        t.setDaemon(true);
        return t;
    });
    private final AtomicLong asyncSeq = new AtomicLong();
    private final AtomicReference<HttpURLConnection> activeConnection = new AtomicReference<>();

    public RoadRouter() {
        this.clock = System::currentTimeMillis;
        this.sleeper = RoadRouter::sleepCancellable;
        this.backends = DEFAULT_BACKENDS;
        this.transport = url -> fetchHttp(url, activeConnection);
    }

    RoadRouter(Transport transport, Clock clock, Sleeper sleeper) {
        this(transport, clock, DEFAULT_BACKENDS, sleeper);
    }

    RoadRouter(Transport transport, Clock clock, Backend[] backends, Sleeper sleeper) {
        this.transport = transport;
        this.clock = clock;
        this.backends = backends;
        this.sleeper = sleeper;
    }

    public static RoadRouter shared() { return SHARED; }

    long pendingSeq() { return asyncSeq.get(); }

    /** Supersedes any previous in-flight HTTP call and returns the new sequence token. */
    public long cancelPending() {
        long next = asyncSeq.incrementAndGet();
        disconnectActive();
        return next;
    }

    /** Resolve a walking route from {@code (fromLat, fromLon)} to {@code (toLat, toLon)} in the background. */
    public void resolveAsync(double fromLat, double fromLon, double toLat, double toLon,
                             CancelProbe externalCancel, Callback callback) {
        final long mySeq = cancelPending();
        executor.execute(() -> {
            CancelProbe cancelled = () -> asyncSeq.get() != mySeq || (externalCancel != null && externalCancel.isCancelled());
            Result result;
            if (cancelled.isCancelled()) return;
            try {
                result = resolve(fromLat, fromLon, toLat, toLon, cancelled);
            } catch (RuntimeException error) {
                result = Result.straightFallback(toLat, toLon, "routing error");
            }
            if (!cancelled.isCancelled()) callback.onComplete(result);
        });
    }

    /** Blocking OSRM route resolution with straight-line fallback and waypoint capping. */
    public Result resolve(double fromLat, double fromLon, double toLat, double toLon) {
        return resolve(fromLat, fromLon, toLat, toLon, null);
    }

    Result resolve(double fromLat, double fromLon, double toLat, double toLon, CancelProbe cancelled) {
        if (!validCoord(fromLat, fromLon) || !validCoord(toLat, toLon)) {
            throw new IllegalArgumentException("Invalid route coordinates");
        }
        double directMeters = haversineMeters(fromLat, fromLon, toLat, toLon);
        if (directMeters < 2.0) {
            return Result.road(new double[][]{{toLat, toLon}});
        }
        if (directMeters > MAX_ROUTE_METERS) {
            return Result.straightFallback(toLat, toLon, "too far");
        }
        String key = cacheKey(fromLat, fromLon, toLat, toLon);
        long now = clock.nowMs();
        synchronized (cache) {
            CachedRoute cached = cache.get(key);
            if (cached != null && now - cached.storedAt < CACHE_TTL_MS) {
                return Result.road(copyWithDestination(cached.waypoints, toLat, toLon));
            }
        }
        long deadline = now + TOTAL_BUDGET_MS;
        List<double[]> points = null;
        RouteFailure failure = null;
        try {
            points = runLadder(fromLat, fromLon, toLat, toLon, deadline, cancelled);
        } catch (RouteFailure e) {
            failure = e;
        }
        if (acceptsRoad(points, fromLat, fromLon, toLat, toLon, directMeters)) {
            double[][] capped = prepareWaypoints(points, toLat, toLon);
            synchronized (cache) { cache.put(key, new CachedRoute(capped, clock.nowMs())); }
            return Result.road(capped);
        }
        if (points != null && failure == null) failure = new RouteFailure("no road route", false);
        boolean cancelledBefore = isCancelled(cancelled) || (failure != null && "cancelled".equals(failure.reason));
        if (!cancelledBefore) {
            synchronized (cache) {
                CachedRoute stale = cache.get(key);
                if (stale != null) return Result.road(copyWithDestination(stale.waypoints, toLat, toLon));
            }
        }
        if (!cancelledBefore
                && clock.nowMs() < deadline
                && directMeters > BISECTION_MIN_METERS && directMeters <= BISECTION_MAX_METERS) {
            List<double[]> bisected = bisect(fromLat, fromLon, toLat, toLon, 0, deadline,
                new int[]{BISECTION_MAX_REQUESTS}, cancelled);
            if (acceptsRoad(bisected, fromLat, fromLon, toLat, toLon, directMeters)) {
                double[][] capped = prepareWaypoints(bisected, toLat, toLon);
                synchronized (cache) { cache.put(key, new CachedRoute(capped, clock.nowMs())); }
                return Result.road(capped);
            }
            if (bisected != null && failure == null) failure = new RouteFailure("no road route", false);
        }
        return Result.straightFallback(toLat, toLon, failure != null ? failure.reason : "network unavailable");
    }

    private List<double[]> runLadder(double fromLat, double fromLon, double toLat, double toLon,
                                     long deadline, CancelProbe cancelled) throws RouteFailure {
        double directMeters = haversineMeters(fromLat, fromLon, toLat, toLon);
        double aLat = fromLat, aLon = fromLon, bLat = toLat, bLon = toLon;
        boolean snapped = false;
        RouteFailure last = null;

        for (int b = 0; b < backends.length; b++) {
            Backend backend = backends[b];
            String[] profiles = backend.singleGraph ? SINGLE_GRAPH_PROFILES : PROFILES;
            for (int p = 0; p < profiles.length; p++) {
                String profile = profiles[p];
                if (isCancelled(cancelled) || clock.nowMs() >= deadline) {
                    throw last != null ? last : new RouteFailure("timed out", false);
                }
                String base = backend.baseUrl(profile);
                if (isCoolingDown(base)) continue;

                try {
                    List<double[]> candidate = requestRoute(base, profile, aLat, aLon, bLat, bLon, deadline, cancelled);
                    if (acceptsRoad(candidate, fromLat, fromLon, toLat, toLon, directMeters)) return candidate;
                    throw new RouteFailure("no road route", false);
                } catch (RouteFailure err) {
                    last = err;
                    if (isCancelled(cancelled)) throw err;
                    if (!snapped && err.noSegment) {
                        snapped = true;
                        double[] snapA = snapNearest(base, profile, aLat, aLon, deadline, cancelled);
                        if (isCancelled(cancelled)) throw last;
                        double[] snapB = snapNearest(base, profile, bLat, bLon, deadline, cancelled);
                        if (isCancelled(cancelled)) throw last;
                        boolean moved = Math.abs(snapA[0] - aLat) > 1e-7 || Math.abs(snapA[1] - aLon) > 1e-7
                            || Math.abs(snapB[0] - bLat) > 1e-7 || Math.abs(snapB[1] - bLon) > 1e-7;
                        aLat = snapA[0]; aLon = snapA[1];
                        bLat = snapB[0]; bLon = snapB[1];
                        if (moved) {
                            try {
                                List<double[]> retried = requestRoute(base, profile, aLat, aLon, bLat, bLon, deadline, cancelled);
                                if (acceptsRoad(retried, fromLat, fromLon, toLat, toLon, directMeters)) return retried;
                                throw new RouteFailure("no road route", false);
                            } catch (RouteFailure retryErr) {
                                last = retryErr;
                                if (isCancelled(cancelled)) throw retryErr;
                            }
                        }
                    }
                    if (backend.singleGraph) break;
                }
            }
        }
        throw last != null ? last : new RouteFailure("routing busy", false);
    }

    private List<double[]> bisect(double aLat, double aLon, double bLat, double bLon,
                                  int depth, long deadline, int[] reqBudget, CancelProbe cancelled) {
        if (isCancelled(cancelled) || clock.nowMs() >= deadline || reqBudget[0] <= 0) {
            return null;
        }
        if (depth > 0) {
            for (Backend backend : backends) {
                if (isCancelled(cancelled) || clock.nowMs() >= deadline || reqBudget[0] <= 0) return null;
                String profile = backend.singleGraph ? SINGLE_GRAPH_PROFILES[0] : "foot";
                String base = backend.baseUrl(profile);
                if (isCoolingDown(base)) continue;
                reqBudget[0]--;
                try {
                    return requestRoute(base, profile, aLat, aLon, bLat, bLon, deadline, cancelled);
                } catch (RouteFailure err) {
                    if (isCancelled(cancelled)) return null;
                }
            }
        }
        if (depth >= BISECTION_MAX_DEPTH) {
            return null;
        }
        double midLat = 0.5 * (aLat + bLat), midLon = midpointLon(aLat, aLon, bLat, bLon);
        List<double[]> left = bisect(aLat, aLon, midLat, midLon, depth + 1, deadline, reqBudget, cancelled);
        if (left == null || left.isEmpty()) return null;
        List<double[]> right = bisect(midLat, midLon, bLat, bLon, depth + 1, deadline, reqBudget, cancelled);
        if (right == null || right.isEmpty()) return null;
        List<double[]> combined = new ArrayList<>(left.size() + right.size());
        combined.addAll(left);
        for (int i = 1; i < right.size(); i++) combined.add(right.get(i));
        return combined;
    }

    private double[] snapNearest(String baseUrl, String profile, double lat, double lon,
                                 long deadline, CancelProbe cancelled) {
        if (isCoolingDown(baseUrl) || isCancelled(cancelled) || clock.nowMs() >= deadline) return new double[]{lat, lon};
        try {
            String url = String.format(Locale.US, "%s/nearest/v1/%s/%.6f,%.6f", baseUrl, profile, lon, lat);
            Response res = paceAndFetch(baseUrl, url, deadline, cancelled);
            if (res == null || recordHttpFailure(baseUrl, res) != null || res.body == null) return new double[]{lat, lon};
            JSONObject root = new JSONObject(res.body);
            if (!"Ok".equals(root.optString("code"))) return new double[]{lat, lon};
            JSONArray wps = root.optJSONArray("waypoints");
            if (wps == null || wps.length() == 0) return new double[]{lat, lon};
            JSONArray loc = wps.getJSONObject(0).optJSONArray("location");
            if (loc == null || loc.length() < 2) return new double[]{lat, lon};
            double sLon = loc.getDouble(0), sLat = loc.getDouble(1);
            if (!validCoord(sLat, sLon)) return new double[]{lat, lon};
            double snapDist = wps.getJSONObject(0).optDouble("distance", haversineMeters(lat, lon, sLat, sLon));
            if (!Double.isFinite(snapDist) || snapDist < 0 || snapDist > MAX_SNAP_METERS
                    || haversineMeters(lat, lon, sLat, sLon) > MAX_SNAP_METERS) {
                return new double[]{lat, lon};
            }
            return new double[]{sLat, sLon};
        } catch (IOException | JSONException ignored) {
            return new double[]{lat, lon};
        }
    }

    private RouteFailure recordHttpFailure(String baseUrl, Response res) {
        if (res.code == 429) {
            long retryMs = parseRetryAfterMs(res.retryAfter);
            recordCooldown(baseUrl, retryMs > 0 ? retryMs : COOLDOWN_RATE_LIMIT_MS);
            return new RouteFailure("rate limited", false);
        }
        if (res.code >= 500) {
            recordCooldown(baseUrl, COOLDOWN_SERVER_ERROR_MS);
            return new RouteFailure("server error (" + res.code + ")", false);
        }
        if (res.code == 400 && res.body != null) {
            try {
                String code = new JSONObject(res.body).optString("code", "");
                if ("NoSegment".equals(code)) return new RouteFailure("no road route", true);
                if ("NoRoute".equals(code)) return new RouteFailure("no road route", false);
            } catch (JSONException ignored) {}
        }
        if (res.code < 200 || res.code >= 300 || res.body == null) {
            return new RouteFailure("server error (" + res.code + ")", false);
        }
        return null;
    }

    private List<double[]> requestRoute(String baseUrl, String profile,
                                        double aLat, double aLon, double bLat, double bLon,
                                        long deadline, CancelProbe cancelled) throws RouteFailure {
        String url = String.format(Locale.US,
            "%s/route/v1/%s/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson",
            baseUrl, profile, aLon, aLat, bLon, bLat);
        Response res;
        try {
            res = paceAndFetch(baseUrl, url, deadline, cancelled);
        } catch (RouteFailure rf) {
            throw rf;
        } catch (SocketTimeoutException timeout) {
            throw new RouteFailure("timed out", false);
        } catch (IOException io) {
            throw new RouteFailure("network unavailable", false);
        }
        if (res == null) throw new RouteFailure("network unavailable", false);
        RouteFailure httpErr = recordHttpFailure(baseUrl, res);
        if (httpErr != null) throw httpErr;
        try {
            JSONObject root = new JSONObject(res.body);
            String code = root.optString("code", "");
            if (!"Ok".equals(code)) {
                boolean noSeg = "NoSegment".equals(code);
                throw new RouteFailure("no road route", noSeg);
            }
            JSONArray wps = root.optJSONArray("waypoints");
            if (wps != null) {
                for (int i = 0; i < wps.length(); i++) {
                    JSONObject wp = wps.optJSONObject(i);
                    if (wp == null || !wp.has("distance")) continue;
                    double snapDist = wp.optDouble("distance", Double.NaN);
                    if (!Double.isFinite(snapDist) || snapDist < 0 || snapDist > MAX_SNAP_METERS) {
                        throw new RouteFailure("no road route", false);
                    }
                }
            }
            JSONArray routes = root.optJSONArray("routes");
            if (routes == null || routes.length() == 0) throw new RouteFailure("no road route", false);
            JSONObject routeObj = routes.getJSONObject(0);
            JSONArray coords = routeObj.getJSONObject("geometry").getJSONArray("coordinates");
            List<double[]> parsed = new ArrayList<>(coords.length());
            for (int i = 0; i < coords.length(); i++) {
                JSONArray pair = coords.optJSONArray(i);
                if (pair == null || pair.length() < 2) continue;
                double lon = pair.optDouble(0, Double.NaN), lat = pair.optDouble(1, Double.NaN);
                if (validCoord(lat, lon)) parsed.add(new double[]{lat, lon});
            }
            if (parsed.isEmpty()) throw new RouteFailure("no road route", false);
            double[] first = parsed.get(0), last = parsed.get(parsed.size() - 1);
            if (haversineMeters(aLat, aLon, first[0], first[1]) > MAX_SNAP_METERS
                    || haversineMeters(bLat, bLon, last[0], last[1]) > MAX_SNAP_METERS) {
                throw new RouteFailure("no road route", false);
            }
            double maxAllowed = maxAllowedRouteMeters(haversineMeters(aLat, aLon, bLat, bLon));
            double reportedDist = routeObj.optDouble("distance", -1.0);
            if ((Double.isFinite(reportedDist) && reportedDist > maxAllowed) || polylineMeters(parsed) > maxAllowed) {
                throw new RouteFailure("no road route", false);
            }
            return parsed;
        } catch (JSONException malformed) {
            throw new RouteFailure("server returned invalid route", false);
        }
    }

    /** Ensure valid coords, collapse duplicates, append exact destination, and cap at MotionEngine.MAX_ROUTE_STOPS. */
    static double[][] prepareWaypoints(List<double[]> raw, double toLat, double toLon) {
        List<double[]> clean = new ArrayList<>(raw.size() + 1);
        for (double[] p : raw) {
            if (p == null || p.length < 2 || !validCoord(p[0], p[1])) continue;
            if (clean.isEmpty() || haversineMeters(clean.get(clean.size() - 1)[0], clean.get(clean.size() - 1)[1], p[0], p[1]) >= 0.5) {
                clean.add(new double[]{p[0], p[1]});
            }
        }
        if (clean.isEmpty() || haversineMeters(clean.get(clean.size() - 1)[0], clean.get(clean.size() - 1)[1], toLat, toLon) >= 1.5) {
            clean.add(new double[]{toLat, toLon});
        } else {
            clean.set(clean.size() - 1, new double[]{toLat, toLon});
        }
        if (clean.size() <= MotionEngine.MAX_ROUTE_STOPS) {
            return clean.toArray(new double[0][]);
        }
        return simplifyToCap(clean, MotionEngine.MAX_ROUTE_STOPS);
    }

    private static double[][] simplifyToCap(List<double[]> pts, int cap) {
        List<double[]> simplified = pts;
        double epsilon = 1e-5; // ~1.1 m near equator
        for (int round = 0; round < 12 && simplified.size() > cap; round++) {
            simplified = douglasPeucker(simplified, epsilon);
            epsilon *= 2.0;
        }
        if (simplified.size() <= cap) return simplified.toArray(new double[0][]);
        double[][] out = new double[cap][2];
        int last = simplified.size() - 1;
        for (int i = 0; i < cap - 1; i++) {
            int idx = (int) Math.round((double) i * last / (cap - 1));
            out[i] = simplified.get(idx);
        }
        out[cap - 1] = simplified.get(last);
        return out;
    }

    private static List<double[]> douglasPeucker(List<double[]> pts, double epsilon) {
        int n = pts.size();
        if (n <= 2) return pts;
        boolean[] keep = new boolean[n];
        keep[0] = true;
        keep[n - 1] = true;
        dpRange(pts, 0, n - 1, epsilon, keep);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) if (keep[i]) out.add(pts.get(i));
        return out;
    }

    private static void dpRange(List<double[]> pts, int start, int end, double epsilon, boolean[] keep) {
        if (end - start <= 1) return;
        double maxDist = 0;
        int best = -1;
        double[] a = pts.get(start), b = pts.get(end);
        for (int i = start + 1; i < end; i++) {
            double d = perpDegDistance(pts.get(i), a, b);
            if (d > maxDist) { maxDist = d; best = i; }
        }
        if (best >= 0 && maxDist > epsilon) {
            keep[best] = true;
            dpRange(pts, start, best, epsilon, keep);
            dpRange(pts, best, end, epsilon, keep);
        }
    }

    private static double perpDegDistance(double[] p, double[] a, double[] b) {
        double dx = wrapLonDelta(b[1] - a[1]), dy = b[0] - a[0];
        double px = wrapLonDelta(p[1] - a[1]), py = p[0] - a[0];
        double lenSq = dx * dx + dy * dy;
        if (lenSq < 1e-18) return Math.hypot(px, py);
        double t = Math.max(0.0, Math.min(1.0, (px * dx + py * dy) / lenSq));
        return Math.hypot(px - t * dx, py - t * dy);
    }

    private static double[][] copyWithDestination(double[][] cached, double toLat, double toLon) {
        double[][] copy = new double[cached.length][2];
        for (int i = 0; i < cached.length; i++) copy[i] = new double[]{cached[i][0], cached[i][1]};
        if (copy.length > 0) copy[copy.length - 1] = new double[]{toLat, toLon};
        return copy;
    }

    private boolean isCoolingDown(String baseUrl) {
        long now = clock.nowMs();
        synchronized (cooldownUntil) {
            Long until = cooldownUntil.get(baseUrl);
            if (until == null) return false;
            if (now >= until) { cooldownUntil.remove(baseUrl); return false; }
            return true;
        }
    }

    private void recordCooldown(String baseUrl, long durationMs) {
        long clamped = Math.max(1000L, Math.min(COOLDOWN_MAX_MS, durationMs));
        synchronized (cooldownUntil) { cooldownUntil.put(baseUrl, clock.nowMs() + clamped); }
    }

    private static long parseRetryAfterMs(String header) {
        if (header == null) return -1;
        try {
            long sec = Long.parseLong(header.trim());
            return sec <= 0 ? 1000L : Math.min(COOLDOWN_MAX_MS, sec * 1000L);
        } catch (NumberFormatException ignored) { return -1; }
    }

    private Response paceAndFetch(String baseUrl, String url, long deadline, CancelProbe cancelled) throws IOException {
        String host = hostKey(baseUrl);
        while (true) {
            if (isCancelled(cancelled)) throw new RouteFailure("cancelled", false);
            long now = clock.nowMs();
            long waitMs;
            synchronized (lastRequestAt) {
                Long prev = lastRequestAt.get(host);
                waitMs = prev == null ? 0L : (prev + MIN_REQUEST_GAP_MS) - now;
                if (waitMs <= 0) {
                    lastRequestAt.put(host, now);
                    break;
                }
            }
            long remaining = deadline - now;
            if (remaining <= 0 || waitMs > remaining) {
                throw new RouteFailure("timed out", false);
            }
            if (sleeper.sleep(waitMs, cancelled)) {
                throw new RouteFailure("cancelled", false);
            }
        }
        try {
            return transport.get(url);
        } finally {
            synchronized (lastRequestAt) {
                lastRequestAt.put(host, clock.nowMs());
            }
        }
    }

    private static String hostKey(String baseUrl) {
        if (baseUrl == null) return "";
        int schemeEnd = baseUrl.indexOf("://");
        int start = schemeEnd >= 0 ? schemeEnd + 3 : 0;
        int slash = baseUrl.indexOf('/', start);
        return slash >= 0 ? baseUrl.substring(0, slash) : baseUrl;
    }

    private static boolean sleepCancellable(long ms, CancelProbe cancelled) {
        long end = System.currentTimeMillis() + ms;
        while (!isCancelled(cancelled)) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) return false;
            try { Thread.sleep(Math.min(left, 50L)); }
            catch (InterruptedException ie) { return true; }
        }
        return true;
    }

    private void disconnectActive() {
        HttpURLConnection conn = activeConnection.getAndSet(null);
        if (conn != null) disconnectPool.execute(() -> {
            try { conn.disconnect(); } catch (Throwable ignored) {}
        });
    }

    private static Response fetchHttp(String url, AtomicReference<HttpURLConnection> holder) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
        holder.set(http);
        try {
            http.setConnectTimeout(ATTEMPT_TIMEOUT_MS);
            http.setReadTimeout(ATTEMPT_TIMEOUT_MS);
            http.setInstanceFollowRedirects(false);
            http.setRequestProperty("User-Agent", USER_AGENT);
            http.setRequestProperty("Accept", "application/json");
            int code = http.getResponseCode();
            String retryAfter = http.getHeaderField("Retry-After");
            if (http.getContentLengthLong() > MAX_BYTES) throw new IOException("Route response too large");
            InputStream stream = (code >= 200 && code < 300) ? http.getInputStream()
                : (code == 400 ? http.getErrorStream() : null);
            String body = stream == null ? null : readBounded(stream);
            return new Response(code, retryAfter, body);
        } finally {
            holder.compareAndSet(http, null);
            http.disconnect();
        }
    }

    private static String readBounded(InputStream input) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0, n;
            while ((n = in.read(buf)) >= 0) {
                total += n;
                if (total > MAX_BYTES) throw new IOException("Route response exceeded limit");
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String cacheKey(double aLat, double aLon, double bLat, double bLon) {
        return String.format(Locale.US, "%.5f,%.5f;%.5f,%.5f", aLat, aLon, bLat, bLon);
    }

    private static boolean validCoord(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    }

    private static boolean isCancelled(CancelProbe c) { return c != null && c.isCancelled(); }

    private static boolean acceptsRoad(List<double[]> pts, double fromLat, double fromLon,
                                       double toLat, double toLon, double directMeters) {
        if (pts == null || pts.isEmpty()) return false;
        double[] first = pts.get(0), last = pts.get(pts.size() - 1);
        return haversineMeters(fromLat, fromLon, first[0], first[1]) <= MAX_SNAP_METERS
            && haversineMeters(toLat, toLon, last[0], last[1]) <= MAX_SNAP_METERS
            && polylineMeters(pts) <= maxAllowedRouteMeters(directMeters);
    }

    private static double maxAllowedRouteMeters(double directMeters) {
        return Math.max(directMeters * MAX_DETOUR_FACTOR, directMeters + MAX_DETOUR_SLACK_METERS);
    }

    static double polylineMeters(List<double[]> pts) {
        if (pts == null || pts.size() < 2) return 0.0;
        double sum = 0.0;
        for (int i = 1; i < pts.size(); i++) {
            double[] prev = pts.get(i - 1), cur = pts.get(i);
            sum += haversineMeters(prev[0], prev[1], cur[0], cur[1]);
        }
        return sum;
    }

    static double haversineMeters(double aLat, double aLon, double bLat, double bLon) {
        double dLat = Math.toRadians(bLat - aLat), dLon = Math.toRadians(bLon - aLon);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
            + Math.cos(Math.toRadians(aLat)) * Math.cos(Math.toRadians(bLat))
            * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.sqrt(Math.max(0, Math.min(1, h))));
    }

    private static double wrapLonDelta(double delta) {
        return ((delta + 540.0) % 360.0) - 180.0;
    }

    private static double midpointLon(double aLat, double aLon, double bLat, double bLon) {
        double mid = aLon + 0.5 * wrapLonDelta(bLon - aLon);
        return wrapLonDelta(mid);
    }
}
