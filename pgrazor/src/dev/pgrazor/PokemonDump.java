package dev.pgrazor;

import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import org.json.JSONArray;
import org.json.JSONObject;

/** Reads the native export rows and formats pokemon-dump.json and PvPoke import CSV rows. No Android framework calls. */
public final class PokemonDump {
    private PokemonDump() {}

    /** The fields after nickname, in pokemon-dump.json order. */
    static final List<String> DETAIL_FIELDS = Arrays.asList(
        "id", "shiny", "lucky", "purified", "form", "costume", "gender", "size",
        "caughtAt", "tradedAt", "favorite", "deployed");
    private static final List<String> TEXT_FIELDS = Arrays.asList("id", "form", "costume", "gender", "size");
    private static final List<String> NUMBER_FIELDS = Arrays.asList("caughtAt", "tradedAt");

    /**
     * One owned Pokemon. levelHalf is twice the level, plus one for a half level; -1 when the level is unknown.
     * details follows DETAIL_FIELDS: a String, Boolean, Long or null. missing names the fields the game build
     * did not supply; they are null too.
     */
    static final class Entry {
        final int dex, cp, levelHalf, atk, def, hp;
        final boolean shadow;
        final String name, fast, charged1, charged2, nickname;
        final Object[] details;
        final List<String> missing;

        Entry(int dex, String name, boolean shadow, int cp, int levelHalf, int atk, int def, int hp,
              String fast, String charged1, String charged2, String nickname, Object[] details, List<String> missing) {
            if (details.length != DETAIL_FIELDS.size()) throw new IllegalArgumentException("details must follow DETAIL_FIELDS");
            this.dex = dex; this.name = name; this.shadow = shadow; this.cp = cp; this.levelHalf = levelHalf;
            this.atk = atk; this.def = def; this.hp = hp;
            this.fast = fast; this.charged1 = charged1; this.charged2 = charged2; this.nickname = nickname;
            this.details = details.clone(); this.missing = missing;
        }
    }

    /** Native rows to entries. names maps dex numbers to species names; null or a missing entry gives "#dex". */
    static List<Entry> entries(JSONArray rows, JSONObject names) {
        List<Entry> out = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            int dex = r.optInt("dex");
            JSONArray charged = r.optJSONArray("charged");
            String fallback = "#" + dex;
            String name = names == null ? fallback : names.optString(String.valueOf(dex), fallback);
            Object[] details = new Object[DETAIL_FIELDS.size()];
            List<String> missing = new ArrayList<>();
            for (int k = 0; k < details.length; k++) {
                String key = DETAIL_FIELDS.get(k);
                if (!r.has(key)) missing.add(key);
                else if (!r.isNull(key)) details[k] = TEXT_FIELDS.contains(key) ? r.optString(key)
                    : NUMBER_FIELDS.contains(key) ? (Object) r.optLong(key) : (Object) r.optBoolean(key);
            }
            out.add(new Entry(dex, name, r.optBoolean("shadow"), r.optInt("cp"), r.optInt("levelHalf", -1),
                r.optInt("atk"), r.optInt("def"), r.optInt("hp"), r.optString("fast"),
                charged == null ? "" : charged.optString(0), charged == null ? "" : charged.optString(1),
                r.optString("nickname"), details, missing));
        }
        return out;
    }

    // shortcut: base species only, forms not mapped (Alola, Mega, Gigantamax), upgrade to the pvp snapshot ids in pgrazor/native/schema/pvp/snapshot.json when forms are needed.
    static String speciesId(String name) {
        String plain = name.replace("\u2640", "female").replace("\u2642", "male");
        plain = Normalizer.normalize(plain, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    /**
     * The export file name for one run, such as pokemon-dump-20261205-165500.json. Each run gets new names, so it
     * never has to replace an older file that MediaStore no longer counts as ours.
     */
    static String fileName(String base, String extension, long millis, TimeZone zone) {
        SimpleDateFormat stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT);
        stamp.setTimeZone(zone);
        return base + "-" + stamp.format(new Date(millis)) + "." + extension;
    }

    static String levelText(int levelHalf) {
        return levelHalf % 2 == 1 ? (levelHalf / 2) + ".5" : String.valueOf(levelHalf / 2);
    }

    static String pvpokeRow(Entry e) {
        return speciesId(e.name) + (e.shadow ? "-shadow" : "")
            + "," + orNone(e.fast) + "," + orNone(e.charged1) + "," + orNone(e.charged2)
            + "," + levelText(e.levelHalf) + "," + e.atk + "," + e.def + "," + e.hp;
    }

    /** The CSV header. PvPoke's import skips a line whose first field is not a species id, so the file still imports. */
    static final String CSV_HEADER = "pokemon,fast,charged1,charged2,level,atk,def,hp";

    /** The header, then rows sorted by CP ascending. Rows without a known level cannot be imported and are left out. */
    static String csv(List<Entry> rows) {
        StringBuilder out = new StringBuilder(CSV_HEADER).append('\n');
        for (Entry e : byCp(rows)) if (e.levelHalf >= 0) out.append(pvpokeRow(e)).append('\n');
        return out.toString();
    }

    /** The pokemon-dump.json array, in the order given. */
    static String json(List<Entry> rows) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            Entry e = rows.get(i);
            if (i > 0) out.append(',');
            out.append("{\"dex\":").append(e.dex)
                .append(",\"name\":").append(jsonString(e.name))
                .append(",\"shadow\":").append(e.shadow)
                .append(",\"cp\":").append(e.cp)
                .append(",\"level\":").append(e.levelHalf >= 0 ? levelText(e.levelHalf) : "null")
                .append(",\"atk\":").append(e.atk)
                .append(",\"def\":").append(e.def)
                .append(",\"hp\":").append(e.hp)
                .append(",\"fast\":").append(jsonString(e.fast))
                .append(",\"charged\":[").append(jsonString(e.charged1)).append(',').append(jsonString(e.charged2)).append(']')
                .append(",\"nickname\":").append(jsonString(e.nickname));
            for (int k = 0; k < e.details.length; k++) {
                Object v = e.details[k];
                out.append(",\"").append(DETAIL_FIELDS.get(k)).append("\":")
                    .append(v instanceof String ? jsonString((String) v) : String.valueOf(v));
            }
            out.append('}');
        }
        return out.append(']').toString();
    }

    static String jsonString(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 0x20) out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            else out.append(c);
        }
        return out.append('"').toString();
    }

    static List<Entry> byCp(List<Entry> rows) {
        List<Entry> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparingInt(e -> e.cp));
        return sorted;
    }

    /** For each detail field the game build did not supply, the number of Pokemon without it, in JSON order. */
    static Map<String, Integer> missingCounts(List<Entry> rows) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String key : DETAIL_FIELDS) {
            int n = 0;
            for (Entry e : rows) if (e.missing.contains(key)) n++;
            if (n > 0) counts.put(key, n);
        }
        return counts;
    }

    static String summary(int count, String location, int withoutLevel, boolean named, Map<String, Integer> missing) {
        StringBuilder out = new StringBuilder("Exported " + count + " Pokemon to " + location + ".");
        if (withoutLevel > 0) out.append(' ').append(withoutLevel).append(" without a known level are left out of the CSV.");
        if (!named) out.append(" Move names unavailable; move ids were written.");
        if (!missing.isEmpty()) {
            out.append(" Not available, written as null:");
            String separator = " ";
            for (Map.Entry<String, Integer> m : missing.entrySet()) {
                out.append(separator).append(m.getKey()).append(" (").append(m.getValue()).append(" Pokemon)");
                separator = ", ";
            }
            out.append('.');
        }
        return out.toString();
    }

    private static String orNone(String move) {
        return move.isEmpty() ? "none" : move;
    }
}
