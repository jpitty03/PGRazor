package dev.pgrazor;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.TreeMap;

/**
 * Daily Zygarde Cell confirmations, counted only from the player's own taps: a Cell appears on screen
 * during an in-game Route walk, the player taps it in game, then confirms here. The app cannot observe
 * the in-game tap itself (no Cell signal is read anywhere), so nothing is ever auto-counted. One
 * confirmation = one Cell. Days are calendar days in the given zone; only the last {@link #KEEP_DAYS}
 * days are kept. Pure: no Android, no clock of its own.
 */
final class DailyCells {
    static final int GOAL = 3;
    static final int KEEP_DAYS = 30;
    private static final int MAX_DAY = 100;
    private static final long DAY_MS = 24L * 60 * 60 * 1000;

    private final TreeMap<String, Integer> counts = new TreeMap<>();

    static String dayKey(long ms, TimeZone zone) {
        return format(ms, zone);
    }

    private static String format(long ms, TimeZone zone) {
        SimpleDateFormat day = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        day.setTimeZone(zone);
        day.setLenient(false);
        return day.format(new Date(ms));
    }

    private static boolean validDay(String day) {
        if (day == null || !day.matches("\\d{4}-\\d{2}-\\d{2}")) return false;
        try {
            SimpleDateFormat parse = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            parse.setLenient(false);
            parse.setTimeZone(TimeZone.getTimeZone("GMT"));
            return day.equals(format(parse.parse(day).getTime(), TimeZone.getTimeZone("GMT")));
        } catch (ParseException bad) {
            return false;
        }
    }

    private void prune(long nowMs, TimeZone zone) {
        String cutoff = format(nowMs - (KEEP_DAYS - 1) * DAY_MS, zone);
        counts.keySet().removeIf(day -> day.compareTo(cutoff) < 0);
    }

    /** Records one player-confirmed Cell for the day containing {@code nowMs}. */
    void record(long nowMs, TimeZone zone) {
        prune(nowMs, zone);
        String day = format(nowMs, zone);
        int n = counts.getOrDefault(day, 0);
        if (n < MAX_DAY) counts.put(day, n + 1);
    }

    int count(long nowMs, TimeZone zone) {
        return counts.getOrDefault(format(nowMs, zone), 0);
    }

    boolean goalMet(long nowMs, TimeZone zone) {
        return count(nowMs, zone) >= GOAL;
    }

    String line(long nowMs, TimeZone zone) {
        int n = count(nowMs, zone);
        return "Zygarde Cells today: " + n + " of " + GOAL + " goal"
            + (n >= GOAL ? " reached" : "") + " (confirmed by you).";
    }

    String save() {
        StringBuilder out = new StringBuilder();
        for (java.util.Map.Entry<String, Integer> e : counts.entrySet()) {
            if (out.length() > 0) out.append(';');
            out.append(e.getKey()).append('=').append(e.getValue());
        }
        return out.toString();
    }

    /** Loads saved counts, skipping malformed entries and pruning days outside the retention window. */
    void load(String saved, long nowMs, TimeZone zone) {
        counts.clear();
        if (saved != null) {
            for (String part : saved.split(";")) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String day = part.substring(0, eq);
                if (!validDay(day)) continue;
                try {
                    int n = Integer.parseInt(part.substring(eq + 1));
                    if (n > 0) counts.put(day, Math.min(n, MAX_DAY));
                } catch (NumberFormatException bad) {
                    // skip malformed entry
                }
            }
        }
        prune(nowMs, zone);
    }
}
