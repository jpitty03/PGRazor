package dev.pgrazor;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** The directory is shared, but never contains a player's progress, coordinates or account. */
final class RallyLibrary {
    static final String SOURCE = "https://raw.githubusercontent.com/sbd1017/go-dex/main/data/rallies.json";
    private static final long CHECK_MS = 12 * 60 * 60_000L, RETRY_MS = 15 * 60_000L;
    private static final int TIMEOUT_MS = 6000;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Consumer<Edition>> listeners = new ArrayList<>();
    private static Edition current;
    private static boolean loading;
    private static long nextCheck;

    static final class Edition {
        final RallyCatalog catalog;
        final List<RallyCatalog.Tour> community;
        final String status;
        Edition(RallyCatalog catalog, List<RallyCatalog.Tour> community, String status) {
            this.catalog = catalog; this.community = community; this.status = status;
        }
        String label() {
            return catalog == null ? "GO Dex unavailable" : "GO Dex · " + catalog.updated + " · " + status;
        }
    }

    static Runnable watch(Context context, Consumer<Edition> listener) {
        listeners.add(listener);
        if (current != null) listener.accept(current);
        if (!loading && SystemClock.elapsedRealtime() >= nextCheck) {
            loading = true;
            Context app = context.getApplicationContext();
            IO.execute(() -> load(app, RallyLibrary::fetch));
        }
        return () -> listeners.remove(listener);
    }

    private static void publish(Edition edition, long delay) {
        MAIN.post(() -> {
            current = edition;
            if (delay > 0) { loading = false; nextCheck = SystemClock.elapsedRealtime() + delay; }
            for (Consumer<Edition> listener : new ArrayList<>(listeners)) listener.accept(edition);
        });
    }

    private static byte[] asset(Context app, String name) throws IOException {
        try (InputStream in = PgAssets.open(app, "pgrazor/tours/" + name)) { return RallyCatalog.read(in); }
    }

    interface Source { byte[] download() throws IOException; }

    static void load(Context app, Source source) {
        List<RallyCatalog.Tour> community = Collections.emptyList();
        RallyCatalog local = null;
        try { community = RallyCatalog.community(asset(app, "community.json")); }
        catch (IOException | RuntimeException ignored) {}
        try { local = RallyCatalog.parse(asset(app, "rallies.json")); }
        catch (IOException | RuntimeException ignored) {}
        try {
            AtomicFile cache = new AtomicFile(new File(app.getFilesDir(), "pgrazor-rally-directory-v1.json"));
            boolean cached = false;
            try (InputStream in = cache.openRead()) {
                local = validated(RallyCatalog.read(in), local);
                cached = true;
            } catch (IOException | RuntimeException ignored) {}
            long age = System.currentTimeMillis() - cache.getBaseFile().lastModified();
            if (cached && age >= 0 && age < CHECK_MS) {
                publish(new Edition(local, community, "Saved copy"), CHECK_MS - age);
                return;
            }
            publish(new Edition(local, community, "Checking for updates…"), 0);
            byte[] data = source.download();
            RallyCatalog fresh = validated(data, local);
            FileOutputStream out = cache.startWrite();
            try { out.write(data); cache.finishWrite(out); }
            catch (IOException | RuntimeException failed) { cache.failWrite(out); throw failed; }
            publish(new Edition(fresh, community, "Checked"), CHECK_MS);
        } catch (IOException | RuntimeException unavailable) {
            publish(new Edition(local, community, "Offline copy"), RETRY_MS);
        }
    }

    static RallyCatalog validated(byte[] bytes, RallyCatalog previous) throws IOException {
        RallyCatalog update = RallyCatalog.parse(bytes);
        if (previous != null && update.updated.isBefore(previous.updated)
            || update.updated.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) throw new IOException("Invalid edition date.");
        return update;
    }

    private static byte[] fetch() throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(SOURCE).openConnection();
        try {
            connection.setConnectTimeout(TIMEOUT_MS); connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json, text/plain");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK || connection.getContentLength() > RallyCatalog.MAX_BYTES)
                throw new IOException("Rally update unavailable.");
            try (InputStream in = connection.getInputStream()) { return RallyCatalog.read(in); }
        } finally { connection.disconnect(); }
    }
}
