package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.widget.*;
import java.util.Locale;
import org.json.JSONObject;

final class OverlayOptions {
    static final String[] names={"All overlays","Menu","Joystick","Cooldown","Local time","Autopilot","Activity","Target","Map catch","Transfer","Routes","Gym feed","Gym status","Scanner","Nearby","Shiny count","Shiny marker","Encounters","PokéStops","Black screen button","Buddy","Automation","Catch chance","Rewards","Walk banner","Restart timer","Berry","Quick menu"};
    static int revision;
    static SharedPreferences prefs(Activity a){return a.getSharedPreferences("display-options",0);}
    static int size(Activity a,int i){
        SharedPreferences p=prefs(a);
        return p.getInt("size"+i,p.getInt("size0",100));
    }
    static void show(Activity a,Runnable refresh){
        LinearLayout list=new LinearLayout(Theme.wrap(a));list.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll=new ScrollView(list.getContext());scroll.addView(list);
        SharedPreferences p=prefs(a);
        AlertDialog d=new AlertDialog.Builder(list.getContext()).setTitle("Overlay size").setView(scroll).setPositiveButton("Done",null).create();
        Runnable redraw=new Runnable(){public void run(){
            list.removeAllViews();
            for(int j=0;j<names.length;j++){
                final int i=j;
                TextView title=new TextView(list.getContext());
                list.addView(title);
                SeekBar bar=new SeekBar(list.getContext());list.addView(bar);
                bar.setMax(45);bar.setProgress((size(a,i)-75)/5);
                Runnable update=()->title.setText(names[i]+"   "+size(a,i)+"%"+(i>0&&!p.contains("size"+i)?"  · inherited":""));
                update.run();
                bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                    public void onStartTrackingTouch(SeekBar b){}
                    public void onStopTrackingTouch(SeekBar b){if(i==0)list.post(thisRedraw());}
                    private Runnable thisRedraw(){return (Runnable)list.getTag();}
                    public void onProgressChanged(SeekBar b,int value,boolean user){
                        if(user){p.edit().putInt("size"+i,75+5*value).apply();revision++;update.run();refresh.run();}
                    }
                });
                if(i>0)title.setOnClickListener(v->{p.edit().remove("size"+i).apply();revision++;run();refresh.run();});
            }
        }};
        list.setTag(redraw);redraw.run();
        d.setButton(AlertDialog.BUTTON_NEUTRAL,"Reset all",(dialog,which)->{
            SharedPreferences.Editor e=p.edit();for(int i=0;i<names.length;i++)e.remove("size"+i);
            e.apply();revision++;refresh.run();
        });
        DialogLifecycle.bind(a,d,null);d.show();Theme.chrome(d);
    }

    private static long nextCheck,lastSave,idleSince;
    private static boolean launching;
    static long interval(Activity a){return prefs(a).getInt("hours",2)*3600000L;}
    static void schedule(Activity a,boolean enabled){
        prefs(a).edit().putBoolean("restart",enabled).putLong("due",System.currentTimeMillis()+interval(a)).remove("handoff").apply();
    }
    static String restartText(Activity a){
        SharedPreferences p=prefs(a);
        if(!p.getBoolean("restart",false)||!p.getBoolean("timer",false))return "";
        long due=p.getLong("due",0);
        return due<=System.currentTimeMillis()?"\nRestart pending · waiting for idle":"\nRestart ~"+SpinCooldownController.formatTime(due);
    }
    static void tick(Activity a,boolean menu,ScreenBlankOverlay screen){
        long now=System.currentTimeMillis();
        if(launching||now<nextCheck)return;
        nextCheck=now+1000;
        SharedPreferences p=prefs(a);
        if(!p.getBoolean("restart",false)||!Control.foregroundActive())return;
        String id=AccountProfiles.currentId();
        if(!AccountProfiles.matchesAutomationIdentity(id)||!Control.automationReady()||MultiAccount.running()||!Control.vgpMapVisible())return;
        try{
            String handoff=p.getString("handoff","");
            if(!handoff.isEmpty()){
                JSONObject state=new JSONObject(handoff);
                if(!id.equals(state.getString("id"))||now-state.getLong("at")>300000){
                    p.edit().remove("handoff").apply();return;
                }
                if(SessionStats.latestTime()<state.getLong("at")||SpinCooldownCoordinator.busy())return;
                if(Control.spinArmed()||Control.engine.walking){p.edit().remove("handoff").apply();return;}
                if(!p.edit().remove("handoff").commit())return;
                boolean manager=state.optBoolean("manager")&&state.getBoolean("armed");
                SpinCooldownPreferences expected=manager?SpinCooldownController.draft():SpinCooldownController.autopilotSettings();
                if(state.getString("plan").equals(expected.key())){
                    if(manager)SpinCooldownController.beginManager();
                    SpinCooldownCoordinator.restore(state);
                    if(!manager&&state.getBoolean("armed"))Control.setVgpEnabled(true);
                    if(state.getBoolean("blank")){ScreenBlankOverlay.restored=state;Control.setScreenBlankActive(true);}
                }
                return;
            }
            boolean due=now>=p.getLong("due",Long.MAX_VALUE);
            boolean idle=!menu&&!Control.engine.walking&&!SpinCooldownCoordinator.busy()&&!SpinCooldownCoordinator.paused
                &&!Control.catchScreenVisible()&&!Control.vgpTargetVisible()&&!Control.autopilotOn()
                &&(!Control.spinArmed()||SpinCooldownCoordinator.atRest());
            if(!idle)idleSince=0;
            else if(idleSince==0)idleSince=now;
            idle=idle&&now-idleSince>=10000;
            if(now-lastSave<60000&&!(due&&idle))return;
            JSONObject state=SpinCooldownCoordinator.checkpoint();
            state.put("id",id).put("at",now).put("armed",Control.spinArmed()).put("blank",Control.screenBlankActive())
                .put("manager",SpinCooldownController.managing()).put("plan",SpinCooldownController.preferences().key());
            if(screen!=null)screen.saveBaseline(state);
            lastSave=now;
            if(!due||!idle){p.edit().putString("checkpoint",state.toString()).apply();return;}
            SessionStats.flush();Control.saveState();Control.flushSettings(2500);
            if(!p.edit().putString("checkpoint",state.toString()).putString("handoff",state.toString()).putLong("due",now+interval(a)).commit())return;
            launching=AccountRestartActivity.launch(a,false);
            if(!launching)p.edit().remove("handoff").apply();
        }catch(Exception error){
            p.edit().remove("handoff").apply();nextCheck=now+60000;
            Control.event("restart","Checkpoint failed · "+error.getClass().getSimpleName());
        }
    }
}
