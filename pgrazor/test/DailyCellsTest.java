package dev.pgrazor;

import java.util.Calendar;
import java.util.TimeZone;

public final class DailyCellsTest {
    private DailyCellsTest() {}

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static long at(int year, int month, int day, int hour) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("GMT"));
        c.setLenient(false);
        c.set(year, month - 1, day, hour, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static void main(String[] args) {
        TimeZone gmt = TimeZone.getTimeZone("GMT");
        long day13 = at(2026, 12, 13, 12);
        long day14 = at(2026, 12, 14, 9);
        long oldDay = at(2026, 11, 1, 12);

        check(DailyCells.dayKey(day13, gmt).equals("2026-12-13"), "day key");
        DailyCells cells = new DailyCells();
        check(cells.count(day13, gmt) == 0, "empty day");
        check(cells.line(day13, gmt).equals("Zygarde Cells today: 0/3 (confirmed by you)."), "empty line");

        cells.record(day13, gmt);
        cells.record(day13, gmt);
        check(cells.count(day13, gmt) == 2, "two confirmations");
        check(!cells.goalMet(day13, gmt), "goal not met at 2");
        cells.record(day13, gmt);
        check(cells.goalMet(day13, gmt), "goal met at 3");
        check(cells.line(day13, gmt).equals("Zygarde Cells today: 3/3 (confirmed by you)."), "met line");

        cells.record(day13, gmt);
        check(cells.count(day13, gmt) == DailyCells.GOAL, "fourth confirmation ignored");
        DailyCells previous = new DailyCells();
        previous.load("2026-12-13=100", day13, gmt);
        check(previous.count(day13, gmt) == DailyCells.GOAL, "old counters capped on load");
        check(cells.count(day14, gmt) == 0, "next day starts fresh");
        cells.record(day14, gmt);
        check(cells.count(day14, gmt) == 1 && cells.count(day13, gmt) == 3, "days kept separate");

        // Codec roundtrip preserves both days.
        DailyCells loaded = new DailyCells();
        loaded.load(cells.save(), day14, gmt);
        check(loaded.count(day13, gmt) == 3 && loaded.count(day14, gmt) == 1, "codec roundtrip");

        // Malformed entries are skipped, never guessed; invalid dates rejected.
        DailyCells messy = new DailyCells();
        messy.load("garbage;2026-12-13=2;2026-13-40=9;=3;2026-12-14=x;2026-12-12=-1", day14, gmt);
        check(messy.count(day13, gmt) == 2, "valid entry kept");
        check(messy.count(day14, gmt) == 0, "non-numeric entry skipped");
        check(messy.count(at(2026, 12, 12, 12), gmt) == 0, "negative entry skipped");

        // Retention: a day older than KEEP_DAYS is pruned on load and on record.
        DailyCells stale = new DailyCells();
        stale.load(DailyCells.dayKey(oldDay, gmt) + "=3;" + DailyCells.dayKey(day14, gmt) + "=1", day14, gmt);
        check(stale.count(oldDay, gmt) == 0, "old day pruned on load");
        stale.record(day13, gmt);
        check(stale.count(oldDay, gmt) == 0 && stale.count(day13, gmt) == 1, "old day pruned on record");

        System.out.println("PASS daily cells: confirmations, goal, day separation, codec, retention");
    }
}
