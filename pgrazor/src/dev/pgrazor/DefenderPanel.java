package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import org.json.JSONArray;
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
        button(body,"Received battle requests",this::requests);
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
    private static LinearLayout column(Context c){LinearLayout v=new LinearLayout(c);v.setOrientation(LinearLayout.VERTICAL);return v;}
    private static TextView text(LinearLayout v){TextView t=new TextView(v.getContext());v.addView(t);return t;}
    private static void button(LinearLayout v,String label,Runnable action){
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
                button(info,"Share battle request",()->share(id,row));
            else text(info).setText("Sharing available when gym coordinates are known.");
        }
        clocks.add(()->{
            long coins=DefenderStore.estimatedReturn(shown,install,System.currentTimeMillis());
            total.setText(shown.length()==0?"":"Estimated combined return today: "+coins
                +" coins from known ages, before any coins already received.");
        });
        MapTheme.style(rows);
    }
    private void share(String id,JSONObject row){
        try{
            GymBattleRequest r=DefenderStore.request(activity,id,install,System.currentTimeMillis());
            String message="Gym battle request: "+species(row)+" at "+gym(row)+"\nTime defending when shared: "
                +DefenderStore.age(r.placed,install,r.reported)+"\nhttps://maps.google.com/?q="+r.lat+","+r.lon+"\n"+r.code();
            Intent intent=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,message);
            activity.startActivity(Intent.createChooser(intent,"Share gym battle request"));
        }catch(IllegalArgumentException stale){Toast.makeText(activity,stale.getMessage(),Toast.LENGTH_SHORT).show();}
        catch(Exception unavailable){Toast.makeText(activity,"Could not share this gym request.",Toast.LENGTH_SHORT).show();}
    }
    private void requests(){
        LinearLayout pane=column(ui);int pad=MapTheme.dp(ui,16);pane.setPadding(pad,pad,pad,pad);
        SharedPreferences prefs=AccountProfiles.preferences(activity,"gym-battle-requests");
        EditText input=new EditText(ui);input.setHint("Paste a shared PGRazor gym request");pane.addView(input);
        final double[] radius={5};
        TextView report=new TextView(ui),list=new TextView(ui);
        Runnable render=()->{
            try{
                JSONArray old=new JSONArray(prefs.getString("rows","[]"));
                JSONArray records=GymBattleRequest.update(old,null,System.currentTimeMillis());
                if(records.length()!=old.length())prefs.edit().putString("rows",records.toString()).apply();
                boolean located=Control.locationKnown();
                if(!located&&radius[0]>0){list.setText("Waiting for location. Choose All to see received requests.");return;}
                StringBuilder result=new StringBuilder();
                for(int i=0;i<records.length();i++){
                    JSONObject r=records.getJSONObject(i);
                    double lat=Control.currentLatitude(),lon=Control.currentLongitude();
                    if(radius[0]>0&&!GymBattleRequest.within(r,lat,lon,radius[0]))continue;
                    if(result.length()>0)result.append("\n\n");
                    result.append(gym(r)).append(" · ").append(species(r));
                    if(located)result.append(String.format(Locale.US," · %.1f km",CooldownState.distance(lat,lon,r.getDouble("lat"),r.getDouble("lon"))));
                    result.append("\n").append(r.getDouble("lat")).append(", ").append(r.getDouble("lon"))
                        .append("\nDefending when shared: ").append(DefenderStore.age(r.getLong("at"),1,r.getLong("reported")))
                        .append("\nReported ").append(new Date(r.getLong("reported")));
                }
                list.setText(result.length()==0?"No received requests in this area.":result.toString());
            }catch(Exception e){report.setText("Could not read saved requests.");}
        };
        button(pane,"Add request",()->{
            try{
                long now=System.currentTimeMillis();GymBattleRequest r=GymBattleRequest.parse(input.getText().toString(),now);
                JSONArray updated=GymBattleRequest.update(new JSONArray(prefs.getString("rows","[]")),r,now);
                prefs.edit().putString("rows",updated.toString()).apply();input.setText("");report.setText("Request saved for up to 24 hours.");render.run();
            }catch(Exception e){report.setText("Invalid or expired gym request.");}
        });
        pane.addView(report);
        String[] choices={"1 km","5 km","20 km","All"};double[] distances={1,5,20,0};
        android.widget.Spinner filter=new android.widget.Spinner(ui);
        filter.setAdapter(new android.widget.ArrayAdapter<>(ui,android.R.layout.simple_spinner_dropdown_item,choices));
        filter.setSelection(1);pane.addView(filter);
        filter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            public void onItemSelected(android.widget.AdapterView<?> p,android.view.View v,int i,long id){radius[0]=distances[i];render.run();}
            public void onNothingSelected(android.widget.AdapterView<?> p){}
        });
        pane.addView(list);list.setTextIsSelectable(true);render.run();
        ScrollView scroll=new ScrollView(ui);scroll.addView(pane);
        AlertDialog d=new AlertDialog.Builder(ui).setTitle("Received battle requests").setView(scroll).setPositiveButton("Done",null).create();
        DialogLifecycle.bind(activity,d,null);d.setOnShowListener(x->{MapTheme.style(pane);MapTheme.styleButtons(d);});d.show();
    }
}
