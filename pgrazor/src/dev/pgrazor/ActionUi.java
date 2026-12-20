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
 * Action button dialog and activity configuration.
 */
public final class ActionUi {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService GPX_LIST_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pgrazor-spin-ui-gpx");
        t.setDaemon(true);
        return t;
    });

    private ActionUi() {}
    private static final java.util.WeakHashMap<Activity,java.lang.ref.WeakReference<SettingsPanel>> panels=new java.util.WeakHashMap<>();
    static void register(Activity a,SettingsPanel panel){panels.put(a,new java.lang.ref.WeakReference<>(panel));}
    private static void shortcuts(Activity a,LinearLayout body,AlertDialog dialog){
        String[] names={"Catch & Collect","Auto-transfer items","Pokémon & Transfer","Autopilot","Battles",
            "Auto Gym","Auto Rocket","Auto-Raid","Auto Max","Send & Open Gifts","EZ Button Dailies","Smart Catch"};
        LinearLayout shortcuts=new LinearLayout(body.getContext());
        shortcuts.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(shortcuts,new LinearLayout.LayoutParams(-1,-2));
        ActionHelp.attach(a,shortcuts,"Quick configuration");
        // Place the shortcut before its trailing help control.
        Button open=new Button(body.getContext());
        open.setText("Quick configuration");open.setAllCaps(false);
        shortcuts.addView(open,0,new LinearLayout.LayoutParams(0,-2,1));
        open.setOnClickListener(v->
            new AlertDialog.Builder(body.getContext()).setTitle("Quick configuration").setItems(names,(d,i)->{
                switch(i){
                    case 5:AutoGymDialog.show(a);break;
                    case 6:AutoRocketDialog.show(a);break;
                    case 7:AutoRaidDialog.show(a);break;
                    case 8:AutoMaxDialog.show(a);break;
                    case 9:GiftBatchDialog.show(a);break;
                    case 10:EzDailiesDialog.show(a);break;
                    case 11:SmartCatchSettings.show(a);break;
                    default:
                        java.lang.ref.WeakReference<SettingsPanel> ref=panels.get(a);
                        SettingsPanel panel=ref==null?null:ref.get();
                        if(panel!=null){if(i!=1)dialog.dismiss();panel.managerShortcut(names[i]);}
                }
            }).show());
    }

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

        final AutomationManager manager = new AutomationManager(activity,body);
        final Runnable update = manager;
        LinearLayout searchBar = new LinearLayout(ui);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        searchBar.setBackground(SettingsUi.fieldBackground(ui));
        searchBar.setMinimumHeight(Theme.dp(ui, 48));
        searchBar.setPadding(Theme.dp(ui, 12), 0, Theme.dp(ui, 2), 0);
        SettingsUi.SearchGlyph glass = new SettingsUi.SearchGlyph(ui);
        LinearLayout.LayoutParams glassLp = new LinearLayout.LayoutParams(Theme.dp(ui, 18), Theme.dp(ui, 18));
        glassLp.rightMargin = Theme.dp(ui, 10);
        searchBar.addView(glass, glassLp);
        EditText searchField = new EditText(ui);
        searchField.setTag(SettingsUi.TAG_PLAIN_FIELD, Boolean.TRUE);
        searchField.setBackground(null);
        searchField.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.TYPE_BODY);
        searchField.setTextColor(Theme.ink());
        searchField.setHintTextColor(Theme.faint());
        searchField.setIncludeFontPadding(false);
        searchField.setGravity(android.view.Gravity.CENTER_VERTICAL);
        searchField.setHint("Search Automation Manager");
        searchField.setSingleLine(true);
        searchField.setPadding(0, Theme.dp(ui, 8), 0, Theme.dp(ui, 8));
        searchField.setMinHeight(Theme.dp(ui, 48));
        searchField.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        searchField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchBar.addView(searchField, new LinearLayout.LayoutParams(0, -2, 1f));
        SettingsUi.ClearGlyph clearSearch = new SettingsUi.ClearGlyph(ui);
        clearSearch.setVisibility(View.GONE);
        searchBar.addView(clearSearch, new LinearLayout.LayoutParams(Theme.dp(ui, 48), Theme.dp(ui, 48)));
        clearSearch.setOnClickListener(v -> searchField.setText(""));
        searchField.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable s) {
                String q = s.toString();
                clearSearch.setVisibility(q.isEmpty() ? View.GONE : View.VISIBLE);
                manager.filter(q);
            }
        });
        LinearLayout container = new LinearLayout(ui);
        container.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, -2);
        barLp.setMargins(pad, pad, pad, Theme.dp(ui, 4));
        container.addView(searchBar, barLp);
        ScrollView scroll = new ScrollView(ui);
        scroll.addView(body);
        container.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        AlertDialog dialog = new AlertDialog.Builder(ui)
            .setTitle("Automation Manager")
            .setView(container)
            .setPositiveButton("Done", null)
            .create();
        shortcuts(activity,body,dialog);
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

    static void drawPlan(Activity a,LinearLayout panel,SpinCooldownPreferences p,Runnable redraw){
        panel.removeAllViews();
        Context ui=panel.getContext();
        String[] triggers={"At the 24-hour spin limit","On Start"};
        actionButton(panel,"Run activities · "+triggers[p.immediate?1:0]).setOnClickListener(v->
            new AlertDialog.Builder(ui).setTitle("Run activities").setSingleChoiceItems(triggers,p.immediate?1:0,(d,i)->{
                edit(q->{q.immediate=i==1;if(q.immediate)q.waitOnly=false;});d.dismiss();redraw.run();
            }).show());
        captionText(ui,panel,p.immediate?"After the last cycle, continue background actions unless set to stop. The spin limit still applies.":"Activities begin when the spin limit is reached.");
        if(!p.immediate){
        CheckBox wait=new CheckBox(ui);wait.setText("Only wait at the nearest PokéStop");wait.setChecked(p.waitOnly);
        panel.addView(wait);
        OptionHelp.attach(wait, "Cooldown activities",
            "At the limit, spinning pauses. Each cycle runs the selected activities in order. Tap ↑ to move one up. Unavailable activities are skipped for the rest of this cycle.\n\n"
            + "Set cycles to 0 to repeat indefinitely. Choose the wait option to skip activities and wait at the nearest PokéStop.");
        wait.setOnCheckedChangeListener((v,on)->{edit(q->q.waitOnly=on);redraw.run();});
        if(p.waitOnly)return;
        }
        actionButton(panel,p.breakEvery==0?"Scheduled breaks · Off":"Break every "+p.breakEvery+" cycles")
            .setOnClickListener(v->promptInt(a,"Cycles between breaks · 0 disables",p.breakEvery,(q,n)->q.breakEvery=n,redraw));
        if(p.breakEvery>0)actionButton(panel,"Break duration · "+p.breakMinutes+" min")
            .setOnClickListener(v->promptInt(a,"Break length in minutes (1–1440)",p.breakMinutes,(q,n)->q.breakMinutes=n,redraw));
        actionButton(panel,p.cycles==0?"Repeat forever":"Run "+p.cycles+(p.cycles==1?" cycle":" cycles")+(p.immediate?"":", then wait at the nearest PokéStop"))
            .setOnClickListener(v->promptInt(a,"Total cycles · 0 repeats forever",p.cycles,(q,n)->q.cycles=n,redraw));
        captionText(ui,panel,"Priority · tap ↑ to move an activity earlier. Unavailable activities are skipped for the rest of this cycle.");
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
            String summary=AutomationManager.conditionLabel(p.rules[i]);
            if(kind==8)summary="Defenders & triggers · "+(p.defenderGoal>0?"Target "+p.defenderGoal:"Maintenance off")
                +(p.skipGymAtCoinCap?" · Skip at 50 coins":" · Coin check off")+"\n"+summary;
            actionButton(panel,summary).setOnClickListener(v->AutomationManager.conditions(a,i,redraw));
            String unit=kind==32&&p.autoWalkMode==0?"POIs":kind==8?"whole gyms":kind==16?"routes":"runs";
            if((kind&11)!=0){
                String scope=(p.sessionMask&kind)!=0?" total until Stop":" each cycle";
                actionButton(panel,"Limit · "+p.limits[i]+" "+unit+scope)
                    .setOnClickListener(v->limitDialog(a,kind,i,unit,redraw));
            }else if(kind==16){
                actionButton(panel,"Configure In-game Routes · "+p.limits[i]+" per cycle")
                    .setOnClickListener(v->GameRoutesDialog.configure(a,p.limits[i],count->{
                        edit(q->q.limits[i]=count);redraw.run();
                    }));
            }else if(kind!=64)actionButton(panel,unit+" per cycle · "+p.limits[i]).setOnClickListener(v->{
                if(kind==32&&p.autoWalkMode==SpinCooldownPreferences.WALK_NEARBY)showNearbyWalkCount(a,redraw);
                else promptInt(a,box.getText()+" · "+unit,p.limits[i],(q,n)->q.limits[i]=n,redraw);
            });
            if(i<4){
                Button daily=actionButton(panel,"");
                daily.setTag("daily-limit-"+i);
                dailyButton(daily,i);
            }
            if(kind!=16)actionButton(panel,kind==32?(p.autoWalkMode==0?"Nearby POIs":"GPX · "+p.autoWalkRouteName):"Configure "+box.getText()).setOnClickListener(v->{
                switch(kind){case 1:AutoRaidDialog.show(a);break;case 2:AutoRocketDialog.show(a);break;
                case 4:AutoMaxDialog.show(a);break;case 8:AutoGymDialog.show(a);break;
                case 32:showWalkModeDialog(a,redraw);break;case 64:GiftBatchDialog.show(a);}
            });
        }
        if(p.mode>=0)return;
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
                SpinCooldownPreferences copy = SpinCooldownController.draft();
                if(parsed<0||parsed>100000){edit.setError("Use 0–100000");return;}
                setter.set(copy, parsed);
                try {
                    SpinCooldownController.saveDraft(copy);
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
    static void showNearbyWalkCount(Activity a,Runnable onSaved,boolean selectNearby){
        Context ui=Theme.wrap(a);
        LinearLayout box=new LinearLayout(ui);box.setOrientation(LinearLayout.VERTICAL);
        TextView available=new TextView(ui);box.addView(available);
        EditText count=new EditText(ui);count.setInputType(InputType.TYPE_CLASS_NUMBER);
        SpinCooldownPreferences current=SpinCooldownController.draft();count.setText(String.valueOf(selectNearby?current.limits[5]:current.nearbyCount));
        count.setHint("POIs to visit");box.addView(count);
        CheckBox all=new CheckBox(ui);all.setText("All");all.setChecked(selectNearby?current.limits[5]==AutoWalkPlanner.MAX_STOPS:current.walkAll);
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
                edit(p->{if(selectNearby){p.autoWalkMode=0;p.limits[5]=AutoWalkPlanner.MAX_STOPS;}else{p.walkAll=true;p.nearbyCount=AutoWalkPlanner.MAX_STOPS;}});
                d.dismiss();if(onSaved!=null)onSaved.run();
            }
        });
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                int n=all.isChecked()?AutoWalkPlanner.MAX_STOPS:Integer.parseInt(count.getText().toString().trim());
                if(n<1||n>AutoWalkPlanner.MAX_STOPS)throw new NumberFormatException();
                edit(p->{if(selectNearby){p.autoWalkMode=0;p.limits[5]=n;}else{p.walkAll=all.isChecked();p.nearbyCount=n;if(p.mode<0)p.limits[5]=n;}});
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

    static void dailyButton(TextView button,int index){
        dailyLabel(button,index);
        button.setOnClickListener(v->{
            Context ui=button.getContext();
            LinearLayout body=AutomationManager.column(ui);
            int pad=Theme.dp(ui,18);body.setPadding(pad,0,pad,pad);
            String unit=new String[]{"raids","Rocket battles","Max Battles","gyms taken down"}[index];
            EditText input=AutomationManager.number(body,"Maximum per day (0 = unlimited)",DailyLimits.limit(index));
            AutomationManager.label(body,DailyLimits.used(index)+" "+unit+" completed today. Shared across presets and standalone runs on this profile. Resets at midnight on this phone.");
            AlertDialog dialog=new AlertDialog.Builder(ui).setTitle(SpinCooldownCoordinator.kindLabel(1<<index))
                .setView(body).setNegativeButton("Cancel",null).setPositiveButton("Save",null).show();
            dialog.getButton(-1).setOnClickListener(save->{
                try{
                    int n=Integer.parseInt(input.getText().toString().trim());
                    if(n<0||n>100000)throw new IllegalArgumentException();
                    if(DailyLimits.store==null){input.setError("Profile storage unavailable");return;}
                    DailyLimits.store.setLimit(DailyLimits.KEYS[index],n);
                    dailyLabel(button,index);dialog.dismiss();
                }catch(IllegalArgumentException invalid){input.setError("Enter 0–100000");}
            });
        });
    }
    static void dailyLabel(TextView button,int index){
        int limit=DailyLimits.limit(index);
        String text="Maximum per day · "+(limit==0?"Unlimited":DailyLimits.used(index)+" / "+limit+" used");
        if(!text.contentEquals(button.getText()))button.setText(text);
    }

    private static void limitDialog(Activity a,int kind,int index,String unit,Runnable redraw){
        Context ui=Theme.wrap(a);
        SpinCooldownPreferences p=SpinCooldownController.draft();
        LinearLayout body=AutomationManager.column(ui);
        int pad=Theme.dp(ui,18);body.setPadding(pad,0,pad,pad);
        EditText count=AutomationManager.number(body,"Maximum "+unit,p.limits[index]);
        android.widget.RadioGroup choices=new android.widget.RadioGroup(ui);
        body.addView(choices);
        for(String title:new String[]{"Each cycle","Entire session"}){
            android.widget.RadioButton option=new android.widget.RadioButton(ui);
            option.setId(View.generateViewId());option.setText(title);choices.addView(option);
        }
        int session=choices.getChildAt(1).getId();
        choices.check((p.sessionMask&kind)!=0?session:choices.getChildAt(0).getId());
        AutomationManager.label(body,"A cycle is one pass through the activity list. A session lasts from Start to Stop. With a limit of 3 over 2 cycles, choose Each cycle for up to 6 or Entire session for up to 3.");
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle(SpinCooldownCoordinator.kindLabel(kind)+" limit")
            .setView(body).setNegativeButton("Cancel",null).setPositiveButton("Save",null).show();
        dialog.getButton(-1).setOnClickListener(v->{
            try{
                int n=Integer.parseInt(count.getText().toString().trim());
                if(n<1||n>100000)throw new IllegalArgumentException();
                edit(q->{q.limits[index]=n;q.sessionMask=choices.getCheckedRadioButtonId()==session?q.sessionMask|kind:q.sessionMask&~kind;});
                dialog.dismiss();redraw.run();
            }catch(IllegalArgumentException invalid){count.setError("Enter 1–100000");}
        });
    }

    private static void edit(PrefEdit mutator) {
        SpinCooldownPreferences copy = SpinCooldownController.draft();
        mutator.apply(copy);
        try { SpinCooldownController.saveDraft(copy); }
        catch (IllegalArgumentException ignored) {}
    }

    private static void setTextIfChanged(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }
}
