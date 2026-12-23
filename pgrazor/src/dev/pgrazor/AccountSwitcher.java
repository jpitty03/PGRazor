package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/**
 * Account switching for automations that work across the user's saved accounts (Trade today; Auto Gym,
 * Auto-Raid and others can use it the same way).
 *
 * <p>A switch is a cold restart of the game into the other account, so an automation that spans accounts
 * must (1) keep its run in {@link #runStore device-wide preferences}, because per-account settings are
 * swapped by the switch, and (2) carry on from its saved run when it is polled again after the restart.
 * The usual shape in the automation's poll:
 * <pre>
 *   if (AccountSwitcher.pending(OWNER)) { AccountSwitcher.tick(); return null; }  // restart on its way
 *   ...
 *   AccountSwitcher.request(OWNER, otherId);                                      // then send nothing more
 * </pre>
 * Only one switch is pending at a time; {@link #request} refuses a second owner.
 */
final class AccountSwitcher {
    private AccountSwitcher() {}

    /** A requested switch that has not restarted the game is asked for again this often. */
    static final long RETRY_MS = 10_000;
    private static final Object LOCK = new Object();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static String owner = "", target = "";
    private static long retryAt;

    // --- Saved accounts --------------------------------------------------------------------------------------

    static String current() { return AccountProfiles.currentId(); }

    static AccountProfileStore.Profile profile(String id) {
        AccountProfileStore store = AccountProfiles.store();
        return store == null || id == null ? null : store.get(id);
    }

    /** The account's trainer name, or "" until it has been played once. */
    static String trainer(String id) { AccountProfileStore.Profile p = profile(id); return p == null ? "" : p.trainer; }

    /** Signed in at least once, so a switch to it needs no login. */
    static boolean usable(String id) { AccountProfileStore.Profile p = profile(id); return p != null && p.bound() && !p.trainer.isEmpty(); }

    /** The usable saved accounts other than the current one. */
    static List<AccountProfileStore.Profile> others() {
        List<AccountProfileStore.Profile> out = new ArrayList<>();
        AccountProfileStore store = AccountProfiles.store();
        if (store == null) return out;
        String cur = current();
        for (AccountProfileStore.Profile p : store.list()) if (!p.id.equals(cur) && p.bound() && !p.trainer.isEmpty()) out.add(p);
        return out;
    }

    /** The game can switch accounts right now. */
    static boolean ready() { return AccountProfiles.canSwitch(); }

    /**
     * Why a run between the current account and {@code otherId} cannot start, or null when it can.
     * {@code sameLocation} asks for Sync location, for runs where both accounts must stand in one place.
     */
    static String blocker(String otherId, boolean sameLocation) {
        if (!ready() || trainer(current()).isEmpty()) return "Game not ready.";
        if (sameLocation && !AccountProfiles.globalLocation()) return "Turn on Sync location in Accounts first.";
        if (!usable(otherId)) return "Sign in to that account once first.";
        return null;
    }

    /** Device-wide preferences for a run that must survive the switches. */
    static SharedPreferences runStore(String name) {
        Context app = Control.application();
        return app == null ? null : app.getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    // --- Switching -------------------------------------------------------------------------------------------

    /** A switch has been asked for and the game has not restarted yet. */
    static boolean pending() { synchronized (LOCK) { return settled(); } }
    static boolean pending(String who) { synchronized (LOCK) { return settled() && owner.equals(who); } }

    private static boolean settled() {
        if (!target.isEmpty() && target.equals(current())) { owner = target = ""; }
        return !target.isEmpty();
    }

    /**
     * Switches to a saved account for {@code who}. Returns false when it is already the current account or
     * another owner's switch is pending. The game restarts shortly after; until then call {@link #tick}.
     */
    static boolean request(String who, String id) {
        synchronized (LOCK) {
            if (who == null || who.isEmpty() || id == null || id.isEmpty() || id.equals(current())) return false;
            if (settled() && !owner.equals(who)) return false;
            owner = who; target = id; retryAt = 0;
        }
        Control.event("account-switcher", who + " -> " + trainer(id));
        tick();
        return true;
    }

    /** Asks again when a pending switch has not restarted the game (it was not ready, or had no activity). */
    static void tick() {
        final String id;
        synchronized (LOCK) {
            long now = SystemClock.elapsedRealtime();
            if (!settled() || now < retryAt) return;
            retryAt = now + RETRY_MS; id = target;
        }
        main.post(() -> {
            Activity activity = Control.accountActivity();
            synchronized (LOCK) {
                if (!id.equals(target)) return; // Cancelled or replaced after posting.
            }
            if (MultiAccount.running(MultiAccount.Kind.RAID) && (MultiAccount.raidPaused() || Control.catchScreenVisible())) return;
            if (activity != null && AccountProfiles.canSwitch()) AccountProfiles.switchTo(activity, id);
        });
    }

    /** Drops {@code who}'s pending switch (its run ended). The game may still restart if already asked. */
    static void cancel(String who) { synchronized (LOCK) { if (owner.equals(who)) owner = target = ""; } }

    /** Session reset: nothing is pending in a fresh session. */
    static void reset() { synchronized (LOCK) { owner = target = ""; retryAt = 0; } }
}
