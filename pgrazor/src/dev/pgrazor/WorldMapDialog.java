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
import android.widget.FrameLayout;
import org.json.JSONObject;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.OverScroller;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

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

    /** Only the Pad-owned map participates in resume. Other pickers have their own parent dialogs. */
    static final class Session {
        private AlertDialog dialog;
        private java.util.function.Supplier<State> capture;
        private Runnable favorites;
        boolean openFavorites(){
            if(dialog==null || !dialog.isShowing() || favorites==null)return false;
            favorites.run();
            return true;
        }
        State save(){return dialog!=null && dialog.isShowing() ? capture.get() : null;}
    }

    /** A browsing position, independent of the player position and any pending destination action. */
    static final class State {
        final double latitude,longitude,centerX,centerY,zoomScale;
        final String placeName;
        final int zoom;
        final SearchDraft search;
        final boolean editing,imported,loop;
        final String routeName;
        final double[][] points;
        final FavoritesDialog.State favorites;
        final GpxRouteDialog.SavedState savedRoutes;
        final int hotspotsY,stopsY,gpxY;
        State(MapView map,MapSearchDialog.Controller lookup,RouteUi routes,
              FavoritesDialog places,DialogNavigation.ListWindow hotspots){
            latitude=map.latitude;longitude=map.longitude;
            placeName=map.placeName;
            centerX=map.centerX;centerY=map.centerY;zoom=map.zoom;zoomScale=map.zoomScale;
            search=lookup!=null && lookup.dialog.isShowing() ? new SearchDraft(lookup.input) : null;
            editing=routes.editing;imported=routes.imported;loop=routes.loop.isChecked();
            routeName=routes.routeName;points=routes.toArray();
            favorites=places==null?null:places.save();
            hotspotsY=hotspots.position();
            stopsY=routes.stopList.position();
            gpxY=routes.gpxMenu.position();
            savedRoutes=routes.savedRoutes==null?null:routes.savedRoutes.save();
        }
    }
    public static AlertDialog show(Activity activity, double latitude, double longitude, DestinationListener listener, DestinationListener walk, RouteListener route) {
        return show(null,null,activity,latitude,longitude,listener,walk,route);
    }

    static AlertDialog show(Session session, State previous, Activity activity, double latitude, double longitude, DestinationListener listener, DestinationListener walk, RouteListener route) {
        if(previous!=null){latitude=previous.latitude;longitude=previous.longitude;}
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude) || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180)
            throw new IllegalArgumentException("Invalid map coordinates");
        Context ui = Theme.wrap(activity); // themed chrome; the map view itself keeps the real Activity
        AcrylicPanel.Backdrop backdrop = AcrylicPanel.Backdrop.create();
        MapChrome chrome = new MapChrome(ui, backdrop);
        MapView map = new MapView(activity, latitude, longitude, chrome, backdrop);
        FrameLayout layout = new MapFrame(ui, map);
        layout.addView(map, new FrameLayout.LayoutParams(-1, -1));
        layout.addView(chrome, new FrameLayout.LayoutParams(-1, -1));
        if(previous!=null){
            map.centerX=previous.centerX;map.centerY=previous.centerY;
            map.zoom=previous.zoom;map.zoomScale=previous.zoomScale;
            map.placeName=previous.placeName;
        }
        final AlertDialog[] cooldownDialog = {null};
        DialogNavigation.ListWindow hotspotsDialog = new DialogNavigation.ListWindow();
        Runnable openHotspots = () -> {
            if(!hotspotsDialog.showing()) HotspotsDialog.show(activity,
                    spot -> map.select(spot.latitude, spot.longitude, spot.name), hotspotsDialog, false);
        };
        chrome.hotspots.setOnClickListener(v -> openHotspots.run());
        final MapSearchDialog.Controller[] lookup = {null};
        java.util.function.Consumer<SearchDraft> openSearch=draft->{
            if(lookup[0]!=null && lookup[0].dialog.isShowing())return;
            lookup[0]=MapSearchDialog.open(activity, MapProjection.latitude(map.centerY),
                MapProjection.longitude(map.centerX), place -> map.select(place.latitude, place.longitude, place.name), draft);
        };
        chrome.search.setOnClickListener(v -> openSearch.accept(null));
        SharedPreferences preferences=AccountProfiles.preferences(activity,"pgrazor-map");
        for(int i=0;i<MapChrome.LAYERS.length;i++){
            final int index=i;final String key=MapChrome.LAYERS[i];
            boolean enabled=preferences.getBoolean(key,false);if(enabled)map.setLayer(index,true);
            chrome.layerSwitches[i].setChecked(enabled);
            chrome.layerSwitches[i].setOnCheckedChangeListener((b,on)->{map.setLayer(index,on);preferences.edit().putBoolean(key,on).apply();map.refreshPois();});
        }
        map.setPoiStatus(chrome.coverage);
        map.refreshPois();
        chrome.worldView.setOnClickListener(v -> {chrome.showLayers(false);map.worldView();});
        chrome.copyMine.setOnClickListener(v -> {
            chrome.showLayers(false);map.centerCurrentLocation();
            CoordinateClipboard.copy(activity, Control.engine.latitude, Control.engine.longitude, "Your location copied");
        });
        chrome.locate.setOnClickListener(v -> map.centerCurrentLocation());
        chrome.coordinates.setOnClickListener(v -> map.centerSelection());
        chrome.copyPin.setOnClickListener(v -> CoordinateClipboard.copy(activity, map.latitude, map.longitude, "Pin location copied"));
        chrome.problem.setOnClickListener(v -> map.retry());
        chrome.route.setVisibility(route == null ? View.GONE : View.VISIBLE);
        chrome.walk.setVisibility(walk == null ? View.GONE : View.VISIBLE);
        RouteUi routes = route == null ? null : new RouteUi(activity,ui,map,chrome,route);
        if(routes!=null){routes.reopen=()->WorldMapDialog.show(activity,Control.engine.latitude,Control.engine.longitude,listener,walk,route);routes.teleport=listener;}
        AlertDialog dialog = Theme.builder(ui).setView(layout).create();
        chrome.close.setOnClickListener(v -> dialog.dismiss());
        QuickLocationDialogs.TeleportTarget teleportTarget = (lat, lon) -> { if (!listener.onDestination(lat, lon)) return false; dialog.dismiss(); return true; };
        QuickLocationDialogs.TeleportTarget walkTarget = walk == null ? null : (lat, lon) -> { if (!walk.onDestination(lat, lon)) return false; dialog.dismiss(); return true; };
        final FavoritesDialog[] places = {null};
        java.util.function.BiConsumer<FavoritesDialog.State, Boolean> openPlaces = (state, savePin) -> {
            if (!dialog.isShowing()) return;
            if (places[0] != null) {
                if (places[0].save() != null) return;
                places[0].close();
            }
            places[0] = new FavoritesDialog(activity, dialog, teleportTarget, walkTarget,
                    entry -> map.select(entry.latitude, entry.longitude, entry.name), map.latitude, map.longitude);
            if (savePin) places[0].addSelected(map.placeName);
            else places[0].open(state);
        };
        chrome.favorites.setOnClickListener(v -> openPlaces.accept(null, false));
        chrome.savePin.setOnClickListener(v -> openPlaces.accept(null, true));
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
        }, routes == null ? null : routes::addStop);
        if(session!=null && routes!=null){
            session.dialog=dialog;
            session.favorites=()->openPlaces.accept(null, false);
            session.capture=()->routes.editing && GpxDocuments.picking(activity) ? null :
                    new State(map,lookup[0],routes,places[0],hotspotsDialog);
        }
        DialogLifecycle.bind(activity, dialog, () -> {
            if(session!=null && session.dialog==dialog){session.dialog=null;session.capture=null;session.favorites=null;}
            hotspotsDialog.close();
            if(cooldownDialog[0]!=null)cooldownDialog[0].dismiss();
            if(lookup[0]!=null)lookup[0].dialog.dismiss();
            if(routes!=null)routes.close();
            if(places[0]!=null)places[0].close();
            map.close();
        });
        dialog.setOnShowListener(d -> {
            Theme.edgeToEdge(dialog, chrome); Theme.chrome(dialog);
            if(routes!=null){
                routes.attach(dialog,previous);
                if(previous!=null && previous.savedRoutes!=null && routes.editing){
                    routes.savedRoutes.open(previous.savedRoutes);
                }else if(previous!=null && previous.stopsY>=0 && routes.editing){
                    routes.showStops();
                    routes.stopList.restore(previous.stopsY);
                }else if(previous!=null && previous.gpxY>=0 && routes.editing){
                    routes.showGpx();
                    routes.gpxMenu.restore(previous.gpxY);
                }
            }
        });
        chrome.teleport.setOnClickListener(v -> {
            if(cooldownDialog[0]!=null && cooldownDialog[0].isShowing())return;
            cooldownDialog[0]=TeleportDialog.confirm(activity,map.latitude,map.longitude,(lat,lon)->{
                if(!listener.onDestination(lat,lon))return false;
                dialog.dismiss();return true;
            });
        });
        if (walk != null) chrome.walk.setOnClickListener(v -> {
            if (walk.onDestination(map.latitude, map.longitude)) dialog.dismiss();
        });
        dialog.show();
        if(previous!=null){
            if(previous.search!=null)openSearch.accept(previous.search);
            else if(previous.favorites!=null)openPlaces.accept(previous.favorites, false);
            else if(previous.hotspotsY>=0){openHotspots.run();hotspotsDialog.restore(previous.hotspotsY);}
        }
        return dialog;
    }

    private static int dp(Context c, float value) { return Math.round(value * c.getResources().getDisplayMetrics().density); }

    /** The route draft. In route mode the card shows its tools in place of Walk here and Teleport. */
    private static final class RouteUi {
        /** Manual builder cap; imported GPX routes may be larger, up to {@link #MAX}. */
        static final int LIMIT=500;
        static final int MAX=GpxCodec.MAX_POINTS;
        final Activity activity;
        final Context ui;
        final MapView map;
        final MapChrome chrome;
        final CheckBox loop;
        final RouteListener listener;
        final List<double[]> draft=new ArrayList<>();
        final List<AlertDialog> dialogs=new ArrayList<>();
        final DialogNavigation.ListWindow stopList=new DialogNavigation.ListWindow();
        final DialogNavigation.ListWindow gpxMenu=new DialogNavigation.ListWindow();
        GpxRouteDialog.SavedRoutes savedRoutes;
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
        RouteUi(Activity activity,Context ui,MapView map,MapChrome chrome,RouteListener listener) {
            this.activity=activity;this.ui=ui;this.map=map;this.chrome=chrome;this.loop=chrome.loop;this.listener=listener;
            chrome.route.setOnClickListener(v -> {editing=!editing;if(editing)maybeLoadPending();refresh();});
            chrome.addStop.setOnClickListener(v -> addStop(map.latitude, map.longitude));
            chrome.undo.setOnClickListener(v -> undo());
            chrome.stops.setOnClickListener(v -> showStops());
            chrome.gpx.setOnClickListener(v -> showGpx());
            chrome.start.setOnClickListener(v -> start());
        }
        void showGpx(){GpxRouteDialog.menu(activity,this::sourceRoute,this::onGpxChosen,gpxMenu,savedRoutes);}
        void attach(AlertDialog parent,State previous) {
            this.parent=parent;
            savedRoutes=new GpxRouteDialog.SavedRoutes(activity,parent,this::onGpxChosen);
            if(previous!=null){
                editing=previous.editing;imported=previous.imported;routeName=previous.routeName;
                loop.setChecked(previous.loop);Collections.addAll(draft,previous.points);
            }else if(pendingRoute!=null){editing=true;maybeLoadPending();}
            refresh();
            ticker.postDelayed(progress,2000);
            if(previous!=null)return;
            // A route being walked is brought into view when the map opens on it.
            MotionEngine.RouteSnapshot walked=editing?null:Control.engine.routeSnapshot();
            if(walked!=null){double[] next=walked.points[Math.min(walked.visited,walked.points.length-1)];map.select(next[0],next[1]);}
        }
        void refresh() {
            if(draft.isEmpty())imported=false;
            boolean big=draft.size()>LIMIT;
            MotionEngine.RouteSnapshot walked=editing?null:Control.engine.routeSnapshot();
            chrome.setRouteMode(editing);
            chrome.route.setContentDescription(editing ? "Leave route builder without starting" : "Open route builder");
            chrome.caption.setText(walked!=null ? walkedText(walked)
                : !editing ? MapChrome.PICK_HINT
                : big ? "GPX route with "+draft.size()+" stops. Start walks it in order."
                : draft.size()+" of "+LIMIT+" stops. Tap the map, then Add stop.");
            chrome.stops.setText("Stops ("+draft.size()+")");
            MapChrome.enable(chrome.addStop,draft.size()<LIMIT);
            MapChrome.enable(chrome.undo,!draft.isEmpty());
            MapChrome.enable(chrome.start,draft.size()>=(imported?1:2) && draft.size()<=MAX);
            if(walked!=null)map.setWalkedRoute(walked);else map.setRoute(draft);
        }
        /** "12 of 140 stops done · next stop 13 · 2.3 km left" for the route being walked. */
        private String walkedText(MotionEngine.RouteSnapshot walked) {
            int total=shownTotal(walked),done=walked.visited,first=shownStop(walked,0)-1;
            int doneShown=walked.looping?done:Math.min(total,first+done);
            String next=walked.visited<walked.points.length?" · next stop "+shownStop(walked,walked.visited):"";
            return doneShown+" of "+total+" stops done"+next+" · "
                +RouteStart.distance(Control.engine.routeProgress().remainingMeters)+" left";
        }
        boolean addStop(double lat, double lon) {
            if (closed) return false;
            if(!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat)>90 || Math.abs(lon)>180) {
                Toast.makeText(activity,"Select valid coordinates for this stop.",Toast.LENGTH_SHORT).show();return false;
            }
            if (!editing) maybeLoadPending();
            if (draft.size() >= LIMIT) {
                Toast.makeText(activity, "Route already has " + draft.size() + " stops. You can add stops up to " + LIMIT + ".", Toast.LENGTH_SHORT).show();
                return false;
            }
            editing = true;
            draft.add(new double[]{lat,lon});
            refresh();
            return true;
        }
        void undo() {if(!draft.isEmpty())draft.remove(draft.size()-1);refresh();}
        void clearDraft() {draft.clear();imported=false;routeName="Route";WorldMapDialog.pendingRoute=null;refresh();}
        void showStops() {
            AlertDialog.Builder builder=Theme.builder(ui).setTitle("Route stops ("+draft.size()+(draft.size()>LIMIT?"":"/"+LIMIT)+")")
                .setNegativeButton("Close",null).setPositiveButton("Clear route",null);
            if(draft.isEmpty())builder.setMessage("Select a destination on the map and tap Add stop. Add at least two stops before starting.");
            AlertDialog dialog=builder.create();dialogs.add(dialog);
            if(!draft.isEmpty()){
                String[] rows=new String[draft.size()];
                for(int i=0;i<rows.length;i++)rows[i]=String.format(Locale.US,"Stop %d\n%.6f, %.6f",i+1,draft.get(i)[0],draft.get(i)[1]);
                stopList.track(dialog,ChoiceList.attachScrollable(dialog,rows,index -> {double[] stop=draft.get(index);map.select(stop[0],stop[1]);}));
            }else stopList.track(dialog,null);
            dialog.setOnDismissListener(d -> dialogs.remove(dialog));
            dialog.setOnShowListener(d -> {
                Theme.chrome(dialog);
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
            AlertDialog choose=ChoiceList.attach(Theme.builder(ui).setTitle("Start “"+routeName+"”")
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
        void close() {
            closed=true;
            ticker.removeCallbacks(progress);
            gpxMenu.close();
            if(savedRoutes!=null)savedRoutes.close();
            for(AlertDialog dialog:new ArrayList<>(dialogs))dialog.dismiss();
            draft.clear();
        }
    }

    /** Keep a wheel pinch together even when one of its contacts lands on a floating control. */
    private static final class MapFrame extends FrameLayout {
        private final MapView map;
        private boolean wheel, clipped, checkEdge;
        private double startSpan, startWorld;
        private float focusX, focusY, downX, downY;

        MapFrame(Context context, MapView map) {
            super(context);
            this.map = map;
        }

        private void beginWheel(MotionEvent event, float x, float y, double span) {
            // Cancel the first down before a button, map tap or fling can act on it.
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
            map.fling.forceFinished(true);
            wheel = true;
            startSpan = span;
            startWorld = map.world();
            focusX = x;
            focusY = y;
        }

        private void checkClippedWheel(MotionEvent event) {
            // A dropped second contact produces a duplicate MOVE at the exact time and position of DOWN.
            // Require that report plus diagonal movement towards a plausible off-screen contact.
            boolean history = event.getHistorySize() > 0;
            if ((history ? event.getHistoricalEventTime(0) : event.getEventTime()) == event.getDownTime()
                    && (history ? event.getHistoricalX(0) : event.getX()) == downX
                    && (history ? event.getHistoricalY(0) : event.getY()) == downY) checkEdge = true;
            if (!checkEdge || event.getEventTime() == event.getDownTime()) return;
            checkEdge = false;
            float offset = (float)MapProjection.clippedWheelOffset(downX, downY, event.getX() - downX,
                    event.getY() - downY, getWidth(), getHeight());
            if (offset <= 0) return;
            clipped = true;
            beginWheel(event, downX + offset, downY - offset, offset * Math.sqrt(8));
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                wheel = clipped = checkEdge = false;
                downX = event.getX(); downY = event.getY();
            } else if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() == 2) {
                float dx = event.getX(1) - event.getX(), dy = event.getY(1) - event.getY();
                if (MapProjection.wheelPinch(event.getEventTime() - event.getDownTime(), dx, dy)) {
                    double span = MapProjection.initialWheelSpan(Math.hypot(dx, dy), event.getX(), event.getY(), getWidth(), getHeight());
                    beginWheel(event, event.getX() + dx / 2, event.getY() + dy / 2, span);
                }
            } else if (!wheel && action == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1) {
                checkClippedWheel(event);
            }
            if (!wheel) return super.dispatchTouchEvent(event);
            boolean finished = action == (clipped ? MotionEvent.ACTION_UP : MotionEvent.ACTION_POINTER_UP);
            if ((action == MotionEvent.ACTION_MOVE || finished) && event.getPointerCount() == (clipped ? 1 : 2)) {
                double span = clipped ? 2 * Math.hypot(event.getX() - focusX, event.getY() - focusY)
                        : Math.hypot(event.getX(1) - event.getX(), event.getY(1) - event.getY());
                double steps = MapProjection.wheelSteps(span - startSpan, map.minimumWorld(), finished);
                map.wheelZoom(startWorld, steps, focusX, focusY);
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) wheel = false;
            return true;
        }
    }

    private static final class MapView extends View {
        private final MapChrome chrome;
        private final AcrylicPanel.Backdrop backdrop;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect parentSource = new Rect();
        private final RectF childBounds = new RectF();
        private final int tileSize, slop;
        private final MapTileSource tiles;
        private final MapPoiLayer poiLayer;
        private List<double[]> route = Collections.emptyList();
        /** For a route being walked: stops before this index are done; -1 for a draft. Labels: shown stop numbers. */
        private int routeVisited = -1;
        private boolean routeLooping;
        private int[] routeLabels;
        private volatile boolean closed;
        private double centerX, centerY, latitude, longitude;
        private String placeName;
        private int zoom = 14;
        private double zoomScale=1;
        private final ScaleGestureDetector pinch;
        private final GestureDetector gestures;
        private final OverScroller fling;
        private int flingX, flingY;
        private double pinchStartWorld, pinchRatio;
        private float downX, downY, previousX, previousY;
        private boolean dragged, multiTouch;
        private final Runnable locationRefresh = new Runnable() {
            public void run() {
                if(closed) return;
                invalidate(); // Refresh the live player marker without requesting new tiles.
                postDelayed(this, 250);
            }
        };

        MapView(Activity activity, double latitude, double longitude, MapChrome chrome, AcrylicPanel.Backdrop backdrop) {
            super(activity);
            this.latitude = latitude; this.longitude = longitude;
            centerX = MapProjection.x(longitude); centerY = MapProjection.y(latitude);
            this.chrome = chrome; this.backdrop = backdrop;
            tileSize = dp(activity, 256); slop = ViewConfiguration.get(activity).getScaledTouchSlop();
            tiles = new MapTileSource(new MapTileSource.Host() {
                public void onTilesChanged() { invalidate(); }
                public void onProblem(String message) { chrome.showProblem(message); }
            }, activity.getCacheDir());
            poiLayer = new MapPoiLayer(activity, Theme.wrap(activity), new MapPoiLayer.Projector() {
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
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onFling(MotionEvent down, MotionEvent up, float vx, float vy) {
                    if (multiTouch || !dragged || !canPan()) return false;
                    flingX = flingY = 0;
                    fling.fling(0, 0, -(int)vx, -(int)vy, Integer.MIN_VALUE, Integer.MAX_VALUE,
                            Integer.MIN_VALUE, Integer.MAX_VALUE);
                    postInvalidateOnAnimation();
                    return true;
                }
            });
            gestures.setIsLongpressEnabled(false);
            setContentDescription("World map. Blue dot is your current location; red pin is the destination. Drag to pan, pinch or use Ctrl+wheel to zoom, tap to select destination.");
            // Use the activity hardware renderer; tile I/O stays on the worker.
            pinch=new ScaleGestureDetector(activity,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                public boolean onScaleBegin(ScaleGestureDetector detector){multiTouch=true;pinchStartWorld=world();pinchRatio=1;return true;}
                public boolean onScale(ScaleGestureDetector detector){
                    pinchRatio *= detector.getScaleFactor();
                    zoomAt(MapProjection.pinchedWorld(pinchStartWorld, pinchRatio, minimumWorld(), maximumWorld()),
                            detector.getFocusX(), detector.getFocusY());
                    return true;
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
            chrome.coordinates.setText(CoordinateClipboard.text(latitude, longitude));
        }
        private double minimumWorld() { return Math.max(1, Math.min(getWidth(), getHeight())); }
        private double maximumWorld() { return MapProjection.worldPixels(19, tileSize); }
        private double displayedTileSize() { return (zoom == 0 ? minimumWorld() : tileSize)*zoomScale; }
        private double world() { return MapProjection.worldPixels(zoom, displayedTileSize()); }
        private void zoomAt(double next, float x, float y) {
            double old = world();
            if (closed || next == old || !Double.isFinite(next)) return;
            double dx = x - getWidth() / 2.0, dy = y - getHeight() / 2.0;
            double anchorX = MapProjection.offsetX(centerX, dx, old);
            double anchorY = MapProjection.offsetY(centerY, dy, old);
            zoom = next <= minimumWorld() ? 0 : Math.max(0, Math.min(19, (int)Math.floor(Math.log(next / tileSize) / Math.log(2))));
            zoomScale = next / MapProjection.worldPixels(zoom, zoom == 0 ? minimumWorld() : tileSize);
            centerX = MapProjection.offsetX(anchorX, -dx, next);
            centerY = MapProjection.offsetY(anchorY, -dy, next);
            viewportChanged();
        }
        private void wheelZoom(double startWorld, double steps, float x, float y) {
            zoomAt(MapProjection.wheelWorld(startWorld, steps, minimumWorld(), maximumWorld()), x, y);
        }

        @Override public boolean onGenericMotionEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_SCROLL && event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) {
                float steps = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (Float.isFinite(steps) && steps != 0) {
                    fling.forceFinished(true);
                    wheelZoom(world(), steps, event.getX(), event.getY());
                    return true;
                }
            }
            return super.onGenericMotionEvent(event);
        }
        void worldView() {
            fling.forceFinished(true);
            zoomScale=1; zoom = 0; centerX = .5; centerY = .5; viewportChanged();
        }
        void centerCurrentLocation() {
            fling.forceFinished(true);
            double lat=Control.engine.latitude,lon=Control.engine.longitude;
            if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)return;
            zoomScale=1;if(zoom==0)zoom=14;
            centerX=MapProjection.x(lon);centerY=MapProjection.y(lat);viewportChanged();
        }
        void centerSelection() {
            fling.forceFinished(true);
            zoomScale=1; if (zoom == 0) zoom = 14;
            centerX = MapProjection.x(longitude); centerY = MapProjection.y(latitude); viewportChanged();
        }
        void select(double latitude, double longitude) {
            select(latitude, longitude, null);
        }
        void select(double latitude, double longitude, String name) {
            placeName = name;
            this.latitude = latitude; this.longitude = longitude;
            zoom = 14;
            updateSelection();
            centerSelection();
        }
        void retry() { tiles.clearFailures(); viewportChanged(); }
        void setRoute(List<double[]> points) {
            List<double[]> copy=new ArrayList<>(points.size());
            for(double[] point:points)copy.add(new double[]{point[0],point[1]});
            route=copy;routeVisited=-1;routeLooping=false;routeLabels=null;invalidate();
        }
        /** The route being walked: done stops in gray, the next one in green, with its own stop numbers. */
        void setWalkedRoute(MotionEngine.RouteSnapshot walked) {
            List<double[]> copy=new ArrayList<>(walked.points.length);int[] labels=new int[walked.points.length];
            for(int i=0;i<walked.points.length;i++){copy.add(walked.points[i]);labels[i]=shownStop(walked,i);}
            route=copy;routeVisited=walked.visited;routeLooping=walked.looping;routeLabels=labels;invalidate();
        }
        protected void onSizeChanged(int w, int h, int oldw, int oldh) { viewportChanged(); }

        private void viewportChanged() {
            if (closed || getWidth() <= 0 || getHeight() <= 0) return;
            if (zoom == 0 && zoomScale<=1) { centerX = .5; centerY = .5; }
            tiles.setViewport(centerX, centerY, zoom, displayedTileSize(), getWidth(), getHeight());
            if (s2Layer14 || s2Layer17) scheduleGrid();
            invalidate();
        }

        /** Called by the View constructor too, before the fields are set. */
        @Override public void invalidate() {
            super.invalidate();
            if (chrome != null) chrome.mapChanged();
        }

        protected void onDraw(Canvas canvas) {
            if (backdrop == null || !canvas.isHardwareAccelerated()) { drawMap(canvas); return; }
            drawMap(backdrop.begin(getWidth(), getHeight()));
            backdrop.end(canvas);
        }

        private void drawMap(Canvas canvas) {
            // The whole world is a square: the rest of the screen continues the tiles' sea color.
            canvas.drawColor(zoom == 0 ? Color.rgb(170, 211, 223) : Color.rgb(225, 231, 234));
            paint.setStyle(Paint.Style.FILL);
            for (MapTileSource.Tile tile : tiles.tiles()) {
                Bitmap bitmap = tiles.bitmap(tile.key);
                float pixels = (float)displayedTileSize();
                RectF bounds = new RectF(tile.left, tile.top, tile.left + pixels, tile.top + pixels);
                if (bitmap != null) canvas.drawBitmap(bitmap, null, bounds, paint);
                else drawFallback(canvas, tile, bounds);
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

        /** Reuse decoded tiles while the requested zoom loads. Never fetch tiles for a preview. */
        private void drawFallback(Canvas canvas, MapTileSource.Tile tile, RectF bounds) {
            // Eight levels back, a 256 px tile has just one pixel for this area.
            boolean covered = false;
            for (int z = tile.zoom - 1; z >= Math.max(0, tile.zoom - 8); z--) {
                int factor = 1 << (tile.zoom - z);
                Bitmap parent = tiles.bitmap(z + "-" + (tile.x / factor) + "-" + (tile.y / factor));
                if (parent == null) continue;
                int size = parent.getWidth() / factor;
                int x = (tile.x % factor) * size, y = (tile.y % factor) * size;
                parentSource.set(x, y, x + size, y + size);
                canvas.drawBitmap(parent, parentSource, bounds, paint);
                covered = true;
                break;
            }
            if (!covered) {
                paint.setColor(Color.rgb(202, 211, 216));
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawRect(bounds, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            // Zooming out can leave some or all of the four sharper quadrants in memory.
            int next = tile.zoom + 1;
            if (next > 19) return;
            float half = bounds.width() / 2;
            for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) {
                Bitmap child = tiles.bitmap(next + "-" + (tile.x * 2 + x) + "-" + (tile.y * 2 + y));
                if (child == null) continue;
                float left = bounds.left + half * x, top = bounds.top + half * y;
                childBounds.set(left, top, left + half, top + half);
                canvas.drawBitmap(child, null, childBounds, paint);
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
            // Draw the return leg once. The first stop still gets just one marker and number.
            int count=route.size();
            int endIndex=!markers && routeLooping && count>2 ? count+1 : count;
            for(int i=0;i<endIndex;i++) {
                double[] point=route.get(i==count?0:i);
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

        private boolean canPan() { return zoom != 0 || zoomScale > 1; }

        private void panBy(float dx, float dy) {
            double pixels = world();
            centerX = MapProjection.offsetX(centerX, dx, pixels);
            centerY = MapProjection.offsetY(centerY, dy, pixels);
            viewportChanged();
        }

        @Override public void computeScroll() {
            if (closed || !fling.computeScrollOffset()) return;
            int x = fling.getCurrX(), y = fling.getCurrY();
            if (x != flingX || y != flingY) panBy(x - flingX, y - flingY);
            flingX = x;
            flingY = y;
            postInvalidateOnAnimation();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            gestures.onTouchEvent(event);
            pinch.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    // A tap that stops a moving map must not also move the pin.
                    dragged = !fling.isFinished();
                    fling.forceFinished(true);
                    chrome.showLayers(false);
                    getParent().requestDisallowInterceptTouchEvent(true);
                    downX = previousX = event.getX(); downY = previousY = event.getY(); multiTouch = false; return true;
                case MotionEvent.ACTION_POINTER_DOWN: multiTouch = true; return true;
                case MotionEvent.ACTION_MOVE:
                    if (multiTouch) return true;
                    float x = event.getX(), y = event.getY();
                    if (Math.hypot(x - downX, y - downY) > slop) dragged = true;
                    if (dragged && canPan()) panBy(previousX - x, previousY - y);
                    previousX = x; previousY = y; return true;
                case MotionEvent.ACTION_UP:
                    boolean insideWorld = zoom != 0 || (Math.abs(event.getX() - getWidth() / 2.0) <= world() / 2 && Math.abs(event.getY() - getHeight() / 2.0) <= world() / 2);
                    if (!dragged && !multiTouch) {
                        // Browsing marker details never moves the destination; movement needs an explicit action.
                        List<JSONObject> hits = poiLayer.hasLayers() ? poiLayer.hits(event.getX(), event.getY()) : Collections.<JSONObject>emptyList();
                        if (!hits.isEmpty()) { performClick(); poiLayer.openDetails(hits); getParent().requestDisallowInterceptTouchEvent(false); return true; }
                        if (insideWorld) {
                            placeName = null;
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
            fling.forceFinished(true);
            poiLayer.close();
            removeCallbacks(gridRequest); gridWorker.shutdownNow();
            tiles.close();
        }
        protected void onDetachedFromWindow() { close(); super.onDetachedFromWindow(); }
    }
}
