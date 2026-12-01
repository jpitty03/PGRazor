package dev.pgrazor;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Compact vertical quick menu toggled by the R launcher (PGSharp-style). The menu is always a
 * single vertical column: labels are the default, and icons-only narrows the same card to a slim
 * centred glyph bar ({@link Control#quickMenuIconsOnly()}). Icons are the shared {@link MenuIcon}
 * glyphs, also used by the settings home screen. Theme and the walking-speed caption follow
 * {@link Control}; map/autowalk/location actions are delegated to the host through {@link Listener}
 * so map handling is never duplicated here.
 */
public final class QuickMenu {
    public interface Listener {
        void onMap();
        /** Cycles the walk speed and returns the new value (km/h); the caption refreshes from it. */
        double onCycleWalkSpeed();
        void onAutoWalk();
        void onGameRoutes();
        void onFeeds();
        void onFavorites();
        void onHotspots();
        void onTeleport();
        void onAccounts();
        void onSettings();
        /** Asks to hide every PGRazor overlay (three fingers on screen show them again). */
        void onHideOverlays();
    }

    static final int MAP = MenuIcon.MAP, WALK = MenuIcon.WALK, AUTOWALK = MenuIcon.AUTOWALK, FEEDS = MenuIcon.FEEDS, FAVORITES = MenuIcon.FAVORITES, TELEPORT = MenuIcon.TELEPORT,
        ACCOUNTS = MenuIcon.ACCOUNTS, SETTINGS = MenuIcon.SETTINGS, EVENTS = MenuIcon.EVENTS, AUTOMATION = MenuIcon.AUTOMATION, HIDE = MenuIcon.HIDE, ROUTES = MenuIcon.ROUTES, RESEARCH = MenuIcon.RESEARCH;

    // Append-only order: persisted visibility bits must not follow icon IDs (some are shared).
    static final String[] CUSTOMIZABLE = {"Map", "Walking speed", "Autowalk", "In-game Routes", "Feeds", "Favorites", "Hotspots", "Teleport", "Switch account", "Events", "Automation", "Research", "Hide overlay"};

    /** The glyph for each {@link #CUSTOMIZABLE} entry, in the same order. */
    static int iconFor(int index) {
        switch (index) {
            case 0: return MAP;
            case 1: return WALK;
            case 2: return AUTOWALK;
            case 3: return ROUTES;
            case 4: return FEEDS;
            case 5: return FAVORITES;
            case 6: return MAP; // Hotspots share the map glyph.
            case 7: return TELEPORT;
            case 8: return ACCOUNTS;
            case 9: return EVENTS;
            case 10: return AUTOMATION;
            case 11: return RESEARCH;
            case 12: return HIDE;
            default: return MAP;
        }
    }

    /** One row of the vertical menu, kept so the display mode can be switched without rebuilding. */
    private static final class Row {
        final LinearLayout view;
        final View labelContainer;
        final TextView label, speed;
        final MenuIcon icon;
        final String name;
        final boolean enabled;
        Row(LinearLayout view, View labelContainer, TextView label, TextView speed, MenuIcon icon, String name, boolean enabled) {
            this.view = view; this.labelContainer = labelContainer; this.label = label; this.speed = speed; this.icon = icon; this.name = name; this.enabled = enabled;
        }
    }

    private final List<Row> rows = new ArrayList<>();
    private final List<Integer> visibilityBits = new ArrayList<>();
    private int appliedHidden = -1;
    private boolean modeApplied, appliedIconsOnly;
    private final Activity activity;
    private final Listener listener;
    private final View anchor;
    private final FrameLayout root;
    private final LinearLayout card;
    private final ScrollView viewport;
    private TextView walkLabel, walkSpeed;
    private final Handler toastHandler = new Handler(Looper.getMainLooper());
    private final TextView walkPill;
    private final Runnable walkPillHide = this::hideWalkPill;

    /** Compact on phones, a little wider on tablets so the same rows keep their single-line shape. */
    private int cardWidth() {
        switch (SettingsUi.width(activity)) {
            case COMPACT: return 200;
            case MEDIUM:
            case EXPANDED: return 248;
            default: return 220;
        }
    }
    /** Shared glyph size in both display modes; labels and icons-only use the same icons. */
    private static final int ICON_DP = 24;
    /** Icons-only sidebar: a 24 dp glyph with an even, slim gutter either side. */
    private static final int ICON_BAR_DP = 48;
    /** Icons-only rows stay compact; labels need the taller shared row height for text. */
    private static final int ICON_ROW_DP = 44;
    private int menuWidthDp() { return Control.quickMenuIconsOnly() ? ICON_BAR_DP : cardWidth(); }

    public QuickMenu(Activity activity, ViewGroup parent, View anchor, Listener listener) {
        this.activity = activity; this.anchor = anchor; this.listener = listener;
        root = new FrameLayout(activity);
        // A transparent scrim catches outside taps to dismiss without dimming the game.
        View scrim = new View(activity); scrim.setClickable(true); scrim.setOnClickListener(v -> hide());
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        card = new LinearLayout(activity); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, dp(6), 0, dp(6)); card.setElevation(dp(12));
        card.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        card.setDividerDrawable(SettingsUi.hairline(activity));
        card.setDividerPadding(dp(12));
        card.addView(row(MAP, "Map", true, listener::onMap, 1));
        LinearLayout walkRow = (LinearLayout) row(WALK, "Walking speed", true, this::onWalk, 2); walkLabel = walkSpeed;
        card.addView(walkRow);
        card.addView(row(AUTOWALK, "Autowalk", true, listener::onAutoWalk, 4));
        card.addView(row(ROUTES, "In-game Routes", true, listener::onGameRoutes, 8));
        card.addView(row(FEEDS, "Feeds", true, listener::onFeeds, 16));
        card.addView(row(FAVORITES, "Favorites", true, listener::onFavorites, 32));
        card.addView(row(MAP, "Hotspots", true, listener::onHotspots, 64));
        card.addView(row(TELEPORT, "Teleport", true, listener::onTeleport, 128));
        card.addView(row(ACCOUNTS, "Switch account", true, listener::onAccounts, 256));
        card.addView(row(EVENTS, "Events", true, () -> dev.pgrazor.events.EventPanel.showSelector(activity, Control.darkTheme()), 512));
        card.addView(row(AUTOMATION, "Automation", true, () -> AutomationPanel.show(activity), 1024));
        card.addView(row(RESEARCH, "Research", true, () -> ResearchSettings.show(activity), 2048));
        card.addView(row(HIDE, "Hide overlay", true, listener::onHideOverlays, 4096));
        card.addView(row(SETTINGS, "Settings", true, listener::onSettings, 0));
        viewport=new ScrollView(activity);viewport.setFillViewport(false);
        viewport.addView(card,new ScrollView.LayoutParams(-1,-2));
        root.addView(viewport,new FrameLayout.LayoutParams(dp(menuWidthDp()),-2));

        // A transient speed pill in the overlay itself: a system Toast queues behind the previous
        // one and can render blank when replaced quickly, so rapid taps would lag or flicker.
        walkPill = SettingsUi.text(activity, "", (int) SettingsUi.TYPE_BODY, SettingsUi.ink());
        walkPill.setGravity(Gravity.CENTER);
        walkPill.setTypeface(SettingsUi.medium());
        walkPill.setPadding(dp(16), dp(9), dp(16), dp(9));
        walkPill.setBackground(SettingsUi.shape(activity, SettingsUi.surface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        walkPill.setElevation(dp(12));
        walkPill.setVisibility(View.GONE);
        walkPill.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        FrameLayout.LayoutParams pill = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pill.bottomMargin = dp(96);
        root.addView(walkPill, pill);

        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(isShowing()&&(r-l!=or-ol||b-t!=ob-ot))position();});
        root.setOnApplyWindowInsetsListener((v,insets)->{if(isShowing())viewport.post(this::position);return insets;});

        parent.addView(root, new FrameLayout.LayoutParams(-1, -1));
        root.setVisibility(View.GONE);
        applyTheme();
    }

    private View row(int kind, String label, boolean enabled, Runnable action, int visibilityBit) {
        LinearLayout r = new LinearLayout(activity); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL); r.setMinimumHeight(dp(SettingsUi.rowMinHeight(activity))); r.setPadding(dp(12), dp(4), dp(14), dp(4));
        r.setContentDescription(label);
        MenuIcon icon = new MenuIcon(activity, kind); icon.disabled = !enabled;
        r.addView(icon, new LinearLayout.LayoutParams(dp(ICON_DP), dp(ICON_DP)));
        TextView t = SettingsUi.text(activity, label, (int)SettingsUi.TYPE_BODY, enabled ? SettingsUi.ink() : SettingsUi.muted());
        t.setLineSpacing(0, 1.2f); t.setMaxLines(2); t.setEllipsize(android.text.TextUtils.TruncateAt.END); t.setPadding(dp(12), 0, dp(8), 0);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1f);
        TextView speed = null; View labelContainer = t;
        if (kind == WALK) {
            speed = SettingsUi.text(activity, null, (int)SettingsUi.TYPE_META, SettingsUi.accent());
            speed.setTypeface(SettingsUi.mono()); speed.setGravity(Gravity.CENTER_VERTICAL); walkSpeed = speed;
            // At a large font scale the speed readout would squeeze the label into a single letter;
            // give it its own line instead of truncating either value.
            android.content.res.Configuration config = activity.getResources().getConfiguration();
            if (config.screenWidthDp < 600 && config.fontScale > 1.3f) {
                LinearLayout column = new LinearLayout(activity); column.setOrientation(LinearLayout.VERTICAL);
                column.addView(t, new LinearLayout.LayoutParams(-1, -2));
                column.addView(speed, new LinearLayout.LayoutParams(-1, -2));
                r.addView(column, labelParams); labelContainer = column;
            } else {
                r.addView(t, labelParams);
                r.addView(speed, new LinearLayout.LayoutParams(-2, -2));
            }
        } else {
            r.addView(t, labelParams);
        }
        if (enabled && action != null) {
            r.setClickable(true); r.setFocusable(true);
            r.setBackground(new RippleDrawable(ColorStateList.valueOf(SettingsUi.rippleColor()), null, SettingsUi.rounded(activity, 0xffffffff, 8)));
            r.setOnClickListener(v -> {if(kind!=WALK)hide();action.run();});
        }
        rows.add(new Row(r, labelContainer, t, speed, icon, label, enabled));
        visibilityBits.add(visibilityBit);
        return r;
    }

    /**
     * Applies the persisted display mode. Labels keep the wide rows; icons-only turns the same rows
     * into a slim centred icon column: label space is removed, rows shorten, the card narrows to the
     * glyph plus its gutter, and the hairlines span the full width. The name stays as a tooltip.
     */
    private void applyMode() {
        boolean iconsOnly = Control.quickMenuIconsOnly();
        if (modeApplied && iconsOnly == appliedIconsOnly) return;
        modeApplied = true; appliedIconsOnly = iconsOnly;
        int rowHeight = iconsOnly ? ICON_ROW_DP : SettingsUi.rowMinHeight(activity);
        card.setPadding(0, iconsOnly ? 0 : dp(6), 0, iconsOnly ? 0 : dp(6));
        card.setDividerPadding(iconsOnly ? 0 : dp(12));
        viewport.setVerticalScrollBarEnabled(!iconsOnly);
        for (Row row : rows) {
            row.labelContainer.setVisibility(iconsOnly ? View.GONE : View.VISIBLE);
            if (row.speed != null) row.speed.setVisibility(iconsOnly ? View.GONE : View.VISIBLE);
            row.view.setMinimumHeight(dp(rowHeight));
            if (iconsOnly) {
                row.view.setGravity(Gravity.CENTER);
                row.view.setPadding(0, 0, 0, 0);
                row.view.setTooltipText(row.name);
            } else {
                row.view.setGravity(Gravity.CENTER_VERTICAL);
                row.view.setPadding(dp(12), dp(4), dp(14), dp(4));
                row.view.setTooltipText(null);
            }
        }
        if (isShowing()) card.post(this::position);
    }

    private void onWalk() {
        double speed = listener.onCycleWalkSpeed();
        updateWalk();
        // With no labels the speed has nowhere to sit, so the cycle reports itself once.
        if (Control.quickMenuIconsOnly()) {
            showWalkPill(speed == 0 ? "Walk paused" : String.format(Locale.US, "Walk %.1f km/h", speed));
        }
        // Keep the menu open so the user can keep cycling the speed quickly.
    }
    /** Shows the speed at once and replaces it in place on the next tap, with no toast queue. */
    private void showWalkPill(String text) {
        toastHandler.removeCallbacks(walkPillHide);
        walkPill.setText(text);
        walkPill.setVisibility(View.VISIBLE);
        walkPill.bringToFront();
        toastHandler.postDelayed(walkPillHide, 800);
    }
    private void hideWalkPill() { walkPill.setVisibility(View.GONE); }
    private void updateWalk() {
        if (walkLabel == null) return;
        String text = String.format(Locale.US, "%.1f km/h", Control.engine.speedKmh);
        if (!text.contentEquals(walkLabel.getText())) walkLabel.setText(text);
    }

    private void updateVisibility() {
        int hidden=Control.quickMenuHidden();if(hidden==appliedHidden)return;
        appliedHidden=hidden;
        for(int i=0;i<rows.size();i++)rows.get(i).view.setVisibility((hidden&visibilityBits.get(i))==0?View.VISIBLE:View.GONE);
        if(isShowing())card.post(this::position);
    }
    public void onRefresh() { applyMode(); if (isShowing()) {updateVisibility();updateWalk();} }
    public void applyScale(float scale){viewport.setPivotX(0);viewport.setPivotY(0);viewport.setScaleX(scale);viewport.setScaleY(scale);if(isShowing())card.post(this::position);}
    public boolean isShowing() { return root.getVisibility() == View.VISIBLE; }
    public void toggle() { if (isShowing()) hide(); else show(); }
    public void hide() { toastHandler.removeCallbacks(walkPillHide); walkPill.setVisibility(View.GONE); root.setVisibility(View.GONE); }
    public void show() {
        applyMode();
        updateVisibility();
        updateWalk();
        toastHandler.removeCallbacks(walkPillHide); walkPill.setVisibility(View.GONE);
        root.setVisibility(View.VISIBLE); root.bringToFront();
        card.post(this::position);
    }
    private void position() {
        if(root.getWidth()<=0||root.getHeight()<=0)return;
        android.graphics.Rect safe=UiViewport.bounds(root);
        int margin=dp(8);safe.inset(Math.min(margin,safe.width()/4),Math.min(margin,safe.height()/4));
        float scale=Math.max(.01f,viewport.getScaleX());
        int width=UiViewportPolicy.menuExtent(dp(menuWidthDp()),safe.width(),scale);
        card.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        // Keep some of the game visible and let the viewport scroll the rest; it is a menu, not a sheet.
        int height=Math.min(UiViewportPolicy.menuExtent(card.getMeasuredHeight(),safe.height(),scale),
            Math.max(1,Math.round(safe.height()*0.82f/scale)));
        ViewGroup.LayoutParams lp=viewport.getLayoutParams();
        if(lp.width!=width||lp.height!=height){lp.width=width;lp.height=height;viewport.setLayoutParams(lp);}
        int cw=Math.round(width*scale),ch=Math.round(height*scale),gap=dp(8);
        float x=anchor.getX(),y=anchor.getY()+OverlayDrag.visualHeight(anchor)+gap;
        if(y+ch>safe.bottom)y=anchor.getY()-ch-gap;
        viewport.setX(UiViewportPolicy.clamp(x,safe.left,safe.right,cw));
        viewport.setY(UiViewportPolicy.clamp(y,safe.top,safe.bottom,ch));
    }
    public void destroy() {
        hide();
        toastHandler.removeCallbacks(walkPillHide);
        if (root.getParent() instanceof ViewGroup) ((ViewGroup) root.getParent()).removeView(root);
    }

    public void applyTheme() {
        card.setBackground(SettingsUi.shape(activity, SettingsUi.surface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        card.setDividerDrawable(SettingsUi.hairline(activity));
        walkPill.setTextColor(SettingsUi.ink());
        walkPill.setBackground(SettingsUi.shape(activity, SettingsUi.surface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        for (Row row : rows) {
            row.label.setTextColor(row.enabled ? SettingsUi.ink() : SettingsUi.muted());
            row.icon.invalidate();
        }
        if (walkLabel != null) walkLabel.setTextColor(SettingsUi.accent());
    }

    private int dp(float x) { return Math.round(x * activity.getResources().getDisplayMetrics().density); }
}
