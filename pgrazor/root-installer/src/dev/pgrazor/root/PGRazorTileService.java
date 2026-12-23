package dev.pgrazor.root;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Quick Settings tile that reflects and toggles the live {@code PGRazor: On / Off} state. */
public final class PGRazorTileService extends TileService {
    // Shared across TileService instances: Android can unbind and destroy the service while a confirm dialog is open.
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean TOGGLING = new AtomicBoolean(false);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean listening;
    private volatile boolean destroyed;

    @Override public void onTileAdded() {
        refreshTile(false);
    }

    @Override public void onStartListening() {
        listening = true;
        refreshTile(true);
    }

    @Override public void onStopListening() {
        listening = false;
    }

    @Override public void onClick() {
        if (isLocked()) {
            unlockAndRun(this::startToggle);
            return;
        }
        startToggle();
    }

    @Override public void onDestroy() {
        destroyed = true;
        super.onDestroy();
    }

    private void refreshTile(boolean requireListening) {
        if (destroyed || TOGGLING.get()) return;
        final Context app = getApplicationContext();
        RootTileCache.Snapshot cached = RootTileCache.load(app);
        if (cached.valid) {
            applyValues(cached.rooted, cached.installed, cached.canToggle, cached.injectionOff);
            return;
        }
        WORKER.execute(() -> {
            if (destroyed || (requireListening && !listening) || TOGGLING.get()) return;
            RootStatus detected = RootStatus.detect(app);
            RootTileCache.save(app, detected);
            handler.post(() -> {
                if (!destroyed && (!requireListening || listening) && !TOGGLING.get()) applyStatus(detected);
            });
        });
    }

    private void startToggle() {
        if (destroyed || !TOGGLING.compareAndSet(false, true)) return;
        final Context app = getApplicationContext();
        RootTileCache.Snapshot prior = RootTileCache.load(app);
        boolean checkOnly = !prior.valid || !prior.rooted || !prior.canToggle;
        setSwitchingSubtitle(checkOnly ? "Checking\u2026" : "Switching\u2026");
        WORKER.execute(() -> {
            try {
                RootStatus current = RootStatus.detect(app);
                RootTileCache.save(app, current);
                if (checkOnly || !current.canToggle()) {
                    final RootStatus resolved = current;
                    handler.post(() -> { if (!destroyed) applyStatus(resolved); });
                    return;
                }
                boolean turnOn = current.injectionOff;
                if (current.gameRunning) {
                    final RootStatus resolved = current;
                    handler.post(() -> {
                        if (!destroyed) {
                            applyStatus(resolved);
                            confirmSwitch(app, resolved, turnOn);
                        }
                    });
                    return;
                }
                RootStatus resolved = runToggle(app, current, turnOn);
                handler.post(() -> { if (!destroyed) applyStatus(resolved); });
            } finally {
                TOGGLING.set(false);
            }
        });
    }

    private void confirmSwitch(Context app, RootStatus target, boolean turnOn) {
        try {
            AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(turnOn ? "Turn PGRazor on?" : "Turn PGRazor off?")
                .setMessage("Pok\u00e9mon GO is running and will be closed. Turn PGRazor " + (turnOn ? "on?" : "off?"))
                .setPositiveButton(turnOn ? "Turn on" : "Turn off", (d, w) -> performConfirmedToggle(app, turnOn))
                .setNegativeButton("Cancel", null)
                .create();
            showDialog(dialog);
        } catch (RuntimeException ignored) {
            applyStatus(target);
        }
    }

    private void performConfirmedToggle(Context app, boolean turnOn) {
        if (!TOGGLING.compareAndSet(false, true)) return;
        if (!destroyed) setSwitchingSubtitle("Switching\u2026");
        WORKER.execute(() -> {
            try {
                // Re-read state on confirm so a dialog left open for 30+ seconds never acts on stale state.
                RootStatus current = RootStatus.detect(app);
                RootTileCache.save(app, current);
                RootStatus resolved = current.canToggle() && current.injectionOff == turnOn
                    ? runToggle(app, current, turnOn)
                    : current;
                requestTileRefresh(app);
                handler.post(() -> { if (!destroyed) applyStatus(resolved); });
            } finally {
                TOGGLING.set(false);
            }
        });
    }

    private RootStatus runToggle(Context app, RootStatus current, boolean turnOn) {
        RootStatus resolved = current;
        if (current.setInjection(turnOn).ok()) {
            resolved.injectionOff = !turnOn;
        } else {
            resolved = RootStatus.detect(app);
        }
        RootTileCache.save(app, resolved);
        return resolved;
    }

    private static void requestTileRefresh(Context app) {
        try {
            TileService.requestListeningState(app, new ComponentName(app, PGRazorTileService.class));
        } catch (RuntimeException ignored) {}
    }

    private void setSwitchingSubtitle(String text) {
        if (destroyed) return;
        Tile tile = getQsTile();
        if (tile != null && Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(text);
            tile.updateTile();
        }
    }

    private void applyStatus(RootStatus status) {
        applyValues(status.rooted, status.moduleInstalled(), status.canToggle(), status.injectionOff);
    }

    private void applyValues(boolean rooted, boolean installed, boolean canToggle, boolean injectionOff) {
        if (destroyed) return;
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setLabel("PGRazor");
        if (tile.getIcon() == null) {
            int iconId = getResources().getIdentifier("ic_qs_pgrazor", "drawable", getPackageName());
            if (iconId != 0) tile.setIcon(Icon.createWithResource(this, iconId));
        }
        int resolvedState = RootModuleState.tileState(rooted, canToggle, injectionOff);
        tile.setState(resolvedState == 2 ? Tile.STATE_ACTIVE
            : (resolvedState == 1 ? Tile.STATE_INACTIVE : Tile.STATE_UNAVAILABLE));
        if (Build.VERSION.SDK_INT >= 29) {
            tile.setSubtitle(RootModuleState.tileSubtitle(rooted, installed, canToggle, injectionOff));
        }
        tile.updateTile();
    }
}
