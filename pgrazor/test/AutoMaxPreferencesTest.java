package dev.pgrazor;

import java.util.Properties;

public final class AutoMaxPreferencesTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static void rejects(AutoMaxPreferences p, String what) {
        try { p.validate(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(what);
    }
    public static void main(String[] args) {
        AutoMaxPreferences d = new AutoMaxPreferences();
        d.validate();
        check(d.tierMask == AutoMaxPreferences.TIER_DEFAULT && d.walk && !d.station && d.collect && d.minPlayers == 1 && d.maxBattles == 10, "defaults");
        check(AutoMaxPreferences.tierSummary(d.tierMask).equals("1-star, 2-star, 3-star"), "tier summary");
        check(AutoMaxPreferences.tierSummary(32).equals("Gigantamax (6-star)"), "gigantamax summary");

        // Round trip, and each corrupt field falls back on its own.
        AutoMaxPreferences a = new AutoMaxPreferences();
        a.tierMask = 96; a.bosses = "6,849"; a.maxBattles = 999; a.minPlayers = 40; a.walk = false; a.maxDistanceKm = 10; a.station = true; a.collect = false;
        Properties p = new Properties(); a.write(p);
        AutoMaxPreferences b = new AutoMaxPreferences(); b.read(p);
        check(b.tierMask == 96 && b.bosses.equals("6,849") && b.maxBattles == 999 && b.minPlayers == 40 && !b.walk && b.maxDistanceKm == 10 && b.station && !b.collect, "round trip");
        p.setProperty("autoMaxTierMask", "0"); p.setProperty("autoMaxBosses", "9999"); p.setProperty("autoMaxMaxBattles", "1000");
        p.setProperty("autoMaxMinPlayers", "x"); p.setProperty("autoMaxMaxDistanceKm", "3"); p.setProperty("autoMaxStation", "1");
        b.read(p);
        check(b.tierMask == AutoMaxPreferences.TIER_DEFAULT && b.bosses.isEmpty() && b.maxBattles == 10 && b.minPlayers == 1
            && b.maxDistanceKm == 2 && !b.station && !b.walk, "repair");
        b.validate();
        AutoMaxPreferences c = b.copy(); c.tierMask = 0; rejects(c, "no tiers");
        c = b.copy(); c.tierMask = 128; rejects(c, "unknown tier");
        c = b.copy(); c.bosses = "849,6"; rejects(c, "unsorted bosses");
        c = b.copy(); c.minPlayers = 41; rejects(c, "too many trainers");
        c = b.copy(); c.maxBattles = 0; rejects(c, "no battles");
        c = b.copy(); c.maxDistanceKm = 3; rejects(c, "distance");
        check(b.tierMask == AutoMaxPreferences.TIER_DEFAULT, "copy is detached");
        System.out.println("AutoMaxPreferencesTest: ok");
    }
}
