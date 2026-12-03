package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Properties;

/** Account settings are persisted by Control alongside its other properties. */
public final class SmartCatchSettings {
    private SmartCatchSettings() {}
    private static final SmartCatchPreferences preferences=new SmartCatchPreferences();
    private static final VgpTriggerPreferences triggers=new VgpTriggerPreferences();
    /** Auto off/on state: re-checked at most every CHECK_MS, and only while VGP is on with VGP+ and the trigger. */
    private static final Object TRIGGER_LOCK=new Object();
    private static final long CHECK_MS=2000, FRESH_MS=120_000;
    private static boolean held;
    private static long checkedAt;
    private static String checkedKey="",heldStatus="";
    private static final int[] BERRIES={0,701,703,705,706,708};
    private static final String[] SPEED_NAMES={"Normal (about 1.5 s)","Fast (about 1 s)","Fastest (about 0.5 s)"};
    private static final String[] BERRY_NAMES={"Off","Razz","Nanab","Pinap","Golden Razz","Silver Pinap"};
    public static void init(Context context) {}
    public static void read(Properties p){preferences.read(p);triggers.read(p);}
    public static void write(Properties p){preferences.write(p);triggers.write(p);}
    public static String config(){return preferences.config();}
    /** Gym-disc spinning follows VGP's actual run/cooldown gate, not catch availability. */
    public static boolean gymSpinActive(){return preferences.enabled()&&preferences.spinGyms()&&Control.vgpEnabled()&&!vgpHeld();}
    public static String normalizeSpecies(String value){return SmartCatchPreferences.normalizeSpecies(value);}
    static int speed(){return preferences.speed();}
    static boolean shinyOnly(){return preferences.shinyOnly();}
    static boolean backgroundOnly(){return preferences.backgroundOnly();}
    static boolean premiumIv(){return preferences.premiumIv();}
    static String candySpecies(){return preferences.candySpecies();}
    static void setCandySpecies(String value){set("CandySpecies",value);}
    static String catchSpecies(){return preferences.catchSpecies();}
    static void setCatchSpecies(String value){set("CatchSpecies",value);}
    /**
     * Whether any auto off trigger holds VGP off now. Until a recent Session stats reading exists (the
     * game reports its counters about every 10 s) VGP is held off too, so it never runs on a stale count.
     */
    static boolean vgpHeld(){
        if(!preferences.enabled()||!triggers.active()){synchronized(TRIGGER_LOCK){held=false;heldStatus="";checkedKey="";}return false;}
        long now=android.os.SystemClock.elapsedRealtime();String key=triggers.key();
        synchronized(TRIGGER_LOCK){if(key.equals(checkedKey)&&checkedAt>0&&now-checkedAt>=0&&now-checkedAt<CHECK_MS)return held;}
        long wall=System.currentTimeMillis();
        boolean anyStale=false;int triggeredMetric=-1;long triggeredCount=-1;
        for(int m=0;m<VgpTriggerPreferences.METRICS;m++){
            if(!triggers.metricEnabled(m))continue;
            SessionStatsHistory.Change change=SessionStats.change(triggers.windowMs(m));
            boolean fresh=change!=null&&wall-change.updatedAt>=-FRESH_MS&&wall-change.updatedAt<=FRESH_MS;
            if(!fresh){anyStale=true;continue;}
            long count=Math.round(change.get(triggers.counter(m)));
            if(triggers.holds(m,count)&&triggeredMetric<0){triggeredMetric=m;triggeredCount=count;}
        }
        String logged=null;boolean result;
        synchronized(TRIGGER_LOCK){
            boolean previous=held;
            if(triggeredMetric>=0){held=true;heldStatus=triggers.heldStatus(triggeredMetric,triggeredCount);}
            else if(anyStale){held=true;heldStatus="Auto off: waiting for the game's counts";}
            else{held=false;heldStatus="";}
            if(held!=previous){
                if(triggeredMetric>=0)logged="OFF: "+triggers.describe(triggeredMetric,triggeredCount)+" (off at "+triggers.off(triggeredMetric)+")";
                else if(!held&&!anyStale)logged="ON: all enabled counts below max";
            }
            checkedKey=key;checkedAt=now;result=held;
        }
        if(logged!=null)Control.event("vgp-trigger",logged);
        return result;
    }
    /** The VGP status while the trigger holds it off, otherwise empty. */
    static String vgpHeldStatus(){synchronized(TRIGGER_LOCK){return held?heldStatus:"";}}
    private static String triggerNow(){
        if(!triggers.anyMetricEnabled())return "Now: no limits enabled.";
        StringBuilder sb=new StringBuilder("Now:");
        for(int m=0;m<VgpTriggerPreferences.METRICS;m++){
            if(!triggers.metricEnabled(m))continue;
            SessionStatsHistory.Change change=SessionStats.change(triggers.windowMs(m));
            if(change==null){sb.append(" ").append(VgpTriggerPreferences.METRIC_NAMES[m]).append(": no Session stats reading yet.");continue;}
            sb.append(" ").append(triggers.describe(m,Math.round(change.get(triggers.counter(m))))).append(".");
            if(change.coveredMs+120_000<triggers.windowMs(m))sb.append(" (readings for ").append(Math.max(1,Math.round(change.coveredMs/3600_000.0))).append(" h)");
        }
        return sb.toString();
    }
    private static void setTrigger(String key,Object value){triggers.set(key,String.valueOf(value));synchronized(TRIGGER_LOCK){checkedKey="";}persist();}
    private static void setTrigger(int metric,String field,Object value){triggers.set(metric,field,String.valueOf(value));synchronized(TRIGGER_LOCK){checkedKey="";}persist();}
    private static String count(String ids,String none){return ids.isEmpty()?none:ids.split(",").length+" selected";}
    private static void set(String key,Object value){preferences.set(key,String.valueOf(value));persist();}
    private static void persist(){Control.saveSettings();}
    public static Runnable populate(Activity activity,LinearLayout body){
        Context ui=body.getContext();
        CheckBox mode=new CheckBox(ui);mode.setText("VGP+");mode.setChecked(preferences.enabled());body.addView(mode);
        LinearLayout options=new LinearLayout(ui);options.setOrientation(LinearLayout.VERTICAL);body.addView(options);
        TextView description=new TextView(ui);description.setText("Use the VGP overlay to start or stop. VGP+ adds ball, berry and throw choices. High CP/level targets use Ultra Balls; set a threshold to 0 to disable it.");options.addView(description);
        TextView standard=row(activity,options,"Standard ball",new String[]{"Poké Ball","Great Ball","Ultra Ball"},preferences.ball()-1,index->{set("Ball",index+1);});
        CheckBox auto=new CheckBox(ui);auto.setText("VGP+ auto ball");auto.setChecked(preferences.autoBall());options.addView(auto);
        TextView autoTarget=button(options,"VGP+ auto ball target: "+preferences.autoBallTarget()+"%");
        TextView autoHelp=new TextView(ui);autoHelp.setText("Replaces the standard ball: throws the cheapest ball whose catch chance reaches the target, from the server's catch rate with your berry, throw rating and curveball. The Ultra Ball rules below still apply, and a Master Ball is never used.");options.addView(autoHelp);
        autoTarget.setOnClickListener(v->{
            int[] targets=Control.AUTO_BALL_TARGETS;int next=targets[0];
            for(int i=0;i<targets.length;i++)if(targets[i]==preferences.autoBallTarget()){next=targets[(i+1)%targets.length];break;}
            set("AutoBallTarget",next);autoTarget.setText("VGP+ auto ball target: "+next+"%");});
        int berryIndex=0;for(int i=0;i<BERRIES.length;i++)if(BERRIES[i]==preferences.berry())berryIndex=i;
        row(activity,options,"Standard berry",BERRY_NAMES,berryIndex,index->{set("Berry",BERRIES[index]);});
        CheckBox special=new CheckBox(ui);special.setText("Shiny: Ultra Ball + Golden Razz");special.setChecked(preferences.premium());options.addView(special);
        special.setOnCheckedChangeListener((v,on)->{set("Premium",on);});
        CheckBox highIv=new CheckBox(ui);highIv.setText("IV ≥90%: Ultra Ball + Golden Razz");highIv.setChecked(preferences.premiumIv());options.addView(highIv);
        highIv.setOnCheckedChangeListener((v,on)->{set("PremiumIv",on);});
        input(activity,options,"High CP threshold (0–10000)",String.valueOf(preferences.highCp()),value->{int n=bounded(value,10000);set("HighCp",n);},true);
        input(activity,options,"High level threshold (0–50)",String.valueOf(preferences.highLevel()),value->{int n=bounded(value,50);set("HighLevel",n);},true);
        TextView rating=row(activity,options,"Throw rating",new String[]{"Default","Nice","Great","Excellent"},preferences.grade(),index->{set("Grade",index);});
        Runnable[] afterVariety={null};
        row(activity,options,"Throw variety",Control.THROW_VARIETY_LABELS,preferences.variety(),index->{set("Variety",index);if(afterVariety[0]!=null)afterVariety[0].run();});
        TextView varietyHelp=new TextView(ui);varietyHelp.setText("Throw variety picks a rating at random for each throw, with even odds. All includes a plain throw. It replaces the throw rating while on.");options.addView(varietyHelp);
        CheckBox curved=new CheckBox(ui);curved.setText("Curveball");curved.setChecked(preferences.curve());options.addView(curved);
        curved.setOnCheckedChangeListener((v,on)->{set("Curve",on);});
        row(activity,options,"Catch speed",SPEED_NAMES,preferences.speed(),index->{set("Speed",index);});
        TextView speedHelp=new TextView(ui);speedHelp.setText("How long VGP+ waits before each throw and before looking for the next Pokémon. Faster catching is less like normal play.");options.addView(speedHelp);
        CheckBox gymSpin=new CheckBox(ui);gymSpin.setText("Auto-spin Gym discs");gymSpin.setChecked(preferences.spinGyms());options.addView(gymSpin);
        TextView gymSpinHelp=new TextView(ui);gymSpinHelp.setText("While VGP is running on the map, spin nearby Gym discs of any team within 80 m when the item bag has room.");options.addView(gymSpinHelp);
        gymSpin.setOnCheckedChangeListener((v,on)->{if(on!=preferences.spinGyms())set("SpinGyms",on);});
        TextView candy=button(options,"Candy species (Pinap): "+count(preferences.candySpecies(),"None"));
        candy.setOnClickListener(v->SmartCatchSpeciesDialog.show(activity,()->candy.setText("Candy species (Pinap): "+count(preferences.candySpecies(),"None"))));
        CheckBox shinyOnly=new CheckBox(ui);shinyOnly.setText("Catch only shinies");shinyOnly.setChecked(preferences.shinyOnly());options.addView(shinyOnly);
        TextView shinyOnlyHelp=new TextView(ui);shinyOnlyHelp.setText("VGP+ still opens every Pokémon to check, but throws only at shinies. Each one it opens counts as an encounter.");options.addView(shinyOnlyHelp);
        shinyOnly.setOnCheckedChangeListener((v,on)->{if(on!=preferences.shinyOnly())set("ShinyOnly",on);});
        CheckBox backgroundOnly=new CheckBox(ui);backgroundOnly.setText("Catch only backgrounds");backgroundOnly.setChecked(preferences.backgroundOnly());options.addView(backgroundOnly);
        TextView backgroundOnlyHelp=new TextView(ui);backgroundOnlyHelp.setText("Throws only at Pokémon with a location or special background. With both on, catches shinies and backgrounds.");options.addView(backgroundOnlyHelp);
        backgroundOnly.setOnCheckedChangeListener((v,on)->{if(on!=preferences.backgroundOnly())set("BackgroundOnly",on);});
        TextView only=button(options,"Catch only: "+count(preferences.catchSpecies(),"All species"));
        TextView onlyHelp=new TextView(ui);onlyHelp.setText("When species are selected, VGP+ catches only those and leaves every other Pokémon on the map, shiny or not. With \"Catch only shinies\" on as well, it catches only shinies of those species.");options.addView(onlyHelp);
        only.setOnClickListener(v->SmartCatchSpeciesDialog.showCatchOnly(activity,()->only.setText("Catch only: "+count(preferences.catchSpecies(),"All species"))));
        CheckBox trigger=new CheckBox(ui);trigger.setText("Auto off triggers");trigger.setChecked(triggers.enabled());options.addView(trigger);
        LinearLayout triggerOptions=new LinearLayout(ui);triggerOptions.setOrientation(LinearLayout.VERTICAL);options.addView(triggerOptions);
        TextView triggerHelp=new TextView(ui);triggerHelp.setText("Turns VGP off once any enabled count below reaches its max value, and back on once it drops below that value. The counts are the game's own, the same as Session stats, so they include raids, research, Rocket battles and play on other devices. The counts update about once a minute, so VGP can go slightly past the max value. You choose the limits; PGRazor does not know the game's caps.");triggerOptions.addView(triggerHelp);
        CheckBox[] metricChecks=new CheckBox[VgpTriggerPreferences.METRICS];
        LinearLayout[] metricOptions=new LinearLayout[VgpTriggerPreferences.METRICS];
        TextView[] limits=new TextView[VgpTriggerPreferences.METRICS];
        Runnable showLimits=()->{for(int i=0;i<VgpTriggerPreferences.METRICS;i++)limits[i].setText("Turn off at: "+triggers.off(i));};
        TextView triggerNow=new TextView(ui);
        for(int i=0;i<VgpTriggerPreferences.METRICS;i++){
            final int metric=i;
            metricChecks[i]=new CheckBox(ui);metricChecks[i].setText(VgpTriggerPreferences.METRIC_NAMES[i]);metricChecks[i].setChecked(triggers.metricEnabled(i));triggerOptions.addView(metricChecks[i]);
            metricOptions[i]=new LinearLayout(ui);metricOptions[i].setOrientation(LinearLayout.VERTICAL);triggerOptions.addView(metricOptions[i]);
            row(activity,metricOptions[i],"Over",VgpTriggerPreferences.WINDOW_NAMES,triggers.window(i),index->{setTrigger(metric,"Window",index);triggerNow.setText(triggerNow());});
            limits[i]=number(activity,metricOptions[i],VgpTriggerPreferences.METRIC_NAMES[i]+" max (1–"+VgpTriggerPreferences.MAX+")",()->triggers.off(metric),value->setTrigger(metric,"Off",value),showLimits);
        }
        showLimits.run();
        triggerOptions.addView(triggerNow);
        Runnable refresh=()->{mode.setChecked(preferences.enabled());trigger.setChecked(triggers.enabled());triggerNow.setText(triggerNow());showLimits.run();gymSpin.setChecked(preferences.spinGyms());auto.setChecked(preferences.autoBall());for(int i=0;i<VgpTriggerPreferences.METRICS;i++)metricChecks[i].setChecked(triggers.metricEnabled(i));SettingsUi.enabled(mode,Control.vgpOverlay());SettingsUi.enabled(options,Control.vgpOverlay()&&preferences.enabled());if(Control.vgpOverlay()&&preferences.enabled()){SettingsUi.enabled(autoTarget,preferences.autoBall());SettingsUi.enabled(standard,!preferences.autoBall());SettingsUi.enabled(rating,preferences.variety()==0);SettingsUi.enabled(triggerOptions,triggers.enabled());if(triggers.enabled())for(int i=0;i<VgpTriggerPreferences.METRICS;i++)SettingsUi.enabled(metricOptions[i],triggers.metricEnabled(i));}};
        afterVariety[0]=refresh;
        auto.setOnCheckedChangeListener((v,on)->{if(on!=preferences.autoBall())set("AutoBall",on);refresh.run();});
        mode.setOnCheckedChangeListener((v,on)->{if(on!=preferences.enabled())set("Enabled",on);refresh.run();});
        trigger.setOnCheckedChangeListener((v,on)->{if(on!=triggers.enabled())setTrigger("Enabled",on);refresh.run();});
        for(int i=0;i<VgpTriggerPreferences.METRICS;i++){final int metric=i;metricChecks[i].setOnCheckedChangeListener((v,on)->{if(on!=triggers.metricEnabled(metric))setTrigger(metric,"Enabled",on);refresh.run();});}
        refresh.run();return refresh;
    }
    public static void show(Activity activity){
        if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
        Context ui=MapTheme.wrap(activity);LinearLayout body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);
        int pad=MapTheme.dp(ui,16);body.setPadding(pad,pad,pad,pad);Runnable refresh=populate(activity,body);
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("VGP+").setView(scroll).setPositiveButton("Done",null).create();
        DialogLifecycle.bind(activity,dialog,null);dialog.setOnShowListener(d->{MapTheme.style(body);MapTheme.styleButtons(dialog);refresh.run();});dialog.show();
    }
    private interface Choice {void set(int index);}
    private interface Value {void set(String value);}
    private static int bounded(String value,int max){
        try{int n=Integer.parseInt(value.trim());if(n>=0&&n<=max)return n;}catch(NumberFormatException ignored){}
        throw new IllegalArgumentException("Enter a whole number from 0 to "+max+".");
    }
    private static TextView button(LinearLayout body,String text){
        android.widget.Button b=new android.widget.Button(body.getContext());b.setText(text);b.setAllCaps(false);body.addView(b);return b;
    }
    private static TextView row(Activity a,LinearLayout body,String title,String[] names,int selected,Choice save){
        TextView button=button(body,title+": "+names[selected]);final int[] current={selected};
        button.setOnClickListener(v->{
            AlertDialog d=new AlertDialog.Builder(MapTheme.wrap(a)).setTitle(title).setSingleChoiceItems(names,current[0],(dialog,index)->{save.set(index);current[0]=index;button.setText(title+": "+names[index]);dialog.dismiss();}).setNegativeButton("Cancel",null).create();
            DialogLifecycle.bind(a,d,null);d.setOnShowListener(x->MapTheme.styleButtons(d));d.show();
        });
        return button;
    }
    /** A number button whose text {@code show} keeps up to date, since one value can change another. */
    private static TextView number(Activity a,LinearLayout body,String title,java.util.function.IntSupplier get,Value save,Runnable show){
        TextView button=button(body,"");
        button.setOnClickListener(v->{
            Context ui=MapTheme.wrap(a);EditText edit=new EditText(ui);edit.setSingleLine(true);edit.setText(String.valueOf(get.getAsInt()));
            edit.setInputType(InputType.TYPE_CLASS_NUMBER);
            AlertDialog d=new AlertDialog.Builder(ui).setTitle(title).setView(edit).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
            DialogLifecycle.bind(a,d,null);d.setOnShowListener(x->{MapTheme.style(edit);MapTheme.styleButtons(d);d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{
                try{save.set(edit.getText().toString());show.run();d.dismiss();}
                catch(IllegalArgumentException e){edit.setError(e.getMessage());}
            });});d.show();
        });
        return button;
    }
    private static void input(Activity a,LinearLayout body,String title,String initial,Value save,boolean numeric){
        TextView button=button(body,title+": "+(initial.isEmpty()?"None":initial));final String[] current={initial};
        button.setOnClickListener(v->{
            Context ui=MapTheme.wrap(a);EditText edit=new EditText(ui);edit.setSingleLine(true);edit.setText(current[0]);
            edit.setInputType(numeric?InputType.TYPE_CLASS_NUMBER:InputType.TYPE_CLASS_TEXT);
            AlertDialog d=new AlertDialog.Builder(ui).setTitle(title).setView(edit).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
            DialogLifecycle.bind(a,d,null);d.setOnShowListener(x->{MapTheme.style(edit);MapTheme.styleButtons(d);d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{
                try{String value=edit.getText().toString();save.set(value);current[0]=numeric?value.trim():normalizeSpecies(value);button.setText(title+": "+(current[0].isEmpty()?"None":current[0]));d.dismiss();}
                catch(IllegalArgumentException e){edit.setError(e.getMessage());}
            });});d.show();
        });
    }
}

/** Feature-specific entry points; all species lists share PokemonSpeciesDialog. */
final class SmartCatchSpeciesDialog {
    private SmartCatchSpeciesDialog() {}
    static void show(Activity activity, Runnable onSaved) {
        PokemonSpeciesDialog.show(activity, "Candy species (Pinap)", "species", 200,
            SmartCatchSettings::candySpecies, SmartCatchSettings::setCandySpecies, onSaved,
            "None (no candy species selected)", null);
    }
    static void showCatchOnly(Activity activity, Runnable onSaved) {
        PokemonSpeciesDialog.show(activity, "Catch only these species", "species", 200,
            SmartCatchSettings::catchSpecies, SmartCatchSettings::setCatchSpecies, onSaved,
            "All species (no selection)", null);
    }
    static void show(Activity activity, String title, String noun, int max,
                     java.util.function.Supplier<String> load, java.util.function.Consumer<String> save, Runnable onSaved) {
        PokemonSpeciesDialog.show(activity, title, noun, max, load, save, onSaved, "All species (no selection)", null);
    }
}
