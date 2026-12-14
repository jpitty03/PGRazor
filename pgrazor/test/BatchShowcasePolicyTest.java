package dev.pgrazor;

import java.util.TimeZone;

public final class BatchShowcasePolicyTest {
    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        check(BatchShowcasePolicy.MAX_SHOWCASES == 5 && BatchShowcasePolicy.MAX_DAILY_ATTEMPTS == 50, "hard caps");
        check(BatchShowcasePolicy.clampActive(99) == 5 && BatchShowcasePolicy.clampActive(0) == 1, "showcase cap clamps");
        check(BatchShowcasePolicy.clampDaily(500) == 50 && BatchShowcasePolicy.clampDaily(-3) == 1, "daily cap clamps");
        check(BatchShowcasePolicy.slotsLeft(5, 5) == 0 && BatchShowcasePolicy.slotsLeft(9, 3) == 2, "slots left never exceed 5");
        check(BatchShowcasePolicy.attemptsLeft(50, 50) == 0 && BatchShowcasePolicy.attemptsLeft(10, 4) == 6, "attempts left");
        check(BatchShowcasePolicy.zoneId(0).equals("Pacific/Auckland"), "tour starts in New Zealand");
        check(BatchShowcasePolicy.zoneId(BatchShowcasePolicy.nextZone(0)).equals("Australia/Sydney"), "Sydney follows Auckland");
        int index = -1, visited = 0;
        while ((index = BatchShowcasePolicy.nextZone(index)) >= 0) visited++;
        check(visited == BatchShowcasePolicy.ZONES.length && visited > 2, "the tour ends after the last zone");
        check(BatchShowcasePolicy.dayKey(0L, TimeZone.getTimeZone("UTC")) == 19700101, "day key");
        check(!BatchShowcasePolicy.validDayKey(20260230) && BatchShowcasePolicy.validDayKey(20240229), "calendar day key validation");
        check(BatchShowcasePolicy.config(7, 2, 9, 99, 3, 1, 1, 2000, 4, 20260101, "Pacific/Auckland")
            .equals("SC1|7|2|5|50|3|1|1|2000|4|20260101|Pacific/Auckland"), "SC1 frame clamps and formats");
        check(BatchShowcasePolicy.terminal("done") && !BatchShowcasePolicy.terminal("running"), "terminal phases");
        check(BatchShowcasePolicy.validPhase("scanning") && !BatchShowcasePolicy.validPhase("stopping"), "wire phases");
    }
}
