package dev.pgrazor.root;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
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
 * The only screen of the PGRazor Root installer. It shows the device's root/Zygisk/module/game
 * status honestly, installs the bundled Zygisk module through the detected root manager on an
 * explicit tap, offers a launch-time on/off switch and an always-available reboot button. Detection
 * is read-only; install, switching and reboot require an explicit action. All root work runs off
 * the main thread.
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
    private Button installButton;
    private Button rebootButton;
    private Button toggleButton;
    private Button launchButton;
    private Button launchPGRazorButton;
    private TextView launchNote;
    private boolean pendingLogged;
    private boolean resumed;

    private volatile boolean busy;
    private RootStatus status;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(32, 56, 32, 32);
        screen.setBackgroundColor(Color.rgb(9, 17, 29));

        TextView heading = new TextView(this);
        heading.setText("PGRazor Root installer");
        heading.setTextSize(24);
        heading.setTextColor(Color.WHITE);
        screen.addView(heading);

        TextView subtitle = new TextView(this);
        subtitle.setText("Installs PGRazor into the official Pokémon GO " + InstallerConfig.GAME_VERSION_NAME
            + " as a Zygisk module. The game stays unmodified; changes require your confirmation.");
        subtitle.setTextSize(14);
        subtitle.setTextColor(Color.LTGRAY);
        subtitle.setPadding(0, 8, 0, 16);
        screen.addView(subtitle);

        statusView = new TextView(this);
        statusView.setTextSize(15);
        statusView.setTextColor(Color.WHITE);
        statusView.setText("Checking device…");
        screen.addView(statusView);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, 16, 0, 8);
        checkButton = addButton(buttons, "Re-check", v -> refresh());
        installButton = addButton(buttons, "Install module", v -> confirmInstall());
        installButton.setEnabled(false);
        screen.addView(buttons);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        toggleButton = addButton(actions, "PGRazor: On / Off", v -> confirmToggle());
        rebootButton = addButton(actions, "Reboot", v -> confirmReboot());
        toggleButton.setEnabled(false);
        rebootButton.setEnabled(false);
        screen.addView(actions);
        LinearLayout launches = new LinearLayout(this);
        launches.setOrientation(LinearLayout.HORIZONTAL);
        launchButton = addButton(launches, "Launch Pok\u00e9mon GO", v -> launchGame(false));
        launchPGRazorButton = addButton(launches, "Launch PGRazor", v -> launchGame(true));
        launchButton.setEnabled(false);
        launchPGRazorButton.setEnabled(false);
        screen.addView(launches);
        launchNote = new TextView(this);
        launchNote.setTextSize(12);
        launchNote.setTextColor(Color.LTGRAY);
        launchNote.setPadding(0, 4, 0, 0);
        launchNote.setVisibility(View.GONE);
        screen.addView(launchNote);

        float density = getResources().getDisplayMetrics().density;
        int boxPad = Math.round(12 * density);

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

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    private Button addButton(LinearLayout row, String label, View.OnClickListener onClick) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(onClick);
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    /** Read-only status refresh, run off the main thread (the root probe blocks). */
    private void refresh() {
        if (busy) return;
        setBusy(true);
        statusView.setText("Checking device…");
        log("Checking root, Zygisk, module and game status…");
        new Thread(() -> {
            RootStatus detected = RootStatus.detect(this);
            handler.post(() -> {
                status = detected;
                statusView.setText(formatStatus(detected));
                if (!detected.rawProbe.isEmpty()) log("Probe:\n" + detected.rawProbe);
                toggleButton.setText(detected.toggleSupported ? (detected.injectionOff ? "PGRazor: Off" : "PGRazor: On") : "PGRazor: On / Off");
                rebootButton.setText(detected.rebootNeeded ? "Reboot to activate" : "Reboot");
                if (detected.rebootNeeded && !pendingLogged) log("A module change is pending. Reboot to activate it.");
                pendingLogged = detected.rebootNeeded;
                if (!detected.rooted) {
                    log("No root access. Grant root to this app in your root manager, then Re-check.");
                } else if (!detected.managerSupported) {
                    log("No supported root manager (needs Magisk 27+, KernelSU or APatch).");
                } else {
                    if (!detected.zygiskActive) {
                        log("Zygisk is required. PGRazor will not load until Zygisk is active: " + detected.zygiskLabel);
                    }
                    if (detected.gameInstalled && !detected.gameCertTrusted) {
                        log("The installed Pokémon GO is not Niantic-signed. Use the official app; PGRazor stays off otherwise.");
                    } else if (detected.gameInstalled && !detected.gameVersionMatch) {
                        log("Installed game is not " + InstallerConfig.GAME_VERSION_NAME
                            + ". The module installs, but PGRazor stays off until the versions match.");
                    } else if (!detected.gameInstalled) {
                        log("Pokémon GO is not installed. The module installs, but there is nothing for it to load into yet.");
                    }
                }
                setBusy(false);
            });
        }, "pgrazor-root-detect").start();
    }

    private void confirmInstall() {
        if (busy || status == null || !status.canInstall()) return;
        new AlertDialog.Builder(this)
            .setTitle("Install PGRazor Root module?")
            .setMessage(status.moduleInstalled()
                ? "Updates the module with " + status.managerLabel + ". Pokémon GO will close; most updates "
                    + "work when you reopen it, otherwise you'll be asked to reboot."
                : "Installs the Zygisk module with " + status.managerLabel
                    + ". It loads only into the official Pokémon GO and needs a reboot to start.")
            .setPositiveButton("Install", (dialog, which) -> install())
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void install() {
        if (busy || status == null || !status.canInstall()) return;
        setBusy(true);
        log("Installing module with " + status.managerLabel + "…");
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
                    log("Updated. Open Pokémon GO to use it, no reboot needed.");
                } else if (outcome.ok()) {
                    log("Module installed. Tap Reboot to activate it.");
                } else if (outcome.timedOut) {
                    log("Install result is unknown. The root manager may still be working; check it before attempting another install.");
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
            .setTitle(on ? "Turn PGRazor on?" : "Turn PGRazor off?")
            .setMessage("Pok\u00e9mon GO will be closed. PGRazor will be " + (on ? "on" : "off")
                + " the next time you open it. No reboot needed.")
            .setPositiveButton(on ? "Turn on" : "Turn off", (dialog, which) -> setInjection(on, null))
            .setNegativeButton("Cancel", null).show();
    }

    private void setInjection(boolean on, Intent launchAfter) {
        if (busy || status == null || !status.canToggle()) return;
        final RootStatus target = status;
        setBusy(true);
        new Thread(() -> {
            RootShell.Result result = target.setInjection(on);
            handler.post(() -> {
                if (!result.output.isEmpty()) log(result.output);
                if (result.ok()) {
                    if (launchAfter != null) {
                        openGame(launchAfter, on
                            ? "PGRazor is on \u2014 launched Pok\u00e9mon GO."
                            : "PGRazor is off \u2014 launched Pok\u00e9mon GO (vanilla).");
                    } else {
                        log("PGRazor is " + (on ? "on" : "off (module stays installed)")
                            + ". Open Pok\u00e9mon GO when ready.");
                    }
                } else {
                    log(result.timedOut ? "Switch result is unknown; re-checking the module state."
                        : "Could not confirm the change. See the output above.");
                }
                setBusy(false);
                refresh();
            });
        }, "pgrazor-root-toggle").start();
    }

    private void launchGame(boolean wantPGRazor) {
        if (busy || status == null || !status.gameInstalled) return;
        if (wantPGRazor && !canLaunchPGRazor()) return;
        Intent launch = getPackageManager().getLaunchIntentForPackage(InstallerConfig.GAME_PACKAGE);
        if (launch == null) {
            log("Could not launch Pok\u00e9mon GO (no launcher activity found).");
            return;
        }
        if (wantPGRazor) {
            if (!status.injectionOff) {
                openGame(launch, "Launched Pok\u00e9mon GO with PGRazor.");
                return;
            }
            confirmSwitchAndLaunch(true, launch);
            return;
        }
        if (status.canToggle() && !status.injectionOff) {
            confirmSwitchAndLaunch(false, launch);
            return;
        }
        boolean verifiedVanilla = status.rooted && (!status.moduleInstalled() || (status.canToggle() && status.injectionOff)) && !status.rebootNeeded;
        String message = status.moduleActive() && !status.canToggle()
            ? "Launched Pok\u00e9mon GO (this module cannot be switched off; PGRazor will still load)."
            : verifiedVanilla ? "Launched Pok\u00e9mon GO (vanilla)." : "Launched Pok\u00e9mon GO.";
        openGame(launch, message);
    }

    private void confirmSwitchAndLaunch(boolean turnOn, Intent launch) {
        new AlertDialog.Builder(this)
            .setTitle(turnOn ? "Turn PGRazor on?" : "Turn PGRazor off?")
            .setMessage(turnOn
                ? "Pok\u00e9mon GO will close and reopen with PGRazor. PGRazor stays on until you turn it off."
                : "Pok\u00e9mon GO will close and reopen without PGRazor. PGRazor stays off until you turn it back on.")
            .setPositiveButton(turnOn ? "Turn on & launch" : "Turn off & launch", (dialog, which) -> setInjection(turnOn, launch))
            .setNegativeButton("Cancel", null)
            .show();
    }

    private void openGame(Intent launch, String successLog) {
        if (!resumed || isFinishing() || isDestroyed()) {
            log("Open Pok\u00e9mon GO from the launcher (Android may block launches after leaving this screen).");
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch);
            log(successLog);
        } catch (RuntimeException error) {
            String message = error.getMessage();
            log("Could not launch Pok\u00e9mon GO: " + (message == null ? error.getClass().getSimpleName() : message));
        }
    }

    private void confirmReboot() {
        if (busy || status == null || !status.rooted) return;
        new AlertDialog.Builder(this)
            .setTitle("Reboot now?")
            .setMessage(status.rebootNeeded ? "Zygisk reads its module list only at boot. Reboot to activate the pending PGRazor Root change." : "Reboot this device now? Pok\u00e9mon GO and other apps will close.")
            .setPositiveButton("Reboot", (dialog, which) -> {
                if (busy || status == null || !status.rooted) return;
                setBusy(true);
                log("Rebooting…");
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

    private boolean canLaunchPGRazor() {
        return !busy && status != null && status.pgrLaunchBlockedReason() == null;
    }

    private void updateLaunchNote() {
        if (launchNote == null) return;
        String note = null;
        if (status != null && status.gameInstalled) {
            String blocked = status.pgrLaunchBlockedReason();
            if (blocked != null) note = "Launch PGRazor unavailable: " + blocked;
            else if (status.moduleActive() && !status.canToggle()) {
                note = "This module cannot be switched off; Launch Pok\u00e9mon GO will still load PGRazor.";
            }
        }
        launchNote.setText(note == null ? "" : note);
        launchNote.setVisibility(note == null ? View.GONE : View.VISIBLE);
    }

    private void setBusy(boolean value) {
        busy = value;
        checkButton.setEnabled(!value);
        installButton.setEnabled(!value && status != null && status.canInstall());
        toggleButton.setEnabled(!value && status != null && status.canToggle());
        rebootButton.setEnabled(!value && status != null && status.rooted);
        launchButton.setEnabled(!value && status != null && status.gameInstalled);
        launchPGRazorButton.setEnabled(canLaunchPGRazor());
        updateLaunchNote();
    }

    private CharSequence formatStatus(RootStatus detected) {
        SpannableStringBuilder styled = new SpannableStringBuilder();
        detected.describe((label, value, ok) -> {
            if (styled.length() > 0) styled.append('\n');
            styled.append(label);
            int start = styled.length();
            styled.append(value);
            styled.setSpan(new ForegroundColorSpan(ok ? STATUS_OK : STATUS_BAD),
                start, styled.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        });
        return styled;
    }

    private void log(String message) {
        String line = "[" + clock.format(new Date()) + "] " + message + "\n";
        logView.append(line);
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }
}
