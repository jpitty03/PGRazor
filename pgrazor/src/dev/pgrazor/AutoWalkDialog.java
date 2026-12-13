package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ContextThemeWrapper;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ScrollView;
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

    static String progressText(MotionEngine.RouteProgress p) {
        String heading=(p.looping?"Lap "+p.lap+" · ":"")+"Stop "+p.next+"/"+p.numberedTotal+" · "+RouteStart.distance(p.nextMeters)+" away";
        String time=p.speedKmh==0?"Paused":"~"+RouteComparison.duration(p.finishMeters,p.speedKmh);
        return heading+"\n"+RouteStart.distance(p.finishMeters)+(p.looping?" to lap end":" left")+" · "+time;
    }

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
        Context ctx = new ContextThemeWrapper(activity, Control.darkTheme()
            ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);

        LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 18);
        layout.setPadding(pad, dp(activity, 8), pad, 0);

        Button resume = button(ctx, "");
        resume.setVisibility(View.GONE);
        resume.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        resume.setTextColor(SettingsUi.accent());
        resume.setBackground(SettingsUi.accentPill(ctx));
        resume.setPadding(pad, dp(activity, 10), pad, dp(activity, 10));
        layout.addView(resume, -1, -2);

        TextView descr = label(ctx, "Visit nearby PokéStops and Gyms, nearest first.", 13);
        layout.addView(descr);

        LinearLayout gpxRow = new LinearLayout(ctx);
        gpxRow.setOrientation(LinearLayout.HORIZONTAL);
        gpxRow.setPadding(0, dp(activity, 8), 0, 0);
        Button importBtn = button(ctx, "Import GPX");
        Button savedBtn = button(ctx, "Saved routes");
        Button nearbyBtn = button(ctx, "Nearby"); nearbyBtn.setVisibility(View.GONE);
        nearbyBtn.setContentDescription("Return to nearby PoI planning");
        gpxRow.addView(importBtn, new LinearLayout.LayoutParams(0, dp(activity, 46), 1));
        gpxRow.addView(savedBtn, new LinearLayout.LayoutParams(0, dp(activity, 46), 1));
        gpxRow.addView(nearbyBtn, new LinearLayout.LayoutParams(0, dp(activity, 46), 1));
        layout.addView(gpxRow);

        LinearLayout countRow = new LinearLayout(ctx);
        countRow.setOrientation(LinearLayout.HORIZONTAL);
        countRow.setGravity(Gravity.CENTER_VERTICAL);
        countRow.setPadding(0, dp(activity, 10), 0, 0);
        TextView countLabel = label(ctx, "Stops (loading):", 15);
        countRow.addView(countLabel,
            new LinearLayout.LayoutParams(0, -2, 1));
        EditText countField = new EditText(ctx);
        countField.setInputType(InputType.TYPE_CLASS_NUMBER);
        countField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(String.valueOf(NEARBY_LIMIT).length())});
        countField.setHint("All");
        countField.setText("50");
        countField.setSingleLine(true);
        countField.setContentDescription("Number of stops to visit; leave blank for all nearby locations");
        countRow.addView(countField, new LinearLayout.LayoutParams(dp(activity, 72), -2));
        layout.addView(countRow);

        CheckBox loop = new CheckBox(ctx);
        loop.setText("Loop route");
        loop.setTextSize(14);
        loop.setChecked(false);
        layout.addView(loop);

        TextView status = label(ctx, "Waiting for nearby game locations…", 13);
        status.setPadding(0, dp(activity, 10), 0, 0);
        layout.addView(status);
        TextView gpxInfo = label(ctx, "", 13);
        gpxInfo.setPadding(0, dp(activity, 10), 0, 0);
        gpxInfo.setVisibility(View.GONE);
        layout.addView(gpxInfo);
        Button saveGpx = new Button(ctx);saveGpx.setText("Save GPX");saveGpx.setAllCaps(false);saveGpx.setVisibility(View.GONE);layout.addView(saveGpx);
        TextView running = label(ctx, "", 13);
        running.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
        layout.addView(running);

        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(layout);
        AlertDialog dialog = new AlertDialog.Builder(ctx)
            .setTitle("Auto-walk")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .setNeutralButton("Stop auto-walk", null)
            .setPositiveButton("Start", null)
            .create();

        Controller controller = new Controller(activity, dialog, descr, countLabel, countRow, countField, loop,
            status, gpxInfo, running, importBtn, savedBtn, nearbyBtn, saveGpx, resume);
        DialogLifecycle.bind(activity,dialog,controller::close);
        dialog.setOnShowListener(d -> controller.attach());
        dialog.show();
        return dialog;
    }

    /** Owns the repeating poll, the Nearby/GPX mode switch, the Start/Stop wiring, and tears down once. */
    private static final class Controller {
        private final Activity activity;
        private final AlertDialog dialog;
        private final TextView descr, countLabel, status, gpxInfo, running;
        private final LinearLayout countRow;
        private final EditText countField;
        private final CheckBox loop;
        private final Button importBtn, savedBtn, nearbyBtn, saveGpx, resume;
        private MotionEngine.WalkBookmark offered;
        private AlertDialog review;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private GpxRoute selectedGpx;
        private int selectedCount;
        private boolean closed;

        Controller(Activity activity, AlertDialog dialog, TextView descr, TextView countLabel, LinearLayout countRow, EditText countField,
                   CheckBox loop, TextView status, TextView gpxInfo, TextView running,
                   Button importBtn, Button savedBtn, Button nearbyBtn, Button saveGpx, Button resume) {
            this.activity = activity; this.dialog = dialog; this.descr = descr; this.countRow = countRow;
            this.countLabel = countLabel; this.countField = countField; this.loop = loop; this.status = status; this.gpxInfo = gpxInfo;
            this.resume=resume;
            this.saveGpx=saveGpx;this.running = running; this.importBtn = importBtn; this.savedBtn = savedBtn; this.nearbyBtn = nearbyBtn;
        }

        void attach() {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> start());
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> stop());
            resume.setOnClickListener(v -> reviewWalk(offered));
            importBtn.setOnClickListener(v -> GpxRouteDialog.importGpx(activity, "Auto-walk",
                route -> { pendingGpx = route; onGpxChosen(route); }));
            savedBtn.setOnClickListener(v -> GpxRouteDialog.chooseSaved(activity,
                route -> { pendingGpx = route; onGpxChosen(route); }));
            nearbyBtn.setOnClickListener(v -> returnToNearby());
            saveGpx.setOnClickListener(v -> GpxRouteDialog.saveRoute(activity,()->selectedGpx));
            setSelected(pendingGpx); // restore a route picked while the picker (or a prior session) was open
            poll(); // begins the snapshot request and first UI update immediately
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
        }

        private void setSelected(GpxRoute route) {
            selectedGpx = route;
            selectedCount = route == null ? 0 : route.points().length;
            applyMode();
        }

        /** Switch chrome between Nearby planning and the selected GPX route; selection needs no POIs. */
        private void applyMode() {
            boolean gpx = selectedGpx != null;
            saveGpx.setVisibility(gpx ? View.VISIBLE : View.GONE);
            if(gpx)Control.setAutoWalkPlanning(false);
            descr.setText(gpx ? "Follow the selected GPX route in its saved order."
                : "Visit nearby PokéStops and Gyms, nearest first.");
            countRow.setVisibility(gpx ? View.GONE : View.VISIBLE);
            status.setVisibility(gpx ? View.GONE : View.VISIBLE);
            gpxInfo.setVisibility(gpx ? View.VISIBLE : View.GONE);
            nearbyBtn.setVisibility(gpx ? View.VISIBLE : View.GONE);
            if (gpx) Control.setAutoWalkPlanning(false); // GPX mode needs no POI snapshot; poll() renews it again in Nearby mode
            updateAvailability();
        }

        private void poll() {
            if (closed) return;
            if (activity.isFinishing() || activity.isDestroyed()) {
                if (dialog.isShowing()) dialog.dismiss(); else close();
                return;
            }
            if (selectedGpx == null) Control.setAutoWalkPlanning(true); // renew the nearby snapshot only in Nearby mode
            updateAvailability();
            updateRunning();
            main.removeCallbacks(poll);
            main.postDelayed(poll, 1000);
        }

        /** Loading / unavailable / empty / loaded are each reported plainly; Start follows what is loaded. */
        private void updateAvailability() {
            Button start = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (start == null) return;
            if (selectedGpx != null) {
                gpxInfo.setText(String.format(Locale.US, "GPX route: %s (%d %s). Start walks it in order.",
                    selectedGpx.name, selectedCount, selectedCount == 1 ? "stop" : "stops"));
                start.setEnabled(true);
                return;
            }
            String snapshot = Control.mapPoiSnapshot();
            boolean canStart = false;
            countLabel.setText("Stops (loading):");
            String message;
            if (snapshot.isEmpty()) {
                message = "Waiting for nearby game locations…";
            } else {
                double[][] points = parse(snapshot);
                if (points == null) {
                    message = "Nearby locations are unavailable right now.";
                } else {
                    int unique = AutoWalkPlanner.filter(points).length;
                    int maximum = Math.min(unique, NEARBY_LIMIT);
                    countLabel.setText(maximum == 0 ? "Stops (none nearby):" : "Stops (1–" + maximum + "; blank = all):");
                    if (unique == 0) {
                        message = "No nearby locations loaded yet. Move around in-game to load some.";
                    } else {
                        int requested=maximum;
                        try{requested=Integer.parseInt(countField.getText().toString().trim());}catch(NumberFormatException ignored){}
                        int selected=Math.min(Math.max(1,requested),maximum);
                        message = selected+" stops in route ("+unique+" nearby).";
                        canStart = true;
                    }
                }
            }
            status.setText(message);
            start.setEnabled(canStart);
        }

        private void updateRunning() {
            MotionEngine.RouteProgress progress = Control.engine.routeProgress();
            MotionEngine.WalkBookmark walk = progress.active ? null : Control.engine.interruptedWalk();
            if (walk != offered) {
                offered = walk;
                resume.setVisibility(walk == null ? View.GONE : View.VISIBLE);
                descr.setPadding(0, walk == null ? 0 : dp(activity, 12), 0, 0);
                if (walk != null) resume.setText("Resume " + (walk.looping ? "loop" : "walk")
                    + "  ·  Stop " + walk.next + " of " + walk.total);
                if (review != null) review.dismiss();
            }
            running.setText(progress.userWalk ? progressText(progress) : Control.engine.speedKmh==0 ? "Speed is 0 km/h. Use the walking icon to resume travel." : progress.active
                ? String.format(Locale.US, "A route is running: %d of %d stops done.", progress.visited, progress.total)
                : "");
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(progress.active);
        }

        private void reviewWalk(MotionEngine.WalkBookmark walk) {
            if (closed || walk == null || walk != Control.engine.interruptedWalk()) return;
            double lat, lon, speed;
            synchronized (Control.engine) {
                lat = Control.engine.latitude; lon = Control.engine.longitude; speed = Control.engine.speedKmh;
            }
            double next = RouteStart.meters(lat, lon, walk.latitude, walk.longitude);
            double distance = walk.looping ? walk.lapMeters() : walk.remainingMeters(lat, lon);
            String detail = "Stop " + walk.next + " of " + walk.total + " is " + RouteStart.distance(next)
                + " away. Walk there from your current location.\n\n"
                + (walk.looping ? "One full lap" : "Remaining walk") + "  ·  " + RouteStart.distance(distance)
                + (speed == 0 ? "\nSpeed is 0 km/h. The route will stay paused."
                    : "  ·  ~" + RouteComparison.duration(distance, speed) + String.format(Locale.US," at %.1f km/h",speed))
                + "\n\nProgress is kept for this session. Starting another Auto-walk replaces it.";
            review = new AlertDialog.Builder(dialog.getContext())
                .setTitle(walk.looping ? "Resume loop?" : "Resume walk?")
                .setMessage(detail).setNegativeButton("Cancel", null)
                .setNeutralButton("Forget", (d, i) -> {
                    if (!closed) { Control.engine.forgetWalk(walk); updateRunning(); }
                })
                .setPositiveButton("Resume", (d, i) -> {
                    if (closed) return;
                    try { Control.resumeAutoWalk(walk); }
                    catch (IllegalStateException e) { toast(e.getMessage()); updateRunning(); return; }
                    dialog.dismiss();
                }).create();
            review.show();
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
            int count;
            String text = countField.getText().toString().trim();
            if (text.isEmpty()) count = maximum;
            else try { count = Integer.parseInt(text); }
            catch (NumberFormatException e) { countField.setError("Enter 1–" + maximum + ", or leave blank for all"); return; }
            if (count < 1 || count > maximum) { countField.setError("Enter 1–" + maximum + ", or leave blank for all"); return; }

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
            AlertDialog choose = ChoiceList.attach(new AlertDialog.Builder(MapTheme.wrap(activity)).setTitle("Start “" + route.name + "”")
                .setNegativeButton("Cancel", null).create(), labels.toArray(new String[0]), which -> actions.get(which).run());
            DialogLifecycle.bind(activity, choose, null);
            choose.setOnShowListener(d -> MapTheme.styleButtons(choose));
            choose.show();
        }

        /** Walks the route as given; {@code first} is the saved stop it begins at, for the log and toast. */
        private void walkGpx(GpxRoute route, double[][] points, boolean looping, int first) {
            if (closed) return;
            try { Control.startAutoWalk(points, looping); }
            catch (IllegalArgumentException e) { toast(e.getMessage()); return; }
            Control.engine.numberRoute(first, route.points().length);  // the map numbers its stops as in the GPX
            Control.event("autowalk-gpx-started", String.format(Locale.US, "name=%s stops=%d from=%d loop=%s",
                route.name, route.points().length, first + 1, looping));
            toast("Walking “" + route.name + "”" + (first > 0 ? " from stop " + (first + 1) : "") + ": "
                + points.length + (points.length == 1 ? " stop" : " stops") + (looping ? ", looping." : "."));
            pendingGpx = null; // consumed
            dialog.dismiss();
        }

        private void stop() {
            if (closed) return;
            if (!Control.engine.routeProgress().active) { updateRunning(); return; }
            Control.engine.stop();
            Control.saveState();
            Control.event("autowalk-stopped", "User stopped the active route from Auto-walk");
            updateRunning();
            toast("Auto-walk stopped.");
        }

        private void toast(String message) {
            if (!closed) Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
        }

        void close() {
            if (closed) return;
            closed = true;
            if (review != null) review.dismiss();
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

    private static int dp(Activity a, float value) { return Math.round(value * a.getResources().getDisplayMetrics().density); }
    private static TextView label(Context c, String text, int size) { TextView v = new TextView(c); v.setText(text); v.setTextSize(size); return v; }
    private static Button button(Context c, String text) { Button b = new Button(c); b.setText(text); b.setAllCaps(false); b.setTextSize(13); return b; }
}
