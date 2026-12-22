package dev.pgrazor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Names from templates, the choice of Pokémon, the one-at-a-time run and the undo list. */
public final class RenamePlanTest {
    private static void expect(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void same(Object want, Object got) { expect(want == null ? got == null : want.equals(got), "expected " + want + " but got " + got); }

    static PokemonDump.Entry mon(String id, String species, String nickname, int atk, int def, int hp, int levelHalf, long caught, String... tags) {
        Object[] details = new Object[PokemonDump.DETAIL_FIELDS.size()];
        details[PokemonDump.DETAIL_FIELDS.indexOf("id")] = id;
        details[PokemonDump.DETAIL_FIELDS.indexOf("caughtAt")] = caught;
        details[PokemonDump.DETAIL_FIELDS.indexOf("tags")] = Arrays.asList(tags);
        return new PokemonDump.Entry(1, species, false, 100, levelHalf, atk, def, hp, "", "", "", nickname, details, Collections.<String>emptyList());
    }

    public static void main(String[] args) throws Exception {
        names(); templates(); scope(); run(); log();
        System.out.println("RenamePlan tests passed");
    }

    private static void names() {
        same("⓪", RenamePlan.circled(0)); same("①", RenamePlan.circled(1)); same("⑮", RenamePlan.circled(15)); same("?", RenamePlan.circled(16));
        PokemonDump.Entry e = mon("1", "Charizard", "", 15, 0, 9, 81, 0);
        same("Charizard⑮⓪⑨", RenamePlan.name("{name}{iv}", e, null));
        same("⑮⓪⑨Charizard", RenamePlan.name("{iv}{name}", e, null));
        same("CharizardF09", RenamePlan.name("{name}{hex}", e, null));
        same("53 Charizard", RenamePlan.name("{pct} {name}", e, null));
        same("L40.5 Chariz", RenamePlan.name("L{level} {name}", e, null));
        same("G7 Charizard", RenamePlan.name("G{gl} {name}", e, new int[]{7, 0}));
        same(null, RenamePlan.name("U{ul} {name}", e, new int[]{7, 0}));
        same(null, RenamePlan.name("{gl}", e, null));
        same(null, RenamePlan.name("{level}", mon("1", "Mew", "", 1, 1, 1, -1, 0), null));
        same("Crabominable", RenamePlan.name("{name}", mon("1", "Crabominable", "", 1, 1, 1, 2, 0), null));
        same("Crabomina①①①", RenamePlan.name("{name}{iv}", mon("1", "Crabominable", "", 1, 1, 1, 2, 0), null));
        same("15/0/9", RenamePlan.name("{atk}/{def}/{hp}", e, null));
        same("abcdefghijkl", RenamePlan.name("abcdefghijklmn{name}", e, null));
        same("a", RenamePlan.cut("a😀", 2)); same("a😀", RenamePlan.cut("a😀", 3));
        same(100, RenamePlan.percent(15, 15, 15)); same(98, RenamePlan.percent(15, 15, 14)); same(0, RenamePlan.percent(0, 0, 0));
    }
    private static void templates() {
        for (String t : RenamePlan.TEMPLATES) same(null, RenamePlan.problem(t));
        for (String t : new String[]{null, " ", "abc", "{name", "name}", "{nope}", "{name}\n{iv}"}) expect(RenamePlan.problem(t) != null, "refuse " + t);
        expect(RenamePlan.needsRanks("G{gl}") && RenamePlan.needsRanks("{ul}") && !RenamePlan.needsRanks("{name}{iv}"), "ranks only when used");
        same("e29391", RenamePlan.hex("ⓑ")); same("", RenamePlan.hex(""));
    }
    private static void scope() {
        PokemonDump.Entry plain = mon("1", "Eevee", "", 1, 2, 3, 2, 100, "t1"), named = mon("2", "Eevee", "Buddy", 1, 2, 3, 2, 200, "t1", "t2"),
            ours = mon("3", "Eevee", "Eevee①", 1, 2, 3, 2, 300), noId = mon(null, "Eevee", "", 1, 2, 3, 2, 400, "t1"), species = mon("5", "Eevee", "Eevee", 1, 2, 3, 2, 500);
        List<PokemonDump.Entry> bag = Arrays.asList(plain, named, ours, noId, species);
        Map<String, String> given = Collections.singletonMap("3", "Eevee①");
        same(Arrays.asList(plain, named, ours, species), RenamePlan.scope(bag, null, 0, false, given));
        same(Arrays.asList(plain, ours, species), RenamePlan.scope(bag, null, 0, true, given));
        same(Arrays.asList(plain, named), RenamePlan.scope(bag, "t1", 0, false, given));
        same(Arrays.asList(named, ours, species), RenamePlan.scope(bag, null, 200, false, given));
        List<RenamePlan.Item> items = RenamePlan.items("{name}①", Arrays.asList(plain, ours), new HashMap<>());
        same(1, items.size()); same("Eevee  →  Eevee①", items.get(0).line());
        same(0, RenamePlan.items("{gl}", Arrays.asList(plain), new HashMap<>()).size());
    }

    private static List<RenamePlan.Item> three() {
        return Arrays.asList(new RenamePlan.Item("1", "", "A", "S"), new RenamePlan.Item("2", "x", "B", "S"), new RenamePlan.Item("3", "", "C", "S"));
    }
    private static void run() {
        List<String> renamed = new ArrayList<>();
        RenameRun r = new RenameRun(9, three(), i -> renamed.add(i.id));
        String first = r.command(1000);
        same("N|9|0|1||41", first); same(first, r.command(1050));
        r.answer(8, 0, "done", "", 1100); r.answer(9, 1, "done", "", 1100); same(0, r.done());
        r.answer(9, 0, "done", "", 1100); same(Arrays.asList("1"), renamed);
        same("", r.command(1100 + RenameRun.PAUSE_MS - 1));
        same("N|9|1|2|78|42", r.command(1100 + RenameRun.PAUSE_MS + RenameRun.PAUSE_EXTRA_MS));
        r.answer(9, 1, "skipped", "Name changed", 5000); same("N|9|2|3||43", r.command(5000));
        r.stop(); expect(r.active(), "a sent rename still finishes");
        r.answer(9, 2, "done", "", 5100); same(RenameRun.State.DONE, r.state());
        same("Done: 2 of 3 renamed, 1 skipped. Last skip: Name changed", r.summary()); same("", r.command(9999));

        r = new RenameRun(1, three(), i -> {}); r.command(0); same(null, r.unsure()); r.answer(1, 0, "error", "Refused", 1); same("1", r.unsure().id);
        same(RenameRun.State.ERROR, r.state()); same("", r.command(99999));
        r = new RenameRun(1, three(), i -> {}); r.command(0); same("", r.command(RenameRun.ANSWER_MS)); same(RenameRun.State.ERROR, r.state());
        r = new RenameRun(1, three(), i -> {}); r.stop(); same(RenameRun.State.STOPPED, r.state());
        r = new RenameRun(1, three(), i -> {}); r.command(0); r.stop(); r.answer(1, 0, "done", "", 1); same(RenameRun.State.STOPPED, r.state()); same(1, r.done());
        same(RenameRun.State.DONE, new RenameRun(1, new ArrayList<>(), i -> {}).state());
        same(1L, RenameRun.minutes(1)); same(5L, RenameRun.minutes(100));
    }
    private static void log() throws Exception {
        RenameLog log = new RenameLog();
        log.add(new RenamePlan.Item("1", "", "A", "Mew")); log.add(new RenamePlan.Item("1", "A", "B", "Mew")); log.add(new RenamePlan.Item("2", "x\"", "Ⓨ", "Abra"));
        log = RenameLog.read(log.text());
        same(2, log.size()); same("B", log.names().get("1"));
        List<RenamePlan.Item> back = log.undo();
        same("B", back.get(0).from); same("", back.get(0).to); same("x\"", back.get(1).to); same("B  →  Mew", back.get(0).line());
        log.add(back.get(0)); same(1, log.size());
        log.add(new RenamePlan.Item("2", "by hand", "C", "Abra")); same("by hand", log.undo().get(0).to);
        log.maybe(new RenamePlan.Item("2", "C", "D", "Abra")); same("C", log.names().get("2"));
        log.maybe(new RenamePlan.Item("3", "", "E", "Onix")); same("E", log.names().get("3")); log.forget("3");
        log.forget("2"); same(0, log.size());
    }
}
