package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Autopilot settings section for rolling 24-hour PokéStop spin limit management and cooldown-period
 * activity switching. Built into its own card alongside Autopilot / Auto off triggers.
 */
public final class SpinCooldownUi {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService GPX_LIST_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pgrazor-spin-ui-gpx");
        t.setDaemon(true);
        return t;
    });

    private SpinCooldownUi() {}

    @FunctionalInterface
    private interface PrefEdit { void apply(SpinCooldownPreferences p); }

    @FunctionalInterface
    private interface IntSetter { void set(SpinCooldownPreferences p, int value); }

    public static AlertDialog show(Activity activity) {
        return show(activity, null);
    }

    public static AlertDialog show(Activity activity, Runnable onChanged) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        Context ui = Theme.wrap(activity);
        LinearLayout body = new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dp(ui, 16);
        body.setPadding(pad, pad, pad, pad);

        final Runnable update = populate(activity, body);
        ScrollView scroll = new ScrollView(ui);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(ui)
            .setTitle("PokéStop Spin Manager")
            .setView(scroll)
            .setPositiveButton("Done", null)
            .create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable tick = new Runnable() {
            public void run() {
                if (dialog.isShowing()) {
                    update.run();
                    handler.postDelayed(this, 1000L);
                }
            }
        };
        DialogLifecycle.bind(activity, dialog, () -> {
            handler.removeCallbacks(tick);
            if (onChanged != null) onChanged.run();
        });
        dialog.setOnShowListener(d -> {
            Theme.style(body);
            Theme.chrome(dialog);
            Theme.card(dialog);
            handler.post(tick);
        });
        dialog.show();
        return dialog;
    }

    public static Runnable populate(Activity activity, LinearLayout body) {
        Context ui = body.getContext();
        LinearLayout root = new LinearLayout(ui);
        root.setOrientation(LinearLayout.VERTICAL);
        body.addView(root);

        TextView liveSummary = captionText(ui, root, "");

        CheckBox enableBox = new CheckBox(ui);
        enableBox.setText("Apply the 24-hour spin limit");
        root.addView(enableBox);
        OptionHelp.attach(enableBox, "Spin limits and estimates",
            "The default of 1,200 spins in a rolling 24-hour window comes from player reports. Each spin expires 24 hours after it was recorded.\n\n"
            + "Two out-of-range responses at different stops within 40 m in two minutes can set the local count to your limit. This is an estimate. Location errors can also cause these responses.\n\n"
            + "The Gym Defender Bonus has a separate daily limit of 50 PokéCoins.");

        CheckBox overlayBox = new CheckBox(ui);
        overlayBox.setText("Show Action button on the map");
        root.addView(overlayBox);

        LinearLayout options = new LinearLayout(ui);
        options.setOrientation(LinearLayout.VERTICAL);
        CheckBox continuous=new CheckBox(ui);
        continuous.setText("AutoWalk while Autopilot is on");
        root.addView(continuous);
        OptionHelp.attach(continuous, "Continuous AutoWalk",
            "While Autopilot is on, walk between nearby points of interest (POIs). Each time a route ends, plan another from the latest nearby locations. All uses every available POI up to the route limit.\n\n"
            + "During a spin cooldown, your cooldown activities take priority. Continuous AutoWalk resumes when the cooldown ends.");
        Button nearbyCount=actionButton(root,"");
        SmartCatchSettings.addWalkingAndBagControls(activity, root);
        root.addView(options);

        Button limitBtn = actionButton(options, "");
        Button adjust=actionButton(options,"Edit the 24-hour count");
        OptionHelp.attach(adjust, "Adjusting the counter",
            "Edits affect only this device’s count. Lowering the count removes the oldest spins first. Added spins expire after 24 hours. Choose Restore recorded count to undo the correction. The game’s limits still apply.");
        Button restore=actionButton(options,"Restore recorded count");

        LinearLayout commands=new LinearLayout(ui);
        options.addView(commands);
        Button startStop=actionButton(commands,""),pauseResume=actionButton(commands,"");
        for(Button b:new Button[]{startStop,pauseResume})b.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        startStop.setOnClickListener(v->{
            if(SpinCooldownController.managing()){
                if(!Control.vgpOverlay())Control.setVgpOverlay(true);
                Control.setVgpEnabled(!Control.autopilotOn());
                return;
            }
            if(Control.spinArmed()){SpinCooldownCoordinator.reset();Control.setVgpEnabled(false);}
            else {if(!Control.vgpOverlay())Control.setVgpOverlay(true);Control.setVgpEnabled(true);}
        });
        pauseResume.setOnClickListener(v->{
            if(SpinCooldownCoordinator.paused)SpinCooldownCoordinator.resume();else SpinCooldownCoordinator.pause();
        });
        LinearLayout plan=new LinearLayout(ui);plan.setOrientation(LinearLayout.VERTICAL);options.addView(plan);
        String[] drawn={""};
        final long[] lastSummaryAt = {0L};
        final long[] lastSummaryVer = {-1L};
        final String[] lastSummaryKey = {""};
        final String[] lastSummaryText = {""};

        Runnable refresh = () -> {
            SpinCooldownPreferences p = SpinCooldownController.autopilotSettings();
            long nowMono = SystemClock.elapsedRealtime();
            long ver = SessionStats.version();
            String key = p.key() + "|" + SpinCooldownController.isCoolingDown() + "|" + SpinCooldownController.shortRemaining() + "|" + Control.spinOverlay() + "|" + Control.spinCounter();
            if (!key.equals(lastSummaryKey[0]) || ver != lastSummaryVer[0] || nowMono - lastSummaryAt[0] >= 1000L || nowMono < lastSummaryAt[0]) {
                lastSummaryKey[0] = key;
                lastSummaryVer[0] = ver;
                lastSummaryAt[0] = nowMono;
                String summary = SpinCounter.details()+"\n"+SpinCooldownCoordinator.progress()+"\n"+SpinCooldownController.diagnostics();
                if (!summary.equals(lastSummaryText[0])) {
                    lastSummaryText[0] = summary;
                    liveSummary.setText(summary);
                }
            }
            continuous.setChecked(p.continuousWalk);
            setTextIfChanged(nearbyCount,"Nearby POIs · "+(p.walkAll?"All":String.valueOf(p.limits[5])));
            enableBox.setChecked(p.enabled);
            overlayBox.setChecked(Control.spinOverlay());
            options.setVisibility(p.enabled?View.VISIBLE:View.GONE);
            boolean available=!SpinCooldownController.managing();
            startStop.setEnabled(true);
            startStop.setText((available?Control.spinArmed():Control.autopilotOn())?"Stop":"Start");
            pauseResume.setText(SpinCooldownCoordinator.paused?"Resume":"Pause");
            pauseResume.setEnabled(available&&Control.spinArmed());
            limitBtn.setText("24-hour limit · "+p.limit);
            if(!drawn[0].equals(p.key())){
                drawn[0]=p.key();
                drawPlan(activity,plan,p,()->{drawn[0]="";drawPlanRefresh(plan,activity);});
            }
        };
        plan.setTag(refresh);
        continuous.setOnCheckedChangeListener((v,on)->{
            if(on!=SpinCooldownController.autopilotSettings().continuousWalk)edit(p->p.continuousWalk=on);
        });
        nearbyCount.setOnClickListener(v->showNearbyWalkCount(activity,refresh,false));
        enableBox.setOnCheckedChangeListener((v, on) -> {
            if (on != SpinCooldownController.autopilotSettings().enabled) {
                edit(p -> p.enabled = on);
                refresh.run();
            }
        });
        overlayBox.setOnCheckedChangeListener((v, on) -> {
            if (on != Control.spinOverlay()) {
                Control.setSpinOverlay(on);
                refresh.run();
            }
        });
        adjust.setOnClickListener(v->{
            int current=SpinCounter.total();
            if(current>=0)promptInt(activity,"Spins in the last 24 hours",current,(q,n)->SessionStats.correctSpins(n),refresh);
            else android.widget.Toast.makeText(activity,"Waiting for game statistics",android.widget.Toast.LENGTH_SHORT).show();
        });
        restore.setOnClickListener(v->{SessionStats.correctSpins(-1);refresh.run();});
        limitBtn.setOnClickListener(v -> promptInt(activity, "24-hour spin limit (1–" + SpinCooldownPreferences.MAX_LIMIT + ")",
            SpinCooldownController.autopilotSettings().limit,
            (p, val) -> {
                p.limit = val;
                if (p.rotation > p.limit) p.rotation = p.limit;
            }, refresh));
        refresh.run();
        return refresh;
    }
    private static void drawPlanRefresh(LinearLayout plan,Activity a){plan.post((Runnable)plan.getTag());}
    private static void drawPlan(Activity a,LinearLayout panel,SpinCooldownPreferences p,Runnable redraw){
        panel.removeAllViews();
        Context ui=panel.getContext();
        CheckBox wait=new CheckBox(ui);wait.setText("Only wait at the nearest PokéStop");wait.setChecked(p.waitOnly);
        panel.addView(wait);
        OptionHelp.attach(wait, "Cooldown activities",
            "At the limit, spinning pauses. Each cycle runs the selected activities in order. Tap ↑ to move one up. Unavailable activities are skipped.\n\n"
            + "Set cycles to 0 to repeat indefinitely. Choose the wait option to skip activities and wait at the nearest PokéStop.");
        wait.setOnCheckedChangeListener((v,on)->{edit(q->q.waitOnly=on);redraw.run();});
        if(p.waitOnly)return;
        actionButton(panel,p.cycles==0?"Repeat forever":"Run "+p.cycles+(p.cycles==1?" cycle":" cycles")+", then wait at the nearest PokéStop")
            .setOnClickListener(v->promptInt(a,"Total cycles · 0 repeats forever",p.cycles,(q,n)->q.cycles=n,redraw));
        captionText(ui,panel,"Priority · tap ↑ to move an activity earlier. Unavailable activities are skipped.");
        for(int k=0;k<p.order.length;k++){
            int pos=k,kind=p.order[k],i=Integer.numberOfTrailingZeros(kind);
            LinearLayout row=new LinearLayout(ui);panel.addView(row);
            CheckBox box=new CheckBox(ui);box.setText(SpinCooldownCoordinator.kindLabel(kind));
            box.setChecked((p.travelActivityMask()&kind)!=0);row.addView(box,new LinearLayout.LayoutParams(0,-2,1));
            box.setOnCheckedChangeListener((v,on)->{edit(q->{switch(kind){
                case 1:q.autoRaid=on;break;case 2:q.autoRocket=on;break;case 4:q.autoMax=on;break;
                case 8:q.autoGym=on;break;case 16:q.gameRoutes=on;break;case 32:q.autoWalk=on;break;case 64:q.gifts=on;
            }});redraw.run();});
            Button up=actionButton(row,"↑");up.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));up.setEnabled(k>0);
            up.setContentDescription("Move "+box.getText()+" up");
            up.setOnClickListener(v->{edit(q->{q.order[pos]=q.order[pos-1];q.order[pos-1]=kind;});redraw.run();});
            if(!box.isChecked())continue;
            String unit=kind==32&&p.autoWalkMode==0?"POIs":kind==8?"whole gyms":kind==16?"routes":"runs";
            if(kind!=64)actionButton(panel,unit+" per cycle · "+p.limits[i]).setOnClickListener(v->{
                if(kind==32&&p.autoWalkMode==SpinCooldownPreferences.WALK_NEARBY)showNearbyWalkCount(a,redraw);
                else promptInt(a,box.getText()+" · "+unit,p.limits[i],(q,n)->q.limits[i]=n,redraw);
            });
            if(kind!=16)actionButton(panel,kind==32?(p.autoWalkMode==0?"Nearby POIs":"GPX · "+p.autoWalkRouteName):"Configure "+box.getText()).setOnClickListener(v->{
                switch(kind){case 1:AutoRaidDialog.show(a);break;case 2:AutoRocketDialog.show(a);break;
                case 4:AutoMaxDialog.show(a);break;case 8:AutoGymDialog.show(a);break;
                case 32:showWalkModeDialog(a,redraw);break;case 64:GiftBatchDialog.show(a);}
            });
        }
        CheckBox catching=new CheckBox(ui);catching.setText("Catch Pokémon");
        catching.setChecked(p.catchPokemon);panel.addView(catching);
        catching.setOnCheckedChangeListener((v,on)->{edit(q->q.catchPokemon=on);redraw.run();});
        captionText(ui,panel,"Catch while walking between POIs, along Routes and on the way to gyms, raids, Max Battles and Rocket encounters. Pauses for battles and waiting.");
        if(!p.catchPokemon)return;
        String[] names={"Pokémon caught","Balls used","Reserve Poké Balls","Reserve Great Balls","Reserve Ultra Balls"};
        for(int j=0;j<names.length;j++){
            int idx=j,n=j==0?p.catches:j==1?p.throwsMax:p.reserve[j-2];
            actionButton(panel,names[j]+" · "+(j<2&&n==0?"Unlimited":n)).setOnClickListener(v->
                promptInt(a,names[idx]+(idx<2?" · 0 for unlimited":""),n,(q,x)->{
                    if(idx==0)q.catches=x;else if(idx==1)q.throwsMax=x;else q.reserve[idx-2]=x;
                },redraw));
        }
    }
    private static TextView captionText(Context ui, LinearLayout parent, String text) {
        TextView view = new TextView(ui);
        view.setText(text);
        view.setTextSize(Theme.TYPE_META);
        int h = Theme.dp(ui, 8);
        view.setPadding(h, Theme.dp(ui, 6), h, h);
        parent.addView(view);
        return view;
    }

    private static Button actionButton(LinearLayout parent, String text) {
        Button b = new Button(parent.getContext());
        b.setText(text);
        b.setAllCaps(false);
        parent.addView(b);
        return b;
    }

    private static Button actionRow(Context ui, LinearLayout parent, String label, CheckBox box, String btnLabel, Runnable action) {
        LinearLayout row = new LinearLayout(ui);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        box.setText(label);
        row.addView(box, new LinearLayout.LayoutParams(0, -2, 1f));
        Button b = new Button(ui);
        b.setText(btnLabel);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        row.addView(b, new LinearLayout.LayoutParams(-2, -2));
        parent.addView(row);
        return b;
    }

    private static void promptInt(Activity a, String title, int initial, IntSetter setter, Runnable onSaved) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        Context ui = Theme.wrap(a);
        EditText edit = new EditText(ui);
        edit.setSingleLine(true);
        edit.setText(String.valueOf(initial));
        edit.setSelectAllOnFocus(true);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        AlertDialog d = new AlertDialog.Builder(ui)
            .setTitle(title)
            .setView(edit)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create();
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> {
            Theme.style(edit);
            Theme.chrome(d);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                int parsed;
                try {
                    parsed = Integer.parseInt(edit.getText().toString().trim());
                } catch (NumberFormatException ignored) {
                    edit.setError("Enter a whole number.");
                    return;
                }
                SpinCooldownPreferences copy = SpinCooldownController.autopilotSettings();
                if(parsed<0||parsed>100000){edit.setError("Use 0–100000");return;}
                setter.set(copy, parsed);
                try {
                    SpinCooldownController.configure(copy);
                } catch (IllegalArgumentException ex) {
                    edit.setError(ex.getMessage());
                    return;
                }
                if (onSaved != null) onSaved.run();
                d.dismiss();
            });
        });
        d.show();
    }

    private static void showWalkModeDialog(Activity a, Runnable onSaved) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        String[] items = { "Nearby POIs", "Choose a saved GPX route…" };
        AlertDialog d = ChoiceList.attach(
            new AlertDialog.Builder(Theme.wrap(a))
                .setTitle("Cooldown Auto-walk route")
                .setNegativeButton("Cancel", null)
                .create(),
            items,
            which -> {
                if (which == 0) {
                    edit(p -> { p.autoWalkMode = SpinCooldownPreferences.WALK_NEARBY; });
                    showNearbyWalkCount(a,onSaved);
                } else {
                    pickSavedGpxRoute(a, onSaved);
                }
            });
        DialogLifecycle.bind(a, d, null);
        d.setOnShowListener(x -> Theme.chrome(d));
        d.show();
    }

    private static void showNearbyWalkCount(Activity a,Runnable onSaved){
        showNearbyWalkCount(a,onSaved,true);
    }
    private static void showNearbyWalkCount(Activity a,Runnable onSaved,boolean selectNearby){
        Context ui=Theme.wrap(a);
        LinearLayout box=new LinearLayout(ui);box.setOrientation(LinearLayout.VERTICAL);
        TextView available=new TextView(ui);box.addView(available);
        EditText count=new EditText(ui);count.setInputType(InputType.TYPE_CLASS_NUMBER);
        count.setText(String.valueOf(SpinCooldownController.autopilotSettings().limits[5]));
        count.setHint("POIs to visit");box.addView(count);
        CheckBox all=new CheckBox(ui);all.setText("All");all.setChecked(SpinCooldownController.autopilotSettings().walkAll);
        count.setEnabled(!all.isChecked());box.addView(all);
        AlertDialog d=new AlertDialog.Builder(ui).setTitle("Nearby Auto-walk")
            .setView(box).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        Handler handler=new Handler(Looper.getMainLooper());
        Runnable poll=new Runnable(){public void run(){
            if(!d.isShowing())return;
            Control.leaseMapPoi();
            double[][] points=AutoWalkDialog.parse(Control.mapPoiSnapshot());
            available.setText(points==null?"Waiting for nearby POIs…":
                AutoWalkPlanner.filter(points).length+" nearby POIs loaded");
            handler.postDelayed(this,1000);
        }};
        DialogLifecycle.bind(a,d,()->handler.removeCallbacks(poll));
        d.show();Theme.chrome(d);handler.post(poll);
        all.setOnCheckedChangeListener((v,on)->{
            count.setEnabled(!on);
            if(on){
                edit(p->{if(selectNearby)p.autoWalkMode=SpinCooldownPreferences.WALK_NEARBY;p.walkAll=true;p.limits[5]=AutoWalkPlanner.MAX_STOPS;});
                d.dismiss();if(onSaved!=null)onSaved.run();
            }
        });
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                int n=all.isChecked()?AutoWalkPlanner.MAX_STOPS:Integer.parseInt(count.getText().toString().trim());
                if(n<1||n>AutoWalkPlanner.MAX_STOPS)throw new NumberFormatException();
                edit(p->{if(selectNearby)p.autoWalkMode=SpinCooldownPreferences.WALK_NEARBY;p.walkAll=all.isChecked();p.limits[5]=n;});
                d.dismiss();if(onSaved!=null)onSaved.run();
            }catch(NumberFormatException invalid){count.setError("Enter 1–"+AutoWalkPlanner.MAX_STOPS);}
        });
    }

    private static void pickSavedGpxRoute(Activity a, Runnable onSaved) {
        GPX_LIST_IO.execute(() -> {
            List<GpxStore.Entry> entries;
            String error = null;
            try {
                entries = new GpxStore(a).list();
            } catch (Exception e) {
                entries = null;
                error = e.getMessage();
            }
            final List<GpxStore.Entry> result = entries;
            final String err = error;
            MAIN.post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (err != null) {
                    Toast.makeText(a, "Could not list saved routes: " + err, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (result == null || result.isEmpty()) {
                    Toast.makeText(a, "No saved GPX routes yet — save one from Auto-walk > GPX first.", Toast.LENGTH_LONG).show();
                    return;
                }
                String[] labels = new String[result.size()];
                for (int i = 0; i < result.size(); i++) {
                    GpxStore.Entry e = result.get(i);
                    labels[i] = e.name + " (" + e.count + (e.count == 1 ? " stop)" : " stops)");
                }
                AlertDialog picker = ChoiceList.attach(
                    new AlertDialog.Builder(Theme.wrap(a))
                        .setTitle("Saved GPX route for cooldown")
                        .setNegativeButton("Cancel", null)
                        .create(),
                    labels,
                    which -> {
                        GpxStore.Entry chosen = result.get(which);
                        edit(p -> {
                            p.autoWalkMode = SpinCooldownPreferences.WALK_GPX;
                            p.autoWalkRouteId = chosen.id;
                            p.autoWalkRouteName = SpinCooldownPreferences.sanitizeRouteName(chosen.name);
                        });
                        if (onSaved != null) onSaved.run();
                    });
                DialogLifecycle.bind(a, picker, null);
                picker.setOnShowListener(x -> Theme.chrome(picker));
                picker.show();
            });
        });
    }

    private static void edit(PrefEdit mutator) {
        SpinCooldownPreferences copy = SpinCooldownController.autopilotSettings();
        mutator.apply(copy);
        try { SpinCooldownController.configure(copy); }
        catch (IllegalArgumentException ignored) {}
    }

    private static void setTextIfChanged(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }
}
