package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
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
        if(p.returning)heading="Back to start · "+RouteStart.distance(p.nextMeters)+" away";
        if(!p.detours.isEmpty())heading="Detour · "+RouteStart.distance(p.nextMeters)+" away · then "+(p.detours.size()>1?(p.detours.size()-1)+" more":p.returning?"return":"stop "+p.next);
        String time=p.speedKmh==0?"Paused":"~"+RouteComparison.duration(p.finishMeters,p.speedKmh);
        String place=p.nextName;
        if(place.codePointCount(0,place.length())>22)place=place.substring(0,place.offsetByCodePoints(0,21))+"…";
        return heading+"\n"+RouteStart.distance(p.finishMeters)+(p.finishLap?" to finish":p.looping?" to lap end":" left")+" · "+time+(place.isEmpty()?"":"\n"+place);
    }

    /** Safety ceiling; the selectable maximum follows the loaded nearby locations. */
    private static final int NEARBY_LIMIT = AutoWalkPlanner.MAX_STOPS;
    private static final java.util.concurrent.ExecutorService PLANNER =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "pgrazor-nearby-walk"));

    /**
     * Route imported or picked through {@link GpxRouteDialog}. The system file picker pauses the
     * host and dismisses this dialog, so the choice is stashed here and restored the next time the
     * dialog is shown. Cleared when a route is started or the user returns to Nearby mode.
     */
    private static volatile GpxRoute pendingGpx;

    /** Bound to one dialog lifetime; all timers and the snapshot request stop on dismiss/destroy. */
    public static AlertDialog show(Activity activity) {
        if(activity.isFinishing()||activity.isDestroyed())return null;
        Context ctx = MapTheme.wrap(activity);

        LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 18);
        layout.setPadding(pad, dp(activity, 8), pad, 0);

        Button resume = button(ctx, "");
        resume.setVisibility(View.GONE);
        resume.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        resume.setPadding(pad, dp(activity, 10), pad, dp(activity, 10));
        layout.addView(resume, -1, -2);

        TextView running = label(ctx, "", 13);
        running.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
        running.setVisibility(View.GONE);
        layout.addView(running);
        Button manage=button(ctx,"Manage walk");
        manage.setVisibility(View.GONE);
        Button upcoming=button(ctx,"Upcoming stops");
        upcoming.setVisibility(View.GONE);
        LinearLayout actions=new LinearLayout(ctx);
        actions.addView(upcoming,new LinearLayout.LayoutParams(0,dp(activity,48),1));
        actions.addView(manage,new LinearLayout.LayoutParams(0,dp(activity,48),1));
        layout.addView(actions);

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
        Button recorder=button(ctx,WalkRecorderDialog.label());
        layout.addView(recorder,-1,dp(activity,48));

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
        loop.setText("Loop");
        loop.setTextSize(14);
        loop.setChecked(false);
        LinearLayout options = new LinearLayout(ctx);
        options.setGravity(Gravity.CENTER_VERTICAL);
        options.addView(loop, new LinearLayout.LayoutParams(0, -2, 1));
        CheckBox timed = new CheckBox(ctx);
        timed.setText("Round trip");
        timed.setTextSize(14);
        timed.setMinHeight(dp(activity,48));
        options.addView(timed, -2, -2);
        Button preview = button(ctx, "Preview");
        preview.setEnabled(false);
        options.addView(preview, -2, dp(activity, 48));
        layout.addView(options);

        TextView status = label(ctx, "Waiting for nearby game locations…", 13);
        status.setPadding(0, dp(activity, 10), 0, 0);
        layout.addView(status);
        TextView gpxInfo = label(ctx, "", 13);
        gpxInfo.setPadding(0, dp(activity, 10), 0, 0);
        gpxInfo.setVisibility(View.GONE);
        layout.addView(gpxInfo);
        Button saveGpx = new Button(ctx);saveGpx.setText("Save GPX");saveGpx.setAllCaps(false);saveGpx.setVisibility(View.GONE);layout.addView(saveGpx);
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
            status, gpxInfo, running, importBtn, savedBtn, nearbyBtn, saveGpx, resume, preview, manage, upcoming, timed);
        recorder.setOnClickListener(v->{dialog.dismiss();WalkRecorderDialog.show(activity);});
        DialogLifecycle.bind(activity,dialog,controller::close);
        dialog.setOnShowListener(d -> {
            dialog.getWindow().setBackgroundDrawable(SettingsUi.shape(ctx,MapTheme.surface(),12,SettingsUi.border()));
            MapTheme.style(layout);
            MapTheme.styleButtons(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(SettingsUi.textColors());
            status.setTextColor(MapTheme.muted());
            resume.setTextColor(SettingsUi.accent());
            resume.setBackground(SettingsUi.accentPill(ctx));
            upcoming.setTextColor(MapTheme.accent());
            controller.attach();
        });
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
        private final CheckBox loop, timed;
        private String savedCount, savedMinutes="";
        private final Button importBtn, savedBtn, nearbyBtn, saveGpx, resume, preview, manage, upcoming;
        private MotionEngine.WalkBookmark offered;
        private AlertDialog review, comparison, walkEdit;
        private String loaded="";
        private double[][] nearby;
        private boolean loading, planning;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private GpxRoute selectedGpx;
        private int selectedCount;
        private boolean closed;

        Controller(Activity activity, AlertDialog dialog, TextView descr, TextView countLabel, LinearLayout countRow, EditText countField,
                   CheckBox loop, TextView status, TextView gpxInfo, TextView running,
                   Button importBtn, Button savedBtn, Button nearbyBtn, Button saveGpx, Button resume, Button preview, Button manage, Button upcoming, CheckBox timed) {
            this.activity = activity; this.dialog = dialog; this.descr = descr; this.countRow = countRow;
            this.countLabel = countLabel; this.countField = countField; this.loop = loop; this.status = status; this.gpxInfo = gpxInfo;
            this.resume=resume;this.preview=preview;this.manage=manage;this.upcoming=upcoming;this.timed=timed;
            this.saveGpx=saveGpx;this.running = running; this.importBtn = importBtn; this.savedBtn = savedBtn; this.nearbyBtn = nearbyBtn;
        }

        void attach() {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> start());
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> stop());
            preview.setOnClickListener(v -> prepare(true));
            timed.setOnCheckedChangeListener((button,on) -> {
                if(on)savedCount=countField.getText().toString();
                else savedMinutes=countField.getText().toString();
                countField.setHint(on?"min":"All");
                countField.setContentDescription(on?"Round trip duration in minutes":"Number of stops to visit; leave blank for all nearby locations");
                countField.setText(on?savedMinutes:savedCount);
                countField.setSelection(countField.length());
                applyMode();
            });
            countField.addTextChangedListener(new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){}
                public void afterTextChanged(android.text.Editable s){if(!closed)updateAvailability();}
            });
            upcoming.setOnClickListener(v -> WalkItineraryDialog.show(activity));
            manage.setOnClickListener(v -> walkEdit=WalkEditDialog.show(dialog.getContext(),null,this::updateRunning));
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
            selectedCount = route == null ? 0 : route.size();
            applyMode();
        }

        /** Switch chrome between Nearby planning and the selected GPX route; selection needs no POIs. */
        private void applyMode() {
            boolean gpx = selectedGpx != null;
            timed.setVisibility(gpx ? View.GONE : View.VISIBLE);
            boolean round = !gpx && timed.isChecked();
            loop.setText(gpx?"Loop route":"Loop");
            loop.setVisibility(round ? View.GONE : View.VISIBLE);
            preview.setVisibility(gpx || round ? View.GONE : View.VISIBLE);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText(round ? "Preview" : "Start");
            saveGpx.setVisibility(gpx ? View.VISIBLE : View.GONE);
            descr.setText(gpx ? "Follow the selected GPX route in its saved order."
                : round ? "Visit nearby stops and walk back to your starting point once."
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
            boolean round = timed.isChecked();
            String snapshot = Control.mapPoiSnapshot();
            start.setEnabled(false);
            preview.setEnabled(false);
            if (planning) { status.setText("Planning walk…"); return; }
            if (snapshot.isEmpty()) {
                countLabel.setText(round ? "Walking time" : "Stops (loading):");
                status.setText("Waiting for nearby game locations…");
                return;
            }
            if (!snapshot.equals(loaded)) {
                if (loading) return;
                loading = true;
                PLANNER.execute(() -> {
                    double[][] points = readNearby(snapshot);
                    main.post(() -> {
                        if (closed) return;
                        loading = false;
                        loaded = snapshot;
                        nearby = points;
                        if (selectedGpx == null) updateAvailability();
                    });
                });
                return;
            }
            int maximum = nearby == null ? 0 : Math.min(nearby.length, NEARBY_LIMIT);
            countLabel.setText(round ? "Walking time (min)" : maximum == 0 ? "Stops" : "Stops (up to " + maximum + ")");
            if (maximum == 0) {
                status.setText(nearby == null ? "Nearby locations are unavailable right now."
                    : "No nearby locations loaded yet. Move around in-game to load some.");
                return;
            }
            int count = requested(maximum);
            if (round) {
                double speed=Control.engine.speedKmh;
                if (count<1 || count>AutoWalkPlanner.MAX_MINUTES) {
                    status.setText("Enter 1–"+AutoWalkPlanner.MAX_MINUTES+" minutes, including the return walk.");
                } else if (speed<=0) {
                    status.setText("Choose a walking speed above zero to plan a round trip.");
                } else if (Control.engine.walking || Control.engine.metersPerSecond()>0) {
                    status.setText("Stop moving to plan a return to your current location.");
                } else {
                    status.setText(String.format(Locale.US,"Up to %,d m at %.1f km/h, including the return.",
                        (long)(speed*1000*count/60),speed));
                    start.setEnabled(true);
                }
                return;
            }
            if (count < 1 || count > NEARBY_LIMIT) {
                status.setText("Enter 1–" + NEARBY_LIMIT + " or leave blank for all.");
                return;
            }
            int selected = Math.min(count, maximum);
            status.setText(count > maximum ? "Only " + maximum + " available. Using all " + maximum + "."
                : selected + (selected == 1 ? " stop" : " stops") + " in route (" + nearby.length + " nearby).");
            start.setEnabled(true);
            preview.setEnabled(true);
        }

        private int requested(int maximum) {
            String text = countField.getText().toString().trim();
            if (text.isEmpty()) return timed.isChecked()?0:maximum;
            try { return Integer.parseInt(text); }
            catch (NumberFormatException invalid) { return 0; }
        }

        private void updateRunning() {
            MotionEngine.RouteProgress progress = Control.engine.routeProgress();
            MotionEngine.WalkBookmark walk = progress.active ? null : Control.engine.interruptedWalk();
            if (walk != offered) {
                offered = walk;
                resume.setVisibility(walk == null ? View.GONE : View.VISIBLE);
                if (walk != null) resume.setText("Resume " + (walk.looping ? "loop" : "walk")
                    + (walk.returning?"  ·  Back to start":"  ·  Stop " + walk.next + " of " + walk.total));
                if (review != null) review.dismiss();
            }
            upcoming.setVisibility(progress.userWalk||walk!=null?View.VISIBLE:View.GONE);
            manage.setVisibility(progress.userWalk?View.VISIBLE:View.GONE);
            running.setVisibility(progress.active || progress.speedKmh==0 && walk==null ? View.VISIBLE : View.GONE);
            descr.setPadding(0,progress.active || walk!=null ? dp(activity,14) : 0,0,0);
            running.setText(progress.userWalk ? progressText(progress) : Control.engine.speedKmh==0 ? "Speed is 0 km/h. Use the walking icon to resume travel." : progress.active
                ? String.format(Locale.US, "A route is running: %d of %d stops done.", progress.visited, progress.total)
                : "");
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setVisibility(progress.active?View.VISIBLE:View.GONE);
        }

        private void reviewWalk(MotionEngine.WalkBookmark walk) {
            if (closed || walk == null || walk != Control.engine.interruptedWalk()) return;
            double lat, lon, speed;
            synchronized (Control.engine) {
                lat = Control.engine.latitude; lon = Control.engine.longitude; speed = Control.engine.speedKmh;
            }
            double next = RouteStart.meters(lat, lon, walk.latitude, walk.longitude);
            double distance = walk.remainingMeters(lat, lon);
            String target = !walk.detours.isEmpty() ? "The next detour" : walk.returning ? "Your starting point" : "Stop " + walk.next + " of " + walk.total;
            String place = !walk.detours.isEmpty() ? walk.detours.get(0).name : walk.label(walk.visited);
            if (!place.isEmpty()) target += " (“" + place + "”)";
            String detail = target + " is " + RouteStart.distance(next)
                + " away."
                + (walk.detours.isEmpty() ? " Walk there from your current location." : " Visit " + walk.detours.size()
                    + (walk.detours.size()==1?" detour":" detours") + (walk.returning?" before returning.":" before stop " + walk.next + "."))
                + (walk.finishLap?" Stop at the end of this lap.":"") + "\n\n"
                + (walk.looping ? "To lap end" : "Remaining walk") + "  ·  " + RouteStart.distance(distance)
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
            prepare(false);
        }

        private void prepare(boolean showPreview) {
            if (closed || planning || selectedGpx != null) return;
            double[][] pool = nearby;
            if (pool == null || pool.length == 0 || Control.mapPoiSnapshot().isEmpty()) {
                updateAvailability(); toast("Nearby locations changed. Check the count and try again."); return;
            }
            int count = requested(Math.min(pool.length, NEARBY_LIMIT));
            if (count < 1 || count > NEARBY_LIMIT) return;
            boolean round=timed.isChecked();
            boolean looping = !round && loop.isChecked();
            double lat, lon, speed;
            long generation;
            synchronized (Control.engine) {
                lat = Control.engine.latitude; lon = Control.engine.longitude;
                generation = Control.engine.routeGeneration();
                speed = Control.engine.speedKmh;
            }
            planning = true;
            updateAvailability();
            PLANNER.execute(() -> {
                try {
                    double[][] points = round ? null : AutoWalkPlanner.nearestOrder(lat, lon, pool, Math.min(pool.length, count));
                    RouteComparison orders = round ? RouteComparison.roundTrip(lat,lon,pool,count,speed) : showPreview ? new RouteComparison(
                        RouteDraft.from(new GpxRoute("Nearby", points), true, looping), lat, lon, "Nearest next") : null;
                    main.post(() -> {
                        if (closed || !dialog.isShowing()) return;
                        planning = false;
                        updateAvailability();
                        if (selectedGpx != null || timed.isChecked()!=round || (!round && loop.isChecked()!=looping) || requested(Math.min(pool.length, NEARBY_LIMIT)) != count) return;
                        if (orders == null) {
                            startNearby(points, looping, pool, generation, null);
                            return;
                        }
                        RouteOrderDialog picker = new RouteOrderDialog(dialog.getContext(), orders, round?speed:Control.engine.speedKmh, Control.engine.walking);
                        comparison = picker.create((order, walk) -> startNearby(order.route().points(), looping, pool, generation, orders), false);
                        comparison.show();
                        picker.select(orders.best);
                    });
                } catch (IllegalArgumentException invalid) {
                    main.post(() -> {
                        if (closed) return;
                        planning = false; updateAvailability(); toast(invalid.getMessage());
                    });
                }
            });
        }

        private void startNearby(double[][] points, boolean looping, double[][] pool, long generation, RouteComparison orders) {
            if (closed || !dialog.isShowing() || selectedGpx != null) return;
            String snapshot = Control.mapPoiSnapshot();
            if (snapshot.equals(loaded) || snapshot.isEmpty()) {
                accept(points, looping, generation, orders, snapshot, java.util.Arrays.deepEquals(nearby, pool));
                return;
            }
            // Names or raid timers can change while the preview is open. Compare actual coordinates.
            planning = true;
            updateAvailability();
            PLANNER.execute(() -> {
                double[][] fresh = readNearby(snapshot);
                boolean same = java.util.Arrays.deepEquals(fresh, pool);
                main.post(() -> {
                    if (closed) return;
                    planning = false;
                    loaded = snapshot;
                    nearby = fresh;
                    updateAvailability();
                    accept(points, looping, generation, orders, snapshot, same);
                });
            });
        }

        private void accept(double[][] points, boolean looping, long generation, RouteComparison orders, String snapshot, boolean same) {
            boolean round=orders!=null&&orders.minutes>0;
            if (closed || !dialog.isShowing() || selectedGpx != null || timed.isChecked()!=round || (!round&&loop.isChecked()!=looping)) return;
            if(round && (requested(0)!=orders.minutes || !orders.canStart(Control.engine.latitude,Control.engine.longitude,Control.engine.speedKmh))){
                updateAvailability(); toast("Start or speed changed. Preview the round trip again."); return;
            }
            if (!same || snapshot.isEmpty() || generation != Control.engine.routeGeneration() || !snapshot.equals(Control.mapPoiSnapshot())) {
                updateAvailability(); toast("Movement or nearby locations changed. Review the route again."); return;
            }
            try { Control.startAutoWalk(points, looping, round); }
            catch (IllegalArgumentException e) { toast(e.getMessage()); return; }
            if(round)toast("Walking to "+(points.length-1)+(points.length==2?" stop":" stops")+" and back.");
            else toast("Auto-walking " + points.length + (points.length == 1 ? " stop" : " stops") + (looping ? " on a loop." : "."));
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
            Control.engine.numberRoute(first,route.name,route.pointNames());
            Control.event("autowalk-gpx-started", String.format(Locale.US, "name=%s stops=%d from=%d loop=%s",
                route.name, route.size(), first + 1, looping));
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
            if (comparison != null) comparison.dismiss();
            if (walkEdit != null) walkEdit.dismiss();
            main.removeCallbacksAndMessages(null);
            Control.setAutoWalkPlanning(false);
        }
    }

    private static double[][] readNearby(String snapshot) {
        double[][] raw = parse(snapshot);
        return raw == null ? null : AutoWalkPlanner.filter(raw);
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
    private static Button button(Context c, String text) { Button b = new Button(c); b.setText(text); b.setAllCaps(false); b.setTextSize(13); b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(MapTheme.dp(c,5),0,MapTheme.dp(c,5),0); return b; }
}
