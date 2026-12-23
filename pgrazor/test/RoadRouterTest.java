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

    private static RoadRouter.Sleeper fastSleep(AtomicLong now) {
        return (ms, cancelled) -> {
            if (cancelled != null && cancelled.isCancelled()) return true;
            now.addAndGet(ms);
            return false;
        };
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
        }, now::get, fastSleep(now));

        RoadRouter.Result r1 = router.resolve(10.0, 20.0, 10.002, 20.0015);
        check(r1.viaRoads && r1.waypoints.length == 4, "Foot route resolved and exact destination appended");
        check(urls.get(0).startsWith("https://routing.openstreetmap.de/routed-foot/route/v1/foot/"), "FOSSGIS foot URL used first");
        check(Math.abs(r1.waypoints[r1.waypoints.length - 1][1] - 20.0015) < 1e-7, "Exact destination kept");

        // Fresh cache hit avoids network.
        int beforeCache = urls.size();
        RoadRouter.Result r2 = router.resolve(10.0, 20.0, 10.002, 20.0015);
        check(r2.viaRoads && urls.size() == beforeCache, "Fresh cache hit makes zero HTTP calls");

        // After TTL expiry + network down, cancelled lookup skips stale cache; non-cancelled uses stale cache.
        now.addAndGet(RoadRouter.CACHE_TTL_MS + 1000L);
        failMode.set(1);
        RoadRouter.Result cancelledStale = router.resolve(10.0, 20.0, 10.002, 20.0015, () -> true);
        check(!cancelledStale.viaRoads, "Cancelled lookup does not return stale cached route");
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
                double base = url.contains("2.000000") ? 2.0 : 1.0;
                return new RoadRouter.Response(200, routeJson(new double[][]{{base, base}, {base + 0.005, base + 0.005}}));
            }
            return new RoadRouter.Response(500, "");
        }, clock2::get, fastSleep(clock2));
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

        // 3. NoSegment (including HTTP 400 error body) triggers /nearest snap + retry.
        urls.clear();
        AtomicInteger legCalls = new AtomicInteger();
        RoadRouter snap = new RoadRouter(url -> {
            urls.add(url);
            if (url.contains("/nearest/v1/foot/3.000000,3.000000")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[3.001,3.001],\"distance\":157}]}");
            }
            if (url.contains("/nearest/v1/foot/")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[3.009,3.009],\"distance\":157}]}");
            }
            if (legCalls.getAndIncrement() == 0) {
                return new RoadRouter.Response(400, "{\"code\":\"NoSegment\"}");
            }
            return new RoadRouter.Response(200, routeJson(new double[][]{{3.001, 3.001}, {3.009, 3.009}}));
        }, now::get, fastSleep(now));
        RoadRouter.Result rs = snap.resolve(3.0, 3.0, 3.01, 3.01);
        check(rs.viaRoads && urls.stream().anyMatch(u -> u.contains("/nearest/v1/foot/")), "HTTP 400 NoSegment snapped waypoints via /nearest");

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
        }, now::get, fastSleep(now));
        RoadRouter.Result rb = bisect.resolve(0.0, 0.0, 0.0, 0.06);
        check(rb.viaRoads && rb.waypoints.length >= 4, "Bisection resolved long leg into combined road path");

        // 5. Straight-line fallback on total failure + singleGraph 1-call cap + >25 km skips bisection.
        List<String> longUrls = new ArrayList<>();
        RoadRouter down = new RoadRouter(url -> {
            longUrls.add(url);
            if (url.startsWith(RoadRouter.DEMO_BASE)) return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
            throw new SocketTimeoutException("down");
        }, now::get, fastSleep(now));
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
        }, now::get, fastSleep(now));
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
        }, now::get, fastSleep(now));
        async.resolveAsync(1.0, 1.0, 1.002, 1.002, () -> false, asyncRes::set);
        check(started.await(2, TimeUnit.SECONDS), "Async call started");
        async.cancelPending();
        gate.countDown();
        Thread.sleep(50);
        check(asyncRes.get() == null, "Superseded async call dropped callback");

        // 8a. Total bisection failure (2.5-25 km) must fall back to straight line, never fake road route.
        AtomicLong clockFail = new AtomicLong(5_000_000L);
        List<String> failBisectUrls = new ArrayList<>();
        RoadRouter failBisect = new RoadRouter(url -> {
            failBisectUrls.add(url);
            return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
        }, clockFail::get, fastSleep(clockFail));
        RoadRouter.Result fbRes = failBisect.resolve(0.0, 0.0, 0.0, 0.06);
        check(!fbRes.viaRoads && fbRes.waypoints.length == 1 && "no road route".equals(fbRes.failureReason),
            "Failed bisection returns straight-line fallback with reason");
        // Root ladder hits 4 (FOSSGIS x3 + DEMO x1); bisection tries <= BISECTION_MAX_REQUESTS (4) and skips depth 0 repeat.
        check(failBisectUrls.size() <= 4 + RoadRouter.BISECTION_MAX_REQUESTS,
            "Bisection bounded to at most BISECTION_MAX_REQUESTS extra calls: total=" + failBisectUrls.size());

        // 8b. Partial bisection failure (left succeeds, right fails) must also fall back.
        AtomicLong clockPart = new AtomicLong(6_000_000L);
        RoadRouter partBisect = new RoadRouter(url -> {
            if (url.contains("0.000000,0.000000;0.030000,0.000000")) {
                return new RoadRouter.Response(200, routeJson(new double[][]{{0.0, 0.0}, {0.0, 0.03}}));
            }
            return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
        }, clockPart::get, fastSleep(clockPart));
        RoadRouter.Result pbRes = partBisect.resolve(0.0, 0.0, 0.0, 0.06);
        check(!pbRes.viaRoads && pbRes.waypoints.length == 1, "Partial bisection failure falls back instead of mixing straight segment");

        // 9. Distance cap (> MAX_ROUTE_METERS) returns straight fallback with zero HTTP calls.
        List<String> oceanUrls = new ArrayList<>();
        RoadRouter ocean = new RoadRouter(url -> {
            oceanUrls.add(url);
            return new RoadRouter.Response(200, routeJson(new double[][]{{51.5, -0.1}, {40.7, -74.0}}));
        }, now::get, fastSleep(now));
        RoadRouter.Result oceanRes = ocean.resolve(51.5074, -0.1278, 40.7128, -74.0060);
        check(!oceanRes.viaRoads && "too far".equals(oceanRes.failureReason) && oceanUrls.isEmpty(),
            "Over-distance route returns straight fallback with 0 HTTP requests");

        // 10. Request pacing enforces >= MIN_REQUEST_GAP_MS between requests to the same host.
        AtomicLong paceClock = new AtomicLong(10_000_000L);
        List<Long> fossgisTimes = new ArrayList<>();
        List<Long> demoTimes = new ArrayList<>();
        RoadRouter paced = new RoadRouter(url -> {
            if (url.startsWith(RoadRouter.FOSSGIS_BASE)) fossgisTimes.add(paceClock.get());
            else demoTimes.add(paceClock.get());
            if (url.startsWith(RoadRouter.FOSSGIS_BASE)) return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
            return new RoadRouter.Response(200, routeJson(new double[][]{{1.0, 1.0}, {1.002, 1.002}}));
        }, paceClock::get, fastSleep(paceClock));
        RoadRouter.Result pr1 = paced.resolve(1.0, 1.0, 1.002, 1.002);
        check(pr1.viaRoads && fossgisTimes.size() == 3 && demoTimes.size() == 1, "Escalated across FOSSGIS profiles to DEMO");
        for (int i = 1; i < fossgisTimes.size(); i++) {
            long gap = fossgisTimes.get(i) - fossgisTimes.get(i - 1);
            check(gap >= RoadRouter.MIN_REQUEST_GAP_MS, "FOSSGIS requests paced >= 1000ms apart, got " + gap);
        }
        // Separate host (DEMO) ran immediately after FOSSGIS car failed without extra cross-host wait.
        check(demoTimes.get(0).equals(fossgisTimes.get(2)), "Independent host does not stall on other host timer");

        // Second tap 100ms later to DEMO must wait for MIN_REQUEST_GAP_MS (cancel during sleep aborts with 0 hits).
        paceClock.addAndGet(100L);
        int hitsBeforeCancel = fossgisTimes.size() + demoTimes.size();
        RoadRouter.Result cancelledDuringPace = paced.resolve(1.1, 1.1, 1.102, 1.102, () -> true);
        check(!cancelledDuringPace.viaRoads && fossgisTimes.size() + demoTimes.size() == hitsBeforeCancel,
            "Cancelled request during pacing makes 0 HTTP requests");

        // 11. Distant OSRM road snap (e.g. ocean coordinates snapping hundreds of km away) falls back to straight line.
        RoadRouter farSnap = new RoadRouter(url -> new RoadRouter.Response(200,
            "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[-20.0,0.0],\"distance\":400000},{\"location\":[-20.0,0.01],\"distance\":400000}],"
            + "\"routes\":[{\"distance\":1500,\"duration\":100,\"geometry\":{\"type\":\"LineString\",\"coordinates\":[[0.0,0.0],[0.01,0.0]]}}]}"),
            now::get, fastSleep(now));
        RoadRouter.Result farSnapRes = farSnap.resolve(0.0, 0.0, 0.0, 0.01);
        check(!farSnapRes.viaRoads && "no road route".equals(farSnapRes.failureReason),
            "Distant OSRM waypoints[].distance falls back to straight line");

        // 12. Distant route geometry endpoint (> MAX_SNAP_METERS) falls back even without waypoints[].distance.
        RoadRouter farGeom = new RoadRouter(url -> new RoadRouter.Response(200,
            routeJson(new double[][]{{4.0, 0.0}, {4.0, 0.01}})),
            now::get, fastSleep(now));
        RoadRouter.Result farGeomRes = farGeom.resolve(0.0, 0.0, 0.0, 0.01);
        check(!farGeomRes.viaRoads && "no road route".equals(farGeomRes.failureReason),
            "Distant snapped geometry endpoint falls back to straight line");

        // 13. Excessive detour (route much longer than straight line) falls back to straight line.
        RoadRouter detour = new RoadRouter(url -> new RoadRouter.Response(200,
            routeJson(new double[][]{{0.0, 0.0}, {0.2, 0.0}, {0.0, 0.01}})),
            now::get, fastSleep(now));
        RoadRouter.Result detourRes = detour.resolve(0.0, 0.0, 0.0, 0.01);
        check(!detourRes.viaRoads && "no road route".equals(detourRes.failureReason),
            "Excessive road detour falls back to straight line");

        // 14. Cumulative /nearest snap + next-profile snap (> 500m from original start) is rejected.
        RoadRouter cumSnap = new RoadRouter(url -> {
            if (url.contains("/nearest/v1/foot/0.000000,0.000000")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[0.0036,0.0],\"distance\":400}]}");
            }
            if (url.contains("/nearest/v1/foot/")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[0.01,0.0],\"distance\":0}]}");
            }
            if (url.contains("/routed-foot/")) {
                return new RoadRouter.Response(400, "{\"code\":\"NoSegment\"}");
            }
            return new RoadRouter.Response(200, routeJson(new double[][]{{0.0, 0.0055}, {0.0, 0.01}}));
        }, now::get, fastSleep(now));
        RoadRouter.Result cumSnapRes = cumSnap.resolve(0.0, 0.0, 0.0, 0.01);
        check(!cumSnapRes.viaRoads && "no road route".equals(cumSnapRes.failureReason),
            "Cumulative >500m snap from original origin falls back to straight line");

        // 15. Cumulative >500m snap on an early profile does not abort trying fallback backend.
        RoadRouter snapFallback = new RoadRouter(url -> {
            if (url.contains("/nearest/v1/foot/0.000000,0.000000")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[0.0036,0.0],\"distance\":400}]}");
            }
            if (url.contains("/nearest/v1/foot/")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[0.01,0.0],\"distance\":0}]}");
            }
            if (url.contains("/routed-foot/")) {
                return new RoadRouter.Response(400, "{\"code\":\"NoSegment\"}");
            }
            if (url.contains("routing.openstreetmap.de/routed-")) {
                return new RoadRouter.Response(200, routeJson(new double[][]{{0.0, 0.0055}, {0.0, 0.01}}));
            }
            return new RoadRouter.Response(200, routeJson(new double[][]{{0.0, 0.0}, {0.0, 0.01}}));
        }, now::get, fastSleep(now));
        RoadRouter.Result snapFallbackRes = snapFallback.resolve(0.0, 0.0, 0.0, 0.01);
        check(snapFallbackRes.viaRoads && snapFallbackRes.waypoints[0][1] == 0.0,
            "Rejected cumulative snap continues ladder to valid fallback backend");

        // 16. Failed /nearest retry only affects that retry; later profiles and providers start from original coords.
        List<String> resetUrls = new ArrayList<>();
        RoadRouter resetAfterRetry = new RoadRouter(url -> {
            resetUrls.add(url);
            if (url.contains("/nearest/v1/foot/0.000000,0.000000")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[0.0036,0.0],\"distance\":400}]}");
            }
            if (url.contains("/nearest/v1/foot/")) {
                return new RoadRouter.Response(200, "{\"code\":\"Ok\",\"waypoints\":[{\"location\":[0.01,0.0],\"distance\":0}]}");
            }
            if (url.contains("/routed-foot/route/v1/foot/0.000000,0.000000;0.010000,0.000000")) {
                return new RoadRouter.Response(400, "{\"code\":\"NoSegment\"}");
            }
            if (url.contains("routing.openstreetmap.de/")) {
                return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
            }
            if (url.contains("/route/v1/driving/0.000000,0.000000;0.010000,0.000000")) {
                return new RoadRouter.Response(200, routeJson(new double[][]{{0.0, 0.0}, {0.0, 0.01}}));
            }
            return new RoadRouter.Response(200, "{\"code\":\"NoRoute\"}");
        }, now::get, fastSleep(now));
        RoadRouter.Result resetRes = resetAfterRetry.resolve(0.0, 0.0, 0.0, 0.01);
        check(resetRes.viaRoads && resetRes.waypoints[0][1] == 0.0, "Second provider succeeded from original coords");
        check(resetUrls.stream().anyMatch(u -> u.contains("/routed-foot/route/v1/foot/0.003600,0.000000;0.010000,0.000000")),
            "First provider retried with snapped coords");
        check(resetUrls.stream().anyMatch(u -> u.contains("/routed-bike/route/v1/bike/0.000000,0.000000;0.010000,0.000000"))
                && resetUrls.stream().anyMatch(u -> u.startsWith(RoadRouter.DEMO_BASE) && u.contains("0.000000,0.000000;0.010000,0.000000")),
            "Later profiles and providers received original unsnapped coords");
        check(resetUrls.stream().noneMatch(u -> u.startsWith(RoadRouter.DEMO_BASE) && u.contains("0.003600")),
            "Second provider never received moved start coords");

        System.out.println("PASS: RoadRouter OSRM ladder, cooldown, snap, bisection, fallback, decimation, cache, and cancellation");
    }
}
