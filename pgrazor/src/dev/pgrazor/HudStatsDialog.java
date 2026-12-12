package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Date;
import java.util.Locale;

/** Quick-menu HUD page for the local clock and recent account activity. */
final class HudStatsDialog {
    private HudStatsDialog() {}

    static AlertDialog show(Activity activity) {
        Context ui = MapTheme.wrap(activity);
        LinearLayout content = new LinearLayout(ui);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = SettingsUi.dp(ui, SettingsUi.gutter(ui));
        content.setPadding(pad, pad, pad, pad);

        TextView clock = SettingsUi.text(ui, "", (int) SettingsUi.TYPE_TITLE, SettingsUi.ink());
        clock.setTypeface(SettingsUi.medium());
        clock.setGravity(Gravity.CENTER);
        TextView clockNote = SettingsUi.caption(ui, "");
        clockNote.setGravity(Gravity.CENTER);
        LinearLayout clockCard = card(ui);
        TextView clockTitle = SettingsUi.sectionLabel(ui, "Local time");
        clockCard.addView(clockTitle);
        LinearLayout.LayoutParams clockParams = new LinearLayout.LayoutParams(-1, -2);
        clockParams.topMargin = SettingsUi.dp(ui, 8);
        clockCard.addView(clock, clockParams);
        clockCard.addView(clockNote);
        content.addView(clockCard);

        TextView[][] values = new TextView[2][3];
        String[] metricNames = {"Stardust gained", "PokéStops spun", "Pokémon caught"};
        addPeriod(ui, content, "Last hour", metricNames, values[0]);
        addPeriod(ui, content, "Last 24 hours", metricNames, values[1]);

        ScrollView scroll = new ScrollView(ui);
        scroll.setFillViewport(true);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("HUD").setView(scroll)
            .setNegativeButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        long[] lastStatsRefresh = {0};
        Runnable refresh = new Runnable() {
            public void run() {
                if (!dialog.isShowing()) return;
                long now = System.currentTimeMillis();
                boolean twentyFour = DateFormat.is24HourFormat(activity);
                String locationTime = LocalTimeClock.dateTime(Control.engine.latitude, Control.engine.longitude, now, twentyFour);
                if (locationTime == null) {
                    clock.setText(DateFormat.getTimeFormat(activity).format(new Date(now)));
                    clockNote.setText("Device local time");
                } else {
                    clock.setText(locationTime);
                    clockNote.setText("At your current in-game location");
                }
                if (now - lastStatsRefresh[0] >= 5_000) {
                    fill(values[0], SessionStats.change(SessionStatsHistory.HOUR_MS));
                    fill(values[1], SessionStats.change(SessionStatsHistory.DAY_MS));
                    lastStatsRefresh[0] = now;
                }
                handler.postDelayed(this, 1_000);
            }
        };
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d -> {
            MapTheme.fullScreen(dialog);
            SettingsUi.styleTree(ui, content);
            MapTheme.style(content);
            MapTheme.styleButtons(dialog);
            refresh.run();
        });
        dialog.show();
        return dialog;
    }

    private static LinearLayout card(Context context) {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(SettingsUi.dp(context, 14), SettingsUi.dp(context, 12),
            SettingsUi.dp(context, 14), SettingsUi.dp(context, 12));
        view.setBackground(SettingsUi.cardBackground(context));
        view.setTag(SettingsUi.TAG_CARD, Boolean.TRUE);
        return view;
    }

    private static void addPeriod(Context context, LinearLayout parent, String title,
                                  String[] names, TextView[] values) {
        LinearLayout section = card(context);
        LinearLayout.LayoutParams sectionParams = new LinearLayout.LayoutParams(-1, -2);
        sectionParams.topMargin = SettingsUi.dp(context, 12);
        parent.addView(section, sectionParams);
        section.addView(SettingsUi.sectionLabel(context, title));
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.topMargin = SettingsUi.dp(context, 12);
        section.addView(row, rowParams);
        for (int i = 0; i < names.length; i++) {
            LinearLayout tile = new LinearLayout(context);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setPadding(SettingsUi.dp(context, 6), 0, SettingsUi.dp(context, 6), 0);
            values[i] = SettingsUi.text(context, "–", (int) SettingsUi.TYPE_READOUT, SettingsUi.accent());
            values[i].setTypeface(SettingsUi.medium());
            values[i].setSingleLine(true);
            TextView label = SettingsUi.caption(context, names[i]);
            label.setMaxLines(2);
            tile.addView(values[i]);
            tile.addView(label);
            row.addView(tile, new LinearLayout.LayoutParams(0, -2, 1f));
        }
    }

    private static void fill(TextView[] values, SessionStatsHistory.Change change) {
        if (change == null) {
            for (TextView value : values) value.setText("–");
            return;
        }
        values[0].setText(String.format(Locale.US, "+%,d", (long) change.get(SessionStatsHistory.DUST)));
        values[1].setText(String.format(Locale.US, "%,d", (long) change.get(SessionStatsHistory.STOPS)));
        values[2].setText(String.format(Locale.US, "%,d", (long) change.get(SessionStatsHistory.CAUGHT)));
    }
}
