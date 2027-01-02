package dev.pgrazor;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** Exercises the owned-Pokemon export: native row parsing, PvPoke species ids, CSV rows, CP order, levels and JSON. */
public final class PokemonDumpTest {
    private static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final Object[] NO_DETAILS = new Object[PokemonDump.DETAIL_FIELDS.size()];

    private static PokemonDump.Entry entry(int dex, String name, boolean shadow, int cp, int levelHalf, int atk, int def, int hp,
                                           String fast, String charged1, String charged2) {
        return new PokemonDump.Entry(dex, name, shadow, cp, levelHalf, atk, def, hp, fast, charged1, charged2, "",
            NO_DETAILS, Collections.<String>emptyList());
    }

    private static final String FULL_DETAILS = ",\"id\":\"4939236159174654793\",\"shiny\":true,\"lucky\":false,"
        + "\"purified\":false,\"form\":\"RAICHU_ALOLA\",\"costume\":null,\"gender\":\"FEMALE\",\"size\":\"XXL\","
        + "\"caughtAt\":1794051371366,\"tradedAt\":null,\"favorite\":true,\"deployed\":false,"
        + "\"max\":\"GIGANTAMAX\",\"background\":\"LC_2023_OSAKA_GOFEST_001\",\"tags\":[\"2762375616219112132\"],"
        + "\"originEvents\":[\"gofest2026_tag\",\"say \\\"hi\\\"\"],\"inContest\":false,\"strong\":false,"
        + "\"candyCount\":12345,\"candyXlCount\":0";
    private static final String NULL_DETAILS = ",\"id\":null,\"shiny\":null,\"lucky\":null,\"purified\":null,\"form\":null,"
        + "\"costume\":null,\"gender\":null,\"size\":null,\"caughtAt\":null,\"tradedAt\":null,\"favorite\":null,\"deployed\":null,"
        + "\"max\":null,\"background\":null,\"tags\":[],\"originEvents\":[],\"inContest\":null,\"strong\":null,"
        + "\"candyCount\":null,\"candyXlCount\":null";

    public static void main(String[] args) throws Exception {
        formats();
        nativeRows();
        tagList();
        System.out.println("PokemonDump tests passed");
    }

    private static void formats() {
        expect("mrmime".equals(PokemonDump.speciesId("Mr. Mime")), "Mr. Mime becomes mrmime");
        expect("flabebe".equals(PokemonDump.speciesId("Flab\u00e9b\u00e9")), "accents fold to base letters");
        expect("nidoranfemale".equals(PokemonDump.speciesId("Nidoran\u2640")), "female symbol becomes female");
        expect("farfetchd".equals(PokemonDump.speciesId("Farfetch'd")), "punctuation is dropped");
        expect("40.5".equals(PokemonDump.levelText(81)) && "40".equals(PokemonDump.levelText(80)), "half level renders as .5");

        PokemonDump.Entry shadow = entry(122, "Mr. Mime", true, 1500, 81, 15, 14, 13, "CONFUSION_FAST", "PSYSTRIKE", "");
        expect("mrmime-shadow,CONFUSION_FAST,PSYSTRIKE,none,40.5,15,14,13".equals(PokemonDump.pvpokeRow(shadow)),
            "shadow suffix and a missing charged move becomes none");

        PokemonDump.Entry high = entry(6, "Charizard", false, 2000, 60, 10, 10, 10, "FIRE_SPIN", "BLAST_BURN", "FIRE_BLAST");
        PokemonDump.Entry low = entry(25, "Pikachu", false, 300, 20, 14, 15, 13, "THUNDER_SHOCK", "WILD_CHARGE", "THUNDERBOLT");
        PokemonDump.Entry unknown = entry(1, "Bulbasaur", false, 100, -1, 1, 1, 1, "VINE_WHIP", "", "");
        expect(("pokemon,fast,charged1,charged2,level,atk,def,hp\n"
            + "pikachu,THUNDER_SHOCK,WILD_CHARGE,THUNDERBOLT,10,14,15,13\n"
            + "charizard,FIRE_SPIN,BLAST_BURN,FIRE_BLAST,30,10,10,10\n").equals(PokemonDump.csv(Arrays.asList(high, unknown, low))),
            "CSV has a header, rows sort by CP ascending and leave out unknown levels");

        String json = PokemonDump.json(Arrays.asList(high, unknown));
        expect(json.startsWith("[{\"dex\":6,\"name\":\"Charizard\",\"shadow\":false,\"cp\":2000,\"level\":30,\"atk\":10,"
            + "\"def\":10,\"hp\":10,\"fast\":\"FIRE_SPIN\",\"charged\":[\"BLAST_BURN\",\"FIRE_BLAST\"],\"nickname\":\"\""
            + NULL_DETAILS + "}"),
            "JSON row keeps the documented fields in order; absent details are null");
        expect(json.contains("\"level\":null"), "unknown level is JSON null");
        expect("\"a\\\"b\\\\c\\u0001\"".equals(PokemonDump.jsonString("a\"b\\c\u0001")), "JSON strings are escaped");

        PokemonDump.Entry emptyMoves = entry(1, "Bulbasaur", false, 100, 20, 1, 1, 1, "", "", "");
        expect("bulbasaur,none,none,none,10,1,1,1".equals(PokemonDump.pvpokeRow(emptyMoves)), "missing moves become none");
        Map<String, Integer> none = Collections.emptyMap();
        expect("Exported 5 Pokemon to Download/PGRazor/.".equals(PokemonDump.summary(5, "Download/PGRazor/", 0, true, none, null)),
            "clean summary");
        expect(("Exported 5 Pokemon to Download/PGRazor/. 2 without a known level are left out of the PvPoke CSV."
            + " Move names unavailable; move ids were written.").equals(PokemonDump.summary(5, "Download/PGRazor/", 2, false, none, null)),
            "summary includes missing level and move id notes");
        Map<String, Integer> missing = new LinkedHashMap<>();
        missing.put("size", 5);
        missing.put("tags", 1);
        expect(("Exported 5 Pokemon to Download/PGRazor/. Tag names not written: tag cache not ready."
            + " Not available, written as null or []: size (5 Pokemon), tags (1 Pokemon).")
            .equals(PokemonDump.summary(5, "Download/PGRazor/", 0, true, missing, "tag cache not ready")),
            "summary names the tag problem, each unavailable field and how many Pokemon lack it");
    }

    private static void nativeRows() throws Exception {
        String base = "{\"dex\":26,\"shadow\":false,\"cp\":1800,\"levelHalf\":60,\"atk\":15,\"def\":14,\"hp\":13,"
            + "\"fast\":\"THUNDER_SHOCK_FAST\",\"charged\":[\"WILD_CHARGE\",\"\"],\"nickname\":\"Sparky \\\"1\\\"\"";
        JSONArray rows = new JSONArray("["
            + base + FULL_DETAILS + "},"
            // A build without size_, tradedTimeMs_, BreadModeEnum and pokemonTagIds_: the native side leaves the keys out.
            + base + ",\"id\":\"18446744073709551615\",\"shiny\":false,\"lucky\":true,\"purified\":true,\"form\":null,"
            + "\"costume\":\"FALL_2018\",\"gender\":\"GENDERLESS\",\"caughtAt\":1,\"favorite\":false,\"deployed\":true,"
            + "\"background\":null,\"originEvents\":[],\"inContest\":true,\"strong\":true,\"candyCount\":45},"
            // A row from an older export without any detail.
            + base + "}]");
        JSONObject names = new JSONObject("{\"26\":\"Raichu\"}");
        List<PokemonDump.Entry> entries = PokemonDump.entries(rows, names);
        expect(entries.size() == 3, "every row becomes an entry");
        String candyRow = "\"Raichu\",\"Sparky \"\"1\"\"\",1800,";
        expect(("name,nickname,cp,candyCount,candyXlCount\r\n" + candyRow + "12345,0\r\n"
            + candyRow + "45,\r\n" + candyRow + ",\r\n").equals(PokemonDump.candyCsv(entries)),
            "candy CSV preserves quoted nicknames, zero balances and missing counts");

        PokemonDump.Entry full = entries.get(0);
        expect("Raichu".equals(full.name) && full.levelHalf == 60 && "Sparky \"1\"".equals(full.nickname), "base fields still parse");
        expect(full.missing.isEmpty(), "a complete row misses nothing");
        String fullJson = PokemonDump.json(Collections.singletonList(full));
        expect(("[{\"dex\":26,\"name\":\"Raichu\",\"shadow\":false,\"cp\":1800,\"level\":30,\"atk\":15,\"def\":14,\"hp\":13,"
            + "\"fast\":\"THUNDER_SHOCK_FAST\",\"charged\":[\"WILD_CHARGE\",\"\"],\"nickname\":\"Sparky \\\"1\\\"\""
            + FULL_DETAILS + "}]").equals(fullJson), "the new fields follow nickname in the documented order: " + fullJson);
        JSONObject parsed = new JSONArray(fullJson).getJSONObject(0);
        expect(parsed.getString("id").equals("4939236159174654793"), "the 64-bit id stays exact text");
        expect(parsed.getJSONArray("tags").getString(0).equals("2762375616219112132"), "64-bit tag ids stay exact text");
        expect(parsed.getJSONArray("originEvents").getString(1).equals("say \"hi\""), "origin events are escaped and round-trip");
        expect("GIGANTAMAX".equals(parsed.getString("max")) && "LC_2023_OSAKA_GOFEST_001".equals(parsed.getString("background")),
            "max and background are read");

        PokemonDump.Entry partial = entries.get(1);
        expect(Arrays.asList("size", "tradedAt", "max", "tags", "candyXlCount").equals(partial.missing), "keys left out by the game build are missing");
        String partialJson = PokemonDump.json(Collections.singletonList(partial));
        expect(partialJson.contains(",\"id\":\"18446744073709551615\",\"shiny\":false,\"lucky\":true,\"purified\":true,"
            + "\"form\":null,\"costume\":\"FALL_2018\",\"gender\":\"GENDERLESS\",\"size\":null,\"caughtAt\":1,\"tradedAt\":null,"
            + "\"favorite\":false,\"deployed\":true,\"max\":null,\"background\":null,\"tags\":[],\"originEvents\":[],"
            + "\"inContest\":true,\"strong\":true,\"candyCount\":45,\"candyXlCount\":null}"), "missing fields are written as null or []: " + partialJson);
        expect(PokemonDump.csv(Collections.singletonList(full)).equals(PokemonDump.csv(Collections.singletonList(partial))),
            "candy balances do not change PvPoke imports");

        PokemonDump.Entry old = entries.get(2);
        expect(old.missing.equals(PokemonDump.DETAIL_FIELDS), "an old row misses every new field");
        expect(PokemonDump.json(Collections.singletonList(old)).endsWith(NULL_DETAILS + "}]"), "an old row writes null details");
        expect(("pokemon,fast,charged1,charged2,level,atk,def,hp\nraichu,THUNDER_SHOCK_FAST,WILD_CHARGE,none,30,15,14,13\n")
            .equals(PokemonDump.csv(Collections.singletonList(old))), "the CSV is unchanged");

        Map<String, Integer> counts = PokemonDump.missingCounts(entries);
        expect(Arrays.asList("id", "shiny", "lucky", "purified", "form", "costume", "gender", "size", "caughtAt", "tradedAt",
            "favorite", "deployed", "max", "background", "tags", "originEvents", "inContest", "strong", "candyCount", "candyXlCount")
            .equals(Arrays.asList(counts.keySet().toArray())), "counts follow JSON order");
        expect(counts.get("size") == 2 && counts.get("tradedAt") == 2 && counts.get("id") == 1, "counts are per Pokemon");
        expect(counts.get("tags") == 2 && counts.get("max") == 2 && counts.get("strong") == 1, "new fields are counted per Pokemon");
        expect(counts.get("candyCount") == 1 && counts.get("candyXlCount") == 2, "zero candy is distinct from unavailable candy");
        expect(PokemonDump.missingCounts(entries.subList(0, 1)).isEmpty(), "complete rows report nothing");

        expect("#26".equals(PokemonDump.entries(rows, null).get(0).name), "unknown names fall back to the dex number");

        // A present null list is an empty list and not missing.
        PokemonDump.Entry nullList = PokemonDump.entries(new JSONArray("[" + base + ",\"tags\":null}]"), names).get(0);
        expect(!nullList.missing.contains("tags") && PokemonDump.json(Collections.singletonList(nullList)).contains("\"tags\":[]"),
            "a null tag list is written as []");
    }

    private static void tagList() throws Exception {
        JSONArray tags = new JSONArray("[{\"id\":\"18446744073709551615\",\"name\":\"Raid \\\"A\\\"\",\"color\":\"BLUE\"},"
            + "{\"id\":\"2762375616219112132\",\"name\":\"PvP\",\"color\":null}]");
        String json = PokemonDump.tagsJson(tags);
        expect(("[{\"id\":\"18446744073709551615\",\"name\":\"Raid \\\"A\\\"\",\"color\":\"BLUE\"},"
            + "{\"id\":\"2762375616219112132\",\"name\":\"PvP\",\"color\":null}]").equals(json), "tag file keeps id, name and color: " + json);
        expect(new JSONArray(json).getJSONObject(0).getString("id").equals("18446744073709551615"), "tag ids stay exact text");
        expect("[]".equals(PokemonDump.tagsJson(new JSONArray())), "no tags gives an empty list");
    }
}
