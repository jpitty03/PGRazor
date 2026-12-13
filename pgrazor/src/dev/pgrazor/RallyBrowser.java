package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import dev.pgrazor.RallyCatalog.Group;
import dev.pgrazor.RallyCatalog.Stop;
import dev.pgrazor.RallyCatalog.Tour;

/** Catalog selections are drafts. Opening a preview never changes a saved route or starts travel. */
final class RallyBrowser {
    private final Activity activity;
    private final Context ui;
    private final boolean walking;
    private final GpxRouteDialog.Selection selection;
    private final LiveFeedIcons icons;
    private final double lat = Control.engine.latitude, lon = Control.engine.longitude;
    private final boolean located = Double.isFinite(lat) && Double.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;
    private final List<Row> rows = new ArrayList<>(), visible = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private final AlertDialog dialog;
    private final TextView status, empty;
    private final EditText search;
    private static final GpxPublisher<SharedRoutes> GPX = new GpxPublisher<>("community",SharedRoutes::update);
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final GpxPublisher<SharedRoutes> publisher;
    private RallyLibrary.Edition dex;
    private GpxPublisher.State<SharedRoutes> shared;
    private LocalDate day;
    private Runnable unsubscribe, detach;

    static void show(Activity activity, boolean walking, GpxRouteDialog.Selection selection) {
        show(activity,walking,selection,GPX);
    }

    static void show(Activity activity, boolean walking, GpxRouteDialog.Selection selection, GpxPublisher<SharedRoutes> publisher) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        new RallyBrowser(activity, walking, selection,publisher).dialog.show();
    }

    private int dp(int value) { return SettingsUi.dp(ui, value); }

    private RallyBrowser(Activity activity, boolean walking, GpxRouteDialog.Selection selection, GpxPublisher<SharedRoutes> publisher) {
        this.publisher = publisher;
        this.activity = activity; this.walking = walking; this.selection = selection;
        ui = MapTheme.wrap(activity);
        icons = new LiveFeedIcons(activity);
        LinearLayout root = new LinearLayout(ui); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), 0);
        LinearLayout heading = new LinearLayout(ui); heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(SettingsUi.title(ui, walking ? "Route library" : "Stamp rallies"), new LinearLayout.LayoutParams(0, -2, 1));
        Button close = SettingsUi.button(ui, "Close"); heading.addView(close); root.addView(heading);
        status = SettingsUi.caption(ui, "Opening offline routes…");
        status.setPadding(0, 0, 0, dp(10)); root.addView(status);
        search = new EditText(ui); search.setSingleLine(true); search.setTextSize(15);
        search.setHint("Find a stop, place or reward"); search.setBackground(SettingsUi.fieldBackground(ui));
        search.setPadding(dp(12), 0, dp(12), 0);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { filter(); }
        });
        root.addView(search, -1, dp(48));
        empty = SettingsUi.caption(ui, ""); empty.setPadding(0, dp(16), 0, 0); root.addView(empty);
        ListView list = new ListView(ui); list.setAdapter(adapter); list.setDivider(SettingsUi.hairline(ui));
        list.setEmptyView(empty);
        list.setOnItemClickListener((parent, view, position, id) -> open(((Holder) view.getTag()).row));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        dialog = new AlertDialog.Builder(ui).setView(root).create();
        close.setOnClickListener(v -> dialog.dismiss());
        root.setFocusableInTouchMode(true); root.requestFocus();
        DialogLifecycle.bind(activity, dialog, () -> {
            if (unsubscribe != null) unsubscribe.run();
            if (detach != null) detach.run();
            main.removeCallbacksAndMessages(null);
        });
        dialog.setOnShowListener(d -> {
            MapTheme.fullScreen(dialog); MapTheme.style(root);
            status.setTextColor(MapTheme.muted());
            unsubscribe = RallyLibrary.watch(activity, next -> {
                boolean changed = dex == null || dex.catalog != next.catalog;
                dex = next; display(changed);
            });
            detach = publisher.watch(activity.getApplicationContext(), next -> {
                boolean changed = shared == null || shared.edition != next.edition;
                shared = next; display(changed);
            });
            tick();
        });
    }

    private void tick() {
        if (!dialog.isShowing()) return;
        publisher.check(activity.getApplicationContext());
        if (!LocalDate.now().equals(day)) display(true);
        main.postDelayed(this::tick,60000);
    }

    private void display(boolean changed) {
        if (!dialog.isShowing()) return;
        status.setText((dex == null ? "Opening GO Dex…" : dex.label()) + "\nShared GPX · "
            + (shared == null ? "Opening…" : shared.status));
        if (!changed) return;
        rows.clear();
        day = LocalDate.now();
        if (dex != null && dex.catalog != null) for (Tour tour : dex.catalog.tours)
            if (tour.listed(day)) rows.add(new Row(tour));
        if (shared != null && shared.edition != null) for (Tour tour : shared.edition.tours)
            if (tour.listed(day) && (walking || !tour.rule.equals("walk"))) rows.add(new Row(tour));
        rows.sort(Comparator.comparing((Row r) -> r.tour.community()).thenComparingDouble(r -> r.distance));
        filter();
    }

    private boolean current(Tour tour) {
        if (!dialog.isShowing()) return false;
        for (Row row : rows) if (row.tour == tour && tour.listed(LocalDate.now())) return true;
        android.widget.Toast.makeText(activity,"The library changed. Choose the route again.",android.widget.Toast.LENGTH_SHORT).show();
        return false;
    }

    private static String fold(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }
    private String query() { return fold(search.getText().toString().trim()); }
    private void filter() {
        String q = query();
        visible.clear();
        for (Row row : rows) if (row.index.contains(q)) visible.add(row);
        empty.setText(dex == null || shared == null ? "Opening routes…" : q.isEmpty() ? "No routes available." : "No matches. Try another place or Pokémon.");
        adapter.notifyDataSetChanged();
    }

    private final class Row {
        final Tour tour;
        final String index;
        final double distance;
        Row(Tour tour) {
            this.tour = tour; distance = tour.all.nearest(lat, lon);
            StringBuilder text = new StringBuilder(tour.name).append(' ').append(tour.place).append(' ').append(tour.reward);
            for (Group g : tour.groups) text.append(' ').append(g.name);
            for (Stop s : tour.all.stops) text.append(' ').append(s.name).append(' ').append(s.place);
            index = fold(text.toString());
        }
    }

    private static int sprite(String id) {
        switch (id) {
            case "poke-lid": case "pokemon-center-2026": case "suita-city": case "pokexciting-asia-pacific": return 25;
            case "tokyo-shinagawa": return 79;
            case "tokyo-koto": return 7;
            case "tokyo-minato": case "lapras": return 131;
            case "nagasaki-city": return 181;
            case "hawlucha": return 701;
            default: return 0;
        }
    }

    private final class Holder {
        final LinearLayout root = new LinearLayout(ui);
        final TextView title = SettingsUi.text(ui, "", 16, MapTheme.ink());
        final TextView place = SettingsUi.caption(ui, "");
        final TextView info = SettingsUi.text(ui, "", 13, MapTheme.accent());
        final ImageView icon = new ImageView(ui);
        Row row;
        Holder() {
            root.setTag(this); root.setGravity(Gravity.CENTER_VERTICAL); root.setPadding(0, dp(12), 0, dp(12));
            root.addView(icon, dp(46), dp(46));
            LinearLayout labels = new LinearLayout(ui); labels.setOrientation(LinearLayout.VERTICAL);
            labels.setPadding(dp(10), 0, 0, 0); title.setTypeface(SettingsUi.medium());
            labels.addView(title); labels.addView(place); labels.addView(info);
            root.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private final class Adapter extends BaseAdapter {
        public int getCount() { return visible.size(); }
        public Row getItem(int position) { return visible.get(position); }
        public long getItemId(int position) { return position; }
        public View getView(int position, View convert, ViewGroup parent) {
            Holder h = convert == null ? new Holder() : (Holder) convert.getTag();
            Row row = getItem(position); h.row = row;
            Tour t = row.tour;
            Bitmap art = icons.pokemon(sprite(t.id));
            if (art == null) art = icons.mapIcon("stop.png");
            h.icon.setImageBitmap(art);
            h.title.setText(t.name); h.place.setText(t.place);
            h.info.setText((t.community() ? "GPX · " : "") + count(t.all) + (located ? " · nearest stop " + distance(row.distance) : ""));
            return h.root;
        }
    }

    private static String count(Group group) { return group.stops.size() + (group.stops.size() == 1 ? " stop" : " stops"); }
    private static String distance(double meters) {
        return meters < 1000 ? Math.round(meters) + " m" : String.format(Locale.US, "%,.1f km", meters / 1000);
    }

    private void open(Row row) {
        Tour t = row.tour;
        if (!t.rule.equals("each") && t.groups.size() == 1) { preview(t, t.all); return; }
        List<Group> options = new ArrayList<>();
        if (t.rule.equals("each")) {
            for (Stop s : t.all.stops) options.add(new Group(s.name, Collections.singletonList(s)));
        } else options.addAll(t.groups);
        String q = query();
        java.util.Map<Group, Double> distances = new java.util.HashMap<>();
        java.util.Set<Group> matches = new java.util.HashSet<>();
        for (Group group : options) {
            distances.put(group, group.nearest(lat, lon));
            if (matches(group, q)) matches.add(group);
        }
        options.sort(Comparator.comparing((Group g) -> !matches.contains(g)).thenComparingDouble(distances::get));
        options.add(t.all);
        String[] labels = new String[options.size()];
        for (int i = 0; i < labels.length; i++) {
            Group g = options.get(i);
            String caption = g == t.all ? "All locations" : g.name;
            String where = g.stops.size() == 1 ? g.stops.get(0).place : count(g);
            if (t.rule.equals("each") && g != t.all && !where.isEmpty()) {
                String venue = caption; caption = where; where = venue;
            }
            labels[i] = caption + "\n" + where + (located ? " · " + distance(g.nearest(lat, lon)) : "");
        }
        AlertDialog picker = new AlertDialog.Builder(ui).setTitle(t.name).setNegativeButton("Back", null).create();
        ChoiceList.attach(picker, labels, i -> preview(t, options.get(i)));
        DialogLifecycle.bind(activity, picker, null);
        picker.setOnShowListener(d -> style(picker)); picker.show();
    }

    private static boolean matches(Group g, String q) {
        if (q.isEmpty() || fold(g.name).contains(q)) return true;
        for (Stop s : g.stops) if (fold(s.name + " " + s.place).contains(q)) return true;
        return false;
    }

    private void style(AlertDialog d) {
        d.findViewById(android.R.id.content).setBackgroundColor(MapTheme.surface());
        MapTheme.styleButtons(d);
    }

    /** Selection survives searches. The draft follows GPX order, including repeated walk points. */
    private final class StopPicker extends BaseAdapter {
        final List<Stop> nearest, results = new ArrayList<>();
        final java.util.Set<Stop> chosen = new java.util.HashSet<>();
        final java.util.Map<Stop,Double> meters = new java.util.HashMap<>();
        final java.util.Map<Stop,String> index = new java.util.HashMap<>();
        final AlertDialog picker;
        final Button add, clear, review;
        final TextView summary;
        final EditText find;
        final ListView list;

        StopPicker(Tour tour,String query,AlertDialog detail) {
            nearest = new ArrayList<>(tour.all.stops);
            for (Stop stop : nearest) {
                meters.put(stop,stop.distance(lat,lon));
                index.put(stop,fold(stop.name + " " + stop.place));
            }
            if (located) nearest.sort(Comparator.comparingDouble(meters::get));
            LinearLayout root = new LinearLayout(ui); root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(14),dp(6),dp(14),dp(6));
            picker = new AlertDialog.Builder(ui).setView(root).create();
            LinearLayout bar = new LinearLayout(ui); bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.addView(SettingsUi.title(ui,"Choose stops"),new LinearLayout.LayoutParams(0,-2,1));
            Button back = SettingsUi.button(ui,"Back"); back.setOnClickListener(v -> picker.dismiss());
            bar.addView(back); root.addView(bar);
            find = new EditText(ui); find.setSingleLine(true); find.setTextSize(15);
            find.setHint("Search stops"); find.setText(query);
            find.setBackground(SettingsUi.fieldBackground(ui)); find.setPadding(dp(12),0,dp(10),0);
            root.addView(find,-1,dp(48));
            summary = SettingsUi.caption(ui,""); summary.setPadding(0,dp(6),0,dp(6)); root.addView(summary);
            list = new ListView(ui); list.setAdapter(this);
            list.setOnItemClickListener((p,v,i,id) -> {
                Stop stop = results.get(i);
                if (!chosen.add(stop)) chosen.remove(stop);
                update();
            });
            root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
            LinearLayout actions = new LinearLayout(ui);
            add = SettingsUi.button(ui,"Add shown");
            add.setOnClickListener(v -> { chosen.addAll(results); update(); });
            clear = SettingsUi.button(ui,"Clear");
            clear.setOnClickListener(v -> { chosen.clear(); update(); });
            review = SettingsUi.button(ui,"Preview");
            review.setOnClickListener(v -> {
                if (chosen.isEmpty()) return;
                List<Stop> selection = new ArrayList<>();
                for (Stop stop : tour.all.stops) if (chosen.contains(stop)) selection.add(stop);
                if (!current(tour)) { picker.dismiss(); detail.dismiss(); return; }
                Group subset = selection.size() == nearest.size() ? tour.all : new Group(selection.size() + " selected",selection);
                preview(tour,subset,() -> { picker.dismiss(); detail.dismiss(); });
            });
            for (Button button : new Button[]{add,clear,review}) {
                button.setMinWidth(0); button.setPadding(dp(2),0,dp(2),0); button.setTextSize(14);
                button.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,dp(48),1);
                if (button != add) lp.setMarginStart(dp(6));
                actions.addView(button,lp);
            }
            root.addView(actions);
            find.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
                public void onTextChanged(CharSequence s,int a,int b,int c) {}
                public void afterTextChanged(Editable e) { filterStops(); }
            });
            root.setFocusableInTouchMode(true); root.requestFocus();
            picker.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            DialogLifecycle.bind(activity,picker,null);
            picker.setOnShowListener(d -> { MapTheme.fullScreen(picker); MapTheme.style(root); filterStops(); });
        }

        void show() { picker.show(); }
        private void filterStops() {
            String q = fold(find.getText().toString().trim());
            results.clear();
            for (Stop stop : nearest) if (index.get(stop).contains(q)) results.add(stop);
            update(); list.setSelection(0);
        }
        private void update() {
            summary.setText(results.size() + " shown · " + chosen.size() + " selected · GPX order");
            add.setEnabled(!results.isEmpty() && !chosen.containsAll(results));
            clear.setEnabled(!chosen.isEmpty());
            review.setEnabled(!chosen.isEmpty());
            review.setTextColor(chosen.isEmpty() ? MapTheme.muted() : MapTheme.accent());
            notifyDataSetChanged();
        }
        public int getCount() { return results.size(); }
        public Stop getItem(int i) { return results.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int i,View view,ViewGroup parent) {
            StopHolder h = view == null ? new StopHolder() : (StopHolder)view.getTag();
            Stop s = results.get(i);
            boolean selected = chosen.contains(s);
            h.name.setText(s.name);
            h.name.setTextColor(selected ? MapTheme.accent() : MapTheme.ink());
            h.distance.setText(located ? distance(meters.get(s)) : "");
            h.box.setChecked(selected);
            h.row.setContentDescription(s.name + ", " + h.distance.getText() + (selected ? ", selected" : ", not selected"));
            return h.row;
        }

        private final class StopHolder {
            final LinearLayout row = new LinearLayout(ui);
            final TextView name = SettingsUi.text(ui,"",15,MapTheme.ink());
            final TextView distance = SettingsUi.caption(ui,"");
            final android.widget.CheckBox box = new android.widget.CheckBox(ui);
            StopHolder() {
                row.setTag(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setMinimumHeight(dp(54));
                row.setPadding(dp(2),dp(6),0,dp(6));
                row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
                distance.setPadding(dp(8),0,dp(4),0); row.addView(distance);
                box.setClickable(false); box.setFocusable(false);
                box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                box.setButtonTintList(new android.content.res.ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},
                    new int[]{MapTheme.accent(),MapTheme.muted()}));
                row.addView(box);
            }
        }
    }

    private final class Trace extends View {
        final android.graphics.Path path = new android.graphics.Path();
        final android.graphics.Paint pen = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final double[] x, y;
        double left, right, top, bottom, meters;
        float startX, startY, endX, endY;
        Trace(Group g) {
            super(RallyBrowser.this.ui);
            x = new double[g.stops.size()]; y = new double[x.length];
            for (int i = 0; i < x.length; i++) {
                Stop s = g.stops.get(i);
                if (i > 0) {
                    Stop prev = g.stops.get(i - 1);
                    x[i] = x[i - 1] + MapProjection.deltaX(MapProjection.x(s.lon), MapProjection.x(prev.lon));
                    meters += s.distance(prev.lat, prev.lon);
                }
                y[i] = MapProjection.y(s.lat);
                left = Math.min(left, x[i]); right = Math.max(right, x[i]);
                top = i == 0 ? y[i] : Math.min(top, y[i]); bottom = Math.max(bottom, y[i]);
            }
            setBackground(SettingsUi.fieldBackground(ui));
            setContentDescription("Route outline, " + distance(meters) + " between stops in file order");
        }
        protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            path.reset();
            double scale = Math.min((w - dp(32)) / Math.max(1e-12, right - left), (h - dp(32)) / Math.max(1e-12, bottom - top));
            for (int i = 0; i < x.length; i++) {
                endX = (float) (w / 2.0 + (x[i] - (left + right) / 2) * scale);
                endY = (float) (h / 2.0 + (y[i] - (top + bottom) / 2) * scale);
                if (i == 0) path.moveTo(startX = endX, startY = endY);
                else path.lineTo(endX, endY);
            }
        }
        protected void onDraw(android.graphics.Canvas canvas) {
            pen.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            pen.setColor(MapTheme.accent()); pen.setStrokeWidth(dp(2)); pen.setStyle(android.graphics.Paint.Style.STROKE);
            canvas.drawPath(path, pen);
            pen.setStyle(android.graphics.Paint.Style.FILL);
            canvas.drawCircle(startX, startY, dp(6), pen);
            pen.setColor(MapTheme.ink()); canvas.drawCircle(endX, endY, dp(4), pen);
            pen.setColor(MapTheme.surface()); canvas.drawCircle(endX, endY, dp(2), pen);
        }
    }

    private void preview(Tour t, Group g) { preview(t,g,null); }

    private void preview(Tour t, Group g, Runnable closePicker) {
        if (!current(t)) return;
        Group pair = located && t.rule.equals("pairs") && g != t.all && g.stops.size() > 2 ? g.closestPair(lat, lon) : null;
        LinearLayout panel = new LinearLayout(ui); panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(10), dp(20), dp(10));
        String info = count(g) + (located ? " · nearest " + distance(g.nearest(lat, lon)) : "");
        if (t.end != null) info += " · through " + t.end;
        panel.addView(SettingsUi.sectionLabel(ui, info));
        String description = t.community() ? "Community route. Stamp availability and rewards are unverified." : t.reward;
        if (walking && g.stops.size() > 1) {
            Trace trace = new Trace(g);
            panel.addView(new View(ui), 1, dp(10));
            panel.addView(trace, -1, dp(152));
            description = distance(trace.meters) + " in listed order · Straight lines between stops";
        }
        TextView reward = SettingsUi.caption(ui, description);
        reward.setPadding(0, dp(10), 0, dp(12)); panel.addView(reward);
        AlertDialog detail = new AlertDialog.Builder(ui).setTitle(t.routeName(g)).setNegativeButton("Back", null).create();
        if (pair != null) {
            Stop a = pair.stops.get(0), b = pair.stops.get(1);
            panel.addView(SettingsUi.sectionLabel(ui, "Closest pair"));
            panel.addView(SettingsUi.caption(ui, a.name + " → " + b.name + "\n" + distance(a.distance(lat, lon)) + " to first · "
                + distance(b.distance(a.lat, a.lon)) + " between stops"));
            panel.addView(new View(ui), 1, dp(8));
            Button usePair = SettingsUi.button(ui, "Use these 2 stops");
            usePair.setOnClickListener(v -> select(detail,t,pair,null));
            panel.addView(usePair); panel.addView(new View(ui), 1, dp(12));
        } else if (!walking || g.stops.size() == 1) {
            StringBuilder points = new StringBuilder();
            for (int i = 0; i < Math.min(4, g.stops.size()); i++) {
                Stop s = g.stops.get(i);
                points.append(s.name).append("  ·  ").append(String.format(Locale.US, "%.5f, %.5f", s.lat, s.lon)).append('\n');
            }
            if (g.stops.size() > 4) points.append("+ ").append(g.stops.size() - 4).append(" more\n");
            panel.addView(SettingsUi.caption(ui, points.toString()));
        }
        if (closePicker == null && t.community() && g == t.all && g.stops.size() > 1) {
            Button choose = SettingsUi.button(ui,"Choose stops");
            choose.setOnClickListener(v -> {
                if (!current(t)) { detail.dismiss(); return; }
                String q = query();
                new StopPicker(t,matches(g,q) ? q : "",detail).show();
            });
            panel.addView(choose);
        }
        Button use = SettingsUi.button(ui, (walking ? "Load " : "Review ") + count(g));
        use.setOnClickListener(v -> select(detail,t,g,closePicker)); panel.addView(use);
        panel.addView(new View(ui), 1, dp(10));
        panel.addView(SettingsUi.caption(ui, walking ? "Loads a draft. Start walking when ready." : "Saves a tour or opens its existing progress. Travel starts only when you tap Start."));
        ScrollView scroll = new ScrollView(ui); scroll.addView(panel); detail.setView(scroll);
        DialogLifecycle.bind(activity, detail, null);
        detail.setOnShowListener(d -> style(detail)); detail.show();
    }

    private void select(AlertDialog detail, Tour t, Group g, Runnable closePicker) {
        if (!dialog.isShowing() || !detail.isShowing()) return;
        if (closePicker != null) closePicker.run();
        if (!current(t)) { detail.dismiss(); return; }
        String[] names = new String[g.stops.size()];
        for (int i = 0; i < names.length; i++) names[i] = g.stops.get(i).name;
        GpxRoute route = new GpxRoute(t.routeName(g),g.points(),names);
        detail.dismiss(); dialog.dismiss();
        selection.onRoute(route);
    }
}
