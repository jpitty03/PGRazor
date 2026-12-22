package dev.pgrazor;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Builds Pokémon names from a template and lists which Pokémon get a new name. No Android calls. */
final class RenamePlan {
    private RenamePlan() {}

    /** The game stops a Pokémon name at 12 characters. */
    static final int MAX_NAME = 12;
    /** Ready-made templates. The first is the default. */
    static final String[] TEMPLATES = {"{name}{iv}", "{iv}{name}", "{name}{pct}", "{pct} {name}", "{name}{hex}", "L{level} {name}", "G{gl} {name}", "U{ul} {name}"};
    static final String[] PARTS = {"name", "iv", "hex", "pct", "atk", "def", "hp", "level", "gl", "ul"};

    /** One Pokémon and its new name. */
    static final class Item {
        final String id, from, to, species;
        Item(String id, String from, String to, String species) { this.id = id; this.from = from; this.to = to; this.species = species; }
        /** The game shows the species name when there is no nickname. */
        String line() { return shown(from) + "  →  " + shown(to); }
        private String shown(String name) { return name.isEmpty() ? species : name; }
    }

    /** 0–15 as one character: ⓪, ① to ⑮. */
    static String circled(int n) {
        if (n < 0 || n > 15) return "?";
        return String.valueOf(n == 0 ? '\u24ea' : (char) ('\u2460' + n - 1));
    }
    static int percent(int atk, int def, int hp) { return Math.round((atk + def + hp) * 100f / 45); }

    static boolean needsRanks(String template) { return template.contains("{gl}") || template.contains("{ul}"); }

    /** Null when the template can be used, else what is wrong with it. */
    static String problem(String template) {
        String t = template == null ? "" : template.trim();
        if (t.isEmpty()) return "Enter a name template.";
        boolean part = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isISOControl(c)) return "Remove the control character.";
            if (c == '}') return "A } has no matching {.";
            if (c != '{') continue;
            int end = t.indexOf('}', i);
            if (end < 0) return "A { has no matching }.";
            String key = t.substring(i + 1, end);
            if (!java.util.Arrays.asList(PARTS).contains(key)) return "Unknown part {" + key + "}.";
            part = true; i = end;
        }
        return part ? null : "Use at least one part, for example {name} or {iv}.";
    }

    /**
     * The name for one Pokémon, or null when a part is unknown (no level, or no rank in that league).
     * {name} gives up its last letters first, so the numbers always fit. ranks holds Great and Ultra League.
     */
    static String name(String template, PokemonDump.Entry e, int[] ranks) {
        StringBuilder out = new StringBuilder();
        int nameAt = -1;
        String t = template.trim();
        for (int i = 0; i < t.length(); i++) {
            if (t.charAt(i) != '{') { out.append(t.charAt(i)); continue; }
            int end = t.indexOf('}', i);
            String key = t.substring(i + 1, end), value;
            i = end;
            switch (key) {
                case "name":
                    if (nameAt < 0) { nameAt = out.length(); continue; }
                    value = ""; break;
                case "iv": value = circled(e.atk) + circled(e.def) + circled(e.hp); break;
                case "hex": value = String.format(Locale.ROOT, "%X%X%X", e.atk, e.def, e.hp); break;
                case "pct": value = String.valueOf(percent(e.atk, e.def, e.hp)); break;
                case "atk": value = String.valueOf(e.atk); break;
                case "def": value = String.valueOf(e.def); break;
                case "hp": value = String.valueOf(e.hp); break;
                case "level": if (e.levelHalf < 0) return null; value = PokemonDump.levelText(e.levelHalf); break;
                default:
                    int rank = ranks == null ? 0 : ranks["gl".equals(key) ? 0 : 1];
                    if (rank <= 0) return null;
                    value = String.valueOf(rank);
            }
            out.append(value);
        }
        if (nameAt >= 0) out.insert(nameAt, cut(e.name, MAX_NAME - out.length()));
        return cut(out.toString().trim(), MAX_NAME).trim();
    }

    /** The first characters that fit; never half of a surrogate pair. */
    static String cut(String text, int max) {
        if (max <= 0) return "";
        if (text.length() <= max) return text;
        return text.substring(0, Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max);
    }

    /**
     * The Pokémon in scope. tag is a tag id or null, since the earliest catch time or 0. With keepOwn, a
     * nickname that is not in ours (names this feature gave, by Pokémon id) stays.
     */
    static List<PokemonDump.Entry> scope(List<PokemonDump.Entry> bag, String tag, long since, boolean keepOwn, Map<String, String> ours) {
        List<PokemonDump.Entry> out = new ArrayList<>();
        for (PokemonDump.Entry e : bag) {
            String id = id(e);
            if (id == null) continue;
            if (tag != null && !(detail(e, "tags") instanceof List && ((List<?>) detail(e, "tags")).contains(tag))) continue;
            Object caught = detail(e, "caughtAt");
            if (since > 0 && !(caught instanceof Long && (Long) caught >= since)) continue;
            if (keepOwn && !e.nickname.isEmpty() && !e.nickname.equals(e.name) && !e.nickname.equals(ours.get(id))) continue;
            out.add(e);
        }
        return out;
    }

    /** Leaves out Pokémon that already have the name, and those whose name cannot be built. */
    static List<Item> items(String template, List<PokemonDump.Entry> chosen, Map<String, int[]> ranks) {
        List<Item> out = new ArrayList<>();
        for (PokemonDump.Entry e : chosen) {
            String to = name(template, e, ranks.get(id(e)));
            if (to == null || to.isEmpty() || to.equals(e.nickname)) continue;
            out.add(new Item(id(e), e.nickname, to, e.name));
        }
        return out;
    }

    static String id(PokemonDump.Entry e) {
        Object id = detail(e, "id");
        return id instanceof String && ((String) id).matches("[1-9][0-9]{0,19}") ? (String) id : null;
    }
    private static Object detail(PokemonDump.Entry e, String key) { return e.details[PokemonDump.DETAIL_FIELDS.indexOf(key)]; }

    static String hex(String text) {
        StringBuilder out = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
}
