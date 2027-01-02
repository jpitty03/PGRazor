package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;

/**
 * Combines the game's own nearby data with every enabled feed into one list. Pure, so it is tested on the JVM.
 *
 * <p>Pokémon the game has loaded stay the base rows; each is enriched by the first feed, in priority order,
 * whose record pairs with it under {@link NearbyMerger}'s rules. A feed record within the match radius of a
 * loaded Pokémon of the same species is never listed again on its own (it is that Pokémon, or too close to
 * tell). Other feed records become "reported" rows; the same species within the match radius across feeds
 * is listed once, preferring a record with a whole IV triplet.
 *
 * <p>Places: the game's gyms and stops come first. Within {@link #FORT_MATCH_METERS}, a feed's place
 * prefers a matching ID, then the nearest place of the same type; it can fill a missing name, team or defender count, but a place the
 * game has loaded keeps the game's raid and invasion state. Feed places the game has not loaded are added,
 * merged across feeds the same way.
 */
final class NearbyCombiner {
    private NearbyCombiner() {}

    static final double FORT_MATCH_METERS = 20;
    /** Two reports of one raid end within this much of each other. */
    static final long SAME_RAID_MS = 3 * 60_000L;

    /** Loaded Pokémon, each enriched by the first feed that pairs with it; a conflict shows only when no feed pairs. */
    static List<NearbyData.Row> enrich(NearbyData.NativeSnapshot shown, List<NearbyData.ProviderSnapshot> feeds, long now) {
        List<NearbyData.Row> plain = NearbyMerger.merge(shown, null, now);
        List<List<NearbyData.Row>> perFeed = new ArrayList<>();
        for (NearbyData.ProviderSnapshot feed : feeds) perFeed.add(NearbyMerger.merge(shown, feed, now));
        List<NearbyData.Row> out = new ArrayList<>(plain.size());
        for (int i = 0; i < plain.size(); i++) {
            NearbyData.Row chosen = null, conflict = null;
            for (List<NearbyData.Row> rows : perFeed) {
                NearbyData.Row r = rows.get(i);  // merge keeps the native order, and every call drops the same expired rows
                if (r.usesProvider()) { chosen = r; break; }
                if (conflict == null && r.match == NearbyData.Match.CONFLICT) conflict = r;
            }
            out.add(chosen != null ? chosen : conflict != null ? conflict : plain.get(i));
        }
        return out;
    }

    /** Feed Pokémon the game has not loaded, one row per spawn across feeds. */
    static List<NearbyItem> reported(List<NearbyData.NativeRow> loaded, List<NearbyData.ProviderSnapshot> feeds, long now) {
        List<NearbyData.ProviderRecord> kept = new ArrayList<>();
        List<List<String>> sources = new ArrayList<>();
        for (NearbyData.ProviderSnapshot feed : feeds) {
            for (NearbyData.ProviderRecord r : feed.records) {
                if (r == null || !r.wellFormed() || r.expired(now) || r.accuracy != NearbyData.Accuracy.EXACT) continue;
                if (nearLoaded(r, loaded)) continue;
                int j = sameSpawn(kept, r);
                if (j < 0) { kept.add(r); List<String> s = new ArrayList<>(); s.add(feed.providerName); sources.add(s); continue; }
                if (!sources.get(j).contains(feed.providerName)) sources.get(j).add(feed.providerName);
                NearbyData.ProviderRecord have = kept.get(j);
                if ((have.details == null || have.details.ivs == null) && r.details != null && r.details.ivs != null) kept.set(j, r);
            }
        }
        List<NearbyItem> out = new ArrayList<>(kept.size());
        for (int i = 0; i < kept.size(); i++) out.add(NearbyItem.reported(kept.get(i), sources.get(i)));
        return out;
    }

    private static boolean nearLoaded(NearbyData.ProviderRecord r, List<NearbyData.NativeRow> loaded) {
        for (NearbyData.NativeRow n : loaded) {
            if (r.encounterId != null && n.encounterId != null) {
                if (r.encounterId.equals(n.encounterId)) return true;
                continue;
            }
            if (n.speciesId == r.speciesId && NearbyData.distanceMeters(n.lat, n.lon, r.lat, r.lon) <= NearbyMerger.MATCH_METERS) return true;
        }
        return false;
    }

    private static int sameSpawn(List<NearbyData.ProviderRecord> kept, NearbyData.ProviderRecord r) {
        for (int j = 0; j < kept.size(); j++) {
            NearbyData.ProviderRecord k = kept.get(j);
            if (k.encounterId != null && r.encounterId != null) {
                if (k.encounterId.equals(r.encounterId)) return j;
                continue;
            }
            if (k.speciesId != r.speciesId) continue;
            if (k.gender != null && r.gender != null && !k.gender.equals(r.gender)) continue;
            if (NearbyData.distanceMeters(k.lat, k.lon, r.lat, r.lon) <= NearbyMerger.MATCH_METERS) return j;
        }
        return -1;
    }

    /** The game's places plus every feed's, merged by type and position. Inputs are never modified. */
    static List<NearbyItem.Fort> places(List<NearbyItem.Fort> game, List<NearbyData.ProviderSnapshot> feeds, long now) {
        List<NearbyItem.Fort> out = new ArrayList<>();
        if (game != null) for (NearbyItem.Fort f : game) {
            if (f == null) continue;
            if (f.type == NearbyItem.Fort.Type.STATION && f.stationEnded(now)) continue;
            out.add(f.copy());
        }
        for (NearbyData.ProviderSnapshot feed : feeds) {
            for (NearbyItem.Fort f : feed.forts) {
                if (f == null || !NearbyData.validPosition(f.lat, f.lon)) continue;
                if (f.type == NearbyItem.Fort.Type.STATION && f.stationEnded(now)) continue;
                if (f.type == NearbyItem.Fort.Type.GYM && f.raidEnd > 0 && !f.raidActive(now) && f.name.isEmpty()) continue;  // a finished raid and nothing else
                NearbyItem.Fort target = nearest(out, f);
                if (target == null) out.add(f.copy());
                else merge(target, f, now);
            }
        }
        return out;
    }

    private static NearbyItem.Fort nearest(List<NearbyItem.Fort> list, NearbyItem.Fort f) {
        NearbyItem.Fort best = null;
        double bestMeters = FORT_MATCH_METERS;
        boolean matchedId = false;
        for (NearbyItem.Fort o : list) {
            if (o.type != f.type) continue;
            double m = NearbyData.distanceMeters(o.lat, o.lon, f.lat, f.lon);
            if (!(m <= FORT_MATCH_METERS)) continue;
            boolean sameId = f.id != null && !f.id.isEmpty() && f.id.equals(o.id);
            if (matchedId && !sameId) continue;
            if (sameId != matchedId || m <= bestMeters) {
                best = o; bestMeters = m; matchedId = sameId;
            }
        }
        return best;
    }

    static void merge(NearbyItem.Fort into, NearbyItem.Fort from, long now) {
        for (String s : from.sources) if (!into.sources.contains(s)) into.sources.add(s);
        if (into.name.isEmpty()) into.name = from.name;
        if (into.team.isEmpty()) into.team = from.team;
        if (into.slots < 0) into.slots = from.slots;
        boolean game = into.sources.indexOf(NearbyItem.GAME) == 0;
        if (!game) {
            if (!into.raidActive(now) && from.raidActive(now)) {
                into.raidTier = from.raidTier; into.raidEggFlag = from.raidEggFlag; into.raidBoss = from.raidBoss;
                into.raidStart = from.raidStart; into.raidEnd = from.raidEnd;
            } else if (into.raidActive(now) && from.raidActive(now) && into.raidBoss <= 0 && from.raidBoss > 0
                       && Math.abs(into.raidEnd - from.raidEnd) <= SAME_RAID_MS) {
                into.raidBoss = from.raidBoss;  // one feed saw the hatched boss
            }
            if (into.rocket(now) == null && from.rocket(now) != null) { into.incident = from.incident; into.incidentEnd = from.incidentEnd; into.rocketType = from.rocketType; into.rocketKey = from.rocketKey; }
        }
        if (into.type == NearbyItem.Fort.Type.STATION && into.battleLevel <= 0) {
            into.battleLevel = from.battleLevel; into.stationBoss = from.stationBoss; into.stationEnd = from.stationEnd;
        }
    }
}
