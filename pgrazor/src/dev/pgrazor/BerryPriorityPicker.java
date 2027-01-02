package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.*;
import java.io.InputStream;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.Supplier;

/** Shared berry editor for encounters, Autopilot and Shiny Sniper. */
final class BerryPriorityPicker {
    static final int[] IDS={0,701,703,705,706,708};
    static final String[] NAMES={"Off","Razz Berry","Nanab Berry","Pinap Berry","Golden Razz Berry","Silver Pinap Berry"};
    /** The berries a picker offers, and where it reads and saves their ordered list. */
    static final class Source {
        final String title;final int[] ids;final String[] names;
        private final Supplier<String> load;private final IntPredicate valid;private final IntConsumer select;
        Source(String title,int[] ids,String[] names,Supplier<String> load,IntPredicate valid,IntConsumer select){
            this.title=title;this.ids=ids;this.names=names;this.load=load;this.valid=valid;this.select=select;
        }
        Source(String title,String emptyLabel,Supplier<String> load,IntConsumer select){
            this(title,IDS,NAMES.clone(),load,BerryPriority::validVgpId,select);
            names[0]=emptyLabel;
        }
        static Source sniper(Supplier<String> load,IntConsumer select){
            int[] ids=new int[IDS.length+1];
            String[] names=new String[ids.length];
            names[0]="Default";
            ids[1]=BerryPriority.NONE_OPTION;
            names[1]="None";
            System.arraycopy(IDS,1,ids,2,IDS.length-1);
            System.arraycopy(NAMES,1,names,2,NAMES.length-1);
            return new Source("Shiny Sniper berries",ids,names,load,BerryPriority::validVgpId,select);
        }
        int[] priority(){
            String value=load.get();
            if(BerryPriority.SNIPER_NONE.equals(value))return new int[]{BerryPriority.NONE_OPTION};
            return BerryPriority.parse(value,valid);
        }
        String summary(){
            StringBuilder out=new StringBuilder();
            for(int id:priority())for(int i=1;i<ids.length;i++)if(ids[i]==id){
                if(out.length()>0)out.append(" \u2192 ");out.append(names[i]);break;
            }
            return out.length()==0?names[0]:out.toString();
        }
    }
    static final Source CATCH=new Source("Berry priority",IDS,NAMES,Control::berryPriority,BerryPriority::validId,Control::selectBerryPriority);
    private final Activity activity;
    private final Runnable changed;
    private final Source source;
    private final Bitmap[] icons;
    private AlertDialog picker;
    private LinearLayout[] rows;
    private TextView[] labels,ranks;
    private Context pickerContext;
    private final Handler handler=new Handler(Looper.getMainLooper());
    // Counts change while the picker is open (a throw uses a berry), so they are read again every second.
    private final Runnable poll=new Runnable(){public void run(){if(picker==null)return;Control.requestBerryCatalog();refresh();handler.postDelayed(this,1000);}};
    BerryPriorityPicker(Activity activity,Runnable changed){this(activity,changed,CATCH);}
    BerryPriorityPicker(Activity activity,Runnable changed,Source source){
        this.activity=activity;this.changed=changed;this.source=source;icons=new Bitmap[source.ids.length];
        // VGP+ Silver Pinap (708) uses the bundled Silver Pinap icon (berry-707.png). A berry without a bundled icon keeps an empty icon slot.
        for(int i=1;i<source.ids.length;i++)if(source.ids[i]>0)try(InputStream in=PgAssets.open(activity,"pgrazor/map-icons/berry-"+(source.ids[i]==708?707:source.ids[i])+".png")){icons[i]=BitmapFactory.decodeStream(in);}catch(Exception ignored){}
    }
    private int dp(float n){return Theme.dp(activity,n);}
    private int pickerDp(float n){return Theme.dp(pickerContext,n);}
    void close(){if(picker!=null)picker.dismiss();}
    static String summary(){return CATCH.summary();}
    void show(){show(Control.settingsScalePercent());}
    void showFromOverlay(){show(Control.uiScalePercent());}
    private void show(int percent){
        if(picker!=null||activity.isFinishing()||activity.isDestroyed())return;
        float scale=percent/100f;
        android.view.ContextThemeWrapper ui=new android.view.ContextThemeWrapper(activity,Control.darkTheme()?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert);
        android.content.res.Configuration density=new android.content.res.Configuration();
        density.densityDpi=Math.max(1,Math.round(activity.getResources().getDisplayMetrics().densityDpi*scale));
        ui.applyOverrideConfiguration(density);pickerContext=ui;
        LinearLayout body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(pickerDp(12),pickerDp(4),pickerDp(12),pickerDp(4));
        TextView help=new TextView(ui);help.setText("Choose up to 3. The next choice starts a new list.");help.setTextSize(12);help.setTextColor(Theme.ink());help.setPadding(pickerDp(6),0,pickerDp(6),pickerDp(8));body.addView(help);
        rows=new LinearLayout[source.ids.length];labels=new TextView[source.ids.length];ranks=new TextView[source.ids.length];
        for(int i=0;i<source.ids.length;i++){
            final int id=source.ids[i];LinearLayout row=new LinearLayout(ui);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(pickerDp(8),pickerDp(3),pickerDp(8),pickerDp(3));rows[i]=row;
            ImageView icon=new ImageView(ui);icon.setScaleType(ImageView.ScaleType.FIT_CENTER);if(icons[i]!=null)icon.setImageBitmap(icons[i]);
            row.addView(icon,new LinearLayout.LayoutParams(pickerDp(40),pickerDp(40)));
            TextView name=new TextView(ui);name.setTextSize(15);name.setPadding(pickerDp(8),0,0,0);labels[i]=name;row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            TextView rank=new TextView(ui);rank.setGravity(Gravity.CENTER);rank.setTextSize(18);rank.setTypeface(Typeface.DEFAULT_BOLD);ranks[i]=rank;row.addView(rank,new LinearLayout.LayoutParams(pickerDp(34),pickerDp(40)));
            body.addView(row,new LinearLayout.LayoutParams(-1,pickerDp(54)));
            row.setOnClickListener(v->{source.select.accept(id);refresh();changed.run();});
        }
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        picker=Theme.builder(ui).setTitle(source.title).setView(scroll).setPositiveButton("Done",null).create();
        DialogLifecycle.bind(activity,picker,()->{handler.removeCallbacks(poll);picker=null;rows=null;labels=null;ranks=null;pickerContext=null;});
        picker.show();
        int baseWidth=Math.min(dp(400),activity.getResources().getDisplayMetrics().widthPixels-dp(48));
        if(picker.getWindow()!=null)picker.getWindow().setLayout(Math.max(1,Math.round(baseWidth*scale)),android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        Theme.chrome(picker);poll.run();
    }
    void refresh(){
        if(picker==null||rows==null)return;
        int[] priority=source.priority();
        for(int i=0;i<source.ids.length;i++){
            int rank=0;for(int j=0;j<priority.length;j++)if(priority[j]==source.ids[i])rank=j+1;
            boolean selected=rank>0||(source.ids[i]==0&&priority.length==0);
            rows[i].setSelected(selected);
            if(source.ids[i]<=0)rank=0;
            labels[i].setText(source.names[i]+(source.ids[i]<=0?"":" ("+Math.max(0,Control.berryCount(source.ids[i]))+")"));
            labels[i].setTextColor(Theme.ink());ranks[i].setText(rank==0?"":String.valueOf(rank));ranks[i].setTextColor(Theme.accent());
            GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(pickerDp(10));bg.setColor(Theme.surface());if(selected)bg.setStroke(Math.max(1,pickerDp(1)),Theme.accent());rows[i].setBackground(bg);
            // No stock gating: priorities are retained and become usable when inventory replenishes.
            rows[i].setContentDescription(source.names[i]+(rank==0?"":", priority "+rank));
        }
    }
}
