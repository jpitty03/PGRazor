package dev.pgrazor;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The Pokémon each Team GO Rocket grunt, leader and Giovanni may use now, from ScrapedDuck (a public
 * LeekDuck mirror on GitHub). The app's only download and saved copy of that list: everything that needs
 * it asks {@link #SHARED}. Nothing about the user is sent.
 *
 * <p>Line-ups rotate, so a list counts only until {@link #MAX_AGE_MS} after the source last confirmed it.
 * "Not modified" confirms it too. The time is saved with the list, so a restart does not make it younger.
 */
final class RocketLineups {
    static final RocketLineups SHARED = new RocketLineups(RaidLineup::get, System::currentTimeMillis, task -> {
        Thread worker = new Thread(task, "pgrazor-rocket-lineups");
        worker.setDaemon(true); worker.start();
    });

    static final String URL = "https://raw.githubusercontent.com/bigfoott/ScrapedDuck/data/rocketLineups.min.json";
    static final long REFRESH_MS = 30L * 60 * 1000, RETRY_MS = 60L * 1000, MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    /** Native reads the whole Smart battling config into 16 KB. */
    private static final int MAX_CONFIG = 16000;
    private static final String CACHE = "pgrazor-rocket-lineups.json";
    private static final String[] SLOTS = {"firstPokemon", "secondPokemon", "thirdPokemon"};
    private static final Pattern GRUNT = Pattern.compile("^(?:([a-z]+)-type )?(decoy )?(male|female) grunt$");

    interface Source { RaidLineup.Fetched get(String url, String etag) throws Exception; }

    /** One Pokémon a slot may hold. {@code dex} is 0 and {@code types} empty when the list does not say. */
    static final class Option {
        final String name; final int dex; final int[] types;  // HoloPokemonType numbers
        final boolean catchable, shiny;                       // may be left to catch; that catch may be shiny
        Option(String name, int dex, int[] types, boolean catchable, boolean shiny) {
            this.name = name; this.dex = dex; this.types = types; this.catchable = catchable; this.shiny = shiny;
        }
    }

    /** A list the source has confirmed at {@code confirmedMs}. */
    static final class Snapshot {
        final Map<String, List<List<Option>>> opponents;  // ScrapedDuck name -> its three slots
        final long confirmedMs;
        private final String config, json, etag;
        private Snapshot(String json, String etag, long confirmedMs) throws JSONException {
            this.json = json; this.etag = etag; this.confirmedMs = confirmedMs;
            opponents = parse(json); config = encode(opponents);
        }
        private Snapshot(Snapshot same, long confirmedMs) {
            json = same.json; etag = same.etag; opponents = same.opponents; config = same.config; this.confirmedMs = confirmedMs;
        }
        boolean current(long now) { return now >= confirmedMs && now - confirmedMs <= MAX_AGE_MS; }
    }

    private final Source source; private final LongSupplier clock; private final Executor worker;
    private volatile Snapshot snapshot;
    private boolean loading, tried;                     // guarded by this
    private long triedMs; private int failures;         // guarded by this
    private boolean readSaved; private String reported;  // only the one running update

    RocketLineups(Source source, LongSupplier clock, Executor worker) {
        this.source = source; this.clock = clock; this.worker = worker;
    }

    /** The last confirmed list however old it is, or null. Check {@link Snapshot#current} before relying on it. */
    Snapshot snapshot() { return snapshot; }

    /** True from a failed refresh until one works again: {@link #snapshot} is then the last list known, not today's. */
    synchronized boolean failing() { return failures > 0; }

    /**
     * The list for native Smart battling (rocket_lineup.h): {@code key:slot/slot/slot;key:...}, where a slot is
     * {@code dex.type[.type],...}. Empty without a current list, and native then goes by the grunt's type or
     * keeps the saved team.
     */
    String config() {
        Snapshot s = snapshot;
        return s != null && s.current(clock.getAsLong()) ? s.config : "";
    }

    /** Asks the source again when that is due. Cheap enough to call on every poll. */
    void refresh(File cacheDir) {
        synchronized (this) {
            long since = clock.getAsLong() - triedMs;
            long wait = failures == 0 ? REFRESH_MS : Math.min(REFRESH_MS, RETRY_MS << Math.min(failures - 1, 5));
            if (loading || (tried && since >= 0 && since < wait)) return;
            loading = true;
        }
        worker.execute(() -> {
            boolean confirmed = false;
            try { confirmed = update(new File(cacheDir, CACHE)); }
            finally {
                synchronized (this) { loading = false; tried = true; triedMs = clock.getAsLong(); failures = confirmed ? 0 : failures + 1; }
            }
        });
    }

    /** True when the source confirmed a usable list. A failure never touches the one in use. */
    private boolean update(File cache) {
        if (!readSaved) { readSaved = true; snapshot = saved(cache); }
        Snapshot had = snapshot;
        try {
            RaidLineup.Fetched got = source.get(URL, had == null ? "" : had.etag);
            long now = clock.getAsLong();
            Snapshot fresh = got.notModified && had != null ? new Snapshot(had, now) : new Snapshot(got.body, got.etag, now);
            snapshot = fresh;
            report("confirmed, " + fresh.opponents.size() + " opponents");
            try {
                RaidLineup.writeCache(cache, new JSONObject().put("lineups", fresh.json).put("etag", fresh.etag)
                    .put("confirmed", fresh.confirmedMs).toString().getBytes("UTF-8"));
            } catch (Exception e) { report("not saved: " + e); }
            return true;
        } catch (Exception e) {
            report("not confirmed, " + (had == null ? "no list" : had.current(clock.getAsLong()) ? "using the last one" : "the last one is too old to use") + ": " + e);
            return false;
        }
    }

    private Snapshot saved(File cache) {
        if (!cache.isFile()) return null;
        try (InputStream in = new FileInputStream(cache)) {
            JSONObject o = new JSONObject(RaidLineup.read(in, RaidLineup.CACHE_LIMIT));
            return new Snapshot(o.getString("lineups"), o.getString("etag"), o.getLong("confirmed"));
        } catch (Exception e) { report("saved list not readable: " + e); return null; }
    }

    /** Logs each change once, not every retry. */
    private void report(String state) {
        if (!state.equals(reported)) Control.event("rocket-lineups", state);
        reported = state;
    }

    private static Map<String, List<List<Option>>> parse(String json) throws JSONException {
        JSONArray all = new JSONArray(json);
        Map<String, List<List<Option>>> out = new LinkedHashMap<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject opponent = all.optJSONObject(i);
            String who = opponent == null ? "" : opponent.optString("name", "").trim();
            if (who.isEmpty() || out.containsKey(who)) continue;
            List<List<Option>> slots = new ArrayList<>();
            for (String slot : SLOTS) {
                JSONArray options = opponent.optJSONArray(slot);
                List<Option> list = new ArrayList<>();
                for (int j = 0; options != null && j < options.length(); j++) {
                    JSONObject p = options.optJSONObject(j);
                    if (p == null) p = new JSONObject();
                    list.add(new Option(p.optString("name", "").trim(), RaidLineup.dex("", p.optString("image", ""), null),
                        types(p.optJSONArray("types")), p.optBoolean("isEncounter", false), p.optBoolean("canBeShiny", false)));
                }
                slots.add(list);
            }
            out.put(who, slots);
        }
        return out;
    }

    /** Leaves out an opponent whose line-up is not completely known. Throws when none is left. */
    private static String encode(Map<String, List<List<Option>>> opponents) throws JSONException {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, List<List<Option>>> e : opponents.entrySet()) {
            String key = key(e.getKey()), slots = key.isEmpty() ? "" : encodeSlots(e.getValue());
            if (!slots.isEmpty()) out.append(out.length() == 0 ? "" : ";").append(key).append(':').append(slots);
        }
        if (out.length() == 0) throw new JSONException("no Rocket line-ups in the list");
        if (out.length() > MAX_CONFIG) throw new JSONException("Rocket line-ups too long: " + out.length());
        return out.toString();
    }

    private static String encodeSlots(List<List<Option>> slots) {
        StringBuilder out = new StringBuilder();
        for (List<Option> options : slots) {
            if (options.isEmpty() || options.size() > 8) return "";
            if (out.length() > 0) out.append('/');
            for (int i = 0; i < options.size(); i++) {
                Option o = options.get(i);
                if (o.dex == 0 || o.types.length == 0) return "";
                out.append(i == 0 ? "" : ",").append(o.dex);
                for (int type : o.types) out.append('.').append(type);
            }
        }
        return out.toString();
    }

    /** rocket_lineup.h's name for an opponent; "" when it is not one it knows. */
    static String key(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.equals("giovanni") || n.equals("cliff") || n.equals("arlo") || n.equals("sierra")) return n;
        Matcher m = GRUNT.matcher(n);
        if (!m.matches()) return "";
        String sex = m.group(3).substring(0, 1);
        if (m.group(2) != null) return m.group(1) == null ? "decoy" + sex : "";
        if (m.group(1) == null) return "t0" + sex;
        int type = type(m.group(1));
        return type == 0 ? "" : "t" + type + sex;
    }

    private static int[] types(JSONArray names) {
        if (names == null || names.length() < 1 || names.length() > 2) return new int[0];
        int[] out = new int[names.length()];
        for (int i = 0; i < out.length; i++) if ((out[i] = type(names.optString(i, ""))) == 0) return new int[0];
        return out;
    }

    private static int type(String name) {
        for (int i = 1; i < PokemonTypes.NAMES.length; i++) if (PokemonTypes.NAMES[i].equalsIgnoreCase(name)) return i;
        return 0;
    }
}
