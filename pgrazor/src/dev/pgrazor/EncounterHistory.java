package dev.pgrazor;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Private history of confirmed wild encounters for one account. Pure Java. An entry is a game
 * "encounter-record" (the player's own encounter, with its traits), never a feed report, and nothing
 * here is shared or exported. Unknown traits and places stay unknown. Nesting is never inferred:
 * entries are only listed and filtered.
 */
public final class EncounterHistory {
    public static final int MAX_ENTRIES = 2000;
    static final long KEEP_MS = 30L * 24 * 3600_000L;
    private static final long ANON_DEDUPE_MS = 5 * 60_000L;

    /** One confirmed encounter. {@code shiny} null = not reported; {@code lat}/{@code lon} NaN = place unknown. */
    public static final class Entry {
        public final long atMs;
        public final int dex, form, costume, atk, def, sta, cp, levelHalf;
        public final Boolean shiny;
        public final String kind, encounterId;
        public final double lat, lon;

        public Entry(long atMs, int dex, int form, int costume, Boolean shiny, int atk, int def, int sta, int cp,
                     int levelHalf, String kind, double lat, double lon, String encounterId) {
            this.atMs = atMs; this.dex = dex; this.form = form; this.costume = costume; this.shiny = shiny;
            this.atk = atk; this.def = def; this.sta = sta; this.cp = cp; this.levelHalf = levelHalf;
            this.kind = kind == null ? "" : kind;
            this.lat = lat; this.lon = lon;
            this.encounterId = sanitizeId(encounterId);
        }
    }

    private final List<Entry> entries = new ArrayList<>();

    private static String sanitizeId(String id) {
        if (id == null) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < id.length() && out.length() < 32; i++) {
            char c = id.charAt(i);
            if (c != '|' && c != '\n' && c != '\r' && c != ';') out.append(c);
        }
        return out.toString();
    }

    private static boolean valid(Entry e) {
        if (e == null || e.atMs <= 0 || e.dex < 1 || e.dex > 10000) return false;
        if (e.atk < -1 || e.atk > 15 || e.def < -1 || e.def > 15 || e.sta < -1 || e.sta > 15) return false;
        boolean knownPlace = Double.isFinite(e.lat) && Double.isFinite(e.lon)
            && Math.abs(e.lat) <= 90 && Math.abs(e.lon) <= 180 && !(e.lat == 0 && e.lon == 0);
        return (Double.isNaN(e.lat) && Double.isNaN(e.lon)) || knownPlace;
    }

    /** Records one encounter. Returns false for an unusable entry or a duplicate of one already kept. */
    public synchronized boolean record(Entry entry) {
        if (!valid(entry)) return false;
        prune(entry.atMs);
        for (Entry kept : entries) {
            if (!entry.encounterId.isEmpty() && entry.encounterId.equals(kept.encounterId)) return false;
            if (entry.encounterId.isEmpty() && kept.encounterId.isEmpty() && kept.dex == entry.dex
                && Math.abs(kept.atMs - entry.atMs) <= ANON_DEDUPE_MS && samePlace(kept, entry)) return false;
        }
        entries.add(entry);
        while (entries.size() > MAX_ENTRIES) entries.remove(0);
        return true;
    }

    private static boolean samePlace(Entry a, Entry b) {
        if (Double.isNaN(a.lat) || Double.isNaN(b.lat)) return Double.isNaN(a.lat) && Double.isNaN(b.lat);
        return Math.round(a.lat * 100000) == Math.round(b.lat * 100000)
            && Math.round(a.lon * 100000) == Math.round(b.lon * 100000);
    }

    synchronized boolean prune(long now) {
        int before = entries.size();
        long cutoff = now - KEEP_MS;
        Iterator<Entry> it = entries.iterator();
        while (it.hasNext()) if (it.next().atMs < cutoff) it.remove();
        return before != entries.size();
    }

    /** Kept encounters, oldest first. */
    public synchronized List<Entry> entries() { return new ArrayList<>(entries); }

    /** Entries matching a dex-number substring (blank matches all); shiny-only keeps confirmed shinies. */
    public synchronized List<Entry> query(String dexText, boolean shinyOnly) {
        String q = dexText == null ? "" : dexText.trim();
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) {
            if (shinyOnly && !Boolean.TRUE.equals(e.shiny)) continue;
            if (!q.isEmpty() && !String.valueOf(e.dex).contains(q)) continue;
            out.add(e);
        }
        return out;
    }

    public synchronized void clear() { entries.clear(); }

    // Storage: one encounter per line, pipe-separated:
    // at|dex|form|costume|shiny(-1/0/1)|atk|def|sta|cp|levelHalf|kind|latE6|lonE6|encounterId  (empty coords = unknown)
    public synchronized String save() {
        StringBuilder out = new StringBuilder();
        for (Entry e : entries) {
            if (out.length() > 0) out.append('\n');
            out.append(e.atMs).append('|').append(e.dex).append('|').append(e.form).append('|').append(e.costume)
               .append('|').append(e.shiny == null ? -1 : e.shiny ? 1 : 0)
               .append('|').append(e.atk).append('|').append(e.def).append('|').append(e.sta)
               .append('|').append(e.cp).append('|').append(e.levelHalf)
               .append('|').append(e.kind.replace("|", "").replace("\n", ""))
               .append('|').append(Double.isNaN(e.lat) ? "" : Math.round(e.lat * 1e6))
               .append('|').append(Double.isNaN(e.lon) ? "" : Math.round(e.lon * 1e6))
               .append('|').append(e.encounterId);
        }
        return out.toString();
    }

    /** Loads stored entries, skipping malformed lines; entries past the retention window are dropped. */
    public synchronized void load(String stored, long now) {
        entries.clear();
        if (stored == null || stored.isEmpty()) return;
        for (String line : stored.split("\n")) {
            Entry e = parse(line);
            if (e != null) entries.add(e);
        }
        prune(now);
        while (entries.size() > MAX_ENTRIES) entries.remove(0);
    }

    private static Entry parse(String line) {
        String[] f = line.split("\\|", -1);
        if (f.length != 14) return null;
        try {
            long at = Long.parseLong(f[0]);
            int shiny = Integer.parseInt(f[4]);
            double lat = f[11].isEmpty() ? Double.NaN : Long.parseLong(f[11]) / 1e6;
            double lon = f[12].isEmpty() ? Double.NaN : Long.parseLong(f[12]) / 1e6;
            Entry e = new Entry(at, Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]),
                shiny < 0 ? null : shiny > 0, Integer.parseInt(f[5]), Integer.parseInt(f[6]), Integer.parseInt(f[7]),
                Integer.parseInt(f[8]), Integer.parseInt(f[9]), f[10], lat, lon, f[13]);
            return valid(e) ? e : null;
        } catch (NumberFormatException malformed) {
            return null;
        }
    }
}
