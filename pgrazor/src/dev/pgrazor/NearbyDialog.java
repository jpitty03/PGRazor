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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Nearby: one list combining what the game itself has loaded (wild Pokémon, gyms, stops, raids, Team GO
 * Rocket) with the available feeds (iFlowGo, LivePokeMap). The kinds shown, a minimum IV and the
 * on-screen overlay are chosen here. Opening, refreshing or tapping a row never starts an encounter, a catch
 * or movement; Walk and Teleport are explicit buttons in a row's details, as in the other feeds.
 */
final class NearbyDialog {
    private NearbyDialog() {}

    private static final int[] SHOW_BITS = {NearbyItem.SHOW_POKEMON, NearbyItem.SHOW_RAIDS, NearbyItem.SHOW_ROCKET,
        NearbyItem.SHOW_MAX, NearbyItem.SHOW_GYMS, NearbyItem.SHOW_STOPS};
    private static final String[] SHOW_LABELS = {"Pokémon", "Raids", "Rocket", "Max Battles", "Gyms", "PokéStops"};

    static void show(Activity activity) {
        show(activity,false);
    }

    static void show(Activity activity,boolean hunt) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout root = new LinearLayout(ui);
        root.setOrientation(LinearLayout.VERTICAL);
        AlertDialog dialog = new AlertDialog.Builder(ui).setView(root).create();
        Screen screen = new Screen(activity, ui, dialog, root);
        DialogLifecycle.bind(activity, dialog, screen::close);
        dialog.setOnShowListener(d -> {screen.attach();if(hunt)screen.openHunt();});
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
        private NearbyResults results = new NearbyResults("", false);
        private boolean ending, dust;
        private long session;
        private EditText query;
        private Button order, filters, stardust, targets, targetEdit, hunt;
        private ListView list;
        private TextView empty;
        private Button minIvButton, overlayButton, opacityButton, tapButton;

        Screen(Activity activity, Context ui, AlertDialog dialog, LinearLayout root) {
            this.activity = activity; this.ui = ui; this.dialog = dialog; this.root = root;
            feeds = NearbyFeeds.get(activity);
        }

        void attach() {
            feeds.reloadTargets();
            MapTheme.fullScreen(dialog);
            build();
            MapTheme.style(root);
            MapTheme.styleButtons(dialog);
            highlight();
            tick();
        }

        private void build() {
            int pad = dp(14);
            root.setPadding(pad, dp(6), pad, 0);
            LinearLayout header = line();
            TextView title = SettingsUi.title(ui, "Nearby");
            header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            hunt=button("Hunt");
            hunt.setOnClickListener(v->openHunt());
            header.addView(hunt,new LinearLayout.LayoutParams(dp(58),-2));
            Button sources = button("Sources");
            sources.setOnClickListener(v -> showSources());
            addButton(header, sources, dp(72));
            Button close = button("Close");
            close.setOnClickListener(v -> dialog.dismiss());
            addButton(header, close, dp(66));
            root.addView(header);
            TextView disclosure = label("Feeds use your map location. Reports are unverified.", 12);
            disclosure.setPadding(0, dp(4), 0, dp(8));
            root.addView(disclosure);

            LinearLayout search = line();
            search.setBackground(SettingsUi.fieldBackground(ui));
            query = new EditText(ui);
            query.setHint("Name, place or #415");
            query.setContentDescription("Search by Pokémon, place or Pokédex number");
            query.setTextSize(15); query.setSingleLine(true);
            query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            query.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            query.setBackground(null); query.setPadding(dp(12), 0, 0, 0);
            search.addView(query, new LinearLayout.LayoutParams(0, dp(48), 1));
            Button clear = button("Clear"); clear.setVisibility(View.GONE);
            clear.setContentDescription("Clear Nearby search");
            clear.setOnClickListener(v -> query.setText(""));
            search.addView(clear, new LinearLayout.LayoutParams(dp(62), -2));
            android.content.res.Configuration config = ui.getResources().getConfiguration();
            if (config.screenWidthDp >= 540 && config.screenWidthDp > config.screenHeightDp) {
                title.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                lp.setMarginStart(dp(12)); lp.setMarginEnd(dp(8));
                header.addView(search, 1, lp);
                disclosure.setPadding(0, dp(4), 0, 0);
            } else root.addView(search);
            query.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {}
                public void afterTextChanged(android.text.Editable s) {
                    clear.setVisibility(s.length() == 0 ? View.GONE : View.VISIBLE);
                    changed();
                }
            });
            LinearLayout tools = line();
            tools.setPadding(0, dp(6), 0, dp(6));
            countLine = label("", 13);
            tools.addView(countLine, new LinearLayout.LayoutParams(0, -2, 1));
            order = button("Nearest");
            order.setOnClickListener(v -> { ending = !ending; changed(); });
            addButton(tools, order, dp(94));
            filters = button("Filters");
            filters.setOnClickListener(v -> showFilters());
            addButton(tools, filters, dp(84));
            root.addView(tools);
            LinearLayout actions = line();
            stardust = button("Stardust");
            stardust.setOnClickListener(v -> { dust = !dust; changed(); });
            targets = button("Targets");
            targets.setOnClickListener(v -> {
                if (feeds.targetCount() == 0) pickTargets();
                else { feeds.focus(!feeds.focused()); changed(); }
            });
            Button nests = button("Nests"), plan = button("Plan walk");
            nests.setOnClickListener(v -> NestDialog.show(activity));
            plan.setOnClickListener(v -> new FieldGuide(activity, ui, children, feeds, results).show());
            for (Button b : new Button[]{stardust, targets, nests, plan}) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
                if (b != stardust) lp.setMarginStart(dp(6));
                actions.addView(b, lp);
            }
            actions.setPadding(0, 0, 0, dp(6));
            root.addView(actions);
            root.addView(SettingsUi.divider(ui), -1, dp(1));

            list = new ListView(ui);
            list.setAdapter(adapter);
            list.setDividerHeight(0);
            empty = label("", 14);
            empty.setGravity(Gravity.CENTER); empty.setPadding(0, dp(12), 0, dp(12));
            FrameLayout listHolder = new FrameLayout(ui);
            listHolder.addView(list, new FrameLayout.LayoutParams(-1, -1));
            listHolder.addView(empty, new FrameLayout.LayoutParams(-1, -2));
            list.setEmptyView(empty);
            list.setOnItemClickListener((parent, view, position, id) -> {
                if (closed || !(view.getTag() instanceof Holder)) return;
                Holder h = (Holder) view.getTag();
                NearbyDetails.show(activity, h.item, h.session, children, dialog::dismiss);
            });
            root.addView(listHolder, new LinearLayout.LayoutParams(-1, 0, 1));
            root.setFocusableInTouchMode(true); root.requestFocus();
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        private LinearLayout line() {
            LinearLayout line = new LinearLayout(ui); line.setGravity(Gravity.CENTER_VERTICAL);
            return line;
        }

        private void addButton(LinearLayout row, Button button, int width) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, -2);
            lp.setMarginStart(dp(6)); row.addView(button, lp);
        }

        private void changed() {
            if (closed || list == null) return;
            results = new NearbyResults(query.getText().toString(), ending, dust);
            highlight(); render(); list.setSelection(0);
        }

        private LinearLayout panel() {
            LinearLayout panel = new LinearLayout(ui); panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(18), dp(8), dp(18), dp(12));
            return panel;
        }

        private void showPanel(String title, LinearLayout panel, Runnable cleanup) {
            ScrollView scroll = new ScrollView(ui); scroll.addView(panel);
            AlertDialog d = new AlertDialog.Builder(ui).setTitle(title).setView(scroll).setPositiveButton("Done", null).create();
            children.add(d);
            d.setOnDismissListener(x -> { children.remove(d); cleanup.run(); });
            d.setOnShowListener(x -> {
                d.findViewById(android.R.id.content).setBackgroundColor(MapTheme.surface());
                MapTheme.style(panel); MapTheme.styleButtons(d); highlight(); render();
            });
            d.show();
        }

        private void showSources() {
            LinearLayout panel = panel();
            gameStatus = label("", 14); feedStatus = label("", 14);
            panel.addView(SettingsUi.sectionLabel(ui, "Game map"));
            panel.addView(gameStatus);
            panel.addView(new View(ui), 1, dp(12));
            panel.addView(SettingsUi.sectionLabel(ui, "External feeds"));
            panel.addView(feedStatus);
            panel.addView(new View(ui), 1, dp(12));
            panel.addView(label("iFlowGo and LivePokeMap receive your map location when used. Other players’ reports can differ from what you see.", 13));
            panel.addView(label("Nests updates automatically and accepts shared GPX reports. Nearby sightings are never used to infer nests.", 13));
            showPanel("Nearby sources", panel, () -> { gameStatus = feedStatus = null; });
        }

        private void showFilters() {
            LinearLayout panel = panel();
            panel.addView(SettingsUi.sectionLabel(ui, "Show in list and overlay"));
            CheckBox[] checks = new CheckBox[SHOW_BITS.length];
            for (int i = 0; i < checks.length; i += 2) {
                LinearLayout pair = line();
                for (int j = i; j < i + 2; j++) {
                    final int bit = SHOW_BITS[j];
                    CheckBox box = new CheckBox(ui); box.setText(SHOW_LABELS[j]); box.setTextSize(14);
                    box.setMinHeight(dp(48)); box.setChecked((feeds.show() & bit) != 0);
                    box.setOnClickListener(v -> {
                        feeds.setShow(box.isChecked() ? feeds.show() | bit : feeds.show() & ~bit);
                        changed();
                    });
                    checks[j] = box;
                    pair.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
                }
                panel.addView(pair);
            }
            minIvButton = button(""); minIvButton.setOnClickListener(v -> pickMinIv());
            panel.addView(minIvButton);
            targetEdit = button("");
            targetEdit.setOnClickListener(v -> pickTargets());
            panel.addView(targetEdit);
            panel.addView(label("Save to focus on these Pokémon in Nearby, Nests and the overlay. Tap Targets to switch back. Your list stays saved.", 12));
            Button reset = button("Reset filters");
            reset.setOnClickListener(v -> {
                feeds.setShow(NearbyItem.SHOW_DEFAULT); feeds.setMinIv(0); feeds.focus(false); dust = false;
                for (int i = 0; i < checks.length; i++) checks[i].setChecked((feeds.show() & SHOW_BITS[i]) != 0);
                changed();
            });
            panel.addView(new View(ui), 1, dp(6)); panel.addView(reset);
            panel.addView(new View(ui), 1, dp(14));
            panel.addView(SettingsUi.sectionLabel(ui, "Map overlay"));
            overlayButton = button(""); overlayButton.setOnClickListener(v -> toggleOverlay());
            overlayButton.setOnLongClickListener(v -> resetOverlaySize());
            opacityButton = button(""); opacityButton.setOnClickListener(v -> pickOpacity());
            tapButton = button("");
            tapButton.setOnClickListener(v -> {
                if (closed) return;
                feeds.setOverlayTap(feeds.overlayTap() == NearbyFeeds.TAP_TELEPORT ? NearbyFeeds.TAP_WALK : NearbyFeeds.TAP_TELEPORT);
                highlight();
            });
            for (Button b : new Button[]{overlayButton, opacityButton, tapButton}) {
                panel.addView(new View(ui), 1, dp(6)); panel.addView(b);
            }
            panel.addView(new View(ui), 1, dp(8));
            panel.addView(label("Long-press Overlay to reset its size. Search and sort affect only the list.", 12));
            showPanel("Nearby filters", panel, () -> { targetEdit = minIvButton = overlayButton = opacityButton = tapButton = null; });
        }

        private void highlight() {
            mark(hunt,Control.nearbyHunt!=0);
            hunt.setText(Control.nearbyHunt==0?"Hunt":"Hunt ✓");
            int show = feeds.show(), minIv = feeds.minIv();
            order.setText(ending ? "Ending soon" : "Nearest");
            order.setContentDescription("Sort by " + order.getText() + ". Tap to switch.");
            filters.setText("Filters (" + Integer.bitCount(show) + ")");
            mark(targets, feeds.focused());
            targets.setSelected(feeds.focused());
            targets.setText(feeds.focused() ? "Targets " + feeds.targetCount() : "Targets");
            targets.setBackground(feeds.focused() ? SettingsUi.accentPill(ui) : MapTheme.buttonBackground(ui));
            targets.setContentDescription("Target species, " + feeds.targetCount() + " saved, " + (feeds.focused() ? "on" : "off"));
            mark(stardust, dust);
            stardust.setSelected(dust);
            stardust.setContentDescription("Bonus Stardust only, " + (dust ? "on" : "off"));
            stardust.setBackground(dust ? SettingsUi.accentPill(ui) : MapTheme.buttonBackground(ui));
            mark(order, ending); mark(filters, minIv > 0 || show != NearbyItem.SHOW_DEFAULT);
            filters.setContentDescription("Filters, " + Integer.bitCount(show) + " categories, "
                + (minIv > 0 ? "minimum IV " + minIv + "%" : "any IV"));
            if (minIvButton == null) return;
            targetEdit.setText("Edit targets · " + feeds.targetCount() + " saved");
            minIvButton.setText("Minimum IV · " + (minIv <= 0 ? "Any" : minIv + "% or better"));
            mark(minIvButton, minIv > 0);
            boolean overlay = feeds.overlay() != NearbyFeeds.OVERLAY_OFF;
            overlayButton.setText(overlay ? "Overlay on" : "Overlay off");
            mark(overlayButton, overlay);
            opacityButton.setText("Background " + feeds.overlayAlpha() + "%");
            tapButton.setText(feeds.overlayTap() == NearbyFeeds.TAP_TELEPORT ? "Tap to teleport" : "Tap to walk");
        }

        private static void mark(Button b, boolean on) {
            b.setTextColor(on ? MapTheme.accent() : MapTheme.muted());
            b.setTypeface(null, on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        }

        private void openHunt(){
            new HuntDialog(activity,ui,feeds,children,()->{
                if(closed)return;
                query.setText("");dust=false;changed();
            }).show();
        }

        private void pickTargets() {
            PokemonSpeciesDialog.show(activity, "Nearby targets", "species", Control.NEARBY_TARGET_LIMIT,
                () -> Control.nearbyTargets, feeds::saveTargets, this::changed, "All species",
                d -> NearbyDetails.track(children, d));
        }

        private void pickMinIv() {
            String[] labels = new String[NearbyFeeds.MIN_IV_CHOICES.length];
            for (int i = 0; i < labels.length; i++) {
                int v = NearbyFeeds.MIN_IV_CHOICES[i];
                labels[i] = v == 0 ? "Any\nPokémon with unknown IVs are listed too" : v + "% or better\nPokémon with unknown IVs are hidden";
            }
            AlertDialog d = new AlertDialog.Builder(ui).setTitle("Minimum IV").setNegativeButton("Cancel", null).create();
            ChoiceList.attach(d, labels, i -> { if (closed) return; feeds.setMinIv(NearbyFeeds.MIN_IV_CHOICES[i]); changed(); });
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
            d.setOnShowListener(x -> { MapTheme.style(body); MapTheme.styleButtons(d); });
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
            if (closed || list == null) return;
            NearbyController.View view = feeds.view();
            long now = System.currentTimeMillis();
            List<NearbyItem> shown = feeds.shown(view);
            feeds.notifyMatches(view,shown);
            feeds.notifyKecleon(shown);
            items = results.select(shown, feeds::speciesName, now);
            session = view.session;
            adapter.notifyDataSetChanged();
            if (gameStatus != null) {
                int loaded = 0, reported = 0, places = 0, enriched = 0;
                for (NearbyItem i : items) {
                    if (i.row != null) { loaded++; if (i.row.usesProvider()) enriched++; }
                    else if (i.feed != null) reported++;
                    else places++;
                }
                gameStatus.setText(feeds.gameStatus(view) + "\n\nShowing " + loaded + " loaded Pokémon, "
                    + reported + " feed sightings and " + places + " places. Feeds added details to " + enriched + " loaded Pokémon.");
                feedStatus.setText(feeds.feedStatus(view));
            }
            boolean stale = view.state == NearbyController.NativeState.STALE;
            String minimum = feeds.minIv() > 0 ? " · IV " + feeds.minIv() + "%+" : "";
            countLine.setText(items.size() + (Control.nearbyHunt==0?" shown":items.size()==1?" match":" matches") + (stale ? " · Map stale" : minimum));
            countLine.setTextColor(stale ? SettingsUi.warn() : MapTheme.muted());
            if (items.isEmpty()) {
                empty.setText(feeds.show() == 0 ? "Choose a category in Filters."
                    : (dust || feeds.focused()) && (feeds.show() & NearbyItem.SHOW_POKEMON) == 0 ? "Turn on Pokémon in Filters."
                    : Control.nearbyHunt!=0 && shown.isEmpty() ? "No hunt matches yet. Tap Hunt to review your rules."
                    : feeds.focused() && shown.isEmpty() ? "No targets nearby. Tap Targets to show all."
                    : dust && !shown.isEmpty() ? "No bonus Stardust matches. Tap Stardust to show all."
                    : !shown.isEmpty() ? "No matches. Try another name or number."
                    : !view.items.isEmpty() ? "No results match your filters."
                    : view.state == NearbyController.NativeState.WAITING ? "Waiting for the map…"
                    : "Nothing nearby. Check Sources for updates.");
            }
        }

        // ------------------------------------------------------------------ rows

        private final class Adapter extends BaseAdapter {
            public int getCount() { return items.size(); }
            public Object getItem(int position) { return items.get(position); }
            public long getItemId(int position) { return position; }
            public View getView(int position, View convertView, ViewGroup parent) {
                Holder h = convertView == null ? buildRow(parent.getContext()) : (Holder) convertView.getTag();
                NearbyItem item = items.get(position);
                h.item = item; h.session = session;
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
                String extra = item.isPokemon() ? CatchDust.label(item.dexId()) : "";
                h.subtitle.setText(feeds.subtitle(item, now) + (extra.isEmpty() ? "" : " · " + extra));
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
            h.fallbackShape = new GradientDrawable(); h.fallbackShape.setShape(GradientDrawable.OVAL); h.fallbackShape.setColor(Color.rgb(46, 160, 100));
            h.fallback.setBackground(h.fallbackShape);
            iconHolder.addView(h.fallback, new FrameLayout.LayoutParams(-1, -1));
            h.icon = new ImageView(context); h.icon.setScaleType(ImageView.ScaleType.FIT_CENTER); h.icon.setAdjustViewBounds(true);
            iconHolder.addView(h.icon, new FrameLayout.LayoutParams(-1, -1));
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(44), dp(44)); iconLp.rightMargin = dp(12);
            row.addView(iconHolder, iconLp);
            LinearLayout text = new LinearLayout(context); text.setOrientation(LinearLayout.VERTICAL);
            h.title = new TextView(context); h.title.setTextSize(15.5f); h.title.setTextColor(MapTheme.ink());
            h.subtitle = new TextView(context); h.subtitle.setTextSize(12.5f); h.subtitle.setTextColor(MapTheme.muted());
            text.addView(h.title); text.addView(h.subtitle);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            row.setTag(h); h.view = row;
            return h;
        }

        private static final class Holder { NearbyItem item; long session; View view; ImageView icon; TextView fallback, title, subtitle; GradientDrawable fallbackShape; }

        // ------------------------------------------------------------------ teardown

        void close() {
            if (closed) return;
            closed = true;
            main.removeCallbacksAndMessages(null);
            feeds.release();  // stops the reader and the feeds unless the overlay still shows Nearby
            for (AlertDialog d : new ArrayList<>(children)) { try { d.dismiss(); } catch (RuntimeException ignored) {} }
            children.clear();
        }

        private int dp(float v) { return MapTheme.dp(ui, v); }
        private TextView label(String text, int size) { TextView v = new TextView(ui); v.setText(text); v.setTextSize(size); return v; }
        private Button button(String text) {
            Button b = new Button(ui); b.setText(text); b.setAllCaps(false); b.setTextSize(12.5f);
            b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48)); b.setPadding(dp(4), 0, dp(4), 0);
            return b;
        }
    }
}
