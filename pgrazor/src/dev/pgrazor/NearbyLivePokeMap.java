package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a LivePokeMap viewport answer ({@link LiveFeedData.Snapshot}) into a Nearby feed response. Pure;
 * the request itself goes through {@link LiveFeedClient} and needs the user's LivePokeMap sign-in.
 *
 * <p>LivePokeMap's ids are kept as record ids only (not verified to be the game's encounter ids), so its
 * Pokémon pair with loaded ones by position. Its form ids are not known to match the game's, so form is
 * not used for pairing; gender is. Stats were seen by another account: shown as unverified. It never
 * reports shiny for map Pokémon.
 */
final class NearbyLivePokeMap {
    private NearbyLivePokeMap() {}

    static final String NAME = "LivePokeMap";

    static NearbyData.ProviderSnapshot convert(LiveFeedData.Snapshot snap, long generation, long fetchedMs,
                                               double lat, double lon, double radiusKm) {
        List<NearbyData.ProviderRecord> records = new ArrayList<>();
        List<NearbyItem.Fort> forts = new ArrayList<>();
        if (snap != null) for (LiveFeedData.Entry e : snap.entries) {
            if (e == null || e.kind == null || !NearbyData.validPosition(e.lat, e.lon)) continue;
            if (e.kind == LiveFeedData.Kind.POKEMON) {
                if (records.size() < NearbyProvider.MAX_RECORDS) {
                    NearbyData.ProviderRecord r = pokemon(e, fetchedMs);
                    if (r != null) records.add(r);
                }
            } else if (forts.size() < NearbyProvider.MAX_RECORDS) {
                NearbyItem.Fort f = place(e);
                if (f != null) forts.add(f);
            }
        }
        return new NearbyData.ProviderSnapshot(NAME, generation, fetchedMs, lat, lon, radiusKm,
            new NearbyData.Capabilities(false, false), records, forts);
    }

    static NearbyData.ProviderRecord pokemon(LiveFeedData.Entry e, long fetchedMs) {
        if (e.dexId < 1 || e.dexId > NearbyData.MAX_SPECIES) return null;
        LiveFeedData.Attrs a = e.attrs == null ? LiveFeedData.Attrs.UNKNOWN : e.attrs;
        NearbyData.Details details = null;
        if (e.hasStats) {
            NearbyData.Ivs ivs = a.hasIvComponents() ? NearbyData.Ivs.of(a.atkIv, a.defIv, a.staIv) : null;
            Integer level = e.level >= 1 && e.level == Math.rint(e.level) ? (int) e.level : null;
            details = new NearbyData.Details(NearbyData.Source.PROVIDER, e.cp > 0 ? e.cp : null, level, ivs, null,
                ivs == null && e.iv >= 0 ? e.iv : null);
            if (details.empty()) details = null;
        }
        Integer gender = a.gender >= 1 && a.gender <= 3 ? a.gender : null;
        return new NearbyData.ProviderRecord(NAME, e.id, null, e.dexId, null, null, gender, e.lat, e.lon,
            NearbyData.Accuracy.EXACT, Math.max(0, e.expiresAt), fetchedMs, details);
    }

    static NearbyItem.Fort place(LiveFeedData.Entry e) {
        String name = e.name == null ? "" : e.name.length() > 80 ? e.name.substring(0, 80) : e.name;
        switch (e.kind) {
            case STOP: {
                NearbyItem.Fort f = new NearbyItem.Fort(NearbyItem.Fort.Type.STOP, e.lat, e.lon, NAME);
                f.id = e.id == null ? "" : e.id; f.name = name;
                f.kecleonUntil = e.kecleonUntil;
                return f;
            }
            case GYM: {
                NearbyItem.Fort f = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, e.lat, e.lon, NAME);
                f.id = e.id == null ? "" : e.id; f.name = name;
                f.team = e.team >= 1 && e.team <= 3 ? NearbyItem.teamName(e.team) : "";
                return f;
            }
            case RAID: {
                if (e.expiresAt <= 0) return null;
                NearbyItem.Fort f = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, e.lat, e.lon, NAME);
                f.id = e.id == null ? "" : e.id;
                f.team = e.team >= 1 && e.team <= 3 ? NearbyItem.teamName(e.team) : "";
                int level = (int) Math.round(e.level);
                f.raidTier = level >= 1 && level <= 20 ? Integer.toString(level) : "";
                f.raidStart = Math.max(0, e.raidHatchAt); f.raidEnd = e.expiresAt;
                f.raidBoss = e.raidBossLive && e.dexId >= 1 && e.dexId <= NearbyData.MAX_SPECIES ? e.dexId : 0;
                f.raidEggFlag = f.raidBoss == 0;
                return f;
            }
            case STATION: {
                NearbyItem.Fort f = new NearbyItem.Fort(NearbyItem.Fort.Type.STATION, e.lat, e.lon, NAME);
                f.id = e.id == null ? "" : e.id; f.name = name;
                f.battleLevel = Math.max(0, (int) Math.round(e.level));
                f.stationBoss = e.dexId >= 1 && e.dexId <= NearbyData.MAX_SPECIES ? e.dexId : 0;
                f.stationEnd = Math.max(0, e.expiresAt);
                return f;
            }
            default: return null;
        }
    }
}
