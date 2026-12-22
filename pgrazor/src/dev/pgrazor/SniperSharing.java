package dev.pgrazor;

/** One Sniper run. Times are elapsedRealtime milliseconds, independent of the game clock. */
final class SniperSharing {
    static final long RETRY = 30_000L, GRACE = 180_000L, MAX_WAIT = 12 * 60_000L;
    private long nextCheck, deadline, limit;
    private boolean verified, waitingForShare;

    static boolean ready(boolean enabled, boolean noticed, boolean stopped) {
        return enabled && noticed && !stopped;
    }

    static boolean sniperRoute(String path) {
        return "/v1/sniper/feed".equals(path) || "/v1/sniper/encounters".equals(path);
    }

    static long retryAfter(String seconds) {
        if (seconds == null) return 0;
        try { return Math.min(86400L, Math.max(0L, Long.parseLong(seconds.trim()))) * 1000L; }
        catch (NumberFormatException ignored) { return 0; }
    }

    boolean allowed() { return verified; }
    boolean waitingForShare() { return waitingForShare; }

    String stopReason(long now, long liveRetryAt) {
        long delay = Math.max(nextCheck, waitingForShare ? liveRetryAt : 0) - now;
        if (delay > RETRY) return "Try again in " + ((delay + 59_999) / 60_000) + " min.";
        return waitingForShare ? "Check Live map sharing and try again." : "Could not check Shiny Sniper access.";
    }

    void accepted() {
        verified = true;
        waitingForShare = false;
        nextCheck = deadline = limit = 0;
    }

    // A transient network error cannot clear a previous refusal.
    void defer(long now, long retryMs, boolean shareFirst) {
        verified = false;
        if (deadline == 0 || (shareFirst && !waitingForShare)) {
            limit = now + MAX_WAIT;
            deadline = now + GRACE;
        }
        waitingForShare |= shareFirst;
        nextCheck = now + Math.max(RETRY, retryMs);
        if (retryMs > RETRY) extend(nextCheck);
    }

    private void extend(long retryAt) {
        deadline = Math.min(limit, Math.max(deadline, retryAt + 2 * RETRY));
    }

    enum Action { STOP, WAIT, CHECK, CONTINUE }

    Action action(long now, long liveRetryAt) {
        if (verified) return Action.CONTINUE;
        // Registration, event upload and Discord linking have independent backoffs.
        if (waitingForShare && liveRetryAt > now) extend(liveRetryAt);
        long due = waitingForShare ? Math.max(nextCheck, liveRetryAt) : nextCheck;
        if (deadline != 0 && (now >= deadline || due > limit)) return Action.STOP;
        return now < due ? Action.WAIT : Action.CHECK;
    }
}
