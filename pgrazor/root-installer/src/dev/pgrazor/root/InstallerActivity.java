package dev.pgrazor.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.text.Html;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The only screen of the PGRazor installer. Styled after the original Root installer (plain
 * dark screen, honest status lines, timestamped log); the controls were redesigned around
 * ptrace injection:
 *
 *  - "Start": confirm, then inject PGRazor into the running official Pok\u00e9mon GO and launch
 *    it when it is not running. No reboot; the mod disappears when the game closes.
 *  - "Auto inject": toggles the watchdog that injects whenever the game starts.
 *  - "Zygisk Fall-back": a collapsible section holding the Zygisk-module path -- turn the
 *    module on/off, install the bundled module, or reboot. Shown on hybrid builds; on a
 *    module-only build those controls sit directly on the main screen.
 *
 * Detection is read-only; install, switching and reboot require an explicit action. All root
 * work runs off the main thread.
 */
public final class InstallerActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private static final int STATUS_OK = Color.rgb(78, 216, 160);
    private static final int STATUS_BAD = Color.rgb(255, 118, 112);

    private TextView statusView;
    private TextView logView;
    private ScrollView logScroll;
    private Button checkButton;
    private Button startButton;
    private Button autoButton;
    private Button fallbackButton;
    private Button toggleButton;
    private Button installButton;
    private Button rebootButton;
    private LinearLayout fallbackSection;

    private final boolean injectMode = InstallerConfig.INJECT_DIR != null;
    private final boolean moduleMode = InstallerConfig.MODULE_ASSET != null;
    private final boolean hybrid = injectMode && moduleMode;

    private float density = 1f;
    private boolean pendingLogged;
    private boolean fallbackShown;

    private volatile boolean busy;
    private RootStatus status;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        density = getResources().getDisplayMetrics().density;

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(32, 56, 32, 32);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = new TextView(this);
        heading.setText((hybrid || injectMode ? "PGRazor installer" : "PGRazor Root installer")
            + " v" + InstallerConfig.PGRAZOR_VERSION.replaceFirst("^v", ""));
        heading.setTextSize(24);
        heading.setTextColor(Color.WHITE);
        headerRow.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
        // Small, unobtrusive re-probe button next to the heading (the original kept a full-size
        // Re-check button; with Start/Auto inject taking the main row this stays out of the way).
        checkButton = new Button(this);
        checkButton.setText("Re-check");
        checkButton.setTextSize(12);
        checkButton.setOnClickListener(v -> refresh());
        headerRow.addView(checkButton, new LinearLayout.LayoutParams(-2, -2));
        screen.addView(headerRow);

        TextView subtitle = new TextView(this);
        subtitle.setText(hybrid
            ? "Loads PGRazor into the official Pok\u00e9mon GO " + InstallerConfig.GAME_VERSION_NAME
                + " by ptrace injection \u2014 no Zygisk, no reboot. The Zygisk module ships as a"
                + " fallback you can install below if injection ever fails on this ROM."
            : injectMode
            ? "Injects PGRazor into the running official Pok\u00e9mon GO " + InstallerConfig.GAME_VERSION_NAME
                + " via ptrace -- no Zygisk, no reboot. Launches the game for you when needed."
            : "Installs PGRazor into the official Pok\u00e9mon GO " + InstallerConfig.GAME_VERSION_NAME
                + " as a Zygisk module. The game stays unmodified; changes require your confirmation.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.LTGRAY);
        subtitle.setPadding(0, 8, 0, 16);
        screen.addView(subtitle);

        statusView = new TextView(this);
        statusView.setTextSize(15);
        statusView.setTextColor(Color.WHITE);
        statusView.setText("Checking device\u2026");
        screen.addView(statusView);

        if (injectMode) {
            // The two main actions, stacked full width like the Zygisk Fall-back row:
            // Start on top, Auto inject underneath with its ON/OFF state in the label.
            startButton = mainButton(screen, "Start", v -> confirmInject(), 0);
            startButton.setEnabled(false);
            autoButton = mainButton(screen, null, v -> toggleAutoInject(), Math.round(12 * density));
            autoButton.setEnabled(false);

            if (moduleMode) {
                // Hybrid: the Zygisk module lives behind a collapsible disclosure row.
                fallbackButton = plainButton("Zygisk Fall-back  \u25be", v -> toggleFallback());
                LinearLayout.LayoutParams fallbackLp = new LinearLayout.LayoutParams(-1, -2);
                fallbackLp.topMargin = Math.round(12 * density);
                screen.addView(fallbackButton, fallbackLp);

                fallbackSection = new LinearLayout(this);
                fallbackSection.setOrientation(LinearLayout.VERTICAL);
                fallbackSection.setVisibility(View.GONE);
                TextView note = new TextView(this);
                note.setText("Fallback path: installs the bundled Zygisk module."
                    + " Needs a reboot the first time; useful when ptrace injection is blocked by the ROM"
                    + " or you want PGRazor on from cold boot.");
                note.setTextSize(13);
                note.setTextColor(Color.LTGRAY);
                note.setPadding(0, 12, 0, 8);
                fallbackSection.addView(note);
                addModuleControls(fallbackSection);
                screen.addView(fallbackSection);
            }

            // Self-heal: if the toggle is on but Android killed the watchdog, bring it back.
            if (AutoInjectService.isEnabled(this)) AutoInjectService.start(this);
            refreshAutoButton();
        } else if (moduleMode) {
            // Module-only build: no injection, so the Zygisk controls sit directly on screen.
            addModuleControls(screen);
        }

        TextView logHeading = new TextView(this);
        logHeading.setText("Log");
        logHeading.setTextSize(16);
        logHeading.setTextColor(Color.WHITE);
        logHeading.setPadding(0, Math.round(12 * density), 0, Math.round(6 * density));
        screen.addView(logHeading);

        logScroll = new ScrollView(this);
        GradientDrawable logBox = new GradientDrawable();
        logBox.setColor(Color.rgb(14, 26, 43));
        logBox.setCornerRadius(10 * density);
        logBox.setStroke(Math.max(1, Math.round(density)), Color.rgb(42, 66, 94));
        logScroll.setBackground(logBox);
        logScroll.setClipToOutline(true);
        // Pad the box, not the text, so scrolled lines are clipped inside the border instead of running over it.
        int boxPad = Math.round(12 * density);
        logScroll.setPadding(0, boxPad, 0, boxPad);
        logScroll.setClipToPadding(true);
        logScroll.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && (v.canScrollVertically(-1) || v.canScrollVertically(1))) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            }
            return false;
        });
        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setTextColor(Color.rgb(200, 220, 200));
        logView.setPadding(boxPad, 0, boxPad, 0);
        logView.setTextIsSelectable(true);
        logScroll.addView(logView);
        screen.addView(logScroll, new LinearLayout.LayoutParams(-1, Math.round(140 * density), 1));

        ScrollView root = new ScrollView(this);
        root.setFillViewport(true);
        root.setBackgroundColor(Color.rgb(9, 17, 29));
        root.addView(screen);
        setContentView(root);
        refresh();
    }

    /** The Zygisk-module trio: live on/off switch, bundled-module install, reboot. */
    private void addModuleControls(LinearLayout parent) {
        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setPadding(0, 0, 0, 8);
        toggleButton = addButton(toggleRow, moduleLabel(null), v -> confirmToggle());
        toggleButton.setEnabled(false);
        installButton = addButton(toggleRow, "Install module", v -> confirmInstall());
        installButton.setEnabled(false);
        parent.addView(toggleRow);
        LinearLayout rebootRow = new LinearLayout(this);
        rebootRow.setOrientation(LinearLayout.HORIZONTAL);
        rebootButton = addButton(rebootRow, "Reboot", v -> confirmReboot());
        rebootButton.setEnabled(false);
        parent.addView(rebootRow);
    }

    private Button addButton(LinearLayout row, CharSequence label, View.OnClickListener onClick) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(onClick);
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    /** Full-width action button, as tall as the Zygisk Fall-back disclosure but a size larger. */
    private Button mainButton(LinearLayout parent, String label, View.OnClickListener onClick, int topMargin) {
        Button button = new Button(this);
        if (label != null) button.setText(label);
        button.setOnClickListener(onClick);
        // No padding or enlarged text: keep the height identical to the Zygisk Fall-back row.
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (topMargin > 0) lp.topMargin = topMargin;
        parent.addView(button, lp);
        return button;
    }

    private Button plainButton(String label, View.OnClickListener onClick) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(onClick);
        return button;
    }

    private static CharSequence moduleLabel(RootStatus current) {
        if (current == null || !current.toggleSupported) return "Module: \u2026";
        // Only the trailing On/Off word is tinted: green while on, red while off.
        return current.injectionOff
            ? statusLabel("Module: ", "Off", false)
            : statusLabel("Module: ", "On", true);
    }

    private static String gameStatusLine(RootStatus detected) {
        return detected.gameInstalled
            ? (detected.gameViaRoot ? "via root" : detected.gameVersionMatch
                ? InstallerConfig.GAME_VERSION_NAME + " installed" : "wrong version")
            : "not installed";
    }

    private static String zygiskProvider(String label) {
        int open = label.indexOf('(');
        int close = label.lastIndexOf(')');
        if (open >= 0 && close > open + 1) return label.substring(open + 1, close);
        return label;
    }

    /** Read-only status refresh, run off the main thread (the root probe blocks). */
    private void refresh() {
        if (busy) return;
        setBusy(true);
        statusView.setText("Checking device\u2026");
        log(injectMode ? "Checking root and game status\u2026" : "Checking root, Zygisk, module and game status\u2026");
        new Thread(() -> {
            RootStatus detected = RootStatus.detect(this);
            handler.post(() -> {
                status = detected;
                statusView.setText(formatStatus(detected));
                if (toggleButton != null) toggleButton.setText(moduleLabel(detected));
                if (rebootButton != null) rebootButton.setText(detected.rebootNeeded ? "Reboot to activate" : "Reboot");
                if (detected.rebootNeeded && !pendingLogged) log("A module change is pending. Reboot to activate it.");
                pendingLogged = detected.rebootNeeded;
                if (injectMode) {
                    if (!detected.rooted) log("No root access. Grant root to this app in your root manager, then Re-check.");
                    else if (detected.gameViaRoot) log("Game hidden by Android; found via root." + detected.gameDetectNote);
                    else if (!detected.gameInstalled) log("Pok\u00e9mon GO is not installed. Install it, then Start."
                            + (detected.gameDetectNote.isEmpty() ? "" : "\n" + detected.gameDetectNote));
                    else if (!detected.gameCertTrusted) log("The installed Pok\u00e9mon GO is not Niantic-signed. Use the official app.");
                    else if (!detected.gameVersionMatch) log("Installed game is not " + InstallerConfig.GAME_VERSION_NAME
                        + ". Injection targets this build; results are not guaranteed on other versions.");
                    if (detected.rooted && detected.gameInstalled) {
                        log("Ready to inject: root granted, game detected"
                            + (detected.gameVersionMatch ? "" : " (but wrong game version)"));
                    }
                    if (AutoInjectService.isEnabled(this) && !AutoInjectService.isRunning()) {
                        AutoInjectService.start(this);
                        log("The auto-inject watchdog was not running; restarted it.");
                    }
                    String lastAuto = AutoInjectService.prefs(this)
                        .getString(AutoInjectService.KEY_LAST, "");
                    if (!lastAuto.isEmpty()) log("Last auto-inject: " + lastAuto);
                } else {
                    if (!detected.rawProbe.isEmpty()) log("Probe:\n" + detected.rawProbe);
                    if (!detected.rooted) {
                        log("No root access. Grant root to this app in your root manager, then Re-check.");
                    } else if (!detected.managerSupported) {
                        log("No supported root manager (needs Magisk 27+, KernelSU or APatch).");
                    } else {
                        if (!detected.zygiskActive) {
                            log("Zygisk is required. PGRazor will not load until Zygisk is active: " + detected.zygiskLabel);
                        }
                        if (detected.gameInstalled && !detected.gameViaRoot && !detected.gameCertTrusted) {
                            log("Not the official Niantic-signed app.");
                        } else if (detected.gameInstalled && !detected.gameViaRoot && !detected.gameVersionMatch) {
                            log("Installed game is not " + InstallerConfig.GAME_VERSION_NAME
                                + ". The module installs, but PGRazor stays off until the versions match.");
                        } else if (!detected.gameInstalled) {
                            log("Pok\u00e9mon GO is not installed.");
                        }
                    }
                }
                setBusy(false);
            });
        }, "pgrazor-root-detect").start();
    }

    /** Honest, colour-coded status lines, exactly like the original installer (coloured values). */
    private CharSequence formatStatus(RootStatus detected) {
        SpannableStringBuilder styled = new SpannableStringBuilder();
        row(styled, "Root access: ", detected.rooted ? "granted" : "not granted", detected.rooted);
        row(styled, "Pok\u00e9mon GO: ", gameStatusLine(detected),
            detected.gameInstalled && detected.gameCertTrusted && detected.gameVersionMatch);
        if (moduleMode && detected.managerSupported) {
            row(styled, "Zygisk: ", detected.zygiskActive
                ? "active \u00b7 " + zygiskProvider(detected.zygiskLabel) : "inactive", detected.zygiskActive);
            if (detected.moduleInstalled()) {
                // "installed vX · enabled" while the root manager keeps it on, "disabled" in
                // red once it has been disabled; the version comes from the live module.prop.
                boolean enabled = !detected.moduleDisabled();
                String moduleVersion = detected.moduleVersion() == null
                    ? "" : " " + detected.moduleVersion();
                row(styled, "Module: ", "installed" + moduleVersion
                    + (enabled ? " \u00b7 enabled" : " \u00b7 disabled"), enabled);
            } else {
                row(styled, "Module: ", "not installed", false);
            }
        }
        return styled;
    }

    private void row(SpannableStringBuilder styled, String label, String value, boolean ok) {
        if (styled.length() > 0) styled.append('\n');
        styled.append(label);
        int start = styled.length();
        styled.append(value);
        styled.setSpan(new ForegroundColorSpan(ok ? STATUS_OK : STATUS_BAD),
            start, styled.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** Hybrid only: open/close the Zygisk fall-back disclosure. */
    private void toggleFallback() {
        if (fallbackSection == null) return;
        fallbackShown = !fallbackShown;
        fallbackSection.setVisibility(fallbackShown ? View.VISIBLE : View.GONE);
        fallbackButton.setText(fallbackShown
            ? "Zygisk Fall-back  \u25b4" : "Zygisk Fall-back  \u25be");
        setBusy(busy);
    }

    /** Toggle the watchdog that injects whenever the game starts. */
    private void toggleAutoInject() {
        boolean next = !AutoInjectService.isEnabled(this);
        AutoInjectService.setEnabled(this, next);
        if (next) AutoInjectService.start(this);
        refreshAutoButton();
        log(next
            ? "Auto inject ON: PGRazor loads automatically whenever Pok\u00e9mon GO starts "
                + "(watchdog checks every 5 s, restarts after reboot). Manual Start still works."
            : "Auto inject OFF: the watchdog stopped. Use Start for one-shot loading.");
    }

    private void refreshAutoButton() {
        if (autoButton == null) return;
        boolean on = AutoInjectService.isEnabled(this);
        autoButton.setText(statusLabel("Auto injection: ", on ? "ON" : "OFF", on));
        autoButton.setTextColor(Color.WHITE);
        autoButton.setEnabled(true);
    }

    /** Label plus a coloured trailing status word, e.g. "Auto injection: ON" with only ON tinted. */
    private static CharSequence statusLabel(String prefix, String word, boolean ok) {
        SpannableStringBuilder text = new SpannableStringBuilder(prefix);
        int start = text.length();
        text.append(word);
        text.setSpan(new ForegroundColorSpan(ok ? STATUS_OK : STATUS_BAD),
            start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    /** The primary action: confirm, then the whole injection flow on a worker thread. */
    private void confirmInject() {
        String blocked = injectBlockedReason();
        if (blocked != null) { log(blocked); return; }
        new AlertDialog.Builder(this)
            .setTitle("Start Pok\u00e9mon GO?")
            .setMessage("Starts Pok\u00e9mon GO if needed and loads PGRazor into the running game "
                + "with root (ptrace). No reboot; the mod disappears when the game closes.")
            .setPositiveButton("Start", (dialog, which) -> inject())
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void inject() {
        String blocked = injectBlockedReason();
        if (blocked != null) { log(blocked); return; }
        setBusy(true);
        final Injector.Callback callback = new Injector.Callback() {
            // Injector.inject runs on a worker thread; every view touch must be posted to main.
            @Override public void line(String message) { runOnUiThread(() -> log(message)); }
            @Override public void done(boolean success, String summary) {
                runOnUiThread(() -> {
                    log(summary);
                    statusView.setText(success ? "PGRazor injected." : "Injection did not complete.");
                    if (!success) {
                        if (hybrid) {
                            // Fallback path: offer the Zygisk module after a failed ptrace inject.
                            log("Fallback option: the bundled Zygisk module can still load PGRazor "
                                + "(reboot required). Open \u201cZygisk Fall-back\u201d below to install it.");
                            if (!fallbackShown) toggleFallback();
                        }
                    }
                    setBusy(false);
                    refresh();
                });
            }
        };
        new Thread(() -> Injector.inject(this, callback), "pgrazor-inject").start();
    }

    /** Why the inject guard blocks, or null when injection may proceed. Never silent. */
    private String injectBlockedReason() {
        if (busy) return "Already working on something else.";
        if (status == null) return "Still checking the device. Wait for the status line, then try again.";
        if (!status.rooted) return "No root access. Grant it in your root manager, then Re-check.";
        if (!status.gameInstalled) return "Pok\u00e9mon GO is not installed.";
        return null;
    }

    private void confirmInstall() {
        if (busy || status == null || !status.canInstall()) return;
        new AlertDialog.Builder(this)
            .setTitle("Install PGRazor Root module?")
            .setMessage(status.moduleInstalled()
                ? "Updates the module with " + status.managerLabel + ". Pok\u00e9mon GO will close; most updates "
                    + "work when you reopen it, otherwise you'll be asked to reboot."
                : "Installs the Zygisk module with " + status.managerLabel
                    + ". It loads only into the official Pok\u00e9mon GO and needs a reboot to start.")
            .setPositiveButton("Install", (dialog, which) -> install())
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void install() {
        if (busy || status == null || !status.canInstall()) return;
        setBusy(true);
        log("Installing module with " + status.managerLabel + "\u2026");
        final RootStatus target = status;
        new Thread(() -> {
            RootShell.Result result;
            File zip;
            try {
                zip = extractModule();
            } catch (IOException copyFailed) {
                handler.post(() -> {
                    log("Could not stage the module: " + copyFailed.getMessage());
                    setBusy(false);
                });
                return;
            }
            result = target.install(zip);
            final RootShell.Result outcome = result;
            handler.post(() -> {
                if (!outcome.output.isEmpty()) log(outcome.output);
                if (outcome.ok() && RootToggleCommand.hasLine(outcome.output, RootStatus.LIVE_APPLIED)) {
                    log("Updated. Open Pok\u00e9mon GO to use it, no reboot needed.");
                } else if (outcome.ok()) {
                    log("Module installed. Tap Reboot to activate it.");
                } else if (outcome.timedOut) {
                    log("Install result unknown. Check your root manager.");
                } else if (!outcome.started) {
                    log("Install could not run: " + outcome.output);
                } else {
                    log("Install failed (exit " + outcome.code + "). See the output above.");
                }
                setBusy(false);
                refresh();
            });
        }, "pgrazor-root-install").start();
    }

    private void confirmToggle() {
        if (busy || status == null || !status.canToggle()) return;
        final boolean on = status.injectionOff;
        new AlertDialog.Builder(this)
            .setTitle(on ? "Turn the module on?" : "Turn the module off?")
            .setMessage("Pok\u00e9mon GO will be closed. PGRazor will be " + (on ? "on" : "off")
                + " the next time you open it. No reboot needed.")
            .setPositiveButton(on ? "Turn on" : "Turn off", (dialog, which) -> setInjection(on))
            .setNegativeButton("Cancel", null).show();
    }

    private void setInjection(boolean on) {
        if (busy || status == null || !status.canToggle()) return;
        final RootStatus target = status;
        setBusy(true);
        new Thread(() -> {
            RootShell.Result result = target.setInjection(on);
            handler.post(() -> {
                if (!result.output.isEmpty()) log(result.output);
                if (result.ok()) log("PGRazor is " + (on ? "on" : "off (module stays installed)")
                    + ". Open Pok\u00e9mon GO when ready.");
                else log(result.timedOut ? "Switch result is unknown; re-checking the module state."
                    : "Could not confirm the change. See the output above.");
                setBusy(false);
                refresh();
            });
        }, "pgrazor-root-toggle").start();
    }

    private void confirmReboot() {
        if (busy || status == null || !status.rooted) return;
        new AlertDialog.Builder(this)
            .setTitle("Reboot now?")
            .setMessage(status.rebootNeeded ? "Zygisk reads its module list only at boot. Reboot to activate the pending PGRazor Root change." : "Reboot this device now? Pok\u00e9mon GO and other apps will close.")
            .setPositiveButton("Reboot", (dialog, which) -> {
                if (busy || status == null || !status.rooted) return;
                setBusy(true);
                log("Rebooting\u2026");
                new Thread(() -> {
                    RootShell.Result result = RootStatus.reboot();
                    handler.post(() -> {
                        if (!result.ok() && !result.output.isEmpty()) log(result.output);
                        setBusy(false);
                    });
                }, "pgrazor-root-reboot").start();
            })
            .setNegativeButton("Later", null)
            .show();
    }

    /** Copies the bundled module zip into app storage so the root process can read it by path. */
    private File extractModule() throws IOException {
        File out = new File(getFilesDir(), InstallerConfig.MODULE_ASSET);
        File temp = new File(out.getPath() + ".tmp");
        try (InputStream in = getAssets().open(InstallerConfig.MODULE_ASSET);
             FileOutputStream os = new FileOutputStream(temp)) {
            byte[] buffer = new byte[65536];
            int n;
            while ((n = in.read(buffer)) != -1) os.write(buffer, 0, n);
            os.getFD().sync();
        }
        if (out.exists() && !out.delete()) throw new IOException("Cannot replace " + out);
        if (!temp.renameTo(out)) throw new IOException("Cannot stage " + out);
        return out;
    }

    private void setBusy(boolean value) {
        busy = value;
        if (checkButton != null) checkButton.setEnabled(!value);
        if (startButton != null)
            startButton.setEnabled(!value && status != null && status.rooted && status.gameInstalled);
        if (autoButton != null) autoButton.setEnabled(!value);
        if (fallbackButton != null) fallbackButton.setEnabled(!value);
        if (installButton != null) installButton.setEnabled(!value && status != null && status.canInstall());
        if (toggleButton != null) toggleButton.setEnabled(!value && status != null && status.canToggle());
        if (rebootButton != null) rebootButton.setEnabled(!value && status != null && status.rooted);
    }

    private void log(String message) {
        String line = "[" + clock.format(new Date()) + "] " + message + "\n";
        logView.append(line);
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }
}
