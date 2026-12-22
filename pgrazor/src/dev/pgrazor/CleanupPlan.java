package dev.pgrazor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Finds Pokémon that are probably safe to transfer: spare copies with weak IVs and nothing special. No Android calls. */
final class CleanupPlan {
    private CleanupPlan() {}

    static final int[] KEEP = {1, 2, 3, 5, 10};
    static final int[] MAX_IV = {50, 67, 80, 90, 100};
    /** The best Great or Ultra League IV rank that is still worth a slot; 0 = do not look at ranks. */
    static final int[] PVP = {0, 10, 25, 50, 100, 250};
    /** A wild Pokémon is level 35 at most, so a higher one was powered up. */
    private static final int WILD_MAX_LEVEL_HALF = 70;
    /** Without one of these facts a Pokémon stays: it could be special. */
    private static final String[] NEEDED = {"id", "shiny", "lucky", "purified", "costume", "size", "favorite", "deployed", "max", "background", "tags", "originEvents", "inContest"};

    /** Spare Pokémon of one species and form. */
    static final class Group {
        final String name; final List<PokemonDump.Entry> spare = new ArrayList<>();
        Group(String name) { this.name = name; }
        String line() {
            int low = 100, high = 0, cp = 0;
            for (PokemonDump.Entry e : spare) { int iv = iv(e); low = Math.min(low, iv); high = Math.max(high, iv); cp = Math.max(cp, e.cp); }
            return spare.size() + " · IV " + (low == high ? low + "%" : low + "–" + high + "%") + " · CP up to " + cp;
        }
    }
    static final class Result {
        final List<PokemonDump.Entry> spare = new ArrayList<>();
        /** Why the others stay, with how many. */
        final Map<String, Integer> kept = new LinkedHashMap<>();
        private void keep(String why) { Integer n = kept.get(why); kept.put(why, n == null ? 1 : n + 1); }
        String keptLine() {
            List<Map.Entry<String, Integer>> all = new ArrayList<>(kept.entrySet());
            all.sort((a, b) -> b.getValue() - a.getValue());
            StringBuilder out = new StringBuilder();
            for (Map.Entry<String, Integer> k : all) out.append(out.length() == 0 ? "Stay: " : ", ").append(k.getValue()).append(' ').append(k.getKey());
            return out.length() == 0 ? "" : out.append('.').toString();
        }
    }

    static int iv(PokemonDump.Entry e) { return RenamePlan.percent(e.atk, e.def, e.hp); }

    /** The spare ones before PvP ranks are known. keep: best copies per species and form; maxIv: percent. */
    static Result spare(List<PokemonDump.Entry> bag, int keep, int maxIv) {
        Result out = new Result();
        Map<String, List<PokemonDump.Entry>> kinds = new LinkedHashMap<>();
        for (PokemonDump.Entry e : bag) {
            // A shadow Pokémon has other uses, so it is not a better copy of a normal one.
            if (!e.shadow) kinds.computeIfAbsent(kind(e), k -> new ArrayList<>()).add(e);
        }
        Set<PokemonDump.Entry> best = new LinkedHashSet<>();
        for (List<PokemonDump.Entry> same : kinds.values()) {
            same.sort(Comparator.comparingInt((PokemonDump.Entry e) -> -(e.atk + e.def + e.hp)).thenComparingInt(e -> -e.cp));
            best.addAll(same.subList(0, Math.min(keep, same.size())));
            best.add(java.util.Collections.max(same, Comparator.comparingInt(e -> e.cp)));
        }
        for (PokemonDump.Entry e : bag) {
            String why = special(e);
            if (why == null && best.contains(e)) why = "best of their kind";
            if (why == null && iv(e) > maxIv) why = "with good IVs";
            if (why == null) out.spare.add(e); else out.keep(why);
        }
        return out;
    }

    /** Takes out the ones with a good Great or Ultra League rank. ranks: id to {great, ultra}, 0 = none. */
    static void keepRanks(Result result, Map<String, int[]> ranks, int limit) {
        if (limit <= 0) return;
        for (java.util.Iterator<PokemonDump.Entry> i = result.spare.iterator(); i.hasNext();) {
            int[] r = ranks.get(RenamePlan.id(i.next()));
            String why = r == null ? "without a PvP rank answer" : r[0] > 0 && r[0] <= limit || r[1] > 0 && r[1] <= limit ? "good for PvP" : null;
            if (why != null) { i.remove(); result.keep(why); }
        }
    }

    static List<Group> groups(List<PokemonDump.Entry> spare) {
        Map<String, Group> out = new LinkedHashMap<>();
        for (PokemonDump.Entry e : spare) out.computeIfAbsent(kind(e), k -> new Group(label(e))).spare.add(e);
        List<Group> all = new ArrayList<>(out.values());
        all.sort(Comparator.comparingInt((Group g) -> -g.spare.size()).thenComparing(g -> g.name));
        return all;
    }

    /** Why a Pokémon always stays, or null. */
    static String special(PokemonDump.Entry e) {
        for (String key : NEEDED) if (e.missing.contains(key)) return "with unknown details";
        if (RenamePlan.id(e) == null) return "with unknown details";
        if (yes(e, "favorite")) return "favorite";
        if (yes(e, "shiny")) return "shiny";
        if (yes(e, "lucky")) return "lucky";
        if (e.shadow || yes(e, "purified")) return "shadow or purified";
        if (yes(e, "deployed") || yes(e, "inContest")) return "in a gym or Showcase";
        if (some(e, "tags")) return "with a tag";
        if (text(e, "costume") || text(e, "background") || some(e, "originEvents")) return "from an event";
        if (text(e, "max")) return "Dynamax or Gigantamax";
        Object size = RenamePlan.detail(e, "size");
        if ("XXS".equals(size) || "XXL".equals(size)) return "XXS or XXL";
        if (PokemonCategories.matches(PokemonCategories.LEGENDARY, e.dex, false) || PokemonCategories.matches(PokemonCategories.MYTHICAL, e.dex, false)
            || PokemonCategories.matches(PokemonCategories.ULTRA_BEAST, e.dex, false)) return "Legendary, Mythical or Ultra Beast";
        if (!e.nickname.isEmpty() && !e.nickname.equals(e.name)) return "with a nickname";
        if (e.levelHalf > WILD_MAX_LEVEL_HALF || !e.charged2.isEmpty()) return "powered up or with a second attack";
        return null;
    }
    private static boolean yes(PokemonDump.Entry e, String key) { return !Boolean.FALSE.equals(RenamePlan.detail(e, key)); }
    private static boolean text(PokemonDump.Entry e, String key) { Object v = RenamePlan.detail(e, key); return v instanceof String && !((String) v).isEmpty(); }
    private static boolean some(PokemonDump.Entry e, String key) { Object v = RenamePlan.detail(e, key); return v instanceof List && !((List<?>) v).isEmpty(); }
    private static String kind(PokemonDump.Entry e) { return e.dex + "|" + RenamePlan.detail(e, "form"); }
    private static String label(PokemonDump.Entry e) {
        Object form = RenamePlan.detail(e, "form");
        if (!(form instanceof String) || ((String) form).isEmpty()) return e.name;
        String f = ((String) form).toLowerCase(java.util.Locale.ROOT), own = PokemonDump.speciesId(e.name) + "_";
        if (f.startsWith(own)) f = f.substring(own.length());
        return e.name + " (" + f.replace('_', ' ') + ")";
    }
}
