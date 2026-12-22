package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Position recovery changes only the saved drag coordinates for this profile. */
final class OverlayPositions {
    private OverlayPositions(){}

    private static String title(String key){
        switch(key){
            case "automation":return "Running tasks";
            case "buddy-emotion":return "Buddy emotion";
            case "catch-chance":return "Catch chance";
            case "cooldown":return "Cooldown timer";
            case "encounters":return "Encounter counter";
            case "game-routes":return "In-game Routes";
            case "gym-feed":return "Gym feeder";
            case "local-time":return "Local time";
            case "launcher":return "R button";
            case "nearby":return "Nearby";
            case "shiny":return "Shiny Scanner";
            case "shundo":return "Shiny Sniper";
            case "status":return "Walking status";
            case "transfer":return "Keep All";
            case "vgp":return "Autopilot";
            default:return key;
        }
    }

    static void show(Activity activity,OverlayDrag[] handles){
        if(activity.isFinishing()||activity.isDestroyed()||handles==null)return;
        Context ui=Theme.wrap(activity);
        int pad=Theme.dp(ui,16);
        LinearLayout panel=new LinearLayout(ui);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(pad,pad,pad,pad);
        panel.addView(SettingsUi.title(ui,"Overlay positions"));
        TextView about=SettingsUi.caption(ui,"Reset a moved overlay to its starting position. Sizes, visibility and running tasks stay the same.");
        about.setPadding(0,pad/2,0,pad);panel.addView(about);
        LinearLayout list=new LinearLayout(ui);list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll=new ScrollView(ui);scroll.addView(list);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=new LinearLayout(ui);panel.addView(actions);
        Button all=SettingsUi.button(ui,"Reset all"),undo=SettingsUi.button(ui,"Undo"),done=SettingsUi.button(ui,"Done");
        for(Button button:new Button[]{all,undo,done}){
            button.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            if(button!=done)lp.setMarginEnd(pad/3);
            actions.addView(button,lp);
        }
        ArrayDeque<Runnable> history=new ArrayDeque<>();
        class Rows {
            void update(){
                list.removeAllViews();
                for(OverlayDrag handle:handles){
                    if(!handle.hasSaved())continue;
                    String name=title(handle.key());
                    LinearLayout row=new LinearLayout(ui);row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0,pad/4,0,pad/4);
                    row.addView(SettingsUi.text(ui,name,15,Theme.ink()),new LinearLayout.LayoutParams(0,-2,1));
                    Button reset=SettingsUi.button(ui,"Reset");
                    reset.setContentDescription("Reset "+name);
                    reset.setOnClickListener(v->reset(handle));
                    row.addView(reset);list.addView(row);
                }
                boolean empty=list.getChildCount()==0;
                all.setEnabled(!empty);undo.setEnabled(!history.isEmpty());
                if(empty)list.addView(SettingsUi.caption(ui,"All overlays are at their default positions."));
            }
            void reset(OverlayDrag... targets){
                List<Runnable> previous=new ArrayList<>();
                for(OverlayDrag target:targets){
                    Runnable restore=target.reset();
                    if(restore!=null)previous.add(restore);
                }
                if(!previous.isEmpty())history.addLast(()->{for(Runnable restore:previous)restore.run();});
                update();
            }
        }
        Rows rows=new Rows();
        AlertDialog dialog=new AlertDialog.Builder(ui).setView(panel).create();
        done.setOnClickListener(v->dialog.dismiss());
        all.setOnClickListener(v->rows.reset(handles));
        undo.setOnClickListener(v->{if(!history.isEmpty())history.removeLast().run();rows.update();});
        DialogLifecycle.bind(activity,dialog,history::clear);
        dialog.setOnShowListener(d->{Theme.fullScreen(dialog);Theme.style(panel);rows.update();});
        dialog.show();
    }
}
