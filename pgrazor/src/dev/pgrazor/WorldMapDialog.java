package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Color;
import android.graphics.Paint;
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
        Context ui = Theme.wrap(activity); // themed chrome; the map view itself keeps the real Activity
        ResponsiveLayout layout = new ResponsiveLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 12);
        layout.setPadding(pad, pad, pad, pad);
        TextView hint = label(ui, "Blue dot: you. Red pin: destination. Drag to pan; pinch to zoom.", 13);
        layout.addView(hint);
        TextView selected = label(ui, "", 15);
        selected.setPadding(0, dp(activity, 8), 0, dp(activity, 8));
        LinearLayout selectionRow = new LinearLayout(ui);
        selectionRow.setGravity(Gravity.CENTER_VERTICAL);
        layout.addView(selected);
        Button saved = button(ui, "Favorites");
        selectionRow.addView(saved, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
        Button hotspots = button(ui, "Hotspots");
        selectionRow.addView(hotspots, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
        Button routeMode = button(ui, "Route"); routeMode.setContentDescription("Open route builder");
        routeMode.setVisibility(route == null ? View.GONE : View.VISIBLE);
        selectionRow.addView(routeMode,new LinearLayout.LayoutParams(dp(activity, 64),dp(activity, 48)));
        layout.addView(selectionRow);
        TextView attribution = label(ui, "", 12);
        attribution.setGravity(Gravity.RIGHT);
        attribution.setPadding(0, 0, 0, dp(activity, 6));
        attribution.setText(Html.fromHtml("© <a href=\"https://www.openstreetmap.org/copyright\">OpenStreetMap contributors</a>", Html.FROM_HTML_MODE_LEGACY));
        attribution.setMovementMethod(LinkMovementMethod.getInstance());
        layout.addView(attribution);
        TextView status = label(ui, "Loading map…", 12);
        MapView map = new MapView(activity, latitude, longitude, selected, status);
        final AlertDialog[] hotspotsDialog = {null}, cooldownDialog = {null};
        hotspots.setOnClickListener(v -> {
            if(hotspotsDialog[0]!=null && hotspotsDialog[0].isShowing())return;
            hotspotsDialog[0]=HotspotsDialog.show(activity,spot->{map.select(spot.latitude,spot.longitude);});
        });
        Button search = button(ui, "Search places, addresses or coordinates");
        layout.addView(search, new LinearLayout.LayoutParams(-1, dp(activity, 48)));
        final AlertDialog[] searchDialog = {null};
        search.setOnClickListener(v -> {
            if(searchDialog[0]!=null && searchDialog[0].isShowing()) return;
            searchDialog[0]=MapSearchDialog.show(activity, MapProjection.latitude(map.centerY),
                MapProjection.longitude(map.centerX), (lat,lon) -> map.select(lat,lon));
        });
        LinearLayout layers=new LinearLayout(ui);
        SharedPreferences preferences=AccountProfiles.preferences(activity,"pgrazor-map");
        String[] names={"Stops","Gyms","Raids","S2 L14","S2 L17"};
        for(int i=0;i<names.length;i++){
            final int bit=i;CheckBox toggle=new CheckBox(ui);toggle.setText(names[i]);toggle.setTextSize(13);
            boolean enabled=preferences.getBoolean(names[i],false);if(enabled)map.setLayer(bit,true);toggle.setChecked(enabled);
            final String key=names[i];toggle.setOnCheckedChangeListener((b,on)->{map.setLayer(bit,on);preferences.edit().putBoolean(key,on).apply();map.refreshPois();});
            layers.addView(toggle,new LinearLayout.LayoutParams(-2,-2,1));
        }
        android.widget.HorizontalScrollView strip=new android.widget.HorizontalScrollView(ui);
        strip.setFillViewport(true);strip.addView(layers);layout.addView(strip);
        TextView coverage=label(ui,"Nearby locations loaded by the game",12);layout.addView(coverage);map.setPoiStatus(coverage);
        map.refreshPois();
        PlaceUi places = new PlaceUi(activity, ui, map, saved);
        saved.setOnClickListener(v -> places.openLibrary());
        layout.map = map;
        // The map fills the space left by the controls (see ResponsiveLayout); this is only a baseline height.
        layout.addView(map, new LinearLayout.LayoutParams(-1, dp(activity, 240)));
        CheckBox loop = new CheckBox(ui); loop.setText("Loop route"); loop.setTextSize(13);
        loop.setContentDescription("Repeat the route from the first stop after the last"); loop.setVisibility(View.GONE);
        LinearLayout routeTools = new LinearLayout(ui);
        routeTools.setGravity(Gravity.CENTER_VERTICAL);
        routeTools.addView(loop,new LinearLayout.LayoutParams(0,dp(activity,48),1));
        Button clearRoute=button(ui,"Clear route");
        clearRoute.setContentDescription("Clear all stops from the route draft");
        clearRoute.setVisibility(View.GONE);
        routeTools.addView(clearRoute,new LinearLayout.LayoutParams(dp(activity,112),dp(activity,48)));
        layout.addView(routeTools);
        // Each centers the map on its location and copies the coordinates.
        LinearLayout copyRow = new LinearLayout(ui);
        Button current=button(ui,"Copy my location"), pin=button(ui,"Copy pin location");
        current.setContentDescription("Center the map on your current in-game location and copy its coordinates");
        pin.setContentDescription("Center the map on the red pin and copy its coordinates");
        current.setOnClickListener(v -> {
            map.centerCurrentLocation();
            CoordinateClipboard.copy(activity, Control.engine.latitude, Control.engine.longitude, "Your location copied");
        });
        pin.setOnClickListener(v -> { map.centerSelection(); CoordinateClipboard.copy(activity, map.latitude, map.longitude, "Pin location copied"); });
        copyRow.addView(current, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
        copyRow.addView(pin, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
        layout.addView(copyRow);
        LinearLayout actions = new LinearLayout(ui);
        Button globe = button(ui, "World"), center = button(ui, "Selected"), retry = button(ui, "Retry");
        // The GPX menu button only exists when the route builder is available, and stays hidden until route mode.
        Button gpx = route == null ? null : button(ui, "GPX");
        if (gpx != null) { gpx.setContentDescription("Save, import, or export a GPX route"); gpx.setVisibility(View.GONE); }
        Button[] row = gpx == null ? new Button[] {globe, center, retry} : new Button[] {globe, center, retry, gpx};
        for (Button b : row) actions.addView(b, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
        globe.setOnClickListener(v -> map.worldView());
        center.setOnClickListener(v -> map.centerSelection()); retry.setOnClickListener(v -> map.retry());
        layout.addView(actions);
        layout.addView(status);
        RouteUi routes = route == null ? null : new RouteUi(activity,ui,map,routeMode,hint,globe,center,retry,gpx,clearRoute,loop,route,walk != null);
        if(routes!=null){routes.reopen=()->WorldMapDialog.show(activity,Control.engine.latitude,Control.engine.longitude,listener,walk,route);routes.teleport=listener;}
        AlertDialog.Builder builder = new AlertDialog.Builder(ui).setTitle("World map").setView(layout)
            .setNegativeButton("Cancel", null).setPositiveButton("Teleport", null);
        if (walk != null) builder.setNeutralButton("Walk here", null);
        AlertDialog dialog = builder.create();
        places.teleport = (lat, lon) -> { if (!listener.onDestination(lat, lon)) return false; dialog.dismiss(); return true; };
        if (walk != null) places.walk = (lat, lon) -> { if (!walk.onDestination(lat, lon)) return false; dialog.dismiss(); return true; };
        map.poiLayer.setDestinationActions(walk == null ? null : (lat, lon) -> {
            if (!walk.onDestination(lat, lon)) return false;
            dialog.dismiss(); return true;
        }, (latitudePoi, longitudePoi) -> {
            if (cooldownDialog[0] != null && cooldownDialog[0].isShowing()) return false;
            cooldownDialog[0] = TeleportDialog.confirm(activity, latitudePoi, longitudePoi, (lat, lon) -> {
                if (!listener.onDestination(lat, lon)) return false;
                dialog.dismiss(); return true;
            });
            return false; // Keep details visible if the cooldown confirmation is cancelled.
        });
        DialogLifecycle.bind(activity, dialog, () -> { if(hotspotsDialog[0]!=null)hotspotsDialog[0].dismiss(); if(cooldownDialog[0]!=null)cooldownDialog[0].dismiss(); if(searchDialog[0]!=null)searchDialog[0].dismiss(); if(routes!=null)routes.close(); places.close(); map.close(); });
        dialog.setOnShowListener(d -> {
            Theme.fullScreen(dialog); Theme.style(layout); Theme.chrome(dialog);
            if(routes!=null)routes.attach(dialog);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if(routes!=null && routes.editing) { routes.start(); return; }
                if(cooldownDialog[0]!=null && cooldownDialog[0].isShowing())return;
                cooldownDialog[0]=TeleportDialog.confirm(activity,map.latitude,map.longitude,(lat,lon)->{
                    if(!listener.onDestination(lat,lon))return false;
                    dialog.dismiss();return true;
                });
            });
            if (walk != null) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                if (walk.onDestination(map.latitude, map.longitude)) dialog.dismiss();
            });
        });
        dialog.show();
        return dialog;
    }

    private static int dp(Context c, float value) { return Math.round(value * c.getResources().getDisplayMetrics().density); }
    private static TextView label(Context c, String text, int size) { TextView v = new TextView(c); v.setText(text); v.setTextSize(size); return v; }
    private static Button button(Context c, String text) { Button b = new Button(c); b.setText(text); b.setAllCaps(false); b.setTextSize(13); b.setPadding(0, 0, 0, 0); return b; }

    /** Route mode reuses the map toolbar and dialog action rather than consuming another row. */
    private static final class RouteUi {
        /** Manual builder cap; imported GPX routes may be larger, up to {@link #MAX}. */
        static final int LIMIT=50;
        static final int MAX=GpxCodec.MAX_POINTS;
        final Activity activity;
        final Context ui;
        final MapView map;
        final Button mode,add,undo,stops,gpx,clearRoute;
        final TextView hint;
        final CheckBox loop;
        final RouteListener listener;
        final boolean hasWalk;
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
        RouteUi(Activity activity,Context ui,MapView map,Button mode,TextView hint,Button add,Button undo,Button stops,Button gpx,Button clearRoute,CheckBox loop,RouteListener listener,boolean hasWalk) {
            this.activity=activity;this.ui=ui;this.map=map;this.mode=mode;this.hint=hint;this.loop=loop;
            this.add=add;this.undo=undo;this.stops=stops;this.gpx=gpx;this.clearRoute=clearRoute;this.listener=listener;this.hasWalk=hasWalk;
            clearRoute.setOnClickListener(v -> clearDraft());
            mode.setOnClickListener(v -> {editing=!editing;if(editing)maybeLoadPending();refresh();});
            add.setOnClickListener(v -> {if(editing)addStop();else map.worldView();});
            undo.setOnClickListener(v -> {if(editing)undo();else map.centerSelection();});
            stops.setOnClickListener(v -> {if(editing)showStops();else map.retry();});
            gpx.setOnClickListener(v -> {if(editing)GpxRouteDialog.menu(activity,this::sourceRoute,this::onGpxChosen);});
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
            mode.setText(editing ? "Map" : "Route");
            mode.setContentDescription(editing ? "Leave route builder without starting" : "Open route builder");
            MotionEngine.RouteSnapshot walked=editing?null:Control.engine.routeSnapshot();
            hint.setText(walked!=null ? walkedText(walked)
                : !editing ? "Blue dot: you. Red pin: destination. Tap to select; drag to pan."
                : big ? "GPX route: "+draft.size()+" stops. Tap Start to walk it in order."
                : "Route: "+draft.size()+"/"+LIMIT+" stops. Tap map, then Add stop.");
            add.setText(editing ? "Add stop" : "World"); add.setContentDescription(editing ? "Add selected destination as next route stop" : "Show world map");
            undo.setText(editing ? "Undo" : "Selected"); undo.setContentDescription(editing ? "Undo last route stop" : "Center selected destination");
            stops.setText(editing ? "Stops ("+draft.size()+")" : "Retry"); stops.setContentDescription(editing ? "View ordered route stops and clear route" : "Retry map tiles");
            gpx.setText("GPX"); gpx.setVisibility(editing ? View.VISIBLE : View.GONE);
            clearRoute.setVisibility(editing ? View.VISIBLE : View.GONE);clearRoute.setEnabled(!draft.isEmpty());
            add.setEnabled(!editing || draft.size()<LIMIT);undo.setEnabled(!editing || !draft.isEmpty());
            loop.setVisibility(editing ? View.VISIBLE : View.GONE); // route-only toggle; defaults to stopping at the last stop
            if(parent!=null) {
                parent.setTitle(editing ? "Build route" : "World map");
                Button action=parent.getButton(AlertDialog.BUTTON_POSITIVE);
                action.setText(editing ? "Start route" : "Teleport");
                action.setContentDescription(editing ? "Start route in numbered stop order" : "Teleport to selected destination");
                action.setEnabled(!editing || (draft.size()>=(imported?1:2) && draft.size()<=MAX));
                Button walk=parent.getButton(AlertDialog.BUTTON_NEUTRAL);
                if(walk!=null && hasWalk)walk.setVisibility(editing ? View.GONE : View.VISIBLE);
            }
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
            choose.setOnShowListener(d->Theme.chrome(choose));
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
        final Button opener;
        final Handler main = new Handler(Looper.getMainLooper());
        final ThreadPoolExecutor storage = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<Runnable>(8));
        final List<AlertDialog> dialogs = new ArrayList<>();
        SavedPlaces places;
        boolean closed;
        // Set once the map dialog exists: they apply a favorite and close the map, like its own buttons.
        QuickLocationDialogs.TeleportTarget teleport, walk;
        PlaceUi(Activity activity, Context ui, MapView map, Button opener) { this.activity = activity; this.ui = ui; this.map = map; this.opener = opener; }
        private SavedPlaces store() { if (places == null) places = new SavedPlaces(activity); return places; }
        private void show(AlertDialog dialog) {
            if (closed) return;
            dialogs.add(dialog);
            dialog.setOnDismissListener(d -> dialogs.remove(dialog));
            Theme.prepare(dialog);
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
                        entry -> map.select(entry.latitude, entry.longitude), () -> { if (!closed) openLibrary(); }));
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
                                dialog.dismiss(); library.dismiss(); Toast.makeText(activity, "Added " + entry.name + " to Favorites", Toast.LENGTH_SHORT).show(); openLibrary();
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

    /** Give the map the space left after controls, rather than guessing from physical screen orientation. */
    private static final class ResponsiveLayout extends LinearLayout {
        View map;
        final int maximumMapHeight;
        ResponsiveLayout(Activity activity) { super(activity); maximumMapHeight = dp(activity, 420); }
        protected void onMeasure(int widthSpec, int heightSpec) {
            if (map != null) {
                int reserved = getPaddingTop() + getPaddingBottom();
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i);
                    if (child == map || child.getVisibility() == View.GONE) continue;
                    measureChildWithMargins(child, widthSpec, 0, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0);
                    LinearLayout.LayoutParams params = (LinearLayout.LayoutParams)child.getLayoutParams();
                    reserved += child.getMeasuredHeight() + params.topMargin + params.bottomMargin;
                }
                // Fill the space left by the controls so the actions stay visible; never a fixed height that pushes them off screen.
                int mode = MeasureSpec.getMode(heightSpec);
                int available;
                if (mode == MeasureSpec.UNSPECIFIED) available = maximumMapHeight;
                else {
                    available = Math.max(0, MeasureSpec.getSize(heightSpec) - reserved);

                }
                map.getLayoutParams().height = available;
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static final class MapView extends View {
        private final TextView selectionLabel;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final int tileSize, slop;
        private final MapTileSource tiles;
        private final MapPoiLayer poiLayer;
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
                public int zoom() { return zoom; }
                public void onTilesChanged() { invalidate(); }
            }, status, new File(activity.getCacheDir(), "pgrazor-map-tiles-v1"));
            poiLayer = new MapPoiLayer(activity, Theme.wrap(activity), new MapPoiLayer.Projector() {
                public float screenX(double lon) { return projectX(lon); }
                public float screenY(double lat) { return projectY(lat); }
                public int width() { return getWidth(); }
                public int height() { return getHeight(); }
            }, new MapPoiLayer.Snapshots() {
                public void setOpen(boolean open) { Control.setMapPoiOpen(open); }
                public String read() { return Control.mapPoiSnapshot(); }
            }, this::invalidate);
            setContentDescription("World map. Blue dot is your current location; red pin is the destination. Drag to pan, pinch to zoom, tap to select destination.");
            // Use the activity hardware renderer; tile I/O stays on the worker.
            pinch=new ScaleGestureDetector(activity,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                public boolean onScaleBegin(ScaleGestureDetector detector){multiTouch=true;return true;}
                public boolean onScale(ScaleGestureDetector detector){
                    double old=world(),minimum=Math.max(1,Math.min(getWidth(),getHeight()));
                    double next=Math.max(minimum,Math.min(tileSize*Math.pow(2,19),old*detector.getScaleFactor()));
                    double dx=detector.getFocusX()-getWidth()/2.0,dy=detector.getFocusY()-getHeight()/2.0;
                    double anchorX=MapProjection.offsetX(centerX,dx,old),anchorY=MapProjection.offsetY(centerY,dy,old);
                    zoom=Math.max(0,Math.min(19,(int)Math.floor(Math.log(next/tileSize)/Math.log(2))));
                    zoomScale=next/((zoom==0?minimum:tileSize)*(1<<zoom));
                    centerX=MapProjection.offsetX(anchorX,-dx,next);centerY=MapProjection.offsetY(anchorY,-dy,next);
                    viewportChanged();return true;
                }
            });
            updateSelection();
        }

        private boolean s2Layer14, s2Layer17, gridLoading;
        private final java.util.concurrent.ExecutorService gridWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
        private final Runnable gridRequest = this::loadGrid;
        private int gridRevision;
        private Grid grid;
        void setLayer(int index, boolean on) {
            if (index < 3) { poiLayer.setLayer(1 << index, on); return; }
            if (index == 3) s2Layer14 = on; else s2Layer17 = on;
            grid = null;
            scheduleGrid();
            invalidate();
        }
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


        void setPoiStatus(TextView view) { poiLayer.setStatusView(view); }
        void refreshPois() { poiLayer.refresh(); }

        private void updateSelection() {
            selectionLabel.setText(String.format(Locale.US, "Selected: %.6f, %.6f", latitude, longitude));
        }
        private double displayedTileSize() { return (zoom == 0 ? Math.max(1, Math.min(getWidth(), getHeight())) : tileSize)*zoomScale; }
        private double world() { return MapProjection.worldPixels(zoom, displayedTileSize()); }
        void zoom(int amount) { int next = Math.max(0, Math.min(19, zoom + amount)); if (next != zoom) { zoom = next; viewportChanged(); } }
        void worldView() { zoomScale=1; zoom = 0; centerX = .5; centerY = .5; viewportChanged(); }
        void centerCurrentLocation() {
            double lat=Control.engine.latitude,lon=Control.engine.longitude;
            if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)return;
            zoomScale=1;if(zoom==0)zoom=14;
            centerX=MapProjection.x(lon);centerY=MapProjection.y(lat);viewportChanged();
        }
        void centerSelection() { zoomScale=1; if (zoom == 0) zoom = 14; centerX = MapProjection.x(longitude); centerY = MapProjection.y(latitude); viewportChanged(); }
        void select(double latitude, double longitude) {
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
                for (int x = left; x <= right && placed.size() < 32; x++) {
                    placed.add(new MapTileSource.Tile(zoom, Math.floorMod(x, count), y, (float)(x * pixels - originX), (float)(y * pixels - originY)));
                }
            }
            tiles.setViewport(placed);
            if (s2Layer14 || s2Layer17) scheduleGrid();
            invalidate();
        }

        protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.rgb(225, 231, 234));
            paint.setStyle(Paint.Style.FILL);
            for (MapTileSource.Tile tile : tiles.tiles()) {
                Bitmap bitmap = tiles.bitmap(tile.key);
                float pixels = (float)displayedTileSize();
                RectF bounds = new RectF(tile.left, tile.top, tile.left + pixels, tile.top + pixels);
                if (bitmap != null) canvas.drawBitmap(bitmap, null, bounds, paint);
                else if(!drawParent(canvas,tile,bounds)) {
                    paint.setColor(Color.rgb(202, 211, 216)); paint.setStyle(Paint.Style.STROKE); canvas.drawRect(bounds, paint); paint.setStyle(Paint.Style.FILL);
                }
            }
            poiLayer.draw(canvas);
            drawGrid(canvas);
            drawRoute(canvas,false);
            float markerX = (float)(getWidth() / 2.0 + MapProjection.deltaX(MapProjection.x(longitude), centerX) * world());
            float markerY = (float)(getHeight() / 2.0 + (MapProjection.y(latitude) - centerY) * world());
            float radius = Math.max(8, tileSize / 28f);
            paint.setColor(Color.WHITE); canvas.drawCircle(markerX, markerY, radius + 3, paint);
            paint.setColor(Color.rgb(197, 35, 52)); canvas.drawCircle(markerX, markerY, radius, paint);
            paint.setColor(Color.WHITE); canvas.drawCircle(markerX, markerY, radius / 3, paint);
            drawRoute(canvas,true);
            drawCurrentLocation(canvas);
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

        private boolean drawParent(Canvas canvas,MapTileSource.Tile tile,RectF bounds){
            for(int z=tile.zoom-1;z>=Math.max(0,tile.zoom-5);z--){int factor=1<<(tile.zoom-z);Bitmap parent=tiles.bitmap(z+"-"+(tile.x/factor)+"-"+(tile.y/factor));if(parent==null)continue;
                int size=256/factor,x=(tile.x%factor)*size,y=(tile.y%factor)*size;
                canvas.drawBitmap(parent,new Rect(x,y,x+size,y+size),bounds,paint);return true;
            }return false;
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
            pinch.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    downX = previousX = event.getX(); downY = previousY = event.getY(); dragged = false; multiTouch = false; return true;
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
                        // Browsing marker details never moves the destination; movement needs an explicit action.
                        List<JSONObject> hits = poiLayer.hasLayers() ? poiLayer.hits(event.getX(), event.getY()) : Collections.<JSONObject>emptyList();
                        if (!hits.isEmpty()) { performClick(); poiLayer.openDetails(hits); getParent().requestDisallowInterceptTouchEvent(false); return true; }
                        if (insideWorld) {
                            longitude = MapProjection.longitude(MapProjection.offsetX(centerX, event.getX() - getWidth() / 2.0, world()));
                            latitude = MapProjection.latitude(MapProjection.offsetY(centerY, event.getY() - getHeight() / 2.0, world()));
                            updateSelection(); invalidate(); performClick();
                        }
                    }
                    getParent().requestDisallowInterceptTouchEvent(false); return true;
                case MotionEvent.ACTION_CANCEL: getParent().requestDisallowInterceptTouchEvent(false); return true;
                default: return true;
            }
        }
        public boolean performClick() { super.performClick(); return true; }

        void close() {
            removeCallbacks(locationRefresh);
            if (closed) return;
            closed = true;
            poiLayer.close();
            removeCallbacks(gridRequest); gridWorker.shutdownNow();
            tiles.close();
        }
        protected void onDetachedFromWindow() { close(); super.onDetachedFromWindow(); }
    }
}
