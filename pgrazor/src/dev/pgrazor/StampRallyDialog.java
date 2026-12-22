package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.database.Cursor;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** "PokéStop Tour" dialog in Automation: imported GPX tours, their progress, and Start/Stop. */
public final class StampRallyDialog {
    private StampRallyDialog() {}
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void show(Activity activity) {
        if (!alive(activity)) return;
        final StampRallyStore store = StampRallyStore.get(activity);
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);

        TextView status = new TextView(ui); body.addView(status);
        Button travel = button(body, "");
        CheckBox visitOnly = new CheckBox(ui); visitOnly.setText("Visit only"); body.addView(visitOnly);
        CheckBox stampStops = new CheckBox(ui); stampStops.setText("Stamp PokéStops"); body.addView(stampStops);
        CheckBox catchRewards = new CheckBox(ui); catchRewards.setText("Catch reward Pokémon"); body.addView(catchRewards);
        CheckBox spinStops = new CheckBox(ui); spinStops.setText("Spin PokéStops (waits for cooldown)"); body.addView(spinStops);
        final boolean[] refreshing = {false};
        // The rallies sit under a header that folds them away; open or closed is remembered.
        TextView header = new TextView(ui); header.setTextSize(16); header.setTypeface(Theme.medium()); header.setTag(TaskForm.OWN); header.setPadding(0, pad / 2, 0, pad / 2);
        header.setClickable(true); body.addView(header);
        LinearLayout list = new LinearLayout(ui); list.setOrientation(LinearLayout.VERTICAL); list.setTag(TaskForm.OWN); body.addView(list);
        TextView empty = new TextView(ui); empty.setText("No tours yet."); empty.setGravity(Gravity.CENTER);
        Button importButton = button(body, "Import GPX");
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);

        final String[] shown = {null};
        final Times times = new Times(store);
        final Runnable[] update = {null};
        update[0] = () -> {
            boolean running = StampRally.running();
            status.setText(running ? StampRally.status() : StampRally.checkResult());
            travel.setText("Travel: " + (store.walk() ? "Walk" : "Teleport"));
            SettingsUi.enabled(travel, !running);
            refreshing[0] = true;
            visitOnly.setChecked(store.visitOnly());
            stampStops.setChecked(store.stampStops());
            catchRewards.setChecked(store.catchRewards());
            spinStops.setChecked(store.spinStops());
            refreshing[0] = false;
            boolean visit = store.visitOnly();  // only goes to each point; the other options don't apply
            SettingsUi.enabled(visitOnly, !running);
            SettingsUi.enabled(stampStops, !running && !visit);
            SettingsUi.enabled(catchRewards, !running && !visit && store.stampStops());  // rewards come from stamps
            SettingsUi.enabled(spinStops, !running && !visit);
            SettingsUi.enabled(importButton, !running);
            stop.setEnabled(running);
            List<StampRallyData> rallies = store.list();
            boolean open = store.listOpen();
            header.setText((open ? "▾  " : "▸  ") + "Tours (" + rallies.size() + ")");
            list.setVisibility(open ? View.VISIBLE : View.GONE);
            String runningId = StampRally.runningId();
            StringBuilder signature = new StringBuilder(String.valueOf(runningId));
            for (StampRallyData r : rallies) signature.append('|').append(r.id).append(r.name()).append(r.summary()).append(times.of(r));
            if (signature.toString().equals(shown[0])) return;
            shown[0] = signature.toString();
            list.removeAllViews();
            if (rallies.isEmpty()) list.addView(empty);
            for (StampRallyData r : rallies) {
                Button row = button(list, r.name() + "\n" + (r.id.equals(runningId) ? "Running · " : "") + r.summary() + times.of(r));
                row.setOnClickListener(v -> options(activity, store, r, update[0]));
            }
            Theme.style(list);
        };

        header.setOnClickListener(v -> {
            try { store.setListOpen(!store.listOpen()); } catch (IOException e) { toast(activity, e.getMessage()); }
            update[0].run();
        });
        travel.setOnClickListener(v -> choose(activity, "Travel", new String[]{"Teleport", "Walk"}, i -> {
            try { store.setWalk(i == 1); } catch (IOException e) { toast(activity, e.getMessage()); }
            update[0].run();
        }));
        visitOnly.setOnCheckedChangeListener((v, on) -> { if (refreshing[0]) return;
            try { store.setVisitOnly(on); } catch (IOException e) { toast(activity, e.getMessage()); } update[0].run(); });
        stampStops.setOnCheckedChangeListener((v, on) -> { if (refreshing[0]) return;
            try { store.setStampStops(on); } catch (IOException e) { toast(activity, e.getMessage()); } update[0].run(); });
        catchRewards.setOnCheckedChangeListener((v, on) -> { if (refreshing[0]) return;
            try { store.setCatchRewards(on); } catch (IOException e) { toast(activity, e.getMessage()); } update[0].run(); });
        spinStops.setOnCheckedChangeListener((v, on) -> { if (refreshing[0]) return;
            try { store.setSpinStops(on); } catch (IOException e) { toast(activity, e.getMessage()); } update[0].run(); });
        // The file picker pauses the game, which closes this dialog; it opens again once the picker returns
        // (once for a multi-file pick, which reports each file separately).
        final AlertDialog[] self = {null};
        importButton.setOnClickListener(v -> {
            final boolean[] reopened = {false};
            final Runnable back = () -> {
                if (reopened[0]) return;
                reopened[0] = true;
                MAIN.post(() -> { if (alive(activity) && (self[0] == null || !self[0].isShowing())) show(activity); });
            };
            GpxDocuments.openMultiple(activity, new GpxDocuments.Callback() {
                public void onPicked(Uri uri) { importGpx(activity, store, uri, update[0]); back.run(); }
                public void onCancelled() { back.run(); }
            });
        });
        stop.setOnClickListener(v -> { StampRally.stop(); update[0].run(); });

        update[0].run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("PokéStop Tour").setView(scroll)
            .setPositiveButton("Close", null).create();
        self[0] = dialog;
        Runnable refresh = new Runnable() {
            public void run() { if (dialog.isShowing()) { update[0].run(); MAIN.postDelayed(this, 1000); } }
        };
        DialogLifecycle.bind(activity, dialog, () -> MAIN.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            Theme.style(body); TaskForm.dress(body, "PokéStop Tour", status, stop); Theme.chrome(dialog);
            Theme.card(dialog);
            MAIN.post(refresh);
        });
        dialog.show();
    }

    /** " · about 12 min" for the tours in the list. Each is planned once in the background, until it changes. */
    private static final class Times {
        private final StampRallyStore store;
        private final java.util.Map<String, String> keys = new java.util.HashMap<>();
        private final java.util.concurrent.ConcurrentHashMap<String, String> labels = new java.util.concurrent.ConcurrentHashMap<>();
        Times(StampRallyStore store) { this.store = store; }
        String of(StampRallyData r) {
            if (r.id.equals(StampRally.runningId())) return "";  // the status shows the live time
            boolean known = Control.locationKnown(), visit = store.visitOnly(), walk = store.walk(), spin = !visit && store.spinStops();
            // Two decimals are about 1 km: idle steps need no new plan.
            double lat = known ? Math.round(Control.currentLatitude() * 100) / 100.0 : Double.NaN, lon = known ? Math.round(Control.currentLongitude() * 100) / 100.0 : Double.NaN;
            double mps = walk ? Control.engine.speedKmh / 3.6 : -1;
            long stop = TourEta.stopMs(walk, visit, store.stampStops(), spin);
            String states = r.statesText(), key = states + visit + walk + spin + stop + mps + lat + lon;
            if (!key.equals(keys.get(r.id))) {
                keys.put(r.id, key);
                double[][] points = r.points();
                boolean retry = r.complete();  // only the missed stops are left
                double startLat = known ? Control.currentLatitude() : lat, startLon = known ? Control.currentLongitude() : lon;
                new Thread(() -> {
                    TourEta.Plan plan = TourEta.plan(startLat, startLon, points, states, visit);
                    long wait = known && spin && plan.order.length > 0 ? Cooldown.remainingAt(points[plan.order[0]][0], points[plan.order[0]][1]) : 0;
                    String label = TourEta.label(TourEta.remaining(plan, 0, mps, spin, stop, wait));
                    labels.put(r.id, label.isEmpty() ? "" : (retry ? " · retry " : " · ") + label);
                }, "pgrazor-tour-eta").start();
            }
            String label = labels.get(r.id);
            return label == null ? "" : label;
        }
    }

    private static void options(Activity activity, StampRallyStore store, StampRallyData rally, Runnable update) {
        if (rally.id.equals(StampRally.runningId())) {
            choose(activity, rally.name(), new String[]{"Stop", "Show stops"}, i -> {
                if (i == 1) { StampRallyStopsDialog.show(activity, store, rally, update); return; }
                StampRally.stop(); update.run();
            });
            return;
        }
        boolean retry = rally.complete() && rally.count(StampRallyData.MISSED) > 0;
        choose(activity, rally.name(), new String[]{retry ? "Retry missed" : "Start", "Show stops", "Check stamps\nMarks the stops that have their stamp in the game", "Rename", "Reset progress", "Delete"}, i -> {
            switch (i) {
                case 0:
                    try { StampRally.start(activity, rally.id, store.walk()); }
                    catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
                    break;
                case 1: StampRallyStopsDialog.show(activity, store, rally, update); return;
                case 2:
                    try { StampRally.checkStamps(activity, rally.id); }
                    catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
                    break;
                case 3: rename(activity, store, rally, update); return;
                case 4: confirm(activity, "Reset progress?", rally.name(), "Reset", () -> {
                    try { store.reset(rally.id); } catch (IOException e) { toast(activity, e.getMessage()); }
                    update.run();
                }); return;
                case 5: confirm(activity, "Delete tour?", rally.name(), "Delete", () -> {
                    try { store.delete(rally.id); } catch (IOException e) { toast(activity, e.getMessage()); }
                    update.run();
                }); return;
            }
            update.run();
        });
    }

    private static void rename(Activity activity, StampRallyStore store, StampRallyData rally, Runnable update) {
        Context ui = Theme.wrap(activity);
        EditText edit = new EditText(ui); edit.setSingleLine(true); edit.setText(rally.name());
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(StampRallyData.NAME_LIMIT)});
        edit.setSelection(edit.getText().length());
        AlertDialog d = new AlertDialog.Builder(ui).setTitle("Rename").setView(edit)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> { Theme.style(edit); Theme.chrome(d);
            Theme.card(d);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                try { store.rename(rally.id, edit.getText().toString()); d.dismiss(); update.run(); }
                catch (IllegalArgumentException | IOException e) { edit.setError(e.getMessage()); }
            });
        });
        d.show();
    }

    private static void importGpx(Activity activity, StampRallyStore store, Uri uri, Runnable update) {
        if (!alive(activity)) return;
        new Thread(() -> {
            String result;
            try {
                String name = displayName(activity, uri);
                List<GpxRoute> routes;
                InputStream in = activity.getContentResolver().openInputStream(uri);
                if (in == null) throw new IOException("Could not open the selected file.");
                try { routes = GpxCodec.read(in, name); } finally { in.close(); }
                // Every point of every track, route and waypoint list, without exact repeats.
                Set<String> seen = new LinkedHashSet<>();
                List<double[]> points = new ArrayList<>();
                for (GpxRoute route : routes)
                    for (double[] p : route.points())
                        if (seen.add(p[0] + "," + p[1]) && points.size() < GpxCodec.MAX_POINTS) points.add(p);
                if (points.isEmpty()) throw new IOException("No locations were found in that GPX file.");
                StampRallyData added = store.add(name, points.toArray(new double[0][]));
                result = "Imported " + added.name() + " (" + added.size() + " locations)";
            } catch (IOException | RuntimeException e) {
                result = e.getMessage() == null ? "Could not read that GPX file." : e.getMessage();
            }
            final String message = result;
            MAIN.post(() -> { if (alive(activity)) { toast(activity, message); update.run(); } });
        }, "pgrazor-stamp-import").start();
    }

    private static String displayName(Activity activity, Uri uri) {
        String name = null;
        Cursor cursor = null;
        try {
            cursor = activity.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (RuntimeException ignored) {
        } finally { if (cursor != null) cursor.close(); }
        if (name == null) name = uri.getLastPathSegment();
        if (name == null) return "Tour";
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        name = name.replace('_', ' ').trim();
        if (name.length() > StampRallyData.NAME_LIMIT) name = name.substring(0, StampRallyData.NAME_LIMIT).trim();
        return name.isEmpty() ? "Tour" : name;
    }

    private interface Chosen { void pick(int index); }

    private static void choose(Activity a, String title, String[] labels, Chosen chosen) {
        Context ui = Theme.wrap(a);
        AlertDialog d = new AlertDialog.Builder(ui).setTitle(title).setNegativeButton("Cancel", null).create();
        ChoiceList.attach(d, labels, chosen::pick);
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d);
            Theme.card(d);
        });
        d.show();
    }

    private static void confirm(Activity a, String title, String detail, String action, Runnable yes) {
        Context ui = Theme.wrap(a);
        AlertDialog d = new AlertDialog.Builder(ui).setTitle(title).setMessage(detail)
            .setPositiveButton(action, (x, w) -> yes.run()).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d);
            Theme.card(d);
        });
        d.show();
    }

    private static Button button(LinearLayout parent, String text) {
        Button b = new SettingsUi.RowButton(parent.getContext(), text); parent.addView(b); return b;
    }

    private static boolean alive(Activity a) { return a != null && !a.isFinishing() && !a.isDestroyed(); }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not update PokéStop Tour." : message, Toast.LENGTH_SHORT).show();
    }
}
