package dev.pgrazor;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Date;
import java.util.Locale;

/**
 * The Settings card shows this run and three rolling views. Only the first page can be reset.
 */
final class SessionStatsCard {
    private static final long[] WINDOWS = {0, SessionStatsHistory.HOUR_MS, SessionStatsHistory.DAY_MS, SessionStatsHistory.WEEK_MS};
    private static final String[] TITLES = {"This session", "Last hour", "Last 24 hours", "Last 7 days"};
    private static final String[] TABS = {"Session", "Hour", "Day", "Week"};
    private static final int PAGES = WINDOWS.length;
    private static final int[] TILES = {SessionStatsHistory.XP, SessionStatsHistory.DUST, SessionStatsHistory.CAUGHT,
        SessionStatsHistory.SEEN, SessionStatsHistory.STOPS, SessionStatsHistory.KM, SessionStatsHistory.HATCHED};
    private static final String[] LABELS = {"XP", "stardust gained", "caught", "seen", "PokéStops", "walked", "hatched"};
    // Kept while the game runs, so the card opens the way it was left.
    private static boolean expanded;
    private static int page;

    private final Activity activity;
    private final Context context;
    private final LinearLayout root, body;
    private final TextView title, summary;
    private final View chevron;
    private final FrameLayout pager;
    private final Page[] pages = new Page[PAGES];
    private final TextView[] tabs = new TextView[PAGES];
    private final Button reset;
    private long refreshedSecond = -1;
    private boolean animating;

    private final class Page {
        final LinearLayout view;
        final TextView heading, note;
        final TextView[] values = new TextView[TILES.length], labels = new TextView[TILES.length];
        Page(int index) {
            String name = TITLES[index];
            view = new LinearLayout(context); view.setOrientation(LinearLayout.VERTICAL);
            LinearLayout top = new LinearLayout(context); top.setGravity(Gravity.CENTER_VERTICAL);
            heading = text(name.toUpperCase(Locale.US), (int)Theme.TYPE_MICRO, Theme.accent()); heading.setTypeface(Theme.medium());
            if (NewFeatures.matches(name)) heading.setText(NewFeatures.withChip(heading.getText()));
            heading.setLetterSpacing(0.08f);
            top.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
            note = text("", (int)Theme.TYPE_MICRO, Theme.faint()); top.addView(note);
            if (index == 0) note.setTypeface(Theme.mono());
            view.addView(top);
            for (int row = 0; row < (TILES.length + 1) / 2; row++) {
                LinearLayout line = new LinearLayout(context);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.topMargin = dp(row == 0 ? 10 : 12);
                for (int col = 0; col < 2; col++) {
                    int i = row * 2 + col;
                    if (i >= TILES.length) {
                        line.addView(index == 0 ? reset : new View(context), new LinearLayout.LayoutParams(0, -2, 1f));
                        continue;
                    }
                    LinearLayout tile = new LinearLayout(context); tile.setOrientation(LinearLayout.VERTICAL);
                    values[i] = text("–", (int)Theme.TYPE_READOUT, Theme.ink()); values[i].setTypeface(Theme.medium()); values[i].setSingleLine(true);
                    labels[i] = text(LABELS[i], (int)Theme.TYPE_MICRO, Theme.muted()); labels[i].setMaxLines(2); labels[i].setLineSpacing(0, 1.15f);
                    tile.addView(values[i]); tile.addView(labels[i]);
                    line.addView(tile, new LinearLayout.LayoutParams(0, -2, 1f));
                }
                view.addView(line, lp);
            }
        }
    }

    SessionStatsCard(Activity activity, Context context) {
        this.activity = activity;
        this.context = context;
        root = new LinearLayout(context); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(SettingsUi.cardBackground(context)); root.setTag(SettingsUi.TAG_CARD, Boolean.TRUE);
        root.setClipChildren(true);

        LinearLayout header = new LinearLayout(context); header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(12), dp(12), dp(12));
        header.setBackground(SettingsUi.pressable(context)); header.setClickable(true); header.setMinimumHeight(dp(SettingsUi.rowMinHeight(context)));
        title = text("Session stats", (int)Theme.TYPE_BODY, Theme.ink()); title.setTypeface(Theme.medium());
        header.addView(title);
        // Two lines let the XP/dust summary stay readable at large font scales instead of truncating.
        summary = text("", (int)Theme.TYPE_MICRO, Theme.muted()); summary.setMaxLines(2); summary.setGravity(Gravity.END);
        summary.setLineSpacing(0, 1.15f);
        // On a phone at a large font scale the summary column is too narrow for a single word;
        // the expanded card still shows every number.
        android.content.res.Configuration config = context.getResources().getConfiguration();
        if (config.screenWidthDp < 600 && config.fontScale > 1.3f) summary.setVisibility(View.GONE);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, -2, 1f); sp.leftMargin = dp(10); sp.rightMargin = dp(8);
        header.addView(summary, sp);
        SettingsUi.Chevron down = new SettingsUi.Chevron(context); down.open = true; chevron = down;
        header.addView(chevron, new LinearLayout.LayoutParams(dp(20), dp(20)));
        header.setOnClickListener(v -> toggle());
        root.addView(header);

        body = new LinearLayout(context); body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), 0, dp(14), dp(12));
        reset = new Button(context);
        reset.setText("Reset session");
        reset.setTextSize(Theme.TYPE_META);
        reset.setAllCaps(false);
        reset.setOnClickListener(v -> confirmReset());
        pager = new FrameLayout(context); pager.setClipChildren(true);
        for (int i = 0; i < PAGES; i++) {
            pages[i] = new Page(i);
            pager.addView(pages[i].view, new FrameLayout.LayoutParams(-1, -2));
            pages[i].view.setVisibility(i == page ? View.VISIBLE : View.INVISIBLE);
        }
        body.addView(pager);
        LinearLayout tabRow = new LinearLayout(context);
        for (int i = 0; i < PAGES; i++) {
            final int target = i;
            TextView tab = tabs[i] = text(TABS[i], (int)Theme.TYPE_META, Theme.ink());
            tab.setContentDescription(TITLES[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setMinHeight(dp(44));
            tab.setFocusable(true);
            tab.setOnClickListener(v -> show(target));
            tabRow.addView(tab, new LinearLayout.LayoutParams(0, -2, i == 0 ? 1.3f : 1f));
        }
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, -2); row.topMargin = dp(8);
        body.addView(tabRow, row);
        GestureDetector swipe = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapUp(MotionEvent e) { show((page + 1) % PAGES); return true; }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (Math.abs(vx) < Math.abs(vy) || Math.abs(vx) < dp(300)) return false;
                show(vx < 0 ? Math.min(PAGES - 1, page + 1) : Math.max(0, page - 1));
                return true;
            }
        });
        pager.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) v.getParent().requestDisallowInterceptTouchEvent(true);
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) v.getParent().requestDisallowInterceptTouchEvent(false);
            return swipe.onTouchEvent(e);
        });
        root.addView(body);
        body.setVisibility(expanded ? View.VISIBLE : View.GONE);
        chevron.setRotation(expanded ? 180 : 0);
        applyTheme();
        refresh(true);
    }

    View view() { return root; }
    private int dp(float x) { return SettingsUi.dp(context, x); }
    private TextView text(String s, int size, int color) { return SettingsUi.text(context, s, size, color); }

    private void toggle() {
        if (animating) return;
        expanded = !expanded;
        chevron.animate().rotation(expanded ? 180 : 0).setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
        int width = root.getWidth() > 0 ? root.getWidth() : context.getResources().getDisplayMetrics().widthPixels;
        body.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int full = body.getMeasuredHeight();
        if (expanded) { refresh(true); body.setAlpha(0f); setHeight(0); body.setVisibility(View.VISIBLE); }
        ValueAnimator height = ValueAnimator.ofInt(expanded ? 0 : full, expanded ? full : 0);
        height.setDuration(260); height.setInterpolator(new DecelerateInterpolator(1.5f));
        height.addUpdateListener(a -> { setHeight((int) a.getAnimatedValue()); body.setAlpha(expanded ? a.getAnimatedFraction() : 1 - a.getAnimatedFraction()); });
        height.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                animating = false;
                setHeight(ViewGroup.LayoutParams.WRAP_CONTENT); body.setAlpha(1f);
                body.setVisibility(expanded ? View.VISIBLE : View.GONE);
            }
        });
        animating = true; height.start();
    }
    private void setHeight(int h) {
        ViewGroup.LayoutParams lp = body.getLayoutParams(); lp.height = h; body.setLayoutParams(lp);
    }
    // Slides the current card out and the other one in from the side it comes from.
    private void show(int target) {
        if (target == page || animating) return;
        View out = pages[page].view, in = pages[target].view;
        float shift = pager.getWidth() > 0 ? pager.getWidth() : dp(300);
        int dir = target > page ? 1 : -1;
        page = target; refresh(true); updateTabs();
        animating = true;
        in.setTranslationX(dir * shift); in.setAlpha(0f); in.setVisibility(View.VISIBLE);
        out.animate().translationX(-dir * shift * 0.35f).alpha(0f).setDuration(220).setInterpolator(new DecelerateInterpolator())
            .withEndAction(() -> { out.setVisibility(View.INVISIBLE); out.setTranslationX(0); out.setAlpha(1f); }).start();
        in.animate().translationX(0).alpha(1f).setDuration(280).setInterpolator(new DecelerateInterpolator(1.8f))
            .withEndAction(() -> animating = false).start();
    }
    private void updateTabs() {
        for (int i = 0; i < PAGES; i++) {
            tabs[i].setSelected(i == page);
            tabs[i].setTextColor(i == page ? Theme.accent() : Theme.muted());
            tabs[i].setBackground(i == page ? SettingsUi.accentPill(context) : SettingsUi.pressable(context));
        }
    }

    private void confirmReset() {
        if (animating || page != 0) return;
        AlertDialog dialog = Theme.builder(Theme.wrap(activity)).setTitle("Reset this session?")
                .setMessage("The timer and this session’s stats will start over. Your hourly, daily and weekly totals will stay the same.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset", (d, which) -> {
                    if (!root.isAttachedToWindow()) return;
                    SessionStats.resetSession();
                    refresh(true);
                }).create();
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> Theme.chrome(dialog));
        dialog.show();
    }

    /** Use the session clock so periodic refreshes never accumulate timer drift. */
    void refresh(boolean now) {
        long seconds = SessionStats.sessionSeconds();
        if (!now && seconds == refreshedSecond) return;
        refreshedSecond = seconds;
        String clock = String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        SessionStatsHistory.Change selected = page == 0 ? SessionStats.session() : SessionStats.change(WINDOWS[page]);
        String period = page == 0 && !expanded ? clock : TITLES[page].toLowerCase(Locale.US);
        summary.setText(selected == null ? "Collecting… · " + period :
                String.format(Locale.US, "+%,d XP · +%,d dust · %s", (long) selected.get(SessionStatsHistory.XP),
                        (long) selected.get(SessionStatsHistory.DUST), period));
        if (expanded || now) {
            fill(pages[page], selected, WINDOWS[page]);
            if (page == 0) pages[0].note.setText(clock);
        }
    }
    private void fill(Page p, SessionStatsHistory.Change c, long window) {
        if (c == null) {
            for (TextView v : p.values) v.setText("–");
            p.note.setText("Waiting for the game");
            return;
        }
        double xp = c.get(SessionStatsHistory.XP), caught = c.get(SessionStatsHistory.CAUGHT), seen = c.get(SessionStatsHistory.SEEN);
        p.values[0].setText(String.format(Locale.US, "+%,d", (long) xp));
        p.values[1].setText(String.format(Locale.US, "+%,d", (long) c.get(SessionStatsHistory.DUST)));
        p.values[2].setText(String.format(Locale.US, "%,d", (long) caught));
        p.values[3].setText(String.format(Locale.US, "%,d", (long) seen));
        p.labels[3].setText(seen >= 1 ? String.format(Locale.US, "seen · %d%% caught", Math.round(Math.min(1, caught / seen) * 100)) : "seen");
        p.values[4].setText(String.format(Locale.US, "%,d", (long) c.get(SessionStatsHistory.STOPS)));
        p.values[5].setText(String.format(Locale.US, "%.1f km", c.get(SessionStatsHistory.KM)));
        p.values[6].setText(String.format(Locale.US, "%,d", (long) c.get(SessionStatsHistory.HATCHED)));
        if (window == 0) return;
        // A history shorter than the window says since when it counts: the time today, else the day.
        if (c.coveredMs + 120_000 < window) {
            long since = c.updatedAt - c.coveredMs;
            p.note.setText("since " + (c.coveredMs < 20 * SessionStatsHistory.HOUR_MS
                ? DateFormat.getTimeFormat(context).format(new Date(since))
                : DateUtils.formatDateTime(context, since, DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_ABBREV_WEEKDAY)));
        } else if (window == SessionStatsHistory.DAY_MS && xp > 0) {
            p.note.setText(String.format(Locale.US, "%,d XP / h", Math.round(xp / 24)));
        } else if (window == SessionStatsHistory.WEEK_MS && xp > 0) {
            p.note.setText(String.format(Locale.US, "%,d XP / day", Math.round(xp / 7)));
        } else {
            p.note.setText("rolling");
        }
    }

    /** Re-applies the palette after the Settings tree was restyled for a theme switch. */
    void applyTheme() {
        root.setBackground(SettingsUi.cardBackground(context));
        Theme.selected(reset, false);
        title.setTextColor(Theme.ink()); summary.setTextColor(Theme.muted()); chevron.invalidate();
        for (Page p : pages) {
            p.heading.setTextColor(Theme.accent()); p.note.setTextColor(Theme.faint());
            for (TextView v : p.values) v.setTextColor(Theme.ink());
            for (TextView l : p.labels) l.setTextColor(Theme.muted());
            p.values[0].setTextColor(Theme.accent()); p.values[1].setTextColor(Theme.accent());
        }
        updateTabs();
    }
}
