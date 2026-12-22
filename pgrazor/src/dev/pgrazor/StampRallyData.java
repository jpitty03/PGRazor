package dev.pgrazor;

import java.util.Set;

/**
 * One imported PokéStop Tour (originally stamp rallies, hence the class name): its name, its GPX points and each point's progress. Plain Java with no
 * Android dependencies; {@link StampRallyStore} persists it and {@link StampRally} runs it.
 */
public final class StampRallyData {
    /** Point states, stored one character per point. SPUN: no stamp there, but its PokéStop was spun. */
    public static final char PENDING = '0', STAMPED = '1', ALREADY = '2', MISSED = '3', SPUN = '4';
    public static final int NAME_LIMIT = 80;

    public final String id;
    private String name;
    private final double[][] points;
    private final char[] states;
    private long completedAt;

    public StampRallyData(String id, String name, double[][] points, String states, long completedAt) {
        if (id == null || id.isEmpty()) throw new IllegalArgumentException("Missing id");
        if (points == null || points.length == 0) throw new IllegalArgumentException("A tour needs at least one point.");
        if (points.length > GpxCodec.MAX_POINTS) throw new IllegalArgumentException("A tour can have at most " + GpxCodec.MAX_POINTS + " points.");
        this.id = id;
        this.name = validName(name);
        this.points = new double[points.length][];
        for (int i = 0; i < points.length; i++) {
            double[] p = points[i];
            if (p == null || p.length != 2 || !Double.isFinite(p[0]) || !Double.isFinite(p[1]) || Math.abs(p[0]) > 90 || Math.abs(p[1]) > 180)
                throw new IllegalArgumentException("Point " + (i + 1) + " is outside the valid coordinate range.");
            this.points[i] = new double[]{p[0], p[1]};
        }
        this.states = new char[points.length];
        for (int i = 0; i < points.length; i++) {
            char c = states != null && i < states.length() ? states.charAt(i) : PENDING;
            this.states[i] = c == STAMPED || c == ALREADY || c == MISSED || c == SPUN ? c : PENDING;
        }
        this.completedAt = Math.max(0, completedAt);
        if (!complete()) this.completedAt = 0;
    }

    /** Trimmed, non-empty, at most {@link #NAME_LIMIT} characters, no control characters. */
    public static String validName(String name) {
        if (name == null) throw new IllegalArgumentException("Enter a name.");
        name = name.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Enter a name.");
        if (name.length() > NAME_LIMIT) throw new IllegalArgumentException("Names can have at most " + NAME_LIMIT + " characters.");
        for (int i = 0; i < name.length(); i++)
            if (Character.isISOControl(name.charAt(i))) throw new IllegalArgumentException("Use a name without line breaks.");
        return name;
    }

    public synchronized String name() { return name; }
    public synchronized void rename(String value) { name = validName(value); }
    public int size() { return points.length; }
    public double latitude(int i) { return points[i][0]; }
    public double longitude(int i) { return points[i][1]; }
    public synchronized char state(int i) { return states[i]; }
    public synchronized String statesText() { return new String(states); }
    public synchronized long completedAt() { return completedAt; }

    /** Records a point's result; the rally is marked complete (with {@code now}) when no point is left pending. */
    public synchronized void setState(int i, char state, long now) {
        if (i < 0 || i >= states.length) return;
        if (state != PENDING && state != STAMPED && state != ALREADY && state != MISSED && state != SPUN) throw new IllegalArgumentException("Invalid state");
        states[i] = state;
        if (!complete()) completedAt = 0;
        else if (completedAt == 0) completedAt = Math.max(1, now);
    }

    public synchronized void reset() { java.util.Arrays.fill(states, PENDING); completedAt = 0; }

    /** The points as {latitude, longitude}, for reading only. */
    double[][] points() { return points; }

    /**
     * Marks the pending and missed points whose stamp the game already has, and returns how many. {@code stamps}
     * holds {latitude, longitude, 1 when done} for every stamp in the player's collections. A point belongs to
     * the nearest stamp within {@link #STAMP_M}; when that stop is in several collections, all must have it.
     */
    public synchronized int markStamped(double[][] stamps, long now) {
        int found = 0;
        for (int i = 0; i < states.length; i++) {
            if (states[i] != PENDING && states[i] != MISSED) continue;
            double nearest = Double.MAX_VALUE; boolean done = false;
            for (int round = 0; round < 2; round++) for (double[] s : stamps) {
                if (Math.abs(s[0] - points[i][0]) > 0.001) continue;  // about 110 m; skips the exact distance
                double d = distanceM(points[i][0], points[i][1], s[0], s[1]);
                if (round == 0) { nearest = Math.min(nearest, d); done = nearest <= STAMP_M; }
                else if (d <= nearest + SAME_STOP_M && s[2] != 1) done = false;
            }
            if (done) { setState(i, ALREADY, now); found++; }
        }
        return found;
    }
    /** How far a GPX point may be from its stamp stop, and what counts as the same stop in two collections. */
    static final double STAMP_M = 40, SAME_STOP_M = 0.5;

    public synchronized int count(char state) {
        int n = 0;
        for (char c : states) if (c == state) n++;
        return n;
    }
    /** What the stop list shows. STAMPED also covers stops that had their stamp already. */
    public enum Filter {
        ALL("All"), MISSED("Missed"), PENDING("Pending"), STAMPED("Stamped"), SPUN("Spun");
        public final String label;
        Filter(String label) { this.label = label; }
        boolean takes(char state) {
            switch (this) {
                case PENDING: return state == StampRallyData.PENDING;
                case STAMPED: return state == StampRallyData.STAMPED || state == ALREADY;
                case SPUN: return state == StampRallyData.SPUN;
                case MISSED: return state == StampRallyData.MISSED;
                default: return true;
            }
        }
    }
    /** The points a filter shows, in the order of the GPX file. */
    public synchronized int[] stops(Filter filter) {
        int[] out = new int[states.length];
        int n = 0;
        for (int i = 0; i < states.length; i++) if (filter.takes(states[i])) out[n++] = i;
        return java.util.Arrays.copyOf(out, n);
    }
    /** A point's result in words. */
    public static String stateLabel(char state) {
        switch (state) {
            case STAMPED: return "Stamped";
            case ALREADY: return "Already stamped";
            case MISSED: return "Missed";
            case SPUN: return "Spun, no stamp";
            default: return "Pending";
        }
    }
    public synchronized int stamped() { return count(STAMPED) + count(ALREADY); }
    /** Points no longer pending: stamped, spun or missed. */
    public synchronized int visited() { return states.length - count(PENDING); }
    /** Every point has been visited (stamped, already stamped, spun, or missed). */
    public synchronized boolean complete() { return count(PENDING) == 0; }

    /** "40 / 101 visited", plus stamped, spun-without-a-stamp and missed counts, and "Complete". */
    public synchronized String summary() {
        int stamped = stamped(), missed = count(MISSED), spun = count(SPUN);
        return visited() + " / " + states.length + " visited" + (stamped > 0 ? " · " + stamped + " stamped" : "")
            + (spun > 0 ? " · " + spun + " spun" : "") + (missed > 0 ? " · " + missed + " missed" : "") + (complete() ? " · Complete" : "");
    }

    /**
     * The point nearest (lat, lon) still to visit: pending ones, or missed ones when {@code retryMissed}.
     * Points in {@code skip} are left out. -1 when there is none.
     */
    public synchronized int nearest(double lat, double lon, boolean retryMissed, Set<Integer> skip) {
        int best = -1;
        double bestM = Double.MAX_VALUE;
        for (int i = 0; i < states.length; i++) {
            char c = states[i];
            if (c != PENDING && !(retryMissed && c == MISSED)) continue;
            if (skip != null && skip.contains(i)) continue;
            double d = distanceM(lat, lon, points[i][0], points[i][1]);
            if (d < bestM) { bestM = d; best = i; }
        }
        return best;
    }

    /** The point nearest (lat, lon) whatever its state, leaving out {@code skip}; -1 when none is left. */
    public synchronized int nearestAny(double lat, double lon, Set<Integer> skip) {
        int best = -1;
        double bestM = Double.MAX_VALUE;
        for (int i = 0; i < points.length; i++) {
            if (skip != null && skip.contains(i)) continue;
            double d = distanceM(lat, lon, points[i][0], points[i][1]);
            if (d < bestM) { bestM = d; best = i; }
        }
        return best;
    }

    public static String distanceLabel(double metres) {
        return metres >= 100_000 ? String.format(java.util.Locale.US, "%,d km", Math.round(metres / 1000)) : metres >= 1000 ? String.format(java.util.Locale.US, "%.1f km", metres / 1000) : Math.round(metres) + " m";
    }
    public static double distanceM(double lat1, double lon1, double lat2, double lon2) {
        double k = Math.PI / 180, dlat = (lat2 - lat1) * k, dlon = (lon2 - lon1) * k;
        double a = Math.sin(dlat / 2) * Math.sin(dlat / 2) + Math.cos(lat1 * k) * Math.cos(lat2 * k) * Math.sin(dlon / 2) * Math.sin(dlon / 2);
        return 2 * 6371000.0 * Math.asin(Math.sqrt(Math.min(1, a)));
    }
}
