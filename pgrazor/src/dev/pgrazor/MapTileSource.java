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

/** Only the current viewport schedules work. HTTP, disk access and decoding run on tile workers. */
final class MapTileSource {
    static final class Tile {
        final String key;
        final int zoom, x, y;
        final float left, top;
        Tile(int zoom, int x, int y, float left, float top) {
            this.zoom = zoom; this.x = x; this.y = y; this.left = left; this.top = top;
            key = zoom + "-" + x + "-" + y;
        }
    }

    interface Host {
        void onTilesChanged();
    }

    private static final int WORKERS = 4;
    private static final Tile WORLD = new Tile(0, 0, 0, 0, 0);
    private final Host host;
    private final TextView status;
    private final MapTileCache cache;
    private final String base;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(WORKERS, WORKERS, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<Runnable>(WORKERS));
    private final Map<String, Long> failures = new HashMap<>();
    private final Set<String> active = new HashSet<>();
    // Pin the visible tiles and the world fallback even if a large display exceeds the shared LRU.
    private final Map<String, Bitmap> displayed = new HashMap<>();
    private boolean scheduled;
    private final Runnable request = () -> { scheduled = false; loadVisible(); };
    private List<Tile> visible = Collections.emptyList();
    private Set<String> wanted = Collections.emptySet();
    private volatile boolean closed;

    MapTileSource(Host host, TextView status, File directory, boolean dark) {
        this.host = host;
        this.status = status;
        String style = dark ? "dark_all" : "rastertiles/voyager";
        base = "https://basemaps.cartocdn.com/" + style + "/";
        cache = new MapTileCache(new File(directory, dark ? "dark" : "voyager"));
    }

    void setViewport(List<Tile> tiles) {
        visible = tiles;
        Set<String> keys = new HashSet<>();
        keys.add(WORLD.key);
        for (Tile tile : tiles) keys.add(tile.key);
        if (wanted.equals(keys) || closed) return;
        wanted = keys;
        displayed.keySet().retainAll(keys);
        schedule(32);
    }

    List<Tile> tiles() { return visible; }
    Bitmap bitmap(String key) {
        Bitmap hit = displayed.get(key);
        return hit == null ? cache.memory(key) : hit;
    }
    void clearFailures() { failures.clear(); loadVisible(); }

    private void schedule(long delay) {
        if (scheduled || closed) return;
        scheduled = true;
        main.postDelayed(request, delay);
    }

    private void loadVisible() {
        if (closed || visible.isEmpty()) return;
        float cx = 0, cy = 0;
        for (Tile tile : visible) { cx += tile.left; cy += tile.top; }
        final float x = cx / visible.size(), y = cy / visible.size();
        List<Tile> order = new ArrayList<>(visible);
        order.sort((a,b) -> Float.compare(distance(a,x,y),distance(b,x,y)));
        order.add(0, WORLD);
        boolean missing = false, blocked = false;
        long now = SystemClock.elapsedRealtime();
        for (Tile tile : order) {
            Bitmap hit = bitmap(tile.key);
            if (hit != null) { displayed.put(tile.key, hit); continue; }
            Long failed = failures.get(tile.key);
            if (failed != null && now - failed < 60_000) { blocked = true; continue; }
            missing = true;
            if (active.size() >= WORKERS || !active.add(tile.key)) continue;
            workers.execute(() -> fetch(tile));
        }
        status.setVisibility(missing || blocked ? View.VISIBLE : View.GONE);
        status.setEnabled(blocked);
        String message = blocked ? "Some map tiles are unavailable. Tap to retry." : "Loading map…";
        if (!message.contentEquals(status.getText())) status.setText(message);
    }

    private void fetch(Tile tile) {
        Bitmap loaded = null;
        try {
            cache.ensureDirectory();
            loaded = readTile(tile);
        } catch (IOException | RuntimeException ignored) { }
        final Bitmap result = loaded;
        main.post(() -> {
            if (closed) return;
            active.remove(tile.key);
            if (result != null) {
                cache.remember(tile.key, result);
                if (wanted.contains(tile.key)) displayed.put(tile.key, result);
                failures.remove(tile.key);
                host.onTilesChanged();
            } else {
                if (failures.size() >= 256) failures.clear();
                failures.put(tile.key, SystemClock.elapsedRealtime());
            }
            schedule(0);
        });
    }

    private static float distance(Tile tile, float x, float y) {
        float dx = tile.left - x, dy = tile.top - y;
        return dx * dx + dy * dy;
    }

    private Bitmap readTile(Tile tile) throws IOException {
        Bitmap cached = cache.readDisk(tile.key);
        if (cached != null) return cached;
        if (closed) throw new IOException("Map closed");
        HttpURLConnection request = (HttpURLConnection) new URL(base + tile.zoom + "/" + tile.x + "/" + tile.y + "@2x.png").openConnection();
        boolean reusable = false;
        try {
            request.setConnectTimeout(8000); request.setReadTimeout(8000);
            request.setInstanceFollowRedirects(false);
            request.setRequestProperty("User-Agent", "PGRazor (+https://github.com/jpitty03/PGRazor)");
            request.setRequestProperty("Accept", "image/png");
            if (request.getResponseCode() != 200) throw new IOException("Tile HTTP " + request.getResponseCode());
            byte[] bytes;
            try (InputStream stream = request.getInputStream()) { bytes = MapTileCache.readBounded(stream); }
            Bitmap bitmap = MapTileCache.decode(bytes);
            if (closed) { bitmap.recycle(); throw new IOException("Map closed"); }
            cache.writeDisk(tile.key, bytes);
            reusable = true;
            return bitmap;
        } finally { if (!reusable) request.disconnect(); }
    }

    void close() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        workers.shutdownNow();
        displayed.clear();
    }
}
