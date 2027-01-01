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
        iflow();
        combined();
        controller();
        results();
        System.out.println("NearbyTest: " + checks + " checks passed");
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

    /** The shape of a captured iFlowGo /api/v1/nearby response (2026-12-02), minimized; values are made up. */
    static String iflowBody(double[] a, double[] b, double[] c) {
        return "{\"center\":{\"lat\":" + LAT + ",\"lon\":" + LON + "},\"radius_km\":2.0,\"limit_per_layer\":100,"
            + "\"filters\":{\"pokemon_id\":null,\"min_iv\":null},\"counts\":{\"spawns\":5,\"raids\":0,\"quests\":0},\"spawns\":["
            + "{\"id\":\"1577810928593010737\",\"lat\":" + a[0] + ",\"lon\":" + a[1] + ",\"pokemon_id\":90,\"cp\":222,\"level\":9,"
            + "\"percent_iv\":13.33,\"attack_iv\":0,\"defense_iv\":0,\"stamina_iv\":6,\"gender\":1,\"expires_at\":\"2026-12-03T07:15:21+08:00\",\"distance_m\":5.0},"
            + "{\"id\":\"1577810928593010738\",\"lat\":" + b[0] + ",\"lon\":" + b[1] + ",\"pokemon_id\":79,\"cp\":259,\"level\":9,"
            + "\"percent_iv\":20.0,\"attack_iv\":1,\"defense_iv\":7,\"stamina_iv\":16,\"gender\":2,\"expires_at\":\"2026-12-02T22:50:15Z\",\"distance_m\":9.0},"
            + "{\"id\":\"1577810928593010739\",\"lat\":" + c[0] + ",\"lon\":" + c[1] + ",\"pokemon_id\":610,\"cp\":428,\"level\":12,"
            + "\"percent_iv\":55.56,\"attack_iv\":9,\"defense_iv\":9,\"stamina_iv\":7,\"gender\":2,\"expires_at\":\"not a time\",\"distance_m\":30.0},"
            + "{\"id\":1577810928593010740,\"lat\":" + c[0] + ",\"lon\":" + c[1] + ",\"pokemon_id\":1,\"cp\":10,\"level\":1,\"gender\":1},"
            + "{\"id\":\"x\",\"lat\":\"37.8\",\"lon\":" + c[1] + ",\"pokemon_id\":1}"
            + "],\"raids\":[],\"quests\":[],\"generated_at\":\"2026-12-02T22:53:22.367242+00:00\",\"response_ms\":4.19}";
    }

    static void iflow() throws Exception {
        long now = java.time.OffsetDateTime.parse("2026-12-02T23:00:00Z").toInstant().toEpochMilli();
        double[] a = at(5, 0), b = at(0, 9), c = at(-30, 0);
        NearbyData.ProviderSnapshot s = IflowNearbyClient.parse(iflowBody(a, b, c), 7, now, 1234, LAT, LON, 2);
        check(s.providerName.equals("iFlowGo") && s.generation == 7 && s.fetchedMs == 1234 && !s.capabilities.gameEncounterIds && !s.capabilities.accountCompatibleStats, "iFlowGo envelope and capabilities");
        check(s.records.size() == 3, "Numeric id and string lat records are skipped");
        NearbyData.ProviderRecord r0 = s.records.get(0), r1 = s.records.get(1), r2 = s.records.get(2);
        // The provider's IDs are its own: kept as record IDs, never as game encounter IDs.
        check(r0.recordId.equals("1577810928593010737") && r0.encounterId == null, "Provider ID is not an encounter ID");
        check(r0.speciesId == 90 && r0.gender == 1 && r0.details.cp == 222 && r0.details.level == 9, "Species, gender, CP, level");
        check(r0.details.ivs != null && r0.details.ivs.toString().equals("0/0/6") && r0.details.reportedPercent == null && r0.details.shiny == null, "Zero IVs kept; never shiny");
        check(r0.expiresAtUnixMs == java.time.OffsetDateTime.parse("2026-12-02T23:15:21Z").toInstant().toEpochMilli(), "Offset expiry converted");
        check(r1.details.ivs == null && Math.abs(r1.details.reportedPercent - 20.0) < 1e-9, "Invalid IV triplet: only the reported percentage");
        check(r1.expired(now), "Past expiry");
        check(r2.expiresAtUnixMs == 0, "Unparseable expiry is unknown");
        check(IflowNearbyClient.expiry("2026-12-03T07:15:21+08:00", now - 3 * 3600_000L) == 0, "Expiry hours ahead is not believed");
        for (String bad : new String[]{"", "[]", "{}", "{\"spawns\":{}}", "<html>"}) {
            boolean threw = false;
            try { IflowNearbyClient.parse(bad, 1, now, 0, LAT, LON, 2); } catch (NearbyProvider.Failure e) { threw = true; }
            check(threw, "Rejects envelope " + bad);
        }
        check(IflowNearbyClient.parse("{\"spawns\":[]}", 1, now, 0, LAT, LON, 2).records.isEmpty(), "Empty spawn list is valid");
        check(IflowNearbyClient.url(37.80870001, -122.4098, 2).endsWith("?lat=37.808700&lon=-122.409800&radius_km=2&layers=spawns,raids&limit=100"), "Request URL");
        check(IflowNearbyClient.url(1, 2, 9).contains("radius_km=2&") && IflowNearbyClient.url(1, 2, 0.5).contains("radius_km=0.50&"), "Radius capped at 2 km");
        check(IflowNearbyClient.retryAfterMs("30") == 30000 && IflowNearbyClient.retryAfterMs("99999") == 3600000
            && IflowNearbyClient.retryAfterMs("Wed, 21 Oct") == 0 && IflowNearbyClient.retryAfterMs(null) == 0, "Retry-After seconds only, capped");
        check(NearbyController.retryDelayMs(1, 0) == 15000 && NearbyController.retryDelayMs(2, 0) == 30000
            && NearbyController.retryDelayMs(9, 0) == NearbyController.MAX_RETRY_MS && NearbyController.retryDelayMs(1, 120000) == 120000, "Backoff");

        // Merge: position-only, same species within 12 m; gender must not contradict.
        NearbyData.NativeRow male = new NearbyData.NativeRow("10614322245620874703", 90, 0, 0, 1, LAT, LON, NearbyData.Accuracy.EXACT, 0, 0, null);
        List<NearbyData.Row> rows = NearbyMerger.merge(snap(male), s, now);
        check(rows.get(0).match == NearbyData.Match.UNIQUE_POSITION && rows.get(0).ivs.toString().equals("0/0/6")
            && rows.get(0).ivSource == NearbyData.Source.PROVIDER && !rows.get(0).providerVerified && rows.get(0).shiny == null, "iFlowGo enriches by position, unverified");
        NearbyData.NativeRow female = new NearbyData.NativeRow("10614322245620874703", 90, 0, 0, 2, LAT, LON, NearbyData.Accuracy.EXACT, 0, 0, null);
        check(!NearbyMerger.merge(snap(female), s, now).get(0).usesProvider(), "Different gender never matches");
        NearbyData.NativeRow unset = new NearbyData.NativeRow("10614322245620874703", 90, 0, 0, 0, LAT, LON, NearbyData.Accuracy.EXACT, 0, 0, null);
        check(NearbyMerger.merge(snap(unset), s, now).get(0).usesProvider(), "Unset native gender does not block a match");
    }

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
        // Pokemon: Treecko loaded here; iFlowGo has it 5 m off; a Slakoth far away on both feeds (2 m apart);
        // a Wingull only on LivePokeMap; a second Treecko 8 m away on LivePokeMap (too close to the loaded one to list).
        NearbyData.NativeSnapshot loaded = snap(nat("100", 252, LAT, LON, null));
        double[] near = at(5, 0), slakA = at(300, 0), slakB = at(302, 0), wing = at(0, 400), close = at(0, 8);
        NearbyData.ProviderSnapshot iflow = feedSnap("iFlowGo", Arrays.asList(feedRec("iFlowGo", 252, near, null, a), feedRec("iFlowGo", 287, slakA, 1, null)), null);
        NearbyData.ProviderSnapshot lpm = feedSnap("LivePokeMap", Arrays.asList(feedRec("LivePokeMap", 287, slakB, 1, b), feedRec("LivePokeMap", 278, wing, null, null),
            feedRec("LivePokeMap", 252, close, null, b)), null);
        List<NearbyData.ProviderSnapshot> feeds = Arrays.asList(iflow, lpm);
        List<NearbyData.Row> rows = NearbyCombiner.enrich(loaded, feeds, now);
        check(rows.size() == 1 && rows.get(0).usesProvider() && rows.get(0).ivs.same(a) && rows.get(0).provider.providerName.equals("iFlowGo"), "First feed in priority enriches the loaded Pokemon");
        List<NearbyItem> reported = NearbyCombiner.reported(Arrays.asList(rows.get(0).base), feeds, now);
        check(reported.size() == 2, "Feed-only Pokemon listed once each; anything beside a loaded one of its species is not");
        NearbyItem slak = reported.get(0).dexId() == 287 ? reported.get(0) : reported.get(1);
        check(slak.feedSources.equals(Arrays.asList("iFlowGo", "LivePokeMap")) && slak.ivs() != null && slak.ivs().same(b), "Same spawn across feeds merged, keeping the IV triplet");
        check(!slak.inGame() && slak.row == null, "Reported Pokemon are not on the game map");
        NearbyData.ProviderRecord female = feedRec("LivePokeMap", 287, slakB, 2, b);
        List<NearbyItem> genders = NearbyCombiner.reported(new ArrayList<>(), Arrays.asList(feedSnap("iFlowGo", Arrays.asList(feedRec("iFlowGo", 287, slakA, 1, null)), null),
            feedSnap("LivePokeMap", Arrays.asList(female), null)), now);
        check(genders.size() == 2, "Different genders are different spawns");

        // Places: the game's gym keeps its own (no) raid; a feed raid elsewhere is added; a second feed fills its hatched boss.
        NearbyItem.Fort gameGym = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, LAT, LON, NearbyItem.GAME); gameGym.team = "Mystic"; gameGym.slots = 2;
        double[] gymPlus = at(5, 0), other = at(0, 600), otherPlus = at(3, 600), stopAt = at(0, 50);
        NearbyItem.Fort stop = new NearbyItem.Fort(NearbyItem.Fort.Type.STOP, stopAt[0], stopAt[1], NearbyItem.GAME);
        stop.incident = 2; stop.incidentEnd = now + 60_000;
        List<NearbyItem.Fort> forts = NearbyCombiner.places(Arrays.asList(gameGym, stop), Arrays.asList(
            feedSnap("iFlowGo", new ArrayList<>(), Arrays.asList(raidAt("iFlowGo", gymPlus, now - 60_000, now + 600_000, 150), raidAt("iFlowGo", other, now - 60_000, now + 600_000, 0))),
            feedSnap("LivePokeMap", new ArrayList<>(), Arrays.asList(raidAt("LivePokeMap", otherPlus, now - 60_000, now + 650_000, 249)))), now);
        check(forts.size() == 3, "Same gym across sources merged");
        NearbyItem.Fort g = forts.get(0), r = forts.get(2);
        check(g.kind(now) == NearbyItem.Kind.GYM && g.name.equals("iFlowGo gym") && g.team.equals("Mystic") && g.sources.equals(Arrays.asList("Game", "iFlowGo")), "Game gym: name filled, its raid state kept");
        check(r.kind(now) == NearbyItem.Kind.RAID && !r.egg(now) && r.raidBoss == 249 && r.sources.equals(Arrays.asList("iFlowGo", "LivePokeMap")), "Feed raid: boss filled by the other feed");
        check(forts.get(1).kind(now) == NearbyItem.Kind.ROCKET && "Leader".equals(forts.get(1).rocket(now)), "Rocket stop");
        check(raidAt("x", other, now + 60_000, now + 600_000, 0).egg(now) && raidAt("x", other, now - 60_000, now + 600_000, 0).kind(now) == NearbyItem.Kind.RAID, "Egg until it hatches");
        NearbyItem.Fort station = new NearbyItem.Fort(NearbyItem.Fort.Type.STATION, LAT, LON, "LivePokeMap"); station.stationEnd = now - 1;
        check(NearbyCombiner.places(null, Arrays.asList(feedSnap("LivePokeMap", new ArrayList<>(), Arrays.asList(station))), now).isEmpty(), "Ended Max Battle dropped");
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

        // LivePokeMap conversion.
        LiveFeedData.Snapshot lpmSnap = new LiveFeedData.Snapshot(Arrays.asList(
            new LiveFeedData.Entry("pokemon:123", LiveFeedData.Kind.POKEMON, "Slakoth", "", near[0], near[1], 287, 400, 20, 100, now + 60_000, true, 0, 0L, false, false,
                new LiveFeedData.Attrs(-1, -1, 2, -1, 15, 15, 15, -1, -1, -1)),
            new LiveFeedData.Entry("pokemon:124", LiveFeedData.Kind.POKEMON, "Ditto", "", near[0], near[1], 132, -1, -1, -1, now + 60_000, false),
            new LiveFeedData.Entry("raid:g", LiveFeedData.Kind.RAID, "Raid", "", other[0], other[1], -1, -1, 5, -1, now + 600_000, false, 2, now + 60_000, false),
            new LiveFeedData.Entry("gym:g", LiveFeedData.Kind.GYM, "Ferry Building", "", other[0], other[1], -1, -1, -1, -1, 0, false, 3, 0L, false),
            new LiveFeedData.Entry("station:s", LiveFeedData.Kind.STATION, "Station", "", gymPlus[0], gymPlus[1], 9, -1, 3, -1, now + 600_000, false)),
            now, 15, "");
        NearbyData.ProviderSnapshot conv = NearbyLivePokeMap.convert(lpmSnap, 4, 77, LAT, LON, 2);
        check(conv.providerName.equals("LivePokeMap") && conv.generation == 4 && conv.records.size() == 2 && conv.forts.size() == 3, "LivePokeMap sorted into Pokemon and places");
        NearbyData.ProviderRecord lp = conv.records.get(0);
        check(lp.encounterId == null && lp.recordId.equals("pokemon:123") && lp.gender == 2 && lp.details.ivs.same(a) && lp.details.cp == 400 && lp.details.level == 20
            && lp.details.shiny == null && lp.fetchedMs == 77, "LivePokeMap Pokemon with stats");
        check(conv.records.get(1).details == null, "No stats stays unknown");
        NearbyItem.Fort lr = conv.forts.get(0);
        check(lr.kind(now) == NearbyItem.Kind.RAID && lr.egg(now) && lr.team.equals("Valor") && lr.raidTier.equals("5"), "LivePokeMap raid egg");
        check(conv.forts.get(1).name.equals("Ferry Building") && conv.forts.get(1).team.equals("Instinct") && conv.forts.get(2).kind(now) == NearbyItem.Kind.MAX_BATTLE
            && conv.forts.get(2).stationBoss == 9, "LivePokeMap gym and Max Battle");

        // iFlowGo raids from the same response as spawns.
        String body = "{\"spawns\":[],\"raids\":[{\"id\":\"1262471108450418898\",\"lat\":37.808687,\"lon\":-122.410775,\"gym_name\":\"Pier 39\",\"image_url\":\"https://x\","
            + "\"raid_level\":3,\"ex_raid_eligible\":false,\"raid_battle_at\":\"2026-12-02T23:10:00Z\",\"raid_end_at\":\"2026-12-02T23:55:00Z\",\"raid_pokemon_id\":null,\"distance_m\":90.0},"
            + "{\"id\":\"2\",\"lat\":37.8,\"lon\":-122.4,\"raid_level\":5,\"raid_battle_at\":\"2026-12-02T22:30:00Z\",\"raid_end_at\":\"2026-12-02T23:15:00Z\",\"raid_pokemon_id\":150},"
            + "{\"id\":\"3\",\"lat\":37.8,\"lon\":-122.4,\"raid_level\":5,\"raid_battle_at\":\"2026-12-02T21:00:00Z\",\"raid_end_at\":\"2026-12-02T21:45:00Z\",\"raid_pokemon_id\":150}]}";
        long t = java.time.OffsetDateTime.parse("2026-12-02T23:00:00Z").toInstant().toEpochMilli();
        NearbyData.ProviderSnapshot ir = IflowNearbyClient.parse(body, 1, t, 0, LAT, LON, 2);
        check(ir.forts.size() == 2 && ir.forts.get(0).name.equals("Pier 39") && ir.forts.get(0).egg(t) && ir.forts.get(0).tierLabel().equals("Tier 3")
            && ir.forts.get(1).raidBoss == 150 && !ir.forts.get(1).egg(t), "iFlowGo raids: egg, hatched boss; ended raid dropped");

        // PogoMap.fr: the game's encounter IDs, stats only when scanned, an unverified timer left unknown.
        String spot = ",\"lat\":" + LAT + ",\"lon\":" + LON + ",\"expire_timestamp\":" + (now / 1000 + 600);
        String pm = "{\"data\":{\"pokemon\":[{\"id\":\"4934378019443892886\"" + spot + ",\"pokemon_id\":415,\"gender\":1,\"expire_timestamp_verified\":true,"
            + "\"cp\":179,\"level\":14,\"atk_iv\":14,\"def_iv\":8,\"sta_iv\":4},"
            + "{\"id\":\"8957355606167466968\"" + spot + ",\"pokemon_id\":459,\"gender\":3,\"expire_timestamp_verified\":false,"
            + "\"cp\":null,\"level\":null,\"atk_iv\":null,\"def_iv\":null,\"sta_iv\":null},"
            + "{\"id\":\"3\",\"lat\":null,\"lon\":2,\"pokemon_id\":1},{\"lat\":1,\"lon\":2,\"pokemon_id\":1}]}}";
        NearbyData.ProviderSnapshot pg = PogoMapClient.parse(pm, 6, now, 88, LAT, LON, 1);
        check(pg.providerName.equals("PogoMap.fr") && pg.generation == 6 && pg.radiusKm == 1 && pg.capabilities.gameEncounterIds && pg.records.size() == 2,
            "PogoMap.fr answer parsed; records without an ID or position skipped");
        NearbyData.ProviderRecord p0 = pg.records.get(0), p1 = pg.records.get(1);
        check(p0.encounterId.equals("4934378019443892886") && p0.speciesId == 415 && p0.gender == 1 && p0.details.cp == 179 && p0.details.level == 14
            && p0.details.ivs.same(NearbyData.Ivs.of(14, 8, 4)) && p0.expiresAtUnixMs == (now / 1000 + 600) * 1000 && p0.fetchedMs == 88, "PogoMap.fr Pokemon with stats");
        check(p1.details == null && p1.expiresAtUnixMs == 0 && p1.gender == 3, "PogoMap.fr: null stats stay unknown (not 0), unverified timer unknown");
        boolean refused = false;
        try { PogoMapClient.parse("{\"errors\":[{\"message\":\"x\"}]}", 1, now, 0, LAT, LON, 1); } catch (NearbyProvider.Failure e) { refused = true; }
        check(refused, "PogoMap.fr answer without data rejected");
        StringBuilder many = new StringBuilder("{\"data\":{\"pokemon\":[");
        for (int i = 599; i >= 0; i--) many.append("{\"id\":\"").append(i + 1).append("\",\"lat\":").append(LAT + i * 1e-5).append(",\"lon\":").append(LON).append(",\"pokemon_id\":1}").append(i > 0 ? "," : "]}}");
        NearbyData.ProviderSnapshot dense = PogoMapClient.parse(many.toString(), 1, now, 0, LAT, LON, 1);
        check(dense.records.size() == NearbyProvider.MAX_RECORDS && dense.records.get(0).encounterId.equals("1")
            && dense.records.get(NearbyProvider.MAX_RECORDS - 1).encounterId.equals(Integer.toString(NearbyProvider.MAX_RECORDS)), "PogoMap.fr: a dense answer keeps the nearest");
        JSONObject sent = new JSONObject(PogoMapClient.body(LAT, LON, 1)).getJSONObject("variables");
        check(sent.getDouble("minLat") < LAT && sent.getDouble("maxLat") > LAT && sent.getDouble("minLon") < LON && sent.getDouble("maxLon") > LON
            && Math.abs(sent.getDouble("maxLat") - sent.getDouble("minLat") - 2 / 111.0) < 1e-5
            && sent.getJSONObject("filters").getJSONObject("onlyIvOr").getJSONArray("iv").getInt(0) == -1, "PogoMap.fr request: a box around the location, every IV");
        JSONObject hundos = new JSONObject(PogoMapClient.body(new double[]{41, 51.5, -5.5, 9.75}, 100)).getJSONObject("variables");
        check(hundos.getDouble("minLat") == 41 && hundos.getDouble("maxLat") == 51.5 && hundos.getDouble("minLon") == -5.5 && hundos.getDouble("maxLon") == 9.75
            && hundos.getJSONObject("filters").getJSONObject("onlyIvOr").getJSONArray("iv").toString().equals("[100,100]")
            && new JSONObject(PogoMapClient.body(new double[]{41, 51.5, -5.5, 9.75}, 0)).getJSONObject("variables").getJSONObject("filters")
                .getJSONObject("onlyIvOr").getJSONArray("iv").getInt(0) == -1, "PogoMap.fr Sniper request: the box as given, the IV floor sent to the site");
        check(PogoMapClient.list(pm).length() == 4, "PogoMap.fr Sniper read: the site's records as they came");
        // Feeds > PogoMap.fr: the same records, read by the LivePokeMap screen's parser.
        LiveFeedData.Snapshot listed = LiveFeedData.parse(PogoMapClient.viewport(PogoMapClient.list(pm), false), now, 3, 3);
        check(listed.entries.size() == 2 && listed.effectiveKm == 3 && listed.refreshSeconds == 60 && listed.note.isEmpty(),
            "PogoMap.fr list: records without an ID or position skipped, refreshed once a minute");
        LiveFeedData.Entry l0 = listed.entries.get(0), l1 = listed.entries.get(1);
        check(l0.id.equals("pokemon:4934378019443892886") && l0.dexId == 415 && l0.cp == 179 && l0.level == 14 && l0.hasStats
            && Math.abs(l0.iv - 26 * 100.0 / 45) < 1e-9 && l0.attrs.atkIv == 14 && l0.attrs.defIv == 8 && l0.attrs.staIv == 4 && l0.attrs.gender == 1
            && l0.expiresAt == (now / 1000 + 600) * 1000, "PogoMap.fr list: a Pokemon with stats, as LivePokeMap's are");
        check(!l1.hasStats && l1.iv < 0 && l1.cp < 0 && l1.dexId == 459 && l1.expiresAt == (now / 1000 + 600) * 1000,
            "PogoMap.fr list: null stats stay unknown, the site's despawn estimate is kept");
        check(LiveFeedData.parse(PogoMapClient.viewport(PogoMapClient.list(pm), true), now, 0, 0).note.contains("only sends 100% IV"),
            "PogoMap.fr list: Global says it is 100% IV only");
        JSONObject known = new JSONObject(PogoMapClient.body(new double[]{41, 51.5, -5.5, 9.75}, new int[]{0, 96}, new int[]{20, 54}))
            .getJSONObject("variables").getJSONObject("filters").getJSONObject("onlyIvOr");
        check(known.getJSONArray("iv").toString().equals("[0,96]") && known.getJSONArray("level").toString().equals("[20,54]")
            && sent.getJSONObject("filters").getJSONObject("onlyIvOr").getJSONArray("level").toString().equals("[1,55]"),
            "PogoMap.fr list: the IV and level ranges are sent to the site; other reads keep its default level range");
        double[] around = PogoMapClient.box(LAT, LON, 5);
        check(Math.abs(around[1] - around[0] - 10 / 111.0) < 1e-9 && Math.abs((around[0] + around[1]) / 2 - LAT) < 1e-9
            && around[3] - around[2] >= around[1] - around[0], "PogoMap.fr list: the box holds the whole radius");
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
        check(NearbyController.PRIORITY.equals(java.util.Arrays.asList(IflowNearbyClient.NAME, NearbyLivePokeMap.NAME)), "Feed priority names");

        // Sorting: by distance in 25 m steps, then stable by encounter ID, so walking does not reshuffle rows.
        double[] n5 = at(5, 0), n20 = at(20, 0), n40 = at(40, 0);
        List<NearbyData.Row> rows = new ArrayList<>();
        rows.add(new NearbyData.Row(nat("30", 1, n40[0], n40[1], null), NearbyData.Match.NONE, null, false));
        rows.add(new NearbyData.Row(nat("200", 1, n5[0], n5[1], null), NearbyData.Match.NONE, null, false));
        rows.add(new NearbyData.Row(nat("100", 1, n20[0], n20[1], null), NearbyData.Match.NONE, null, false));
        NearbyController.sort(rows, LAT, LON);
        check(rows.get(0).base.encounterId.equals("100") && rows.get(1).base.encounterId.equals("200") && rows.get(2).base.encounterId.equals("30"), "Distance step then ID order");
    }
    static void results() throws Exception {
        FakeClock clock = new FakeClock();
        NearbyController c = new NearbyController(clock);
        c.touch();
        long session = c.beginFetch();
        check(c.current(session), "Latest request is current");
        check(c.accept(json(session, 1, "ready", one("1", 415, LAT, LON))), "Combee loaded");
        NearbyItem.Fort gym = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, LAT + .001, LON, NearbyItem.GAME);
        gym.id = "g"; gym.name = "Café Garden"; gym.raidEnd = NOW + 100_000; gym.raidBoss = 25;
        NearbyItem.Fort stop = new NearbyItem.Fort(NearbyItem.Fort.Type.STOP, LAT + .002, LON, NearbyItem.GAME);
        stop.incident = 1; stop.incidentEnd = NOW + 50_000;
        NearbyController.View view = c.view(LAT, LON, Arrays.asList(stop, gym));
        List<NearbyItem> all = view.items;
        NearbyItem bee = all.get(0), raid = all.get(1), rocket = all.get(2);
        java.util.function.IntFunction<String> names = id -> id == 415 ? "Combee" : "Pikachu";
        check(new NearbyResults(" coMB ", false).select(all, names, NOW).equals(Arrays.asList(bee)), "Species substring");
        check(new NearbyResults("#0415", false).select(all, names, NOW).equals(Arrays.asList(bee)), "Dex exact, leading zeros");
        check(new NearbyResults("41", false).select(all, names, NOW).isEmpty(), "No partial dex");
        check(new NearbyResults("99999999999999", false).select(all, names, NOW).isEmpty(), "Invalid dex never selects a place");
        check(new NearbyResults("CAFE", false).select(all, names, NOW).equals(Arrays.asList(raid)), "Gym name ignores diacritics during raid");
        check(new NearbyResults("25", false).select(all, names, NOW).equals(Arrays.asList(raid)), "Hatched boss dex");
        NearbyResults ending = new NearbyResults("", true);
        check(ending.select(all, names, NOW).equals(Arrays.asList(rocket, raid, bee)), "Known endings before unknown");
        check(all.equals(Arrays.asList(bee, raid, rocket)), "No reordering the overlay");
        check(ending.select(all, names, stop.incidentEnd).equals(Arrays.asList(raid, bee)), "Drops expired exactly at boundary");
        check(NearbyItem.filter(rocket, NearbyItem.SHOW_ALL, 0, stop.incidentEnd) == null, "Expired overlay entries hidden");
        stop.incidentEnd = gym.raidEnd;
        gym.raidStart = NOW + 20_000;
        NearbyController.View eggs = c.view(LAT, LON, Arrays.asList(stop, gym));
        check(ending.select(eggs.items, names, NOW).get(0).kind == NearbyItem.Kind.RAID, "Equal endings retain distance order");
        check(new NearbyResults("25", false).select(eggs.items, names, NOW).isEmpty(), "Egg does not leak a boss");
        NearbyItem plain = NearbyItem.filter(eggs.items.get(1), NearbyItem.SHOW_GYMS, 0, NOW);
        check(NearbyResults.resolve(eggs, session, plain, NearbyItem.SHOW_GYMS, 0, NOW) != null, "Egg as plain gym remains usable");
        check(NearbyResults.resolve(eggs, session, plain, NearbyItem.SHOW_GYMS, 0, gym.raidStart) == null, "Plain gym invalid after hatch");
        check(NearbyResults.resolve(view, session, bee, NearbyItem.SHOW_ALL, 0, NOW) == bee, "Current target usable");
        NearbyItem.Fort originalRaid = gym.copy();
        originalRaid.raidBoss = 0; originalRaid.raidEggFlag = true;
        NearbyItem selectedEgg = NearbyItem.place(originalRaid, NOW);
        NearbyItem.Fort hatched = originalRaid.copy();
        hatched.raidBoss = 25; hatched.raidEggFlag = false;
        NearbyItem hatchedRaid = NearbyItem.place(hatched, gym.raidStart);
        NearbyController.View hatchedView = c.view(LAT, LON, Arrays.asList(hatched));
        check(NearbyResults.sameTarget(selectedEgg, hatchedRaid), "Same raid across hatching");
        check(NearbyResults.resolve(hatchedView, session, selectedEgg, NearbyItem.SHOW_ALL, 0, gym.raidStart) != null, "Hatching retains selected raid");
        NearbyItem.Fort nextRaid = hatched.copy(); nextRaid.raidEnd += 1000;
        check(!NearbyResults.sameTarget(selectedEgg, NearbyItem.place(nextRaid, gym.raidStart)), "New raid window is not the same target");
        nextRaid = hatched.copy(); nextRaid.id = "different";
        check(!NearbyResults.sameTarget(selectedEgg, NearbyItem.place(nextRaid, gym.raidStart)), "Different fort is not the selected raid");
        check(NearbyResults.resolve(hatchedView, session, selectedEgg, NearbyItem.SHOW_ALL, 0, gym.raidEnd) == null, "Expired raid rejected even if still shown");
        check(NearbyResults.mapDestinationAllowed(bee, bee.lat, bee.lon, () -> true), "Current original pin accepted");
        check(!NearbyResults.mapDestinationAllowed(bee, bee.lat, bee.lon, () -> false), "Expired or superseded original pin blocked at dispatch");
        check(NearbyResults.mapDestinationAllowed(bee, bee.lat + .001, bee.lon, () -> { throw new AssertionError("Different pin checked sighting"); }), "Different map destination remains independent");
        check(!NearbyResults.mapDestinationAllowed(bee, Double.NaN, bee.lon, () -> true), "Invalid coordinates rejected");
        NearbyController.RateLimit throttle = new NearbyController.RateLimit();
        throttle.record(1000, 1, 120_000);
        check(throttle.waiting(120999) && !throttle.waiting(121000), "Server delay survives discarded response");
        throttle.record(2000, 1, 0);
        check(throttle.waiting(120999), "Shorter failure cannot shorten existing provider backoff");
        throttle.record(200000, 1, 0);
        check(throttle.waiting(214999) && !throttle.waiting(215000), "429 without Retry-After still throttles");

        check(NearbyResults.resolve(view, session, bee, NearbyItem.SHOW_ALL, 80, NOW) == null, "New filter invalidates hidden row");
        check(NearbyResults.resolve(view, session + 1, rocket, NearbyItem.SHOW_ALL, 0, NOW) == null, "Wrong session rejects a place");
        check(c.accept(json(session, 2, "unavailable", null)), "Unavailable while detail open");
        check(NearbyResults.resolve(c.view(LAT, LON), session, bee, NearbyItem.SHOW_ALL, 0, NOW) == null, "Stale loaded row blocks action");
        check(c.accept(json(session, 3, "ready", one("2", 415, LAT, LON))), "Replacement at same coordinates");
        check(NearbyResults.resolve(c.view(LAT, LON), session, bee, NearbyItem.SHOW_ALL, 0, NOW) == null, "Changed encounter rejected");
        NearbyData.ProviderRecord r = rec("10", 1, LAT + .003, LON, 55, null);
        check(c.acceptProvider(new NearbyData.ProviderSnapshot("P", session, clock.mono, LAT, LON, 2,
            new NearbyData.Capabilities(false, false), Arrays.asList(r))), "Fresh feed");
        NearbyController.View fed = c.view(LAT, LON);
        NearbyItem remote = fed.items.get(1);
        check(NearbyResults.resolve(fed, session, remote, NearbyItem.SHOW_ALL, 0, NOW) == remote, "Feed target usable");
        c.clearProvider("P");
        check(NearbyResults.resolve(c.view(LAT, LON), session, remote, NearbyItem.SHOW_ALL, 0, NOW) == null, "Removed feed target blocked");
        NearbyItem.Fort east = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, 80, 179.9999, NearbyItem.GAME);
        NearbyItem.Fort west = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, 80, -179.9999, "P");
        NearbyItem.Fort north = new NearbyItem.Fort(NearbyItem.Fort.Type.GYM, 80.001, 179.9999, "P");
        List<NearbyItem.Fort> merged = NearbyCombiner.places(Arrays.asList(east),
            Arrays.asList(feedSnap("P", Collections.emptyList(), Arrays.asList(west, north))), NOW);
        check(merged.size() == 2 && merged.get(0).sources.contains("P"), "Fort prefilter keeps date-line matches and rejects distant latitudes");
        c.invalidate();
        check(!c.current(session), "Superseded fetch cannot set error state");
        long latest = c.beginFetch();
        clock.advance(NearbyController.LEASE_MS + 1);
        check(!c.current(latest), "Lapsed fetch cannot set error state");
    }
}

/** Stands in for the keystore-backed session: PogoMapClient is only parsed here, never signed in. */
final class LiveFeedSession {
    boolean signedIn() { return false; }
    String token() { return null; }
    void save(String token) {}
    void clear() {}
}
