package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import android.os.Handler;
import android.os.Looper;

/**
 * Modal that starts an auto-walk, either over nearby map POIs the game has already loaded (Nearby
 * mode) or along a GPX route the user imported or saved (GPX mode).
 *
 * <p>Nearby mode only reads the shared POI snapshot (never scans or teleports): while open it renews
 * the snapshot through {@link Control#setAutoWalkPlanning(boolean)}, reports whether data is
 * loading/empty/stale, and builds a deterministic nearest-neighbour route of 1–{@link
 * AutoWalkPlanner#MAX_STOPS} stops with {@link AutoWalkPlanner}. GPX mode (reached via Import GPX /
 * Saved routes, both delegated to {@link GpxRouteDialog}) needs no POIs at all and walks the chosen
 * route in its exact saved order. Either way Start applies only an explicit user action and hands
 * the route to {@link Control#startAutoWalk}.</p>
 */
public final class AutoWalkDialog {
    private AutoWalkDialog() {}

    /** Safety ceiling; the selectable maximum follows the loaded nearby locations. */
    private static final int NEARBY_LIMIT = AutoWalkPlanner.MAX_STOPS;

    /**
     * Route imported or picked through {@link GpxRouteDialog}. The system file picker pauses the
     * host and dismisses this dialog, so the choice is stashed here and restored the next time the
     * dialog is shown. Cleared when a route is started or the user returns to Nearby mode.
     */
    private static volatile GpxRoute pendingGpx;

    /** Bound to one dialog lifetime; all timers and the snapshot request stop on dismiss/destroy. */
    public static AlertDialog show(Activity activity) {
        if(activity.isFinishing()||activity.isDestroyed())return null;
        Context ctx = Theme.wrap(activity);

        LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ctx, 16);
        layout.setPadding(pad, pad, pad, pad);

        TextView descr = new TextView(ctx);
        descr.setText("Visits the nearest PokéStops and Gyms first, or follows a GPX route in its saved order.");
        layout.addView(descr);
        TextView status = new TextView(ctx); status.setText("Waiting for nearby game locations…"); layout.addView(status);

        Button source = SettingsUi.button(ctx, "Route: Nearby stops"); layout.addView(source);
        Stepper stops = Stepper.add(layout, "Stops", 0, NEARBY_LIMIT).step(10).format(n -> n == 0 ? "All" : String.valueOf(n));
        stops.set(50);
        CheckBox loop = new CheckBox(ctx); loop.setText("Loop route"); layout.addView(loop);
        Button saveGpx = SettingsUi.button(ctx, "Save this route"); saveGpx.setVisibility(View.GONE); layout.addView(saveGpx);
        Button start = new Button(ctx); start.setText("Start"); start.setAllCaps(false); layout.addView(start);
        Button stop = new Button(ctx); stop.setText("Stop"); stop.setAllCaps(false); layout.addView(stop);
        android.widget.ScrollView scroll = new android.widget.ScrollView(ctx); scroll.addView(layout);

        AlertDialog dialog = new AlertDialog.Builder(ctx)
            .setTitle("Auto-walk")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .create();

        Controller controller = new Controller(activity, dialog, source, stops, loop, status, saveGpx, start, stop);
        DialogLifecycle.bind(activity,dialog,controller::close);
        dialog.setOnShowListener(d -> {
            Theme.style(layout); TaskForm.dress(layout, "Auto-walk", status, start, stop); Theme.chrome(dialog); Theme.card(dialog);
            controller.attach();
        });
        dialog.show();
        return dialog;
    }

    /** Owns the repeating poll, the Nearby/GPX mode switch, the Start/Stop wiring, and tears down once. */
    private static final class Controller {
        private final Activity activity;
        private final AlertDialog dialog;
        private final TextView source, status;
        private final Stepper stops;
        private final CheckBox loop;
        private final Button saveGpx, startBtn, stopBtn;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private GpxRoute selectedGpx;
        private int selectedCount;
        private boolean closed;

        Controller(Activity activity, AlertDialog dialog, TextView source, Stepper stops, CheckBox loop, TextView status,
                   Button saveGpx, Button startBtn, Button stopBtn) {
            this.activity = activity; this.dialog = dialog; this.source = source; this.stops = stops; this.loop = loop;
            this.status = status; this.saveGpx = saveGpx; this.startBtn = startBtn; this.stopBtn = stopBtn;
        }

        void attach() {
            startBtn.setOnClickListener(v -> start());
            stopBtn.setOnClickListener(v -> stop());
            source.setOnClickListener(v -> chooseRoute());
            stops.onChange(n -> updateStatus());
            saveGpx.setOnClickListener(v -> GpxRouteDialog.saveRoute(activity,()->selectedGpx));
            setSelected(pendingGpx); // restore a route picked while the picker (or a prior session) was open
            poll(); // begins the snapshot request and first UI update immediately
        }

        /** Where the route comes from: the stops around you, a saved route, or a GPX file. */
        private void chooseRoute() {
            AlertDialog choose = ChoiceList.attach(new AlertDialog.Builder(Theme.wrap(activity)).setTitle("Choose a route")
                .setNegativeButton("Cancel", null).create(), new String[]{
                    "Nearby stops\nPokéStops and Gyms around you, nearest first",
                    "Saved routes\nA route you saved before",
                    "Import GPX\nA route from a file"
                }, which -> {
                    if (which == 0) returnToNearby();
                    else if (which == 1) GpxRouteDialog.chooseSaved(activity, route -> { pendingGpx = route; onGpxChosen(route); });
                    else GpxRouteDialog.importGpx(activity, "Auto-walk", route -> { pendingGpx = route; onGpxChosen(route); });
                });
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> { Theme.chrome(choose); Theme.card(choose); });
            choose.show();
        }

        /** Delivered on the main thread from {@link GpxRouteDialog}; safe to ignore once closed. */
        private void onGpxChosen(GpxRoute route) {
            if(route==null)return;
            if(closed){GpxRouteDialog.whenResumed(activity,()->AutoWalkDialog.show(activity));return;}
            setSelected(route);
        }

        private void returnToNearby() {
            if (closed) return;
            pendingGpx = null;
            setSelected(null);
            poll();
        }

        private void setSelected(GpxRoute route) {
            selectedGpx = route;
            selectedCount = route == null ? 0 : route.points().length;
            applyMode();
        }

        /** Switch chrome between Nearby planning and the selected GPX route; selection needs no POIs. */
        private void applyMode() {
            boolean gpx = selectedGpx != null;
            SettingsUi.setLabel(source, "Route: " + (gpx ? selectedGpx.name : "Nearby stops"));
            saveGpx.setVisibility(gpx ? View.VISIBLE : View.GONE);
            stops.setVisibility(gpx ? View.GONE : View.VISIBLE);
            if (gpx) Control.setAutoWalkPlanning(false); // GPX mode needs no POI snapshot; poll() renews it again in Nearby mode
            updateStatus();
        }

        private void poll() {
            if (closed) return;
            if (activity.isFinishing() || activity.isDestroyed()) {
                if (dialog.isShowing()) dialog.dismiss(); else close();
                return;
            }
            if (selectedGpx == null) Control.setAutoWalkPlanning(true); // renew the nearby snapshot only in Nearby mode
            updateStatus();
            main.removeCallbacks(poll);
            main.postDelayed(poll, 1000);
        }

        /** One line for the card: the route that runs now, else what Start will do. */
        private void updateStatus() {
            MotionEngine.RouteProgress progress = Control.engine.routeProgress();
            boolean canStart = selectedGpx != null; String ready;
            if (selectedGpx != null) {
                ready = selectedCount == 1 ? "1 stop. Start walks to it." : selectedCount + " stops. Start walks them in order.";
            } else {
                String snapshot = Control.mapPoiSnapshot();
                double[][] points = snapshot.isEmpty() ? null : parse(snapshot);
                int unique = points == null ? 0 : AutoWalkPlanner.filter(points).length;
                if (snapshot.isEmpty()) ready = "Waiting for nearby game locations…";
                else if (points == null) ready = "Nearby locations are unavailable right now.";
                else if (unique == 0) ready = "No nearby locations loaded yet. Move around in the game to load some.";
                else {
                    int maximum = Math.min(unique, NEARBY_LIMIT), selected = stops.value() == 0 ? maximum : Math.min(stops.value(), maximum);
                    ready = selected + (selected == 1 ? " stop" : " stops") + " in the route, " + unique + " nearby"; canStart = true;
                }
            }
            String text = !progress.active ? ready : "Walking: " + progress.visited + " of " + progress.total + " stops done";
            if (Control.engine.speedKmh == 0) text += "\nSpeed is 0 km/h. Set a speed to move.";
            if (!text.contentEquals(status.getText())) status.setText(text);
            startBtn.setEnabled(canStart);
            stopBtn.setEnabled(progress.active);
        }

        private void start() {
            if (closed) return;
            if (!Control.canEnable()) { toast("Location adapter is not ready."); return; }
            if (selectedGpx != null) { startGpx(); return; }
            String snapshot = Control.mapPoiSnapshot();
            double[][] points = snapshot.isEmpty() ? null : parse(snapshot);
            if (points == null) { toast("Nearby locations are unavailable right now."); return; }
            int maximum = Math.min(AutoWalkPlanner.filter(points).length, NEARBY_LIMIT);
            if (maximum == 0) { toast("No nearby locations are loaded yet. Move around in-game, then try again."); return; }
            int count = stops.value() == 0 ? maximum : Math.min(stops.value(), maximum);

            AutoWalkPlanner.Plan plan;
            try { plan = AutoWalkPlanner.plan(Control.engine.latitude, Control.engine.longitude, points, count); }
            catch (IllegalArgumentException e) { toast(e.getMessage()); return; }
            if (plan.empty()) { toast("No nearby locations are loaded yet. Move around in-game, then try again."); return; }

            boolean looping = loop.isChecked();
            try { Control.startAutoWalk(plan.route, looping); }
            catch (IllegalArgumentException e) { toast(e.getMessage()); return; }
            Control.event("autowalk-started", String.format(Locale.US,
                "requested=%d selected=%d available=%d loop=%s", plan.requested, plan.selected(), plan.available, looping));
            if (plan.fewerThanRequested())
                toast("Only " + plan.selected() + " of " + plan.requested + " requested stops are loaded; starting with " + plan.selected() + ".");
            else
                toast("Auto-walking " + plan.selected() + (plan.selected() == 1 ? " stop" : " stops") + (looping ? " on a loop." : "."));
            dialog.dismiss();
        }

        /**
         * Asks where to start the selected GPX route: from the stop closest to the current position
         * (when that is not the first stop), from the beginning, or by teleporting to the beginning.
         * The route keeps its saved order from there; the Loop toggle applies as in Nearby mode.
         */
        private void startGpx() {
            GpxRoute route = selectedGpx;
            if (route == null) return;
            final double[][] points = route.points();
            final boolean looping = loop.isChecked();
            final double lat = Control.engine.latitude, lon = Control.engine.longitude;
            final int nearest = RouteStart.closest(points, lat, lon);
            final double toStart = RouteStart.meters(lat, lon, points[0][0], points[0][1]);
            final double toNearest = RouteStart.meters(lat, lon, points[nearest][0], points[nearest][1]);
            final boolean offerNearest = nearest > 0 && toNearest < toStart;
            java.util.List<String> labels = new java.util.ArrayList<>();
            java.util.List<Runnable> actions = new java.util.ArrayList<>();
            if (offerNearest) {
                labels.add("Walk from the closest point\nStop " + (nearest + 1) + " of " + points.length + ", " + RouteStart.distance(toNearest) + " away");
                actions.add(() -> walkGpx(route, RouteStart.from(points, nearest, looping), looping, nearest));
            }
            labels.add("Walk from the beginning\n" + RouteStart.distance(toStart) + " away");
            actions.add(() -> walkGpx(route, points, looping, 0));
            labels.add("Teleport to the beginning\nThen walk the whole route");
            actions.add(() -> TeleportDialog.confirm(activity, points[0][0], points[0][1], (tlat, tlon) -> {
                if (closed) return false;
                try { Control.teleport(tlat, tlon); }
                catch (IllegalArgumentException e) { toast(e.getMessage()); return false; }
                Control.event("autowalk-gpx-teleport", String.format(Locale.US, "name=%s lat=%.7f lon=%.7f", route.name, tlat, tlon));
                walkGpx(route, points, looping, 0);
                return true;
            }));
            AlertDialog choose = ChoiceList.attach(new AlertDialog.Builder(Theme.wrap(activity)).setTitle("Start “" + route.name + "”")
                .setNegativeButton("Cancel", null).create(), labels.toArray(new String[0]), which -> actions.get(which).run());
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> Theme.chrome(choose));
            choose.show();
        }

        /** Walks the route as given; {@code first} is the saved stop it begins at, for the log and toast. */
        private void walkGpx(GpxRoute route, double[][] points, boolean looping, int first) {
            if (closed) return;
            try { Control.startAutoWalk(points, looping); }
            catch (IllegalArgumentException e) { toast(e.getMessage()); return; }
            WorldMapDialog.noteRouteStart(first, route.points().length);  // the map numbers its stops as in the GPX
            Control.event("autowalk-gpx-started", String.format(Locale.US, "name=%s stops=%d from=%d loop=%s",
                route.name, route.points().length, first + 1, looping));
            toast("Walking “" + route.name + "”" + (first > 0 ? " from stop " + (first + 1) : "") + ": "
                + points.length + (points.length == 1 ? " stop" : " stops") + (looping ? ", looping." : "."));
            pendingGpx = null; // consumed
            dialog.dismiss();
        }

        private void stop() {
            if (closed) return;
            if (!Control.engine.routeProgress().active) { updateStatus(); return; }
            Control.engine.stop();
            Control.saveState();
            Control.event("autowalk-stopped", "User stopped the active route from Auto-walk");
            updateStatus();
            toast("Auto-walk stopped.");
        }

        private void toast(String message) {
            if (!closed) Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
        }

        void close() {
            if (closed) return;
            closed = true;
            main.removeCallbacksAndMessages(null);
            Control.setAutoWalkPlanning(false);
        }
    }

    /** Null means a parse error or an explicit error snapshot; an empty array means no points yet. */
    private static double[][] parse(String snapshot) {
        try {
            JSONObject root = new JSONObject(snapshot);
            if (root.has("error")) return null;
            JSONArray array = root.optJSONArray("points");
            if (array == null) return new double[0][];
            List<double[]> points = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject point = array.optJSONObject(i);
                if (point == null || "station".equals(point.optString("kind"))) continue;
                points.add(new double[]{point.optDouble("lat", Double.NaN), point.optDouble("lon", Double.NaN)});
            }
            return points.toArray(new double[points.size()][]);
        } catch (JSONException invalid) {
            return null;
        }
    }

}
