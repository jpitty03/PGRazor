package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;

/** Every stop of one PokéStop Tour with its result, a filter for each result, and what to do with a stop. */
final class StampRallyStopsDialog {
    private StampRallyStopsDialog() {}

    static void show(Activity activity, StampRallyStore store, StampRallyData tour, Runnable changed) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        new Screen(activity, store, tour, changed).open();
    }

    private static final class Screen {
        private final Activity activity;
        private final Context ui;
        private final StampRallyStore store;
        private final StampRallyData tour;
        private final Runnable changed;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final StampRallyData.Filter[] filters = StampRallyData.Filter.values();
        private final Button[] tabs = new Button[filters.length];
        private final Rows rows = new Rows();
        private StampRallyData.Filter filter;
        private int[] stops = new int[0];
        private String shown = "", place = "";
        private TextView summary;
        private AlertDialog dialog;

        Screen(Activity activity, StampRallyStore store, StampRallyData tour, Runnable changed) {
            this.activity = activity; this.store = store; this.tour = tour; this.changed = changed;
            ui = Theme.wrap(activity);
            // The missed stops are what the list is for; without any, show everything.
            filter = tour.count(StampRallyData.MISSED) > 0 ? StampRallyData.Filter.MISSED : StampRallyData.Filter.ALL;
        }

        void open() {
            LinearLayout root = new LinearLayout(ui); root.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(14); root.setPadding(pad, dp(4), pad, 0);
            summary = SettingsUi.text(ui, "", (int) Theme.TYPE_META, Theme.muted()); summary.setTag(SettingsUi.TAG_TINT, Boolean.TRUE);
            root.addView(summary);
            LinearLayout bar = new LinearLayout(ui);
            for (int i = 0; i < filters.length; i++) {
                final StampRallyData.Filter choice = filters[i];
                Button tab = new Button(ui); tab.setAllCaps(false); tab.setMinWidth(0); tab.setMinimumWidth(0); tab.setSingleLine(true);
                tab.setOnClickListener(v -> { filter = choice; shown = ""; render(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = dp(6);
                bar.addView(tab, lp); tabs[i] = tab;
            }
            HorizontalScrollView across = new HorizontalScrollView(ui); across.setHorizontalScrollBarEnabled(false); across.addView(bar);
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, -2); ap.topMargin = dp(8); ap.bottomMargin = dp(4);
            root.addView(across, ap);

            ListView list = new ListView(ui); list.setAdapter(rows); list.setDividerHeight(0);
            TextView empty = SettingsUi.text(ui, "No stops with this result.", (int) Theme.TYPE_BODY, Theme.muted());
            empty.setTag(SettingsUi.TAG_TINT, Boolean.TRUE); empty.setGravity(Gravity.CENTER); empty.setPadding(0, dp(24), 0, dp(24));
            FrameLayout holder = new FrameLayout(ui);
            holder.addView(list, new FrameLayout.LayoutParams(-1, -1)); holder.addView(empty, new FrameLayout.LayoutParams(-1, -2));
            list.setEmptyView(empty);
            list.setOnItemClickListener((parent, view, position, id) -> { if (position >= 0 && position < stops.length) options(stops[position]); });
            root.addView(holder, new LinearLayout.LayoutParams(-1, 0, 1));

            dialog = new AlertDialog.Builder(ui).setTitle(tour.name()).setView(root).setPositiveButton("Close", null).create();
            Runnable refresh = new Runnable() { public void run() { if (dialog.isShowing()) { render(); main.postDelayed(this, 1000); } } };
            DialogLifecycle.bind(activity, dialog, () -> { main.removeCallbacksAndMessages(null); changed.run(); });
            dialog.setOnShowListener(d -> { Theme.fullScreen(dialog); Theme.style(root); Theme.chrome(dialog); refresh.run(); });
            dialog.show();
        }

        /** Runs each second, so a running tour's results appear and distances follow the location. Draws only a change. */
        private void render() {
            // 4 decimals are about 10 m; idle steps under that need no redraw.
            String here = Control.locationKnown() ? String.format(Locale.US, "%.4f,%.4f", Control.currentLatitude(), Control.currentLongitude()) : "";
            String now = tour.statesText() + filter + Theme.dark();
            if (now.equals(shown) && here.equals(place)) return;
            place = here;
            if (!now.equals(shown)) {
                shown = now;
                stops = tour.stops(filter);
                summary.setText(tour.summary());
                for (int i = 0; i < filters.length; i++) {
                    tabs[i].setText(filters[i].label + " " + tour.stops(filters[i]).length);
                    Theme.selected(tabs[i], filters[i] == filter);
                }
            }
            rows.notifyDataSetChanged();
        }

        private void options(int stop) {
            boolean busy = StampRally.running();
            String[] labels = busy ? new String[]{"Copy coordinates"}
                : new String[]{"Copy coordinates", "Walk", "Teleport", "Try this stop\nStamp or spin only this one", tour.state(stop) == StampRallyData.PENDING ? "Mark as missed\nThe tour skips it at first" : "Mark as pending\nThe next run includes it"};
            AlertDialog d = new AlertDialog.Builder(ui).setTitle("Stop #" + (stop + 1)).setNegativeButton("Cancel", null).create();
            double lat = tour.latitude(stop), lon = tour.longitude(stop);
            ChoiceList.attach(d, labels, i -> {
                switch (i) {
                    case 0:
                        ((ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Coordinates", String.format(Locale.US, "%.6f, %.6f", lat, lon)));
                        toast("Coordinates copied"); break;
                    case 1: if (go(lat, lon, true)) toast("Walking to stop #" + (stop + 1)); break;
                    case 2:
                        if (!Control.canEnable()) { toast(Control.desiredEnabled() ? "Location adapter is not ready" : Control.NEEDS_SPOOFING); break; }
                        TeleportDialog.confirm(activity, lat, lon, (a, b) -> go(a, b, false)); break;
                    case 3:
                        try { StampRally.startStop(activity, tour.id, store.walk(), stop); toast("Trying stop #" + (stop + 1)); }
                        catch (IllegalArgumentException | IllegalStateException refused) { toast(refused.getMessage()); }
                        break;
                    default:
                        try { store.setState(tour.id, stop, tour.state(stop) == StampRallyData.PENDING ? StampRallyData.MISSED : StampRallyData.PENDING); }
                        catch (java.io.IOException e) { toast(e.getMessage()); }
                }
                render();
            });
            DialogLifecycle.bind(activity, d, null);
            d.setOnShowListener(x -> { Theme.chrome(d); Theme.card(d); });
            d.show();
        }

        private boolean go(double lat, double lon, boolean walk) {
            if (!Control.canEnable()) { toast(Control.desiredEnabled() ? "Location adapter is not ready" : Control.NEEDS_SPOOFING); return false; }
            try { if (walk) Control.walkTo(lat, lon); else Control.teleport(lat, lon); return true; }
            catch (IllegalArgumentException refused) { toast(refused.getMessage()); return false; }
        }

        private final class Rows extends BaseAdapter {
            public int getCount() { return stops.length; }
            public Object getItem(int position) { return stops[position]; }
            public long getItemId(int position) { return stops[position]; }
            public View getView(int position, View old, ViewGroup parent) {
                LinearLayout row = (LinearLayout) old;
                if (row == null) {
                    row = new LinearLayout(ui); row.setGravity(Gravity.CENTER_VERTICAL); row.setMinimumHeight(dp(52)); row.setPadding(dp(4), dp(8), dp(4), dp(8));
                    LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(8), dp(8)); dl.rightMargin = dp(12);
                    row.addView(new SettingsUi.Dot(ui, Theme.faint()), dl);
                    LinearLayout words = new LinearLayout(ui); words.setOrientation(LinearLayout.VERTICAL);
                    words.addView(SettingsUi.text(ui, "", (int) Theme.TYPE_BODY, Theme.ink()));
                    TextView place = SettingsUi.text(ui, "", (int) Theme.TYPE_MICRO, Theme.muted()); place.setTypeface(Theme.mono()); words.addView(place);
                    row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
                    TextView far = SettingsUi.text(ui, "", (int) Theme.TYPE_META, Theme.muted()); far.setTypeface(Theme.mono()); row.addView(far);
                }
                int stop = stops[position]; char state = tour.state(stop);
                ((SettingsUi.Dot) row.getChildAt(0)).setColor(color(state));
                LinearLayout words = (LinearLayout) row.getChildAt(1);
                put((TextView) words.getChildAt(0), "#" + (stop + 1) + " · " + StampRallyData.stateLabel(state));
                put((TextView) words.getChildAt(1), String.format(Locale.US, "%.5f, %.5f", tour.latitude(stop), tour.longitude(stop)));
                put((TextView) row.getChildAt(2), Control.locationKnown()
                    ? StampRallyData.distanceLabel(StampRallyData.distanceM(Control.currentLatitude(), Control.currentLongitude(), tour.latitude(stop), tour.longitude(stop))) : "");
                return row;
            }
        }
        private static int color(char state) {
            switch (state) {
                case StampRallyData.STAMPED: case StampRallyData.ALREADY: return Theme.success();
                case StampRallyData.SPUN: return Theme.accent();
                case StampRallyData.MISSED: return Theme.danger();
                default: return Theme.faint();
            }
        }
        private static void put(TextView v, String text) { if (!TextUtils.equals(v.getText(), text)) v.setText(text); }
        private void toast(String text) { Toast.makeText(activity, text == null ? "Could not do that." : text, Toast.LENGTH_SHORT).show(); }
        private int dp(float v) { return Theme.dp(ui, v); }
    }
}
