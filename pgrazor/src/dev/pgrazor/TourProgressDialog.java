package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.pgrazor.TourStops.Filter;

/** A live, read-only view. Opening a pin or creating a draft never records a visit. */
final class TourProgressDialog extends BaseAdapter {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task,"pgrazor-tour-progress"); thread.setDaemon(true); return thread;
    });
    private final Activity activity;
    private final Context ui;
    private final StampRallyData tour;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AlertDialog dialog;
    private final EditText search;
    private final TextView counts, empty;
    private final Button filter, order, export, draft;
    private final ListView list;
    private List<Integer> shown = Collections.emptyList();
    private Filter mode = Filter.ALL;
    private boolean nearest;
    private TourStops stops;
    private String states;
    private double lat, lon;
    private boolean locating;

    static void show(Activity activity,StampRallyData tour) {
        if (!activity.isFinishing() && !activity.isDestroyed()) new TourProgressDialog(activity,tour).dialog.show();
    }

    private TourProgressDialog(Activity activity,StampRallyData tour) {
        this.activity = activity; this.tour = tour;
        ui = MapTheme.wrap(activity);
        LinearLayout root = new LinearLayout(ui); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14),dp(6),dp(14),dp(6));
        dialog = new AlertDialog.Builder(ui).setView(root).create();
        android.content.res.Configuration screen = ui.getResources().getConfiguration();
        boolean wide = screen.screenWidthDp >= 560 && screen.screenHeightDp < 480;
        LinearLayout top = line(root);
        TextView heading = SettingsUi.title(ui,tour.name());
        heading.setMaxLines(wide ? 1 : 2); heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        button(top,"Back",v -> dialog.dismiss()).setLayoutParams(new LinearLayout.LayoutParams(dp(68),dp(48)));
        counts = SettingsUi.caption(ui,"Opening progress…");
        counts.setPadding(dp(2),dp(4),dp(2),dp(8));
        if (wide) top.addView(counts,1,new LinearLayout.LayoutParams(0,-2,1.6f));
        else root.addView(counts);
        search = new EditText(ui); search.setSingleLine(true); search.setTextSize(15);
        search.setHint("Stop name or number, e.g. #12");
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        search.setBackground(SettingsUi.fieldBackground(ui)); search.setPadding(dp(12),0,dp(8),0);
        LinearLayout tools;
        if (wide) {
            tools = line(root);
            search.setHint("Name or #12");
            tools.addView(search,new LinearLayout.LayoutParams(0,dp(48),1.2f));
        } else {
            root.addView(search,-1,dp(48));
            tools = line(root);
        }
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            public void onTextChanged(CharSequence s,int a,int b,int c) {}
            public void afterTextChanged(Editable s) { refresh(true); }
        });
        filter = button(tools,mode.label,v -> filters());
        order = button(tools,"GPX order",v -> { nearest = !nearest; refresh(true); });
        list = new ListView(ui); list.setAdapter(this); list.setDivider(SettingsUi.hairline(ui)); list.setDividerHeight(dp(1));
        list.setOnItemClickListener((parent,row,i,id) -> {
            int index = ((Holder)row.getTag()).index;
            WorldMapDialog.showPin(activity,tour.latitude(index),tour.longitude(index),stops.name(index));
        });
        empty = SettingsUi.caption(ui,""); empty.setGravity(Gravity.CENTER); list.setEmptyView(empty);
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        root.addView(empty,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions = line(root);
        draft = button(actions,"Open draft",v -> use(false));
        export = button(actions,"Export GPX",v -> use(true));
        draft.setEnabled(false); export.setEnabled(false);
        root.setFocusableInTouchMode(true); root.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        DialogLifecycle.bind(activity,dialog,() -> main.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d -> {
            MapTheme.fullScreen(dialog); MapTheme.style(root);
            counts.setTextColor(MapTheme.muted()); empty.setTextColor(MapTheme.muted());
            tick();
        });
    }

    private void tick() {
        if (!dialog.isShowing()) return;
        double x = Control.engine.latitude, y = Control.engine.longitude;
        if (!locating && (stops == null || StampRallyData.distanceM(lat,lon,x,y) >= 10
            || Double.isFinite(lat+lon) != Double.isFinite(x+y))) {
            locating = true;
            TourStops previous = stops;
            IO.execute(() -> {
                TourStops next = previous == null ? new TourStops(tour) : new TourStops(previous);
                next.locate(x,y);
                main.post(() -> {
                    if (!dialog.isShowing()) return;
                    lat = x; lon = y; stops = next; locating = false; refresh(false);
                });
            });
        }
        if (stops != null && !tour.statesText().equals(states)) refresh(false);
        draft.setEnabled(!shown.isEmpty() && !StampRally.running());
        main.postDelayed(this::tick,1000);
    }

    private void filters() {
        Filter[] modes = Filter.values();
        String[] labels = new String[modes.length];
        String current = tour.statesText();
        for (int i = 0; i < modes.length; i++) {
            int count = 0;
            for (int j = 0; j < current.length(); j++) if (modes[i].includes(current.charAt(j))) count++;
            labels[i] = modes[i].label + " · " + count;
        }
        AlertDialog options = new AlertDialog.Builder(ui).setTitle("Show stops").setNegativeButton("Back",null).create();
        ChoiceList.attach(options,labels,i -> { mode = modes[i]; refresh(true); });
        DialogLifecycle.bind(activity,options,null); options.setOnShowListener(d -> MapTheme.styleButtons(options)); options.show();
    }

    private void refresh(boolean reset) {
        if (stops == null) return;
        states = tour.statesText();
        shown = stops.match(states,mode,search.getText().toString(),nearest);
        counts.setText(tour.visited() + " / " + tour.size() + " visited · " + tour.stamped() + " stamped · "
            + tour.count(StampRallyData.MISSED) + " missed");
        filter.setText(mode.label + " · " + shown.size());
        filter.setTextColor(mode == Filter.ALL ? MapTheme.ink() : MapTheme.accent());
        order.setText(nearest ? "Nearest first" : "GPX order");
        order.setContentDescription(nearest ? "Nearest first. Switch to GPX order." : "GPX order. Switch to nearest first.");
        order.setEnabled(Double.isFinite(stops.distance(0)));
        export.setEnabled(!shown.isEmpty()); draft.setEnabled(!shown.isEmpty() && !StampRally.running());
        empty.setText("No matching stops. Try another filter or search.");
        notifyDataSetChanged();
        if (reset) list.setSelection(0);
    }

    private void use(boolean save) {
        refresh(false);
        if (shown.isEmpty() || !save && StampRally.running()) return;
        List<Integer> selected = shown;
        String snapshot = states;
        String count = selected.size() + (selected.size() == 1 ? " stop" : " stops");
        AlertDialog confirm = new AlertDialog.Builder(ui).setTitle((save ? "Export " : "Open ") + count + "?")
            .setMessage(save ? "The GPX includes the displayed stops in file order, with names and coordinates. Visit history stays on this device."
                : "The route builder will open the displayed stops in file order. This keeps tour progress unchanged and leaves the walk stopped.")
            .setNegativeButton("Back",null).setPositiveButton(save ? "Export GPX" : "Open draft",(d,w) -> {
                if (!dialog.isShowing()) return;
                if (!tour.statesText().equals(snapshot) || !save && StampRally.running()) {
                    refresh(false);
                    android.widget.Toast.makeText(activity,"Progress changed. Review the stops again.",android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                GpxRoute route = stops.route(selected);
                if (save) GpxRouteDialog.exportRoute(activity,() -> route);
                else WorldMapDialog.showGpx(activity,route);
            }).create();
        DialogLifecycle.bind(activity,confirm,null); confirm.setOnShowListener(d -> MapTheme.styleButtons(confirm)); confirm.show();
    }

    public int getCount() { return shown.size(); }
    public Integer getItem(int pos) { return shown.get(pos); }
    public long getItemId(int pos) { return getItem(pos); }
    public boolean hasStableIds() { return true; }
    public View getView(int pos,View recycled,ViewGroup parent) {
        Holder h = recycled == null ? new Holder() : (Holder)recycled.getTag();
        int index = getItem(pos); h.index = index;
        char state = states.charAt(index);
        h.name.setText(stops.name(index));
        double meters = stops.distance(index);
        h.info.setText("#" + (index+1) + (Double.isFinite(meters) ? " · " + RouteStart.distance(meters) : ""));
        h.status.setText(TourStops.status(state));
        h.status.setTextColor(state == StampRallyData.MISSED ? SettingsUi.warn() :
            Filter.STAMPED.includes(state) ? MapTheme.accent() : MapTheme.muted());
        return h.row;
    }
    private final class Holder {
        int index;
        final LinearLayout row = new LinearLayout(ui);
        final TextView name = SettingsUi.text(ui,"",15,MapTheme.ink());
        final TextView info = SettingsUi.caption(ui,"");
        final TextView status = SettingsUi.text(ui,"",13,MapTheme.muted());
        Holder() {
            row.setTag(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setMinimumHeight(dp(60));
            row.setPadding(dp(4),dp(8),dp(4),dp(8));
            LinearLayout text = new LinearLayout(ui); text.setOrientation(LinearLayout.VERTICAL);
            name.setTypeface(SettingsUi.medium()); text.addView(name); text.addView(info);
            row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
            status.setMaxWidth(dp(102)); status.setGravity(Gravity.END); status.setPadding(dp(6),0,0,0);
            row.addView(status);
        }
    }
    private LinearLayout line(LinearLayout root) {
        LinearLayout bar = new LinearLayout(ui); bar.setGravity(Gravity.CENTER_VERTICAL); root.addView(bar); return bar;
    }
    private Button button(LinearLayout bar,String text,View.OnClickListener action) {
        Button b = new Button(ui); b.setAllCaps(false); b.setText(text); b.setTextSize(14);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(dp(3),0,dp(3),0);
        b.setOnClickListener(action); bar.addView(b,new LinearLayout.LayoutParams(0,dp(50),1)); return b;
    }
    private int dp(int value) { return MapTheme.dp(ui,value); }
}
