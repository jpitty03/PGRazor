package dev.pgrazor;

import java.util.Properties;

/** Device-free tests for DailyLimitPreferences. */
public final class DailyLimitPreferencesTest {
    private static int failures;

    private static void check(boolean condition, String message) {
        if (!condition) { failures++; System.out.println("FAIL: " + message); }
    }

    private static void eq(int expected, int actual, String message) {
        check(expected == actual, message + " (expected " + expected + ", got " + actual + ")");
    }

    private static void eq(String expected, String actual, String message) {
        check(expected.equals(actual), message + " (expected \"" + expected + "\", got \"" + actual + "\")");
    }

    public static void main(String[] args) {
        defaults();
        countingAndHolding();
        disabledLimitsDoNotHold();
        rolloverResets();
        setValidation();
        readWriteRoundTrip();
        heldStatusText();
        if (failures == 0) System.out.println("DailyLimitPreferencesTest OK");
        else { System.out.println(failures + " FAILURES"); System.exit(1); }
    }

    private static void defaults() {
        DailyLimitPreferences p = new DailyLimitPreferences();
        check(!p.catchEnabled(), "catch limit off by default");
        check(!p.spinEnabled(), "spin limit off by default");
        eq(DailyLimitPreferences.DEFAULT_CATCH_LIMIT, p.catchLimit(), "default catch limit");
        eq(DailyLimitPreferences.DEFAULT_SPIN_LIMIT, p.spinLimit(), "default spin limit");
        eq(0, p.catches(), "no catches initially");
        eq(0, p.spins(), "no spins initially");
        eq(0, p.heldLanes(), "no lanes held by default");
        eq("", p.heldStatus(3), "no held status by default");
    }

    private static void countingAndHolding() {
        DailyLimitPreferences p = new DailyLimitPreferences();
        p.set("CatchEnabled", "true");
        p.set("Catch", "2");
        p.set("SpinEnabled", "true");
        p.set("Spin", "1");
        check(!p.recordCatch(), "first catch does not reach the limit");
        eq(0, p.heldLanes(), "no hold below the catch limit");
        check(p.recordCatch(), "second catch reaches the limit");
        eq(DailyLimitPreferences.LANE_CATCH, p.heldLanes(), "catch lane held at the limit");
        check(p.recordSpin(), "first spin reaches its limit");
        eq(3, p.heldLanes(), "both lanes held");
        check(p.catchLimitReached() && p.spinLimitReached(), "both limits reached");
    }

    private static void disabledLimitsDoNotHold() {
        DailyLimitPreferences p = new DailyLimitPreferences();
        p.set("Catch", "1");
        p.recordCatch();
        p.recordCatch();
        eq(2, p.catches(), "counts are kept while the limit is off");
        eq(0, p.heldLanes(), "disabled catch limit never holds");
        check(!p.catchLimitReached(), "disabled limit is not reached");
    }

    private static void rolloverResets() {
        DailyLimitPreferences p = new DailyLimitPreferences();
        p.set("CatchEnabled", "true");
        p.set("Catch", "1");
        check(p.rollover("2027-01-01"), "first day recorded");
        check(p.recordCatch(), "catch reaches the limit");
        eq(DailyLimitPreferences.LANE_CATCH, p.heldLanes(), "held before rollover");
        check(!p.rollover("2027-01-01"), "same day does not roll over");
        eq(1, p.catches(), "counts kept on the same day");
        check(!p.rollover(""), "unknown day does not roll over");
        eq(1, p.catches(), "counts kept on unknown day");
        check(p.rollover("2027-01-02"), "new day rolls over");
        eq(0, p.catches(), "counts reset on rollover");
        eq(0, p.heldLanes(), "no hold after rollover");
    }

    private static void setValidation() {
        DailyLimitPreferences p = new DailyLimitPreferences();
        check(!p.set("Catch", "0"), "catch limit of 0 rejected");
        check(!p.set("Catch", "-1"), "negative catch limit rejected");
        check(!p.set("Catch", String.valueOf(DailyLimitPreferences.MAX + 1)), "catch limit above MAX rejected");
        check(!p.set("Catch", "abc"), "non-numeric catch limit rejected");
        eq(DailyLimitPreferences.DEFAULT_CATCH_LIMIT, p.catchLimit(), "invalid catch limit keeps the old value");
        check(p.set("Catch", "2400"), "valid catch limit accepted");
        eq(2400, p.catchLimit(), "catch limit applied");
        check(!p.set("CatchEnabled", "yes"), "non-boolean catch enable rejected");
        check(p.set("CatchEnabled", "true"), "boolean catch enable accepted");
        check(p.catchEnabled(), "catch enabled applied");
        check(!p.set("Unknown", "1"), "unknown suffix rejected");
        check(!p.set("Catches", "-1"), "negative catch count rejected");
        check(p.set("Catches", "5"), "catch count accepted");
        eq(5, p.catches(), "catch count applied");
    }

    private static void readWriteRoundTrip() {
        DailyLimitPreferences p = new DailyLimitPreferences();
        p.set("CatchEnabled", "true");
        p.set("Catch", "4800");
        p.set("SpinEnabled", "true");
        p.set("Spin", "2400");
        p.set("Day", "2027-01-01");
        p.set("Catches", "1234");
        p.set("Spins", "567");
        Properties props = new Properties();
        p.write(props);
        DailyLimitPreferences q = new DailyLimitPreferences();
        q.read(props);
        check(q.catchEnabled() && q.spinEnabled(), "round-trip enables");
        eq(4800, q.catchLimit(), "round-trip catch limit");
        eq(2400, q.spinLimit(), "round-trip spin limit");
        eq("2027-01-01", q.day(), "round-trip day");
        eq(1234, q.catches(), "round-trip catches");
        eq(567, q.spins(), "round-trip spins");
        DailyLimitPreferences broken = new DailyLimitPreferences();
        Properties bad = new Properties();
        bad.setProperty("dailyLimitCatch", "0");
        bad.setProperty("dailyLimitSpin", "999999");
        bad.setProperty("dailyLimitCatches", "-3");
        broken.read(bad);
        eq(DailyLimitPreferences.DEFAULT_CATCH_LIMIT, broken.catchLimit(), "invalid stored catch limit falls back");
        eq(DailyLimitPreferences.DEFAULT_SPIN_LIMIT, broken.spinLimit(), "invalid stored spin limit falls back");
        eq(0, broken.catches(), "invalid stored count falls back");
    }

    private static void heldStatusText() {
        DailyLimitPreferences p = new DailyLimitPreferences();
        p.set("CatchEnabled", "true");
        p.set("Catch", "1");
        p.recordCatch();
        eq("Spinning only: Daily catch limit reached (1 of 1 catches today)", p.heldStatus(3),
            "catch held, spinning runs");
        eq("Paused: Daily catch limit reached (1 of 1 catches today)", p.heldStatus(1),
            "catch held, only catch wanted");
        DailyLimitPreferences both = new DailyLimitPreferences();
        both.set("CatchEnabled", "true");
        both.set("Catch", "1");
        both.set("SpinEnabled", "true");
        both.set("Spin", "1");
        both.recordCatch();
        both.recordSpin();
        eq("Paused: Daily catch limit reached (1 of 1 catches today)", both.heldStatus(3),
            "both held pauses");
        check(both.describeToday().contains("1 / 1 catches"), "describeToday shows catches");
        check(both.describeToday().contains("1 / 1 spins"), "describeToday shows spins");
    }
}
