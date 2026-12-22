package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** "Training battles" in Automation: the Team Leader battle of EZ Button Dailies, as many times as wanted ({@link EzDailies#startTraining}). */
final class TrainingDialog {
    private TrainingDialog() {}

    static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView status = new TextView(ui); body.addView(status);
        TextView about = new TextView(ui);
        about.setText("Fights a Team Leader with the last team you used. Wins count for the Ace Trainer medal. No other player takes part, and your Pokémon keep their HP. The game gives a reward for the first win of each day only.");
        body.addView(about);
        Stepper battles = Stepper.add(body, "Number of battles", EzDailies.BATTLES_MIN, EzDailies.BATTLES_MAX);
        battles.set(EzDailies.battles()); battles.onChange(EzDailies::setBattles);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);

        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Training battles").setView(scroll).setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean training = EzDailies.training();
            status.setText(EzDailies.running() && !training ? "EZ Button Dailies runs" : EzDailies.trainingStatus());
            SettingsUi.enabled(battles, !training); start.setEnabled(!EzDailies.running()); stop.setEnabled(training);
        };
        Runnable refresh = new Runnable() {
            public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } }
        };
        start.setOnClickListener(v -> {
            try { EzDailies.startTraining(); }
            catch (IllegalArgumentException | IllegalStateException refused) { Toast.makeText(activity, refused.getMessage(), Toast.LENGTH_SHORT).show(); }
            update.run();
        });
        stop.setOnClickListener(v -> { EzDailies.stop(); update.run(); });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            Theme.style(body); TaskForm.dress(body, "Training battles", status, start, stop); Theme.chrome(dialog); Theme.card(dialog);
            handler.post(refresh);
        });
        dialog.show();
    }
}
