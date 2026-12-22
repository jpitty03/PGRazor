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
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

/**
 * A rail of round buttons mounted to the R button: one goes down from it, the other goes to its side. Tap
 * runs the button's main action; a long press opens a small menu of related options. The rail follows R
 * when it is dragged ({@link #place}), and slides out of R or back into it. State is read from suppliers
 * on every {@link #refresh}, so the rail never keeps its own copy of a setting.
 */
final class HudRail {
    interface Flag { boolean get(); }
    interface Text { String get(); }
    interface MenuSource { Menu get(); }

    /** One rail button. */
    static final class Item {
        final String label, icon; final Hue hue;
        final Runnable tap;
        final MenuSource menu;
        /** The word beside the button; empty for none. */
        String name = "";
        Flag on = () -> false, running = () -> false, linked = () -> false, locked = () -> false;
        Text tag = () -> "";
        Text state = () -> "";
        /** The status line of a running task; its "3/10" part draws the ring. */
        Text progress = () -> "";
        Item(String label, String icon, Hue hue, Runnable tap, MenuSource menu) { this.label = label; this.icon = icon; this.hue = hue; this.tap = tap; this.menu = menu; }
        Item on(Flag f) { on = f; return this; }
        Item running(Flag f) { running = f; return this; }
        Item linked(Flag f) { linked = f; return this; }
        /** Shows a small lock on the button while the feature cannot start yet. */
        Item locked(Flag f) { locked = f; return this; }
        Item tag(Text t) { tag = t; return this; }
        Item state(Text t) { state = t; return this; }
        Item progress(Text t) { progress = t; return this; }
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
    private final boolean vertical;
    private final Runnable changed;
    // Holds the buttons. Touches between them reach the map.
    private final FrameLayout deck;
    private final List<Item> items = new ArrayList<>();
    private final List<FrameLayout> buttons = new ArrayList<>();
    private final List<RailIcon> icons = new ArrayList<>();
    private final List<TextView> tags = new ArrayList<>(), names = new ArrayList<>();
    private final List<View> locks = new ArrayList<>();
    private final List<Ring> rings = new ArrayList<>();
    /** Told in a few words what a tap changed. */
    interface Hint { void show(String text); }
    Hint hint = text -> {};
    private boolean namesRight = true;
    private final int[] looks;
    private final FrameLayout menuRoot;
    private final LinearLayout card;
    private final ScrollView viewport;
    private int menuFor = -1;
    // The menu on screen: its rows are updated in place, because a rebuilt row loses the touch on it.
    private final List<RowView> rowViews = new ArrayList<>();
    private String menuShape = "";
    private TextView menuTitle, menuDesc;
    // Placement: the direction the rail grows from R, its scale, and the distance from R's centre to its edge.
    private boolean forward = true, shown;
    private float anchorHalf;

    /**
     * @param overlays the map overlay layer the rail is added to
     * @param menuParent the full-screen parent the menu is added to (above the overlays)
     * @param vertical true for the rail under or above R, false for the one at its side
     * @param changed called after any tap that may change state, so the host can refresh
     */
    HudRail(Activity activity, FrameLayout overlays, ViewGroup menuParent, boolean vertical, List<Item> list, Runnable changed) {
        this.activity = activity; this.vertical = vertical; this.changed = changed;
        items.addAll(list); looks = new int[list.size()];
        java.util.Arrays.fill(looks, -1);
        deck = new FrameLayout(activity); deck.setClipChildren(false); deck.setClipToPadding(false);
        deck.setContentDescription(vertical ? "Shortcuts" : "Auto modes");
        int size = dp(Theme.Rail.BUTTON_DP);
        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            Item item = items.get(i);
            FrameLayout b = new FrameLayout(activity);
            b.setClickable(true); b.setFocusable(true); b.setClipChildren(false);
            b.setOnClickListener(v -> { if (!shown) return; closeMenu(); tap(item); });
            b.setOnLongClickListener(v -> { if (!shown) return true; v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); openMenu(index); return true; });
            Ring ring = new Ring(); ring.setVisibility(View.GONE); rings.add(ring);
            b.addView(ring, new FrameLayout.LayoutParams(size, size));
            RailIcon icon = new RailIcon(activity, item.icon, Theme.ink());
            int is = dp(Theme.Rail.ICON_DP);
            b.addView(icon, new FrameLayout.LayoutParams(is, is, Gravity.CENTER));
            TextView tag = new TextView(activity);
            tag.setTextSize(Theme.Rail.TAG_SP); tag.setTypeface(Theme.mono()); tag.setGravity(Gravity.CENTER);
            tag.setPadding(dp(4), 0, dp(4), 0); tag.setVisibility(View.GONE); tag.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            tl.bottomMargin = -dp(6);
            b.addView(tag, tl);
            TextView name = new TextView(activity); name.setText(item.name); name.setTextSize(Theme.Rail.NAME_SP); name.setTypeface(Theme.medium());
            name.setSingleLine(); name.setIncludeFontPadding(false); name.setGravity(Gravity.CENTER); name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            name.setPadding(dp(vertical ? 7 : 3), dp(vertical ? 4 : 2), dp(vertical ? 7 : 3), dp(vertical ? 4 : 2));
            name.setVisibility(item.name.isEmpty() ? View.GONE : View.VISIBLE);
            b.addView(name); names.add(name);
            FrameLayout lock = new FrameLayout(activity); lock.setVisibility(View.GONE); lock.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            lock.addView(new RailIcon(activity, "lock", Theme.warn()), new FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER));
            FrameLayout.LayoutParams kl = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP | Gravity.RIGHT); kl.topMargin = kl.rightMargin = -dp(4);
            b.addView(lock, kl); locks.add(lock);
            deck.addView(b, new FrameLayout.LayoutParams(size, size));
            buttons.add(b); icons.add(icon); tags.add(tag);
        }
        int length = Math.round(length());
        overlays.addView(deck, new FrameLayout.LayoutParams(vertical ? size : length, vertical ? length : size, Gravity.TOP | Gravity.LEFT));
        deck.setPivotX(0); deck.setPivotY(0); deck.setVisibility(View.GONE);
        arrange(); placeNames();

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

    boolean menuShowing() { return menuRoot.getVisibility() == View.VISIBLE; }

    /** Length of the rail with its gap to R, before scaling. */
    float length() { return RailLayout.length(items.size(), dp(Theme.Rail.BUTTON_DP), dp(Theme.Rail.GAP_DP)); }

    /** The menu follows the UI scale setting; the rail gets its scale from {@link #place}. */
    void applyScale(float scale) { viewport.setPivotX(0); viewport.setPivotY(0); viewport.setScaleX(scale); viewport.setScaleY(scale); }

    /**
     * Mounts the rail to R. Cheap when nothing changed, so the host can call it on every tick and drag step.
     * @param x,y,extent the place and size of R on the overlay layer
     */
    void place(Rect safe, float x, float y, float extent, float scale) {
        float start = vertical ? y : x;
        boolean right = x + extent / 2 <= safe.exactCenterX();
        if (vertical && right != namesRight) { namesRight = right; placeNames(); }
        boolean ahead = RailLayout.forward(start, start + extent, vertical ? safe.top : safe.left, vertical ? safe.bottom : safe.right, length() * scale);
        float half = extent / 2 / scale;
        if (ahead != forward || half != anchorHalf) {
            boolean turned = ahead != forward;
            forward = ahead; anchorHalf = half;
            if (turned) arrange();
        }
        if (deck.getScaleX() != scale) { deck.setScaleX(scale); deck.setScaleY(scale); }
        float across = (extent - dp(Theme.Rail.BUTTON_DP) * scale) / 2;
        float along = forward ? start + extent : start - length() * scale;
        float dx = vertical ? x + across : along, dy = vertical ? along : y + across;
        if (deck.getTranslationX() != dx) deck.setTranslationX(dx);
        if (deck.getTranslationY() != dy) deck.setTranslationY(dy);
    }

    /** Names go next to the buttons of the rail that goes down, and under those of the side rail. */
    private void placeNames() {
        int size = dp(Theme.Rail.BUTTON_DP), gap = dp(5);
        for (TextView name : names) {
            // The button is smaller than its name, so the size is set here and not measured by the parent.
            name.measure(0, 0);
            int w = name.getMeasuredWidth(), h = name.getMeasuredHeight();
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.LEFT);
            lp.leftMargin = !vertical ? (size - w) / 2 : namesRight ? size + gap : -gap - w;
            lp.topMargin = vertical ? (size - h) / 2 : size + dp(2);
            name.setLayoutParams(lp);
        }
    }

    /** Puts each button at its place; the first one is always next to R. */
    private void arrange() {
        for (int i = 0; i < buttons.size(); i++) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) buttons.get(i).getLayoutParams();
            int at = Math.round(RailLayout.offset(i, buttons.size(), dp(Theme.Rail.BUTTON_DP), dp(Theme.Rail.GAP_DP), forward));
            if (vertical) lp.topMargin = at; else lp.leftMargin = at;
            buttons.get(i).setLayoutParams(lp);
        }
    }

    /** How far button {@code i} moves to sit behind R. */
    private float folded(int i) {
        float size = dp(Theme.Rail.BUTTON_DP), gap = dp(Theme.Rail.GAP_DP);
        float distance = gap + i * (size + gap) + size / 2 + anchorHalf;
        return forward ? -distance : distance;
    }

    /** Opens or folds the rail. Buttons leave R one after another and go back in the reverse order. */
    private void show(boolean visible, boolean animate) {
        shown = visible;
        boolean fresh = deck.getVisibility() != View.VISIBLE;
        if (!visible && fresh) animate = false;
        for (int i = 0; i < buttons.size(); i++) {
            View b = buttons.get(i);
            b.animate().cancel();
            if (!animate || (visible && fresh)) pose(b, i, visible && !animate);
            if (!animate) continue;
            float move = visible ? 0 : folded(i), scale = visible ? 1 : Theme.Rail.FOLD_SCALE;
            b.animate().translationX(vertical ? 0 : move).translationY(vertical ? move : 0).scaleX(scale).scaleY(scale).alpha(visible ? 1 : 0)
                .setStartDelay((long) (visible ? i : buttons.size() - 1 - i) * (visible ? Theme.Rail.OPEN_STEP_MS : Theme.Rail.FOLD_STEP_MS))
                .setDuration(visible ? Theme.Rail.OPEN_MS : Theme.Rail.FOLD_MS)
                .setInterpolator(visible ? new OvershootInterpolator(1.1f) : new AccelerateInterpolator(1.2f))
                // The button next to R folds last.
                .withEndAction(!visible && i == 0 ? () -> { if (!shown) deck.setVisibility(View.GONE); } : null).start();
        }
        if (visible) deck.setVisibility(View.VISIBLE);
        else if (!animate) deck.setVisibility(View.GONE);
    }

    /** Puts a button in its open or folded state at once. */
    private void pose(View b, int i, boolean out) {
        float move = out ? 0 : folded(i), scale = out ? 1 : Theme.Rail.FOLD_SCALE;
        b.setTranslationX(vertical ? 0 : move); b.setTranslationY(vertical ? move : 0);
        b.setScaleX(scale); b.setScaleY(scale); b.setAlpha(out ? 1 : 0);
    }

    /**
     * Shows or hides the rail and redraws only the buttons whose state changed.
     * @param animate true for a tap on R; other changes (a panel opens) are instant
     */
    void refresh(boolean visible, boolean animate) {
        if (visible != shown) show(visible, animate);
        if (!visible) { closeMenu(); return; }
        boolean dark = Theme.dark();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            boolean on = item.on.get(), run = item.running.get(), link = item.linked.get(), lock = item.locked.get();
            String tag = item.tag.get();
            if (run) rings.get(i).status(item.progress.get());
            int look = (on ? 1 : 0) | (run ? 2 : 0) | (link ? 4 : 0) | (dark ? 8 : 0) | (lock ? 16 : 0) | (tag.hashCode() << 5);
            if (look == looks[i]) continue;
            looks[i] = look;
            style(i, on, run, link, tag);
            View mark = locks.get(i); mark.setVisibility(lock ? View.VISIBLE : View.GONE);
            if (lock) mark.setBackground(SettingsUi.shape(activity, Theme.surface(), 10, Theme.border()));
        }
        if (menuShowing()) fillMenu();
    }

    private void style(int i, boolean on, boolean run, boolean link, String tag) {
        Item item = items.get(i);
        GradientDrawable fill = new GradientDrawable(); fill.setShape(GradientDrawable.OVAL);
        int iconColor;
        if (on) { fill.setColor(Theme.accent()); iconColor = Theme.accentInk(); }
        else { fill.setColor(Theme.Rail.offFill()); iconColor = Theme.hue(item.hue); }
        rings.get(i).setVisibility(run ? View.VISIBLE : View.GONE);
        if (run) { fill.setColor(Theme.Rail.runFill()); iconColor = Theme.accent(); rings.get(i).invalidate(); }
        else if (link) fill.setStroke(dp(on ? Theme.Rail.RUN_RING_DP : Theme.Rail.LINK_RING_DP), on ? Theme.Rail.linkGlow() : Theme.accent());
        else if (!on) fill.setStroke(Math.max(1, dp(1)), Theme.border());
        FrameLayout b = buttons.get(i);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), fill, null));
        b.setElevation(dp(4));
        icons.get(i).set(item.icon, iconColor);
        TextView n = names.get(i);
        n.setTextColor(on ? Theme.accentInk() : Theme.ink());
        n.setBackground(SettingsUi.rounded(activity, on ? Theme.accent() : Theme.Rail.offFill(), 8));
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

    /** Runs the button and says what changed, because the icons have no words. */
    private void tap(Item item) {
        boolean was = item.on.get(); String tag = item.tag.get();
        item.tap.run(); changed.run();
        boolean on = item.on.get(); String now = item.tag.get();
        if (on != was) hint.show(item.label + (on ? " on" : " off"));
        else if (!now.equals(tag)) hint.show(item.label + " " + item.state.get());
    }

    /** The ring of a running task: part of the circle when the task has an end, all of it when not. */
    private final class Ring extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF arc = new RectF();
        private String status;
        private float part = -1;
        Ring() { super(activity); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); paint.setStyle(Paint.Style.STROKE); paint.setStrokeCap(Paint.Cap.ROUND); }
        void status(String now) {
            if (now.equals(status)) return;
            status = now;
            float p = TaskProgress.of(now).fraction;
            if (p != part) { part = p; invalidate(); }
        }
        @Override protected void onDraw(Canvas c) {
            float w = dp(Theme.Rail.RUN_RING_DP), half = w / 2;
            arc.set(half, half, getWidth() - half, getHeight() - half); paint.setStrokeWidth(w);
            paint.setColor(part < 0 ? Theme.accent() : Theme.Rail.linkGlow()); c.drawOval(arc, paint);
            if (part > 0) { paint.setColor(Theme.accent()); c.drawArc(arc, -90, 360 * Math.min(1, part), false, paint); }
        }
    }

    private void openMenu(int index) {
        menuFor = index; menuShape = "";
        fillMenu();
        menuRoot.animate().cancel(); menuRoot.setAlpha(0);
        menuRoot.setVisibility(View.VISIBLE); menuRoot.bringToFront();
        card.post(() -> { positionMenu(); menuRoot.animate().alpha(1).setDuration(Theme.Rail.MENU_FADE_MS).start(); });
    }

    void closeMenu() { menuFor = -1; if (menuRoot.getVisibility() != View.GONE) { menuRoot.animate().cancel(); menuRoot.setVisibility(View.GONE); } }

    /**
     * Brings the open menu up to date. This runs on every host tick (100 ms), so the rows stay and only their
     * text and switches change: a tap needs its row to live from finger down to finger up.
     */
    private void fillMenu() {
        if (menuFor < 0) return;
        Item item = items.get(menuFor);
        Menu m = item.menu.get();
        StringBuilder shape = new StringBuilder().append(menuFor).append(Theme.dark()).append(m.icon);
        for (Row row : m.rows) shape.append('|').append(row.icon).append(row.on != null).append(row.hint == null || row.hint.isEmpty());
        if (!shape.toString().equals(menuShape)) { menuShape = shape.toString(); buildMenu(item, m); }
        boolean moved = set(menuTitle, m.title) | set(menuDesc, m.desc);
        for (int i = 0; i < m.rows.size(); i++) moved |= rowViews.get(i).show(m.rows.get(i));
        if (moved && menuShowing()) card.post(this::positionMenu);
    }

    private void buildMenu(Item item, Menu m) {
        card.removeAllViews(); rowViews.clear();
        card.setBackground(SettingsUi.shape(activity, Theme.surface(), Theme.RADIUS_SHEET, Theme.border()));
        LinearLayout head = new LinearLayout(activity); head.setOrientation(LinearLayout.HORIZONTAL); head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), 0, dp(4), dp(8));
        head.addView(IconTile.view(activity, new IconTile(activity, m.icon, item.hue, 36).round().solid()), new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout words = new LinearLayout(activity); words.setOrientation(LinearLayout.VERTICAL); words.setPadding(dp(10), 0, 0, 0);
        menuTitle = new TextView(activity); menuTitle.setTextSize(Theme.Rail.MENU_TITLE_SP); menuTitle.setTypeface(Theme.medium()); menuTitle.setTextColor(Theme.ink());
        menuDesc = new TextView(activity); menuDesc.setTextSize(Theme.Rail.MENU_DESC_SP); menuDesc.setTextColor(Theme.muted());
        words.addView(menuTitle); words.addView(menuDesc);
        head.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(head);
        View rule = new View(activity); rule.setBackgroundColor(Theme.border());
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))); rl.bottomMargin = dp(4);
        card.addView(rule, rl);
        for (Row row : m.rows) { RowView v = new RowView(row, item.hue); rowViews.add(v); card.addView(v.view); }
    }

    private static boolean set(TextView v, String text) {
        String t = text == null ? "" : text;
        if (t.contentEquals(v.getText())) return false;
        v.setText(t); return true;
    }

    /** One menu row on screen. It runs the newest {@link Row} it was given. */
    private final class RowView {
        final LinearLayout view;
        private final TextView label, hint;
        private final MiniSwitch toggle;
        private Row row;
        RowView(Row first, Hue hue) {
            row = first;
            view = new LinearLayout(activity); view.setOrientation(LinearLayout.HORIZONTAL); view.setGravity(Gravity.CENTER_VERTICAL);
            view.setMinimumHeight(dp(Theme.Rail.MENU_ROW_DP)); view.setPadding(dp(6), dp(6), dp(6), dp(6));
            view.setClickable(true); view.setFocusable(true);
            view.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), null, SettingsUi.rounded(activity, 0xffffffff, Theme.RADIUS_FIELD)));
            view.addView(IconTile.view(activity, new IconTile(activity, first.icon, hue, Theme.Rail.ROW_ICON_BOX_DP)), new LinearLayout.LayoutParams(dp(Theme.Rail.ROW_ICON_BOX_DP), dp(Theme.Rail.ROW_ICON_BOX_DP)));
            LinearLayout words = new LinearLayout(activity); words.setOrientation(LinearLayout.VERTICAL); words.setPadding(dp(10), 0, dp(8), 0);
            label = new TextView(activity); label.setTextSize(Theme.Rail.ROW_LABEL_SP); label.setTextColor(Theme.ink()); label.setTypeface(Theme.medium());
            hint = new TextView(activity); hint.setTextSize(Theme.Rail.ROW_HINT_SP); hint.setTextColor(Theme.muted());
            hint.setMaxLines(2); hint.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(label); if (first.hint != null && !first.hint.isEmpty()) words.addView(hint);
            view.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
            if (first.on != null) {
                toggle = new MiniSwitch(first.on.get());
                view.addView(toggle, new LinearLayout.LayoutParams(dp(Toggle.WIDTH_DP), dp(Toggle.HEIGHT_DP)));
                view.setOnClickListener(v -> { row.run.run(); changed.run(); fillMenu(); });
            } else {
                toggle = null;
                view.addView(new RailIcon(activity, "chev", Theme.faint()), new LinearLayout.LayoutParams(dp(16), dp(16)));
                view.setOnClickListener(v -> { Runnable run = row.run; closeMenu(); run.run(); changed.run(); });
            }
        }
        /** Shows the newest values; true when a text changed, so the menu may need a new height. */
        boolean show(Row now) {
            row = now;
            boolean moved = set(label, now.label) | set(hint, now.hint);
            if (toggle != null) toggle.set(now.on.get());
            String state = toggle == null ? "" : toggle.on ? ", on" : ", off", say = now.label + state + ". " + (now.hint == null ? "" : now.hint);
            if (!say.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) view.setContentDescription(say);
            return moved;
        }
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
        float bs = b.getWidth() * deck.getScaleX(), x, y;
        if (vertical) { x = bx + bs + gap + cw <= safe.right ? bx + bs + gap : bx - gap - cw; y = by - dp(8); }
        else { x = bx - dp(8); y = by + bs + gap + ch <= safe.bottom ? by + bs + gap : by - gap - ch; }
        viewport.setX(UiViewportPolicy.clamp(x, safe.left, safe.right, cw));
        viewport.setY(UiViewportPolicy.clamp(y, safe.top, safe.bottom, ch));
    }

    void destroy() {
        closeMenu();
        for (View b : buttons) b.animate().cancel();
        if (menuRoot.getParent() instanceof ViewGroup) ((ViewGroup) menuRoot.getParent()).removeView(menuRoot);
        if (deck.getParent() instanceof ViewGroup) ((ViewGroup) deck.getParent()).removeView(deck);
    }

    private final class MiniSwitch extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private boolean on;
        MiniSwitch(boolean on) { super(activity); this.on = on; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        void set(boolean now) { if (on != now) { on = now; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth();
            track.set(0, 0, w, h);
            Toggle.draw(c, track, on, true, true, on ? w - h / 2f : h / 2f, paint);
        }
    }

    private int dp(float x) { return Theme.dp(activity, x); }
}
