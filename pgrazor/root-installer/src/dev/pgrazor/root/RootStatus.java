package dev.pgrazor.root;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import java.io.File;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * A read-only snapshot of the device's root solution, Zygisk provider, installed PGRazor module and
 * the official Pokémon GO install. Everything reported here is observed, never assumed: unknown
 * states are labelled "Unknown" rather than guessed. Detection runs one root shell probe and a
 * PackageManager query; {@link #detect} must be called off the main thread because of the probe.
 *
 * <p>Writes are limited to explicit user actions: {@link #install}, {@link #setInjection},
 * and {@link #reboot}. It makes no changes during detection.
 */
final class RootStatus {
    enum Manager { NONE, MAGISK, KERNELSU, APATCH }

    /** One read-only probe. Nested double quotes inside $(...) open a fresh shell quoting context. */
    // The generic zygisk/-directory scan skips "pgrazor": PGRazor's own module ships that
    // directory too, and counting it would report the module itself as a Zygisk provider.
    private static final String PROBE = String.join("\n",
        "S=/data/adb/modules",
        "echo \"ROOT=$(id -u 2>/dev/null)\"",
        "echo \"MAGISK=$(magisk -V 2>/dev/null)\"",
        "echo \"KSUD=$(command -v ksud 2>/dev/null)\"",
        "[ -x /system/xbin/dusk ] && echo DUSK=/system/xbin/dusk",
        "[ -x /data/adb/ksud ] && echo KSUDPATH=/data/adb/ksud",
        "echo \"APD=$(command -v apd 2>/dev/null)\"",
        "[ -x /data/adb/apd ] && echo APDPATH=/data/adb/apd",
        "echo \"ZYGISK=$(magisk --sqlite \"select value from settings where key='zygisk'\" 2>/dev/null)\"",
        "for z in zygisksu rezygisk; do if [ -d \"$S/$z\" ]; then if [ -f \"$S/$z/disable\" ] || [ -f \"$S/$z/remove\" ]; then echo ZYGDISABLED=$z; else echo ZYGMOD=$z; fi; fi; done",
        "if [ -d /data/adb/krizygisk ] && grep -rqs 'active=1' /data/adb/krizygisk 2>/dev/null && [ ! -f \"$S/krizygisk/disable\" ] && [ ! -f \"$S/krizygisk/remove\" ]; then echo ZYGP=krizygisk; fi",
        "for m in $S/*/; do n=$(basename \"$m\"); if [ \"$n\" != pgrazor ] && [ -d \"$m/zygisk\" ] && [ ! -f \"$m/disable\" ] && [ ! -f \"$m/remove\" ]; then echo ZYGENV=$n; fi; done",
        RootModuleState.PROBE);

    boolean rooted;
    Manager manager = Manager.NONE;
    String managerBinary;                 // binary/path used to install the module
    String managerLabel = "Not detected";
    boolean managerSupported;             // Magisk >= 27000, or KernelSU/APatch present
    int magiskVersion;

    boolean zygiskActive;
    String zygiskLabel = "Unknown";

    String moduleLabel = "Not installed";
    boolean toggleSupported;              // live module advertises the on/off switch (toggle-v1 marker)
    boolean injectionOff;                 // live injection-off flag set: installed but injection paused
    boolean rebootNeeded;                 // a staged update must be rebooted once to apply
    private RootModuleState module;       // pure interpretation of the module half of the probe

    boolean gameInstalled;
    long gameVersionCode;
    String gameVersionName = "";
    boolean gameVersionMatch;
    boolean gameCertTrusted;
    boolean gameViaRoot;                 // PM hid the package (OEM visibility quirk); root confirmed it instead
    String gameDetectNote = "";          // raw outcome of the root fallback, logged so failures are diagnosable

    String rawProbe = "";                 // surfaced in the on-screen log for transparency

    /** Blocks on a root probe (bounded by RootShell), then reads the game package. Off-main-thread. */
    static RootStatus detect(Context context) {
        RootStatus status = new RootStatus();
        RootShell.Result probe = RootShell.run(PROBE, 15000);
        status.rawProbe = probe.output;
        Map<String, String> values = new HashMap<>();
        if (probe.started && !probe.timedOut) {
            for (String line : probe.output.split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) values.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        }
        status.rooted = "0".equals(values.get("ROOT"));
        status.resolveManager(values);
        status.resolveZygisk(values);
        status.module = RootModuleState.parse(values, status.rooted);
        status.toggleSupported = status.module.toggleSupported;
        status.injectionOff = status.module.injectionOff;
        status.rebootNeeded = status.module.rebootNeeded;
        status.moduleLabel = status.module.label;
        status.readGame(context);
        return status;
    }

    private void resolveManager(Map<String, String> values) {
        String magisk = values.get("MAGISK");
        if (magisk != null && magisk.matches("\\d+")) {
            magiskVersion = Integer.parseInt(magisk);
            manager = Manager.MAGISK;
            managerBinary = "magisk";
            managerSupported = magiskVersion >= 27000;
            managerLabel = "Magisk (" + magiskVersion + ")" + (managerSupported ? "" : " — needs v27+ (27000)");
            return;
        }
        String ksu = firstNonEmpty(values.get("KSUD"), values.get("DUSK"), values.get("KSUDPATH"));
        if (ksu != null) {
            manager = Manager.KERNELSU;
            managerBinary = ksu;
            managerSupported = true;
            managerLabel = "KernelSU (" + ksu + ")";
            return;
        }
        String apd = firstNonEmpty(values.get("APD"), values.get("APDPATH"));
        if (apd != null) {
            manager = Manager.APATCH;
            managerBinary = apd;
            managerSupported = true;
            managerLabel = "APatch (" + apd + ")";
        }
    }

    private void resolveZygisk(Map<String, String> values) {
        String module = values.get("ZYGMOD");
        String magiskSetting = values.get("ZYGISK");
        String provider = values.get("ZYGP");
        String zygEnv = values.get("ZYGENV");
        if (module != null) {
            zygiskActive = true;
            zygiskLabel = "Configured (" + module + ")";
        } else if (provider != null) {
            zygiskActive = true;
            zygiskLabel = "Active (" + provider + ")";
        } else if (zygEnv != null) {
            zygiskActive = true;
            zygiskLabel = "Provider loaded (" + zygEnv + ")";
        } else if (magiskSetting != null && magiskSetting.contains("value=1")) {
            zygiskActive = true;
            zygiskLabel = "Enabled";
        } else if (values.containsKey("ZYGDISABLED")) {
            zygiskLabel = "Provider disabled or pending removal";
        } else if (magiskSetting != null && magiskSetting.contains("value=0")) {
            zygiskLabel = "Disabled — turn Zygisk on";
        } else if (manager == Manager.MAGISK) {
            zygiskLabel = "Unknown — check Zygisk in Magisk";
        } else if (manager == Manager.KERNELSU || manager == Manager.APATCH) {
            zygiskLabel = "Unknown — needs Zygisk Next or ReZygisk";
        }
    }

    private void readGame(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                .getPackageInfo(InstallerConfig.GAME_PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES);
            gameInstalled = true;
            gameVersionCode = info.getLongVersionCode();
            gameVersionName = info.versionName == null ? "" : info.versionName;
            gameVersionMatch = gameVersionCode == InstallerConfig.GAME_VERSION_CODE;
            gameCertTrusted = certificateTrusted(info);
        } catch (PackageManager.NameNotFoundException absent) {
            gameInstalled = false;
            // Some OEM builds (ColorOS 17 seen in the wild) hide installed packages from
            // third-party apps even with <queries>. Root is the source of truth for
            // injection anyway: check the data dirs and root pm path, and record exactly
            // what each check returned so a failure is diagnosable from the log alone.
            RootShell.Result dirs = RootShell.run(
                "if [ -d /data/data/" + InstallerConfig.GAME_PACKAGE + " ] || [ -d /data/user/0/"
                    + InstallerConfig.GAME_PACKAGE + " ]; then echo GAME_DIR_PRESENT; fi", 10000);
            RootShell.Result paths = RootShell.run("pm path " + InstallerConfig.GAME_PACKAGE, 10000);
            String pmPath = paths.output == null ? "" : paths.output.trim();
            gameDetectNote = "PackageManager hid the package. Root fallback -> dirs: started=" + dirs.started
                + " timedOut=" + dirs.timedOut + " code=" + dirs.code + " marker="
                + dirs.output.contains("GAME_DIR_PRESENT") + "; pm path: "
                + (pmPath.isEmpty() ? "(empty, started=" + paths.started + " code=" + paths.code + ")"
                    : pmPath.substring(0, Math.min(pmPath.length(), 120)));
            gameViaRoot = (dirs.started && !dirs.timedOut && dirs.output.contains("GAME_DIR_PRESENT"))
                || (!pmPath.isEmpty());
            gameInstalled = gameViaRoot;
        }
    }

    /** True only for a single-signer APK whose certificate digest matches the trusted Niantic one. */
    private static boolean certificateTrusted(PackageInfo info) {
        try {
            SigningInfo signing = info.signingInfo;
            if (signing == null) return false;
            Signature[] signers = signing.getApkContentsSigners();
            if (signers == null || signers.length != 1) return false;
            return InstallerConfig.GAME_CERT_SHA256.equalsIgnoreCase(sha256(signers[0].toByteArray()));
        } catch (Exception unexpected) {
            return false;
        }
    }

    /** Install may begin only with root and a supported manager; everything else is advisory. */
    boolean canInstall() { return rooted && managerSupported; }

    /** A PGRazor module is already installed, so Install module is an update. */
    boolean moduleInstalled() { return module != null && module.installed; }

    /** The live module's version string (from module.prop), or null when not installed. */
    String moduleVersion() { return module != null ? module.version : null; }

    /** True while the root manager has the module switched on (no disable flag). */
    boolean moduleDisabled() { return module != null && module.disabled; }

    boolean moduleActive() { return module != null && module.isActive(); }

    boolean gameSupported() {
        return gameInstalled && gameCertTrusted && gameVersionMatch;
    }

    /**
     * May the live module be switched on/off right now? Requires root, a live install carrying the
     * {@code toggle-v1} marker, and no root-manager disable or removal line. Reflects this snapshot;
     * {@link #setInjection} re-validates the live state inside the shell before it writes anything.
     */
    boolean canToggle() { return module != null && module.canToggle(); }

    /** How long the bounded on/off switch (and the Off-preservation step after an update) may run. */
    private static final long TOGGLE_TIMEOUT = 20000;

    /**
     * Turns PGRazor injection on (remove the live {@code injection-off} flag) or off (create it) in
     * one bounded su command. The command re-validates the live marker and the no-disable/no-remove
     * state, writes the flag in the live and (if present) the staged module, verifies the final state,
     * force-stops the game only after successful writes, and echoes an explicit OK/FAIL token — so a
     * partial failure never looks like success. The module stays installed either way. Off-main-thread.
     */
    RootShell.Result setInjection(boolean on) {
        if (!canToggle()) return new RootShell.Result(false,false,-1,"The installed module cannot be switched. Re-check its status.");
        RootShell.Result result = RootShell.run(RootToggleCommand.command(on), TOGGLE_TIMEOUT);
        if (result.ok() && !RootToggleCommand.confirmed(on,result.output))
            return new RootShell.Result(true,false,1,result.output + "\nSwitch confirmation was missing.");
        return result;
    }

    /**
     * Installs the module, then — if injection is currently Off, read live at this moment rather than
     * from a possibly stale snapshot — carries the Off choice into the freshly staged update so it
     * survives the reboot. The returned result keeps the install's own success/uncertainty; a failure
     * or uncertain outcome of the preservation step is appended to the output as an honest warning
     * rather than being hidden. Off-main-thread; bounded.
     */
    RootShell.Result install(File zip) {
        RootShell.Result choice = RootShell.run(RootToggleCommand.LIVE_INJECTION_PROBE, 15000);
        if (!choice.ok()) return new RootShell.Result(choice.started,choice.timedOut,1,
            "Could not read the current on/off choice; module install was not started.\n" + choice.output);
        boolean wasOff = RootToggleCommand.injectionOffFromProbe(choice.output);

        RootShell.Result installed = liveApply(runInstall(zip));
        if (!installed.ok() || !wasOff) return installed;

        RootShell.Result preserved = RootShell.run(RootToggleCommand.preserveOffCommand(), TOGGLE_TIMEOUT);
        String note;
        if (preserved.ok() && RootToggleCommand.hasLine(preserved.output,RootToggleCommand.OK_PREFIX + "=preserved_off")) {
            note = "PGRazor was Off; the update keeps it Off.";
        } else if (preserved.timedOut) {
            note = "WARNING: PGRazor was Off, but keeping it Off in the update could not be confirmed. "
                + "After rebooting, turn PGRazor Off again if it came back On.";
        } else {
            note = "WARNING: PGRazor was Off, but the update may not have kept it Off. "
                + "After rebooting, turn PGRazor Off again if it came back On.";
        }
        String combined = installed.output
            + (preserved.output.isEmpty() ? "" : "\n" + preserved.output)
            + "\n" + note;
        return new RootShell.Result(installed.started, installed.timedOut, installed.code, combined);
    }

    /**
     * After a successful install, closes the game when the update was also applied to the live module
     * (the install script's live-applied marker), so its next start runs the new version. Appends
     * {@link #LIVE_APPLIED} to the output when it did; anything else leaves the reboot owed.
     */
    private static RootShell.Result liveApply(RootShell.Result installed) {
        if (!installed.ok()) return installed;
        RootShell.Result live = RootShell.run("[ -f /data/adb/modules/pgrazor/pgrazor/live-applied ] && "
            + "am force-stop com.nianticlabs.pokemongo && echo " + LIVE_APPLIED, 15000);
        if (!RootToggleCommand.hasLine(live.output, LIVE_APPLIED)) return installed;
        return new RootShell.Result(installed.started, installed.timedOut, installed.code,
            installed.output + "\n" + LIVE_APPLIED);
    }

    static final String LIVE_APPLIED = "PGRAZOR_LIVE_APPLIED=1";

    /** Runs the manager's module-install command on the copied zip. Off-main-thread; bounded. */
    private RootShell.Result runInstall(File zip) {
        String path = "\"" + zip.getAbsolutePath() + "\"";
        String command;
        switch (manager) {
            case MAGISK:
                command = "magisk --install-module " + path;
                break;
            case KERNELSU:
            case APATCH:
                command = "\"" + managerBinary + "\" module install " + path;
                break;
            default:
                return new RootShell.Result(false, false, -1, "No supported root manager detected.");
        }
        return RootShell.run(command, 180000);
    }

    /** User-tapped only. May not return if the reboot takes effect before the call completes. */
    static RootShell.Result reboot() {
        return RootShell.run("svc power reboot || reboot", 15000);
    }

    interface StatusRow { void row(String label, String value, boolean ok); }

    void describe(StatusRow out) {
        out.row("Root access: ", rooted ? "granted" : "not granted", rooted);
        out.row("Root manager: ", managerLabel, managerSupported);
        out.row("Zygisk: ", zygiskLabel, zygiskActive);
        out.row("PGRazor module: ", moduleLabel, moduleActive());
        out.row("Pokémon GO: ", describeGame(), gameSupported());
    }

    private String describeGame() {
        if (!gameInstalled) return "not installed";
        String base = (gameVersionName.isEmpty() ? "?" : gameVersionName) + " (" + gameVersionCode + ")";
        if (!gameCertTrusted) return base + " — not the official Niantic signature";
        if (gameVersionMatch) return base + " — supported";
        return base + " — not " + InstallerConfig.GAME_VERSION_NAME + "; PGRazor will stay off until it matches";
    }

    private static String firstNonEmpty(String... options) {
        for (String option : options) {
            if (option != null && !option.isEmpty()) return option;
        }
        return null;
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        return hex.toString();
    }
}
