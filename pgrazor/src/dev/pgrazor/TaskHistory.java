package dev.pgrazor;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONException;

/**
 * The account's last task runs and the phone alert at the end of one. {@link TaskWatch} has the rules; this
 * asks it once a second while the overlay is there, and stores the result. All on the main thread.
 */
final class TaskHistory {
    private TaskHistory() {}
    private static final String STORE = "pgrazor-task-history", DONE = "done", OPEN = "open", CHANNEL = "pgrazor-tasks";
    private static final int NOTIFICATION = 7303;
    private static final long TICK_MS = 1000, SAVE_OPEN_MS = 60_000;
    private static final TaskWatch watch = new TaskWatch();
    /** Newest first; null until the store was read. */
    private static List<TaskWatch.Run> done;
    private static SharedPreferences store;
    private static long tickedAt, openSavedAt;
    private static boolean openSaved;

    private static void load(Context context) {
        if (done != null) return;
        store = AccountProfiles.preferences(context.getApplicationContext(), STORE);
        done = read(DONE);
        // What still ran when the last process ended never got its end.
        List<TaskWatch.Run> lost = read(OPEN);
        if (lost.isEmpty()) return;
        for (TaskWatch.Run run : lost) { run.status = TaskReport.LOST + ". Last: " + TaskReport.line(run.status); done.add(0, run); }
        save();
        store.edit().remove(OPEN).apply();
    }
    private static List<TaskWatch.Run> read(String key) {
        String text = store.getString(key, "");
        if (text.isEmpty()) return new ArrayList<>();
        try { return TaskReport.read(text); }
        catch (JSONException broken) { Control.event("task-history-error", key + ": " + broken.getMessage()); return new ArrayList<>(); }
    }
    private static void save() {
        while (done.size() > TaskReport.MAX) done.remove(done.size() - 1);
        put(DONE, done);
    }
    private static void put(String key, List<TaskWatch.Run> runs) {
        try { store.edit().putString(key, TaskReport.write(runs)).apply(); }
        catch (JSONException error) { Control.event("task-history-error", "save " + key + ": " + error.getMessage()); }
    }

    /** From each overlay refresh; {@code touchedAt} is the last touch on the game or the overlay (elapsed time). */
    static void tick(Activity activity, long touchedAt) {
        long elapsed = SystemClock.elapsedRealtime();
        if (tickedAt != 0 && elapsed - tickedAt < TICK_MS) return;
        tickedAt = elapsed;
        load(activity);
        long now = System.currentTimeMillis();
        Map<String, String> running = new LinkedHashMap<>();
        // Without a Stop it only shows a result.
        for (RunningTasks.Task t : RunningTasks.all(activity)) if (t.stop != null) running.put(RunningTasks.steadyName(t.name), t.status);
        double[] reading = SessionStats.latest();
        TaskWatch.News news = watch.tick(running, RunningTasks::result, now, reading, SessionStats.latestAt());
        // An open dialog takes the focus and the touches of the game's window.
        boolean present = touchedAt != 0 && elapsed - touchedAt < TaskAlerts.PRESENT_MS || !activity.hasWindowFocus();
        if (TaskAlerts.on() && !present) {
            for (TaskWatch.Run run : news.ended) alert(activity, run.name + " ended after " + TaskReport.duration(run.duration()), TaskReport.line(run.status));
            for (TaskWatch.Run run : news.full) alert(activity, run.name + " waits", TaskReport.line(run.status));
        }
        for (TaskWatch.Run run : news.closed) done.add(0, run);
        if (!news.closed.isEmpty()) save();
        List<TaskWatch.Run> open = watch.open();
        if (open.isEmpty() ? openSaved : !news.closed.isEmpty() || !news.ended.isEmpty() || elapsed - openSavedAt >= SAVE_OPEN_MS) {
            openSavedAt = elapsed; openSaved = !open.isEmpty(); put(OPEN, open);
        }
    }
    static List<TaskWatch.Run> done(Context context) { load(context); return new ArrayList<>(done); }
    /** The runs under way, those waiting for their last numbers included. */
    static List<TaskWatch.Run> open() { return watch.open(); }
    static void clear(Context context) { load(context); done.clear(); store.edit().remove(DONE).commit(); }

    private static void alert(Activity activity, String title, String text) {
        if (!ShinyScanner.mayNotify(activity)) return;
        try {
            NotificationManager manager = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "PGRazor task ended", NotificationManager.IMPORTANCE_HIGH));
            Intent back = new Intent(activity, activity.getClass()).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            manager.notify(title, NOTIFICATION, new Notification.Builder(activity, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title).setContentText(text).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(activity, NOTIFICATION, back, PendingIntent.FLAG_IMMUTABLE)).build());
        } catch (RuntimeException error) { Control.event("task-alert-error", error.toString()); }
    }
}
