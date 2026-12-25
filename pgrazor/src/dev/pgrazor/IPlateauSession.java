package dev.pgrazor;

/** Main-thread writes, also read by Sniper. Deadlines use elapsed time, independent of the wall clock. */
final class IPlateauSession {
    static final String SIGN_IN = "Sign in under Feeds → iPlateau";
    private volatile long generation, nextRead;
    private volatile boolean connected;
    private volatile String message = SIGN_IN;
    private volatile IPlateauData latest;

    long generation() { return generation; }
    boolean connected() { return connected; }
    String message() { return message; }
    boolean due(long elapsed) { return elapsed >= nextRead; }
    IPlateauData latest(long elapsed) { return due(elapsed) ? null : latest; }

    // A specific displayed encounter keeps its location until despawn. The shorter
    // polling deadline still applies to new Sniper candidates.
    IPlateauData.Spawn pin(String id, long now) {
        IPlateauData data = latest;
        return connected && data != null ? data.find(id, now) : null;
    }

    boolean begin(long requestedGeneration, long elapsed) {
        // A refresh posted by the worker before sign-out must not reconnect the old session.
        if (requestedGeneration != generation || !due(elapsed)) return false;
        message = connected ? "Refreshing Hundo Monitor…" : "Checking iPlateau access…";
        return true;
    }

    void accept(IPlateauData data, long elapsed) {
        latest = data;
        nextRead = elapsed + data.refreshMs;
        message = data.stale ? "Waiting for fresh data" : "Hundo Monitor connected";
        connected = true;
    }

    void retryLater(int code, long retryMs, long elapsed) {
        latest = null;
        nextRead = elapsed + Math.max(60000L, retryMs);
        message = code == 429 ? "Rate limited · retrying later" : "Monitor unavailable · retrying later";
    }

    void disconnect(String reason) {
        connected = false;
        latest = null;
        nextRead = 0;
        message = reason;
        generation++;
    }
}
