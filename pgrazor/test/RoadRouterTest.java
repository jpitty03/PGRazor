package dev.pgrazor;

import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Offline unit tests for {@link RoadRouter} using a fake HTTP seam and simulated clock. */
public final class RoadRouterTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static String routeJson(double[][] latLon) {
        StringBuilder sb = new StringBuilder("{\"code\":\"Ok\",\"routes\":[{\"distance\":120,\"duration\":90,\"geometry\":{\"type\":\"LineString\",\"coordinates\":[");
        for (int i = 0; i < latLon.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('[').append(latLon[i][1]).append(',').append(latLon[i][0]).append(']');
        }
        sb.append("]}}]}");
        return sb.toString();
    }

    public static void main(String[] args) throws Exception {
        // 1. FOSSGIS foot success + cache hit + stale cache fallback.
        AtomicLong now = new AtomicLong(1_000_000L);
        List<String> urls = new ArrayList<>();
        AtomicInteger failMode = new AtomicInteger(0);
        RoadRouter router = new RoadRouter(url -> {
            urls.add(url);
            if (failMode.get() == 1) throw new SocketTimeoutException("down");
            if (url.contains("/routed-foot/route/v1/foot/")) {
                return new RoadRouter.Response(200, routeJson(new double[][]{{10.0, 20.0}, {10.001, 20.0}, {10.002, 20.001}}));
            }
            return new RoadRouter.Response(404, "");
        }, now::get);

        RoadRouter.Result r1 = router.resolve(10.0, 20.0, 10.002, 20.0015);
        check(r1.viaRoads && r1.waypoints.length == 4, "Foot route resolved and exact destination appended");
        check(urls.get(0).startsWith("https://routing.openstreetmap.de/routed-foot/route/v1/foot/"), "FOSSGIS foot URL used first");
        check(Math.abs(r1.waypoints[r1.waypoints.length - 1][1] - 20.0015) < 1e-7, "Exact destination kept");

        // Fresh cache hit avoids network.
        int beforeCache = urls.size();
        RoadRouter.Result r2 = router.resolve(10.0, 20.0, 10.002, 20.0015);
        check(r2.viaRoads && urls.size() == beforeCache, "Fresh cache hit makes zero HTTP calls");

        // After TTL expiry + network down, stale cache still serves.
        now.addAndGet(RoadRouter.CACHE_TTL_MS + 1000L);
        failMode.set(1);
        RoadRouter.Result r3 = router.resolve(10.0, 20.0, 10.002, 20.0015);
        check(r3.viaRoads && r3.waypoints.length == 4, "Stale cache fallback serves when ladder fails");

        // 2. Profile escalation + 429 cooldown + demo singleGraph short-circuit.
        urls.clear();
        AtomicLong clock2 = new AtomicLong(2_000_000L);
        RoadRouter esc = new RoadRouter(url -> {
            urls.add(url);
            if (url.contains("/routed-foot/")) return new RoadRouter.Response(429, "10", "");
            if (url.contains("/routed-bike/")) return new RoadRouter.Response(503, "");
            if (url.contains("/routed-car/")) return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
            if (url.startsWith("https://router.project-osrm.org/")) {
                return new RoadRouter.Response(200, routeJson(new double[][]{{1.0, 1.0}, {1.005, 1.005}}));
            }
            return new RoadRouter.Response(500, "");
        }, clock2::get);
        RoadRouter.Result re = esc.resolve(1.0, 1.0, 1.005, 1.005);
        check(re.viaRoads && urls.get(urls.size() - 1).startsWith("https://router.project-osrm.org/"),
            "Escalated from cooled/failed FOSSGIS profiles to demo server");

        // Second call within 10s Retry-After cooldown skips cooled /routed-foot and /routed-bike immediately.
        urls.clear();
        RoadRouter.Result re2 = esc.resolve(2.0, 2.0, 2.005, 2.005);
        check(re2.viaRoads, "Second call succeeds");
        for (String u : urls) {
            check(!u.contains("/routed-foot/") && !u.contains("/routed-bike/"), "Cooldown skipped rate-limited/503 backends: " + u);
        }

        // 3. NoSegment triggers /nearest snap + retry.
        urls.clear();
        AtomicInteger legCalls = new AtomicInteger();
        RoadRouter snap = new RoadRouter(url -> {
            urls.add(url);
            if (url.contains("/nearest/v1/foot/")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[3.001,3.001]}]}");
            }
            if (legCalls.getAndIncrement() == 0) {
                return new RoadRouter.Response(200, "{\"code\":\"NoSegment\"}");
            }
            return new RoadRouter.Response(200, routeJson(new double[][]{{3.001, 3.001}, {3.002, 3.002}}));
        }, now::get);
        RoadRouter.Result rs = snap.resolve(3.0, 3.0, 3.01, 3.01);
        check(rs.viaRoads && urls.stream().anyMatch(u -> u.contains("/nearest/v1/foot/")), "NoSegment snapped waypoints via /nearest");

        // 4. Long-leg bisection (> 2500m) splits failed direct request and combines halves.
        urls.clear();
        RoadRouter bisect = new RoadRouter(url -> {
            urls.add(url);
            // Direct distance 0,0 -> 0,0.06 is ~6.6km; only accept <= ~4km legs (~0.04 deg).
            if (url.contains("0.000000,0.000000;0.060000,0.000000")) {
                return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
            }
            if (url.contains("0.000000,0.000000;0.030000,0.000000")) {
                return new RoadRouter.Response(200, routeJson(new double[][]{{0.0, 0.0}, {0.0, 0.015}, {0.0, 0.03}}));
            }
            if (url.contains("0.030000,0.000000;0.060000,0.000000")) {
                return new RoadRouter.Response(200, routeJson(new double[][]{{0.0, 0.03}, {0.0, 0.045}, {0.0, 0.06}}));
            }
            return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
        }, now::get);
        RoadRouter.Result rb = bisect.resolve(0.0, 0.0, 0.0, 0.06);
        check(rb.viaRoads && rb.waypoints.length >= 4, "Bisection resolved long leg into combined road path");

        // 5. Straight-line fallback on total failure + singleGraph 1-call cap + >25 km skips bisection.
        List<String> longUrls = new ArrayList<>();
        RoadRouter down = new RoadRouter(url -> {
            longUrls.add(url);
            if (url.startsWith(RoadRouter.DEMO_BASE)) return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
            throw new SocketTimeoutException("down");
        }, now::get);
        RoadRouter.Result rf = down.resolve(5.0, 5.0, 5.3, 5.0); // ~33 km (> 25 km cap)
        check(!rf.viaRoads && rf.waypoints.length == 1 && "no road route".equals(rf.failureReason),
            "Timeout + demo NoRoute yields straight-line fallback with reason: " + rf.failureReason);
        long demoCalls = longUrls.stream().filter(u -> u.startsWith(RoadRouter.DEMO_BASE)).count();
        check(demoCalls == 1 && longUrls.size() == 4, "singleGraph demo called once and >25km skips bisection: hits=" + longUrls.size());

        // 5b. NoSegment with unchanged snap coords skips duplicate route retry on same backend.
        urls.clear();
        RoadRouter sameSnap = new RoadRouter(url -> {
            urls.add(url);
            if (url.contains("/nearest/") && url.contains("4.001000,4.001000")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[4.001,4.001]}]}");
            }
            if (url.contains("/nearest/")) return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[4.0,4.0]}]}");
            return new RoadRouter.Response(200, "{\"code\":\"NoSegment\"}");
        }, now::get);
        RoadRouter.Result rss = sameSnap.resolve(4.0, 4.0, 4.001, 4.001);
        check(!rss.viaRoads && urls.stream().filter(u -> u.contains("/routed-foot/route/")).count() == 1,
            "Unchanged snap skips duplicate route request on same slot");

        // 6. Over-cap route decimation (6000 points -> <= MAX_ROUTE_STOPS keeping endpoints + antimeridian wrap).
        List<double[]> dense = new ArrayList<>();
        for (int i = 0; i < 6000; i++) {
            double frac = i / 5999.0;
            dense.add(new double[]{frac * 0.5, Math.sin(frac * 20.0) * 0.01});
        }
        double[][] capped = RoadRouter.prepareWaypoints(dense, 0.5, 0.0);
        check(capped.length <= MotionEngine.MAX_ROUTE_STOPS && capped.length >= 2, "Capped waypoints within MAX_ROUTE_STOPS");
        check(Math.abs(capped[0][0]) < 1e-9 && Math.abs(capped[capped.length - 1][0] - 0.5) < 1e-9, "Decimation keeps start and destination");

        List<double[]> dateline = new ArrayList<>();
        for (int i = 0; i < 6000; i++) {
            double frac = i / 5999.0;
            double lon = 179.9 + frac * 0.2;
            if (lon > 180.0) lon -= 360.0;
            dateline.add(new double[]{0.01 * Math.sin(frac * 15.0), lon});
        }
        double[][] cappedDl = RoadRouter.prepareWaypoints(dateline, 0.0, -179.9);
        check(cappedDl.length <= MotionEngine.MAX_ROUTE_STOPS && Math.abs(cappedDl[0][1] - 179.9) < 1e-6 && Math.abs(cappedDl[cappedDl.length - 1][1] - (-179.9)) < 1e-6,
            "Antimeridian decimation preserves wrapped endpoints");

        // 7. Async cancellation / supersede drops cancelled request cleanly.
        CountDownLatch started = new CountDownLatch(1), gate = new CountDownLatch(1);
        AtomicReference<RoadRouter.Result> asyncRes = new AtomicReference<>();
        RoadRouter async = new RoadRouter(url -> {
            started.countDown();
            try { gate.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            return new RoadRouter.Response(200, routeJson(new double[][]{{1.0, 1.0}, {1.002, 1.002}}));
        }, now::get);
        async.resolveAsync(1.0, 1.0, 1.002, 1.002, () -> false, asyncRes::set);
        check(started.await(2, TimeUnit.SECONDS), "Async call started");
        async.cancelPending();
        gate.countDown();
        Thread.sleep(50);
        check(asyncRes.get() == null, "Superseded async call dropped callback");

        System.out.println("PASS: RoadRouter OSRM ladder, cooldown, snap, bisection, fallback, decimation, cache, and cancellation");
    }
}
