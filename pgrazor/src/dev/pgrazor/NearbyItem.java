package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One entry of the combined Nearby list: a Pokémon the game has loaded (a {@link NearbyData.Row}), a
 * Pokémon only a feed reported, or a place (gym, raid, PokéStop, Team GO Rocket stop, Max Battle).
 * Pure: no Android, so the combining rules are tested on the JVM.
 */
final class NearbyItem {
    enum Kind { POKEMON, RAID, ROCKET, MAX_BATTLE, GYM, STOP }

    /** Filter bits, as stored in the nearbyShow preference. */
    static final int SHOW_POKEMON = 1, SHOW_RAIDS = 2, SHOW_ROCKET = 4, SHOW_MAX = 8, SHOW_GYMS = 16, SHOW_STOPS = 32;
    static final int SHOW_DEFAULT = SHOW_POKEMON | SHOW_RAIDS | SHOW_ROCKET | SHOW_MAX, SHOW_ALL = 63;
    static final String GAME = "Game";

    /** A gym, PokéStop or Max Battle station, with any raid or invasion on it. Built by one source, then only copied. */
    static final class Fort {
        enum Type { GYM, STOP, STATION }
        final Type type;
        final double lat, lon;
        final List<String> sources = new ArrayList<>();
        String id = "", name = "";
        /** "Mystic", "Valor", "Instinct", "Uncontested", or "" when unknown. */
        String team = "";
        /** Open defender slots; -1 unknown. */
        int slots = -1;
        /** Raid tier text ("5", "Mega", "_3"), "" for none. */
        String raidTier = "";
        boolean raidEggFlag;
        int raidBoss;
        long raidStart, raidEnd;
        /** The game's IncidentDisplayType (1/4 grunt, 2 leader, 3 Giovanni) and when it ends. */
        int incident;
        long incidentEnd;
        /** A typed grunt's HoloPokemonType 1..18, else 0. */
        int rocketType;
        /** Who stands at the stop, as {@link RocketLineups#key} names them; "" when the game did not say. */
        String rocketKey = "";
        int battleLevel, stationBoss;
        long stationEnd;
        /** Kecleon expiry reported by a feed (epoch ms); 0 = none reported. */
        long kecleonUntil;
        String kecleonSourceId = "";

        String stopId() {
            String key = kecleonSourceId.isEmpty() ? id : kecleonSourceId;
            return key.startsWith("stop:") ? key.substring(5) : key;
        }

        Fort(Type type, double lat, double lon, String source) {
            this.type = type; this.lat = lat; this.lon = lon;
            if (source != null) sources.add(source);
        }

        Fort copy() {
            Fort f = new Fort(type, lat, lon, null);
            f.sources.addAll(sources); f.id = id; f.name = name; f.team = team; f.slots = slots;
            f.raidTier = raidTier; f.raidEggFlag = raidEggFlag; f.raidBoss = raidBoss; f.raidStart = raidStart; f.raidEnd = raidEnd;
            f.incident = incident; f.incidentEnd = incidentEnd; f.rocketType = rocketType; f.rocketKey = rocketKey;
            f.battleLevel = battleLevel; f.stationBoss = stationBoss; f.stationEnd = stationEnd;
            f.kecleonUntil = kecleonUntil; f.kecleonSourceId = kecleonSourceId;
            return f;
        }

        boolean raidActive(long now) { return raidEnd > now; }
        /** Not hatched yet: the start lies ahead, or the source says egg and names no boss. */
        boolean egg(long now) { return raidActive(now) && (raidStart > now || (raidStart <= 0 && raidEggFlag && raidBoss <= 0)); }
        /** "Grunt", "Leader" or "Giovanni" while an invasion lasts, else null. */
        String rocket(long now) {
            if (incidentEnd <= now) return null;
            switch (incident) {
                case 1: case 4: return PokemonTypes.valid(rocketType) ? PokemonTypes.name(rocketType) + " grunt" : "Grunt";
                case 2: return "Leader"; case 3: return "Giovanni"; default: return null;
            }
        }
        boolean stationEnded(long now) { return stationEnd > 0 && stationEnd <= now; }
        /** Kecleon reported at this stop and not yet expired at {@code now} (re-checked live). */
        boolean kecleonActive(long now) { return kecleonUntil > now; }

        Kind kind(long now) {
            switch (type) {
                case STATION: return Kind.MAX_BATTLE;
                case GYM: return raidActive(now) ? Kind.RAID : Kind.GYM;
                default: return rocket(now) != null ? Kind.ROCKET : Kind.STOP;
            }
        }

        /** Tier as shown: "Tier 5", "Mega", or "" when unknown. */
        String tierLabel() {
            String t = raidTier.replace("_", " ").trim();
            if (t.isEmpty()) return "";
            return t.matches("[0-9]+") ? "Tier " + t : t.substring(0, 1).toUpperCase(Locale.US) + t.substring(1);
        }
    }

    final Kind kind;
    final double lat, lon;
    /** A Pokémon the game has loaded, else null. */
    final NearbyData.Row row;
    /** A Pokémon only feeds reported, else null; feedSources lists every feed that did. */
    final NearbyData.ProviderRecord feed;
    final List<String> feedSources;
    /** A place, else null. */
    final Fort fort;

    private NearbyItem(Kind kind, double lat, double lon, NearbyData.Row row, NearbyData.ProviderRecord feed, List<String> feedSources, Fort fort) {
        this.kind = kind; this.lat = lat; this.lon = lon; this.row = row; this.feed = feed;
        this.feedSources = feedSources == null ? Collections.<String>emptyList() : Collections.unmodifiableList(new ArrayList<>(feedSources));
        this.fort = fort;
    }

    static NearbyItem loaded(NearbyData.Row row) { return new NearbyItem(Kind.POKEMON, row.base.lat, row.base.lon, row, null, null, null); }
    static NearbyItem reported(NearbyData.ProviderRecord record, List<String> sources) {
        return new NearbyItem(Kind.POKEMON, record.lat, record.lon, null, record, sources, null);
    }
    static NearbyItem place(Fort fort, long now) { return new NearbyItem(fort.kind(now), fort.lat, fort.lon, null, null, null, fort); }

    /** Remembers which Kecleon stops have already been alerted, once per stop + expiry. */
    static final class KecleonSeen {
        private final java.util.LinkedHashMap<String, Boolean> seen = new java.util.LinkedHashMap<>();
        void clear() { seen.clear(); }
        /** Stops in {@code items} whose Kecleon is still active at {@code now} and not yet alerted. */
        List<NearbyItem> fresh(List<NearbyItem> items, long now) {
            List<NearbyItem> fresh = new ArrayList<>();
            for (NearbyItem item : items) {
                if (item.fort == null || !item.fort.kecleonActive(now)) continue;
                String id = item.fort.stopId();
                String key = (id.isEmpty() ? "pos:" + item.lat + "," + item.lon : "id:" + id) + "|" + item.fort.kecleonUntil;
                if (seen.containsKey(key)) continue;
                if (seen.size() >= 4096) seen.remove(seen.keySet().iterator().next());
                seen.put(key, Boolean.TRUE);
                fresh.add(item);
            }
            return fresh;
        }
    }

    boolean isPokemon() { return kind == Kind.POKEMON; }
    /** On the game's own map: a loaded Pokémon, or a place the game reported. */
    boolean inGame() { return row != null || (fort != null && fort.sources.contains(GAME)); }

    int dexId() {
        if (row != null) return row.base.speciesId;
        if (feed != null) return feed.speciesId;
        if (fort == null) return 0;
        if (kind == Kind.RAID) return fort.raidBoss;
        if (kind == Kind.MAX_BATTLE) return fort.stationBoss;
        return 0;
    }
    Integer cp() { return row != null ? row.cp : feed != null && feed.details != null ? feed.details.cp : null; }
    NearbyData.Ivs ivs() { return row != null ? row.ivs : feed != null && feed.details != null ? feed.details.ivs : null; }
    /** IV percentage from a whole triplet, else a feed's bare percentage, else null. */
    Double ivPercent() {
        NearbyData.Ivs ivs = ivs();
        if (ivs != null) return ivs.percent();
        if (row != null) return row.reportedPercent;
        return feed != null && feed.details != null ? feed.details.reportedPercent : null;
    }
    /** When it leaves or ends, epoch ms; 0 unknown (gyms and stops never end). */
    long endsAt(long now) {
        if (row != null) return row.base.expiresAtUnixMs;
        if (feed != null) return feed.expiresAtUnixMs;
        switch (kind) {
            case RAID: return fort.raidEnd;
            case ROCKET: return fort.incidentEnd;
            case MAX_BATTLE: return fort.stationEnd;
            default: return 0;
        }
    }
    /** Stable identity across refreshes, for the overlay and for sorting ties. */
    String key() {
        if (row != null) return "p:" + (row.base.encounterId == null ? row.base.speciesId + "@" + row.base.lat + "," + row.base.lon : row.base.encounterId);
        if (feed != null) return "f:" + feed.speciesId + "@" + String.format(Locale.ROOT, "%.5f,%.5f", feed.lat, feed.lon);
        return "s:" + fort.type + "@" + String.format(Locale.ROOT, "%.5f,%.5f", fort.lat, fort.lon);
    }

    /** The filter: one bit per kind; minIv (0 = any) hides Pokémon below it, and those whose IV is unknown. */
    static boolean shown(NearbyItem item, int show, int minIv, long now) {
        switch (item.kind) {
            case POKEMON:
                if ((show & SHOW_POKEMON) == 0) return false;
                if (minIv <= 0) return true;
                Double p = item.ivPercent();
                return p != null && p + 1e-9 >= minIv;
            // Under Raids: both eggs and hatched bosses. Under Gyms alone: only unhatched eggs (you can still
            // place defenders or battle a gym while an egg is on it, not once the raid boss has hatched).
            case RAID:
                if ((show & SHOW_RAIDS) != 0) return true;
                return (show & SHOW_GYMS) != 0 && item.fort != null && item.fort.type == Fort.Type.GYM && item.fort.egg(now);
            case ROCKET: return (show & SHOW_ROCKET) != 0;
            case MAX_BATTLE: return (show & SHOW_MAX) != 0;
            case GYM: return (show & SHOW_GYMS) != 0;
            default: return (show & SHOW_STOPS) != 0;
        }
    }

    /**
     * Applies {@link #shown} and, when Gyms is selected without Raids, presents a gym with an unhatched egg as a
     * plain {@link Kind#GYM} so the list and overlay show its team and open defender slots rather than the egg.
     */
    static NearbyItem filter(NearbyItem item, int show, int minIv, long now) {
        if (!shown(item, show, minIv, now)) return null;
        if (item.kind == Kind.RAID && (show & SHOW_RAIDS) == 0 && (show & SHOW_GYMS) != 0
            && item.fort != null && item.fort.type == Fort.Type.GYM && item.fort.egg(now)) {
            return new NearbyItem(Kind.GYM, item.lat, item.lon, null, null, null, item.fort);
        }
        return item;
    }

    static String teamName(int team) {
        switch (team) { case 0: return "Uncontested"; case 1: return "Mystic"; case 2: return "Valor"; case 3: return "Instinct"; default: return ""; }
    }

    /**
     * The game's own nearby places (the map POI snapshot: {"points":[{kind:"stop"|"gym"|"station", id, lat, lon,
     * team, slots, tier, egg, boss, raidStart, raidEnd, incident, incidentEnd, level, stationEnd, name}]}).
     * Malformed points are skipped.
     */
    static List<Fort> parseGame(String json) {
        List<Fort> out = new ArrayList<>();
        if (json == null || json.isEmpty() || json.length() > 400_000) return out;
        JSONArray points;
        try { points = new JSONObject(json).optJSONArray("points"); } catch (Exception e) { return out; }
        if (points == null) return out;
        for (int i = 0; i < points.length() && out.size() < 2000; i++) {
            JSONObject p = points.optJSONObject(i);
            if (p == null) continue;
            String kind = p.optString("kind", "");
            if (!kind.equals("stop") && !kind.equals("gym") && !kind.equals("station")) continue;
            double lat = p.optDouble("lat", Double.NaN), lon = p.optDouble("lon", Double.NaN);
            if (!NearbyData.validPosition(lat, lon)) continue;
            Fort.Type type = kind.equals("stop") ? Fort.Type.STOP : kind.equals("gym") ? Fort.Type.GYM : Fort.Type.STATION;
            Fort f = new Fort(type, lat, lon, GAME);
            f.id = p.optString("id", "");
            String name = p.optString("name", "");
            f.name = name.length() > 80 ? name.substring(0, 80) : name;
            if (type == Fort.Type.STATION) {
                f.battleLevel = Math.max(0, p.optInt("level", 0));
                int boss = p.optInt("boss", 0);
                f.stationBoss = boss >= 1 && boss <= NearbyData.MAX_SPECIES ? boss : 0;
                f.stationEnd = Math.max(0, p.optLong("stationEnd", 0));
            } else {
                String team = p.optString("team", "");
                f.team = normalizeTeam(team);
                f.slots = p.optInt("slots", -1);
                f.raidTier = p.optString("tier", "");
                f.raidEggFlag = p.optBoolean("egg", false);
                f.raidBoss = Math.max(0, p.optInt("boss", 0));
                f.raidStart = Math.max(0, p.optLong("raidStart", 0));
                f.raidEnd = Math.max(0, p.optLong("raidEnd", 0));
                f.incident = p.optInt("incident", 0);
                f.incidentEnd = Math.max(0, p.optLong("incidentEnd", 0));
                f.rocketType = p.optInt("rocketType", 0);
                f.rocketKey = p.optString("rocketKey", "");
            }
            out.add(f);
        }
        return out;
    }

    static String normalizeTeam(String team) {
        String n = team == null ? "" : team.toLowerCase(Locale.US);
        if (n.contains("mystic") || n.contains("blue")) return "Mystic";
        if (n.contains("valor") || n.contains("red")) return "Valor";
        if (n.contains("instinct") || n.contains("yellow")) return "Instinct";
        if (n.contains("neutral") || n.contains("uncontested") || n.equals("none")) return "Uncontested";
        return "";
    }
}
