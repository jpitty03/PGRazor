package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** "Daily plan": the steps, their time limits, and the optional start time. */
final class DayPlanDialog {
    private DayPlanDialog() {}

    static void show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new Screen(activity).open();
    }

    private static final class Screen {
        private final Activity activity;
        private final Context ui;
        private final DayPlan plan;
        private LinearLayout list;
        private TextView status;
        private Button start, stop, add, time;
        private String listed;

        Screen(Activity activity) { this.activity = activity; ui = Theme.wrap(activity); plan = DayPlanner.plan(activity); }

        void open() {
            LinearLayout body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
            int pad = Theme.dp(ui, 16); body.setPadding(pad, pad, pad, pad);
            status = new TextView(ui); body.addView(status);
            start = action(body, "Start"); stop = action(body, "Stop");
            TextView heading = new TextView(ui); heading.setText("Steps"); heading.setTypeface(Theme.medium(), android.graphics.Typeface.BOLD); body.addView(heading);
            list = new LinearLayout(ui); list.setOrientation(LinearLayout.VERTICAL); list.setTag(TaskForm.OWN); body.addView(list);
            add = row(body, "Add a step"); time = row(body, "");
            TextView help = new TextView(ui); body.addView(help);
            help.setText("Each step runs with the settings of its own task. The next step starts when a task ends, cannot start, or reaches its time limit. "
                + "The daily start needs the game open on the map. It also starts up to 2 hours late, and only when no other task runs.");
            add.setOnClickListener(v -> add());
            time.setOnClickListener(v -> time());
            start.setOnClickListener(v -> {
                try { DayPlanner.start(activity); } catch (IllegalStateException refused) { toast(refused.getMessage()); }
                update();
            });
            stop.setOnClickListener(v -> { DayPlanner.stop(); update(); });
            update();
            ScrollView scroll = new ScrollView(ui); scroll.addView(body);
            AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Daily plan").setView(scroll).setPositiveButton("Close", null).create();
            Handler main = new Handler(Looper.getMainLooper());
            Runnable tick = new Runnable() { public void run() { if (dialog.isShowing()) { update(); main.postDelayed(this, 500); } } };
            DialogLifecycle.bind(activity, dialog, () -> main.removeCallbacksAndMessages(null));
            dialog.setOnShowListener(d -> {
                Theme.style(body); TaskForm.dress(body, "Daily plan", status, start, stop); Theme.chrome(dialog); Theme.card(dialog);
                listed = null; tick.run();
            });
            dialog.show();
        }

        private void update() {
            boolean busy = DayPlanner.running();
            String text = DayPlanner.status(); put(status, text.isEmpty() ? "Runs your tasks one after another." : text);
            start.setEnabled(!busy && !plan.steps.isEmpty()); stop.setEnabled(busy);
            boolean more = !busy && plan.steps.size() < DayPlan.MAX_STEPS;
            if (add.isEnabled() != more) SettingsUi.enabled(add, more);
            put(time, "Start every day: " + (plan.startAt == DayPlan.OFF ? "Off" : DayPlan.clock(plan.startAt)));
            DayPlan.Run run = DayPlanner.run();
            // The results belong to the steps of the run; a changed plan no longer shows them.
            boolean same = run != null && same(run.steps, plan.steps);
            List<String> lines = new ArrayList<>();
            for (int i = 0; i < plan.steps.size(); i++) {
                DayPlan.Step s = plan.steps.get(i);
                String state = !same ? "" : i < run.results.size() ? run.results.get(i) : busy && i == run.index() ? "Now" : "";
                lines.add((i + 1) + ". " + s.job.label + "\n" + (state.isEmpty() ? about(s) : state));
            }
            String key = busy + "|" + lines;
            if (key.equals(listed)) return;
            listed = key; list.removeAllViews();
            for (int i = 0; i < lines.size(); i++) {
                int at = i; DayPlan.Step s = plan.steps.get(i);
                Button b = row(list, lines.get(i)); b.setOnClickListener(v -> edit(at));
                Theme.style(b); SettingRows.option(ui, b, RunningTasks.icon(s.job.label), Hue.AUTO, false);
                int cut = lines.get(i).indexOf('\n'); b.setText(lines.get(i).substring(0, cut)); SettingsUi.setHint(b, lines.get(i).substring(cut + 1));
                if (busy) SettingsUi.enabled(b, false);
            }
        }
        private String about(DayPlan.Step s) {
            String limit = s.job == DayPlan.Job.AUTOPILOT ? "For " + span(s.minutes) : "At most " + span(s.minutes);
            return s.job == DayPlan.Job.TOUR ? tour(s) + " · " + limit : limit;
        }
        private String tour(DayPlan.Step s) {
            StampRallyData t = StampRallyStore.get(activity).find(s.tour);
            return t == null ? "No tour chosen" : t.name();
        }
        private static boolean same(List<DayPlan.Step> a, List<DayPlan.Step> b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) if (a.get(i).job != b.get(i).job) return false;
            return true;
        }

        private void add() {
            DayPlan.Job[] jobs = DayPlan.Job.values(); String[] labels = new String[jobs.length];
            for (int i = 0; i < jobs.length; i++) labels[i] = jobs[i].label;
            pick("Add a step", labels, i -> {
                if (jobs[i] == DayPlan.Job.TOUR) { tours(id -> { plan.steps.add(new DayPlan.Step(jobs[i], 60, id)); saved(); }); return; }
                plan.steps.add(new DayPlan.Step(jobs[i], jobs[i] == DayPlan.Job.GIFTS ? 20 : 60, "")); saved();
            });
        }
        private void tours(java.util.function.Consumer<String> done) {
            List<StampRallyData> all = StampRallyStore.get(activity).list();
            if (all.isEmpty()) { toast("Import a tour in PokéStop Tour first."); return; }
            String[] labels = new String[all.size()];
            for (int i = 0; i < labels.length; i++) labels[i] = all.get(i).name();
            pick("Choose a tour", labels, i -> done.accept(all.get(i).id));
        }
        private void edit(int at) {
            DayPlan.Step s = plan.steps.get(at);
            List<String> labels = new ArrayList<>(); List<Runnable> actions = new ArrayList<>();
            labels.add("Time limit: " + span(s.minutes)); actions.add(() -> limit(s));
            if (s.job == DayPlan.Job.TOUR) { labels.add("Choose the tour"); actions.add(() -> tours(id -> { s.tour = id; saved(); })); }
            if (at > 0) { labels.add("Move up"); actions.add(() -> { Collections.swap(plan.steps, at, at - 1); saved(); }); }
            if (at < plan.steps.size() - 1) { labels.add("Move down"); actions.add(() -> { Collections.swap(plan.steps, at, at + 1); saved(); }); }
            labels.add("Remove"); actions.add(() -> { plan.steps.remove(at); saved(); });
            pick(s.job.label, labels.toArray(new String[0]), i -> actions.get(i).run());
        }
        private void limit(DayPlan.Step s) {
            String[] labels = new String[DayPlan.LIMITS.length];
            for (int i = 0; i < labels.length; i++) labels[i] = span(DayPlan.LIMITS[i]);
            pick("Time limit", labels, i -> { s.minutes = DayPlan.LIMITS[i]; saved(); });
        }
        private void time() {
            int at = plan.startAt == DayPlan.OFF ? 9 * 60 : plan.startAt;
            TimePickerDialog d = new TimePickerDialog(ui, (v, h, m) -> {
                plan.startAt(h * 60 + m, DayPlanner.today(), DayPlanner.minute()); saved();
                toast(plan.lastDay.isEmpty() ? "Starts today at " + DayPlan.clock(plan.startAt) : "Starts tomorrow at " + DayPlan.clock(plan.startAt));
            }, at / 60, at % 60, android.text.format.DateFormat.is24HourFormat(activity));
            if (plan.startAt != DayPlan.OFF) d.setButton(AlertDialog.BUTTON_NEUTRAL, "Turn off", (x, w) -> { plan.startAt(DayPlan.OFF, "", 0); saved(); });
            DialogLifecycle.bind(activity, d, null);
            d.show();
        }

        private void saved() { DayPlanner.save(activity); listed = null; update(); }
        private void pick(String title, String[] labels, java.util.function.IntConsumer pick) {
            AlertDialog d = new AlertDialog.Builder(ui).setTitle(title).setNegativeButton("Cancel", null).create();
            ChoiceList.attach(d, labels, pick::accept);
            DialogLifecycle.bind(activity, d, null);
            d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
            d.show();
        }
        private void toast(String text) { Toast.makeText(activity, text, Toast.LENGTH_SHORT).show(); }
    }

    static String span(int minutes) { return minutes < 60 ? minutes + " min" : minutes % 60 == 0 ? minutes / 60 + " h" : minutes / 60 + " h " + minutes % 60 + " min"; }
    private static Button row(LinearLayout body, String label) { Button b = SettingsUi.button(body.getContext(), label); b.setAllCaps(false); body.addView(b); return b; }
    private static Button action(LinearLayout body, String label) { Button b = new Button(body.getContext()); b.setAllCaps(false); b.setText(label); body.addView(b); return b; }
    private static void put(TextView v, String text) { if (!android.text.TextUtils.equals(v.getText(), text)) { if (v instanceof SettingsUi.RowButton) SettingsUi.setLabel(v, text); else v.setText(text); } }
}
