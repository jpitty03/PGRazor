package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

/** Show distance along the walk, including any pending detours. Never starts movement. */
final class WalkItineraryDialog extends BaseAdapter {
    private final Activity activity;
    private final Context ui;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final AlertDialog dialog;
    private final TextView summary;
    private final ListView list;
    private WalkItinerary current;
    private AlertDialog confirmation;

    static void show(Activity activity){
        if(activity.isFinishing()||activity.isDestroyed())return;
        WalkItinerary walk=WalkItinerary.read(Control.engine);
        if(walk==null){
            Toast.makeText(activity,"This walk has ended.",Toast.LENGTH_SHORT).show();
            return;
        }
        new WalkItineraryDialog(activity,walk).dialog.show();
    }

    private WalkItineraryDialog(Activity activity,WalkItinerary walk){
        this.activity=activity;current=walk;
        ui=MapTheme.wrap(activity);
        LinearLayout root=new LinearLayout(ui);
        root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(14),dp(6),dp(14),dp(6));
        dialog=new AlertDialog.Builder(ui).setView(root).create();
        LinearLayout header=new LinearLayout(ui);header.setGravity(Gravity.CENTER_VERTICAL);root.addView(header);
        TextView title=SettingsUi.title(ui,walk.name());
        title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        header.addView(button("Back",v->dialog.dismiss()),dp(68),dp(48));
        summary=SettingsUi.caption(ui,"");
        summary.setPadding(dp(2),dp(4),dp(2),dp(10));root.addView(summary);
        list=new ListView(ui);list.setAdapter(this);
        list.setDivider(SettingsUi.hairline(ui));list.setDividerHeight(dp(1));
        list.setFastScrollEnabled(true);
        list.setOnItemClickListener((p,v,i,id)->{
            Row row=(Row)v.getTag();
            WorldMapDialog.showPin(activity,row.lat,row.lon,row.title.getText().toString());
        });
        root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=new LinearLayout(ui);root.addView(actions);
        actions.addView(button("Save remaining",v->save(false)),new LinearLayout.LayoutParams(0,dp(50),1));
        actions.addView(button("Export GPX",v->save(true)),new LinearLayout.LayoutParams(0,dp(50),1));
        DialogLifecycle.bind(activity,dialog,()->{
            main.removeCallbacksAndMessages(null);
            if(confirmation!=null)confirmation.dismiss();
        });
        dialog.setOnShowListener(d->{
            MapTheme.fullScreen(dialog);MapTheme.style(root);summary.setTextColor(MapTheme.muted());tick();
        });
    }

    private void tick(){
        if(!dialog.isShowing())return;
        WalkItinerary next=WalkItinerary.read(Control.engine);
        if(next==null||!current.walk.sameRoute(next.walk)){
            dialog.dismiss();return;
        }
        boolean changed=!current.sameLeg(next);
        current=next;
        String distance=RouteStart.distance(next.distance(next.size()-1));
        String state=next.interrupted?"Interrupted · ":next.speed==0?"Paused · ":"";
        String time=next.speed==0?"":" · ~"+RouteComparison.duration(next.distance(next.size()-1),next.speed);
        summary.setText(state+next.size()+(next.size()==1?" point":" points")+" · "+distance
            +(next.walk.looping?" to lap end":" left")+time);
        if(changed)notifyDataSetChanged();
        else for(int i=0;i<list.getChildCount();i++){
            Row row=(Row)list.getChildAt(i).getTag();
            row.updateTime(list.getFirstVisiblePosition()+i);
        }
        main.postDelayed(this::tick,1000);
    }

    private void save(boolean export){
        WalkItinerary snapshot=current;
        if(!snapshot.sameLeg(WalkItinerary.read(Control.engine))){changed();return;}
        if(snapshot.size()>GpxCodec.MAX_POINTS){
            Toast.makeText(activity,snapshot.limitMessage(),Toast.LENGTH_LONG).show();return;
        }
        String end=snapshot.walk.looping?" through the end of this lap":" through the finish";
        String action=export?"Export GPX":"Save route";
        confirmation=new AlertDialog.Builder(ui).setTitle(action+"?")
            .setMessage("Include "+snapshot.size()+(snapshot.size()==1?" point":" points")+" from “"+snapshot.title(0)+"”"
                +end+". The copy follows this order once."
                +(export?" Opening the file picker may pause your walk.":" The original route stays in your library."))
            .setNegativeButton("Back",null).setPositiveButton(action,(d,w)->{
                if(!dialog.isShowing())return;
                if(!snapshot.sameLeg(WalkItinerary.read(Control.engine))){changed();return;}
                GpxRoute route=snapshot.remaining();
                if(export)GpxRouteDialog.exportRoute(activity,()->route);
                else GpxRouteDialog.saveRoute(activity,()->route);
            }).create();
        DialogLifecycle.bind(activity,confirmation,null);
        confirmation.setOnShowListener(d->MapTheme.styleButtons(confirmation));confirmation.show();
    }

    private void changed(){Toast.makeText(activity,"The walk changed. Check the remaining stops again.",Toast.LENGTH_SHORT).show();}
    public int getCount(){return current.size();}
    public String getItem(int i){return current.title(i);}
    public long getItemId(int i){return i;}
    public View getView(int i,View recycled,ViewGroup parent){
        Row row=recycled==null?new Row():(Row)recycled.getTag();
        row.lat=current.lat(i);row.lon=current.lon(i);
        row.title.setText(current.title(i));
        row.detail.setText((i==0?"Next · ":"")+current.detail(i));
        row.detail.setTextColor(i==0?MapTheme.accent():MapTheme.muted());
        row.updateTime(i);
        return row.body;
    }
    private final class Row {
        final LinearLayout body=new LinearLayout(ui);
        final TextView title=SettingsUi.text(ui,"",15,MapTheme.ink());
        final TextView detail=SettingsUi.caption(ui,"");
        final TextView distance=SettingsUi.text(ui,"",14,MapTheme.ink());
        final TextView time=SettingsUi.caption(ui,"");
        double lat,lon;
        Row(){
            body.setTag(this);body.setGravity(Gravity.CENTER_VERTICAL);body.setMinimumHeight(dp(64));
            body.setPadding(dp(4),dp(9),dp(8),dp(9));
            LinearLayout left=new LinearLayout(ui);left.setOrientation(LinearLayout.VERTICAL);
            title.setTypeface(SettingsUi.medium());left.addView(title);left.addView(detail);
            body.addView(left,new LinearLayout.LayoutParams(0,-2,1));
            LinearLayout right=new LinearLayout(ui);right.setOrientation(LinearLayout.VERTICAL);
            right.setPadding(dp(8),0,0,0);right.setGravity(Gravity.END);right.addView(distance);right.addView(time);
            body.addView(right);
        }
        void updateTime(int i){
            double meters=current.distance(i);
            distance.setText(RouteStart.distance(meters));
            time.setText(current.speed==0?"Paused":"~"+RouteComparison.duration(meters,current.speed));
        }
    }
    private Button button(String text,View.OnClickListener click){
        Button b=new Button(ui);b.setAllCaps(false);b.setText(text);b.setTextSize(14);
        b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(3),0,dp(3),0);
        b.setOnClickListener(click);return b;
    }
    private int dp(int v){return MapTheme.dp(ui,v);}
}
