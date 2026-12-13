package dev.pgrazor;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import dev.pgrazor.NestCatalog.Report;

public final class NestCatalogTest {
    private static final String HEADER = NestCatalog.HEADER + "\n";
    private static final String ROW = "415,12.12345678,-0.00000001,2026-12-01T01:20Z,2026-12-14T00:00:01Z,\"Test, \"\"Park\"\"\",Fixture";
    private static final long NOW = Instant.parse("2026-12-04T12:00:00Z").toEpochMilli();
    private static int checks;

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }

    private static void reject(String input, String why) throws IOException {
        try { NestCatalog.parse(input,false); throw new AssertionError("Accepted " + why); }
        catch (IOException expected) { checks++; }
    }

    private static void reject(byte[] bytes) throws IOException {
        try { NestCatalog.read(new ByteArrayInputStream(bytes),false); throw new AssertionError("Bad file accepted"); }
        catch (IOException expected) { checks++; }
    }

    public static void main(String[] args) throws Exception {
        List<Report> release = NestCatalog.parse("\ufeff" + HEADER + ROW + "\r\n",true);
        Report r = release.get(0);
        check(r.bundled && r.dex == 415 && r.place.equals("Test, \"Park\"") && r.source.equals("Fixture"), "metadata");
        check(!r.active(r.reported-1) && r.active(r.reported) && r.active(r.expires-1) && !r.active(r.expires), "inclusive start, exclusive end");
        check(NestCatalog.parse(HEADER,true).isEmpty(), "explicit empty release");
        try { NestCatalog.parse(ROW,true); throw new AssertionError("Missing release header"); }
        catch (IOException expected) { checks++; }
        reject("", "empty"); reject(HEADER,"header only"); reject("415,12,13","missing source and dates");
        for (String bad : new String[]{"NaN","Infinity","91","1e1","-91","1.123456789","12.2.4"})
            reject(ROW.replace("12.12345678",bad),"latitude");
        reject(ROW.replace("-0.00000001","181"),"longitude");
        for (String bad : new String[]{"0","1026","-415","Combee"}) reject(ROW.replace("415",bad),"species");
        reject(ROW.replace("12-01","02-30"),"date");
        reject(ROW.replace("12-01","12-15"),"reversed interval");
        reject(ROW.replace("01:20Z","24:60Z"),"time");
        reject(ROW.replace("01:20Z","01:20"),"missing UTC");
        reject(ROW.replace("Fixture",""),"source");
        reject(ROW.replace("Fixture","=cmd"),"formula");
        reject(ROW.replace("Fixture","A\u202EB"),"direction override");
        reject(ROW.replace("Fixture","\"unfinished"),"quotes");
        reject(ROW + "\n" + ROW,"duplicate");
        try { NestCatalog.parse(HEADER + ROW + "\n25,1,2",false); throw new AssertionError("Partial list"); }
        catch (IOException bad) { check(bad.getMessage().startsWith("Line 3"),"line number for failed import"); }
        reject(new byte[]{(byte)0xff}); reject(new byte[NestCatalog.MAX_BYTES+1]);
        StringBuilder tooMany = new StringBuilder();
        for (int i=0; i<=NestCatalog.MAX_ROWS; i++)
            tooMany.append(ROW.replace("12.12345678","0."+ (10000+i))).append('\n');
        reject(tooMany.toString(),"row limit");

        List<Report> personal = NestCatalog.parse(ROW.replace("415","25"),false);
        byte[] bytes = NestCatalog.encode(personal);
        List<Report> saved = NestCatalog.read(new ByteArrayInputStream(bytes),false);
        check(!saved.get(0).bundled && saved.get(0).key.equals(personal.get(0).key)
            && saved.get(0).place.equals(r.place) && saved.get(0).expires == r.expires, "import round trip");
        check(Arrays.equals(bytes,NestCatalog.encode(saved)), "stable output");
        try { NestCatalog.encode(release); throw new AssertionError("Saved release as personal"); }
        catch (IOException expected) { checks++; }
        List<Report> incoming = NestCatalog.parse(HEADER + ROW + "\n" + ROW.replace("415","25").replace("12-01","12-02")
            + "\n" + ROW.replace("415","52") + "\n" + ROW.replace("415","53").replace("12-14","12-03")
            + "\n" + ROW.replace("415","54").replace("12-01","12-05"),false);
        NestCatalog.Import preview = new NestCatalog.Import(release,personal,incoming,NOW);
        check(preview.inactive == 2 && preview.duplicates == 1 && preview.updates == 1 && preview.changes.size() == 2,"review");
        check(preview.merged.size() == 2 && preview.merged.get(0).reported > personal.get(0).reported,"newer report replaces old");
        check(new NestCatalog.Import(release,preview.merged,personal,NOW).changes.isEmpty(),"older rows skipped");
        check(NestCatalog.visible(release,preview.merged,NOW).size() == 3,"all sources");
        check(NestCatalog.visible(release,incoming,NOW).get(0).bundled,"release wins exact overlap");
        check(NestCatalog.visible(release,incoming,r.expires).isEmpty(),"expiry");
        check(NestCatalog.visible(release,Collections.emptyList(),r.expires-1).size() == 1,"clearing keeps release");
        try (InputStream in = Files.newInputStream(Paths.get(args[0]))) {
            List<Report> actual = NestCatalog.read(in,true);
            System.out.println(checks + " nest checks passed. Release list validated (" + actual.size() + " reports).");
        }
    }
}
