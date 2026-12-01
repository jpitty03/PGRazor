package dev.pgrazor;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Compact icon-only quick menu toggled by the R launcher (PGSharp-style). Icons are the shared
 * {@link MenuIcon} glyphs, also used by the settings home screen; the "Quick menu entries" list
 * shows the same glyph beside each entry, so an icon-only tile is still recognisable. Theme and the
 * walking speed follow {@link Control}; map/autowalk/location actions are delegated to the host
 * through {@link Listener} so map handling is never duplicated here.
 */
public final class QuickMenu {
    public interface Listener {
        void onMap();
        /** Cycles the walk speed and returns the new value (km/h). */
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

    /** Tiles per row: four keeps every entry on screen without a text label. */
    private static final int COLUMNS = 4;

    private static final class Entry {
        final int kind, bit;
        final String label;
        final boolean enabled;
        final Runnable action;
        Entry(int kind, String label, boolean enabled, Runnable action, int bit) {
            this.kind = kind; this.label = label; this.enabled = enabled; this.action = action; this.bit = bit;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private final List<View> tiles = new ArrayList<>();
    private final Activity activity;
    private final Listener listener;
    private final View anchor;
    private final FrameLayout root;
    private final LinearLayout card;
    private final LinearLayout grid;
    private final ScrollView viewport;
    private View walkTile;
    private Toast walkToast;
    private int appliedHidden = -1;

    /** Compact on phones, a little wider on tablets so the same tiles keep their size. */
    private int cardWidth() {
        switch (SettingsUi.width(activity)) {
            case COMPACT: return 200;
            case MEDIUM:
            case EXPANDED: return 248;
            default: return 220;
        }
    }
    private int tileSize() { return Math.max(48, (cardWidth() - 12) / COLUMNS); }

    public QuickMenu(Activity activity, ViewGroup parent, View anchor, Listener listener) {
        this.activity = activity; this.anchor = anchor; this.listener = listener;
        root = new FrameLayout(activity);
        // A transparent scrim catches outside taps to dismiss without dimming the game.
        View scrim = new View(activity); scrim.setClickable(true); scrim.setOnClickListener(v -> hide());
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        card = new LinearLayout(activity); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(6), dp(6), dp(6), dp(6)); card.setElevation(dp(12));
        grid = new LinearLayout(activity); grid.setOrientation(LinearLayout.VERTICAL);
        card.addView(grid, new LinearLayout.LayoutParams(-1, -2));

        entries.add(new Entry(MAP, "Map", true, listener::onMap, 1));
        entries.add(new Entry(WALK, "Walking speed", true, this::onWalk, 2));
        entries.add(new Entry(AUTOWALK, "Autowalk", true, listener::onAutoWalk, 4));
        entries.add(new Entry(ROUTES, "In-game Routes", true, listener::onGameRoutes, 8));
        entries.add(new Entry(FEEDS, "Feeds", true, listener::onFeeds, 16));
        entries.add(new Entry(FAVORITES, "Favorites", true, listener::onFavorites, 32));
        entries.add(new Entry(MAP, "Hotspots", true, listener::onHotspots, 64));
        entries.add(new Entry(TELEPORT, "Teleport", true, listener::onTeleport, 128));
        entries.add(new Entry(ACCOUNTS, "Switch account", true, listener::onAccounts, 256));
        entries.add(new Entry(EVENTS, "Events", true, () -> dev.pgrazor.events.EventPanel.showSelector(activity, Control.darkTheme()), 512));
        entries.add(new Entry(AUTOMATION, "Automation", true, () -> AutomationPanel.show(activity), 1024));
        entries.add(new Entry(RESEARCH, "Research", true, () -> ResearchSettings.show(activity), 2048));
        entries.add(new Entry(HIDE, "Hide overlay", true, listener::onHideOverlays, 4096));
        entries.add(new Entry(SETTINGS, "Settings", true, listener::onSettings, 0));

        viewport = new ScrollView(activity); viewport.setFillViewport(false);
        viewport.addView(card, new ScrollView.LayoutParams(-1, -2));
        root.addView(viewport, new FrameLayout.LayoutParams(dp(cardWidth()), -2));
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(isShowing()&&(r-l!=or-ol||b-t!=ob-ot))position();});
        root.setOnApplyWindowInsetsListener((v,insets)->{if(isShowing())viewport.post(this::position);return insets;});

        parent.addView(root, new FrameLayout.LayoutParams(-1, -1));
        root.setVisibility(View.GONE);
        applyTheme();
    }

    private View tile(final Entry entry) {
        FrameLayout tile = new FrameLayout(activity);
        tile.setContentDescription(entry.label);
        tile.setBackground(new RippleDrawable(ColorStateList.valueOf(SettingsUi.rippleColor()), null, SettingsUi.rounded(activity, 0xffffffff, 10)));
        MenuIcon icon = new MenuIcon(activity, entry.kind); icon.disabled = !entry.enabled;
        tile.addView(icon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        if (entry.enabled && entry.action != null) {
            tile.setClickable(true); tile.setFocusable(true);
            tile.setOnClickListener(v -> { if (entry.kind != WALK) hide(); entry.action.run(); });
        }
        if (entry.kind == WALK) walkTile = tile;
        return tile;
    }

    /** Builds the grid from the entries that are currently visible, in four columns. */
    private void rebuild() {
        int hidden = Control.quickMenuHidden();
        appliedHidden = hidden;
        grid.removeAllViews();
        tiles.clear();
        walkTile = null;
        List<Entry> visible = new ArrayList<>();
        for (Entry entry : entries) if ((hidden & entry.bit) == 0) visible.add(entry);
        for (int i = 0; i < visible.size(); i += COLUMNS) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setBaselineAligned(false);
            grid.addView(row, new LinearLayout.LayoutParams(-1, -2));
            int count = Math.min(COLUMNS, visible.size() - i);
            for (int j = 0; j < count; j++) {
                View tile = tile(visible.get(i + j));
                row.addView(tile, new LinearLayout.LayoutParams(0, dp(tileSize()), 1f));
                tiles.add(tile);
            }
            if (count < COLUMNS) {
                // A partial last row keeps the same tile width instead of stretching its icons.
                View filler = new View(activity);
                row.addView(filler, new LinearLayout.LayoutParams(0, 1, COLUMNS - count));
            }
        }
        updateWalk();
    }

    private void onWalk() {
        double speed = listener.onCycleWalkSpeed();
        updateWalk();
        String text = speed == 0 ? "Walk paused" : String.format(Locale.US, "Walk %.1f km/h", speed);
        if (walkToast == null) walkToast = Toast.makeText(activity, text, Toast.LENGTH_SHORT);
        else walkToast.setText(text);
        walkToast.show();
        // Keep the menu open so the user can keep cycling the speed quickly.
    }
    private void updateWalk() {
        if (walkTile == null) return;
        String text = String.format(Locale.US, "%.1f km/h", Control.engine.speedKmh);
        String description = "Walking speed " + text + ". Tap to change.";
        CharSequence current = walkTile.getContentDescription();
        if (current == null || !current.toString().contentEquals(description)) walkTile.setContentDescription(description);
    }

    private void updateVisibility() {
        int hidden = Control.quickMenuHidden();
        if (hidden == appliedHidden && !tiles.isEmpty()) return;
        rebuild();
        if (isShowing()) card.post(this::position);
    }
    public void onRefresh() { if (isShowing()) { updateVisibility(); updateWalk(); } }
    public void applyScale(float scale){viewport.setPivotX(0);viewport.setPivotY(0);viewport.setScaleX(scale);viewport.setScaleY(scale);if(isShowing())card.post(this::position);}
    public boolean isShowing() { return root.getVisibility() == View.VISIBLE; }
    public void toggle() { if (isShowing()) hide(); else show(); }
    public void hide() { root.setVisibility(View.GONE); }
    public void show() {
        updateVisibility();
        updateWalk();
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
        card.setBackground(SettingsUi.shape(activity, SettingsUi.surface(), SettingsUi.RADIUS_CARD, SettingsUi.border()));
        rebuild();
    }

    private int dp(float x) { return Math.round(x * activity.getResources().getDisplayMetrics().density); }
}
