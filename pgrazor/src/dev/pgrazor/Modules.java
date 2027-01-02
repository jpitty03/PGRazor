package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import static dev.pgrazor.ModuleCatalog.Id;

/** All changes run on the UI thread. Workers can only see the active adapter. */
final class Modules {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final FeedModule EMPTY = new FeedModule() {};
    private static final FeedModule LOCAL = ModuleBindings.feeds();
    private static final PvpModule.Factory PVP = ModuleBindings.pvp();
    private static volatile FeedModule active = EMPTY;
    private static final ModuleCatalog.Session<PvpModule> session = new ModuleCatalog.Session<>();
    private static final WeakHashMap<Dialog, Boolean> windows = new WeakHashMap<>();
    private static final WeakHashMap<Dialog, Boolean> pvpWindows = new WeakHashMap<>();
    private static final WeakHashMap<Dialog, Boolean> moduleWindows = new WeakHashMap<>();
    private static final Runnable expire = Modules::clear;

    static boolean available() { return LOCAL != null || PVP != null; }
    static boolean hasPvp() { return session.installed() != null; }

    static void trackPvpWindow(Dialog window) {
        if (hasPvp()) pvpWindows.put(window, true);
    }

    static void openPvp(Activity activity) {
        checkExpiry();
        if (hasPvp() && SniperAccess.signedIn(activity))
            session.installed().open(activity, Modules::trackPvpWindow);
        else show(activity);
    }

    static FeedModule adapters() { return LOCAL == null ? EMPTY : LOCAL; }
    static FeedModule feeds() { return active; }
    static boolean hasFeeds() { return active != EMPTY; }

    // Dismissal invokes each screen's existing cleanup, including cancellation of pending polls.
    static void trackFeedWindow(Dialog window) {
        if (hasFeeds()) windows.put(window, true);
    }

    // Handler delays pause during deep sleep. Check elapsed time on return to the foreground too.
    static void checkExpiry() {
        if (session.expired(SystemClock.elapsedRealtime())) clear();
    }

    static void identityChanged() {
        if (Looper.myLooper() == Looper.getMainLooper()) clear();
        else MAIN.post(Modules::clear);
    }

    private static void clear() {
        session.clear();
        MAIN.removeCallbacks(expire);
        disableFeeds();
        dismiss(pvpWindows);
        dismiss(moduleWindows);
    }

    private static void disableFeeds() {
        if (active == EMPTY) return;
        active = EMPTY;
        dismiss(windows);
        ShundoSniper.stopForSharing("Feed modules changed.");
        NearbyFeeds.modulesChanged();
    }

    private static void dismiss(WeakHashMap<Dialog, Boolean> tracked) {
        for (Dialog window : new ArrayList<>(tracked.keySet())) {
            if (window != null && window.isShowing()) window.dismiss();
        }
        tracked.clear();
    }

    static String summary() {
        if (!hasFeeds() && !hasPvp()) return "None loaded";
        List<String> items = new ArrayList<>();
        if (active != EMPTY) items.add("Feeds v" + session.version(Id.FEEDS));
        if (hasPvp()) items.add("Auto PvP v" + session.version(Id.PVP));
        return String.join(" · ", items);
    }

    private static void menu(Activity activity, List<String> labels, List<Runnable> actions) {
        int ticket = session.generation();
        AlertDialog dialog = Theme.builder(Theme.wrap(activity)).setTitle("Modules · " + summary())
            .setNegativeButton("Done", null).create();
        moduleWindows.put(dialog, true);
        ChoiceList.attach(dialog, labels.toArray(new String[0]), i -> {
            checkExpiry();
            if (ticket == session.generation()) actions.get(i).run();
            else show(activity);
        });
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> {
            Theme.applyPanelMinimumWidth(dialog);
            Theme.chrome(dialog);
            dialog.getWindow().setBackgroundDrawable(Theme.shape(dialog.getContext(),
                Theme.surface() | 0xff000000, Theme.border(), Theme.Size.DIALOG_RADIUS_DP));
        });
        dialog.show();
    }

    static void openFromFeeds(Activity activity) {
        checkExpiry();
        if (!session.loaded() && SniperAccess.signedIn(activity)) load(activity, true);
        else show(activity);
    }

    static void browse(Activity activity) {
        checkExpiry();
        if (!session.loaded() && SniperAccess.signedIn(activity)) load(activity, false);
        else show(activity);
    }

    static void show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        checkExpiry();
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        FeedModule.Menu add = (label, action) -> { labels.add(label); actions.add(action); };
        boolean signedIn = SniperAccess.signedIn(activity);
        if (!signedIn) {
            clear();
            add.add("Sign in with Discord", () -> SniperAccess.signIn(activity));
        } else {
            add.add(session.loading() ? "Checking access…" : !session.loaded() ? "Browse modules" : "Refresh module list",
                () -> load(activity, false));
            if (session.loaded()) {
                if (session.version(Id.FEEDS) != null && LOCAL != null) {
                    if (active == EMPTY) add.add("Enable feed modules", () -> enableFeeds(activity));
                    else add.add("Remove feed modules", () -> { disableFeeds(); show(activity); });
                }
                if (session.offer() != null && PVP != null) {
                    if (hasPvp()) {
                        add.add("Open Auto PvP\nPreview in Automation → Battles", () -> openPvp(activity));
                        add.add("Remove Auto PvP", () -> {
                            session.removePvp();
                            dismiss(pvpWindows);
                            show(activity);
                        });
                    } else {
                        add.add("Download Auto PvP · v" + session.offer().version
                            + "\nTeam analyzer only. Available until sign-out, restart or access expiry.",
                            () -> downloadPvp(activity));
                    }
                }
                add.add("Remove all modules", () -> { clear(); show(activity); });
            }
        }
        menu(activity, labels, actions);
    }

    private static void downloadPvp(Activity activity) {
        if (session.loading() || session.downloading() || hasPvp() || !SniperAccess.signedIn(activity)) return;
        ModuleCatalog.PvpDownload offer = session.offer();
        if (offer == null) return;
        int ticket = session.beginDownload();
        AlertDialog progress = Theme.builder(Theme.wrap(activity)).setTitle("Auto PvP")
            .setMessage("Downloading league rules and type matchups…")
            .setNegativeButton("Cancel", (d, i) -> d.cancel()).create();
        moduleWindows.put(progress, true);
        DialogLifecycle.bind(activity, progress, () -> {
            if (session.generation() == ticket && session.downloading()) session.removePvp();
        });
        progress.setOnShowListener(d -> {
            Theme.applyPanelMinimumWidth(progress);
            Theme.chrome(progress);
            Theme.card(progress);
        });
        progress.show();
        Thread worker = new Thread(() -> {
            try {
                String json = SniperAccess.call(activity, "/v1/modules/pvp", "{}");
                PvpModule preview = PVP.create(offer.verify(json));
                MAIN.post(() -> completeDownload(activity, progress, ticket, preview, null));
            } catch (Exception error) {
                MAIN.post(() -> completeDownload(activity, progress, ticket, null, error));
            }
        }, "pgrazor-pvp-rules");
        worker.setDaemon(true);
        worker.start();
    }

    private static void completeDownload(Activity activity, AlertDialog progress, int ticket,
                                         PvpModule preview, Exception error) {
        boolean visible = progress.isShowing() && !activity.isFinishing() && !activity.isDestroyed();
        checkExpiry();
        if (!SniperAccess.signedIn(activity)) { clear(); return; }
        boolean accepted = session.finishDownload(ticket, visible ? preview : null, SystemClock.elapsedRealtime());
        progress.dismiss();
        if (!accepted || !visible) return;
        if (preview != null) {
            Toast.makeText(activity, "Auto PvP added to Automation → Battles", Toast.LENGTH_LONG).show();
            AutomationPanel.show(activity);
        } else {
            String message = "Auto PvP download failed. Refresh the module list and retry.";
            if (error instanceof SniperAccess.Status && ((SniperAccess.Status) error).code == 429)
                message = "Too many module requests. Try again later.";
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
            show(activity);
        }
    }

    private static void enableFeeds(Activity activity) {
        if (active != EMPTY || !SniperAccess.signedIn(activity)) return;
        if (ShundoSniper.runningOrPending()) {
            Toast.makeText(activity, "Stop Shiny Sniper before loading feeds.", Toast.LENGTH_LONG).show();
            return;
        }
        active = LOCAL;
        NearbyFeeds.modulesChanged();
        FeedChooser.show(activity);
    }

    private static String failureMessage(Exception error) {
        if (error instanceof SniperAccess.Status) {
            int status = ((SniperAccess.Status) error).code;
            if (status == 404 || status == 405) return "The Live server does not yet offer modules.";
            if (status == 429) return "Too many module requests. Try again later.";
        }
        return "Could not load the module catalog.";
    }

    private static void load(Activity activity, boolean activate) {
        if (session.loading() || session.downloading()) return;
        if (LOCAL == null && PVP == null) {
            Toast.makeText(activity, "This build has no optional modules.", Toast.LENGTH_LONG).show();
            return;
        }
        int ticket = session.begin();
        Toast.makeText(activity, "Checking available modules…", Toast.LENGTH_SHORT).show();
        Thread worker = new Thread(() -> {
            try {
                ModuleCatalog next = ModuleCatalog.parse(
                    SniperAccess.call(activity, "/v1/modules", "{}"), BuildVersion.NAME);
                MAIN.post(() -> {
                    if (!SniperAccess.signedIn(activity)) { clear(); return; }
                    if (!session.finish(ticket, next, SystemClock.elapsedRealtime())) return;
                    MAIN.removeCallbacks(expire);
                    MAIN.postDelayed(expire, ModuleCatalog.Session.LIFETIME_MS);
                    if (!next.versions.containsKey(Id.FEEDS)) disableFeeds();
                    if (!hasPvp()) dismiss(pvpWindows);
                    if (activity.isDestroyed() || activity.isFinishing()) return;
                    if ((LOCAL == null || !next.versions.containsKey(Id.FEEDS)) && (PVP == null || next.pvp == null))
                        Toast.makeText(activity, "No compatible modules available.", Toast.LENGTH_LONG).show();
                    if (activate && next.versions.containsKey(Id.FEEDS) && LOCAL != null && active == EMPTY) enableFeeds(activity);
                    else show(activity);
                });
            } catch (Exception error) {
                MAIN.post(() -> {
                    if (!session.finish(ticket, null, SystemClock.elapsedRealtime())
                            && (!(error instanceof SniperAccess.Denied) || SniperAccess.signedIn(activity))) return;
                    if (!activity.isDestroyed() && !activity.isFinishing())
                        Theme.builder(Theme.wrap(activity)).setTitle("Modules")
                            .setMessage(error instanceof SniperAccess.Denied
                                ? "Sign in with Discord again." : failureMessage(error))
                            .setPositiveButton("OK", null).show();
                });
            }
        }, "pgrazor-modules");
        worker.setDaemon(true);
        worker.start();
    }
}
