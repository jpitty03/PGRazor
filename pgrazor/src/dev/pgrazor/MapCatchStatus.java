package dev.pgrazor;

import java.util.HashMap;
import java.util.Map;

/**
 * Transient map-catch feedback for several catches at once, and the running count of quick catches.
 * A lost terminal event cannot leave a permanent busy badge.
 */
final class MapCatchStatus {
    /** Catches this close together count as one streak, and how long its count stays up after the last. */
    static final long STREAK_MS = 4000, STREAK_SHOWN_MS = 2500;
    private static final long RUNNING_MS = 20000;
    private final Map<String, Long> running = new HashMap<>();
    private String label = "";
    private long expires, lastCaught;
    private int streak;
    synchronized void clear() { running.clear(); label = ""; expires = 0; lastCaught = 0; streak = 0; }
    synchronized void event(String phase, int result, long now) { event("", phase, result, now); }
    synchronized void event(String id, String phase, int result, long now) {
        switch (phase) {
            case "queued": label = "WAIT"; expires = now + 8000; break;
            case "tap": case "encounter": case "berry": case "berry-result": case "throw":
                run(id, "CATCH", now); break;
            case "catch-result":
                if (result == 1) {
                    streak = lastCaught > 0 && now - lastCaught <= STREAK_MS ? streak + 1 : 1;
                    lastCaught = now; finish(id, "CAUGHT", now);
                } else if (result == 3) finish(id, "FLED", now);
                else if (result == 2 || result == 4) run(id, "RETRY", now);
                else finish(id, "STOPPED", now);
                break;
            // After its catch-result this only says the transfer rules have the Pokemon.
            case "caught": if (running.containsKey(id)) finish(id, "CAUGHT", now); break;
            case "fled": finish(id, "FLED", now); break;
            case "stopped": case "gone": case "not-caught": finish(id, "STOPPED", now); break;
            // Nothing to throw: say so, and a little longer, instead of a bare STOPPED.
            case "no-balls": finish(id, "NO BALLS", now); expires = now + 3000; break;
            default: break; // Readiness, fallback and duplicate taps cannot start or prolong a catch.
        }
    }
    private void run(String id, String value, long now) { running.put(id, now + RUNNING_MS); label = value; expires = now + RUNNING_MS; }
    private void finish(String id, String value, long now) { running.remove(id); label = value; expires = now + 1500; }
    private boolean anyRunning(long now) { running.values().removeIf(until -> now >= until); return !running.isEmpty(); }
    synchronized String label(long now) {
        if (streak(now) >= 2 && now - lastCaught < STREAK_SHOWN_MS) return "×" + streak;
        if (now < expires) return label;
        return anyRunning(now) ? "CATCH" : "";
    }
    /** How many Pokemon the current run of quick catches has caught; 0 when the last catch is too long ago. */
    synchronized int streak(long now) { return lastCaught > 0 && now - lastCaught <= STREAK_MS ? streak : 0; }
    /** A tapped Pokemon is being caught right now (not merely waiting, and not finished). */
    synchronized boolean catching(long now) { return anyRunning(now); }
}
