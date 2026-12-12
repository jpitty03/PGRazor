package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Compact vertical icon+text quick menu toggled by the R launcher (PGSharp-style).
 * Icons are the shared {@link MenuIcon} glyphs, also used by the settings home screen. Theme and the
 * walking-speed caption follow {@link Control}; map/autowalk/location actions are delegated
 * to the host through {@link Listener} so map handling is never duplicated here.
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
        /** Shows or hides the PGRazor HUD. */
        void onHudVisibilityChanged(boolean visible);
    }

    static final int MAP = MenuIcon.MAP, WALK = MenuIcon.WALK, AUTOWALK = MenuIcon.AUTOWALK, FEEDS = MenuIcon.FEEDS, FAVORITES = MenuIcon.FAVORITES, TELEPORT = MenuIcon.TELEPORT,
        ACCOUNTS = MenuIcon.ACCOUNTS, SETTINGS = MenuIcon.SETTINGS, EVENTS = MenuIcon.EVENTS, AUTOMATION = MenuIcon.AUTOMATION, HIDE = MenuIcon.HIDE, ROUTES = MenuIcon.ROUTES, RESEARCH = MenuIcon.RESEARCH;

    // Append-only order: persisted visibility bits must not follow icon IDs (some are shared).
    static final String[] CUSTOMIZABLE = {"Map", "Walking speed", "Autowalk", "In-game Routes", "Feeds", "Favorites", "Hotspots", "Teleport", "Switch account", "Events", "Automation", "Research", "HUD", "Auto throw", "Game map tap", "Send & Open Gifts", "Catch only shinies", "Transfer catches", "Mini window"};
    private static final int AUTO_THROW_BIT = 8192, MAP_TAP_BIT = 16384, GIFTS_BIT = 32768, SHINY_ONLY_BIT = 65536, AUTO_TRANSFER_BIT = 131072, PIP_BIT = 262144;
    /** Entries that walk or teleport: dimmed, with a hint instead of their action, while Location spoofing is off. */
    private static final int SPOOFING_BITS = 2 | 4 | 8 | 32 | 64 | 128 | 16384;
    private boolean dimmed;
    private static final String[] MAP_TAP_LABELS = {"Off", "Walk", "Teleport", "Walk / double tap teleport"};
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
    private Switch hudSwitch;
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
        row(MAP, "Map", true, listener::onMap, 1);
        row(WALK, "Walk", true, this::onWalk, 2);
        row(AUTOWALK, "Autowalk", true, listener::onAutoWalk, 4);
        row(ROUTES, "In-game Routes", true, listener::onGameRoutes, 8);
        row(FEEDS, "Feeds", true, listener::onFeeds, 16);
        row(FAVORITES, "Favorites", true, listener::onFavorites, 32);
        row(MAP, "Hotspots", true, listener::onHotspots, 64);
        row(TELEPORT, "Teleport", true, listener::onTeleport, 128);
        row(ACCOUNTS, "Switch account", true, listener::onAccounts, 256);
        row(EVENTS, "Events", true, () -> dev.pgrazor.events.EventPanel.showSelector(activity, Control.darkTheme()), 512);
        row(AUTOMATION, "Automation", true, () -> AutomationPanel.show(activity), 1024);
        row(RESEARCH, "Research", true, () -> ResearchSettings.show(activity), 2048);
        row(HIDE, "HUD", true, null, 4096);
        LinearLayout throwRow = (LinearLayout) row(MenuIcon.CATCH, "Auto throw", true, () -> {
            Control.setAutoThrow(!Control.autoThrow()); updateControls();
        }, AUTO_THROW_BIT);
        autoThrowLabel = (TextView) throwRow.getChildAt(1);
        LinearLayout tapRow = (LinearLayout) row(MAP, "Game map tap", true, () -> {
            Control.setMapTapMode((Control.mapTapMode()+1)%MAP_TAP_LABELS.length); updateControls();
        }, MAP_TAP_BIT);
        mapTapLabel = (TextView) tapRow.getChildAt(1);
        row(MenuIcon.BOX, "Send & Open Gifts", true, () -> GiftBatchDialog.show(activity), GIFTS_BIT);
        // The VGP+ "Catch only shinies" option; it stays open like the other toggles.
        LinearLayout shinyRow = (LinearLayout) row(MenuIcon.CATCH, "Only shinies", true, () -> {
            SmartCatchSettings.setShinyOnly(!SmartCatchSettings.shinyOnly()); updateControls();
        }, SHINY_ONLY_BIT);
        shinyOnlyLabel = (TextView) shinyRow.getChildAt(1);
        // The Pokémon & Transfer "Transfer new catches" switch (not item cleanup); it stays open like the other toggles.
        LinearLayout transferRow = (LinearLayout) row(MenuIcon.BAG, "Transfer catches", true, () -> {
            Control.setAutoTransferEnabled(!Control.autoTransferEnabled()); updateControls();
        }, AUTO_TRANSFER_BIT);
        autoTransferLabel = (TextView) transferRow.getChildAt(1);
        // The game in Android's picture-in-picture window; its expand button brings it back.
        row(MenuIcon.PIP, "Mini window", true, () -> { hide(); PipMode.enter(activity); }, PIP_BIT);
        row(SETTINGS, "Settings", true, listener::onSettings, 0);
        arrange();
        viewport=new ScrollView(activity);viewport.setFillViewport(false);
        viewport.addView(card,new ScrollView.LayoutParams(-1,-2));
        root.addView(viewport,new FrameLayout.LayoutParams(dp(cardWidth()),-2));
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(isShowing()&&(r-l!=or-ol||b-t!=ob-ot))position();});
        root.setOnApplyWindowInsetsListener((v,insets)->{if(isShowing())viewport.post(this::position);return insets;});

        parent.addView(root, new FrameLayout.LayoutParams(-1, -1));
        root.setVisibility(View.GONE);
        applyTheme();
    }

    private View row(int kind, String label, boolean enabled, Runnable action, int visibilityBit) {
        LinearLayout r = new LinearLayout(activity); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL); r.setMinimumHeight(dp(SettingsUi.rowMinHeight(activity))); r.setPadding(dp(12), dp(4), dp(14), dp(4));
        MenuIcon icon = new MenuIcon(activity, kind); icon.disabled = !enabled;
        r.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = SettingsUi.text(activity, label, (int)SettingsUi.TYPE_BODY, SettingsUi.ink());
        t.setLineSpacing(0, 1.2f); t.setMaxLines(2); t.setEllipsize(android.text.TextUtils.TruncateAt.END); t.setPadding(dp(12), 0, dp(8), 0);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1f);
        if (kind == WALK) {
            TextView speed = SettingsUi.text(activity, null, (int)SettingsUi.TYPE_META, SettingsUi.accent());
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
        if (visibilityBit == 4096) {
            hudSwitch = new Switch(activity);
            hudSwitch.setContentDescription("Show PGRazor HUD");
            hudSwitch.setChecked(!Control.overlaysHidden());
            SettingsUi.styleTree(activity, hudSwitch);
            hudSwitch.setOnCheckedChangeListener((button, checked) -> {
                button.setContentDescription(checked ? "Hide PGRazor HUD" : "Show PGRazor HUD");
                boolean visible = !Control.overlaysHidden();
                if (checked == visible) return;
                listener.onHudVisibilityChanged(checked);
            });
            r.addView(hudSwitch, new LinearLayout.LayoutParams(-2, -2));
            r.setClickable(true); r.setFocusable(true);
            r.setBackground(new RippleDrawable(ColorStateList.valueOf(SettingsUi.rippleColor()), null,
                SettingsUi.rounded(activity, 0xffffffff, 8)));
            r.setOnClickListener(v -> hudSwitch.setChecked(!hudSwitch.isChecked()));
        } else if (enabled && action != null) {
            r.setClickable(true); r.setFocusable(true);
            r.setBackground(new RippleDrawable(ColorStateList.valueOf(SettingsUi.rippleColor()), null, SettingsUi.rounded(activity, 0xffffffff, 8)));
            r.setOnClickListener(v -> {if((visibilityBit&SPOOFING_BITS)!=0&&!Control.desiredEnabled()){android.widget.Toast.makeText(activity,Control.NEEDS_SPOOFING,android.widget.Toast.LENGTH_SHORT).show();return;}if(kind!=WALK&&visibilityBit!=AUTO_THROW_BIT&&visibilityBit!=MAP_TAP_BIT&&visibilityBit!=SHINY_ONLY_BIT&&visibilityBit!=AUTO_TRANSFER_BIT)hide();action.run();});
        }
        rows.add(r); visibilityBits.add(visibilityBit);
        rowIcons.add(icon); rowLabels.add(t); rowEnabled.add(enabled);
        return r;
    }

    private void onWalk() {
        listener.onCycleWalkSpeed();
        updateWalk();
        // Keep the menu open so the user can keep cycling the speed quickly.
    }
    private void updateWalk() {
        if (walkLabel == null) return;
        String text = String.format(Locale.US, "%.1f km/h", Control.engine.speedKmh);
        if (!text.contentEquals(walkLabel.getText())) walkLabel.setText(text);
    }

    private void updateControls() {
        boolean hudVisible = !Control.overlaysHidden();
        if (hudSwitch != null && hudSwitch.isChecked() != hudVisible) hudSwitch.setChecked(hudVisible);
        if (hudSwitch != null) hudSwitch.setContentDescription(hudVisible ? "Hide PGRazor HUD" : "Show PGRazor HUD");
        boolean dim=!Control.desiredEnabled();
        if(dim!=dimmed){dimmed=dim;for(int i=0;i<rows.size();i++)if((visibilityBits.get(i)&SPOOFING_BITS)!=0)rows.get(i).setAlpha(dim?0.45f:1f);}
        String throwing = "Auto throw: " + (Control.autoThrow() ? "On" : "Off");
        String tapping = "Map tap: " + MAP_TAP_LABELS[Control.mapTapMode()];
        String shinies = "Only shinies: " + (SmartCatchSettings.shinyOnly() ? "On" : "Off");
        String transfer = "Transfer catches: " + (Control.autoTransferEnabled() ? "On" : "Off");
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

    private void updateVisibility() {
        if(arrange()&&isShowing())card.post(this::position);
        int hidden=Control.quickMenuHidden();if(hidden==appliedHidden)return;
        appliedHidden=hidden;
        for(int i=0;i<rows.size();i++)rows.get(i).setVisibility((hidden&visibilityBits.get(i))==0?View.VISIBLE:View.GONE);
        if(isShowing())card.post(this::position);
    }
    public void onRefresh() { if (isShowing()) {updateVisibility();updateWalk();updateControls();} }
    public void applyScale(float scale){viewport.setPivotX(0);viewport.setPivotY(0);viewport.setScaleX(scale);viewport.setScaleY(scale);if(isShowing())card.post(this::position);}
    public boolean isShowing() { return root.getVisibility() == View.VISIBLE; }
    public void toggle() { if (isShowing()) hide(); else show(); }
    public void hide() { root.setVisibility(View.GONE); }
    public void show() {
        updateVisibility();
        updateWalk();
        updateControls();
        root.setVisibility(View.VISIBLE); root.bringToFront();
        card.post(this::position);
    }
    private void position() {
        if(root.getWidth()<=0||root.getHeight()<=0)return;
        android.graphics.Rect safe=UiViewport.bounds(root);
        int margin=dp(8);safe.inset(Math.min(margin,safe.width()/4),Math.min(margin,safe.height()/4));
        float scale=Math.max(.01f,viewport.getScaleX());
        int width=UiViewportPolicy.menuExtent(dp(cardWidth()),safe.width(),scale);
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
        if (root.getParent() instanceof ViewGroup) ((ViewGroup) root.getParent()).removeView(root);
    }

    public void applyTheme() {
        card.setBackground(SettingsUi.shape(activity, SettingsUi.overlaySurface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        card.setDividerDrawable(SettingsUi.hairline(activity));
        for (int i = 0; i < rowLabels.size(); i++) {
            rowLabels.get(i).setTextColor(rowEnabled.get(i) ? SettingsUi.ink() : SettingsUi.muted());
            rowIcons.get(i).invalidate();
        }
        if (hudSwitch != null) SettingsUi.styleTree(activity, hudSwitch);
        if (walkLabel != null) walkLabel.setTextColor(SettingsUi.accent());
    }

    private int dp(float x) { return Math.round(x * activity.getResources().getDisplayMetrics().density); }
}
