package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.Toast;
import java.util.function.Consumer;
import dev.pgrazor.QuickLocationDialogs.TeleportTarget;

/** Shared Favorites browser. The map and quick menu supply their own destination callbacks. */
final class FavoritesDialog {
    static final class State {
        final int scrollY;
        final String placeId;
        final SearchDraft name;

        State(int scrollY, String placeId, SearchDraft name) {
            this.scrollY = scrollY;
            this.placeId = placeId;
            this.name = name;
        }
    }

    private final Activity activity;
    private final AlertDialog parent;
    private final TeleportTarget teleport, walk;
    private final Consumer<SavedPlaces.Entry> onMap;
    private final double latitude, longitude;
    private AlertDialog list, actions, editor;
    private ScrollView scroll;
    private EditText name;
    private String placeId;
    private State loading;
    private boolean closed;

    FavoritesDialog(Activity activity, AlertDialog parent, TeleportTarget teleport, TeleportTarget walk,
                    Consumer<SavedPlaces.Entry> onMap, double latitude, double longitude) {
        this.activity = activity;
        this.parent = parent;
        this.teleport = teleport;
        this.walk = walk;
        this.onMap = onMap;
        this.latitude = latitude;
        this.longitude = longitude;
    }

    private static boolean showing(AlertDialog d) { return d != null && d.isShowing(); }

    State save() {
        if (closed) return null;
        if (loading != null) return loading;
        int y = scroll == null ? 0 : scroll.getScrollY();
        if (showing(editor)) {
            // An explicit write can finish while paused. Never offer it for submission twice.
            if (!editor.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled()) return new State(y, null, null);
            return new State(y, placeId, new SearchDraft(name));
        }
        if (showing(actions)) return new State(y, placeId, null);
        return showing(list) ? new State(y, null, null) : null;
    }

    void open(State previous) {
        // Android dispatches a Cancel button's listener before dismissing its window.
        if (closed || loading != null || showing(list)) return;
        loading = previous == null ? new State(0, null, null) : previous;
        new Thread(() -> {
            SavedPlaces.Snapshot snapshot;
            try { snapshot = new SavedPlaces(activity).read(); }
            catch (RuntimeException failed) { snapshot = null; }
            SavedPlaces.Snapshot result = snapshot;
            activity.runOnUiThread(() -> {
                if (closed || activity.isFinishing() || activity.isDestroyed() ||
                        (parent != null && !parent.isShowing())) return;
                loading = null;
                if (result == null) {
                    Toast.makeText(activity, "Favorites could not be opened.", Toast.LENGTH_LONG).show();
                    return;
                }
                show(result, previous);
            });
        }, "pgrazor-favorites-read").start();
    }

    private void show(SavedPlaces.Snapshot snapshot, State previous) {
        // Re-read by stable ID. Import, Rename and Delete can change the order of the list.
        if (previous != null && previous.placeId != null) {
            for (SavedPlaces.Entry entry : snapshot.entries) {
                if (!entry.id.equals(previous.placeId)) continue;
                if (previous.name == null) showActions(entry);
                else rename(entry, previous.name);
                return;
            }
        }
        placeId = null;
        String title = onMap == null ? "Favorites" : "Favorites (" + snapshot.entries.size() + "/" + SavedPlaces.LIMIT + ")";
        AlertDialog.Builder builder = Theme.builder(Theme.wrap(activity)).setTitle(title)
                .setNegativeButton("Close", null)
                .setNeutralButton("Import", (d,w) -> importFile());
        if (onMap != null) builder.setPositiveButton("Add selected", null);
        if (snapshot.entries.isEmpty()) builder.setMessage(snapshot.damaged ? "Favorites could not be read."
                : onMap != null ? "No favorites yet. Add the selected map destination to find it again later."
                : "No favorites yet. Add places from the World map or the Teleport dialog, or Import a file.");
        list = builder.create();
        scroll = snapshot.entries.isEmpty() ? null : ChoiceList.attachScrollable(list,
                QuickLocationDialogs.favoriteLabels(activity, snapshot), i -> showActions(snapshot.entries.get(i)));
        if (onMap != null) list.setOnShowListener(d -> list.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> add(null)));
        QuickLocationDialogs.show(activity, list);
        if (previous != null) {
            if (scroll != null) {
                ScrollView rows = scroll;
                rows.post(() -> rows.scrollTo(0, previous.scrollY));
            }
            if (previous.placeId == null && previous.name != null && onMap != null) add(previous.name);
            Control.event("favorites-restored", onMap == null ? "quick menu" : "world map");
        }
        if (snapshot.damaged && !snapshot.entries.isEmpty())
            Toast.makeText(activity, "Some favorites could not be read. Valid entries are shown.", Toast.LENGTH_LONG).show();
    }

    private void importFile() {
        String profile = AccountProfiles.currentId();
        QuickLocationDialogs.importFavorites(activity, () -> activity.getWindow().getDecorView().post(() -> {
            // The file picker normally replaces the Pad. Use the current map and its fresh callbacks.
            if (!profile.equals(AccountProfiles.currentId())) return;
            if (!closed && (parent == null || parent.isShowing())) open(null);
            else {
                Pad pad = Control.panelFor(activity);
                if (pad != null) pad.reopenFavorites(onMap != null);
            }
        }));
    }

    private void showActions(SavedPlaces.Entry entry) {
        placeId = entry.id;
        actions = QuickLocationDialogs.favoriteActions(activity, entry, teleport, walk, onMap,
                () -> open(null), () -> rename(entry, null));
    }

    void addSelected(String label) {
        QuickLocationDialogs.saveFavorite(activity, latitude, longitude, null, (dialog, input) -> {
            if (label != null) {
                input.setText(label);
                input.selectAll();
            }
            track(dialog, input, null);
        });
    }

    private void add(SearchDraft draft) {
        QuickLocationDialogs.saveFavorite(activity, latitude, longitude, () -> {
            list.dismiss();
            open(null);
        }, (dialog, input) -> track(dialog, input, draft));
    }

    private void rename(SavedPlaces.Entry entry, SearchDraft draft) {
        placeId = entry.id;
        QuickLocationDialogs.renamePlace(activity, entry, () -> open(null),
                (dialog, input) -> track(dialog, input, draft));
    }

    private void track(AlertDialog dialog, EditText input, SearchDraft draft) {
        editor = dialog;
        name = input;
        if (draft != null) draft.restore(input);
    }

    void close() {
        closed = true;
        if (showing(editor)) editor.dismiss();
        if (showing(actions)) actions.dismiss();
        if (showing(list)) list.dismiss();
    }
}
