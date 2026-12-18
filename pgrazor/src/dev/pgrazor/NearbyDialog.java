package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Nearby: one list combining what the game itself has loaded (wild Pokémon, gyms, stops, raids, Team GO
 * Rocket) with every enabled feed (iFlowGo, LivePokeMap). Feeds, the kinds shown, a minimum IV and the
 * on-screen overlay are chosen here. Opening, refreshing or tapping a row never starts an encounter, a catch
 * or movement; Walk and Teleport are explicit buttons in a row's details, as in the other feeds.
 */
final class NearbyDialog {
    private NearbyDialog() {}

    private static final int[] SHOW_BITS = {NearbyItem.SHOW_POKEMON, NearbyItem.SHOW_RAIDS, NearbyItem.SHOW_ROCKET,
        NearbyItem.SHOW_MAX, NearbyItem.SHOW_GYMS, NearbyItem.SHOW_STOPS};
    private static final String[] SHOW_LABELS = {"Pokémon", "Raids", "Rocket", "Max Battles", "Gyms", "PokéStops"};

    static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout root = new LinearLayout(ui);
        root.setOrientation(LinearLayout.VERTICAL);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Nearby").setView(root).setNegativeButton("Close", null).create();
        Screen screen = new Screen(activity, ui, dialog, root);
        DialogLifecycle.bind(activity, dialog, screen::close);
        dialog.setOnShowListener(d -> screen.attach());
        dialog.show();
    }

    private static final class Screen {
        private final Activity activity;
        private final Context ui;
        private final AlertDialog dialog;
        private final LinearLayout root;
        private final NearbyFeeds feeds;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final List<AlertDialog> children = new ArrayList<>();
        private final Runnable tick = this::tick;
        private final Adapter adapter = new Adapter();
        private List<NearbyItem> items = new ArrayList<>();
        private boolean closed;
        private TextView gameStatus, feedStatus, countLine;
        private Button[] showButtons;
        private Button minIvButton, overlayButton, opacityButton, tapButton;

        Screen(Activity activity, Context ui, AlertDialog dialog, LinearLayout root) {
            this.activity = activity; this.ui = ui; this.dialog = dialog; this.root = root;
            feeds = NearbyFeeds.get(activity);
        }

        void attach() {
            Theme.fullScreen(dialog);
            build();
            Theme.style(root);
            Theme.chrome(dialog);
            highlight();
            tick();
        }

        private void build() {
            int pad = dp(14);
            root.setPadding(pad, dp(4), pad, 0);
            root.addView(label("Wild Pokémon, raids and places around you, from the game's own map and the iFlowGo and LivePokeMap feeds. "
                + "Feeds send your map location, and their numbers are other players' sightings (unverified).", 12));

            showButtons = toggles(SHOW_LABELS, i -> { feeds.setShow(feeds.show() ^ SHOW_BITS[i]); highlight(); render(); });
            root.addView(row("Show", showButtons, 0, 3));
            root.addView(row("", showButtons, 3, 6));

            Button hunt = button("Smart Hunt");
            hunt.setOnClickListener(v -> {
                feeds.reloadTargets();
                new HuntDialog(activity,ui,feeds,children,this::render).show();
            });
            root.addView(hunt);
            minIvButton = button("");
            minIvButton.setOnClickListener(v -> pickMinIv());
            overlayButton = button("");
            overlayButton.setOnClickListener(v -> toggleOverlay());
            overlayButton.setOnLongClickListener(v -> resetOverlaySize());
            opacityButton = button("");
            opacityButton.setOnClickListener(v -> pickOpacity());
            tapButton = button("");
            tapButton.setOnClickListener(v -> {  // cycles: walk <-> teleport
                if (closed) return;
                feeds.setOverlayTap(feeds.overlayTap() == NearbyFeeds.TAP_TELEPORT ? NearbyFeeds.TAP_WALK : NearbyFeeds.TAP_TELEPORT);
                highlight();
            });
            root.addView(row("Min IV", new Button[]{minIvButton}, 0, 1));
            root.addView(row("Overlay", new Button[]{overlayButton, opacityButton, tapButton}, 0, 3));

            gameStatus = label("", 12); gameStatus.setPadding(0, dp(6), 0, 0); root.addView(gameStatus);
            feedStatus = label("", 12); root.addView(feedStatus);
            countLine = label("", 12); countLine.setPadding(0, 0, 0, dp(4)); root.addView(countLine);

            ListView list = new ListView(ui);
            list.setAdapter(adapter);
            list.setDividerHeight(0);
            TextView empty = label("Nothing to list yet.", 14);
            empty.setGravity(Gravity.CENTER); empty.setPadding(0, dp(24), 0, dp(24));
            FrameLayout listHolder = new FrameLayout(ui);
            listHolder.addView(list, new FrameLayout.LayoutParams(-1, -1));
            listHolder.addView(empty, new FrameLayout.LayoutParams(-1, -2));
            list.setEmptyView(empty);
            list.setOnItemClickListener((parent, view, position, id) -> {
                if (position >= 0 && position < items.size()) NearbyDetails.show(activity, items.get(position), children, dialog::dismiss);
            });
            root.addView(listHolder, new LinearLayout.LayoutParams(-1, 0, 1));
        }

        private interface Pick { void pick(int index); }

        private Button[] toggles(String[] labels, Pick pick) {
            Button[] out = new Button[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int index = i;
                out[i] = button(labels[i]);
                out[i].setOnClickListener(v -> { if (!closed) pick.pick(index); });
            }
            return out;
        }

        private LinearLayout row(String title, Button[] buttons, int from, int to) {
            LinearLayout r = new LinearLayout(ui);
            r.setOrientation(LinearLayout.HORIZONTAL); r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(label(title, 13), new LinearLayout.LayoutParams(dp(56), -2));
            for (int i = from; i < to; i++) r.addView(buttons[i], new LinearLayout.LayoutParams(0, dp(42), 1));
            return r;
        }

        private void highlight() {
            int show = feeds.show();
            for (int i = 0; i < showButtons.length; i++) mark(showButtons[i], (show & SHOW_BITS[i]) != 0);
            int minIv = feeds.minIv();
            minIvButton.setText(minIv <= 0 ? "Any" : minIv + "% or better");
            mark(minIvButton, minIv > 0);
            boolean overlay = feeds.overlay() != NearbyFeeds.OVERLAY_OFF;
            overlayButton.setText(overlay ? "On" : "Off");
            mark(overlayButton, overlay);
            opacityButton.setText("Background " + feeds.overlayAlpha() + "%");
            mark(opacityButton, false);
            int tap = feeds.overlayTap();
            tapButton.setText(tap == NearbyFeeds.TAP_TELEPORT ? "Tap: Teleport" : "Tap: Walk");
            mark(tapButton, true);
        }

        private static void mark(Button b, boolean on) {
            Theme.selected(b, on);
        }

        private void pickMinIv() {
            String[] labels = new String[NearbyFeeds.MIN_IV_CHOICES.length];
            for (int i = 0; i < labels.length; i++) {
                int v = NearbyFeeds.MIN_IV_CHOICES[i];
                labels[i] = v == 0 ? "Any\nPokémon with unknown IVs are listed too" : v + "% or better\nPokémon with unknown IVs are hidden";
            }
            AlertDialog d = new AlertDialog.Builder(ui).setTitle("Minimum IV").setNegativeButton("Cancel", null).create();
            ChoiceList.attach(d, labels, i -> { if (closed) return; feeds.setMinIv(NearbyFeeds.MIN_IV_CHOICES[i]); highlight(); render(); });
            children.add(d); d.setOnDismissListener(x -> children.remove(d));
            d.show();
        }

        /** The overlay button switches it on and off (no picker); a long press puts back its default size. */
        private void toggleOverlay() {
            if (closed) return;
            boolean on = feeds.overlay() == NearbyFeeds.OVERLAY_OFF;
            feeds.setOverlay(on);
            highlight();
            if (on) android.widget.Toast.makeText(activity, "Shows the nearest items with these filters. Drag it to move it, "
                + "drag its bottom-right corner to resize it; ⚙ opens this screen. Long-press On to reset its size.", android.widget.Toast.LENGTH_LONG).show();
        }

        private boolean resetOverlaySize() {
            if (closed) return true;
            feeds.resetOverlaySize();
            android.widget.Toast.makeText(activity, "Overlay size reset.", android.widget.Toast.LENGTH_SHORT).show();
            return true;
        }

        private void pickOpacity() {
            LinearLayout body = new LinearLayout(ui);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(20), dp(8), dp(20), 0);
            TextView value = label("", 14);
            android.widget.SeekBar slider = new android.widget.SeekBar(ui);
            slider.setMax(20);  // 5% steps
            slider.setProgress(Math.round(feeds.overlayAlpha() / 5f));
            slider.setContentDescription("Overlay background opacity");
            value.setText(feeds.overlayAlpha() + "% opaque");
            slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(android.widget.SeekBar bar, int progress, boolean fromUser) { value.setText(progress * 5 + "% opaque"); }
                public void onStartTrackingTouch(android.widget.SeekBar bar) {}
                public void onStopTrackingTouch(android.widget.SeekBar bar) {}
            });
            body.addView(value);
            body.addView(slider, new LinearLayout.LayoutParams(-1, dp(48)));
            body.addView(label("0% shows only the icons and text over the map; 100% is a solid background.", 12));
            AlertDialog d = new AlertDialog.Builder(ui).setTitle("Overlay background").setView(body)
                .setPositiveButton("Save", (x, w) -> { if (!closed) { feeds.setOverlayAlpha(slider.getProgress() * 5); highlight(); } })
                .setNeutralButton("Default", (x, w) -> { if (!closed) { feeds.setOverlayAlpha(NearbyFeeds.OVERLAY_ALPHA_DEFAULT); highlight(); } })
                .setNegativeButton("Cancel", null).create();
            d.setOnShowListener(x -> { Theme.style(body); Theme.chrome(d); });
            children.add(d); d.setOnDismissListener(x -> children.remove(d));
            d.show();
        }

        /** Once a second: renew, fetch when due, redraw. */
        private void tick() {
            if (closed) return;
            if (activity.isFinishing() || activity.isDestroyed()) { dialog.dismiss(); return; }
            feeds.tick();
            render();
            main.postDelayed(tick, 1000);
        }

        private void render() {
            if (closed || gameStatus == null) return;
            NearbyController.View view = feeds.view();
            items = feeds.shown(view);
            feeds.notifyMatches(view,items);
            adapter.notifyDataSetChanged();
            gameStatus.setText(feeds.gameStatus(view));
            feedStatus.setText(feeds.feedStatus(view));
            int loaded = 0, reported = 0, places = 0;
            for (NearbyItem i : items) { if (i.row != null) loaded++; else if (i.feed != null) reported++; else places++; }
            countLine.setText(items.size() + " shown: " + loaded + " loaded Pokémon, " + reported + " from feeds only, " + places + " places"
                + (view.enriched > 0 ? " · " + view.enriched + " loaded Pokémon filled from feeds" : ""));
        }

        // ------------------------------------------------------------------ rows

        private final class Adapter extends BaseAdapter {
            public int getCount() { return items.size(); }
            public Object getItem(int position) { return items.get(position); }
            public long getItemId(int position) { return position; }
            public View getView(int position, View convertView, ViewGroup parent) {
                Holder h = convertView == null ? buildRow(parent.getContext()) : (Holder) convertView.getTag();
                NearbyItem item = items.get(position);
                long now = System.currentTimeMillis();
                Bitmap icon = feeds.icon(item, now);
                if (icon != null) { h.icon.setImageBitmap(icon); h.icon.setVisibility(View.VISIBLE); h.fallback.setVisibility(View.GONE); }
                else {
                    h.icon.setImageDrawable(null); h.icon.setVisibility(View.GONE);
                    h.fallback.setText(NearbyFeeds.letter(item)); h.fallbackShape.setColor(NearbyFeeds.letterColor(item)); h.fallback.setVisibility(View.VISIBLE);
                }
                String title = feeds.title(item, now);
                h.icon.setContentDescription(title); h.fallback.setContentDescription(title);
                h.title.setText(title);
                h.title.setAlpha(item.inGame() || !item.isPokemon() ? 1f : 0.85f);
                h.subtitle.setText(feeds.subtitle(item, now));
                return h.view;
            }
        }

        private Holder buildRow(Context context) {
            Holder h = new Holder();
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
            int pad = dp(10); row.setPadding(pad, pad, pad, pad);
            FrameLayout iconHolder = new FrameLayout(context);
            h.fallback = new TextView(context); h.fallback.setGravity(Gravity.CENTER); h.fallback.setTextColor(Color.WHITE); h.fallback.setTextSize(14);
            h.fallbackShape = new GradientDrawable(); h.fallbackShape.setShape(GradientDrawable.OVAL); h.fallbackShape.setColor(Theme.MARK_POKEMON);
            h.fallback.setBackground(h.fallbackShape);
            iconHolder.addView(h.fallback, new FrameLayout.LayoutParams(-1, -1));
            h.icon = new ImageView(context); h.icon.setScaleType(ImageView.ScaleType.FIT_CENTER); h.icon.setAdjustViewBounds(true);
            iconHolder.addView(h.icon, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(44), dp(44)); iconLp.rightMargin = dp(12);
            row.addView(iconHolder, iconLp);
            LinearLayout text = new LinearLayout(context); text.setOrientation(LinearLayout.VERTICAL);
            h.title = new TextView(context); h.title.setTextSize(15.5f); h.title.setTextColor(Theme.ink());
            h.subtitle = new TextView(context); h.subtitle.setTextSize(12.5f); h.subtitle.setTextColor(Theme.muted());
            text.addView(h.title); text.addView(h.subtitle);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            row.setTag(h); h.view = row;
            return h;
        }

        private static final class Holder { View view; ImageView icon; TextView fallback, title, subtitle; GradientDrawable fallbackShape; }

        // ------------------------------------------------------------------ teardown

        void close() {
            if (closed) return;
            closed = true;
            main.removeCallbacksAndMessages(null);
            feeds.release();  // stops the reader and the feeds unless the overlay still shows Nearby
            for (AlertDialog d : new ArrayList<>(children)) { try { d.dismiss(); } catch (RuntimeException ignored) {} }
            children.clear();
        }

        private int dp(float v) { return Theme.dp(ui, v); }
        private TextView label(String text, int size) { TextView v = new TextView(ui); v.setText(text); v.setTextSize(size); return v; }
        private Button button(String text) {
            Button b = new Button(ui); b.setText(text); b.setAllCaps(false); b.setTextSize(12.5f);
            b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0); b.setPadding(dp(4), 0, dp(4), 0);
            return b;
        }
    }
}
