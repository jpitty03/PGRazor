package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ContextThemeWrapper;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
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
 * Modal that plans and starts an auto-walk over nearby map POIs the game has already loaded.
 *
 * It only reads the shared POI snapshot (never scans or teleports): while open it renews the
 * snapshot request through {@link Control#setAutoWalkPlanning(boolean)}, reports whether data is
 * loading/empty/stale, and builds a deterministic nearest-neighbour route with
 * {@link AutoWalkPlanner}. Start applies only the stops that are actually loaded — it never
 * pretends to reach the requested count — and hands the route to {@link Control#startAutoWalk}.
 */
public final class AutoWalkDialog {
    private AutoWalkDialog() {}

    /** Bound to one dialog lifetime; all timers and the snapshot request stop on dismiss/destroy. */
    public static AlertDialog show(Activity activity) {
        if(activity.isFinishing()||activity.isDestroyed())return null;
        Context ctx = new ContextThemeWrapper(activity, Control.darkTheme()
            ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);

        LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 18);
        layout.setPadding(pad, dp(activity, 8), pad, dp(activity, 8));

        TextView description = label(ctx, "Visit nearby Pok\u00e9Stops and Gyms, nearest first.", 14);
        description.setTextColor(muted());
        description.setPadding(dp(activity, 2), 0, dp(activity, 2), dp(activity, 8));
        layout.addView(description);

        LinearLayout countRow = new LinearLayout(ctx);
        countRow.setOrientation(LinearLayout.HORIZONTAL);
        countRow.setGravity(Gravity.CENTER_VERTICAL);
        countRow.setPadding(dp(activity, 12), dp(activity, 5), dp(activity, 12), dp(activity, 5));
        countRow.setBackground(shape(activity, Control.darkTheme() ? 0x771b2d49 : 0x99ffffff, 12,
            Control.darkTheme() ? 0x5545beeb : 0x553f8daa));
        TextView countLabel = label(ctx, "Stops (1–" + MotionEngine.MAX_ROUTE_STOPS + ")", 14);
        countLabel.setTextColor(ink());
        countLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        countRow.addView(countLabel,
            new LinearLayout.LayoutParams(0, -2, 1));
        EditText countField = new EditText(ctx);
        countField.setInputType(InputType.TYPE_CLASS_NUMBER);
        countField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2)});
        countField.setText(String.valueOf(MotionEngine.MAX_ROUTE_STOPS));
        countField.setSingleLine(true);
        countField.setGravity(Gravity.CENTER);
        countField.setTextSize(17);
        countField.setTextColor(ink());
        countField.setSelectAllOnFocus(true);
        countField.setPadding(dp(activity, 8), dp(activity, 4), dp(activity, 8), dp(activity, 4));
        countField.setBackground(shape(activity, Control.darkTheme() ? 0x55101b30 : 0x55ffffff, 9,
            Control.darkTheme() ? 0x8845beeb : 0x88408ba7));
        countField.setBackgroundTintList(null);
        countField.setContentDescription("Number of stops to visit, 1 to " + MotionEngine.MAX_ROUTE_STOPS);
        countRow.addView(countField, new LinearLayout.LayoutParams(dp(activity, 68), dp(activity, 44)));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(-1, -2);
        countLp.bottomMargin = dp(activity, 6);
        layout.addView(countRow, countLp);

        CheckBox loop = new CheckBox(ctx);
        loop.setText("Loop route");
        loop.setTextSize(14);
        loop.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        loop.setTextColor(ink());
        loop.setChecked(false);
        loop.setPadding(dp(activity, 2), 0, 0, 0);
        loop.setButtonTintList(new ColorStateList(
            new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
            new int[]{accent(), muted()}));
        layout.addView(loop);

        LinearLayout statusCard = new LinearLayout(ctx);
        statusCard.setOrientation(LinearLayout.VERTICAL);
        statusCard.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        statusCard.setBackground(shape(activity, Control.darkTheme() ? 0x66101b30 : 0x77ffffff, 12,
            Control.darkTheme() ? 0x332c4768 : 0x33408ba7));
        TextView status = label(ctx, "Waiting for nearby game locations…", 13);
        status.setTextColor(muted());
        statusCard.addView(status);
        TextView running = label(ctx, "", 13);
        running.setTextColor(accent());
        running.setPadding(0, dp(activity, 4), 0, 0);
        statusCard.addView(running);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(-1, -2);
        statusLp.topMargin = dp(activity, 4);
        layout.addView(statusCard, statusLp);

        LinearLayout titleBlock = new LinearLayout(ctx);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        titleBlock.setPadding(dp(activity, 20), dp(activity, 16), dp(activity, 20), dp(activity, 4));
        TextView title = label(ctx, "Auto-walk nearby", 22);
        title.setTextColor(ink());
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        titleBlock.addView(title);
        TextView eyebrow = label(ctx, "ROUTE PLANNER", 10);
        eyebrow.setTextColor(accent());
        eyebrow.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        eyebrow.setLetterSpacing(0.12f);
        titleBlock.addView(eyebrow);

        AlertDialog dialog = new AlertDialog.Builder(ctx)
            .setCustomTitle(titleBlock)
            .setView(layout)
            .setNegativeButton("Close", null)
            .setNeutralButton("Stop auto-walk", null)
            .setPositiveButton("Start", null)
            .create();

        Controller controller = new Controller(activity, dialog, countField, loop, status, running);
        DialogLifecycle.bind(activity,dialog,controller::close);
        dialog.setOnShowListener(d -> {
            controller.attach();
            styleDialog(activity, dialog);
        });
        dialog.show();
        return dialog;
    }

    /** Owns the repeating poll, the Start/Stop wiring, and tears everything down exactly once. */
    private static final class Controller {
        private final Activity activity;
        private final AlertDialog dialog;
        private final EditText countField;
        private final CheckBox loop;
        private final TextView status, running;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private boolean closed;

        Controller(Activity activity, AlertDialog dialog, EditText countField, CheckBox loop, TextView status, TextView running) {
            this.activity = activity; this.dialog = dialog; this.countField = countField;
            this.loop = loop; this.status = status; this.running = running;
        }

        void attach() {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> start());
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> stop());
            poll(); // begins the snapshot request and first UI update immediately
        }

        private void poll() {
            if (closed) return;
            if (activity.isFinishing() || activity.isDestroyed()) {
                if (dialog.isShowing()) dialog.dismiss(); else close();
                return;
            }
            Control.setAutoWalkPlanning(true); // renew while the dialog is showing
            updateAvailability();
            updateRunning();
            main.removeCallbacks(poll);
            main.postDelayed(poll, 1000);
        }

        /** Loading / unavailable / empty / loaded are each reported plainly; Start follows what is loaded. */
        private void updateAvailability() {
            String snapshot = Control.mapPoiSnapshot();
            boolean canStart = false;
            String message;
            if (snapshot.isEmpty()) {
                message = "Waiting for nearby game locations…";
            } else {
                double[][] points = parse(snapshot);
                if (points == null) {
                    message = "Nearby locations are unavailable right now.";
                } else {
                    int unique = AutoWalkPlanner.filter(points).length;
                    if (unique == 0) {
                        message = "No nearby locations loaded yet. Move around in-game to load some.";
                    } else {
                        int requested=MotionEngine.MAX_ROUTE_STOPS;
                        try{requested=Integer.parseInt(countField.getText().toString().trim());}catch(NumberFormatException ignored){}
                        int selected=Math.min(Math.max(1,requested),unique);
                        message = selected+" stops in route ("+unique+" nearby).";
                        canStart = true;
                    }
                }
            }
            status.setText(message);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(canStart);
        }

        private void updateRunning() {
            MotionEngine.RouteProgress progress = Control.engine.routeProgress();
            running.setText(Control.engine.speedKmh==0 ? "Speed is 0 km/h. Use the walking icon to resume travel." : progress.active
                ? String.format(Locale.US, "A route is running: %d of %d stops done.", progress.visited, progress.total)
                : "");
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(progress.active);
        }

        private void start() {
            if (closed) return;
            if (!Control.canEnable()) { toast("Location adapter is not ready."); return; }
            int count;
            String text = countField.getText().toString().trim();
            if (text.isEmpty()) count = MotionEngine.MAX_ROUTE_STOPS;
            else try { count = Integer.parseInt(text); }
            catch (NumberFormatException e) { countField.setError("Enter 1–" + MotionEngine.MAX_ROUTE_STOPS); return; }
            if (count < 1 || count > MotionEngine.MAX_ROUTE_STOPS) { countField.setError("Enter 1–" + MotionEngine.MAX_ROUTE_STOPS); return; }

            String snapshot = Control.mapPoiSnapshot();
            double[][] points = snapshot.isEmpty() ? null : parse(snapshot);
            if (points == null) { toast("Nearby locations are unavailable right now."); return; }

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
                if (point == null) continue;
                points.add(new double[]{point.optDouble("lat", Double.NaN), point.optDouble("lon", Double.NaN)});
            }
            return points.toArray(new double[points.size()][]);
        } catch (JSONException invalid) {
            return null;
        }
    }

    private static int dp(Activity a, float value) { return Math.round(value * a.getResources().getDisplayMetrics().density); }
    private static int ink() { return Control.darkTheme() ? Color.rgb(235, 241, 246) : Color.rgb(25, 35, 47); }
    private static int muted() { return Control.darkTheme() ? Color.rgb(151, 169, 188) : Color.rgb(88, 105, 121); }
    private static int accent() { return Control.darkTheme() ? Color.rgb(69, 190, 235) : Color.rgb(0, 116, 92); }
    private static GradientDrawable shape(Activity activity, int color, int radius, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(activity, radius));
        d.setStroke(dp(activity, 1), stroke);
        return d;
    }
    private static TextView label(Context c, String text, int size) {
        TextView v = new TextView(c);
        v.setText(text); v.setTextSize(size);
        v.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        return v;
    }
    private static void styleDialog(Activity activity, AlertDialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        WindowManager.LayoutParams attributes = window.getAttributes();
        attributes.dimAmount = 0.14f;
        window.setAttributes(attributes);
        int panelId = activity.getResources().getIdentifier("parentPanel", "id", "android");
        View panel = panelId == 0 ? null : window.findViewById(panelId);
        GradientDrawable panelBackground = shape(activity,
            Control.darkTheme() ? 0xd9101e38 : 0xe6f4f7fa, 18,
            Control.darkTheme() ? 0x9945beeb : 0x99408ba7);
        if (panel != null) panel.setBackground(panelBackground);
        else window.getDecorView().setBackground(panelBackground);

        for (int which : new int[]{AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_POSITIVE}) {
            Button button = dialog.getButton(which);
            if (button == null) continue;
            button.setAllCaps(false);
            button.setTextColor(accent());
            button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            button.setTextSize(12);
            button.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x3345beeb), null, shape(activity, 0x22ffffff, 12, 0x00ffffff)));
        }
    }
}
