package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** "Medal planner": every medal, the one nearest to its next step first, and the task that helps with it. */
public final class MedalsDialog {
    private MedalsDialog() {}

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
        TextView status = new TextView(ui); body.addView(status);
        Button again = new Button(ui); again.setAllCaps(false); again.setText("Read again"); body.addView(again);
        LinearLayout list = new LinearLayout(ui); list.setOrientation(LinearLayout.VERTICAL); list.setTag(TaskForm.OWN); body.addView(list);
        ScrollView scroll = new ScrollView(ui); scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Medal planner").setView(scroll).setPositiveButton("Close", null).create();
        again.setOnClickListener(v -> TrainerProgress.read());
        final MedalPlan[] listed = {null};
        Handler main = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() { public void run() {
            if (!dialog.isShowing()) return;
            MedalPlan plan = TrainerProgress.plan(); boolean reading = TrainerProgress.reading(); String problem = TrainerProgress.problem();
            put(status, reading ? "Reading your medals…" : !problem.isEmpty() ? problem : plan == null ? "Tap Read again." : plan.done() + " of " + plan.medals.size() + " medals finished");
            again.setEnabled(!reading);
            if (plan != listed[0]) { listed[0] = plan; fill(activity, ui, list, plan, dialog); }
            main.postDelayed(this, 300);
        } };
        DialogLifecycle.bind(activity, dialog, () -> main.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d -> {
            Theme.style(body); TaskForm.dress(body, "Medal planner", status, again); Theme.chrome(dialog); Theme.card(dialog);
            TrainerProgress.read(); tick.run();
        });
        dialog.show();
    }

    private static void fill(Activity activity, Context ui, LinearLayout list, MedalPlan plan, AlertDialog owner) {
        list.removeAllViews();
        if (plan == null) return;
        boolean finished = false;
        heading(ui, list, "Nearest first");
        for (MedalPlan.Medal m : plan.medals) {
            if (m.done() && !finished) { finished = true; heading(ui, list, "Finished"); }
            Button row = new SettingsUi.RowButton(ui, null); row.setText(m.title + ": " + m.step()); list.addView(row);
            row.setOnClickListener(v -> details(activity, m, owner));
        }
        Theme.style(list);
        int at = 0;
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            if (!(v instanceof SettingsUi.RowButton)) { SettingsUi.asSubhead((TextView) v, Hue.KEEP); continue; }
            MedalPlan.Medal m = plan.medals.get(at++);
            SettingRows.option(ui, (TextView) v, icon(m.help), Hue.KEEP, false); SettingsUi.setHint((TextView) v, m.line());
        }
    }
    private static void heading(Context ui, LinearLayout list, String text) { TextView t = new TextView(ui); t.setText(text); list.addView(t); }
    private static String icon(MedalPlan.Help help) {
        switch (help) {
            case AUTOPILOT: case HUNTER: return "ball";
            case WALK: return "walk";
            case OTHER: return "sparkle";
            default: return "play";
        }
    }

    private static void details(Activity activity, MedalPlan.Medal m, AlertDialog owner) {
        StringBuilder text = new StringBuilder(m.line());
        for (int i = 0; i < m.goals.length; i++)
            text.append(i == 0 ? "\n\n" : "\n").append(m.goals.length == MedalPlan.RANKS.length - 1 ? MedalPlan.RANKS[i + 1] : "Step " + (i + 1)).append(": ").append(MedalPlan.number(m.goals[i])).append(i < m.rank ? " ✓" : "");
        if (!m.done()) text.append(m.help == MedalPlan.Help.OTHER ? "\n\nPGRazor has no task for this medal." : "\n\nThis helps: " + m.help.label + ".");
        AlertDialog.Builder b = new AlertDialog.Builder(Theme.wrap(activity)).setTitle(m.title).setMessage(text).setNegativeButton("Close", null);
        Runnable open = m.done() ? null : opener(activity, m.help);
        if (open != null) b.setPositiveButton("Open " + m.help.label, (d, w) -> { owner.dismiss(); open.run(); });
        AlertDialog d = b.create();
        DialogLifecycle.bind(activity, d, null);
        d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
        d.show();
    }
    /** Opens the task's own dialog; nothing starts by itself. Null when it has none. */
    private static Runnable opener(Activity a, MedalPlan.Help help) {
        switch (help) {
            case RAID: return () -> AutoRaidDialog.show(a);
            case GYM: return () -> AutoGymDialog.show(a);
            case ROCKET: return () -> AutoRocketDialog.show(a);
            case MAX: return () -> AutoMaxDialog.show(a);
            case GIFTS: return () -> GiftBatchDialog.show(a);
            case EVOLVE: return () -> BatchEvolutionSettings.show(a);
            case TRADE: return () -> TradeDialog.show(a);
            case DAILIES: return () -> EzDailiesDialog.show(a);
            case TRAINING: return () -> TrainingDialog.show(a);
            case HUNTER: return () -> HunterDialog.show(a);
            default: return null;
        }
    }
    private static void put(TextView v, String text) { if (!android.text.TextUtils.equals(v.getText(), text)) v.setText(text); }
}
