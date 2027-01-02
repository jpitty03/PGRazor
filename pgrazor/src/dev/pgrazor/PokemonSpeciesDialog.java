package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.json.JSONObject;
import dev.pgrazor.SpeciesPickerDraft.Setting;

/** Shared offline species picker. Filters only change the view; Save commits a detached selection. */
final class PokemonSpeciesDialog {
    private PokemonSpeciesDialog() {}

    /** Display range mirrors the known National Dex; selected ids beyond it are still shown and kept. */
    private static final int DISPLAY_MIN = 1, DISPLAY_MAX = 1025;
    private static final String NAMES_ASSET = "pgrazor/map-icons/pokemon-names.json";
    private static final int NAMES_LIMIT = 2 * 1024 * 1024;
    private static volatile JSONObject cachedNames;

    /** Worker-thread read, shared with settings summaries. Root uses the module's bundled assets. */
    static JSONObject readNames(Context context) {
        if (cachedNames != null) return cachedNames;
        try (java.io.InputStream in = PgAssets.open(context, NAMES_ASSET)) {
            java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096]; int read;
            while ((read = in.read(buffer)) != -1) {
                if (bytes.size() + read > NAMES_LIMIT) return null;
                bytes.write(buffer, 0, read);
            }
            return cachedNames = new JSONObject(bytes.toString("UTF-8"));
        } catch (Exception ignored) { return null; }
    }

    static void show(Activity activity, String title, String noun, int max, Supplier<String> load,
                     Consumer<String> save, Runnable onSaved, String emptyLabel, Consumer<AlertDialog> track) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        new Picker(activity, title, noun, max, load, (opened, saved) -> save.accept(saved), onSaved, emptyLabel, false, false, track).open();
    }

    /** Picker for a filter where an empty selection means every species. */
    static void showFilter(Activity activity, String title, String noun, int max, Supplier<String> load,
                           Consumer<String> save, Runnable onSaved, String emptyLabel, Consumer<AlertDialog> track) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        new Picker(activity, title, noun, max, load, (opened, saved) -> save.accept(saved), onSaved, emptyLabel, true, false, track).open();
    }

    /** Raid boss picker; like {@link #showFilter}, an empty selection means any boss. */
    static void showRaid(Activity activity, String title, String noun, int max, Supplier<String> load,
                         Consumer<String> save, Runnable onSaved, String emptyLabel) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        new Picker(activity, title, noun, max, load, (opened, saved) -> save.accept(saved), onSaved, emptyLabel, true, true, null).open();
    }

    /** Raid picker that opens on the live raid lineup (now + next days) for the given tiers (0 = any). */
    static void showRaidLineup(Activity activity, String title, String noun, int max, int tierMask, Supplier<String> load,
                               Consumer<String> save, Runnable onSaved, String emptyLabel) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Picker picker = new Picker(activity, title, noun, max, load, (opened, saved) -> save.accept(saved), onSaved, emptyLabel, true, true, null);
        picker.lineupMask = tierMask; picker.category = LINEUP;
        picker.open();
    }

    /** View-only category for the raid lineup; kept apart from {@link PokemonCategories} indexes. */
    private static final int LINEUP = -1;

    private static String categoryHelp(int category, boolean raid) {
        if (category == PokemonCategories.STAGE_2 || category == PokemonCategories.STAGE_3)
            return "Stages count from the first species, including babies. Stage 2: evolved once; Stage 3: evolved twice.";
        return raid ? "Groups can include unreleased forms, not today's raid lineup. Use Raid tiers to require Mega/Primal raids."
            : "Groups can include unreleased forms.";
    }

    /** Each parent window registers its own editors. Restoring opens a draft without saving it. */
    static final class Session {
        private final java.util.EnumMap<Setting, Consumer<SpeciesPickerDraft>> editors = new java.util.EnumMap<>(Setting.class);
        private Picker active;

        void bind(Setting key, View button, Activity activity, String title, int max, Supplier<String> load,
                  Consumer<String> save, Runnable onSaved, String emptyLabel) {
            bindEdits(key, button, activity, title, max, load, (opened, saved) -> save.accept(saved), onSaved, emptyLabel);
        }

        /** For a list that can change while the picker is open: Save gets the list it opened with and the new one. */
        void bindEdits(Setting key, View button, Activity activity, String title, int max, Supplier<String> load,
                       BiConsumer<String, String> save, Runnable onSaved, String emptyLabel) {
            Consumer<SpeciesPickerDraft> open = draft -> {
                if (activity.isFinishing() || activity.isDestroyed() || isOpen()) return;
                active = new Picker(activity, title, "species", max, load, save, onSaved, emptyLabel, key.emptyMeansAll, false, null);
                active.setting = key;
                active.session = this;
                active.open(draft);
            };
            editors.put(key, open);
            button.setOnClickListener(v -> open.accept(null));
        }

        private boolean isOpen() { return active != null && active.dialog != null && active.dialog.isShowing(); }
        SpeciesPickerDraft snapshot() { return isOpen() ? active.snapshot() : null; }
        void restore(SpeciesPickerDraft draft) {
            if (draft == null) return;
            Consumer<SpeciesPickerDraft> open = editors.get(draft.setting);
            if (open != null) open.accept(draft);
            if (isOpen() && active.setting == draft.setting) {
                Control.event("species-picker-restored", draft.setting + " selected=" + active.selected.size());
            } else {
                Control.event("species-picker-missing", draft.setting.name());
            }
        }
        void close() {
            if (isOpen()) active.dialog.dismiss();
            active = null;
        }
    }

    private static final class Picker {
        private final Activity activity;
        private final Context ui;
        private final Runnable onSaved;
        private final String title, noun, emptyLabel;
        private final boolean emptyMeansAll, raid;
        private final java.util.function.Consumer<AlertDialog> track;
        private final int max;
        private final java.util.function.Supplier<String> load;
        private final BiConsumer<String, String> save;
        private String opened;   // the list Save compares against; survives an app switch
        private final TreeSet<Integer> selected = new TreeSet<>();
        private final List<Integer> all = new ArrayList<>();
        private final List<Integer> shown = new ArrayList<>();
        private volatile JSONObject names;   // dex-id string -> name; filled off the main thread
        private Adapter adapter;
        private TextView count;
        private android.widget.Button categoryButton;
        private TextView categoryHelp;
        private int category = PokemonCategories.ALL;   // view-only filter; never persisted
        private int lineupMask = -1;                    // tiers for the raid lineup; -1 = no lineup
        private volatile java.util.Map<Integer, RaidLineup.Boss> lineup;   // dex -> boss, in lineup order
        private java.util.TimeZone lineupZone;
        private String lineupNote = "Loading raid lineup…";
        private Setting setting;
        private Session session;
        private ListView list;
        private ScrollView categoryScroll;
        private EditText search;
        private AlertDialog dialog, categoryDialog;
        private boolean closed;

        Picker(Activity activity, String title, String noun, int max, java.util.function.Supplier<String> load,
               BiConsumer<String, String> save, Runnable onSaved, String emptyLabel, boolean emptyMeansAll, boolean raid, java.util.function.Consumer<AlertDialog> track) {
            this.activity = activity; this.ui = Theme.wrap(activity); this.onSaved = onSaved;
            this.title = title; this.noun = noun; this.max = max; this.load = load; this.save = save;
            this.emptyLabel = emptyLabel; this.emptyMeansAll = emptyMeansAll; this.raid = raid; this.track = track;
        }

        private int dp(float v) { return Theme.dp(ui, v); }

        SpeciesPickerDraft snapshot() {
            View row = list.getChildAt(0);
            int offset = row == null ? 0 : row.getTop() - list.getListPaddingTop();
            int categoryY = categoryDialog != null && categoryDialog.isShowing() ? categoryScroll.getScrollY() : -1;
            return new SpeciesPickerDraft(setting, opened, selected, new SearchDraft(search), category,
                    list.getFirstVisiblePosition(), offset, categoryY);
        }

        void open() { open(null); }

        void open(SpeciesPickerDraft draft) {
            // Seed from the saved canonical list (already validated and bounded by Control).
            String saved = load.get();
            opened = SpeciesPickerDraft.opened(draft, saved);
            if (!saved.isEmpty()) for (String token : saved.split(",")) {
                try { int id = Integer.parseInt(token.trim()); if (id >= 1 && id <= 2000) selected.add(id); }
                catch (NumberFormatException ignored) {}
            }
            // Displayed ids: the dex range plus any saved selection beyond it, so nothing is lost.
            TreeSet<Integer> ids = new TreeSet<>();
            for (int id = DISPLAY_MIN; id <= DISPLAY_MAX; id++) ids.add(id);
            ids.addAll(selected);
            if (draft != null) {
                draft.restoreSelection(selected);
                ids.addAll(selected);
                category = draft.category;
            }
            names = cachedNames;
            all.addAll(ids); shown.addAll(ids);

            LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(14); body.setPadding(pad, dp(8), pad, 0);

            // Keep search and the selection count visible. The other controls scroll with the
            // results so opening the keyboard cannot squeeze the last species off screen.
            LinearLayout filters = new LinearLayout(ui); filters.setOrientation(LinearLayout.VERTICAL);
            categoryButton = new android.widget.Button(ui); categoryButton.setAllCaps(false);
            categoryButton.setText("Category: " + label(category));
            categoryButton.setOnClickListener(v -> openCategoryPicker());
            filters.addView(categoryButton);
            TextView help = new TextView(ui); help.setTextSize(12);
            categoryHelp = help;
            help.setText(help(category));
            filters.addView(help);

            search = new EditText(ui); search.setHint("Search name or #dex"); search.setSingleLine(true);
            search.setInputType(InputType.TYPE_CLASS_TEXT);
            body.addView(search, new LinearLayout.LayoutParams(-1, dp(48)));
            count = new TextView(ui); count.setTextSize(12); count.setPadding(0, dp(4), 0, dp(4)); body.addView(count);

            LinearLayout bulk = new LinearLayout(ui); bulk.setOrientation(LinearLayout.HORIZONTAL);
            android.widget.Button selectBtn = new android.widget.Button(ui); selectBtn.setAllCaps(false);
            selectBtn.setText("Select shown"); selectBtn.setOnClickListener(v -> selectShown());
            android.widget.Button clearBtn = new android.widget.Button(ui); clearBtn.setAllCaps(false);
            clearBtn.setText("Clear shown"); clearBtn.setOnClickListener(v -> clearShown());
            bulk.addView(selectBtn, new LinearLayout.LayoutParams(0, -2, 1f));
            bulk.addView(clearBtn, new LinearLayout.LayoutParams(0, -2, 1f));
            android.widget.Button invertButton = new android.widget.Button(ui); invertButton.setAllCaps(false);
            invertButton.setText("Invert shown"); invertButton.setOnClickListener(v -> invertShown());
            bulk.addView(invertButton, new LinearLayout.LayoutParams(0, -2, 1f));
            filters.addView(bulk);

            list = new ListView(ui);
            list.addHeaderView(filters, null, false);
            adapter = new Adapter();
            list.setAdapter(adapter);
            list.setOnItemClickListener((parent, view, position, rowId) -> {
                Object item = parent.getItemAtPosition(position);
                if (!(item instanceof Integer)) return;
                int id = (Integer) item;
                if (!selected.remove(id)) {
                    if(selected.size()>=max){android.widget.Toast.makeText(activity,"Choose at most "+max+" "+noun+".",android.widget.Toast.LENGTH_SHORT).show();return;}
                    selected.add(id);
                }
                onSelectionChanged();
            });
            // A fixed height can be clipped by the parent while ListView still thinks every
            // match fits. Measure the actual space between the search field and the actions.
            body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1f));
            updateCount();

            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                public void onTextChanged(CharSequence s, int a, int b, int c) {}
                public void afterTextChanged(Editable e) { refreshShown(); list.setSelection(0); }
            });

            dialog = Theme.builder(ui)
                .setTitle(title)
                .setView(body)
                .setPositiveButton("Save", (d, w) -> commit())
                .setNeutralButton("Clear all", null)   // click overridden below so it does not dismiss
                .setNegativeButton("Cancel", null)
                .create();
            DialogLifecycle.bind(activity, dialog, () -> {
                closed = true;
                if (session != null && session.active == this) session.active = null;
                if (categoryDialog != null) categoryDialog.dismiss();
            });
            if (track != null) track.accept(dialog);
            dialog.setOnShowListener(d -> {
                Theme.fullScreen(dialog);
                Theme.style(body); Theme.style(filters); Theme.chrome(dialog);
                // Clear only empties the selection; the user can still Save or Cancel afterwards.
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                    selected.clear(); onSelectionChanged();
                });
            });
            if (draft != null) draft.search.restore(search); // TextWatcher also reapplies the category.
            dialog.show();
            if (draft != null) {
                list.setSelectionFromTop(draft.first, draft.offset);
                if (draft.categoryScroll >= 0) openCategoryPicker(draft.categoryScroll);
            }
            if (names == null) loadNames();
            if (lineupMask >= 0) { refreshShown(); loadLineup(); }
        }

        private String label(int index) { return index == LINEUP ? "Raid lineup" : PokemonCategories.LABELS[index]; }
        private String help(int index) { return index == LINEUP ? lineupNote : categoryHelp(index, raid); }

        /** Fetches the raid lineup off the main thread; the Raid lineup view fills in when it arrives. */
        private void loadLineup() {
            new Thread(() -> {
                JSONObject table = readNames(activity);
                String id = null;
                try {
                    double lat = Control.currentLatitude(), lon = Control.currentLongitude();
                    if (NearbyData.validPosition(lat, lon)) id = LocalTimeClock.known(TimeZoneLookup.zoneId(lat, lon));
                } catch (IllegalArgumentException ignored) {}
                java.util.TimeZone zone = id == null ? java.util.TimeZone.getDefault() : java.util.TimeZone.getTimeZone(id);
                String clock = (id == null ? "Device time" : "Map time") + " · " + zone.getID();
                RaidLineup.Result result = RaidLineup.load(activity.getCacheDir(), RaidLineup.nameLookup(table), zone);
                activity.runOnUiThread(() -> {
                    if (closed || activity.isFinishing() || activity.isDestroyed()) return;
                    java.util.LinkedHashMap<Integer, RaidLineup.Boss> map = new java.util.LinkedHashMap<>();
                    if (result != null) for (RaidLineup.Boss b : result.forTiers(lineupMask)) map.put(b.dex, b);
                    lineup = map;
                    lineupZone = zone;
                    lineupNote = result == null ? "Couldn't load the raid lineup."
                        : map.isEmpty() ? "No bosses for these tiers."
                        : result.live ? "Raids now and in the next 3 days."
                        : "Offline: lineup from " + day(result.fetchedMs) + ".";
                    if (!map.isEmpty()) lineupNote += " " + clock;
                    if (category == LINEUP) categoryHelp.setText(lineupNote);
                    refreshShown();
                });
            }, "pgrazor-raid-lineup").start();
        }

        private String day(long ms) {
            java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.getDefault());
            format.setTimeZone(lineupZone);
            return format.format(new java.util.Date(ms));
        }

        /** Recomputes the visible rows as the chosen category intersected with the search text. */
        private void refreshShown() {
            String query = search == null ? "" : search.getText().toString();
            shown.clear();
            if (category == LINEUP) {
                java.util.Map<Integer, RaidLineup.Boss> map = lineup;
                if (map != null) for (RaidLineup.Boss b : map.values())
                    if (SmartCatchPreferences.matchesSpecies(b.dex, b.name, query)) shown.add(b.dex);
                adapter.notifyDataSetChanged();
                updateCount();
                return;
            }
            for (int id : all) {
                if (!PokemonCategories.matches(category, id, selected.contains(id))) continue;
                if (SmartCatchPreferences.matchesSpecies(id, name(id), query)) shown.add(id);
            }
            adapter.notifyDataSetChanged();
            updateCount();
        }

        /** Repaints after a selection change; the Selected view's membership is recomputed as it changes. */
        private void onSelectionChanged() {
            if (category == PokemonCategories.SELECTED) { refreshShown(); return; }
            adapter.notifyDataSetChanged();
            updateCount();
        }

        /** Adds every visible row all-or-nothing: if the union would pass the cap, nothing is added. */
        private void selectShown() {
            TreeSet<Integer> union = new TreeSet<>(selected); union.addAll(shown);
            if (union.size() > max) {
                toast("That would exceed " + max + " " + noun + "; narrow the list first.");
                return;
            }
            selected.clear(); selected.addAll(union);
            onSelectionChanged();
        }

        /** Removes only the visible rows, leaving any selection the category or search hides intact. */
        private void clearShown() {
            if (selected.removeAll(shown)) onSelectionChanged();
        }

        /** Swaps ticked and unticked among the visible rows only, so the category and search bound it. */
        private void invertShown() {
            switch (SpeciesInversion.apply(selected, shown, max, emptyMeansAll)) {
                case APPLIED: onSelectionChanged(); break;
                case OVER_LIMIT: toast("That would exceed " + max + " " + noun + "; narrow the list first."); break;
                case EMPTY_MEANS_ALL: toast("Can't invert: no " + noun + " would be left, and an empty list means all."); break;
                case NOTHING_SHOWN: break;
            }
        }

        private void toast(String text) {
            android.widget.Toast.makeText(activity, text, android.widget.Toast.LENGTH_SHORT).show();
        }

        private void openCategoryPicker() { openCategoryPicker(0); }

        private void openCategoryPicker(int scrollY) {
            AlertDialog d = Theme.builder(ui).setTitle("Browse by category")
                .setNegativeButton("Cancel", null).create();
            final int offset = lineupMask >= 0 ? 1 : 0;
            String[] labels = new String[PokemonCategories.LABELS.length + offset];
            if (offset == 1) labels[0] = label(LINEUP);
            System.arraycopy(PokemonCategories.LABELS, 0, labels, offset, PokemonCategories.LABELS.length);
            categoryScroll = ChoiceList.attachScrollable(d, labels, index -> {
                category = index - offset;
                categoryButton.setText("Category: " + label(category));
                categoryHelp.setText(help(category));
                refreshShown();
            });
            categoryDialog = d;
            DialogLifecycle.bind(activity, d, () -> { if (categoryDialog == d) categoryDialog = null; });
            if (track != null) track.accept(d);
            d.setOnShowListener(x -> { Theme.chrome(d);
                Theme.card(d); });
            d.show();
            if (scrollY > 0) {
                ScrollView scroll = categoryScroll;
                scroll.post(() -> scroll.scrollTo(0, scrollY));
            }
        }

        private void updateCount() {
            String results = shown.isEmpty() ? "No matches" : shown.size() + " shown";
            String picked = selected.isEmpty() && emptyLabel != null ? emptyLabel
                : selected.size() + "/" + max + " " + noun + " selected";
            count.setText(results + " \u00b7 " + picked);
        }

        private void commit() {
            StringBuilder sb = new StringBuilder();
            for (int id : selected) { if (sb.length() > 0) sb.append(','); sb.append(id); }
            save.accept(opened, sb.toString());
            if (onSaved != null) onSaved.run();
        }

        /** Reads the bundled name table off the main thread; labels and name search refresh on arrival. */
        private void loadNames() {
            new Thread(() -> {
                final JSONObject result = readNames(activity);
                activity.runOnUiThread(() -> {
                    if (closed || activity.isFinishing() || activity.isDestroyed() || result == null) return;
                    names = result;
                    refreshShown(); // name search and category labels now resolve
                });
            }, "pgrazor-species-names").start();
        }

        private String name(int id) {
            JSONObject table = names;
            return table == null ? "" : table.optString(Integer.toString(id), "");
        }

        private final class Adapter extends BaseAdapter {
            public int getCount() { return shown.size(); }
            public Object getItem(int position) { return shown.get(position); }
            public long getItemId(int position) { return shown.get(position); }
            public View getView(int position, View convertView, ViewGroup parent) {
                CheckBox cb = convertView instanceof CheckBox ? (CheckBox) convertView : new CheckBox(ui);
                if (convertView == null) {
                    cb.setTextColor(Theme.ink());
                    Theme.styleCompound(cb);
                    cb.setClickable(false); cb.setFocusable(false); // the row click owns the toggle
                    cb.setMinHeight(dp(48)); cb.setPadding(dp(8), dp(8), dp(8), dp(8));
                }
                int id = shown.get(position);
                String name = name(id);
                java.util.Map<Integer, RaidLineup.Boss> map = lineup;
                RaidLineup.Boss boss = map == null ? null : map.get(id);
                if (boss != null) name = boss.name;
                String text = name.isEmpty() ? ("#" + id) : (name + "  (#" + id + ")");
                if (boss != null) text += "  · " + (boss.from == 0 ? "now" : day(boss.from));
                cb.setText(text);
                cb.setChecked(selected.contains(id));
                return cb;
            }
        }
    }
}
