package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Iterator;
import org.json.JSONObject;

final class DefenderPanel {
    private final Context ui;
    private final GymRequestDialog requests;
    private final LiveFeedIcons icons;
    private final LinearLayout rows;
    private final TextView status;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final ArrayList<Runnable> clocks=new ArrayList<>();
    private final long install;
    private Button refresh;
    private DefenderStore store;
    private JSONObject shown;
    private String warning="";

    static void show(Activity activity){
        if(activity!=null&&!activity.isFinishing()&&!activity.isDestroyed())new DefenderPanel(activity);
    }
    private DefenderPanel(Activity a){
        ui=MapTheme.wrap(a);icons=new LiveFeedIcons(a);
        long installed=Long.MAX_VALUE;
        try{installed=a.getPackageManager().getPackageInfo(a.getPackageName(),0).firstInstallTime;}
        catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
        install=installed;
        LinearLayout body=column(ui);int pad=MapTheme.dp(ui,20);body.setPadding(pad,pad,pad,0);
        requests=new GymRequestDialog(a,ui,install);
        status=text(body);rows=column(ui);body.addView(rows);
        TextView hint=text(body);hint.setPadding(0,pad/2,0,pad);
        hint.setText("Estimates assume a return now. Earlier payouts count toward the daily 50 across all gyms.");
        button(body,"Received battle requests",()->requests.open(false));
        button(body,"My cancellation codes",()->requests.open(true));
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(ui).setTitle("My gym defenders").setView(scroll)
            .setNeutralButton("Refresh",null).setPositiveButton("Done",null).create();
        DialogLifecycle.bind(a,dialog,()->handler.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d->{
            MapTheme.style(body);MapTheme.styleButtons(dialog);
            refresh=dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            refresh.setOnClickListener(v->read());
            read();
        });
        dialog.show();
    }
    private void read(){
        warning="";
        try{
            store=DefenderStore.open(ui);
            if(!OneShotAutomation.readingDefenders())OneShotAutomation.readDefenders();
        }catch(IllegalStateException busy){warning=store==null?busy.getMessage():"Showing saved defenders. "+busy.getMessage();}
        handler.removeCallbacks(tick);tick.run();
    }
    private final Runnable tick=new Runnable(){public void run(){
        refresh.setEnabled(!OneShotAutomation.readingDefenders());
        String message=warning.isEmpty()?OneShotAutomation.defenderStatus():warning;
        if(!message.contentEquals(status.getText()))status.setText(message);
        if(store!=null){
            JSONObject current=store.rows();
            if(current!=shown){shown=current;bindRows();}
            for(Runnable clock:clocks)clock.run();
        }
        handler.postDelayed(this,1000);
    }};
    static LinearLayout column(Context c){LinearLayout v=new LinearLayout(c);v.setOrientation(LinearLayout.VERTICAL);return v;}
    static TextView text(LinearLayout v){TextView t=new TextView(v.getContext());v.addView(t);return t;}
    static void button(LinearLayout v,String label,Runnable action){
        Button b=new Button(v.getContext());b.setAllCaps(false);b.setText(label);v.addView(b);b.setOnClickListener(w->action.run());
    }
    private void bindRows(){
        rows.removeAllViews();clocks.clear();
        if(shown.length()==0)text(rows).setText("No defenders recorded.");
        int pad=MapTheme.dp(ui,8),size=MapTheme.dp(ui,44);
        for(Iterator<String> it=shown.keys();it.hasNext();){
            String id=it.next();JSONObject row=shown.optJSONObject(id);if(row==null)continue;
            LinearLayout line=new LinearLayout(ui);line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(0,pad,0,pad);rows.addView(line);
            int dex=row.optInt("species");
            Bitmap png=icons.pokemon(dex);
            if(png!=null){
                ImageView image=new ImageView(ui);image.setImageBitmap(png);
                line.addView(image,size,size);
            }
            LinearLayout info=column(ui);if(png!=null)info.setPadding(pad,0,0,0);
            line.addView(info,new LinearLayout.LayoutParams(0,-2,1));
            String name=row.optString("name");
            TextView title=text(info);title.setTypeface(null,android.graphics.Typeface.BOLD);
            title.setText(ShundoSniper.speciesName(dex,"#"+dex)+" · "+(name.isEmpty()?"Unknown gym":name));
            TextView clock=text(info);clock.setTypeface(android.graphics.Typeface.MONOSPACE);
            TextView progress=text(info);progress.setTextSize(13);
            long placed=row.optLong("at");
            clocks.add(()->{
                long now=System.currentTimeMillis();
                clock.setText(DefenderStore.timer(row,install,now));
                String next=DefenderStore.nextCoin(placed,install,now);
                if(!next.contentEquals(progress.getText()))progress.setText(next);
                progress.setVisibility(next.isEmpty()?View.GONE:View.VISIBLE);
            });
            if(CooldownState.valid(row.optDouble("lat"),row.optDouble("lon")))
                button(info,"Share battle request",()->requests.share(id,row));
            else text(info).setText("Sharing needs the gym location. Refresh when it’s on the map.");
        }
        MapTheme.style(rows);
    }
}
