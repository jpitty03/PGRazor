package dev.pgrazor;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.ext.DefaultHandler2;

import dev.pgrazor.RallyCatalog.Group;
import dev.pgrazor.RallyCatalog.Stop;
import dev.pgrazor.RallyCatalog.Tour;

/** A complete GPX edition. Each route stays readable by ordinary GPX readers. */
final class SharedRoutes {
    private static final String GPX = "http://www.topografix.com/GPX/1/1", PG = "urn:pgrazor:routes:1";
    private static final int MAX_ROUTES = 100, MAX_STOPS = 10000;
    final List<Tour> tours;
    final long published;

    private SharedRoutes(Reader reader) throws IOException {
        tours = Collections.unmodifiableList(reader.routes);
        published = reader.time;
        if (published <= 0 || !Integer.toString(tours.size()).equals(reader.count))
            throw new IOException("Incomplete route library.");
    }

    static SharedRoutes update(byte[] data, SharedRoutes previous, long now) throws IOException {
        Reader reader = new Reader();
        GpxCodec.parse(data,reader);
        SharedRoutes next = new SharedRoutes(reader);
        if (next.published > now || previous != null && next.published < previous.published)
            throw new IOException("Invalid route publication date.");
        if (previous != null && next.published == previous.published) {
            if (!next.same(previous)) throw new IOException("Conflicting route publication.");
            return previous;
        }
        return next;
    }

    private boolean same(SharedRoutes other) {
        if (tours.size() != other.tours.size()) return false;
        for (int i = 0; i < tours.size(); i++) {
            Tour a = tours.get(i), b = other.tours.get(i);
            if (!a.id.equals(b.id) || !a.name.equals(b.name) || !a.place.equals(b.place) || !a.rule.equals(b.rule)
                || !java.util.Objects.equals(a.start,b.start) || !java.util.Objects.equals(a.end,b.end)
                || a.all.stops.size() != b.all.stops.size()) return false;
            for (int j = 0; j < a.all.stops.size(); j++) {
                Stop s = a.all.stops.get(j), t = b.all.stops.get(j);
                if (s.lat != t.lat || s.lon != t.lon || !s.name.equals(t.name)) return false;
            }
        }
        return true;
    }

    private static final class Reader extends DefaultHandler2 {
        final List<Tour> routes = new ArrayList<>();
        final Set<String> ids = new HashSet<>();
        final String[] stack = new String[6];
        final StringBuilder text = new StringBuilder();
        int depth, total;
        long time;
        String count, id, size, name, place, type, label;
        LocalDate start, end;
        List<Stop> stops;
        double[] point;

        private static void require(boolean valid) throws SAXException {
            if (!valid) throw new SAXException("Invalid shared GPX library.");
        }

        @Override public void startDTD(String name,String publicId,String systemId) throws SAXException {
            throw new SAXException("DOCTYPE is not supported.");
        }

        @Override public void startElement(String uri,String tag,String qName,Attributes attrs) throws SAXException {
            require(depth < stack.length);
            String parent = depth == 0 ? "" : stack[depth-1];
            stack[depth++] = tag;
            text.setLength(0);
            require(("extensions".equals(parent) ? PG : GPX).equals(uri));
            switch (parent) {
                case "": require(tag.equals("gpx") && "1.1".equals(attrs.getValue("version"))); break;
                case "gpx":
                    if (tag.equals("metadata")) { require(time == 0 && count == null && routes.isEmpty()); break; }
                    require(tag.equals("rte") && count != null && routes.size() < MAX_ROUTES);
                    id = size = name = place = type = null;
                    start = end = null;
                    stops = new ArrayList<>();
                    break;
                case "metadata": require(tag.equals("time") || tag.equals("extensions")); break;
                case "extensions":
                    if (stack[1].equals("metadata")) {
                        require(tag.equals("library") && count == null);
                        count = attrs.getValue("routes");
                        require(count != null);
                    } else {
                        require(tag.equals("route") && id == null);
                        id = attrs.getValue("id"); size = attrs.getValue("points");
                        require(id != null && id.matches("[a-z0-9-]{1,80}") && ids.add(id));
                        try {
                            if (attrs.getValue("starts") != null) start = LocalDate.parse(attrs.getValue("starts"));
                            if (attrs.getValue("ends") != null) end = LocalDate.parse(attrs.getValue("ends"));
                        } catch (DateTimeParseException bad) { throw new SAXException("Invalid route dates."); }
                        require(start == null || end == null || !end.isBefore(start));
                    }
                    break;
                case "rte":
                    if (tag.equals("rtept")) {
                        require(stops.size() < GpxCodec.MAX_POINTS && ++total <= MAX_STOPS);
                        try { point = GpxCodec.coordinate(attrs.getValue("lat"),attrs.getValue("lon")); }
                        catch (IOException bad) { throw new SAXException(bad.getMessage()); }
                        label = null;
                    } else require(tag.equals("name") || tag.equals("desc") || tag.equals("type") || tag.equals("extensions"));
                    break;
                case "rtept": require(tag.equals("name")); break;
                default: throw new SAXException("Unexpected GPX element.");
            }
        }

        @Override public void characters(char[] chars,int offset,int length) throws SAXException {
            require(text.length() + length <= 512);
            text.append(chars,offset,length);
        }

        private String value(String old,int limit) throws SAXException {
            String s = text.toString().trim();
            require(old == null && !s.isEmpty() && s.length() <= limit);
            for (int i = 0; i < s.length(); i++)
                require(!Character.isISOControl(s.charAt(i)) && Character.getType(s.charAt(i)) != Character.FORMAT);
            return s;
        }

        @Override public void endElement(String uri,String tag,String qName) throws SAXException {
            depth--;
            switch (tag) {
                case "time":
                    require(time == 0);
                    try { time = Instant.parse(value(null,20)).toEpochMilli(); }
                    catch (DateTimeParseException bad) { throw new SAXException("Invalid publication time."); }
                    require(time > 0);
                    break;
                case "desc": place = value(place,160); break;
                case "type": type = value(type,8); break;
                case "name":
                    if (depth == 2) name = value(name,GpxRoute.NAME_LIMIT);
                    else label = value(label,180);
                    break;
                case "rtept":
                    try { stops.add(new Stop(label == null ? "Stop " + (stops.size()+1) : label,"",point[0],point[1])); }
                    catch (IOException bad) { throw new SAXException(bad.getMessage()); }
                    break;
                case "rte":
                    require(id != null && name != null && place != null && ("walk".equals(type) || "stamp".equals(type)));
                    require(!stops.isEmpty() && Integer.toString(stops.size()).equals(size));
                    routes.add(new Tour(id,name,place,type.equals("walk") ? "walk" : "community","",start,end,
                        Collections.singletonList(new Group("",stops))));
                    break;
            }
            text.setLength(0);
        }
    }
}
