package dev.pgrazor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import dev.pgrazor.RallyCatalog.Group;
import dev.pgrazor.RallyCatalog.Stop;
import dev.pgrazor.RallyCatalog.Tour;

public final class RallyCatalogTest {
    static void check(boolean result, String message) { if (!result) throw new AssertionError(message); }
    static void reject(String source) throws Exception {
        try { RallyCatalog.parse(source.getBytes(StandardCharsets.UTF_8)); throw new AssertionError("Bad feed accepted"); }
        catch (IOException expected) {}
    }
    private static SharedRoutes update(String xml,SharedRoutes previous,long now) throws Exception {
        return SharedRoutes.update(xml.getBytes(StandardCharsets.UTF_8),previous,now);
    }

    private static void testShared() throws Exception {
        String header = "<gpx version='1.1' xmlns='http://www.topografix.com/GPX/1/1' xmlns:p='urn:pgrazor:routes:1'>"
            + "<metadata><time>2026-10-01T00:00:00Z</time><extensions><p:library routes='1'/></extensions></metadata>";
        String route = "<rte><name>Tour</name><desc>City</desc><type>stamp</type><extensions>"
            + "<p:route id='city' points='2' starts='2026-10-01' ends='2026-10-03'/></extensions>"
            + "<rtept lat='1' lon='2'><name>A &amp; B</name></rtept><rtept lat='0' lon='0'/></rte>";
        String xml = header + route + "</gpx>";
        long now = java.time.Instant.parse("2026-10-02T12:00:00Z").toEpochMilli();
        SharedRoutes first = update(xml,null,now);
        Tour tour = first.tours.get(0);
        check(tour.all.stops.get(0).name.equals("A & B") && tour.all.stops.get(1).name.equals("Stop 2"),"Stop names");
        check(tour.listed(tour.start) && tour.listed(tour.end) && !tour.listed(tour.end.plusDays(1)),"Inclusive end");
        check(update(xml.replace("stamp","walk"),null,now).tours.get(0).rule.equals("walk"),"Walking route");
        check(update(xml.replace("T00","T01").replace("Tour","Corrected"),first,now).tours.get(0).name.equals("Corrected"),"Correction");
        for (String bad : new String[]{xml.replace("1' lon","91' lon"),xml.replace("lon='2'","lon='NaN'"),
            xml.replace("points='2'","points='3'"),xml.replace("routes='1'","routes='0'"),xml.replace("stamp","other"),
            xml.replace("10-03","09-30"),xml.replace("10-03","02-30"),xml.replace("T00","T99"),xml.replace("10-01T","10-04T"),
            xml.replace("routes:1","routes:2"),xml.replace("id='city'","id='?'"),xml.replace("<desc>City</desc>",""),
            xml.replace(route,route+route).replace("routes='1'","routes='2'"),xml.substring(0,xml.length()/2),
            "<!DOCTYPE gpx>"+xml,xml.replace("<name>Tour","<name>Extra</name><name>Tour")}) {
            try { update(bad,null,now); throw new AssertionError("Invalid GPX accepted"); }
            catch (IOException expected) {}
        }
        String empty = header.replace("routes='1'","routes='0'").replace("T00","T01") + "</gpx>";
        SharedRoutes withdrawn = update(empty,first,now);
        check(withdrawn.tours.isEmpty(),"Withdrawal");
        for (String bad : new String[]{xml,xml.replace("T00","T01")}) {
            try { update(bad,withdrawn,now); throw new AssertionError("Stale or conflicting GPX accepted"); }
            catch (IOException expected) {}
        }
    }
    public static void main(String[] args) throws Exception {
        byte[] data = Files.readAllBytes(Paths.get(args[0], "rallies.json"));
        RallyCatalog catalog = RallyCatalog.parse(data);
        int stops = 0, groups = 0, pairs = 0;
        for (Tour t : catalog.tours) {
            stops += t.all.stops.size();
            groups += t.groups.size();
            check(new GpxRoute(t.routeName(t.all), t.all.points()).size() == t.all.stops.size(), "Invalid draft");
            if (t.start != null) check(t.listed(t.start) && !t.listed(t.start.minusDays(1)), "Start date");
            if (t.end != null) check(t.listed(t.end) && !t.listed(t.end.plusDays(1)), "End date");
            if (!t.rule.equals("pairs")) continue;
            for (Group g : t.groups) {
                Group pair = g.closestPair(35.68, 139.76);
                if (g.stops.size() < 2) { check(pair == null, "One stamp cannot form a pair"); continue; }
                check(g.stops.containsAll(pair.stops) && pair.stops.size() == 2, "Mixed prefectures");
                check(pair.stops.get(0) != pair.stops.get(1), "Repeated stop");
                pairs++;
            }
        }
        check(catalog.updated.equals(LocalDate.parse("2026-12-11")) && catalog.tours.size() == 8 && stops == 524, "Review changed snapshot");
        byte[] shared = Files.readAllBytes(Paths.get(args[0],"community.gpx"));
        SharedRoutes edition = SharedRoutes.update(shared,null,System.currentTimeMillis());
        List<Tour> local = edition.tours;
        List<GpxRoute> drafts = GpxCodec.read(new ByteArrayInputStream(shared),"GPX");
        check(drafts.size() == local.size(),"GPX route count");
        for (int i = 0; i < local.size(); i++) {
            Tour t = local.get(i);
            check(t.community() && drafts.get(i).name.equals(t.name)
                && Arrays.deepEquals(drafts.get(i).points(),t.all.points()),"GPX compatibility");
        }
        check(SharedRoutes.update(shared,edition,edition.published) == edition,"Stable cached library");
        testShared();
        Stop isolated = new Stop("A", "", 0, -.01), b = new Stop("B", "", 0, .011), c = new Stop("C", "", 0, .012);
        Group g = new Group("fixture", Arrays.asList(isolated, b, c));
        check(g.closestPair(0, 0).stops.equals(Arrays.asList(b, c)), "Shortest two-leg trip beats nearest first");
        check(new Group("", Arrays.asList(b)).closestPair(0, 0) == null, "Single stop");
        String source = new String(data, StandardCharsets.UTF_8);
        reject(source.replace("godex-rallies", "unknown"));
        reject(source.replace("3.1567643", "91"));
        reject(source.replace("3.1567643", "null"));
        reject(source.replace("2026-12-11", "2026-02-30"));
        reject(source.replace("2029-09-11", "2025-09-11"));
        reject(source.replace("tokyo-koto", "tokyo-minato"));
        reject(source.substring(0, source.length()/2));
        reject("{\"format\":\"godex-rallies\",\"version\":1,\"updated\":\"2026-01-01\",\"rallies\":[]}");
        try { RallyCatalog.read(new ByteArrayInputStream(new byte[RallyCatalog.MAX_BYTES + 1])); throw new AssertionError("Oversized feed accepted"); }
        catch (IOException expected) {}
        System.out.println("PASS GO Dex " + catalog.updated + " · " + catalog.tours.size() + " rallies · " + stops
            + " stops · " + groups + " groups · " + pairs + " prefectures with pairs · " + local.size() + " additional routes");
    }
}
