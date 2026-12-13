package dev.pgrazor;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.List;

/**
 * Per-account storage for {@link RoutePerformance}, in its own preferences file outside the settings
 * backup. Only the signed-in account's runs are loaded; switching accounts saves the old set and
 * loads the new one. Nothing here is shared, exported or uploaded.
 */
public final class RoutePerformanceStore {
    private RoutePerformanceStore() {}
    private static final Object LOCK = new Object();
    private static final long SAVE_MS = 5 * 60_000L;
    private static final RoutePerformance performance = new RoutePerformance();
    private static SharedPreferences store;
    private static String account = "";
    private static long savedAt;
    private static boolean dirty;

    private static String key() {
        String id = AccountProfiles.currentId();
        return id == null || id.isEmpty() ? "unknown" : id;
    }

    static void prepare(Context context) {
        if (context == null) return;
        synchronized (LOCK) {
            if (store != null) return;
            try { store = context.getApplicationContext().getSharedPreferences("pgrazor-route-performance", Context.MODE_PRIVATE); }
            catch (RuntimeException unavailable) { return; }
            account = "";
            follow(System.currentTimeMillis());
        }
    }

    // Under LOCK: switches to the signed-in account's set.
    private static void follow(long now) {
        String current = key();
        if (current.equals(account)) return;
        if (store != null && !account.isEmpty() && dirty) store.edit().putString(account, performance.save()).apply();
        account = current;
        performance.load(store == null ? "" : store.getString(current, ""), now);
        dirty = false; savedAt = now;
    }

    /** Records one finished run for the signed-in account. Returns false when not kept. */
    static boolean record(RoutePerformance.Entry entry) {
        if (entry == null) return false;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            follow(now);
            if (!performance.record(entry)) return false;
            dirty = true;
            if (store != null && now - savedAt >= SAVE_MS) {
                store.edit().putString(account, performance.save()).apply();
                savedAt = now; dirty = false;
            }
            return true;
        }
    }

    /** Kept runs for the signed-in account, oldest first. */
    static List<RoutePerformance.Entry> entries() {
        synchronized (LOCK) {
            follow(System.currentTimeMillis());
            return performance.entries();
        }
    }
}
