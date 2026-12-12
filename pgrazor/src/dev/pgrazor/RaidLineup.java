package dev.pgrazor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Current and upcoming raid bosses from ScrapedDuck (a public LeekDuck mirror on GitHub). Fetched when the
 * Auto-Raid boss picker opens; nothing about the user is sent. The last good copy is kept for offline use.
 */
final class RaidLineup {
    private RaidLineup() {}

    static final String RAIDS_URL = "https://raw.githubusercontent.com/bigfoott/ScrapedDuck/data/raids.json";
    static final String EVENTS_URL = "https://raw.githubusercontent.com/bigfoott/ScrapedDuck/data/events.json";
    static final long HORIZON_MS = 3L * 24 * 60 * 60 * 1000;
    private static final int LIMIT = 1024 * 1024;
    private static final String CACHE = "pgrazor-raid-lineup.json";

    /** One boss in one tier; {@code from} is 0 when it is in raids now, else when it starts. */
    static final class Boss {
        final int dex, tierMask; final String name; final long from;
        Boss(int dex, int tierMask, String name, long from) {
            this.dex = dex; this.tierMask = tierMask; this.name = name; this.from = from;
        }
    }

    /** A loaded lineup; {@code fetchedMs} says when its data was downloaded, {@code live} if just now. */
    static final class Result {
        final List<Boss> bosses; final long fetchedMs; final boolean live;
        Result(List<Boss> bosses, long fetchedMs, boolean live) {
            this.bosses = bosses; this.fetchedMs = fetchedMs; this.live = live;
        }
        /** Bosses for the chosen tiers (0 = any), one entry per Dex id, earliest start first kept. */
        List<Boss> forTiers(int mask) {
            TreeMap<Integer, Boss> out = new TreeMap<>();
            for (Boss b : bosses) {
                if (mask != 0 && (b.tierMask & mask) == 0) continue;
                Boss had = out.get(b.dex);
                if (had == null || b.from < had.from) out.put(b.dex, b);
            }
            List<Boss> list = new ArrayList<>(out.values());
            list.sort((x, y) -> x.from != y.from ? Long.compare(x.from, y.from) : x.name.compareTo(y.name));
            return list;
        }
    }

    /** Worker thread only: downloads the lineup, falling back to the cached copy. Null when neither works. */
    static Result load(File cacheDir, Function<String, Integer> dexByName) {
        long now = System.currentTimeMillis();
        File cache = new File(cacheDir, CACHE);
        try {
            String raids = get(RAIDS_URL), events = get(EVENTS_URL);
            List<Boss> parsed = parse(raids, events, now, TimeZone.getDefault(), dexByName);
            try (FileOutputStream out = new FileOutputStream(cache)) {
                out.write(new JSONObject().put("fetched", now).put("raids", raids).put("events", events)
                    .toString().getBytes("UTF-8"));
            } catch (Exception ignored) {}
            return new Result(parsed, now, true);
        } catch (Exception offline) {
            try (InputStream in = new FileInputStream(cache)) {
                JSONObject saved = new JSONObject(read(in));
                return new Result(parse(saved.getString("raids"), saved.getString("events"), now,
                    TimeZone.getDefault(), dexByName), saved.getLong("fetched"), false);
            } catch (Exception ignored) { return null; }
        }
    }

    private static String get(String address) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(address).openConnection();
        try {
            http.setConnectTimeout(8000); http.setReadTimeout(8000);
            http.setRequestProperty("User-Agent", "PGRazor");
            if (http.getResponseCode() != 200) throw new java.io.IOException("HTTP " + http.getResponseCode());
            try (InputStream in = http.getInputStream()) { return read(in); }
        } finally { http.disconnect(); }
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192]; int n;
        while ((n = in.read(buffer)) != -1) {
            if (bytes.size() + n > LIMIT) throw new java.io.IOException("too large");
            bytes.write(buffer, 0, n);
        }
        return bytes.toString("UTF-8");
    }

    /**
     * Bosses in raids now (raids.json) plus raid-battle events (events.json) that run within
     * {@link #HORIZON_MS} of {@code now}. Event times are local wall-clock times in {@code zone}.
     */
    static List<Boss> parse(String raidsJson, String eventsJson, long now, TimeZone zone,
                            Function<String, Integer> dexByName) throws Exception {
        List<Boss> out = new ArrayList<>();
        JSONArray raids = new JSONArray(raidsJson);
        for (int i = 0; i < raids.length(); i++) {
            JSONObject r = raids.optJSONObject(i);
            if (r == null) continue;
            String name = r.optString("name", "");
            int tier = tier(r.optString("tier", ""), name);
            int dex = dex(name, r.optString("image", ""), dexByName);
            if (tier != 0 && dex > 0) out.add(new Boss(dex, tier, name, 0));
        }
        JSONArray events = new JSONArray(eventsJson);
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
        format.setTimeZone(zone);
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.optJSONObject(i);
            if (e == null || !"raid-battles".equals(e.optString("eventType"))) continue;
            long start, end;
            try {
                start = format.parse(e.optString("start", "").substring(0, 19)).getTime();
                end = format.parse(e.optString("end", "").substring(0, 19)).getTime();
            } catch (Exception bad) { continue; }
            if (end <= now || start > now + HORIZON_MS) continue;
            JSONObject extra = e.optJSONObject("extraData");
            JSONObject battles = extra == null ? null : extra.optJSONObject("raidbattles");
            JSONArray list = battles == null ? null : battles.optJSONArray("bosses");
            if (list == null) continue;
            String title = e.optString("name", "");
            for (int j = 0; j < list.length(); j++) {
                JSONObject b = list.optJSONObject(j);
                if (b == null) continue;
                String name = b.optString("name", "");
                int tier = tier(title, name);
                int dex = dex(name, b.optString("image", ""), dexByName);
                if (tier != 0 && dex > 0) out.add(new Boss(dex, tier, title.toLowerCase(Locale.US).contains("shadow")
                    && !name.startsWith("Shadow ") ? "Shadow " + name : name, start <= now ? 0 : start));
            }
        }
        return out;
    }

    /** Auto-Raid tier bit for a ScrapedDuck tier or event title plus the boss name; 0 when unknown. */
    static int tier(String label, String name) {
        String l = label.toLowerCase(Locale.US), n = name.toLowerCase(Locale.US);
        if (l.contains("shadow") || n.startsWith("shadow ")) return AutoRaidPreferences.TIER_SHADOW;
        if (l.contains("primal") || n.startsWith("primal ")) return AutoRaidPreferences.TIER_PRIMAL;
        if (l.contains("mega") || n.startsWith("mega ")) return AutoRaidPreferences.TIER_MEGA;
        if (l.contains("ultra beast")) return AutoRaidPreferences.TIER_ULTRA_BEAST;
        if (l.contains("5-star") || l.contains("5 star") || l.contains("elite")) return AutoRaidPreferences.TIER_FIVE_STAR;
        if (l.contains("3-star") || l.contains("3 star") || l.contains("4-star")) return AutoRaidPreferences.TIER_THREE_STAR;
        if (l.contains("1-star") || l.contains("1 star")) return AutoRaidPreferences.TIER_ONE_STAR;
        return 0;
    }

    private static final Pattern PM = Pattern.compile("(?:^|/)pm(\\d{1,4})\\.");
    private static final Pattern ICON = Pattern.compile("pokemon_icon_(\\d{1,4})_");
    private static final Pattern PREFIX = Pattern.compile(
        "^(?:(?:shadow|mega|primal|alolan|galarian|hisuian|paldean|dynamax|gigantamax)\\s+)+");

    /** Dex id from the icon file name, else from the species name; 0 when unknown. */
    static int dex(String name, String image, Function<String, Integer> dexByName) {
        String file = image.substring(image.lastIndexOf('/') + 1);
        for (Pattern p : new Pattern[]{PM, ICON}) {
            Matcher m = p.matcher(file);
            if (m.find()) { int id = Integer.parseInt(m.group(1)); if (id >= 1 && id <= 2000) return id; }
        }
        String base = name.toLowerCase(Locale.US).replaceAll("\\(.*?\\)", "").trim();
        base = PREFIX.matcher(base).replaceFirst("").replaceAll("\\s+[xy]$", "").trim();
        Integer id = dexByName == null ? null : dexByName.apply(base);
        return id == null || id < 1 || id > 2000 ? 0 : id;
    }

    /** Lower-case species name -> Dex id, from the bundled name table. */
    static Function<String, Integer> nameLookup(JSONObject names) {
        Map<String, Integer> map = new HashMap<>();
        if (names != null) for (Iterator<String> it = names.keys(); it.hasNext();) {
            String key = it.next();
            try { map.put(names.getString(key).toLowerCase(Locale.US).trim(), Integer.parseInt(key)); }
            catch (Exception ignored) {}
        }
        return map::get;
    }
}
