package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.widget.Toast;
import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Exercise the real export controller and verification with a provider that blocks on read-back. */
public final class PokemonDumpSettingsTest {
    private static final Activity activity = new Activity();

    private static void expectMessage(String prefix) throws Exception {
        String message = Toast.messages.poll(5, TimeUnit.SECONDS);
        if (message == null || !message.startsWith(prefix)) throw new AssertionError(prefix + " expected, got " + message);
    }

    private static void export() throws Exception {
        PokemonDumpSettings.request(activity);
        expectMessage("Exporting");
        String token = PokemonDumpSettings.config().substring(2);
        PokemonDumpSettings.publish("{\"token\":" + token + ",\"phase\":\"done\",\"pokemon\":[],\"tags\":[]}");
    }

    public static void main(String[] args) throws Exception {
        PokemonDumpSettings.scan(activity);
        String scan=PokemonDumpSettings.config().substring(2);
        PokemonDumpSettings.publish("{token:"+scan+",phase:part,index:0,count:2,pokemon:[{dex:25,atk:15,def:15,hp:15}]}");
        assert PokemonDumpSettings.inventory()==null : "partial storage escaped";
        PokemonDumpSettings.publish("{token:"+scan+",phase:done,index:1,count:2,pokemon:[]}");
        assert PokemonDumpSettings.inventory().get(25).best==45 : "verified scan missing";
        PokemonDumpSettings.scan(activity);
        assert PokemonDumpSettings.inventory()==null : "previous scan used during refresh";
        PokemonDumpSettings.reset();
        assert PokemonDumpSettings.config().isEmpty();
        FutureTask<Void> dispatch = new FutureTask<>(() -> { export(); return null; });
        new Thread(dispatch, "test-transport").start();
        try {
            assert DocumentExport.reading.await(5, TimeUnit.SECONDS) : "provider never opened";
            dispatch.get(5, TimeUnit.SECONDS); // The provider stays blocked until the transport has returned.
            assert PokemonDumpSettings.config().isEmpty() : "native read still armed";
            PokemonDumpSettings.request(activity);
            expectMessage("An export is already running");
        } finally {
            DocumentExport.resume.countDown();
        }
        expectMessage("Exported 0 Pokemon to the selected folder");
        String first = DocumentExport.names.get(0);
        assert first.matches("pokemon-dump-[0-9]{8}-[0-9]{6}\\.json");
        String stamp = first.substring("pokemon-dump".length(), first.length() - 5);
        assert DocumentExport.names.equals(List.of(first, "pokemon-pvpoke" + stamp + ".csv", "pokemon-tags" + stamp + ".json"));

        DocumentExport.deny = true;
        export();
        expectMessage("Save failed");
        DocumentExport.deny = false;
        DocumentExport.picked = null;
        DocumentExport.names.clear();
        export();
        expectMessage("Exported 0 Pokemon to Downloads/PGRazor");
        assert DocumentExport.names.equals(List.of("pokemon-dump.json", "pokemon-pvpoke.csv", "pokemon-tags.json"));
    }
}

final class PokemonSpeciesDialog {
    static JSONObject readNames(Context context) { return null; }
}

final class DocumentExport {
    static final CountDownLatch reading = new CountDownLatch(1), resume = new CountDownLatch(1);
    static final List<String> names = new ArrayList<>();
    static Uri picked = new Uri();
    static boolean deny;

    static void chooseFolder(Activity activity, String name, Runnable direct, Consumer<Uri> folder) {
        if (picked == null) direct.run();
        else folder.accept(picked);
    }

    static VerifiedExport.Destination inFolder(Context app, Uri folder, String name, String mime) throws IOException {
        assert folder == picked;
        if (deny) throw new IOException("denied");
        return replaceDownload(app, name, mime);
    }

    static VerifiedExport.Destination replaceDownload(Context app, String name, String mime) {
        names.add(name);
        return new VerifiedExport.Destination() {
            final ByteArrayOutputStream data = new ByteArrayOutputStream();
            public OutputStream openWrite() { return data; }
            public InputStream openRead() throws IOException {
                reading.countDown();
                try {
                    if (!resume.await(15, TimeUnit.SECONDS)) throw new IOException("provider timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
                return new ByteArrayInputStream(data.toByteArray());
            }
            public boolean discard() { return true; }
        };
    }

    static String failure(IOException error, boolean picked) { return "Save failed. " + error.getMessage(); }
}
