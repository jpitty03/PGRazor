package dev.pgrazor;

import java.time.Instant;
import java.util.TimeZone;

public final class DailyProgressTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Honolulu"));
        long now = Instant.parse("2026-12-21T08:00:00Z").toEpochMilli();
        String hawaii = DailyProgress.localDay(21.3069, -157.8583, now);
        String tokyo = DailyProgress.localDay(35.6762, 139.6503, now);
        check("2026-12-20".equals(hawaii) && "2026-12-21".equals(tokyo), "date line with fixed device zone");
        check(tokyo.equals(DailyProgress.localDay(21.3069, -157.8583, now + 7200000)), "local midnight");
        long summer = Instant.parse("2026-07-01T07:00:00Z").toEpochMilli();
        check("2026-07-01".equals(DailyProgress.localDay(34.05, -118.24, summer)), "daylight saving midnight");
        String unknown = DailyProgress.localDay(Double.NaN, 0, now);
        check(unknown.isEmpty(), "invalid location");

        DailyProgress progress = new DailyProgress();
        progress.read("A=2026-12-20:2,B=2026-12-21:4,A=2026-02-31:1,bad,B=2026-12-21:xyz", 511);
        progress.mark("A", unknown, 8);
        check(progress.isDone("A", hawaii, 2) && progress.mask("A", tokyo) == 0, "legacy progress");
        progress.mark("A", tokyo, 2);
        progress.mark("A", tokyo, 16);
        progress.read(progress.serialize(), 511);
        check(progress.mask("A", tokyo) == 18 && progress.mask("A", hawaii) == 2, "return trip");
        progress.reset("A", tokyo);
        check(progress.serialize().equals("A=2026-12-20:2,B=2026-12-21:4"), "reset affects only one account and day");
        for (int d=21; d<=29; d++) progress.mark("A", "2026-12-" + d, 1);
        check(progress.mask("A", hawaii) == 0 && progress.mask("B", tokyo) == 4, "bounded per profile");
        System.out.println("PASS EZ Dailies local dates, account isolation, persistence and reset");
    }
}
