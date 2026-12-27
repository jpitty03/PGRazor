package dev.pgrazor;

import java.util.Properties;

public final class AutoRaidPreferencesTest {
    static int checks;
    static void eq(Object expected, Object actual) {
        checks++;
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(expected + " != " + actual);
    }
    static void truth(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }
    static void reject(Runnable action) {
        checks++;
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Accepted invalid input");
    }

    public static void main(String[] args) {
        // Defaults, and defaults are launchable.
        AutoRaidPreferences p = new AutoRaidPreferences();
        eq(AutoRaidPreferences.TIER_ANY, p.tierMask); eq("", p.bosses); eq(5, p.maxRaids);
        eq(false, p.stopOnShiny); eq(false, p.stopOnHundo); eq(1, p.minPlayers); eq(60, p.waitSeconds);
        eq(false, p.walk); eq(true, p.freePass); eq(false, p.premiumPass);
        eq(false, p.razzBerry); eq(false, p.goldenRazzBerry); eq(0, p.maxDistanceKm);
        p.validate();

        // berryMode(): Golden is preferred (with a Razz fallback the controller applies) and wins over the
        // Razz box; only the Razz box selected sends a plain Razz; neither selected sends no berry.
        eq(AutoRaidPreferences.BERRY_NONE, p.berryMode());
        p.razzBerry = true; eq(AutoRaidPreferences.BERRY_RAZZ, p.berryMode()); eq(701, p.berryMode());
        p.goldenRazzBerry = true; eq(AutoRaidPreferences.BERRY_GOLDEN_RAZZ, p.berryMode()); eq(706, p.berryMode());
        p.razzBerry = false; eq(AutoRaidPreferences.BERRY_GOLDEN_RAZZ, p.berryMode()); // Golden alone keeps its fallback
        p.goldenRazzBerry = false; eq(AutoRaidPreferences.BERRY_NONE, p.berryMode());

        // Tier summary: no bits is "any"; bits render in display order.
        eq("Any tier", AutoRaidPreferences.tierSummary(AutoRaidPreferences.TIER_ANY));
        eq(AutoRaidPreferences.TIER_LABELS[0] + ", " + AutoRaidPreferences.TIER_LABELS[3],
            AutoRaidPreferences.tierSummary(AutoRaidPreferences.TIER_ONE_STAR | AutoRaidPreferences.TIER_MEGA));
        eq(AutoRaidPreferences.TIER_LABELS[6], AutoRaidPreferences.tierSummary(AutoRaidPreferences.TIER_ULTRA_BEAST));

        // Boss list canonicalisation and rejection of bad input.
        eq("", AutoRaidPreferences.normalizeBosses(""));
        eq("", AutoRaidPreferences.normalizeBosses("   "));
        eq("3,5,150", AutoRaidPreferences.normalizeBosses("150, 5, 3, 5"));
        eq("1,2000", AutoRaidPreferences.normalizeBosses("2000,1"));
        reject(() -> AutoRaidPreferences.normalizeBosses("0"));
        reject(() -> AutoRaidPreferences.normalizeBosses("2001"));
        reject(() -> AutoRaidPreferences.normalizeBosses("abc"));
        reject(() -> AutoRaidPreferences.normalizeBosses("12,,13"));
        reject(() -> AutoRaidPreferences.normalizeBosses(null));

        // Per-boss limits: canonical order, dropped when the boss is not chosen, bounded counts.
        eq("", AutoRaidPreferences.normalizeBossLimits("", "150"));
        eq("5:1,150:3", AutoRaidPreferences.normalizeBossLimits("150:3, 5:1", "5,150"));
        eq("150:3", AutoRaidPreferences.normalizeBossLimits("150:3,6:2", "150"));
        eq("6:2,150:3", AutoRaidPreferences.normalizeBossLimits("150:3,6:2", null));
        reject(() -> AutoRaidPreferences.normalizeBossLimits("150:0", "150"));
        reject(() -> AutoRaidPreferences.normalizeBossLimits("150:301", "150"));
        reject(() -> AutoRaidPreferences.normalizeBossLimits("150", "150"));
        reject(() -> AutoRaidPreferences.normalizeBossLimits("150:2,150:3", "150"));
        reject(() -> AutoRaidPreferences.normalizeBossLimits("0:2", null));
        reject(() -> AutoRaidPreferences.normalizeBossLimits(null, null));
        eq(3, (int) AutoRaidPreferences.bossLimitMap("150:3").get(150));
        AutoRaidPreferences limited = new AutoRaidPreferences();
        limited.bosses = "150"; limited.bossLimits = "150:2"; limited.validate();
        limited.bossLimits = "151:2"; reject(limited::validate);
        limited.bossLimits = "150:2"; limited.bosses = "";
        reject(limited::validate);
        Properties limitStore = new Properties();
        limitStore.setProperty("autoRaidBosses", "150,151"); limitStore.setProperty("autoRaidBossLimits", "152:4,151:2");
        AutoRaidPreferences limitRead = new AutoRaidPreferences(); limitRead.read(limitStore);
        eq("151:2", limitRead.bossLimits);
        limitStore.setProperty("autoRaidBossLimits", "junk"); limitRead.read(limitStore); eq("", limitRead.bossLimits);

        // validate() rejects each out-of-range field and non-canonical boss lists.
        AutoRaidPreferences bad = new AutoRaidPreferences();
        bad.tierMask = 128; reject(bad::validate);
        bad.tierMask = -1; reject(bad::validate);
        bad.tierMask = AutoRaidPreferences.TIER_MASK_ALL; bad.validate();
        bad.tierMask = AutoRaidPreferences.TIER_ANY;
        bad.maxRaids = 0; reject(bad::validate); bad.maxRaids = 301; reject(bad::validate); bad.maxRaids = 300; bad.validate(); bad.maxRaids = 5;
        bad.minPlayers = 0; reject(bad::validate); bad.minPlayers = 21; reject(bad::validate); bad.minPlayers = 1;
        bad.waitSeconds = 14; reject(bad::validate); bad.waitSeconds = 121; reject(bad::validate); bad.waitSeconds = 60;
        bad.maxDistanceKm = 3; reject(bad::validate); bad.maxDistanceKm = -1; reject(bad::validate);
        for (int km : AutoRaidPreferences.DISTANCE_CHOICES_KM) { bad.maxDistanceKm = km; bad.validate(); }
        bad.maxDistanceKm = 0;
        eq("No limit", AutoRaidPreferences.distanceSummary(0)); eq("5 km", AutoRaidPreferences.distanceSummary(5));
        bad.bosses = "5,3"; reject(bad::validate);   // valid IDs but not canonical
        bad.bosses = "abc"; reject(bad::validate);   // not parseable
        bad.bosses = null; reject(bad::validate);    // never null in a launchable config
        bad.bosses = "3,5"; bad.validate();

        // Pass selection: at least one allowed pass is required; remote passes do not exist here.
        AutoRaidPreferences noPass = new AutoRaidPreferences();
        noPass.freePass = false; noPass.premiumPass = false; reject(noPass::validate);
        noPass.premiumPass = true; noPass.validate();     // Premium alone is fine
        noPass.premiumPass = false; noPass.freePass = true; noPass.validate();

        // read() repairs each malformed field independently, keeping the valid ones.
        Properties corrupt = new Properties();
        corrupt.setProperty("autoRaidTierMask", "999");        // out of range -> any
        corrupt.setProperty("autoRaidBosses", "7,bad,9");      // malformed -> empty
        corrupt.setProperty("autoRaidMaxRaids", "500");        // out of range -> 5
        corrupt.setProperty("autoRaidMinPlayers", "garbage");  // non-integer -> 1
        corrupt.setProperty("autoRaidWaitSeconds", "10");      // below range -> 60
        corrupt.setProperty("autoRaidStopOnShiny", "yes");     // not boolean -> false
        corrupt.setProperty("autoRaidWalk", "true");           // valid -> true
        corrupt.setProperty("autoRaidMaxDistanceKm", "3");     // not a choice -> no limit
        corrupt.setProperty("autoRaidFreePass", "false");      // valid -> false
        corrupt.setProperty("autoRaidPremiumPass", "true");    // valid -> true
        corrupt.setProperty("autoRaidRazzBerry", "true");      // valid -> true
        corrupt.setProperty("autoRaidGoldenRazzBerry", "maybe"); // not boolean -> false
        AutoRaidPreferences repaired = new AutoRaidPreferences();
        repaired.read(corrupt);
        eq(AutoRaidPreferences.TIER_ANY, repaired.tierMask); eq("", repaired.bosses); eq(5, repaired.maxRaids);
        eq(1, repaired.minPlayers); eq(60, repaired.waitSeconds); eq(false, repaired.stopOnShiny);
        eq(true, repaired.walk); eq(false, repaired.freePass); eq(true, repaired.premiumPass);
        eq(0, repaired.maxDistanceKm);
        eq(true, repaired.razzBerry); eq(false, repaired.goldenRazzBerry);
        eq(AutoRaidPreferences.BERRY_RAZZ, repaired.berryMode());
        repaired.validate();

        // read() canonicalises a valid-but-unsorted stored boss list.
        Properties unsorted = new Properties();
        unsorted.setProperty("autoRaidBosses", "384, 150, 150");
        AutoRaidPreferences canon = new AutoRaidPreferences();
        canon.read(unsorted);
        eq("150,384", canon.bosses);

        // write()/read() round trip of a fully customised configuration.
        AutoRaidPreferences configured = new AutoRaidPreferences();
        configured.tierMask = AutoRaidPreferences.TIER_FIVE_STAR | AutoRaidPreferences.TIER_SHADOW;
        configured.bosses = AutoRaidPreferences.normalizeBosses("384,150");
        configured.maxRaids = 20; configured.stopOnShiny = true; configured.stopOnHundo = true; configured.minPlayers = 4;
        configured.waitSeconds = 90; configured.walk = true; configured.freePass = false; configured.premiumPass = true;
        configured.razzBerry = true; configured.goldenRazzBerry = true; configured.maxDistanceKm = 5;
        configured.validate();
        Properties saved = new Properties();
        configured.write(saved);
        eq(14, saved.size());
        AutoRaidPreferences restored = new AutoRaidPreferences();
        restored.read(saved);
        eq(configured.tierMask, restored.tierMask); eq(configured.bosses, restored.bosses);
        eq(configured.maxRaids, restored.maxRaids); eq(configured.stopOnShiny, restored.stopOnShiny); eq(true, restored.stopOnHundo);
        eq(configured.minPlayers, restored.minPlayers); eq(configured.waitSeconds, restored.waitSeconds);
        eq(configured.walk, restored.walk); eq(configured.freePass, restored.freePass);
        eq(configured.premiumPass, restored.premiumPass); eq(5, restored.maxDistanceKm);
        eq(configured.razzBerry, restored.razzBerry); eq(configured.goldenRazzBerry, restored.goldenRazzBerry);
        eq(AutoRaidPreferences.BERRY_GOLDEN_RAZZ, restored.berryMode());

        // copy() isolation: mutating the copy leaves the source untouched.
        AutoRaidPreferences source = configured.copy();
        AutoRaidPreferences clone = source.copy();
        clone.tierMask = AutoRaidPreferences.TIER_ANY; clone.bosses = ""; clone.maxRaids = 1;
        clone.stopOnShiny = false; clone.stopOnHundo = false; clone.minPlayers = 1; clone.waitSeconds = 15; clone.walk = false;
        clone.freePass = true; clone.premiumPass = false; clone.razzBerry = false; clone.goldenRazzBerry = false;
        truth(source.tierMask == configured.tierMask && source.bosses.equals(configured.bosses)
            && source.maxRaids == 20 && source.stopOnShiny && source.stopOnHundo && source.walk && source.premiumPass
            && source.razzBerry && source.goldenRazzBerry,
            "copy does not share mutable state with the source");
        truth(clone.maxRaids == 1 && !clone.premiumPass && clone.bosses.isEmpty()
            && !clone.razzBerry && !clone.goldenRazzBerry && clone.berryMode() == AutoRaidPreferences.BERRY_NONE,
            "clone holds its own values");

        System.out.println("AutoRaidPreferences: " + checks + " checks passed");
    }
}
