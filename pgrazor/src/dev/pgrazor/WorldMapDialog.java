package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Rect;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.CheckBox;
import org.json.JSONObject;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.InputFilter;
import android.text.InputType;
import android.text.method.LinkMovementMethod;
import android.view.Gravity;
import android.view.GestureDetector;
import android.widget.FrameLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.OverScroller;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** In-activity map picker. Merely browsing/selecting does not change location. */
public final class WorldMapDialog {
    /**
     * A GPX route imported or picked for the route builder. The system file picker pauses the host
     * and dismisses this dialog, so the choice is stashed here and restored as the draft when the
     * route builder is reopened. Cleared when the route is started or the draft is cleared.
     */
    static volatile GpxRoute pendingRoute;

    /**
     * How the walking route's stops are numbered on the map: a GPX route started part-way keeps its own
     * stop numbers. Valid only for the engine route generation it was noted for.
     */
    private static volatile long numberedGeneration;
    private static volatile int numberedFirst, numberedTotal;
    /** Called right after a route is handed to the engine: its first stop is stop {@code first+1} of {@code total}. */
    static void noteRouteStart(int first, int total) {
        numberedFirst=first; numberedTotal=total; numberedGeneration=Control.engine.routeGeneration();
    }
    /** The 1-based stop number shown for the engine route's index {@code i}. */
    static int shownStop(MotionEngine.RouteSnapshot route, int i) {
        if(route.generation!=numberedGeneration||numberedTotal<=0)return i+1;
        return (numberedFirst+i)%numberedTotal+1;
    }
    static int shownTotal(MotionEngine.RouteSnapshot route) {
        return route.generation==numberedGeneration&&numberedTotal>0?numberedTotal:route.points.length;
    }

    public interface DestinationListener {
        /** Return true after applying the destination, or false to keep the picker open. */
        boolean onDestination(double latitude, double longitude);
    }
    public interface RouteListener {
        /** Coordinates are copied in visit order; loop repeats from the first stop. Return true only after accepting the route. */
        boolean onRoute(double[][] waypoints, boolean loop);
    }

    public static AlertDialog show(Activity activity, double latitude, double longitude, DestinationListener listener) {
        return show(activity, latitude, longitude, listener, null);
    }

    public static AlertDialog show(Activity activity, double latitude, double longitude, DestinationListener listener, DestinationListener walk) {
        return show(activity,latitude,longitude,listener,walk,null);
    }

    public static AlertDialog show(Activity activity, double latitude, double longitude, DestinationListener listener, DestinationListener walk, RouteListener route) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude) || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180)
            throw new IllegalArgumentException("Invalid map coordinates");
        Context ui = MapTheme.wrap(activity);
        FrameLayout layout = new FrameLayout(ui);
        TextView selected = label(ui, "", 15), status = label(ui, "Loading map…", 13);
        selected.setMaxLines(3);
        selected.setEllipsize(android.text.TextUtils.TruncateAt.END);
        MapView map = new MapView(activity, latitude, longitude, selected, status);
        layout.addView(map, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = panel(ui, false);
        Button search = button(ui, "Search map");
        search.setContentDescription("Search places, addresses or coordinates");
        bar.addView(search, new LinearLayout.LayoutParams(dp(ui, 92), dp(ui, 48), 1));
        View saved = icon(bar, MenuIcon.FAVORITES, "Favorites");
        View hotspots = icon(bar, MenuIcon.MAP, "Hotspots");
        View routeMode = route == null ? null : icon(bar, MenuIcon.ROUTES, "Open route builder");
        Button layers = button(ui, "Layers");
        bar.addView(layers, new LinearLayout.LayoutParams(dp(ui, 60), dp(ui, 48)));
        android.widget.HorizontalScrollView toolbar = new android.widget.HorizontalScrollView(ui);
        toolbar.setHorizontalScrollBarEnabled(false);
        toolbar.setFillViewport(true);
        toolbar.addView(bar);
        layout.addView(toolbar, floating(ui, Gravity.TOP));

        LinearLayout bottom = new LinearLayout(ui);
        bottom.setOrientation(LinearLayout.VERTICAL);
        layout.addView(bottom, floating(ui, Gravity.BOTTOM));
        LinearLayout card = panel(ui, true);
        bottom.addView(card);
        LinearLayout heading = new LinearLayout(ui);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(heading);
        heading.addView(selected, new LinearLayout.LayoutParams(0, -2, 1));
        Button details = button(ui, "Details");
        heading.addView(details, new LinearLayout.LayoutParams(dp(ui, 64), dp(ui, 48)));
        details.setOnClickListener(v -> map.poiLayer.showPoiDetails(map.selectedPoi));
        LinearLayout actions = new LinearLayout(ui);
        card.addView(actions);
        Button save = action(actions, "Save favorite"), jump = action(actions, "Teleport");
        save.setContentDescription("Save to Favorites");
        Button walkHere = walk == null ? null : action(actions, "Walk");
        card.setVisibility(View.GONE);

        TextView hint = label(ui, "", 13);
        LinearLayout editor = panel(ui, true);
        bottom.addView(editor);
        editor.setVisibility(View.GONE);
        status.setBackground(SettingsUi.shape(ui, MapTheme.surface(), 8, SettingsUi.border()));
        status.setPadding(dp(ui, 8), dp(ui, 4), dp(ui, 8), dp(ui, 4));
        status.setOnClickListener(v -> map.retry());
        bottom.addView(status, new LinearLayout.LayoutParams(-2, -2));
        TextView credit = label(ui, "", 11);
        credit.setText(Html.fromHtml("© <a href=\"https://www.openstreetmap.org/copyright\">OpenStreetMap contributors</a> · © <a href=\"https://carto.com/attributions\">CARTO</a>", Html.FROM_HTML_MODE_LEGACY));
        credit.setMovementMethod(LinkMovementMethod.getInstance());
        credit.setBackgroundColor(MapTheme.surface());
        credit.setPadding(dp(ui, 4), dp(ui, 2), dp(ui, 4), dp(ui, 2));
        bottom.addView(credit, new LinearLayout.LayoutParams(-2, -2));

        PlaceUi places = new PlaceUi(activity, ui, map, saved);
        saved.setOnClickListener(v -> places.openLibrary());
        save.setOnClickListener(v -> places.showSave(null));
        final AlertDialog[] hotspotDialog = {null}, searchDialog = {null}, confirmation = {null};
        hotspots.setOnClickListener(v -> hotspotDialog[0] = HotspotsDialog.show(activity,
            spot -> map.select(spot.latitude, spot.longitude, spot.name)));
        search.setOnClickListener(v -> searchDialog[0] = MapSearchDialog.show(activity,
            MapProjection.latitude(map.centerY), MapProjection.longitude(map.centerX), new MapSearchDialog.Selection() {
                public void select(double lat, double lon) { map.select(lat, lon); }
                public void select(double lat, double lon, String name) { map.select(lat, lon, name); }
            }));

        AlertDialog dialog = new AlertDialog.Builder(ui).setView(layout).create();
        places.teleport = (lat, lon) -> { if (!listener.onDestination(lat, lon)) return false; dialog.dismiss(); return true; };
        if (walk != null) places.walk = (lat, lon) -> { if (!walk.onDestination(lat, lon)) return false; dialog.dismiss(); return true; };
        DestinationListener confirm = (lat, lon) -> {
            if (confirmation[0] == null || !confirmation[0].isShowing())
                confirmation[0] = TeleportDialog.confirm(activity, lat, lon, places.teleport::teleport);
            return false;
        };
        jump.setOnClickListener(v -> confirm.onDestination(map.latitude, map.longitude));
        if (walkHere != null) walkHere.setOnClickListener(v -> places.walk.teleport(map.latitude, map.longitude));
        map.poiLayer.setDestinationActions(walk == null ? null : places.walk::teleport, confirm);

        RouteUi routes = route == null ? null : new RouteUi(activity, ui, map, routeMode, editor, hint, route);
        if (routes != null) {
            routes.reopen = () -> WorldMapDialog.show(activity, Control.engine.latitude, Control.engine.longitude, listener, walk, route);
            routes.teleport = listener;
            routes.onMode = () -> card.setVisibility(!routes.editing && map.hasSelection ? View.VISIBLE : View.GONE);
        }
        map.onSelection = () -> {
            details.setVisibility(map.selectedPoi == null ? View.GONE : View.VISIBLE);
            card.setVisibility(routes == null || !routes.editing ? View.VISIBLE : View.GONE);
        };
        PopupWindow menu = layersMenu(activity, ui, map);
        layers.setOnClickListener(v -> {
            menu.setHeight(Math.min(menu.getMaxAvailableHeight(toolbar), menuHeight(menu)));
            menu.showAsDropDown(toolbar, 0, 0, Gravity.RIGHT);
        });
        DialogLifecycle.bind(activity, dialog, () -> {
            menu.dismiss();
            for (AlertDialog child : new AlertDialog[]{hotspotDialog[0], searchDialog[0], confirmation[0]})
                if (child != null) child.dismiss();
            if (routes != null) routes.close();
            places.close();
            map.close();
        });
        dialog.setOnShowListener(d -> {
            MapTheme.fullScreen(dialog);
            MapTheme.style(layout);
            if (routes != null) routes.attach(dialog);
        });
        dialog.show();
        return dialog;
    }

    private static int menuHeight(PopupWindow menu) {
        View view = menu.getContentView();
        view.measure(View.MeasureSpec.makeMeasureSpec(menu.getWidth(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return view.getMeasuredHeight();
    }

    private static PopupWindow layersMenu(Activity activity, Context ui, MapView map) {
        LinearLayout list = panel(ui, true);
        ScrollView scroll = new ScrollView(ui);
        scroll.addView(list);
        PopupWindow menu = new PopupWindow(scroll, Math.min(dp(ui, 272), ui.getResources().getDisplayMetrics().widthPixels), -2, true);
        menu.setBackgroundDrawable(SettingsUi.shape(ui, MapTheme.surface(), 12, SettingsUi.border()));
        menu.setElevation(dp(ui, 6));
        menu.setOutsideTouchable(true);

        SharedPreferences prefs = AccountProfiles.preferences(activity, "pgrazor-map");
        String[] keys = {"Stops", "Gyms", "Raids", "S2 L14", "S2 L17"};
        for (int i = 0; i < keys.length; i++) {
            final int layer = i;
            final String key = keys[i];
            CheckBox box = new CheckBox(ui);
            box.setText(i == 0 ? "PokéStops" : key);
            boolean enabled = prefs.getBoolean(key, false);
            box.setChecked(enabled);
            if (enabled) map.setLayer(layer, true);
            box.setOnCheckedChangeListener((b, on) -> {
                map.setLayer(layer, on);
                if (layer < 3) map.refreshPois();
                prefs.edit().putBoolean(key, on).apply();
            });
            list.addView(box);
        }
        TextView coverage = label(ui, "", 12);
        list.addView(coverage);
        map.setPoiStatus(coverage);
        map.refreshPois();
        LinearLayout nav = new LinearLayout(ui);
        list.addView(nav);
        action(nav, "World").setOnClickListener(v -> { map.worldView(); menu.dismiss(); });
        action(nav, "Show pin").setOnClickListener(v -> { map.centerSelection(); menu.dismiss(); });
        action(nav, "Retry").setOnClickListener(v -> map.retry());
        LinearLayout copy = new LinearLayout(ui);
        list.addView(copy);
        action(copy, "Copy my location").setOnClickListener(v -> {
            map.centerCurrentLocation();
            CoordinateClipboard.copy(activity, Control.engine.latitude, Control.engine.longitude, "Your location copied");
            menu.dismiss();
        });
        action(copy, "Copy pin").setOnClickListener(v -> {
            map.centerSelection();
            CoordinateClipboard.copy(activity, map.latitude, map.longitude, "Pin location copied");
            menu.dismiss();
        });
        MapTheme.style(scroll);
        return menu;
    }

    private static LinearLayout panel(Context ui, boolean vertical) {
        LinearLayout panel = new LinearLayout(ui);
        panel.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        panel.setBackground(SettingsUi.shape(ui, MapTheme.surface(), 12, SettingsUi.border()));
        int inset = dp(ui, vertical ? 8 : 4);
        panel.setPadding(inset, inset, inset, inset);
        panel.setElevation(dp(ui, 3));
        panel.setClickable(true);
        return panel;
    }

    private static FrameLayout.LayoutParams floating(Context ui, int gravity) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2, gravity);
        int edge = dp(ui, 8);
        lp.setMargins(edge, edge, edge, edge);
        return lp;
    }

    private static View icon(LinearLayout bar, int kind, String description) {
        Context ui = bar.getContext();
        FrameLayout target = new FrameLayout(ui);
        target.setBackground(MapTheme.buttonBackground(ui));
        target.setContentDescription(description);
        target.setTooltipText(description);
        target.setFocusable(true);
        target.addView(new MenuIcon(ui, kind), new FrameLayout.LayoutParams(dp(ui, 24), dp(ui, 24), Gravity.CENTER));
        bar.addView(target, new LinearLayout.LayoutParams(dp(ui, 48), dp(ui, 48)));
        return target;
    }

    private static Button action(LinearLayout row, String title) {
        Button b = button(row.getContext(), title);
        row.addView(b, new LinearLayout.LayoutParams(0, dp(row.getContext(), 48), 1));
        return b;
    }

    private static int dp(Context c, float value) { return Math.round(value * c.getResources().getDisplayMetrics().density); }
    private static TextView label(Context c, String text, int size) { TextView v = new TextView(c); v.setText(text); v.setTextSize(size); return v; }
    private static Button button(Context c, String text) { Button b = new Button(c); b.setText(text); b.setAllCaps(false); b.setTextSize(13); b.setPadding(0, 0, 0, 0); return b; }

    /** Route editing uses a floating panel above the map. */
    private static final class RouteUi {
        /** Manual builder cap; imported GPX routes may be larger, up to {@link #MAX}. */
        static final int LIMIT=50;
        static final int MAX=GpxCodec.MAX_POINTS;
        final Activity activity;
        final Context ui;
        final MapView map;
        final View mode;
        final LinearLayout editor, tools, options;
        final Button add,undo,stops,start;
        Runnable onMode;
        final TextView hint;
        final CheckBox loop;
        final RouteListener listener;
        final List<double[]> draft=new ArrayList<>();
        final List<AlertDialog> dialogs=new ArrayList<>();
        AlertDialog parent;
        boolean editing;
        /** The current draft came from a GPX import/selection, so it may exceed the manual LIMIT. */
        boolean imported;
        String routeName="Route";
        Runnable reopen;
        /** The map's own teleport, used by "Teleport to the beginning". */
        DestinationListener teleport;
        boolean closed;
        /** Redraws the route being walked (progress) while the map is open outside the builder. */
        private final android.os.Handler ticker=new android.os.Handler(android.os.Looper.getMainLooper());
        private final Runnable progress=new Runnable(){public void run(){if(closed)return;if(!editing)refresh();ticker.postDelayed(this,2000);}};
        RouteUi(Activity activity, Context ui, MapView map, View mode, LinearLayout editor, TextView hint, RouteListener listener) {
            this.activity=activity; this.ui=ui; this.map=map; this.mode=mode; this.editor=editor;
            this.hint=hint; this.listener=listener;
            editor.addView(hint);
            tools=new LinearLayout(ui); editor.addView(tools);
            add=action(tools,"Add stop"); undo=action(tools,"Undo"); stops=action(tools,"Stops");
            Button gpx=action(tools,"GPX");
            options=new LinearLayout(ui); editor.addView(options);
            loop=new CheckBox(ui); loop.setText("Loop"); options.addView(loop);
            Button clear=action(options,"Clear"); start=action(options,"Start route");
            clear.setOnClickListener(v -> clearDraft()); start.setOnClickListener(v -> start());
            mode.setOnClickListener(v -> {editing=!editing;if(editing)maybeLoadPending();refresh();});
            add.setOnClickListener(v -> addStop()); undo.setOnClickListener(v -> undo());
            stops.setOnClickListener(v -> showStops());
            gpx.setOnClickListener(v -> GpxRouteDialog.menu(activity,this::sourceRoute,this::onGpxChosen));
        }
        void attach(AlertDialog parent) {
            this.parent=parent;if(pendingRoute!=null){editing=true;maybeLoadPending();}refresh();
            ticker.postDelayed(progress,2000);
            // A route being walked is brought into view when the map opens on it.
            MotionEngine.RouteSnapshot walked=editing?null:Control.engine.routeSnapshot();
            if(walked!=null){double[] next=walked.points[Math.min(walked.visited,walked.points.length-1)];map.select(next[0],next[1]);}
        }
        void refresh() {
            if(draft.isEmpty())imported=false;
            boolean big=draft.size()>LIMIT;
            mode.setSelected(editing);
            mode.setContentDescription(editing ? "Leave route builder without starting" : "Open route builder");
            MotionEngine.RouteSnapshot walked=editing?null:Control.engine.routeSnapshot();
            hint.setText(walked!=null ? walkedText(walked)
                : !editing ? "Blue dot: you. Red pin: destination. Tap to select; drag to pan."
                : big ? "GPX route: "+draft.size()+" stops. Tap Start to walk it in order."
                : "Route: "+draft.size()+"/"+LIMIT+" stops. Tap map, then Add stop.");
            editor.setVisibility(editing || walked!=null ? View.VISIBLE : View.GONE);
            tools.setVisibility(editing ? View.VISIBLE : View.GONE);
            options.setVisibility(editing ? View.VISIBLE : View.GONE);
            stops.setText("Stops ("+draft.size()+")");
            add.setEnabled(draft.size()<LIMIT); undo.setEnabled(!draft.isEmpty());
            start.setEnabled(draft.size()>=(imported?1:2) && draft.size()<=MAX);
            onMode.run();
            if(walked!=null)map.setWalkedRoute(walked);else map.setRoute(draft);
        }
        /** "Route: 12 of 140 stops done · next stop 13 · 2.3 km left" for the route being walked. */
        private String walkedText(MotionEngine.RouteSnapshot walked) {
            int total=shownTotal(walked),done=walked.visited,first=shownStop(walked,0)-1;
            int doneShown=walked.looping?done:Math.min(total,first+done);
            String next=walked.visited<walked.points.length?" · next stop "+shownStop(walked,walked.visited):"";
            return "Walking a route: "+doneShown+" of "+total+" stops done"+next+" · "
                +RouteStart.distance(Control.engine.routeProgress().remainingMeters)+" left. Gray stops are done.";
        }
        void addStop() {
            if(draft.size()>=LIMIT)return;
            double lat=map.latitude,lon=map.longitude;
            if(!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat)>90 || Math.abs(lon)>180) {
                Toast.makeText(activity,"Select valid coordinates for this stop.",Toast.LENGTH_SHORT).show();return;
            }
            draft.add(new double[]{lat,lon});refresh();
        }
        void undo() {if(!draft.isEmpty())draft.remove(draft.size()-1);refresh();}
        void clearDraft() {draft.clear();imported=false;routeName="Route";WorldMapDialog.pendingRoute=null;refresh();}
        void showStops() {
            AlertDialog.Builder builder=new AlertDialog.Builder(ui).setTitle("Route stops ("+draft.size()+(draft.size()>LIMIT?"":"/"+LIMIT)+")")
                .setNegativeButton("Close",null).setPositiveButton("Clear route",null);
            if(draft.isEmpty())builder.setMessage("Select a destination on the map and tap Add stop. Add at least two stops before starting.");
            AlertDialog dialog=builder.create();dialogs.add(dialog);
            if(!draft.isEmpty()){
                String[] rows=new String[draft.size()];
                for(int i=0;i<rows.length;i++)rows[i]=String.format(Locale.US,"Stop %d\n%.6f, %.6f",i+1,draft.get(i)[0],draft.get(i)[1]);
                ChoiceList.attach(dialog,rows,index -> {double[] stop=draft.get(index);map.select(stop[0],stop[1]);});
            }
            dialog.setOnDismissListener(d -> dialogs.remove(dialog));
            dialog.setOnShowListener(d -> {
                Button clear=dialog.getButton(AlertDialog.BUTTON_POSITIVE);clear.setEnabled(!draft.isEmpty());
                clear.setOnClickListener(v -> {clearDraft();dialog.dismiss();});
            });
            dialog.show();
        }
        /** Load a chosen GPX route as the current draft; it stays an explicit Start, never auto-walks. */
        void onGpxChosen(GpxRoute route) {
            WorldMapDialog.pendingRoute=route; // survive the picker round-trip / dialog dismissal
            if(route==null)return;
            if(closed){if(reopen!=null)GpxRouteDialog.whenResumed(activity,reopen);return;}
            routeName=route.name;
            if(!editing)editing=true;
            apply(route.points());
            refresh();
            if(!draft.isEmpty())map.select(draft.get(0)[0],draft.get(0)[1]); // bring the route into view
        }
        /** Restore an imported/selected route when the builder is reopened, without clobbering a manual draft. */
        void maybeLoadPending() {
            GpxRoute pending=WorldMapDialog.pendingRoute;
            if(pending!=null && draft.isEmpty()){routeName=pending.name;apply(pending.points());if(!draft.isEmpty())map.select(draft.get(0)[0],draft.get(0)[1]);}
        }
        private void apply(double[][] points) {
            draft.clear();
            for(double[] p:points)draft.add(new double[]{p[0],p[1]});
            imported=true;
        }
        /** The current draft offered to the GPX menu for Save/Export; a placeholder name is renamed on Save. */
        GpxRoute sourceRoute() {
            if(draft.isEmpty())return null;
            try {GpxRoute current=new GpxRoute(routeName,toArray());WorldMapDialog.pendingRoute=current;return current;}
            catch(IllegalArgumentException invalid){return null;}
        }
        private double[][] toArray() {
            double[][] points=new double[draft.size()][2];
            for(int i=0;i<points.length;i++) {points[i][0]=draft.get(i)[0];points[i][1]=draft.get(i)[1];}
            return points;
        }
        /**
         * Starts the draft. Away from its first stop it asks first, as Auto-walk does: walk from the closest
         * stop, walk from the beginning, or teleport to the beginning and walk the whole route.
         */
        void start() {
            if(draft.size()<(imported?1:2) || draft.size()>MAX)return;
            final double[][] points=toArray();final boolean looping=loop.isChecked();
            final double lat=Control.engine.latitude,lon=Control.engine.longitude;
            final double toStart=RouteStart.meters(lat,lon,points[0][0],points[0][1]);
            if(toStart<=40){walk(points,looping,0,points.length);return;}
            final int nearest=RouteStart.closest(points,lat,lon);
            final double toNearest=RouteStart.meters(lat,lon,points[nearest][0],points[nearest][1]);
            List<String> labels=new ArrayList<>();List<Runnable> actions=new ArrayList<>();
            if(nearest>0&&toNearest<toStart){
                labels.add("Walk from the closest point\nStop "+(nearest+1)+" of "+points.length+", "+RouteStart.distance(toNearest)+" away");
                actions.add(()->walk(RouteStart.from(points,nearest,looping),looping,nearest,points.length));
            }
            labels.add("Walk from the beginning\n"+RouteStart.distance(toStart)+" away");
            actions.add(()->walk(points,looping,0,points.length));
            if(teleport!=null){
                labels.add("Teleport to the beginning\nThen walk the whole route");
                actions.add(()->{AlertDialog confirm=TeleportDialog.confirm(activity,points[0][0],points[0][1],(tlat,tlon)->{
                    if(closed||!teleport.onDestination(tlat,tlon))return false;
                    walk(points,looping,0,points.length);return true;
                });if(confirm!=null)dialogs.add(confirm);});
            }
            AlertDialog choose=ChoiceList.attach(new AlertDialog.Builder(ui).setTitle("Start “"+routeName+"”")
                .setNegativeButton("Cancel",null).create(),labels.toArray(new String[0]),which->actions.get(which).run());
            dialogs.add(choose);choose.setOnDismissListener(d->dialogs.remove(choose));
            choose.setOnShowListener(d->MapTheme.styleButtons(choose));
            choose.show();
        }
        /** Hands the route to the walker; {@code first} of {@code total} keeps the GPX stop numbers on the map. */
        private void walk(double[][] points,boolean looping,int first,int total) {
            if(closed)return;
            if(listener.onRoute(points,looping)){noteRouteStart(first,total);WorldMapDialog.pendingRoute=null;parent.dismiss();}
        }
        void close() {closed=true;ticker.removeCallbacks(progress);for(AlertDialog dialog:new ArrayList<>(dialogs))dialog.dismiss();draft.clear();}
    }

    /** Favorites on the World map: the same options as the quick menu's, plus Show on map. */
    private static final class PlaceUi {
        final Activity activity;
        final Context ui;
        final MapView map;
        final View opener;
        final Handler main = new Handler(Looper.getMainLooper());
        final ThreadPoolExecutor storage = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>(8));
        final List<AlertDialog> dialogs = new ArrayList<>();
        SavedPlaces places;
        boolean closed;
        // Set once the map dialog exists: they apply a favorite and close the map, like its own buttons.
        QuickLocationDialogs.TeleportTarget teleport, walk;
        PlaceUi(Activity activity, Context ui, MapView map, View opener) { this.activity = activity; this.ui = ui; this.map = map; this.opener = opener; }
        private SavedPlaces store() { if (places == null) places = new SavedPlaces(activity); return places; }
        private void show(AlertDialog dialog) {
            if (closed) return;
            dialogs.add(dialog);
            dialog.setOnDismissListener(d -> dialogs.remove(dialog));
            dialog.show();
        }
        void openLibrary() {
            if (closed) return;
            opener.setEnabled(false);
            storage.execute(() -> {
                try {
                    SavedPlaces.Snapshot snapshot = store().read();
                    main.post(() -> { if (!closed) { opener.setEnabled(true); showLibrary(snapshot); } });
                } catch (RuntimeException e) {
                    main.post(() -> { if (!closed) { opener.setEnabled(true); Toast.makeText(activity, "Favorites could not be opened.", Toast.LENGTH_LONG).show(); } });
                }
            });
        }
        private void showLibrary(SavedPlaces.Snapshot snapshot) {
            AlertDialog.Builder builder = new AlertDialog.Builder(ui).setTitle("Favorites (" + snapshot.entries.size() + "/50)")
                .setNegativeButton("Close", null).setPositiveButton("Add selected", null)
                // The file picker usually closes the map (the game pauses); then the Favorites list opens on its own.
                .setNeutralButton("Import", (d, w) -> QuickLocationDialogs.importFavorites(activity, () -> {
                    if (!closed) openLibrary();
                    else if (teleport != null && !activity.isFinishing() && !activity.isDestroyed()) QuickLocationDialogs.listFavorites(activity, teleport, walk);
                }));
            final AlertDialog[] holder = new AlertDialog[1];
            if (snapshot.entries.isEmpty()) builder.setMessage(snapshot.damaged ? "Favorites could not be read. You can add new places here." : "No favorites yet. Add the selected map destination to find it again later.");
            else {
                ChoiceList.attach(holder[0] = builder.create(), QuickLocationDialogs.favoriteLabels(activity, snapshot), which ->
                    QuickLocationDialogs.favoriteActions(activity, snapshot.entries.get(which), teleport, walk,
                        entry -> map.select(entry.latitude, entry.longitude, entry.name), () -> { if (!closed) openLibrary(); }));
            }
            if (holder[0] == null) holder[0] = builder.create();
            holder[0].setOnShowListener(d -> holder[0].getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> showSave(holder[0])));
            show(holder[0]);
            if (snapshot.damaged && !snapshot.entries.isEmpty()) Toast.makeText(activity, "Some favorites could not be read. Valid entries are shown.", Toast.LENGTH_LONG).show();
        }
        private void showSave(AlertDialog library) {
            final double latitude = map.latitude, longitude = map.longitude;
            LinearLayout form = new LinearLayout(ui); form.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(activity, 20); form.setPadding(pad, 0, pad, 0);
            form.addView(label(ui, String.format(Locale.US, "%.6f, %.6f", latitude, longitude), 14));
            EditText name = new EditText(ui); name.setHint("Place name (up to 40 characters)"); name.setSingleLine(true);
            name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(SavedPlaces.NAME_LIMIT)});
            if (map.placeName != null) name.setText(map.placeName);
            form.addView(name);
            AlertDialog dialog = new AlertDialog.Builder(ui).setTitle("Add to Favorites").setView(form)
                .setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
            dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                final SavedPlaces.Entry entry;
                try { entry = new SavedPlaces.Entry(name.getText().toString(), latitude, longitude); }
                catch (IllegalArgumentException e) { name.setError(e.getMessage()); return; }
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                storage.execute(() -> {
                    try {
                        store().add(entry);
                        main.post(() -> {
                            if (!closed && dialog.isShowing()) {
                                dialog.dismiss();
                                Toast.makeText(activity, "Added " + entry.name + " to Favorites", Toast.LENGTH_SHORT).show();
                                if (library != null) { library.dismiss(); openLibrary(); }
                            }
                        });
                    } catch (IOException | RuntimeException e) {
                        main.post(() -> { if (!closed && dialog.isShowing()) { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); name.setError(e.getMessage()); } });
                    }
                });
            }));
            show(dialog);
        }
        void close() {
            closed = true;
            for (AlertDialog dialog : new ArrayList<>(dialogs)) dialog.dismiss();
            main.removeCallbacksAndMessages(null);
            storage.shutdown(); // Finish any explicitly requested persistence write; callbacks ignore the closed UI.
        }
    }

    private static final class MapView extends View {
        private final TextView selectionLabel;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final int tileSize, slop;
        private final MapTileSource tiles;
        private final MapPoiLayer poiLayer;
        private final OverScroller fling;
        private final GestureDetector gestures;
        private int flingX, flingY;
        private boolean s2Layer14, s2Layer17, gridLoading, hasSelection;
        private String placeName;
        private JSONObject selectedPoi;
        private Runnable onSelection;
        private final java.util.concurrent.ExecutorService gridWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
        private final Runnable gridRequest = this::loadGrid;
        private int gridRevision;
        private Grid grid;
        private List<double[]> route = Collections.emptyList();
        /** For a route being walked: stops before this index are done; -1 for a draft. Labels: shown stop numbers. */
        private int routeVisited = -1;
        private int[] routeLabels;
        private volatile boolean closed;
        private double centerX, centerY, latitude, longitude;
        private int zoom = 14;
        private double zoomScale=1;
        private final ScaleGestureDetector pinch;
        private float downX, downY, previousX, previousY;
        private boolean dragged, multiTouch;
        private final Runnable locationRefresh = new Runnable() {
            public void run() {
                if(closed) return;
                invalidate(); // Refresh the live player marker without requesting new tiles.
                postDelayed(this, 250);
            }
        };

        MapView(Activity activity, double latitude, double longitude, TextView selection, TextView status) {
            super(activity);
            this.latitude = latitude; this.longitude = longitude;
            centerX = MapProjection.x(longitude); centerY = MapProjection.y(latitude);
            selectionLabel = selection;
            tileSize = dp(activity, 256); slop = ViewConfiguration.get(activity).getScaledTouchSlop();
            tiles = new MapTileSource(new MapTileSource.Host() {
                public void onTilesChanged() { postInvalidateOnAnimation(); }
            }, status, new File(activity.getCacheDir(), "pgrazor-carto-tiles"), MapTheme.dark());
            poiLayer = new MapPoiLayer(activity, MapTheme.wrap(activity), new MapPoiLayer.Projector() {
                public float screenX(double lon) { return projectX(lon); }
                public float screenY(double lat) { return projectY(lat); }
                public int width() { return getWidth(); }
                public int height() { return getHeight(); }
            }, new MapPoiLayer.Snapshots() {
                public void setOpen(boolean open) { Control.setMapPoiOpen(open); }
                public String read() { return Control.mapPoiSnapshot(); }
            }, this::invalidate);
            fling = new OverScroller(activity);
            gestures = new GestureDetector(activity, new GestureDetector.SimpleOnGestureListener() {
                public boolean onDown(MotionEvent e) { return true; }
                public boolean onFling(MotionEvent down, MotionEvent up, float vx, float vy) {
                    if (multiTouch || !dragged || zoom == 0) return false;
                    flingX = flingY = 0;
                    fling.fling(0, 0, -(int)vx, -(int)vy, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE);
                    postInvalidateOnAnimation();
                    return true;
                }
            });
            gestures.setIsLongpressEnabled(false);
            setContentDescription("World map. Blue dot is your current location; red pin is the destination. Drag to pan, pinch to zoom, tap to select destination.");
            // Use the activity hardware renderer; tile I/O stays on the worker.
            pinch=new ScaleGestureDetector(activity,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                public boolean onScaleBegin(ScaleGestureDetector detector){multiTouch=true;return true;}
                public boolean onScale(ScaleGestureDetector detector){
                    double old=world(),minimum=Math.max(1,Math.min(getWidth(),getHeight()));
                    double next=Math.max(minimum,Math.min(Math.scalb((double)tileSize,21),old*detector.getScaleFactor()));
                    double dx=detector.getFocusX()-getWidth()/2.0,dy=detector.getFocusY()-getHeight()/2.0;
                    double anchorX=MapProjection.offsetX(centerX,dx,old),anchorY=MapProjection.offsetY(centerY,dy,old);
                    zoom=Math.max(0,Math.min(19,(int)Math.floor(Math.log(next/tileSize)/Math.log(2))));
                    zoomScale=next/((zoom==0?minimum:tileSize)*(1<<zoom));
                    centerX=MapProjection.offsetX(anchorX,-dx,next);centerY=MapProjection.offsetY(anchorY,-dy,next);
                    viewportChanged();return true;
                }
            });
        }

        void setLayer(int index, boolean on) {
            if (index < 3) { poiLayer.setLayer(1 << index, on); return; }
            if (index == 3) s2Layer14 = on; else s2Layer17 = on;
            grid = null;
            scheduleGrid();
            invalidate();
        }
        void setPoiStatus(TextView view) { poiLayer.setStatusView(view); }
        void refreshPois() { poiLayer.refresh(); }
        // Build both paths off the UI thread, relative to a nearby origin to preserve float precision.
        // While panning, the last paths follow the viewport until the replacement is ready.
        private static final class Grid {
            final double x, y, pixels;
            final Path coarse, fine;
            Grid(double x, double y, double pixels, double[] bounds, boolean l14, boolean l17) {
                this.x=x; this.y=y; this.pixels=pixels;
                coarse=l14 ? path(14,bounds) : null;
                fine=l17 ? path(17,bounds) : null;
            }
            private Path path(int level, double[] bounds) {
                Path path = new Path();
                for (long cell : S2CellGrid.cells(level,bounds[0],bounds[1],bounds[2],bounds[3])) {
                    double[][] ring = S2CellGrid.polygon(cell);
                    for (int i=0;i<ring.length;i++) {
                        float px=(float)(MapProjection.deltaX(MapProjection.x(ring[i][1]),x)*pixels);
                        float py=(float)((MapProjection.y(ring[i][0])-y)*pixels);
                        if (i==0) path.moveTo(px,py); else path.lineTo(px,py);
                    }
                    path.close();
                }
                return path;
            }
        }
        private void scheduleGrid() {
            gridRevision++;
            removeCallbacks(gridRequest);
            if (!gridLoading && (s2Layer14 || s2Layer17)) postDelayed(gridRequest, 75);
        }
        private void loadGrid() {
            double[] bounds = bounds();
            if (closed || bounds == null || (!s2Layer14 && !s2Layer17)) return;
            int revision = gridRevision;
            boolean coarse = s2Layer14, fine = s2Layer17;
            double x = centerX, y = centerY, pixels = world();
            gridLoading = true;
            gridWorker.execute(() -> {
                Grid result = new Grid(x,y,pixels,bounds,coarse,fine);
                post(() -> {
                    gridLoading = false;
                    if (closed) return;
                    if (revision == gridRevision) { grid=result; invalidate(); }
                    else scheduleGrid();
                });
            });
        }

        /** Viewport in {south, west, north, east}; west/east may cross the antimeridian. */
        private double[] bounds() {
            if (getWidth() <= 0 || getHeight() <= 0) return null;
            double pixels = world();
            double west = MapProjection.longitude(MapProjection.offsetX(centerX, -getWidth() / 2.0, pixels));
            double east = MapProjection.longitude(MapProjection.offsetX(centerX, getWidth() / 2.0, pixels));
            double north = MapProjection.latitude(MapProjection.offsetY(centerY, -getHeight() / 2.0, pixels));
            double south = MapProjection.latitude(MapProjection.offsetY(centerY, getHeight() / 2.0, pixels));
            if (!(south < north)) return null;
            return getWidth() >= pixels ? new double[]{south,-180,north,180} : new double[]{south,west,north,east};
        }

        private void updateSelection() {
            hasSelection = true;
            String coords = String.format(Locale.US, "%.6f, %.6f", latitude, longitude);
            selectionLabel.setText(placeName == null || placeName.isEmpty() ? coords : placeName + "\n" + coords);
            if (onSelection != null) onSelection.run();
        }
        private double displayedTileSize() { return (zoom == 0 ? Math.max(1, Math.min(getWidth(), getHeight())) : tileSize)*zoomScale; }
        private double world() { return MapProjection.worldPixels(zoom, displayedTileSize()); }
        void worldView() { fling.forceFinished(true); zoomScale=1; zoom = 0; centerX = .5; centerY = .5; viewportChanged(); }
        void centerCurrentLocation() {
            fling.forceFinished(true);
            double lat=Control.engine.latitude,lon=Control.engine.longitude;
            if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)return;
            zoomScale=1;if(zoom==0)zoom=14;
            centerX=MapProjection.x(lon);centerY=MapProjection.y(lat);viewportChanged();
        }
        void centerSelection() { fling.forceFinished(true); zoomScale=1; if (zoom == 0) zoom = 14; centerX = MapProjection.x(longitude); centerY = MapProjection.y(latitude); viewportChanged(); }
        void select(double latitude, double longitude) { select(latitude, longitude, null); }
        void select(double latitude, double longitude, String name) {
            placeName = name;
            selectedPoi = null;
            fling.forceFinished(true);
            this.latitude = latitude; this.longitude = longitude;
            zoomScale=1; zoom = 14; centerX = MapProjection.x(longitude); centerY = MapProjection.y(latitude);
            updateSelection(); viewportChanged();
        }
        void retry() { tiles.clearFailures(); viewportChanged(); }
        void setRoute(List<double[]> points) {
            List<double[]> copy=new ArrayList<>(points.size());
            for(double[] point:points)copy.add(new double[]{point[0],point[1]});
            route=copy;routeVisited=-1;routeLabels=null;invalidate();
        }
        /** The route being walked: done stops in gray, the next one in green, with its own stop numbers. */
        void setWalkedRoute(MotionEngine.RouteSnapshot walked) {
            List<double[]> copy=new ArrayList<>(walked.points.length);int[] labels=new int[walked.points.length];
            for(int i=0;i<walked.points.length;i++){copy.add(walked.points[i]);labels[i]=shownStop(walked,i);}
            route=copy;routeVisited=walked.visited;routeLabels=labels;invalidate();
        }
        protected void onSizeChanged(int w, int h, int oldw, int oldh) { viewportChanged(); }

        private void viewportChanged() {
            if (closed || getWidth() <= 0 || getHeight() <= 0) return;
            if (zoom == 0 && zoomScale<=1) { centerX = .5; centerY = .5; }
            int count = 1 << zoom;
            double pixels = displayedTileSize();
            double originX = centerX * world() - getWidth() / 2.0;
            double originY = centerY * world() - getHeight() / 2.0;
            int left = zoom == 0 ? 0 : (int)Math.floor(originX / pixels), top = (int)Math.floor(originY / pixels);
            int right = zoom == 0 ? 0 : (int)Math.floor((originX + getWidth() - 1) / pixels), bottom = (int)Math.floor((originY + getHeight() - 1) / pixels);
            List<MapTileSource.Tile> placed = new ArrayList<>();
            for (int y = Math.max(0, top); y <= Math.min(count - 1, bottom); y++) {
                for (int x = left; x <= right; x++) {
                    placed.add(new MapTileSource.Tile(zoom, Math.floorMod(x, count), y, (float)(x * pixels - originX), (float)(y * pixels - originY)));
                }
            }
            tiles.setViewport(placed);
            if (s2Layer14 || s2Layer17) scheduleGrid();
            invalidate();
        }

        protected void onDraw(Canvas canvas) {
            canvas.drawColor(MapTheme.dark() ? 0xff262626 : 0xffebebe8);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.FILL);
            for (MapTileSource.Tile tile : tiles.tiles()) {
                Bitmap bitmap = tiles.bitmap(tile.key);
                float pixels = (float)displayedTileSize();
                RectF bounds = new RectF(tile.left, tile.top, tile.left + pixels, tile.top + pixels);
                if (bitmap != null) canvas.drawBitmap(bitmap, null, bounds, paint);
                else drawFallback(canvas, tile, bounds);
            }
            drawGrid(canvas);
            poiLayer.draw(canvas);
            drawRoute(canvas,false);
            float markerX = (float)(getWidth() / 2.0 + MapProjection.deltaX(MapProjection.x(longitude), centerX) * world());
            float markerY = (float)(getHeight() / 2.0 + (MapProjection.y(latitude) - centerY) * world());
            float radius = Math.max(8, tileSize / 28f);
            if (hasSelection) {
                paint.setColor(Color.WHITE); canvas.drawCircle(markerX, markerY, radius + 3, paint);
                paint.setColor(Color.rgb(197, 35, 52)); canvas.drawCircle(markerX, markerY, radius, paint);
                paint.setColor(Color.WHITE); canvas.drawCircle(markerX, markerY, radius / 3, paint);
            }
            drawRoute(canvas,true);
            drawCurrentLocation(canvas);
        }

        private void drawGrid(Canvas canvas) {
            if (grid == null) return;
            int saved = canvas.save();
            float scale = (float)(world()/grid.pixels);
            canvas.translate((float)(getWidth()/2.0+MapProjection.deltaX(grid.x,centerX)*world()),
                (float)(getHeight()/2.0+(grid.y-centerY)*world()));
            canvas.scale(scale,scale);
            paint.setStyle(Paint.Style.STROKE);
            if (grid.coarse!=null) {
                paint.setStrokeWidth(Math.max(1.5f,tileSize/150f)/scale); paint.setColor(0x994a90d9);
                canvas.drawPath(grid.coarse,paint);
            }
            if (grid.fine!=null) {
                paint.setStrokeWidth(Math.max(1f,tileSize/260f)/scale); paint.setColor(0x774a90d9);
                canvas.drawPath(grid.fine,paint);
            }
            canvas.restoreToCount(saved);
            paint.setStyle(Paint.Style.FILL);
        }

        /** Independent of the destination: selecting or searching never changes this position. */
        private void drawCurrentLocation(Canvas canvas) {
            double lat=Control.engine.latitude,lon=Control.engine.longitude;
            if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)return;
            float x=projectX(lon),y=projectY(lat),radius=dp(getContext(),5);
            if(x < -radius*3 || x > getWidth()+radius*3 || y < -radius*3 || y > getHeight()+radius*3)return;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x403493fa);canvas.drawCircle(x,y,radius*2.5f,paint);
            paint.setColor(Color.WHITE);canvas.drawCircle(x,y,radius+dp(getContext(),2),paint);
            paint.setColor(0xff1674e8);canvas.drawCircle(x,y,radius,paint);
        }

        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if(!closed){removeCallbacks(locationRefresh);post(locationRefresh);}
        }

        private void drawFallback(Canvas canvas, MapTileSource.Tile tile, RectF target) {
            for (int z=tile.zoom-1; z>=0; z--) {
                int factor=1 << (tile.zoom-z);
                Bitmap parent=tiles.bitmap(z+"-"+(tile.x/factor)+"-"+(tile.y/factor));
                if (parent==null) continue;
                int width=parent.getWidth(), height=parent.getHeight();
                int left=(tile.x%factor)*width/factor, top=(tile.y%factor)*height/factor;
                Rect source=new Rect(left,top,left+Math.max(1,width/factor),top+Math.max(1,height/factor));
                canvas.drawBitmap(parent,source,target,paint);
                break;
            }
            // On a zoom-out the four children may already cover all or part of the target in detail.
            int next=tile.zoom+1;
            if (next>19) return;
            float half=target.width()/2;
            for (int y=0;y<2;y++) for (int x=0;x<2;x++) {
                Bitmap child=tiles.bitmap(next+"-"+(tile.x*2+x)+"-"+(tile.y*2+y));
                if (child==null) continue;
                float left=target.left+half*x, top=target.top+half*y;
                canvas.drawBitmap(child,null,new RectF(left,top,left+half,top+half),paint);
            }
        }
        private float projectX(double lon){return (float)(getWidth()/2.0+MapProjection.deltaX(MapProjection.x(lon),centerX)*world());}
        private float projectY(double lat){return (float)(getHeight()/2.0+(MapProjection.y(lat)-centerY)*world());}

        /** Each segment takes the shortest horizontal wrap, splitting at the dateline when needed. */
        private void drawRoute(Canvas canvas,boolean markers) {
            if(route.isEmpty() || getWidth()<=0 || getHeight()<=0)return;
            double pixels=world();float radius=Math.max(11,tileSize/20f);
            int saved=canvas.save();
            if(zoom==0)canvas.clipRect((float)((getWidth()-pixels)/2),(float)((getHeight()-pixels)/2),(float)((getWidth()+pixels)/2),(float)((getHeight()+pixels)/2));
            paint.setStyle(Paint.Style.FILL);paint.setStrokeWidth(Math.max(2,tileSize/90f));
            for(int i=0;i<route.size();i++) {
                double[] point=route.get(i);
                double pointX=MapProjection.x(point[1]);
                double x=getWidth()/2.0+MapProjection.deltaX(pointX,centerX)*pixels;
                double y=getHeight()/2.0+(MapProjection.y(point[0])-centerY)*pixels;
                if(!markers && i>0) {
                    double[] previous=route.get(i-1);
                    double previousX=MapProjection.x(previous[1]);
                    double start=getWidth()/2.0+MapProjection.deltaX(previousX,centerX)*pixels;
                    double end=start+MapProjection.deltaX(pointX,previousX)*pixels;
                    double startY=getHeight()/2.0+(MapProjection.y(previous[0])-centerY)*pixels;
                    int first=(int)Math.ceil(-Math.max(start,end)/pixels),last=(int)Math.floor((getWidth()-Math.min(start,end))/pixels);
                    paint.setColor(routeVisited>=0&&i<=routeVisited?Color.rgb(154,160,166):Color.rgb(25,103,190));
                    for(int repeat=first;repeat<=last && repeat<first+32;repeat++)canvas.drawLine((float)(start+repeat*pixels),(float)startY,(float)(end+repeat*pixels),(float)y,paint);
                }
                if(markers) {
                    int first=(int)Math.ceil((-radius-x)/pixels),last=(int)Math.floor((getWidth()+radius-x)/pixels);
                    for(int repeat=first;repeat<=last && repeat<first+32;repeat++) {
                        float shownX=(float)(x+repeat*pixels),shownY=(float)y;
                        if(shownY < -radius || shownY > getHeight()+radius)continue;
                        paint.setColor(Color.WHITE);canvas.drawCircle(shownX,shownY,radius+2,paint);
                        paint.setColor(routeVisited<0?Color.rgb(25,103,190):i<routeVisited?Color.rgb(154,160,166):i==routeVisited?Color.rgb(30,142,62):Color.rgb(25,103,190));
                        canvas.drawCircle(shownX,shownY,radius,paint);
                        paint.setTextSize(radius*1.1f);paint.setTextAlign(Paint.Align.CENTER);paint.setColor(Color.WHITE);
                        int label=routeLabels!=null&&i<routeLabels.length?routeLabels[i]:i+1;
                        Paint.FontMetrics font=paint.getFontMetrics();canvas.drawText(Integer.toString(label),shownX,shownY-(font.ascent+font.descent)/2,paint);
                    }
                }
            }
            canvas.restoreToCount(saved);
        }

        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked()==MotionEvent.ACTION_DOWN) {
                dragged = !fling.isFinished();
                fling.forceFinished(true);
            }
            gestures.onTouchEvent(event);
            pinch.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    downX = previousX = event.getX(); downY = previousY = event.getY(); multiTouch = false; return true;
                case MotionEvent.ACTION_POINTER_DOWN: multiTouch = true; return true;
                case MotionEvent.ACTION_MOVE:
                    if (multiTouch) return true;
                    float x = event.getX(), y = event.getY();
                    if (Math.hypot(x - downX, y - downY) > slop) dragged = true;
                    if (dragged && (zoom != 0 || zoomScale>1)) {
                        centerX = MapProjection.offsetX(centerX, previousX - x, world());
                        centerY = MapProjection.offsetY(centerY, previousY - y, world());
                        viewportChanged();
                    }
                    previousX = x; previousY = y; return true;
                case MotionEvent.ACTION_UP:
                    boolean insideWorld = zoom != 0 || (Math.abs(event.getX() - getWidth() / 2.0) <= world() / 2 && Math.abs(event.getY() - getHeight() / 2.0) <= world() / 2);
                    if (!dragged && !multiTouch) {
                        // A tap selects the marker. Movement still requires an explicit action.
                        List<JSONObject> hits = poiLayer.hasLayers() ? poiLayer.hits(event.getX(), event.getY()) : Collections.<JSONObject>emptyList();
                        if (!hits.isEmpty()) {
                            performClick();
                            poiLayer.choose(hits, point -> {
                                latitude=point.optDouble("lat"); longitude=point.optDouble("lon");
                                selectedPoi=point; placeName=point.optString("name", "");
                                if (placeName.isEmpty()) placeName=poiLayer.poiShortLabel(point);
                                updateSelection(); invalidate();
                            });
                            getParent().requestDisallowInterceptTouchEvent(false); return true;
                        }
                        if (insideWorld) {
                            longitude = MapProjection.longitude(MapProjection.offsetX(centerX, event.getX() - getWidth() / 2.0, world()));
                            latitude = MapProjection.latitude(MapProjection.offsetY(centerY, event.getY() - getHeight() / 2.0, world()));
                            selectedPoi=null; placeName=null; updateSelection(); invalidate(); performClick();
                        }
                    }
                    getParent().requestDisallowInterceptTouchEvent(false); return true;
                case MotionEvent.ACTION_CANCEL: getParent().requestDisallowInterceptTouchEvent(false); return true;
                default: return true;
            }
        }
        public void computeScroll() {
            if (closed || !fling.computeScrollOffset()) return;
            int x=fling.getCurrX(), y=fling.getCurrY();
            centerX=MapProjection.offsetX(centerX,x-flingX,world());
            centerY=MapProjection.offsetY(centerY,y-flingY,world());
            flingX=x; flingY=y;
            viewportChanged(); postInvalidateOnAnimation();
        }
        public boolean performClick() { super.performClick(); return true; }

        void close() {
            removeCallbacks(locationRefresh);
            if (closed) return;
            closed = true;
            poiLayer.close();
            fling.forceFinished(true);
            removeCallbacks(gridRequest); gridWorker.shutdownNow();
            tiles.close();
        }
        protected void onDetachedFromWindow() { close(); super.onDetachedFromWindow(); }
    }

}
