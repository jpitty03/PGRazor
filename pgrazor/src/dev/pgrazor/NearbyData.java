package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Immutable Nearby models: the native snapshot of wild Pokémon the game has loaded, optional provider
 * records, and the merged rows the dialog shows. Pure Java (org.json only), so the parser and the merger
 * are tested offline.
 *
 * <p>Every optional value is explicit: {@code null} means unknown. Zero is a valid IV, and zero is never
 * used as a missing-value sentinel. Encounter IDs are unsigned 64-bit values carried as exact decimal
 * strings; they are never rounded through a floating-point number.
 */
final class NearbyData {
    private NearbyData() {}

    /** Native snapshot status. EMPTY is a valid snapshot with no rows; UNAVAILABLE means nothing could be read. */
    enum Status { READY, EMPTY, UNAVAILABLE }
    /** EXACT is a position read from the game; CELL_APPROXIMATE is a cell centre and never matched by position. */
    enum Accuracy { EXACT, CELL_APPROXIMATE }
    /** Where a detail group came from. */
    enum Source { GAME_MAP, OWN_ENCOUNTER, PROVIDER }
    enum Match { NONE, EXACT_ID, UNIQUE_POSITION, CONFLICT }

    static final int MAX_ROWS = 512;
    static final int MAX_SPECIES = 2000;

    /** The canonical unsigned decimal form of an encounter ID, or null when it is not one (empty, signed, too large, not digits). */
    static String normalizeEncounterId(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > 20) return null;
        for (int i = 0; i < raw.length(); i++) { char c = raw.charAt(i); if (c < '0' || c > '9') return null; }
        try {
            long value = Long.parseUnsignedLong(raw);
            return value == 0 ? null : Long.toUnsignedString(value);
        } catch (NumberFormatException overflow) { return null; }
    }

    static boolean validPosition(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    }

    /** Great-circle distance in metres (haversine); correct across the date line. */
    static double distanceMeters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371008.8;
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
            + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /** A complete individual-value triplet. Never assembled from different sources. */
    static final class Ivs {
        final int attack, defense, stamina;
        private Ivs(int attack, int defense, int stamina) { this.attack = attack; this.defense = defense; this.stamina = stamina; }
        /** Null unless all three are 0..15. */
        static Ivs of(int attack, int defense, int stamina) {
            return valid(attack) && valid(defense) && valid(stamina) ? new Ivs(attack, defense, stamina) : null;
        }
        private static boolean valid(int v) { return v >= 0 && v <= 15; }
        double percent() { return 100.0 * (attack + defense + stamina) / 45.0; }
        boolean same(Ivs o) { return o != null && o.attack == attack && o.defense == defense && o.stamina == stamina; }
        public String toString() { return attack + "/" + defense + "/" + stamina; }
    }

    /**
     * One source's detail groups. Each group is present or absent as a whole: cp, level, the IV triplet,
     * shiny. reportedPercent is a provider's bare IV percentage, kept apart because it cannot rebuild the triplet.
     */
    static final class Details {
        final Source source;
        final Integer cp, level;
        final Double preciseLevel;
        final Ivs ivs;
        final Boolean shiny;
        final Double reportedPercent;
        Details(Source source, Integer cp, Integer level, Ivs ivs, Boolean shiny, Double reportedPercent) {
            this(source,cp,level,ivs,shiny,reportedPercent,level==null?null:level.doubleValue());
        }
        Details(Source source, Integer cp, Integer level, Ivs ivs, Boolean shiny, Double reportedPercent,Double preciseLevel) {
            this.source = source;
            this.cp = cp != null && cp > 0 && cp <= 100000 ? cp : null;
            this.level = level != null && level >= 1 && level <= 55 ? level : null;
            this.preciseLevel=preciseLevel!=null&&preciseLevel>=1&&preciseLevel<=55?preciseLevel:null;
            this.ivs = ivs;
            this.shiny = shiny;
            this.reportedPercent = reportedPercent != null && Double.isFinite(reportedPercent)
                && reportedPercent >= 0 && reportedPercent <= 100 ? reportedPercent : null;
        }
        boolean empty() { return cp == null && preciseLevel == null && ivs == null && shiny == null && reportedPercent == null; }
    }

    /** A wild Pokémon the game has loaded on the map, copied by the native reader. */
    static final class NativeRow {
        final String encounterId;          // canonical unsigned decimal, or null
        final int speciesId;
        final Integer form, costume, gender;
        final double lat, lon;
        final Accuracy accuracy;
        final long observedMs;             // monotonic (elapsedRealtime) when the snapshot was received
        final long expiresAtUnixMs;        // 0 = unknown
        final Details own;                 // from this account's own cached encounter, or null
        NativeRow(String encounterId, int speciesId, Integer form, Integer costume, Integer gender, double lat, double lon,
                  Accuracy accuracy, long observedMs, long expiresAtUnixMs, Details own) {
            this.encounterId = normalizeEncounterId(encounterId);
            this.speciesId = speciesId; this.form = form; this.costume = costume; this.gender = gender;
            this.lat = lat; this.lon = lon; this.accuracy = accuracy == null ? Accuracy.EXACT : accuracy;
            this.observedMs = observedMs; this.expiresAtUnixMs = Math.max(0, expiresAtUnixMs);
            this.own = own == null || own.empty() ? null : own;
        }
        boolean expired(long nowUnixMs) { return expiresAtUnixMs > 0 && expiresAtUnixMs <= nowUnixMs; }
    }

    /** One coherent native snapshot. {@link #complete} false means rows were capped: omitted rows did not necessarily disappear. */
    static final class NativeSnapshot {
        final long session, seq, receivedMs;
        final Status status;
        final boolean complete;
        final String message;
        final List<NativeRow> rows;
        NativeSnapshot(long session, long seq, long receivedMs, Status status, boolean complete, String message, List<NativeRow> rows) {
            this.session = session; this.seq = seq; this.receivedMs = receivedMs; this.status = status;
            this.complete = complete; this.message = message == null ? "" : message;
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
        }

        /**
         * Parses the native "nearby" event. Malformed rows are skipped (the snapshot is then marked
         * incomplete); a malformed envelope throws.
         */
        static NativeSnapshot parse(String json, long receivedMs) throws JSONException {
            JSONObject o = new JSONObject(json);
            long session = o.getLong("session"), seq = o.getLong("seq");
            if (session <= 0 || seq <= 0) throw new JSONException("Invalid nearby session");
            String statusText = o.getString("status");
            Status status = "ready".equals(statusText) ? Status.READY : "empty".equals(statusText) ? Status.EMPTY
                : "unavailable".equals(statusText) ? Status.UNAVAILABLE : null;
            if (status == null) throw new JSONException("Invalid nearby status");
            boolean complete = o.optBoolean("complete", false);
            String message = o.optString("message", "");
            List<NativeRow> rows = new ArrayList<>();
            JSONArray list = o.optJSONArray("rows");
            if (status != Status.READY && list != null && list.length() > 0) throw new JSONException("Rows on a non-ready snapshot");
            if (status == Status.READY && (list == null || list.length() == 0)) throw new JSONException("Ready snapshot without rows");
            if (list != null) {
                if (list.length() > MAX_ROWS) throw new JSONException("Too many nearby rows");
                for (int i = 0; i < list.length(); i++) {
                    NativeRow row = parseRow(list.optJSONObject(i), receivedMs);
                    if (row == null) complete = false; else rows.add(row);
                }
            }
            if (status == Status.READY && rows.isEmpty()) status = Status.UNAVAILABLE;
            return new NativeSnapshot(session, seq, receivedMs, status, complete && status != Status.UNAVAILABLE, message, rows);
        }

        private static NativeRow parseRow(JSONObject r, long receivedMs) {
            if (r == null) return null;
            int species = r.optInt("species", 0);
            double lat = r.optDouble("lat", Double.NaN), lon = r.optDouble("lon", Double.NaN);
            if (species < 1 || species > MAX_SPECIES || !validPosition(lat, lon)) return null;
            String id = r.has("id") ? normalizeEncounterId(r.optString("id", null)) : null;
            if (r.has("id") && id == null) return null;
            Details own = null;
            if (r.has("cp") || r.has("iv") || r.has("shiny") || r.has("level") || r.has("multiplier")) {
                Ivs ivs = null;
                JSONArray iv = r.optJSONArray("iv");
                if (iv != null) {
                    if (iv.length() != 3) return null;
                    ivs = Ivs.of(iv.optInt(0, -1), iv.optInt(1, -1), iv.optInt(2, -1));
                    if (ivs == null) return null;
                }
                Integer level=r.has("level")?r.optInt("level"):null;
                Double precise=r.has("multiplier")?PokemonLevel.fromMultiplier(r.optDouble("multiplier")):
                    level==null?null:level.doubleValue();
                own = new Details(Source.OWN_ENCOUNTER, r.has("cp") ? r.optInt("cp") : null, level,
                    ivs, r.has("shiny") ? r.optBoolean("shiny") : null, null,precise);
            }
            return new NativeRow(id, species, optInt(r, "form"), optInt(r, "costume"), optInt(r, "gender"), lat, lon,
                Accuracy.EXACT, receivedMs, r.optLong("expires", 0), own);
        }
        private static Integer optInt(JSONObject r, String key) { return r.has(key) ? r.optInt(key) : null; }
    }

    /** A provider's normalized record. encounterId is set only when the provider declares game-namespace IDs. */
    static final class ProviderRecord {
        final String providerName, recordId, encounterId;
        final int speciesId;
        final Integer form, costume;
        /** The game's gender value (1 male, 2 female, 3 genderless) when the provider reports one; else null. */
        final Integer gender;
        final double lat, lon;
        final Accuracy accuracy;
        final long expiresAtUnixMs, fetchedMs;
        final Details details;
        ProviderRecord(String providerName, String recordId, String encounterId, int speciesId, Integer form, Integer costume,
                       double lat, double lon, Accuracy accuracy, long expiresAtUnixMs, long fetchedMs, Details details) {
            this(providerName, recordId, encounterId, speciesId, form, costume, null, lat, lon, accuracy, expiresAtUnixMs, fetchedMs, details);
        }
        ProviderRecord(String providerName, String recordId, String encounterId, int speciesId, Integer form, Integer costume, Integer gender,
                       double lat, double lon, Accuracy accuracy, long expiresAtUnixMs, long fetchedMs, Details details) {
            this.providerName = providerName == null ? "" : providerName; this.recordId = recordId == null ? "" : recordId;
            this.encounterId = normalizeEncounterId(encounterId);
            this.speciesId = speciesId; this.form = form; this.costume = costume;
            this.gender = gender != null && gender >= 1 && gender <= 3 ? gender : null;
            this.lat = lat; this.lon = lon;
            this.accuracy = accuracy == null ? Accuracy.EXACT : accuracy; this.expiresAtUnixMs = Math.max(0, expiresAtUnixMs);
            this.fetchedMs = fetchedMs;
            // A provider never reports this account's shiny status.
            this.details = details == null ? null : new Details(Source.PROVIDER, details.cp, details.level, details.ivs, null, details.reportedPercent);
        }
        boolean expired(long nowUnixMs) { return expiresAtUnixMs > 0 && expiresAtUnixMs <= nowUnixMs; }
        boolean wellFormed() { return speciesId >= 1 && speciesId <= MAX_SPECIES && validPosition(lat, lon); }
    }

    /** What a provider promises about its records. */
    static final class Capabilities {
        /** Record IDs are the game's encounter IDs (not database row IDs). */
        final boolean gameEncounterIds;
        /** CP/IV values are known to hold for this account; otherwise they are shown as unverified estimates. */
        final boolean accountCompatibleStats;
        Capabilities(boolean gameEncounterIds, boolean accountCompatibleStats) {
            this.gameEncounterIds = gameEncounterIds; this.accountCompatibleStats = accountCompatibleStats;
        }
    }

    /** A provider response tagged with the request it answers. */
    static final class ProviderSnapshot {
        final String providerName;
        final long generation, fetchedMs;
        final double centerLat, centerLon, radiusKm;
        final Capabilities capabilities;
        final List<ProviderRecord> records;
        /** Places the feed reported (raids, gyms, stops, Max Battles); empty for Pokémon-only feeds. */
        final List<NearbyItem.Fort> forts;
        ProviderSnapshot(String providerName, long generation, long fetchedMs, double centerLat, double centerLon, double radiusKm,
                         Capabilities capabilities, List<ProviderRecord> records) {
            this(providerName, generation, fetchedMs, centerLat, centerLon, radiusKm, capabilities, records, null);
        }
        ProviderSnapshot(String providerName, long generation, long fetchedMs, double centerLat, double centerLon, double radiusKm,
                         Capabilities capabilities, List<ProviderRecord> records, List<NearbyItem.Fort> forts) {
            this.providerName = providerName; this.generation = generation; this.fetchedMs = fetchedMs;
            this.centerLat = centerLat; this.centerLon = centerLon; this.radiusKm = radiusKm;
            this.capabilities = capabilities == null ? new Capabilities(false, false) : capabilities;
            this.records = Collections.unmodifiableList(new ArrayList<>(records));
            this.forts = forts == null ? Collections.<NearbyItem.Fort>emptyList() : Collections.unmodifiableList(new ArrayList<>(forts));
        }
    }

    /** A displayed row: the native sighting plus, kept apart, whatever a provider match added. */
    static final class Row {
        final NativeRow base;
        final Match match;
        final ProviderRecord provider;       // the matched record (null for NONE/CONFLICT)
        final boolean providerVerified;      // capabilities said its stats hold for this account
        final Integer cp, level;
        final Source cpSource, levelSource, ivSource;
        final Ivs ivs;
        final Boolean shiny;                 // own encounter only
        final Double reportedPercent;        // provider percentage without a triplet
        Row(NativeRow base, Match match, ProviderRecord provider, boolean providerVerified) {
            this.base = base; this.match = match; this.provider = provider; this.providerVerified = providerVerified;
            Details own = base.own, feed = provider == null ? null : provider.details;
            if (own != null && own.cp != null) { cp = own.cp; cpSource = Source.OWN_ENCOUNTER; }
            else if (feed != null && feed.cp != null) { cp = feed.cp; cpSource = Source.PROVIDER; }
            else { cp = null; cpSource = null; }
            if (own != null && own.level != null) { level = own.level; levelSource = Source.OWN_ENCOUNTER; }
            else if (feed != null && feed.level != null) { level = feed.level; levelSource = Source.PROVIDER; }
            else { level = null; levelSource = null; }
            if (own != null && own.ivs != null) { ivs = own.ivs; ivSource = Source.OWN_ENCOUNTER; }
            else if (feed != null && feed.ivs != null) { ivs = feed.ivs; ivSource = Source.PROVIDER; }
            else { ivs = null; ivSource = null; }
            shiny = own == null ? null : own.shiny;
            reportedPercent = ivs == null && feed != null ? feed.reportedPercent : null;
        }
        /** True when any shown detail came from a provider. */
        boolean usesProvider() { return cpSource == Source.PROVIDER || levelSource == Source.PROVIDER || ivSource == Source.PROVIDER || reportedPercent != null; }
        boolean hasOwnDetails() { return cpSource == Source.OWN_ENCOUNTER || ivSource == Source.OWN_ENCOUNTER || shiny != null; }
    }
}
