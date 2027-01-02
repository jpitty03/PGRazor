package dev.pgrazor;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

public final class FeedReadsTest {
    static long now;
    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    private static void cache() throws Exception {
        FeedReads reads = new FeedReads();
        AtomicInteger calls = new AtomicInteger();
        java.util.concurrent.Callable<JSONObject> load = () -> new JSONObject().put("number", calls.incrementAndGet());
        FeedReads.Reply a = reads.read("a", 15, () -> now, load);
        a.json().put("number", 1000);
        check(reads.read("a", 15, () -> now, load).json().getInt("number") == 1, "independent JSON");
        reads.read("other filters", 15, () -> now, load);
        check(calls.get() == 2, "never reuse different filters");
        now = 15000;
        reads.read("a", 15, () -> now, load);
        check(calls.get() == 3, "exact expiry");
        try {
            reads.read("bad", 30, () -> now, () -> { throw new IOException(); });
            throw new AssertionError("expected failure");
        } catch (IOException expected) {}
        reads.read("bad", 30, () -> now, load);
        check(calls.get() == 4, "failures are not cached");
        for (int i=0; i<7; i++) reads.read("key"+i,30,()->now,load);
        reads.read("key0",30,()->now,load);
        check(calls.get() == 12, "bounded cache");
    }

    private static void concurrent(boolean retire, boolean fail) throws Exception {
        FeedReads reads = new FeedReads();
        CountDownLatch start = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        java.util.concurrent.Callable<FeedReads.Reply> query = () -> reads.read("same", 15, () -> now, () -> {
            calls.incrementAndGet();
            start.countDown();
            check(release.await(4, TimeUnit.SECONDS), "release");
            if (fail) throw new IOException("test");
            return new JSONObject().put("refresh_seconds", 50);
        });
        FutureTask<FeedReads.Reply> first = new FutureTask<>(query), second = new FutureTask<>(query);
        Thread worker = new Thread(first), waiter = new Thread(second);
        worker.start();
        check(start.await(2, TimeUnit.SECONDS), "leader started");
        waiter.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (waiter.getState() != Thread.State.WAITING && System.nanoTime() < deadline) Thread.sleep(1);
        check(waiter.getState() == Thread.State.WAITING, "follower joined");
        if (retire) reads.retire();
        release.countDown();
        for (FutureTask<FeedReads.Reply> task : Arrays.asList(first, second)) {
            try {
                check(task.get(2, TimeUnit.SECONDS).refreshSeconds == 50 && !retire && !fail, "shared result");
            } catch (ExecutionException ex) {
                check(retire && ex.getCause() instanceof IllegalStateException || fail && ex.getCause() instanceof IOException,
                        "shared failure or sign-out");
            }
        }
        check(calls.get() == 1, "only one read");
        if (!retire && !fail) {
            now += 15000;
            try {
                reads.read("changed", 15, () -> now, JSONObject::new);
                throw new AssertionError("changed filters bypassed provider timing");
            } catch (FeedReads.Deferred deferred) { check(deferred.waitMs == 35000, "remaining time"); }
        }
    }
    public static void main(String[] args) throws Exception {
        cache();
        concurrent(false, false);
        concurrent(false, true);
        concurrent(true, false);
    }
}
