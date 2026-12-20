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
        long before=android.os.SystemClock.now;
        Control.event("manager-bag","810|850|3|4|5");
        android.os.SystemClock.now+=15000;
        Control.event("manager-bag","-1|0|0|0|0");
        check(Control.stockAgeSeconds()==15&&Control.managerStock().equals("810|850|3|4|5"),"retain delayed inventory");
        // A scheduled break can leave the inventory unchanged for minutes.
        Control.event("manager-bag","810|850|3|4|5");
        check(Control.stockAgeSeconds()==0&&Control.managerStock().equals("810|850|3|4|5"),"same inventory is a fresh reading");
        android.os.SystemClock.now=before;
        Control.event("manager-bag","811|850|3|4|6");
        check(Control.stockAgeSeconds()==0&&Control.managerStock().equals("811|850|3|4|6"),"refresh without navigation");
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

        String originalPlan=SpinCooldownController.preferences().key();
        SpinCooldownPreferences plan=SpinCooldownPreferences.defaults(0);
        plan.areaRadius=30;plan.areaSpin=false;plan.reserve[2]=20;
        SpinCooldownController.saveDraft(plan);
        check(originalPlan.equals(SpinCooldownController.preferences().key()),"draft leaves Autopilot unchanged");
        check(Control.radiusSpin()&&!Control.spinArmed(),"editing Action does not start or change Catch & Collect");
        Control.setAreaCatch(15);
        String manualConfig=Control.smartCatchConfig();
        SpinCooldownController.beginManager();
        check(Control.smartCatchConfig().startsWith("12;1;")&&(Control.vgpOptions()&1)!=0,
                "Area Catch enables the automatic catch queue without a tap");
        check(Control.backgroundActive()&&!Control.autopilotOn(),"Action owns background walking independently");
        check(!Control.radiusSpin()&&Control.areaCatch()==30,"session-specific area actions");
        for(int radius:Control.AREA_CATCH_RADII){
            Control.setAreaCatch(radius);
            check(Control.areaCatch()==radius&&SpinCooldownController.draft().areaRadius==radius,"active Settings edits Action radius "+radius);
            check(Control.catchChanceConfig().split("[|]")[11].equals(String.valueOf(radius)),"native config uses selected radius "+radius);
        }
        Control.setAreaCatch(30);
        check(Control.smartCatchConfig().split(";",-1).length==21,"Area Catch includes the v12 max-ball field");
        plan.shinyScanner=true;plan.shinyMode=3;
        SpinCooldownController.saveDraft(plan);
        check(Control.areaCatch()==0&&Control.areaCatchSetting()==30&&Control.smartCatchConfig().split(";",-1)[16].equals("1"),"Shiny-only uses filtered catches without losing configured radius");
        plan.shinyScanner=false;plan.areaRadius=50;
        SpinCooldownController.saveDraft(plan);
        check(Control.areaCatch()==50&&Control.smartCatchConfig().split(";",-1)[16].equals("0"),"Area Catch resumes after scanner");
        String[] tap=Control.catchChanceConfig().split("[|]");
        check(tap[6].equals("1")&&tap[8].equals("1")&&tap[11].equals("50"),"Action enables 50 m map taps");
        SpinCooldownCoordinator.walkingOnly=true;
        check((Control.vgpOptions()&3)==1,"dedicated walk stays catch-only without Area Spin");
        plan.areaSpin=true;plan.lanes=0;
        SpinCooldownController.saveDraft(plan);
        check((Control.vgpOptions()&3)==1,"Area Spin still waits for fresh spin history");
        check(Control.vgpStatus().contains("waiting for 24h spin stats"),"explain the spin hold");
        SessionStats.history.record(System.currentTimeMillis(),reading(1000.0));
        SessionStats.ver++;
        SpinCooldownController.saveDraft(plan);
        check(Control.radiusSpin()&&(Control.vgpOptions()&3)==3&&Control.smartCatchConfig().startsWith("12;1;"),
                "area switches enable both queues during dedicated walking without Autopilot");
        plan.areaRadius=0;
        SpinCooldownController.saveDraft(plan);
        check((Control.vgpOptions()&3)==2,"area spin runs independently of catch");
        plan.areaSpin=false;plan.areaRadius=30;plan.lanes=3;
        SpinCooldownController.saveDraft(plan);
        SpinCooldownCoordinator.walkingOnly=false;
        java.util.Properties persisted=new java.util.Properties();
        SpinCooldownController.write(persisted);
        Control.setVgpOverlay(true);
        Control.setVgpEnabled(true);
        check(Control.autopilotOn()&&SpinCooldownController.managing(),"can start Autopilot during Action");
        SpinCooldownCoordinator.paused=true;
        check(Control.autopilotOn()&&Control.vgpEnabled(),"Action pause does not disable Autopilot");
        check(Control.areaCatch()==15,"pause shows separate manual radius");
        Control.setAreaCatch(0);
        check(Control.areaCatch()==0&&SpinCooldownController.draft().areaRadius==30,"paused edit affects only manual radius");
        Control.setAreaCatch(15);
        SpinCooldownCoordinator.paused=false;
        check(Control.areaCatch()==30,"resume restores the Action radius");
        Control.setVgpEnabled(false);
        check(!Control.autopilotOn()&&SpinCooldownController.managing(),"Autopilot off leaves Action running");
        Control.setVgpEnabled(true);
        Control.stopAction();
        check(manualConfig.equals(Control.smartCatchConfig()),"Area Catch does not modify manual Smart Catch settings");
        check(Control.autopilotOn()&&!SpinCooldownController.managing(),"Action stop leaves Autopilot running");
        Control.setVgpEnabled(false);
        check(!Control.spinArmed()&&Control.radiusSpin()&&Control.areaCatch()==15,"Stop restores area actions");
        check(originalPlan.equals(SpinCooldownController.preferences().key()),"Stop restores Autopilot");
        SpinCooldownController.read(persisted);
        check(!SpinCooldownController.managing()&&SpinCooldownController.preferences().mode<0,"reload stays idle");
        check(SpinCooldownController.draft().areaRadius==30&&SpinCooldownController.draft().reserve[2]==20,"Action preset survives reload");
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

        // Screen blank (AMOLED blackout): optional, activates dark render scale in B3, and clears on disable/background.
        String original=Control.batteryConfig();
        Control.setPowerMode(3);
        check(Control.powerName().equals("Minimal"),"default clock label");
        Control.setPowerMode(2);
        check(Control.powerName().equals("Detailed"),"map label");
        Control.setPowerMode(1);
        check(Control.batteryConfig().equals("B3|1|1|1|0|0"),"Ultra Low 3D");
        for(int mode:new int[]{2,3}){
            Control.setPowerMode(mode);
            check(Control.screenBlankActive()&&Control.batteryConfig().equals("B3|1|1|1|1|0"),"dashboard mode");
            Control.setScreenBlankActive(false);
            check(Control.powerMode()==0&&Control.batteryConfig().equals(original),"return restores graphics");
        }
        Control.setScreenBlankEnabled(false);
        Control.setScreenBlankOverlay(true);
        check(!Control.screenBlankOverlayVisible(), "overlay button stays hidden when screen blank master is off");
        Control.setScreenBlankActive(true);
        check(!Control.screenBlankActive(), "screen blank refused while disabled");
        Control.setScreenBlankEnabled(true);
        check(Control.screenBlankOverlayVisible(), "overlay button visible when both master and overlay switches on");
        Control.setScreenBlankActive(true);
        check(Control.screenBlankActive() && Control.batteryConfig().endsWith("|1|0"), "AOD keeps dark rendering with a visible map layer");
        Control.setScreenBlankEnabled(false);
        check(!Control.screenBlankActive() && Control.batteryConfig().endsWith("|0"), "disabling screen blank clears active state and B3 flag");
        Control.setScreenBlankEnabled(true);
        Control.setScreenBlankActive(true);
        Control.suspendForBackground();
        check(!Control.screenBlankActive(), "backgrounding clears active screen blank");

        System.out.println("PASS: real Control spin cooldown policy, lane control, screen blank and auto-resume");
    }
}
