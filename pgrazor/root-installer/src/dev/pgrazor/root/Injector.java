package dev.pgrazor.root;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.io.IOException;
import java.io.InputStream;

/**
 * The NoZygisk injection flow. Everything runs through {@link RootShell} on a worker thread: the
 * game is launched if needed, its pid and start ticks are read, the staged dex/payload/bootstrap
 * are copied into the game's cache (owned by the game uid so the bootstrap can read them), and the
 * bundled injector binary ptrace-loads libpgrazor-bootstrap.so into the running game. The
 * injector prints one JSON line; its passed/failure/stage fields become the user-facing summary.
 *
 * <p>Asset layout (written by rooted_installer.build_installer under {@code assets/pgrazor-inject/}):
 * classes.dex, payload.zip, and {@code <abi>/pgrazor-inject} + {@code <abi>/libpgrazor-bootstrap.so}
 * for every ABI the injector supports, so ptrace also works on x86_64 emulators (MuMu). The
 * game's ABI is read from its ELF header at injection time.
 */
final class Injector {
    /** Where the staged game-side files live inside the game's private cache. */
    static final String GAME_CACHE = "cache/pgrazor";
    /** App-private staging directory the assets are unpacked to before root copies them out. */
    private static final String APP_STAGE = "pgrazor-inject-stage";
    /** ABIs the injector is built for; the game's ELF header picks one at run time. */
    private static final String[] INJECT_ABIS = {"arm64-v8a", "x86_64"};
    private static final String[] ASSETS = {"classes.dex", "payload.zip",
        "arm64-v8a/pgrazor-inject", "arm64-v8a/libpgrazor-bootstrap.so",
        "x86_64/pgrazor-inject", "x86_64/libpgrazor-bootstrap.so"};
    private static final long INJECT_TIMEOUT_MS = 180_000L;

    private Injector() {}

    /** One-line diagnostic of a root command result; keeps failures observable. */
    private static String brief(RootShell.Result r) {
        String o = (r.started ? "" : "not-started; ") + (r.timedOut ? "timed-out; " : "")
            + (r.ok() ? "ok; " : "failed; ")
            + r.output.trim().replace('\n', ' ').replace('\r', ' ');
        return o.length() > 140 ? o.substring(0, 140) + "\u2026" : o;
    }

    interface Callback {
        void line(String message);
        void done(boolean success, String summary);
    }

    /** Serializes manual and watchdog injections so they never stage into the game cache at once. */
    private static final Object FLOW_LOCK = new Object();

    /** Full flow; blocking. Call from a worker thread, never the main thread. */
    static void inject(Context context, Callback callback) {
        synchronized (FLOW_LOCK) {
            String game = InstallerConfig.GAME_PACKAGE;
            callback.line("Checking root…");
            RootShell.Result root = RootShell.run("id -u", 10_000L);
            if (!root.ok()) {
                callback.done(false, "No root access: " + (root.output.isEmpty() ? "su unavailable" : root.output));
                return;
            }
            String gameUid = resolveGameUid(game, callback);
            if (gameUid == null) return;

            callback.line("Looking for the game process…");
            String pid = findGame(game);
            // Always bring the game to the foreground before injecting, even when it is already
            // running. A Unity game that is not the resumed/top activity is paused and never
            // initialises its engine, so libil2cpp.so is never mapped and the injector's
            // engine_wait times out (ENGINE_TIMEOUT). A background game can also be reaped as a
            // cached process while the installer holds the foreground. monkey is idempotent: it
            // launches the game when absent and otherwise just brings the running process to the
            // front, which also moves the installer behind the game so it stops competing for the
            // foreground while the engine loads.
            callback.line(pid == null ? "Game is not running; launching it…"
                                      : "Bringing the game to the foreground…");
            RootShell.Result launch = RootShell.run("monkey -p " + game
                + " -c android.intent.category.LAUNCHER 1", 20_000L);
            if (!launch.ok() && pid == null) {
                callback.done(false, "Could not launch the game: " + launch.output);
                return;
            }
            long deadline = System.currentTimeMillis() + 90_000L;
            while (pid == null && System.currentTimeMillis() < deadline) {
                sleep(1500L);
                pid = findGame(game);
            }
            if (pid == null) {
                callback.done(false, "The game process never appeared (90 s waiting).");
                return;
            }
            injectIntoRunningGame(context, game, gameUid, pid, callback);
        }
    }

    /**
     * Watchdog flow used by {@link AutoInjectService}: the game is already running, so this never
     * launches or waits for a process. Takes the same lock as the manual flow.
     */
    static void injectWatched(Context context, Callback callback) {
        synchronized (FLOW_LOCK) {
            String game = InstallerConfig.GAME_PACKAGE;
            RootShell.Result root = RootShell.run("id -u", 10_000L);
            if (!root.ok()) {
                callback.done(false, "Auto-inject: no root access (" + brief(root) + ")");
                return;
            }
            String gameUid = resolveGameUid(game, callback);
            if (gameUid == null) return;
            String pid = findGame(game);
            if (pid == null) {
                callback.done(false, "Auto-inject: the game exited before injection could start.");
                return;
            }
            injectIntoRunningGame(context, game, gameUid, pid, callback);
        }
    }

    /**
     * The game uid via direct stat, with a package-manager fallback for root managers that confine
     * what the su session can see. Reports through {@code callback} and returns null on failure.
     */
    private static String resolveGameUid(String game, Callback callback) {
        RootShell.Result uidResult = RootShell.run("stat -c %u /data/data/" + game, 10_000L);
        String uidText = uidResult.ok() ? uidResult.output.trim() : "";
        RootShell.Result pmResult = null;
        if (uidText.isEmpty()) {
            // Direct stat failed or was denied -- some root managers confine what their
            // su session can touch. The package manager runs inside system_server, so
            // its answer does not depend on the su session's own filesystem access.
            pmResult = RootShell.run("pm list packages -U " + game, 10_000L);
            // Output looks like: package:com.nianticlabs.pokemongo uid:10210
            Matcher uidMatcher = Pattern.compile("uid:\\s*(\\d+)").matcher(pmResult.output);
            if (uidMatcher.find()) uidText = uidMatcher.group(1);
        }
        if (uidText.isEmpty()) {
            callback.done(false, "Pok\u00e9mon GO is not installed (" + game + ")."
                + "\nstat: " + brief(uidResult)
                + (pmResult == null ? "" : "\npm: " + brief(pmResult)));
            return null;
        }
        if (pmResult != null) {
            callback.line("Direct check was blocked; resolved the game via the package manager.");
        }
        return uidText;
    }

    /** Everything after the pid is known: start ticks, staging, ptrace load, summary. */
    private static void injectIntoRunningGame(Context context, String game, String gameUid, String pid,
            Callback callback) {
        callback.line("Game pid " + pid + "; reading start ticks…");
        RootShell.Result stat = RootShell.run("cat /proc/" + pid + "/stat", 10_000L);
        String ticks = startTicks(stat.output);
        if (ticks == null) {
            callback.done(false, "Could not read the game's start ticks (did it exit?).");
            return;
        }

        callback.line("Staging mod files into the game cache…");
        RootShell.Result stage;
        try {
            stage = stageAssets(context, game, gameUid, pid);
        } catch (IOException copyFailed) {
            callback.done(false, "Could not stage the mod files: " + copyFailed.getMessage());
            return;
        }
        if (!stage.ok()) {
            callback.done(false, "Staging failed: " + stage.output);
            return;
        }

        String library = "/data/data/" + game + "/" + GAME_CACHE + "/libpgrazor-bootstrap.so";
        String payload = "/data/data/" + game + "/" + GAME_CACHE + "/payload.zip";
        String dex = "/data/data/" + game + "/" + GAME_CACHE + "/classes.dex";
        String dataDir = "/data/data/" + game;

        callback.line("Injecting (waits for the game engine, up to 60 s)…");
        String[] learned = learnRoute(context);
        String[] fallback = "fd".equals(learned[0]) ? new String[] {"path", "attach"} : new String[] {"fd", "seize"};
        RootShell.Result result = RootShell.run(injectCommand(context, pid, ticks, library, payload, dex, dataDir, game, learned[0], learned[1]),
            INJECT_TIMEOUT_MS);
        if (!result.ok() && result.started) {
            callback.line("First attempt failed; retrying with the " + fallback[0] + "/" + fallback[1] + " route\u2026");
            result = RootShell.run(injectCommand(context, pid, ticks, library, payload, dex, dataDir, game, fallback[0], fallback[1]),
                INJECT_TIMEOUT_MS);
        }
        if (result.ok()) rememberRoute(context, learned[0].equals(fallback[0]) && learned[1].equals(fallback[1])
            ? fallback[0] : learned[0], learned[0].equals(fallback[0]) && learned[1].equals(fallback[1])
            ? fallback[1] : learned[1]);
        String summary = summarize(result);
        callback.done(result.ok(), summary);
    }

    /**
     * The (route, trace) combination that worked last time on this device, so the common case
     * skips the guaranteed-slow failed first attempt. Defaults to fd/seize, which is the
     * fastest when PTRACE_SEIZE is permitted. Stored in the app-private preferences and only
     * ever updated after a passed injection, so a single fluke cannot poison it.
     */
    static final String[] DEFAULT_ROUTE = {"fd", "seize"};

    static String[] learnRoute(Context context) {
        String route = AutoInjectService.prefs(context).getString("lastRoute", "fd");
        String trace = AutoInjectService.prefs(context).getString("lastTrace", "seize");
        /* Only the four documented combinations are valid; anything else falls back. */
        boolean valid = ("fd".equals(route) || "path".equals(route))
            && ("seize".equals(trace) || "attach".equals(trace));
        return valid ? new String[] {route, trace} : DEFAULT_ROUTE.clone();
    }

    static void rememberRoute(Context context, String route, String trace) {
        AutoInjectService.prefs(context).edit()
            .putString("lastRoute", route)
            .putString("lastTrace", trace)
            .apply();
    }

    // The injector runs as root, so the binary must live somewhere shell users cannot swap:
    // prefer a root-owned /data/adb/pgrazor directory (present on Magisk, KernelSU and APatch)
    // and fall back to the app's private files directory, which only this app (uid) and root
    // can write. /data/local/tmp is never exec'd from: it is world-writable, so any app with
    // storage access could replace the binary between the copy and the run. The prefix
    // re-checks which copy exists at run time, mirroring stageAssets().
    private static final String INJECT_BIN_DIR = "/data/adb/pgrazor";

    /** Directory holding the app-private fallback copies of the injector binaries, per ABI. */
    static String injectBinFallback(Context context) {
        return context.getFilesDir().getPath() + "/pgrazor-inject";
    }

    private static String injectBinPrefix(Context context, String pid) {
        String fallback = injectBinFallback(context);
        // Same e_machine check stageAssets() uses, so the exec'd binary matches the staged .so.
        String pickAbi = "A=$(if [ \"$(od -An -j18 -N2 -tx1 /proc/" + pid + "/exe 2>/dev/null"
            + " | tr -d ' \\n')\" = 3e00 ]; then echo x86_64; else echo arm64-v8a; fi);";
        return pickAbi
            + " if [ -x " + INJECT_BIN_DIR + "/$A/pgrazor-inject ]; then B=" + INJECT_BIN_DIR + "/$A/pgrazor-inject;"
            + " elif [ -x " + fallback + "/$A/pgrazor-inject ]; then B=" + fallback + "/$A/pgrazor-inject;"
            + " else echo \"pgrazor-inject not staged\" >&2; false; fi && \"$B\"";
    }

    private static String injectCommand(Context context, String pid, String ticks, String library, String payload,
            String dex, String dataDir, String game, String route, String trace) {
        // --package lets the injector relocate to the game's current main process if this pid
        // exits or restarts while the engine is still loading (e.g. an update mid-launch).
        return injectBinPrefix(context, pid) + " --pid " + pid + " --start " + ticks
            + " --library " + library + " --entry pgrazor_inject_bootstrap"
            + " --payload " + payload + " --dex " + dex + " --data " + dataDir
            + " --package " + game
            + " --route " + route + " --trace " + trace + " --engine-wait 60000";
    }

    /** Unpacks the bundled assets, then has root copy them into the game's cache with game ownership. */
    private static RootShell.Result stageAssets(Context context, String game, String gameUid, String pid)
            throws IOException {
        File stageDir = new File(context.getFilesDir(), APP_STAGE);
        // The directory may not exist yet (fresh install, or cleared data): create it before
        // writing the .tmp files into it, or the first FileOutputStream dies with ENOENT.
        if (!stageDir.isDirectory() && !stageDir.mkdirs() && !stageDir.isDirectory()) {
            throw new IOException("Cannot create " + stageDir);
        }
        for (String name : ASSETS) {
            File target = new File(stageDir, name);
            if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs()
                    && !target.getParentFile().isDirectory()) {
                throw new IOException("Cannot create " + target.getParentFile());
            }
            File temp = new File(target.getPath() + ".tmp");
            try (InputStream in = context.getAssets().open(InstallerConfig.INJECT_DIR + "/" + name);
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                out.getFD().sync();
            }
            // Only an existing stale file needs deleting; a missing one is the fresh-install case.
            if (target.exists() && !target.delete()) throw new IOException("Cannot replace " + target);
            if (!temp.renameTo(target)) throw new IOException("Cannot stage " + target);
        }
        String src = context.getFilesDir().getPath() + "/" + APP_STAGE;
        // Some root managers confine their su sessions to a different /data mount view, so
        // /data/data/<game> may not be visible there. The /proc/<pid>/root prefix always resolves
        // into the game's own mount namespace, so prefer it and fall back to the plain path.
        String gameRoot = "/data/data/" + game;
        String procRoot = "/proc/" + pid + "/root" + gameRoot;
        // The bootstrap (running as the game) reads dex + payload from this cache; route fd lets the
        // injector open the .so itself, but the path fallback still needs game read access.
        String cache = "$C/" + GAME_CACHE;
        String fallbackDir = injectBinFallback(context);
        // e_machine lives at offset 0x12 of the ELF header, little-endian: 0x3E is x86_64.
        // Anything else (including an unreadable header) falls back to arm64-v8a, the phone case.
        String pickAbi = "if [ \"$(od -An -j18 -N2 -tx1 " + "/proc/" + pid + "/exe 2>/dev/null"
            + " | tr -d ' \\n')\" = 3e00 ]; then A=x86_64; else A=arm64-v8a; fi";
        String script = pickAbi
            + " && if [ -d " + procRoot + " ]; then C=" + procRoot + "; else C=" + gameRoot + "; fi"
            + " && rm -rf " + cache + " && mkdir -p " + cache
            + " && cp " + src + "/classes.dex " + src + "/payload.zip " + src + "/$A/libpgrazor-bootstrap.so " + cache + "/"
            + " && chown " + gameUid + ":" + gameUid + " " + cache + "/*"
            + " && chmod 400 " + cache + "/*"
            + " && chcon u:object_r:app_data_file:s0 " + cache + "/* 2>/dev/null; true"
            // Stage the injector where shell cannot replace it: /data/adb first, then the
            // app-private files directory (only this app and root can write it) as fallback.
            + " && { mkdir -p " + INJECT_BIN_DIR + "/$A 2>/dev/null"
            + " && cp " + src + "/$A/pgrazor-inject " + INJECT_BIN_DIR + "/$A/pgrazor-inject"
            + " && chown 0:0 " + INJECT_BIN_DIR + "/$A/pgrazor-inject"
            + " && chmod 700 " + INJECT_BIN_DIR + "/$A/pgrazor-inject; }"
            + " || { mkdir -p " + fallbackDir + "/$A"
            + " && cp " + src + "/$A/pgrazor-inject " + fallbackDir + "/$A/pgrazor-inject"
            + " && chown 0:0 " + fallbackDir + "/$A/pgrazor-inject"
            + " && chmod 700 " + fallbackDir + "/$A/pgrazor-inject; }"
            + " && ls -la " + cache;
        return RootShell.run(script, 60_000L);
    }

    /** Package-private: the auto-inject watchdog polls with this too. */
    static String findGame(String game) {
        RootShell.Result result = RootShell.run("pidof " + game, 8_000L);
        String output = result.output.trim();
        if (output.isEmpty()) return null;
        // pidof lists EVERY process of the package, including ":suffix" children (webview,
        // safety-net) that never map the game engine. Pair each pid with its argv[0] and prefer
        // an exact package-name match; fall back to pidof's first pid so behaviour never
        // regresses to "game not found".
        RootShell.Result argv = RootShell.run(
            "for p in " + output + "; do printf '%s %s\\n' \"$p\" \"$(tr '\\0' ' ' < /proc/$p/cmdline 2>/dev/null)\"; done",
            8_000L);
        String first = null;
        if (argv.ok()) {
            for (String line : argv.output.split("\\r?\\n")) {
                int space = line.indexOf(' ');
                if (space <= 0) continue;
                String pid = line.substring(0, space);
                if (!pid.matches("\\d+")) continue;
                if (first == null) first = pid;
                if (line.substring(space + 1).trim().equals(game)) return pid;
            }
        }
        // pidof prints space-separated pids; take the first.
        int space = output.indexOf(' ');
        String head = space > 0 ? output.substring(0, space) : output;
        if (head.matches("\\d+")) return head;
        return first;
    }

    /** /proc/pid/stat field 22 (start ticks). Field 2 is (comm) and may contain spaces, so split after the last ')'. */
    static String startTicks(String statOutput) {
        int close = statOutput.lastIndexOf(')');
        if (close < 0) return null;
        String[] fields = statOutput.substring(close + 1).trim().split("\\s+");
        // After (comm) the remainder starts at field 3; start time is field 22 -> index 19.
        return fields.length >= 20 ? fields[19] : null;
    }

    /** Parses the injector's JSON report line into a one-line summary. */
    static String summarize(RootShell.Result result) {
        String output = result.output;
        int start = output.indexOf("{\"event\":\"pgrazor_inject\"");
        if (start >= 0) {
            int end = output.indexOf('\n', start);
            String line = end > start ? output.substring(start, end) : output.substring(start);
            try {
                JSONObject json = new JSONObject(line);
                String stage = json.optString("stage", "?");
                String detail = json.optString("detail", "");
                if (json.optBoolean("passed")) {
                    return "Injected into pid " + json.optInt("pid") + " (stage " + stage + ")."
                        + (detail.isEmpty() ? "" : " " + detail);
                }
                return "Injection failed at stage " + stage + ": " + json.optString("failure", "?")
                    + " (errno " + json.optInt("errno") + ") " + detail;
            } catch (Exception parse) {
                return "Injector reported: " + line;
            }
        }
        if (result.timedOut) return "The injector timed out; the game may still be loading. Try again once it is on the map.";
        if (!result.started) return "Could not run the injector: " + output;
        String tail = output.trim();
        if (tail.length() > 300) tail = tail.substring(tail.length() - 300);
        return "Injector exited " + result.code + ": " + tail;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
