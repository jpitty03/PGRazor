package dev.pgrazor;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/** Only the current viewport schedules work. HTTP, disk access and decoding run on tile workers. */
final class MapTileSource {
    static final class Tile {
        final String key;
        final int zoom, x, y;
        final String[] parents, children;
        final float left, top;
        Tile(int zoom, int x, int y, float left, float top) {
            this.zoom = zoom; this.x = x; this.y = y; this.left = left; this.top = top;
            key = zoom + "-" + x + "-" + y;
            parents = new String[Math.min(3,zoom)];
            for (int i=0; i<parents.length; i++)
                parents[i] = (zoom-i-1) + "-" + (x >> (i+1)) + "-" + (y >> (i+1));
            children = new String[zoom < 19 ? 4 : 0];
            for (int i=0; i<children.length; i++)
                children[i] = (zoom+1) + "-" + (x*2+i%2) + "-" + (y*2+i/2);
        }
    }

    interface Host {
        void onTilesChanged();
    }

    private static final int WORKERS = 4;
    private final Host host;
    private final TextView status;
    private final MapTileCache cache;
    private final String base;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(WORKERS, WORKERS, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<Runnable>(WORKERS));
    interface Connection { HttpURLConnection open(URL url) throws IOException; }
    private final Connection connection;
    private static final AtomicLong SERVICE_READY = new AtomicLong();
    private final ExecutorService disk = Executors.newSingleThreadExecutor();
    private final ExecutorService cancellations = Executors.newSingleThreadExecutor();
    private final MapTileRetry retry = new MapTileRetry();
    private final Map<String, Download> active = new HashMap<>();
    private final Map<String, Bitmap> displayed = new HashMap<>(), parents = new HashMap<>();
    private final Set<String> checked = new HashSet<>(), stale = new HashSet<>();
    private boolean reading;
    private long scheduled = Long.MAX_VALUE;
    private final Runnable request = () -> { scheduled = Long.MAX_VALUE; loadVisible(); };
    private List<Tile> visible = Collections.emptyList(), order = Collections.emptyList();
    private volatile Set<String> wanted = Collections.emptySet();
    private volatile boolean closed;

    MapTileSource(Host host, TextView status, File directory, boolean dark) {
        this(host, status, directory, dark, url -> (HttpURLConnection)url.openConnection());
    }

    MapTileSource(Host host, TextView status, File directory, boolean dark, Connection connection) {
        this.host = host;
        this.status = status;
        this.connection = connection;
        String style = dark ? "dark_all" : "rastertiles/voyager";
        base = "https://basemaps.cartocdn.com/" + style + "/";
        cache = new MapTileCache(new File(directory, dark ? "dark" : "voyager"));
    }

    void setViewport(List<Tile> tiles) {
        if (closed) return;
        visible = tiles;
        Set<String> keys = new HashSet<>();
        for (Tile tile : tiles) keys.add(tile.key);
        if (wanted.equals(keys)) return;
        wanted = keys;
        Set<String> fallback = new HashSet<>();
        for (Tile tile : tiles) Collections.addAll(fallback,tile.parents);
        parents.keySet().retainAll(fallback);
        displayed.keySet().retainAll(keys);
        checked.retainAll(keys);
        stale.retainAll(keys);
        retry.retain(keys);
        order = new ArrayList<>(tiles);
        if (!tiles.isEmpty()) {
            float cx = 0, cy = 0;
            for (Tile tile : tiles) { cx += tile.left; cy += tile.top; }
            final float x = cx / tiles.size(), y = cy / tiles.size();
            order.sort((a,b) -> Float.compare(distance(a,x,y),distance(b,x,y)));
        }
        schedule(32);
    }

    List<Tile> tiles() { return visible; }
    Bitmap bitmap(String key) {
        Bitmap hit = displayed.get(key);
        if (hit == null) hit = cache.memory(key);
        return hit == null ? parents.get(key) : hit;
    }
    void clearFailures() { retry.reset(); schedule(0); }

    private void schedule(long delay) {
        long at = SystemClock.uptimeMillis() + delay;
        if (closed || scheduled <= at) return;
        if (scheduled != Long.MAX_VALUE) main.removeCallbacks(request);
        scheduled = at;
        main.postAtTime(request, at);
    }

    private void loadVisible() {
        if (closed) return;
        for (Download job : active.values()) if (!wanted.contains(job.tile.key)) job.cancel();
        long now = SystemClock.elapsedRealtime(), next = Long.MAX_VALUE;
        boolean loading = false, blocked = false, paused = false, cached = false;
        List<Tile> reads = new ArrayList<>();
        for (Tile tile : order) {
            String key = tile.key;
            if (!stale.contains(key)) {
                Bitmap hit = bitmap(key);
                if (hit != null) { displayed.put(key, hit); continue; }
            }
            if (stale.contains(key)) cached = true;
            if (!checked.contains(key)) {
                if (!reading) reads.add(tile);
                loading = true;
                continue;
            }
            long ready = Math.max(SERVICE_READY.get(), retry.next(key));
            if (ready > now) {
                next = Math.min(next, ready);
                blocked = true;
                if (SERVICE_READY.get() > now) {
                    paused = true;
                    next = Math.min(next, SERVICE_READY.get());
                }
                continue;
            }
            loading = true;
            if (active.size() >= WORKERS || active.containsKey(key)) continue;
            Download job = new Download(tile);
            active.put(key, job);
            workers.execute(job);
        }
        if (!reads.isEmpty()) {
            reading = true;
            disk.execute(() -> readDisk(reads));
        }
        if (next != Long.MAX_VALUE) schedule(next - now);
        status.setVisibility(loading || blocked ? View.VISIBLE : View.INVISIBLE);
        status.setEnabled(blocked && !paused);
        String message = paused ? "Map service busy · retries paused"
            : blocked ? (cached ? "Showing cached tiles" : "Some tiles unavailable") + " · Tap to retry"
            : cached ? "Refreshing cached map…" : "Loading map…";
        if (!message.contentEquals(status.getText())) status.setText(message);
    }

    private MapTileCache.DiskTile cachedTile(String key) {
        try { return cache.readDisk(key); }
        catch (RuntimeException unavailable) { return null; }
    }

    private void readDisk(List<Tile> reads) {
        List<Tile> missing = new ArrayList<>();
        for (Tile tile : reads) {
            if (closed) return;
            String key = tile.key;
            if (!wanted.contains(key)) continue;
            MapTileCache.DiskTile result = cachedTile(key);
            if (result == null) missing.add(tile);
            main.post(() -> {
                if (closed || !wanted.contains(key)) return;
                checked.add(key);
                if (result != null) {
                    displayed.put(key, result.bitmap);
                    if (result.stale) stale.add(key);
                    else cache.remember(key, result.bitmap);
                    host.onTilesChanged();
                }
                schedule(0);
            });
        }
        // Children are larger in aggregate than the viewport. Keep them in the bounded LRU.
        boolean childrenLoaded = false;
        for (Tile tile : missing) {
            for (String key : tile.children) {
                if (closed) return;
                if (!wanted.contains(tile.key)) break;
                if (cache.memory(key) != null) continue;
                MapTileCache.DiskTile child = cachedTile(key);
                if (child == null || child.stale) continue;
                cache.remember(key, child.bitmap);
                childrenLoaded = true;
            }
        }
        final boolean redraw = childrenLoaded;
        Map<String,Bitmap> found = new HashMap<>();
        Set<String> checkedParents = new HashSet<>();
        for (Tile tile : missing) {
            if (closed) return;
            if (!wanted.contains(tile.key) || cache.memory(tile.key) != null) continue;
            for (String key : tile.parents) {
                if (found.containsKey(key) || cache.memory(key) != null) break;
                if (!checkedParents.add(key)) continue;
                MapTileCache.DiskTile parent = cachedTile(key);
                if (parent == null) continue;
                found.put(key,parent.bitmap);
                if (!parent.stale) cache.remember(key,parent.bitmap);
                break;
            }
        }
        main.post(() -> {
            if (closed) return;
            reading = false;
            if (redraw || !found.isEmpty()) {
                for (Tile tile : visible) for (String key : tile.parents)
                    if (found.containsKey(key)) parents.put(key,found.get(key));
                host.onTilesChanged();
            }
            schedule(0);
        });
    }

    private static float distance(Tile tile, float x, float y) {
        float dx = tile.left - x, dy = tile.top - y;
        return dx * dx + dy * dy;
    }

    private final class Download implements Runnable {
        final Tile tile;
        volatile HttpURLConnection http;
        volatile boolean cancelled;
        boolean temporary = true, attempted;
        Download(Tile tile) { this.tile = tile; }

        void cancel() {
            if (cancelled) return;
            cancelled = true;
            HttpURLConnection running = http;
            if (running != null) cancellations.execute(running::disconnect);
        }

        public void run() {
            Bitmap loaded = null;
            try {
                if (!cancelled && !closed && SERVICE_READY.get() <= SystemClock.elapsedRealtime()) {
                    attempted = true;
                    loaded = download();
                }
            } catch (IOException | RuntimeException ignored) { }
            final Bitmap result = loaded;
            if (!closed) main.post(() -> {
                if (closed) return;
                String key = tile.key;
                active.remove(key);
                if (result != null) {
                    cache.remember(key, result);
                    retry.success(key);
                    if (wanted.contains(key)) {
                        stale.remove(key);
                        displayed.put(key, result);
                        host.onTilesChanged();
                    }
                } else if (attempted && !cancelled && wanted.contains(key)) {
                    retry.fail(key, SystemClock.elapsedRealtime(), temporary);
                }
                schedule(0);
            });
        }

        private Bitmap download() throws IOException {
            HttpURLConnection request = connection.open(new URL(base + tile.zoom + "/" + tile.x + "/" + tile.y + "@2x.png"));
            http = request;
            boolean reusable = false;
            try {
                if (cancelled || closed) return null;
                request.setConnectTimeout(8000); request.setReadTimeout(8000);
                request.setInstanceFollowRedirects(false);
                request.setRequestProperty("User-Agent", "PGRazor (+https://github.com/jpitty03/PGRazor)");
                request.setRequestProperty("Accept", "image/png");
                int code = request.getResponseCode();
                if (code == 429 || code == 503) {
                    long delay = MapTileRetry.retryDelay(request.getHeaderField("Retry-After"),
                        request.getHeaderFieldDate("Retry-After", 0), System.currentTimeMillis());
                    SERVICE_READY.accumulateAndGet(SystemClock.elapsedRealtime() + delay, Math::max);
                }
                if (code != 200) {
                    temporary = code >= 500 || code == 408 || code == 429;
                    return null;
                }
                byte[] bytes;
                try (InputStream stream = request.getInputStream()) { bytes = MapTileCache.readBounded(stream); }
                if (closed || cancelled) return null;
                Bitmap bitmap = MapTileCache.decode(bytes);
                cache.writeDisk(tile.key, bytes);
                reusable = true;
                return bitmap;
            } finally {
                http = null;
                if (!reusable) request.disconnect();
            }
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacksAndMessages(null);
        for (Download job : active.values()) job.cancel();
        cancellations.shutdown();
        disk.shutdownNow();
        workers.shutdownNow();
        active.clear();
        displayed.clear();
        parents.clear();
        visible = order = Collections.emptyList();
        wanted = Collections.emptySet();
    }
}
