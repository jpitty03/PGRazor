package dev.pgrazor;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

/**
 * Stage 0 of the rooted (Zygisk) build. The Zygisk loader calls {@link #start} in the game's main
 * process after specialization, before ActivityThread.main, through a throwaway loader whose parent
 * is the system loader.
 *
 * <p>This class must reference only JDK and Android classes. It creates the real PGRazor class
 * loader, whose parent resolves framework classes normally and game classes through the game's own
 * class loader once that exists, then hands control to {@code RootedRuntime} inside it.
 */
public final class RootedEntry {
    private RootedEntry() {}

    public static void start(byte[] dex, byte[] payload, String dataDir) throws Exception {
        startInternal(dex, payload, dataDir, null);
    }

    /**
     * External-injection entry: called by the native bootstrap library after the game is already
     * running (standalone injector path, no Zygisk). The game's class loader already exists, so it
     * is published to the delegate immediately instead of waiting for a later hook.
     */
    public static void startExternal(byte[] dex, byte[] payload, String dataDir, ClassLoader gameLoader)
            throws Exception {
        // Marks the ptrace path: RootedRuntime relaxes the onCreate-hook failure and arms the
        // startup watchdog for this path only (the Zygisk loader calls start() without it).
        System.setProperty("pgrazor.external", "1");
        startInternal(dex, payload, dataDir, gameLoader);
    }

    private static void startInternal(byte[] dex, byte[] payload, String dataDir, ClassLoader gameLoader)
            throws Exception {
        File directory = new File(new File(dataDir, "code_cache"), "pgrazor-root");
        directory.mkdirs();
        // entry.log is a debug aid: only written when a "debug" marker file exists.
        File traceFile = new File(directory, "debug").isFile() ? new File(directory, "entry.log") : null;
        trace(traceFile, "startInternal enter; gameLoader=" + gameLoader);
        GameDelegate parent = new GameDelegate();
        if (gameLoader != null) parent.accept(gameLoader);
        ClassLoader runtime = null;
        String libDir = System.getProperty("pgrazor.gameNativeLibDir");
        if (libDir != null && libDir.length() > 0) {
            // Translated runtimes (MuMu): an InMemoryDexClassLoader has no library path, so its
            // linker namespace expects the host architecture and System.load of the ARM64 gameplay
            // core fails with "is for EM_AARCH64 (183) instead of EM_X86_64 (62)". Create the
            // module loader as a DexClassLoader whose namespace carries the game's native library
            // directory instead, so ARM64 libraries load inside it.
            try {
                File dexFile = new File(directory, "runtime-" + android.os.Process.myPid() + ".dex");
                try (FileOutputStream out = new FileOutputStream(dexFile)) { out.write(dex); }
                runtime = new dalvik.system.DexClassLoader(dexFile.getAbsolutePath(), null, libDir, parent);
                trace(traceFile, "namespace loader created; libDir=" + libDir);
            } catch (Throwable error) {
                trace(traceFile, "DexClassLoader failed (" + error + "); falling back to in-memory");
            }
        }
        if (runtime == null) runtime = new dalvik.system.InMemoryDexClassLoader(ByteBuffer.wrap(dex), parent);
        trace(traceFile, "runtime loader created: " + runtime);
        Class<?> root = Class.forName("dev.pgrazor.RootedRuntime", true, runtime);
        trace(traceFile, "RootedRuntime resolved: " + root);
        try {
            root.getMethod("start", byte[].class, String.class, Consumer.class)
                .invoke(null, payload, dataDir, parent);
            trace(traceFile, "RootedRuntime.start returned");
        } catch (java.lang.reflect.InvocationTargetException e) {
            trace(traceFile, "RootedRuntime.start threw: " + e.getCause());
            throw e;
        }
    }

    private static void trace(File file, String message) {
        if (file == null) return;
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write((System.currentTimeMillis() + " " + message + "\n").getBytes("UTF-8"));
        } catch (Throwable ignored) {}
    }

    /** Parent of the PGRazor loader: framework classes first, then the game's loader once published. */
    static final class GameDelegate extends ClassLoader implements Consumer<ClassLoader> {
        private volatile ClassLoader game;

        GameDelegate() { super(ClassLoader.getSystemClassLoader()); }

        /** Publishes the game's class loader once; later calls are ignored. */
        @Override public synchronized void accept(ClassLoader loader) {
            if (game == null && loader != null) game = loader;
        }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            ClassLoader target = game;
            // PGRazor classes always come from PGRazor's own dex, never from the game.
            if (target == null || name.startsWith("dev.pgrazor.")) throw new ClassNotFoundException(name);
            return target.loadClass(name);
        }
    }
}
