package dev.pgrazor;

import java.util.Collections;

public class MapResilienceTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void pin(String text, double lat, double lon) {
        double[] point = MapQuery.point(text);
        check(point != null && point[0] == lat && point[1] == lon, text);
    }

    private static void reject(String text) {
        try { MapQuery.point(text); throw new AssertionError("Accepted " + text); }
        catch (IllegalArgumentException expected) { }
    }

    public static void main(String[] args) {
        pin(" 35.71; −139.25 ",35.71,-139.25);
        pin("https://www.google.com/maps/place/40.7128,-74.0060/@40.7128,-74.0100,17z",40.7128,-74.006);
        pin("geo:0,0?z=12&q=35.7%2C139.4%28Park%29",35.7,139.4);
        reject("geo:0,0?z=12&q=Berlin");
        pin("90 -180",90,-180);
        pin("10 20",10,20);
        check(MapQuery.point("111 20")==null,"Stockholm postal code");
        pin("https://www.openstreetmap.org/?mlon=-12&zoom=15&mlat=10#map=13/20/32",10,-12);
        reject("https://www.openstreetmap.org/?mlon=190&mlat=10#map=13/20/32");
        pin("geo:0,0?q=12.3%2C-45.6(Park)",12.3,-45.6);
        pin("geo:10,20;u=5",10,20);
        pin("https://maps.google.com/@1,2,12z/data=!3d35.7!4d139.4!16s",35.7,139.4);
        pin("https://maps.apple.com/?ll=0,0&q=2,3",2,3);
        pin("https://www.openstreetmap.org/?mlat=10&mlon=-12#map=13/20/32",10,-12);
        pin("https://maps.google.com/?q=5%2C+-3",5,-3);
        pin("https://www.openstreetmap.org/#map=14/20.1/-3.4",20.1,-3.4);
        pin("https://maps.google.com/?api=1&destination=4%2c5",4,5);
        check(MapQuery.point("10 Downing Street, London")==null,"regular address");
        check(MapQuery.point("90210")==null,"postal code");
        for(String text : new String[]{"91,0", "10,181", "1,2,3", "1,", "https://maps.app.goo.gl/short",
                "https://example.org/?q=999,20", "geo:0,0?q=Berlin", "geo:0,0?Q=Berlin"}) reject(text);

    }
}
