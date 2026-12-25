package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.net.Uri;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class FavoritesDialog {
    private final Activity activity;
    private final Context ui;
    private final Consumer<SavedPlaces.Entry> onMap;
    private final List<AlertDialog> dialogs = new ArrayList<>();
    QuickLocationDialogs.TeleportTarget teleport, walk;
    private boolean closed;
    private Library library;
    private double latitude,longitude;
    private AlertDialog parent,actionDialog,editorDialog;
    private String actionId,editId;
    private EditText editName,editFolder;
    private double editLat,editLon;

    static final class State {
        SearchDraft search,name,folder;
        int position;
        boolean nearest;
        String id;
        double lat,lon;
    }

    FavoritesDialog(Activity activity, AlertDialog parent, QuickLocationDialogs.TeleportTarget teleport,
                    QuickLocationDialogs.TeleportTarget walk, Consumer<SavedPlaces.Entry> onMap, double lat, double lon) {
        this(activity,teleport,walk,onMap);
        this.parent=parent;
        latitude=lat; longitude=lon;
    }

    State save() {
        if(closed || library==null || !library.dialog.isShowing())return null;
        if(library.pending!=null)return library.pending;
        State state=new State();
        state.search=new SearchDraft(library.search);
        state.position=library.list.getFirstVisiblePosition();
        state.nearest=library.nearest.isChecked();
        if(editorDialog!=null && editorDialog.isShowing()){
            if(editorDialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled()){
                state.name=new SearchDraft(editName);
                state.folder=new SearchDraft(editFolder);
                state.id=editId;
                state.lat=editLat;state.lon=editLon;
            }
        }else if(actionDialog!=null && actionDialog.isShowing())state.id=actionId;
        return state;
    }

    void open(State previous) {
        if(closed || !alive() || (library!=null && library.dialog.isShowing()))return;
        library=new Library(latitude,longitude,null);
        library.pending=previous;
        library.load();
    }

    FavoritesDialog(Activity activity, QuickLocationDialogs.TeleportTarget teleport,
                    QuickLocationDialogs.TeleportTarget walk, Consumer<SavedPlaces.Entry> onMap) {
        this.activity = activity;
        this.teleport = teleport;
        this.walk = walk;
        this.onMap = onMap;
        ui = Theme.wrap(activity);
    }

    private int dp(int n) { return Theme.dp(ui, n); }
    private boolean alive() { return (parent==null || parent.isShowing()) && !activity.isDestroyed() && !activity.isFinishing(); }
    private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_LONG).show(); }

    void close() {
        closed = true;
        for (AlertDialog dialog : new ArrayList<>(dialogs)) dialog.dismiss();
    }

    private void show(AlertDialog dialog) {
        if (closed || !alive()) return;
        dialogs.add(dialog);
        DialogLifecycle.bind(activity, dialog, () -> {
            dialogs.remove(dialog);
            if (library != null && library.dialog == dialog) library = null;
        });
        dialog.show();
        Theme.chrome(dialog);
    }

    private LinearLayout column() {
        LinearLayout body = new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(6), dp(16), dp(4));
        return body;
    }

    private EditText field(String hint) {
        return field(new EditText(ui), hint);
    }

    private <T extends EditText> T field(T field, String hint) {
        field.setSingleLine(true);
        field.setTextSize(15);
        field.setHint(hint);
        field.setContentDescription(hint);
        field.setMinHeight(dp(48));
        SettingsUi.styleTree(ui, field);
        return field;
    }

    private <T> void work(AlertDialog owner, Callable<T> job, Consumer<T> success, Consumer<String> error) {
        new Thread(() -> {
            try {
                T value = job.call();
                activity.runOnUiThread(() -> {
                    if (!closed && alive() && owner.isShowing()) success.accept(value);
                });
            } catch (Exception e) {
                String detail = e instanceof IOException || e instanceof IllegalArgumentException ? e.getMessage() : null;
                activity.runOnUiThread(() -> {
                    if (!closed && alive() && owner.isShowing())
                        error.accept(detail == null ? "Favorites unavailable. Please retry." : detail);
                });
            }
        }, "pgrazor-favorites").start();
    }

    private void busy(AlertDialog dialog, boolean saving) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!saving);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!saving);
        dialog.setCancelable(!saving);
    }

    private final class Library extends BaseAdapter {
        final AlertDialog dialog;
        final EditText search = field("Name, folder or coordinates");
        final CheckBox nearest = new CheckBox(ui);
        final TextView notice = SettingsUi.caption(ui, "");
        final Button undo = SettingsUi.button(ui, "Undo");
        final ListView list = new ListView(ui);
        FavoriteCatalog catalog;
        List<FavoriteCatalog.Row> visible = Collections.emptyList();
        int revision;
        State pending;

        Library(double lat, double lon, String name) {
            LinearLayout body = column();
            body.setFocusableInTouchMode(true);
            body.addView(search);
            nearest.setEnabled(false);
            nearest.setText("Nearest first");
            nearest.setMinHeight(dp(48));
            SettingsUi.styleTree(ui, nearest);
            body.addView(nearest);
            notice.setPadding(dp(4), dp(4), dp(4), dp(12));
            body.addView(notice);
            undo.setVisibility(View.GONE);
            body.addView(undo);
            list.setAdapter(this);
            list.setDivider(null);
            body.addView(list, new LinearLayout.LayoutParams(-1, -2));
            dialog = Theme.builder(ui).setTitle("Favorites").setView(body)
                .setPositiveButton(onMap == null ? "Save here" : "Add selected", null)
                .setNeutralButton("Import", (d,w) -> pick())
                .setNegativeButton("Close", null).create();
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            show(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (onMap == null) save(Control.currentLatitude(), Control.currentLongitude(), null);
                else save(lat, lon, name);
            });
            list.setOnItemClickListener((parent, row, position, id) -> actions(getItem(position).place));
            nearest.setOnCheckedChangeListener((v, checked) -> filter(true));
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
                public void onTextChanged(CharSequence s,int start,int before,int count) {}
                public void afterTextChanged(Editable value) { filter(true); }
            });
        }

        void load() {
            int request = ++revision;
            if (catalog == null) notice.setText("Loading favorites…");
            double lat = Control.currentLatitude(), lon = Control.currentLongitude();
            boolean hours24 = android.text.format.DateFormat.is24HourFormat(ui);
            work(dialog, () -> new FavoriteCatalog(new SavedPlaces(activity).read(), lat, lon, System.currentTimeMillis(), hours24),
                data -> {
                    if (request != revision) return;
                    catalog = data;
                    nearest.setEnabled(CooldownState.valid(lat, lon));
                    State state=pending;
                    pending=null;
                    if(state!=null){
                        state.search.restore(search);
                        nearest.setChecked(nearest.isEnabled() && state.nearest);
                    }
                    filter(false);
                    if(state==null)return;
                    list.setSelection(state.position);
                    SavedPlaces.Entry entry=null;
                    if(state.id!=null){
                        for(FavoriteCatalog.Row row:data.rows)if(state.id.equals(row.place.id)){entry=row.place;break;}
                        if(entry==null || (state.name!=null && (entry.latitude!=state.lat || entry.longitude!=state.lon)))return;
                    }
                    if(state.name!=null){
                        editor(entry,state.lat,state.lon,null);
                        state.name.restore(editName);
                        state.folder.restore(editFolder);
                    }else if(entry!=null)actions(entry);
                }, message -> {
                    if (request != revision) return;
                    notice.setVisibility(View.VISIBLE);
                    notice.setText(message);
                });
        }

        void filter(boolean top) {
            if (catalog == null) return;
            visible = catalog.find(search.getText().toString(), nearest.isChecked());
            int count = catalog.rows.size();
            dialog.setTitle("Favorites (" + count + "/" + SavedPlaces.LIMIT + ")");
            String info = catalog.damaged ? "Some saved places could not be read." :
                count == 0 ? "Save a place or import a file to get started." :
                visible.isEmpty() ? "No matches. Try another name or folder." : "";
            notice.setText(info);
            notice.setVisibility(info.isEmpty() ? View.GONE : View.VISIBLE);
            notifyDataSetChanged();
            if (top) list.setSelection(0);
        }

        @Override public int getCount() { return visible.size(); }
        @Override public FavoriteCatalog.Row getItem(int position) { return visible.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convert, ViewGroup parent) {
            PlaceRow row = convert == null ? new PlaceRow() : (PlaceRow)convert;
            row.bind(getItem(position));
            return row;
        }

        void deleted(SavedPlaces.Entry place, int index) {
            undo.setVisibility(View.VISIBLE);
            undo.setEnabled(true);
            undo.setText("Undo deletion · " + place.name);
            undo.setOnClickListener(v -> {
                undo.setEnabled(false);
                work(dialog, () -> { new SavedPlaces(activity).insert(place, index); return place; },
                    restored -> { undo.setVisibility(View.GONE); load(); },
                    error -> { undo.setEnabled(true); toast(error); });
            });
            load();
        }
    }

    private final class PlaceRow extends LinearLayout {
        final TextView name = SettingsUi.text(ui, "", 16, Theme.ink());
        final TextView distance = SettingsUi.text(ui, "", 13, Theme.accent());
        final TextView details = SettingsUi.caption(ui, "");
        PlaceRow() {
            super(ui);
            setOrientation(VERTICAL);
            setPadding(0, 0, 0, dp(6));
            LinearLayout content = column();
            content.setPadding(dp(12), dp(10), dp(12), dp(10));
            content.setBackground(SettingsUi.cardBackground(ui));
            LinearLayout top = new LinearLayout(ui);
            top.setGravity(Gravity.CENTER_VERTICAL);
            name.setTypeface(Theme.medium());
            distance.setPadding(dp(6), 0, 0, 0);
            top.addView(name, new LayoutParams(0,-2,1));
            top.addView(distance);
            content.addView(top);
            details.setPadding(0, dp(4), 0, 0);
            content.addView(details);
            addView(content);
        }
        void bind(FavoriteCatalog.Row row) {
            name.setText(row.place.name);
            distance.setText(row.distance());
            String folder = row.place.folder.isEmpty() ? "" : row.place.folder + " · ";
            details.setText(folder + row.coordinates + (row.local == null ? "" : "\n" + row.local));
        }
    }

    private void actions(SavedPlaces.Entry place) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        AlertDialog owner = library.dialog;
        double lat = place.latitude, lon = place.longitude;
        if (onMap != null) {
            labels.add("Show on map");
            actions.add(() -> { owner.dismiss(); onMap.accept(place); });
        }
        if (Control.desiredEnabled()) {
            labels.add("Teleport\nCooldown on arrival · " + TeleportDialog.duration(Cooldown.remainingAt(lat, lon)));
            actions.add(() -> TeleportDialog.confirm(activity, lat, lon, (a,b) -> {
                if (!Control.desiredEnabled() || !teleport.teleport(a,b)) return false;
                owner.dismiss();
                return true;
            }));
        }
        if (walk != null && Control.desiredEnabled()) {
            labels.add("Walk here");
            actions.add(() -> {
                if (Control.desiredEnabled() && walk.teleport(lat,lon)) {
                    owner.dismiss();
                    toast("Walking to " + place.name);
                }
            });
        }
        labels.add("Copy coordinates\n" + CoordinateClipboard.text(lat,lon));
        actions.add(() -> CoordinateClipboard.copy(activity, lat, lon, "Coordinates copied"));
        labels.add("Edit name or folder");
        actions.add(() -> editor(place, lat, lon, place.name));
        labels.add("Delete");
        actions.add(() -> delete(place));
        AlertDialog dialog = Theme.builder(ui).setTitle(place.name).setNegativeButton("Cancel", null).create();
        actionDialog=dialog;actionId=place.id;
        show(ChoiceList.attach(dialog, labels.toArray(new String[0]), i -> actions.get(i).run()));
    }

    void save(double lat, double lon, String name) {
        if(!CooldownState.valid(lat,lon)){toast("Waiting for your location.");return;}
        if (!closed && alive()) editor(null, lat, lon, name);
    }

    private void editor(SavedPlaces.Entry old, double lat, double lon, String initial) {
        LinearLayout body = column();
        body.addView(SettingsUi.caption(ui, CoordinateClipboard.text(lat,lon)));
        EditText name = field("Place name");
        AutoCompleteTextView folder = field(new AutoCompleteTextView(ui), "Folder (optional)");
        folder.setThreshold(1);
        for (EditText field : new EditText[]{name, folder}) {
            field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(SavedPlaces.NAME_LIMIT)});
            TextView label = SettingsUi.caption(ui, field == name ? "Name" : "Folder (optional)");
            label.setPadding(0, dp(12), 0, 0);
            body.addView(label);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(4);
            body.addView(field, params);
        }
        name.setText(initial);
        name.setSelection(name.length());
        if (old != null) folder.setText(old.folder, false);
        if (library != null && library.catalog != null) {
            java.util.Set<String> groups = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (FavoriteCatalog.Row row : library.catalog.rows)
                if (!row.place.folder.isEmpty()) groups.add(row.place.folder);
            if (!groups.isEmpty()) {
                folder.setAdapter(new ArrayAdapter<>(ui, android.R.layout.simple_dropdown_item_1line, new ArrayList<>(groups)));
                folder.setOnClickListener(v -> folder.showDropDown());
            }
        }
        ScrollView scroll = new ScrollView(ui);
        scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle(old == null ? "Add to Favorites" : "Edit favorite")
            .setView(scroll).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
        editorDialog=dialog;editName=name;editFolder=folder;editId=old==null?null:old.id;
        editLat=lat;editLon=lon;
        show(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String title = name.getText().toString(), group = folder.getText().toString();
            busy(dialog,true);
            name.setEnabled(false); folder.setEnabled(false);
            work(dialog, () -> {
                SavedPlaces store = new SavedPlaces(activity);
                if (old == null) store.add(new SavedPlaces.Entry(title,lat,lon,group));
                else store.edit(old,title,group);
                return title.trim();
            }, saved -> {
                dialog.dismiss();
                if (library != null) library.load();
                toast("Saved " + saved);
            }, error -> {
                busy(dialog,false);
                name.setEnabled(true); folder.setEnabled(true);
                name.setError(error);
            });
        });
    }

    private void delete(SavedPlaces.Entry place) {
        AlertDialog dialog = Theme.builder(ui).setTitle("Delete favorite?")
            .setMessage("Remove " + place.name + " from Favorites? You can undo this while the list is open.")
            .setNegativeButton("Cancel",null).setPositiveButton("Delete",null).create();
        show(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            busy(dialog,true);
            work(dialog, () -> new SavedPlaces(activity).delete(place), index -> {
                dialog.dismiss();
                if (library != null) library.deleted(place,index);
            }, error -> { busy(dialog,false); toast(error); });
        });
    }

    private void pick() {
        GpxDocuments.open(activity, new GpxDocuments.Callback() {
            public void onPicked(Uri uri) { resume(uri); }
            public void onCancelled() { resume(null); }
            private void resume(Uri uri) {
                if (activity.isDestroyed() || activity.isFinishing()) return;
                FavoritesDialog target = closed || !alive() ? new FavoritesDialog(activity,teleport,walk,null) : FavoritesDialog.this;
                target.open(null);
                if (uri != null) target.review(uri);
            }
        });
    }

    private static final class Review {
        final SavedPlaces.Plan plan;
        final int invalid;
        final List<String> labels = new ArrayList<>(), keys = new ArrayList<>();
        Review(SavedPlaces.Snapshot saved, FavoritesImport.Result parsed) {
            List<SavedPlaces.Entry> entries = new ArrayList<>();
            int skipped = parsed.skipped;
            for (FavoritesImport.Row row : parsed.rows) {
                try { entries.add(new SavedPlaces.Entry(row.name,row.latitude,row.longitude,row.folder)); }
                catch (IllegalArgumentException e) { skipped++; }
            }
            plan = SavedPlaces.plan(saved,entries);
            invalid = skipped;
            for (SavedPlaces.Entry entry : plan.candidates) {
                String label = entry.name + (entry.folder.isEmpty() ? "" : " · " + entry.folder)
                    + "\n" + CoordinateClipboard.text(entry.latitude,entry.longitude);
                labels.add(label);
                keys.add(FavoriteCatalog.fold(label));
            }
        }
    }

    private void review(Uri uri) {
        AlertDialog loading = Theme.builder(ui).setMessage("Checking places…").setNegativeButton("Cancel",null).create();
        show(loading);
        work(loading, () -> {
            FavoritesImport.Result parsed = FavoritesImport.parse(readText(uri));
            return new Review(new SavedPlaces(activity).read(),parsed);
        }, result -> { loading.dismiss(); preview(result); },
            error -> { loading.dismiss(); toast(error); });
    }

    private final class Choices extends BaseAdapter {
        final Review review;
        final List<Integer> visible = new ArrayList<>();
        final java.util.Set<SavedPlaces.Entry> checked = new java.util.LinkedHashSet<>();
        final Button add;
        boolean saving;

        Choices(Review review, Button add) {
            this.review = review;
            this.add = add;
            if (review.plan.full == 0) checked.addAll(review.plan.candidates);
            filter("");
            update();
        }

        void filter(String query) {
            visible.clear();
            String[] terms = FavoriteCatalog.fold(query).trim().split("[,\\s]+");
            outer: for (int i = 0; i < review.keys.size(); i++) {
                for (String term : terms) if (!review.keys.get(i).contains(term)) continue outer;
                visible.add(i);
            }
            notifyDataSetChanged();
        }

        void update() {
            add.setEnabled(!saving && !checked.isEmpty());
            add.setText("Add " + checked.size());
        }

        @Override public int getCount() { return visible.size(); }
        @Override public SavedPlaces.Entry getItem(int position) { return review.plan.candidates.get(visible.get(position)); }
        @Override public long getItemId(int position) { return visible.get(position); }
        @Override public View getView(int position, View convert, ViewGroup parent) {
            CheckBox choice = (CheckBox)convert;
            if (choice == null) {
                choice = new CheckBox(ui);
                choice.setMinHeight(dp(56));
                SettingsUi.styleTree(ui,choice);
            }
            SavedPlaces.Entry entry = getItem(position);
            choice.setText(review.labels.get(visible.get(position)));
            choice.setEnabled(!saving);
            choice.setChecked(checked.contains(entry));
            choice.setOnClickListener(v -> {
                CheckBox box = (CheckBox)v;
                if (saving) { box.setChecked(checked.contains(entry)); return; }
                if (!box.isChecked()) checked.remove(entry);
                else if (checked.size() < review.plan.available) checked.add(entry);
                else {
                    box.setChecked(false);
                    toast("No more space. Uncheck another place first.");
                }
                update();
            });
            return choice;
        }
    }

    private void preview(Review review) {
        SavedPlaces.Plan plan = review.plan;
        int size = plan.candidates.size();
        boolean canAdd = size > 0 && plan.available > 0;
        LinearLayout body = column();
        body.setFocusableInTouchMode(true);
        String summary = size == 0 ? "No new places to add." : plan.available == 0 ? "Favorites is full." :
            plan.full > 0 ? "Choose up to " + plan.available + " of " + size + " places." : "Select the places to save.";
        if (plan.duplicates > 0) summary += "\n" + plan.duplicates + (plan.duplicates == 1 ? " duplicate name" : " duplicate names");
        if (review.invalid > 0) summary += "\n" + review.invalid + " unreadable";
        TextView info = SettingsUi.caption(ui,summary);
        info.setPadding(0,0,0,dp(8));
        body.addView(info);
        AlertDialog.Builder builder = Theme.builder(ui).setTitle("Review favorites").setView(body)
            .setNegativeButton(canAdd ? "Cancel" : "Close",null);
        if (canAdd) builder.setPositiveButton("Add",null);
        AlertDialog dialog = builder.create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        show(dialog);
        if (!canAdd) return;
        Button add = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Choices choices = new Choices(review,add);
        ListView list = new ListView(ui);
        if (size > 8) {
            EditText query = field("Find a place in this file");
            body.addView(query);
            dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            TextView empty = SettingsUi.caption(ui,"No matching places");
            body.addView(empty);
            list.setEmptyView(empty);
            query.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
                public void onTextChanged(CharSequence s,int start,int before,int count) {}
                public void afterTextChanged(Editable value) { choices.filter(value.toString()); list.setSelection(0); }
            });
        }
        list.setAdapter(choices);
        body.addView(list,new LinearLayout.LayoutParams(-1,-2));
        add.setOnClickListener(v -> {
            List<SavedPlaces.Entry> selected = new ArrayList<>(choices.checked);
            busy(dialog,true);
            choices.saving = true;
            choices.notifyDataSetChanged();
            work(dialog, () -> {
                new SavedPlaces(activity).importReviewed(selected);
                return selected.size();
            }, count -> {
                dialog.dismiss();
                if (library != null) library.load();
                toast("Added " + count + (count == 1 ? " favorite" : " favorites"));
            }, error -> {
                busy(dialog,false);
                choices.saving = false;
                choices.notifyDataSetChanged();
                toast(error);
            });
        });
    }

    private String readText(Uri uri) throws java.io.IOException {
        final int limit = 1024 * 1024;
        try (java.io.InputStream in = activity.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new java.io.IOException("Could not open that file.");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) {
                if (out.size() + n > limit) throw new java.io.IOException("That file is too large (1 MB at most).");
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
