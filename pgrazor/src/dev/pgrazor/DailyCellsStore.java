package dev.pgrazor;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.TimeZone;

/**
 * Per-account storage for {@link DailyCells}, in its own preferences file outside the settings backup.
 * Only the signed-in account's confirmations are loaded; switching accounts saves the old set and loads
 * the new one. Nothing here is shared, exported or uploaded.
 */
public final class DailyCellsStore {
    private DailyCellsStore() {}
    private static final Object LOCK = new Object();
    private static final DailyCells cells = new DailyCells();
    private static SharedPreferences store;
    private static String account = "";
    private static boolean dirty;

    private static String key() {
        String id = AccountProfiles.currentId();
        return id == null || id.isEmpty() ? "unknown" : id;
    }

    static void prepare(Context context) {
        if (context == null) return;
        synchronized (LOCK) {
            if (store != null) return;
            try { store = context.getApplicationContext().getSharedPreferences("pgrazor-daily-cells", Context.MODE_PRIVATE); }
            catch (RuntimeException unavailable) { return; }
            account = "";
            follow(System.currentTimeMillis());
        }
    }

    // Under LOCK: switches to the signed-in account's set.
    private static void follow(long now) {
        String current = key();
        if (current.equals(account)) return;
        if (store != null && !account.isEmpty() && dirty) store.edit().putString(account, cells.save()).apply();
        account = current;
        cells.load(store == null ? "" : store.getString(current, ""), now, TimeZone.getDefault());
        dirty = false;
    }

    /** Records one player-confirmed Zygarde Cell for today and saves it right away. */
    static void confirmCell() {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            follow(now);
            cells.record(now, TimeZone.getDefault());
            if (store != null) {
                store.edit().putString(account, cells.save()).apply();
                dirty = false;
            }
        }
    }

    /** Today's confirmed count against the daily goal, for the signed-in account. */
    static String todayLine() {
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            follow(now);
            return cells.line(now, TimeZone.getDefault());
        }
    }
}
