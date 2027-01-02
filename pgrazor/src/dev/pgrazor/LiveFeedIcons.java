package dev.pgrazor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import java.io.InputStream;

/**
 * Decodes and caches the small bundled icons for map and feed rows.
 *
 * <p>Pure {@code AssetManager} reads — never the network — with decoded assets reused while cached and
 * held in a bounded {@link LruCache}. A shared {@link #MISSING} sentinel is cached for absent files
 * so a missing asset is not re-opened on every bind; callers fall back to a drawn glyph when this
 * returns {@code null}. Instances are cheap and hold only the application context; access is expected
 * from the single UI thread that binds list rows.
 */
public class LiveFeedIcons {
    /** Base-species sprite range bundled under {@code feed-icons/pokemon/}. */
    private static final int MAX_DEX = 1025;
    /** Placeholder stored for assets that failed to open/decode; never handed back to callers. */
    private static final Bitmap MISSING = Bitmap.createBitmap(1, 1, Bitmap.Config.ALPHA_8);

    private final Context context;
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(6 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return value == MISSING ? 1 : value.getAllocationByteCount();
        }
    };

    public LiveFeedIcons(Context context) {
        Context app = context != null ? context.getApplicationContext() : null;
        this.context = app != null ? app : context;
    }

    /** The bundled sprite for a species, or null (used by the Nearby list). */
    public Bitmap pokemon(int dexId) { return species(dexId); }

    private Bitmap species(int dexId) {
        if (dexId < 1 || dexId > MAX_DEX) return null;
        return decode("pgrazor/feed-icons/pokemon/" + dexId + ".png");
    }

    /** A bundled map icon (pgrazor/map-icons/), or null. */
    Bitmap mapIcon(String name) {
        return decode("pgrazor/map-icons/" + name);
    }

    private Bitmap decode(String path) {
        Bitmap cached = cache.get(path);
        if (cached != null) return cached == MISSING ? null : cached;
        Bitmap bitmap = null;
        if (context != null) {
            try (InputStream in = PgAssets.open(context, path)) {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                bitmap = BitmapFactory.decodeStream(in, null, opts);
            } catch (Throwable ignored) { bitmap = null; }
        }
        cache.put(path, bitmap != null ? bitmap : MISSING);
        return bitmap;
    }
}
