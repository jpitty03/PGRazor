package dev.pgrazor;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.AtomicFile;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** One-shot owned-Pokemon export. The native tick reads the bag once per armed token and sends the rows back. */
public final class PokemonDumpSettings {
    private PokemonDumpSettings() {}

    private static final Object LOCK = new Object();
    private static final long TIMEOUT_MS = 60000;
    private static long nextToken = System.currentTimeMillis();
    private static long token, startedAt;
    private static int expectedIndex;
    private static boolean allNamed = true;
    private static final List<PokemonDump.Entry> accumulated = new ArrayList<>();
    private static Context context;

    /** Polled by the transport daemon: "D|token" while an export is armed, else empty. */
    public static String config() {
        long now = System.currentTimeMillis();
        Context expired = null;
        long expiredToken = 0;
        synchronized (LOCK) {
            if (token != 0 && now - startedAt >= TIMEOUT_MS) {
                expired = context;
                expiredToken = token;
                clearLocked();
            }
            if (expiredToken == 0) return token == 0 ? "" : "D|" + token;
        }
        fail(expired, expiredToken, "no data from the game within " + TIMEOUT_MS / 1000 + " seconds");
        return "";
    }

    public static void reset() {
        synchronized (LOCK) { clearLocked(); }
    }

    public static void request(Context app) {
        long now = System.currentTimeMillis();
        long requested;
        synchronized (LOCK) {
            if (token != 0 && now - startedAt < TIMEOUT_MS) {
                toast(app, "An export is already running.");
                return;
            }
            clearLocked();
            context = app.getApplicationContext();
            requested = token = ++nextToken;
            startedAt = now;
        }
        Control.event("pokemon-export", "{\"token\":" + requested + ",\"phase\":\"requested\"}");
        toast(app, "Exporting owned Pokemon. Keep the game open on the map or in storage.");
    }

    /** Reassembles and writes the files for the armed export. Any other token is ignored. */
    public static void publish(String detail) {
        Context app = null;
        long eventToken = 0;
        try {
            JSONObject event = new JSONObject(detail);
            eventToken = event.optLong("token");
            String phase = event.optString("phase");
            synchronized (LOCK) {
                if (token == 0 || eventToken != token) return;
                app = context;
                if ("error".equals(phase)) {
                    clearLocked();
                    fail(app, eventToken, event.optString("message", "unknown error"));
                    return;
                }
                if (!"part".equals(phase) && !"done".equals(phase)) {
                    clearLocked();
                    fail(app, eventToken, event.optString("message", "unknown error"));
                    return;
                }
            }
            if (app == null) return;
            int index = event.optInt("index", 0), count = event.optInt("count", 1);
            List<PokemonDump.Entry> part = PokemonDump.entries(event.getJSONArray("pokemon"), PokemonSpeciesDialog.readNames(app));
            List<PokemonDump.Entry> finished = null;
            boolean finalNamed = true;
            synchronized (LOCK) {
                if (token == 0 || eventToken != token) return;
                if (count < 1 || index != expectedIndex || index >= count || ("done".equals(phase) && index + 1 != count)) {
                    clearLocked();
                    fail(app, eventToken, "incomplete export data");
                    return;
                }
                accumulated.addAll(part);
                allNamed &= event.optBoolean("named", true);
                startedAt = System.currentTimeMillis();
                expectedIndex++;
                if ("done".equals(phase)) {
                    finished = new ArrayList<>(accumulated);
                    finalNamed = allNamed;
                    clearLocked();
                }
            }
            if (finished == null) return;
            String json = save(app, "pokemon-dump.json", "application/json", PokemonDump.json(finished));
            String csv = save(app, "pokemon-pvpoke.csv", "text/csv", PokemonDump.csv(finished));
            int withoutLevel = 0;
            for (PokemonDump.Entry e : finished) if (e.levelHalf < 0) withoutLevel++;
            Control.event("pokemon-export", new JSONObject().put("token", eventToken).put("phase", "saved")
                .put("count", finished.size()).put("json", json).put("csv", csv).toString());
            toast(app, PokemonDump.summary(finished.size(), json, withoutLevel, finalNamed, PokemonDump.missingCounts(finished)));
        } catch (Exception e) {
            synchronized (LOCK) { if (token != 0 && eventToken == token) clearLocked(); }
            fail(app, eventToken, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** Logs the failure so a run log shows it, then tells the user when the export still has a context. */
    private static void fail(Context app, long failedToken, String message) {
        Control.event("pokemon-export",
            "{\"token\":" + failedToken + ",\"phase\":\"failed\",\"message\":" + JSONObject.quote(message) + "}");
        if (app != null) toast(app, "Export failed: " + message);
    }

    private static void clearLocked() {
        token = 0; startedAt = 0; expectedIndex = 0; allNamed = true;
        accumulated.clear();
        context = null;
    }

    /**
     * Android 10+ writes to Downloads/PGRazor through MediaStore, which needs no storage permission for our own rows.
     * Returns the saved file's path. MediaStore renames the file when a row with the same name is not ours to delete.
     */
    private static String save(Context app, String name, String mime, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (Build.VERSION.SDK_INT < 29) {
            File dir = app.getExternalFilesDir("pgrazor-dumps");
            if (dir == null) dir = new File(app.getFilesDir(), "pgrazor-dumps");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create export folder");
            File file = new File(dir, name);
            write(file, text);
            return file.getAbsolutePath();
        }
        String path = Environment.DIRECTORY_DOWNLOADS + "/PGRazor/";
        ContentResolver resolver = app.getContentResolver();
        resolver.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
            new String[] {name, path});
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, path);
        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Cannot create " + name);
        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) throw new IOException("Cannot write " + name);
            out.write(bytes);
        }
        return path + savedName(resolver, uri);
    }

    private static String savedName(ContentResolver resolver, Uri uri) throws IOException {
        try (Cursor row = resolver.query(uri, new String[] {MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (row == null || !row.moveToFirst()) throw new IOException("Cannot read the saved name of " + uri);
            return row.getString(0);
        }
    }

    private static void write(File file, String text) throws IOException {
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream out = atomic.startWrite();
        try {
            out.write(text.getBytes(StandardCharsets.UTF_8));
            atomic.finishWrite(out);
        } catch (IOException e) {
            atomic.failWrite(out);
            throw e;
        }
    }

    private static void toast(Context app, String message) {
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app, message, Toast.LENGTH_LONG).show());
    }
}
