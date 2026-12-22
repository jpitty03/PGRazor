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
        private TextView gameStatus, countLine;
        private Button filters;

        Screen(Activity activity, Context ui, AlertDialog dialog, LinearLayout root) {
            this.activity = activity; this.ui = ui; this.dialog = dialog; this.root = root;
            feeds = NearbyFeeds.get(activity);
        }

        void attach() {
            Theme.fullScreen(dialog);
            build();
            Theme.style(root);
            Theme.chrome(dialog);
            filters.setBackground(Theme.secondaryPill(ui));
            label();
            tick();
        }

        private void build() {
            int pad = dp(14);
            root.setPadding(pad, dp(4), pad, 0);
            LinearLayout head = new LinearLayout(ui); head.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout texts = new LinearLayout(ui); texts.setOrientation(LinearLayout.VERTICAL);
            countLine = SettingsUi.text(ui, "", (int) Theme.TYPE_BODY, Theme.ink()); countLine.setTypeface(Theme.medium()); texts.addView(countLine);
            gameStatus = SettingsUi.text(ui, "", (int) Theme.TYPE_META, Theme.muted()); gameStatus.setTag(SettingsUi.TAG_TINT, Boolean.TRUE); texts.addView(gameStatus);
            head.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            filters = new Button(ui); filters.setAllCaps(false); filters.setOnClickListener(v -> { if (!closed) showFilters(); });
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-2, dp(38)); fp.leftMargin = dp(10); head.addView(filters, fp);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2); hp.bottomMargin = dp(8); root.addView(head, hp);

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
                if (position >= 0 && position < items.size() && NearbyDetails.act(activity, items.get(position), feeds.overlayTap() == NearbyFeeds.TAP_TELEPORT)) dialog.dismiss();
            });
            list.setOnItemLongClickListener((parent, view, position, id) -> {
                if (position >= 0 && position < items.size()) NearbyDetails.show(activity, items.get(position), children, dialog::dismiss);
                return true;
            });
            root.addView(listHolder, new LinearLayout.LayoutParams(-1, 0, 1));
        }

        /** The number of changed filters is on the button, so a short list explains itself. */
        private void label() {
            int hidden = 0;
            for (int bit : SHOW_BITS) if ((feeds.show() & bit) == 0) hidden++;
            int count = hidden + (feeds.minIv() > 0 ? 1 : 0);
            filters.setText(count == 0 ? "Filters" : "Filters · " + count);
        }

        /** What the list shows and how the on-screen overlay behaves. Each change applies at once. */
        private void showFilters() {
            LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL); int pad = dp(16); body.setPadding(pad, dp(4), pad, pad);
            body.addView(SettingsUi.subhead(ui, "Show", Hue.EXPLORE));
            for (int i = 0; i < SHOW_BITS.length; i++) {
                final int bit = SHOW_BITS[i];
                android.widget.CheckBox kind = new android.widget.CheckBox(ui); kind.setText(SHOW_LABELS[i]); kind.setChecked((feeds.show() & bit) != 0);
                kind.setOnCheckedChangeListener((v, on) -> { if (closed) return; feeds.setShow(on ? feeds.show() | bit : feeds.show() & ~bit); label(); render(); });
                body.addView(kind, new LinearLayout.LayoutParams(-1, -2));
            }
            Button minIv = SettingsUi.button(ui, ""); body.addView(minIv);
            Button tap = SettingsUi.button(ui, ""); body.addView(tap);
            body.addView(SettingsUi.subhead(ui, "Overlay on the map", Hue.EXPLORE));
            android.widget.CheckBox overlay = new android.widget.CheckBox(ui); overlay.setText("Show the overlay"); body.addView(overlay, new LinearLayout.LayoutParams(-1, -2));
            Stepper background = Stepper.add(body, "Background", 0, 100).step(5).format(n -> n + "%");
            Button reset = SettingsUi.button(ui, "Reset the overlay"); body.addView(reset);
            body.addView(SettingsUi.note(ui, "The overlay lists the nearest items with these filters. Drag it to move it, or drag its bottom-right corner to change its size. Its round button opens this list."));
            body.addView(SettingsUi.subhead(ui, "Sources", Hue.EXPLORE));
            TextView sources = SettingsUi.note(ui, ""); body.addView(sources);
            body.addView(SettingsUi.note(ui, "The list joins the game's own map with the iFlowGo and LivePokeMap feeds. The feeds get your map location, and their numbers are reports from other players that nobody checked."));

            Runnable update = () -> {
                NearbyController.View view = feeds.view(); String from = feeds.gameStatus(view) + "\n" + feeds.feedStatus(view);
                if (!from.contentEquals(sources.getText())) sources.setText(from);
                SettingsUi.setLabel(minIv, "Min IV: " + (feeds.minIv() <= 0 ? "Any" : feeds.minIv() + "% or better"));
                boolean on = feeds.overlay() != NearbyFeeds.OVERLAY_OFF;
                if (overlay.isChecked() != on) overlay.setChecked(on);
                background.set(feeds.overlayAlpha());
                SettingsUi.setLabel(tap, "Tap on an item: " + (feeds.overlayTap() == NearbyFeeds.TAP_TELEPORT ? "Teleport" : "Walk") + "\nIn the list and on the overlay. Hold an item for its details.");
                SettingsUi.enabled(background, on); SettingsUi.enabled(reset, on);
            };
            minIv.setOnClickListener(v -> pickMinIv(update));
            overlay.setOnCheckedChangeListener((v, on) -> { if (closed || on == (feeds.overlay() != NearbyFeeds.OVERLAY_OFF)) return; feeds.setOverlay(on); update.run(); });
            background.onChange(n -> { if (!closed) feeds.setOverlayAlpha(n); });
            tap.setOnClickListener(v -> { if (closed) return; feeds.setOverlayTap(feeds.overlayTap() == NearbyFeeds.TAP_TELEPORT ? NearbyFeeds.TAP_WALK : NearbyFeeds.TAP_TELEPORT); update.run(); });
            reset.setOnClickListener(v -> { if (closed) return; feeds.resetOverlaySize(); feeds.setOverlayAlpha(NearbyFeeds.OVERLAY_ALPHA_DEFAULT); update.run();
                android.widget.Toast.makeText(activity, "Overlay size and background reset.", android.widget.Toast.LENGTH_SHORT).show(); });
            update.run();

            android.widget.ScrollView scroll = new android.widget.ScrollView(ui); scroll.addView(body);
            AlertDialog d = new AlertDialog.Builder(ui).setTitle("Filters").setView(scroll).setPositiveButton("Close", null).create();
            Runnable again = new Runnable() { public void run() { if (closed || !d.isShowing()) return; update.run(); main.postDelayed(this, 1000); } };
            d.setOnShowListener(x -> { Theme.style(body); SettingRows.decorate(ui, body, "radar", Hue.EXPLORE); background.icon("moon", Hue.EXPLORE); Theme.chrome(d); Theme.card(d); main.postDelayed(again, 1000); });
            children.add(d); d.setOnDismissListener(x -> { children.remove(d); main.removeCallbacks(again); });
            d.show();
        }

        private void pickMinIv(Runnable update) {
            String[] labels = new String[NearbyFeeds.MIN_IV_CHOICES.length];
            for (int i = 0; i < labels.length; i++) {
                int v = NearbyFeeds.MIN_IV_CHOICES[i];
                labels[i] = v == 0 ? "Any\nPokémon with unknown IVs are listed too" : v + "% or better\nPokémon with unknown IVs are hidden";
            }
            AlertDialog d = new AlertDialog.Builder(ui).setTitle("Minimum IV").setNegativeButton("Cancel", null).create();
            ChoiceList.attach(d, labels, i -> { if (closed) return; feeds.setMinIv(NearbyFeeds.MIN_IV_CHOICES[i]); label(); update.run(); render(); });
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
            adapter.notifyDataSetChanged();
            countLine.setText(items.isEmpty() ? "Nothing nearby" : items.size() + " nearby");
            // Details of a healthy list are in the filters; a problem shows here.
            gameStatus.setText(view.state == NearbyController.NativeState.READY ? "Nearest first · tap to " + (feeds.overlayTap() == NearbyFeeds.TAP_TELEPORT ? "teleport" : "walk") + ", hold for details" : feeds.gameStatus(view));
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
    }
}
