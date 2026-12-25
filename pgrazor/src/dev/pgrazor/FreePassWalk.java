package dev.pgrazor;

/** One optional trip per daily pass step. EzDailies owns this state under its controller lock. */
final class FreePassWalk {
    enum State { WAIT, SKIP, RETRY }
    private long originGeneration, owned, arrivedAt, lastProgress;
    private double lat, lon, remaining;
    private int limit;
    private boolean offered, pending;
    String status;

    void clear(MotionEngine engine) {
        if (owned != 0) engine.stopRoute(owned);
        owned = 0;
        arrivedAt = 0;
        offered = pending = false;
    }

    void begin(MotionEngine engine) {
        clear(engine);
        synchronized (engine) {
            boolean manual = !engine.idleWalkingActive() && engine.metersPerSecond() > 0;
            originGeneration = engine.walking || manual ? -1 : engine.routeGeneration();
        }
    }

    boolean pending() { return pending; }

    boolean offer(int meters, double latitude, double longitude) {
        if (offered || meters <= 0 || !Double.isFinite(latitude) || !Double.isFinite(longitude)
                || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) return false;
        offered = pending = true;
        lat = latitude;
        lon = longitude;
        limit = meters;
        return true;
    }

    private State skip(String reason) { status = reason; return State.SKIP; }

    State tick(MotionEngine engine, long now, boolean allowed) {
        synchronized (engine) {
            if (!allowed || !engine.enabled || engine.speedKmh <= 0) return skip("walking unavailable or paused");
            if (owned == 0) {
                if (engine.routeGeneration() != originGeneration || engine.walking) return skip("movement changed");
                double meters = AutoWalkPlanner.meters(engine.latitude, engine.longitude, lat, lon);
                if (!Double.isFinite(meters) || meters < 1) return skip("gym location unavailable or already reached");
                if (meters > limit) return skip("nearest raid is " + (int)Math.ceil(meters) + " m away (limit " + limit + " m)");
                engine.walkRoute(new double[][]{{lat, lon}});
                owned = engine.routeGeneration();
                lastProgress = now;
                remaining = meters;
            }
            if (engine.routeGeneration() != owned) return skip("movement changed");
            MotionEngine.RouteProgress progress = engine.routeProgress();
            if (progress.active) {
                if (progress.remainingMeters < remaining) {
                    remaining = progress.remainingMeters;
                    lastProgress = now;
                }
                if (now - lastProgress > 30000) return skip("walk stalled");
                status = "walking to the gym (" + (int)Math.ceil(remaining) + " m left)";
                return State.WAIT;
            }
            if (progress.visited != 1 || AutoWalkPlanner.meters(engine.latitude, engine.longitude, lat, lon) > 1)
                return skip("walk interrupted");
            // Let the game receive the new location before retrying once.
            if (arrivedAt == 0) arrivedAt = now;
            status = "waiting for location to update";
            if (now - arrivedAt < 3000) return State.WAIT;
            pending = false;
            status = "collecting at the gym";
            return State.RETRY;
        }
    }
}
