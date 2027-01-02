package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.util.ArrayList;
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
    private static final Runnable expire = Modules::expireAccess;
    private static int owner = -1;
    private enum Request { BROWSE, FEEDS, AUTOMATIC }

    /** Feeds or Auto PvP is compiled in. Coin Bag is in every build, so the Modules page always exists. */
    static boolean available() { return LOCAL != null || PVP != null; }
    static boolean hasPvp() { return session.installed() != null; }
    static boolean hasCoinBag() { return session.wants(Id.COINBAG) && session.version(Id.COINBAG) != null; }

    // The Switch key stays on the Live server; each postcard exchange is signed there.
    private static final SaturdayBridge.Signer SIGNER = (transactionId, nonce) -> {
        String body = new org.json.JSONObject().put("transaction_id", transactionId).put("nonce", nonce).toString();
        String hex = new org.json.JSONObject(SniperAccess.call(Control.application(), "/v1/modules/coinbag/sign", body))
            .getString("signature");
        if (!hex.matches("[0-9a-f]{512}")) throw new java.io.IOException("Bad signature");
        return SaturdayProto.hexToBytes(hex);
    };

    /** Keeps the virtual Switch in step with the Coin Bag grant. UI thread. */
    private static void syncCoinBag() {
        SaturdayBridge.activate(hasCoinBag() ? SIGNER : null);
        Control.setCoinBagActive(SaturdayBridge.enabled());
    }

    static void trackPvpWindow(Dialog window) {
        if (hasPvp()) pvpWindows.put(window, true);
    }

    static void openPvp(Activity activity) {
        checkExpiry();
        if (hasPvp() && SniperAccess.signedIn(activity))
            session.installed().open(activity, Modules::trackPvpWindow);
        else browse(activity);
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
        if (session.expired(SystemClock.elapsedRealtime())) expireAccess();
    }

    static void identityChanged() {
        if (Looper.myLooper() == Looper.getMainLooper()) resetIdentity();
        else MAIN.post(Modules::resetIdentity);
    }

    private static void resetIdentity() {
        if (owner == SniperAccess.identity()) return;
        owner = -1;
        catalogProblem = null;
        session.clear();
        closeModules();
    }

    private static void readChoices(Activity activity) {
        if (owner == SniperAccess.identity()) return;
        resetIdentity();
        owner = SniperAccess.identity();
        session.restore(SniperAccess.moduleChoices(activity));
        if (LOCAL == null) session.choose(Id.FEEDS, false);
        if (PVP == null) session.choose(Id.PVP, false);
    }

    // Pad stops ticking on pause. No background polling and no refresh for an empty selection.
    static void foreground(Activity activity) {
        if (activity.isDestroyed() || activity.isFinishing()) return;
        readChoices(activity);
        checkExpiry();
        if (session.selected() == 0 || !SniperAccess.signedIn(activity)) return;
        switch (session.due(SystemClock.elapsedRealtime())) {
            case CHECK_ACCESS: load(activity, Request.AUTOMATIC); return;
            case RESTORE_PVP: downloadPvp(activity, true); break;
            default: break;
        }
        if (!hasFeeds() && session.wants(Id.FEEDS) && session.version(Id.FEEDS) != null
                && !ShundoSniper.runningOrPending()) activateFeeds();
    }

    private static void save(Activity activity, String rules) {
        SniperAccess.saveModules(activity, owner, session.selected(), rules);
    }

    private static void expireAccess() {
        session.expire();
        closeModules();
    }

    private static void closeModules() {
        MAIN.removeCallbacks(expire);
        syncCoinBag();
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
        int installed = (hasFeeds() ? 1 : 0) + (hasPvp() ? 1 : 0) + (hasCoinBag() ? 1 : 0);
        if (installed > 0) return installed + " installed";
        if (session.loading() || session.downloading()) return "Checking access…";
        return session.selected() == 0 ? "Browse modules" : "Waiting for access";
    }

    private static String catalogProblem;
    static String catalogProblem() { return catalogProblem; }
    static boolean offered(Id id) {
        if (id == Id.COINBAG) return session.version(id) != null;
        return id == Id.FEEDS ? LOCAL != null && session.version(id) != null
                              : PVP != null && session.offer() != null;
    }

    static ModulePanel panel(Activity activity, android.content.Context ui) {
        return new ModulePanel(activity, ui, session);
    }

    static void browse(Activity activity) {
        Pad pad = Control.panelFor(activity);
        if (pad != null && !activity.isFinishing() && !activity.isDestroyed()) pad.openModules();
    }

    static void checkCatalog(Activity activity, boolean manual) {
        readChoices(activity);
        checkExpiry();
        if (!SniperAccess.signedIn(activity)) return;
        // Foreground restoration owns retries for saved selections, including server backoff.
        if (manual || (session.selected() == 0 && !session.loaded() && catalogProblem == null))
            load(activity, Request.BROWSE);
    }

    static void openFromFeeds(Activity activity) {
        readChoices(activity);
        checkExpiry();
        if (!hasFeeds() && !session.loading() && !session.downloading() && SniperAccess.signedIn(activity)) {
            if (!session.loaded()) { load(activity, Request.FEEDS); return; }
            if (offered(Id.FEEDS)) { enableFeeds(activity, true); return; }
        }
        browse(activity);
    }

    static void install(Activity activity, Id id) {
        checkExpiry();
        if (owner != SniperAccess.identity() || !offered(id) || session.loading() || session.downloading()) return;
        if (id == Id.FEEDS) enableFeeds(activity, false);
        else if (id == Id.COINBAG) enableCoinBag(activity);
        else downloadPvp(activity, false);
    }

    static void confirmRemoval(Activity activity, Id id, String name) {
        int account = owner;
        if (!session.wants(id) || account != SniperAccess.identity()) return;
        String effect = id == Id.FEEDS
            ? "This removes all feed sources. Nearby and Hot raids will stay available."
            : id == Id.COINBAG ? "Postcards will need a real Nintendo Switch again."
            : "This removes the team analyzer and its downloaded rules.";
        if (id == Id.FEEDS && ShundoSniper.runningOrPending()) effect += " Shiny Sniper will stop.";
        AlertDialog dialog = Theme.builder(Theme.wrap(activity)).setTitle("Remove " + name + "?")
            .setMessage(effect).setNegativeButton("Cancel", null)
            .setPositiveButton("Remove", (d, i) -> {
                if (account != SniperAccess.identity() || !session.wants(id)) return;
                session.choose(id, false);
                if (id == Id.FEEDS) disableFeeds();
                else if (id == Id.COINBAG) syncCoinBag();
                else {
                    session.removePvp();
                    dismiss(pvpWindows);
                }
                save(activity, null);
            }).create();
        moduleWindows.put(dialog, true);
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> {
            Theme.applyPanelMinimumWidth(dialog);
            Theme.destructiveChrome(dialog);
        });
        dialog.show();
    }

    private static void downloadPvp(Activity activity, boolean automatic) {
        if (session.loading() || session.downloading() || hasPvp() || !SniperAccess.signedIn(activity)) return;
        ModuleCatalog.PvpDownload offer = session.offer();
        if (offer == null) return;
        int ticket = session.beginDownload();
        AlertDialog progress = automatic ? null : progressDialog(activity, ticket);
        Thread worker = new Thread(() -> {
            try {
                String rules = automatic ? SniperAccess.savedRules(activity) : "";
                org.json.JSONObject cached = offer.cached(rules);
                String json = cached != null ? rules : SniperAccess.call(activity, "/v1/modules/pvp", "{}");
                PvpModule preview = PVP.create(cached != null ? cached : offer.verify(json));
                MAIN.post(() -> completeDownload(activity, progress, ticket, preview, json, null));
            } catch (Exception error) {
                MAIN.post(() -> completeDownload(activity, progress, ticket, null, null, error));
            }
        }, "pgrazor-pvp-rules");
        worker.setDaemon(true);
        worker.start();
    }

    private static AlertDialog progressDialog(Activity activity, int ticket) {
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
        return progress;
    }

    private static void failed(Exception error) {
        long delay = error instanceof SniperAccess.Status ? ((SniperAccess.Status) error).retryMs : 0;
        session.failed(SystemClock.elapsedRealtime(), delay);
    }

    private static void completeDownload(Activity activity, AlertDialog progress, int ticket,
                                         PvpModule preview, String rules, Exception error) {
        boolean automatic = progress == null;
        boolean accepted = automatic || (progress.isShowing() && !activity.isFinishing() && !activity.isDestroyed());
        checkExpiry();
        if (owner != SniperAccess.identity() || !SniperAccess.signedIn(activity)) { resetIdentity(); return; }
        boolean finished = session.finishDownload(ticket, accepted ? preview : null, SystemClock.elapsedRealtime());
        if (!automatic) progress.dismiss();
        if (!finished || !accepted) return;
        if (preview != null) {
            session.choose(Id.PVP, true);
            save(activity, rules);
            if (automatic) return;
            Toast.makeText(activity, "Auto PvP added to Automation", Toast.LENGTH_LONG).show();
        } else {
            failed(error);
            if (automatic) return;
            String message = "Auto PvP download failed. Refresh the module list and retry.";
            if (error instanceof SniperAccess.Status && ((SniperAccess.Status) error).code == 429)
                message = "Too many module requests. Try again later.";
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
        }
    }

    private static void enableCoinBag(Activity activity) {
        if (!SniperAccess.signedIn(activity)) return;
        session.choose(Id.COINBAG, true);
        save(activity, null);
        syncCoinBag();
        Toast.makeText(activity, "Coin Bag on. Pair the Switch in Pokémon GO.", Toast.LENGTH_LONG).show();
    }

    private static void enableFeeds(Activity activity, boolean open) {
        if (active != EMPTY || !SniperAccess.signedIn(activity)) return;
        if (ShundoSniper.runningOrPending()) {
            Toast.makeText(activity, "Stop Shiny Sniper before loading feeds.", Toast.LENGTH_LONG).show();
            return;
        }
        session.choose(Id.FEEDS, true);
        save(activity, null);
        activateFeeds();
        if (open) FeedChooser.show(activity);
    }

    private static void activateFeeds() {
        active = LOCAL;
        NearbyFeeds.modulesChanged();
    }

    private static String failureMessage(Exception error) {
        if (error instanceof SniperAccess.Status) {
            int status = ((SniperAccess.Status) error).code;
            if (status == 404 || status == 405) return "The Live server does not yet offer modules.";
            if (status == 429) return "Too many module requests. Try again later.";
        }
        return "Could not load the module catalog.";
    }

    private static void load(Activity activity, Request request) {
        if (session.loading() || session.downloading()) return;
        int ticket = session.begin();
        catalogProblem = null;
        if (request == Request.FEEDS) Toast.makeText(activity, "Checking access…", Toast.LENGTH_SHORT).show();
        Thread worker = new Thread(() -> {
            try {
                ModuleCatalog next = ModuleCatalog.parse(
                    SniperAccess.call(activity, "/v1/modules", "{}"), BuildVersion.NAME);
                MAIN.post(() -> {
                    if (owner != SniperAccess.identity() || !SniperAccess.signedIn(activity)) { resetIdentity(); return; }
                    int previous = session.selected();
                    if (!session.finish(ticket, next, SystemClock.elapsedRealtime())) return;
                    if (previous != session.selected()) save(activity, null);
                    MAIN.removeCallbacks(expire);
                    MAIN.postDelayed(expire, ModuleCatalog.Session.LIFETIME_MS);
                    syncCoinBag();
                    if (!next.versions.containsKey(Id.FEEDS)) disableFeeds();
                    if (!hasPvp()) dismiss(pvpWindows);
                    if (request != Request.FEEDS || activity.isDestroyed() || activity.isFinishing()) return;
                    if (offered(Id.FEEDS) && !hasFeeds()) enableFeeds(activity, true);
                    else browse(activity);
                });
            } catch (Exception error) {
                MAIN.post(() -> {
                    if (session.finish(ticket, null, SystemClock.elapsedRealtime())) {
                        failed(error);
                        catalogProblem = failureMessage(error);
                    } else if (!(error instanceof SniperAccess.Denied) || SniperAccess.signedIn(activity)) return;
                    if (request == Request.FEEDS) browse(activity);
                });
            }
        }, "pgrazor-modules");
        worker.setDaemon(true);
        worker.start();
    }
}
