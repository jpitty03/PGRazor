package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * "EZ Button Dailies": the daily tasks with a check box each and the last result under it, and one
 * Start button that runs the checked ones in turn ({@link EzDailies}). The choice is saved. Chrome
 * follows {@link MapTheme}; the visible dialog refreshes once a second through {@link DialogLifecycle}.
 */
public final class EzDailiesDialog {
    private EzDailiesDialog() {}

    private static final String[] ABOUT = {
        "Claims the Shop's free box. Never buys anything that costs coins or money.",
        "Sends gifts to friends, then opens the ones you've received.",
        "Treats, play and a snapshot, while today's hearts are open. Takes the Smeargle photobomb if offered. Cycling swaps in each tagged buddy, then your buddy comes back.",
        "Mega Evolves every rested Mega that's free right now, except those already at Max Level. The last one stays active.",
        "Collects the daily Raid Pass from the nearest raid, without spinning the gym.",
        "Claims one completed field research task for today's stamp. Other tasks stay banked.",
        "Walks the nearest Route once. Takes a while.",
        "Battles a Team Leader once for the daily training reward.",
        "Uses today's Daily Adventure Incense and walks while it lasts. Skipped if it's used up.",
    };

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = MapTheme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = MapTheme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);

        TextView description = new TextView(ui);
        description.setText("Runs the checked dailies one after another. Ones already done today are skipped, unless only those are checked.");
        body.addView(description);

        EzDailies.Step[] steps = EzDailies.Step.values();
        CheckBox[] boxes = new CheckBox[steps.length];
        TextView[] lines = new TextView[steps.length];
        int saved = EzDailies.steps();
        CheckBox cycle = new CheckBox(ui); Button tag = new Button(ui);
        for (EzDailies.Step step : EzDailies.ORDER) {
            CheckBox box = new CheckBox(ui); box.setText(step.label); box.setChecked((saved & (1 << step.ordinal())) != 0);
            body.addView(box); boxes[step.ordinal()] = box;
            TextView line = new TextView(ui); line.setTextSize(12); line.setPadding(MapTheme.dp(ui, 32), 0, 0, MapTheme.dp(ui, 4));
            body.addView(line); lines[step.ordinal()] = line;
            if (step == EzDailies.Step.BUDDY) {
                // Buddy hearts for each tagged Pokémon in turn, swapped in without the swap screen.
                LinearLayout.LayoutParams indent = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                indent.leftMargin = MapTheme.dp(ui, 32);
                cycle.setText("Cycle tagged buddies (max 20 swaps)"); cycle.setChecked(EzDailies.buddyCycle());
                cycle.setOnCheckedChangeListener((b, on) -> EzDailies.setBuddyCycle(on));
                body.addView(cycle, indent);
                tag.setAllCaps(false); tag.setText("Buddy tag: #" + EzDailies.buddyTag());
                tag.setOnClickListener(v -> editTag(activity, tag));
                body.addView(tag, new LinearLayout.LayoutParams(indent));
            }
        }

        TextView status = new TextView(ui); status.setPadding(0, MapTheme.dp(ui, 8), 0, 0); body.addView(status);
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);

        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("EZ Button Dailies").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean busy = EzDailies.running();
            for (EzDailies.Step step : steps) {
                SettingsUi.enabled(boxes[step.ordinal()], !busy);
                String result = EzDailies.result(step);
                lines[step.ordinal()].setText(result.isEmpty() ? ABOUT[step.ordinal()] : result);
            }
            SettingsUi.enabled(cycle, !busy); SettingsUi.enabled(tag, !busy && EzDailies.buddyCycle());
            start.setEnabled(!busy); stop.setEnabled(busy);
            status.setText(EzDailies.status());
        };
        Runnable refresh = new Runnable() {
            public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } }
        };
        start.setOnClickListener(v -> {
            int mask = 0;
            for (EzDailies.Step step : steps) if (boxes[step.ordinal()].isChecked()) mask |= 1 << step.ordinal();
            try { EzDailies.start(mask); }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { EzDailies.stop(); update.run(); });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            MapTheme.style(body); MapTheme.styleButtons(dialog);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
            handler.post(refresh);
        });
        dialog.show();
    }

    /** Asks for the buddy tag; a refused one keeps the dialog open and says why. */
    private static void editTag(Activity activity, Button row) {
        Context ui = MapTheme.wrap(activity);
        EditText edit = new EditText(ui); edit.setSingleLine(true); edit.setText("#" + EzDailies.buddyTag());
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS); edit.setSelection(edit.length());
        AlertDialog d = new AlertDialog.Builder(ui).setTitle("Buddy tag").setView(edit)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> {
            MapTheme.style(edit); MapTheme.styleButtons(d);
            d.getWindow().setBackgroundDrawable(new ColorDrawable(MapTheme.surface()));
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                try { EzDailies.setBuddyTag(edit.getText().toString()); row.setText("Buddy tag: #" + EzDailies.buddyTag()); d.dismiss(); }
                catch (IllegalArgumentException refused) { edit.setError(refused.getMessage()); }
            });
        });
        d.show();
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not start." : message, Toast.LENGTH_SHORT).show();
    }
}
