package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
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
    static final String[] CUSTOMIZABLE = {"Map", "Walking speed", "Autowalk", "In-game Routes", "Feeds", "Favorites", "Hotspots", "Teleport", "Switch account", "Events", "Automation", "Research", "Hide overlay", "Auto throw", "Game map tap", "Send & Open Gifts", "Catch only shinies", "Transfer catches", "Mini window"};
    /** The glyph for each entry, in {@link #CUSTOMIZABLE} order; the rows and the settings list share it. */
    static final int[] ENTRY_ICONS = {MAP, WALK, AUTOWALK, ROUTES, FEEDS, FAVORITES, MAP, TELEPORT, ACCOUNTS, EVENTS,
        AUTOMATION, RESEARCH, HIDE, MenuIcon.CATCH, MAP, MenuIcon.BOX, MenuIcon.CATCH, MenuIcon.BAG, MenuIcon.PIP};
    private static final int AUTO_THROW_BIT = 8192, MAP_TAP_BIT = 16384, GIFTS_BIT = 32768, SHINY_ONLY_BIT = 65536, AUTO_TRANSFER_BIT = 131072, PIP_BIT = 262144;
    /** Entries that walk or teleport: dimmed, with a hint instead of their action, while Location spoofing is off. */
    private static final int SPOOFING_BITS = 2 | 4 | 8 | 32 | 64 | 128 | 16384;
    private boolean dimmed;
    private static final String[] MAP_TAP_LABELS = {"Off", "Walk", "Teleport", "Walk / double tap teleport"};
    /** The glyph for each {@link #CUSTOMIZABLE} entry, in the same order. */
    static int iconFor(int index) {
        return index >= 0 && index < ENTRY_ICONS.length ? ENTRY_ICONS[index] : SETTINGS;
    }
    private final List<View> rows = new ArrayList<>();
    private final List<Integer> visibilityBits = new ArrayList<>();
    private int appliedHidden = -1;
    private int[] appliedOrder;
    private final Activity activity;
    private final Listener listener;
    private final View anchor;
    private final FrameLayout root;
    private final LinearLayout card;
    private final ScrollView viewport;
    private TextView walkLabel, autoThrowLabel, mapTapLabel, shinyOnlyLabel, autoTransferLabel;
    private final List<TextView> rowLabels = new ArrayList<>();
    private final List<MenuIcon> rowIcons = new ArrayList<>();
    private final List<Boolean> rowEnabled = new ArrayList<>();
    /** Compact on phones, a little wider on tablets so the same rows keep their single-line shape. */
    private int cardWidth() {
        switch (SettingsUi.width(activity)) {
            case COMPACT: return 200;
            case MEDIUM:
            case EXPANDED: return 248;
            default: return 220;
        }
    }
    /** The live walk speed per row; null for every row except Walking speed. */
    private final List<TextView> rowSpeeds = new ArrayList<>();
    private final List<String> rowNames = new ArrayList<>();
    /** Shared glyph size in both display modes; labels and icons-only use the same icons. */
    private static final int ICON_DP = 24;
    /** Icons-only sidebar: a 24 dp glyph with an even 12 dp gutter either side. */
    private static final int ICON_BAR_DP = 48;
    /** Icons-only rows stay compact; labels need the taller shared row height for text. */
    private static final int ICON_ROW_DP = 44;
    private boolean modeApplied, appliedIconsOnly;
    private TextView statusPill;
    private final Handler toastHandler = new Handler(Looper.getMainLooper());
    private final Runnable pillHide = this::hideStatusPill;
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
        // Rows are made in entry-ID order (CUSTOMIZABLE), then placed by the saved order in arrange().
        row(ENTRY_ICONS[0], "Map", true, listener::onMap, 1);
        row(ENTRY_ICONS[1], "Walk", true, this::onWalk, 2);
        row(ENTRY_ICONS[2], "Autowalk", true, listener::onAutoWalk, 4);
        row(ENTRY_ICONS[3], "In-game Routes", true, listener::onGameRoutes, 8);
        row(ENTRY_ICONS[4], "Feeds", true, listener::onFeeds, 16);
        row(ENTRY_ICONS[5], "Favorites", true, listener::onFavorites, 32);
        row(ENTRY_ICONS[6], "Hotspots", true, listener::onHotspots, 64);
        row(ENTRY_ICONS[7], "Teleport", true, listener::onTeleport, 128);
        row(ENTRY_ICONS[8], "Switch account", true, listener::onAccounts, 256);
        row(ENTRY_ICONS[9], "Events", true, () -> dev.pgrazor.events.EventPanel.showSelector(activity, Control.darkTheme()), 512);
        row(ENTRY_ICONS[10], "Automation", true, () -> AutomationPanel.show(activity), 1024);
        row(ENTRY_ICONS[11], "Research", true, () -> ResearchSettings.show(activity), 2048);
        row(ENTRY_ICONS[12], "Hide overlay", true, listener::onHideOverlays, 4096);
        LinearLayout throwRow = (LinearLayout) row(ENTRY_ICONS[13], "Auto throw", true, () -> {
            Control.setAutoThrow(!Control.autoThrow()); updateControls(); announce(autoThrowStatus());
        }, AUTO_THROW_BIT);
        autoThrowLabel = (TextView) throwRow.getChildAt(1);
        LinearLayout tapRow = (LinearLayout) row(ENTRY_ICONS[14], "Game map tap", true, () -> {
            Control.setMapTapMode((Control.mapTapMode()+1)%MAP_TAP_LABELS.length); updateControls(); announce(mapTapStatus());
        }, MAP_TAP_BIT);
        mapTapLabel = (TextView) tapRow.getChildAt(1);
        row(ENTRY_ICONS[15], "Send & Open Gifts", true, () -> GiftBatchDialog.show(activity), GIFTS_BIT);
        // The VGP+ "Catch only shinies" option; it stays open like the other toggles.
        LinearLayout shinyRow = (LinearLayout) row(ENTRY_ICONS[16], "Only shinies", true, () -> {
            SmartCatchSettings.setShinyOnly(!SmartCatchSettings.shinyOnly()); updateControls(); announce(shinyStatus());
        }, SHINY_ONLY_BIT);
        shinyOnlyLabel = (TextView) shinyRow.getChildAt(1);
        // The Pokémon & Transfer "Transfer new catches" switch (not item cleanup); it stays open like the other toggles.
        LinearLayout transferRow = (LinearLayout) row(ENTRY_ICONS[17], "Transfer catches", true, () -> {
            Control.setAutoTransferEnabled(!Control.autoTransferEnabled()); updateControls(); announce(transferStatus());
        }, AUTO_TRANSFER_BIT);
        autoTransferLabel = (TextView) transferRow.getChildAt(1);
        // The game in Android's picture-in-picture window; its expand button brings it back.
        row(ENTRY_ICONS[18], "Mini window", true, () -> { hide(); PipMode.enter(activity); }, PIP_BIT);
        row(SETTINGS, "Settings", true, listener::onSettings, 0);
        arrange();
        viewport=new ScrollView(activity);viewport.setFillViewport(false);
        viewport.addView(card,new ScrollView.LayoutParams(-1,-2));
        root.addView(viewport,new FrameLayout.LayoutParams(dp(menuWidthDp()),-2));

        // A transient status pill in the overlay itself: a system Toast queues behind the previous
        // one and can render blank when replaced quickly, so rapid taps would lag or flicker. The
        // walk readout and every stateful toggle share it, since labels carry that state otherwise.
        statusPill = SettingsUi.text(activity, "", (int) SettingsUi.TYPE_BODY, SettingsUi.ink());
        statusPill.setGravity(Gravity.CENTER);
        statusPill.setTypeface(SettingsUi.medium());
        statusPill.setPadding(dp(16), dp(9), dp(16), dp(9));
        statusPill.setBackground(SettingsUi.shape(activity, SettingsUi.surface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        statusPill.setElevation(dp(12));
        statusPill.setVisibility(View.GONE);
        statusPill.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        FrameLayout.LayoutParams pill = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pill.bottomMargin = dp(96);
        root.addView(statusPill, pill);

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
        TextView t = SettingsUi.text(activity, label, (int)SettingsUi.TYPE_BODY, SettingsUi.ink());
        t.setLineSpacing(0, 1.2f); t.setMaxLines(2); t.setEllipsize(android.text.TextUtils.TruncateAt.END); t.setPadding(dp(12), 0, dp(8), 0);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1f);
        TextView speed = null;
        if (kind == WALK) {
            speed = SettingsUi.text(activity, null, (int)SettingsUi.TYPE_META, SettingsUi.accent());
            speed.setTypeface(SettingsUi.mono()); speed.setGravity(Gravity.CENTER_VERTICAL); walkLabel = speed;
            // At a large font scale the speed readout would squeeze "Walk" into a single letter;
            // give it its own line instead of truncating either value.
            android.content.res.Configuration config = activity.getResources().getConfiguration();
            if (config.screenWidthDp < 600 && config.fontScale > 1.3f) {
                LinearLayout column = new LinearLayout(activity); column.setOrientation(LinearLayout.VERTICAL);
                column.addView(t, new LinearLayout.LayoutParams(-1, -2));
                column.addView(speed, new LinearLayout.LayoutParams(-1, -2));
                r.addView(column, labelParams);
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
            r.setOnClickListener(v -> {if((visibilityBit&SPOOFING_BITS)!=0&&!Control.desiredEnabled()){android.widget.Toast.makeText(activity,Control.NEEDS_SPOOFING,android.widget.Toast.LENGTH_SHORT).show();return;}if(kind!=WALK&&visibilityBit!=AUTO_THROW_BIT&&visibilityBit!=MAP_TAP_BIT&&visibilityBit!=SHINY_ONLY_BIT&&visibilityBit!=AUTO_TRANSFER_BIT)hide();action.run();});
        }
        rows.add(r); visibilityBits.add(visibilityBit);
        rowIcons.add(icon); rowLabels.add(t); rowEnabled.add(enabled);
        rowSpeeds.add(speed); rowNames.add(label);
        return r;
    }

    private void onWalk() {
        double speed = listener.onCycleWalkSpeed();
        updateWalk();
        // With no labels the speed has nowhere to sit, so the cycle reports itself once.
        if (Control.quickMenuIconsOnly()) {
            showStatusPill(speed == 0 ? "Walk paused" : String.format(Locale.US, "Walk %.1f km/h", speed));
        }
        // Keep the menu open so the user can keep cycling the speed quickly.
    }
    /** Shows the status at once and replaces it in place on the next tap, with no toast queue. */
    private void showStatusPill(String text) {
        toastHandler.removeCallbacks(pillHide);
        statusPill.setText(text);
        statusPill.setVisibility(View.VISIBLE);
        statusPill.bringToFront();
        toastHandler.postDelayed(pillHide, 800);
    }
    private void hideStatusPill() { statusPill.setVisibility(View.GONE); }
    private void updateWalk() {
        if (walkLabel == null) return;
        String text = String.format(Locale.US, "%.1f km/h", Control.engine.speedKmh);
        if (!text.contentEquals(walkLabel.getText())) walkLabel.setText(text);
    }

    private static String autoThrowStatus() { return "Auto throw: " + (Control.autoThrow() ? "On" : "Off"); }
    private static String mapTapStatus() { return "Map tap: " + MAP_TAP_LABELS[Control.mapTapMode()]; }
    private static String shinyStatus() { return "Only shinies: " + (SmartCatchSettings.shinyOnly() ? "On" : "Off"); }
    private static String transferStatus() { return "Transfer catches: " + (Control.autoTransferEnabled() ? "On" : "Off"); }

    /**
     * Reports a toggle's new state in the shared pill, but only when labels are hidden: with labels
     * the row already carries the state, so the pill stays silent.
     */
    private void announce(String text) {
        if (Control.quickMenuIconsOnly()) showStatusPill(text);
    }

    private void updateControls() {
        boolean dim=!Control.desiredEnabled();
        if(dim!=dimmed){dimmed=dim;for(int i=0;i<rows.size();i++)if((visibilityBits.get(i)&SPOOFING_BITS)!=0)rows.get(i).setAlpha(dim?0.45f:1f);}
        String throwing = autoThrowStatus();
        String tapping = mapTapStatus();
        String shinies = shinyStatus();
        String transfer = transferStatus();
        boolean changed = !throwing.contentEquals(autoThrowLabel.getText()) || !tapping.contentEquals(mapTapLabel.getText()) || !shinies.contentEquals(shinyOnlyLabel.getText())
            || !transfer.contentEquals(autoTransferLabel.getText());
        if(!transfer.contentEquals(autoTransferLabel.getText()))autoTransferLabel.setText(transfer);
        if(!shinies.contentEquals(shinyOnlyLabel.getText()))shinyOnlyLabel.setText(shinies);
        if(!throwing.contentEquals(autoThrowLabel.getText()))autoThrowLabel.setText(throwing);
        if(!tapping.contentEquals(mapTapLabel.getText()))mapTapLabel.setText(tapping);
        if(changed && isShowing())card.post(this::position);
    }

    /** Places the entries in the saved order; Settings stays last. Returns whether anything moved. */
    private boolean arrange() {
        int[] order=Control.quickMenuOrder();
        if(java.util.Arrays.equals(order,appliedOrder))return false;
        appliedOrder=order;
        card.removeAllViews();
        for(int id:order)if(id>=0&&id<CUSTOMIZABLE.length)card.addView(rows.get(id));
        card.addView(rows.get(CUSTOMIZABLE.length));
        return true;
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
        // The viewport width is fixed when the menu is built; switching modes on a live menu has to
        // resize it too, or the slim bar keeps the label width (and labels clip on the way back).
        ViewGroup.LayoutParams bar=viewport.getLayoutParams();
        if(bar!=null&&bar.width!=dp(menuWidthDp())){bar.width=dp(menuWidthDp());viewport.setLayoutParams(bar);}
        for (int i = 0; i < rows.size(); i++) {
            LinearLayout view = (LinearLayout) rows.get(i);
            rowLabels.get(i).setVisibility(iconsOnly ? View.GONE : View.VISIBLE);
            TextView speed = rowSpeeds.get(i);
            if (speed != null) speed.setVisibility(iconsOnly ? View.GONE : View.VISIBLE);
            view.setMinimumHeight(dp(rowHeight));
            if (iconsOnly) {
                view.setGravity(Gravity.CENTER);
                view.setPadding(0, 0, 0, 0);
                view.setTooltipText(rowNames.get(i));
            } else {
                view.setGravity(Gravity.CENTER_VERTICAL);
                view.setPadding(dp(12), dp(4), dp(14), dp(4));
                view.setTooltipText(null);
            }
        }
        if (isShowing()) card.post(this::position);
    }

    private void updateVisibility() {
        if(arrange()&&isShowing())card.post(this::position);
        int hidden=Control.quickMenuHidden();if(hidden==appliedHidden)return;
        appliedHidden=hidden;
        for(int i=0;i<rows.size();i++)rows.get(i).setVisibility((hidden&visibilityBits.get(i))==0?View.VISIBLE:View.GONE);
        if(isShowing())card.post(this::position);
    }
    public void onRefresh() { applyMode(); if (isShowing()) {updateVisibility();updateWalk();updateControls();} }
    public void applyScale(float scale){viewport.setPivotX(0);viewport.setPivotY(0);viewport.setScaleX(scale);viewport.setScaleY(scale);if(isShowing())card.post(this::position);}
    public boolean isShowing() { return root.getVisibility() == View.VISIBLE; }
    public void toggle() { if (isShowing()) hide(); else show(); }
    public void hide() { toastHandler.removeCallbacks(pillHide); statusPill.setVisibility(View.GONE); root.setVisibility(View.GONE); }
    public void show() {
        applyMode();
        updateVisibility();
        updateWalk();
        updateControls();
        toastHandler.removeCallbacks(pillHide); statusPill.setVisibility(View.GONE);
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
        toastHandler.removeCallbacks(pillHide);
        if (root.getParent() instanceof ViewGroup) ((ViewGroup) root.getParent()).removeView(root);
    }

    public void applyTheme() {
        card.setBackground(SettingsUi.shape(activity, SettingsUi.surface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        card.setDividerDrawable(SettingsUi.hairline(activity));
        statusPill.setTextColor(SettingsUi.ink());
        statusPill.setBackground(SettingsUi.shape(activity, SettingsUi.surface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        for (int i = 0; i < rowLabels.size(); i++) {
            rowLabels.get(i).setTextColor(rowEnabled.get(i) ? SettingsUi.ink() : SettingsUi.muted());
            rowIcons.get(i).invalidate();
        }
        if (walkLabel != null) walkLabel.setTextColor(SettingsUi.accent());
    }

    private int dp(float x) { return Math.round(x * activity.getResources().getDisplayMetrics().density); }
}
