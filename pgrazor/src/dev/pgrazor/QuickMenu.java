package dev.pgrazor;

import android.app.Activity;
import android.content.Context;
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
        boolean onToggleHudStats();
        boolean isHudStatsEnabled();
        void onToggleAllOverlays();
        boolean areOverlaysHidden();
        void refresh();
    }

    static final int MAP = MenuIcon.MAP, WALK = MenuIcon.WALK, AUTOWALK = MenuIcon.AUTOWALK, FEEDS = MenuIcon.FEEDS, FAVORITES = MenuIcon.FAVORITES, TELEPORT = MenuIcon.TELEPORT,
        ACCOUNTS = MenuIcon.ACCOUNTS, SETTINGS = MenuIcon.SETTINGS, EVENTS = MenuIcon.EVENTS, AUTOMATION = MenuIcon.AUTOMATION, ROUTES = MenuIcon.ROUTES, RESEARCH = MenuIcon.RESEARCH;

    // Append-only order: persisted visibility bits must not follow icon IDs (some are shared).
    static final String[] CUSTOMIZABLE = {"Map", "Walking speed", "Autowalk", "In-game Routes", "Feeds", "Favorites", "Hotspots", "Teleport", "Switch account", "Events", "Automation", "Research", "HUD", "Auto throw", "Game map tap", "Send & Open Gifts", "Catch only shinies", "Transfer catches", "Mini window"};
    private static final int AUTO_THROW_BIT = 8192, MAP_TAP_BIT = 16384, GIFTS_BIT = 32768, SHINY_ONLY_BIT = 65536, AUTO_TRANSFER_BIT = 131072, PIP_BIT = 262144;
    /** Entries that walk or teleport: dimmed, with a hint instead of their action, while Location spoofing is off. */
    private static final int SPOOFING_BITS = 2 | 4 | 8 | 32 | 64 | 128 | 16384;
    private boolean dimmed;
    private static final String[] MAP_TAP_LABELS = {"Off", "Walk", "Teleport", "Walk / double tap teleport"};
    private static final int HUD_STATS_BIT = 4096;
    private static final int HUD_ENTRY_ID = 12;
    private static final String[] HUD_STAT_LABELS = {
        "XP gained", "Stardust gained", "Pokémon caught", "Pokémon seen",
        "PokéStops spun", "Kilometres walked", "Eggs hatched"
    };
    private final List<View> rows = new ArrayList<>();
    private final List<Integer> visibilityBits = new ArrayList<>();
    private final List<LinearLayout> categoryHeaders = new ArrayList<>();
    private final List<TextView> categoryLabels = new ArrayList<>();
    private final List<TextView> categoryCounts = new ArrayList<>();
    private final List<TextView> categoryArrows = new ArrayList<>();
    private final List<List<Integer>> categoryItems = new ArrayList<>();
    private final List<TextView> hudOptionLabels = new ArrayList<>();
    private final List<TextView> hudOptionHeadings = new ArrayList<>();
    private final List<Switch> hudStatSwitches = new ArrayList<>();
    private int appliedHidden = -1;
    private int[] appliedOrder;
    private int expandedCategory = Control.quickMenuExpandedCategory();
    private int appliedExpandedCategory = Integer.MIN_VALUE;
    private boolean hudSettingsExpanded, appliedHudSettingsExpanded;
    private final Activity activity;
    private final Listener listener;
    private final View anchor;
    private final FrameLayout root;
    private final LinearLayout card;
    private final LinearLayout header;
    private final ScrollView viewport;
    private TextView headerMark, headerTitle, headerCaption, headerClose;
    private TextView hudOptionsArrow;
    private LinearLayout hudOptionsPanel;
    private Switch allOverlaysSwitch;
    private TextView walkLabel, autoThrowLabel, autoThrowValue, mapTapLabel, mapTapValue;
    private TextView shinyOnlyLabel, shinyOnlyValue, autoTransferLabel, autoTransferValue;
    private TextView hudStatsLabel, hudStatsValue;
    private final List<TextView> rowLabels = new ArrayList<>();
    private final List<MenuIcon> rowIcons = new ArrayList<>();
    private final List<LinearLayout> iconTiles = new ArrayList<>();
    private final List<Boolean> rowEnabled = new ArrayList<>();
    private static final int CARD_WIDTH = 208;

    public QuickMenu(Activity activity, ViewGroup parent, View anchor, Listener listener) {
        this.activity = activity; this.anchor = anchor; this.listener = listener;
        root = new FrameLayout(activity);
        // A transparent scrim catches outside taps to dismiss without dimming the game.
        View scrim = new View(activity); scrim.setClickable(true); scrim.setOnClickListener(v -> hide());
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        card = new LinearLayout(activity); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(7), dp(7), dp(7), dp(7)); card.setElevation(dp(14));
        card.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        card.setDividerDrawable(SettingsUi.gap(activity, 4));
        header = createHeader();
        for (int i = 0; i < QuickMenuCategories.COUNT; i++) {
            categoryItems.add(new ArrayList<>());
            categoryHeaders.add(createCategoryHeader(i));
        }
        // Rows are made in entry-ID order (CUSTOMIZABLE), then placed by the saved order in arrange().
        row(MAP, "Map", true, listener::onMap, 1);
        LinearLayout walkRow = (LinearLayout) row(WALK, "Walk", true, this::onWalk, 2); walkLabel = (TextView) walkRow.getChildAt(2);
        styleWalkBadge();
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
        LinearLayout hudRow = (LinearLayout) row(MenuIcon.STATS, "HUD", true, () -> {
            listener.onToggleHudStats();
            updateControls();
        }, HUD_STATS_BIT);
        hudStatsLabel = (TextView) hudRow.getChildAt(1);
        hudStatsValue = addValueBadge(hudRow);
        hudOptionsArrow = SettingsUi.text(activity, "⌄", (int) SettingsUi.TYPE_BODY, SettingsUi.accent());
        hudOptionsArrow.setGravity(Gravity.CENTER);
        hudOptionsArrow.setContentDescription("Expand HUD options");
        hudOptionsArrow.setClickable(true);
        hudOptionsArrow.setFocusable(true);
        hudOptionsArrow.setBackground(SettingsUi.roundPressable(activity, 8));
        hudOptionsArrow.setOnClickListener(v -> {
            hudSettingsExpanded = !hudSettingsExpanded;
            if (arrange() && isShowing()) card.post(this::position);
            updateHudOptions();
        });
        hudRow.addView(hudOptionsArrow, new LinearLayout.LayoutParams(dp(26), dp(36)));
        LinearLayout throwRow = (LinearLayout) row(MenuIcon.CATCH, "Auto throw", true, () -> {
            Control.setAutoThrow(!Control.autoThrow()); updateControls();
        }, AUTO_THROW_BIT);
        autoThrowLabel = (TextView) throwRow.getChildAt(1);
        autoThrowValue = addValueBadge(throwRow);
        LinearLayout tapRow = (LinearLayout) row(MAP, "Game map tap", true, () -> {
            Control.setMapTapMode((Control.mapTapMode()+1)%MAP_TAP_LABELS.length); updateControls();
        }, MAP_TAP_BIT);
        mapTapLabel = (TextView) tapRow.getChildAt(1);
        mapTapValue = addValueBadge(tapRow);
        row(MenuIcon.BOX, "Send & Open Gifts", true, () -> GiftBatchDialog.show(activity), GIFTS_BIT);
        // The VGP+ "Catch only shinies" option; it stays open like the other toggles.
        LinearLayout shinyRow = (LinearLayout) row(MenuIcon.CATCH, "Only shinies", true, () -> {
            SmartCatchSettings.setShinyOnly(!SmartCatchSettings.shinyOnly()); updateControls();
        }, SHINY_ONLY_BIT);
        shinyOnlyLabel = (TextView) shinyRow.getChildAt(1);
        shinyOnlyValue = addValueBadge(shinyRow);
        // The Pokémon & Transfer "Transfer new catches" switch (not item cleanup); it stays open like the other toggles.
        LinearLayout transferRow = (LinearLayout) row(MenuIcon.BAG, "Transfer catches", true, () -> {
            Control.setAutoTransferEnabled(!Control.autoTransferEnabled()); updateControls();
        }, AUTO_TRANSFER_BIT);
        autoTransferLabel = (TextView) transferRow.getChildAt(1);
        autoTransferValue = addValueBadge(transferRow);
        // The game in Android's picture-in-picture window; its expand button brings it back.
        row(MenuIcon.PIP, "Mini window", true, () -> { hide(); PipMode.enter(activity); }, PIP_BIT);
        row(SETTINGS, "Settings", true, listener::onSettings, 0);
        hudOptionsPanel = createHudOptionsPanel();
        arrange();
        viewport=new ScrollView(activity);viewport.setFillViewport(false);
        viewport.addView(card,new ScrollView.LayoutParams(-1,-2));
        root.addView(viewport,new FrameLayout.LayoutParams(dp(CARD_WIDTH),-2));
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(isShowing()&&(r-l!=or-ol||b-t!=ob-ot))position();});
        root.setOnApplyWindowInsetsListener((v,insets)->{if(isShowing())viewport.post(this::position);return insets;});

        parent.addView(root, new FrameLayout.LayoutParams(-1, -1));
        root.setVisibility(View.GONE);
        applyTheme();
    }

    private LinearLayout createHudOptionsPanel() {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(9), dp(6), dp(6), dp(6));
        panel.setBackground(SettingsUi.shape(activity, SettingsUi.raised(), 10, SettingsUi.border()));

        TextView heading = SettingsUi.text(activity, "HUD OPTIONS", (int) SettingsUi.TYPE_MICRO, SettingsUi.accent());
        heading.setTypeface(SettingsUi.medium());
        heading.setLetterSpacing(0.06f);
        hudOptionLabels.add(heading);
        hudOptionHeadings.add(heading);
        panel.addView(heading);
        allOverlaysSwitch = optionSwitch(panel, "Show PGRazor overlays");
        allOverlaysSwitch.setChecked(!listener.areOverlaysHidden());
        allOverlaysSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (checked != !listener.areOverlaysHidden()) listener.onToggleAllOverlays();
        });

        TextView statsHeading = SettingsUi.text(activity, "LAST-HOUR STATS", (int) SettingsUi.TYPE_MICRO, SettingsUi.accent());
        statsHeading.setTypeface(SettingsUi.medium());
        statsHeading.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams statsHeadingParams = new LinearLayout.LayoutParams(-1, -2);
        statsHeadingParams.topMargin = dp(8);
        panel.addView(statsHeading, statsHeadingParams);
        hudOptionLabels.add(statsHeading);
        hudOptionHeadings.add(statsHeading);
        for (int i = 0; i < HUD_STAT_LABELS.length; i++) {
            final int metric = i;
            Switch stat = optionSwitch(panel, HUD_STAT_LABELS[i]);
            stat.setChecked((Control.hudStatsVisibleMask() & (1 << i)) != 0);
            stat.setOnCheckedChangeListener((button, checked) -> {
                int mask = Control.hudStatsVisibleMask();
                Control.setHudStatsVisibleMask(checked ? mask | (1 << metric) : mask & ~(1 << metric));
                listener.refresh();
            });
            hudStatSwitches.add(stat);
        }
        return panel;
    }

    private Switch optionSwitch(LinearLayout panel, String label) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(38));
        TextView text = SettingsUi.text(activity, label, (int) SettingsUi.TYPE_META, SettingsUi.ink());
        text.setMaxLines(2);
        hudOptionLabels.add(text);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch toggle = new Switch(activity);
        toggle.setContentDescription(label);
        row.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
        panel.addView(row);
        return toggle;
    }

    private LinearLayout createHeader() {
        LinearLayout banner = new LinearLayout(activity);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(8), dp(6), dp(5), dp(6));
        banner.setMinimumHeight(dp(56));

        headerMark = SettingsUi.text(activity, "R", (int) SettingsUi.TYPE_SECTION, SettingsUi.accentInk());
        headerMark.setTypeface(SettingsUi.medium());
        headerMark.setGravity(Gravity.CENTER);
        banner.addView(headerMark, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(8), 0, 0, 0);
        headerTitle = SettingsUi.text(activity, "PGRazor", (int) SettingsUi.TYPE_BODY, SettingsUi.ink());
        headerTitle.setTypeface(SettingsUi.medium());
        headerCaption = SettingsUi.text(activity, "QUICK MENU", (int) SettingsUi.TYPE_MICRO, SettingsUi.accent());
        headerCaption.setLetterSpacing(0.1f);
        copy.addView(headerTitle);
        copy.addView(headerCaption);
        banner.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));

        headerClose = SettingsUi.text(activity, "×", (int) SettingsUi.TYPE_SECTION, SettingsUi.muted());
        headerClose.setGravity(Gravity.CENTER);
        headerClose.setContentDescription("Close quick menu");
        headerClose.setBackground(SettingsUi.roundPressable(activity, 10));
        headerClose.setClickable(true);
        headerClose.setFocusable(true);
        headerClose.setOnClickListener(v -> hide());
        banner.addView(headerClose, new LinearLayout.LayoutParams(dp(44), dp(44)));
        return banner;
    }

    private LinearLayout createCategoryHeader(int category) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(40));
        row.setPadding(dp(10), dp(3), dp(8), dp(3));
        row.setClickable(true);
        row.setFocusable(true);

        TextView label = SettingsUi.text(activity, QuickMenuCategories.LABELS[category],
            (int) SettingsUi.TYPE_META, SettingsUi.muted());
        label.setTypeface(SettingsUi.medium());
        label.setLetterSpacing(0.06f);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView count = SettingsUi.text(activity, "0", (int) SettingsUi.TYPE_MICRO, SettingsUi.accent());
        count.setTypeface(SettingsUi.medium());
        count.setGravity(Gravity.CENTER);
        count.setPadding(dp(7), dp(3), dp(7), dp(3));
        row.addView(count, new LinearLayout.LayoutParams(-2, -2));

        TextView arrow = SettingsUi.text(activity, "⌄", (int) SettingsUi.TYPE_BODY, SettingsUi.accent());
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow, new LinearLayout.LayoutParams(dp(26), dp(32)));
        row.setOnClickListener(v -> {
            expandedCategory = expandedCategory == category ? -1 : category;
            Control.setQuickMenuExpandedCategory(expandedCategory);
            if (arrange()) {
                if (isShowing()) card.post(this::position);
            }
        });

        categoryLabels.add(label);
        categoryCounts.add(count);
        categoryArrows.add(arrow);
        return row;
    }

    private View row(int kind, String label, boolean enabled, Runnable action, int visibilityBit) {
        LinearLayout r = new LinearLayout(activity); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL); r.setMinimumHeight(dp(48)); r.setPadding(dp(6), dp(4), dp(7), dp(4));
        LinearLayout iconTile = new LinearLayout(activity);
        iconTile.setGravity(Gravity.CENTER);
        MenuIcon icon = new MenuIcon(activity, kind); icon.disabled = !enabled; icon.accent = enabled;
        iconTile.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        r.addView(iconTile, new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView t = SettingsUi.text(activity, label, (int) SettingsUi.TYPE_BODY, SettingsUi.ink());
        t.setTypeface(SettingsUi.medium());
        t.setLineSpacing(0, 1.15f); t.setMaxLines(2); t.setEllipsize(android.text.TextUtils.TruncateAt.END); t.setPadding(dp(8), 0, dp(4), 0);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (kind == WALK) {
            TextView speed = SettingsUi.text(activity, "", (int) SettingsUi.TYPE_MICRO, SettingsUi.accent());
            speed.setTypeface(SettingsUi.mono()); speed.setSingleLine(true); speed.setGravity(Gravity.CENTER);
            speed.setPadding(dp(6), dp(4), dp(6), dp(4));
            r.addView(speed, new LinearLayout.LayoutParams(-2, -2));
        }
        if (enabled && action != null) {
            r.setClickable(true); r.setFocusable(true);
            r.setBackground(SettingsUi.ripple(SettingsUi.rounded(activity, SettingsUi.raised(), 10)));
            r.setOnClickListener(v -> {if((visibilityBit&SPOOFING_BITS)!=0&&!Control.desiredEnabled()){android.widget.Toast.makeText(activity,Control.NEEDS_SPOOFING,android.widget.Toast.LENGTH_SHORT).show();return;}if(kind!=WALK&&visibilityBit!=AUTO_THROW_BIT&&visibilityBit!=MAP_TAP_BIT&&visibilityBit!=SHINY_ONLY_BIT&&visibilityBit!=AUTO_TRANSFER_BIT&&visibilityBit!=HUD_STATS_BIT)hide();action.run();});
        }
        rows.add(r); visibilityBits.add(visibilityBit);
        rowIcons.add(icon); rowLabels.add(t); rowEnabled.add(enabled); iconTiles.add(iconTile);
        return r;
    }

    private TextView addValueBadge(LinearLayout row) {
        TextView value = SettingsUi.text(activity, "OFF", (int) SettingsUi.TYPE_MICRO, SettingsUi.muted());
        value.setTypeface(SettingsUi.medium());
        value.setSingleLine(true);
        value.setGravity(Gravity.CENTER);
        value.setPadding(dp(6), dp(4), dp(6), dp(4));
        value.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(value, new LinearLayout.LayoutParams(-2, -2));
        return value;
    }

    private void styleWalkBadge() {
        if (walkLabel == null) return;
        walkLabel.setBackground(SettingsUi.rounded(activity, SettingsUi.accentSoft(), 8));
        walkLabel.setTextColor(SettingsUi.accent());
    }

    private boolean setState(TextView label, TextView value, String name, String state, boolean active, String description) {
        boolean changed = !name.contentEquals(label.getText()) || !state.contentEquals(value.getText())
            || !java.util.Objects.equals(value.getTag(), active);
        if (!name.contentEquals(label.getText())) label.setText(name);
        View row = (View) label.getParent();
        if (!description.equals(row.getContentDescription())) {
            row.setContentDescription(description);
        }
        if (!state.contentEquals(value.getText()) || !java.util.Objects.equals(value.getTag(), active)) {
            value.setText(state);
            value.setTextColor(active ? SettingsUi.accent() : SettingsUi.muted());
            value.setBackground(SettingsUi.shape(activity, active ? SettingsUi.accentSoft() : SettingsUi.raised(),
                8, active ? SettingsUi.accent() : SettingsUi.border()));
            value.setTag(active);
        }
        return changed;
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
        ((View) walkLabel.getParent()).setContentDescription("Walk speed: " + text);
    }

    private void updateControls() {
        boolean dim=!Control.desiredEnabled();
        if(dim!=dimmed){dimmed=dim;for(int i=0;i<rows.size();i++)if((visibilityBits.get(i)&SPOOFING_BITS)!=0)rows.get(i).setAlpha(dim?0.45f:1f);}
        boolean hudOn = listener.isHudStatsEnabled();
        boolean throwOn = Control.autoThrow();
        int tapMode = Control.mapTapMode();
        String tapLabel = MAP_TAP_LABELS[tapMode];
        String tapValue = tapMode == 0 ? "OFF" : tapMode == 1 ? "WALK" : tapMode == 2 ? "TELEPORT" : "WALK + TAP";
        boolean shinyOn = SmartCatchSettings.shinyOnly();
        boolean transferOn = Control.autoTransferEnabled();
        boolean changed = setState(hudStatsLabel, hudStatsValue, "HUD", hudOn ? "ON" : "OFF", hudOn, "HUD: " + (hudOn ? "On" : "Off"));
        changed |= setState(autoThrowLabel, autoThrowValue, "Auto throw", throwOn ? "ON" : "OFF", throwOn, "Auto throw: " + (throwOn ? "On" : "Off"));
        changed |= setState(mapTapLabel, mapTapValue, "Map tap", tapValue, tapMode != 0, "Game map tap: " + tapLabel);
        changed |= setState(shinyOnlyLabel, shinyOnlyValue, "Only shinies", shinyOn ? "ON" : "OFF", shinyOn, "Only shinies: " + (shinyOn ? "On" : "Off"));
        changed |= setState(autoTransferLabel, autoTransferValue, "Transfer catches", transferOn ? "ON" : "OFF", transferOn, "Transfer catches: " + (transferOn ? "On" : "Off"));
        updateHudOptions();
        if(changed && isShowing())card.post(this::position);
    }

    private void updateHudOptions() {
        if (hudOptionsArrow == null) return;
        hudOptionsArrow.setText(hudSettingsExpanded ? "⌃" : "⌄");
        hudOptionsArrow.setContentDescription(hudSettingsExpanded ? "Collapse HUD options" : "Expand HUD options");
        if (allOverlaysSwitch != null) {
            boolean checked = !listener.areOverlaysHidden();
            if (allOverlaysSwitch.isChecked() != checked) allOverlaysSwitch.setChecked(checked);
        }
        int mask = Control.hudStatsVisibleMask();
        for (int i = 0; i < hudStatSwitches.size(); i++) {
            boolean checked = (mask & (1 << i)) != 0;
            if (hudStatSwitches.get(i).isChecked() != checked) hudStatSwitches.get(i).setChecked(checked);
        }
    }

    /** Places saved entries under their fixed category and keeps the saved order within each category. */
    private boolean arrange() {
        int[] order=Control.quickMenuOrder();
        if(java.util.Arrays.equals(order,appliedOrder)&&expandedCategory==appliedExpandedCategory
            &&hudSettingsExpanded==appliedHudSettingsExpanded)return false;
        appliedOrder=order;
        appliedExpandedCategory=expandedCategory;
        appliedHudSettingsExpanded=hudSettingsExpanded;
        List<List<Integer>> grouped=QuickMenuCategories.grouped(order,CUSTOMIZABLE.length);
        for(int i=0;i<categoryItems.size();i++){
            categoryItems.get(i).clear();
            categoryItems.get(i).addAll(grouped.get(i));
        }
        card.removeAllViews();
        card.addView(header);
        for(int category=0;category<QuickMenuCategories.COUNT;category++){
            card.addView(categoryHeaders.get(category));
            if(category==expandedCategory){
                for(int id:categoryItems.get(category)){
                    card.addView(rows.get(id));
                    if(id==HUD_ENTRY_ID&&hudSettingsExpanded&&rows.get(id).getVisibility()==View.VISIBLE)card.addView(hudOptionsPanel);
                }
            }
        }
        refreshCategoryHeaders();
        return true;
    }

    private void refreshCategoryHeaders() {
        for(int category=0;category<categoryHeaders.size();category++){
            int visible=0;
            for(int id:categoryItems.get(category))if(rows.get(id).getVisibility()!=View.GONE)visible++;
            LinearLayout header=categoryHeaders.get(category);
            header.setVisibility(visible==0?View.GONE:View.VISIBLE);
            categoryCounts.get(category).setText(String.valueOf(visible));
            boolean expanded=category==expandedCategory;
            categoryArrows.get(category).setText(expanded?"⌃":"⌄");
            header.setContentDescription(QuickMenuCategories.LABELS[category]+", "+visible+" entries, "
                +(expanded?"expanded":"collapsed"));
            header.setBackground(SettingsUi.ripple(SettingsUi.rounded(activity,
                expanded?SettingsUi.accentSoft():SettingsUi.raised(),10)));
            categoryLabels.get(category).setTextColor(expanded?SettingsUi.accent():SettingsUi.muted());
            categoryCounts.get(category).setTextColor(expanded?SettingsUi.accent():SettingsUi.faint());
            categoryCounts.get(category).setBackground(SettingsUi.rounded(activity,
                expanded?SettingsUi.accentSoft():SettingsUi.surface(),8));
            categoryArrows.get(category).setTextColor(expanded?SettingsUi.accent():SettingsUi.muted());
        }
    }

    private void updateVisibility() {
        if(arrange()&&isShowing())card.post(this::position);
        int hidden=Control.quickMenuHidden();
        if(hidden!=appliedHidden){
            appliedHidden=hidden;
            for(int i=0;i<rows.size();i++)rows.get(i).setVisibility((hidden&visibilityBits.get(i))==0?View.VISIBLE:View.GONE);
            if (hudOptionsPanel.getParent() != null) {
                hudOptionsPanel.setVisibility(rows.get(HUD_ENTRY_ID).getVisibility()==View.VISIBLE?View.VISIBLE:View.GONE);
            }
            refreshCategoryHeaders();
            if(isShowing())card.post(this::position);
        }
    }
    public void onRefresh() { if (isShowing()) {updateVisibility();updateWalk();updateControls();} }
    public void applyScale(float scale){
        float menuScale=scale*Control.quickMenuScalePercent()/100f;
        viewport.setPivotX(0);viewport.setPivotY(0);viewport.setScaleX(menuScale);viewport.setScaleY(menuScale);
        card.setAlpha(Control.quickMenuOpacityPercent()/100f);
        if(isShowing())card.post(this::position);
    }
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
        int width=UiViewportPolicy.menuExtent(dp(CARD_WIDTH),safe.width(),scale);
        card.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        int height=UiViewportPolicy.menuExtent(card.getMeasuredHeight(),safe.height(),scale);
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
        header.setBackground(SettingsUi.shape(activity, SettingsUi.accentSoft(), 12, SettingsUi.border()));
        headerMark.setTextColor(SettingsUi.accentInk());
        headerMark.setBackground(SettingsUi.rounded(activity, SettingsUi.accentFill(), 9));
        headerTitle.setTextColor(SettingsUi.ink());
        headerCaption.setTextColor(SettingsUi.accent());
        headerClose.setTextColor(SettingsUi.muted());
        headerClose.setBackground(SettingsUi.roundPressable(activity, 10));
        hudOptionsArrow.setTextColor(SettingsUi.accent());
        hudOptionsArrow.setBackground(SettingsUi.roundPressable(activity, 8));
        for (int i = 0; i < rowLabels.size(); i++) {
            rowLabels.get(i).setTextColor(rowEnabled.get(i) ? SettingsUi.ink() : SettingsUi.muted());
            rowLabels.get(i).setTypeface(SettingsUi.medium());
            rowIcons.get(i).invalidate();
            iconTiles.get(i).setBackground(SettingsUi.rounded(activity,
                rowEnabled.get(i) ? SettingsUi.accentSoft() : SettingsUi.raised(), 9));
            if (rows.get(i).isClickable()) {
                rows.get(i).setBackground(SettingsUi.ripple(SettingsUi.rounded(activity, SettingsUi.raised(), 10)));
            }
        }
        refreshCategoryHeaders();
        for (TextView label : hudOptionLabels) label.setTextColor(hudOptionHeadings.contains(label)
            ? SettingsUi.accent() : SettingsUi.ink());
        hudOptionsPanel.setBackground(SettingsUi.shape(activity, SettingsUi.raised(), 10, SettingsUi.border()));
        applyScale(Control.uiScalePercent()/100f);
        updateHudOptions();
        for (TextView value : new TextView[]{hudStatsValue, autoThrowValue, mapTapValue, shinyOnlyValue, autoTransferValue}) {
            if (value != null) value.setTag(null);
        }
        styleWalkBadge();
        updateControls();
    }

    private int dp(float x) { return Math.round(x * activity.getResources().getDisplayMetrics().density); }
}
