package dev.pgrazor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cached species data from PoGoAPI.net: base stats, current moves and maximum CP.
 *
 * <p>Each of the three public endpoints is downloaded at most once per 24-hour window, kept on disk
 * in the app's private cache directory, and revalidated with an {@code ETag} afterwards. Response
 * bodies are capped (stats and moves 4 MiB, max CP 2 MiB) and every request uses 8-second
 * connect/read timeouts. The maps are keyed by {@link #key(int, int)} (dex number plus form).
 *
 * <p>Failure is silent for callers: an unreachable service, a malformed or oversized payload, or a
 * missing cache directory yields empty maps / {@code null} / 0 rather than an exception. Nothing
 * here touches Android or throws to the UI. The accessors may perform one bounded network request
 * per endpoint, so call them from a worker thread. Feed screens that already have a pinned local
 * table (for example the PvPoke snapshot behind {@code tools/pvp_data.py}) keep using it; this
 * client is the live PoGoAPI mirror for stats, moves and max CP.
 */
public final class PogoApiStats {
    /** Base attack/defense/stamina per species and form. */
    public static final String STATS_SOURCE = "https://pogoapi.net/api/v1/pokemon_stats.json";
    /** Current quick and charge moves per species and form. */
    public static final String MOVES_SOURCE = "https://pogoapi.net/api/v1/current_pokemon_moves.json";
    /** Maximum CP per species and form. */
    public static final String MAX_CP_SOURCE = "https://pogoapi.net/api/v1/pokemon_max_cp.json";
    /** How long a fetched dataset stays authoritative before an ETag revalidation. */
    public static final long TTL_MS = 24L * 60L * 60L * 1000L;
    public static final int MAX_STATS_BYTES = 4 * 1024 * 1024;
    public static final int MAX_MOVES_BYTES = 4 * 1024 * 1024;
    public static final int MAX_CP_BYTES = 2 * 1024 * 1024;
    public static final int TIMEOUT_MS = 8000;
    static final String STATS_FILE = "pokemon_stats.cache";
    static final String MOVES_FILE = "current_pokemon_moves.cache";
    static final String MAX_CP_FILE = "pokemon_max_cp.cache";
    private static final String HEADER = "PGRS1";
    private static final int MAX_DEX = 2000;
    private static final int MAX_ENTRIES = 10000;
    private static final int MAX_MOVES_PER_SPECIES = 64;

    /** Injectable clock so the 24-hour window can be exercised without waiting. */
    interface Clock {
        long now();
    }

    private static final Clock SYSTEM_CLOCK = System::currentTimeMillis;

    /** Injectable transport so tests can simulate a slow fetch without any network. */
    interface Fetcher {
        Fetched fetch(Kind kind, String knownEtag);
    }

    static volatile Fetcher fetcher = PogoApiStats::fetchHttp;

    /** Base stats for one species/form. Values are 0 when the source does not list them. */
    public static final class Stats {
        public final int dex;
        public final int form;
        public final int attack;
        public final int defense;
        public final int stamina;

        Stats(int dex, int form, int attack, int defense, int stamina) {
            this.dex = dex;
            this.form = form;
            this.attack = attack;
            this.defense = defense;
            this.stamina = stamina;
        }
    }

    enum Kind {
        STATS(STATS_SOURCE, STATS_FILE, MAX_STATS_BYTES),
        MOVES(MOVES_SOURCE, MOVES_FILE, MAX_MOVES_BYTES),
        MAX_CP(MAX_CP_SOURCE, MAX_CP_FILE, MAX_CP_BYTES);

        final String source;
        final String file;
        final int cap;

        Kind(String source, String file, int cap) {
            this.source = source;
            this.file = file;
            this.cap = cap;
        }
    }

    private static volatile File directory;
    private static volatile long ttl = TTL_MS;
    private static volatile Clock clock = SYSTEM_CLOCK;
    private static final Map<Kind, Object> MEMORY = new ConcurrentHashMap<>();
    private static final Map<Kind, Long> MEMORY_AT = new ConcurrentHashMap<>();
    /** One lock token per dataset: a slow download holds only its own kind's token. */
    private static final Map<Kind, Object> INFLIGHT = new ConcurrentHashMap<>();

    private PogoApiStats() {}

    /** Map key for one species/form pair. */
    public static long key(int dex, int form) {
        return ((long) dex << 32) ^ (form & 0xffffffffL);
    }

    /** Points the disk cache at the app's private cache directory. Safe to call repeatedly. */
    public static void install(File cacheDirectory) {
        if (cacheDirectory != null && cacheDirectory.equals(directory)) return;
        install(cacheDirectory, TTL_MS, SYSTEM_CLOCK);
    }

    /** Test seam: also controls the TTL and the clock. */
    static void install(File cacheDirectory, long ttlMillis, Clock time) {
        directory = cacheDirectory;
        ttl = ttlMillis > 0 ? ttlMillis : TTL_MS;
        clock = time != null ? time : SYSTEM_CLOCK;
        MEMORY.clear();
        MEMORY_AT.clear();
    }

    /** Base stats by species/form key; empty when unavailable. */
    @SuppressWarnings("unchecked")
    public static Map<Long, Stats> stats() {
        Object value = load(Kind.STATS);
        return value == null ? Collections.emptyMap() : (Map<Long, Stats>) value;
    }

    /** Base stats for one species/form, or {@code null} when the dataset has no such entry. */
    public static Stats statsFor(int dex, int form) {
        return stats().get(key(dex, form));
    }

    /** Base stats for a species' default form, or {@code null} when unavailable. */
    public static Stats statsFor(int dex) {
        return statsFor(dex, 0);
    }

    /** Current moves by species/form key; empty when unavailable. */
    @SuppressWarnings("unchecked")
    public static Map<Long, String[]> moves() {
        Object value = load(Kind.MOVES);
        return value == null ? Collections.emptyMap() : (Map<Long, String[]>) value;
    }

    /** Current moves for one species/form; an empty array when unavailable. */
    public static String[] movesFor(int dex, int form) {
        String[] moves = moves().get(key(dex, form));
        return moves == null ? new String[0] : moves;
    }

    /** Maximum CP by species/form key; empty when unavailable. */
    @SuppressWarnings("unchecked")
    public static Map<Long, Integer> maxCp() {
        Object value = load(Kind.MAX_CP);
        return value == null ? Collections.emptyMap() : (Map<Long, Integer>) value;
    }

    /** Maximum CP for one species/form, or 0 when unavailable. */
    public static int maxCpFor(int dex, int form) {
        Integer cp = maxCp().get(key(dex, form));
        return cp == null ? 0 : cp;
    }

    /** Cached-only base stats for UI display: never triggers a download. */
    @SuppressWarnings("unchecked")
    public static Stats cachedStatsFor(int dex, int form) {
        Object value = MEMORY.get(Kind.STATS);
        if (value == null) return null;
        return ((Map<Long, Stats>) value).get(key(dex, form));
    }

    /** Cached-only current moves for UI display: never triggers a download. */
    @SuppressWarnings("unchecked")
    public static String[] cachedMovesFor(int dex, int form) {
        Object value = MEMORY.get(Kind.MOVES);
        if (value == null) return new String[0];
        String[] moves = ((Map<Long, String[]>) value).get(key(dex, form));
        return moves == null ? new String[0] : moves;
    }

    /** Cached-only maximum CP for UI display: never triggers a download. */
    @SuppressWarnings("unchecked")
    public static int cachedMaxCpFor(int dex, int form) {
        Object value = MEMORY.get(Kind.MAX_CP);
        if (value == null) return 0;
        Integer cp = ((Map<Long, Integer>) value).get(key(dex, form));
        return cp == null ? 0 : cp;
    }

    /** The TTL comparison used for both memory and disk entries; a fresh entry is strictly younger. */
    static boolean fresh(long fetchedAt, long now, long window) {
        return fetchedAt > 0 && now >= fetchedAt && now - fetchedAt < window;
    }

    // ------------------------------------------------------------------ loading

    /**
     * Memory and fresh-disk hits return without touching any lock, so a slow download for one
     * dataset never blocks cache reads or other datasets. Only a genuine miss takes that kind's
     * own token, and the network fetch happens while holding only that token.
     */
    private static Object load(Kind kind) {
        long now = clock.now();
        Long at = MEMORY_AT.get(kind);
        if (at != null && fresh(at, now, ttl)) {
            Object memory = MEMORY.get(kind);
            if (memory != null) return memory;
        }
        File folder = directory;
        if (folder == null) return null;

        Cached cached = readCache(folder, kind);
        if (cached != null && fresh(cached.fetchedAt, now, ttl)) {
            MEMORY.put(kind, cached.parsed);
            MEMORY_AT.put(kind, cached.fetchedAt);
            return cached.parsed;
        }

        Object token = INFLIGHT.computeIfAbsent(kind, k -> new Object());
        synchronized (token) {
            long recheck = clock.now();
            Long currentAt = MEMORY_AT.get(kind);
            if (currentAt != null && fresh(currentAt, recheck, ttl)) {
                Object memory = MEMORY.get(kind);
                if (memory != null) return memory;
            }
            if (cached != null) MEMORY.putIfAbsent(kind, cached.parsed);
            Fetched fetched;
            try {
                fetched = fetcher.fetch(kind, cached == null ? "" : cached.etag);
            } catch (RuntimeException offline) {
                return MEMORY.get(kind);
            }
            if (fetched == null) return MEMORY.get(kind);
            long fetchedAt = clock.now();
            if (fetched.notModified) {
                if (cached == null) return null;
                writeCache(folder, kind, fetchedAt, cached.etag, cached.body);
                MEMORY.put(kind, cached.parsed);
                MEMORY_AT.put(kind, fetchedAt);
                return cached.parsed;
            }
            String body = new String(fetched.body, StandardCharsets.UTF_8);
            Object parsed = parse(kind, body);
            if (parsed == null || isEmpty(parsed)) return cached == null ? null : cached.parsed;
            writeCache(folder, kind, fetchedAt, fetched.etag, body);
            MEMORY.put(kind, parsed);
            MEMORY_AT.put(kind, fetchedAt);
            return parsed;
        }
    }

    private static boolean isEmpty(Object parsed) {
        return parsed instanceof Map && ((Map<?, ?>) parsed).isEmpty();
    }

    private static Object parse(Kind kind, String json) {
        switch (kind) {
            case STATS:
                return parseStats(json);
            case MOVES:
                return parseMoves(json);
            default:
                return parseMaxCp(json);
        }
    }

    // ------------------------------------------------------------------ parsing

    /**
     * Reads PoGoAPI's {@code pokemon_stats.json} array ({@code pokemon_id}, {@code form},
     * {@code base_attack}, {@code base_defense}, {@code base_stamina}); a dex-keyed object of the
     * same entry objects is accepted too. Malformed entries are skipped.
     */
    static Map<Long, Stats> parseStats(String json) {
        Map<Long, Stats> out = new HashMap<>();
        JSONArray array = rootArray(json, "pokemon_stats", "stats", "data", "pokemon");
        if (array != null) {
            int limit = Math.min(array.length(), MAX_ENTRIES);
            for (int i = 0; i < limit; i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null) addStats(out, o, 0, 0);
            }
            return out;
        }
        JSONObject root = rootObject(json);
        if (root != null) {
            for (Iterator<String> keys = root.keys(); keys.hasNext() && out.size() < MAX_ENTRIES; ) {
                String keyText = keys.next();
                JSONObject o = root.optJSONObject(keyText);
                if (o == null) continue;
                int[] dexForm = parseKey(keyText);
                if (dexForm != null) addStats(out, o, dexForm[0], dexForm[1]);
            }
        }
        return out;
    }

    private static int formOf(JSONObject row, int fallback) {
        int id = firstInt(row, -1, "form_id", "form");
        if (id >= 0) return id;
        Object value = row.opt("form");
        if (value == null || value == JSONObject.NULL) return firstInt(row, fallback, "default_form");
        // A name alone cannot establish an alternate form's game id.
        return "Normal".equalsIgnoreCase(value.toString().trim()) ? 0 : -1;
    }

    private static void addStats(Map<Long, Stats> out, JSONObject o, int keyDex, int keyForm) {
        int dex = firstInt(o, 0, "pokemon_id", "pokeapi_id", "id", "dex");
        if (dex <= 0) dex = keyDex;
        if (dex <= 0 || dex > MAX_DEX) return;
        int form = formOf(o,keyForm);
        if (form < 0) return;
        int attack = firstInt(o, 0, "base_attack", "attack");
        int defense = firstInt(o, 0, "base_defense", "defense");
        int stamina = firstInt(o, 0, "base_stamina", "stamina");
        if (attack <= 0 && defense <= 0 && stamina <= 0) return;
        out.put(key(dex, form), new Stats(dex, form, attack, defense, stamina));
    }

    /**
     * Reads PoGoAPI's {@code current_pokemon_moves.json}: entries keyed by {@code pokemon_id} and
     * {@code form} with {@code quick_moves}/{@code charge_moves} (also {@code fast_moves},
     * {@code moves}) arrays of names, move ids or {@code {move_id}} objects.
     */
    static Map<Long, String[]> parseMoves(String json) {
        Map<Long, String[]> out = new HashMap<>();
        JSONArray array = rootArray(json, "pokemon_moves", "moves", "data", "pokemon");
        if (array != null) {
            int limit = Math.min(array.length(), MAX_ENTRIES);
            for (int i = 0; i < limit; i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null) addMoves(out, o, 0, 0);
            }
            return out;
        }
        JSONObject root = rootObject(json);
        if (root != null) {
            for (Iterator<String> keys = root.keys(); keys.hasNext() && out.size() < MAX_ENTRIES; ) {
                String keyText = keys.next();
                JSONObject o = root.optJSONObject(keyText);
                if (o == null) continue;
                int[] dexForm = parseKey(keyText);
                if (dexForm != null) addMoves(out, o, dexForm[0], dexForm[1]);
            }
        }
        return out;
    }

    private static void addMoves(Map<Long, String[]> out, JSONObject o, int keyDex, int keyForm) {
        int dex = firstInt(o, 0, "pokemon_id", "pokeapi_id", "id", "dex");
        if (dex <= 0) dex = keyDex;
        if (dex <= 0 || dex > MAX_DEX) return;
        int form = formOf(o,keyForm);
        if (form < 0) return;
        List<String> moves = new ArrayList<>();
        String[] groups = {"quick_moves", "fast_moves", "charge_moves", "charged_moves", "moves", "current_moves"};
        for (String group : groups) {
            JSONArray list = o.optJSONArray(group);
            if (list == null) continue;
            int limit = Math.min(list.length(), MAX_MOVES_PER_SPECIES);
            for (int i = 0; i < limit && moves.size() < MAX_MOVES_PER_SPECIES; i++) {
                Object item = list.opt(i);
                int moveId = 0;
                if (item instanceof Number) {
                    double number = ((Number) item).doubleValue();
                    if (integer(number)) moveId = (int) number;
                } else if (item instanceof JSONObject) {
                    moveId = firstInt((JSONObject) item, 0, "move_id", "id");
                } else if (item instanceof String) {
                    try {
                        moveId = Integer.parseInt(((String) item).trim());
                    } catch (NumberFormatException ignored) {
                        String name = ((String)item).trim();
                        if (!name.isEmpty() && name.length() <= 80 && !name.matches(".*[\\p{Cntrl}].*")
                                && !moves.contains(name)) moves.add(name);
                    }
                }
                if (moveId > 0 && !moves.contains(String.valueOf(moveId))) moves.add(String.valueOf(moveId));
            }
        }
        if (moves.isEmpty()) {
            int single = firstInt(o, 0, "move_id");
            if (single > 0) moves.add(String.valueOf(single));
        }
        if (moves.isEmpty()) return;
        String[] ids = new String[moves.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = moves.get(i);
        out.put(key(dex, form), ids);
    }

    /**
     * Reads PoGoAPI's {@code pokemon_max_cp.json}: an array of {@code pokemon_id}/{@code form}/
     * {@code max_cp} entries, or a dex-keyed (optionally {@code dex-form}) object whose values are
     * numbers or {@code max_cp} objects.
     */
    static Map<Long, Integer> parseMaxCp(String json) {
        Map<Long, Integer> out = new HashMap<>();
        JSONArray array = rootArray(json, "pokemon", "max_cp", "data");
        if (array != null) {
            int limit = Math.min(array.length(), MAX_ENTRIES);
            for (int i = 0; i < limit; i++) {
                JSONObject o = array.optJSONObject(i);
                if (o != null) addMaxCp(out, o, 0, 0);
            }
            return out;
        }
        JSONObject root = rootObject(json);
        if (root != null) {
            for (Iterator<String> keys = root.keys(); keys.hasNext() && out.size() < MAX_ENTRIES; ) {
                String keyText = keys.next();
                int[] dexForm = parseKey(keyText);
                if (dexForm == null) continue;
                Object value = root.opt(keyText);
                if (value instanceof JSONObject) {
                    addMaxCp(out, (JSONObject) value, dexForm[0], dexForm[1]);
                } else if (value instanceof Number) {
                    int cp = firstInt(root, 0, keyText);
                    if (cp > 0) out.put(key(dexForm[0], dexForm[1]), cp);
                }
            }
        }
        return out;
    }

    private static void addMaxCp(Map<Long, Integer> out, JSONObject o, int keyDex, int keyForm) {
        int dex = firstInt(o, 0, "pokemon_id", "pokeapi_id", "id", "dex");
        if (dex <= 0) dex = keyDex;
        if (dex <= 0 || dex > MAX_DEX) return;
        int form = formOf(o,keyForm);
        if (form < 0) return;
        int cp = firstInt(o, 0, "max_cp", "maxCp", "maximum_cp", "cp");
        if (cp > 0) out.put(key(dex, form), cp);
    }

    private static JSONArray rootArray(String json, String... keys) {
        if (json == null) return null;
        String text = json.trim();
        try {
            if (text.startsWith("[")) return new JSONArray(text);
            JSONObject root = new JSONObject(text);
            for (String key : keys) {
                JSONArray array = root.optJSONArray(key);
                if (array != null) return array;
            }
        } catch (Exception ignored) {
            // Garbage in, empty dataset out.
        }
        return null;
    }

    private static JSONObject rootObject(String json) {
        if (json == null) return null;
        String text = json.trim();
        if (text.startsWith("[")) return null;
        try {
            return new JSONObject(text);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Parses {@code dex} or {@code dex-form} map keys; null for anything else. */
    private static int[] parseKey(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        int dash = trimmed.indexOf('-', 1);
        try {
            if (dash > 0) {
                int dex = Integer.parseInt(trimmed.substring(0, dash));
                int form = Integer.parseInt(trimmed.substring(dash + 1));
                return dex > 0 && dex <= MAX_DEX ? new int[] {dex, form} : null;
            }
            int dex = Integer.parseInt(trimmed);
            return dex > 0 && dex <= MAX_DEX ? new int[] {dex, 0} : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean integer(double number) {
        return number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE && number == Math.rint(number);
    }

    private static int firstInt(JSONObject o, int fallback, String... keys) {
        for (String name : keys) {
            Object value = o.opt(name);
            if (value instanceof Number) {
                double number = ((Number) value).doubleValue();
                if (integer(number)) return (int) number;
            } else if (value instanceof String) {
                try {
                    return Integer.parseInt(((String) value).trim());
                } catch (NumberFormatException ignored) {
                    // Try the next alias.
                }
            }
        }
        return fallback;
    }

    // ------------------------------------------------------------------ disk cache

    private static final class Cached {
        final long fetchedAt;
        final String etag;
        final String body;
        final Object parsed;

        Cached(long fetchedAt, String etag, String body, Object parsed) {
            this.fetchedAt = fetchedAt;
            this.etag = etag;
            this.body = body;
            this.parsed = parsed;
        }
    }

    private static Cached readCache(File folder, Kind kind) {
        File file = new File(folder, kind.file);
        if (!file.isFile() || file.length() <= 0 || file.length() > kind.cap + 128) return null;
        try (InputStream in = new FileInputStream(file)) {
            String text = new String(readBounded(in, kind.cap + 128), StandardCharsets.UTF_8);
            int first = text.indexOf('\n');
            if (first < 0 || !HEADER.equals(text.substring(0, first))) return null;
            int second = text.indexOf('\n', first + 1);
            if (second < 0) return null;
            long fetchedAt;
            try {
                fetchedAt = Long.parseLong(text.substring(first + 1, second).trim());
            } catch (NumberFormatException e) {
                return null;
            }
            int third = text.indexOf('\n', second + 1);
            if (third < 0) return null;
            String etag = text.substring(second + 1, third).trim();
            String body = text.substring(third + 1);
            if (body.isEmpty() || body.getBytes(StandardCharsets.UTF_8).length > kind.cap) return null;
            Object parsed = parse(kind, body);
            if (parsed == null || isEmpty(parsed)) return null;
            return new Cached(fetchedAt, etag, body, parsed);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static boolean writeCache(File folder, Kind kind, long fetchedAt, String etag, String body) {
        if (folder == null || body == null) return false;
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        if (payload.length == 0 || payload.length > kind.cap) return false;
        File temporary = null;
        File file = new File(folder, kind.file);
        try {
            if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) return false;
            String header = HEADER + "\n" + fetchedAt + "\n" + (etag == null ? "" : etag) + "\n";
            temporary = File.createTempFile(kind.file, ".part", folder);
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(header.getBytes(StandardCharsets.UTF_8));
                out.write(payload);
                out.getFD().sync();
            }
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException | SecurityException e) {
            return false;
        } finally {
            if (temporary != null) temporary.delete();
        }
    }

    // ------------------------------------------------------------------ transport

    static final class Fetched {
        final byte[] body;
        final String etag;
        final boolean notModified;

        Fetched(byte[] body, String etag, boolean notModified) {
            this.body = body;
            this.etag = etag;
            this.notModified = notModified;
        }

        static Fetched notModified() {
            return new Fetched(new byte[0], "", true);
        }
    }

    static Fetched fetchHttp(Kind kind, String knownEtag) {
        HttpURLConnection http = null;
        try {
            URL url = new URL(kind.source);
            http = (HttpURLConnection) url.openConnection();
            http.setConnectTimeout(TIMEOUT_MS);
            http.setReadTimeout(TIMEOUT_MS);
            http.setInstanceFollowRedirects(false);
            http.setRequestProperty("Accept", "application/json");
            http.setRequestProperty("User-Agent", "PGRazor-PoGoAPI/1.0 (+https://github.com/jpitty03/PGRazor)");
            if (knownEtag != null && !knownEtag.isEmpty()) http.setRequestProperty("If-None-Match", knownEtag);
            int code = http.getResponseCode();
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) return Fetched.notModified();
            if (code != HttpURLConnection.HTTP_OK) return null;
            if (http.getContentLengthLong() > kind.cap) return null;
            byte[] body;
            try (InputStream in = http.getInputStream()) {
                body = readBounded(in, kind.cap);
            }
            if (body.length == 0) return null;
            String etag = http.getHeaderField("ETag");
            return new Fetched(body, etag == null ? "" : etag.trim(), false);
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            if (http != null) {
                try {
                    http.disconnect();
                } catch (RuntimeException ignored) {
                    // Disconnecting a failed connection has nothing left to report.
                }
            }
        }
    }

    private static byte[] readBounded(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (out.size() + count > limit) throw new IOException("PoGoAPI payload is too large.");
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }
}
