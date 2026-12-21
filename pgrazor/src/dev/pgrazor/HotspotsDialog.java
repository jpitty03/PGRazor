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
        Context ui=Theme.wrap(activity);
        LinearLayout root=new LinearLayout(ui);root.setOrientation(LinearLayout.VERTICAL);
        int pad=Theme.dp(ui,12);root.setPadding(pad,pad,pad,pad);
        TextView note=new TextView(ui);note.setText("Choose a hotspot. Each shows its local date and time.");note.setTextSize(13);note.setPadding(pad,0,pad,pad);root.addView(note);
        ScrollView scroll=new ScrollView(ui);LinearLayout rows=new LinearLayout(ui);rows.setOrientation(LinearLayout.VERTICAL);scroll.addView(rows);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("Hotspots").setView(root).setNegativeButton("Close",null).create();
        java.util.List<TextView> labels=new java.util.ArrayList<>();
        for(Hotspots.Spot spot:Hotspots.ALL) {
            TextView row=new TextView(ui);row.setTextSize(15);row.setPadding(pad,pad,pad,pad);
            row.setClickable(true);row.setFocusable(true);
            row.setLineSpacing(0,1.15f);row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            IconTile.before(row,new IconTile(ui,"pin",Hue.MOVE,36),12);row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(ui)));labels.add(row);
            row.setOnClickListener(v->{dialog.dismiss();selection.select(spot);});LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=Theme.dp(ui,8);rows.addView(row,lp);
        }
        // The local times are refreshed every 30 s while the list is open.
        boolean hours24=android.text.format.DateFormat.is24HourFormat(activity);
        Runnable[] tick=new Runnable[1];
        tick[0]=()->{
            long now=System.currentTimeMillis();
            for(int i=0;i<labels.size();i++){Hotspots.Spot spot=Hotspots.ALL.get(i);
                labels.get(i).setText(Hint.append(ui,spot.name,spot.city+", "+spot.country+"\n"+spot.local(now,hours24)));}
            if(dialog.isShowing())root.postDelayed(tick[0],30000);
        };
        tick[0].run();
        DialogLifecycle.bind(activity,dialog,()->root.removeCallbacks(tick[0]));
        dialog.setOnShowListener(d->{Theme.fullScreen(dialog);Theme.style(root);Theme.chrome(dialog);root.removeCallbacks(tick[0]);root.postDelayed(tick[0],30000);});
        dialog.show();return dialog;
    }

    public static void showQuick(Activity activity,Action teleport,Action walk) {
        show(activity,spot->{
            AlertDialog actions=new AlertDialog.Builder(Theme.wrap(activity)).setTitle(spot.name)
                .setMessage(spot.city+", "+spot.country+String.format(Locale.US,"\n%.6f, %.6f",spot.latitude,spot.longitude))
                .setNegativeButton("Cancel",null).setNeutralButton("Walk",null).setPositiveButton("Teleport",null).create();
            DialogLifecycle.bind(activity,actions,null);
            actions.setOnShowListener(d->{
                Theme.chrome(actions);
                actions.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{if(walk.apply(spot.latitude,spot.longitude))actions.dismiss();});
                actions.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                    actions.dismiss();TeleportDialog.confirm(activity,spot.latitude,spot.longitude,teleport::apply);
                });
            });actions.show();
        });
    }

}
