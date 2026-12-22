package dev.pgrazor;

import java.util.Locale;

/**
 * How long a PokéStop Tour still takes. A {@link Plan} is the order the tour will take (always the nearest
 * stop next) with the distance of each leg; the time adds travel, cooldown waits and the work at each stop.
 * Plain Java. Planning a long tour takes a moment, so callers plan off the main thread.
 */
final class TourEta {
    private TourEta() {}

    /** First guesses for the work at one stop, until the running tour has measured its own. */
    static final long VISIT_MS = 6000, WALK_VISIT_MS = 1500, STAMP_MS = 17000, SPIN_MS = 9000, STAMP_SPIN_MS = 21000;

    static final class Plan {
        /** Stops in visiting order. */
        final int[] order;
        /** Metres to each stop from the one before it; the first is from the start, or 0 when that is unknown. */
        final double[] metres;
        Plan(int[] order, double[] metres) { this.order = order; this.metres = metres; }
        /** Where a stop is in the order, or -1. */
        int indexOf(int stop) { for (int i = 0; i < order.length; i++) if (order[i] == stop) return i; return -1; }
    }

    static long stopMs(boolean walk, boolean visitOnly, boolean stamp, boolean spin) {
        return visitOnly ? walk ? WALK_VISIT_MS : VISIT_MS : stamp && spin ? STAMP_SPIN_MS : spin ? SPIN_MS : STAMP_MS;
    }

    /**
     * The rest of a tour from (lat, lon), or from its first stop when they are NaN. {@code states} has one
     * character per point: pending points go first, then the missed ones; with {@code any}, all together.
     */
    static Plan plan(double lat, double lon, double[][] points, String states, boolean any) {
        int n = points.length, total = 0;
        double[] x = new double[n], y = new double[n], z = new double[n];
        int[] round = new int[n];  // 0 done, 1 first round, 2 second round
        for (int i = 0; i < n; i++) {
            char c = states.charAt(i);
            round[i] = any || c == StampRallyData.PENDING ? 1 : c == StampRallyData.MISSED ? 2 : 0;
            if (round[i] != 0) total++;
            double a = Math.toRadians(points[i][0]), o = Math.toRadians(points[i][1]);
            x[i] = Math.cos(a) * Math.cos(o); y[i] = Math.cos(a) * Math.sin(o); z[i] = Math.sin(a);
        }
        int[] order = new int[total]; double[] metres = new double[total];
        boolean known = CooldownState.valid(lat, lon);
        double a = Math.toRadians(known ? lat : 0), o = Math.toRadians(known ? lon : 0);
        double px = Math.cos(a) * Math.cos(o), py = Math.cos(a) * Math.sin(o), pz = Math.sin(a);
        int found = 0;
        for (int r = 1; r <= 2; r++) while (true) {
            int best = -1; double bestD = Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                if (round[i] != r) continue;
                if (!known) { best = i; bestD = 0; break; }
                double dx = x[i] - px, dy = y[i] - py, dz = z[i] - pz, d = dx * dx + dy * dy + dz * dz;
                if (d < bestD) { bestD = d; best = i; }
            }
            if (best < 0) break;
            order[found] = best;
            metres[found++] = 2 * 6371000.0 * Math.asin(Math.min(1, Math.sqrt(bestD) / 2));
            round[best] = 0; known = true; px = x[best]; py = y[best]; pz = z[best];
        }
        return new Plan(order, metres);
    }

    /**
     * Time for the plan from its {@code from}th stop on, the travel to that stop included. A spin tour waits
     * for the cooldown at each stop, and walking there uses up part of it. {@code firstWait} is the cooldown
     * at the first of these stops. -1 when a walk has no speed.
     */
    static long remaining(Plan plan, int from, double walkMps, boolean spin, long stopMs, long firstWait) {
        long total = 0;
        for (int i = Math.max(0, from); i < plan.order.length; i++) {
            long travel = 0;
            if (walkMps >= 0) {
                if (walkMps == 0) return -1;
                travel = Math.round(plan.metres[i] / walkMps * 1000);
            }
            long wait = !spin ? 0 : i == Math.max(0, from) ? firstWait : CooldownState.duration(plan.metres[i] / 1000);
            total += Math.max(travel, wait) + stopMs;
        }
        return total;
    }

    /** "under 1 min", "about 12 min", "about 2 h 10 min", "about 3 days"; empty when unknown or nothing is left. */
    static String label(long ms) {
        if (ms <= 0) return "";
        long min = Math.round(ms / 60000.0);
        if (min < 1) return "under 1 min";
        if (min < 60) return "about " + min + " min";
        if (min < 48 * 60) {
            long rounded = min < 180 ? min : Math.round(min / 10.0) * 10;  // hours ahead, single minutes say nothing
            return String.format(Locale.US, rounded % 60 == 0 ? "about %d h" : "about %d h %d min", rounded / 60, rounded % 60);
        }
        return "about " + Math.round(min / 1440.0) + " days";
    }
}
