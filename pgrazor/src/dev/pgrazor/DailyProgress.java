package dev.pgrazor;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.TreeMap;

/** Completed EZ Dailies steps by profile and local date. Guarded by EzDailies.LOCK. */
final class DailyProgress {
    // UTC-12 through UTC+14 can span three calendar dates at once.
    private static final int DAYS_KEPT = 3;
    private final Map<String, TreeMap<String, Integer>> byAccount = new TreeMap<>();

    static String localDay(double latitude, double longitude, long now) {
        try {
            String zone = LocalTimeClock.known(TimeZoneLookup.zoneId(latitude, longitude));
            if (zone != null) return Instant.ofEpochMilli(now).atZone(ZoneId.of(zone)).toLocalDate().toString();
        } catch (IllegalArgumentException | DateTimeException invalid) {
            // Unknown coordinates or missing time-zone data cannot establish a completion day.
        }
        return "";
    }

    int mask(String account, String day) {
        Map<String, Integer> days = byAccount.get(account);
        return days == null ? 0 : days.getOrDefault(day, 0);
    }

    boolean isDone(String account, String day, int bit) {
        return (mask(account, day) & bit) != 0;
    }

    void mark(String account, String day, int bits) {
        if (day.isEmpty() || bits == 0) return;
        TreeMap<String, Integer> days = byAccount.computeIfAbsent(account, key -> new TreeMap<>());
        days.merge(day, bits, (a, b) -> a | b);
        while (days.size() > DAYS_KEPT) days.pollFirstEntry();
    }

    void reset(String account, String day) {
        Map<String, Integer> days = byAccount.get(account);
        if (days == null) return;
        days.remove(day);
        if (days.isEmpty()) byAccount.remove(account);
    }

    // Keep the existing id=yyyy-MM-dd:mask format. An account can now have multiple dates.
    void read(String serialized, int allowed) {
        byAccount.clear();
        for (String entry : serialized.split(",")) {
            int eq = entry.indexOf('='), colon = entry.lastIndexOf(':');
            if (eq <= 0 || colon != eq + 11) continue;
            try {
                String day = LocalDate.parse(entry.substring(eq + 1, colon)).toString();
                int bits = Integer.parseInt(entry.substring(colon + 1));
                if (bits > 0) mark(entry.substring(0, eq), day, bits & allowed);
            } catch (NumberFormatException | DateTimeException invalid) {
                // A bad entry must not discard other accounts' records.
            }
        }
    }

    String serialize() {
        StringBuilder out = new StringBuilder();
        byAccount.forEach((account, days) -> days.forEach((day, bits) -> {
            if (out.length() > 0) out.append(',');
            out.append(account).append('=').append(day).append(':').append(bits);
        }));
        return out.toString();
    }
}
