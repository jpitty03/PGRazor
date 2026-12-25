package dev.pgrazor;

import android.os.SystemClock;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** One foreground panel owns one clock. Never queue a backlog of missed steps. */
final class MotionLoop implements Runnable {
    private static final long TICK_MS = 100, INPUT_TTL_MS = 500, STALL_MS = 3000;
    private final Thread uiThread = Thread.currentThread();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "pgrazor-motion");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean closed;
    private long uiAt, uiGeneration = -1;
    private long lastTick, lastLog, lastPositionCheck, nextTrace, nextWarning;
    private String lastPosition = "";
    private boolean stalled;

    void start() {
        uiAt = lastTick = SystemClock.elapsedRealtime();
        timer.scheduleWithFixedDelay(this, TICK_MS, TICK_MS, TimeUnit.MILLISECONDS);
    }

    void close() {
        // Fence the final step before the activity can detach or its replacement can start.
        synchronized (Control.engine) { closed = true; }
        timer.shutdown();
    }

    void uiUpdated() {
        synchronized (Control.engine) {
            uiAt = SystemClock.elapsedRealtime();
            uiGeneration = Control.engine.routeGeneration();
        }
    }

    @Override public void run() {
        if (closed) return;
        try {
            Control.checkLease();
            step(SystemClock.elapsedRealtime());
        } catch (RuntimeException error) {
            // An uncaught exception would silently cancel all future scheduled runs.
            warn(SystemClock.elapsedRealtime(), "failed=" + error.getClass().getSimpleName());
        }
    }

    void step(long now) {
        MotionEngine engine = Control.engine;
        long elapsed = now - lastTick;
        lastTick = now;
        long uiAge;
        MotionEngine.RouteProgress before, after;
        double lat, lon;
        boolean enabled;
        synchronized (engine) {
            if (closed) return;
            uiAge = now - uiAt;
            // Joystick input changes the generation on every sample. Only destination walks
            // need to match the generation approved by their controller.
            boolean currentInput = uiAge <= INPUT_TTL_MS && (!engine.walking || uiGeneration == engine.routeGeneration());
            before = engine.walking ? engine.routeProgress() : null;
            boolean allowed = Control.motionAllowed();
            boolean recording = Control.recorder.active();
            if (recording && !allowed) Control.recorder.finish("Recording ended when location controls became unavailable.");
            if (allowed && !OneShotAutomation.birdPausesWalk() && (currentInput || Control.ownsAutoWalk())) {
                // MotionEngine limits any single step to 250 ms, including after device sleep.
                double fromLat = engine.latitude, fromLon = engine.longitude;
                engine.step(elapsed / 1000.0);
                if (recording) Control.recorder.sample(fromLat, fromLon, engine.latitude, engine.longitude);
            }
            after = before == null ? null : engine.routeProgress();
            lat = engine.latitude;
            lon = engine.longitude;
            enabled = engine.enabled;
        }
        // Keep logging, file I/O and stack inspection outside the engine lock.
        if (closed) return;
        if (before != null) {
            if (elapsed >= 1000) warn(now, "step delayed ms=" + elapsed + " uiAgeMs=" + uiAge);
            if (after.total > 1 && after.visited > before.visited)
                Control.event("route-progress", "visited=" + after.visited + "/" + after.total);
            if (!after.active && after.total > 0 && after.visited == after.total) {
                Control.event(after.total > 1 ? "route-completed" : "walk-arrived",
                    String.format(Locale.US, "lat=%.7f lon=%.7f; holding destination", lat, lon));
                Control.saveState();
            }
        }
        if (before != null || stalled) checkUi(now, uiAge);
        Control.checkpoint(now);
        if (enabled && now - lastPositionCheck >= 5000) {
            lastPositionCheck = now;
            String where = String.format(Locale.US, "lat=%.7f lon=%.7f speed=%.3f walking=%s idleWalking=%s",
                lat, lon, engine.metersPerSecond(), engine.walking, engine.idleWalkingActive());
            if (!where.equals(lastPosition) || now - lastLog >= 60000) {
                lastLog = now;
                lastPosition = where;
                Control.event("position", where + " reads=" + Control.latitudeReads + "/" + Control.longitudeReads);
            }
        }
    }

    private void warn(long now, String message) {
        if (now < nextWarning) return;
        nextWarning = now + 10000;
        Control.event("motion-clock", message);
    }

    private void checkUi(long now, long age) {
        if (age < STALL_MS) {
            if (stalled) Control.event("motion-ui", "UI updates resumed");
            stalled = false;
        } else if (!stalled && now >= nextTrace) {
            stalled = true;
            nextTrace = now + 30000;
            StringBuilder message = new StringBuilder("UI update overdue ms=").append(age);
            StackTraceElement[] frames = uiThread.getStackTrace();
            for (int i=0; i<Math.min(12, frames.length); i++) message.append(" | ").append(frames[i]);
            Control.event("motion-ui", message.toString());
        }
    }
}
