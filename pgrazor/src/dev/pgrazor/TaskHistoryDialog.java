package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** "Task history": what runs now and the last 50 runs, each with its time, result and gains. */
final class TaskHistoryDialog {
    private TaskHistoryDialog() {}

    static void show(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new Screen(activity).open();
    }

    private static final class Screen {
        private final Activity activity;
        private final Context ui;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Rows rows = new Rows();
        private List<TaskWatch.Run> runs = new ArrayList<>();
        private int open;
        private AlertDialog dialog;

        Screen(Activity activity) { this.activity = activity; ui = Theme.wrap(activity); }

        void open() {
            LinearLayout root = new LinearLayout(ui); root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(14), dp(4), dp(14), 0);
            TextView note = muted("The numbers are for the whole account. Tasks that run at the same time count the same catches.");
            root.addView(note);
            ListView list = new ListView(ui); list.setAdapter(rows); list.setDividerHeight(0);
            TextView empty = muted("No runs yet. A task shows here when it has run for 20 seconds.");
            empty.setGravity(Gravity.CENTER); empty.setPadding(0, dp(24), 0, dp(24));
            FrameLayout holder = new FrameLayout(ui);
            holder.addView(list, new FrameLayout.LayoutParams(-1, -1)); holder.addView(empty, new FrameLayout.LayoutParams(-1, -2));
            list.setEmptyView(empty);
            list.setOnItemClickListener((parent, view, position, id) -> { if (position < runs.size()) details(runs.get(position), position < open); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1); lp.topMargin = dp(8);
            root.addView(holder, lp);

            dialog = new AlertDialog.Builder(ui).setTitle("Task history").setView(root).setPositiveButton("Close", null).setNeutralButton("Clear", null).create();
            Runnable refresh = new Runnable() { public void run() { if (dialog.isShowing()) { render(); main.postDelayed(this, 1000); } } };
            DialogLifecycle.bind(activity, dialog, () -> main.removeCallbacksAndMessages(null));
            dialog.setOnShowListener(d -> {
                Theme.fullScreen(dialog); Theme.style(root); Theme.chrome(dialog);
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> askToClear());
                refresh.run();
            });
            dialog.show();
        }
        private void render() {
            List<TaskWatch.Run> now = TaskHistory.open(); open = now.size();
            java.util.Collections.reverse(now);
            List<TaskWatch.Run> done = TaskHistory.done(activity);
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!done.isEmpty());
            now.addAll(done); runs = now;
            rows.notifyDataSetChanged();
        }
        private void askToClear() {
            AlertDialog ask = new AlertDialog.Builder(ui).setTitle("Clear the task history?").setMessage("This removes the finished runs of this account.")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear all", (d, w) -> { TaskHistory.clear(activity); render(); }).create();
            DialogLifecycle.bind(activity, ask, null);
            ask.setOnShowListener(d -> { Theme.chrome(ask); Theme.card(ask); });
            ask.show();
        }
        private void details(TaskWatch.Run run, boolean running) {
            String rate = TaskReport.perHour(run);
            String text = when(run, running) + "\n" + run.status + "\n\n" + TaskReport.gains(run) + (rate.isEmpty() ? "" : "\n" + rate);
            AlertDialog d = new AlertDialog.Builder(ui).setTitle(run.name).setMessage(text).setPositiveButton("Close", null)
                .setNeutralButton("Copy", (x, w) -> {
                    ((ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Task report", run.name + "\n" + text));
                    Toast.makeText(activity, "Report copied", Toast.LENGTH_SHORT).show();
                }).create();
            DialogLifecycle.bind(activity, d, null);
            d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
            d.show();
        }
        private String when(TaskWatch.Run run, boolean running) {
            String time = DateFormat.getTimeFormat(activity).format(new Date(run.startedAt));
            if (!DateUtils.isToday(run.startedAt)) time = DateUtils.formatDateTime(activity, run.startedAt, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_ALL | DateUtils.FORMAT_NO_YEAR) + ", " + time;
            return (running ? "Running since " : "") + time + " · " + TaskReport.duration(run.duration());
        }

        private final class Rows extends BaseAdapter {
            public int getCount() { return runs.size(); }
            public Object getItem(int position) { return runs.get(position); }
            public long getItemId(int position) { return position; }
            public View getView(int position, View old, ViewGroup parent) {
                LinearLayout row = (LinearLayout) old;
                if (row == null) {
                    row = new LinearLayout(ui); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(2), dp(9), dp(2), dp(9));
                    LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(34), dp(34)); il.rightMargin = dp(12);
                    View icon = new View(ui); icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); row.addView(icon, il);
                    LinearLayout words = new LinearLayout(ui); words.setOrientation(LinearLayout.VERTICAL);
                    TextView name = SettingsUi.text(ui, "", (int) Theme.TYPE_BODY, Theme.ink()); name.setTypeface(Theme.medium()); words.addView(name);
                    words.addView(muted(""));
                    TextView status = muted(""); status.setMaxLines(2); status.setEllipsize(TextUtils.TruncateAt.END); words.addView(status);
                    words.addView(SettingsUi.text(ui, "", (int) Theme.TYPE_META, Theme.ink()));
                    row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
                }
                TaskWatch.Run run = runs.get(position); boolean running = position < open;
                if (!(run.name + running).equals(row.getTag())) {
                    row.setTag(run.name + running);
                    IconTile tile = new IconTile(ui, RunningTasks.icon(run.name), Hue.AUTO, 34);
                    row.getChildAt(0).setBackground(running ? tile.solid() : tile);
                }
                LinearLayout words = (LinearLayout) row.getChildAt(1);
                put(words, 0, run.name); put(words, 1, when(run, running)); put(words, 2, TaskReport.line(run.status)); put(words, 3, TaskReport.gains(run));
                return row;
            }
        }
        private static void put(LinearLayout words, int i, String text) {
            TextView v = (TextView) words.getChildAt(i);
            if (!TextUtils.equals(v.getText(), text)) { v.setText(text); v.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE); }
        }
        private TextView muted(String text) {
            TextView v = SettingsUi.text(ui, text, (int) Theme.TYPE_META, Theme.muted()); v.setTag(SettingsUi.TAG_TINT, Boolean.TRUE); return v;
        }
        private int dp(float v) { return Theme.dp(ui, v); }
    }
}
