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
    private static long resetAt;
    private static double[] resetValues;
    private static boolean pendingReset;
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
        loadResetLocked();
        version++;
        dirty = false; savedAt = now;
    }
    private static void loadResetLocked() {
        resetAt = 0; resetValues = null; pendingReset = false;
        if (store == null || account.isEmpty()) return;
        long[] outAt = new long[1];
        double[] decoded = SessionStatsHistory.decodeSample(store.getString(account + ":reset", ""), outAt);
        if (decoded != null && history.since(outAt[0], decoded) != null) {
            resetAt = outAt[0];
            resetValues = decoded;
        }
    }
    private static void saveResetLocked() {
        if (store == null || account.isEmpty()) return;
        if (resetValues != null && resetAt > 0) {
            store.edit().putString(account + ":reset", SessionStatsHistory.encodeSample(resetAt, resetValues)).apply();
        } else {
            store.edit().remove(account + ":reset").apply();
        }
    }
    private static void clearResetLocked() {
        resetAt = 0; resetValues = null; pendingReset = false;
        saveResetLocked();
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
            if (pendingReset) {
                resetAt = history.latestTime();
                resetValues = history.snapshotLatest();
                pendingReset = false;
                saveResetLocked();
            } else if (resetValues != null && history.since(resetAt, resetValues) == null) {
                clearResetLocked();
            }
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
    static void correctSpins(int count){
        synchronized(LOCK){
            long now=System.currentTimeMillis();
            follow(now);
            if(history.latestTime()==0)return;
            history.correct(now,count);
            version++;
            if(store!=null)store.edit().putString(account,history.save()).apply();
        }
        Control.event("spin-adjust",count<0?"Restored recorded history":"Corrected rolling count to "+count);
    }
    static SessionStatsHistory.Change change(long windowMs) {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return history.change(windowMs, System.currentTimeMillis()); }
    }
    /** Sets the custom session-card baseline to the latest reading (or the next arriving reading). */
    static void resetHourBaseline() {
        synchronized (LOCK) {
            follow(System.currentTimeMillis());
            double[] snap = history.snapshotLatest();
            long at = history.latestTime();
            if (snap != null && at > 0) {
                resetAt = at; resetValues = snap; pendingReset = false;
            } else {
                resetAt = 0; resetValues = null; pendingReset = true;
            }
            saveResetLocked();
            version++;
        }
    }
    /** Returns the first stats card to the rolling 1-hour window. */
    static void clearHourReset() {
        synchronized (LOCK) {
            follow(System.currentTimeMillis());
            clearResetLocked();
            version++;
        }
    }
    static boolean isHourResetActive() {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return pendingReset || resetValues != null; }
    }
    static long hourResetAt() {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return resetAt; }
    }
    /** Gains since Reset when active, otherwise the rolling 1-hour window. */
    static SessionStatsHistory.Change hourOrResetChange() {
        synchronized (LOCK) {
            follow(System.currentTimeMillis());
            if (pendingReset) return null;
            if (resetValues != null) {
                SessionStatsHistory.Change c = history.since(resetAt, resetValues);
                if (c == null) clearResetLocked();
                return c;
            }
            return history.change(SessionStatsHistory.HOUR_MS);
        }
    }
    /** Prediction for when rolling 24-hour PokéStop spins drop to {@code targetCount}. */
    static SessionStatsHistory.SpinRefreshEstimate stopsRefreshEstimate(int targetCount) {
        synchronized (LOCK) { follow(System.currentTimeMillis()); return history.stopsRefreshEstimate(targetCount, System.currentTimeMillis()); }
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
    static JSONObject exportBackup(Context context) {
        prepare(context);
        JSONObject out = new JSONObject();
        synchronized (LOCK) {
            if (store == null) return out;
            if (dirty && !account.isEmpty()) {
                store.edit().putString(account, history.save()).apply();
                savedAt = System.currentTimeMillis();
                dirty = false;
            }
            for (Map.Entry<String, ?> entry : store.getAll().entrySet()) {
                if (entry.getValue() instanceof String) {
                    try { out.put(entry.getKey(), entry.getValue()); } catch (Exception ignored) {}
                }
            }
        }
        return out;
    }
    static void importBackup(Context context, JSONObject data) throws IOException {
        prepare(context);
        synchronized (LOCK) {
            if (store == null) throw new IOException("Session stats storage unavailable");
            SharedPreferences.Editor edit = store.edit().clear();
            if (data != null) {
                for (Iterator<String> it = data.keys(); it.hasNext(); ) {
                    String k = it.next();
                    Object v = data.opt(k);
                    if (v instanceof String) edit.putString(k, (String) v);
                }
            }
            if (!edit.commit()) throw new IOException("Could not save session stats");
            account = "";
            follow(System.currentTimeMillis());
            version++;
        }
    }
}
