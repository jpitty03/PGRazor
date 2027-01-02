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
 * Rechecks spin cooldowns on each arrival. One-way walks pick the nearest eligible stop and loops
 * follow a planned circuit while the next stop remains eligible. The current leg is kept even if
 * its target is spun on the way. Any other movement ends the walk. After the first lap, loops
 * repeat the stops actually reached.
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
    private static AutoWalkPlanner.LiveLoop loop;
    private static int limit, done;
    private static final long STALL_MS = 15000;
    private static long route, generation, arrivedAt, pickedAt, progressAt, checkedAt;
    private static double closest;
    private static final List<double[]> stalled = new ArrayList<>();
    private static double targetLat, targetLon;
    /** [lat, lon, elapsedRealtime ms] of stops reached in this run. */
    private static final List<double[]> visited = new ArrayList<>();
    /** Every stop reached in this run, in order; becomes the looped circuit. */
    private static final List<double[]> lap = new ArrayList<>();

    /**
     * {@code limit} stops, or 0 for no limit. Replaces any walk in progress at the first choice.
     * With {@code looping} and a limit, the stops reached are then looped as a fixed circuit.
     */
    static void start(int stopLimit, boolean luredFirst, boolean looping) {
        if (!Control.canEnable()) throw new IllegalArgumentException("Location adapter is not ready");
        synchronized (LOCK) {
            running = true; lureFirst = luredFirst; waiting = false;
            loop = looping && stopLimit > 0 ? new AutoWalkPlanner.LiveLoop() : null;
            limit = Math.max(0, stopLimit); done = 0;
            route = 0; arrivedAt = 0; pickedAt = 0;
            generation = Control.engine.routeGeneration();
            visited.clear(); lap.clear(); stalled.clear();
        }
        Control.event("autowalk-dynamic", String.format(Locale.US, "Started limit=%d lureFirst=%s loop=%s", stopLimit, luredFirst, looping));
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
        running = false; waiting = false; route = 0; loop = null; visited.clear(); lap.clear(); stalled.clear();
        Control.event("autowalk-dynamic", reason + " after " + done + " stops");
    }

    private static void reached(long now) {
        visited.add(new double[]{targetLat, targetLon, now});
        if (loop != null) lap.add(new double[]{targetLat, targetLon});
        done++; route = 0; arrivedAt = now;
    }

    /** The stop limit is reached: end this run, handing the stops over as a looping circuit if asked. */
    private static void finish() {
        if (loop != null) {
            double[][] circuit = lap.toArray(new double[lap.size()][]);
            // A live lure can change priority mid-lap. Preserve that visit order when repeating it.
            if (!lureFirst) circuit = AutoWalkPlanner.circuit(circuit, targetLat, targetLon);
            if (circuit.length >= 2) {
                try {
                    Control.startAutoWalkLeg(circuit, true);
                    end("Looping " + circuit.length + " stops");
                    return;
                } catch (IllegalArgumentException invalid) { /* finish without the loop */ }
            }
        }
        end("Finished");
    }

    /** Called from the motion step on the main thread. */
    static void tick(boolean manual) {
        synchronized (LOCK) {
            if (!running) return;
            if (manual || !Control.canEnable() || Control.engine.routeGeneration() != generation) { end("Movement changed"); return; }
            Control.leaseMapPoi();
            long now = SystemClock.elapsedRealtime();
            if (route != 0 && Control.engine.activeRouteToken() == route) {
                if (now - checkedAt < PICK_EVERY_MS) return;
                checkedAt = now;
                double left = AutoWalkPlanner.meters(Control.engine.latitude, Control.engine.longitude, targetLat, targetLon);
                if (left < closest || Control.engine.metersPerSecond() == 0) {
                    closest = left; progressAt = now;
                    return;
                }
                if (now - progressAt < STALL_MS) return;
                synchronized (Control.engine) {
                    if (!Control.engine.stopRoute(route)) return;
                    generation = Control.engine.routeGeneration();
                }
                stalled.add(new double[]{targetLat, targetLon, now});
                route = 0;
                Control.event("autowalk-dynamic", "Walk stalled, skipping target temporarily");
            }
            if (route != 0) {
                reached(now);
                if (limit > 0 && done >= limit) { finish(); return; }
            }
            if (now - pickedAt < PICK_EVERY_MS) return;
            pickedAt = now;
            if (arrivedAt != 0 && Control.mapPoiAt() < arrivedAt + SETTLE_MS && now - arrivedAt < SETTLE_LIMIT_MS) return;
            String snapshot = Control.mapPoiSnapshot();
            Stops stops = snapshot.isEmpty() ? null : parse(snapshot);
            if (stops == null || stops.points.length == 0) { waiting = true; return; }
            for (Iterator<double[]> it = visited.iterator(); it.hasNext();) if (now - (long) it.next()[2] > VISITED_MS) it.remove();
            // A lap being built for looping takes each stop once, however long it runs.
            for (Iterator<double[]> it = stalled.iterator(); it.hasNext();) if (now - (long) it.next()[2] > VISITED_MS) it.remove();
            List<double[]> reached = loop != null ? lap : visited;
            double[][] seen = reached.toArray(new double[reached.size() + stalled.size()][]);
            for (int i = 0; i < stalled.size(); i++) seen[reached.size() + i] = stalled.get(i);
            double lat = Control.engine.latitude, lon = Control.engine.longitude;
            int index = loop != null
                ? loop.next(lat, lon, stops.points, stops.spun, lureFirst ? stops.lured : null, seen, limit - done)
                : AutoWalkPlanner.next(lat, lon, stops.points, stops.spun, stops.lured, seen, true, lureFirst);
            boolean fallback = index < 0;
            // Nothing unspun is loaded: head for the nearest stop not visited lately, which loads more of the map.
            if (fallback) index = AutoWalkPlanner.next(lat, lon, stops.points, stops.spun, stops.lured, seen, false, false);
            if (index < 0) {
                if (loop != null && lap.size() >= 2 && stalled.isEmpty()) { finish(); return; } // every loaded stop is in the lap: loop what there is
                waiting = true; return;
            }
            waiting = false;
            targetLat = stops.points[index][0]; targetLon = stops.points[index][1];
            int spun = 0;
            for (boolean value : stops.spun) if (value) spun++;
            try { Control.startAutoWalkLeg(new double[][]{{targetLat, targetLon}}, false); }
            catch (IllegalArgumentException invalid) { end("Route refused"); return; }
            generation = Control.engine.routeGeneration();
            route = Control.engine.activeRouteToken();
            closest = AutoWalkPlanner.meters(lat, lon, targetLat, targetLon);
            checkedAt = progressAt = now;
            Control.event("autowalk-dynamic", String.format(Locale.US, "Next stop %d: %.0f m, lured=%s, spun=%s, loaded=%d, on cooldown=%d%s",
                done + 1, closest, stops.lured[index], stops.spun[index],
                stops.points.length, spun, fallback ? ", none unspun" : ""));
            if (route == 0) { // already standing on it, or the walk could not start
                if (!Control.canEnable() || Control.engine.routeGeneration() != generation) { end("Movement changed"); return; }
                reached(now);
                if (limit > 0 && done >= limit) finish();
            }
        }
    }
}
