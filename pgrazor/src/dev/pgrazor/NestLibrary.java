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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import dev.pgrazor.NestCatalog.Edition;
import dev.pgrazor.NestCatalog.Report;

/** One publisher per build. Only an open directory schedules checks. */
final class NestLibrary {
    private static final long INTERVAL = TimeUnit.HOURS.toMillis(6), RETRY = TimeUnit.MINUTES.toMillis(15);
    private static final String REPO = BuildVersion.NEST_REPOSITORY;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
        Thread t = new Thread(task,"pgrazor-nest-publisher"); t.setDaemon(true); return t;
    });
    static final NestLibrary INSTANCE = new NestLibrary(NestLibrary::download);
    interface Source { byte[] fetch() throws IOException; }

    static final class State {
        final Edition edition;
        final String status;
        State(Edition edition, String status) { this.edition = edition; this.status = status; }
        List<Report> reports() { return edition == null ? Collections.emptyList() : edition.reports; }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Consumer<State>> listeners = new ArrayList<>();
    private final Source source;
    private State current;
    private long due;
    private boolean running;

    NestLibrary(Source source) { this.source = source; }

    Runnable watch(Context app, Consumer<State> observer) {
        listeners.add(observer);
        if (current != null) observer.accept(current);
        check(app);
        return () -> listeners.remove(observer);
    }

    void check(Context app) {
        if (running || listeners.isEmpty() || SystemClock.elapsedRealtime() < due) return;
        running = true;
        Edition previous = current == null ? null : current.edition;
        IO.execute(() -> refresh(app,previous));
    }

    private void publish(Edition edition, String status, long delay) {
        main.post(() -> {
            if (delay > 0) {
                due = SystemClock.elapsedRealtime() + delay;
                running = false;
            }
            current = new State(edition,status);
            for (Consumer<State> listener : new ArrayList<>(listeners)) listener.accept(current);
        });
    }

    private void refresh(Context app, Edition best) {
        AtomicFile cache = null;
        long checked = 0;
        if (best == null) {
            try (InputStream in = PgAssets.open(app,NestStore.ASSET)) {
                best = Edition.asset(NestCatalog.bytes(in));
            } catch (IOException | RuntimeException unavailable) {}
        }
        try {
            cache = new AtomicFile(new File(app.getFilesDir(),"pgrazor-nests-" + REPO.replace('/','-') + "-v1.gpx"));
            try (InputStream in = cache.openRead()) {
                best = Edition.update(NestCatalog.bytes(in),best,System.currentTimeMillis());
                checked = cache.getBaseFile().lastModified();
            }
        } catch (IOException | RuntimeException unavailable) {}
        long age = System.currentTimeMillis() - checked;
        if (checked > 0 && age >= 0 && age < INTERVAL) {
            publish(best,"Saved copy",INTERVAL - age);
            return;
        }
        publish(best,"Checking for updates…",0);
        try {
            byte[] data = source.fetch();
            Edition next = Edition.update(data,best,System.currentTimeMillis());
            if (cache == null) throw new IOException("Storage unavailable.");
            FileOutputStream out = cache.startWrite();
            try { out.write(data); cache.finishWrite(out); }
            catch (IOException | RuntimeException failed) { cache.failWrite(out); throw failed; }
            try (InputStream in = cache.openRead()) {
                if (!Arrays.equals(data,NestCatalog.bytes(in))) throw new IOException("Write failed.");
            }
            publish(next,"Up to date",INTERVAL);
        } catch (IOException | RuntimeException failed) {
            publish(best,checked > 0 ? "Update unavailable · saved copy" : best != null && !best.reports.isEmpty()
                ? "Update unavailable · built-in list" : "Update unavailable",RETRY);
        }
    }

    private static byte[] download() throws IOException {
        URL url = new URL("https://raw.githubusercontent.com/" + REPO + "/main/pgrazor/assets/tours/nests.gpx");
        HttpURLConnection connection = (HttpURLConnection)url.openConnection();
        try {
            connection.setConnectTimeout(6000); connection.setReadTimeout(6000);
            connection.setInstanceFollowRedirects(false); connection.setUseCaches(false);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("List unavailable.");
            if (connection.getContentLength() > NestCatalog.MAX_BYTES) throw new IOException("List too large.");
            try (InputStream in = connection.getInputStream()) { return NestCatalog.bytes(in); }
        } finally { connection.disconnect(); }
    }
}
