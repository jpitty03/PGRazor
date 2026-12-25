package dev.pgrazor;

import java.util.Collections;

public class MapResilienceTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) {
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
