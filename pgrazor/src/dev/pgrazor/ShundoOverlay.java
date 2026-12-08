package dev.pgrazor;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Shundo Sniper's on-map card: a header (status dot, title, Dark, Start/Stop, close), one line for what it
 * is doing now, and a row of counts. Dark (shown while it runs) blacks out the game behind PGRazor's
 * overlays to save battery; a tap on the black screen brings the game back. Pad owns its OverlayDrag,
 * visibility and lifecycle and calls {@link #refresh} on each heartbeat. It appears once the sniper has
 * been started; the close button stops the sniper and hides it.
 */
public final class ShundoOverlay extends LinearLayout {
    private static final String[] LABELS = {"Jumps", "Checked", "Shiny", "Caught", "Missed"};
    private static final int GREEN = Color.rgb(56, 181, 112), GOLD = Color.rgb(240, 190, 60);

    private final Activity activity;
    private final View dot;
    private final TextView title, step, dark, toggle, close;
    private final TextView[] numbers = new TextView[LABELS.length], labels = new TextView[LABELS.length];
    private Boolean lastRunning;  // null until first painted while shown
    private String lastStep = "";
    private final int[] lastCounts = {-1, -1, -1, -1, -1};

    public ShundoOverlay(Activity activity) {
        super(activity);
        this.activity = activity;
        setOrientation(VERTICAL);
        setPadding(dp(12), dp(8), dp(8), dp(10));
        setElevation(dp(6));

        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        dot = new View(activity);
        LayoutParams dotLayout = new LayoutParams(dp(8), dp(8));
        dotLayout.rightMargin = dp(7);
        top.addView(dot, dotLayout);
        title = new TextView(activity);
        title.setText("Shundo Sniper");
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        dark = iconButton("☾", 21);
        dark.setIncludeFontPadding(false);
        dark.setContentDescription("Dark screen to save battery. Tap the black screen to bring the game back.");
        dark.setOnClickListener(v -> ShundoSniper.setDark(true));
        top.addView(dark, square(dp(32), dp(4)));
        toggle = new TextView(activity);
        toggle.setTextSize(12);
        toggle.setTypeface(Typeface.DEFAULT_BOLD);
        toggle.setGravity(Gravity.CENTER);
        toggle.setPadding(dp(12), 0, dp(12), 0);
        toggle.setOnClickListener(v -> { ShundoSniper.toggle(activity); refresh(true); });
        LayoutParams toggleLayout = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(30));
        toggleLayout.leftMargin = dp(6);
        top.addView(toggle, toggleLayout);
        close = iconButton("×", 18);
        close.setContentDescription("Stop Shundo Sniper and hide this card");
        close.setOnClickListener(v -> { ShundoSniper.closeOverlay(activity); refresh(true); });
        top.addView(close, square(dp(30), dp(2)));
        addView(top);

        step = new TextView(activity);
        step.setTextSize(12);
        step.setSingleLine(true);
        step.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams stepLayout = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        stepLayout.topMargin = dp(4);
        stepLayout.rightMargin = dp(4);
        addView(step, stepLayout);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(HORIZONTAL);
        LayoutParams rowLayout = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        rowLayout.topMargin = dp(8);
        rowLayout.rightMargin = dp(4);
        for (int i = 0; i < LABELS.length; i++) {
            LinearLayout cell = new LinearLayout(activity);
            cell.setOrientation(VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            numbers[i] = new TextView(activity);
            numbers[i].setTextSize(15);
            numbers[i].setTypeface(Typeface.DEFAULT_BOLD);
            numbers[i].setSingleLine(true);
            cell.addView(numbers[i]);
            labels[i] = new TextView(activity);
            labels[i].setText(LABELS[i]);
            labels[i].setTextSize(10);
            labels[i].setSingleLine(true);
            cell.addView(labels[i]);
            row.addView(cell, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        }
        addView(row, rowLayout);
        refresh(true);
    }

    private int dp(float v) { return SettingsUi.dp(activity, v); }  // sizes only: SettingsUi.rounded takes dp itself

    private TextView iconButton(String glyph, float size) {
        TextView b = new TextView(activity);
        b.setText(glyph);
        b.setTextSize(size);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private static LayoutParams square(int size, int leftMargin) {
        LayoutParams l = new LayoutParams(size, size);
        l.leftMargin = leftMargin;
        return l;
    }

    /** Pad calls this on each heartbeat; hidden beneath the settings panel and the quick menu. */
    public void refresh(boolean visible) {
        setVisibility(visible && ShundoSniper.overlayShown() ? VISIBLE : GONE);
        if (getVisibility() != VISIBLE) return;
        boolean running = ShundoSniper.active();
        setBackground(SettingsUi.rounded(activity, MapTheme.surface(), 12));
        if (lastRunning == null || running != lastRunning) {
            lastRunning = running;
            dot.setBackground(SettingsUi.rounded(activity, running ? GREEN : 0xFF8A8F98, 4));
            toggle.setText(running ? "Stop" : "Start");
            toggle.setTextColor(running ? MapTheme.ink() : Color.WHITE);
            toggle.setBackground(SettingsUi.rounded(activity, running ? 0x22808080 : GREEN, 15));
            dark.setVisibility(running ? VISIBLE : GONE);
            dark.setBackground(SettingsUi.rounded(activity, 0x22808080, 16));
            setContentDescription("Shundo Sniper " + (running ? "running" : "stopped") + ". Drag to reposition.");
        }
        title.setTextColor(MapTheme.ink());
        step.setTextColor(MapTheme.muted());
        dark.setTextColor(MapTheme.ink());
        close.setTextColor(MapTheme.muted());
        String nowStep = ShundoSniper.overlayStep();
        if (!nowStep.equals(lastStep)) { lastStep = nowStep; step.setText(nowStep); }
        int[] counts = ShundoSniper.overlayCounts();
        for (int i = 0; i < numbers.length && i < counts.length; i++) {
            if (counts[i] != lastCounts[i]) { lastCounts[i] = counts[i]; numbers[i].setText(compact(counts[i])); }
            boolean hit = (i == 2 || i == 3) && counts[i] > 0;  // shiny and caught stand out once there are any
            numbers[i].setTextColor(hit ? GOLD : MapTheme.ink());
            labels[i].setTextColor(MapTheme.muted());
        }
    }

    /** 1773 stays 1773; 12,400 becomes 12.4k so five counts always fit. */
    static String compact(int n) {
        if (n < 10_000) return Integer.toString(n);
        if (n < 1_000_000) return String.format(java.util.Locale.US, "%.1fk", n / 1000.0).replace(".0k", "k");
        return String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M");
    }

    public void close() { toggle.setOnClickListener(null); dark.setOnClickListener(null); close.setOnClickListener(null); setVisibility(GONE); }
}
