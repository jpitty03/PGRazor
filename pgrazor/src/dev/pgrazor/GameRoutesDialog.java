package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.os.Handler;
import android.os.Looper;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Modal for automatic in-game Route walking. Mirrors {@link AutoWalkDialog}'s shape: while visible it
 * renews the native discovery stream through {@link Control#setGameRoutesPlanning(boolean)}, shows the
 * nearby Routes and live status from {@link Control#gameRoutesSnapshot()}/{@link Control#gameRoutesStatus()},
 * and starts/stops {@link GameRoutesController} through Control. All native work lives behind Control; the
 * dialog only reads cheap accessors on the UI thread and polls only while shown. Reached from the
 * Auto-walk entry the coordinator wires separately.
 */
public final class GameRoutesDialog {
    private GameRoutesDialog() {}
    private static final int MAX_COMPLETIONS = GameRoutesController.MAX_COMPLETIONS_CAP;
    private static final int DEFAULT_COMPLETIONS = GameRoutesController.DEFAULT_MAX_COMPLETIONS;

    public static AlertDialog show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return null;
        // A run is already active: there is nothing to set up, so show its live details instead.
        if (Control.gameRoutesRunning()) return GameRoutesDetailsDialog.show(activity);
        Context ctx = Theme.wrap(activity);
        LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ctx, 16);
        layout.setPadding(pad, pad, pad, pad);

        TextView about = new TextView(ctx);
        about.setText("Walks the in-game Routes near you, the shortest total walk first. Each Route is started, walked once and completed in the game before the next.");
        layout.addView(about);
        TextView status = new TextView(ctx); status.setText("Waiting for Route support…"); layout.addView(status);
        Stepper count = Stepper.add(layout, "Routes to walk", 1, MAX_COMPLETIONS); count.set(DEFAULT_COMPLETIONS);
        layout.addView(SettingsUi.subhead(ctx, "Routes near you", Hue.MOVE));
        TextView nearby = SettingsUi.note(ctx, ""); layout.addView(nearby);
        Button start = new Button(ctx); start.setText("Start"); start.setAllCaps(false); layout.addView(start);
        Button stop = new Button(ctx); stop.setText("Stop"); stop.setAllCaps(false); layout.addView(stop);
        android.widget.ScrollView scroll = new android.widget.ScrollView(ctx); scroll.addView(layout);

        AlertDialog dialog = new AlertDialog.Builder(ctx)
            .setTitle("Walk Routes")
            .setView(scroll)
            .setPositiveButton("Close", null)
            .create();

        Controller controller = new Controller(activity, dialog, count, status, nearby, start, stop);
        DialogLifecycle.bind(activity, dialog, controller::close);
        dialog.setOnShowListener(d -> { Theme.style(layout); TaskForm.dress(layout, "Walk Routes", status, start, stop); Theme.chrome(dialog); Theme.card(dialog); controller.attach(); });
        dialog.show();
        return dialog;
    }

    private static final class Controller {
        private final Activity activity; private final AlertDialog dialog;
        private final Stepper count; private final TextView status, nearby; private final Button startBtn, stopBtn;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable poll = this::poll;
        private boolean closed;

        Controller(Activity a, AlertDialog d, Stepper count, TextView status, TextView nearby, Button startBtn, Button stopBtn) {
            this.activity = a; this.dialog = d; this.count = count; this.status = status; this.nearby = nearby;
            this.startBtn = startBtn; this.stopBtn = stopBtn;
        }

        void attach() {
            startBtn.setOnClickListener(v -> start());
            stopBtn.setOnClickListener(v -> stop());
            poll();
        }

        private void poll() {
            if (closed) return;
            if (activity.isFinishing() || activity.isDestroyed()) { if (dialog.isShowing()) dialog.dismiss(); else close(); return; }
            Control.setGameRoutesPlanning(true); // renew the native discovery stream while visible
            boolean ready = Control.gameRoutesReady(), running = Control.gameRoutesRunning();
            String reward=Control.gameRoutesLastReward();
            status.setText((ready ? Control.gameRoutesStatus() : "Waiting for Route support…")
                +(reward.isEmpty()?"":"\nLast rewards received: "+reward));
            nearby.setText(describeNearby(Control.gameRoutesSnapshot()));
            startBtn.setEnabled(ready && !running);
            stopBtn.setEnabled(running);
            main.removeCallbacks(poll);
            main.postDelayed(poll, 1000);
        }

        private void start() {
            if (closed) return;
            try { Control.startGameRoutes(count.value()); }
            catch(IllegalArgumentException e){Toast.makeText(activity,e.getMessage(),Toast.LENGTH_SHORT).show();}
            // Dismiss only once a run truly began; otherwise keep the dialog so validation/errors stay visible.
            if (Control.gameRoutesRunning()) { dialog.dismiss(); }
            else poll();
        }

        private void stop() {
            if (closed) return;
            Control.stopGameRoutes();
            Toast.makeText(activity, "Route automation stopped.", Toast.LENGTH_SHORT).show();
            poll();
        }

        void close() {
            if (closed) return;
            closed = true;
            main.removeCallbacksAndMessages(null);
            Control.setGameRoutesPlanning(false);
        }
    }

    /** Reads the native snapshot into a short, readable nearby list; never throws on bad data. */
    private static String describeNearby(String snapshot) {
        if (snapshot == null || snapshot.isEmpty()) return "No Routes loaded yet. Move around in-game to discover some.";
        try {
            JSONArray routes = new JSONObject(snapshot).optJSONArray("routes");
            if (routes == null || routes.length() == 0) return "No Routes loaded yet. Move around in-game to discover some.";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < routes.length() && i < 8; i++) {
                JSONObject r = routes.optJSONObject(i);
                if (r == null) continue;
                sb.append("• ").append(r.optString("name", r.optString("id", "Route")));
                double meters = r.optDouble("distanceMeters", 0);
                if (meters > 0) sb.append(String.format(Locale.US, " — %.0f m", meters));
                if (r.optBoolean("reversible")) sb.append(" (reversible)");
                sb.append('\n');
            }
            return sb.length() == 0 ? "No Routes loaded yet." : sb.toString().trim();
        } catch (org.json.JSONException bad) { return "Nearby Routes are unavailable right now."; }
    }

}
