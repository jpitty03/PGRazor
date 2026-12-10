package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

final class GymItineraryDialog {
    private static final String SCOPE="gym-itinerary-v1";
    private static final long REMINDER_POLL_MS=30_000L;
    private static long nextPoll;

    private static SharedPreferences prefs(Activity a){return AccountProfiles.preferences(a,SCOPE);}
    private static GymItinerary load(SharedPreferences p){
        return GymItinerary.parse(p.getString("entries",""),Double.longBitsToDouble(p.getLong("lat",0)),
            Double.longBitsToDouble(p.getLong("lon",0)),p.getInt("radius",AutoGymPreferences.RADIUS_DEFAULT_M));
    }

    static void show(Activity a){
        Context ui=MapTheme.wrap(a);
        LinearLayout body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);
        int pad=MapTheme.dp(ui,16);body.setPadding(pad,pad,pad,pad);
        SharedPreferences p=prefs(a);
        TextView info=new TextView(ui);
        int radius=AutoGym.preferences().radiusM;
        info.setText("Paste one lat,lon[,name] per line. New lists use a "+AutoGymPreferences.radiusSummary(radius)
            +" radius around your current location. Select a gym to review travel.");
        body.addView(info);
        EditText paste=new EditText(ui);paste.setHint("lat,lon,name");paste.setMinLines(2);paste.setMaxLines(6);
        body.addView(paste);
        Button importButton=button(body,"Review pasted list");
        TextView report=new TextView(ui);body.addView(report);
        Button placement=button(body,"Gym Slotter & Berry Feeder settings");
        placement.setOnClickListener(v->GymAutomationSettings.show(a));
        TextView slotter=new TextView(ui);
        slotter.setText("Use Deploy in Gym Slotter for placement at nearby gyms. Its defender eligibility and cooldown rules apply.");
        body.addView(slotter);
        LinearLayout rows=new LinearLayout(ui);rows.setOrientation(LinearLayout.VERTICAL);body.addView(rows);
        Runnable render=()->{
            rows.removeAllViews();
            GymItinerary list=load(p);
            long due=p.getLong("due",0);
            if(due>0){
                int next=p.getInt("next",-1);
                if(next>=0&&next<list.entries.size()){
                    Button reminder=button(rows,"Next: "+list.entries.get(next).label()+" · reminder "+DateFormat.getDateTimeInstance().format(new Date(due)));
                    reminder.setOnClickListener(v->review(a,list,next));
                }
            }
            for(int i=0;i<list.entries.size();i++){
                final int index=i;
                GymItinerary.Entry entry=list.entries.get(i);
                Button gym=button(rows,entry.label());gym.setOnClickListener(v->review(a,list,index));
            }
        };
        importButton.setOnClickListener(v->{
            if(!Control.locationKnown()){report.setText("Waiting for your current location.");return;}
            if(paste.length()>GymItinerary.MAX_CHARS){report.setText("List exceeds "+GymItinerary.MAX_CHARS+" characters.");return;}
            double lat=Control.currentLatitude(),lon=Control.currentLongitude();
            try{
                GymItinerary parsed=GymItinerary.parse(paste.getText().toString(),lat,lon,radius);
                String summary=parsed.entries.size()+" accepted · "+parsed.rejected.size()+" rejected";
                if(!parsed.rejected.isEmpty())summary+="\n"+String.join("\n",parsed.rejected);
                report.setText(summary);
                if(parsed.entries.isEmpty())return;
                AlertDialog confirm=new AlertDialog.Builder(ui).setTitle("Use this gym list?")
                    .setMessage(summary+"\nThis replaces the saved list and its reminder.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Save list",(d,w)->{
                        p.edit().putString("entries",parsed.encode()).putLong("lat",Double.doubleToLongBits(lat))
                            .putLong("lon",Double.doubleToLongBits(lon)).putInt("radius",radius)
                            .remove("next").remove("due").apply();

                    }).create();
                display(a,confirm);
            }catch(IllegalArgumentException e){report.setText(e.getMessage());}
        });
        render.run();
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);MapTheme.style(body);
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Gym list").setView(scroll).setPositiveButton("Done",null).create();
        SharedPreferences.OnSharedPreferenceChangeListener changes=(prefs,key)->{
            if("due".equals(key)||"entries".equals(key))render.run();
        };
        p.registerOnSharedPreferenceChangeListener(changes);
        DialogLifecycle.bind(a,dialog,()->p.unregisterOnSharedPreferenceChangeListener(changes));
        dialog.setOnShowListener(d->MapTheme.styleButtons(dialog));dialog.show();
    }

    private static void review(Activity a,GymItinerary list,int index){
        if(!Control.locationKnown()){toast(a,"Waiting for your current location.");return;}
        GymItinerary.Entry e=list.entries.get(index);
        double distance=e.metersFrom(Control.currentLatitude(),Control.currentLongitude());
        long seconds=(Cooldown.remainingAt(e.lat,e.lon)+999)/1000;
        String description=String.format(Locale.US,"%s\n%.0f m from here · estimated cooldown %d:%02d:%02d",
            e.coordinates(),distance,seconds/3600,seconds/60%60,seconds%60);
        if(list.next(index)!=null)description+="\nEight hours after this travel starts, an in-game reminder offers the next gym. If the game is closed, it appears when you return.";
        AlertDialog dialog=new AlertDialog.Builder(MapTheme.wrap(a)).setTitle(e.label()).setMessage(description)
            .setNeutralButton("Cancel",null).setNegativeButton("Walk",(d,w)->travel(a,list,index,true))
            .setPositiveButton("Teleport",(d,w)->travel(a,list,index,false)).create();
        display(a,dialog);
    }

    private static void travel(Activity a,GymItinerary list,int index,boolean walk){
        if(!Control.locationKnown()||!Control.travelReady()){toast(a,"Wait for location and game readiness.");return;}
        if(Control.engine.walking||Control.gameRoutesRunning()||Control.automationPlanning()||AutoGym.running()
            ||AutoRaid.running()||AutoRocket.running()||AutoMax.running()||StampRally.running()||EzDailies.running()
            ||OneShotAutomation.enabled()||ShundoSniper.active()||Trade.running()){
            toast(a,"Finish the current route or automation before traveling.");return;
        }
        SharedPreferences p=prefs(a);
        if(!list.encode().equals(p.getString("entries",""))){toast(a,"The gym list changed. Open it again.");return;}
        GymItinerary.Entry e=list.entries.get(index);
        try{
            if(walk)Control.walkTo(e.lat,e.lon);else Control.teleport(e.lat,e.lon);
            SharedPreferences.Editor edit=p.edit();
            if(list.next(index)==null)edit.remove("due").remove("next");
            else edit.putLong("due",System.currentTimeMillis()+GymItinerary.FOLLOW_UP_MS).putInt("next",index+1);
            edit.apply();
            toast(a,(walk?"Walking to ":"Teleported to ")+e.label());
        }catch(IllegalArgumentException ex){toast(a,ex.getMessage());}
    }

    /** Pad's foreground heartbeat also delivers overdue reminders after a process restart. */
    static void checkReminder(Activity a){
        long elapsed=SystemClock.elapsedRealtime();
        if(elapsed<nextPoll||!a.hasWindowFocus()||a.isFinishing()||a.isDestroyed())return;
        nextPoll=elapsed+REMINDER_POLL_MS;
        SharedPreferences p=prefs(a);
        long due=p.getLong("due",0);
        if(due<=0||System.currentTimeMillis()<due)return;
        GymItinerary list=load(p);int next=p.getInt("next",-1);
        if(next<0||next>=list.entries.size())return;
        AlertDialog dialog=new AlertDialog.Builder(MapTheme.wrap(a)).setTitle("Gym follow-up")
            .setMessage("Next gym: "+list.entries.get(next).label()).setNegativeButton("Dismiss",(d,w)->p.edit().remove("due").apply())
            .setPositiveButton("Review travel",(d,w)->{p.edit().remove("due").apply();review(a,list,next);}).create();
        display(a,dialog);
    }

    private static Button button(LinearLayout parent,String label){
        Button b=new Button(parent.getContext());b.setAllCaps(false);b.setText(label);parent.addView(b);return b;
    }
    private static void display(Activity a,AlertDialog dialog){
        DialogLifecycle.bind(a,dialog,null);dialog.setOnShowListener(d->MapTheme.styleButtons(dialog));dialog.show();
    }
    private static void toast(Activity a,String message){Toast.makeText(a,message,Toast.LENGTH_LONG).show();}
}
