package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * One running task: icon, name, count, progress bar, what it does now, and Stop. On the map it is the
 * live card (the host drags it and opens the task list on tap); in the dock it is a row under "Running".
 */
final class LiveCard extends LinearLayout {
    private final Activity activity;
    private final FrameLayout badge;
    private final TextView name, count, status, stop;
    private final Bar bar;
    private RunningTasks.Task shown;
    private int more;

    LiveCard(Activity activity) {
        super(activity);
        this.activity = activity;
        setOrientation(HORIZONTAL); setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(10), dp(9), dp(9), dp(9));
        badge = new FrameLayout(activity);
        addView(badge, new LayoutParams(dp(36), dp(36)));
        LinearLayout words = new LinearLayout(activity); words.setOrientation(VERTICAL); words.setPadding(dp(10), 0, dp(8), 0);
        LinearLayout top = new LinearLayout(activity); top.setGravity(Gravity.CENTER_VERTICAL);
        name = text(13); name.setTypeface(Theme.medium()); name.setSingleLine(true); name.setEllipsize(TextUtils.TruncateAt.END);
        count = text(11); count.setTypeface(Theme.mono()); count.setSingleLine(true); count.setPadding(dp(6), 0, 0, 0);
        top.addView(name, new LayoutParams(0, -2, 1f)); top.addView(count);
        words.addView(top);
        bar = new Bar(activity);
        LayoutParams bl = new LayoutParams(-1, dp(4)); bl.topMargin = dp(5); bl.bottomMargin = dp(1);
        words.addView(bar, bl);
        status = text(11); status.setMaxLines(2); status.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams sl = new LayoutParams(-1, -2); sl.topMargin = dp(3);
        words.addView(status, sl);
        addView(words, new LayoutParams(0, -2, 1f));
        stop = text(12); stop.setText("Stop"); stop.setTypeface(Theme.medium()); stop.setGravity(Gravity.CENTER);
        stop.setPadding(dp(11), 0, dp(11), 0); stop.setMinWidth(dp(48)); stop.setClickable(true); stop.setFocusable(true);
        stop.setOnClickListener(v -> { RunningTasks.Task t = shown; if (t != null && t.stop != null) t.stop.run(); });
        addView(stop, new LayoutParams(-2, dp(40)));
        applyTheme();
    }

    /** Shows a task; {@code others} tasks run besides it. Only a change redraws. */
    void show(RunningTasks.Task task, int others) {
        if (task.same(shown) && others == more) return;
        if (shown == null || !shown.icon.equals(task.icon) || shown.hue != task.hue) badge.setBackground(new IconTile(activity, task.icon, task.hue, 36).solid());
        shown = task; more = others;
        TaskProgress p = TaskProgress.of(task.status);
        set(name, others > 0 ? task.name + "  +" + others : task.name);
        set(count, p.count);
        set(status, p.text);
        status.setVisibility(p.text.isEmpty() ? GONE : VISIBLE);
        bar.set(p.fraction, task.hue); bar.setVisibility(p.fraction < 0 ? GONE : VISIBLE);
        stop.setVisibility(task.stop == null ? GONE : VISIBLE);
        stop.setContentDescription("Stop " + task.name);
        setContentDescription(task.name + (p.count.isEmpty() ? "" : ", " + p.count) + ". " + p.text + (others > 0 ? ". " + others + " more running" : ""));
    }

    void applyTheme() {
        setBackground(SettingsUi.shape(activity, Theme.surface(), Theme.RADIUS_CARD, Theme.border()));
        name.setTextColor(Theme.ink()); count.setTextColor(Theme.ink()); status.setTextColor(Theme.muted());
        stop.setTextColor(Theme.danger());
        stop.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Theme.rippleColor()),
            SettingsUi.shape(activity, (Theme.danger() & 0x00ffffff) | 0x24000000, Theme.RADIUS_CONTROL, 0), null));
        badge.invalidate(); bar.invalidate();
    }

    private static void set(TextView v, String text) { if (!TextUtils.equals(v.getText(), text)) v.setText(text); }
    private TextView text(float size) { TextView t = new TextView(activity); t.setTextSize(size); return t; }
    private int dp(float x) { return Theme.dp(activity, x); }

    private static final class Bar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float fraction; private Hue hue = Hue.AUTO;
        Bar(Context c) { super(c); }
        void set(float fraction, Hue hue) { if (fraction != this.fraction || hue != this.hue) { this.fraction = fraction; this.hue = hue; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float r = getHeight() / 2f;
            rect.set(0, 0, getWidth(), getHeight()); paint.setColor(Theme.border()); c.drawRoundRect(rect, r, r, paint);
            if (fraction <= 0) return;
            rect.right = Math.max(getHeight(), getWidth() * Math.min(1, fraction)); paint.setColor(Theme.hue(hue)); c.drawRoundRect(rect, r, r, paint);
        }
    }
}
