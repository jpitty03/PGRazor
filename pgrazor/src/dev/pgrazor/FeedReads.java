package dev.pgrazor;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.LongSupplier;
import org.json.JSONException;
import org.json.JSONObject;

/** One per provider login. Only read-only map/search requests enter this cache. */
final class FeedReads {
    private static final int MAX_ENTRIES = 6;
    private static final int MAX_CHARS = 4 * 1024 * 1024;
    private final LinkedHashMap<String, Reply> cache = new LinkedHashMap<>(8, 0.75f, true);
    private int chars;
    private long nextRead = Long.MIN_VALUE;
    private boolean retired;
    private String loading;
    private CompletableFuture<Reply> pending;

    static final class Deferred extends Exception {
        final long waitMs;
        Deferred(long ms) { super("Waiting for the next feed refresh."); waitMs = ms; }
    }

    // Each consumer parses its own copy. Never keep a screen, mutable JSON, or a login token.
    static final class Reply {
        final String text;
        final long received, expires, fetchedAt;
        final int refreshSeconds;
        Reply(JSONObject json, long now, int fallbackSeconds) throws JSONException {
            text = json.toString();
            if (text == null) throw new JSONException("Invalid feed response");
            received = now;
            fetchedAt = System.currentTimeMillis();
            refreshSeconds = refreshSeconds(json);
            expires = now + (refreshSeconds > 0 ? refreshSeconds : fallbackSeconds) * 1000L;
        }
        JSONObject json() throws JSONException { return new JSONObject(text); }
        static int refreshSeconds(JSONObject json) {
            return Math.max(interval(json), interval(json.optJSONObject("data")));
        }

        private static int interval(JSONObject data) {
            if (data == null) return 0;
            long seconds = Math.max(data.optLong("refresh_seconds"), data.optLong("viewport_refresh_seconds"));
            seconds = Math.max(seconds, data.optLong("refresh_sec"));
            return seconds <= 0 ? 0 : (int) Math.min(86400, Math.max(5, seconds));
        }
    }

    synchronized long remaining(long now) { return nextRead > now ? nextRead - now : 0; }

    synchronized void retire() {
        retired = true;
        cache.clear();
        chars = 0;
        if (pending != null) pending.completeExceptionally(new IllegalStateException("Feed session changed"));
    }

    private void remember(String key, Reply reply) {
        // A provider's advertised minimum applies even to changed filters and uncached reads.
        // A client default only sets the lifetime of this exact result.
        if (reply.refreshSeconds > 0) nextRead = reply.expires;
        int cost = key.length() + reply.text.length();
        if (cost > MAX_CHARS) return;
        cache.put(key, reply);
        chars += cost;
        Iterator<java.util.Map.Entry<String, Reply>> it = cache.entrySet().iterator();
        while (chars > MAX_CHARS || cache.size() > MAX_ENTRIES) {
            java.util.Map.Entry<String, Reply> oldest = it.next();
            chars -= oldest.getKey().length() + oldest.getValue().text.length();
            it.remove();
        }
    }

    /** Worker threads only. A different query waits for the first reply's timing instructions. */
    Reply read(String key, int fallbackSeconds, LongSupplier clock, Callable<JSONObject> load) throws Exception {
        CompletableFuture<Reply> flight;
        for (;;) {
            boolean same;
            synchronized (this) {
                if (retired) throw new IllegalStateException("Feed session changed");
                long now = clock.getAsLong();
                Reply hit = cache.get(key);
                if (hit != null) {
                    if (now < hit.expires) return hit;
                    cache.remove(key);
                    chars -= key.length() + hit.text.length();
                }
                long wait = remaining(now);
                if (wait > 0) throw new Deferred(wait);
                if (pending == null) {
                    loading = key;
                    flight = pending = new CompletableFuture<>();
                    break;
                }
                flight = pending;
                same = key.equals(loading);
            }
            try {
                Reply reply = flight.get();
                if (same) return reply;
            } catch (ExecutionException failed) {
                if (same) {
                    Throwable cause = failed.getCause();
                    if (cause instanceof Exception) throw (Exception) cause;
                    throw failed;
                }
            }
        }
        try {
            JSONObject data = load.call();
            Reply reply = new Reply(data, clock.getAsLong(), fallbackSeconds);
            synchronized (this) {
                if (retired) throw new IllegalStateException("Feed session changed");
                remember(key, reply);
                pending = null;
                loading = null;
                flight.complete(reply);
            }
            return reply;
        } catch (Exception | Error failure) {
            synchronized (this) {
                pending = null;
                loading = null;
                flight.completeExceptionally(failure);
            }
            throw failure;
        }
    }
}
