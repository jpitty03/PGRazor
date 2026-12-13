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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Downloads a complete public GPX snapshot. Only an open directory schedules checks. */
final class GpxPublisher<T> {
    private static final long INTERVAL = TimeUnit.HOURS.toMillis(6), RETRY = TimeUnit.MINUTES.toMillis(15);
    private static final String REPO = BuildVersion.GPX_REPOSITORY;
    private static final ExecutorService IO = Executors.newFixedThreadPool(2,task -> {
        Thread t = new Thread(task,"pgrazor-gpx-publisher"); t.setDaemon(true); return t;
    });

    interface Source { byte[] fetch() throws IOException; }
    interface Decoder<T> { T update(byte[] data,T previous,long now) throws IOException; }

    static final class State<T> {
        final T edition;
        final String status;
        State(T edition,String status) { this.edition = edition; this.status = status; }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Consumer<State<T>>> listeners = new ArrayList<>();
    private final Source source;
    private final String name;
    private final Decoder<T> decoder;
    private State<T> current;
    private long due;
    private boolean running;

    GpxPublisher(String name, Decoder<T> decoder) { this(name,decoder,() -> download(name)); }

    GpxPublisher(String name, Decoder<T> decoder, Source source) {
        this.name = name; this.decoder = decoder; this.source = source;
    }

    Runnable watch(Context app, Consumer<State<T>> observer) {
        listeners.add(observer);
        if (current != null) observer.accept(current);
        check(app.getApplicationContext());
        return () -> listeners.remove(observer);
    }

    void check(Context app) {
        if (running || listeners.isEmpty() || SystemClock.elapsedRealtime() < due) return;
        running = true;
        T previous = current == null ? null : current.edition;
        IO.execute(() -> refresh(app,previous));
    }

    private void publish(T edition, String status, long delay) {
        main.post(() -> {
            if (delay > 0) {
                due = SystemClock.elapsedRealtime() + delay;
                running = false;
            }
            current = new State<>(edition,status);
            for (Consumer<State<T>> listener : new ArrayList<>(listeners)) listener.accept(current);
        });
    }

    private void refresh(Context app, T best) {
        AtomicFile cache = null;
        long checked = 0;
        if (best == null) {
            try (InputStream in = PgAssets.open(app,"pgrazor/tours/" + name + ".gpx")) {
                best = decoder.update(GpxCodec.readBounded(in),null,Long.MAX_VALUE);
            } catch (IOException | RuntimeException unavailable) {}
        }
        try {
            cache = new AtomicFile(new File(app.getFilesDir(),"pgrazor-" + name + "-" + REPO.replace('/','-') + "-v1.gpx"));
            try (InputStream in = cache.openRead()) {
                best = decoder.update(GpxCodec.readBounded(in),best,System.currentTimeMillis());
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
            T next = decoder.update(data,best,System.currentTimeMillis());
            if (cache == null) throw new IOException("Storage unavailable.");
            FileOutputStream out = cache.startWrite();
            try { out.write(data); cache.finishWrite(out); }
            catch (IOException | RuntimeException failed) { cache.failWrite(out); throw failed; }
            try (InputStream in = cache.openRead()) {
                if (!Arrays.equals(data,GpxCodec.readBounded(in))) throw new IOException("Write failed.");
            }
            publish(next,"Up to date",INTERVAL);
        } catch (IOException | RuntimeException failed) {
            publish(best,checked > 0 ? "Update unavailable · saved copy" : best != null
                ? "Update unavailable · built-in list" : "Update unavailable",RETRY);
        }
    }

    private static byte[] download(String name) throws IOException {
        URL url = new URL("https://raw.githubusercontent.com/" + REPO + "/main/pgrazor/assets/tours/" + name + ".gpx");
        HttpURLConnection connection = (HttpURLConnection)url.openConnection();
        try {
            connection.setConnectTimeout(6000); connection.setReadTimeout(6000);
            connection.setInstanceFollowRedirects(false); connection.setUseCaches(false);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) throw new IOException("List unavailable.");
            if (connection.getContentLength() > GpxCodec.MAX_BYTES) throw new IOException("List too large.");
            try (InputStream in = connection.getInputStream()) { return GpxCodec.readBounded(in); }
        } finally { connection.disconnect(); }
    }
}
