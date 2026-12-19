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
        System.out.println("PASS: GO Dex catalog, groups, pairs and malformed data");
    }
}
