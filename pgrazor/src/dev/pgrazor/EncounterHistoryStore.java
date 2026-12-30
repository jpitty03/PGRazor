package dev.pgrazor;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.List;

/**
 * Per-account storage for {@link EncounterHistory}, in its own preferences file outside the settings
 * backup. Only the signed-in account's history is loaded; switching accounts saves the old one and
 * loads the new one. Nothing here is shared, exported or uploaded.
 */
public final class EncounterHistoryStore {
    private EncounterHistoryStore() {}
    private static final Object LOCK = new Object();
    private static final java.util.concurrent.Executor WRITER =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r,"pgrazor-encounters");
            t.setDaemon(true);
            return t;
        });
    private static final EncounterHistory history = new EncounterHistory();
    private static SharedPreferences store;
    private static String account = "";
    private static boolean scheduled;
    private static boolean dirty;

    private static String key() {
        String id = AccountProfiles.currentId();
        return id == null || id.isEmpty() ? "unknown" : id;
    }

    static void prepare(Context context) {
        if (context == null) return;
        synchronized (LOCK) {
            if (store != null) return;
            try { store = context.getApplicationContext().getSharedPreferences("pgrazor-encounter-history", Context.MODE_PRIVATE); }
            catch (RuntimeException unavailable) { return; }
            AccountProfiles.trackPreferences(store);
            account = "";
            follow(System.currentTimeMillis());
        }
    }

    // Under LOCK: switches to the signed-in account's history.
    private static void follow(long now) {
        String current = key();
        if (current.equals(account)) return;
        savePending();
        account = current;
        history.load(store == null ? "" : store.getString(current, ""), now);
        dirty = false;
    }

    static void savePending() {
        synchronized (LOCK) {
            if (store == null || !dirty || account.isEmpty()) return;
            store.edit().putString(account, history.save()).apply();
            dirty = false;
        }
    }

    /** Records one confirmed encounter for the signed-in account. Returns false when not kept. */
    static boolean record(EncounterHistory.Entry entry) {
        if (entry == null) return false;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            if (!AccountProfiles.allowed()) return false;
            follow(now);
            if (!history.record(entry)) return false;
            dirty = true;
            if (store != null && !scheduled) {
                scheduled = true;
                WRITER.execute(() -> {
                    synchronized (LOCK) {
                        scheduled = false;
                        savePending();
                    }
                });
            }
            return true;
        }
    }

    /** Kept encounters for the signed-in account, oldest first. */
    static List<EncounterHistory.Entry> entries() {
        synchronized (LOCK) {
            if (!AccountProfiles.allowed()) return java.util.Collections.emptyList();
            long now = System.currentTimeMillis();
            follow(now);
            if (history.prune(now)) {
                dirty = true;
                savePending();
            }
            return history.entries();
        }
    }

    /** Deletes the signed-in account's encounter history. */
    static void clear() {
        synchronized (LOCK) {
            if (!AccountProfiles.allowed()) return;
            follow(System.currentTimeMillis());
            history.clear();
            if (store != null) store.edit().putString(account, "").apply();
            dirty = false;
        }
    }
}
