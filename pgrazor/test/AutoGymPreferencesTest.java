package dev.pgrazor;

import java.util.Properties;

public final class AutoGymPreferencesTest {
    static int checks;
    static void eq(Object expected, Object actual) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual)) throw new AssertionError(expected + " != " + actual);
    }
    static void reject(Runnable action) {
        checks++;
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Accepted invalid input");
    }

    public static void main(String[] args) {
        AutoGymPreferences unit = new AutoGymPreferences();
        unit.maxGyms = 1;
        unit.priorWins = 2;
        unit.priorPlacements = 1;
        unit.cycleLimit = 5;
        eq("Gyms won: 3 / 5 · Defenders: 2 placed", unit.copy().cycleProgress(1, 1));
        eq(1, unit.copy().maxGyms);
        unit.deploy = false;
        eq("Gyms won: 2 / 5 · Defenders: off", unit.cycleProgress(0, 0));
        AutoGymPreferences p = new AutoGymPreferences();
        eq(1000, p.radiusM); eq(0, p.maxGyms); eq(true, p.walk); eq(true, p.deploy);
        p.validate();
        eq("250 m", AutoGymPreferences.radiusSummary(250)); eq("2 km", AutoGymPreferences.radiusSummary(2000));

        AutoGymPreferences bad = new AutoGymPreferences();
        bad.radiusM = 300; reject(bad::validate); bad.radiusM = 500; bad.validate();
        bad.maxGyms = -1; reject(bad::validate); bad.maxGyms = 1001; reject(bad::validate); bad.maxGyms = 1000; bad.validate();

        AutoGymPreferences set = new AutoGymPreferences();
        set.radiusM = 5000; set.maxGyms = 12; set.walk = false; set.deploy = false;
        Properties saved = new Properties(); set.write(saved); eq(5, saved.size());
        AutoGymPreferences back = new AutoGymPreferences(); back.read(saved);
        eq(5000, back.radiusM); eq(12, back.maxGyms); eq(false, back.walk); eq(false, back.deploy);

        AutoGymPreferences copy = back.copy(); copy.radiusM = 250; eq(5000, back.radiusM);

        Properties corrupt = new Properties();
        corrupt.setProperty("autoGymRadiusM", "300"); corrupt.setProperty("autoGymMaxGyms", "x");
        corrupt.setProperty("autoGymWalk", "maybe"); corrupt.setProperty("autoGymDeploy", "false");
        AutoGymPreferences repaired = new AutoGymPreferences(); repaired.read(corrupt);
        eq(1000, repaired.radiusM); eq(0, repaired.maxGyms); eq(true, repaired.walk); eq(false, repaired.deploy);
        System.out.println("AutoGymPreferences: " + checks + " checks passed");
    }
}
