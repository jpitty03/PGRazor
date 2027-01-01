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
    private static final DailyLimitPreferences dailyLimits=new DailyLimitPreferences();
    /** Auto on/off state: re-checked at most every CHECK_MS, and only while VGP is on with VGP+ and the trigger. */
    private static final Object TRIGGER_LOCK=new Object();
    private static final long CHECK_MS=2000, FRESH_MS=120_000;
    private static final VgpTriggerPreferences.HoldTracker holdTracker=new VgpTriggerPreferences.HoldTracker();
    private static long checkedAt,checkedStatsVersion=-1;
    private static String checkedKey="";
    // Listed slowest first; SPEED_VALUES holds the saved value of each name (3 and 4 were added after 0-2, 5 after that).
    private static final String[] SPEED_NAMES={"Slowest (about 5 s)","Slow (about 3 s)","Normal (about 1.5 s)","Fast (about 1 s)","Fastest (about 0.5 s)","Ludicrous"};
    private static final int[] SPEED_VALUES={4,3,0,1,2,5};
    private static int speedIndex(int speed){for(int i=0;i<SPEED_VALUES.length;i++)if(SPEED_VALUES[i]==speed)return i;return 2;}
    private static final BerryPriorityPicker.Source BERRIES=new BerryPriorityPicker.Source("Standard berry","Off",
        preferences::berries,id->set("Berry",BerryPriority.select(preferences.berries(),id,BerryPriority::validVgpId)));
    public static void init(Context context) {}
    public static void read(Properties p){preferences.read(p);triggers.read(p);dailyLimits.read(p);}
    public static void write(Properties p){preferences.write(p);triggers.write(p);dailyLimits.write(p);}
    public static String config(){return preferences.config();}
    /** Gym-disc spinning follows VGP's actual run/cooldown gate, not catch availability. */
    public static boolean gymSpinActive(){return preferences.enabled()&&preferences.spinGyms()&&Control.vgpEnabled()&&(vgpHeldLanes()&VgpTriggerPreferences.LANE_SPIN)==0&&(dailyHeldLanes()&DailyLimitPreferences.LANE_SPIN)==0;}
    public static String normalizeSpecies(String value){return SmartCatchPreferences.normalizeSpecies(value);}
    static int speed(){return preferences.speed();}
    static boolean shinyOnly(){return preferences.shinyOnly();}
    static void setShinyOnly(boolean on){if(on!=preferences.shinyOnly())set("ShinyOnly",on);}
    static boolean backgroundOnly(){return preferences.backgroundOnly();}
    static boolean premiumIv(){return preferences.premiumIv();}
    static boolean premiumRare(){return preferences.premiumRare();}
    static int maxBall(){return preferences.maxBall();}
    static String candySpecies(){return preferences.candySpecies();}
    static void setCandySpecies(String value){set("CandySpecies",value);}
    static String catchSpecies(){return preferences.catchSpecies();}
    static void setCatchSpecies(String value){set("CatchSpecies",value);}
    /**
     * Whether any auto off trigger holds VGP off now. Until a recent Session stats reading exists (the
     * game reports its counters about every 10 s) VGP is held off too, so it never runs on a stale count.
     */
    static boolean vgpHeld(){
        if(!preferences.enabled()||!triggers.active()){
            synchronized(TRIGGER_LOCK){holdTracker.reset();checkedKey="";checkedAt=0;checkedStatsVersion=-1;}
            return false;
        }
        long now=android.os.SystemClock.elapsedRealtime();String key=triggers.key();long statsVersion=SessionStats.version();
        synchronized(TRIGGER_LOCK){
            if(key.equals(checkedKey)&&statsVersion==checkedStatsVersion&&checkedAt>0&&now-checkedAt>=0&&now-checkedAt<CHECK_MS)return holdTracker.isHeld();
        }
        long wall=System.currentTimeMillis();
        long[][] counts=new long[VgpTriggerPreferences.METRICS][VgpTriggerPreferences.WINDOWS];
        boolean[] fresh=new boolean[VgpTriggerPreferences.WINDOWS];
        for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++){
            boolean anyInWindow=false;
            for(int m=0;m<VgpTriggerPreferences.METRICS;m++)if(triggers.metricEnabled(m,w)){anyInWindow=true;break;}
            if(!anyInWindow)continue;
            SessionStatsHistory.Change change=SessionStats.change(triggers.windowMs(w));
            fresh[w]=change!=null&&wall-change.updatedAt>=-FRESH_MS&&wall-change.updatedAt<=FRESH_MS;
            if(!fresh[w])continue;
            for(int m=0;m<VgpTriggerPreferences.METRICS;m++){
                if(triggers.metricEnabled(m,w))counts[m][w]=Math.round(change.get(triggers.counter(m)));
            }
        }
        String logged=null;boolean result;
        synchronized(TRIGGER_LOCK){
            int previous=holdTracker.lanes();
            result=holdTracker.evaluate(triggers,true,counts,fresh);
            if(holdTracker.lanes()!=previous){
                int hitM=holdTracker.triggeredMetric(),hitW=holdTracker.triggeredWindow();
                if(hitM>=0)logged="OFF: "+triggers.describe(hitM,hitW,holdTracker.triggeredCount())+" (off at "+triggers.off(hitM,hitW)+", on below "+triggers.on(hitM,hitW)+")";
                else if(!result&&!holdTracker.isStale())logged="ON: all enabled counts below threshold";
            }
            checkedKey=key;checkedAt=now;checkedStatsVersion=statsVersion;
        }
        if(logged!=null)Control.event("vgp-trigger",logged);
        return result;
    }
    /** The VGP+ lanes (vgpOptions bits 1 and 2) an auto off trigger holds now; 0 when none. */
    static int vgpHeldLanes(){if(!vgpHeld())return 0;synchronized(TRIGGER_LOCK){return holdTracker.lanes();}}
    /** The VGP status while the trigger holds it off, otherwise empty. */
    static String vgpHeldStatus(){synchronized(TRIGGER_LOCK){return holdTracker.status();}}
    /** As above, for the lanes the user has on (vgpOptions bits): "Spinning only: …" while the other lane runs. */
    static String vgpHeldStatus(int wanted){
        String status;int lanes;
        synchronized(TRIGGER_LOCK){status=holdTracker.status();lanes=holdTracker.lanes();}
        int running=wanted&3&~lanes;
        if(status.isEmpty()||running==0)return status;
        String reason=status.startsWith("Paused: ")?status.substring(8):status;
        return (running==VgpTriggerPreferences.LANE_SPIN?"Spinning only: ":"Catching only: ")+reason;
    }
    /** Resets today's daily-limit counters at local midnight; unknown location keeps the last day's counts. */
    private static void rolloverDaily(){
        String day=DailyProgress.localDay(Control.currentLatitude(),Control.currentLongitude(),System.currentTimeMillis());
        if(!day.isEmpty()&&dailyLimits.rollover(day))persist();
    }
    /** The VGP+ lanes (vgpOptions bits 1 and 2) a daily catch or spin limit holds now; 0 when none. */
    static int dailyHeldLanes(){rolloverDaily();return dailyLimits.heldLanes();}
    /** The VGP status while a daily limit holds a lane, otherwise empty. */
    static String dailyHeldStatus(int wanted){rolloverDaily();return dailyLimits.heldStatus(wanted);}
    /** Counts one successful Autopilot catch or spin against its daily limit. Manual actions never arrive here. */
    static void recordVgpResult(String action,boolean success){
        if(!success)return;
        rolloverDaily();
        if("catch".equals(action)){
            if(dailyLimits.recordCatch())Control.event("daily-limit","Daily catch limit reached ("+dailyLimits.catches()+" of "+dailyLimits.catchLimit()+" catches today) — Autopilot catching paused until tomorrow");
            persist();
        }else if("spin".equals(action)){
            if(dailyLimits.recordSpin())Control.event("daily-limit","Daily spin limit reached ("+dailyLimits.spins()+" of "+dailyLimits.spinLimit()+" spins today) — Autopilot spinning paused until tomorrow");
            persist();
        }
    }
    private static void setDailyLimit(String suffix,Object value){
        if(!dailyLimits.set(suffix,String.valueOf(value)))return;
        persist();
    }
    private static void setDailyLimitNumber(String suffix,String raw){
        int n;
        try{n=Integer.parseInt(raw.trim());}catch(NumberFormatException e){throw new IllegalArgumentException("Enter a whole number from 1 to "+DailyLimitPreferences.MAX+".");}
        if(n<1||n>DailyLimitPreferences.MAX)throw new IllegalArgumentException("Enter a whole number from 1 to "+DailyLimitPreferences.MAX+".");
        setDailyLimit(suffix,n);
    }
    private static String formatCovered(long coveredMs){
        if(coveredMs>=SessionStatsHistory.DAY_MS)return (coveredMs/SessionStatsHistory.DAY_MS)+" d";
        if(coveredMs>=SessionStatsHistory.HOUR_MS)return (coveredMs/SessionStatsHistory.HOUR_MS)+" h";
        return Math.max(1,coveredMs/60_000L)+" min";
    }
    private static String triggerNow(){
        if(!triggers.anyMetricEnabled())return "Now: no limits enabled.";
        StringBuilder sb=new StringBuilder("Now:");
        for(int m=0;m<VgpTriggerPreferences.METRICS;m++){
            for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++){
                if(!triggers.metricEnabled(m,w))continue;
                SessionStatsHistory.Change change=SessionStats.change(triggers.windowMs(w));
                if(change==null){sb.append(" ").append(VgpTriggerPreferences.METRIC_NAMES[m]).append(" (").append(VgpTriggerPreferences.WINDOW_NAMES[w]).append("): no reading yet.");continue;}
                sb.append(" ").append(triggers.describe(m,w,Math.round(change.get(triggers.counter(m))))).append(".");
                if(change.coveredMs+120_000<triggers.windowMs(w)){
                    sb.append(" PGRazor has readings for only ").append(formatCovered(change.coveredMs)).append(" of that, so the real figure may be higher.");
                }
            }
        }
        return sb.toString();
    }
    private static void setTrigger(String key,Object value){triggers.set(key,String.valueOf(value));synchronized(TRIGGER_LOCK){checkedAt=0;}persist();}
    private static void setTrigger(int metric,int window,String field,Object value){triggers.set(metric,window,field,String.valueOf(value));synchronized(TRIGGER_LOCK){checkedAt=0;}persist();}
    private static String count(String ids,String none){return ids.isEmpty()?none:ids.split(",").length+" selected";}
    private static void set(String key,Object value){preferences.set(key,String.valueOf(value));persist();}
    private static void persist(){Control.saveSettings();}
    public static Runnable populate(Activity activity,LinearLayout body){
        return populate(activity,body,new PokemonSpeciesDialog.Session());
    }
    static Runnable populate(Activity activity,LinearLayout body,PokemonSpeciesDialog.Session editors){
        Context ui=body.getContext();
        LinearLayout options=new LinearLayout(ui);options.setOrientation(LinearLayout.VERTICAL);body.addView(options);
        TextView description=new TextView(ui);description.setText("Tap the Autopilot button on the map to start or stop.");options.addView(description);
        TextView standard=row(activity,options,"Standard ball",new String[]{"Poké Ball","Great Ball","Ultra Ball"},preferences.ball()-1,index->{set("Ball",index+1);});
        // Issue: running out of the standard ball moved on to Ultra Balls. This caps it; Ultra rules below still apply.
        row(activity,options,"Highest ball",new String[]{"Poké Ball","Great Ball","Ultra Ball"},preferences.maxBall()-1,index->{set("MaxBall",index+1);});
        TextView maxHelp=new TextView(ui);maxHelp.setText("Never uses a better ball, except for the Ultra Ball rules below.");options.addView(maxHelp);
        CheckBox auto=new CheckBox(ui);auto.setText("Autoball");auto.setChecked(preferences.autoBall());options.addView(auto);
        TextView autoTarget=button(options,"Autoball threshold: "+preferences.autoBallTarget()+"%");
        TextView autoHelp=new TextView(ui);autoHelp.setText("Picks the cheapest ball that meets your catch chance threshold. Ultra Ball + Golden Razz rules still apply.");options.addView(autoHelp);
        autoTarget.setOnClickListener(v->{
            int[] targets=Control.AUTO_BALL_TARGETS;int next=targets[0];
            for(int i=0;i<targets.length;i++)if(targets[i]==preferences.autoBallTarget()){next=targets[(i+1)%targets.length];break;}
            set("AutoBallTarget",next);autoTarget.setText("Autoball threshold: "+next+"%");});
        TextView berries=button(options,"Standard berry: "+BERRIES.summary());
        BerryPriorityPicker berryPicker=new BerryPriorityPicker(activity,()->berries.setText("Standard berry: "+BERRIES.summary()),BERRIES);
        berries.setOnClickListener(v->berryPicker.show());
        TextView berriesHelp=new TextView(ui);berriesHelp.setText("Choose up to 3 berries in order. Autopilot uses the first one you have in stock.");options.addView(berriesHelp);
        CheckBox special=new CheckBox(ui);special.setText("Shiny: Ultra Ball + Golden Razz");special.setChecked(preferences.premium());options.addView(special);
        special.setOnCheckedChangeListener((v,on)->{set("Premium",on);});
        CheckBox highIv=new CheckBox(ui);highIv.setText("IV ≥90%: Ultra Ball + Golden Razz");highIv.setChecked(preferences.premiumIv());options.addView(highIv);
        highIv.setOnCheckedChangeListener((v,on)->{set("PremiumIv",on);});
        CheckBox rare=new CheckBox(ui);rare.setText("Legendary & mythical: Ultra Ball + Golden Razz");rare.setChecked(preferences.premiumRare());options.addView(rare);
        rare.setOnCheckedChangeListener((v,on)->{set("PremiumRare",on);});
        options.addView(SettingsUi.sectionLabel(ui,"Ultra Ball rules"));
        Runnable[] afterChange={null};
        TextView cpRule=number(activity,options,"Ultra Ball by CP (0–10000)",preferences::highCp,
            value->set("HighCp",bounded(value,10000)),()->afterChange[0].run());
        TextView levelRule=number(activity,options,"Ultra Ball by level (0–50)",preferences::highLevel,
            value->set("HighLevel",bounded(value,50)),()->afterChange[0].run());
        // Give search a stable name even when the button shows a threshold or Off.
        cpRule.setTag(SettingsUi.TAG_SEARCH_ROW,"Ultra Ball by CP");
        levelRule.setTag(SettingsUi.TAG_SEARCH_ROW,"Ultra Ball by level");
        TextView ruleHelp=SettingsUi.caption(ui,"");options.addView(ruleHelp);
        TextView rating=row(activity,options,"Throw rating",new String[]{"Default","Nice","Great","Excellent"},preferences.grade(),index->{set("Grade",index);});
        row(activity,options,"Throw variety",Control.THROW_VARIETY_LABELS,preferences.variety(),index->{set("Variety",index);afterChange[0].run();});
        TextView varietyHelp=new TextView(ui);varietyHelp.setText("Throw variety picks a rating at random for each throw, with even odds. All includes a plain throw. It replaces the throw rating while on.");options.addView(varietyHelp);
        CheckBox curved=new CheckBox(ui);curved.setText("Curveball");curved.setChecked(preferences.curve());options.addView(curved);
        curved.setOnCheckedChangeListener((v,on)->{set("Curve",on);});
        row(activity,options,"Catch speed",SPEED_NAMES,speedIndex(preferences.speed()),index->{set("Speed",SPEED_VALUES[index]);});
        CheckBox gymSpin=new CheckBox(ui);gymSpin.setText("Auto-spin Gyms");gymSpin.setChecked(preferences.spinGyms());options.addView(gymSpin);
        gymSpin.setOnCheckedChangeListener((v,on)->{if(on!=preferences.spinGyms())set("SpinGyms",on);});
        TextView candy=button(options,"Candy species (Pinap): "+count(preferences.candySpecies(),"None"));
        editors.bind(SpeciesPickerDraft.Setting.CANDY, candy, activity, "Candy species (Pinap)", 200,
            SmartCatchSettings::candySpecies, SmartCatchSettings::setCandySpecies,
            ()->candy.setText("Candy species (Pinap): "+count(preferences.candySpecies(),"None")), "None (no candy species selected)");
        CheckBox shinyOnly=new CheckBox(ui);shinyOnly.setText("Catch only shinies");shinyOnly.setChecked(preferences.shinyOnly());options.addView(shinyOnly);
        shinyOnly.setOnCheckedChangeListener((v,on)->{if(on!=preferences.shinyOnly())set("ShinyOnly",on);});
        CheckBox backgroundOnly=new CheckBox(ui);backgroundOnly.setText("Catch only backgrounds");backgroundOnly.setChecked(preferences.backgroundOnly());options.addView(backgroundOnly);
        backgroundOnly.setOnCheckedChangeListener((v,on)->{if(on!=preferences.backgroundOnly())set("BackgroundOnly",on);});
        TextView only=button(options,"Catch only: "+count(preferences.catchSpecies(),"All species"));
        editors.bind(SpeciesPickerDraft.Setting.CATCH_ONLY, only, activity, "Catch only these species", 200,
            SmartCatchSettings::catchSpecies, SmartCatchSettings::setCatchSpecies,
            ()->only.setText("Catch only: "+count(preferences.catchSpecies(),"All species")), "All species (no selection)");
        CheckBox trigger=new CheckBox(ui);trigger.setText("Auto on/off triggers");trigger.setChecked(triggers.enabled());options.addView(trigger);
        LinearLayout triggerOptions=new LinearLayout(ui);triggerOptions.setOrientation(LinearLayout.VERTICAL);options.addView(triggerOptions);
        TextView triggerHelp=new TextView(ui);triggerHelp.setText("Catch and encounter limits pause catching; PokéStop limits pause spinning. Each resumes once its counts fall below the on values (0 keeps it paused). The counts are the game's own, the same as Session stats, so they include raids, research, Rocket battles and play on other devices. The counts update about once a minute, so Autopilot can go slightly past the off value. You choose the limits; PGRazor does not know the game's caps.");triggerOptions.addView(triggerHelp);
        CheckBox[][] metricChecks=new CheckBox[VgpTriggerPreferences.METRICS][VgpTriggerPreferences.WINDOWS];
        TextView[][] offLimits=new TextView[VgpTriggerPreferences.METRICS][VgpTriggerPreferences.WINDOWS];
        TextView[][] onLimits=new TextView[VgpTriggerPreferences.METRICS][VgpTriggerPreferences.WINDOWS];
        Runnable showLimits=()->{
            for(int i=0;i<VgpTriggerPreferences.METRICS;i++)for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++){
                String label=VgpTriggerPreferences.METRIC_NAMES[i]+" ("+VgpTriggerPreferences.WINDOW_NAMES[w]+")";
                String offText=label+" off at: "+triggers.off(i,w);
                if(!offText.equals(offLimits[i][w].getText().toString()))offLimits[i][w].setText(offText);
                int onVal=triggers.on(i,w);
                String onText=label+" on below: "+(onVal==0?"0 (stays off)":String.valueOf(onVal));
                if(!onText.equals(onLimits[i][w].getText().toString()))onLimits[i][w].setText(onText);
            }
        };
        TextView triggerNow=new TextView(ui);
        for(int i=0;i<VgpTriggerPreferences.METRICS;i++){
            final int metric=i;
            for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++){
                final int window=w;
                String label=VgpTriggerPreferences.METRIC_NAMES[i]+" ("+VgpTriggerPreferences.WINDOW_NAMES[w]+")";
                metricChecks[i][w]=new CheckBox(ui);metricChecks[i][w].setText(label);metricChecks[i][w].setChecked(triggers.metricEnabled(i,w));triggerOptions.addView(metricChecks[i][w]);
                offLimits[i][w]=number(activity,triggerOptions,label+" — Turn off at (1–"+VgpTriggerPreferences.MAX+")",()->triggers.off(metric,window),value->setTrigger(metric,window,"Off",value),showLimits);
                onLimits[i][w]=number(activity,triggerOptions,label+" — Turn back on below (0 to off value)",()->triggers.on(metric,window),value->setTrigger(metric,window,"On",value),showLimits);
            }
        }
        showLimits.run();
        triggerOptions.addView(triggerNow);
        options.addView(SettingsUi.sectionLabel(ui,"Daily limits"));
        TextView dailyHelp=new TextView(ui);dailyHelp.setText("Counts only successful Autopilot catches and spins and resets at local midnight. Manual catching and spinning are not counted and stay allowed. Power Spots are not limited.");options.addView(dailyHelp);
        CheckBox dailyCatch=new CheckBox(ui);dailyCatch.setText("Daily Catch Limit");dailyCatch.setChecked(dailyLimits.catchEnabled());options.addView(dailyCatch);
        final Runnable[] showDailyRef=new Runnable[1];
        TextView dailyCatchLimit=number(activity,options,"Daily catch limit (1–"+DailyLimitPreferences.MAX+")",dailyLimits::catchLimit,value->setDailyLimitNumber("Catch",value),()->showDailyRef[0].run());
        CheckBox dailySpin=new CheckBox(ui);dailySpin.setText("Daily Spin Limit");dailySpin.setChecked(dailyLimits.spinEnabled());options.addView(dailySpin);
        TextView dailySpinLimit=number(activity,options,"Daily spin limit (1–"+DailyLimitPreferences.MAX+")",dailyLimits::spinLimit,value->setDailyLimitNumber("Spin",value),()->showDailyRef[0].run());
        TextView dailyNow=new TextView(ui);options.addView(dailyNow);
        Runnable showDaily=()->{
            dailyCatch.setChecked(dailyLimits.catchEnabled());
            dailySpin.setChecked(dailyLimits.spinEnabled());
            dailyCatchLimit.setText("Daily catch limit: "+dailyLimits.catchLimit());
            dailySpinLimit.setText("Daily spin limit: "+dailyLimits.spinLimit());
            dailyCatchLimit.setVisibility(dailyLimits.catchEnabled()?android.view.View.VISIBLE:android.view.View.GONE);
            dailySpinLimit.setVisibility(dailyLimits.spinEnabled()?android.view.View.VISIBLE:android.view.View.GONE);
            String next=dailyLimits.describeToday();
            if(!next.contentEquals(dailyNow.getText()))dailyNow.setText(next);
        };
        showDailyRef[0]=showDaily;
        showDaily.run();
        final long[] lastNowAt={0},lastNowVersion={-1};
        final String[] lastNowKey={""},lastNowText={""};
        Runnable refresh=()->{
            rolloverDaily();
            showDaily.run();
            trigger.setChecked(triggers.enabled());
            long nowMs=android.os.SystemClock.elapsedRealtime();long ver=SessionStats.version();String tKey=triggers.key();
            if(!tKey.equals(lastNowKey[0])||ver!=lastNowVersion[0]||nowMs-lastNowAt[0]>=1000||nowMs<lastNowAt[0]){
                lastNowKey[0]=tKey;lastNowVersion[0]=ver;lastNowAt[0]=nowMs;
                String nextNow=triggerNow();
                if(!nextNow.equals(lastNowText[0])){lastNowText[0]=nextNow;triggerNow.setText(nextNow);}
            }
            boolean useAutoBall=preferences.autoBall();
            showLimits.run();gymSpin.setChecked(preferences.spinGyms());auto.setChecked(useAutoBall);
            showRule(cpRule,"CP",preferences.highCp());
            showRule(levelRule,"level",preferences.highLevel());
            String hint=useAutoBall?"Turn off Autoball to use CP or level.":"Either threshold applies. Set a value to 0 to turn it off.";
            if(!hint.contentEquals(ruleHelp.getText()))ruleHelp.setText(hint);
            for(int i=0;i<VgpTriggerPreferences.METRICS;i++)for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++)metricChecks[i][w].setChecked(triggers.metricEnabled(i,w));
            // Collapsed while off; when on, a limit's off/on rows show only once that limit is ticked.
            triggerOptions.setVisibility(triggers.enabled()?android.view.View.VISIBLE:android.view.View.GONE);
            for(int i=0;i<VgpTriggerPreferences.METRICS;i++)for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++){
                int shown=triggers.metricEnabled(i,w)?android.view.View.VISIBLE:android.view.View.GONE;
                offLimits[i][w].setVisibility(shown);onLimits[i][w].setVisibility(shown);
            }
            SettingsUi.enabled(options,Control.vgpOverlay());
            if(Control.vgpOverlay()){
                SettingsUi.enabled(autoTarget,useAutoBall);SettingsUi.enabled(standard,!useAutoBall);
                SettingsUi.enabled(cpRule,!useAutoBall);SettingsUi.enabled(levelRule,!useAutoBall);
                SettingsUi.enabled(rating,preferences.variety()==0);
                SettingsUi.enabled(triggerOptions,triggers.enabled());
                if(triggers.enabled())for(int i=0;i<VgpTriggerPreferences.METRICS;i++)for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++){
                    boolean on=triggers.metricEnabled(i,w);
                    SettingsUi.enabled(offLimits[i][w],on);
                    SettingsUi.enabled(onLimits[i][w],on);
                }
            }
        };
        afterChange[0]=refresh;
        auto.setOnCheckedChangeListener((v,on)->{if(on!=preferences.autoBall())set("AutoBall",on);refresh.run();});
        trigger.setOnCheckedChangeListener((v,on)->{if(on!=triggers.enabled())setTrigger("Enabled",on);refresh.run();});
        dailyCatch.setOnCheckedChangeListener((v,on)->{if(on!=dailyLimits.catchEnabled()){setDailyLimit("CatchEnabled",on);refresh.run();}});
        dailySpin.setOnCheckedChangeListener((v,on)->{if(on!=dailyLimits.spinEnabled()){setDailyLimit("SpinEnabled",on);refresh.run();}});
        for(int i=0;i<VgpTriggerPreferences.METRICS;i++)for(int w=0;w<VgpTriggerPreferences.WINDOWS;w++){final int metric=i,window=w;metricChecks[i][w].setOnCheckedChangeListener((v,on)->{if(on!=triggers.metricEnabled(metric,window))setTrigger(metric,window,"Enabled",on);refresh.run();});}
        refresh.run();return refresh;
    }
    public static void show(Activity activity){
        if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
        Context ui=Theme.wrap(activity);LinearLayout body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);
        int pad=Theme.dp(ui,16);body.setPadding(pad,pad,pad,pad);Runnable refresh=populate(activity,body);
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        AlertDialog dialog=Theme.builder(ui).setTitle("Autopilot").setView(scroll).setPositiveButton("Done",null).create();
        DialogLifecycle.bind(activity,dialog,null);dialog.setOnShowListener(d->{Theme.style(body);Theme.chrome(dialog);refresh.run();});dialog.show();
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
            AlertDialog d=Theme.builder(Theme.wrap(a)).setTitle(title).setSingleChoiceItems(names,current[0],(dialog,index)->{save.set(index);current[0]=index;NewFeatures.setLabel(button,title+": "+names[index]);dialog.dismiss();}).setNegativeButton("Cancel",null).create();
            DialogLifecycle.bind(a,d,null);d.setOnShowListener(x->Theme.chrome(d));d.show();
        });
        return button;
    }
    /** A number button whose text {@code show} keeps up to date, since one value can change another. */
    private static TextView number(Activity a,LinearLayout body,String title,java.util.function.IntSupplier get,Value save,Runnable show){
        TextView button=button(body,"");
        button.setOnClickListener(v->{
            Context ui=Theme.wrap(a);EditText edit=new EditText(ui);edit.setSingleLine(true);edit.setText(String.valueOf(get.getAsInt()));
            edit.setInputType(InputType.TYPE_CLASS_NUMBER);
            AlertDialog d=Theme.builder(ui).setTitle(title).setView(edit).setPositiveButton("Save",null).setNegativeButton("Cancel",null).create();
            DialogLifecycle.bind(a,d,null);d.setOnShowListener(x->{Theme.style(edit);Theme.chrome(d);d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w->{
                try{save.set(edit.getText().toString());show.run();d.dismiss();}
                catch(IllegalArgumentException e){edit.setError(e.getMessage());}
            });});d.show();
        });
        return button;
    }
    private static void showRule(TextView button,String stat,int value){
        String label=value==0?"Ultra Ball by "+stat+": Off":"Use Ultra Ball at "+stat+" ≥ "+value;
        if(!label.contentEquals(button.getText()))button.setText(label);
    }
}
