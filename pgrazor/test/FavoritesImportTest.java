package dev.pgrazor;

import java.util.List;

/** Offline checks of FavoritesImport's formats. Run with: java -cp <classes> dev.pgrazor.FavoritesImportTest */
public final class FavoritesImportTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static boolean near(double a, double b) { return Math.abs(a - b) < 1e-9; }
    private static FavoritesImport.Row only(FavoritesImport.Result r, int i) { return r.rows.get(i); }

    public static void main(String[] args) {
        // The user's example: header, trailing empty folder column.
        FavoritesImport.Result r = FavoritesImport.parse("name,lat,lng,folder\nHOME,34.040426,-117.920791,\nHome Pokestop,34.040173,-117.919670,\n");
        check(r.rows.size() == 2 && r.skipped == 0, "example rows");
        check(only(r, 0).name.equals("HOME") && near(only(r, 0).latitude, 34.040426) && near(only(r, 0).longitude, -117.920791) && only(r, 0).folder.isEmpty(), "example row 1");
        check(only(r, 1).name.equals("Home Pokestop") && near(only(r, 1).longitude, -117.919670), "example row 2");

        // Different header names and order, quoted name with a comma, folder, CRLF, BOM.
        r = FavoritesImport.parse("﻿Longitude,Latitude,Title,Group\r\n-117.9,34.1,\"Park, north gate\",Parks\r\n");
        check(r.rows.size() == 1 && only(r, 0).name.equals("Park, north gate") && only(r, 0).folder.equals("Parks")
            && near(only(r, 0).latitude, 34.1) && near(only(r, 0).longitude, -117.9), "aliased header");

        // A single coordinates column.
        r = FavoritesImport.parse("name,coordinates\nTower,\"48.858370, 2.294481\"\n");
        check(r.rows.size() == 1 && near(only(r, 0).latitude, 48.85837) && near(only(r, 0).longitude, 2.294481), "coordinates column");

        // Tab separated with decimal commas, and semicolons.
        r = FavoritesImport.parse("name\tlat\tlng\nBerlin\t52,520008\t13,404954\n");
        check(r.rows.size() == 1 && near(only(r, 0).latitude, 52.520008), "tsv decimal comma");
        r = FavoritesImport.parse("name;lat;lng\nWien;48,2082;16,3738\n");
        check(r.rows.size() == 1 && near(only(r, 0).longitude, 16.3738), "semicolon decimal comma");

        // No header: name first, coordinates first, lng/lat swapped, extra folder text.
        r = FavoritesImport.parse("HOME,34.040426,-117.920791,Spots\n34.5,-117.5,Other\n-117.25,34.25,Swapped\n");
        check(r.rows.size() == 3, "headerless rows " + r.rows.size());
        check(only(r, 0).name.equals("HOME") && only(r, 0).folder.equals("Spots"), "headerless name + folder");
        check(only(r, 1).name.equals("Other") && near(only(r, 1).latitude, 34.5), "headerless coords first");
        check(near(only(r, 2).latitude, 34.25) && near(only(r, 2).longitude, -117.25), "headerless lng,lat swapped");

        // Loose lines and links; bad rows are counted, blank and # lines ignored.
        r = FavoritesImport.parse("# my places\nHome: 34.04, -117.92\n\nhttps://maps.google.com/?q=40.7580,-73.9855\nnot a place\n");
        check(r.rows.size() == 2 && r.skipped == 1, "loose lines " + r.rows.size() + "/" + r.skipped);
        check(only(r, 0).name.equals("Home") && near(only(r, 0).latitude, 34.04), "loose named");
        check(only(r, 1).name.equals("Place 2") && near(only(r, 1).longitude, -73.9855), "link gets a default name");

        // Header rows with invalid coordinates are skipped; names are cut to 40 characters.
        r = FavoritesImport.parse("name,lat,lng\nBad,95,10\nZero,0,0\n" + "x".repeat(60) + ",1.5,2.5\n,3.5,4.5\n");
        check(r.rows.size() == 2 && r.skipped == 2, "invalid rows " + r.rows.size() + "/" + r.skipped);
        check(only(r, 0).name.length() == FavoritesImport.TEXT_LIMIT, "name cut");
        check(FavoritesImport.text("x".repeat(39) + "🌳").equals("x".repeat(39)), "do not split an emoji");
        check(only(r, 1).name.equals("Place 2"), "empty name gets a default");

        r = FavoritesImport.parse("<gpx><rte><rtept lat='1' lon='2'/><rtept lat='3' lon='4'><name>Station</name></rtept></rte></gpx>");
        check(r.rows.size() == 2 && only(r, 1).name.equals("Station"), "route point fallback");
        r = FavoritesImport.parse("<gpx><rtept lat='1' lon='2'/><wpt lat='3' lon='4'/></gpx>");
        check(r.rows.size() == 1 && near(only(r, 0).latitude, 3), "prefer waypoints in mixed files");

        // GPX waypoints.
        r = FavoritesImport.parse("<?xml version=\"1.0\"?><gpx><wpt lat=\"34.1\" lon=\"-117.2\"><name>Gym &amp; Stop</name></wpt>"
            + "<wpt lon='10.5' lat='45.5'/><trk><trkpt lat=\"1\" lon=\"1\"/></trk></gpx>");
        check(r.rows.size() == 2 && only(r, 0).name.equals("Gym & Stop") && near(only(r, 1).latitude, 45.5), "gpx");
        // A self-closing waypoint followed by a named one stays two places.
        r = FavoritesImport.parse("<gpx><wpt lat=\"34.1\" lon=\"-117.2\"/><wpt lat=\"35.1\" lon=\"-118.2\"><name>Second</name></wpt></gpx>");
        check(r.rows.size() == 2 && only(r, 0).name.equals("Place 1") && near(only(r, 0).latitude, 34.1)
            && only(r, 1).name.equals("Second") && near(only(r, 1).latitude, 35.1), "gpx self-closing then named");

        // KML placemarks with folders (KML writes lng,lat).
        r = FavoritesImport.parse("<kml><Document><name>Doc</name><Folder><name>Raids</name>"
            + "<Placemark><name>Big gym</name><Point><coordinates>-117.92,34.04,0</coordinates></Point></Placemark>"
            + "</Folder><Placemark><name><![CDATA[Loose]]></name><Point><coordinates>2.29,48.85</coordinates></Point></Placemark>"
            + "<Placemark><name>Path</name><LineString><coordinates>1,1 2,2</coordinates></LineString></Placemark></Document></kml>");
        check(r.rows.size() == 2 && r.skipped == 1, "kml rows " + r.rows.size() + "/" + r.skipped);
        check(only(r, 0).name.equals("Big gym") && only(r, 0).folder.equals("Raids") && near(only(r, 0).latitude, 34.04), "kml folder");
        check(only(r, 1).name.equals("Loose") && only(r, 1).folder.isEmpty() && near(only(r, 1).longitude, 2.29), "kml top level");

        // A comment line before the header does not hide it (semicolons, decimal commas, lng before lat).
        r = FavoritesImport.parse("# exported places\nname;lng;lat\nWien;16,3738;48,2082\n");
        check(r.rows.size() == 1 && near(only(r, 0).latitude, 48.2082) && near(only(r, 0).longitude, 16.3738), "comment before header");

        // KML: a name whose lowercase is longer ("İ"), and empty self-closing tags.
        r = FavoritesImport.parse("<kml><Folder><name>Türkiye</name><Folder/>"
            + "<Placemark><name>İstanbul İİİ</name><Point><coordinates>28.97,41.0</coordinates></Point></Placemark></Folder>"
            + "<Placemark/><Placemark><name>Last</name><Point><coordinates>2.0,1.0</coordinates></Point></Placemark></kml>");
        check(r.rows.size() == 2 && r.skipped == 0, "kml unicode rows " + r.rows.size() + "/" + r.skipped);
        check(only(r, 0).name.equals("İstanbul İİİ") && only(r, 0).folder.equals("Türkiye") && near(only(r, 0).latitude, 41.0), "kml unicode");
        check(only(r, 1).name.equals("Last") && only(r, 1).folder.isEmpty() && near(only(r, 1).latitude, 1.0), "kml after empty placemark");

        // Nothing usable.
        r = FavoritesImport.parse("");
        check(r.rows.isEmpty() && r.skipped == 0, "empty");
        List<String> f = FavoritesImport.split("a,\"b \"\"q\"\"\",,c", ',');
        check(f.size() == 4 && f.get(1).equals("b \"q\"") && f.get(2).isEmpty(), "quoted split");

        System.out.println("PASS: FavoritesImport formats");
    }
}
