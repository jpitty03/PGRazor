package dev.pgrazor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One immutable edition of the community rally directory. */
final class RallyCatalog {
    static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_RALLIES = 100, MAX_GROUPS = 200, MAX_STOPS = 6000, MAX_PAIR_GROUP = 256;
    final LocalDate updated;
    final List<Tour> tours;

    private RallyCatalog(LocalDate updated, List<Tour> tours) {
        this.updated = updated; this.tours = Collections.unmodifiableList(tours);
    }

    static final class Stop {
        final String name, place;
        final double lat, lon;
        Stop(String name, String place, double lat, double lon) throws IOException {
            check(Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180);
            this.name = name; this.place = place; this.lat = lat; this.lon = lon;
        }
        double distance(double fromLat, double fromLon) { return StampRallyData.distanceM(fromLat, fromLon, lat, lon); }
    }

    static final class Group {
        final String name;
        final List<Stop> stops;
        Group(String name, List<Stop> stops) {
            this.name = name; this.stops = Collections.unmodifiableList(stops);
        }
        double nearest(double lat, double lon) {
            double d = Double.POSITIVE_INFINITY;
            for (Stop s : stops) d = Math.min(d, s.distance(lat, lon));
            return d;
        }
        // Minimize the two legs together. Keeping this inside a group prevents mixing prefectures.
        Group closestPair(double lat, double lon) {
            if (stops.size() < 2 || stops.size() > MAX_PAIR_GROUP) return null;
            double best = Double.POSITIVE_INFINITY;
            Stop a = null, b = null;
            for (Stop first : stops) {
                double start = first.distance(lat, lon);
                if (start >= best) continue;
                for (Stop second : stops) {
                    if (first == second) continue;
                    double cost = start + second.distance(first.lat, first.lon);
                    if (cost < best) { a = first; b = second; best = cost; }
                }
            }
            return a == null ? null : new Group(name, Arrays.asList(a, b));
        }
        double[][] points() {
            double[][] points = new double[stops.size()][];
            for (int i = 0; i < points.length; i++) {
                Stop s = stops.get(i);
                points[i] = new double[]{s.lat, s.lon};
            }
            return points;
        }
    }

    static final class Tour {
        final String id, name, place, rule, reward;
        final LocalDate start, end;
        final List<Group> groups;
        final Group all;
        Tour(String id, String name, String place, String rule, String reward, LocalDate start, LocalDate end, List<Group> groups) {
            this.id = id; this.name = name; this.place = place; this.rule = rule; this.reward = reward;
            this.start = start; this.end = end; this.groups = Collections.unmodifiableList(groups);
            List<Stop> stops = new ArrayList<>();
            for (Group g : groups) stops.addAll(g.stops);
            all = new Group("", stops);
        }
        boolean listed(LocalDate day) { return (start == null || !day.isBefore(start)) && (end == null || !day.isAfter(end)); }
        boolean community() { return rule.equals("community") || rule.equals("walk"); }
        String routeName(Group g) {
            String text = g.name.isEmpty() ? name : g.name + " · " + name;
            if (text.length() <= GpxRoute.NAME_LIMIT) return text;
            int n = GpxRoute.NAME_LIMIT - 1;
            if (Character.isHighSurrogate(text.charAt(n - 1))) n--;
            return text.substring(0, n).trim() + "…";
        }
    }

    static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) != -1;) {
            if (n > MAX_BYTES - out.size()) throw new IOException("Rally list is too large.");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void check(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid rally list.");
    }

    private static String text(JSONObject object, String key, int limit) throws JSONException, IOException {
        Object raw = object.get(key);
        check(raw instanceof String);
        String value = ((String) raw).trim();
        check(value.length() <= limit);
        for (int i = 0; i < value.length(); i++) check(!Character.isISOControl(value.charAt(i)));
        return value;
    }

    private static LocalDate date(JSONObject o, String key) throws JSONException, IOException {
        if (o.isNull(key)) return null;
        return LocalDate.parse(text(o, key, 10));
    }

    static RallyCatalog parse(byte[] bytes) throws IOException {
        check(bytes.length <= MAX_BYTES);
        try {
            JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            check("godex-rallies".equals(root.getString("format")) && root.getInt("version") == 1);
            LocalDate edition = date(root, "updated");
            check(edition != null);
            JSONArray rows = root.getJSONArray("rallies");
            check(rows.length() > 0 && rows.length() <= MAX_RALLIES);
            List<Tour> tours = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            int total = 0;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.getJSONObject(i);
                String id = text(r, "id", 96), rule = text(r, "rule", 12);
                String name = text(r, "name", 160), place = text(r, "place", 250);
                check(!name.isEmpty() && !id.isEmpty() && ids.add(id));
                check(rule.equals("pairs") || rule.equals("all") || rule.equals("each"));
                LocalDate start = date(r, "starts"), end = date(r, "ends");
                check(start == null || end == null || !start.isAfter(end));
                JSONArray groups = r.getJSONArray("groups");
                check(groups.length() > 0 && groups.length() <= MAX_GROUPS);
                List<Group> parts = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                for (int j = 0; j < groups.length(); j++) {
                    JSONObject group = groups.getJSONObject(j);
                    JSONArray stamps = group.getJSONArray("stamps");
                    total += stamps.length();
                    check(total <= MAX_STOPS);
                    List<Stop> points = new ArrayList<>();
                    for (int k = 0; k < stamps.length(); k++) {
                        JSONObject s = stamps.getJSONObject(k);
                        check(s.get("lat") instanceof Number && s.get("lng") instanceof Number);
                        Stop stop = new Stop(text(s, "name", 180), text(s, "place", 200), s.getDouble("lat"), s.getDouble("lng"));
                        check(seen.add(stop.lat + "," + stop.lon));
                        points.add(stop);
                    }
                    check(!points.isEmpty() && seen.size() <= GpxCodec.MAX_POINTS);
                    parts.add(new Group(text(group, "name", 120), points));
                }
                tours.add(new Tour(id, name, place, rule, text(r, "reward", 600), start, end, parts));
            }
            return new RallyCatalog(edition, tours);
        } catch (JSONException | DateTimeParseException | StackOverflowError invalid) {
            throw new IOException("Unreadable rally list.", invalid);
        }
    }

    static List<Tour> community(byte[] bytes) throws IOException {
        try {
            JSONArray rows = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
            List<Tour> tours = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject r = rows.getJSONObject(i);
                JSONArray points = r.getJSONArray("points");
                check(points.length() > 0 && points.length() <= GpxCodec.MAX_POINTS);
                List<Stop> stops = new ArrayList<>();
                for (int j = 0; j < points.length(); j++) {
                    JSONArray p = points.getJSONArray(j);
                    stops.add(new Stop("Stop " + (j + 1), "", p.getDouble(0), p.getDouble(1)));
                }
                String id = r.getString("id");
                tours.add(new Tour(id, r.getString("name"), r.getString("place"), id.equals("lake") ? "walk" : "community",
                    "", null, null, Collections.singletonList(new Group("", stops))));
            }
            return Collections.unmodifiableList(tours);
        } catch (JSONException e) { throw new IOException("Unreadable community routes.", e); }
    }
}
