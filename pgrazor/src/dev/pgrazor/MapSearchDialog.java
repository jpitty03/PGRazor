package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;
import java.util.List;
import dev.pgrazor.PlaceSearchClient.Place;
import android.view.inputmethod.InputMethodManager;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public final class MapSearchDialog {
    private MapSearchDialog() {}

    /** Reports a chosen result's coordinates; the caller decides how to use them. */
    public interface Selection {
        void select(double latitude, double longitude);
        default void select(double latitude, double longitude, String name) { select(latitude, longitude); }
    }

    private static final int INPUT_LIMIT = 2048;

    public static AlertDialog show(Activity activity, double biasLat, double biasLon, Selection callback) {
        return show(activity, biasLat, biasLon, callback, PlaceSearchClient::new);
    }

    static AlertDialog show(Activity activity, double biasLat, double biasLon, Selection callback,
                            java.util.function.Supplier<PlaceSearchClient> clients) {
        return open(activity,biasLat,biasLon,callback,null,clients).dialog;
    }

    static Controller open(Activity activity,double biasLat,double biasLon,Consumer<Place> callback,SearchDraft draft){
        return open(activity,biasLat,biasLon,new Selection(){
            public void select(double lat,double lon){select(lat,lon,"");}
            public void select(double lat,double lon,String name){callback.accept(new Place(name,"",lat,lon));}
        },draft);
    }

    static Controller open(Activity activity, double biasLat, double biasLon, Selection callback, SearchDraft draft) {
        return open(activity,biasLat,biasLon,callback,draft,PlaceSearchClient::new);
    }

    private static Controller open(Activity activity, double biasLat, double biasLon, Selection callback, SearchDraft draft,
                                   java.util.function.Supplier<PlaceSearchClient> clients) {
        if (callback == null) throw new IllegalArgumentException("callback required");
        // The bias only ranks results, so an out-of-range value falls back to the prime meridian
        // rather than refusing to open the search dialog.
        double lat = (Double.isFinite(biasLat) && Math.abs(biasLat) <= 90) ? biasLat : 0;
        double lon = (Double.isFinite(biasLon) && Math.abs(biasLon) <= 180) ? biasLon : 0;

        Context ui = Theme.wrap(activity);
        LinearLayout layout = new LinearLayout(ui);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 12);
        layout.setPadding(pad, pad, pad, pad);

        layout.addView(label(ui, "Distances are from the map center.", 13));

        EditText input = new EditText(ui);
        input.setHint("Search map and Favorites");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setFilters(new InputFilter[] { new InputFilter.LengthFilter(INPUT_LIMIT) });
        if(draft!=null)draft.restore(input);

        Button searchButton = button(ui, "Search");
        LinearLayout inputRow = new LinearLayout(ui);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        inputRow.addView(searchButton, new LinearLayout.LayoutParams(dp(activity, 96), dp(activity, 48)));
        layout.addView(inputRow);

        TextView status = label(ui, "", 12);
        status.setPadding(0, dp(activity, 6), 0, dp(activity, 6));
        layout.addView(status);

        ScrollView scroller = new ScrollView(ui);
        LinearLayout resultList = new LinearLayout(ui);
        resultList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout saved = new LinearLayout(ui);
        saved.setOrientation(LinearLayout.VERTICAL);
        LinearLayout results = new LinearLayout(ui);
        results.setOrientation(LinearLayout.VERTICAL);
        results.addView(resultList);
        results.addView(saved);
        scroller.addView(results);
        layout.addView(scroller, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView attribution = label(ui, "Search: Photon / OpenStreetMap contributors", 11);
        attribution.setPadding(0, dp(activity, 6), 0, 0);
        layout.addView(attribution);


        Controller controller = new Controller(activity, lat, lon, input, searchButton, status, scroller, saved, resultList, callback, clients);

        searchButton.setOnClickListener(v -> controller.runSearch());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { controller.runSearch(); return true; }
            return false;
        });

        AlertDialog dialog = Theme.builder(ui).setTitle("Find a place").setView(layout)
            .setNegativeButton("Close", null).create();
        controller.dialog = dialog;
        DialogLifecycle.bind(activity, dialog, controller::close);
        dialog.setOnShowListener(d -> {
            Theme.fullScreenOverMap(dialog); Theme.style(layout); Theme.chrome(dialog);
            controller.start();
            input.requestFocus();
        });
        dialog.show();
        return controller;
    }

    /** Owns the per-dialog client, executor and result rendering; nothing here touches teleport/walk/control. */
    static final class Controller {
        final Activity activity;
        final Context ui;
        final double biasLat, biasLon;
        final EditText input;
        final Button searchButton;
        final TextView status;
        final LinearLayout resultList;
        final Selection callback;
        final Handler main = new Handler(Looper.getMainLooper());
        final LinearLayout saved;
        final java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        final java.util.concurrent.ExecutorService cleanup = java.util.concurrent.Executors.newSingleThreadExecutor();
        final java.util.function.Supplier<PlaceSearchClient> clients;
        FavoriteCatalog catalog;
        PlaceSearchClient client;
        AlertDialog dialog;
        volatile int generation;
        final ScrollView scroller;
        double[] coordinates;
        boolean closed;

        Controller(Activity activity, double biasLat, double biasLon, EditText input, Button searchButton,
                   TextView status, ScrollView scroller, LinearLayout saved, LinearLayout resultList, Selection callback,
                   java.util.function.Supplier<PlaceSearchClient> clients) {
            this.activity = activity; this.ui = input.getContext();
            this.biasLat = biasLat; this.biasLon = biasLon;
            this.input = input; this.searchButton = searchButton; this.status = status;
            this.scroller = scroller;
            this.saved = saved; this.resultList = resultList; this.callback = callback;
            this.clients = clients;
        }

        void start() {
            if (closed) return;
            input.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                public void onTextChanged(CharSequence s, int start, int before, int count) {}
                public void afterTextChanged(android.text.Editable value) { changed(); }
            });
            changed();
            executor.execute(() -> {
                try {
                    FavoriteCatalog data = new FavoriteCatalog(new SavedPlaces(activity).read(), biasLat, biasLon,
                        System.currentTimeMillis(), android.text.format.DateFormat.is24HourFormat(ui));
                    main.post(() -> {
                        if (closed) return;
                        catalog = data;
                        showFavorites();
                    });
                } catch (RuntimeException unavailable) {
                    main.post(() -> { if (!closed) saved.addView(SettingsUi.caption(ui, "Favorites unavailable")); });
                }
            });
        }

        private String query() { return input.getText().toString().trim(); }

        private void changed() {
            if (closed) return;
            cancel();
            resultList.removeAllViews();
            String query = query();
            coordinates = null;
            searchButton.setText("Search");
            searchButton.setEnabled(!query.isEmpty());
            status.setText(query.isEmpty() ? "Search by name, coordinates or a map link." : "Tap Search for online results.");
            try {
                double[] point = MapQuery.point(query);
                if (point != null) {
                    coordinates = point;
                    searchButton.setText("Show pin");
                    status.setText("Coordinates · available offline");
                    String coords = CoordinateClipboard.text(point[0],point[1]);
                    resultList.addView(resultRow(new Place(coords, "Show pin on map", point[0],point[1])));
                }
            } catch (IllegalArgumentException error) {
                status.setText(error.getMessage());
                searchButton.setEnabled(false);
            }
            showFavorites();
            scroller.scrollTo(0,0);
        }

        private void showFavorites() {
            if (catalog == null) return;
            saved.removeAllViews();
            List<FavoriteCatalog.Row> matches = catalog.find(query(), true);
            if (matches.isEmpty()) return;
            saved.addView(SettingsUi.sectionLabel(ui, "Favorites near map center"));
            for (int i = 0; i < Math.min(5, matches.size()); i++) {
                FavoriteCatalog.Row row = matches.get(i);
                SavedPlaces.Entry e = row.place;
                saved.addView(resultRow(new Place(e.name, e.folder.isEmpty() ? row.coordinates : e.folder,
                    e.latitude, e.longitude)));
            }
        }

        void runSearch() {
            if (closed || !searchButton.isEnabled()) return;
            String query = query();
            InputMethodManager keyboard = (InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(input.getWindowToken(),0);
            if (coordinates != null) {
                callback.select(coordinates[0], coordinates[1]);
                dialog.dismiss();
                return;
            }
            if (query.length() < 2 || query.length() > PlaceSearchClient.QUERY_LIMIT) {
                status.setText("Use 2 to " + PlaceSearchClient.QUERY_LIMIT + " characters for online search.");
                return;
            }
            final int gen = ++generation;
            resultList.removeAllViews();
            status.setText("Searching online…");
            searchButton.setEnabled(false);
            final PlaceSearchClient lookup = clients.get();
            client = lookup;
            executor.execute(() -> {
                try {
                    if (gen != generation) return;
                    List<Place> found = lookup.search(query, biasLat, biasLon);
                    main.post(() -> deliver(gen, found, null));
                } catch (PlaceSearchClient.Busy busy) {
                    main.post(() -> deliver(gen, null, busy.getMessage()));
                } catch (IOException | RuntimeException e) {
                    main.post(() -> deliver(gen, null, "Online search unavailable. Check your connection and retry."));
                } finally { lookup.close(); }
            });
        }

        private void deliver(int gen, List<Place> found, String error) {
            if (closed || gen != generation) return;
            client = null;
            searchButton.setEnabled(true);
            resultList.removeAllViews();
            if (error != null) { status.setText(error); return; }
            if (found.isEmpty()) {
                status.setText("No online matches. Try adding a city.");
                return;
            }
            status.setText(found.size() == 1 ? "1 online match" : found.size() + " online matches");
            resultList.addView(SettingsUi.sectionLabel(ui, "Online results"));
            for (Place place : found) resultList.addView(resultRow(place));
        }

        private View resultRow(Place place) {
            LinearLayout row = new LinearLayout(ui);
            row.setOrientation(LinearLayout.VERTICAL);
            int v = dp(activity, 10), h = dp(activity, 12);
            row.setPadding(h, v, h, v);
            row.setBackground(SettingsUi.rowBackground(ui));
            row.setMinimumHeight(dp(activity, 52));
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
            params.setMargins(0,dp(activity,5),0,dp(activity,3));
            row.setLayoutParams(params);
            row.setClickable(true); row.setFocusable(true);
            TextView title = SettingsUi.text(ui,place.name,15,Theme.ink());
            title.setTypeface(Theme.medium());
            row.addView(title);
            double km = CooldownState.distance(biasLat,biasLon,place.latitude,place.longitude);
            String distance = km < 1 ? Math.round(km * 1000) + " m" :
                String.format(java.util.Locale.US,"%,.1f km",km);
            row.addView(SettingsUi.caption(ui,distance + (place.detail.isEmpty() ? "" : " · " + place.detail)));
            row.setContentDescription("Show " + place.name + " on map, " + place.detail + ", " + distance + " from map center");
            row.setOnClickListener(w -> {
                if (closed || !dialog.isShowing() || !row.isAttachedToWindow()) return;
                callback.select(place.latitude,place.longitude,place.name);
                dialog.dismiss();
            });
            return row;
        }

        private void cancel() {
            generation++;
            PlaceSearchClient old = client;
            client = null;
            if (old != null) cleanup.execute(old::close);
        }

        void close() {
            if (closed) return;
            closed = true;
            cancel();
            main.removeCallbacksAndMessages(null);
            executor.shutdownNow();
            cleanup.shutdown();
        }
    }

    private static int dp(Context c, float value) { return Math.round(value * c.getResources().getDisplayMetrics().density); }
    private static TextView label(Context c, String text, int size) { TextView v = new TextView(c); v.setText(text); v.setTextSize(size); return v; }
    private static Button button(Context c, String text) { Button b = new Button(c); b.setText(text); b.setAllCaps(false); b.setTextSize(13); b.setPadding(0, 0, 0, 0); return b; }
}
