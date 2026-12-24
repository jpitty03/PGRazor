package dev.pgrazor;

import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Auto-walk that chooses one stop at a time instead of following a fixed route: on each arrival it
 * reads the loaded stops again and walks to the nearest one that is not on spin cooldown, so stops
 * Autopilot already spun from range are not visited. The stop being walked to is kept even if it
 * is spun on the way. It owns only the one-stop route it started; any other movement ends it.
 */
final class AutoWalkDynamic {
    private AutoWalkDynamic() {}

    /** A stop's cooldown; a visited stop is not chosen again for this long. */
    private static final long VISITED_MS = 5 * 60_000L;
    /** After an arrival, wait for a stop snapshot this much newer, so spins made there are seen. */
    private static final long SETTLE_MS = 1500, SETTLE_LIMIT_MS = 8000, PICK_EVERY_MS = 500;

    /** Loaded PokéStops and Gyms with their spin-cooldown and lure flags. */
    static final class Stops {
        final double[][] points;
        final boolean[] spun, lured;
        Stops(double[][] points, boolean[] spun, boolean[] lured) { this.points = points; this.spun = spun; this.lured = lured; }
    }

    /** Null means a parse error or an explicit error snapshot; no points means none loaded yet. */
    static Stops parse(String snapshot) {
        try {
            JSONObject root = new JSONObject(snapshot);
            if (root.has("error")) return null;
            JSONArray array = root.optJSONArray("points");
            List<double[]> points = new ArrayList<>();
            List<boolean[]> flags = new ArrayList<>();
            if (array != null) for (int i = 0; i < array.length(); i++) {
                JSONObject point = array.optJSONObject(i);
                if (point == null || "station".equals(point.optString("kind"))) continue;
                points.add(new double[]{point.optDouble("lat", Double.NaN), point.optDouble("lon", Double.NaN)});
                flags.add(new boolean[]{point.optBoolean("spun", false), point.optInt("lure", 0) > 0});
            }
            boolean[] spun = new boolean[points.size()], lured = new boolean[points.size()];
            for (int i = 0; i < spun.length; i++) { spun[i] = flags.get(i)[0]; lured[i] = flags.get(i)[1]; }
            return new Stops(points.toArray(new double[points.size()][]), spun, lured);
        } catch (JSONException invalid) {
            return null;
        }
    }

    private static final Object LOCK = new Object();
    private static boolean running, lureFirst, waiting;
    private static int limit, done;
    private static long route, generation, arrivedAt, pickedAt;
    private static double targetLat, targetLon;
    /** [lat, lon, elapsedRealtime ms] of stops reached in this run. */
    private static final List<double[]> visited = new ArrayList<>();

    /** {@code limit} stops, or 0 for no limit. Replaces any walk in progress at the first choice. */
    static void start(int stopLimit, boolean luredFirst) {
        if (!Control.canEnable()) throw new IllegalArgumentException("Location adapter is not ready");
        synchronized (LOCK) {
            running = true; lureFirst = luredFirst; waiting = false;
            limit = Math.max(0, stopLimit); done = 0;
            route = 0; arrivedAt = 0; pickedAt = 0;
            generation = Control.engine.routeGeneration();
            visited.clear();
        }
        Control.event("autowalk-dynamic", String.format(Locale.US, "Started limit=%d lureFirst=%s", stopLimit, luredFirst));
    }

    static boolean running() { synchronized (LOCK) { return running; } }
    static int done() { synchronized (LOCK) { return done; } }
    static boolean waiting() { synchronized (LOCK) { return running && waiting; } }

    /** User stop: also ends the leg being walked. */
    static void stop() {
        synchronized (LOCK) {
            if (!running) return;
            if (route != 0) Control.engine.stopRoute(route);
            end("Stopped");
        }
    }

    private static void end(String reason) {
        running = false; waiting = false; route = 0; visited.clear();
        Control.event("autowalk-dynamic", reason + " after " + done + " stops");
    }

    private static void reached(long now) {
        visited.add(new double[]{targetLat, targetLon, now});
        done++; route = 0; arrivedAt = now;
    }

    /** Called from the motion step on the main thread. */
    static void tick(boolean manual) {
        synchronized (LOCK) {
            if (!running) return;
            if (manual || !Control.canEnable() || Control.engine.routeGeneration() != generation) { end("Movement changed"); return; }
            Control.leaseMapPoi();
            if (route != 0 && Control.engine.activeRouteToken() == route) return; // still walking there
            long now = SystemClock.elapsedRealtime();
            if (route != 0) {
                reached(now);
                if (limit > 0 && done >= limit) { end("Finished"); return; }
            }
            if (now - pickedAt < PICK_EVERY_MS) return;
            pickedAt = now;
            if (arrivedAt != 0 && Control.mapPoiAt() < arrivedAt + SETTLE_MS && now - arrivedAt < SETTLE_LIMIT_MS) return;
            String snapshot = Control.mapPoiSnapshot();
            Stops stops = snapshot.isEmpty() ? null : parse(snapshot);
            if (stops == null || stops.points.length == 0) { waiting = true; return; }
            for (Iterator<double[]> it = visited.iterator(); it.hasNext();) if (now - (long) it.next()[2] > VISITED_MS) it.remove();
            double[][] seen = visited.toArray(new double[visited.size()][]);
            double lat = Control.engine.latitude, lon = Control.engine.longitude;
            int index = AutoWalkPlanner.next(lat, lon, stops.points, stops.spun, stops.lured, seen, true, lureFirst);
            boolean fallback = index < 0;
            // Nothing unspun is loaded: head for the nearest stop not visited lately, which loads more of the map.
            if (fallback) index = AutoWalkPlanner.next(lat, lon, stops.points, stops.spun, stops.lured, seen, false, false);
            if (index < 0) { waiting = true; return; }
            waiting = false;
            targetLat = stops.points[index][0]; targetLon = stops.points[index][1];
            int spun = 0;
            for (boolean value : stops.spun) if (value) spun++;
            try { Control.walkRoute(new double[][]{{targetLat, targetLon}}); }
            catch (IllegalArgumentException invalid) { end("Route refused"); return; }
            generation = Control.engine.routeGeneration();
            route = Control.engine.activeRouteToken();
            Control.event("autowalk-dynamic", String.format(Locale.US, "Next stop %d: %.0f m, lured=%s, spun=%s, loaded=%d, on cooldown=%d%s",
                done + 1, AutoWalkPlanner.meters(lat, lon, targetLat, targetLon), stops.lured[index], stops.spun[index],
                stops.points.length, spun, fallback ? ", none unspun" : ""));
            if (route == 0) { // already standing on it, or the walk could not start
                if (!Control.canEnable() || Control.engine.routeGeneration() != generation) { end("Movement changed"); return; }
                reached(now);
                if (limit > 0 && done >= limit) end("Finished");
            }
        }
    }
}
