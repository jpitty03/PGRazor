package dev.pgrazor;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Full-bleed pure-black AMOLED blackout overlay with an Always-On-Display-style clock, date, live
 * current-session stats measured since activating the matte black screen, and an explicit
 * "Return to game" button. Keeps the underlying game resumed while dimming brightness and lowering
 * native render scale ({@link Control#batteryConfig()}) to reduce heat while charging.
 */
final class ScreenBlankOverlay {
    private static final int[][] SHIFT_DP = {
        {0, 0}, {-8, -6}, {8, -6}, {10, 4}, {-10, 6}, {0, 10}, {-6, -10}, {6, 8}
    };
    private static final long REFRESH_MS = 5_000L;

    private final Activity activity;
    private final Runnable onReturn;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Dialog dialog;
    private LinearLayout content;
    private TextView timeView;
    private TextView dateView;
    private TextView statsView;
    private TextView statusView;
    private boolean closed;
    private boolean showing;
    private int shiftStep;
    private long lastShiftMinute = -1L;

    private long sessionActivatedAtMs;
    private long baselineAtMs;
    private double[] baselineValues;
    private boolean pendingBaseline;

    private final Runnable refreshTick = this::updateDisplayAndSchedule;

    ScreenBlankOverlay(Activity activity, Runnable onReturn) {
        this.activity = activity;
        this.onReturn = onReturn;
    }

    void sync(boolean active) {
        if (closed || !active) {
            dismiss();
            return;
        }
        if (!showing) {
            show();
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        dismiss();
    }

    private void captureBaseline(long nowMs) {
        sessionActivatedAtMs = nowMs;
        baselineAtMs = SessionStats.latestTime();
        baselineValues = SessionStats.snapshotLatest();
        pendingBaseline = (baselineValues == null || baselineAtMs <= 0L);
    }

    private void show() {
        if (closed || activity.isFinishing() || activity.isDestroyed()) return;
        dismiss();

        long nowMs = System.currentTimeMillis();
        captureBaseline(nowMs);

        Dialog d = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCancelable(false);
        d.setCanceledOnTouchOutside(false);

        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(Color.BLACK);
        root.setClickable(true);
        root.setFocusable(true);
        root.setContentDescription("Matte black screen active; tap Return to game to exit.");

        LinearLayout center = new LinearLayout(activity);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        int hPad = dp(24);
        center.setPadding(hPad, hPad, hPad, hPad);

        TextView time = new TextView(activity);
        time.setTextColor(0xFFDADADA);
        time.setTextSize(54);
        time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        time.setFontFeatureSettings("tnum");
        time.setGravity(Gravity.CENTER);
        center.addView(time);

        TextView date = new TextView(activity);
        date.setTextColor(0xFF949494);
        date.setTextSize(16);
        date.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(-2, -2);
        dateParams.topMargin = dp(4);
        center.addView(date, dateParams);

        TextView stats = new TextView(activity);
        stats.setTextColor(0xFFA0A0A0);
        stats.setTextSize(13);
        stats.setFontFeatureSettings("tnum");
        stats.setLineSpacing(dp(3), 1.0f);
        stats.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statsParams = new LinearLayout.LayoutParams(-2, -2);
        statsParams.topMargin = dp(20);
        center.addView(stats, statsParams);

        TextView status = new TextView(activity);
        status.setTextColor(0xFF666666);
        status.setTextSize(12);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2);
        statusParams.topMargin = dp(10);
        center.addView(status, statusParams);

        Button returnBtn = new Button(activity);
        returnBtn.setText("Return to game");
        returnBtn.setAllCaps(false);
        returnBtn.setTextSize(14);
        returnBtn.setTypeface(Typeface.DEFAULT_BOLD);
        returnBtn.setTextColor(0xFFE0E0E0);
        returnBtn.setMinHeight(dp(48));
        returnBtn.setPadding(dp(28), dp(12), dp(28), dp(12));
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(0x14FFFFFF);
        btnBg.setStroke(Math.max(1, dp(1)), 0x38FFFFFF);
        btnBg.setCornerRadius(dp(24));
        returnBtn.setBackground(btnBg);
        returnBtn.setOnClickListener(v -> {
            Control.setScreenBlankActive(false);
            dismiss();
            if (onReturn != null) onReturn.run();
        });
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(-2, -2);
        btnParams.topMargin = dp(28);
        center.addView(returnBtn, btnParams);

        root.addView(center, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        d.setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Window window = d.getWindow();
        if (window != null) {
            ProximityPocketMode.configureBlackoutWindow(d, window);
        }

        this.dialog = d;
        this.content = center;
        this.timeView = time;
        this.dateView = date;
        this.statsView = stats;
        this.statusView = status;
        this.showing = true;
        this.shiftStep = 0;
        this.lastShiftMinute = -1L;

        updateDisplayAndSchedule();
        d.show();
        if (window != null) {
            ProximityPocketMode.hideSystemBars(window);
        }
    }

    private void updateDisplayAndSchedule() {
        handler.removeCallbacks(refreshTick);
        if (!showing || closed) return;
        long nowMs = System.currentTimeMillis();
        Date now = new Date(nowMs);
        String timePattern = DateFormat.is24HourFormat(activity) ? "HH:mm" : "h:mm a";
        if (timeView != null) {
            timeView.setText(new SimpleDateFormat(timePattern, Locale.getDefault()).format(now));
        }
        if (dateView != null) {
            dateView.setText(new SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(now));
        }
        if (statsView != null) {
            statsView.setText(buildSessionStatsText(nowMs));
        }
        if (statusView != null) {
            String note = "Game & automation active";
            if (SpinCooldownController.isCoolingDown()) {
                String rem = SpinCooldownController.shortRemaining();
                if (!rem.isEmpty()) note = "Spin cooldown " + rem + " · running";
            } else if (Control.vgpEnabled()) {
                note = "Autopilot active · cooling screen";
            }
            statusView.setText(note);
        }
        long currentMinute = nowMs / 60_000L;
        if (content != null && currentMinute != lastShiftMinute) {
            lastShiftMinute = currentMinute;
            int[] offset = SHIFT_DP[shiftStep % SHIFT_DP.length];
            content.setTranslationX(dp(offset[0]));
            content.setTranslationY(dp(offset[1]));
            shiftStep = (shiftStep + 1) % SHIFT_DP.length;
        }
        handler.postDelayed(refreshTick, REFRESH_MS);
    }

    private String buildSessionStatsText(long nowMs) {
        String elapsed = formatElapsed(Math.max(0L, nowMs - sessionActivatedAtMs));
        if (pendingBaseline) {
            long latestAt = SessionStats.latestTime();
            double[] snap = SessionStats.snapshotLatest();
            if (snap != null && latestAt > 0L) {
                baselineAtMs = latestAt;
                baselineValues = snap;
                pendingBaseline = false;
            }
        }
        if (pendingBaseline || baselineValues == null) {
            return "Black-screen session · " + elapsed + "\nWaiting for next stats reading…";
        }
        SessionStatsHistory.Change change = SessionStats.since(baselineAtMs, baselineValues);
        if (change == null) {
            // History reset or account changed; anchor a fresh baseline.
            double[] snap = SessionStats.snapshotLatest();
            long latestAt = SessionStats.latestTime();
            if (snap != null && latestAt > 0L) {
                baselineAtMs = latestAt;
                baselineValues = snap;
                change = SessionStats.since(baselineAtMs, baselineValues);
            }
        }
        if (change == null) {
            return "Black-screen session · " + elapsed + "\n+0 XP · +0 dust\n0 caught · 0 PokéStops · 0.0 km";
        }
        long xp = Math.max(0L, Math.round(change.get(SessionStatsHistory.XP)));
        long dust = Math.max(0L, Math.round(change.get(SessionStatsHistory.DUST)));
        long caught = Math.max(0L, Math.round(change.get(SessionStatsHistory.CAUGHT)));
        long stops = Math.max(0L, Math.round(change.get(SessionStatsHistory.STOPS)));
        double km = Math.max(0.0, change.get(SessionStatsHistory.KM));
        return String.format(Locale.US,
                "Black-screen session · %s\n+%,d XP · +%,d dust\n%,d caught · %,d PokéStops · %.1f km",
                elapsed, xp, dust, caught, stops, km);
    }

    private static String formatElapsed(long elapsedMs) {
        long totalSec = elapsedMs / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m " + s + "s";
        return s + "s";
    }

    private void dismiss() {
        handler.removeCallbacks(refreshTick);
        showing = false;
        Dialog d = dialog;
        dialog = null;
        content = null;
        timeView = null;
        dateView = null;
        statsView = null;
        statusView = null;
        if (d != null && d.isShowing()) {
            try { d.dismiss(); }
            catch (RuntimeException ignored) {}
        }
    }

    private int dp(float x) {
        return Math.round(x * activity.getResources().getDisplayMetrics().density);
    }
}
