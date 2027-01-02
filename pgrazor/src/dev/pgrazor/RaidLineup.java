package dev.pgrazor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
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
 * Current and upcoming raid bosses from ScrapedDuck (a public LeekDuck mirror on GitHub).
 * Fetched when the Auto-Raid boss picker opens; nothing about the user is sent. The last good copy is kept for offline use.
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
        final boolean shiny; final int[] cpNormal, cpBoosted;
        Boss(int dex, int tierMask, String name, long from, boolean shiny, int[] cpNormal, int[] cpBoosted) {
            this.dex = dex; this.tierMask = tierMask; this.name = name; this.from = from;
            this.shiny = shiny;
            this.cpNormal = cpNormal; this.cpBoosted = cpBoosted;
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
                out.put(b.dex, had == null ? b : combine(had, b));
            }
            List<Boss> list = new ArrayList<>(out.values());
            list.sort((x, y) -> x.from != y.from ? Long.compare(x.from, y.from) : x.name.compareTo(y.name));
            return list;
        }
    }

    /** The earlier of two entries for one Dex id, with shiny/CP metadata from either. */
    private static Boss combine(Boss a, Boss b) {
        Boss first = b.from < a.from ? b : a, other = first == b ? a : b;
        String name = first.name == null || first.name.isEmpty() ? other.name : first.name;
        int tier = first.tierMask != 0 ? first.tierMask : other.tierMask;
        return new Boss(first.dex, tier, name == null ? "" : name, first.from, a.shiny || b.shiny,
            a.cpNormal != null ? a.cpNormal : b.cpNormal, a.cpBoosted != null ? a.cpBoosted : b.cpBoosted);
    }

    /** A compact suffix for the picker: shiny availability and the weather-boosted catch-CP range. */
    static String detail(Boss boss) {
        StringBuilder out = new StringBuilder();
        if (boss.shiny) out.append("shiny");
        if (boss.cpNormal != null) {
            if (out.length() > 0) out.append(", ");
            out.append("CP ").append(boss.cpNormal[0]).append("–").append(boss.cpNormal[1]);
            if (boss.cpBoosted != null) out.append(" (").append(boss.cpBoosted[0]).append("–")
                .append(boss.cpBoosted[1]).append(" boosted)");
        }
        return out.toString();
    }

    /** Worker thread only: downloads the lineup, falling back to the cached copy. Null when neither works. */
    static Result load(File cacheDir, Function<String, Integer> dexByName, TimeZone zone) {
        long now = System.currentTimeMillis();
        File cache = new File(cacheDir, CACHE);
        JSONObject saved = null;
        try (InputStream in = new FileInputStream(cache)) { saved = new JSONObject(read(in, CACHE_LIMIT)); }
        catch (Exception ignored) {}
        try {
            Fetched fetchedRaids = get(RAIDS_URL, saved == null ? "" : saved.optString("raidsEtag", ""));
            Fetched fetchedEvents = get(EVENTS_URL, saved == null ? "" : saved.optString("eventsEtag", ""));
            String raids = fetchedRaids.notModified ? saved.getString("raids") : fetchedRaids.body;
            String events = fetchedEvents.notModified ? saved.getString("events") : fetchedEvents.body;
            List<Boss> parsed = parse(raids, events, now, zone, dexByName);
            try {
                JSONObject data = new JSONObject().put("fetched", now).put("raids", raids).put("events", events)
                    .put("raidsEtag", fetchedRaids.etag).put("eventsEtag", fetchedEvents.etag);
                writeCache(cache, data.toString().getBytes("UTF-8"));
            } catch (Exception ignored) {}
            return new Result(parsed, now, true);
        } catch (Exception offline) {
            if (saved == null) return null;
            try {
                return new Result(parse(saved.getString("raids"), saved.getString("events"), now,
                    zone, dexByName), saved.getLong("fetched"), false);
            } catch (Exception ignored) { return null; }
        }
    }

    // Two bounded responses plus JSON escaping and metadata.
    static final int CACHE_LIMIT = 4 * LIMIT;
    static void writeCache(File file, byte[] payload) throws java.io.IOException {
        if (payload.length > CACHE_LIMIT) throw new java.io.IOException("lineup cache too large");
        File temporary = File.createTempFile("lineup", ".part", file.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(payload);
                out.getFD().sync();
            }
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            temporary.delete();
        }
    }

    /** One conditional ScrapedDuck download; a 304 answer reuses the cached body instead of re-reading it. */
    static final class Fetched {
        final String body, etag; final boolean notModified;
        Fetched(String body, String etag, boolean notModified) {
            this.body = body; this.etag = etag == null ? "" : etag; this.notModified = notModified;
        }
    }

    static Fetched get(String address, String etag) throws Exception {
        HttpURLConnection http = (HttpURLConnection) new URL(address).openConnection();
        try {
            http.setConnectTimeout(8000); http.setReadTimeout(8000);
            http.setRequestProperty("User-Agent", "PGRazor");
            if (etag != null && !etag.isEmpty()) http.setRequestProperty("If-None-Match", etag);
            int code = http.getResponseCode();
            String freshEtag = http.getHeaderField("ETag");
            if (code == 304 && etag != null && !etag.isEmpty()) return new Fetched(null, etag, true);
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            try (InputStream in = http.getInputStream()) {
                return new Fetched(read(in, LIMIT), freshEtag == null ? "" : freshEtag, false);
            }
        } finally { http.disconnect(); }
    }

    static String read(InputStream in, int limit) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192]; int n;
        while ((n = in.read(buffer)) != -1) {
            if (bytes.size() + n > limit) throw new java.io.IOException("too large");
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
            if (tier != 0 && dex > 0) out.add(new Boss(dex, tier, name, 0, r.optBoolean("canBeShiny", false),
                cp(r, "normal"), cp(r, "boosted")));
        }
        JSONArray events = new JSONArray(eventsJson);
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.optJSONObject(i);
            if (e == null || !"raid-battles".equals(e.optString("eventType"))) continue;
            long start, end;
            try {
                start = eventTime(e.optString("start", ""), zone);
                end = eventTime(e.optString("end", ""), zone);
            } catch (Exception bad) { continue; }
            if (end <= start || end <= now || start > now + HORIZON_MS) continue;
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
                    && !name.startsWith("Shadow ") ? "Shadow " + name : name, start <= now ? 0 : start,
                    b.optBoolean("canBeShiny", false), cp(b, "normal"), cp(b, "boosted")));
            }
        }
        return out;
    }

    /** Respect explicit instants. Offset-free events follow the map clock. */
    static long eventTime(String value, TimeZone zone) {
        TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parse(value);
        LocalDateTime local = LocalDateTime.from(parsed);
        ZoneOffset offset = parsed.query(TemporalQueries.offset());
        if (offset != null) return local.toInstant(offset).toEpochMilli();
        List<ZoneOffset> offsets = zone.toZoneId().getRules().getValidOffsets(local);
        if (offsets.size() != 1) throw new IllegalArgumentException("Ambiguous or missing local raid time");
        return local.toInstant(offsets.get(0)).toEpochMilli();
    }

    /** ScrapedDuck catch-CP range for one weather state, or null when the source does not list it. */
    private static int[] cp(JSONObject boss, String state) {
        JSONObject combat = boss.optJSONObject("combatPower");
        JSONObject range = combat == null ? null : combat.optJSONObject(state);
        if (range == null) return null;
        int min = range.optInt("min", 0), max = range.optInt("max", 0);
        return min > 0 && max >= min ? new int[] {min, max} : null;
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
