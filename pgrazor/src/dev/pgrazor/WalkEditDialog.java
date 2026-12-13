package dev.pgrazor;

import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;

/** One-time visits before the current waypoint. Keep the actual walk untouched until Apply. */
final class WalkEditDialog {
    private final Context ui;
    private final MotionEngine.RouteProgress walk;
    private final ArrayList<MotionEngine.Detour> visits;
    private final TextView cost,description;
    private final LinearLayout list;
    private final Button shorten,clear;
    private final CheckBox finish;
    private final AlertDialog dialog;
    private final Runnable update=new Runnable(){
        public void run(){
            if(!dialog.isShowing())return;
            refresh();
            cost.postDelayed(this,1000);
        }
    };

    static AlertDialog show(Context ui,MotionEngine.Detour pin,Runnable changed){
        MotionEngine.RouteProgress walk=Control.engine.routeProgress();
        if(!walk.userWalk){message(ui,"This walk has ended.");return null;}
        if(pin!=null&&walk.detours.size()>=MotionEngine.MAX_DETOURS){
            message(ui,"Remove a detour in Auto-walk before adding another.");return null;
        }
        WalkEditDialog editor=new WalkEditDialog(ui,walk,pin,changed);
        editor.dialog.show();
        return editor.dialog;
    }

    private WalkEditDialog(Context ui,MotionEngine.RouteProgress walk,MotionEngine.Detour pin,Runnable changed){
        this.ui=ui;this.walk=walk;
        visits=new ArrayList<>(walk.detours);
        if(pin!=null)visits.add(pin);
        ScrollView scroll=new ScrollView(ui);
        LinearLayout body=new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16),dp(8),dp(16),dp(4));
        scroll.addView(body);
        cost=SettingsUi.text(ui,"",15,SettingsUi.accent());
        cost.setTypeface(SettingsUi.medium());
        body.addView(cost);
        description=SettingsUi.caption(ui,"");
        description.setPadding(0,dp(5),0,dp(10));
        body.addView(description);
        LinearLayout actions=new LinearLayout(ui);
        body.addView(actions);
        shorten=button("Shorten",14);clear=button("Clear all",14);
        actions.addView(shorten,new LinearLayout.LayoutParams(0,dp(48),1));
        actions.addView(clear,new LinearLayout.LayoutParams(0,dp(48),1));
        shorten.setOnClickListener(v->{
            if(RouteComparison.shorten(visits,Control.engine.latitude,Control.engine.longitude,walk))render();
            else message(ui,"No shorter order found.");
        });
        clear.setOnClickListener(v->{visits.clear();render();});
        list=new LinearLayout(ui);list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);
        finish=new CheckBox(ui);finish.setText("Stop after this lap");
        finish.setChecked(walk.finishLap);finish.setMinHeight(dp(48));
        finish.setTextColor(SettingsUi.ink());finish.setButtonTintList(SettingsUi.choiceTint());
        finish.setVisibility(walk.looping?View.VISIBLE:View.GONE);
        finish.setOnCheckedChangeListener((v,on)->refresh());
        body.addView(finish);
        dialog=new AlertDialog.Builder(ui).setTitle(pin==null?"Manage walk":"Add a detour")
            .setView(scroll).setNegativeButton("Cancel",null)
            .setPositiveButton("Apply",(d,i)->{
                if(!Control.engine.editWalk(walk,visits,finish.isChecked())){
                    message(ui,"The walk changed. Reopen it to edit.");return;
                }
                changed.run();
            }).create();
        dialog.setOnDismissListener(d->cost.removeCallbacks(update));
        dialog.setOnShowListener(d->{MapTheme.styleButtons(dialog);render();update.run();});
    }

    private int dp(int size){return SettingsUi.dp(ui,size);}
    private static void message(Context ui,String text){
        android.widget.Toast.makeText(ui,text,android.widget.Toast.LENGTH_SHORT).show();
    }
    private Button button(String label,int size){
        Button b=new Button(ui);b.setText(label);b.setTextSize(size);b.setAllCaps(false);
        b.setPadding(0,0,0,0);b.setTextColor(SettingsUi.textColors());MapTheme.setButtonBackground(b);
        return b;
    }
    private void action(LinearLayout row,String text,String label,boolean enabled,Runnable action){
        Button b=button(text,19);b.setEnabled(enabled);b.setContentDescription(label);
        b.setOnClickListener(v->{action.run();render();});
        row.addView(b,new LinearLayout.LayoutParams(dp(46),dp(48)));
    }
    private void render(){
        list.removeAllViews();
        shorten.setVisibility(visits.size()>1?View.VISIBLE:View.GONE);
        clear.setVisibility(visits.size()>1?View.VISIBLE:View.GONE);
        for(int i=0;i<visits.size();i++){
            final int index=i;
            MotionEngine.Detour d=visits.get(i);
            LinearLayout row=new LinearLayout(ui);row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0,dp(3),0,dp(3));
            String number="D"+(i+1);
            String location=String.format(Locale.US,"%.5f, %.5f",d.lat,d.lon);
            String label=d.name.isEmpty()?location:d.name;
            TextView order=SettingsUi.text(ui,number,13,SettingsUi.muted());
            order.setTypeface(SettingsUi.medium());
            row.addView(order,new LinearLayout.LayoutParams(dp(32),-2));
            TextView title=SettingsUi.text(ui,label,14,SettingsUi.ink());
            title.setMaxLines(3);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setContentDescription("Detour "+(i+1)+" "+d.name+" "+location);
            row.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            if(visits.size()>1){
                action(row,"↑","Move "+number+" earlier",i>0,()->Collections.swap(visits,index,index-1));
                action(row,"↓","Move "+number+" later",i+1<visits.size(),()->Collections.swap(visits,index,index+1));
            }
            action(row,"×","Remove "+number,true,()->visits.remove(index));
            list.addView(row);
        }
        refresh();
    }
    private void refresh(){
        boolean current=Control.engine.canEditWalk(walk);
        boolean edited=!visits.equals(walk.detours)||finish.isChecked()!=walk.finishLap;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(current&&edited);
        if(!current){
            cost.setText("The walk has moved on.");
            description.setText("Close this window and review the new stop.");
            return;
        }
        double lat=Control.engine.latitude,lon=Control.engine.longitude,speed=Control.engine.speedKmh;
        double direct=RouteStart.meters(lat,lon,walk.rejoinLat,walk.rejoinLon);
        double total=walk.metersToRejoin(lat,lon,visits);
        double extra=Math.max(0,total-direct);
        String end=walk.returning?"your starting point":"stop "+walk.next+" of "+walk.numberedTotal;
        String time=speed>0?" · ~"+RouteComparison.duration(extra,speed):" · Paused";
        cost.setText(visits.isEmpty()?RouteStart.distance(direct)+" to "+end:RouteStart.distance(extra)+" extra"+time);
        String detail=visits.isEmpty()?"Select a pin on the World Map and tap Detour to visit it once.":
            "Walk "+RouteStart.distance(total)+" via "+(visits.size()==1?"this pin":visits.size()+" pins")+" to "+end+". Detours only run once.";
        if(finish.isChecked())detail+=" Stop on returning to the first point of this lap.";
        description.setText(detail);
    }
}
