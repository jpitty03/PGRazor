package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import org.json.JSONObject;

/** Auto-Raid > Latest run: the bosses caught, or those that got away, with their IVs, newest first. Updates while open. */
final class RaidCatchesDialog {
    private RaidCatchesDialog() {}

    static void show(Activity activity, JSONObject names) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context ui = Theme.wrap(activity);
        List<RaidCatches.Entry> rows = new ArrayList<>();
        LinearLayout root = new LinearLayout(ui); root.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 12); root.setPadding(pad, pad, pad, 0);
        TextView summary = new TextView(ui);
        summary.setPadding(0, 0, 0, pad);
        root.addView(summary);
        Button caught = tab(ui), away = tab(ui);
        LinearLayout tabs = new LinearLayout(ui);
        for (Button b : new Button[]{caught, away}) tabs.addView(b, new LinearLayout.LayoutParams(0, Theme.dp(ui, 44), 1));
        root.addView(tabs);
        ListView list = new ListView(ui);
        list.setDivider(null); list.setDividerHeight(0);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        LiveFeedIcons icons = new LiveFeedIcons(activity);
        DateFormat time = android.text.format.DateFormat.getTimeFormat(activity);
        BaseAdapter adapter = new BaseAdapter() {
            public int getCount() { return rows.size(); }
            public Object getItem(int i) { return rows.get(i); }
            public long getItemId(int i) { return i; }
            @Override public boolean areAllItemsEnabled() { return false; }
            @Override public boolean isEnabled(int i) { return false; }
            public View getView(int i, View old, ViewGroup parent) {
                View row = old == null ? row(ui) : old;
                bind((LinearLayout) row, rows.get(i), names, icons, time);
                return row;
            }
        };
        LinearLayout.LayoutParams fill = new LinearLayout.LayoutParams(-1, 0, 1); fill.topMargin = Theme.dp(ui, 6);
        root.addView(list, fill);
        boolean[] showAway = {false};
        String[] shown = {null};
        Runnable update = () -> {
            List<RaidCatches.Entry> all = RaidCatches.list();
            int fled = 0;
            rows.clear();
            for (RaidCatches.Entry e : all) { if (e.fled) fled++; if (e.fled == showAway[0]) rows.add(e); }
            Collections.reverse(rows);
            summary.setText(RaidCatches.summary(all));
            caught.setText("Caught (" + (all.size() - fled) + ")"); Theme.selected(caught, !showAway[0]);
            away.setText("Got away (" + fled + ")"); Theme.selected(away, showAway[0]);
            adapter.notifyDataSetChanged();
        };
        caught.setOnClickListener(v -> { showAway[0] = false; update.run(); list.setSelection(0); });
        away.setOnClickListener(v -> { showAway[0] = true; update.run(); list.setSelection(0); });
        AlertDialog dialog = Theme.builder(ui).setTitle("Latest Auto-Raid run").setView(root)
            .setPositiveButton("Done", null).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable refresh = new Runnable() {
            public void run() {
                if (!dialog.isShowing()) return;
                String now = RaidCatches.saved();
                if (!now.equals(shown[0])) { shown[0] = now; update.run(); }
                handler.postDelayed(this, 1000);
            }
        };
        dialog.setOnShowListener(d -> {
            Theme.fullScreen(dialog); Theme.style(root); Theme.chrome(dialog);
            list.setAdapter(adapter);  // after style(), which would repaint the rows
            refresh.run();
        });
        DialogLifecycle.bind(activity, dialog, () -> handler.removeCallbacks(refresh));
        dialog.show();
    }

    private static Button tab(Context c) {
        Button b = new Button(c); b.setAllCaps(false); b.setSingleLine(true);
        b.setMinHeight(0); b.setMinimumHeight(0);
        return b;
    }

    // Children: sprite, then a column of name and details, then the IVs.
    private static LinearLayout row(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Theme.dp(c, 6), 0, Theme.dp(c, 6));
        ImageView icon = new ImageView(c); icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(Theme.dp(c, 44), Theme.dp(c, 44));
        size.setMarginEnd(Theme.dp(c, 12));
        row.addView(icon, size);
        LinearLayout text = new LinearLayout(c); text.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(c); name.setTextSize(16); name.setTypeface(null, Typeface.BOLD);
        TextView detail = new TextView(c); detail.setTextSize(13);
        text.addView(name); text.addView(detail);
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
        TextView ivs = new TextView(c); ivs.setTextSize(15); ivs.setGravity(Gravity.END);
        row.addView(ivs, new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    /** The account's trainer name now, so a list from before a rename or removal still reads right. */
    private static String trainer(String account) {
        String name = AccountSwitcher.trainer(account);
        return name.isEmpty() ? "Unknown account" : name;
    }

    private static void bind(LinearLayout row, RaidCatches.Entry e, JSONObject names, LiveFeedIcons icons, DateFormat time) {
        Bitmap sprite = icons.pokemon(e.dex);
        ((ImageView) row.getChildAt(0)).setImageBitmap(sprite);
        LinearLayout text = (LinearLayout) row.getChildAt(1);
        String name = names == null ? "" : names.optString(String.valueOf(e.dex), "");
        TextView title = (TextView) text.getChildAt(0), detail = (TextView) text.getChildAt(1), ivs = (TextView) row.getChildAt(2);
        title.setText((name.isEmpty() ? "#" + e.dex : name) + (e.shiny ? " ✨" : ""));
        title.setTextColor(Theme.ink());
        detail.setText(time.format(new Date(e.at)) + (e.account.isEmpty() ? "" : " · " + trainer(e.account)) + (e.shiny ? " · Shiny" : ""));
        detail.setTextColor(Theme.muted());
        ivs.setText(e.ivs());
        ivs.setTypeface(null, e.hundo() ? Typeface.BOLD : Typeface.NORMAL);
        ivs.setTextColor(e.hundo() ? Theme.accent() : Theme.ink());
    }
}
