package dev.pgrazor;

/** A single Shiny Sniper leg. MotionEngine retains the generation on arrival, even for a zero-length walk. */
final class ShundoWalk {
    enum State { WALKING, ARRIVED, EXPIRED, INTERRUPTED }

    private final long generation;
    private final long expiresAt;

    ShundoWalk(long generation, long expiresAt) {
        this.generation = generation;
        this.expiresAt = expiresAt;
    }

    static boolean reachable(double km, double speedKmh, long now, long expiresAt, long reserveMs) {
        if (km == 0) return true;
        if (speedKmh <= 0) return false;
        return expiresAt <= 0 || km * 3_600_000 / speedKmh <= expiresAt - now - reserveMs;
    }

    State state(MotionEngine engine, long now) {
        synchronized (engine) {
            if (engine.routeGeneration() != generation) return State.INTERRUPTED;
            if (expiresAt > 0 && now >= expiresAt) return State.EXPIRED;
            if (!engine.walking) return State.ARRIVED;
            // A speed of zero pauses the route. A paused spawn can still expire.
            if (engine.speedKmh > 0 && !reachable(engine.routeProgress().remainingMeters / 1000,
                    engine.speedKmh, now, expiresAt, 0)) return State.EXPIRED;
            return State.WALKING;
        }
    }

    void cancel(MotionEngine engine) {
        engine.stopRoute(generation);
    }
}
