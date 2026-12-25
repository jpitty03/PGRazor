package dev.pgrazor;

import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The raid bosses caught, and those that got away, in the latest Auto-Raid run, for {@link RaidCatchesDialog}. Device-wide and saved
 * after each one: a multi-account run restarts the game on every account switch and must keep its list.
 * Starting a new run clears it. Accounts are kept by saved-account id; no trainer names or locations.
 */
final class RaidCatches {
    private RaidCatches() {}
    private static final String PREFS = "pgrazor-raid-catches-v1", KEY = "run";
    static final int MAX_ROWS = 1000;

    static final class Entry {
        final long at;
        final int dex, attack, defense, stamina;  // IVs are -1 when the game's values could not be read
        final boolean shiny, fled;
        final String account;                     // saved-account id in a multi-account run, else ""
        Entry(long at, int dex, int attack, int defense, int stamina, boolean shiny, String account, boolean fled) {
            this.at = at; this.dex = dex; this.attack = attack; this.defense = defense; this.stamina = stamina;
            this.shiny = shiny; this.account = account; this.fled = fled;
        }
        boolean known() { return iv(attack) && iv(defense) && iv(stamina); }
        boolean hundo() { return attack == 15 && defense == 15 && stamina == 15; }
        /** "15/14/13 · 93%", or "IV unknown". */
        String ivs() {
            return known() ? attack + "/" + defense + "/" + stamina + " · "
                + Math.round((attack + defense + stamina) * 100 / 45f) + "%" : "IV unknown";
        }
        private static boolean iv(int v) { return v >= 0 && v <= 15; }
        private String line() {
            return at + "|" + dex + "|" + attack + "|" + defense + "|" + stamina + "|" + (shiny ? 1 : 0) + "|" + account + "|" + (fled ? 1 : 0);
        }
        private static Entry parse(String line) {
            try {
                String[] p = line.split("\\|");
                return p.length != 8 ? null : new Entry(Long.parseLong(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                    Integer.parseInt(p[3]), Integer.parseInt(p[4]), "1".equals(p[5]), p[6], "1".equals(p[7]));
            } catch (NumberFormatException damaged) { return null; }
        }
    }

    /** The saved text, to tell cheaply whether the list changed. */
    static synchronized String saved() {
        SharedPreferences store = AccountSwitcher.runStore(PREFS);
        return store == null ? "" : store.getString(KEY, "");
    }

    /** Oldest first. */
    static synchronized List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        for (String line : saved().split("\n")) {
            Entry e = Entry.parse(line);
            if (e != null) out.add(e);
        }
        return out;
    }

    static synchronized void clear() { save(Collections.emptyList()); }

    static synchronized void add(Entry entry) {
        List<Entry> rows = list();
        rows.add(entry);
        save(rows.subList(Math.max(0, rows.size() - MAX_ROWS), rows.size()));
    }

    private static void save(List<Entry> rows) {
        SharedPreferences store = AccountSwitcher.runStore(PREFS);
        if (store == null) return;
        StringBuilder out = new StringBuilder();
        for (Entry e : rows) { if (out.length() > 0) out.append('\n'); out.append(e.line()); }
        store.edit().putString(KEY, out.toString()).commit();
    }

    /** "None yet" or e.g. "12 caught · 1 at 100% · 2 shiny · 1 got away"; the 100% and shiny counts are of caught bosses. */
    static String summary(List<Entry> rows) {
        if (rows.isEmpty()) return "None yet";
        int caught = 0, hundos = 0, shinies = 0;
        for (Entry e : rows) if (!e.fled) { caught++; if (e.hundo()) hundos++; if (e.shiny) shinies++; }
        return caught + " caught" + (hundos > 0 ? " · " + hundos + " at 100%" : "") + (shinies > 0 ? " · " + shinies + " shiny" : "")
            + (rows.size() > caught ? " · " + (rows.size() - caught) + " got away" : "");
    }
}
