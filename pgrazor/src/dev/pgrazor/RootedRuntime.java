package dev.pgrazor;

import android.app.Application;
import android.app.Instrumentation;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import java.io.*;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONObject;

/**
 * Stage 1 of PGRazor Root, running inside PGRazor's own class loader.
 *
 * <p>Extracts the payload into the game's private storage, loads the host-ABI ART hook library and
 * hooks {@link Instrumentation#callApplicationOnCreate}. That runs right after the game's content
 * providers are installed and before Application.onCreate: the same point where the patched APK's
 * BootstrapProvider starts. There it checks the game version, installs the bridge hooks and runs
 * the shared startup ({@link BootstrapProvider#start}). Any failure leaves the game unmodified.
 */
public final class RootedRuntime {
    static final String TAG = "PGRazor-root";
    private static Consumer<ClassLoader> gameLoader;
    /** Guards against starting twice when the late-injection fallback and the hook both fire. */
    private static final java.util.concurrent.atomic.AtomicBoolean STARTED = new java.util.concurrent.atomic.AtomicBoolean(false);

    private RootedRuntime() {}

    static volatile File traceFile;

    static void trace(String message) {
        try {
            File file = traceFile;
            if (file == null) return;
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write((System.currentTimeMillis() + " " + message + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}
    }

    public static void start(byte[] payload, String dataDir, Consumer<ClassLoader> loader) throws Exception {
        gameLoader = loader;
        // The ptrace injector sets this property before calling in; the Zygisk loader does not.
        // The non-fatal hook decline and the startup watchdog apply to the external path only,
        // so Zygisk users keep the original strict behaviour.
        boolean external = System.getProperty("pgrazor.external") != null;
        File directory = new File(new File(dataDir, "code_cache"), "pgrazor-root");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create " + directory);
        // entry.log/trace.log are debug aids; they stay off unless a "debug" marker file exists.
        if (new File(directory, "debug").isFile()) traceFile = new File(directory, "trace.log");
        trace("start enter; external=" + external);
        if (System.getProperty("pgrazor.art.loaded") != null) {
            // A previous injection already loaded libpgrazor-art.so under an earlier loader. A
            // second System.load of the same file from a fresh loader throws UnsatisfiedLinkError;
            // the runtime the first call armed (onCreate hook or watchdog) owns startup, so exit.
            Log.i(TAG, "ART runtime already loaded in this process; first runtime owns startup");
            trace("exit: art already loaded in process");
            return;
        }
        File archive = new File(directory, "payload.zip");
        writeIfChanged(archive, payload);
        PgAssets.usePayload(archive, directory);
        String abi = hostAbi();
        File art = extract(archive, "pgrazor/" + abi + "/libpgrazor-art.so", new File(directory, "libpgrazor-art.so"));
        System.load(art.getAbsolutePath());
        NativeJavaHooks.loaded = true;
        System.setProperty("pgrazor.art.loaded", "1");
        trace("art loaded; ready=" + NativeJavaHooks.ready());
        if (!NativeJavaHooks.ready()) throw new IllegalStateException("ART hooks unavailable on " + abi);
        AppCreate hook = new AppCreate();
        Method target = Instrumentation.class.getDeclaredMethod("callApplicationOnCreate", Application.class);
        trace("hooking callApplicationOnCreate");
        if (external) {
            // External path only: Niantic pre-hooks callApplicationOnCreate with its own
            // trampoline and the safety guard declines to stack on it. That decline must not
            // block startup here - the watchdog in startIfApplicationAlreadyExists covers it.
            try {
                hookOnCreate(hook, target);
            } catch (Throwable failure) {
                Log.w(TAG, "callApplicationOnCreate hook unavailable; watchdog covers startup", failure);
                trace("hook threw: " + failure);
            }
        } else {
            hookOnCreate(hook, target);
        }
        Log.i(TAG, "runtime ready abi=" + abi + " pid=" + android.os.Process.myPid());
        trace("runtime ready");
        if (external) startIfApplicationAlreadyExists();
    }

    /** Installs the onCreate hook; throws when the safety guard declines to stack on it. */
    private static void hookOnCreate(AppCreate hook, Method target) throws Exception {
        synchronized (hook) {
            hook.backup = NativeJavaHooks.hook(target, hook, AppCreate.class.getMethod("invoke", Object[].class));
            if (hook.backup == null) throw new IllegalStateException("Application hook refused");
            hook.backup.setAccessible(true);
        }
        trace("hook installed");
    }

    /**
     * Late-injection safety net. The hook above only helps when injection beats the game's
     * Application.onCreate; an external injector that lands after it (the usual case for the
     * standalone path) would wait forever on an event that already passed. If the process's
     * Application already exists, start PGRazor right away on the main thread instead.
     */
    private static void startIfApplicationAlreadyExists() {
        try {
            Class<?> threadClass = Class.forName("android.app.ActivityThread");
            Method current = threadClass.getDeclaredMethod("currentApplication");
            Application app = (Application) current.invoke(null);
            if (app != null) {
                Log.i(TAG, "Application already running (pid " + android.os.Process.myPid() + "); starting PGRazor directly");
                trace("app exists; posting startPgrazor");
                new Handler(Looper.getMainLooper()).post(() -> startPgrazor(app));
                return;
            }
            Log.i(TAG, "Application not created yet; arming watchdog in case the onCreate hook is unavailable");
            trace("no app yet; watchdog armed");
            awaitApplication(threadClass, current);
        } catch (Throwable failure) {
            Log.w(TAG, "Cannot check Application state; relying on the onCreate hook", failure);
            trace("app state check threw: " + failure);
        }
    }

    /**
     * Fallback for when the onCreate hook never fires - Niantic pre-hooks callApplicationOnCreate
     * and the safety guard declines to stack on it, or injection lands before the main looper
     * exists. Polls until the game's Application appears, then starts on the main thread. The
     * onCreate hook and this watchdog can both fire; the STARTED CAS keeps startup once.
     */
    private static void awaitApplication(Class<?> threadClass, Method current) {
        Thread watchdog = new Thread(() -> {
            for (int attempt = 0; attempt < 1200; attempt++) {
                if (STARTED.get()) return;
                try {
                    Application app = (Application) current.invoke(null);
                    Looper main = Looper.getMainLooper();
                    if (app != null && main != null) {
                        Log.i(TAG, "Watchdog saw Application after " + attempt + " polls; starting PGRazor directly");
                        trace("watchdog fired at attempt " + attempt);
                        new Handler(main).post(() -> startPgrazor(app));
                        return;
                    }
                } catch (Throwable ignored) {
                    // The lookup can fail while the process is still starting; keep polling.
                }
                try { Thread.sleep(50); } catch (InterruptedException e) { return; }
            }
            Log.w(TAG, "Watchdog timed out after 60s; PGRazor stays off unless the onCreate hook fires");
            trace("watchdog timed out");
        }, "pgrazor-start-watchdog");
        watchdog.start();
    }

    /** The process's own ABI from /proc/self/exe; os.arch follows the kernel, which MuMu reports as aarch64. */
    static String hostAbi() throws IOException {
        String abi = RuntimeAbi.nativeProcessAbi();
        if (!abi.equals("arm64-v8a") && !abi.equals("x86_64")) throw new IOException("Unsupported process ABI " + abi);
        return abi;
    }

    /** Runs before the game's Application.onCreate on the main thread. Never throws into the game. */
    private static void startPgrazor(Application app) {
        if (!STARTED.compareAndSet(false, true)) return;
        trace("startPgrazor enter");
        try {
            gameLoader.accept(app.getClassLoader());
            trace("gameLoader published to hooks");
            JSONObject target = new JSONObject(readText(app, "pgrazor/rooted/target.json"));
            trace("target.json loaded");
            PackageInfo installedPackage = app.getPackageManager().getPackageInfo(app.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (!app.getPackageName().equals(target.getString("package")) || !trustedCertificate(installedPackage, target.getString("certificateSha256"))) {
                trace("signature rejected");
                Log.e(TAG, "PGRazor Root requires the official game signature; PGRazor stays off");
                return;
            }
            long supported = target.getLong("versionCode");
            long installed = installedPackage.getLongVersionCode();
            trace("version check installed=" + installed + " supported=" + supported);
            if (installed != supported) {
                String message = "PGRazor Root supports Pokémon GO " + target.optString("versionName") + ". This game version isn't supported yet, so PGRazor is off.";
                Log.w(TAG, message + " installed=" + installed);
                new Handler(Looper.getMainLooper()).postDelayed(() -> Toast.makeText(app, message, Toast.LENGTH_LONG).show(), 4000);
                return;
            }
            trace("installing bridge hooks");
            if (!RootedHooks.install(app, app.getClassLoader())) {
                Log.e(TAG, "bridge hooks incomplete; PGRazor stays off");
                trace("bridge hooks incomplete");
                return;
            }
            if (!BootstrapProvider.start(app)) Log.e(TAG, "PGRazor startup declined");
            else {
                Log.i(TAG, "PGRazor started for " + target.optString("versionName"));
                // The external path usually lands after the game's main activity is already
                // resumed, so the lifecycle callbacks alone would miss the first one and the
                // HUD would never show. On the Zygisk path this is a harmless no-op: nothing
                // is resumed yet when the onCreate hook fires.
                Control.replayMissedResume();
            }
            trace("bootstrap start returned");
        } catch (Throwable failure) {
            Log.e(TAG, "PGRazor startup failed; game continues unmodified", failure);
            trace("startPgrazor threw: " + failure);
        }
    }

    private static boolean trustedCertificate(PackageInfo info, String expected) throws Exception {
        if (info.signingInfo == null) return false;
        Signature[] signers = info.signingInfo.getApkContentsSigners();
        if (signers == null || signers.length != 1) return false;
        byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(signers[0].toByteArray());
        StringBuilder hex = new StringBuilder();
        for (byte value : hash) hex.append(Character.forDigit((value >>> 4) & 15, 16)).append(Character.forDigit(value & 15, 16));
        return expected.equalsIgnoreCase(hex.toString());
    }

    private static String readText(Application app, String name) throws IOException {
        try (InputStream in = PgAssets.open(app, name); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void writeIfChanged(File file, byte[] data) throws IOException {
        if (file.isFile() && file.length() == data.length && java.util.Arrays.equals(read(file), data)) return;
        File temp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) { out.write(data); out.getFD().sync(); }
        if (!temp.renameTo(file)) throw new IOException("Cannot replace " + file);
    }

    private static byte[] read(File file) throws IOException {
        byte[] data = new byte[(int) file.length()];
        try (DataInputStream in = new DataInputStream(new FileInputStream(file))) { in.readFully(data); }
        return data;
    }

    private static File extract(File archive, String name, File destination) throws IOException {
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null) throw new FileNotFoundException(name);
            File temp = new File(destination.getPath() + ".tmp");
            try (InputStream in = zip.getInputStream(entry); FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            }
            if (destination.exists() && !destination.setWritable(true)) throw new IOException("Cannot replace " + destination);
            if (!temp.renameTo(destination) || !destination.setReadOnly()) throw new IOException("Cannot install " + destination);
        }
        return destination;
    }

    /** Hook on Instrumentation.callApplicationOnCreate: start PGRazor once, then run the original. */
    public static final class AppCreate {
        private Method backup;
        private boolean ran;

        public Object invoke(Object[] args) throws Throwable {
            Method original;
            boolean first;
            synchronized (this) { original = backup; first = !ran; ran = true; }
            if (original == null) throw new IllegalStateException("Application backup not published");
            if (first && args.length == 2 && args[1] instanceof Application) startPgrazor((Application) args[1]);
            try { return original.invoke(args[0], args[1]); }
            catch (InvocationTargetException error) { throw error.getCause(); }
        }
    }
}
