package dev.pgrazor;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Wild sightings from PGRazor Live. Other players' shiny rolls never apply to this account. */
final class SharedEncounters {
    static final String NAME = "PGRazor Live";
    static final NearbyData.Capabilities CAPABILITIES = new NearbyData.Capabilities(true, false);
    private static final long ESTIMATED_LIFE_MS = 15 * 60_000L;

    private SharedEncounters() {}

    static String request(List<Integer> species, int minIv, double lat, double lon, double radiusKm) throws JSONException {
        JSONObject body = new JSONObject().put("species", new JSONArray(species)).put("min_iv", minIv)
            .put("max_age_s", 1800);
        // Narrow the server query before its global row limit. Older servers ignore the box.
        if (radiusKm > 0 && NearbyData.validPosition(lat, lon)) {
            double dy = radiusKm / 110.0;
            double edge = Math.min(90, Math.abs(lat) + dy);
            double dx = Math.min(180, dy / Math.cos(Math.toRadians(edge)));
            double west = lon - dx, east = lon + dx;
            if (dx >= 180) { west = -180; east = 180; }
            body.put("bbox", new JSONArray().put(west < -180 ? west + 360 : west).put(Math.max(-90, lat - dy))
                .put(east > 180 ? east - 360 : east).put(Math.min(90, lat + dy)));
        }
        return body.toString();
    }

    static final class Sighting {
        final String id;
        final int dex, form;
        final double lat, lon;
        final NearbyData.Ivs ivs;
        final long expires;
        final boolean reported;

        Sighting(String id, int dex, int form, double lat, double lon, NearbyData.Ivs ivs, long expires, boolean reported) {
            this.id = id; this.dex = dex; this.form = form; this.lat = lat; this.lon = lon;
            this.ivs = ivs; this.expires = expires; this.reported = reported;
        }
    }

    static List<Sighting> parse(String json, long now) throws JSONException {
        JSONObject root = new JSONObject(json);
        if (root.optInt("v") != 1) throw new JSONException("Unknown shared encounter version");
        JSONArray rows = root.getJSONArray("rows");
        List<Sighting> result = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONArray row = rows.optJSONArray(i);
            if (row == null || row.length() < 9) continue;
            String id = ShundoPacing.encounterId(row.optString(0, ""));
            int dex = row.optInt(1);
            double lat = row.optDouble(3), lon = row.optDouble(4);
            NearbyData.Ivs ivs = NearbyData.Ivs.of(row.optInt(6, -1), row.optInt(7, -1), row.optInt(8, -1));
            if (id == null || dex < 1 || dex > NearbyData.MAX_SPECIES || ivs == null || !NearbyData.validPosition(lat, lon)) continue;
            long deadline = row.optLong(9, 0);
            long expires = deadline > 0 ? deadline : row.optLong(5, 0) * 1000 + ESTIMATED_LIFE_MS;
            if (expires > now) result.add(new Sighting(id, dex, row.optInt(2), lat, lon, ivs, expires, deadline > 0));
        }
        return result;
    }

    static NearbyData.ProviderSnapshot nearby(String json, long now, long generation, long fetchedMs,
                                               double lat, double lon, double radiusKm) throws JSONException {
        List<NearbyData.ProviderRecord> records = new ArrayList<>();
        for (Sighting s : parse(json, now)) {
            if (NearbyData.distanceMeters(lat, lon, s.lat, s.lon) > radiusKm * 1000) continue;
            NearbyData.Details details = new NearbyData.Details(NearbyData.Source.PROVIDER, null, null, s.ivs, null, null);
            records.add(new NearbyData.ProviderRecord(NAME, s.id, s.id, s.dex, s.form > 0 ? s.form : null, null,
                s.lat, s.lon, NearbyData.Accuracy.EXACT, s.expires, fetchedMs, details));
            if (records.size() == NearbyProvider.MAX_RECORDS) break;
        }
        return new NearbyData.ProviderSnapshot(NAME, generation, fetchedMs, lat, lon, radiusKm, CAPABILITIES, records);
    }
}
