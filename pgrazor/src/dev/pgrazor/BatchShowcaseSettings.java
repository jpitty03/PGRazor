package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Locale;
import java.util.Properties;
import java.util.TimeZone;
import org.json.JSONObject;

/**
 * Auto Showcase Enter: enters the best eligible Pokemon into PokeStop Showcases, at most five at a time and
 * at most a capped number of attempts per day. The native engine scans the stops, previews the batch and
 * performs each entry; this class owns the session token, the persisted limits, the stop-to-stop movement and
 * the optional timezone tour (Auckland, Sydney, then the zones behind them).
 */
public final class BatchShowcaseSettings {
    private BatchShowcaseSettings() {}

    private static final Object LOCK=new Object();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final long WATCHDOG_MS=60000;
    private static long nextToken=System.currentTimeMillis()>0?System.currentTimeMillis():1;
    private static long token;
    private static int mode;
    private static String phase="idle";
    private static String message="Choose options, then preview the batch.";
    private static long total,completed,skipped,elapsedMs;

    // Persisted limits and today's counters.
    private static int maxShowcases=BatchShowcasePolicy.MAX_SHOWCASES,maxDaily=BatchShowcasePolicy.DEFAULT_DAILY_ATTEMPTS;
    private static int scope=BatchShowcasePolicy.SCOPE_NEARBY,radiusM=BatchShowcasePolicy.DEFAULT_RADIUS_M;
    private static boolean hop;
    private static int day,dailyAttempts,activeShowcases;

    // Session movement and event bookkeeping.
    private static long runAttempts,runCompleted,lastEvent,travelSerial,route,hopSeq,motionGeneration;
    private static int zoneIndex=-1;
    private static boolean hopWanted,hopPosted;

    /** Polled by the transport daemon; mode 0 is idle/stop, 1 preview, 2 run. */
    public static String config() {
        synchronized(LOCK) {
            rollDay();
            int sent=mode!=0&&othersRunning()?0:mode;
            return BatchShowcasePolicy.config(token,sent,maxShowcases,maxDaily,dailyAttempts,activeShowcases,scope,radiusM,
                hopSeq,day,BatchShowcasePolicy.zoneId(zoneIndex));
        }
    }

    public static boolean enabled() {
        synchronized(LOCK) {return mode!=0||"stopping".equals(phase);}
    }
    public static boolean running() {return enabled();}
    public static int dailyAttempts() {synchronized(LOCK) {rollDay();return dailyAttempts;}}
    public static int activeShowcases() {synchronized(LOCK) {rollDay();return activeShowcases;}}
    public static int maxDailyAttempts() {synchronized(LOCK) {return maxDaily;}}
    public static int maxShowcases() {synchronized(LOCK) {return maxShowcases;}}

    private static boolean othersRunning() {
        return EzDailies.running()||AutoRaid.running()||AutoRocket.running()||AutoMax.running()||AutoGym.running()
            ||StampRally.running()||OneShotAutomation.enabled()||GiftBatchSettings.running()||Friends.running()
            ||Trade.running()||BatchEvolutionSettings.enabled()||BatchPurifySettings.enabled();
    }

    /** A new local day starts the attempt and entry counters over. Callers hold LOCK. */
    private static boolean rollDay() {
        int today=BatchShowcasePolicy.dayKey(System.currentTimeMillis(),TimeZone.getDefault());
        if(day==today)return false;
        day=today;dailyAttempts=0;activeShowcases=0;
        return true;
    }

    /** A stale or malformed event must never change the current session. */
    public static void publish(String json) {
        if(json==null)return;
        boolean save=false;
        try {
            JSONObject event=new JSONObject(json);
            if(!"batch-showcase".equals(strictString(event,"kind")))return;
            long eventToken=whole(event,"token");
            String eventPhase=strictString(event,"phase");
            if(!BatchShowcasePolicy.validPhase(eventPhase))return;
            String eventMessage=strictString(event,"message");
            long eventTotal=nonnegative(event,"total");
            long eventCompleted=nonnegative(event,"completed");
            long eventSkipped=nonnegative(event,"skipped");
            long eventElapsed=nonnegative(event,"elapsedMs");
            long eventAttempts=nonnegative(event,"attempts");
            if(eventCompleted>eventAttempts)return;
            long serial=0;double lat=0,lon=0;
            if(event.has("travel")) {
                serial=whole(event,"travel");lat=event.getDouble("latitude");lon=event.getDouble("longitude");
                if(serial<=0||!Double.isFinite(lat)||!Double.isFinite(lon)||Math.abs(lat)>90||Math.abs(lon)>180)return;
            }
            boolean wantsHop=event.has("hop")&&event.get("hop") instanceof Boolean&&event.getBoolean("hop");
            synchronized(LOCK) {
                if(token==0||eventToken!=token||(mode==0&&!"stopping".equals(phase)))return;
                boolean stopping="stopping".equals(phase);
                if(stopping&&!("running".equals(eventPhase)||BatchShowcasePolicy.terminal(eventPhase)))return;
                if(mode==1&&"running".equals(eventPhase))return;
                if(mode==2&&("scanning".equals(eventPhase)||"ready".equals(eventPhase)))return;
                lastEvent=SystemClock.elapsedRealtime();
                if(rollDay())save=true;
                // Counters only ever move forward within one run; the events carry running totals.
                if(eventAttempts>runAttempts) {
                    dailyAttempts=(int)Math.min(BatchShowcasePolicy.MAX_DAILY_ATTEMPTS,dailyAttempts+(eventAttempts-runAttempts));
                    runAttempts=eventAttempts;save=true;
                }
                if(eventCompleted>runCompleted) {
                    activeShowcases=(int)Math.min(BatchShowcasePolicy.MAX_SHOWCASES,activeShowcases+(eventCompleted-runCompleted));
                    runCompleted=eventCompleted;save=true;
                }
                if(!stopping||BatchShowcasePolicy.terminal(eventPhase)) {phase=eventPhase;message=eventMessage;}
                total=eventTotal;completed=eventCompleted;skipped=eventSkipped;elapsedMs=eventElapsed;
                if(BatchShowcasePolicy.terminal(phase)) {stopMovement();mode=0;hopWanted=hopPosted=false;}
                else if(mode==2&&serial>travelSerial&&serial>0) {
                    travelSerial=serial;final long received=token,sequence=serial;final double latitude=lat,longitude=lon;
                    MAIN.post(()->Control.batchShowcaseTravel(received,sequence,latitude,longitude));
                }
                if(mode==2&&wantsHop)hopWanted=true;
            }
        } catch(Exception ignored) {}
        if(save)Control.saveSettings();
    }

    /** Main movement loop hook: day rollover, manual-movement stop, watchdog and the timezone hop. */
    public static void tick(boolean manual) {
        double[] target=null;long expected=0;
        synchronized(LOCK) {
            boolean rolled=rollDay();
            if(mode==0&&!"stopping".equals(phase)) {if(rolled)Control.saveSettings();return;}
            if(mode==2&&(manual||Control.engine.routeGeneration()!=motionGeneration)) {
                stopMovement();mode=0;phase="stopping";message="Stopping: movement changed";
            }
            if(othersRunning()&&mode!=0) {mode=0;phase="stopping";message="Stopping: another automation started";}
            if(SystemClock.elapsedRealtime()-lastEvent>WATCHDOG_MS) {
                stopMovement();invalidate();message="Stopped: Auto Showcase stopped responding; check the game before restarting.";
                return;
            }
            if(mode==2&&hopWanted&&!hopPosted) {
                int next=BatchShowcasePolicy.nextZone(zoneIndex);
                if(next<0) {
                    hopWanted=false;
                    // The tour ends here; the native engine stops the batch when it sees mode 0.
                    mode=0;phase="stopping";message="Every timezone has been visited";
                } else {
                    BatchShowcasePolicy.Zone zone=BatchShowcasePolicy.ZONES[next];
                    target=new double[]{zone.latitude,zone.longitude,next};expected=token;
                }
            }
        }
        if(target==null)return;
        // Cooldown takes its own lock; ask it with LOCK released.
        long wait=Cooldown.remainingAt(target[0],target[1]);
        synchronized(LOCK) {
            if(token!=expected||mode!=2||!hopWanted||hopPosted)return;
            if(wait>0) {message="Waiting "+((wait+999)/1000)+"s for the cooldown before "+BatchShowcasePolicy.ZONES[(int)target[2]].label;return;}
            hopPosted=true;
            final long received=token;final int index=(int)target[2];
            MAIN.post(()->Control.batchShowcaseHop(received,index));
        }
    }

    // Control holds its state lock first, matching preference reload/export lock order.
    static void travel(long received,long serial,double lat,double lon) {
        synchronized(LOCK) {
            if(received!=token||mode!=2||serial!=travelSerial)return;
            if(!Control.automationReady()) {mode=0;phase="stopping";message="Stopping: game unavailable before travel";return;}
            try {
                Control.walkRoute(new double[][]{{lat,lon}});route=Control.engine.activeRouteToken();
                motionGeneration=Control.engine.routeGeneration();
            } catch(IllegalArgumentException unavailable) {mode=0;phase="stopping";message="Stopping: "+unavailable.getMessage();}
        }
    }
    static void hop(long received,int index) {
        synchronized(LOCK) {
            if(received!=token||mode!=2||!hopPosted||index!=BatchShowcasePolicy.nextZone(zoneIndex))return;
            hopPosted=hopWanted=false;
            if(!Control.automationReady()||!Control.desiredEnabled()) {mode=0;phase="stopping";message="Stopping: game unavailable before the timezone hop";return;}
            BatchShowcasePolicy.Zone zone=BatchShowcasePolicy.ZONES[index];
            stopMovement();
            Control.teleport(zone.latitude,zone.longitude);
            zoneIndex=index;hopSeq++;route=0;travelSerial=0;
            motionGeneration=Control.engine.routeGeneration();
            message="Moved to "+zone.label+" ("+zone.id+")";
        }
        Control.event("auto-showcase-hop",BatchShowcasePolicy.ZONES[index].id);
    }
    private static void stopMovement() {if(route!=0){Control.engine.stopRoute(route);route=0;}}

    /** Called on logout/account switch/backgrounding. Invalidates late native events; today's counters stay. */
    public static void reset() {
        synchronized(LOCK) {stopMovement();invalidate();}
    }

    public static void read(Properties p) {
        synchronized(LOCK) {
            stopMovement();invalidate();
            maxShowcases=readInt(p,"showcaseMax",BatchShowcasePolicy.MAX_SHOWCASES,1,BatchShowcasePolicy.MAX_SHOWCASES);
            maxDaily=readInt(p,"showcaseDaily",BatchShowcasePolicy.DEFAULT_DAILY_ATTEMPTS,1,BatchShowcasePolicy.MAX_DAILY_ATTEMPTS);
            scope=BatchShowcasePolicy.clampScope(readInt(p,"showcaseScope",0,0,1));
            radiusM=readInt(p,"showcaseRadius",BatchShowcasePolicy.DEFAULT_RADIUS_M,BatchShowcasePolicy.MIN_RADIUS_M,BatchShowcasePolicy.MAX_RADIUS_M);
            hop=Boolean.parseBoolean(p.getProperty("showcaseHop","false"));
            int saved=readInt(p,"showcaseDay",0,0,99991231);
            int today=BatchShowcasePolicy.dayKey(System.currentTimeMillis(),TimeZone.getDefault());
            if(saved==today&&BatchShowcasePolicy.validDayKey(saved)) {
                day=saved;
                dailyAttempts=readInt(p,"showcaseAttempts",0,0,BatchShowcasePolicy.MAX_DAILY_ATTEMPTS);
                activeShowcases=readInt(p,"showcaseActive",0,0,BatchShowcasePolicy.MAX_SHOWCASES);
            } else {day=today;dailyAttempts=activeShowcases=0;}
        }
    }
    public static void write(Properties p) {
        synchronized(LOCK) {
            rollDay();
            p.setProperty("showcaseMax",String.valueOf(maxShowcases));
            p.setProperty("showcaseDaily",String.valueOf(maxDaily));
            p.setProperty("showcaseScope",String.valueOf(scope));
            p.setProperty("showcaseRadius",String.valueOf(radiusM));
            p.setProperty("showcaseHop",String.valueOf(hop));
            p.setProperty("showcaseDay",String.valueOf(day));
            p.setProperty("showcaseAttempts",String.valueOf(dailyAttempts));
            p.setProperty("showcaseActive",String.valueOf(activeShowcases));
        }
    }
    private static int readInt(Properties p,String key,int fallback,int low,int high) {
        try {
            long value=Long.parseLong(p.getProperty(key,String.valueOf(fallback)).trim());
            return value<low||value>high?fallback:(int)value;
        } catch(NumberFormatException e) {return fallback;}
    }

    private static long whole(JSONObject event,String key) throws Exception {
        Object value=event.get(key);
        if(!(value instanceof Integer)&&!(value instanceof Long))throw new IllegalArgumentException(key);
        Number number=(Number)value;
        long result=number.longValue();
        if(number.doubleValue()!=result)throw new IllegalArgumentException(key);
        return result;
    }
    private static String strictString(JSONObject event,String key) throws Exception {
        Object value=event.get(key);
        if(!(value instanceof String))throw new IllegalArgumentException(key);
        return (String)value;
    }
    private static long nonnegative(JSONObject event,String key) throws Exception {
        long value=whole(event,key);
        if(value<0)throw new IllegalArgumentException(key);
        return value;
    }
    private static boolean busy() {
        return "scanning".equals(phase)||"running".equals(phase)||"stopping".equals(phase);
    }
    private static void invalidate() {
        token=0;mode=0;phase="idle";message="Choose options, then preview the batch.";
        total=completed=skipped=elapsedMs=0;runAttempts=runCompleted=0;travelSerial=route=0;
        zoneIndex=-1;hopWanted=hopPosted=false;lastEvent=SystemClock.elapsedRealtime();
    }
    private static long freshToken() {
        if(nextToken==Long.MAX_VALUE)nextToken=1;
        else nextToken++;
        return nextToken;
    }
    /** Whole number within [low,high]; blank keeps the fallback, anything else flags the field. */
    private static int parseBounded(EditText input,int fallback,int low,int high,String what) {
        String text=input.getText().toString().trim();
        if(text.isEmpty())return fallback;
        try {
            long value=Long.parseLong(text);
            if(value<low||value>high)throw new NumberFormatException();
            return (int)value;
        } catch(NumberFormatException e) {
            input.setError("Enter a whole number from "+low+" to "+high+" "+what+".");
            return -1;
        }
    }
    private static EditText numberInput(Context ui,String hint,long value) {
        EditText input=new EditText(ui);input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);input.setHint(hint);
        input.setText(String.valueOf(value));
        return input;
    }

    public static void show(Activity activity) {
        if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
        Context ui=MapTheme.wrap(activity);
        LinearLayout body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);
        int pad=MapTheme.dp(ui,16);body.setPadding(pad,pad,pad,pad);
        TextView explanation=new TextView(ui);
        explanation.setText("Preview PokeStop Showcases you can enter, then confirm. At most "+BatchShowcasePolicy.MAX_SHOWCASES
            +" showcases are active at once and the daily attempt cap is never exceeded. Favorites, your buddy, Pokemon in gyms, eggs and Pokemon already entered are always skipped. Radius mode walks between stops; the timezone tour teleports Auckland, Sydney, then onward when the cooldown allows.");
        body.addView(explanation);
        RadioGroup scopeGroup=new RadioGroup(ui);
        RadioButton nearby=new RadioButton(ui);nearby.setText("Nearby stops only");nearby.setId(1);
        RadioButton radius=new RadioButton(ui);radius.setText("Every stop within a radius");radius.setId(2);
        scopeGroup.addView(nearby);scopeGroup.addView(radius);
        CheckBox tour=new CheckBox(ui);tour.setText("Then hop timezones (Auckland, Sydney, ...)");
        EditText max,daily,radiusField;
        synchronized(LOCK) {
            scopeGroup.check(scope==BatchShowcasePolicy.SCOPE_RADIUS?2:1);tour.setChecked(hop);
            max=numberInput(ui,"Showcases to enter (1-"+BatchShowcasePolicy.MAX_SHOWCASES+")",maxShowcases);
            daily=numberInput(ui,"Daily attempt cap (1-"+BatchShowcasePolicy.MAX_DAILY_ATTEMPTS+")",maxDaily);
            radiusField=numberInput(ui,"Radius in meters",radiusM);
        }
        body.addView(scopeGroup);body.addView(radiusField);body.addView(max);body.addView(daily);body.addView(tour);
        TextView status=new TextView(ui);body.addView(status);
        Button preview=new Button(ui);preview.setAllCaps(false);preview.setText("Preview batch");body.addView(preview);
        Button start=new Button(ui);start.setAllCaps(false);start.setText("Start batch");body.addView(start);
        Button stop=new Button(ui);stop.setAllCaps(false);stop.setText("Stop (current entry may finish)");body.addView(stop);
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Auto Showcase Enter").setView(scroll)
            .setPositiveButton("Close",null).create();
        Handler handler=new Handler(Looper.getMainLooper());
        EditText[] fields={max,daily,radiusField};
        CheckBox[] boxes={tour};
        Runnable refresh=new Runnable(){public void run(){
            if(!dialog.isShowing())return;
            refreshControls(status,fields,boxes,scopeGroup,preview,start,stop);
            handler.postDelayed(this,1000);
        }};
        TextWatcher watcher=new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int offset,int count,int after){}
            public void onTextChanged(CharSequence s,int offset,int before,int count){
                synchronized(LOCK) {if(!busy())invalidate();}
                refreshControls(status,fields,boxes,scopeGroup,preview,start,stop);
            }
            public void afterTextChanged(Editable s){}
        };
        for(EditText field:fields)field.addTextChangedListener(watcher);
        tour.setOnCheckedChangeListener((button,checked)->{
            synchronized(LOCK) {if(!busy())invalidate();}
            refreshControls(status,fields,boxes,scopeGroup,preview,start,stop);
        });
        scopeGroup.setOnCheckedChangeListener((group,id)->{
            synchronized(LOCK) {if(!busy())invalidate();}
            refreshControls(status,fields,boxes,scopeGroup,preview,start,stop);
        });
        preview.setOnClickListener(v->{
            if(othersRunning()){android.widget.Toast.makeText(activity,"Stop the current Automation task first.",android.widget.Toast.LENGTH_SHORT).show();return;}
            if(!Control.desiredEnabled()){android.widget.Toast.makeText(activity,Control.NEEDS_SPOOFING,android.widget.Toast.LENGTH_SHORT).show();return;}
            int maxValue=parseBounded(max,BatchShowcasePolicy.MAX_SHOWCASES,1,BatchShowcasePolicy.MAX_SHOWCASES,"showcases");
            int dailyValue=parseBounded(daily,BatchShowcasePolicy.DEFAULT_DAILY_ATTEMPTS,1,BatchShowcasePolicy.MAX_DAILY_ATTEMPTS,"attempts");
            int radiusValue=parseBounded(radiusField,BatchShowcasePolicy.DEFAULT_RADIUS_M,BatchShowcasePolicy.MIN_RADIUS_M,BatchShowcasePolicy.MAX_RADIUS_M,"meters");
            if(maxValue<0||dailyValue<0||radiusValue<0)return;
            synchronized(LOCK) {
                rollDay();
                if(BatchShowcasePolicy.attemptsLeft(dailyValue,dailyAttempts)==0) {
                    daily.setError("Today's cap of "+dailyValue+" attempts is used. Raise it (up to "+BatchShowcasePolicy.MAX_DAILY_ATTEMPTS+") or wait for tomorrow.");
                    return;
                }
                if(BatchShowcasePolicy.slotsLeft(maxValue,activeShowcases)==0) {
                    max.setError(activeShowcases+" showcases are already active; the limit is "+maxValue+".");
                    return;
                }
                stopMovement();invalidate();
                maxShowcases=maxValue;maxDaily=dailyValue;radiusM=radiusValue;
                scope=scopeGroup.getCheckedRadioButtonId()==2?BatchShowcasePolicy.SCOPE_RADIUS:BatchShowcasePolicy.SCOPE_NEARBY;
                hop=tour.isChecked();
                token=freshToken();mode=1;phase="scanning";message="Scanning PokeStops with showcases...";
            }
            Control.saveSettings();
            refreshControls(status,fields,boxes,scopeGroup,preview,start,stop);
        });
        start.setOnClickListener(v->{
            final long expectedToken;
            final long count;
            synchronized(LOCK) {
                if(mode!=1||!"ready".equals(phase)||total<=0)return;
                expectedToken=token;count=total;
            }
            AlertDialog confirm=new AlertDialog.Builder(MapTheme.wrap(activity)).setTitle("Start Auto Showcase Enter?")
                .setMessage("Up to "+count+" Pokemon will be entered into showcases. Daily attempts used: "+dailyAttempts()+"/"+maxDailyAttempts()+"."
                    +(hop?" When this area is finished the tour moves to the next timezone.":""))
                .setNegativeButton("Cancel",null).setPositiveButton("Start batch",(d,which)->{
                    synchronized(LOCK) {
                        if(token==expectedToken&&mode==1&&"ready".equals(phase)&&total>0) {
                            mode=2;phase="running";message="Starting batch...";
                            motionGeneration=Control.engine.routeGeneration();lastEvent=SystemClock.elapsedRealtime();
                        }
                    }
                    refreshControls(status,fields,boxes,scopeGroup,preview,start,stop);
                }).create();
            DialogLifecycle.bind(activity,confirm,null);
            confirm.setOnShowListener(d->MapTheme.styleButtons(confirm));confirm.show();
        });
        stop.setOnClickListener(v->{
            synchronized(LOCK) {
                if(mode==0||token==0)return;
                stopMovement();mode=0;phase="stopping";hopWanted=hopPosted=false;
                message="Stopping. The current entry may finish before the batch stops.";
            }
            refreshControls(status,fields,boxes,scopeGroup,preview,start,stop);
        });
        DialogLifecycle.bind(activity,dialog,()->handler.removeCallbacks(refresh));
        dialog.setOnShowListener(d->{MapTheme.style(body);MapTheme.styleButtons(dialog);
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(MapTheme.surface()));
            handler.post(refresh);
        });
        dialog.show();
    }

    private static void refreshControls(TextView status,EditText[] fields,CheckBox[] boxes,RadioGroup scopeGroup,
                                        Button preview,Button start,Button stop) {
        synchronized(LOCK) {
            boolean busy=busy();
            for(EditText field:fields)field.setEnabled(!busy);
            for(CheckBox box:boxes)box.setEnabled(!busy);
            for(int i=0;i<scopeGroup.getChildCount();i++)scopeGroup.getChildAt(i).setEnabled(!busy);
            preview.setEnabled(!busy);
            start.setEnabled(mode==1&&"ready".equals(phase)&&total>0);
            stop.setEnabled(mode!=0);status.setText(summary());
        }
    }
    private static String summary() {
        String shownPhase=phase.substring(0,1).toUpperCase(Locale.US)+phase.substring(1);
        long seconds=elapsedMs/1000;
        return shownPhase+": "+message+"\nEligible: "+total+"   Entered: "+completed+"   Skipped: "+skipped
            +"\nActive showcases: "+activeShowcases+"/"+BatchShowcasePolicy.MAX_SHOWCASES
            +"   Attempts today: "+dailyAttempts+"/"+maxDaily
            +"\nTime: "+String.format(Locale.US,"%d:%02d",seconds/60,seconds%60);
    }
}
