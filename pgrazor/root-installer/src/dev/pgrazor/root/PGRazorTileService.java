package dev.pgrazor.root;

import android.app.AlertDialog;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Quick Settings tile that reflects and toggles the live {@code PGRazor: On / Off} state. */
public final class PGRazorTileService extends TileService {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean toggling = new AtomicBoolean(false);
    private volatile boolean listening;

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
        worker.shutdown();
        super.onDestroy();
    }

    private void refreshTile(boolean requireListening) {
        if (toggling.get()) return;
        RootTileCache.Snapshot cached = RootTileCache.load(this);
        if (cached.valid) {
            applyValues(cached.rooted, cached.installed, cached.canToggle, cached.injectionOff);
            return;
        }
        if (worker.isShutdown()) return;
        try {
            worker.execute(() -> {
                if ((requireListening && !listening) || toggling.get()) return;
                RootStatus detected = RootStatus.detect(this);
                RootTileCache.save(this, detected);
                handler.post(() -> {
                    if ((!requireListening || listening) && !toggling.get()) applyStatus(detected);
                });
            });
        } catch (RejectedExecutionException ignored) {}
    }

    private void startToggle() {
        if (worker.isShutdown() || !toggling.compareAndSet(false, true)) return;
        RootTileCache.Snapshot prior = RootTileCache.load(this);
        boolean checkOnly = !prior.valid || !prior.rooted || !prior.canToggle;
        setSwitchingSubtitle(checkOnly ? "Checking\u2026" : "Switching\u2026");
        try {
            worker.execute(() -> {
                try {
                    RootStatus current = RootStatus.detect(this);
                    RootTileCache.save(this, current);
                    if (checkOnly || !current.canToggle()) {
                        final RootStatus resolved = current;
                        handler.post(() -> applyStatus(resolved));
                        return;
                    }
                    boolean turnOn = current.injectionOff;
                    if (current.gameRunning) {
                        final RootStatus resolved = current;
                        handler.post(() -> {
                            applyStatus(resolved);
                            confirmSwitch(resolved, turnOn);
                        });
                        return;
                    }
                    RootStatus resolved = runToggle(current, turnOn);
                    handler.post(() -> applyStatus(resolved));
                } finally {
                    toggling.set(false);
                }
            });
        } catch (RejectedExecutionException ignored) {
            toggling.set(false);
        }
    }

    private void confirmSwitch(RootStatus target, boolean turnOn) {
        try {
            AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(turnOn ? "Turn PGRazor on?" : "Turn PGRazor off?")
                .setMessage("Pok\u00e9mon GO is running and will be closed. Turn PGRazor " + (turnOn ? "on?" : "off?"))
                .setPositiveButton(turnOn ? "Turn on" : "Turn off", (d, w) -> performConfirmedToggle(turnOn))
                .setNegativeButton("Cancel", null)
                .create();
            showDialog(dialog);
        } catch (RuntimeException ignored) {
            applyStatus(target);
        }
    }

    private void performConfirmedToggle(boolean turnOn) {
        if (worker.isShutdown() || !toggling.compareAndSet(false, true)) return;
        setSwitchingSubtitle("Switching\u2026");
        try {
            worker.execute(() -> {
                try {
                    // Re-read state on confirm so a dialog left open for 30+ seconds never acts on stale state.
                    RootStatus current = RootStatus.detect(this);
                    RootTileCache.save(this, current);
                    RootStatus resolved = current.canToggle() && current.injectionOff == turnOn
                        ? runToggle(current, turnOn)
                        : current;
                    handler.post(() -> applyStatus(resolved));
                } finally {
                    toggling.set(false);
                }
            });
        } catch (RejectedExecutionException ignored) {
            toggling.set(false);
        }
    }

    private RootStatus runToggle(RootStatus current, boolean turnOn) {
        RootStatus resolved = current;
        if (current.setInjection(turnOn).ok()) {
            resolved.injectionOff = !turnOn;
        } else {
            resolved = RootStatus.detect(this);
        }
        RootTileCache.save(this, resolved);
        return resolved;
    }

    private void setSwitchingSubtitle(String text) {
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
