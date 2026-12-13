package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import org.json.JSONObject;

final class DefenderPanel {
    private static final long READ_INTERVAL=60_000L;
    private final Activity activity;
    private final Context ui;
    private final LiveFeedIcons icons;
    private final LinearLayout body,rows;
    private final TextView status,total;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayList<Runnable> clocks=new ArrayList<>();
    private final long install;
    private final GymRequestDialog requests;
    private JSONObject shown;
    private long nextRead;
    private boolean waitingForMap;

    static void show(Activity activity){
        if(activity==null||activity.isFinishing()||activity.isDestroyed())return;
        new DefenderPanel(activity).open();
    }
    private DefenderPanel(Activity a){
        activity=a;ui=MapTheme.wrap(a);icons=new LiveFeedIcons(a);
        long installed=Long.MAX_VALUE;
        try{installed=a.getPackageManager().getPackageInfo(a.getPackageName(),0).firstInstallTime;}
        catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
        install=installed;
        body=column(ui);int pad=MapTheme.dp(ui,16);body.setPadding(pad,pad,pad,pad);
        requests=new GymRequestDialog(a,ui,install);
        button(body,"Received battle requests",()->requests.open(false));
        button(body,"My cancellation codes",()->requests.open(true));
        status=text(body);rows=column(ui);body.addView(rows);total=text(body);
    }
    private void open(){
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("My gym defenders").setView(scroll).setPositiveButton("Done",null).create();
        DialogLifecycle.bind(activity,dialog,()->handler.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d->{MapTheme.style(body);MapTheme.styleButtons(dialog);handler.post(tick);});dialog.show();
    }
    private final Runnable tick=new Runnable(){public void run(){
        try{
            long elapsed=SystemClock.elapsedRealtime();
            if(elapsed>=nextRead){
                if(!waitingForMap){Control.leaseMapPoi();waitingForMap=true;nextRead=elapsed+2_000L;}
                else try{OneShotAutomation.readDefenders();waitingForMap=false;nextRead=elapsed+READ_INTERVAL;}
                catch(IllegalStateException busy){nextRead=elapsed+5_000L;status.setText("Showing saved defenders. "+busy.getMessage());}
            }
            if(OneShotAutomation.remoteFeedRunning()||nextRead-elapsed>5_000L)status.setText(OneShotAutomation.remoteFeedStatus());
            JSONObject current=DefenderStore.snapshot(activity);
            if(current!=shown){shown=current;bindRows();}
            for(Runnable clock:clocks)clock.run();
        }catch(Exception error){status.setText("Could not read defender inventory.");}
        handler.postDelayed(this,1000);
    }};
    static LinearLayout column(Context c){LinearLayout v=new LinearLayout(c);v.setOrientation(LinearLayout.VERTICAL);return v;}
    static TextView text(LinearLayout v){TextView t=new TextView(v.getContext());v.addView(t);return t;}
    static void button(LinearLayout v,String label,Runnable action){
        Button b=new Button(v.getContext());b.setAllCaps(false);b.setText(label);v.addView(b);b.setOnClickListener(w->action.run());
    }
    private static String species(JSONObject row){int dex=row.optInt("species");return ShundoSniper.speciesName(dex,"#"+dex);}
    private static String gym(JSONObject row){String n=row.optString("name");return n.isEmpty()?row.optString("gym"):n;}
    private void bindRows() throws Exception {
        rows.removeAllViews();clocks.clear();
        if(shown.length()==0)text(rows).setText("No defenders recorded.");
        for(Iterator<String> it=shown.keys();it.hasNext();){
            String id=it.next();JSONObject row=shown.getJSONObject(id);
            LinearLayout line=new LinearLayout(ui);rows.addView(line);
            Bitmap png=icons.pokemon(row.getInt("species"));
            if(png!=null){
                ImageView image=new ImageView(ui);image.setImageBitmap(png);
                int size=MapTheme.dp(ui,48);line.addView(image,size,size);
            }
            LinearLayout info=column(ui);line.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            text(info).setText(species(row)+" · "+gym(row));
            if(!row.optString("name").isEmpty())text(info).setText(row.optString("gym"));
            long at=row.optLong("at");
            if(at>0&&at>=install)text(info).setText("Placed "+new Date(at));
            TextView clock=text(info);
            clocks.add(()->clock.setText(DefenderStore.timer(row,install,System.currentTimeMillis())));
            if(CooldownState.valid(row.optDouble("lat"),row.optDouble("lon")))
                button(info,"Share battle request",()->requests.share(id,row));
            else text(info).setText("Sharing available when gym coordinates are known.");
        }
        clocks.add(()->{
            long coins=DefenderStore.estimatedReturn(shown,install,System.currentTimeMillis());
            total.setText(shown.length()==0?"":"Estimated combined return today: "+coins
                +" coins from known ages, before any coins already received.");
        });
        MapTheme.style(rows);
    }
}
