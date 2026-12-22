package dev.pgrazor;

import android.app.Activity;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;

/**
 * The status pill at the top of the map: a dot, walking or standing, the speed, the cooldown that is left and
 * how many tasks run. Tap opens the task list, drag moves it. The host calls {@link #refresh} on every tick;
 * the pill reads new values twice a second and draws only what changed.
 */
final class StatusPill extends LinearLayout {
    private static final long EVERY_MS = 500;
    private final Activity activity;
    private final View dot, line;
    private final TextView state, speed, cooldown, tasks;
    private long next;
    private int look = -1;

    StatusPill(Activity activity) {
        super(activity); this.activity = activity;
        setGravity(Gravity.CENTER_VERTICAL); setPadding(dp(12), 0, dp(12), 0); setMinimumHeight(dp(Theme.Rail.STATUS_DP));
        dot = new View(activity); addView(dot, new LayoutParams(dp(7), dp(7)));
        state = text(12, false); speed = text(11, true);
        line = new View(activity); LayoutParams lp = new LayoutParams(Math.max(1, dp(1)), dp(14)); lp.leftMargin = dp(9); addView(line, lp);
        cooldown = text(11, true); IconTile.before(cooldown, new IconTile(activity, "clock", Hue.SOCIAL, 13).bare(), 4);
        tasks = text(11, false);
    }

    void refresh(boolean show) {
        int seen = show ? VISIBLE : GONE;
        if (getVisibility() != seen) { setVisibility(seen); next = 0; }
        long now = SystemClock.elapsedRealtime();
        if (!show || now < next) return;
        next = now + EVERY_MS;
        boolean spoofing = Control.desiredEnabled();
        // A route or the joystick; the small idle steps count as standing.
        double metres = spoofing && !Control.engine.idleWalkingActive() ? Control.engine.metersPerSecond() : 0;
        int tenths = (int) Math.round(metres * 36);
        boolean walking = tenths > 0;
        // The cooldown timer has its own overlay; do not show the time twice.
        int minutes = spoofing && !Control.cooldownOverlay() ? (int) ((Cooldown.remaining() + 59_999) / 60_000) : 0;
        int running = 0;
        List<RunningTasks.Task> all = RunningTasks.all(activity);
        for (int i = 0; i < all.size(); i++) if (all.get(i).stop != null) running++;
        int now2 = ((((tenths * 31 + minutes) * 31 + running) * 31 + (spoofing ? 1 : 0)) * 2 + (walking ? 1 : 0)) * 2 + (Theme.dark() ? 1 : 0);
        if (now2 == look) return;
        look = now2;
        dot.setBackground(SettingsUi.rounded(activity, walking ? Theme.accent() : Theme.faint(), 4));
        state.setText(!spoofing ? "Real location" : walking ? "Walking" : "Standing still"); state.setTextColor(Theme.ink());
        put(speed, walking ? String.format(Locale.US, "%.1f km/h", tenths / 10f) : "", Theme.muted());
        put(cooldown, minutes == 0 ? "" : minutes < 60 ? minutes + "m" : minutes / 60 + "h " + minutes % 60 + "m", Theme.warn());
        put(tasks, running == 0 ? "" : running + " auto", Theme.accent());
        tasks.setBackground(SettingsUi.rounded(activity, Theme.accentSoft(), 8)); tasks.setPadding(dp(7), dp(2), dp(7), dp(2));
        line.setBackgroundColor(Theme.border()); line.setVisibility(minutes == 0 && running == 0 ? GONE : VISIBLE);
        setBackground(SettingsUi.shape(activity, Theme.surface(), Theme.Rail.STATUS_DP / 2, Theme.border()));
        setContentDescription(state.getText() + (walking ? ", " + speed.getText() : "") + (minutes == 0 ? "" : ", cooldown " + cooldown.getText())
            + (running == 0 ? "" : ", " + running + " running") + ". Tap for the task list. Drag to move.");
    }

    private static void put(TextView v, String value, int color) {
        v.setVisibility(value.isEmpty() ? GONE : VISIBLE); v.setTextColor(color);
        if (!TextUtils.equals(v.getText(), value)) v.setText(value);
    }
    private TextView text(float size, boolean mono) {
        TextView t = new TextView(activity); t.setTextSize(size); t.setTypeface(mono ? Theme.mono() : Theme.medium());
        t.setSingleLine(); t.setIncludeFontPadding(false); t.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams lp = new LayoutParams(-2, -2); lp.leftMargin = dp(7); addView(t, lp); return t;
    }
    private int dp(float x) { return Theme.dp(activity, x); }
}
