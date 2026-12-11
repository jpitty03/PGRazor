package dev.pgrazor;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;

/** Two-tier tile store: a process-wide in-memory bitmap LRU over a bounded on-disk PNG cache.
 *  Pure storage, decoding and eviction with byte/dimension bounds; no networking, view or Control ties. */
final class MapTileCache {
    // Shared across map instances so re-opening the picker reuses already decoded tiles.
    private static final LruCache<String, Bitmap> MEMORY = new LruCache<String, Bitmap>(32 * 1024 * 1024) {
        protected int sizeOf(String key, Bitmap b) { return b.getAllocationByteCount(); }
    };
    private static final long MAX_AGE = 7L * 24 * 60 * 60 * 1000;
    private static final long CACHE_LIMIT = 64L * 1024 * 1024;
    private static final int TILE_BYTE_LIMIT = 512 * 1024;

    private final File directory;
    private final String prefix;
    private final AtomicInteger writes = new AtomicInteger();

    MapTileCache(File directory) { this.directory = directory; this.prefix = directory.getAbsolutePath() + "/"; }

    Bitmap memory(String key) { return MEMORY.get(prefix + key); }
    void remember(String key, Bitmap bitmap) { MEMORY.put(prefix + key, bitmap); }

    void ensureDirectory() throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) throw new IOException("Cannot create map cache");
    }

    /** A successful read promotes the tile for least-recently-used disk eviction. */
    Bitmap readDisk(String key) throws IOException {
        File file = new File(directory, key + ".png");
        if (file.isFile() && System.currentTimeMillis() - file.lastModified() < MAX_AGE) {
            try (InputStream stream = new FileInputStream(file)) {
                Bitmap bitmap = decode(readBounded(stream));
                // Keep modification time as download time; only access time affects eviction.
                try {
                    Files.getFileAttributeView(file.toPath(), BasicFileAttributeView.class)
                        .setTimes(null, FileTime.fromMillis(System.currentTimeMillis()), null);
                } catch (IOException | UnsupportedOperationException ignored) { }
                return bitmap;
            }
            catch (IOException e) { file.delete(); }
        }
        return null;
    }

    /** Persist raw tile bytes through a temporary file, then bound disk use. A disk failure never discards a usable tile. */
    void writeDisk(String key, byte[] bytes) {
        File file = new File(directory, key + ".png");
        File temporary = null;
        try {
            temporary = File.createTempFile(key, ".part", directory);
            try (FileOutputStream out = new FileOutputStream(temporary)) { out.write(bytes); }
            if (!temporary.renameTo(file)) return;
            // Bound disk use even if the user keeps changing viewport before a batch finishes; listing and
            // sorting the whole directory after every tile slowed loading, so trim periodically.
            if (writes.getAndIncrement() % 16 == 0) trim();
        } catch (IOException ignored) { }
        finally { if (temporary != null) temporary.delete(); }
    }

    /** Evict the oldest files until within the byte and count ceilings. */
    synchronized void trim() {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".png")); if (files == null) return;
        List<DiskEntry> entries = new ArrayList<>(files.length);
        long total = 0;
        for (File file : files) {
            try {
                BasicFileAttributes attrs = Files.readAttributes(file.toPath(), BasicFileAttributes.class);
                entries.add(new DiskEntry(file, attrs));
                total += attrs.size();
            } catch (IOException ignored) { }
        }
        int remaining = entries.size();
        if (total <= CACHE_LIMIT && remaining <= 1024) return;
        entries.sort(Comparator.comparingLong(entry -> entry.used));
        for (DiskEntry entry : entries) {
            if (total <= CACHE_LIMIT && remaining <= 1024) break;
            if (entry.file.delete()) { total -= entry.bytes; remaining--; }
        }
    }

    private static final class DiskEntry {
        final File file;
        final long used, bytes;
        DiskEntry(File file, BasicFileAttributes attrs) {
            this.file = file;
            used = attrs.lastAccessTime().toMillis();
            bytes = attrs.size();
        }
    }

    static byte[] readBounded(InputStream stream) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192]; int count;
        while ((count = stream.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new IOException("Map closed");
            if (out.size() + count > TILE_BYTE_LIMIT) throw new IOException("Oversize map tile");
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    static Bitmap decode(byte[] bytes) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth != 512 || bounds.outHeight != 512) throw new IOException("Invalid tile dimensions");
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (bitmap == null) throw new IOException("Invalid map tile");
        return bitmap;
    }
}
