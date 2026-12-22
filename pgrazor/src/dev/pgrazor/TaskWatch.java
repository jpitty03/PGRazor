package dev.pgrazor;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Turns "what runs now" into finished runs: when each task began and ended, its last status, and what the
 * account gained meanwhile. Pure Java; the caller gives the time and the readings, once every refresh.
 */
final class TaskWatch {
    /** A task may be gone for a moment between two steps. */
    static final long GONE_MS = 3000;
    /** Shorter runs are a mistaken tap, not worth a report. */
    static long minMs = 20_000;
    /** Readings come about once a minute; a run waits this long for the one after its end. */
    static final long READING_MS = 90_000;
    static final long FULL_MS = 60_000;

    static final class Run {
        final String name; final long startedAt;
        long endedAt; String status = "";
        /** Gains by {@link SessionStatsHistory} index, or null while nothing is known. */
        double[] gain;
        private double[] base; private long measuredAt, fullSince;
        private boolean ended, fullTold;
        Run(String name, long startedAt) { this.name = name; this.startedAt = startedAt; endedAt = startedAt; }
        long duration() { return endedAt - startedAt; }
    }
    /** What one tick found. */
    static final class News {
        /** Just ended; its numbers may still change. */
        final List<Run> ended = new ArrayList<>();
        /** Complete, ready to be stored. */
        final List<Run> closed = new ArrayList<>();
        /** Still running, but waiting because the bag or the storage is full; told once for each run. */
        final List<Run> full = new ArrayList<>();
    }

    private final Map<String, Run> open = new LinkedHashMap<>();
    private final List<Run> waiting = new ArrayList<>();

    /**
     * @param running name to status of each running task
     * @param result the last word of a task that ended, or an empty text
     * @param reading lifetime counters read at {@code readAt}, or null
     */
    News tick(Map<String, String> running, Function<String, String> result, long now, double[] reading, long readAt) {
        News news = new News();
        for (Map.Entry<String, String> e : running.entrySet()) {
            Run run = open.get(e.getKey());
            if (run == null) {
                open.put(e.getKey(), run = new Run(e.getKey(), now));
                if (reading != null && now - readAt <= READING_MS) run.base = reading;
            }
            run.endedAt = now; run.status = e.getValue();
            if (!full(run.status)) run.fullSince = 0;
            else if (run.fullSince == 0) run.fullSince = now;
            else if (!run.fullTold && now - run.fullSince >= FULL_MS) { run.fullTold = true; news.full.add(run); }
        }
        for (Iterator<Run> it = open.values().iterator(); it.hasNext(); ) {
            Run run = it.next();
            measure(run, reading, readAt);
            if (running.containsKey(run.name) || now - run.endedAt < GONE_MS) continue;
            it.remove();
            if (run.duration() < minMs) continue;
            String last = result.apply(run.name);
            if (last != null && !last.isEmpty()) run.status = last;
            run.ended = true; news.ended.add(run); waiting.add(run);
        }
        for (Iterator<Run> it = waiting.iterator(); it.hasNext(); ) {
            Run run = it.next();
            measure(run, reading, readAt);
            if (run.measuredAt < run.endedAt && now - run.endedAt < READING_MS) continue;
            it.remove(); news.closed.add(run);
        }
        return news;
    }
    private static void measure(Run run, double[] reading, long readAt) {
        // The first reading after the end is the last one that counts.
        if (reading == null || readAt < run.startedAt || readAt <= run.measuredAt || run.ended && run.measuredAt >= run.endedAt) return;
        run.measuredAt = readAt;
        if (run.base == null) { if (!run.ended) run.base = reading; return; }
        double[] gain = new double[Math.min(reading.length, run.base.length)];
        for (int i = 0; i < gain.length; i++) gain[i] = Math.max(0, reading[i] - run.base[i]);
        run.gain = gain;
    }
    static boolean full(String status) {
        String s = status.toLowerCase(java.util.Locale.ROOT);
        return s.contains("bag is full") || s.contains("storage is full") || s.contains("bag full") || s.contains("storage full");
    }
    /** The runs under way, for the list and for a report after a crash. */
    List<Run> open() {
        List<Run> out = new ArrayList<>(waiting);
        for (Run r : open.values()) if (r.duration() >= minMs) out.add(r);
        return out;
    }
}
