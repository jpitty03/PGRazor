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
        pin("90 -180",90,-180);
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

        check(MapProjection.inside(1.01, .5, true),"dateline");
        check(!MapProjection.inside(1.01, .5, false),"outside world");
        check(!MapProjection.inside(.5, -.01, true) && !MapProjection.inside(.5, 1.01, true),"outside poles");
        check(MapProjection.inside(0,1,false),"edge");

        MapTileRetry retry = new MapTileRetry();
        check(retry.next("a")==0,"new tile");
        long time=100;
        for(long delay : new long[]{2000,8000,30000}) {
            retry.fail("a",time,true);
            time+=delay;
            check(retry.next("a")==time,"backoff");
        }
        retry.fail("a",time,true);
        check(retry.next("a")==Long.MAX_VALUE,"bounded retries");
        retry.fail("b",time,false);
        check(retry.next("b")==Long.MAX_VALUE,"permanent failure");
        retry.retain(Collections.singleton("b"));
        check(retry.next("a")==0 && retry.next("b")==Long.MAX_VALUE,"prune old viewport");
        retry.reset();
        check(retry.next("b")==0,"manual retry");
        retry.fail("b",0,true);
        retry.success("b");
        check(retry.next("b")==0,"success");
        check(MapTileRetry.retryDelay(" 30 ",0,0)==30000,"seconds");
        check(MapTileRetry.retryDelay("date",120000,1000)==119000,"date");
        check(MapTileRetry.retryDelay(null,0,0)==60000,"fallback");
        check(MapTileRetry.retryDelay("9999999999",0,0)==3600000,"bounded");
    }
}
