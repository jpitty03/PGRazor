package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/** A short, one-way draft. Budget time for each stop even when two targets are close. */
final class SightingWalk {
    static final int STOP_SECONDS = 15, MAX_STOPS = 20;
    private static final int SAME_SPOT_METERS = 10;
    static final class Stop {
        final NearbyItem item;
        final int arrival;
        final double leg;
        Stop(NearbyItem item, int arrival, double leg) {
            this.item = item; this.arrival = arrival; this.leg = leg;
        }
    }

    final List<Stop> stops = new ArrayList<>();
    final long session;
    final double speed;
    int seconds, bonus, uncertain, late, distant, duplicates;
    double meters;

    SightingWalk(NearbyController.View view, List<NearbyItem> filtered, double lat, double lon,
                 double kmh, int minutes, boolean preferDust, long now) {
        session = view.session;
        speed = kmh;
        if (!Double.isFinite(kmh) || kmh <= 0 || !NearbyData.validPosition(lat, lon) || minutes <= 0) return;
        List<NearbyItem> pool = new ArrayList<>();
        for (NearbyItem item : filtered) {
            if (!item.isPokemon()) continue;
            NearbyData.Accuracy accuracy = item.row != null ? item.row.base.accuracy : item.feed.accuracy;
            if ((item.row != null && view.state != NearbyController.NativeState.READY)
                || accuracy != NearbyData.Accuracy.EXACT || !NearbyData.validPosition(item.lat, item.lon)
                || item.endsAt(now) <= 0) { uncertain++; continue; }
            pool.add(item);
        }
        double mps = speed / 3.6;
        while (!pool.isEmpty() && stops.size() < MAX_STOPS) {
            Stop best = null;
            double score = Double.POSITIVE_INFINITY;
            int kept = 0;
            for (int i = 0; i < pool.size(); i++) {
                NearbyItem item = pool.get(i);
                double leg = NearbyData.distanceMeters(lat, lon, item.lat, item.lon);
                if (leg < SAME_SPOT_METERS && !stops.isEmpty()) { duplicates++; continue; }
                double travel = Math.ceil(leg / mps);
                if (seconds + travel + STOP_SECONDS > minutes * 60) { distant++; continue; }
                int arrival = seconds + (int) travel;
                if (item.endsAt(now) - now <= (arrival + STOP_SECONDS) * 1000L) { late++; continue; }
                pool.set(kept++, item);
                double cost = preferDust ? (travel + STOP_SECONDS) / (100.0 + CatchDust.bonus(item.dexId())) : leg;
                if (cost < score || (cost == score && item.endsAt(now) < best.item.endsAt(now))) {
                    best = new Stop(item, arrival, leg);
                    score = cost;
                }
            }
            pool.subList(kept, pool.size()).clear();
            if (best == null) break;
            pool.remove(best.item);
            stops.add(best);
            lat = best.item.lat; lon = best.item.lon;
            seconds = best.arrival + STOP_SECONDS;
            meters += best.leg;
            bonus += CatchDust.bonus(best.item.dexId());
        }
    }

    boolean sameStops(SightingWalk other) {
        if (session != other.session || speed != other.speed || stops.size() != other.stops.size()) return false;
        for (int i = 0; i < stops.size(); i++) {
            NearbyItem a = stops.get(i).item, b = other.stops.get(i).item;
            if (!NearbyResults.sameTarget(a, b) || a.endsAt(0) != b.endsAt(0)) return false;
        }
        return true;
    }

    Stop find(double lat, double lon) {
        for (Stop stop : stops) if (stop.item.lat == lat && stop.item.lon == lon) return stop;
        return null;
    }

    /** Recalculate arrival times in the actual order after edits. A skipped stop costs no time. */
    List<double[]> reachable(NearbyController.View view, double[][] points, double lat, double lon,
                             double kmh, int show, int minIv, long now) {
        List<double[]> kept = new ArrayList<>();
        double elapsed = 0;
        for (double[] p : points) {
            Stop stop = find(p[0], p[1]);
            double arrival = elapsed + Math.ceil(NearbyData.distanceMeters(lat,lon,p[0],p[1]) * 3.6 / kmh);
            if (stop != null) {
                NearbyItem current = NearbyResults.resolve(view, session, stop.item, show, minIv, now);
                if (current == null || !Double.isFinite(arrival) || kmh <= 0
                    || current.endsAt(now) - now <= (arrival + STOP_SECONDS) * 1000
                    || (current.feed != null && current.feed.accuracy != NearbyData.Accuracy.EXACT)
                    || (current.row != null && current.row.base.accuracy != NearbyData.Accuracy.EXACT)) continue;
                arrival += STOP_SECONDS;
            }
            kept.add(p);
            elapsed = arrival; lat = p[0]; lon = p[1];
        }
        return kept;
    }

    GpxRoute route() {
        double[][] points = new double[stops.size()][2];
        for (int i = 0; i < stops.size(); i++) {
            NearbyItem item = stops.get(i).item;
            points[i][0] = item.lat; points[i][1] = item.lon;
        }
        return new GpxRoute("Nearby walk", points);
    }
}
