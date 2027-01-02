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
import java.util.function.IntConsumer;

/**
 * "EZ Button Dailies": the daily tasks with a check box each and the last result under it, and one
 * Start button that runs the checked ones in turn ({@link EzDailies}). The choice is saved. Chrome
 * follows {@link Theme}; the visible dialog refreshes once a second through {@link DialogLifecycle}.
 */
public final class EzDailiesDialog {
    private EzDailiesDialog() {}

    private static final String[] ABOUT = {
        "Claims the Shop's free box. Never buys anything that costs coins or money.",
        "Sends gifts to friends, then opens the ones you've received.",
        "Treats, play and a snapshot, while today's hearts are open. Takes the Smeargle photobomb if offered. Optional background battle hearts require the buddy on the map. Cycling swaps in each tagged buddy, then your buddy comes back.",
        "Mega Evolves each rested Pokémon for zero energy. The last one stays active.",
        "Collects the daily Raid Pass from the nearest raid, without spinning the gym.",
        "Claims one completed field research task for today's stamp. Other tasks stay banked.",
        "Walks the nearest Route once. Takes a while.",
        "Train against a Team Leader. Fast mode runs in the background. Extra battles do not increase the daily reward limit.",
        "Finishes the last Route even if the incense ends first. Follows your heading while looking for a Route or when Routes are off.",
    };

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);

        TextView description = new TextView(ui);
        description.setText("Runs the checked dailies one after another. Ones already done today are skipped, unless only those are checked.");
        body.addView(description);

        EzDailies.Step[] steps = EzDailies.Step.values();
        CheckBox[] boxes = new CheckBox[steps.length];
        TextView[] lines = new TextView[steps.length];
        int saved = EzDailies.steps();
        CheckBox cycle = new CheckBox(ui), buddyBattle = new CheckBox(ui), leaderFast = new CheckBox(ui), bird = new CheckBox(ui); Button tag = new Button(ui);
        Button pass = new Button(ui);
        Button battles = new Button(ui);
        Button heading = IncenseHeadingPicker.button(activity, ui);
        CheckBox routes = IncenseHeadingPicker.routes(ui, heading);
        CheckBox maxMegas = new CheckBox(ui);
        for (EzDailies.Step step : EzDailies.ORDER) {
            CheckBox box = new CheckBox(ui); box.setText(step.label); box.setChecked((saved & (1 << step.ordinal())) != 0);
            body.addView(box); boxes[step.ordinal()] = box;
            TextView line = new TextView(ui); line.setTextSize(12); line.setPadding(Theme.dp(ui, 32), 0, 0, Theme.dp(ui, 4));
            body.addView(line); lines[step.ordinal()] = line;
            if (step == EzDailies.Step.BUDDY) {
                // Buddy hearts for each tagged Pokémon in turn, swapped in without the swap screen.
                LinearLayout.LayoutParams indent = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                indent.leftMargin = Theme.dp(ui, 32);
                buddyBattle.setText("Battle hearts (background)"); buddyBattle.setChecked(EzDailies.buddyBattle());
                buddyBattle.setOnCheckedChangeListener((b, on) -> EzDailies.setBuddyBattle(on));
                box.setOnCheckedChangeListener((b, on) -> SettingsUi.enabled(buddyBattle, on && !EzDailies.running()));
                body.addView(buddyBattle, indent);
                cycle.setText("Cycle tagged buddies (max 20 swaps)"); cycle.setChecked(EzDailies.buddyCycle());
                cycle.setOnCheckedChangeListener((b, on) -> EzDailies.setBuddyCycle(on));
                body.addView(cycle, new LinearLayout.LayoutParams(indent));
                tag.setAllCaps(false); tag.setText("Buddy tag: #" + EzDailies.buddyTag());
                tag.setOnClickListener(v -> editTag(activity, tag));
                body.addView(tag, new LinearLayout.LayoutParams(indent));
            }
            if (step == EzDailies.Step.LEADER) {
                LinearLayout.LayoutParams indent = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                indent.leftMargin = Theme.dp(ui, 32);
                battles.setAllCaps(false);
                battles.setText(battlesLabel());
                battles.setOnClickListener(v -> editNumber(activity, "Battles per run",
                    "Choose 1–" + EzDailies.MAX_LEADER_BATTLES + " Team Leader battles per account. Buddy heart battles are separate.",
                    EzDailies.leaderBattles(), 1, EzDailies.MAX_LEADER_BATTLES, n -> {
                        EzDailies.setLeaderBattles(n);
                        battles.setText(battlesLabel());
                    }));
                body.addView(battles, new LinearLayout.LayoutParams(indent));
                leaderFast.setText("Fast background training"); leaderFast.setChecked(EzDailies.leaderFast());
                leaderFast.setOnCheckedChangeListener((b, on) -> EzDailies.setLeaderFast(on));
                box.setOnCheckedChangeListener((b, on) -> {
                    boolean editable = on && !EzDailies.running() && !MultiAccount.running();
                    SettingsUi.enabled(battles, editable);
                    SettingsUi.enabled(leaderFast, editable);
                });
                body.addView(leaderFast, indent);
            }
            if (step == EzDailies.Step.MEGA) {
                LinearLayout.LayoutParams indent = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                indent.leftMargin = Theme.dp(ui, 32);
                maxMegas.setText("Include Max Level Megas");
                maxMegas.setChecked(EzDailies.includeMaxMegas());
                maxMegas.setOnCheckedChangeListener((b, on) -> EzDailies.setIncludeMaxMegas(on));
                box.setOnCheckedChangeListener((b, on) -> SettingsUi.enabled(maxMegas, on && !EzDailies.running()));
                body.addView(maxMegas, indent);
            }
            if (step == EzDailies.Step.RAID) {
                LinearLayout.LayoutParams indent = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                indent.leftMargin = Theme.dp(ui, 32);
                pass.setAllCaps(false);
                pass.setText(passLabel());
                pass.setOnClickListener(v -> editNumber(activity, "Max walk for free pass",
                    "If the nearest raid is out of range, walk to its gym and try once more. Dailies continue from there. Enter 1–5,000 metres or 0 to stay put.",
                    EzDailies.passMeters(), 0, EzDailies.MAX_PASS_METERS, n -> {
                        EzDailies.setPassMeters(n);
                        pass.setText(passLabel());
                    }));
                box.setOnCheckedChangeListener((b, on) -> SettingsUi.enabled(pass, on && !EzDailies.running()));
                body.addView(pass, indent);
            }
            if (step == EzDailies.Step.INCENSE) {
                LinearLayout.LayoutParams indent = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                indent.leftMargin = Theme.dp(ui, 32);
                body.addView(routes, new LinearLayout.LayoutParams(indent));
                body.addView(heading, new LinearLayout.LayoutParams(indent));
                box.setOnCheckedChangeListener((b, on) -> IncenseHeadingPicker.refresh(routes, heading, on && !EzDailies.running() && !MultiAccount.running()));
                // Off: pause for a manual catch, then resume the remaining walk.
                bird.setText("Auto-catch Galarian birds with Auto Throw"); bird.setChecked(Control.incenseBirdAuto());
                bird.setOnCheckedChangeListener((b, on) -> Control.setIncenseBirdAuto(on));
                body.addView(bird, indent);
            }
        }

        TextView status = new TextView(ui); status.setPadding(0, Theme.dp(ui, 8), 0, 0); body.addView(status);
        final MultiAccountUi multi = MultiAccountUi.add(activity, body, MultiAccount.Kind.DAILIES);
        Button reorder = new Button(ui); reorder.setAllCaps(false); reorder.setText("Reorder & start"); body.addView(reorder);
        reorder.setOnClickListener(v -> order(activity, boxes));
        Button start = new Button(ui); start.setAllCaps(false); start.setText("Start"); body.addView(start);
        Button stop = new Button(ui); stop.setAllCaps(false); stop.setText("Stop"); body.addView(stop);
        // Clears only PGRazor's local record of today's dailies; distinct from Stop, and never the game.
        Button reset = new Button(ui); reset.setAllCaps(false); reset.setText("Reset today's record"); body.addView(reset);

        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = Theme.builder(ui).setTitle("EZ Button Dailies").setView(scroll)
            .setPositiveButton("Close", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable update = () -> {
            boolean busy = EzDailies.running() || multi.running();
            multi.refresh(busy);
            for (EzDailies.Step step : steps) {
                SettingsUi.enabled(boxes[step.ordinal()], !busy);
                String result = EzDailies.result(step);
                lines[step.ordinal()].setText(result.isEmpty() ? ABOUT[step.ordinal()] : result);
            }
            SettingsUi.enabled(buddyBattle, !busy && boxes[EzDailies.Step.BUDDY.ordinal()].isChecked());
            SettingsUi.enabled(cycle, !busy); SettingsUi.enabled(tag, !busy && EzDailies.buddyCycle());
            boolean training = !busy && boxes[EzDailies.Step.LEADER.ordinal()].isChecked();
            battles.setText(battlesLabel());
            SettingsUi.enabled(battles, training);
            SettingsUi.enabled(leaderFast, training);
            IncenseHeadingPicker.refresh(routes, heading, !busy && boxes[EzDailies.Step.INCENSE.ordinal()].isChecked());
            SettingsUi.enabled(bird, !busy);
            SettingsUi.enabled(maxMegas, !busy && boxes[EzDailies.Step.MEGA.ordinal()].isChecked());
            SettingsUi.enabled(pass, !busy && boxes[EzDailies.Step.RAID.ordinal()].isChecked());
            boolean standalone = EzDailies.standaloneIncenseRunning();
            reorder.setVisibility(MultiAccount.switchedOn(MultiAccount.Kind.DAILIES) ? android.view.View.GONE : android.view.View.VISIBLE);
            reorder.setEnabled(!busy);
            start.setEnabled(!busy); stop.setEnabled(busy && !standalone);
            reset.setEnabled(!busy && EzDailies.canResetProgress());
            status.setText(standalone ? "Daily Incense Session is running." : multi.status(EzDailies.status()));
        };
        Runnable refresh = new Runnable() {
            public void run() { if (dialog.isShowing()) { update.run(); handler.postDelayed(this, 1000); } }
        };
        start.setOnClickListener(v -> {
            int mask = 0;
            for (EzDailies.Step step : steps) if (boxes[step.ordinal()].isChecked()) mask |= 1 << step.ordinal();
            final int steps0 = mask;
            try {
                if ((mask & EzDailies.ALL) == 0) throw new IllegalArgumentException("Choose at least one daily.");
                multi.start(MultiAccount.dailies(mask), () -> EzDailies.start(steps0));
            }
            catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            update.run();
        });
        stop.setOnClickListener(v -> { multi.stop(EzDailies::stop); update.run(); });
        reset.setOnClickListener(v -> confirmReset(activity, update));
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d -> {
            Theme.style(body); Theme.chrome(dialog);
            Theme.card(dialog);
            handler.post(refresh);
        });
        dialog.show();
    }

    /** Confirms a local-only reset, making clear it does not touch the game's own daily state. */
    private static void confirmReset(Activity activity, Runnable update) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        AlertDialog d = new AlertDialog.Builder(ui).setTitle("Reset today's record")
            .setMessage("Clear today's progress for this account in PGRazor? You can run the tasks again. Daily limits and rewards in the game stay the same.")
            .setPositiveButton("Reset", (x, w) -> { EzDailies.resetProgress(); update.run(); })
            .setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
        d.show();
    }

    /** Asks for the buddy tag; a refused one keeps the dialog open and says why. */
    private static void editTag(Activity activity, Button row) {
        Context ui = Theme.wrap(activity);
        EditText edit = new EditText(ui); edit.setSingleLine(true); edit.setText("#" + EzDailies.buddyTag());
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS); edit.setSelection(edit.length());
        AlertDialog d = Theme.builder(ui).setTitle("Buddy tag").setView(edit)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> {
            Theme.style(edit); Theme.chrome(d);
            Theme.card(d);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                try { EzDailies.setBuddyTag(edit.getText().toString()); row.setText("Buddy tag: #" + EzDailies.buddyTag()); d.dismiss(); }
                catch (IllegalArgumentException refused) { edit.setError(refused.getMessage()); }
            });
        });
        d.show();
    }

    private static String passLabel() {
        int meters = EzDailies.passMeters();
        return "Max walk for free pass: " + (meters == 0 ? "Off" : meters + " m");
    }

    private static String battlesLabel() {
        return "Battles per run: " + EzDailies.displayedLeaderBattles();
    }

    private static void editNumber(Activity activity, String title, String message, int current, int min, int max, IntConsumer save) {
        Context ui = Theme.wrap(activity);
        EditText edit = new EditText(ui);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        edit.setHint(min + "–" + max);
        edit.setText(Integer.toString(current));
        edit.selectAll();
        AlertDialog dialog = Theme.builder(ui).setTitle(title).setMessage(message)
            .setView(edit).setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, dialog, null);
        dialog.setOnShowListener(d -> {
            Theme.style(edit); Theme.chrome(dialog); Theme.card(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    save.accept(Integer.parseInt(edit.getText().toString().trim()));
                    dialog.dismiss();
                } catch (IllegalArgumentException invalid) {
                    edit.setError("Enter a whole number from " + min + " to " + max);
                }
            });
        });
        dialog.show();
    }

    private static void toast(Activity activity, String message) {
        Toast.makeText(activity, message == null || message.isEmpty() ? "Could not start." : message, Toast.LENGTH_SHORT).show();
    }

    private static void order(Activity activity, CheckBox[] boxes) {
        Context ui = Theme.wrap(activity);
        java.util.ArrayList<EzDailies.Step> tasks = new java.util.ArrayList<>();
        int selected = 0;
        for (EzDailies.Step step : EzDailies.ORDER) if (boxes[step.ordinal()].isChecked()) {
            tasks.add(step); selected |= step.bit();
        }
        if (tasks.isEmpty()) { toast(activity, "Choose at least one daily."); return; }
        final int mask = selected;
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 12); body.setPadding(pad, pad, pad, pad);
        TextView note = new TextView(ui); note.setText("Tap a task to move it up one place. Incense stays last. This order applies once.");
        body.addView(note);
        Button[] rows = new Button[tasks.size()];
        Runnable update = () -> {
            for (int i = 0; i < rows.length; i++) {
                EzDailies.Step step = tasks.get(i);
                boolean up = i > 0 && step != EzDailies.Step.INCENSE;
                rows[i].setEnabled(up);
                rows[i].setText((i + 1) + ". " + step.label + (up ? "  ↑" : ""));
            }
        };
        for (int i = 0; i < rows.length; i++) {
            final int index = i;
            rows[i] = new Button(ui); rows[i].setAllCaps(false);
            rows[i].setOnClickListener(v -> { java.util.Collections.swap(tasks, index, index - 1); update.run(); });
            body.addView(rows[i]);
        }
        update.run();
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog d = Theme.builder(ui).setTitle("Run order").setView(scroll)
            .setPositiveButton("Start", (dialog, which) -> {
                if (MultiAccount.switchedOn(MultiAccount.Kind.DAILIES)) { toast(activity, "Custom order is for a single account."); return; }
                try { EzDailies.startOrdered(mask, tasks.toArray(new EzDailies.Step[0])); }
                catch (IllegalArgumentException | IllegalStateException refused) { toast(activity, refused.getMessage()); }
            }).setNegativeButton("Cancel", null).create();
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> { Theme.style(body); Theme.chrome(d); Theme.card(d); });
        d.show();
    }
}
