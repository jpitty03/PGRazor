package dev.pgrazor;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.Html;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Everything around the World map: the map fills the window, a search bar and a row of chips float at
 * the top, and a bottom sheet holds the picked place and its actions. Only looks; {@link WorldMapDialog}
 * gives the parts their work.
 */
final class MapChrome {
    final FrameLayout root;
    final TextView search, title, sub, status, coverage;
    final View close, copy, me, pin, world;
    final Chip stops, gyms, raids, favorites, hotspots, route;
    /** Shown while a route is built. */
    final LinearLayout routeTools;
    final Button add, undo, list, gpx, clear;
    final CheckBox loop;
    final Button walk, primary;
    private final Context c;

    MapChrome(Context context) {
        c = context;
        root = new FrameLayout(c);

        LinearLayout top = column(); top.setPadding(0, dp(10), 0, 0);
        LinearLayout bar = new LinearLayout(c); bar.setGravity(Gravity.CENTER_VERTICAL); bar.setPadding(dp(12), 0, dp(12), 0);
        search = text("Search places or coordinates", 15, Theme.muted());
        search.setGravity(Gravity.CENTER_VERTICAL); search.setSingleLine(true); search.setPadding(dp(14), 0, dp(14), 0);
        IconTile.before(search, new IconTile(c, "search", Hue.MOVE, 20).bare(), 10);
        search.setBackground(floating(Theme.surface(), 24)); search.setClickable(true); search.setFocusable(true); search.setElevation(dp(4));
        bar.addView(search, new LinearLayout.LayoutParams(0, dp(42), 1));
        close = round("close", Hue.APP, "Close the map");
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(dp(42), dp(42)); closeParams.leftMargin = dp(8);
        bar.addView(close, closeParams);
        top.addView(bar);
        LinearLayout chips = new LinearLayout(c); chips.setPadding(dp(12), dp(8), dp(4), dp(8));
        chips.addView(favorites = new Chip("Favorites", "star", Hue.MOVE));
        chips.addView(hotspots = new Chip("Hotspots", "fire", Hue.MOVE));
        chips.addView(route = new Chip("Route", "route", Hue.MOVE));
        chips.addView(stops = new Chip("Stops", "spin", Hue.EXPLORE));
        chips.addView(gyms = new Chip("Gyms", "shield", Hue.BATTLE));
        chips.addView(raids = new Chip("Raids", "raid", Hue.BATTLE));
        HorizontalScrollView scroller = new HorizontalScrollView(c); scroller.setHorizontalScrollBarEnabled(false); scroller.setClipToPadding(false);
        scroller.addView(chips); top.addView(scroller);
        status = text("", 12, Theme.ink()); status.setPadding(dp(12), dp(7), dp(12), dp(7)); status.setBackground(floating(Theme.surface(), 16)); status.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2); statusParams.gravity = Gravity.CENTER_HORIZONTAL;
        top.addView(status, statusParams);

        LinearLayout bottom = column();
        LinearLayout edge = new LinearLayout(c); edge.setGravity(Gravity.BOTTOM); edge.setPadding(dp(8), 0, dp(12), dp(10));
        TextView attribution = text("", 11, Theme.ink());
        attribution.setText(Html.fromHtml("© <a href=\"https://www.openstreetmap.org/copyright\">OpenStreetMap contributors</a>", Html.FROM_HTML_MODE_LEGACY));
        attribution.setMovementMethod(LinkMovementMethod.getInstance()); attribution.setLinkTextColor(Theme.accent());
        attribution.setPadding(dp(8), dp(4), dp(8), dp(4));
        attribution.setBackground(Theme.shape(c, (Theme.surface() & 0x00ffffff) | 0xd8000000, 0, 8));
        edge.addView(attribution);
        edge.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
        LinearLayout around = column();
        around.addView(world = round("map", Hue.APP, "Show the whole world"), roundParams(0));
        around.addView(pin = round("pin", Hue.BATTLE, "Go to the red pin"), roundParams(8));
        around.addView(me = round("target", Hue.MOVE, "Go to where you are"), roundParams(8));
        edge.addView(around);
        bottom.addView(edge);

        LinearLayout sheet = column(); sheet.setPadding(dp(16), dp(14), dp(16), dp(14)); sheet.setClickable(true); sheet.setElevation(dp(10));
        GradientDrawable card = new GradientDrawable(); card.setColor(Theme.surface());
        float r = dp(Theme.RADIUS_SHEET); card.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0}); sheet.setBackground(card);
        LinearLayout head = new LinearLayout(c); head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = column();
        title = text("", 17, Theme.ink()); title.setTypeface(Theme.medium()); title.setSingleLine(true); words.addView(title);
        sub = text("", 13, Theme.muted()); sub.setPadding(0, dp(3), 0, 0); words.addView(sub);
        head.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        copy = new View(c); copy.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()),
            new IconTile(c, "clipboard", Hue.MOVE, 44).round(), null));
        copy.setContentDescription("Copy coordinates"); copy.setClickable(true); copy.setFocusable(true);
        head.addView(copy, new LinearLayout.LayoutParams(dp(38), dp(38)));
        sheet.addView(head);
        coverage = text("", 12, Theme.muted()); coverage.setPadding(0, dp(6), 0, 0); coverage.setVisibility(View.GONE); sheet.addView(coverage);

        routeTools = column(); routeTools.setPadding(0, dp(8), 0, 0); routeTools.setVisibility(View.GONE);
        LinearLayout row = new LinearLayout(c);
        for (Button b : new Button[]{add = tool("Add stop"), undo = tool("Undo"), list = tool("Stops"), gpx = tool("GPX")}) row.addView(b, new LinearLayout.LayoutParams(0, dp(42), 1));
        gpx.setContentDescription("Save, import, or export a GPX route");
        routeTools.addView(row);
        LinearLayout more = new LinearLayout(c); more.setGravity(Gravity.CENTER_VERTICAL);
        loop = new CheckBox(c); loop.setText("Loop route"); loop.setTextColor(Theme.ink()); loop.setTextSize(14); SettingRows.pill(loop);
        loop.setContentDescription("Repeat the route from the first stop after the last");
        more.addView(loop, new LinearLayout.LayoutParams(0, -2, 1));
        clear = tool("Clear route"); clear.setContentDescription("Clear all stops from the route draft");
        more.addView(clear, new LinearLayout.LayoutParams(dp(120), dp(42)));
        routeTools.addView(more);
        Theme.buttons(routeTools);
        sheet.addView(routeTools);

        LinearLayout actions = new LinearLayout(c); actions.setPadding(0, dp(12), 0, 0);
        walk = action("Walk here", false); primary = action("Teleport", true);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, dp(44), 1); first.rightMargin = dp(8);
        actions.addView(walk, first); actions.addView(primary, new LinearLayout.LayoutParams(0, dp(44), 1));
        sheet.addView(actions);
        bottom.addView(sheet);

        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        root.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    }

    /** Puts the map under the controls. */
    void setMap(View map) { root.addView(map, 0, new FrameLayout.LayoutParams(-1, -1)); }

    /** A rounded button with an icon and a name; filled with its colour while on. */
    final class Chip extends TextView {
        private final String icon; private final Hue hue;
        Chip(String label, String icon, Hue hue) {
            super(c); this.icon = icon; this.hue = hue;
            setText(label); setTextSize(13); setTypeface(Theme.medium()); setGravity(Gravity.CENTER_VERTICAL); setSingleLine(true);
            setPadding(dp(10), 0, dp(13), 0); setMinHeight(dp(40)); setClickable(true); setFocusable(true); setElevation(dp(3));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40)); lp.rightMargin = dp(8); setLayoutParams(lp);
            on(false);
        }
        void on(boolean on) {
            setSelected(on);
            setTextColor(on ? Theme.hueInk() : Theme.ink());
            setBackground(floating(on ? Theme.hue(hue) : Theme.surface(), 20));
            IconTile.before(this, on ? new IconTile(c, icon, hue, 22).solid() : new IconTile(c, icon, hue, 22).bare(), 6);
        }
    }

    private View round(String icon, Hue hue, String what) {
        FrameLayout v = new FrameLayout(c);
        GradientDrawable disc = new GradientDrawable(); disc.setShape(GradientDrawable.OVAL); disc.setColor(Theme.surface()); disc.setStroke(Math.max(1, dp(1)), Theme.border());
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), disc, null));
        v.addView(IconTile.view(c, new IconTile(c, icon, hue, 22).bare()), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        v.setContentDescription(what); v.setClickable(true); v.setFocusable(true); v.setElevation(dp(4));
        return v;
    }
    private LinearLayout.LayoutParams roundParams(int topGap) { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42)); lp.topMargin = dp(topGap); return lp; }
    private Button tool(String label) { Button b = new Button(c); b.setText(label); b.setTextSize(13); b.setPadding(0, 0, 0, 0); b.setMinWidth(0); b.setMinimumWidth(0); return b; }
    private Button action(String label, boolean main) {
        Button b = new Button(c); b.setText(label); b.setAllCaps(false); b.setTextSize(15); b.setTypeface(Theme.medium()); b.setStateListAnimator(null);
        b.setBackground(main ? Theme.primaryPill(c) : Theme.secondaryPill(c)); b.setTextColor(main ? Theme.accentInk() : Theme.accent());
        return b;
    }
    private RippleDrawable floating(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), Theme.shape(c, fill, Theme.border(), radius), null);
    }
    private LinearLayout column() { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private TextView text(String s, int size, int color) { TextView t = new TextView(c); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t; }
    private int dp(float x) { return Theme.dp(c, x); }
}
