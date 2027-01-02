package dev.pgrazor;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/** One per read endpoint, shared by all screens and Sniper. Never stores account data or responses. */
final class FeedCooldown {
    private static final long DAY_MS = 86_400_000L;
    private long until = Long.MIN_VALUE;

    static long now() { return System.nanoTime() / 1_000_000L; }

    synchronized long remaining(long now) { return now >= until ? 0 : until - now; }

    synchronized void defer(long now, long delay) {
        if (delay > 0) until = Math.max(until, now + Math.min(delay, DAY_MS));
    }

    static long retryAfter(String header) {
        if (header == null) return 0;
        String value = header.trim();
        try {
            return Math.min(86400L, Math.max(0L, Long.parseLong(value))) * 1000L;
        } catch (NumberFormatException ignored) {
            try {
                long time = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
                return Math.max(0, Math.min(DAY_MS, time - System.currentTimeMillis()));
            } catch (DateTimeParseException | ArithmeticException invalid) { return 0; }
        }
    }
}
