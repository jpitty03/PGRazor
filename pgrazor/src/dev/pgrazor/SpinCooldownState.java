package dev.pgrazor;

import java.util.Locale;

/**
 * Pure Java state machine for the 24-hour PokéStop spin limit and cooldown routine.
 * Tracks entry into cooldown at {@code limit}, hysteresis exit once {@code rotation} spins
 * refresh (down to {@code limit - rotation}) and/or {@code minWaitMinutes} elapses, and
 * conservative stale-reading handling.
 */
public final class SpinCooldownState {
    /** Matches {@code Control.VGP_POWER_SPOTS}; kept local so pure tests need not load Control. */
    public static final int LANE_POWER_SPOTS = 8;

    private boolean coolingDown;
    private boolean waitingForStats;
    private long pausedAtWallMs;
    private long pausedAtMonoMs;
    private long pausedAtStops;
    private long waitRemainingMs;
    private long resumeEtaWallMs = -1L;
    private long earliestSpinWallMs = -1L;
    private int activeLimit = -1;
    private String activeConfigKey = "";
    private double rearmLifetimeStops = -1.0;
    private long sessionSerial;
    private long currentStops24h = -1L;

    public synchronized void reset() {
        coolingDown = false;
        waitingForStats = false;
        pausedAtWallMs = 0L;
        pausedAtMonoMs = 0L;
        pausedAtStops = 0L;
        waitRemainingMs = 0L;
        resumeEtaWallMs = -1L;
        earliestSpinWallMs = -1L;
        activeLimit = -1;
        activeConfigKey = "";
        rearmLifetimeStops = -1.0;
        currentStops24h = -1L;
    }

    /**
     * Evaluates the spin-limit state for one tick.
     *
     * @return true while spinning must be paused because the spin cooldown is active.
     */
    public synchronized boolean evaluate(
            long wallNowMs,
            long monoNowMs,
            SpinCooldownPreferences prefs,
            boolean vgpEnabled,
            boolean fresh,
            long stops24h,
            double latestLifetimeStops,
            SessionStatsHistory.SpinRefreshEstimate estimate) {
        if (prefs == null || !prefs.enabled || !vgpEnabled) {
            reset();
            return false;
        }
        String cfgKey = prefs.limit + ":" + prefs.rotation + ":" + prefs.minWaitMinutes;
        if (!fresh) {
            if (coolingDown) {
                long minWaitMs = prefs.minWaitMs();
                long elapsed = Math.max(0L, monoNowMs - pausedAtMonoMs);
                long minRem = Math.max(0L, minWaitMs - elapsed);
                if (estimate != null && estimate.refreshAt > 0 && prefs.rotation > 0) {
                    long rotRem = Math.max(0L, estimate.refreshAt - wallNowMs);
                    waitRemainingMs = Math.max(minRem, rotRem);
                    resumeEtaWallMs = Math.max(wallNowMs + minRem, estimate.refreshAt);
                } else {
                    waitRemainingMs = minRem;
                    resumeEtaWallMs = minRem > 0 ? wallNowMs + minRem : -1L;
                }
                return true;
            }
            waitingForStats = true;
            waitRemainingMs = 0L;
            resumeEtaWallMs = -1L;
            return false;
        }

        waitingForStats = false;
        currentStops24h = Math.max(0L, stops24h);
        earliestSpinWallMs = estimate != null ? estimate.earliestSpinAt : -1L;

        if (coolingDown && !cfgKey.equals(activeConfigKey)) {
            if (prefs.limit > activeLimit && currentStops24h < prefs.limit) {
                // Raising the limit above the current count lets spinning resume immediately.
                coolingDown = false;
                rearmLifetimeStops = -1.0;
                waitRemainingMs = 0L;
                resumeEtaWallMs = -1L;
                activeLimit = prefs.limit;
                activeConfigKey = cfgKey;
                return false;
            }
            activeLimit = prefs.limit;
            activeConfigKey = cfgKey;
        }

        if (!coolingDown) {
            if (rearmLifetimeStops >= 0.0) {
                if (currentStops24h < prefs.limit || latestLifetimeStops >= rearmLifetimeStops) {
                    rearmLifetimeStops = -1.0;
                }
            }
            if (rearmLifetimeStops < 0.0 && currentStops24h >= prefs.limit) {
                coolingDown = true;
                pausedAtWallMs = wallNowMs;
                pausedAtMonoMs = monoNowMs;
                pausedAtStops = currentStops24h;
                activeLimit = prefs.limit;
                activeConfigKey = cfgKey;
                sessionSerial++;
            }
        } else {
            long minWaitMs = prefs.minWaitMs();
            long elapsed = Math.max(0L, monoNowMs - pausedAtMonoMs);
            boolean minElapsed = minWaitMs <= 0 || elapsed >= minWaitMs;
            if (prefs.rotation > 0) {
                if (currentStops24h <= prefs.resumeTarget() && minElapsed) {
                    coolingDown = false;
                    rearmLifetimeStops = -1.0;
                }
            } else if (minWaitMs > 0) {
                if (minElapsed) {
                    coolingDown = false;
                    rearmLifetimeStops = latestLifetimeStops + 0.5;
                }
            } else {
                if (currentStops24h < prefs.limit) {
                    coolingDown = false;
                    rearmLifetimeStops = -1.0;
                }
            }
        }

        if (!coolingDown) {
            waitRemainingMs = 0L;
            resumeEtaWallMs = -1L;
            return false;
        }

        long minWaitMs = prefs.minWaitMs();
        long elapsed = Math.max(0L, monoNowMs - pausedAtMonoMs);
        long minRem = Math.max(0L, minWaitMs - elapsed);
        if (prefs.rotation > 0 && currentStops24h > prefs.resumeTarget() && estimate != null && estimate.refreshAt > 0) {
            long rotRem = Math.max(0L, estimate.refreshAt - wallNowMs);
            waitRemainingMs = Math.max(minRem, rotRem);
            resumeEtaWallMs = Math.max(wallNowMs + minRem, estimate.refreshAt);
        } else {
            waitRemainingMs = minRem;
            resumeEtaWallMs = minRem > 0 ? wallNowMs + minRem : -1L;
        }
        return true;
    }

    public synchronized boolean isCoolingDown() { return coolingDown; }
    public synchronized boolean isWaitingForStats() { return waitingForStats; }
    public synchronized boolean isSpinHeld() { return coolingDown || waitingForStats; }
    public synchronized long sessionSerial() { return sessionSerial; }
    public synchronized long waitRemainingMs() { return coolingDown ? waitRemainingMs : 0L; }
    public synchronized long resumeEtaWallMs() { return coolingDown ? resumeEtaWallMs : -1L; }
    public synchronized long earliestSpinWallMs() { return earliestSpinWallMs; }
    public synchronized long pausedAtWallMs() { return coolingDown ? pausedAtWallMs : 0L; }
    public synchronized long pausedAtStops() { return coolingDown ? pausedAtStops : 0L; }
    public synchronized long currentStops24h() { return currentStops24h; }

    public synchronized int heldVgpLanes(SpinCooldownPreferences prefs) {
        if (prefs == null || !prefs.enabled || (!coolingDown && !waitingForStats)) return 0;
        int lanes = VgpTriggerPreferences.LANE_SPIN;
        if (!prefs.catchPokemon) lanes |= VgpTriggerPreferences.LANE_CATCH;
        return lanes;
    }

    public synchronized int extraVgpLanes(SpinCooldownPreferences prefs) {
        if (prefs == null || !prefs.enabled || !coolingDown) return 0;
        int extra = 0;
        if (prefs.catchPokemon) extra |= VgpTriggerPreferences.LANE_CATCH;
        if (prefs.powerSpots) extra |= LANE_POWER_SPOTS;
        return extra;
    }

    public synchronized String shortRemaining() {
        if (!coolingDown) return "";
        return formatShortDuration(waitRemainingMs);
    }

    public static String formatShortDuration(long ms) {
        if (ms <= 0) return "";
        long totalMinutes = (ms + 59_999L) / 60_000L;
        long hours = totalMinutes / 60L;
        long mins = totalMinutes % 60L;
        if (hours > 0 && mins > 0) return String.format(Locale.US, "%dh %dm", hours, mins);
        if (hours > 0) return String.format(Locale.US, "%dh", hours);
        return String.format(Locale.US, "%dm", Math.max(1L, mins));
    }
}
