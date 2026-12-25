package dev.pgrazor;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

final class MapTileRetry {
    private static final long[] DELAYS = {2_000, 8_000, 30_000};
    private static final class Failure {
        int attempts;
        long until;
    }
    private final Map<String,Failure> failed = new HashMap<>();

    void fail(String key, long now, boolean temporary) {
        Failure state = failed.computeIfAbsent(key, k -> new Failure());
        state.until = temporary && state.attempts < DELAYS.length
            ? now + DELAYS[state.attempts++] : Long.MAX_VALUE;
    }

    long next(String key) {
        Failure state = failed.get(key);
        return state == null ? 0 : state.until;
    }

    void success(String key) { failed.remove(key); }
    void retain(Set<String> visible) { failed.keySet().retainAll(visible); }
    void reset() { failed.clear(); }

    static long retryDelay(String seconds, long date, long now) {
        if (seconds != null) {
            try { return Math.max(1, Math.min(3600, Long.parseLong(seconds.trim()))) * 1000; }
            catch (NumberFormatException ignored) {}
        }
        return date > now ? Math.min(3_600_000, date - now) : 60_000;
    }
}
