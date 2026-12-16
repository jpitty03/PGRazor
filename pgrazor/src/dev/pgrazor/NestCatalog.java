package dev.pgrazor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.ext.DefaultHandler2;

/** The build and Android use the same report format. Only the app assigns publisher provenance. */
final class NestCatalog {
    static final String NS = "urn:pgrazor:nests:1";
    static final int MAX_BYTES = GpxCodec.MAX_BYTES, MAX_ROWS = 2000;
    private static final Pattern DECIMAL = Pattern.compile("-?[0-9]{1,3}(?:\\.[0-9]{1,8})?");
    private static final Pattern DEX = Pattern.compile("[1-9][0-9]{0,3}");
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm[:ss]'Z'", Locale.US)
        .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.US)
        .withResolverStyle(ResolverStyle.STRICT).withZone(ZoneOffset.UTC);

    static final class Report {
        final int dex;
        final double lat, lon;
        final long reported, expires;
        final String place, source, key;
        final boolean bundled;

        private Report(Point p, boolean bundled) throws IOException {
            if (p.dex == null || p.expires == null) throw new IOException("Missing nest species or expiry.");
            if (!DEX.matcher(p.dex).matches()) throw new IOException("Use a numeric Pokédex number.");
            dex = Integer.parseInt(p.dex);
            if (dex > 1025) throw new IOException("Unknown Pokédex number.");
            lat = coordinate(p.lat, 90, "latitude");
            lon = coordinate(p.lon, 180, "longitude");
            reported = instant(p.time);
            expires = instant(p.expires);
            if (expires <= reported) throw new IOException("Expiry must follow the report time.");
            place = label(p.name, "place");
            source = label(p.source, "source");
            this.bundled = bundled;
            key = dex + "/" + lat + "/" + lon;
        }

        boolean same(Report other) {
            return key.equals(other.key) && reported == other.reported && expires == other.expires
                && bundled == other.bundled && place.equals(other.place) && source.equals(other.source);
        }

        boolean active(long now) { return reported <= now && now < expires; }
    }

    private static double coordinate(String text, int limit, String name) throws IOException {
        if (text == null || !DECIMAL.matcher(text).matches()) throw new IOException("Invalid " + name + ". Use up to eight decimal places.");
        double value = Double.parseDouble(text);
        if (Math.abs(value) > limit) throw new IOException("Out of range " + name + ".");
        return value == 0 ? 0 : value;
    }

    private static long instant(String text) throws IOException {
        if (text == null) throw new IOException("Missing report time.");
        try { return LocalDateTime.parse(text, UTC).toInstant(ZoneOffset.UTC).toEpochMilli(); }
        catch (DateTimeException | ArithmeticException bad) { throw new IOException("Use UTC times like YYYY-MM-DDTHH:mmZ."); }
    }

    /** Status line for the published list: its publication date (UTC) beside the publisher status, so a stale saved copy never looks fresh. */
    static String freshnessLabel(long publishedMs, String status) {
        String tail = status == null ? "" : status.trim();
        if (publishedMs <= 0) return tail;
        try {
            String when = DAY.format(Instant.ofEpochMilli(publishedMs));
            return tail.isEmpty() ? "Published list · " + when : "Published list · " + when + " · " + tail;
        } catch (DateTimeException | ArithmeticException bad) { return tail; }
    }

    private static String label(String text, String field) throws IOException {
        if (text == null || text.isEmpty() || text.length() > 120)
            throw new IOException("Invalid " + field + ". Use a name up to 120 characters.");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029)
                throw new IOException("Invalid character in " + field + ".");
        }
        return text;
    }

    static byte[] bytes(InputStream in) throws IOException {
        if (in == null) throw new IOException("Couldn’t open the list.");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (out.size() + n > MAX_BYTES) throw new IOException("The GPX exceeds 2 MB.");
            out.write(buffer,0,n);
        }
        return out.toByteArray();
    }

    static List<Report> read(InputStream in) throws IOException {
        return new Edition(bytes(in),false).reports;
    }

    static final class LocationsOnly extends IOException {
        LocationsOnly() { super("This GPX has locations without nest reports."); }
    }

    private static final class Point {
        String lat, lon, name, time, source, dex, expires;
    }

    /** Only direct waypoint children and the versioned nest namespace can supply report data. */
    private static final class Reader extends DefaultHandler2 {
        final List<Point> points = new ArrayList<>();
        String namespace, count, published, field;
        int depth, nests;
        boolean metadata, extensions, routes;
        Point point;
        final StringBuilder text = new StringBuilder();

        @Override public void startDTD(String name,String publicId,String systemId) throws SAXException {
            throw new SAXException("DOCTYPE is not supported.");
        }

        @Override public void startElement(String uri,String name,String qName,Attributes attrs) throws SAXException {
            if (++depth > 32 || field != null) throw new SAXException("Invalid GPX nesting.");
            if (depth == 1) {
                if (!name.equals("gpx") || !(uri.isEmpty() || uri.equals("http://www.topografix.com/GPX/1/1")
                    || uri.equals("http://www.topografix.com/GPX/1/0"))) throw new SAXException("Expected GPX.");
                namespace = uri;
            } else if (depth == 2 && namespace.equals(uri)) {
                if (name.equals("metadata")) metadata = true;
                if (name.equals("rte") || name.equals("trk")) routes = true;
                if (name.equals("wpt")) {
                    if (points.size() >= GpxCodec.MAX_POINTS) throw new SAXException("Too many GPX waypoints.");
                    point = new Point(); point.lat = attrs.getValue("lat"); point.lon = attrs.getValue("lon");
                    points.add(point);
                }
            } else if (depth == 3 && namespace.equals(uri) && (point != null || metadata)) {
                if (name.equals("extensions")) extensions = true;
                if (name.equals("time") || point != null && (name.equals("name") || name.equals("src"))) {
                    field = name; text.setLength(0);
                }
            } else if (NS.equals(uri)) {
                if (depth != 4 || !extensions) throw new SAXException("Misplaced nest data.");
                if (point != null && name.equals("nest")) {
                    point.dex = unique(point.dex,attrs.getValue("dex"));
                    point.expires = unique(point.expires,attrs.getValue("expires"));
                    nests++;
                } else if (metadata && name.equals("catalog")) count = unique(count,attrs.getValue("count"));
                else throw new SAXException("Unknown nest data.");
            }
        }

        private String unique(String old,String value) throws SAXException {
            if (old != null || value == null) throw new SAXException("Missing or repeated nest field.");
            return value.trim();
        }

        @Override public void characters(char[] chars,int offset,int length) throws SAXException {
            if (field == null) return;
            if (text.length() + length > 512) throw new SAXException("Nest field too long.");
            text.append(chars,offset,length);
        }

        @Override public void endElement(String uri,String name,String qName) throws SAXException {
            if (depth == 3) {
                if (field != null) {
                    String value = text.toString();
                    if (metadata) published = unique(published,value);
                    else if (field.equals("name")) point.name = unique(point.name,value);
                    else if (field.equals("src")) point.source = unique(point.source,value);
                    else point.time = unique(point.time,value);
                }
                extensions = false; field = null;
            }
            if (depth == 2) { metadata = false; point = null; }
            depth--;
        }
    }

    static final class Edition {
        final long published;
        final List<Report> reports;

        private Edition(byte[] data, boolean bundled) throws IOException {
            Reader reader = new Reader();
            GpxCodec.parse(data,reader);
            if (!bundled && reader.nests == 0 && reader.count == null && (reader.routes || !reader.points.isEmpty()))
                throw new LocationsOnly();
            if (reader.points.size() > MAX_ROWS) throw new IOException("At most " + MAX_ROWS + " nest waypoints.");
            if (reader.routes) throw new IOException("Keep routes separate from nest reports.");
            if (bundled || reader.count != null) {
                if (!Integer.toString(reader.points.size()).equals(reader.count)) throw new IOException("Incomplete nest list.");
                published = instant(reader.published);
                if (published <= 0) throw new IOException("Invalid publication time.");
            } else published = 0;
            if (!bundled && reader.points.isEmpty()) throw new IOException("No nest reports found.");
            List<Report> rows = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            for (Point point : reader.points) {
                try {
                    Report report = new Report(point,bundled);
                    if (published > 0 && report.reported > published) throw new IOException("Report dated after publication.");
                    if (!ids.add(report.key)) throw new IOException("Duplicate species and coordinates.");
                    rows.add(report);
                } catch (IOException bad) { throw new IOException("Waypoint " + (rows.size()+1) + " · " + bad.getMessage()); }
            }
            reports = Collections.unmodifiableList(rows);
        }

        static Edition asset(byte[] data) throws IOException { return new Edition(data,true); }
        static Edition update(byte[] data, Edition previous, long now) throws IOException {
            Edition next = asset(data);
            if (next.published > now || previous != null && next.published < previous.published)
                throw new IOException("Invalid nest publication date.");
            if (previous != null && next.published == previous.published) {
                if (next.reports.size() != previous.reports.size()) throw new IOException("Conflicting edition.");
                for (int i = 0; i < next.reports.size(); i++)
                    if (!next.reports.get(i).same(previous.reports.get(i))) throw new IOException("Conflicting report.");
                return previous;
            }
            return next;
        }
    }

    private static String time(long value) { return java.time.Instant.ofEpochMilli(value).toString(); }
    private static String decimal(double coordinate) { return java.math.BigDecimal.valueOf(coordinate).stripTrailingZeros().toPlainString(); }

    static byte[] encode(List<Report> rows) throws IOException {
        if (rows.size() > MAX_ROWS) throw new IOException("The combined list exceeds " + MAX_ROWS + " reports.");
        StringBuilder xml = new StringBuilder("<gpx version=\"1.1\" creator=\"PGRazor\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:pg=\"")
            .append(NS).append("\">\n");
        for (Report r : rows) {
            if (r.bundled) throw new IOException("Cannot save published reports as imports.");
            xml.append("<wpt lat=\"").append(decimal(r.lat)).append("\" lon=\"").append(decimal(r.lon))
                .append("\"><time>").append(time(r.reported)).append("</time><name>").append(GpxCodec.escape(r.place))
                .append("</name><src>").append(GpxCodec.escape(r.source)).append("</src><extensions><pg:nest dex=\"")
                .append(r.dex).append("\" expires=\"").append(time(r.expires)).append("\"/></extensions></wpt>\n");
        }
        byte[] data = xml.append("</gpx>\n").toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_BYTES) throw new IOException("The combined GPX exceeds 2 MB.");
        return data;
    }

    static List<Report> visible(List<Report> release, List<Report> personal, long now) {
        Map<String,Report> live = new LinkedHashMap<>();
        for (Report r : personal) if (r.active(now)) live.put(r.key,r);
        for (Report r : release) if (r.active(now)) live.put(r.key,r);
        return new ArrayList<>(live.values());
    }

    static final class Import {
        final List<Report> changes = new ArrayList<>();
        final List<Report> merged;
        int inactive, duplicates, updates;

        Import(List<Report> release, List<Report> personal, List<Report> incoming, long now) throws IOException {
            Set<String> reserved = new HashSet<>();
            for (Report r : release) if (r.active(now)) reserved.add(r.key);
            Map<String,Report> next = new LinkedHashMap<>();
            for (Report r : personal) if (r.active(now)) next.put(r.key, r);
            for (Report r : incoming) {
                if (!r.active(now)) { inactive++; continue; }
                Report previous = next.get(r.key);
                if (reserved.contains(r.key) || previous != null && previous.reported >= r.reported) { duplicates++; continue; }
                if (previous != null) updates++;
                next.put(r.key,r);
                changes.add(r);
            }
            merged = Collections.unmodifiableList(new ArrayList<>(next.values()));
            if (merged.size() > MAX_ROWS) throw new IOException("The combined list exceeds " + MAX_ROWS + " reports.");
        }
    }
}
