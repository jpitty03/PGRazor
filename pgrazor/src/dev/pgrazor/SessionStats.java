package dev.pgrazor;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.IOException;
import java.util.Iterator;
import java.util.Map;
import org.json.JSONObject;

/**
 * Session stats: what the signed-in account gained in the last hour, 24 hours and 7 days. The native side
 * reports the game's lifetime counters about once a minute (see session_stats.cpp); this keeps a rolling
 * history per account in its own preferences file, outside the settings backup. The counters are the
 * account's own, so they include play on other devices between readings.
 */
public final class SessionStats {
    private SessionStats() {}
    private static final Object LOCK = new Object();
    private static final long SAVE_MS = 60_000L;
    private static final SessionStatsHistory history = new SessionStatsHistory();
    private static SharedPreferences store;
    private static String account = "";
    private static long savedAt;
    private static long version;
    private static boolean dirty;
    private static int liveTrainerLevel;

    private static String key() {
        String id = AccountProfiles.currentId();
        return id == null || id.isEmpty() ? "unknown" : id;
    }
    static void prepare(Context context) {
        if (context == null) return;
        synchronized (LOCK) {
            if (store != null) return;
            try { store = context.getApplicationContext().getSharedPreferences("pgrazor-session-stats", Context.MODE_PRIVATE); }
            catch (RuntimeException unavailable) { return; }
            account = "";
            follow(System.currentTimeMillis());
        }
    }
    // Under LOCK: switches to the signed-in account's history.
    private static void follow(long now) {
        String current = key();
        if (current.equals(account)) return;
        if (store != null && !account.isEmpty() && dirty) store.edit().putString(account, history.save()).apply();
        account = current;
        liveTrainerLevel = 0;
        history.load(store == null ? "" : store.getString(current, ""), now);
    }
    /** A native "session-stats" event: the counters read just now. */
    static void publish(String detail) {
        double[] values = new double[SessionStatsHistory.READ_COUNT];
        double catchDust = -1;
        int level = 0;
        try {
            JSONObject o = new JSONObject(detail);
            if (!o.has("xp")) return;
            values[SessionStatsHistory.XP] = o.getDouble("xp");
            level = o.optInt("level", 0);
            values[SessionStatsHistory.CAUGHT] = o.getDouble("caught");
            values[SessionStatsHistory.SEEN] = o.getDouble("seen");
            values[SessionStatsHistory.STOPS] = o.getDouble("stops");
            values[SessionStatsHistory.KM] = o.getDouble("km");
            values[SessionStatsHistory.HATCHED] = o.getDouble("hatched");
            values[SessionStatsHistory.READ_BALANCE] = o.optDouble("dust", -1);
            catchDust = o.optDouble("catch_dust", -1);
        } catch (Exception malformed) { return; }
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            follow(now);
            liveTrainerLevel = level;
            if (!history.record(now, values, catchDust)) return;
            version++;
            dirty = true;
            if (store != null && now - savedAt >= SAVE_MS) { store.edit().putString(account, history.save()).apply(); savedAt = now; dirty = false; }
        }
    }
    /** A coherent live reading for the AOD. Null until the current account reports its level. */
    static TrainerXpProgress trainerProgress() {
        synchronized (LOCK) {
            follow(System.currentTimeMillis());
            double[] sample = history.snapshotLatest();
            if (liveTrainerLevel < 1 || sample == null) return null;
            return TrainerXpProgress.of(liveTrainerLevel, Math.round(sample[SessionStatsHistory.XP]));
        }
    }
    /** The change over the last {@code windowMs} for the signed-in account, or null before the first reading. */
    static SessionStatsHistory.Change change(long windowMs) {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return history.change(windowMs); }
    }
    /** Copy of the latest recorded game counter sample, or null before any reading. */
    static double[] snapshotLatest() {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return history.snapshotLatest(); }
    }
    /** Timestamp of the latest recorded sample, or 0 before any reading. */
    static long latestTime() {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return history.latestTime(); }
    }
    /** Gains since an explicit baseline sample captured earlier, or null if unavailable/reset. */
    static SessionStatsHistory.Change since(long baselineAt, double[] baselineValues) {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return history.since(baselineAt, baselineValues); }
    }
    /** Latest raw lifetime PokéStop counter, or -1 before any reading. */
    static double latestStops() {
        synchronized (LOCK) {
            follow(System.currentTimeMillis());
            double[] snap = history.snapshotLatest();
            return snap == null ? -1.0 : snap[SessionStatsHistory.STOPS];
        }
    }
    static void beginAodDust() {
        synchronized (LOCK) { follow(System.currentTimeMillis()); history.beginAodDust(); }
    }
    static long aodDust() {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return history.aodDust(); }
    }
    /** Increments whenever the active account's readings change. */
    static long version() {
        synchronized (LOCK) { return version; }
    }
    static void flush() {
        synchronized (LOCK) { if (store != null && dirty && !account.isEmpty()) { store.edit().putString(account, history.save()).apply(); savedAt = System.currentTimeMillis(); dirty = false; } }
    }
}
