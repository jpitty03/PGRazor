package dev.pgrazor;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Locale;

final class RouteOrderDialog {
    interface Selection { void accept(RouteDraft order,boolean walk); }
    private final Context ui;
    private final RouteComparison comparison;
    private final RouteDraft original;
    private final double speed;
    private final boolean walking;
    private final RadioButton[] choices;
    private final TextView detail;
    private final Sketch sketch;
    private AlertDialog dialog;
    private RouteDraft selected;

    RouteOrderDialog(Context ui,RouteComparison comparison,double speed,boolean walking){
        this.ui=ui;this.comparison=comparison;this.speed=speed;this.walking=walking;
        original=comparison.orders.get(0);
        choices=new RadioButton[comparison.orders.size()];
        detail=SettingsUi.caption(ui,"");
        sketch=new Sketch(ui,comparison);
    }

    AlertDialog create(Selection action){return create(action,true);}
    AlertDialog create(Selection action,boolean editable){
        android.content.res.Configuration config=ui.getResources().getConfiguration();
        boolean wide=config.screenWidthDp>=540&&config.screenWidthDp>config.screenHeightDp;
        ScrollView scroll=new ScrollView(ui);
        LinearLayout panel=new LinearLayout(ui);
        panel.setPadding(dp(16),dp(8),dp(16),dp(8));
        LinearLayout body=new LinearLayout(ui);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        LinearLayout preview=body;
        if(wide){
            preview=new LinearLayout(ui);
            preview.setOrientation(LinearLayout.VERTICAL);
            ScrollView side=new ScrollView(ui);
            side.addView(preview);
            side.setPadding(0,0,dp(12),0);
            panel.addView(side,new LinearLayout.LayoutParams(0,-2,1));
        }
        panel.addView(scroll,new LinearLayout.LayoutParams(0,-2,1));
        preview.addView(sketch,-1,dp(wide?84:116));
        for(int i=0;i<choices.length;i++){
            final int index=i;
            RadioButton row=new RadioButton(ui);
            RouteDraft order=comparison.orders.get(i);
            double distance=order.walkMeters(comparison.lat,comparison.lon);
            row.setText(comparison.labels.get(i)+"\n"+RouteStart.distance(distance)+"  ·  "+RouteComparison.duration(distance,speed));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setTextSize(14);row.setMinHeight(dp(54));
            row.setPadding(dp(6),dp(5),dp(4),dp(5));
            row.setButtonTintList(SettingsUi.choiceTint());
            row.setOnClickListener(v->select(index));
            choices[i]=row;
            body.addView(row,-1,-2);
        }
        detail.setPadding(dp(4),dp(8),dp(4),0);
        preview.addView(detail);
        String title=original.size()==1?"Walk to one stop":(choices.length==1?"Preview ":"Compare ")+original.size()+" stops";
        if(comparison.minutes>0)title=(original.size()-1)+(original.size()==2?" stop":" stops")+" + return";
        AlertDialog.Builder builder=new AlertDialog.Builder(ui).setTitle(title)
            .setView(panel).setNegativeButton("Cancel",null)
            .setPositiveButton("Walk in order",(d,i)->action.accept(selected,true));
        if(editable)builder.setNeutralButton("Apply",(d,i)->action.accept(selected,false));
        dialog=builder.create();
        return dialog;
    }

    void select(int index){
        selected=comparison.orders.get(index);
        for(int i=0;i<choices.length;i++){
            RadioButton row=choices[i];
            row.setChecked(i==index);
            row.setTextColor(i==index?MapTheme.accent():MapTheme.ink());
            row.setBackground(i==index?SettingsUi.accentPill(ui):SettingsUi.pressable(ui));
        }
        View apply=dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if(apply!=null)apply.setEnabled(selected!=original);
        double total=selected.walkMeters(comparison.lat,comparison.lon);
        double saving=original.walkMeters(comparison.lat,comparison.lon)-total;
        String delta=selected==original?comparison.labels.get(0):Math.abs(saving)<1?"About the same length":
            RouteStart.distance(Math.abs(saving))+(saving>0?" shorter":" longer");
        String text=delta+" · "+RouteStart.distance(total-selected.meters)+" to stop 1"
            +(selected.loop?" and one full lap ("+RouteStart.distance(selected.meters)+")": "")
            +".\n"+(speed>0?String.format(Locale.US,"Straight lines at %.1f km/h, excluding stops.",speed):"Walking is paused at 0 km/h.");
        if(comparison.minutes>0)text="Returns to your start. "+comparison.minutes+" min budget.\n"+text;
        if(walking)text+="\nWalking this order replaces the current walk.";
        detail.setText(text);
        sketch.show(selected);
        RadioButton choice=choices[index];
        choice.post(()->{
            if(choice.isChecked()&&choice.isAttachedToWindow())
                choice.requestRectangleOnScreen(new android.graphics.Rect(0,0,choice.getWidth(),choice.getHeight()),true);
        });
    }

    private int dp(int value){return MapTheme.dp(ui,value);}

    private static final class Sketch extends View {
        private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path=new Path();
        private final RouteBounds bounds;
        private final RouteComparison comparison;
        private final DashPathEffect approach;
        private final float unit;
        private final float[] x,y;
        private RouteDraft order;
        private double scale;

        Sketch(Context ui,RouteComparison comparison){
            super(ui);
            this.comparison=comparison;
            RouteDraft draft=comparison.orders.get(0);
            bounds=new RouteBounds(draft,comparison.lat,comparison.lon);
            unit=getResources().getDisplayMetrics().density;
            approach=new DashPathEffect(new float[]{5*unit,4*unit},0);
            x=new float[draft.size()];y=new float[draft.size()];
            setBackground(SettingsUi.fieldBackground(ui));
            ink.setStrokeJoin(Paint.Join.ROUND);ink.setStrokeCap(Paint.Cap.ROUND);
        }
        void show(RouteDraft draft){
            order=draft;
            setContentDescription("Route from your position to stop 1, "+draft.size()+" stops"+(draft.loop?", returning to stop 1":""));
            project();
        }
        protected void onSizeChanged(int w,int h,int oldW,int oldH){project();}
        private float px(double lon){return (float)(getWidth()/2.0+MapProjection.deltaX(MapProjection.x(lon),bounds.centerX)*scale);}
        private float py(double lat){return (float)(getHeight()/2.0+(MapProjection.y(lat)-bounds.centerY)*scale);}
        private void project(){
            if(order==null||getWidth()==0||getHeight()==0)return;
            int inset=MapTheme.dp(getContext(),32);
            scale=bounds.pixels(Math.max(1,getWidth()-inset),Math.max(1,getHeight()-inset));
            path.rewind();
            for(int i=0;i<x.length;i++){
                x[i]=px(order.lon(i));y[i]=py(order.lat(i));
                if(i==0)path.moveTo(x[i],y[i]);else path.lineTo(x[i],y[i]);
            }
            if(order.loop)path.close();
            invalidate();
        }
        protected void onDraw(Canvas canvas){
            if(order==null)return;
            float startX=px(comparison.lon),startY=py(comparison.lat);
            ink.setStyle(Paint.Style.STROKE);ink.setStrokeWidth(unit*2);
            ink.setColor(MapTheme.muted());ink.setPathEffect(approach);
            canvas.drawLine(startX,startY,x[0],y[0],ink);
            ink.setPathEffect(null);ink.setColor(MapTheme.accent());ink.setStrokeWidth(unit*2.5f);
            canvas.drawPath(path,ink);
            ink.setStyle(Paint.Style.FILL);
            if(x.length<=60)for(int i=1;i<x.length;i++)canvas.drawCircle(x[i],y[i],unit*3,ink);
            ink.setColor(0xff3280df);canvas.drawCircle(startX,startY,5*unit,ink);
            int last=x.length-1;
            if(!order.loop){
                ink.setColor(SettingsUi.warn());
                canvas.drawRect(x[last]-4*unit,y[last]-4*unit,x[last]+4*unit,y[last]+4*unit,ink);
            }
            ink.setColor(SettingsUi.accentFill());canvas.drawCircle(x[0],y[0],10*unit,ink);
            ink.setColor(0xffffffff);ink.setTextSize(12*unit);ink.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("1",x[0],y[0]+4*unit,ink);
        }
    }
}
