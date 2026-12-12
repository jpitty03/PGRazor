package dev.pgrazor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads places to add to Favorites from a file's text. Pure Java, no Android types.
 *
 * <p>Accepted:</p>
 * <ul>
 * <li>CSV, TSV or semicolon-separated text, with or without a header. Header names are matched
 * loosely: name/title/label, lat/latitude, lng/lon/long/longitude, folder/group/category/list, or
 * one combined coordinates column such as "34.04, -117.92". Quoted fields are supported.</li>
 * <li>Without a header, the first valid latitude/longitude pair in a row is the place. The first
 * other text is its name and the next is its folder.</li>
 * <li>Any other line holding "lat, lng" (for example "Home: 34.04, -117.92" or a map link): the rest
 * of the line is the name.</li>
 * <li>GPX waypoints (route points when the file has no waypoints) and KML placemarks (their {@code <Folder>} name
 * becomes the folder).</li>
 * </ul>
 * <p>Names and folders are cut to {@link #TEXT_LIMIT} characters; a row without a name gets
 * "Place N". Rows without valid coordinates are counted in {@link Result#skipped}.</p>
 */
final class FavoritesImport {
    private FavoritesImport() {}

    static final int MAX_ROWS = 5000;
    /** SavedPlaces.NAME_LIMIT; kept here so this class needs no Android types. */
    static final int TEXT_LIMIT = 40;

    static final class Row {
        final String name, folder;
        final double latitude, longitude;
        Row(String name, String folder, double latitude, double longitude) {
            this.name = name; this.folder = folder; this.latitude = latitude; this.longitude = longitude;
        }
    }

    static final class Result {
        final List<Row> rows;
        final int skipped;
        Result(List<Row> rows, int skipped) { this.rows = Collections.unmodifiableList(rows); this.skipped = skipped; }
    }

    private static final String NUMBER = "[+-]?(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+)";
    private static final Pattern NUMERIC = Pattern.compile("\\s*" + NUMBER + "\\s*");
    // Two decimal numbers with a separator: "34.04, -117.92", "34.04 -117.92", "@34.04,-117.92".
    private static final Pattern PAIR = Pattern.compile("([+-]?[0-9]{1,3}\\.[0-9]+)\\s*[,;\\s]\\s*([+-]?[0-9]{1,3}\\.[0-9]+)");

    static Result parse(String text) {
        if (text == null) return new Result(new ArrayList<>(), 0);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        String head = text.length() > 4096 ? text.substring(0, 4096) : text;
        String lower = head.toLowerCase(Locale.ROOT);
        if (lower.contains("<kml")) return kml(text);
        if (lower.contains("<gpx")) return gpx(text);
        return delimited(text);
    }

    // ---------------------------------------------------------------- delimited text

    private static Result delimited(String text) {
        String[] lines = text.split("\\r\\n|\\n|\\r", -1);
        List<Row> rows = new ArrayList<>();
        int skipped = 0, first = -1;
        // The first line that is not blank or a # comment holds the header (or the first place).
        for (int i = 0; i < lines.length; i++) { String t = lines[i].trim(); if (!t.isEmpty() && !t.startsWith("#")) { first = i; break; } }
        if (first < 0) return new Result(rows, 0);
        char delimiter = delimiter(lines, first);
        List<String> header = split(lines[first], delimiter);
        Columns columns = Columns.of(header);
        int start = columns == null ? first : first + 1;
        for (int i = start; i < lines.length && rows.size() < MAX_ROWS; i++) {
            String line = lines[i];
            if (line.trim().isEmpty() || line.trim().startsWith("#")) continue;
            Row row = columns != null ? columns.row(split(line, delimiter), delimiter, rows.size() + 1)
                                      : headerless(split(line, delimiter), delimiter, line, rows.size() + 1);
            if (row == null) skipped++; else rows.add(row);
        }
        return new Result(rows, skipped);
    }

    // Tab when the first line has one; else semicolon when it has more semicolons than commas; else comma.
    private static char delimiter(String[] lines, int first) {
        String line = lines[first];
        if (line.indexOf('\t') >= 0) return '\t';
        int semicolons = 0, commas = 0;
        for (int i = 0; i < line.length(); i++) { char c = line.charAt(i); if (c == ';') semicolons++; else if (c == ',') commas++; }
        return semicolons > 0 && semicolons >= commas ? ';' : ',';
    }

    /** One line split on the delimiter, honouring double-quoted fields ("a, b" and "" for a quote). */
    static List<String> split(String line, char delimiter) {
        List<String> out = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') { field.append('"'); i++; }
                    else quoted = false;
                } else field.append(c);
            } else if (c == '"' && field.toString().trim().isEmpty()) { field.setLength(0); quoted = true; }
            else if (c == delimiter) { out.add(field.toString()); field.setLength(0); }
            else field.append(c);
        }
        out.add(field.toString());
        return out;
    }

    private static final class Columns {
        int name = -1, lat = -1, lng = -1, folder = -1, both = -1;

        static Columns of(List<String> header) {
            Columns c = new Columns();
            for (int i = 0; i < header.size(); i++) {
                String h = header.get(i).trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
                if (h.isEmpty()) continue;
                if (c.lat < 0 && (h.equals("lat") || h.equals("latitude") || h.equals("y"))) c.lat = i;
                else if (c.lng < 0 && (h.equals("lng") || h.equals("lon") || h.equals("long") || h.equals("longitude") || h.equals("x"))) c.lng = i;
                else if (c.both < 0 && (h.equals("coordinates") || h.equals("coords") || h.equals("coordinate") || h.equals("latlng")
                        || h.equals("latlon") || h.equals("latlong") || h.equals("location") || h.equals("gps") || h.equals("position"))) c.both = i;
                else if (c.name < 0 && (h.equals("name") || h.equals("title") || h.equals("label") || h.equals("place")
                        || h.equals("placename") || h.equals("locationname") || h.equals("description"))) c.name = i;
                else if (c.folder < 0 && (h.equals("folder") || h.equals("group") || h.equals("category") || h.equals("list")
                        || h.equals("collection") || h.equals("tag") || h.equals("tags"))) c.folder = i;
            }
            boolean coordinates = (c.lat >= 0 && c.lng >= 0) || c.both >= 0;
            return coordinates ? c : null;
        }

        Row row(List<String> fields, char delimiter, int number) {
            double latitude, longitude;
            if (lat >= 0 && lng >= 0) {
                Double a = number(at(fields, lat), delimiter), b = number(at(fields, lng), delimiter);
                if (a == null || b == null) return null;
                latitude = a; longitude = b;
            } else {
                Matcher m = PAIR.matcher(at(fields, both));
                if (!m.find()) return null;
                latitude = Double.parseDouble(m.group(1)); longitude = Double.parseDouble(m.group(2));
            }
            if (!valid(latitude, longitude)) return null;
            return new Row(name(at(fields, name), number), text(at(fields, folder)), latitude, longitude);
        }
    }

    private static Row headerless(List<String> fields, char delimiter, String line, int number) {
        for (int i = 0; i + 1 < fields.size(); i++) {
            Double a = number(fields.get(i), delimiter), b = number(fields.get(i + 1), delimiter);
            if (a == null || b == null) continue;
            double latitude = a, longitude = b;
            // A "lng,lat" row: the first value cannot be a latitude but the second can.
            if (Math.abs(latitude) > 90 && Math.abs(longitude) <= 90) { latitude = b; longitude = a; }
            if (!valid(latitude, longitude)) continue;
            String name = "", folder = "";
            for (int j = 0; j < fields.size(); j++) {
                if (j == i || j == i + 1) continue;
                String value = fields.get(j).trim();
                if (value.isEmpty() || number(value, delimiter) != null) continue;
                if (name.isEmpty()) name = value; else if (folder.isEmpty()) folder = value;
            }
            return new Row(name(name, number), text(folder), latitude, longitude);
        }
        return loose(line, number);
    }

    /** Any line holding a "lat, lng" pair; the rest of the line (unless it is a link) names it. */
    private static Row loose(String line, int number) {
        Matcher m = PAIR.matcher(line);
        while (m.find()) {
            double latitude = Double.parseDouble(m.group(1)), longitude = Double.parseDouble(m.group(2));
            if (!valid(latitude, longitude)) continue;
            String rest = (line.substring(0, m.start()) + " " + line.substring(m.end())).trim();
            if (rest.contains("://") || rest.startsWith("www.")) rest = "";
            rest = rest.replaceAll("^[\\s:;,\\-–|]+|[\\s:;,\\-–|@(]+$", "").trim();
            return new Row(name(rest, number), "", latitude, longitude);
        }
        return null;
    }

    private static Double number(String value, char delimiter) {
        if (value == null || !NUMERIC.matcher(value).matches()) return null;
        String v = value.trim();
        // A decimal comma ("34,04") is only possible when commas do not separate the fields.
        if (v.indexOf(',') >= 0) { if (delimiter == ',') return null; v = v.replace(',', '.'); }
        try { double d = Double.parseDouble(v); return Double.isFinite(d) ? d : null; } catch (NumberFormatException e) { return null; }
    }

    // ---------------------------------------------------------------- GPX and KML

    // A self-closing <wpt .../> first, so it can never open a pair that runs on to the next waypoint's </wpt>.
    private static final Pattern WPT = pointPattern("wpt");
    private static final Pattern RTEPT = pointPattern("rtept");
    private static Pattern pointPattern(String tag) {
        return Pattern.compile("<" + tag + "\\b([^>]*?)/>|<" + tag + "\\b([^>]*)>(.*?)</" + tag + "\\s*>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    }
    private static final Pattern ATTR_LAT = Pattern.compile("\\blat\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTR_LON = Pattern.compile("\\blon\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME = Pattern.compile("<name>(.*?)</name>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private static Result gpx(String text) {
        List<Row> rows = new ArrayList<>();
        int skipped = 0;
        Matcher m = WPT.matcher(text);
        if (m.find()) m.reset(); else m = RTEPT.matcher(text);
        while (m.find() && rows.size() < MAX_ROWS) {
            String attrs = m.group(1) != null ? m.group(1) : m.group(2), body = m.group(3) == null ? "" : m.group(3);
            Matcher la = ATTR_LAT.matcher(attrs), lo = ATTR_LON.matcher(attrs);
            Double latitude = la.find() ? number(la.group(1), ',') : null, longitude = lo.find() ? number(lo.group(1), ',') : null;
            if (latitude == null || longitude == null || !valid(latitude, longitude)) { skipped++; continue; }
            Matcher n = NAME.matcher(body);
            rows.add(new Row(name(n.find() ? xml(n.group(1)) : "", rows.size() + 1), "", latitude, longitude));
        }
        return new Result(rows, skipped);
    }

    private static final Pattern KML_TAG = Pattern.compile("<(/?)(Folder|Placemark)\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern COORDINATES = Pattern.compile("<coordinates>(.*?)</coordinates>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern PLACEMARK_END = Pattern.compile("</placemark\\s*>", Pattern.CASE_INSENSITIVE);
    // A placemark may hold one point or several (MultiGeometry); each Point is a place.
    private static final Pattern POINT_BLOCK = Pattern.compile("<Point\\b[^>]*>(.*?)</Point\\s*>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    private static Result kml(String text) {
        List<Row> rows = new ArrayList<>();
        List<String> folders = new ArrayList<>();
        int skipped = 0;
        Matcher m = KML_TAG.matcher(text);
        Matcher placemarkEnd = PLACEMARK_END.matcher(text);
        while (m.find() && rows.size() < MAX_ROWS) {
            if (m.group().endsWith("/>")) continue;   // an empty <Folder/> or <Placemark/>
            boolean closing = !m.group(1).isEmpty(), folder = m.group(2).equalsIgnoreCase("Folder");
            if (folder) {
                if (closing) { if (!folders.isEmpty()) folders.remove(folders.size() - 1); continue; }
                // The folder's own name comes before its first child element that has one.
                int next = nextTag(text, m.end());
                Matcher n = NAME.matcher(text.substring(m.end(), next));
                folders.add(n.find() ? xml(n.group(1)) : "");
                continue;
            }
            if (closing) continue;
            // Searched in the text itself: a lowercased copy can differ in length (e.g. "İ") and costs a copy per place.
            if (!placemarkEnd.find(m.end())) break;
            String body = text.substring(m.end(), placemarkEnd.start());
            Matcher n = NAME.matcher(body);
            String pointName = n.find() ? xml(n.group(1)) : "";
            String folderName = "";
            for (int i = folders.size() - 1; i >= 0 && folderName.isEmpty(); i--) folderName = folders.get(i);
            Matcher points = POINT_BLOCK.matcher(body);
            boolean any = false;
            while (points.find() && rows.size() < MAX_ROWS) {
                any = true;
                Matcher c = COORDINATES.matcher(points.group(1));
                // KML writes longitude first: "lng,lat[,alt]".
                String[] parts = c.find() ? c.group(1).trim().split("\\s+")[0].split(",") : new String[0];
                Double longitude = parts.length >= 2 ? number(parts[0], ';') : null, latitude = parts.length >= 2 ? number(parts[1], ';') : null;
                if (latitude == null || longitude == null || !valid(latitude, longitude)) { skipped++; continue; }
                rows.add(new Row(name(pointName, rows.size() + 1), text(folderName), latitude, longitude));
            }
            if (!any) skipped++;
        }
        return new Result(rows, skipped);
    }

    private static int nextTag(String text, int from) {
        Matcher m = KML_TAG.matcher(text);
        return m.find(from) ? m.start() : text.length();
    }

    private static String xml(String value) {
        String v = value.trim();
        if (v.startsWith("<![CDATA[") && v.endsWith("]]>")) return v.substring(9, v.length() - 3);
        return v.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }

    // ---------------------------------------------------------------- shared

    private static boolean valid(double latitude, double longitude) {
        return Double.isFinite(latitude) && Double.isFinite(longitude) && Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180
            && !(latitude == 0 && longitude == 0);
    }

    private static String at(List<String> fields, int index) { return index >= 0 && index < fields.size() ? fields.get(index) : ""; }

    private static String name(String value, int number) {
        String v = text(value);
        return v.isEmpty() ? "Place " + number : v;
    }

    /** Trimmed, control characters turned into spaces, at most TEXT_LIMIT characters. */
    static String text(String value) {
        if (value == null) return "";
        StringBuilder b = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) { char c = value.charAt(i); b.append(Character.isISOControl(c) ? ' ' : c); }
        String v = b.toString().replaceAll("\\s+", " ").trim();
        if (v.length() > TEXT_LIMIT) {
            int end = Character.isHighSurrogate(v.charAt(TEXT_LIMIT - 1)) ? TEXT_LIMIT - 1 : TEXT_LIMIT;
            v = v.substring(0, end).trim();
        }
        return v;
    }
}
