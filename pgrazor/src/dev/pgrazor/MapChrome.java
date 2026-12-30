package dev.pgrazor;

import android.content.Context;
import android.graphics.Color;
import android.text.Html;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * The controls floating over the full-screen world map: a menu rail at the left edge, the layers
 * menu it opens, and one card at the bottom for the selected place or the route draft. Views and
 * placement only; {@link WorldMapDialog} gives every control its action. The padding holds the
 * system bar insets, so the map can run underneath the bars.
 */
final class MapChrome extends ViewGroup {
    private static final int GAP = 10, RAIL_WIDTH = 68, ICON_RAIL_WIDTH = 56, CARD_MAX_WIDTH = 420, MENU_WIDTH = 248;

    static final String PICK_HINT = "Tap the map to move the pin";

    /** One rail entry: an icon with its name below, or the icon alone when Quick Access shows icons only. */
    static final class RailButton extends LinearLayout {
        private final MenuIcon icon;
        private final TextView label;

        RailButton(Context context, int glyph, String name, String description) {
            super(context);
            setOrientation(VERTICAL); setGravity(Gravity.CENTER);
            setMinimumHeight(Theme.dp(context, 54));
            setPadding(0, Theme.dp(context, 7), 0, Theme.dp(context, 7));
            setFocusable(true); setClickable(true); setContentDescription(description);
            icon = new MenuIcon(context, glyph);
            int size = Theme.dp(context, 22);
            addView(icon, new LayoutParams(size, size));
            label = SettingsUi.text(context, name, (int) Theme.TYPE_MICRO, Theme.ink());
            label.setSingleLine(true); label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setVisibility(Control.quickMenuIconsOnly() ? GONE : VISIBLE);
            LayoutParams below = new LayoutParams(-1, -2); below.topMargin = Theme.dp(context, 3);
            addView(label, below);
            setSelected(false);
        }

        int labelWidth() { return label.getVisibility() == GONE ? 0 : (int) Math.ceil(label.getPaint().measureText(label.getText().toString())); }

        @Override public void setSelected(boolean selected) {
            super.setSelected(selected);
            icon.accent = selected; icon.invalidate();
            label.setTextColor(selected ? Theme.accent() : Theme.ink());
            setBackground(selected ? Theme.shape(getContext(), Theme.accentSoft(), 0, Theme.RADIUS_FIELD) : Theme.rowRipple(getContext()));
        }
    }

    private final AcrylicPanel rail, menu, card;
    final RailButton close, search, favorites, hotspots, route, layers, locate;
    /** Nearby layers followed by the optional S2 grids. */
    final Switch[] layerSwitches = new Switch[LAYERS.length];
    static final String[] LAYERS = {"Stops", "Gyms", "Raids", "S2 L14", "S2 L17"};
    final TextView coverage, worldView, copyMine;
    /** Card: what the card is about, the pin's coordinates, and the actions of the current mode. */
    final TextView caption, coordinates;
    final View copyPin, savePin;
    final CheckBox loop;
    final Button walk, teleport, undo, stops, gpx, addStop, start;
    private final View placeActions, routeTools, routeActions;
    /** Shown only while tiles are missing; tapping it retries. */
    final TextView problem;
    private final TextView attribution;

    MapChrome(Context context, AcrylicPanel.Backdrop backdrop) {
        super(context);
        rail = panel(backdrop); menu = panel(backdrop); card = panel(backdrop);

        LinearLayout entries = column();
        close = entry(entries, MenuIcon.CLOSE, "Close", "Close map");
        search = entry(entries, MenuIcon.SEARCH, "Search", "Search places, addresses or coordinates");
        favorites = entry(entries, MenuIcon.FAVORITES, "Favorites", "Open favorites");
        hotspots = entry(entries, MenuIcon.HOTSPOTS, "Hotspots", "Open hotspots");
        route = entry(entries, MenuIcon.ROUTES, "Route", "Open route builder");
        layers = entry(entries, MenuIcon.LAYERS, "Layers", "Choose what the map shows");
        locate = entry(entries, MenuIcon.LOCATE, "Locate", "Center the map on your current in-game location");
        ScrollView railScroll = new ScrollView(context);
        railScroll.setVerticalScrollBarEnabled(false);
        railScroll.addView(entries);
        int inset = dp(4);
        rail.setPadding(inset, inset, inset, inset);
        rail.addView(railScroll, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout options = column();
        TextView heading = text("Show on map", Theme.TYPE_META, Theme.muted());
        heading.setPadding(0, dp(12), 0, dp(4));
        options.addView(heading);
        for (int i = 0; i < LAYERS.length; i++) {
            Switch toggle = new Switch(context);
            toggle.setText(LAYERS[i]); toggle.setTextSize(Theme.TYPE_BODY); toggle.setTextColor(Theme.ink());
            toggle.setMinHeight(dp(48)); Theme.styleSwitch(toggle);
            options.addView(toggle, new LinearLayout.LayoutParams(-1, -2));
            layerSwitches[i] = toggle;
        }
        coverage = text("", Theme.TYPE_MICRO, Theme.faint());
        coverage.setPadding(0, 0, 0, dp(10));
        options.addView(coverage);
        View line = new View(context); line.setBackgroundColor(Theme.border());
        options.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
        worldView = menuRow(options, "Whole world");
        copyMine = menuRow(options, "Copy my location");
        ScrollView menuScroll = new ScrollView(context);
        menuScroll.addView(options);
        menu.setPadding(dp(16), 0, dp(16), dp(4));
        menu.addView(menuScroll, new LinearLayout.LayoutParams(-1, -2));
        menu.setVisibility(GONE);
        layers.setOnClickListener(v -> showLayers(menu.getVisibility() != VISIBLE));

        LinearLayout place = new LinearLayout(context);
        place.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout selection = column();
        caption = text(PICK_HINT, Theme.TYPE_META, Theme.muted());
        coordinates = text("", Theme.TYPE_BODY, Theme.ink());
        coordinates.setTypeface(Theme.mono());
        selection.addView(caption);
        selection.addView(coordinates);
        selection.setGravity(Gravity.CENTER_VERTICAL);
        selection.setMinimumHeight(dp(48));
        selection.setPadding(dp(3), 0, 0, 0);
        place.addView(selection, new LinearLayout.LayoutParams(0, -2, 1));
        savePin = pinButton(place, MenuIcon.FAVORITES, "Save pin to Favorites");
        copyPin = pinButton(place, MenuIcon.COPY, "Copy the pin's coordinates");

        undo = new Button(context); stops = new Button(context); gpx = new Button(context);
        loop = new CheckBox(context);
        loop.setText("Loop"); loop.setTextSize(Theme.TYPE_META); loop.setTextColor(Theme.ink());
        loop.setContentDescription("Repeat the route from the first stop after the last");
        loop.setMinHeight(dp(48)); Theme.styleCompound(loop);
        place.addView(loop, new LinearLayout.LayoutParams(-2, -2));
        routeTools = actions(undo, stops, gpx);
        walk = new Button(context); teleport = new Button(context);
        placeActions = actions(walk, teleport);
        addStop = new Button(context); start = new Button(context);
        routeActions = actions(addStop, start);
        label(undo, "Undo", "Undo last route stop");
        label(stops, "Stops", "View ordered route stops and clear route");
        label(gpx, "GPX", "Save, import, or export a GPX route");
        label(walk, "Walk here", "Walk to selected destination");
        label(teleport, "Teleport", "Teleport to selected destination");
        label(addStop, "Add stop", "Add selected destination as next route stop");
        label(start, "Start route", "Start route in numbered stop order");
        Theme.selected(teleport, true); Theme.selected(start, true);

        LinearLayout body = column();
        body.addView(place); body.addView(routeTools); body.addView(placeActions); body.addView(routeActions);
        ScrollView cardScroll = new ScrollView(context);
        cardScroll.addView(body);
        card.setPadding(dp(12), dp(8), dp(12), dp(10));
        card.addView(cardScroll, new LinearLayout.LayoutParams(-1, -2));
        body.setPadding(dp(3), 0, dp(3), 0);

        problem = chip(); problem.setVisibility(GONE);
        problem.setTextColor(Theme.warn()); problem.setMinHeight(dp(48));
        attribution = chip();
        setAttribution(attribution);
        addView(attribution); addView(problem); addView(card); addView(rail); addView(menu);
        setRouteMode(false);
    }

    static void setAttribution(TextView view) {
        view.setText(Html.fromHtml("© <a href=\"https://www.openstreetmap.org/copyright\">OpenStreetMap contributors</a>", Html.FROM_HTML_MODE_LEGACY));
        view.setMovementMethod(LinkMovementMethod.getInstance());
        view.setLinkTextColor(Theme.accent());
    }

    void setRouteMode(boolean editing) {
        route.setSelected(editing);
        copyPin.setVisibility(editing ? GONE : VISIBLE);
        savePin.setVisibility(editing ? GONE : VISIBLE);
        loop.setVisibility(editing ? VISIBLE : GONE);
        placeActions.setVisibility(editing ? GONE : VISIBLE);
        routeTools.setVisibility(editing ? VISIBLE : GONE);
        routeActions.setVisibility(editing ? VISIBLE : GONE);
    }
    void showLayers(boolean open) {
        menu.setVisibility(open ? VISIBLE : GONE);
        layers.setSelected(open);
    }
    /** {@code message} is null once every visible tile is there. */
    void showProblem(String message) {
        problem.setText(message);
        problem.setVisibility(message == null ? GONE : VISIBLE);
    }
    static void enable(Button button, boolean enabled) {
        button.setEnabled(enabled); button.setAlpha(enabled ? 1f : .5f);
    }
    /** The blurred panels show the map, so they are redrawn with it. */
    void mapChanged() {
        if (!Theme.translucent()) return;
        rail.invalidate(); menu.invalidate(); card.invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec), gap = dp(GAP);
        int freeWidth = Math.max(0, width - getPaddingLeft() - getPaddingRight() - 2 * gap);
        int freeHeight = Math.max(0, height - getPaddingTop() - getPaddingBottom() - 2 * gap);
        int railWidth = dp(Control.quickMenuIconsOnly() ? ICON_RAIL_WIDTH : RAIL_WIDTH);
        for (RailButton entry : new RailButton[]{close, search, favorites, hotspots, route, layers, locate})
            railWidth = Math.max(railWidth, entry.labelWidth() + dp(16)); // large system fonts
        int beside = Math.max(0, freeWidth - railWidth - gap);
        // In a wide window the card sits beside the rail, so the rail keeps the whole height.
        boolean wide = freeWidth > freeHeight;
        measure(card, Math.min(wide ? beside : freeWidth, dp(CARD_MAX_WIDTH)), true, wide ? freeHeight : freeHeight * 2 / 3);
        int railHeight = wide ? freeHeight : Math.max(0, freeHeight - card.getMeasuredHeight() - gap);
        measure(rail, railWidth, true, railHeight);
        measure(menu, Math.min(beside, dp(MENU_WIDTH)), true, railHeight);
        measure(problem, beside, false, freeHeight);
        measure(attribution, beside, false, freeHeight);
        setMeasuredDimension(width, height);
    }
    private static void measure(View child, int width, boolean fill, int maxHeight) {
        child.measure(MeasureSpec.makeMeasureSpec(width, fill ? MeasureSpec.EXACTLY : MeasureSpec.AT_MOST),
            MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int gap = dp(GAP), left = getPaddingLeft() + gap, top = getPaddingTop() + gap;
        int right = r - l - getPaddingRight() - gap, bottom = b - t - getPaddingBottom() - gap;
        place(rail, left, top);
        place(menu, rail.getRight() + gap, top);
        place(problem, right - problem.getMeasuredWidth(), top);
        boolean wide = right - left > bottom - top;
        place(card, wide ? right - card.getMeasuredWidth() : (left + right - card.getMeasuredWidth()) / 2, bottom - card.getMeasuredHeight());
        place(attribution, right - attribution.getMeasuredWidth(), card.getTop() - dp(6) - attribution.getMeasuredHeight());
    }
    private static void place(View child, int left, int top) {
        child.layout(left, top, left + child.getMeasuredWidth(), top + child.getMeasuredHeight());
    }

    private int dp(float value) { return Theme.dp(getContext(), value); }
    private TextView text(String value, float size, int color) { return SettingsUi.text(getContext(), value, (int) size, color); }
    private AcrylicPanel panel(AcrylicPanel.Backdrop backdrop) {
        AcrylicPanel panel = new AcrylicPanel(getContext(), backdrop);
        panel.setOrientation(LinearLayout.VERTICAL);
        return panel;
    }
    private LinearLayout column() {
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }
    private MenuIcon pinButton(LinearLayout owner, int glyph, String description) {
        MenuIcon icon = new MenuIcon(getContext(), glyph);
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        icon.setContentDescription(description);
        icon.setTooltipText(description);
        icon.setFocusable(true);
        icon.setPadding(dp(13), dp(13), dp(13), dp(13));
        icon.setBackground(Theme.rowRipple(getContext()));
        owner.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return icon;
    }
    private RailButton entry(LinearLayout owner, int glyph, String name, String description) {
        RailButton button = new RailButton(getContext(), glyph, name, description);
        owner.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }
    private TextView menuRow(LinearLayout owner, String name) {
        TextView row = text(name, Theme.TYPE_BODY, Theme.ink());
        row.setGravity(Gravity.CENTER_VERTICAL); row.setMinHeight(dp(48));
        row.setClickable(true); row.setFocusable(true); row.setBackground(Theme.rowRipple(getContext()));
        owner.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }
    private LinearLayout actions(Button... buttons) {
        for (Button button : buttons) { button.setTextSize(Theme.Size.ROW_TEXT_SP); Theme.selected(button, false); }
        return Theme.actionRow(getContext(), buttons);
    }
    private static void label(Button button, String name, String description) {
        button.setText(name); button.setContentDescription(description);
    }
    private TextView chip() {
        TextView chip = text("", Theme.TYPE_MICRO, Theme.muted());
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(8), dp(3), dp(8), dp(3));
        chip.setBackground(Theme.shape(getContext(), (Theme.surface() & 0xffffff) | 0xd9000000, 0, Theme.RADIUS_CONTROL));
        return chip;
    }
}
