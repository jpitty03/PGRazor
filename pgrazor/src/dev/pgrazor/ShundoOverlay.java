package dev.pgrazor;

import android.app.Activity;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Shiny Sniper's on-map card: a header (icon, title, Dark, Start/Stop, close), one line for what it
 * is doing now, and a row of counts. Dark (shown while it runs) blacks out the game behind PGRazor's
 * overlays to save battery; a tap on the black screen brings the game back. Pad owns its OverlayDrag,
 * visibility and lifecycle and calls {@link #refresh} on each heartbeat. It appears once the sniper has
 * been started; the close button stops the sniper and hides it.
 */
public final class ShundoOverlay extends LinearLayout {
    private static final String[] LABELS = {"Visits", "Checked", "Shiny", "Caught", "Missed"};
    private static final String[] ICONS = {"pin", "radar", "sparkle", "ball", "close"};
    private static final Hue[] HUES = {Hue.MOVE, Hue.EXPLORE, Hue.CATCH, Hue.KEEP, Hue.BATTLE};

    private final Activity activity;
    private final View badge, dark, close;
    private final TextView title, step, toggle;
    private final TextView[] numbers = new TextView[LABELS.length], labels = new TextView[LABELS.length];
    private int lastLook = -1;  // running and theme, as last painted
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
        badge = new View(activity);
        LayoutParams badgeLayout = new LayoutParams(dp(28), dp(28));
        badgeLayout.rightMargin = dp(8);
        top.addView(badge, badgeLayout);
        title = new TextView(activity);
        title.setText("Shiny Sniper");
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        dark = iconButton("moon", Hue.CATCH);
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
        close = iconButton("close", Hue.APP);
        close.setContentDescription("Stop Shiny Sniper and hide this card");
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
            IconTile.before(labels[i], new IconTile(activity, ICONS[i], HUES[i], 11).bare(), 3);
            labels[i].setGravity(Gravity.CENTER_VERTICAL);
            cell.addView(labels[i]);
            row.addView(cell, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        }
        addView(row, rowLayout);
        refresh(true);
    }

    private int dp(float v) { return SettingsUi.dp(activity, v); }  // sizes only: SettingsUi.rounded takes dp itself

    private View iconButton(String icon, Hue hue) {
        View b = new View(activity);
        b.setBackground(new IconTile(activity, icon, hue, 30).round());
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
        setBackground(SettingsUi.rounded(activity, Theme.surface(), 12));
        int look = (running ? 1 : 0) + (Theme.dark() ? 2 : 0);
        if (look != lastLook) {
            lastLook = look;
            IconTile star = new IconTile(activity, "sparkle", Hue.CATCH, 28).round();
            badge.setBackground(running ? star.solid() : star);
            toggle.setText(running ? "Stop" : "Start");
            toggle.setTextColor(running ? Theme.danger() : Theme.accentInk());
            toggle.setBackground(SettingsUi.rounded(activity, running ? (Theme.danger() & 0x00ffffff) | 0x26000000 : Theme.accentFill(), 15));
            dark.setVisibility(running ? VISIBLE : GONE);
            dark.invalidate(); close.invalidate();
            for (TextView l : labels) l.invalidate();
            setContentDescription("Shiny Sniper " + (running ? "running" : "stopped") + ". Drag to reposition.");
        }
        title.setTextColor(Theme.ink());
        step.setTextColor(Theme.muted());
        String nowStep = ShundoSniper.overlayStep();
        if (!nowStep.equals(lastStep)) { lastStep = nowStep; step.setText(nowStep); }
        int[] counts = ShundoSniper.overlayCounts();
        for (int i = 0; i < numbers.length && i < counts.length; i++) {
            if (counts[i] != lastCounts[i]) { lastCounts[i] = counts[i]; numbers[i].setText(compact(counts[i])); }
            boolean hit = (i == 2 || i == 3) && counts[i] > 0;  // shiny and caught stand out once there are any
            numbers[i].setTextColor(hit ? Theme.hue(Hue.CATCH) : Theme.ink());
            labels[i].setTextColor(Theme.muted());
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
