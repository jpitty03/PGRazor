package dev.pgrazor.root;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The NoZygisk answer to the Zygisk loader: a foreground watchdog that makes injection happen
 * whenever the game starts, with no button press and no Zygisk. While enabled it polls for the
 * game's pid every {@link #POLL_MS}; the first time a new pid/start-ticks pair appears it waits
 * {@link #SETTLE_MS} for the engine to spin up, then runs the same staged ptrace injection as the
 * manual console (under {@link Injector}'s flow lock). A restart of the game gets a fresh pid and
 * is therefore injected again. BootReceiver restarts this service after a reboot when the toggle
 * is on.
 *
 * <p>The service is a no-op outside the NoZygisk build in practice: {@link InstallerConfig#INJECT_DIR}
 * is null in the Zygisk build and the UI never enables it there.
 */
public final class AutoInjectService extends Service {
    static final String PREFS = "pgrazor-auto";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_LAST = "lastResult";
    static final String KEY_LAST_AT = "lastResultAt";

    private static final String TAG = "PGRazorAutoInject";
    private static final String CHANNEL = "pgrazor-autoinject";
    private static final int NOTIFICATION_ID = 0x50A1D;
    private static final long POLL_MS = 5_000L;
    /** Pause between spotting the game process and injecting, so early startup crashes don't race. */
    private static final long SETTLE_MS = 2_500L;

    private static volatile boolean running;

    private HandlerThread thread;
    private Handler watchHandler;
    private volatile boolean stopping;
    private volatile String injectedKey;
    private final java.util.concurrent.atomic.AtomicBoolean working = new java.util.concurrent.atomic.AtomicBoolean();

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    /** Persists the toggle; starting/stopping the service is the caller's job via {@link #start}. */
    public static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /** (Re)starts the watchdog when the toggle is on; no-op otherwise. Call on the main thread. */
    public static void start(Context context) {
        if (!isEnabled(context)) return;
        try {
            context.startForegroundService(new Intent(context, AutoInjectService.class));
        } catch (IllegalStateException denied) {
            // Android 12+ blocks background FGS starts; only happens if something starts us oddly.
            Log.w(TAG, "Could not start the watchdog: " + denied);
        }
    }

    public static boolean isRunning() {
        return running;
    }

    @Override public void onCreate() {
        super.onCreate();
        running = true;
        stopping = false;
        thread = new HandlerThread("pgrazor-watch");
        thread.start();
        watchHandler = new Handler(thread.getLooper());
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL, "PGRazor auto-inject",
            NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
        Notification notification = buildNotification("Watching for Pok\u00e9mon GO");
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+ requires an FGS type that matches the manifest declaration.
            startForeground(NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
        Log.i(TAG, "Watchdog started; polling every " + POLL_MS + " ms");
        watchHandler.post(poll);
    }

    @Override public void onDestroy() {
        stopping = true;
        running = false;
        if (watchHandler != null) watchHandler.removeCallbacksAndMessages(null);
        if (thread != null) thread.quitSafely();
        Log.i(TAG, "Watchdog stopped");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification(String text) {
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(getApplicationInfo().icon)
            .setContentTitle("PGRazor auto-inject")
            .setContentText(text)
            .setOngoing(true)
            .build();
    }

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (stopping) return;
            try {
                tick();
            } catch (Throwable thrown) {
                Log.w(TAG, "Watch tick failed", thrown);
            }
            watchHandler.postDelayed(this, POLL_MS);
        }
    };

    /** One poll: a fresh pid+start-ticks key means a new game process to inject into. */
    private void tick() {
        if (working.get()) return;
        String pid = Injector.findGame(InstallerConfig.GAME_PACKAGE);
        if (pid == null) return;
        RootShell.Result stat = RootShell.run("cat /proc/" + pid + "/stat", 10_000L);
        String ticks = Injector.startTicks(stat.output);
        if (ticks == null) return;
        String key = pid + ":" + ticks;
        if (key.equals(injectedKey)) return;
        // Mark the key before injecting: a failed attempt does not hot-loop every poll; the
        // manual INJECT button stays available for retries, and a game restart gets a new key.
        injectedKey = key;
        Log.i(TAG, "Game appeared (pid " + pid + "); injecting after " + SETTLE_MS + " ms settle");
        watchHandler.postDelayed(this::settleAndInject, SETTLE_MS);
    }

    private void settleAndInject() {
        if (stopping) return;
        if (!working.compareAndSet(false, true)) return;
        new Thread(() -> {
            String game = InstallerConfig.GAME_PACKAGE;
            if (Injector.findGame(game) == null) {
                // Exited during the settle window; forget the key so a relaunch is caught again.
                injectedKey = null;
                working.set(false);
                return;
            }
            Log.i(TAG, "Running staged injection for the new game process");
            Injector.injectWatched(this, new Injector.Callback() {
                @Override public void line(String message) {
                    Log.i(TAG, message);
                }
                @Override public void done(boolean success, String summary) {
                    Log.i(TAG, summary);
                    String stamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
                    prefs(AutoInjectService.this).edit()
                        .putString(KEY_LAST, (success ? "OK " : "FAILED ") + stamp + " " + summary)
                        .apply();
                    try {
                        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                            .notify(NOTIFICATION_ID, buildNotification(
                                (success ? "Injected at " : "Injection failed at ") + stamp));
                    } catch (Throwable ignored) {
                        // The notification is cosmetic; never let it affect the watchdog.
                    }
                    working.set(false);
                }
            });
            working.set(false);
        }, "pgrazor-auto-inject").start();
    }
}