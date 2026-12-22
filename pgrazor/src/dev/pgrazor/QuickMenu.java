package dev.pgrazor;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The dock: a sheet that slides up when the R launcher is held. From top to bottom it shows where you
 * are and how you move, what runs now (with Stop), quick switches, shortcuts and the last hour's
 * numbers. State is read from {@link Control} and {@link RunningTasks}; map, walk and location actions
 * go to the host through {@link Listener}, so map handling is never duplicated here.
 */
public final class QuickMenu {
    public interface Listener {
        void onMap();
        /** Cycles the walk speed and returns the new value (km/h); the tile refreshes from it. */
        double onCycleWalkSpeed();
        void onAutoWalk();
        void onStopWalk();
        void onGameRoutes();
        void onFeeds();
        void onFavorites();
        void onHotspots();
        void onTeleport();
        void onAccounts();
        void onSettings();
        /** Opens the settings with the cursor in the search field. */
        void onSearch();
        /** Asks to hide every PGRazor overlay (three fingers on screen show them again). */
        void onHideOverlays();
    }

    // Append-only order: persisted visibility bits are 1 << index.
    static final String[] CUSTOMIZABLE = {"Map", "Walking speed", "Autowalk", "In-game Routes", "Feeds", "Favorites", "Hotspots", "Teleport", "Switch account", "Events", "Automation", "Research", "Hide overlay", "Auto throw", "Game map tap", "Send & Open Gifts", "Autopilot: shinies only", "Transfer catches", "Mini window", "Profiles"};
    /** Entries that walk or teleport: dimmed, with a hint instead of their action, while Location spoofing is off. */
    private static final int SPOOFING_BITS = 2 | 4 | 8 | 32 | 64 | 128 | 16384;
    private static final String[] MAP_TAP_LABELS = {"Off", "Walk", "Teleport", "Walk / jump"};
    private static final int SWITCHES_PER_ROW = 3, SHORTCUTS_PER_ROW = 4, MAX_WIDTH = 480, SIDE = 16, GAP = 8;

    private interface Text { String get(); }
    private interface Flag { boolean get(); }

    /** One tile. Entries with a value are quick switches and keep the dock open; the others are shortcuts. */
    private final class Entry {
        final LinearLayout view = new LinearLayout(activity);
        final int bit; final String label, icon; final Hue hue; final Text value; final Flag on;
        final TextView name = new TextView(activity), state = new TextView(activity);
        private int look = -1; private String said = "";

        Entry(int bit, String label, String icon, Hue hue, Text value, Flag on, Runnable action) {
            this.bit = bit; this.label = label; this.icon = icon; this.hue = hue; this.value = value; this.on = on;
            view.setOrientation(LinearLayout.VERTICAL); view.setClickable(true); view.setFocusable(true);
            name.setText(label); name.setTypeface(Theme.medium()); name.setMaxLines(2); name.setEllipsize(TextUtils.TruncateAt.END);
            if (value != null) {
                view.setPadding(dp(10), dp(10), dp(8), dp(9));
                view.addView(new View(activity), new LinearLayout.LayoutParams(dp(28), dp(28)));
                name.setTextSize(13); name.setMaxLines(1);
                LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2); nl.topMargin = dp(8); view.addView(name, nl);
                state.setTextSize(12); state.setMaxLines(1); state.setEllipsize(TextUtils.TruncateAt.END); view.addView(state, new LinearLayout.LayoutParams(-1, -2));
            } else {
                view.setGravity(Gravity.CENTER_HORIZONTAL); view.setPadding(dp(2), dp(6), dp(2), dp(6));
                view.addView(IconTile.view(activity, new IconTile(activity, icon, hue, 38)), new LinearLayout.LayoutParams(dp(38), dp(38)));
                name.setTextSize(12); name.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2); nl.topMargin = dp(6); view.addView(name, nl);
                view.setContentDescription(label);
            }
            view.setOnClickListener(v -> {
                if ((bit & SPOOFING_BITS) != 0 && !Control.desiredEnabled()) { Toast.makeText(activity, Control.NEEDS_SPOOFING, Toast.LENGTH_SHORT).show(); return; }
                if (value == null) hide();
                action.run();
                if (value != null) update();
            });
        }

        void refresh() {
            boolean dim = (bit & SPOOFING_BITS) != 0 && !Control.desiredEnabled(), active = on != null && on.get();
            int now = (dim ? 1 : 0) | (active ? 2 : 0) | (Theme.dark() ? 4 : 0);
            if (now != look) {
                look = now; view.setAlpha(dim ? 0.45f : 1f);
                if (value == null) { view.setBackground(ripple(null)); name.setTextColor(Theme.ink()); }
                else {
                    view.setBackground(ripple(SettingsUi.shape(activity, active ? Theme.accentFill() : Theme.raised(), Theme.RADIUS_CARD, active ? 0 : Theme.border())));
                    IconTile tile = new IconTile(activity, icon, hue, 28);
                    view.getChildAt(0).setBackground(active ? new OnIcon(icon) : tile);
                    name.setTextColor(active ? Theme.accentInk() : Theme.ink()); state.setTextColor(active ? Theme.accentInk() : Theme.muted());
                }
            }
            if (value == null) return;
            String text = value.get();
            if (text.equals(said)) return;
            said = text; state.setText(text);
            view.setContentDescription(label + ", " + text);
        }
    }

    /** The icon of a switch that is on: ink on the accent fill. */
    private final class OnIcon extends Drawable {
        private final String icon; private final android.graphics.Paint paint = RailIcon.stroke();
        OnIcon(String icon) { this.icon = icon; }
        @Override public void draw(android.graphics.Canvas c) {
            Rect b = getBounds(); RailIcon.draw(c, icon, b.left + dp(10), b.exactCenterY(), dp(20), Theme.accentInk(), paint);
        }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(android.graphics.ColorFilter filter) {}
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private final Entry[] entries = new Entry[CUSTOMIZABLE.length];
    private final Entry autopilot;
    private final Activity activity;
    private final Listener listener;
    private final FrameLayout root;
    private final View scrim, dot, grabber;
    private final LinearLayout sheet, content, running, switches, shortcuts, stats;
    private final ScrollView scroll;
    private final TextView where, place, coords;
    private final List<TextView> heads = new ArrayList<>(), numbers = new ArrayList<>(), captions = new ArrayList<>();
    private final List<View> headerButtons = new ArrayList<>();
    private final List<LiveCard> cards = new ArrayList<>();
    private final Button allSettings;
    private final TextView runningHead;
    private int appliedHidden = -1;
    private int[] appliedOrder;
    private long statsAt;
    private Boolean dotOn;

    /** @param anchor the launcher; kept so the host does not have to change when the dock moves */
    public QuickMenu(Activity activity, ViewGroup parent, View anchor, Listener listener) {
        this.activity = activity; this.listener = listener;
        root = new FrameLayout(activity);
        scrim = new View(activity); scrim.setBackgroundColor(0x99000000); scrim.setClickable(true); scrim.setOnClickListener(v -> hide());
        scrim.setContentDescription("Close");
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        sheet = new LinearLayout(activity); sheet.setOrientation(LinearLayout.VERTICAL); sheet.setClickable(true); sheet.setElevation(dp(12));
        LinearLayout header = new LinearLayout(activity); header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(SIDE), dp(8), dp(SIDE - 4), dp(4));
        grabber = new View(activity); LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(dp(36), dp(4)); gl.gravity = Gravity.CENTER_HORIZONTAL; gl.bottomMargin = dp(8);
        header.addView(grabber, gl);
        LinearLayout line = new LinearLayout(activity); line.setGravity(Gravity.CENTER_VERTICAL);
        dot = new View(activity); LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(10), dp(10)); dl.rightMargin = dp(10); line.addView(dot, dl);
        LinearLayout words = new LinearLayout(activity); words.setOrientation(LinearLayout.VERTICAL);
        where = text("", Theme.TYPE_SECTION); where.setTypeface(Theme.medium()); where.setSingleLine(true); where.setEllipsize(TextUtils.TruncateAt.END);
        coords = text("", Theme.TYPE_MICRO); coords.setTypeface(Theme.mono()); coords.setSingleLine(true);
        place = text("", Theme.TYPE_META); place.setSingleLine(true); place.setEllipsize(TextUtils.TruncateAt.END); place.setVisibility(View.GONE);
        words.addView(where); words.addView(place); words.addView(coords);
        line.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        headerButton(line, "search", "Search settings", listener::onSearch);
        headerButton(line, "sliders", "All settings", listener::onSettings);
        header.addView(line);
        header.setOnTouchListener(new Swipe());
        sheet.addView(header);

        content = new LinearLayout(activity); content.setOrientation(LinearLayout.VERTICAL); content.setPadding(dp(SIDE), dp(2), dp(SIDE), dp(12));
        runningHead = head("Running now");
        running = column(); content.addView(running);
        head("Quick switches");
        switches = column(); content.addView(switches);
        head("Shortcuts");
        shortcuts = column(); content.addView(shortcuts);
        head("Last hour");
        stats = new LinearLayout(activity); stats.setPadding(dp(4), dp(12), dp(4), dp(12)); content.addView(stats);
        for (String caption : new String[]{"caught", "seen", "PokéStops", "walked"}) {
            LinearLayout cell = new LinearLayout(activity); cell.setOrientation(LinearLayout.VERTICAL); cell.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView n = text("–", 17); n.setTypeface(Theme.medium()); n.setSingleLine(true); TextView c = text(caption, 11); c.setSingleLine(true);
            n.setGravity(Gravity.CENTER); c.setGravity(Gravity.CENTER); cell.addView(n); cell.addView(c); numbers.add(n); captions.add(c);
            stats.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        allSettings = new Button(activity); allSettings.setText("All settings"); allSettings.setTextSize(14); allSettings.setMinHeight(dp(42)); allSettings.setMinimumHeight(dp(42));
        allSettings.setOnClickListener(v -> { hide(); listener.onSettings(); });
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, dp(46)); al.topMargin = dp(12); content.addView(allSettings, al);
        scroll = new ScrollView(activity); scroll.setVerticalScrollBarEnabled(false); scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Entry index = its place in CUSTOMIZABLE; arrange() places them in the saved order.
        shortcut(0, "Map", "map", Hue.MOVE, listener::onMap);
        toggle(1, "Walk speed", "gauge", Hue.MOVE, () -> String.format(Locale.US, "%.1f km/h", Control.engine.speedKmh), null, listener::onCycleWalkSpeed);
        shortcut(2, "Autowalk", "walk", Hue.MOVE, listener::onAutoWalk);
        shortcut(3, "Routes", "route", Hue.MOVE, listener::onGameRoutes);
        shortcut(4, "Feeds", "radar", Hue.EXPLORE, listener::onFeeds);
        shortcut(5, "Favorites", "star", Hue.MOVE, listener::onFavorites);
        shortcut(6, "Hotspots", "fire", Hue.MOVE, listener::onHotspots);
        shortcut(7, "Teleport", "pin", Hue.MOVE, listener::onTeleport);
        shortcut(8, "Accounts", "users", Hue.APP, listener::onAccounts);
        shortcut(9, "Events", "calendar", Hue.EXPLORE, () -> dev.pgrazor.events.EventPanel.showSelector(activity, Control.darkTheme()));
        shortcut(10, "Automations", "play", Hue.AUTO, () -> AutomationPanel.show(activity));
        shortcut(11, "Research", "clipboard", Hue.AUTO, () -> ResearchSettings.show(activity));
        shortcut(12, "Hide buttons", "eyeoff", Hue.APP, listener::onHideOverlays);
        toggle(13, "Auto throw", "ball", Hue.CATCH, () -> onOff(Control.autoThrow()), Control::autoThrow, () -> Control.setAutoThrow(!Control.autoThrow()));
        toggle(14, "Map tap", "target", Hue.MOVE, () -> MAP_TAP_LABELS[Math.max(0, Math.min(3, Control.mapTapMode()))], () -> Control.mapTapMode() != 0,
            () -> Control.setMapTapMode((Control.mapTapMode() + 1) % MAP_TAP_LABELS.length));
        shortcut(15, "Gifts", "gift", Hue.SOCIAL, () -> GiftBatchDialog.show(activity));
        // Autopilot's "Catch only shinies" option; no other catching reads it.
        toggle(16, "Shinies only", "sparkle", Hue.CATCH, () -> onOff(SmartCatchSettings.shinyOnly()), SmartCatchSettings::shinyOnly, () -> SmartCatchSettings.setShinyOnly(!SmartCatchSettings.shinyOnly()));
        // The "Transfer new catches" switch, not item cleanup.
        toggle(17, "Transfer", "trash", Hue.KEEP, () -> onOff(Control.autoTransferEnabled()), Control::autoTransferEnabled, () -> Control.setAutoTransferEnabled(!Control.autoTransferEnabled()));
        // The game in Android's picture-in-picture window; its expand button brings it back.
        shortcut(18, "Mini window", "grid", Hue.APP, () -> PipMode.enter(activity));
        shortcut(19, "Profiles", "sliders", Hue.APP, () -> ProfilesDialog.show(activity));
        autopilot = new Entry(0, "Autopilot", "spin", Hue.EXPLORE, () -> Control.vgpEnabled() ? "On" : Control.vgpStatusNeedsAttention() ? "Paused" : "Off", Control::vgpEnabled, Control::toggleAutopilot);

        root.addView(sheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (isShowing() && (r - l != or - ol || b - t != ob - ot)) sheet.post(this::position); });
        root.setOnApplyWindowInsetsListener((v, insets) -> { if (isShowing()) sheet.post(this::position); return insets; });
        parent.addView(root, new FrameLayout.LayoutParams(-1, -1));
        root.setVisibility(View.GONE);
        applyTheme();
    }

    private void shortcut(int id, String label, String icon, Hue hue, Runnable action) { entries[id] = new Entry(1 << id, label, icon, hue, null, null, action); }
    private void toggle(int id, String label, String icon, Hue hue, Text value, Flag on, Runnable action) { entries[id] = new Entry(1 << id, label, icon, hue, value, on, action); }
    private static String onOff(boolean on) { return on ? "On" : "Off"; }

    private LinearLayout column() { LinearLayout c = new LinearLayout(activity); c.setOrientation(LinearLayout.VERTICAL); return c; }
    private TextView head(String label) {
        TextView t = text(label, Theme.TYPE_META); t.setTypeface(Theme.medium()); t.setPadding(dp(2), dp(14), 0, dp(8));
        heads.add(t); content.addView(t); return t;
    }
    private void headerButton(LinearLayout line, String icon, String label, Runnable action) {
        FrameLayout b = new FrameLayout(activity); b.setClickable(true); b.setFocusable(true); b.setContentDescription(label);
        b.addView(IconTile.view(activity, new IconTile(activity, icon, Hue.APP, 20).bare()), new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        b.setOnClickListener(v -> { hide(); action.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(38)); lp.leftMargin = dp(8);
        line.addView(b, lp); headerButtons.add(b);
    }
    private TextView text(String s, float size) { TextView t = new TextView(activity); t.setText(s); t.setTextSize(size); return t; }
    private Drawable ripple(Drawable fill) {
        return new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), fill, fill == null ? SettingsUi.rounded(activity, 0xffffffff, Theme.RADIUS_CARD) : null);
    }

    /** Fills the two grids with the visible entries in the saved order. Returns whether anything changed. */
    private boolean arrange() {
        int[] order = Control.quickMenuOrder(); int hidden = Control.quickMenuHidden();
        if (hidden == appliedHidden && java.util.Arrays.equals(order, appliedOrder)) return false;
        appliedOrder = order; appliedHidden = hidden;
        List<Entry> top = new ArrayList<>(), rest = new ArrayList<>();
        top.add(autopilot);
        for (int id : order) if (id >= 0 && id < entries.length && (hidden & entries[id].bit) == 0) (entries[id].value != null ? top : rest).add(entries[id]);
        grid(switches, top, SWITCHES_PER_ROW, GAP); grid(shortcuts, rest, SHORTCUTS_PER_ROW, 4);
        heads.get(2).setVisibility(rest.isEmpty() ? View.GONE : View.VISIBLE);
        return true;
    }
    private void grid(LinearLayout into, List<Entry> list, int perRow, int gap) {
        for (int i = 0; i < into.getChildCount(); i++) ((ViewGroup) into.getChildAt(i)).removeAllViews();
        into.removeAllViews();
        for (int i = 0; i < list.size(); i += perRow) {
            LinearLayout row = new LinearLayout(activity); row.setBaselineAligned(false);
            // Every child fills the row, and Space asks for no height: a fixed-height filler would make the row 0 high.
            for (int j = 0; j < perRow; j++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f); if (j > 0) lp.leftMargin = dp(gap);
                row.addView(i + j < list.size() ? list.get(i + j).view : new Space(activity), lp);
            }
            LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2); if (i > 0) rl.topMargin = dp(gap);
            into.addView(row, rl);
        }
    }

    private void update() {
        boolean moved = arrange();
        boolean spoofing = Control.desiredEnabled();
        if (dotOn == null || dotOn != spoofing) { dotOn = spoofing; dot.setBackground(SettingsUi.rounded(activity, spoofing ? Theme.accent() : Theme.faint(), 5)); }
        boolean walking = Control.engine.walking;
        set(where, !spoofing ? "Your real location" : walking ? String.format(Locale.US, "Walking at %.1f km/h", Control.engine.speedKmh) : "Standing still");
        set(coords, !spoofing ? "Location spoofing is off" : String.format(Locale.US, "%.5f, %.5f", Control.engine.latitude, Control.engine.longitude));
        String here = spoofing ? Places.label(activity, Control.engine.latitude, Control.engine.longitude) : "";
        set(place, here);
        int seen = here.isEmpty() ? View.GONE : View.VISIBLE;
        if (place.getVisibility() != seen) { place.setVisibility(seen); moved = true; }
        for (Entry e : entries) e.refresh();
        autopilot.refresh();
        moved |= updateRunning();
        updateStats();
        if (moved && isShowing()) sheet.post(this::position);
    }
    private boolean updateRunning() {
        List<RunningTasks.Task> tasks = RunningTasks.all(activity);
        if (Control.engine.activeRouteToken() != 0) {
            MotionEngine.RouteProgress p = Control.engine.routeProgress();
            tasks.add(new RunningTasks.Task("Walk", "walk", Hue.MOVE,
                String.format(Locale.US, "%.1f km left", p.remainingMeters / 1000) + (p.total > 1 ? " · " + p.visited + "/" + p.total : ""), listener::onStopWalk));
        }
        boolean moved = running.getChildCount() != tasks.size();
        while (cards.size() < tasks.size()) cards.add(new LiveCard(activity));
        while (running.getChildCount() > tasks.size()) running.removeViewAt(running.getChildCount() - 1);
        for (int i = 0; i < tasks.size(); i++) {
            LiveCard card = cards.get(i);
            if (i >= running.getChildCount()) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); if (i > 0) lp.topMargin = dp(GAP);
                running.addView(card, lp);
            }
            card.show(tasks.get(i), 0);
        }
        int head = tasks.isEmpty() ? View.GONE : View.VISIBLE;
        if (runningHead.getVisibility() != head) runningHead.setVisibility(head);
        return moved;
    }
    private void updateStats() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (statsAt != 0 && now - statsAt < 1000) return;
        statsAt = now;
        SessionStatsHistory.Change c = SessionStats.change(SessionStatsHistory.HOUR_MS);
        int[] fields = {SessionStatsHistory.CAUGHT, SessionStatsHistory.SEEN, SessionStatsHistory.STOPS, SessionStatsHistory.KM};
        for (int i = 0; i < fields.length; i++)
            set(numbers.get(i), c == null ? "–" : i == 3 ? String.format(Locale.US, "%.1f km", c.get(fields[i])) : String.format(Locale.US, "%,d", (long) c.get(fields[i])));
    }
    private static void set(TextView v, String text) { if (!TextUtils.equals(v.getText(), text)) v.setText(text); }

    public void onRefresh() { if (isShowing()) update(); }
    public void applyScale(float scale) { sheet.setScaleX(scale); sheet.setScaleY(scale); if (isShowing()) sheet.post(this::position); }
    public boolean isShowing() { return root.getVisibility() == View.VISIBLE; }
    public void toggle() { if (isShowing()) hide(); else show(); }
    public void hide() { sheet.animate().cancel(); scrim.animate().cancel(); root.setVisibility(View.GONE); }
    public void show() {
        statsAt = 0; update();
        root.setVisibility(View.VISIBLE); root.bringToFront(); scroll.scrollTo(0, 0);
        scrim.setAlpha(0f); sheet.setAlpha(0f);
        sheet.post(() -> {
            if (!isShowing()) return;
            position();
            sheet.setAlpha(1f); sheet.setTranslationY(dp(120));
            sheet.animate().translationY(0).setDuration(160).setInterpolator(new DecelerateInterpolator()).start();
            scrim.animate().alpha(1f).setDuration(160).start();
        });
    }
    private void position() {
        if (root.getWidth() <= 0 || root.getHeight() <= 0) return;
        Rect safe = UiViewport.bounds(root);
        float scale = Math.max(.01f, sheet.getScaleX());
        int width = Math.min(Math.round(safe.width() / scale), dp(MAX_WIDTH));
        int below = Math.round(Math.max(0, root.getHeight() - safe.bottom) / scale);
        if (sheet.getPaddingBottom() != below) sheet.setPadding(0, 0, 0, below);
        sheet.getChildAt(0).measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int wanted = sheet.getChildAt(0).getMeasuredHeight() + content.getMeasuredHeight() + below;
        // A strip of the map stays visible above the dock, so it reads as a sheet and can be tapped away.
        int height = Math.min(wanted, Math.round((root.getHeight() - safe.top - dp(40)) / scale));
        ViewGroup.LayoutParams lp = sheet.getLayoutParams();
        if (lp.width != width || lp.height != height) { lp.width = width; lp.height = height; sheet.setLayoutParams(lp); }
        sheet.setPivotX(width / 2f); sheet.setPivotY(height);
        content.requestLayout();
    }
    public void destroy() {
        hide();
        if (root.getParent() instanceof ViewGroup) ((ViewGroup) root.getParent()).removeView(root);
    }

    public void applyTheme() {
        GradientDrawable back = SettingsUi.shape(activity, Theme.surface(), Theme.RADIUS_SHEET, Theme.border());
        float r = dp(Theme.RADIUS_SHEET); back.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        sheet.setBackground(back); position();
        grabber.setBackground(SettingsUi.rounded(activity, Theme.border(), 2));
        dotOn = null;
        where.setTextColor(Theme.ink()); place.setTextColor(Theme.ink()); coords.setTextColor(Theme.muted());
        for (TextView t : heads) t.setTextColor(Theme.muted());
        for (TextView t : numbers) t.setTextColor(Theme.ink());
        for (TextView t : captions) t.setTextColor(Theme.muted());
        for (View b : headerButtons) b.setBackground(ripple(SettingsUi.shape(activity, Theme.raised(), Theme.RADIUS_CONTROL, Theme.border())));
        stats.setBackground(SettingsUi.shape(activity, Theme.raised(), Theme.RADIUS_CARD, Theme.border()));
        Theme.buttons(allSettings);
        for (LiveCard c : cards) c.applyTheme();
        update();
    }

    /** Pulling the header down closes the dock. */
    private final class Swipe implements View.OnTouchListener {
        private float down;
        @Override public boolean onTouch(View v, MotionEvent e) {
            float dy = Math.max(0, e.getRawY() - down);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: down = e.getRawY(); return true;
                case MotionEvent.ACTION_MOVE: sheet.setTranslationY(dy); return true;
                case MotionEvent.ACTION_UP: if (dy > dp(72)) { hide(); return true; }
                default: sheet.animate().translationY(0).setDuration(120).start(); return true;
            }
        }
    }

    private int dp(float x) { return Math.round(x * activity.getResources().getDisplayMetrics().density); }
}
