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
import android.text.Html;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** In-activity map picker. Merely browsing/selecting does not change location. */
public final class WorldMapDialog {
    /** A GPX started part-way keeps its original numbers through interruptions. */
    static int shownStop(MotionEngine.RouteSnapshot route,int i){return i>=route.total?0:(route.first+i)%route.total+1;}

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
        return show(activity,latitude,longitude,listener,walk,route,null);
    }

    private static AlertDialog show(Activity activity,double latitude,double longitude,DestinationListener listener,
                                    DestinationListener walk,RouteListener route,GpxRoute incoming) {
        return show(activity, latitude, longitude, listener, walk, route, incoming, null, null);
    }

    static AlertDialog showGuide(Activity activity, NestCatalog.Report nest, SightingWalk plan) {
        if (nest != null) return showPin(activity,nest.lat,nest.lon,
            nest.place + " · " + NearbyFeeds.get(activity).speciesName(nest.dex));
        return showGuide(activity,Control.engine.latitude,Control.engine.longitude,null,plan,plan == null ? null : plan.route());
    }

    static AlertDialog showGpx(Activity activity, GpxRoute route) {
        return showGuide(activity,Control.engine.latitude,Control.engine.longitude,null,null,route);
    }

    static AlertDialog showPin(Activity activity,double lat,double lon,String title) {
        return showGuide(activity,lat,lon,title,null,null);
    }

    private static AlertDialog showGuide(Activity activity,double lat,double lon,String title,SightingWalk plan,GpxRoute incoming) {
        return show(activity, lat, lon, (x,y) -> {
            if (!ready(activity)) return false;
            Control.teleport(x,y); return true;
        }, (x,y) -> {
            if (!ready(activity)) return false;
            Control.walkTo(x,y); return true;
        }, incoming == null ? null : (points,loop) -> {
            if (!ready(activity)) return false;
            try {
                if (plan == null) Control.startAutoWalk(points,loop);
                else Control.walkRoute(points,loop);
                return true;
            }
            catch (IllegalArgumentException e) { Toast.makeText(activity,e.getMessage(),Toast.LENGTH_SHORT).show(); return false; }
        }, incoming, title, plan);
    }

    private static boolean ready(Activity activity) {
        if (Control.canEnable()) return true;
        Toast.makeText(activity,"Location adapter is not ready.",Toast.LENGTH_SHORT).show();
        return false;
    }

    private static AlertDialog show(Activity activity,double latitude,double longitude,DestinationListener listener,
                                    DestinationListener walk,RouteListener route,GpxRoute incoming,String pinTitle,SightingWalk plan) {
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
        View hotspots = icon(bar, MenuIcon.HOTSPOTS, "Hotspots");
        View routeMode = route == null ? null : icon(bar, MenuIcon.ROUTES, "Open route builder");
        Button layers = button(ui, "Layers");
        bar.addView(layers, new LinearLayout.LayoutParams(dp(ui, 60), dp(ui, 48)));
        android.widget.HorizontalScrollView toolbar = new android.widget.HorizontalScrollView(ui);
        toolbar.setHorizontalScrollBarEnabled(false);
        toolbar.setFillViewport(true);
        toolbar.addView(bar);
        layout.addView(toolbar, floating(ui, Gravity.TOP));

        LinearLayout controls = new LinearLayout(ui);
        controls.setOrientation(LinearLayout.VERTICAL);
        layout.addView(controls, floating(ui, Gravity.BOTTOM));
        LinearLayout bottom = new LinearLayout(ui);
        bottom.setOrientation(LinearLayout.VERTICAL);
        LinearLayout tools = new LinearLayout(ui);
        tools.setOrientation(LinearLayout.VERTICAL);
        controls.addView(tools);
        LinearLayout navigation = panel(ui, false);
        LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(-2,-2);
        navParams.gravity = Gravity.END;
        navParams.bottomMargin = dp(ui, 6);
        tools.addView(navigation, navParams);
        View previous = icon(navigation, MenuIcon.PREVIOUS, "Previous map view");
        previous.setVisibility(View.GONE);
        previous.setOnClickListener(v -> map.previousView());
        icon(navigation, MenuIcon.LOCATE, "Center on my location").setOnClickListener(v -> map.centerCurrentLocation());
        LinearLayout card = panel(ui, true);
        tools.addView(card);
        LinearLayout heading = new LinearLayout(ui);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(heading);
        heading.addView(selected, new LinearLayout.LayoutParams(0, -2, 1));
        Button details = button(ui, "Details");
        heading.addView(details, new LinearLayout.LayoutParams(dp(ui, 64), dp(ui, 48)));
        details.setOnClickListener(v -> map.poiLayer.showPoiDetails(map.selectedPoi));
        icon(heading, MenuIcon.CLEAR_PIN, "Clear pin").setOnClickListener(v -> map.clearPin());
        LinearLayout actions = new LinearLayout(ui);
        card.addView(actions);
        Button save = action(actions, "Save favorite"), jump = action(actions, "Teleport");
        save.setContentDescription("Save to Favorites");
        Button walkHere = walk == null ? null : action(actions, "Walk");
        Button detour=action(actions,"Detour");
        detour.setVisibility(View.GONE);
        card.setVisibility(View.GONE);

        TextView hint = label(ui, "", 13);
        LinearLayout editor = panel(ui, true);
        tools.addView(editor);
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
        controls.addView(bottom);
        controls.setGravity(Gravity.BOTTOM);
        layout.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            boolean wide = r-l > b-t && r-l >= dp(ui, 584);
            if (wide == (controls.getOrientation() == LinearLayout.HORIZONTAL)) return;
            controls.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            controls.removeView(bottom);
            controls.addView(bottom, wide ? 0 : 1, new LinearLayout.LayoutParams(wide ? 0 : -1, -2, wide ? 1 : 0));
            tools.setLayoutParams(new LinearLayout.LayoutParams(wide ? Math.min(dp(ui,360),(r-l)/2-dp(ui,18)) : -1,-2));
            (wide ? tools : bottom).removeView(navigation);
            navParams.gravity = wide ? Gravity.START : Gravity.END;
            (wide ? bottom : tools).addView(navigation,0,navParams);
        });

        FavoritesDialog places = new FavoritesDialog(activity,null,null,entry -> map.select(entry.latitude,entry.longitude,entry.name));
        saved.setOnClickListener(v -> places.open(map.latitude,map.longitude,map.placeName));
        save.setOnClickListener(v -> places.save(map.latitude,map.longitude,map.placeName));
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

        RouteUi routes = route == null ? null : new RouteUi(activity, ui, map, routeMode, navigation, editor, hint, route);
        if (routes != null) {
            routes.plan = plan;
            routes.reopen = chosen -> WorldMapDialog.show(activity, Control.engine.latitude, Control.engine.longitude, listener, walk, route, chosen);
            routes.teleport = listener;
            View manage=icon(navigation,MenuIcon.AUTOWALK,"Manage walk");
            manage.setOnClickListener(v -> routes.walkEdit=WalkEditDialog.show(ui,null,routes::refresh));
            detour.setOnClickListener(v -> routes.addDetour());
            routes.onMode = () -> {
                card.setVisibility(!routes.editing && map.hasSelection ? View.VISIBLE : View.GONE);
                manage.setVisibility(routes.userWalk?View.VISIBLE:View.GONE);
                detour.setVisibility(routes.userWalk?View.VISIBLE:View.GONE);
                String label=routes.userWalk?"Save":"Save favorite";
                if(!label.contentEquals(save.getText()))save.setText(label);
            };
        }
        map.onSelection = () -> {
            details.setVisibility(map.selectedPoi == null ? View.GONE : View.VISIBLE);
            if (routes != null) routes.updateAdd();
            previous.setVisibility(map.history.isEmpty() ? View.GONE : View.VISIBLE);
            card.setVisibility(map.hasSelection && (routes == null || !routes.editing) ? View.VISIBLE : View.GONE);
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
            if (pinTitle != null) map.select(latitude,longitude,pinTitle,16);
            if (routes != null) routes.attach(dialog,incoming);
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
        Button showPin = action(nav, "Show pin");
        showPin.setOnClickListener(v -> { map.centerSelection(); menu.dismiss(); });
        action(nav, "Retry").setOnClickListener(v -> map.retry());
        LinearLayout copy = new LinearLayout(ui);
        list.addView(copy);
        action(copy, "Copy my location").setOnClickListener(v -> {
            map.centerCurrentLocation();
            CoordinateClipboard.copy(activity, Control.engine.latitude, Control.engine.longitude, "Your location copied");
            menu.dismiss();
        });
        Button copyPin = action(copy, "Copy pin");
        map.onPinChanged = () -> {
            showPin.setEnabled(map.hasSelection);
            copyPin.setEnabled(map.hasSelection);
        };
        map.onPinChanged.run();
        copyPin.setOnClickListener(v -> {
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
        private static final int UNDO_LIMIT=20;
        private static final java.util.concurrent.ExecutorService IO=java.util.concurrent.Executors.newSingleThreadExecutor();
        final Activity activity;
        final Context ui;
        final MapView map;
        final View mode,navigation;
        final LinearLayout editor,tools,options;
        final Button add,undo,stops,start,clear,gpx,nearest,focus;
        boolean sorting,userWalk;
        AlertDialog walkEdit;
        Runnable onMode;
        final TextView hint;
        final CheckBox loop;
        final RouteListener listener;
        final List<AlertDialog> dialogs=new ArrayList<>();
        final java.util.ArrayDeque<RouteDraft> history=new java.util.ArrayDeque<>();
        RouteDraft draft=RouteDraft.EMPTY;
        MotionEngine.RouteSnapshot walked;
        RouteDraftStore store;
        SightingWalk plan;
        AlertDialog parent;
        boolean editing,loading,loaded,closed;
        String saveStatus="";
        volatile int revision;
        java.util.function.Consumer<GpxRoute> reopen;
        DestinationListener teleport;
        final android.os.Handler ticker=new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable progress=new Runnable(){public void run(){if(closed)return;if(!editing)refresh();ticker.postDelayed(this,2000);}};

        RouteUi(Activity activity, Context ui, MapView map, View mode, View navigation, LinearLayout editor, TextView hint, RouteListener listener) {
            this.activity=activity;this.ui=ui;this.map=map;this.mode=mode;this.navigation=navigation;this.editor=editor;
            this.hint=hint;this.listener=listener;
            hint.setOnClickListener(v->{if(userWalk&&!editing)WalkItineraryDialog.show(activity);});
            LinearLayout summary=new LinearLayout(ui);summary.setGravity(Gravity.CENTER_VERTICAL);
            editor.addView(summary);summary.addView(hint,new LinearLayout.LayoutParams(0,-2,1));
            nearest=button(ui,"Nearest next");
            summary.addView(nearest,new LinearLayout.LayoutParams(dp(ui,104),dp(ui,48)));
            nearest.setOnClickListener(v->suggestOrder());
            focus=button(ui,"Next stop");
            focus.setContentDescription("Center map on next stop");
            summary.addView(focus,new LinearLayout.LayoutParams(dp(ui,84),dp(ui,48)));
            focus.setOnClickListener(v->{
                if(closed||editing)return;
                refresh();
                if(walked!=null){
                    if(!map.detours.isEmpty()){
                        MotionEngine.Detour d=map.detours.get(0);
                        map.focusStop(d.lat,d.lon);
                    }else{
                        double[] point=walked.points[map.routeVisited];
                        map.focusStop(point[0],point[1]);
                    }
                }
            });
            tools=new LinearLayout(ui);editor.addView(tools);
            add=action(tools,"Add stop");undo=action(tools,"Undo");stops=action(tools,"Stops");gpx=action(tools,"GPX");
            options=new LinearLayout(ui);editor.addView(options);
            loop=new CheckBox(ui);loop.setText("Loop");options.addView(loop);
            clear=action(options,"Clear");start=action(options,"Start route");
            clear.setOnClickListener(v -> confirmClear());start.setOnClickListener(v -> start());
            mode.setOnClickListener(v -> {editing=!editing;if(editing&&!loaded&&!loading)load(null);refresh();});
            add.setOnClickListener(v -> addStop());undo.setOnClickListener(v -> undo());
            stops.setOnClickListener(v -> showStops());
            loop.setOnCheckedChangeListener((v,on)->{if(loaded && on!=draft.loop)edit(draft.loop(on));});
            gpx.setOnClickListener(v -> GpxRouteDialog.menu(activity,draft::route,this::onGpxChosen));
        }
        void attach(AlertDialog parent,GpxRoute incoming) {
            this.parent=parent;
            if(incoming!=null){editing=true;load(incoming);}
            refresh();ticker.postDelayed(progress,2000);
        }
        void load(GpxRoute incoming){
            loading=true;
            IO.execute(()->{
                RouteDraft restored=RouteDraft.EMPTY;
                boolean failed=false;
                try{
                    store=new RouteDraftStore(AccountProfiles.file(activity.getApplicationContext(),"pgrazor-gpx-routes-v1"));
                    restored=store.load();
                }catch(java.io.IOException|RuntimeException error){failed=true;}
                RouteDraft result=restored;
                String state=failed?"Draft unavailable":result.size()>0?"Restored":"";
                ticker.post(()->{
                    if(closed)return;
                    loading=false;loaded=true;draft=result;saveStatus=state;
                    refresh();
                    if(incoming!=null)onGpxChosen(incoming);
                    else if(editing && !map.hasSelection && draft.size()>0)fitDraft();
                });
            });
        }
        void persist(RouteDraft snapshot){
            int version=++revision;
            saveStatus="Saving…";
            IO.execute(()->{
                if(version!=revision)return;
                try{
                    if(store==null)throw new java.io.IOException();
                    store.save(snapshot);
                    ticker.post(()->{
                        if(closed||version!=revision)return;
                        saveStatus=snapshot.size()==0?"":"Saved";
                        if(editing)updateHint();
                    });
                }catch(java.io.IOException|RuntimeException error){
                    ticker.post(()->{
                        if(version!=revision)return;
                        saveStatus="Not saved";
                        if(!closed && editing)updateHint();
                        Toast.makeText(activity.getApplicationContext(),snapshot.size()==0?
                            "Could not clear the saved draft. It may reappear.":"Could not save this draft. Use GPX to save a copy.",Toast.LENGTH_LONG).show();
                    });
                }
            });
        }
        void edit(RouteDraft next){
            if(closed||!loaded||next==draft)return;
            if(history.size()==UNDO_LIMIT)history.removeFirst();
            history.addLast(draft);
            apply(next);
        }
        void apply(RouteDraft next){
            draft=next;
            persist(next);
            refresh();
        }
        void undo(){if(!closed && !history.isEmpty())apply(history.removeLast());}
        void updateHint(){
            String detail=loading?"Opening draft…":draft.size()==0?"Tap the map to choose a stop."
                :draft.size()+" "+(draft.size()==1?"stop":"stops")+" · "+RouteStart.distance(draft.meters)+(draft.loop?" per lap":"");
            if (draft.size()>0 && plan!=null && draft.name.equals("Nearby walk")) detail+=" · live check";
            hint.setText(saveStatus.isEmpty()?detail:detail+" · "+saveStatus);
        }
        void updateAdd(){add.setEnabled(loaded && map.hasSelection && draft.canAdd());}
        void refresh(){
            if(closed)return;
            mode.setSelected(editing);
            mode.setContentDescription(editing?"Leave route builder without starting":"Open route builder");
            MotionEngine.RouteProgress progress=null;
            if(editing){walked=null;updateHint();}
            else{
                synchronized(Control.engine){
                    progress=Control.engine.routeProgress();
                    if(progress.token==0)walked=null;
                    else if(walked==null||walked.generation!=progress.token)walked=Control.engine.routeSnapshot();
                }
                if(walked!=null)hint.setText(progress.userWalk?AutoWalkDialog.progressText(progress):walkedText(progress));
            }
            userWalk=walked!=null&&progress.userWalk;
            hint.setClickable(userWalk);
            hint.setContentDescription(userWalk?hint.getText()+". Tap for upcoming stops.":null);
            map.setDetours(userWalk?progress.detours:Collections.emptyList());
            editor.setVisibility(editing || walked!=null?View.VISIBLE:View.GONE);
            tools.setVisibility(editing?View.VISIBLE:View.GONE);
            options.setVisibility(editing?View.VISIBLE:View.GONE);
            nearest.setVisibility(editing && draft.size()>1?View.VISIBLE:View.GONE);
            focus.setVisibility(walked==null?View.GONE:View.VISIBLE);
            nearest.setEnabled(!sorting);
            loop.setChecked(draft.loop);
            loop.setEnabled(loaded);gpx.setEnabled(loaded);
            clear.setEnabled(draft.size()>0);stops.setEnabled(draft.size()>0);
            updateAdd();undo.setEnabled(!history.isEmpty());start.setEnabled(draft.canStart());
            onMode.run();
            if(walked!=null)map.setWalkedRoute(walked,progress.visited);else map.setRoute(editing?draft:RouteDraft.EMPTY);
        }
        private String walkedText(MotionEngine.RouteProgress progress){
            int done=progress.looping?progress.visited:progress.next-1;
            return done+" of "+progress.numberedTotal+" stops done · next stop "+progress.next+" · "+RouteStart.distance(progress.remainingMeters)+" left";
        }
        void addDetour(){
            if(closed||editing||!map.hasSelection)return;
            MotionEngine.Detour pin=new MotionEngine.Detour(map.latitude,map.longitude,map.placeName);
            walkEdit=WalkEditDialog.show(ui,pin,()->{
                if(closed)return;
                map.clearPin();refresh();
            });
        }
        void addStop(){
            if(!loaded||!map.hasSelection)return;
            try{edit(draft.add(map.latitude,map.longitude,map.placeName));}
            catch(IllegalArgumentException invalid){Toast.makeText(activity,invalid.getMessage(),Toast.LENGTH_SHORT).show();}
        }
        void showStop(int index){map.select(draft.lat(index),draft.lon(index),draft.label(index));}
        void fitDraft(){
            RouteDraft target=draft;
            map.post(()->{
                if(closed||!editing||draft!=target||draft.size()==0)return;
                int[] pos=new int[2],origin=new int[2];
                editor.getLocationInWindow(pos);map.getLocationInWindow(origin);
                int top=dp(ui,88),bottom=pos[1]-origin[1]-dp(ui,24);
                navigation.getLocationInWindow(pos);
                bottom=Math.min(bottom,pos[1]-origin[1]-dp(ui,24));
                if(bottom<=top)bottom=map.getHeight()-dp(ui,140);
                map.fit(target,top,bottom);
            });
        }
        void present(AlertDialog dialog){
            dialogs.add(dialog);
            dialog.setOnDismissListener(d->dialogs.remove(dialog));
            dialog.setOnShowListener(d->MapTheme.styleButtons(dialog));
            dialog.show();
        }
        void confirmClear(){
            present(new AlertDialog.Builder(ui).setTitle("Clear this draft?")
                .setMessage("Remove "+draft.size()+" stops from the builder? Saved GPX routes stay in your library.")
                .setNegativeButton("Keep draft",null).setPositiveButton("Clear",(d,i)->edit(RouteDraft.EMPTY)).create());
        }
        void onGpxChosen(GpxRoute route){
            if(route==null)return;
            if(closed){GpxRouteDialog.whenResumed(activity,()->reopen.accept(route));return;}
            editing=true;
            Runnable replace=()->{
                if(closed)return;
                edit(RouteDraft.from(route,true,false));fitDraft();
            };
            if(draft.size()==0){replace.run();return;}
            present(new AlertDialog.Builder(ui).setTitle("Replace this draft?")
                .setMessage("Open “"+route.name+"” ("+route.size()+" stops) in place of your "+draft.size()+" stops? You can undo this change.")
                .setNegativeButton("Keep draft",null).setPositiveButton("Replace",(d,i)->replace.run()).create());
        }
        void suggestOrder(){
            if(closed||sorting||draft.size()<2)return;
            final double lat,lon;
            synchronized(Control.engine){lat=Control.engine.latitude;lon=Control.engine.longitude;}
            if(!AutoWalkPlanner.valid(lat,lon)){
                Toast.makeText(activity,"Check your current location.",Toast.LENGTH_SHORT).show();return;
            }
            RouteDraft original=draft;
            int version=revision;
            sorting=true;nearest.setEnabled(false);nearest.setText("Sorting…");
            IO.execute(()->{
                RouteComparison comparison=new RouteComparison(original,lat,lon);
                ticker.post(()->{
                    if(closed)return;
                    sorting=false;nearest.setEnabled(true);nearest.setText("Nearest next");
                    if(!editing||version!=revision||draft!=original)return;
                    RouteOrderDialog picker=new RouteOrderDialog(ui,comparison,Control.engine.speedKmh,Control.engine.walking);
                    present(picker.create((next,startNow)->{
                        if(closed||version!=revision||!editing||draft!=original)return;
                        edit(next);
                        if(startNow)walk(next.route().points(),next.loop,0,next.size());
                        else fitDraft();
                    }));
                    picker.select(comparison.best);
                });
            });
        }
        void showStops(){
            LinearLayout content=new LinearLayout(ui);content.setOrientation(LinearLayout.VERTICAL);
            int pad=dp(ui,12);
            content.setPadding(pad,0,pad,0);
            TextView summary=SettingsUi.caption(ui,"");content.addView(summary);
            android.widget.ListView list=new android.widget.ListView(ui);
            list.setDivider(null);list.setFastScrollEnabled(true);
            content.addView(list,new LinearLayout.LayoutParams(-1,0,1));
            LinearLayout actions=new LinearLayout(ui);content.addView(actions);
            Button fit=action(actions,"Fit route"),reverse=action(actions,"Reverse"),back=action(actions,"Undo"),done=action(actions,"Done");
            AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Route stops").setView(content).create();
            class Rows extends android.widget.BaseAdapter {
                public int getCount(){return draft.size();}
                public Object getItem(int i){return i;}
                public long getItemId(int i){return i;}
                void update(){
                    summary.setText(draft.name+" · "+getCount()+" stops · "+RouteStart.distance(draft.meters)+(draft.loop?" per lap":""));
                    fit.setEnabled(getCount()>0);back.setEnabled(!history.isEmpty());reverse.setEnabled(getCount()>1);
                    notifyDataSetChanged();
                }
                void change(RouteDraft next){edit(next);update();}
                public View getView(int i,View recycled,android.view.ViewGroup group){
                    LinearLayout row=(LinearLayout)recycled;
                    if(row==null){
                        row=new LinearLayout(ui);row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(0,dp(ui,3),0,dp(ui,3));
                        TextView title=label(ui,"",13);title.setTextColor(MapTheme.ink());
                        title.setBackground(SettingsUi.rowBackground(ui));title.setGravity(Gravity.CENTER_VERTICAL);
                        title.setPadding(pad,pad,pad,pad);title.setFocusable(true);
                        row.addView(title,new LinearLayout.LayoutParams(0,-2,1));
                        for(String text:new String[]{"↑","↓","×"}){
                            Button button=button(ui,text);button.setTextSize(20);
                            button.setTextColor(SettingsUi.textColors());button.setBackground(MapTheme.buttonBackground(ui));
                            row.addView(button,new LinearLayout.LayoutParams(dp(ui,48),dp(ui,48)));
                        }
                    }
                    TextView title=(TextView)row.getChildAt(0);
                    RouteDraft bound=draft;
                    String distance=i==0?"Start":RouteStart.distance(draft.leg(i-1,i));
                    SightingWalk.Stop target=plan==null?null:plan.find(draft.lat(i),draft.lon(i));
                    String titleText=target==null?draft.label(i):NearbyFeeds.get(activity).speciesName(target.item.dexId());
                    String name=titleText.isEmpty()?"Stop "+(i+1):(i+1)+". "+titleText;
                    String heading=name+"  ·  "+distance;
                    android.text.SpannableString label=new android.text.SpannableString(heading+String.format(Locale.US,"\n%.6f, %.6f",draft.lat(i),draft.lon(i)));
                    label.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),0,heading.length(),0);
                    label.setSpan(new android.text.style.ForegroundColorSpan(MapTheme.muted()),heading.length(),label.length(),0);
                    label.setSpan(new android.text.style.RelativeSizeSpan(.92f),heading.length(),label.length(),0);
                    title.setText(label);
                    title.setContentDescription("Show stop "+(i+1)+" on map, "+title.getText());
                    title.setOnClickListener(v->{if(bound==draft && !closed){dialog.dismiss();showStop(i);}});
                    View up=row.getChildAt(1),down=row.getChildAt(2),remove=row.getChildAt(3);
                    up.setEnabled(i>0);down.setEnabled(i+1<getCount());
                    up.setContentDescription("Move stop "+(i+1)+" up");
                    down.setContentDescription("Move stop "+(i+1)+" down");
                    remove.setContentDescription("Remove stop "+(i+1));
                    up.setOnClickListener(v->{if(bound==draft && i>0)change(draft.move(i,i-1));});
                    down.setOnClickListener(v->{if(bound==draft && i+1<getCount())change(draft.move(i,i+1));});
                    remove.setOnClickListener(v->{if(bound==draft)change(draft.remove(i));});
                    return row;
                }
            }
            Rows rows=new Rows();list.setAdapter(rows);rows.update();
            fit.setOnClickListener(v->{dialog.dismiss();fitDraft();});
            reverse.setOnClickListener(v->rows.change(draft.reverse()));
            back.setOnClickListener(v->{undo();rows.update();});
            done.setOnClickListener(v->dialog.dismiss());
            MapTheme.style(content);
            present(dialog);MapTheme.fullScreen(dialog);
        }
        /**
         * Starts the draft. Away from its first stop it asks first, as Auto-walk does: walk from the closest
         * stop, walk from the beginning, or teleport to the beginning and walk the whole route.
         */
        void start() {
            if(closed||!draft.canStart())return;
            final double[][] points=draft.route().points();final boolean looping=draft.loop;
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
            AlertDialog choose=ChoiceList.attach(new AlertDialog.Builder(ui).setTitle("Start “"+draft.name+"”")
                .setNegativeButton("Cancel",null).create(),labels.toArray(new String[0]),which->actions.get(which).run());
            dialogs.add(choose);choose.setOnDismissListener(d->dialogs.remove(choose));
            choose.setOnShowListener(d->MapTheme.styleButtons(choose));
            choose.show();
        }
        /** Hands the route to the walker; {@code first} of {@code total} keeps the GPX stop numbers on the map. */
        private void walk(double[][] points,boolean looping,int first,int total) {
            if(closed)return;
            if(plan!=null){
                NearbyFeeds feeds=NearbyFeeds.get(activity);
                List<double[]> kept=plan.reachable(feeds.refresh(),points,Control.engine.latitude,Control.engine.longitude,
                    Control.engine.speedKmh,feeds.show(),feeds.minIv(),System.currentTimeMillis());
                if(kept.size()!=points.length){
                    int lost=points.length-kept.size();
                    String detail=lost+(lost==1?" stop is":" stops are")+" no longer visible or reachable in time. ";
                    AlertDialog.Builder warning=new AlertDialog.Builder(ui).setTitle("Check your walk")
                        .setNegativeButton("Back",null);
                    if(kept.isEmpty())detail+="Go back to Nearby and tap Replan for fresh sightings.";
                    else{
                        detail+="Review the remaining "+kept.size()+(kept.size()==1?" stop?":" stops?");
                        warning.setPositiveButton("Review remaining",(d,i)->{
                            if(closed)return;
                            edit(RouteDraft.from(new GpxRoute(draft.name,kept.toArray(new double[0][])),true,looping));
                            fitDraft();
                        });
                    }
                    present(warning.setMessage(detail).create());
                    return;
                }
            }
            if(listener.onRoute(points,looping)){
                if(plan==null){
                    String[] names=new String[total];
                    for(int i=0;i<total;i++)names[i]=draft.label(i);
                    Control.engine.numberRoute(first,draft.name,names);
                }else Control.engine.numberRoute(first,total);
                persist(RouteDraft.EMPTY);parent.dismiss();
            }
        }
        void close() {closed=true;if(walkEdit!=null)walkEdit.dismiss();ticker.removeCallbacks(progress);for(AlertDialog dialog:new ArrayList<>(dialogs))dialog.dismiss();history.clear();}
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
        private Runnable onSelection, onPinChanged;
        private final RectF targetRect = new RectF(), childRect = new RectF();
        private final Rect sourceRect = new Rect();
        private final java.util.ArrayDeque<Position> history = new java.util.ArrayDeque<>();
        private static final int HISTORY_LIMIT = 10;
        private final class Position {
            final double x=centerX, y=centerY, lat=latitude, lon=longitude, scale=zoomScale;
            final int level=zoom;
            final boolean pinned=hasSelection;
            final String name=placeName;
            final JSONObject poi=selectedPoi;
        }
        private final java.util.concurrent.ExecutorService gridWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
        private final Runnable gridRequest = this::loadGrid;
        private int gridRevision;
        private Grid grid;
        /** Preprojected world coordinates for the visible draft or walk. */
        private List<double[]> route = Collections.emptyList();
        private final java.util.BitSet occupied=new java.util.BitSet();
        private RouteDraft displayedDraft;
        private boolean routeLoop;
        /** For a route being walked: stops before this index are done; -1 for a draft. Labels: shown stop numbers. */
        private int routeVisited = -1;
        private long projectedGeneration;
        private List<MotionEngine.Detour> detours=Collections.emptyList();
        private String[] detourLabels=new String[0];
        private int[] routeLabels;
        private volatile boolean closed;
        private double centerX, centerY, latitude, longitude;
        private int zoom = 14;
        private double zoomScale=1;
        private final ScaleGestureDetector pinch;
        private float downX, downY, previousX, previousY;
        private boolean dragged, multiTouch;
        private final Runnable locationRefresh = new Runnable() {
            double lastLat, lastLon;
            public void run() {
                if(closed) return;
                double lat=Control.engine.latitude, lon=Control.engine.longitude;
                if (lastLat!=lat || lastLon!=lon) {
                    lastLat=lat; lastLon=lon;
                    invalidate();
                }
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

        private void remember() {
            fling.forceFinished(true);
            if (history.size() == HISTORY_LIMIT) history.removeFirst();
            history.addLast(new Position());
        }
        void previousView() {
            Position old=history.pollLast();
            if (old==null) return;
            fling.forceFinished(true);
            centerX=old.x; centerY=old.y; zoomScale=old.scale; zoom=old.level;
            latitude=old.lat; longitude=old.lon; placeName=old.name; selectedPoi=old.poi;
            updateSelection(old.pinned);
            viewportChanged();
        }
        void clearPin() {
            remember();
            placeName=null; selectedPoi=null;
            latitude=MapProjection.latitude(centerY); longitude=MapProjection.longitude(centerX);
            updateSelection(false);
            invalidate();
        }
        private void updateSelection(boolean pinned) {
            hasSelection = pinned;
            String coords = String.format(Locale.US, "%.6f, %.6f", latitude, longitude);
            selectionLabel.setText(placeName == null || placeName.isEmpty() ? coords : placeName + "\n" + coords);
            if (onSelection != null) onSelection.run();
            if (onPinChanged != null) onPinChanged.run();
        }
        private double displayedTileSize() { return (zoom == 0 ? Math.max(1, Math.min(getWidth(), getHeight())) : tileSize)*zoomScale; }
        private double world() { return MapProjection.worldPixels(zoom, displayedTileSize()); }
        void worldView() {
            remember(); zoomScale=1; zoom=0; centerX=.5; centerY=.5;
            updateSelection(hasSelection); viewportChanged();
        }
        void focusStop(double lat,double lon){
            remember();
            fling.forceFinished(true);
            placeName=null;selectedPoi=null;
            latitude=lat;longitude=lon;
            if(zoom<14){zoom=14;zoomScale=1;}
            centerX=MapProjection.x(lon);centerY=MapProjection.y(lat);
            updateSelection(false);viewportChanged();
        }
        void centerCurrentLocation() { center(Control.engine.latitude, Control.engine.longitude); }
        void centerSelection() { if (hasSelection) center(latitude,longitude); }
        private void center(double lat, double lon) {
            if(!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)return;
            remember();
            if(zoom<14){zoomScale=1;zoom=14;}
            centerX=MapProjection.x(lon);centerY=MapProjection.y(lat);
            updateSelection(hasSelection);viewportChanged();
        }
        void select(double latitude, double longitude) { select(latitude, longitude, null); }
        void select(double latitude, double longitude, String name) { select(latitude, longitude, name, 14); }
        void select(double latitude, double longitude, String name, int level) {
            remember();
            placeName = name;
            selectedPoi = null;
            this.latitude = latitude; this.longitude = longitude;
            zoomScale=1; zoom = level; centerX = MapProjection.x(longitude); centerY = MapProjection.y(latitude);
            updateSelection(true); viewportChanged();
        }
        void retry() { tiles.clearFailures(); viewportChanged(); }
        void fit(RouteDraft draft,int top,int bottom){
            if(getWidth()<=0||getHeight()<=0||bottom<=top)return;
            RouteBounds bounds=new RouteBounds(draft);
            double pixels=bounds.pixels(getWidth()-dp(getContext(),48),bottom-top);
            double minimum=Math.min(getWidth(),getHeight());
            pixels=Math.max(minimum,Math.min(MapProjection.worldPixels(17,tileSize),pixels));
            remember();
            zoom=Math.max(0,(int)Math.floor(Math.log(pixels/tileSize)/Math.log(2)));
            zoomScale=pixels/MapProjection.worldPixels(zoom,zoom==0?minimum:tileSize);
            centerX=bounds.centerX;
            centerY=MapProjection.clampY(bounds.centerY+(getHeight()-top-bottom)/(2*pixels));
            placeName=null;selectedPoi=null;
            latitude=MapProjection.latitude(bounds.centerY);longitude=MapProjection.longitude(bounds.centerX);
            updateSelection(false);viewportChanged();
        }
        void setDetours(List<MotionEngine.Detour> visits){
            if(detours==visits)return;
            detours=visits;
            detourLabels=new String[visits.size()];
            for(int i=0;i<visits.size();i++)detourLabels[i]="D"+(i+1);
            invalidate();
        }
        void setRoute(RouteDraft draft) {
            if(displayedDraft==draft)return;
            displayedDraft=draft;routeLoop=draft.loop;
            List<double[]> copy=new ArrayList<>(draft.size());
            for(int i=0;i<draft.size();i++)copy.add(new double[]{MapProjection.x(draft.lon(i)),MapProjection.y(draft.lat(i))});
            route=copy;routeVisited=-1;routeLabels=null;invalidate();
        }
        /** The route being walked: done stops in gray, the next one in green, with its own stop numbers. */
        void setWalkedRoute(MotionEngine.RouteSnapshot walked,int visited) {
            if(routeLabels!=null&&projectedGeneration==walked.generation){
                if(routeVisited!=visited){routeVisited=visited;invalidate();}
                return;
            }
            projectedGeneration=walked.generation;displayedDraft=null;routeLoop=walked.looping;
            List<double[]> copy=new ArrayList<>(walked.points.length);int[] labels=new int[walked.points.length];
            for(int i=0;i<walked.points.length;i++){copy.add(new double[]{MapProjection.x(walked.points[i][1]),MapProjection.y(walked.points[i][0])});labels[i]=shownStop(walked,i);}
            route=copy;routeVisited=visited;routeLabels=labels;invalidate();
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
            boolean detailed = false;
            float pixels = (float)displayedTileSize();
            for (MapTileSource.Tile tile : tiles.tiles()) {
                Bitmap bitmap = tiles.bitmap(tile.key);
                targetRect.set(tile.left, tile.top, tile.left + pixels, tile.top + pixels);
                if (bitmap != null) {
                    canvas.drawBitmap(bitmap, null, targetRect, paint);
                    detailed = true;
                } else detailed |= drawFallback(canvas, tile, targetRect);
            }
            if (!detailed) drawCoordinates(canvas);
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

        private final Paint coordinatePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final java.text.DecimalFormat degrees = new java.text.DecimalFormat("0.#####°",
            java.text.DecimalFormatSymbols.getInstance(Locale.US));

        private void drawCoordinates(Canvas canvas) {
            double size=world();
            double x0=centerX*size-getWidth()/2.0, y0=centerY*size-getHeight()/2.0;
            double step=displayedTileSize()/2;
            while(step>tileSize*.8)step/=2;
            while(step<tileSize*.4)step*=2;
            float top=(float)Math.max(0,-y0), bottom=(float)Math.min(getHeight(),size-y0);
            float left=zoom==0?(float)Math.max(0,-x0):0, right=zoom==0?(float)Math.min(getWidth(),size-x0):getWidth();
            int ink=MapTheme.dark()?0xffa2afb8:0xff526671;
            float pad=tileSize/48f;
            coordinatePaint.setTextSize(tileSize/23f);
            for(double x=Math.ceil((left+x0)/step)*step-x0;x<right;x+=step) {
                coordinatePaint.setColor(ink);coordinatePaint.setAlpha(60);
                canvas.drawLine((float)x,top,(float)x,bottom,coordinatePaint);
                coordinatePaint.setColor(ink);
                canvas.drawText(degrees.format(MapProjection.longitude((x0+x)/size)),(float)x+pad,
                    Math.max(top+pad*3,tileSize*.32f),coordinatePaint);
            }
            for(double y=Math.ceil((top+y0)/step)*step-y0;y<bottom;y+=step) {
                coordinatePaint.setColor(ink);coordinatePaint.setAlpha(60);
                canvas.drawLine(left,(float)y,right,(float)y,coordinatePaint);
                coordinatePaint.setColor(ink);
                if (y>tileSize*.43f)canvas.drawText(degrees.format(MapProjection.latitude((y0+y)/size)),
                    left+pad,(float)y-pad,coordinatePaint);
            }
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

        private boolean drawFallback(Canvas canvas, MapTileSource.Tile tile, RectF target) {
            boolean covered=false;
            for (int i=0; i<tile.parents.length; i++) {
                int factor=1 << (i+1);
                Bitmap parent=tiles.bitmap(tile.parents[i]);
                if (parent==null) continue;
                int width=parent.getWidth(), height=parent.getHeight();
                int left=(tile.x%factor)*width/factor, top=(tile.y%factor)*height/factor;
                sourceRect.set(left,top,left+Math.max(1,width/factor),top+Math.max(1,height/factor));
                canvas.drawBitmap(parent,sourceRect,target,paint);
                covered=true;
                break;
            }
            // On a zoom-out the four children may already cover all or part of the target in detail.
            float half=target.width()/2;
            for (int i=0; i<tile.children.length; i++) {
                int x=i%2, y=i/2;
                Bitmap child=tiles.bitmap(tile.children[i]);
                if (child==null) continue;
                float left=target.left+half*x, top=target.top+half*y;
                childRect.set(left,top,left+half,top+half);
                canvas.drawBitmap(child,null,childRect,paint);
                covered=true;
            }
            return covered;
        }
        private float projectX(double lon){return (float)(getWidth()/2.0+MapProjection.deltaX(MapProjection.x(lon),centerX)*world());}
        private float projectY(double lat){return (float)(getHeight()/2.0+(MapProjection.y(lat)-centerY)*world());}

        private void drawLeg(Canvas canvas,double x0,double y0,double x1,double y1,double pixels){
            double start=getWidth()/2.0+MapProjection.deltaX(x0,centerX)*pixels;
            double end=start+MapProjection.deltaX(x1,x0)*pixels;
            double startY=getHeight()/2.0+(y0-centerY)*pixels;
            double endY=getHeight()/2.0+(y1-centerY)*pixels;
            if(Math.max(startY,endY)<0||Math.min(startY,endY)>getHeight())return;
            int first=(int)Math.ceil(-Math.max(start,end)/pixels),last=(int)Math.floor((getWidth()-Math.min(start,end))/pixels);
            for(int repeat=first;repeat<=last&&repeat<first+32;repeat++)
                canvas.drawLine((float)(start+repeat*pixels),(float)startY,(float)(end+repeat*pixels),(float)endY,paint);
        }

        private void drawDetours(Canvas canvas,boolean markers,double pixels,float radius){
            if(detours.isEmpty()||routeVisited<0||routeVisited>=route.size())return;
            double x=MapProjection.x(Control.engine.longitude),y=MapProjection.y(Control.engine.latitude);
            int amber=Color.rgb(177,85,8);
            paint.setStyle(Paint.Style.FILL);paint.setStrokeWidth(Math.max(3,tileSize/70f));
            for(int i=0;i<detours.size();i++){
                MotionEngine.Detour d=detours.get(i);
                double dx=MapProjection.x(d.lon),dy=MapProjection.y(d.lat);
                if(markers){
                    float left=projectX(d.lon),top=projectY(d.lat);
                    paint.setColor(Color.WHITE);canvas.drawCircle(left,top,radius+2,paint);
                    paint.setColor(amber);canvas.drawCircle(left,top,radius,paint);
                    paint.setTextAlign(Paint.Align.CENTER);paint.setColor(Color.WHITE);
                    paint.setTextSize(radius*(i>=9?.79f:.98f));
                    canvas.drawText(detourLabels[i],left,top-(paint.ascent()+paint.descent())/2,paint);
                }else{
                    paint.setColor(amber);drawLeg(canvas,x,y,dx,dy,pixels);
                }
                x=dx;y=dy;
            }
            if(!markers){
                double[] point=route.get(routeVisited);
                drawLeg(canvas,x,y,point[0],point[1],pixels);
            }
        }

        /** Each segment takes the shortest horizontal wrap, splitting at the dateline when needed. */
        private void drawRoute(Canvas canvas,boolean markers) {
            if(route.isEmpty() || getWidth()<=0 || getHeight()<=0)return;
            double pixels=world();float radius=Math.max(11,tileSize/20f);
            int saved=canvas.save();
            if(zoom==0)canvas.clipRect((float)((getWidth()-pixels)/2),(float)((getHeight()-pixels)/2),(float)((getWidth()+pixels)/2),(float)((getHeight()+pixels)/2));
            paint.setStyle(Paint.Style.FILL);paint.setStrokeWidth(Math.max(2,tileSize/90f));
            if(markers)occupied.clear();
            int segments=route.size()+(!markers && routeLoop && route.size()>2?1:0);
            for(int i=0;i<segments;i++) {
                double[] point=route.get(i%route.size());
                double pointX=point[0];
                double x=getWidth()/2.0+MapProjection.deltaX(pointX,centerX)*pixels;
                double y=getHeight()/2.0+(point[1]-centerY)*pixels;
                if(!markers && i>0) {
                    double[] previous=route.get(i-1);
                    paint.setColor(routeVisited>=0&&i<=routeVisited?Color.rgb(154,160,166):Color.rgb(25,103,190));
                    drawLeg(canvas,previous[0],previous[1],pointX,point[1],pixels);
                }
                if(markers) {
                    int first=(int)Math.ceil((-radius-x)/pixels),last=(int)Math.floor((getWidth()+radius-x)/pixels);
                    for(int repeat=first;repeat<=last && repeat<first+32;repeat++) {
                        float shownX=(float)(x+repeat*pixels),shownY=(float)y;
                        if(shownY < -radius || shownY > getHeight()+radius)continue;
                        if(route.size()>RouteDraft.MANUAL_LIMIT){
                            int col=(int)((shownX+radius)/(radius*2)),row=(int)((shownY+radius)/(radius*2));
                            int cell=row*((int)(getWidth()/(radius*2))+3)+col;
                            if(occupied.get(cell)&&i!=routeVisited)continue;
                            occupied.set(cell);
                        }
                        paint.setColor(Color.WHITE);canvas.drawCircle(shownX,shownY,radius+2,paint);
                        paint.setColor(routeVisited<0?Color.rgb(25,103,190):i<routeVisited?Color.rgb(154,160,166):i==routeVisited?Color.rgb(30,142,62):Color.rgb(25,103,190));
                        canvas.drawCircle(shownX,shownY,radius,paint);
                        int label=routeLabels!=null&&i<routeLabels.length?routeLabels[i]:i+1;
                        paint.setTextSize(radius*(label<100?1.1f:label<1000?.86f:.68f));paint.setTextAlign(Paint.Align.CENTER);paint.setColor(Color.WHITE);
                        Paint.FontMetrics font=paint.getFontMetrics();canvas.drawText(label==0?"R":Integer.toString(label),shownX,shownY-(font.ascent+font.descent)/2,paint);
                    }
                }
            }
            drawDetours(canvas,markers,pixels,radius);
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
                    boolean insideWorld = MapProjection.inside(centerX + (event.getX()-getWidth()/2.0)/world(),
                        centerY + (event.getY()-getHeight()/2.0)/world(), zoom != 0);
                    if (!dragged && !multiTouch) {
                        // A tap selects the marker. Movement still requires an explicit action.
                        List<JSONObject> hits = poiLayer.hasLayers() ? poiLayer.hits(event.getX(), event.getY()) : Collections.<JSONObject>emptyList();
                        if (!hits.isEmpty()) {
                            performClick();
                            poiLayer.choose(hits, point -> {
                                remember();
                                latitude=point.optDouble("lat"); longitude=point.optDouble("lon");
                                selectedPoi=point; placeName=point.optString("name", "");
                                if (placeName.isEmpty()) placeName=poiLayer.poiShortLabel(point);
                                updateSelection(true); invalidate();
                            });
                            getParent().requestDisallowInterceptTouchEvent(false); return true;
                        }
                        if (insideWorld) {
                            remember();
                            longitude = MapProjection.longitude(MapProjection.offsetX(centerX, event.getX() - getWidth() / 2.0, world()));
                            latitude = MapProjection.latitude(MapProjection.offsetY(centerY, event.getY() - getHeight() / 2.0, world()));
                            selectedPoi=null; placeName=null; updateSelection(true); invalidate(); performClick();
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
