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
import android.view.View;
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
    private TextView sessionVal, xpVal, dustVal, caughtVal, stopsVal, kmVal;
    private TextView statusView;
    private boolean closed;
    private boolean showing;
    private int shiftStep;
    private long lastShiftMinute = -1L;

    private long sessionActivatedAtMs;
    private long baselineAtMs;
    private double[] baselineValues;
    private double baselineDustBalance = -1.0;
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
        baselineDustBalance = SessionStats.latestBalance();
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
        time.setTextColor(0xFFEAEAEA);
        time.setTextSize(60);
        time.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        time.setFontFeatureSettings("tnum");
        time.setGravity(Gravity.CENTER);
        center.addView(time);

        TextView date = new TextView(activity);
        date.setTextColor(0xFF8C8C8C);
        date.setTextSize(15);
        date.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dateParams = new LinearLayout.LayoutParams(-2, -2);
        dateParams.topMargin = dp(2);
        center.addView(date, dateParams);

        LinearLayout statsBox = new LinearLayout(activity);
        statsBox.setOrientation(LinearLayout.VERTICAL);
        statsBox.setPadding(dp(18), dp(14), dp(18), dp(14));
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.BLACK);
        cardBg.setStroke(Math.max(1, dp(1)), 0x1EFFFFFF);
        cardBg.setCornerRadius(dp(16));
        statsBox.setBackground(cardBg);
        LinearLayout.LayoutParams boxParams = new LinearLayout.LayoutParams(dp(264), -2);
        boxParams.topMargin = dp(22);
        center.addView(statsBox, boxParams);

        TextView sVal = statRow(statsBox, "Current session", 0xFFEAEAEA, true, 0);
        View divider = new View(activity);
        divider.setBackgroundColor(0x16FFFFFF);
        LinearLayout.LayoutParams divParams = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        divParams.topMargin = dp(8);
        divParams.bottomMargin = dp(8);
        statsBox.addView(divider, divParams);
        TextView xVal = statRow(statsBox, "XP gained", 0xFF5ED6AE, false, 0);
        TextView dVal = statRow(statsBox, "Stardust gained", 0xFF5ED6AE, false, dp(6));
        TextView cVal = statRow(statsBox, "Pokémon caught", 0xFFE0E0E0, false, dp(6));
        TextView pVal = statRow(statsBox, "PokéStops visited", 0xFFE0E0E0, false, dp(6));
        TextView kVal = statRow(statsBox, "Distance walked", 0xFFE0E0E0, false, dp(6));

        TextView status = new TextView(activity);
        status.setTextColor(0xFF5A5A5A);
        status.setTextSize(12);
        status.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2);
        statusParams.topMargin = dp(14);
        center.addView(status, statusParams);

        Button returnBtn = new Button(activity);
        returnBtn.setText("Return to game");
        returnBtn.setAllCaps(false);
        returnBtn.setTextSize(14);
        returnBtn.setTypeface(Typeface.DEFAULT_BOLD);
        returnBtn.setTextColor(0xFFE6E6E6);
        returnBtn.setMinHeight(dp(46));
        returnBtn.setPadding(dp(30), dp(10), dp(30), dp(10));
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(0x0EFFFFFF);
        btnBg.setStroke(Math.max(1, dp(1)), 0x2EFFFFFF);
        btnBg.setCornerRadius(dp(23));
        returnBtn.setBackground(btnBg);
        returnBtn.setOnClickListener(v -> {
            Control.setScreenBlankActive(false);
            dismiss();
            if (onReturn != null) onReturn.run();
        });
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(-2, -2);
        btnParams.topMargin = dp(22);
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
        this.sessionVal = sVal;
        this.xpVal = xVal;
        this.dustVal = dVal;
        this.caughtVal = cVal;
        this.stopsVal = pVal;
        this.kmVal = kVal;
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

    private TextView statRow(LinearLayout parent, String label, int valueColor, boolean boldLabel, int topMarginDp) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.topMargin = topMarginDp;
        TextView name = new TextView(activity);
        name.setText(label);
        name.setTextSize(13);
        name.setTextColor(boldLabel ? 0xFFA8A8A8 : 0xFF7A7A7A);
        if (boldLabel) name.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView value = new TextView(activity);
        value.setTextSize(13);
        value.setTextColor(valueColor);
        value.setTypeface(Typeface.DEFAULT_BOLD);
        value.setFontFeatureSettings("tnum");
        value.setGravity(Gravity.END);
        row.addView(value, new LinearLayout.LayoutParams(-2, -2));
        parent.addView(row, rowParams);
        return value;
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
        updateSessionStatsRows(nowMs);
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

    private void updateSessionStatsRows(long nowMs) {
        if (sessionVal == null) return;
        String elapsed = formatElapsed(Math.max(0L, nowMs - sessionActivatedAtMs));
        sessionVal.setText(elapsed);
        if (pendingBaseline) {
            long latestAt = SessionStats.latestTime();
            double[] snap = SessionStats.snapshotLatest();
            if (snap != null && latestAt > 0L) {
                baselineAtMs = latestAt;
                baselineValues = snap;
                baselineDustBalance = SessionStats.latestBalance();
                pendingBaseline = false;
            }
        }
        double currentDustBalance = SessionStats.latestBalance();
        if (baselineDustBalance < 0.0 && currentDustBalance >= 0.0) {
            baselineDustBalance = currentDustBalance;
        }
        if (pendingBaseline || baselineValues == null) {
            setStatValues("—", "—", "—", "—", "—");
            return;
        }
        SessionStatsHistory.Change change = SessionStats.since(baselineAtMs, baselineValues);
        if (change == null) {
            double[] snap = SessionStats.snapshotLatest();
            long latestAt = SessionStats.latestTime();
            if (snap != null && latestAt > 0L) {
                baselineAtMs = latestAt;
                baselineValues = snap;
                baselineDustBalance = currentDustBalance;
                change = SessionStats.since(baselineAtMs, baselineValues);
            }
        }
        if (change == null) {
            setStatValues("+0", "+0", "0", "0", "0.0 km");
            return;
        }
        long xp = Math.max(0L, Math.round(change.get(SessionStatsHistory.XP)));
        long dustEarned = Math.max(0L, Math.round(change.get(SessionStatsHistory.DUST)));
        long netDust = (baselineDustBalance >= 0.0 && currentDustBalance >= 0.0)
                ? Math.max(0L, Math.round(currentDustBalance - baselineDustBalance))
                : 0L;
        long dust = Math.max(dustEarned, netDust);
        long caught = Math.max(0L, Math.round(change.get(SessionStatsHistory.CAUGHT)));
        long stops = Math.max(0L, Math.round(change.get(SessionStatsHistory.STOPS)));
        double km = Math.max(0.0, change.get(SessionStatsHistory.KM));
        setStatValues(
                String.format(Locale.US, "+%,d", xp),
                String.format(Locale.US, "+%,d", dust),
                String.format(Locale.US, "%,d", caught),
                String.format(Locale.US, "%,d", stops),
                String.format(Locale.US, "%.1f km", km));
    }

    private void setStatValues(String xp, String dust, String caught, String stops, String km) {
        if (xpVal != null) xpVal.setText(xp);
        if (dustVal != null) dustVal.setText(dust);
        if (caughtVal != null) caughtVal.setText(caught);
        if (stopsVal != null) stopsVal.setText(stops);
        if (kmVal != null) kmVal.setText(km);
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
        sessionVal = null;
        xpVal = null;
        dustVal = null;
        caughtVal = null;
        stopsVal = null;
        kmVal = null;
        baselineValues = null;
        baselineDustBalance = -1.0;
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
