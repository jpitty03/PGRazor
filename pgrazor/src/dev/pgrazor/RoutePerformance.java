package dev.pgrazor;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Private history of finished runs: in-game Route automation ({@link #MODE_ROUTE}) and user/GPX loops
 * ({@link #MODE_GPX_LOOP}). Pure Java: one entry per run, measured
 * from the game's own lifetime counters over the run window ({@link SessionStatsHistory}); nothing is
 * inferred. A run whose counters could not be measured is kept with its counters unknown, and a run
 * stopped early is kept as incomplete. Entries are pruned after {@link #KEEP_MS} and capped.
 */
public final class RoutePerformance {
    static final long KEEP_MS = 90L * 24 * 3600 * 1000;
    static final int MAX_ENTRIES = 200;
    /** A confirmed in-game Route automation run (the existing recorded kind). */
    static final int MODE_ROUTE = 0;
    /** A user/GPX loop walked via auto-walk; completion is never confirmed by the game, so entries stay incomplete. */
    static final int MODE_GPX_LOOP = 1;

    public static final class Entry {
        public final long startedAtMs, endedAtMs;
        public final boolean complete;
        public final int completions;
        public final int mode;
        /** Measured counter deltas over the run; -1 when not measured. */
        public final long caught, xp, dustEarned, dustSpent, kmMilli;
        /** How much of the run window the counter history covers; 0 when not measured. */
        public final long coveredMs;
        public final boolean measured;

        Entry(long startedAtMs, long endedAtMs, boolean complete, int completions, int mode,
              long caught, long xp, long dustEarned, long dustSpent, long kmMilli, long coveredMs, boolean measured) {
            this.startedAtMs = startedAtMs; this.endedAtMs = endedAtMs; this.complete = complete;
            this.completions = completions; this.mode = mode; this.caught = caught; this.xp = xp;
            this.dustEarned = dustEarned; this.dustSpent = dustSpent; this.kmMilli = kmMilli;
            this.coveredMs = coveredMs; this.measured = measured;
        }

        boolean valid() {
            return startedAtMs > 0 && endedAtMs >= startedAtMs && completions >= 0
                && (mode == MODE_ROUTE || mode == MODE_GPX_LOOP)
                && caught >= -1 && xp >= -1 && dustEarned >= -1 && dustSpent >= -1 && kmMilli >= -1 && coveredMs >= 0;
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    /** Builds the entry for a finished run. A null change means the counters were not measured. */
    static Entry make(long startedAtMs, long endedAtMs, boolean complete, int completions, int mode,
                      SessionStatsHistory.Change change) {
        if (change == null)
            return new Entry(startedAtMs, endedAtMs, complete, completions, mode, -1, -1, -1, -1, -1, 0, false);
        return new Entry(startedAtMs, endedAtMs, complete, completions, mode,
            Math.round(change.get(SessionStatsHistory.CAUGHT)), Math.round(change.get(SessionStatsHistory.XP)),
            Math.round(change.get(SessionStatsHistory.DUST)), Math.round(change.get(SessionStatsHistory.DUST_SPENT)),
            Math.round(change.get(SessionStatsHistory.KM) * 1000), change.coveredMs, true);
    }

    synchronized boolean record(Entry entry) {
        if (entry == null || !entry.valid()) return false;
        prune(entry.endedAtMs);
        entries.add(entry);
        while (entries.size() > MAX_ENTRIES) entries.remove(0);
        return true;
    }

    synchronized List<Entry> entries() { return new ArrayList<>(entries); }

    synchronized void clear() { entries.clear(); }

    private void prune(long now) {
        long cutoff = now - KEEP_MS;
        for (Iterator<Entry> it = entries.iterator(); it.hasNext();) if (it.next().endedAtMs < cutoff) it.remove();
    }

    synchronized String save() {
        StringBuilder out = new StringBuilder();
        for (Entry e : entries) {
            if (out.length() > 0) out.append(';');
            out.append(e.startedAtMs).append('|').append(e.endedAtMs).append('|').append(e.complete ? 1 : 0)
               .append('|').append(e.completions).append('|').append(e.caught).append('|').append(e.xp)
               .append('|').append(e.dustEarned).append('|').append(e.dustSpent).append('|').append(e.kmMilli)
               .append('|').append(e.coveredMs).append('|').append(e.measured ? 1 : 0)
               .append('|').append(e.mode);
        }
        return out.toString();
    }

    synchronized void load(String text, long now) {
        entries.clear();
        if (text == null || text.isEmpty()) return;
        for (String line : text.split(";", -1)) {
            String[] p = line.split("\\|", -1);
            if (p.length != 11 && p.length != 12) continue; // 11-field lines predate the mode field
            try {
                Entry e = new Entry(Long.parseLong(p[0]), Long.parseLong(p[1]), "1".equals(p[2]),
                    Integer.parseInt(p[3]), p.length == 12 ? Integer.parseInt(p[11]) : MODE_ROUTE,
                    Long.parseLong(p[4]), Long.parseLong(p[5]), Long.parseLong(p[6]),
                    Long.parseLong(p[7]), Long.parseLong(p[8]), Long.parseLong(p[9]), "1".equals(p[10]));
                if (e.valid()) entries.add(e);
            } catch (NumberFormatException malformed) { /* skip the line */ }
        }
        prune(now);
        while (entries.size() > MAX_ENTRIES) entries.remove(0);
    }

    /** One-line player-facing summary; unknown counters and partial measurement are stated, never hidden. */
    static String summary(Entry e) {
        StringBuilder out = new StringBuilder(e.mode == MODE_GPX_LOOP ? "GPX loop" : "In-game route");
        out.append(" · ").append(e.complete ? "Completed" : "Incomplete");
        out.append(" · ").append(e.completions).append(e.completions == 1 ? " route" : " routes");
        out.append(" · ").append(duration(e.endedAtMs - e.startedAtMs));
        if (!e.measured) {
            out.append(" · counters not measured");
        } else {
            out.append(" · ").append(e.caught).append(" caught · ")
               .append(String.format(Locale.US, "%.1f km", e.kmMilli / 1000.0))
               .append(" · ").append(e.xp).append(" XP · ").append(e.dustEarned).append(" dust earned");
            if (e.dustSpent > 0) out.append(" (").append(e.dustSpent).append(" spent)");
            if (e.coveredMs < e.endedAtMs - e.startedAtMs) out.append(" · measured part only");
        }
        return out.toString();
    }

    private static String duration(long ms) {
        long s = Math.max(0, ms) / 1000;
        if (s >= 3600) return String.format(Locale.US, "%dh %02dm", s / 3600, (s % 3600) / 60);
        if (s >= 60) return String.format(Locale.US, "%dm %02ds", s / 60, s % 60);
        return s + "s";
    }
}
