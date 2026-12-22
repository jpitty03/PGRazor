package dev.pgrazor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Which Pokémon count as spare, and the tag run. */
public final class CleanupPlanTest {
    private static void expect(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void same(Object want, Object got) { expect(want == null ? got == null : want.equals(got), "expected " + want + " but got " + got); }

    /** changes: detail name, value, … */
    private static PokemonDump.Entry mon(int id, int dex, int iv, int cp, Object... changes) { return full(id, dex, iv, cp, false, 40, "", "", Collections.<String>emptyList(), changes); }
    private static PokemonDump.Entry full(int id, int dex, int iv, int cp, boolean shadow, int level, String nickname, String second, List<String> missing, Object... changes) {
        Object[] d = new Object[PokemonDump.DETAIL_FIELDS.size()];
        for (String no : new String[]{"shiny", "lucky", "purified", "favorite", "deployed", "inContest", "strong"}) d[PokemonDump.DETAIL_FIELDS.indexOf(no)] = false;
        for (String none : new String[]{"tags", "originEvents"}) d[PokemonDump.DETAIL_FIELDS.indexOf(none)] = Collections.emptyList();
        d[PokemonDump.DETAIL_FIELDS.indexOf("id")] = String.valueOf(id);
        for (int i = 0; i < changes.length; i += 2) d[PokemonDump.DETAIL_FIELDS.indexOf(changes[i])] = changes[i + 1];
        return new PokemonDump.Entry(dex, "Mon" + dex, shadow, cp, level, iv, iv, iv, "", "", second, nickname, d, missing);
    }
    private static String ids(List<PokemonDump.Entry> all) {
        StringBuilder out = new StringBuilder();
        for (PokemonDump.Entry e : all) out.append(out.length() > 0 ? " " : "").append(RenamePlan.id(e));
        return out.toString();
    }

    public static void main(String[] args) {
        special(); copies(); ranks(); groups(); run();
        System.out.println("CleanupPlan tests passed");
    }

    private static void special() {
        same(null, CleanupPlan.special(mon(1, 16, 3, 10)));
        Object[][] stays = {{"favorite", true}, {"shiny", true}, {"lucky", true}, {"purified", true}, {"deployed", true}, {"inContest", true},
            {"tags", Arrays.asList("7")}, {"originEvents", Arrays.asList("fest")}, {"costume", "PARTY_HAT"}, {"background", "SEOUL"}, {"max", "DYNAMAX"}, {"size", "XXL"}, {"size", "XXS"},
            {"shiny", null}, {"favorite", null}, {"id", null}, {"id", "0"}};
        for (Object[] s : stays) expect(CleanupPlan.special(mon(1, 16, 3, 10, s)) != null, "must stay: " + Arrays.toString(s));
        for (String size : new String[]{"XS", "M", "XL"}) same(null, CleanupPlan.special(mon(1, 16, 3, 10, "size", size)));
        for (int dex : new int[]{150, 151, 793}) expect(CleanupPlan.special(mon(1, dex, 3, 10)) != null, "must stay: dex " + dex);
        List<String> none = Collections.emptyList();
        expect(CleanupPlan.special(full(1, 16, 3, 10, true, 40, "", "", none)) != null, "shadow");
        expect(CleanupPlan.special(full(1, 16, 3, 10, false, 71, "", "", none)) != null, "powered up");
        same(null, CleanupPlan.special(full(1, 16, 3, 10, false, 70, "", "", none)));
        expect(CleanupPlan.special(full(1, 16, 3, 10, false, 40, "", "Surf", none)) != null, "second attack");
        expect(CleanupPlan.special(full(1, 16, 3, 10, false, 40, "Bob", "", none)) != null, "nickname");
        same(null, CleanupPlan.special(full(1, 16, 3, 10, false, 40, "Mon16", "", none)));
        // The game stopped sending a fact: nobody is spare.
        for (String fact : new String[]{"shiny", "costume", "tags", "size", "max", "background"}) same("with unknown details", CleanupPlan.special(full(1, 16, 3, 10, false, 40, "", "", Arrays.asList(fact))));
    }
    private static void copies() {
        List<PokemonDump.Entry> bag = Arrays.asList(mon(1, 16, 15, 100), mon(2, 16, 5, 90), mon(3, 16, 4, 80), mon(4, 16, 3, 500), mon(5, 16, 2, 70), mon(6, 19, 1, 10));
        // 1 and 2 have the best IVs, 4 the highest CP, 6 is the only one of its kind.
        same("3 5", ids(CleanupPlan.spare(bag, 2, 100).spare)); same("2 3 5", ids(CleanupPlan.spare(bag, 1, 100).spare)); same("", ids(CleanupPlan.spare(bag, 10, 100).spare));
        same("5", ids(CleanupPlan.spare(bag, 2, 20).spare));
        same("Stay: 4 best of their kind, 1 with good IVs.", CleanupPlan.spare(bag, 2, 20).keptLine());
        // Forms are different kinds. A shadow one is not a better copy; a favorite one is.
        same("", ids(CleanupPlan.spare(Arrays.asList(mon(1, 19, 9, 50), mon(2, 19, 1, 10, "form", "RATTATA_ALOLA")), 1, 100).spare));
        same("", ids(CleanupPlan.spare(Arrays.asList(full(1, 19, 15, 90, true, 40, "", "", Collections.<String>emptyList()), mon(2, 19, 1, 10)), 1, 100).spare));
        same("2", ids(CleanupPlan.spare(Arrays.asList(mon(1, 19, 15, 90, "favorite", true), mon(2, 19, 1, 10)), 1, 100).spare));
        same("", CleanupPlan.spare(Collections.<PokemonDump.Entry>emptyList(), 1, 100).keptLine());
    }
    private static void ranks() {
        List<PokemonDump.Entry> bag = new ArrayList<>(Arrays.asList(mon(1, 16, 15, 100)));
        for (int i = 2; i <= 6; i++) bag.add(mon(i, 16, 3, 10));
        Map<String, int[]> ranks = new HashMap<>();
        ranks.put("2", new int[]{50, 0}); ranks.put("3", new int[]{0, 7}); ranks.put("4", new int[]{51, 900}); ranks.put("5", new int[]{0, 0});
        CleanupPlan.Result r = CleanupPlan.spare(bag, 1, 100); CleanupPlan.keepRanks(r, ranks, 50);
        same("4 5", ids(r.spare)); same(2, r.kept.get("good for PvP")); same(1, r.kept.get("without a PvP rank answer"));
        r = CleanupPlan.spare(bag, 1, 100); CleanupPlan.keepRanks(r, Collections.<String, int[]>emptyMap(), 0); same("2 3 4 5 6", ids(r.spare));
    }
    private static void groups() {
        List<CleanupPlan.Group> g = CleanupPlan.groups(Arrays.asList(mon(1, 19, 3, 10, "form", "MON19_ALOLA"), mon(2, 16, 0, 10), mon(3, 16, 15, 99)));
        same(2, g.size()); same("Mon16", g.get(0).name); same("2 · IV 0–100% · CP up to 99", g.get(0).line()); same("Mon19 (alola)", g.get(1).name); same("1 · IV 20% · CP up to 10", g.get(1).line());
    }
    private static void run() {
        List<String> ids = new ArrayList<>(); for (int i = 1; i <= 90; i++) ids.add(String.valueOf(i));
        List<Integer> sent = new ArrayList<>(), done = new ArrayList<>();
        CleanupRun.Listener log = new CleanupRun.Listener() {
            public void sending(List<String> now) { sent.add(now.size()); }
            public void done(List<String> now) { done.add(now.size()); }
        };
        CleanupRun r = new CleanupRun(9, ids, true, log);
        String first = r.command(0, "AB");
        expect(first.startsWith("T|9|0|1,2,") && first.endsWith(",40|4142|1"), first); same(first, r.command(1000, "AB")); same(Arrays.asList(40), sent);
        r.answer(8, 0, "done", 40, "", 1000); r.answer(9, 1, "done", 40, "", 1000); same("Tagging: 0 of 90 tagged.", r.summary());
        r.answer(9, 0, "done", 38, "", 1000); same("Tagging: 38 of 90 tagged, 2 skipped.", r.summary());
        same("", r.command(1000 + CleanupRun.PAUSE_MS - 1, "AB")); expect(r.command(1000 + CleanupRun.PAUSE_MS, "AB").startsWith("T|9|1|41,"), "second part");
        r.stop(); same(CleanupRun.State.STOPPING, r.state()); r.answer(9, 1, "done", 40, "", 9000); same("Stopped: 78 of 90 tagged, 2 skipped.", r.summary());
        same(Arrays.asList(40, 40), done); same("", r.command(99999, "AB"));

        r = new CleanupRun(10, ids.subList(0, 41), false, log); expect(r.command(0, "AB").endsWith("|0"), "remove");
        r.answer(10, 0, "done", 40, "", 1); expect(r.command(5000, "AB").startsWith("T|10|1|41|"), "last part"); r.answer(10, 1, "done", 1, "", 5001); same("Done: 41 of 41 untagged.", r.summary()); expect(!r.active(), "ends");
        r = new CleanupRun(11, ids, true, log); r.command(0, "AB"); r.answer(11, 0, "error", 0, "You have no free tag.", 1); same("Stopped: 0 of 90 tagged. You have no free tag.", r.summary());
        r = new CleanupRun(12, ids, true, log); r.command(0, "AB"); same("", r.command(CleanupRun.ANSWER_MS, "AB")); same(CleanupRun.State.ERROR, r.state());
        r = new CleanupRun(13, ids, true, log); r.stop(); same(CleanupRun.State.STOPPED, r.state()); same("", r.command(0, "AB"));
    }
}
