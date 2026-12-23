import dev.pgrazor.PogoFeedFilters;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Validation and serialisation checks for the shared display-filter model. Uses only synthesised
 * values (no captured account data). Standalone {@code main}; compile with PogoFeedFilters.java and an
 * {@code org.json} implementation on the classpath.
 */
public final class PogoFeedFiltersTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expectReject(JSONObject o, String why) {
        boolean threw = false;
        try { PogoFeedFilters.fromJson(o); } catch (org.json.JSONException e) { threw = true; }
        check(threw, "Expected rejection: " + why);
    }

    public static void main(String[] args) throws Exception {
        // --- defaults: 21-key viewport, 8-key shinies, every default broad/off ---
        JSONObject def = new PogoFeedFilters().toViewportJson();
        check(def.length() == 21, "viewport carries all 21 keys");
        check(!def.getBoolean("show_all"), "default show_all false");
        check(def.getInt("min_iv") == 0 && def.getInt("max_iv") == 100, "default IV range broad");
        check(def.getInt("min_level") == 0 && def.getInt("max_level") == 50, "default level range broad");
        check("off".equals(def.getString("species_filter_mode")), "default species mode off");
        check(def.getJSONArray("species_filter_list").length() == 0, "default species list empty");
        check(def.getInt("pvp_max_rank") == 10, "default pvp_max_rank 10");
        check(!def.getBoolean("always_show_perfect") && !def.getBoolean("always_show_zero")
                && !def.getBoolean("always_show_rare") && !def.getBoolean("always_show_size"), "always-show off");
        check(!def.getBoolean("filter_xxs") && !def.getBoolean("filter_xxl"), "size filters off");
        check(!def.getBoolean("show_pvp_great") && !def.getBoolean("show_pvp_ultra")
                && !def.getBoolean("show_pvp_little"), "pvp toggles off");
        check(!def.getBoolean("show_my_shinies") && !def.getBoolean("shiny_only")
                && !def.getBoolean("show_my_backgrounds") && !def.getBoolean("background_only"), "feature toggles off");

        JSONObject defShiny = new PogoFeedFilters().toShiniesJson();
        check(defShiny.length() == 8, "my shinies carries exactly the 8-key subset");
        check(defShiny.has("species_filter_mode") && defShiny.has("species_filter_list")
                && defShiny.has("min_iv") && defShiny.has("max_iv") && defShiny.has("min_level")
                && defShiny.has("max_level") && defShiny.has("filter_xxs") && defShiny.has("filter_xxl"),
                "my shinies subset keys are exactly the captured eight");

        // --- captured-shape round trip, species de-duplication, order preservation ---
        JSONObject captured = new JSONObject("{\"show_all\":false,\"min_iv\":41,\"max_iv\":100,"
                + "\"min_level\":0,\"max_level\":50,\"always_show_perfect\":true,\"always_show_zero\":false,"
                + "\"always_show_rare\":true,\"always_show_size\":false,\"filter_xxs\":false,\"filter_xxl\":false,"
                + "\"species_filter_mode\":\"allowlist\",\"species_filter_list\":[415,242,113,774,415],"
                + "\"show_pvp_great\":false,\"show_pvp_ultra\":false,\"show_pvp_little\":false,\"pvp_max_rank\":10,"
                + "\"show_my_shinies\":true,\"shiny_only\":false,\"show_my_backgrounds\":true,\"background_only\":false}");
        PogoFeedFilters f = PogoFeedFilters.fromJson(captured);
        JSONObject vp = f.toViewportJson();
        check(vp.getInt("min_iv") == 41 && vp.getBoolean("always_show_perfect") && vp.getBoolean("always_show_rare"),
                "captured viewport values survive the round trip");
        check("allowlist".equals(vp.getString("species_filter_mode")), "allowlist mode survives");
        JSONArray list = vp.getJSONArray("species_filter_list");
        check(list.length() == 4 && list.getInt(0) == 415 && list.getInt(3) == 774,
                "species list de-duplicated with order preserved");
        check(vp.getBoolean("show_my_shinies") && vp.getBoolean("show_my_backgrounds"),
                "shiny/background toggles survive");
        JSONObject shy = f.toShiniesJson();
        check(shy.length() == 8 && shy.getInt("min_iv") == 41 && "allowlist".equals(shy.getString("species_filter_mode")),
                "shinies subset reflects the same filters");

        // --- rejection of malformed input and out-of-range values ---
        expectReject(new JSONObject().put("show_all", "yes"), "boolean given a string");
        expectReject(new JSONObject().put("min_iv", "41"), "number given a string");
        expectReject(new JSONObject().put("min_iv", 150), "min_iv above 100");
        expectReject(new JSONObject().put("max_level", 51), "max_level above 50");
        expectReject(new JSONObject().put("min_iv", 41.5), "fractional IV");
        expectReject(new JSONObject().put("min_iv", 80).put("max_iv", 50), "inverted IV range");
        expectReject(new JSONObject().put("min_level", 40).put("max_level", 30), "inverted level range");
        expectReject(new JSONObject().put("species_filter_mode", "blocklist"), "unknown species mode");
        expectReject(new JSONObject().put("species_filter_list", new JSONArray().put(0)), "species id below 1");
        expectReject(new JSONObject().put("species_filter_list", new JSONArray().put(1026)), "species id above max");
        expectReject(new JSONObject().put("pvp_max_rank", 0), "pvp rank below guard");
        expectReject(new JSONObject().put("pvp_max_rank", 100001), "pvp rank above guard");
        JSONArray oversized = new JSONArray();
        for (int i = 0; i < PogoFeedFilters.MAX_SPECIES_ID + 1; i++) oversized.put(1);
        expectReject(new JSONObject().put("species_filter_list", oversized), "oversized species array");

        // --- unknown keys ignored; null yields defaults ---
        PogoFeedFilters tolerant = PogoFeedFilters.fromJson(new JSONObject().put("totally_unknown", 5).put("min_iv", 50));
        check(tolerant.toViewportJson().getInt("min_iv") == 50, "unknown keys ignored, known key applied");
        check(PogoFeedFilters.fromJson(null).toViewportJson().length() == 21, "null argument yields defaults");

        // --- exact_iv (a/d/s with x wildcards) ---
        PogoFeedFilters emptyExact = new PogoFeedFilters();
        check(!emptyExact.hasExactIv() && "".equals(emptyExact.getExactIv()), "default exact_iv is empty");

        PogoFeedFilters pvp = PogoFeedFilters.fromJson(new JSONObject().put("exact_iv", "0/15/15"));
        check(pvp.hasExactIv() && "0/15/15".equals(pvp.getExactIv()), "0/15/15 parses");
        check(pvp.toViewportJson().length() == 21 && !pvp.toViewportJson().has("exact_iv"), "viewport json keeps 21 wire keys");

        PogoFeedFilters wild = PogoFeedFilters.fromJson(new JSONObject().put("exact_iv", " X / 15 / 15 "));
        check("x/15/15".equals(wild.getExactIv()), "uppercase and spaces normalize to canonical x/15/15");

        // --- forSearch (sniper search shape): exact pattern carried, band kept when no pattern ---
        PogoFeedFilters searchExact = PogoFeedFilters.forSearch("0/14/11", 55, 56, java.util.Arrays.asList(333));
        check(searchExact.hasExactIv() && "0/14/11".equals(searchExact.getExactIv()), "forSearch carries exact_iv for raw mode");
        check(searchExact.getMinIv() == 55 && searchExact.getMaxIv() == 56, "forSearch keeps percent bounds alongside exact");
        check(PogoFeedFilters.MODE_ALLOWLIST.equals(searchExact.getSpeciesMode())
                && searchExact.getSpeciesList().equals(java.util.Arrays.asList(333)), "forSearch species allowlist");
        PogoFeedFilters searchBand = PogoFeedFilters.forSearch("", 90, 100, java.util.Collections.<Integer>emptyList());
        check(!searchBand.hasExactIv() && searchBand.getMinIv() == 90 && searchBand.getMaxIv() == 100, "forSearch without exact keeps percent band");
        check("off".equals(searchBand.getSpeciesMode()) && searchBand.getSpeciesList().isEmpty(), "forSearch empty species means all");
        check(PogoFeedFilters.forSearch(null, 0, 100, null).getMinIv() == 0, "forSearch nulls fall back to broad");

        PogoFeedFilters allWild = PogoFeedFilters.fromJson(new JSONObject().put("exact_iv", "X/x/X"));
        check("x/x/x".equals(allWild.getExactIv()), "x/x/x normalizes to lowercase");

        PogoFeedFilters hundo = PogoFeedFilters.fromJson(new JSONObject().put("exact_iv", "15/15/15"));
        PogoFeedFilters nundo = PogoFeedFilters.fromJson(new JSONObject().put("exact_iv", "0/0/0"));
        check("".equals(PogoFeedFilters.fromJson(new JSONObject().put("exact_iv", "   ")).getExactIv()), "whitespace clears exact_iv");
        check("".equals(PogoFeedFilters.fromJson(new JSONObject().put("exact_iv", JSONObject.NULL)).getExactIv()), "null exact_iv clears");

        for (String bad : new String[]{"16/0/0", "-1/0/0", "01/0/0", "0/15", "0/15/15/1", "abc", "100", "0/15/15\n", "0/\t15/15", "0/15/15\u0001"}) {
            expectReject(new JSONObject().put("exact_iv", bad), "bad exact_iv: " + bad);
        }
        expectReject(new JSONObject().put("exact_iv", 100), "exact_iv given a number");
        expectReject(new JSONObject().put("exact_iv", true), "exact_iv given a boolean");

        check("".equals(PogoFeedFilters.normalizeExactIv(null)), "null exact IV clears");
        check("".equals(PogoFeedFilters.normalizeExactIv("   ")), "blank exact IV clears");
        check("0/15/15".equals(PogoFeedFilters.normalizeExactIv(" 0 / 15 / 15 ")), "exact IV trims spaces");
        check("x/15/x".equals(PogoFeedFilters.normalizeExactIv("X/15/x")), "exact IV lowercases wildcard X");
        check("x/x/x".equals(PogoFeedFilters.normalizeExactIv("x/x/x")), "all-wildcard exact IV is accepted");
        check(PogoFeedFilters.normalizeExactIv("16/0/0") == null, "IV over 15 rejected");
        check(PogoFeedFilters.normalizeExactIv("-1/0/0") == null, "negative IV rejected");
        check(PogoFeedFilters.normalizeExactIv("01/0/0") == null, "leading zero rejected");
        check(PogoFeedFilters.normalizeExactIv("0/15") == null, "too few parts rejected");
        check(PogoFeedFilters.normalizeExactIv("0/15/15/1") == null, "too many parts rejected");
        check(PogoFeedFilters.normalizeExactIv("0/15/15\n") == null, "newline rejected");
        check(PogoFeedFilters.normalizeExactIv("0/15/1\u0001") == null, "control char rejected");
        check(PogoFeedFilters.normalizeExactIv("0/15/\"15\"") == null, "quotes rejected");
        check(PogoFeedFilters.normalizeExactIv("0/15/\t1") == null, "non-digit rejected");

        int[] pvpPattern = PogoFeedFilters.parseExactIv("0/15/15");
        check(pvpPattern != null && PogoFeedFilters.exactIvFloor(pvpPattern) == 66, "0/15/15 floor is 66");
        check(PogoFeedFilters.exactIvMatches(pvpPattern, true, 66.7, 0, 15, 15), "0/15/15 exact match");
        check(!PogoFeedFilters.exactIvMatches(pvpPattern, true, 66.7, 15, 15, 0), "0/15/15 rejects wrong order");
        check(!PogoFeedFilters.exactIvMatches(pvpPattern, true, 66.7, -1, -1, -1), "0/15/15 rejects missing component IVs");
        check(!PogoFeedFilters.exactIvMatches(pvpPattern, false, 66.7, 0, 15, 15), "unknown stats rejected");

        int[] wildPattern = PogoFeedFilters.parseExactIv("0/x/15");
        check(wildPattern != null && PogoFeedFilters.exactIvFloor(wildPattern) == 33, "0/x/15 floor is 33");
        check(PogoFeedFilters.exactIvMatches(wildPattern, true, 46.7, 0, 6, 15), "0/x/15 matches any defense 0..15");
        check(!PogoFeedFilters.exactIvMatches(wildPattern, true, 50.0, 1, 6, 15), "0/x/15 rejects non-zero attack");

        int[] hundoPattern = PogoFeedFilters.parseExactIv("15/15/15");
        check(hundoPattern != null && PogoFeedFilters.exactIvFloor(hundoPattern) == 100, "15/15/15 floor is 100");
        check(PogoFeedFilters.effectiveMinIv(100, hundoPattern) == 100
                && PogoFeedFilters.effectiveMinIv(0, hundoPattern) == 100, "15/15/15 stays on global 100% path");
        check(PogoFeedFilters.exactIvMatches(hundoPattern, true, 100.0, -1, -1, -1), "15/15/15 matches 100% feed row without components");
        int[] fifteenFifteenX = PogoFeedFilters.parseExactIv("15/15/x");
        check(fifteenFifteenX != null && PogoFeedFilters.effectiveMinIv(100, fifteenFifteenX) == 66,
                "15/15/x keeps local query (< 100) even when Min IV is 100");
        check(PogoFeedFilters.exactIvMatches(fifteenFifteenX, true, 100.0, 15, 15, 15), "15/15/x matches 15/15/15");
        check(PogoFeedFilters.exactIvMatches(fifteenFifteenX, true, 88.9, 15, 15, 10), "15/15/x matches 15/15/10");
        check(!PogoFeedFilters.exactIvMatches(fifteenFifteenX, true, 97.8, 15, 14, 15), "15/15/x rejects 15/14/15");
        check(!PogoFeedFilters.exactIvMatches(fifteenFifteenX, true, 88.9, -1, -1, -1), "15/15/x rejects missing non-hundo components");
        check(PogoFeedFilters.effectiveMinIv(100, null) == 100 && PogoFeedFilters.effectiveMinIv(80, null) == 80,
                "null pattern falls back to Min IV");
        int[] nundoPattern = PogoFeedFilters.parseExactIv("0/0/0");
        check(nundoPattern != null && PogoFeedFilters.exactIvFloor(nundoPattern) == 0, "0/0/0 floor is 0");
        check(PogoFeedFilters.exactIvMatches(nundoPattern, true, 0.0, -1, -1, -1), "0/0/0 matches 0% feed row without components");

        System.out.println("PASS: live feed filters defaults, validation, de-duplication and 21/8-key serialisation");
    }
}
