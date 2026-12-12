package dev.pgrazor;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Date;
import java.util.Locale;

/** Compact, draggable live stats card shown with the visible in-game HUD. */
final class HudStatsOverlay extends LinearLayout {
    private static final String VISIBLE_KEY = "hud-stats.visible";
    private final Activity activity;
    private final SharedPreferences preferences;
    private final LocalTimeClock clock = new LocalTimeClock();
    private final TextView title, time;
    private final TextView[] values = new TextView[3];
    private final TextView[] labels = new TextView[3];
    private long clockAt, statsAt, statsVersion = -1;
    private boolean closed, enabled;

    HudStatsOverlay(Activity activity) {
        super(activity);
        this.activity = activity;
        preferences = AccountProfiles.preferences(activity.getApplicationContext(), "pgrazor-overlays");
        enabled = preferences.getBoolean(VISIBLE_KEY, true);
        setOrientation(VERTICAL);
        int pad = SettingsUi.dp(activity, 10);
        setPadding(pad, pad, pad, pad);
        setElevation(SettingsUi.dp(activity, 8));
        setContentDescription("Live session stats. Drag to move.");

        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        title = SettingsUi.text(activity, "SESSION", (int) SettingsUi.TYPE_MICRO, SettingsUi.accent());
        title.setTypeface(SettingsUi.medium());
        title.setLetterSpacing(0.08f);
        header.addView(title, new LayoutParams(0, -2, 1f));
        time = SettingsUi.text(activity, "", (int) SettingsUi.TYPE_META, SettingsUi.ink());
        time.setTypeface(Typeface.MONOSPACE);
        time.setGravity(Gravity.RIGHT);
        header.addView(time);
        addView(header);

        String[] labels = {"DUST", "STOPS", "CAUGHT"};
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams rowParams = new LayoutParams(-1, -2);
        rowParams.topMargin = SettingsUi.dp(activity, 6);
        addView(row, rowParams);
        for (int i = 0; i < values.length; i++) {
            LinearLayout tile = new LinearLayout(activity);
            tile.setOrientation(VERTICAL);
            tile.setGravity(Gravity.CENTER);
            values[i] = SettingsUi.text(activity, "–", (int) SettingsUi.TYPE_BODY, SettingsUi.ink());
            values[i].setTypeface(SettingsUi.medium());
            values[i].setSingleLine(true);
            this.labels[i] = SettingsUi.text(activity, labels[i], (int) SettingsUi.TYPE_MICRO, SettingsUi.muted());
            this.labels[i].setLetterSpacing(0.04f);
            tile.addView(values[i]);
            tile.addView(this.labels[i]);
            row.addView(tile, new LayoutParams(0, -2, 1f));
        }
        applyTheme();
    }

    void refresh(boolean allowed) {
        if (closed) return;
        int visibility = allowed && enabled ? View.VISIBLE : View.GONE;
        if (getVisibility() != visibility) setVisibility(visibility);
        if (!allowed || !enabled || !isShown() || getWindowVisibility() != View.VISIBLE) return;

        long elapsed = SystemClock.elapsedRealtime();
        if (elapsed - clockAt >= 1_000) {
            clockAt = elapsed;
            long now = System.currentTimeMillis();
            String local = clock.label(Control.engine.latitude, Control.engine.longitude, now,
                DateFormat.is24HourFormat(activity), Locale.getDefault());
            if ("--:--".equals(local)) local = DateFormat.getTimeFormat(activity).format(new Date(now));
            if (!local.contentEquals(time.getText())) time.setText(local);
        }

        boolean toggleEnabled() {
            enabled = !enabled;
            preferences.edit().putBoolean(VISIBLE_KEY, enabled).apply();
            if (!enabled) setVisibility(View.GONE);
            return enabled;
        }

        boolean isEnabled() { return enabled; }

        long version = SessionStats.version();
        if (elapsed - statsAt >= 5_000 || version != statsVersion) {
            statsAt = elapsed;
            statsVersion = version;
            SessionStatsHistory.Change change = SessionStats.change(SessionStatsHistory.HOUR_MS);
            if (change == null) {
                for (TextView value : values) value.setText("–");
            } else {
                values[0].setText(String.format(Locale.US, "+%,d", (long) change.get(SessionStatsHistory.DUST)));
                values[1].setText(String.format(Locale.US, "%,d", (long) change.get(SessionStatsHistory.STOPS)));
                values[2].setText(String.format(Locale.US, "%,d", (long) change.get(SessionStatsHistory.CAUGHT)));
            }
        }
    }

    void applyTheme() {
        setBackground(SettingsUi.shape(activity, SettingsUi.overlaySurface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        title.setTextColor(SettingsUi.accent());
        time.setTextColor(SettingsUi.ink());
        for (int i = 0; i < values.length; i++) {
            values[i].setTextColor(SettingsUi.ink());
            labels[i].setTextColor(SettingsUi.muted());
        }
    }

    void close() {
        closed = true;
        setVisibility(View.GONE);
    }
}
