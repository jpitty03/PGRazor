package dev.pgrazor;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The Pokémon each Team GO Rocket grunt, leader and Giovanni may use now, from ScrapedDuck (a public
 * LeekDuck mirror on GitHub), for Smart battling's team choice. Downloaded while Smart battling or Auto
 * Rocket is on; nothing about the user is sent. The last good copy is kept for offline use.
 *
 * <p>Native (rocket_lineup.h) reads {@link #config()}: {@code key:slot/slot/slot;key:...}, where a slot is
 * {@code dex.type[.type],...} with HoloPokemonType numbers.
 */
final class RocketLineups {
    private RocketLineups() {}

    static final String URL = "https://raw.githubusercontent.com/bigfoott/ScrapedDuck/data/rocketLineups.json";
    /** Native reads the whole Smart battling config into 16 KB. */
    static final int MAX_CONFIG = 16000;
    private static final String CACHE = "pgrazor-rocket-lineups.json";
    private static final String[] SLOTS = {"firstPokemon", "secondPokemon", "thirdPokemon"};
    private static final Pattern GRUNT = Pattern.compile("^(?:([a-z]+)-type )?(decoy )?(male|female) grunt$");
    private static final long REFRESH_NS = 6L * 60 * 60 * 1_000_000_000L, RETRY_NS = 10L * 60 * 1_000_000_000L;

    private static volatile String config = "";
    private static boolean loading, tried;
    private static long nextTry;

    static String config() { return config; }

    /** Starts a download on a worker thread when one is due. Cheap enough to call on every poll. */
    static synchronized void refresh(File cacheDir) {
        if (loading || (tried && System.nanoTime() - nextTry < 0)) return;
        loading = tried = true;
        Thread worker = new Thread(() -> {
            boolean live = false;
            try { live = load(cacheDir); }
            finally {
                synchronized (RocketLineups.class) { loading = false; nextTry = System.nanoTime() + (live ? REFRESH_NS : RETRY_NS); }
            }
        }, "pgrazor-rocket-lineups");
        worker.setDaemon(true); worker.start();
    }

    /** True when the server answered with a usable list; otherwise the saved copy is used, if there is one. */
    private static boolean load(File cacheDir) {
        File cache = new File(cacheDir, CACHE);
        JSONObject saved = null;
        try (InputStream in = new FileInputStream(cache)) { saved = new JSONObject(RaidLineup.read(in, RaidLineup.CACHE_LIMIT)); }
        catch (Exception none) { /* first run, or an unreadable copy that the download replaces */ }
        String failure;
        try {
            RaidLineup.Fetched got = RaidLineup.get(URL, saved == null ? "" : saved.optString("etag", ""));
            String body = got.notModified ? saved.getString("lineups") : got.body;
            config = parse(body);
            Control.event("rocket-lineups", "loaded " + config.length() + " characters");
            if (!got.notModified) {
                try { RaidLineup.writeCache(cache, new JSONObject().put("lineups", body).put("etag", got.etag).toString().getBytes("UTF-8")); }
                catch (Exception e) { Control.event("rocket-lineups", "not saved: " + e); }
            }
            return true;
        } catch (Exception e) { failure = e.toString(); }
        try { if (saved != null && config.isEmpty()) config = parse(saved.getString("lineups")); }
        catch (Exception e) { failure += "; saved copy: " + e; }
        Control.event("rocket-lineups", "download failed, " + (config.isEmpty() ? "none available" : "using the last copy") + ": " + failure);
        return false;
    }

    /** The native form of rocketLineups.json. An opponent this cannot read completely is left out. */
    static String parse(String json) throws Exception {
        JSONArray all = new JSONArray(json);
        StringBuilder out = new StringBuilder();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o == null) continue;
            String key = key(o.optString("name", "")), slots = key.isEmpty() ? "" : slots(o);
            if (!slots.isEmpty() && seen.add(key)) out.append(out.length() == 0 ? "" : ";").append(key).append(':').append(slots);
        }
        if (out.length() == 0) throw new IllegalArgumentException("no Rocket line-ups in the list");
        if (out.length() > MAX_CONFIG) throw new IllegalArgumentException("Rocket line-ups too long: " + out.length());
        return out.toString();
    }

    /** rocket_lineup.h's name for an opponent; "" when it is not one it knows. */
    static String key(String name) {
        String n = name.toLowerCase(Locale.US).trim();
        if (n.equals("giovanni") || n.equals("cliff") || n.equals("arlo") || n.equals("sierra")) return n;
        Matcher m = GRUNT.matcher(n);
        if (!m.matches()) return "";
        String sex = m.group(3).substring(0, 1);
        if (m.group(2) != null) return m.group(1) == null ? "decoy" + sex : "";
        if (m.group(1) == null) return "t0" + sex;
        int type = type(m.group(1));
        return type == 0 ? "" : "t" + type + sex;
    }

    private static String slots(JSONObject opponent) {
        StringBuilder out = new StringBuilder();
        for (String slot : SLOTS) {
            JSONArray options = opponent.optJSONArray(slot);
            if (options == null || options.length() == 0 || options.length() > 8) return "";
            if (out.length() > 0) out.append('/');
            for (int i = 0; i < options.length(); i++) {
                JSONObject p = options.optJSONObject(i);
                JSONArray types = p == null ? null : p.optJSONArray("types");
                int dex = p == null ? 0 : RaidLineup.dex("", p.optString("image", ""), null);
                if (dex == 0 || types == null || types.length() < 1 || types.length() > 2) return "";
                out.append(i == 0 ? "" : ",").append(dex);
                for (int t = 0; t < types.length(); t++) {
                    int type = type(types.optString(t, ""));
                    if (type == 0) return "";
                    out.append('.').append(type);
                }
            }
        }
        return out.toString();
    }

    private static int type(String name) {
        for (int i = 1; i < PokemonTypes.NAMES.length; i++) if (PokemonTypes.NAMES[i].equalsIgnoreCase(name)) return i;
        return 0;
    }
}
