package dev.pgrazor;

/**
 * Verifies real {@link Control}, {@link SpinCooldownController}, and {@link SpinCounter}
 * integration on the JVM using history-backed {@code SessionStats} readings.
 */
public final class ControlSpinCooldownTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("Failed: " + what);
    }

    private static double[] reading(double stops) {
        return new double[]{100000.0 + stops * 100.0, 500.0, 800.0, stops, 10.0, 5.0, 5000.0};
    }

    private static void setField(String name, boolean value) throws Exception {
        java.lang.reflect.Field f = Control.class.getDeclaredField(name);
        f.setAccessible(true);
        f.setBoolean(null, value);
    }

    public static void main(String[] args) throws Exception {
        Control.configureQuickSummary(true);
        Control.setQuickSummaryReady(true, "Ready");
        Control.setItemReady(true, "Ready");
        Control.setVgpReady(true, "Ready");
        Control.setQuickSpinReady(true, "Ready");
        Control.setQuickSpinEnabled(true);
        Control.setRadiusSpin(true);
        Control.connect();
        setField("foreground", true);
        setField("desiredEnabled", true);
        Cooldown.remaining = 0;

        Control.setVgpStopOnCooldown(true);
        Cooldown.remaining=60000;
        Control.setContinuousWalk(true);
        check(!Control.spinArmed(),"continuous walking respects active cooldown");
        Control.setContinuousWalk(false);
        Cooldown.remaining=0;
        Control.setVgpStopOnCooldown(false);
        Control.setVgpOverlay(false);
        Control.setContinuousWalk(true);
        check(Control.autopilotOn()&&SpinCooldownController.preferences().walkAll,"checkbox starts Autopilot with all POIs");
        Control.setVgpEnabled(false);
        Control.setContinuousWalk(true);
        check(!Control.spinArmed(),"refresh does not restart stopped Autopilot");
        Control.setVgpEnabled(true);
        check(SpinCooldownController.preferences().continuousWalk,"Start retains walking");
        Control.setContinuousWalk(false);
        check(Control.autopilotOn(),"turning off walking preserves Autopilot");
        Control.setVgpOverlay(true);
        Control.setVgpOptions(3); // Catch + Spin
        Control.setVgpEnabled(true);
        Control.setSpinCounter(true);
        Control.setSpinOverlay(true);

        long now = System.currentTimeMillis();
        SessionStats.history.record(now - 20 * SessionStatsHistory.HOUR_MS, reading(1000.0));
        SessionStats.history.record(now - 19 * SessionStatsHistory.HOUR_MS, reading(1100.0));
        SessionStats.history.record(now, reading(2150.0)); // +1150 stops in rolling 24h
        SessionStats.ver++;

        SpinCooldownPreferences prefs = new SpinCooldownPreferences();
        prefs.enabled = true;
        prefs.limit = 1150;
        prefs.rotation = 100; // resume target = 1050
        prefs.minWaitMinutes = 0;
        prefs.catchPokemon = true;
        prefs.powerSpots = true;
        prefs.blockManualSpin = true;
        SpinCooldownController.configure(prefs);
        android.os.SystemClock.now += 2000;

        // Enters cooldown at 1150: holds Spin lane, keeps Catch lane, temporarily enables Power Spots (8).
        check(SpinCooldownController.isCoolingDown(), "cooldown active at 1150");
        check((Control.vgpOptions() & VgpTriggerPreferences.LANE_SPIN) == 0, "spin lane held in vgpOptions");
        check((Control.vgpOptions() & VgpTriggerPreferences.LANE_CATCH) != 0, "catch lane kept in vgpOptions");
        check((Control.vgpOptions() & Control.VGP_POWER_SPOTS) != 0, "power spots temporarily enabled during cooldown");
        check(Control.vgpAllowed(), "vgp remains allowed for catching and power spots");
        check(!Control.quickSpinAllowed(), "quick spin paused when blockManualSpin=true");
        check(Control.catchChanceConfig().endsWith("|0|" + (Control.showRewards() ? "1" : "0")), "area spin disabled during cooldown when blockManualSpin=true");
        check(SpinCounter.total() == 1150 && SpinCounter.limit() == 1150, "SpinCounter reflects 1150/1150");
        check(SpinCounter.label().startsWith("PokéStops: 1,150 / 1,150"), "SpinCounter map pill formatted: " + SpinCounter.label());
        check(SpinCounter.headerTitle().contains("1,150/1,150"), "header title contains spin counter: " + SpinCounter.headerTitle());

        SpinCooldownCoordinator.held=true;
        SpinCooldownCoordinator.traveling=true;
        check(!Control.autopilotOn() && Control.vgpRunningLanes()==1,"walking runs only the catch lane");
        AutoRaid.raidActive=true;
        check(Control.vgpRunningLanes()==1,"raid travel allows catching without spinning");
        SpinCooldownCoordinator.traveling=false;
        check(Control.vgpRunningLanes()==0,"arrival disables catching");
        SpinCooldownCoordinator.held=false;
        check(Control.vgpRunningLanes()==0,"regular raid still blocks Autopilot");
        AutoRaid.raidActive=false;

        // Switching catchPokemon=false and powerSpots=false pauses all VGP lanes cleanly while keeping vgpEnabled=true.
        prefs.catchPokemon = false;
        prefs.powerSpots = false;
        SpinCooldownController.configure(prefs);
        android.os.SystemClock.now += 2000;
        check((Control.vgpOptions() & Control.VGP_LANES) == 0, "all VGP lanes held when catchPokemon=false & powerSpots=false");
        check(!Control.vgpAllowed(), "vgpAllowed is false when all lanes are held");
        check(Control.vgpEnabled(), "vgpEnabled remains true so Autopilot auto-resumes after cooldown");
        check(Control.vgpStatusNeedsAttention(), "status pill forced visible when paused on spin cooldown");

        // Advancing history past the oldest 100 spins leaves <= 1050 stops in 24h -> auto-resumes VGP+!
        SessionStats.history = new SessionStatsHistory();
        SessionStats.history.record(now - 2 * SessionStatsHistory.HOUR_MS, reading(1100.0));
        SessionStats.history.record(now, reading(2150.0)); // 1050 stops in 24h
        SessionStats.ver++;
        android.os.SystemClock.now += 2000;
        check(!SpinCooldownController.isCoolingDown(), "cooldown exits once 24h stops <= 1050");
        check((Control.vgpOptions() & 3) == 3, "both catch and spin restored in vgpOptions");
        check(Control.vgpAllowed(), "vgpAllowed auto-resumed");
        check(Control.quickSpinAllowed(), "quick spin unblocked after cooldown");
        check(Control.catchChanceConfig().endsWith("|" + Control.RADIUS_SPIN_M + "|" + (Control.showRewards() ? "1" : "0")), "area spin restored after cooldown");

        // Waiting for a cooldown battle (raid / Rocket / Max / Gym) to finish keeps spinning held until battle ends.
        SpinCooldownCoordinator.finishingBattle = true;
        check((Control.vgpOptions() & VgpTriggerPreferences.LANE_SPIN) == 0, "spin lane held while finishing battle");
        check(Control.vgpStatus().contains("Finishing battle"), "vgpStatus shows finishing battle wait: " + Control.vgpStatus());
        SpinCooldownCoordinator.finishingBattle = false;
        check((Control.vgpOptions() & 3) == 3, "spin lane released once battle finishes");

        // Turning VGP off resets spin cooldown and informs coordinator.
        SpinCooldownCoordinator.stopCalled = false;
        Control.setVgpEnabled(false);
        check(SpinCooldownCoordinator.stopCalled, "coordinator notified on VGP disable");

        System.out.println("PASS: real Control spin cooldown policy and lane control");
    }
}
