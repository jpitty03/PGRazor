package dev.pgrazor;

import android.content.Context;
import android.util.AtomicFile;

import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import dev.pgrazor.NestCatalog.Report;

/** All calls run on the directory's serial worker. Only the current profile's imports are writable. */
final class NestStore {
    static final String ASSET = "pgrazor/tours/nests.csv";
    static final String FILE = "pgrazor-nests-v1.csv";
    final List<Report> release, personal;
    final String notice;
    final boolean damaged;
    private final AtomicFile file;

    NestStore(Context app) {
        List<Report> built = Collections.emptyList(), saved = Collections.emptyList();
        String message = "";
        boolean invalid = false;
        AtomicFile storage = null;
        try (InputStream in = PgAssets.open(app, ASSET)) {
            built = NestCatalog.read(in, true);
        } catch (IOException | RuntimeException unavailable) {
            message = "Release list unavailable. ";
        }
        try {
            storage = new AtomicFile(AccountProfiles.file(app, FILE));
            try (InputStream in = storage.openRead()) { saved = NestCatalog.read(in, false); }
        } catch (FileNotFoundException absent) {
            if (storage != null && storage.getBaseFile().exists()) invalid = true;
        } catch (IOException | RuntimeException unreadable) { invalid = true; }
        if (invalid) message += "Can’t read imports. Clear them to start over.";
        release = built; personal = saved; notice = message.trim(); damaged = invalid; file = storage;
    }

    static void retireHistory(Context app) {
        try { new AtomicFile(AccountProfiles.file(app, "pgrazor-nest-index-v1.bin")).delete(); }
        catch (RuntimeException ignored) {}
    }

    NestCatalog.Import preview(List<Report> incoming, long now) throws IOException {
        if (damaged || file == null) throw new IOException("Can’t read existing imports.");
        NestCatalog.Import pending = new NestCatalog.Import(release, personal, incoming, now);
        NestCatalog.encode(pending.merged);
        return pending;
    }

    void save(NestCatalog.Import pending, long now) throws IOException {
        if (pending.changes.isEmpty()) throw new IOException("No new reports.");
        for (Report r : pending.changes) if (!r.active(now)) throw new IOException("Report dates changed. Import the list again.");
        if (file == null || damaged) throw new IOException("Can’t update the import list.");
        byte[] data = NestCatalog.encode(pending.merged);
        FileOutputStream out = file.startWrite();
        try { out.write(data); file.finishWrite(out); }
        catch (IOException | RuntimeException failed) { file.failWrite(out); throw failed; }
        try (InputStream in = file.openRead()) {
            if (!Arrays.equals(data, NestCatalog.encode(NestCatalog.read(in, false))))
                throw new IOException("Couldn’t verify the saved reports.");
        }
    }

    void clear() throws IOException {
        if (file == null) throw new IOException("Can’t access this profile.");
        file.delete();
        if (file.getBaseFile().exists()) throw new IOException("Couldn’t remove the imported list.");
    }
}
