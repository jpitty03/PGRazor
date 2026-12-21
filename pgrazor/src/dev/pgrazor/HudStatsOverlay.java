package dev.pgrazor;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Compact, draggable live stats card shown with the visible in-game HUD. */
final class HudStatsOverlay extends LinearLayout {
    private static final String VISIBLE_KEY = "hud-stats.visible";
    private static final int[] COUNTERS = {
        SessionStatsHistory.XP, SessionStatsHistory.DUST, SessionStatsHistory.CAUGHT,
        SessionStatsHistory.SEEN, SessionStatsHistory.STOPS, SessionStatsHistory.KM,
        SessionStatsHistory.HATCHED
    };
    private static final String[] LABELS = {
        "XP", "stardust gained", "caught", "seen", "PokéStops", "walked", "hatched"
    };

    private final Activity activity;
    private final SharedPreferences preferences;
    private final TextView sessionLabel, sessionTime, expandedArrow, detailStatus, sectionTitle;
    private final LinearLayout details, statsGrid;
    private final Runnable onSizeChanged;
    private final long sessionStartedAt = SystemClock.elapsedRealtime();
    private final List<TextView> metricValues = new ArrayList<>();
    private final List<TextView> metricLabels = new ArrayList<>();
    private long clockAt, statsAt, statsVersion = -1;
    private int appliedMetricMask = -1;
    private boolean closed, enabled, expanded;

    HudStatsOverlay(Activity activity, Runnable onSizeChanged) {
        super(activity);
        this.activity = activity;
        this.onSizeChanged = onSizeChanged;
        preferences = AccountProfiles.preferences(activity.getApplicationContext(), "pgrazor-overlays");
        enabled = preferences.getBoolean(VISIBLE_KEY, true);
        expanded = Control.hudStatsExpanded();
        setOrientation(VERTICAL);
        int pad = SettingsUi.dp(activity, 10);
        setPadding(pad, pad, pad, pad);
        setElevation(SettingsUi.dp(activity, 8));
        setContentDescription("Live session stats. Drag to move.");

        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        sessionLabel = SettingsUi.text(activity, "SESSION", (int) Theme.TYPE_MICRO, Theme.accent());
        sessionLabel.setTypeface(Theme.medium());
        sessionLabel.setLetterSpacing(0.08f);
        header.addView(sessionLabel, new LayoutParams(0, -2, 1f));
        sessionTime = SettingsUi.text(activity, "0:00:00", (int) Theme.TYPE_META, Theme.ink());
        sessionTime.setTypeface(Typeface.MONOSPACE);
        sessionTime.setGravity(Gravity.RIGHT);
        header.addView(sessionTime);
        expandedArrow = SettingsUi.text(activity, expanded ? "⌃" : "⌄",
            (int) Theme.TYPE_BODY, Theme.accent());
        expandedArrow.setGravity(Gravity.CENTER);
        expandedArrow.setContentDescription(expanded ? "Collapse HUD stats" : "Expand HUD stats");
        expandedArrow.setPadding(SettingsUi.dp(activity, 8), 0, 0, 0);
        header.addView(expandedArrow);
        header.setClickable(true);
        header.setFocusable(true);
        header.setOnClickListener(v -> toggleExpanded());
        addView(header);

        details = new LinearLayout(activity);
        details.setOrientation(VERTICAL);
        LayoutParams detailsParams = new LayoutParams(-1, -2);
        detailsParams.topMargin = SettingsUi.dp(activity, 8);
        addView(details, detailsParams);

        LinearLayout section = new LinearLayout(activity);
        section.setGravity(Gravity.CENTER_VERTICAL);
        sectionTitle = SettingsUi.text(activity, "LAST HOUR",
            (int) Theme.TYPE_META, Theme.accent());
        sectionTitle.setTypeface(Theme.medium());
        sectionTitle.setLetterSpacing(0.06f);
        section.addView(sectionTitle, new LayoutParams(0, -2, 1f));
        detailStatus = SettingsUi.text(activity, "Waiting for the game",
            (int) Theme.TYPE_META, Theme.muted());
        detailStatus.setGravity(Gravity.RIGHT);
        section.addView(detailStatus);
        details.addView(section);

        statsGrid = new LinearLayout(activity);
        statsGrid.setOrientation(VERTICAL);
        LayoutParams gridParams = new LayoutParams(-1, -2);
        gridParams.topMargin = SettingsUi.dp(activity, 4);
        details.addView(statsGrid, gridParams);
        rebuildStatsGrid(Control.hudStatsVisibleMask());
        details.setVisibility(expanded ? View.VISIBLE : View.GONE);
        applyTheme();
    }

    private void toggleExpanded() {
        expanded = !expanded;
        Control.setHudStatsExpanded(expanded);
        details.setVisibility(expanded ? View.VISIBLE : View.GONE);
        expandedArrow.setText(expanded ? "⌃" : "⌄");
        expandedArrow.setContentDescription(expanded ? "Collapse HUD stats" : "Expand HUD stats");
        setContentDescription(expanded
            ? "Live session stats, expanded. Tap to collapse. Drag to move."
            : "Live session stats, collapsed. Tap to expand. Drag to move.");
        if (onSizeChanged != null) post(onSizeChanged);
    }

    private void rebuildStatsGrid(int mask) {
        statsGrid.removeAllViews();
        metricValues.clear();
        metricLabels.clear();
        appliedMetricMask = mask;
        LinearLayout row = null;
        int visible = 0;
        for (int i = 0; i < LABELS.length; i++) {
            if ((mask & (1 << i)) == 0) continue;
            if ((visible & 1) == 0) {
                row = new LinearLayout(activity);
                row.setGravity(Gravity.TOP);
                LayoutParams rowParams = new LayoutParams(-1, -2);
                if (visible > 0) rowParams.topMargin = SettingsUi.dp(activity, 6);
                statsGrid.addView(row, rowParams);
            }
            LinearLayout tile = new LinearLayout(activity);
            tile.setOrientation(VERTICAL);
            tile.setGravity(Gravity.CENTER_VERTICAL);
            tile.setPadding(SettingsUi.dp(activity, 3), SettingsUi.dp(activity, 2),
                SettingsUi.dp(activity, 3), SettingsUi.dp(activity, 2));
            TextView value = SettingsUi.text(activity, "–",
                (int) Theme.TYPE_BODY, Theme.ink());
            value.setTypeface(Typeface.MONOSPACE);
            value.setSingleLine(true);
            TextView label = SettingsUi.text(activity, LABELS[i],
                (int) Theme.TYPE_META, Theme.muted());
            label.setMaxLines(1);
            tile.addView(value);
            tile.addView(label);
            row.addView(tile, new LayoutParams(0, -2, 1f));
            metricValues.add(value);
            metricLabels.add(label);
            visible++;
        }
        if (visible == 0) {
            TextView empty = SettingsUi.text(activity, "Choose stats in HUD options.",
                (int) Theme.TYPE_META, Theme.muted());
            statsGrid.addView(empty);
        } else if ((visible & 1) != 0 && row != null) {
            row.addView(new View(activity), new LayoutParams(0, 1, 1f));
        }
        if (onSizeChanged != null) post(onSizeChanged);
    }

    void refresh(boolean allowed) {
        if (closed) return;
        int visibility = allowed && enabled ? View.VISIBLE : View.GONE;
        if (getVisibility() != visibility) setVisibility(visibility);
        if (!allowed || !enabled || !isShown() || getWindowVisibility() != View.VISIBLE) return;

        long elapsed = SystemClock.elapsedRealtime();
        if (elapsed - clockAt >= 1_000) {
            clockAt = elapsed;
            String duration = formatDuration(elapsed - sessionStartedAt);
            if (!duration.contentEquals(sessionTime.getText())) sessionTime.setText(duration);
        }

        int mask = Control.hudStatsVisibleMask();
        if (mask != appliedMetricMask) rebuildStatsGrid(mask);
        long version = SessionStats.version();
        if (elapsed - statsAt >= 5_000 || version != statsVersion) {
            statsAt = elapsed;
            statsVersion = version;
            SessionStatsHistory.Change change = SessionStats.change(SessionStatsHistory.HOUR_MS);
            detailStatus.setText(change == null ? "Waiting for the game" : "");
            int valueIndex = 0;
            for (int i = 0; i < COUNTERS.length; i++) {
                if ((mask & (1 << i)) == 0) continue;
                metricValues.get(valueIndex++).setText(change == null ? "–" : formatMetric(i, change.get(COUNTERS[i])));
            }
        }
    }

    private static String formatDuration(long elapsedMs) {
        long seconds = Math.max(0, elapsedMs / 1_000);
        return String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60);
    }

    private static String formatMetric(int index, double value) {
        long count = Math.max(0, Math.round(value));
        if (index == 5) return String.format(Locale.US, "%.2f km", Math.max(0, value));
        String number = String.format(Locale.US, "%,d", count);
        return index == 0 || index == 1 ? "+" + number : number;
    }

    boolean toggleEnabled() {
        enabled = !enabled;
        preferences.edit().putBoolean(VISIBLE_KEY, enabled).apply();
        if (!enabled) setVisibility(View.GONE);
        return enabled;
    }

    boolean statsEnabled() { return enabled; }

    void applyTheme() {
        setBackground(SettingsUi.shape(activity, Theme.surface(), Theme.RADIUS_CARD, Theme.border()));
        sessionLabel.setTextColor(Theme.accent());
        sessionTime.setTextColor(Theme.ink());
        expandedArrow.setTextColor(Theme.accent());
        sectionTitle.setTextColor(Theme.accent());
        detailStatus.setTextColor(Theme.muted());
        for (TextView value : metricValues) value.setTextColor(Theme.ink());
        for (TextView label : metricLabels) label.setTextColor(Theme.muted());
    }

    void close() {
        closed = true;
        setVisibility(View.GONE);
    }
}
