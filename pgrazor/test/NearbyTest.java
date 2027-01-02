package dev.pgrazor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Nearby model, merger, fixture provider and controller rules, with a fake clock and synthetic data only. */
public final class NearbyTest {
    private static int checks;
    private static void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }

    static final class FakeClock implements NearbyController.Clock {
        long mono = 1_000_000, unix = 1_800_000_000_000L;
        public long monotonicMs() { return mono; }
        public long unixMs() { return unix; }
        void advance(long ms) { mono += ms; unix += ms; }
    }

    static final long NOW = 1_800_000_000_000L;
    static final double LAT = 37.7749, LON = -122.4194;

    static NearbyData.NativeRow nat(String id, int species, double lat, double lon, NearbyData.Details own) {
        return new NearbyData.NativeRow(id, species, null, null, null, lat, lon, NearbyData.Accuracy.EXACT, 0, 0, own);
    }
    static NearbyData.ProviderRecord rec(String id, int species, double lat, double lon, int cp, NearbyData.Ivs ivs) {
        return new NearbyData.ProviderRecord("P", "row", id, species, null, null, lat, lon, NearbyData.Accuracy.EXACT, 0, 0,
            new NearbyData.Details(NearbyData.Source.PROVIDER, cp, 20, ivs, Boolean.TRUE, null));
    }
    static NearbyData.NativeSnapshot snap(NearbyData.NativeRow... rows) {
        return new NearbyData.NativeSnapshot(1, 1, 0, rows.length == 0 ? NearbyData.Status.EMPTY : NearbyData.Status.READY, true, "", Arrays.asList(rows));
    }
    static NearbyData.ProviderSnapshot feed(boolean trustedIds, NearbyData.ProviderRecord... records) {
        return new NearbyData.ProviderSnapshot("P", 1, 0, LAT, LON, 2, new NearbyData.Capabilities(trustedIds, false), Arrays.asList(records));
    }
    /** Lets time pass the way the dialog does: a touch every second. */
    static void pass(FakeClock clock, NearbyController c, long ms) {
        for (long done = 0; done < ms; done += 1000) { clock.advance(Math.min(1000, ms - done)); c.touch(); }
    }
    static double[] at(double north, double east) { return NearbyFixtureProvider.offset(LAT, LON, north, east); }

    public static void main(String[] args) throws Exception {
        ids();
        parsing();
        merging();
        fixtures();
        sharedEncounters();
        combined();
        controller();
        System.out.println("NearbyTest: " + checks + " checks passed");
    }

    static void sharedEncounters() throws Exception {
        JSONObject request = new JSONObject(SharedEncounters.request(Collections.singletonList(415), 0, LAT, LON, 2));
        check(request.getInt("min_iv") == 0 && request.getJSONArray("species").getInt(0) == 415, "Any IV Combee");
        JSONArray box = request.getJSONArray("bbox");
        check(box.getDouble(0) < LON && box.getDouble(1) < LAT && box.getDouble(2) > LON && box.getDouble(3) > LAT,
            "Nearby requests an area around the player");
        check(!new JSONObject(SharedEncounters.request(Collections.emptyList(), 90, LAT, LON, 0)).has("bbox"),
            "An unlimited Sniper search stays worldwide");
        JSONArray rows = new JSONArray();
        rows.put(new JSONArray(Arrays.asList("1", 415, 0, LAT, LON, NOW / 1000, 0, 0, 0)));
        rows.put(new JSONArray(Arrays.asList("18446744073709551615", 415, 0, LAT, LON, NOW / 1000 - 1200, 10, 4, 7, NOW + 60000)));
        rows.put(new JSONArray(Arrays.asList("3", 415, 0, LAT, LON, NOW / 1000, 12, 10, 1, NOW - 1)));
        rows.put(new JSONArray(Arrays.asList("4", 415, 0, LAT, LON, NOW / 1000 - 960, 12, 10, 1)));
        rows.put(new JSONArray(Arrays.asList("5", 415, 0, LAT + 1, LON, NOW / 1000, 15, 15, 15)));
        rows.put(new JSONArray(Arrays.asList("6", 415, 0, LAT, LON, NOW / 1000, -1, 10, 1)));
        String reply = new JSONObject().put("v", 1).put("rows", rows).toString();
        List<SharedEncounters.Sighting> sightings = SharedEncounters.parse(reply, NOW);
        check(sightings.size() == 3 && sightings.get(0).ivs.percent() == 0 && sightings.get(1).reported,
            "Sniper keeps non-hundos and older active spawns, skips expired and invalid sightings");
        NearbyData.ProviderSnapshot shared = SharedEncounters.nearby(reply, NOW, 7, 43, LAT, LON, 2);
        check(shared.records.size() == 2 && shared.records.get(0).details.shiny == null, "Only local, account-neutral reports");
        List<NearbyData.ProviderSnapshot> feeds = Collections.singletonList(shared);
        check(NearbyCombiner.reported(Collections.emptyList(), feeds, NOW).size() == 2, "Two Combee together keep distinct IDs");
        NearbyData.NativeRow loaded = nat("1", 415, LAT, LON, null);
        check(NearbyCombiner.reported(Collections.singletonList(loaded), feeds, NOW).size() == 1, "Only the loaded Combee is deduplicated");
        check(NearbyCombiner.enrich(snap(loaded), feeds, NOW).get(0).match == NearbyData.Match.EXACT_ID, "Match by encounter ID in a nest");
    }

    static void ids() {
        check("18446744073709551615".equals(NearbyData.normalizeEncounterId("18446744073709551615")), "Max unsigned ID kept exactly");
        check(NearbyData.normalizeEncounterId("18446744073709551616") == null, "Above 2^64-1 is rejected, not wrapped");
        check("9007199254740993".equals(NearbyData.normalizeEncounterId("9007199254740993")), "ID above 2^53 is not rounded");
        check("42".equals(NearbyData.normalizeEncounterId("00042")), "Leading zeros of a decimal ID normalize");
        for (String bad : new String[]{null, "", "-1", "+5", "1e5", "12a", "0", "000"}) check(NearbyData.normalizeEncounterId(bad) == null, "Rejects " + bad);
        check(NearbyData.Ivs.of(0, 0, 0) != null && NearbyData.Ivs.of(0, 0, 0).percent() == 0, "Zero IVs are a real 0%");
        check(NearbyData.Ivs.of(15, 15, 15).percent() == 100, "15/15/15 is 100%");
        check(NearbyData.Ivs.of(16, 0, 0) == null && NearbyData.Ivs.of(-1, 0, 0) == null, "Out-of-range IV rejected");
        check(Math.abs(NearbyData.distanceMeters(0, 179.9999, 0, -179.9999) - 22.2) < 0.5, "Distance wraps across the date line");
        check(NearbyData.validPosition(90, 180) && NearbyData.validPosition(-90, -180) && !NearbyData.validPosition(90.0001, 0)
            && !NearbyData.validPosition(Double.NaN, 0), "Coordinate boundaries");
    }

    static void parsing() throws Exception {
        JSONArray rows = new JSONArray()
            .put(new JSONObject().put("id", "18446744073709551615").put("species", 25).put("lat", LAT).put("lon", LON).put("form", 0).put("expires", NOW + 60000))
            .put(new JSONObject().put("id", "12345678901234567").put("species", 1).put("lat", LAT).put("lon", LON).put("cp", 10).put("iv", new JSONArray("[0,0,0]")).put("shiny", false))
            .put(new JSONObject().put("id", "7").put("species", 4).put("lat", 0.0).put("lon", 0.0))
            .put(new JSONObject().put("id", "8").put("species", 4).put("lat", 91).put("lon", 0))
            .put(new JSONObject().put("id", "9").put("species", 4).put("lat", 1).put("lon", 1).put("iv", new JSONArray("[1,2]")));
        String json = new JSONObject().put("session", 5).put("seq", 3).put("status", "ready").put("complete", true).put("rows", rows).toString();
        NearbyData.NativeSnapshot s = NearbyData.NativeSnapshot.parse(json, 77);
        check(s.rows.size() == 3, "Two malformed rows dropped (bad latitude, partial IV triplet): " + s.rows.size());
        check(!s.complete, "Dropping a row marks the snapshot incomplete");
        check("18446744073709551615".equals(s.rows.get(0).encounterId) && s.rows.get(0).own == null && s.rows.get(0).form == 0
            && s.rows.get(0).expiresAtUnixMs == NOW + 60000, "Map-only row keeps form 0 and has no details");
        NearbyData.Details own = s.rows.get(1).own;
        check(own != null && own.ivs != null && own.ivs.percent() == 0 && own.cp == 10 && Boolean.FALSE.equals(own.shiny), "True 0 IVs kept from own encounter");
        check(s.rows.get(2).lat == 0 && s.rows.get(2).lon == 0, "(0,0) is a valid position, not a missing-value sentinel");
        NearbyData.NativeSnapshot empty = NearbyData.NativeSnapshot.parse("{\"session\":5,\"seq\":4,\"status\":\"empty\",\"complete\":true}", 1);
        check(empty.status == NearbyData.Status.EMPTY && empty.rows.isEmpty() && empty.complete, "Valid empty snapshot");
        NearbyData.NativeSnapshot down = NearbyData.NativeSnapshot.parse("{\"session\":5,\"seq\":5,\"status\":\"unavailable\",\"message\":\"Map not loaded\"}", 1);
        check(down.status == NearbyData.Status.UNAVAILABLE && !down.complete && "Map not loaded".equals(down.message), "Unavailable is not empty");
        for (String bad : new String[]{"{}", "{\"session\":0,\"seq\":1,\"status\":\"empty\"}", "{\"session\":1,\"seq\":1,\"status\":\"maybe\"}",
                "{\"session\":1,\"seq\":1,\"status\":\"empty\",\"rows\":[{\"species\":1,\"lat\":1,\"lon\":1}]}",
                "{\"session\":1,\"seq\":1,\"status\":\"ready\",\"rows\":[]}"}) {
            boolean threw = false;
            try { NearbyData.NativeSnapshot.parse(bad, 1); } catch (Exception expected) { threw = true; }
            check(threw, "Malformed envelope rejected: " + bad);
        }
    }

    static void merging() {
        NearbyData.Ivs hundo = NearbyData.Ivs.of(15, 15, 15), low = NearbyData.Ivs.of(1, 2, 3);
        double[] p = at(0, 0), near = at(5, 0), far = at(20, 0);

        // Position-only unique match fills absent groups and never sets shiny.
        List<NearbyData.Row> rows = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(false, rec(null, 25, near[0], near[1], 500, hundo)), NOW);
        NearbyData.Row r = rows.get(0);
        check(r.match == NearbyData.Match.UNIQUE_POSITION && r.cp == 500 && r.cpSource == NearbyData.Source.PROVIDER && r.ivs.same(hundo), "Unique position match");
        check(r.shiny == null && r.usesProvider() && !r.providerVerified, "Provider never sets shiny; unverified stats");

        // Too far, or a different species: no match.
        check(NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(false, rec(null, 25, far[0], far[1], 500, hundo)), NOW).get(0).match == NearbyData.Match.NONE, "Beyond 12 m");
        check(NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(false, rec(null, 26, near[0], near[1], 500, hundo)), NOW).get(0).match == NearbyData.Match.NONE, "Other species");

        // Ambiguity, one native row with two candidates.
        double[] near2 = at(-5, 0);
        r = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(false, rec(null, 25, near[0], near[1], 500, hundo), rec(null, 25, near2[0], near2[1], 600, low)), NOW).get(0);
        check(r.match == NearbyData.Match.CONFLICT && r.cp == null && r.ivs == null, "Two candidates leave details unknown");
        // Ambiguity the other way: one record near two native rows.
        rows = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null), nat("101", 25, near2[0], near2[1], null)), feed(false, rec(null, 25, near[0], near[1], 500, hundo)), NOW);
        check(rows.get(0).match == NearbyData.Match.CONFLICT && rows.get(1).match == NearbyData.Match.CONFLICT && rows.get(0).ivs == null, "One record, two native rows: ambiguous");

        // Exact trusted ID wins even if positions are far apart; differing trusted IDs never match.
        r = NearbyMerger.merge(snap(nat("18446744073709551615", 25, p[0], p[1], null)), feed(true, rec("18446744073709551615", 25, far[0], far[1], 700, hundo)), NOW).get(0);
        check(r.match == NearbyData.Match.EXACT_ID && r.cp == 700, "Exact ID match above 2^53");
        r = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(true, rec("200", 25, near[0], near[1], 700, hundo)), NOW).get(0);
        check(r.match == NearbyData.Match.NONE && r.cp == null, "Conflicting trusted IDs never match by position");
        // Untrusted provider IDs (database row IDs) are ignored for exact matching.
        r = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(false, rec("100", 25, far[0], far[1], 700, hundo)), NOW).get(0);
        check(r.match == NearbyData.Match.NONE, "Untrusted ID is not an exact match");
        // Duplicate provider rows for one ID: agreeing rows match, contradicting rows are a conflict.
        r = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(true, rec("100", 25, near[0], near[1], 700, hundo), rec("100", 25, near[0], near[1], 700, hundo)), NOW).get(0);
        check(r.match == NearbyData.Match.EXACT_ID, "Agreeing duplicates");
        r = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(true, rec("100", 25, near[0], near[1], 700, hundo), rec("100", 25, near[0], near[1], 300, low)), NOW).get(0);
        check(r.match == NearbyData.Match.CONFLICT && r.cp == null, "Contradicting duplicates");

        // Form conflict on an exact ID: details unknown.
        NearbyData.NativeRow alolan = new NearbyData.NativeRow("100", 19, 46, null, null, p[0], p[1], NearbyData.Accuracy.EXACT, 0, 0, null);
        NearbyData.ProviderRecord normal = new NearbyData.ProviderRecord("P", "x", "100", 19, 45, null, p[0], p[1], NearbyData.Accuracy.EXACT, 0, 0,
            new NearbyData.Details(NearbyData.Source.PROVIDER, 100, null, hundo, null, null));
        check(NearbyMerger.merge(snap(alolan), feed(true, normal), NOW).get(0).match == NearbyData.Match.CONFLICT, "Form conflict");

        // Own encounter details win over contradicting feed values, group by group; IV triplets are never mixed.
        NearbyData.Details mine = new NearbyData.Details(NearbyData.Source.OWN_ENCOUNTER, 321, null, NearbyData.Ivs.of(0, 0, 0), false, null);
        r = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], mine)), feed(false, rec(null, 25, near[0], near[1], 999, hundo)), NOW).get(0);
        check(r.cp == 321 && r.cpSource == NearbyData.Source.OWN_ENCOUNTER && r.ivs.percent() == 0 && r.ivSource == NearbyData.Source.OWN_ENCOUNTER, "Own stats override feed");
        check(r.level == 20 && r.levelSource == NearbyData.Source.PROVIDER && Boolean.FALSE.equals(r.shiny), "Absent level filled from feed; own shiny kept");

        // Expired provider records and expired native rows drop out; a percent alone is not a triplet.
        NearbyData.ProviderRecord expired = new NearbyData.ProviderRecord("P", "x", null, 25, null, null, near[0], near[1], NearbyData.Accuracy.EXACT, NOW - 1, 0,
            new NearbyData.Details(NearbyData.Source.PROVIDER, 500, null, hundo, null, null));
        check(NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(false, expired), NOW).get(0).match == NearbyData.Match.NONE, "Expired record ignored");
        NearbyData.NativeRow gone = new NearbyData.NativeRow("100", 25, null, null, null, p[0], p[1], NearbyData.Accuracy.EXACT, 0, NOW, null);
        check(NearbyMerger.merge(snap(gone), null, NOW).isEmpty(), "Expired native row hidden");
        NearbyData.ProviderRecord percentOnly = new NearbyData.ProviderRecord("P", "x", null, 25, null, null, near[0], near[1], NearbyData.Accuracy.EXACT, 0, 0,
            new NearbyData.Details(NearbyData.Source.PROVIDER, null, null, null, null, 91.1));
        r = NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(false, percentOnly), NOW).get(0);
        check(r.ivs == null && r.reportedPercent == 91.1, "Percent kept apart from the triplet");

        // Cell-approximate positions are never matched by position.
        NearbyData.ProviderRecord cell = new NearbyData.ProviderRecord("P", "x", null, 25, null, null, near[0], near[1], NearbyData.Accuracy.CELL_APPROXIMATE, 0, 0,
            new NearbyData.Details(NearbyData.Source.PROVIDER, 500, null, hundo, null, null));
        check(NearbyMerger.merge(snap(nat("100", 25, p[0], p[1], null)), feed(false, cell), NOW).get(0).match == NearbyData.Match.NONE, "Cell centre not matched");

        // Matching across the date line.
        NearbyData.NativeRow east = new NearbyData.NativeRow("1", 25, null, null, null, 0, 179.99997, NearbyData.Accuracy.EXACT, 0, 0, null);
        NearbyData.ProviderRecord west = new NearbyData.ProviderRecord("P", "x", null, 25, null, null, 0, -179.99997, NearbyData.Accuracy.EXACT, 0, 0,
            new NearbyData.Details(NearbyData.Source.PROVIDER, 500, null, hundo, null, null));
        check(NearbyMerger.merge(snap(east), feed(false, west), NOW).get(0).match == NearbyData.Match.UNIQUE_POSITION, "Date-line neighbours match");
        // A provider-only record never adds a row.
        check(NearbyMerger.merge(snap(), feed(false, rec(null, 25, near[0], near[1], 500, hundo)), NOW).isEmpty(), "Feed-only records are not shown");
    }

    static void fixtures() {
        double[] p = at(0, 0);
        NearbyFixtureProvider fx = new NearbyFixtureProvider(true, null);
        check(!fx.networked(), "Fixtures are offline");
        List<NearbyData.NativeRow> natives = Arrays.asList(nat("9007199254740993", 25, p[0], p[1], null),
            nat("5", 26, p[0] + 0.01, p[1], new NearbyData.Details(NearbyData.Source.OWN_ENCOUNTER, 50, null, null, null, null)));
        NearbyData.ProviderSnapshot a = fx.fetch(3, LAT, LON, 2, natives, NOW, 10), b = fx.fetch(3, LAT, LON, 2, natives, NOW, 10);
        check(a.records.size() == 1 && a.generation == 3, "Echo skips rows that have own details");
        check(a.records.get(0).details.ivs.same(b.records.get(0).details.ivs) && a.records.get(0).lat == b.records.get(0).lat, "Deterministic");
        List<NearbyData.Row> rows = NearbyMerger.merge(new NearbyData.NativeSnapshot(1, 1, 0, NearbyData.Status.READY, true, "", natives), a, NOW);
        check(rows.get(0).match == NearbyData.Match.UNIQUE_POSITION && rows.get(0).ivSource == NearbyData.Source.PROVIDER, "Fixture stats enrich the unknown row");
        check(rows.get(1).match == NearbyData.Match.NONE && rows.get(1).cpSource == NearbyData.Source.OWN_ENCOUNTER, "Own row untouched");
        NearbyFixtureProvider fixed = new NearbyFixtureProvider(false, Arrays.asList(new NearbyFixtureProvider.Fixture(25, null, 0, 0, 60000, null,
            new NearbyData.Details(NearbyData.Source.PROVIDER, 10, null, null, null, null))));
        check(fixed.fetch(1, LAT, LON, 2, null, NOW, 0).records.get(0).expiresAtUnixMs == NOW + 60000, "Fixture lifetime relative to request");
    }

    /** The shape of a captured Alpha /api/v1/nearby response (2026-12-02), minimized; values are made up. */

    static NearbyData.ProviderRecord feedRec(String feed, int species, double[] at, Integer gender, NearbyData.Ivs ivs) {
        return new NearbyData.ProviderRecord(feed, "r", null, species, null, null, gender, at[0], at[1], NearbyData.Accuracy.EXACT, 0, 0,
            new NearbyData.Details(NearbyData.Source.PROVIDER, 500, 20, ivs, null, null));
    }
    static NearbyData.ProviderSnapshot feedSnap(String name, List<NearbyData.ProviderRecord> records, List<NearbyItem.Fort> forts) {
        return new NearbyData.ProviderSnapshot(name, 1, 0, LAT, LON, 2, new NearbyData.Capabilities(false, false), records, forts);
    }
    static NearbyItem.Fort raidAt(String feed, double[] at, long start, long end, int boss) {
        NearbyItem.Fort f = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, at[0], at[1], feed);
        f.raidTier = "5"; f.raidStart = start; f.raidEnd = end; f.raidBoss = boss; f.raidEggFlag = boss == 0; f.name = feed + " gym";
        return f;
    }

    static void combined() throws Exception {
        long now = NOW;
        NearbyData.Ivs a = NearbyData.Ivs.of(15, 15, 15), b = NearbyData.Ivs.of(1, 2, 3);
        // Pokemon: Treecko loaded here; Alpha has it 5 m off; a Slakoth far away on both feeds (2 m apart);
        // a Wingull only on Beta; a second Treecko 8 m away on Beta (too close to the loaded one to list).
        NearbyData.NativeSnapshot loaded = snap(nat("100", 252, LAT, LON, null));
        double[] near = at(5, 0), slakA = at(300, 0), slakB = at(302, 0), wing = at(0, 400), close = at(0, 8);
        NearbyData.ProviderSnapshot alpha = feedSnap("Alpha", Arrays.asList(feedRec("Alpha", 252, near, null, a), feedRec("Alpha", 287, slakA, 1, null)), null);
        NearbyData.ProviderSnapshot beta = feedSnap("Beta", Arrays.asList(feedRec("Beta", 287, slakB, 1, b), feedRec("Beta", 278, wing, null, null),
            feedRec("Beta", 252, close, null, b)), null);
        List<NearbyData.ProviderSnapshot> feeds = Arrays.asList(alpha, beta);
        List<NearbyData.Row> rows = NearbyCombiner.enrich(loaded, feeds, now);
        check(rows.size() == 1 && rows.get(0).usesProvider() && rows.get(0).ivs.same(a) && rows.get(0).provider.providerName.equals("Alpha"), "First feed in priority enriches the loaded Pokemon");
        List<NearbyItem> reported = NearbyCombiner.reported(Arrays.asList(rows.get(0).base), feeds, now);
        check(reported.size() == 2, "Feed-only Pokemon listed once each; anything beside a loaded one of its species is not");
        NearbyItem slak = reported.get(0).dexId() == 287 ? reported.get(0) : reported.get(1);
        check(slak.feedSources.equals(Arrays.asList("Alpha", "Beta")) && slak.ivs() != null && slak.ivs().same(b), "Same spawn across feeds merged, keeping the IV triplet");
        check(!slak.inGame() && slak.row == null, "Reported Pokemon are not on the game map");
        NearbyData.ProviderRecord female = feedRec("Beta", 287, slakB, 2, b);
        List<NearbyItem> genders = NearbyCombiner.reported(new ArrayList<>(), Arrays.asList(feedSnap("Alpha", Arrays.asList(feedRec("Alpha", 287, slakA, 1, null)), null),
            feedSnap("Beta", Arrays.asList(female), null)), now);
        check(genders.size() == 2, "Different genders are different spawns");

        double[] east = at(8, 0), offset = at(7, 0);
        NearbyItem.Fort park = new NearbyItem.Fort(NearbyItem.Fort.Type.STOP, LAT, LON, NearbyItem.GAME);
        NearbyItem.Fort sign = new NearbyItem.Fort(NearbyItem.Fort.Type.STOP, east[0], east[1], NearbyItem.GAME);
        NearbyItem.Fort report = new NearbyItem.Fort(NearbyItem.Fort.Type.STOP, offset[0], offset[1], "Alpha");
        park.id = report.id = "park"; sign.id = "sign"; report.name = "Park";
        List<NearbyItem.Fort> pair = Arrays.asList(park, sign);
        List<NearbyData.ProviderSnapshot> reports = Arrays.asList(feedSnap("Alpha", new ArrayList<>(), Arrays.asList(report)));
        List<NearbyItem.Fort> matched = NearbyCombiner.places(pair, reports, now);
        check(matched.size() == 2 && matched.get(0).name.equals("Park") && matched.get(1).name.isEmpty(),
            "Exact stop ID beats a closer neighbor in range");
        check(park.name.isEmpty() && sign.name.isEmpty(), "Matching does not change the game snapshot");
        report.id = "";
        matched = NearbyCombiner.places(pair, reports, now);
        check(matched.size() == 2 && matched.get(1).name.equals("Park"), "Missing ID keeps nearest matching");
        double[] distant = at(60, 0);
        NearbyItem.Fort far = new NearbyItem.Fort(NearbyItem.Fort.Type.STOP, distant[0], distant[1], NearbyItem.GAME);
        far.id = report.id = "park";
        check(NearbyCombiner.places(Arrays.asList(far), reports, now).size() == 2, "IDs cannot bypass the distance limit");

        // Places: the game's gym keeps its own (no) raid; a feed raid elsewhere is added; a second feed fills its hatched boss.
        NearbyItem.Fort gameGym = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, LAT, LON, NearbyItem.GAME); gameGym.team = "Mystic"; gameGym.slots = 2;
        double[] gymPlus = at(5, 0), other = at(0, 600), otherPlus = at(3, 600), stopAt = at(0, 50);
        NearbyItem.Fort stop = new NearbyItem.Fort(NearbyItem.Fort.Type.STOP, stopAt[0], stopAt[1], NearbyItem.GAME);
        stop.incident = 2; stop.incidentEnd = now + 60_000;
        List<NearbyItem.Fort> forts = NearbyCombiner.places(Arrays.asList(gameGym, stop), Arrays.asList(
            feedSnap("Alpha", new ArrayList<>(), Arrays.asList(raidAt("Alpha", gymPlus, now - 60_000, now + 600_000, 150), raidAt("Alpha", other, now - 60_000, now + 600_000, 0))),
            feedSnap("Beta", new ArrayList<>(), Arrays.asList(raidAt("Beta", otherPlus, now - 60_000, now + 650_000, 249)))), now);
        check(forts.size() == 3, "Same gym across sources merged");
        NearbyItem.Fort g = forts.get(0), r = forts.get(2);
        check(g.kind(now) == NearbyItem.Kind.GYM && g.name.equals("Alpha gym") && g.team.equals("Mystic") && g.sources.equals(Arrays.asList("Game", "Alpha")), "Game gym: name filled, its raid state kept");
        check(r.kind(now) == NearbyItem.Kind.RAID && !r.egg(now) && r.raidBoss == 249 && r.sources.equals(Arrays.asList("Alpha", "Beta")), "Feed raid: boss filled by the other feed");
        check(forts.get(1).kind(now) == NearbyItem.Kind.ROCKET && "Leader".equals(forts.get(1).rocket(now)), "Rocket stop");
        check(raidAt("x", other, now + 60_000, now + 600_000, 0).egg(now) && raidAt("x", other, now - 60_000, now + 600_000, 0).kind(now) == NearbyItem.Kind.RAID, "Egg until it hatches");
        NearbyItem.Fort station = new NearbyItem.Fort(NearbyItem.Fort.Type.STATION, LAT, LON, "Beta"); station.stationEnd = now - 1;
        check(NearbyCombiner.places(null, Arrays.asList(feedSnap("Beta", new ArrayList<>(), Arrays.asList(station))), now).isEmpty(), "Ended Max Battle dropped");
        check(gameGym.sources.equals(Arrays.asList("Game")) && gameGym.name.isEmpty(), "Inputs are not modified");

        // The filter.
        NearbyItem raidItem = NearbyItem.place(r, now), gymItem = NearbyItem.place(g, now), mon = NearbyItem.loaded(rows.get(0));
        NearbyItem.Fort eggGym = raidAt(NearbyItem.GAME, other, now + 60_000, now + 600_000, 0);
        eggGym.team = "Valor"; eggGym.slots = 2;
        NearbyItem eggItem = NearbyItem.place(eggGym, now);
        int show = NearbyItem.SHOW_DEFAULT;
        check(NearbyItem.shown(raidItem, show, 0, now) && !NearbyItem.shown(gymItem, show, 0, now) && NearbyItem.shown(gymItem, show | NearbyItem.SHOW_GYMS, 0, now), "Kind bits");
        check(!NearbyItem.shown(raidItem, NearbyItem.SHOW_GYMS, 0, now) && !NearbyItem.shown(raidItem, NearbyItem.SHOW_POKEMON, 0, now), "Hatched raid hidden when only Gyms is selected");
        check(NearbyItem.shown(eggItem, NearbyItem.SHOW_GYMS, 0, now) && !NearbyItem.shown(eggItem, NearbyItem.SHOW_POKEMON, 0, now), "Gym with egg still shows under Gyms");
        NearbyItem eggAsGym = NearbyItem.filter(eggItem, NearbyItem.SHOW_GYMS, 0, now);
        check(eggAsGym != null && eggAsGym.kind == NearbyItem.Kind.GYM && eggAsGym.fort.team.equals("Valor") && eggAsGym.fort.slots == 2,
            "Egg gym displays as a Gym (team + open slots) when only Gyms is selected");
        NearbyItem eggAsRaid = NearbyItem.filter(eggItem, NearbyItem.SHOW_RAIDS | NearbyItem.SHOW_GYMS, 0, now);
        check(eggAsRaid != null && eggAsRaid.kind == NearbyItem.Kind.RAID, "Egg gym stays a Raid when Raids is also selected");
        check(NearbyItem.shown(mon, show, 100, now) && !NearbyItem.shown(slak, show, 50, now) && NearbyItem.shown(slak, show, 13, now), "Minimum IV");
        NearbyItem unknownIv = NearbyItem.loaded(NearbyMerger.merge(loaded, null, now).get(0));
        check(NearbyItem.shown(unknownIv, show, 0, now) && !NearbyItem.shown(unknownIv, show, 1, now), "Unknown IV hidden once a minimum is set");
        check(!NearbyItem.shown(mon, show & ~NearbyItem.SHOW_POKEMON, 0, now), "Pokemon off");

        // The game's map snapshot.
        String game = "{\"points\":[{\"kind\":\"gym\",\"id\":\"g1\",\"lat\":" + LAT + ",\"lon\":" + LON + ",\"team\":\"Team Valor\",\"slots\":3,\"tier\":\"_5\",\"egg\":true,"
            + "\"raidStart\":" + (now + 60_000) + ",\"raidEnd\":" + (now + 2_000_000) + "},{\"kind\":\"stop\",\"lat\":1,\"lon\":2,\"incident\":3,\"rocketKey\":\"giovanni\",\"incidentEnd\":" + (now + 5000) + "},"
            + "{\"kind\":\"station\",\"id\":\"st1\",\"name\":\"Ferry Spot\",\"lat\":3,\"lon\":4,\"level\":3,\"boss\":9,\"stationEnd\":" + (now + 600_000) + "},"
            + "{\"kind\":\"gym\",\"lat\":91,\"lon\":0},{\"kind\":\"route\",\"lat\":1,\"lon\":1}]}";
        List<NearbyItem.Fort> parsed = NearbyItem.parseGame(game);
        check(parsed.size() == 3 && parsed.get(0).team.equals("Valor") && parsed.get(0).egg(now) && parsed.get(0).tierLabel().equals("Tier 5")
            && "Giovanni".equals(parsed.get(1).rocket(now)) && "giovanni".equals(parsed.get(1).rocketKey) && "giovanni".equals(parsed.get(1).copy().rocketKey)
            && parsed.get(2).kind(now) == NearbyItem.Kind.MAX_BATTLE && parsed.get(2).battleLevel == 3 && parsed.get(2).stationBoss == 9
            && parsed.get(2).name.equals("Ferry Spot") && parsed.get(2).sources.equals(Arrays.asList("Game")),
            "Game snapshot parsed including Max Battle stations; bad points skipped");
        NearbyItem.Fort endedGameStation = new NearbyItem.Fort(NearbyItem.Fort.Type.STATION, LAT, LON, NearbyItem.GAME); endedGameStation.stationEnd = now - 1;
        check(NearbyCombiner.places(Arrays.asList(endedGameStation), Collections.<NearbyData.ProviderSnapshot>emptyList(), now).isEmpty(), "Ended game Max Battle dropped");
        check(NearbyItem.parseGame("").isEmpty() && NearbyItem.parseGame("{\"error\":\"x\"}").isEmpty() && NearbyItem.parseGame("nope").isEmpty(), "Unusable game snapshots");

    }

    static String json(long session, long seq, String status, JSONArray rows) throws Exception {
        JSONObject o = new JSONObject().put("session", session).put("seq", seq).put("status", status).put("complete", true);
        if (rows != null) o.put("rows", rows);
        return o.toString();
    }
    static JSONArray one(String id, int species, double lat, double lon) throws Exception {
        return new JSONArray().put(new JSONObject().put("id", id).put("species", species).put("lat", lat).put("lon", lon));
    }

    static void controller() throws Exception {
        FakeClock clock = new FakeClock();
        NearbyController c = new NearbyController(clock);
        long closed = c.session();
        check(c.config(true).equals("Y1|" + closed + "|0"), "Closed view keeps the reader off");
        check(!c.accept(json(closed, 1, "empty", null)), "Snapshots are ignored while closed");
        c.open();
        long s = c.session();
        check(s != closed && c.config(true).equals("Y1|" + s + "|1") && c.config(false).endsWith("|0"), "Open view: on only while the game is live");
        check(c.view(LAT, LON).state == NearbyController.NativeState.WAITING, "Waiting before the first snapshot");
        check(!c.accept(json(closed, 1, "ready", one("1", 25, LAT, LON))), "Late snapshot from the previous session rejected");
        check(c.accept(json(s, 2, "ready", one("1", 25, LAT, LON))), "Current snapshot accepted");
        check(!c.accept(json(s, 2, "ready", one("2", 25, LAT, LON))) && !c.accept(json(s, 1, "empty", null)), "Out-of-order snapshots rejected");
        NearbyController.View v = c.view(LAT, LON);
        check(v.state == NearbyController.NativeState.READY && v.rows.size() == 1 && v.complete, "Ready view");

        // Unavailable keeps the last rows briefly, stale, then clears them; a valid empty snapshot clears at once.
        check(c.accept(json(s, 3, "unavailable", null)), "Unavailable accepted");
        v = c.view(LAT, LON);
        check(v.state == NearbyController.NativeState.STALE && v.rows.size() == 1, "Stale rows kept briefly");
        pass(clock, c, NearbyController.STALE_KEEP_MS + 1);
        v = c.view(LAT, LON);
        check(v.state == NearbyController.NativeState.UNAVAILABLE && v.rows.isEmpty(), "Stale rows cleared");
        check(c.accept(json(s, 4, "ready", one("1", 25, LAT, LON))) && c.accept(json(s, 5, "empty", null)), "Ready then empty");
        v = c.view(LAT, LON);
        check(v.state == NearbyController.NativeState.EMPTY && v.rows.isEmpty(), "Empty clears");

        // Fixture enrichment: accepted for this session only, removed when old.
        check(c.accept(json(s, 6, "ready", one("9007199254740993", 25, LAT, LON))), "Row for enrichment");
        NearbyFixtureProvider fx = new NearbyFixtureProvider(true, null);
        long token = c.beginFetch();
        NearbyData.ProviderSnapshot answer = fx.fetch(token, LAT, LON, 2, c.nativeRows(), clock.unixMs(), clock.monotonicMs());
        check(c.acceptProvider(answer), "Provider answer for the current session");
        v = c.view(LAT, LON);
        check(v.enriched == 1 && v.rows.get(0).usesProvider(), "Unknown stats become fixture stats");
        pass(clock, c, NearbyController.PROVIDER_FRESH_MS + 1);
        check(c.accept(json(s, 7, "ready", one("9007199254740993", 25, LAT, LON))), "Native keeps updating");
        v = c.view(LAT, LON);
        check(v.enriched == 0 && v.rows.size() == 1 && !v.rows.get(0).usesProvider(), "Stale enrichment removed, native row kept");

        // Teleport and account switch invalidate, and late answers are rejected.
        long before = c.beginFetch();
        check(!c.observe("acct-a", LAT, LON), "First look sets the anchor");
        check(!c.observe("acct-a", NearbyFixtureProvider.offset(LAT, LON, 50, 0)[0], LON), "Ordinary movement keeps the session");
        check(c.observe("acct-a", LAT + 0.01, LON), "Teleport invalidates");
        check(c.session() != before && !c.acceptProvider(fx.fetch(before, LAT, LON, 2, new ArrayList<>(), clock.unixMs(), clock.monotonicMs())), "Late provider answer rejected after teleport");
        check(c.view(LAT, LON).state == NearbyController.NativeState.WAITING, "Rows cleared after teleport");
        long s2 = c.session();
        check(c.observe("acct-b", LAT + 0.01, LON) && c.session() != s2, "Account switch invalidates");
        check(!c.accept(json(s2, 99, "ready", one("1", 25, LAT, LON))), "Late snapshot from before the switch rejected");
        c.close();
        check(c.config(true).endsWith("|0") && c.view(LAT, LON).rows.isEmpty(), "Closing turns the reader off and clears");

        // The lease: touching keeps the reader on; it lapses without touches and starts a new session.
        c.touch();
        long leased = c.session();
        pass(clock, c, 20_000);
        check(c.session() == leased && c.config(true).endsWith("|1"), "Touches keep the lease");
        check(c.accept(json(leased, 1, "ready", one("1", 25, LAT, LON))), "Leased session accepts");
        clock.advance(NearbyController.LEASE_MS + 1);
        check(c.config(true).endsWith("|0") && c.session() != leased && !c.accept(json(leased, 2, "ready", one("1", 25, LAT, LON))), "Lapsed lease: reader off, old session rejected");
        c.touch();
        check(c.view(LAT, LON).state == NearbyController.NativeState.WAITING && c.config(true).endsWith("|1"), "A new lease starts clean");
        check(NearbyController.PRIORITY.equals(java.util.Arrays.asList(SharedEncounters.NAME)), "Feed priority names");

        // Sorting: by distance in 25 m steps, then stable by encounter ID, so walking does not reshuffle rows.
        double[] n5 = at(5, 0), n20 = at(20, 0), n40 = at(40, 0);
        List<NearbyData.Row> rows = new ArrayList<>();
        rows.add(new NearbyData.Row(nat("30", 1, n40[0], n40[1], null), NearbyData.Match.NONE, null, false));
        rows.add(new NearbyData.Row(nat("200", 1, n5[0], n5[1], null), NearbyData.Match.NONE, null, false));
        rows.add(new NearbyData.Row(nat("100", 1, n20[0], n20[1], null), NearbyData.Match.NONE, null, false));
        NearbyController.sort(rows, LAT, LON);
        check(rows.get(0).base.encounterId.equals("100") && rows.get(1).base.encounterId.equals("200") && rows.get(2).base.encounterId.equals("30"), "Distance step then ID order");
    }
}
