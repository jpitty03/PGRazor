package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

final class WalkRecorderDialog {
    private static final WalkRecorder recorder=Control.recorder;
    private final Activity activity;
    private final Context ui;
    private final AlertDialog dialog;
    private final TextView stats,note;
    private final CheckBox reverse,marked;
    private final Button start,mark,finish,open,save,export,discard;
    private boolean showingActive;
    private final Handler main=new Handler(Looper.getMainLooper());

    static String label(){return recorder.active()?"Recording · "+RouteStart.distance(recorder.distance()):
        recorder.present()?"Review recorded walk":"Record a walk";}
    static void show(Activity a){
        if(!a.isDestroyed()&&!a.isFinishing())new WalkRecorderDialog(a).dialog.show();
    }

    private WalkRecorderDialog(Activity a){
        activity=a;ui=Theme.wrap(a);
        LinearLayout body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16),dp(10),dp(16),dp(4));
        stats=SettingsUi.text(ui,"",16,Theme.ink());stats.setTypeface(Theme.medium());body.addView(stats);
        note=SettingsUi.caption(ui,"");note.setPadding(0,dp(6),0,dp(12));body.addView(note);
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        dialog=Theme.builder(ui).setTitle("Walk recorder").setView(scroll).setNegativeButton("Close",null).create();
        start=button(body,"Start recording",v->{
            if(!Control.motionAllowed()){message("Location adapter is not ready.");return;}
            synchronized(Control.engine){
                if(recorder.present()){refresh();return;}
                if(!AutoWalkPlanner.valid(Control.engine.latitude,Control.engine.longitude)){
                    message("Waiting for a valid position.");return;
                }
                Control.engine.setIdleWalkingAllowed(false);
                recorder.start(Control.engine.latitude,Control.engine.longitude);
            }
            dialog.dismiss();
        });
        mark=button(body,"Mark this stop",v->{
            if(!recorder.mark()){message("Move before marking another stop.");refresh();return;}
            message("Marked stop "+recorder.marks());
            if(recorder.active())dialog.dismiss();else refresh();
        });
        finish=button(body,"Finish recording",v->{recorder.finish("");refresh();});
        marked=choice(body,"Use marked stops only");
        reverse=choice(body,"Reverse direction");
        open=button(body,"Preview on map",v->use(0));
        save=button(body,"Save to routes",v->use(1));
        export=button(body,"Export GPX",v->use(2));
        discard=button(body,"Discard recording",v->confirmDiscard());

        DialogLifecycle.bind(a,dialog,()->main.removeCallbacksAndMessages(null));
        refresh();
        dialog.setOnShowListener(d->{
            Theme.style(body);Theme.chrome(dialog);
            note.setTextColor(Theme.muted());mark.setTextColor(Theme.accent());discard.setTextColor(Theme.warn());
        });
    }

    private void refresh(){
        main.removeCallbacksAndMessages(null);
        boolean active=recorder.active(),has=recorder.present(),ready=has&&!active&&recorder.size()>1;
        // Open review at its final size instead of resizing the active window under the tap.
        if(showingActive&&!active&&has&&dialog.isShowing()){
            dialog.dismiss();show(activity);return;
        }
        showingActive=active;
        String marks=recorder.marks()+" marked";
        stats.setText(has?RouteStart.distance(recorder.distance())+" · "+recorder.size()+" points · "+marks:"Turn your walk into a GPX");
        String detail=!has?"Record your in-game path on this device. Walk with the joystick or follow a route. Tap the recording status or reopen Auto-walk to mark a stop or finish. Teleporting or leaving the app ends recording."
            :active?"Recording continues when you close this panel. Mark the places you want to revisit. Finishing the recording leaves any active walk running."
            :!ready?"No movement recorded. Discard to try again."
            :recorder.marks()>=2?"The full path keeps turns. Using only marked stops connects them directly."
            :"The full path keeps turns and marked stops. Preview lets you edit the route before walking.";
        if(has&&!recorder.reason().isEmpty())detail=recorder.reason()+"\n"+detail;
        if(has&&!active)detail+="\nSave before closing the app or switching profiles.";
        note.setText(detail);
        show(start,!has);show(mark,active);show(finish,active);show(discard,has&&!active);
        show(marked,ready&&recorder.marks()>=2);show(reverse,ready);
        show(open,ready);show(save,ready);show(export,ready);
        if(active)main.postDelayed(this::refresh,1000);
    }

    private void use(int action){
        GpxRoute route;
        long session;
        synchronized(recorder){
            if(!recorder.present()||recorder.active()||recorder.size()<2||
               (marked.isChecked()&&recorder.marks()<2)){refresh();return;}
            session=recorder.session();
            route=recorder.route(reverse.isChecked(),marked.isChecked());
        }
        if(action==0){
            WalkRecorder.Preview original=new WalkRecorder.Preview(session,route,false);
            WalkRecorder.Preview kept=recorder.savedPreview();
            if(kept==null){WorldMapDialog.showGpx(activity,original);return;}
            AlertDialog choose=Theme.builder(ui).setTitle("Preview recorded walk")
                .setMessage("Resume the last map draft from Save or Export, or open the original recording with your current options.")
                .setPositiveButton("Resume edits",(d,i)->{
                    if(kept==recorder.savedPreview())WorldMapDialog.showGpx(activity,kept);
                })
                .setNeutralButton("Original",(d,i)->{
                    if(session==recorder.session())WorldMapDialog.showGpx(activity,original);
                }).setNegativeButton("Cancel",null).create();
            DialogLifecycle.bind(activity,choose,null);
            choose.setOnShowListener(d->Theme.chrome(choose));choose.show();
        }
        else if(action==1)GpxRouteDialog.saveRoute(activity,()->route);
        else GpxRouteDialog.exportRoute(activity,()->route);
    }
    private void confirmDiscard(){
        long session=recorder.session();
        AlertDialog prompt=Theme.builder(ui).setTitle("Discard recording?")
            .setMessage("This removes the temporary path. Saved routes and exported GPX files stay intact.")
            .setNegativeButton("Cancel",null).setPositiveButton("Discard",(d,i)->{
                recorder.clearSaved(session);dialog.dismiss();
            }).create();
        DialogLifecycle.bind(activity,prompt,null);prompt.setOnShowListener(d->Theme.chrome(prompt));prompt.show();
    }
    private Button button(LinearLayout body,String label,View.OnClickListener listener){
        Button b=new Button(ui);b.setText(label);b.setTextSize(14);b.setAllCaps(false);b.setOnClickListener(listener);
        body.addView(b,-1,dp(48));return b;
    }
    private CheckBox choice(LinearLayout body,String text){
        CheckBox c=new CheckBox(ui);c.setText(text);c.setTextSize(14);body.addView(c,-1,dp(48));
        return c;
    }
    private int dp(int n){return Theme.dp(ui,n);}
    private void message(String s){Toast.makeText(activity,s,Toast.LENGTH_SHORT).show();}
    private static void show(View v,boolean yes){v.setVisibility(yes?View.VISIBLE:View.GONE);}
}
