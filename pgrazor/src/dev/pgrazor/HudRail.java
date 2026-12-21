package dev.pgrazor;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * A vertical rail of round buttons on the map. Tap runs the button's main action; a long press opens a
 * small menu of related options beside it. The left rail holds one-tap shortcuts, the right rail the
 * auto modes. State is read from suppliers on every {@link #refresh(boolean)}, so the rail never keeps
 * its own copy of a setting.
 */
final class HudRail {
    interface Flag { boolean get(); }
    interface Text { String get(); }
    interface MenuSource { Menu get(); }

    /** One rail button. */
    static final class Item {
        final String label, icon;
        final Runnable tap;
        final MenuSource menu;
        Flag on = () -> false, running = () -> false, linked = () -> false;
        Text tag = () -> "";
        Text state = () -> "";
        Item(String label, String icon, Runnable tap, MenuSource menu) { this.label = label; this.icon = icon; this.tap = tap; this.menu = menu; }
        Item on(Flag f) { on = f; return this; }
        Item running(Flag f) { running = f; return this; }
        Item linked(Flag f) { linked = f; return this; }
        Item tag(Text t) { tag = t; return this; }
        Item state(Text t) { state = t; return this; }
    }

    /** The hold menu: a header and rows. */
    static final class Menu {
        final String title, desc, icon;
        final List<Row> rows = new ArrayList<>();
        Menu(String title, String desc, String icon) { this.title = title; this.desc = desc; this.icon = icon; }
        /** A switch row: tapping flips it and keeps the menu open. */
        Menu toggle(String icon, String label, String hint, Flag on, Runnable flip) { rows.add(new Row(icon, label, hint, on, flip)); return this; }
        /** An action row: tapping runs it and closes the menu. */
        Menu action(String icon, String label, String hint, Runnable run) { rows.add(new Row(icon, label, hint, null, run)); return this; }
    }

    static final class Row {
        final String icon, label, hint; final Flag on; final Runnable run;
        Row(String icon, String label, String hint, Flag on, Runnable run) { this.icon = icon; this.label = label; this.hint = hint; this.on = on; this.run = run; }
    }

    private final Activity activity;
    private final boolean leftSide;
    private final Runnable changed;
    private final LinearLayout column;
    private final List<Item> items = new ArrayList<>();
    private final List<FrameLayout> buttons = new ArrayList<>();
    private final List<RailIcon> icons = new ArrayList<>();
    private final List<TextView> tags = new ArrayList<>();
    private final int[] looks;
    private final FrameLayout menuRoot;
    private final LinearLayout card;
    private final ScrollView viewport;
    private int menuFor = -1;

    /**
     * @param overlays the map overlay layer the rail is added to
     * @param menuParent the full-screen parent the menu is added to (above the overlays)
     * @param changed called after any tap that may change state, so the host can refresh
     */
    HudRail(Activity activity, FrameLayout overlays, ViewGroup menuParent, boolean leftSide, List<Item> list, Runnable changed) {
        this.activity = activity; this.leftSide = leftSide; this.changed = changed;
        items.addAll(list); looks = new int[list.size()];
        java.util.Arrays.fill(looks, -1);
        column = new LinearLayout(activity); column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false); column.setClipToPadding(false);
        column.setContentDescription(leftSide ? "Shortcuts" : "Auto modes");
        int size = dp(Theme.Rail.BUTTON_DP);
        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            Item item = items.get(i);
            FrameLayout b = new FrameLayout(activity);
            b.setClickable(true); b.setFocusable(true); b.setClipChildren(false);
            b.setOnClickListener(v -> { closeMenu(); item.tap.run(); changed.run(); });
            b.setOnLongClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); openMenu(index); return true; });
            RailIcon icon = new RailIcon(activity, item.icon, Theme.ink());
            int is = dp(Theme.Rail.ICON_DP);
            b.addView(icon, new FrameLayout.LayoutParams(is, is, Gravity.CENTER));
            TextView tag = new TextView(activity);
            tag.setTextSize(Theme.Rail.TAG_SP); tag.setTypeface(Theme.mono()); tag.setGravity(Gravity.CENTER);
            tag.setPadding(dp(4), 0, dp(4), 0); tag.setVisibility(View.GONE); tag.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            tl.bottomMargin = -dp(6);
            b.addView(tag, tl);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            if (i > 0) lp.topMargin = dp(Theme.Rail.GAP_DP);
            column.addView(b, lp);
            buttons.add(b); icons.add(icon); tags.add(tag);
        }
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | (leftSide ? Gravity.LEFT : Gravity.RIGHT));
        cl.topMargin = dp(leftSide ? Theme.Rail.LEFT_TOP_DP : Theme.Rail.RIGHT_TOP_DP);
        if (leftSide) cl.leftMargin = dp(Theme.Rail.EDGE_DP); else cl.rightMargin = dp(Theme.Rail.EDGE_DP);
        overlays.addView(column, cl);

        menuRoot = new FrameLayout(activity);
        View scrim = new View(activity); scrim.setClickable(true); scrim.setOnClickListener(v -> closeMenu());
        scrim.setBackgroundColor(0x66000000);
        menuRoot.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        card = new LinearLayout(activity); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(8), dp(12), dp(8), dp(8)); card.setElevation(dp(12));
        viewport = new ScrollView(activity); viewport.addView(card, new ScrollView.LayoutParams(-1, -2));
        menuRoot.addView(viewport, new FrameLayout.LayoutParams(dp(Theme.Rail.MENU_WIDTH_DP), -2));
        menuRoot.setVisibility(View.GONE);
        menuParent.addView(menuRoot, new FrameLayout.LayoutParams(-1, -1));
    }

    View view() { return column; }
    boolean menuShowing() { return menuRoot.getVisibility() == View.VISIBLE; }

    /** Scales the rail from its screen edge, like the other overlays follow the UI scale setting. */
    void applyScale(float scale) {
        column.setPivotY(0);
        column.setPivotX(leftSide ? 0 : column.getWidth());
        column.setScaleX(scale); column.setScaleY(scale);
        viewport.setPivotX(0); viewport.setPivotY(0); viewport.setScaleX(scale); viewport.setScaleY(scale);
    }

    /** Shows or hides the rail and redraws only the buttons whose state changed. */
    void refresh(boolean visible) {
        int vis = visible ? View.VISIBLE : View.GONE;
        if (column.getVisibility() != vis) column.setVisibility(vis);
        if (!visible) { closeMenu(); return; }
        boolean dark = Theme.dark();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            boolean on = item.on.get(), run = item.running.get(), link = item.linked.get();
            String tag = item.tag.get();
            int look = (on ? 1 : 0) | (run ? 2 : 0) | (link ? 4 : 0) | (dark ? 8 : 0) | (tag.hashCode() << 4);
            if (look == looks[i]) continue;
            looks[i] = look;
            style(i, on, run, link, tag);
        }
        if (menuShowing()) fillMenu();
    }

    private void style(int i, boolean on, boolean run, boolean link, String tag) {
        Item item = items.get(i);
        GradientDrawable fill = new GradientDrawable(); fill.setShape(GradientDrawable.OVAL);
        int iconColor;
        if (on) { fill.setColor(Theme.accent()); iconColor = Theme.accentInk(); }
        else { fill.setColor(Theme.Rail.offFill()); iconColor = run ? Theme.accent() : Theme.ink(); }
        if (run) fill.setStroke(dp(Theme.Rail.RUN_RING_DP), Theme.accent());
        else if (link) fill.setStroke(dp(on ? Theme.Rail.RUN_RING_DP : Theme.Rail.LINK_RING_DP), on ? Theme.Rail.linkGlow() : Theme.accent());
        else if (!on) fill.setStroke(Math.max(1, dp(1)), Theme.border());
        FrameLayout b = buttons.get(i);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), fill, null));
        b.setElevation(dp(4));
        icons.get(i).set(item.icon, iconColor);
        TextView t = tags.get(i);
        if (tag.isEmpty()) t.setVisibility(View.GONE);
        else {
            t.setText(tag); t.setTextColor(Theme.muted()); t.setVisibility(View.VISIBLE);
            t.setBackground(SettingsUi.shape(activity, Theme.surface(), 6, Theme.border()));
        }
        String state = item.state.get();
        String what = on ? "on" : run ? "running" : "off";
        b.setContentDescription(item.label + (tag.isEmpty() ? "" : ", " + tag) + (state.isEmpty() ? (on || run ? ", " + what : "") : ", " + state) + ". Tap to use, touch and hold for more.");
    }

    private void openMenu(int index) {
        menuFor = index;
        fillMenu();
        menuRoot.setVisibility(View.VISIBLE); menuRoot.bringToFront();
        card.post(this::positionMenu);
    }

    void closeMenu() { menuFor = -1; if (menuRoot.getVisibility() != View.GONE) menuRoot.setVisibility(View.GONE); }

    private void fillMenu() {
        if (menuFor < 0) return;
        Item item = items.get(menuFor);
        Menu m = item.menu.get();
        card.removeAllViews();
        card.setBackground(SettingsUi.shape(activity, Theme.surface(), Theme.RADIUS_SHEET, Theme.border()));
        LinearLayout head = new LinearLayout(activity); head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), 0, dp(4), dp(8));
        FrameLayout badge = new FrameLayout(activity);
        GradientDrawable bg = new GradientDrawable(); bg.setShape(GradientDrawable.OVAL); bg.setColor(Theme.accent()); badge.setBackground(bg);
        badge.addView(new RailIcon(activity, m.icon, Theme.accentInk()), new FrameLayout.LayoutParams(dp(Theme.Rail.ROW_ICON_DP), dp(Theme.Rail.ROW_ICON_DP), Gravity.CENTER));
        head.addView(badge, new LinearLayout.LayoutParams(dp(32), dp(32)));
        LinearLayout words = new LinearLayout(activity); words.setOrientation(LinearLayout.VERTICAL); words.setPadding(dp(10), 0, 0, 0);
        TextView title = new TextView(activity); title.setText(m.title); title.setTextSize(Theme.Rail.MENU_TITLE_SP); title.setTypeface(Theme.medium()); title.setTextColor(Theme.ink());
        TextView desc = new TextView(activity); desc.setText(m.desc); desc.setTextSize(Theme.Rail.MENU_DESC_SP); desc.setTextColor(Theme.muted());
        words.addView(title); words.addView(desc);
        head.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(head);
        View rule = new View(activity); rule.setBackgroundColor(Theme.border());
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))); rl.bottomMargin = dp(4);
        card.addView(rule, rl);
        for (Row row : m.rows) card.addView(row(row));
    }

    private View row(Row row) {
        LinearLayout r = new LinearLayout(activity); r.setOrientation(LinearLayout.HORIZONTAL); r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(Theme.Rail.MENU_ROW_DP)); r.setPadding(dp(6), dp(6), dp(6), dp(6));
        r.setClickable(true); r.setFocusable(true);
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), null, SettingsUi.rounded(activity, 0xffffffff, Theme.RADIUS_FIELD)));
        FrameLayout box = new FrameLayout(activity); box.setBackground(SettingsUi.rounded(activity, Theme.raised(), Theme.RADIUS_CONTROL));
        box.addView(new RailIcon(activity, row.icon, Theme.accent()), new FrameLayout.LayoutParams(dp(Theme.Rail.ROW_ICON_DP), dp(Theme.Rail.ROW_ICON_DP), Gravity.CENTER));
        r.addView(box, new LinearLayout.LayoutParams(dp(Theme.Rail.ROW_ICON_BOX_DP), dp(Theme.Rail.ROW_ICON_BOX_DP)));
        LinearLayout words = new LinearLayout(activity); words.setOrientation(LinearLayout.VERTICAL); words.setPadding(dp(10), 0, dp(8), 0);
        TextView label = new TextView(activity); label.setText(row.label); label.setTextSize(Theme.Rail.ROW_LABEL_SP); label.setTextColor(Theme.ink()); label.setTypeface(Theme.medium());
        TextView hint = new TextView(activity); hint.setText(row.hint); hint.setTextSize(Theme.Rail.ROW_HINT_SP); hint.setTextColor(Theme.faint());
        hint.setMaxLines(2); hint.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(label); if (row.hint != null && !row.hint.isEmpty()) words.addView(hint);
        r.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        if (row.on != null) {
            boolean on = row.on.get();
            r.addView(new MiniSwitch(on), new LinearLayout.LayoutParams(dp(36), dp(22)));
            r.setContentDescription(row.label + ", " + (on ? "on" : "off") + ". " + row.hint);
            r.setOnClickListener(v -> { row.run.run(); changed.run(); fillMenu(); });
        } else {
            r.addView(new RailIcon(activity, "chev", Theme.faint()), new LinearLayout.LayoutParams(dp(16), dp(16)));
            r.setContentDescription(row.label + ". " + row.hint);
            r.setOnClickListener(v -> { closeMenu(); row.run.run(); changed.run(); });
        }
        return r;
    }

    private void positionMenu() {
        if (menuFor < 0 || menuRoot.getWidth() <= 0) return;
        Rect safe = UiViewport.bounds(menuRoot);
        int margin = dp(8); safe.inset(Math.min(margin, safe.width() / 4), Math.min(margin, safe.height() / 4));
        float scale = Math.max(.01f, viewport.getScaleX());
        int width = UiViewportPolicy.menuExtent(dp(Theme.Rail.MENU_WIDTH_DP), safe.width(), scale);
        card.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = UiViewportPolicy.menuExtent(card.getMeasuredHeight(), safe.height(), scale);
        ViewGroup.LayoutParams lp = viewport.getLayoutParams();
        if (lp.width != width || lp.height != height) { lp.width = width; lp.height = height; viewport.setLayoutParams(lp); }
        int cw = Math.round(width * scale), ch = Math.round(height * scale), gap = dp(Theme.Rail.MENU_GAP_DP);
        View b = buttons.get(menuFor);
        int[] at = new int[2], root = new int[2];
        b.getLocationOnScreen(at); menuRoot.getLocationOnScreen(root);
        float bx = at[0] - root[0], by = at[1] - root[1];
        float bw = b.getWidth() * column.getScaleX();
        float x = leftSide ? bx + bw + gap : bx - cw - gap;
        float y = by - dp(8);
        viewport.setX(UiViewportPolicy.clamp(x, safe.left, safe.right, cw));
        viewport.setY(UiViewportPolicy.clamp(y, safe.top, safe.bottom, ch));
    }

    void destroy() {
        closeMenu();
        if (menuRoot.getParent() instanceof ViewGroup) ((ViewGroup) menuRoot.getParent()).removeView(menuRoot);
        if (column.getParent() instanceof ViewGroup) ((ViewGroup) column.getParent()).removeView(column);
    }

    private final class MiniSwitch extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private final boolean on;
        MiniSwitch(boolean on) { super(activity); this.on = on; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth(), r = h / 2f;
            track.set(0, 0, w, h);
            paint.setColor(on ? Theme.accent() : Theme.border());
            c.drawRoundRect(track, r, r, paint);
            float k = r - dp(3);
            paint.setColor(on ? Theme.accentInk() : Theme.muted());
            c.drawCircle(on ? w - r : r, r, k, paint);
        }
    }

    private int dp(float x) { return Theme.dp(activity, x); }
}
