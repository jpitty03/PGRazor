package dev.pgrazor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import dev.pgrazor.NestCatalog.Edition;
import dev.pgrazor.NestCatalog.Report;

public final class NestCatalogTest {
    private static final String ROOT = "<gpx version=\"1.1\" creator=\"Tests\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:n=\"urn:pgrazor:nests:1\">";
    private static final String POINT = "<wpt lat=\"12.12345678\" lon=\"-0.00000001\"><time>2026-12-01T01:20:00Z</time>"
        + "<name>Test &amp; &lt;Park&gt;</name><src>Fixture</src><extensions>"
        + "<n:nest dex=\"415\" expires=\"2026-12-14T00:00:01Z\"/></extensions></wpt>";
    private static final long NOW = Instant.parse("2026-12-04T12:00:00Z").toEpochMilli();
    private static int checks;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }

    private static String edition(String points, int count, String time) {
        return ROOT + "<metadata><time>" + time + "</time><extensions><n:catalog count=\"" + count
            + "\"/></extensions></metadata>" + points + "</gpx>";
    }

    private static byte[] bytes(String xml) { return xml.getBytes(StandardCharsets.UTF_8); }
    private static List<Report> personal(String points) throws IOException {
        return NestCatalog.read(new ByteArrayInputStream(bytes(ROOT + points + "</gpx>")));
    }
    private static void reject(String points) throws IOException {
        try { personal(points); throw new AssertionError("Bad waypoints accepted"); }
        catch (IOException expected) { checks++; }
    }
    private static void rejectUpdate(String xml, Edition previous) throws IOException {
        try { Edition.update(bytes(xml),previous,NOW); throw new AssertionError("Bad publication accepted"); }
        catch (IOException expected) { checks++; }
    }

    public static void main(String[] args) throws Exception {
        String xml = edition(POINT,1,"2026-12-02T03:04:05Z");
        Edition first = Edition.update(bytes(xml),null,NOW);
        List<Report> release = first.reports;
        Report r = release.get(0);
        check(r.bundled && r.dex == 415 && r.place.equals("Test & <Park>") && r.source.equals("Fixture"), "metadata");
        check(!r.active(r.reported-1) && r.active(r.reported) && r.active(r.expires-1) && !r.active(r.expires), "date bounds");
        check(!NestCatalog.read(new ByteArrayInputStream(bytes(xml))).get(0).bundled,"copies stay personal");
        check(GpxCodec.read(new ByteArrayInputStream(bytes(xml)),"test").get(0).size() == 1,"ordinary GPX reader");
        check(Edition.update(bytes("\ufeff"+xml),first,NOW) == first,"unchanged refresh");
        rejectUpdate(xml.replace("Fixture","Conflict"),first);
        rejectUpdate(xml.replace("12-02","12-05"),first);
        rejectUpdate(xml.replace("12-02","11-30"),null);
        rejectUpdate(xml.replace("count=\"1","count=\"2"),null);
        rejectUpdate(xml.replace("nests:1","nests:2"),null);
        rejectUpdate(xml.replace(POINT,""),first);
        rejectUpdate(ROOT + POINT + "</gpx>",first);
        rejectUpdate("<!DOCTYPE gpx>" + xml,null);
        rejectUpdate(xml.substring(0,xml.length()-3),first);
        rejectUpdate(xml.replace("<gpx ","<other ").replace("</gpx>","</other>"),null);
        rejectUpdate(xml.replace("<name>","<name>Hidden</name><name>"),null);
        rejectUpdate(xml.replace("<src>","<src><name/>"),null);
        rejectUpdate(xml.replace(POINT,"<rte/>"+POINT),null);
        String empty = edition("",0,"2026-12-04T12:00:00Z");
        Edition withdrawal = Edition.update(bytes(empty),first,NOW);
        check(withdrawal.reports.isEmpty(),"intentional withdrawal");
        rejectUpdate(xml,withdrawal);
        check(NestCatalog.visible(withdrawal.reports,personal(POINT),NOW).size() == 1,"imports survive withdrawal");
        rejectUpdate(empty.replace("12:00:00","12:00:01"),withdrawal);
        for (String ordinary : new String[]{"<wpt lat=\"1\" lon=\"2\"/>","<rte/>","<trk/>"}) {
            try { personal(ordinary); throw new AssertionError("Guessed nest"); }
            catch (NestCatalog.LocationsOnly expected) { checks++; }
            reject(POINT + ordinary);
        }
        reject(""); reject(POINT + POINT);
        for (String bad : new String[]{"NaN","Infinity","91","1e1","-91","1.123456789","12.2.4"})
            reject(POINT.replace("12.12345678",bad));
        reject(POINT.replace("-0.00000001","181"));
        for (String bad : new String[]{"0","1026","-415","Combee"}) reject(POINT.replace("415",bad));
        reject(POINT.replace("12-01","02-30"));
        reject(POINT.replace("12-01","12-15"));
        reject(POINT.replace("01:20","24:60"));
        reject(POINT.replace("00Z","00"));
        reject(POINT.replace("Fixture",""));
        reject(POINT.replace("Fixture","A\u202EB"));
        reject(POINT.replace("<src>Fixture</src>",""));
        reject(POINT.replace(" expires="," unknown="));
        try { NestCatalog.read(new ByteArrayInputStream(new byte[NestCatalog.MAX_BYTES+1])); throw new AssertionError("size"); }
        catch (IOException expected) { checks++; }
        StringBuilder many = new StringBuilder();
        for (int i=0; i<NestCatalog.MAX_ROWS; i++)
            many.append(POINT.replace("12.12345678","0."+ (10000+i)));
        check(personal(many.toString()).size() == NestCatalog.MAX_ROWS,"full directory");
        reject(many + POINT);
        List<Report> personal = personal(POINT.replace("415","25"));
        byte[] data = NestCatalog.encode(personal);
        List<Report> saved = NestCatalog.read(new ByteArrayInputStream(data));
        check(!saved.get(0).bundled && saved.get(0).key.equals(personal.get(0).key)
            && saved.get(0).place.equals(r.place) && saved.get(0).expires == r.expires, "import round trip");
        check(Arrays.equals(data,NestCatalog.encode(saved)), "stable output");
        try { NestCatalog.encode(release); throw new AssertionError("Saved release as personal"); }
        catch (IOException expected) { checks++; }
        List<Report> incoming = personal(POINT + POINT.replace("415","25").replace("12-01","12-02")
            + POINT.replace("415","52") + POINT.replace("415","53").replace("12-14","12-03")
            + POINT.replace("415","54").replace("12-01","12-05"));
        NestCatalog.Import preview = new NestCatalog.Import(release,personal,incoming,NOW);
        check(preview.inactive == 2 && preview.duplicates == 1 && preview.updates == 1 && preview.changes.size() == 2,"review");
        check(preview.merged.size() == 2 && preview.merged.get(0).reported > personal.get(0).reported,"newer report replaces old");
        check(new NestCatalog.Import(release,preview.merged,personal,NOW).changes.isEmpty(),"older rows skipped");
        check(NestCatalog.visible(release,preview.merged,NOW).size() == 3,"all sources");
        check(NestCatalog.visible(release,incoming,NOW).get(0).bundled,"release wins exact overlap");
        check(NestCatalog.visible(release,incoming,r.expires).isEmpty(),"expiry");
        check(NestCatalog.visible(release,Collections.emptyList(),r.expires-1).size() == 1,"clearing keeps release");
        check(NestCatalog.freshnessLabel(first.published,"Up to date").equals("Published list · 2026-12-02 · Up to date"),"freshness shows publication date");
        check(NestCatalog.freshnessLabel(0,"Up to date").equals("Up to date"),"freshness without published list is status only");
        check(NestCatalog.freshnessLabel(first.published,null).equals("Published list · 2026-12-02"),"freshness without status");
        check(NestCatalog.freshnessLabel(0,null).isEmpty(),"freshness empty");
        check(NestCatalog.freshnessLabel(first.published,"  Saved copy  ").equals("Published list · 2026-12-02 · Saved copy"),"freshness trims status");
        Edition actual = Edition.update(Files.readAllBytes(Paths.get(args[0])),null,System.currentTimeMillis());
        System.out.println(checks + " nest GPX checks passed. Release list validated (" + actual.reports.size() + " reports).");
    }
}
