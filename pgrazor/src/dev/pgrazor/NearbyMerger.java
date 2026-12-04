package dev.pgrazor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure Nearby enrichment: matches provider records to the native rows and fills only absent detail groups.
 * No network, no Android. The displayed set always starts from the native rows; a provider record with no
 * native row is never shown here (it belongs in the feed browsers).
 *
 * <p>Rules, in order: drop expired, malformed or incompatible provider records; match an exact encounter ID
 * only when the provider declares game-namespace IDs; otherwise match a same-species record within
 * {@link #MATCH_METERS} only when the pairing is one-to-one in both directions and both positions are
 * exact; differing trusted IDs never match; form/costume/gender conflicts or ambiguity leave details unknown;
 * this account's own encounter details always win; a provider never sets shiny.
 */
final class NearbyMerger {
    private NearbyMerger() {}

    /** Mirrors the comparison observed in another client; not a guarantee that two sightings are the same spawn. */
    static final double MATCH_METERS = 12.0;

    static List<NearbyData.Row> merge(NearbyData.NativeSnapshot snapshot, NearbyData.ProviderSnapshot provider, long nowUnixMs) {
        List<NearbyData.Row> out = new ArrayList<>();
        if (snapshot == null) return out;
        List<NearbyData.NativeRow> natives = new ArrayList<>();
        for (NearbyData.NativeRow row : snapshot.rows) if (row != null && !row.expired(nowUnixMs)) natives.add(row);
        List<NearbyData.ProviderRecord> records = new ArrayList<>();
        boolean trustedIds = false, verified = false;
        if (provider != null) {
            trustedIds = provider.capabilities.gameEncounterIds;
            verified = provider.capabilities.accountCompatibleStats;
            for (NearbyData.ProviderRecord r : provider.records)
                if (r != null && r.wellFormed() && !r.expired(nowUnixMs) && r.details != null && !r.details.empty()) records.add(r);
        }
        int n = natives.size(), m = records.size();
        NearbyData.ProviderRecord[] chosen = new NearbyData.ProviderRecord[n];
        NearbyData.Match[] match = new NearbyData.Match[n];
        boolean[] usedRecord = new boolean[m];

        // 1. Exact, trusted encounter IDs. Duplicate provider rows for one ID must agree, or the row is a conflict.
        if (trustedIds) {
            Map<String, List<Integer>> byId = new HashMap<>();
            for (int j = 0; j < m; j++) {
                String id = records.get(j).encounterId;
                if (id != null) byId.computeIfAbsent(id, k -> new ArrayList<>()).add(j);
            }
            for (int i = 0; i < n; i++) {
                NearbyData.NativeRow row = natives.get(i);
                List<Integer> hits = row.encounterId == null ? null : byId.get(row.encounterId);
                if (hits == null) continue;
                for (int j : hits) usedRecord[j] = true;  // an ID-matched record is never position-matched elsewhere
                NearbyData.ProviderRecord first = records.get(hits.get(0));
                boolean agree = compatible(row, first);
                for (int k = 1; k < hits.size() && agree; k++) agree = sameDetails(first, records.get(hits.get(k))) && compatible(row, records.get(hits.get(k)));
                if (agree) { chosen[i] = first; match[i] = NearbyData.Match.EXACT_ID; }
                else match[i] = NearbyData.Match.CONFLICT;
            }
        }

        // 2. Unique, bidirectional, same-species position matches for the rest.
        List<List<Integer>> nativeCandidates = new ArrayList<>(n);
        int[] recordCandidateCount = new int[m];
        for (int i = 0; i < n; i++) {
            List<Integer> candidates = new ArrayList<>();
            nativeCandidates.add(candidates);
            NearbyData.NativeRow row = natives.get(i);
            if (match[i] != null || row.accuracy != NearbyData.Accuracy.EXACT) continue;
            for (int j = 0; j < m; j++) {
                NearbyData.ProviderRecord r = records.get(j);
                if (usedRecord[j] || r.accuracy != NearbyData.Accuracy.EXACT || r.speciesId != row.speciesId) continue;
                // Both sides carry trusted IDs and they differ: never the same Pokémon, whatever the position says.
                if (trustedIds && r.encounterId != null && row.encounterId != null && !r.encounterId.equals(row.encounterId)) continue;
                if (NearbyData.distanceMeters(row.lat, row.lon, r.lat, r.lon) > MATCH_METERS) continue;
                candidates.add(j);
                recordCandidateCount[j]++;
            }
        }
        for (int i = 0; i < n; i++) {
            if (match[i] != null) continue;
            List<Integer> candidates = nativeCandidates.get(i);
            if (candidates.isEmpty()) { match[i] = NearbyData.Match.NONE; continue; }
            if (candidates.size() > 1 || recordCandidateCount[candidates.get(0)] > 1) { match[i] = NearbyData.Match.CONFLICT; continue; }
            NearbyData.ProviderRecord r = records.get(candidates.get(0));
            if (!compatible(natives.get(i), r)) { match[i] = NearbyData.Match.CONFLICT; continue; }
            chosen[i] = r; match[i] = NearbyData.Match.UNIQUE_POSITION;
        }
        for (int i = 0; i < n; i++) out.add(new NearbyData.Row(natives.get(i), match[i], chosen[i], chosen[i] != null && verified));
        return out;
    }

    /** Same species, and no known form or costume difference. */
    static boolean compatible(NearbyData.NativeRow row, NearbyData.ProviderRecord r) {
        if (row.speciesId != r.speciesId) return false;
        if (row.form != null && r.form != null && !row.form.equals(r.form)) return false;
        // Gender 0 is the game's "unset": only two known, different genders rule a pairing out.
        if (row.gender != null && row.gender >= 1 && row.gender <= 3 && r.gender != null && !row.gender.equals(r.gender)) return false;
        return row.costume == null || r.costume == null || row.costume.equals(r.costume);
    }

    private static boolean sameDetails(NearbyData.ProviderRecord a, NearbyData.ProviderRecord b) {
        NearbyData.Details x = a.details, y = b.details;
        if (a.speciesId != b.speciesId) return false;
        if (x.cp != null && y.cp != null && !x.cp.equals(y.cp)) return false;
        if (x.level != null && y.level != null && !x.level.equals(y.level)) return false;
        return x.ivs == null || y.ivs == null || x.ivs.same(y.ivs);
    }
}
