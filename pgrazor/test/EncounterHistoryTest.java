package dev.pgrazor;

import java.util.Arrays;

public final class EncounterHistoryTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static EncounterHistory.Entry entry(long at, int dex, String eid) {
        return new EncounterHistory.Entry(at, dex, 0, 0, Boolean.TRUE, 15, 15, 15, 1500, 30, "wild", 1.0, 2.0, eid);
    }

    public static void main(String[] args) {
        EncounterHistory active = new EncounterHistory();
        active.record(entry(1000, 25, "old"));
        check(!active.prune(1000 + EncounterHistory.KEEP_MS), "keep cutoff");
        check(active.prune(1001 + EncounterHistory.KEEP_MS) && active.entries().isEmpty(), "expire while active");
        EncounterHistory history = new EncounterHistory();
        check(history.record(entry(1000, 25, "e1")), "first encounter recorded");
        check(!history.record(entry(2000, 25, "e1")), "same encounter id is a duplicate");
        check(history.record(entry(2000 + 6 * 60_000L, 25, "")), "anonymous encounter recorded");
        check(!history.record(entry(2000 + 10 * 60_000L, 25, "")), "anonymous repeat within five minutes at same place is a duplicate");
        check(history.record(entry(2000 + 12 * 60_000L, 25, "")), "new anonymous encounter after five minutes recorded");
        check(history.record(entry(2000 + 12 * 60_000L, 26, "")), "different species at same place recorded");
        check(history.entries().size() == 4, "four distinct encounters kept: " + history.entries().size());

        EncounterHistory.Entry unknown = new EncounterHistory.Entry(3000, 133, 0, 0, null, -1, -1, -1, 0, 0, "lure",
            Double.NaN, Double.NaN, "e|bad\nid");
        check(history.record(unknown), "encounter with unknown traits and place recorded");
        check(history.entries().get(4).shiny == null, "unknown shiny stays unknown");
        check(Double.isNaN(history.entries().get(4).lat), "unknown place stays unknown");
        check("ebadid".equals(history.entries().get(4).encounterId), "encounter id sanitized for storage: " + history.entries().get(4).encounterId);

        EncounterHistory restored = new EncounterHistory();
        restored.load(history.save(), 4000);
        check(restored.entries().size() == 5, "save/load roundtrip keeps entries");
        EncounterHistory.Entry copy = restored.entries().get(0);
        check(copy.dex == 25 && Boolean.TRUE.equals(copy.shiny) && copy.atk == 15 && copy.levelHalf == 30
            && "e1".equals(copy.encounterId) && "wild".equals(copy.kind), "roundtrip preserves fields");

        check(restored.query(null, false).size() == 5, "unfiltered query returns all");
        check(restored.query(null, true).size() == 4, "shiny-only query keeps known shinies only");
        check(restored.query("25", false).size() == 3, "dex query matches all dex 25 encounters");
        check(restored.query("99", false).isEmpty(), "non-matching query is empty");

        EncounterHistory old = new EncounterHistory();
        check(old.record(entry(1000, 25, "old")), "old encounter recorded");
        old.load(old.save(), 1000 + 31 * 24 * 3600_000L);
        check(old.entries().isEmpty(), "entries older than retention are pruned on load");

        EncounterHistory capped = new EncounterHistory();
        for (int i = 0; i < EncounterHistory.MAX_ENTRIES + 50; i++)
            check(capped.record(entry(1000 + i, 25, "id" + i)), "record " + i);
        check(capped.entries().size() == EncounterHistory.MAX_ENTRIES, "entry cap enforced");
        check("id50".equals(capped.entries().get(0).encounterId), "oldest entries evicted first");

        EncounterHistory malformed = new EncounterHistory();
        malformed.load("garbage\n1|25|0\n999999999999999999999|25|0|0|1|15|15|15|100|20|wild|1000000|2000000|x", 5000);
        check(malformed.entries().isEmpty(), "malformed stored lines are skipped");
        malformed.record(entry(1000, 25, "x"));
        malformed.clear();
        check(malformed.entries().isEmpty() && malformed.save().isEmpty(), "clear empties history");

        check(!history.record(entry(0, 25, "bad-time")), "zero time rejected");
        check(!history.record(entry(1000, 0, "bad-dex")), "zero dex rejected");
        check(!history.record(null), "null entry rejected");

        System.out.println("PASS encounter history: dedupe, retention, cap, roundtrip, queries");
    }
}
