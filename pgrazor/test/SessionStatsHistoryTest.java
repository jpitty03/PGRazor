package dev.pgrazor;

public final class SessionStatsHistoryTest {
    static int checks;
    static void check(boolean ok, String what) { checks++; if (!ok) throw new AssertionError(what); }
    static void near(double expected, double actual, String what) { check(Math.abs(expected - actual) < 1e-6, what + ": " + expected + " != " + actual); }
    static double[] v(double xp, double caught, double seen, double stops, double km, double hatched, double dust) {
        return new double[]{xp, caught, seen, stops, km, hatched, dust};
    }
    static double[] v(double xp, double caught, double seen, double stops, double km, double hatched) {
        return v(xp, caught, seen, stops, km, hatched, -1);
    }

    public static void main(String[] args) {
        final long MIN = 60_000L, T0 = 1_795_000_000_000L;
        SessionStatsHistory h = new SessionStatsHistory();
        check(h.change(SessionStatsHistory.HOUR_MS) == null, "no reading yet");
        check(!h.record(T0, v(0, 0, 0, 0, 0, 0)), "an empty proto is not a reading");
        check(!h.record(T0, new double[]{1, 2}), "wrong shape");
        check(!h.record(T0, v(100, Double.NaN, 0, 0, 0, 0)), "NaN");
        check(!h.record(T0, v(100, 0, 0, 0, 0, 0, -5)), "a balance below -1");

        // One reading a minute for 3 hours: +100 XP, +1 catch, +2 seen, +0.01 km and +100 stardust a minute.
        for (int m = 0; m <= 180; m++)
            check(h.record(T0 + m * MIN, v(1_000_000 + 100.0 * m, 5000 + m, 8000 + 2 * m, 3000 + m / 10, 1234.5 + 0.01 * m, 700, 50_000 + 100.0 * m)), "record " + m);
        SessionStatsHistory.Change hour = h.change(SessionStatsHistory.HOUR_MS);
        near(6000, hour.get(SessionStatsHistory.XP), "hour XP");
        near(60, hour.get(SessionStatsHistory.CAUGHT), "hour caught");
        near(120, hour.get(SessionStatsHistory.SEEN), "hour seen");
        near(0.6, hour.get(SessionStatsHistory.KM), "hour km");
        near(0, hour.get(SessionStatsHistory.HATCHED), "hour hatched");
        near(6000, hour.get(SessionStatsHistory.DUST), "hour stardust earned");
        near(0, hour.get(SessionStatsHistory.DUST_SPENT), "nothing spent");
        check(hour.coveredMs == SessionStatsHistory.HOUR_MS, "hour fully covered");
        // Only 3 hours known: the day reports the change since the first reading and says so.
        SessionStatsHistory.Change day = h.change(SessionStatsHistory.DAY_MS);
        near(18000, day.get(SessionStatsHistory.XP), "day XP since first reading");
        check(day.coveredMs == 180 * MIN, "day covers 3 h");

        // Spending 10,000 stardust on a power-up counts as spent, not as negative earnings; earning resumes.
        check(h.record(T0 + 181 * MIN, v(1_018_100, 5181, 8362, 3018, 1236.31, 700, 68_100 - 10_000)), "power-up");
        check(h.record(T0 + 182 * MIN, v(1_018_200, 5182, 8364, 3018, 1236.32, 701, 58_100 + 100)), "record 182");
        // The reading nets that minute's +100 against the 10,000 spent.
        near(9_900, h.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST_SPENT), "spent");
        near(5900, h.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST), "earned keeps its pace");
        near(6000, h.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.XP), "interpolated hour XP");
        near(1, h.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.HATCHED), "hatched counted");
        // A reading without the balance neither earns nor spends, and the next one compares with the last known.
        check(h.record(T0 + 183 * MIN, v(1_018_300, 5183, 8366, 3018, 1236.33, 701)), "no balance");
        check(h.record(T0 + 184 * MIN, v(1_018_400, 5184, 8368, 3018, 1236.34, 701, 58_400)), "balance again");
        near(5900, h.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST), "earned across a missing balance");

        // Save and load keep the numbers; the rounded km does not look like a reset afterwards.
        String saved = h.save();
        SessionStatsHistory r = new SessionStatsHistory();
        r.load(saved, T0 + 184 * MIN);
        near(6000, r.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.XP), "reloaded hour XP");
        near(9_900, r.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST_SPENT), "reloaded spent");
        check(r.record(T0 + 185 * MIN, v(1_018_500, 5185, 8370, 3018, 1236.3496, 701, 58_500)), "km a hair lower is fine");
        near(6000, r.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.XP), "hour after reload (steady 100 XP a minute)");
        near(5900, r.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST), "stardust after reload (the power-up minute earned nothing)");
        check(r.size() > 0, "history kept");

        // History saved before stardust was tracked still loads, with no stardust history.
        SessionStatsHistory old = new SessionStatsHistory();
        old.load((T0) + ":1000;1;2;3;4.5;6|" + (T0 + 10 * MIN) + ":2000;2;3;3;4.6;6", T0 + 10 * MIN);
        near(1000, old.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.XP), "old format XP");
        check(old.record(T0 + 11 * MIN, v(2100, 2, 3, 3, 4.6, 6, 900)), "first balance after old format");
        near(0, old.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST), "first balance earns nothing");

        // A counter going down (another account) starts the history again.
        check(r.record(T0 + 186 * MIN, v(50_000, 10, 20, 5, 3, 1, 100)), "other account reading");
        near(0, r.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.XP), "fresh history");
        near(0, r.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST), "fresh stardust");
        check(r.change(SessionStatsHistory.DAY_MS).coveredMs == 0, "nothing covered yet");

        // Over a week later, samples older than 7 days + 1 hour are pruned while the full 7-day window stays intact.
        SessionStatsHistory d = new SessionStatsHistory();
        for (int m = 0; m <= 8 * 24 * 60; m += 5) d.record(T0 + m * MIN, v(1_000_000 + 10.0 * m, 0, 0, 0, 0, 0, 10.0 * m));
        SessionStatsHistory.Change full = d.change(SessionStatsHistory.WEEK_MS);
        near(7 * 24 * 60 * 10.0, full.get(SessionStatsHistory.XP), "full week XP");
        near(7 * 24 * 60 * 10.0, full.get(SessionStatsHistory.DUST), "full week stardust");
        check(full.coveredMs == SessionStatsHistory.WEEK_MS, "week fully covered");
        check(d.size() >= 7 * 24 * 12 && d.size() <= 7 * 24 * 12 + 12 + 2, "kept within 7-day retention: " + d.size());
        // Full 7-day history survives save/load even when longer than 80,000 characters.
        String weekSaved = d.save();
        check(weekSaved.length() > 80_000, "week history exceeds old 80k cap: " + weekSaved.length());
        SessionStatsHistory weekReloaded = new SessionStatsHistory();
        weekReloaded.load(weekSaved, T0 + 8L * 24 * 60 * MIN);
        SessionStatsHistory.Change weekAfterLoad = weekReloaded.change(SessionStatsHistory.WEEK_MS);
        check(weekAfterLoad != null && weekAfterLoad.coveredMs == SessionStatsHistory.WEEK_MS, "week survives reload");
        near(7 * 24 * 60 * 10.0, weekAfterLoad.get(SessionStatsHistory.XP), "reloaded week XP");
        d.load("garbage|12:1;2|" + saved.substring(0, 20), T0);
        check(d.change(SessionStatsHistory.HOUR_MS) == null, "malformed storage is ignored");

        // Manual baseline snapshot + since() tracks gains without touching rolling 24h history, and encodes/decodes cleanly.
        SessionStatsHistory resetHist = new SessionStatsHistory();
        check(resetHist.record(T0 + 0 * MIN, v(1_000, 10, 20, 100, 1.0, 0, 500)), "reset initial");
        check(resetHist.record(T0 + 30 * MIN, v(2_500, 25, 40, 130, 2.5, 1, 700)), "reset mid");
        double[] baseSnap = resetHist.snapshotLatest();
        long baseAt = resetHist.latestTime();
        check(baseSnap != null && baseAt == T0 + 30 * MIN, "snapshot time/data captured");
        long[] decodedAt = new long[1];
        double[] decoded = SessionStatsHistory.decodeSample(SessionStatsHistory.encodeSample(baseAt, baseSnap), decodedAt);
        check(decoded != null && decodedAt[0] == baseAt, "encode/decode sample roundtrip");
        check(SessionStatsHistory.decodeSample("bad-data", decodedAt) == null, "reject invalid sample");
        near(0, resetHist.since(decodedAt[0], decoded).get(SessionStatsHistory.XP), "zero gain immediately after reset");
        check(resetHist.record(T0 + 45 * MIN, v(3_200, 30, 50, 150, 3.0, 1, 900)), "reset gain");
        SessionStatsHistory.Change sinceReset = resetHist.since(decodedAt[0], decoded);
        near(700, sinceReset.get(SessionStatsHistory.XP), "since-reset XP");
        near(20, sinceReset.get(SessionStatsHistory.STOPS), "since-reset stops");
        near(50, resetHist.change(SessionStatsHistory.DAY_MS).get(SessionStatsHistory.STOPS), "rolling 24h stops preserved after reset");
        check(resetHist.since(T0 + 10 * MIN, v(9_999, 99, 99, 999, 99.0, 99, 0)) == null, "lower counter invalidates reset baseline");

        // Rolling 24h spin refresh estimate: earliest spin time and exact time until oldest batch ages out.
        SessionStatsHistory spins = new SessionStatsHistory();
        long tBase = T0;
        check(spins.record(tBase, v(10_000, 0, 0, 1000, 0, 0, 0)), "spin window start");
        check(spins.record(tBase + 60 * MIN, v(11_000, 0, 0, 1100, 0, 0, 0)), "oldest 100 spins");
        check(spins.record(tBase + 120 * MIN, v(20_000, 0, 0, 2150, 0, 0, 0)), "hit 1150 total spins in 24h");
        SessionStatsHistory.SpinRefreshEstimate est = spins.stopsRefreshEstimate(1050);
        check(est != null && est.currentStops24h == 1150, "est 24h stops == 1150");
        check(est.earliestSpinAt == tBase+60*MIN, "first observed spin, never inferred early");
        // To drop from 1150 to 1050 requires aging out 100 spins (reached at tBase + 60m -> refreshAt == tBase + 60m + 24h).
        check(est.refreshAt == tBase + 60 * MIN + SessionStatsHistory.DAY_MS, "exact refreshAt after 100 oldest spins age out: " + est.refreshAt);
        check(est.partialHistory, "short history marked partial");

        SessionStatsHistory precise=new SessionStatsHistory();
        for(int i=0;i<3;i++)precise.record(T0+i*10000,v(1000,0,0,100+i,0,0,0));
        precise.load(precise.save(),T0+30000);
        long dayEnd=T0+SessionStatsHistory.DAY_MS;
        check(precise.stopsRefreshEstimate(1).refreshAt==dayEnd+10000,"sub-minute history survives backup");
        SessionStatsHistory rolling = new SessionStatsHistory();
        rolling.record(T0-MIN,v(1000,0,0,100,0,0));
        for (int i=0;i<1140;i++) rolling.record(T0+i*MIN,v(1000,0,0,101+i,0,0));
        rolling.load(rolling.save(),dayEnd-1);
        SessionStatsHistory.SpinRefreshEstimate atCap = rolling.stopsRefreshEstimate(1139,dayEnd-1);
        check(atCap.currentStops24h==1140 && atCap.waitMs==1,"one millisecond before first expiry");
        check(rolling.stopsRefreshEstimate(1139,dayEnd).currentStops24h==1139,"10:00 expires without a new reading");
        check(rolling.stopsRefreshEstimate(1139,dayEnd+MIN).currentStops24h==1138,"10:01 expires too");
        rolling.record(dayEnd+MIN,v(1000,0,0,1242,0,0));
        check(rolling.stopsRefreshEstimate(1139,dayEnd+MIN).waitMs==MIN,"two refills leave one minute");
        rolling.record(dayEnd+MIN+1,v(1000,0,0,1255,0,0));
        check(rolling.stopsRefreshEstimate(1149,dayEnd+MIN+1).refreshAt==dayEnd+5*MIN,"1153 needs four expirations for 1150");
        check(rolling.stopsRefreshEstimate(1139,dayEnd+MIN+1).refreshAt==dayEnd+15*MIN,"1153 needs fourteen for 1140");
        SessionStatsHistory manual=new SessionStatsHistory();
        manual.record(T0,v(1000,0,0,100,0,0));
        manual.record(T0+MIN,v(1000,0,0,153,0,0));
        manual.record(T0+2*MIN,v(1000,0,0,1153,0,0));
        manual.correct(T0+3*MIN,1000);
        manual.load(manual.save(),T0+4*MIN);
        check(manual.stopsRefreshEstimate(1013,T0+4*MIN).currentStops24h==1000,"14 free after reload");
        manual.record(T0+5*MIN,v(1000,0,0,1167,0,0));
        check(manual.stopsRefreshEstimate(1013,T0+5*MIN).refreshAt==dayEnd+2*MIN,"refill waits for remaining oldest");
        check(manual.stopsRefreshEstimate(1013,dayEnd+MIN).currentStops24h==1014,"no double deduction");
        manual.correct(T0+6*MIN,-1);
        check(manual.stopsRefreshEstimate(1013,T0+6*MIN).currentStops24h==1067,"restore raw history");
        manual.correct(T0+7*MIN,1100);
        check(manual.stopsRefreshEstimate(32,T0+7*MIN).refreshAt==dayEnd+7*MIN,"added batch expiry");
        check(manual.stopsRefreshEstimate(32,dayEnd+7*MIN).currentStops24h==0,"manual expiry");
        precise.record(dayEnd+9999,v(1000,0,0,102,0,0,0));
        near(2,precise.change(SessionStatsHistory.DAY_MS).get(SessionStatsHistory.STOPS),"no premature expiry");
        precise.record(dayEnd+10000,v(1000,0,0,102,0,0,0));
        near(1,precise.change(SessionStatsHistory.DAY_MS).get(SessionStatsHistory.STOPS),"expire exactly one");

        // Native catch_dust tracks Stardust immediately even while balance is -1 or stale, and reconciles cleanly when balance catches up.
        SessionStatsHistory cd = new SessionStatsHistory();
        check(cd.record(T0, v(10_000, 10, 10, 5, 1.0, 0, 50_000), 0), "initial sample");
        check(cd.record(T0 + MIN, v(11_000, 15, 15, 6, 1.1, 0, 50_000), 750), "catch_dust while wallet balance stale");
        near(750, cd.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST), "catch_dust credited immediately");
        check(cd.record(T0 + 2 * MIN, v(11_200, 15, 15, 6, 1.1, 0, 50_750), 750), "delayed wallet balance catches up");
        near(750, cd.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST), "no double-counting when wallet sync arrives");
        check(cd.record(T0 + 3 * MIN, v(11_500, 16, 16, 6, 1.1, 1, 52_050), 850), "new catch plus egg hatch dust");
        near(2050, cd.change(SessionStatsHistory.HOUR_MS).get(SessionStatsHistory.DUST), "catch + extra wallet gain both counted accurately");

        cd.beginAodDust();
        near(0, cd.aodDust(), "new AOD starts at zero");
        cd.record(T0 + 4 * MIN, v(12_000, 17, 17, 6, 1.1, 1, 52_050), 950);
        near(0, cd.aodDust(), "first live sample excludes play outside AOD");
        cd.record(T0 + 5 * MIN, v(12_500, 18, 18, 6, 1.1, 1, 52_050), 1200);
        near(250, cd.aodDust(), "new catch counted immediately");
        cd.beginAodDust();
        cd.record(T0 + 6 * MIN, v(12_500, 18, 18, 6, 1.1, 1, 52_050), 1200);
        cd.record(T0 + 7 * MIN, v(12_500, 18, 18, 6, 1.1, 1, 52_400), 1200);
        near(0, cd.aodDust(), "late wallet sync does not replay old catches");
        cd.record(T0 + 8 * MIN, v(12_600, 19, 19, 6, 1.1, 1, 52_700), 1300);
        near(300, cd.aodDust(), "new catch and non-catch rewards");
        cd.record(T0 + 9 * MIN, v(12_600, 19, 19, 6, 1.1, 1, 51_700), 1300);
        near(300, cd.aodDust(), "spending does not reduce session gains");

        System.out.println("SessionStatsHistory: " + checks + " checks passed");
    }
}
