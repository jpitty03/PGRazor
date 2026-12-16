package dev.pgrazor;

import static dev.pgrazor.DefenderPanel.button;
import static dev.pgrazor.DefenderPanel.column;
import static dev.pgrazor.DefenderPanel.text;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.text.DateFormat;
import java.util.Locale;
import java.util.Objects;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class GymRequestDialog {
    private final Activity activity;
    private final Context ui;
    private final long install;
    private final String profile=AccountProfiles.currentId();
    private final SharedPreferences prefs;

    GymRequestDialog(Activity activity,Context ui,long install){
        this.activity=activity;this.ui=ui;this.install=install;
        prefs=AccountProfiles.preferences(activity,"gym-battle-requests");
    }

    private void checkProfile(){
        if(!Objects.equals(profile,AccountProfiles.currentId()))throw new IllegalArgumentException("Account changed. Reopen My gym defenders.");
    }
    private GymRequestBook read(long now) throws JSONException {
        checkProfile();
        return new GymRequestBook(prefs.getString("rows","[]"),prefs.getString("outgoing","[]"),prefs.getString("hidden","{}"),now);
    }
    private void save(GymRequestBook book){
        checkProfile();
        prefs.edit().putString("rows",book.received.toString()).putString("outgoing",book.outgoing.toString())
            .putString("hidden",book.hidden.toString()).apply();
    }
    private LinearLayout pane(){
        LinearLayout pane=column(ui);int pad=MapTheme.dp(ui,16);pane.setPadding(pad,pad,pad,pad);return pane;
    }
    private Spinner choices(LinearLayout pane,String[] names,int index){
        Spinner picker=new Spinner(ui);
        picker.setAdapter(new ArrayAdapter<>(ui,android.R.layout.simple_spinner_dropdown_item,names));
        picker.setMinimumHeight(MapTheme.dp(ui,48));picker.setSelection(index);pane.addView(picker);
        return picker;
    }
    private AlertDialog show(String title,LinearLayout pane,String done,Runnable cleanup){
        ScrollView scroll=new ScrollView(ui);scroll.addView(pane);
        AlertDialog d=new AlertDialog.Builder(ui).setTitle(title).setView(scroll).setNegativeButton(done,null).create();
        DialogLifecycle.bind(activity,d,cleanup);
        d.setOnShowListener(x->{MapTheme.style(pane);MapTheme.styleButtons(d);});d.show();return d;
    }
    private static String title(String name,int species){
        return ShundoSniper.speciesName(species,"#"+species)+" · "+(name.trim().isEmpty()?"Unnamed gym":name);
    }
    private static String when(long time){
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.LONG).format(time);
    }
    private static String reference(String key){return "Request "+key.substring(0,8);}
    private TextView section(LinearLayout pane,String value){
        TextView label=text(pane);int gap=MapTheme.dp(ui,12);
        label.setPadding(0,gap,0,gap/2);label.setText(value);label.setLineSpacing(MapTheme.dp(ui,2),1);
        return label;
    }
    private static String details(GymBattleRequest r,boolean age,boolean distance){
        String result=title(r.name,r.species)+"\n"+r.lat+", "+r.lon;
        if(distance&&Control.locationKnown())
            result+=String.format(Locale.US," · %.1f km",CooldownState.distance(Control.currentLatitude(),Control.currentLongitude(),r.lat,r.lon));
        result+="\nReported "+when(r.reported);
        if(age&&r.placed>0)result+="\nPlaced "+when(r.placed)+"\nDefending at report: "+DefenderStore.age(r.placed,1,r.reported);
        if(!r.key.isEmpty())result+="\n"+reference(r.key);
        return result;
    }
    private static String received(GymBattleRequest r){
        return details(r,true,true)+(r.placed==0?"\nPlacement time unknown":"")+"\nExpires "+when(r.expires);
    }
    private void send(String title,String message){
        checkProfile();
        Intent intent=new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,message);
        activity.startActivity(Intent.createChooser(intent,title));
    }
    private void warn(String message){Toast.makeText(activity,message,Toast.LENGTH_LONG).show();}

    void share(String id,JSONObject row){
        try{
            checkProfile();
            long now=System.currentTimeMillis();
            GymBattleRequest preview=DefenderStore.request(activity,id,install,now);
            if(!preview.same(GymBattleRequest.create(row,install,now)))throw new IllegalArgumentException("Defender changed. Reopen this gym.");
            LinearLayout pane=pane();
            text(pane).setText("Anyone with this message can see and forward the gym’s exact location. The code omits your account and gym ID.");
            TextView report=section(pane,details(preview,false,false));
            CheckBox age=new CheckBox(ui);
            if(preview.placed>0){
                age.setText("Include placement time and duration");pane.addView(age);
                age.setOnCheckedChangeListener((v,on)->report.setText(details(preview,on,false)));
            }
            section(pane,"Valid from the report time for");
            long[] hours={1,8,24};
            Spinner expiry=choices(pane,new String[]{"1 hour","8 hours","24 hours"},0);
            section(pane,"To cancel, send the matching code from My cancellation codes. Recipients must paste it. Sent messages stay visible.");
            AlertDialog d=show("Review battle request",pane,"Back",null);
            button(pane,"Choose where to share",()->{
                try{
                    long time=System.currentTimeMillis();
                    checkProfile();
                    GymBattleRequest latest=DefenderStore.request(activity,id,install,time);
                    if(!preview.same(latest)||!preview.name.equals(latest.name)||preview.lat!=latest.lat||preview.lon!=latest.lon
                            ||preview.placed!=latest.placed||preview.reported>time){
                        d.dismiss();warn("Defender details changed. Review the request again.");return;
                    }
                    String cancel=GymBattleRequest.newCancellation();
                    GymBattleRequest r=preview.share(hours[expiry.getSelectedItemPosition()]*GymBattleRequest.HOUR,age.isChecked(),cancel);
                    String message="Gym battle request\n"+details(r,true,false)+"\nExpires "+when(r.expires)+"\n"+r.code();
                    GymRequestBook book=read(time);book.remember(r,cancel,time);save(book);
                    send("Share gym battle request",message);d.dismiss();
                }catch(IllegalArgumentException e){warn(e.getMessage());}
                catch(Exception e){warn("Could not share this gym request.");}
            });
            MapTheme.style(pane);
        }catch(IllegalArgumentException e){warn(e.getMessage());}
        catch(Exception e){warn("Could not read this defender.");}
    }

    void open(boolean outgoing){new ListPane(outgoing).open();}

    private final class ListPane {
        final boolean outgoing;
        final LinearLayout body=pane(),rows=column(ui);
        final TextView report=new TextView(ui);
        final Handler handler=new Handler(Looper.getMainLooper());
        final double[] radii={1,5,20,0};
        Spinner filter;
        EditText input;
        AlertDialog dialog;

        ListPane(boolean outgoing){this.outgoing=outgoing;}
        void open(){
            if(outgoing){
                text(body).setText("Codes are saved when you open the share sheet, even if you never send the request. Send the matching cancellation to the same people. They must paste it to remove the request.");
            }else{
                text(body).setText("Reports are unverified. Paste a request to preview it, or a cancellation to remove a matching request.");
                input=new EditText(ui);input.setHint("Request or cancellation");input.setMaxLines(3);
                input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(GymBattleRequest.MAX_TEXT+1)});body.addView(input);
                button(body,"Check code",this::check);
                filter=choices(body,new String[]{"1 km","5 km","20 km","All"},1);
            }
            body.addView(report);body.addView(rows);
            dialog=show(outgoing?"My cancellation codes":"Received battle requests",body,"Done",()->handler.removeCallbacksAndMessages(null));
            if(!outgoing)filter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
                public void onItemSelected(AdapterView<?> p,View v,int i,long id){render();}
                public void onNothingSelected(AdapterView<?> p){}
            });
            render();
        }
        void check(){
            try{
                String value=input.getText().toString();
                long now=System.currentTimeMillis();
                GymRequestBook book=read(now);
                if(GymBattleRequest.cancellationKey(value)!=null){
                    if(!book.cancel(value,now)){report.setText("No matching active request.");return;}
                    save(book);input.setText("");report.setText("Cancelled request removed.");render();return;
                }
                GymBattleRequest r=GymBattleRequest.parse(value,now);
                LinearLayout preview=pane();
                section(preview,received(r));
                AlertDialog d=show("Unverified gym request",preview,"Back",null);
                button(preview,"Save request",()->{
                    try{
                        long time=System.currentTimeMillis();
                        GymRequestBook current=read(time);
                        if(current.receive(r,time)){save(current);report.setText("Request saved.");}
                        else report.setText("Request already saved.");
                        input.setText("");
                    }catch(IllegalArgumentException e){report.setText(e.getMessage());}
                    catch(Exception e){report.setText("Could not save request.");}
                    d.dismiss();render();
                });
                MapTheme.style(preview);
            }catch(Exception e){report.setText("Invalid or expired code. Paste one complete message.");}
        }

        void render(){
            handler.removeCallbacksAndMessages(null);rows.removeAllViews();
            if(!dialog.isShowing())return;
            try{
                long now=System.currentTimeMillis(),next=Long.MAX_VALUE;
                GymRequestBook book=read(now);save(book);
                JSONArray list=outgoing?book.outgoing:book.received;
                double radius=outgoing?0:radii[filter.getSelectedItemPosition()];
                boolean waiting=radius>0&&!Control.locationKnown();
                for(int i=0;i<list.length();i++){
                    JSONObject row=list.getJSONObject(i);
                    if(outgoing){
                        next=Math.min(next,row.getLong("until"));
                        outgoingRow(row);
                    }else{
                        GymBattleRequest r=GymBattleRequest.stored(row,now);
                        next=Math.min(next,r.expires);
                        if(waiting||radius>0&&!GymBattleRequest.within(row,Control.currentLatitude(),Control.currentLongitude(),radius))continue;
                        section(rows,received(r)).setTextIsSelectable(true);
                        button(rows,"Remove request",()->remove(r));
                    }
                }
                if(rows.getChildCount()==0)text(rows).setText(outgoing?"No active codes.":waiting?
                    "Waiting for location. Choose All to see received requests.":"No received requests in this area.");
                if(next!=Long.MAX_VALUE)handler.postDelayed(this::render,Math.max(1,next-System.currentTimeMillis()));
            }catch(Exception e){rows.removeAllViews();report.setText("Could not read saved requests.");}
            MapTheme.style(rows);
        }
        void remove(GymBattleRequest r){
            try{
                long now=System.currentTimeMillis();GymRequestBook book=read(now);
                if(book.remove(r,now)){save(book);report.setText("Request removed.");}
                else report.setText("Request no longer active.");
            }catch(Exception e){report.setText("Could not remove request.");}
            render();
        }
        void outgoingRow(JSONObject row) throws JSONException {
            String name=title(row.getString("name"),row.getInt("species"));
            long end=row.getLong("until");
            String code=row.getString("cancel");
            String ref=reference(GymBattleRequest.cancellationKey(code));
            section(rows,name+"\n"+ref+"\nReported "+when(row.getLong("reported"))+"\nExpires "+when(end));
            button(rows,"Share cancellation",()->{
                if(System.currentTimeMillis()>=end){render();return;}
                try{send("Share cancellation",ref+" cancelled. Paste this code in Received battle requests.\n"+code);}
                catch(Exception e){report.setText("Could not share the cancellation.");}
            });
        }
    }
}
