package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Locale;

/** Map selection is read-only; Quick Menu actions require a separate explicit choice. */
public final class HotspotsDialog {
    private HotspotsDialog() {}
    public interface Selection { void select(Hotspots.Spot spot); }
    public interface Action { boolean apply(double latitude,double longitude); }

    public static AlertDialog show(Activity activity,Selection selection) {
        Context ui=MapTheme.wrap(activity);
        LinearLayout root=new LinearLayout(ui);root.setOrientation(LinearLayout.VERTICAL);
        int pad=MapTheme.dp(ui,12);root.setPadding(pad,pad,pad,pad);
        TextView note=SettingsUi.caption(ui,"Choose a hotspot. Each shows its local date and time.");root.addView(note);
        ScrollView scroll=new ScrollView(ui);scroll.setFillViewport(true);
        LinearLayout rows=new LinearLayout(ui);rows.setOrientation(LinearLayout.VERTICAL);scroll.addView(rows);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Hotspots").setView(root).setNegativeButton("Close",null).create();
        java.util.List<TextView> labels=new java.util.ArrayList<>();
        for(Hotspots.Spot spot:Hotspots.ALL) {
            LinearLayout row=new LinearLayout(ui);row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(pad,pad,pad,pad);row.setBackground(SettingsUi.rowBackground(ui));
            row.setClickable(true);row.setFocusable(true);
            TextView name=SettingsUi.text(ui,spot.name,(int)SettingsUi.TYPE_BODY,SettingsUi.ink());name.setTypeface(SettingsUi.medium());
            TextView place=SettingsUi.caption(ui,spot.city+", "+spot.country);
            TextView localTime=SettingsUi.text(ui,"",(int)SettingsUi.TYPE_META,SettingsUi.accent());
            LinearLayout.LayoutParams placeParams=new LinearLayout.LayoutParams(-1,-2);placeParams.topMargin=MapTheme.dp(ui,4);
            LinearLayout.LayoutParams timeParams=new LinearLayout.LayoutParams(-1,-2);timeParams.topMargin=MapTheme.dp(ui,6);
            row.addView(name);row.addView(place,placeParams);row.addView(localTime,timeParams);labels.add(localTime);
            row.setOnClickListener(v->{dialog.dismiss();selection.select(spot);});
            LinearLayout.LayoutParams rowParams=new LinearLayout.LayoutParams(-1,-2);
            rowParams.topMargin=MapTheme.dp(ui,6);rows.addView(row,rowParams);
        }
        // The local times are refreshed every 30 s while the list is open.
        boolean hours24=android.text.format.DateFormat.is24HourFormat(activity);
        Runnable[] tick=new Runnable[1];
        tick[0]=()->{
            long now=System.currentTimeMillis();
            for(int i=0;i<labels.size();i++){Hotspots.Spot spot=Hotspots.ALL.get(i);
                labels.get(i).setText(spot.local(now,hours24));}
            if(dialog.isShowing())root.postDelayed(tick[0],30000);
        };
        tick[0].run();
        DialogLifecycle.bind(activity,dialog,()->root.removeCallbacks(tick[0]));
        dialog.setOnShowListener(d->{MapTheme.fullScreen(dialog);SettingsUi.styleTree(ui,root);MapTheme.style(root);MapTheme.styleButtons(dialog);root.removeCallbacks(tick[0]);root.postDelayed(tick[0],30000);});
        dialog.show();return dialog;
    }

    public static void showQuick(Activity activity,Action teleport,Action walk) {
        show(activity,spot->{
            AlertDialog actions=new AlertDialog.Builder(MapTheme.wrap(activity)).setTitle(spot.name)
                .setMessage(spot.city+", "+spot.country+String.format(Locale.US,"\n%.6f, %.6f",spot.latitude,spot.longitude))
                .setNegativeButton("Cancel",null).setNeutralButton("Walk",null).setPositiveButton("Teleport",null).create();
            DialogLifecycle.bind(activity,actions,null);
            actions.setOnShowListener(d->{
                MapTheme.styleButtons(actions);
                actions.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{if(walk.apply(spot.latitude,spot.longitude))actions.dismiss();});
                actions.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                    actions.dismiss();TeleportDialog.confirm(activity,spot.latitude,spot.longitude,teleport::apply);
                });
            });actions.show();
        });
    }

}
