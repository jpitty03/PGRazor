package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class HuntDialog {
    private final Activity activity;
    private final Context ui;
    private final NearbyFeeds feeds;
    private final List<AlertDialog> children;
    private final String profile=AccountProfiles.currentId();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Map<Integer,CheckBox> rules=new LinkedHashMap<>();
    private final LinearLayout body;
    private CheckBox focus,automatic,oneEach;
    private SmartHunt.Travel mode=SmartHunt.travel();
    static void show(Activity activity){
        NearbyFeeds feeds=NearbyFeeds.get(activity);
        feeds.reloadTargets();
        new HuntDialog(activity,Theme.wrap(activity),feeds).show();
    }
    private TextView status;
    private Button browse;
    private AlertDialog dialog;
    private String targets=Control.nearbyTargets;

    private HuntDialog(Activity activity,Context ui,NearbyFeeds feeds){
        this.activity=activity;this.ui=ui;this.feeds=feeds;this.children=new java.util.ArrayList<>();
        body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18),dp(6),dp(18),dp(14));
    }

    void show(){
        boolean active=SmartHunt.running();
        automatic=check("Catch matches automatically",!SmartHunt.running()||SmartHunt.automatic());
        note("May spend Golden Razz Berries and Ultra Balls. Uncheck to monitor without moving or catching.");
        section("Travel for this run");
        RadioGroup choices=new RadioGroup(ui);
        body.addView(choices,-1,-2);
        String[] labels={"Stay here · "+Hunt.RANGE+" m","Walk to matches","Teleport to matches",
            "Walk up to "+(int)NearbyController.TELEPORT_METERS+" m, otherwise teleport"};
        for(SmartHunt.Travel option:SmartHunt.Travel.values()){
            RadioButton row=new RadioButton(ui);row.setId(View.generateViewId());
            row.setText(labels[option.ordinal()]);row.setMinHeight(dp(48));
            choices.addView(row,-1,-2);
            if(mode==option)choices.check(row.getId());
            row.setOnClickListener(v->mode=option);
        }
        choices.setVisibility(automatic.isChecked()?View.VISIBLE:View.GONE);
        automatic.setOnCheckedChangeListener((v,on)->choices.setVisibility(on?View.VISIBLE:View.GONE));
        note("Nearby feeds receive your map location for travel, monitoring and alerts. Travel searches within 2 km of your start. It skips unreachable spawns, waits for cooldown and continues after each encounter. Shiny status is checked after arrival. Stop ends travel.");

        if(!SniperAccess.signedIn(activity)){
            Button login=button("Discord sign-in for automatic catching");
            login.setOnClickListener(v->SniperAccess.signIn(activity));body.addView(login,-1,-2);
            note("Signing in also links your Discord name on the Live map.");
        }
        section("Targets");
        focus=check("Only saved targets",feeds.focused());
        oneEach=check("Stop after one matching catch per target species",SmartHunt.collecting());
        Button edit=button("Choose species");
        body.addView(edit,-1,-2);
        edit.setOnClickListener(v->PokemonSpeciesDialog.show(activity,"Hunt targets","species",Control.NEARBY_TARGET_LIMIT,
            ()->targets,value->targets=value,()->{focus.setChecked(!targets.isEmpty());targetLabel();},
            "All species",d->NearbyDetails.track(children,d)));
        targetLabel();
        section("Collection");
        status=SettingsUi.caption(ui,"");body.addView(status);
        LinearLayout buttons=new LinearLayout(ui);
        Button scan=button("Read storage");browse=button("View collection");
        buttons.addView(scan,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.setMarginStart(dp(8));
        buttons.addView(browse,lp);body.addView(buttons);
        scan.setOnClickListener(v->{if(sameProfile()){PokemonDumpSettings.scan(activity);refresh();}});
        browse.setOnClickListener(v->{
            Hunt.Inventory bag=PokemonDumpSettings.inventory();
            if(bag!=null&&sameProfile())CollectionDialog.show(ui,feeds,children,bag,targets);
        });
        note("Read storage for a local snapshot. No files are exported. Read again after catching or transferring.");
        rule(Hunt.MISSING,"Species absent from storage");
        rule(Hunt.MISSING_SHINY,"No shiny of this species in storage");
        rule(Hunt.UPGRADE,"Better IVs than my best of this species");
        section("Match all selected conditions");
        rule(Hunt.DUST,"Bonus Stardust species");
        rule(Hunt.PERFECT,"Perfect IVs · 15/15/15");
        rule(Hunt.ZERO,"Zero IVs · 0/0/0");
        rule(Hunt.COSTUME,"Costume reported");
        rule(Hunt.SHINY,"Shiny confirmed in my encounter");
        rule(Hunt.LOADED,"Loaded on my game map");
        note("Unknown traits don’t match. IV rules need all three stats. Feed reports can be wrong. The game must confirm the encounter before throwing.");
        section("Alerts");
        rule(Hunt.ALERT,"Notify me about new matches");
        note("The movable status shows each target. Leaving the game stops Smart Hunt.");
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        AlertDialog.Builder builder=new AlertDialog.Builder(ui).setTitle("Smart Hunt").setView(scroll)
            .setPositiveButton(active?"Apply":"Start hunt",null).setNegativeButton("Cancel",null);
        if(active)builder.setNeutralButton("Stop",(d,w)->{if(sameProfile()){SmartHunt.stop();feeds.focus(false);feeds.hunt(0);}});
        dialog=builder.create();
        DialogLifecycle.bind(activity,dialog,()->{
            handler.removeCallbacksAndMessages(null);
            for(AlertDialog child:new java.util.ArrayList<>(children))child.dismiss();
        });
        dialog.setOnShowListener(d->{
            dialog.getWindow().setBackgroundDrawable(SettingsUi.shape(ui,Theme.surface(),12,Theme.border()));
            Theme.style(body);Theme.chrome(dialog);
            status.setTextColor(Theme.muted());
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->start());
            refresh();
        });
        dialog.show();
    }

    private boolean sameProfile(){return Objects.equals(profile,AccountProfiles.currentId());}
    private void refresh(){
        handler.removeCallbacksAndMessages(null);
        if(!dialog.isShowing())return;
        if(!sameProfile()){dialog.dismiss();return;}
        String message=PokemonDumpSettings.scanStatus();
        Hunt.Inventory bag=PokemonDumpSettings.inventory();
        browse.setEnabled(bag!=null);
        if(bag!=null){
            String time=System.currentTimeMillis()-bag.captured<60000?"just now":
                android.text.format.DateUtils.getRelativeTimeSpanString(bag.captured,System.currentTimeMillis(),
                android.text.format.DateUtils.MINUTE_IN_MILLIS).toString();
            message=(message.isEmpty()?"":message+"\n")+bag.total+" stored · "+bag.size()+" species · "+time;
        }
        if(SmartHunt.running())message=SmartHunt.status()+"\n"+message;
        status.setText(message.isEmpty()?"Storage hasn’t been read this session.":message);
        handler.postDelayed(this::refresh,1000);
    }

    private void start(){
        if(!sameProfile()){dialog.dismiss();return;}
        int mask=Hunt.ACTIVE;
        for(Map.Entry<Integer,CheckBox> entry:rules.entrySet())if(entry.getValue().isChecked())mask|=entry.getKey();
        if(focus.isChecked()&&targets.isEmpty()){message("Choose target species first.");return;}
        if((mask&Hunt.STORAGE)!=0&&PokemonDumpSettings.inventory()==null){message("Read storage first.");return;}
        if(!Control.nearbyLive()){message("Return to the game map first.");return;}
        if(automatic.isChecked()){
            if(!SniperAccess.signedIn(activity)){message("Sign in first or turn off automatic catching.");return;}
            String busy=SmartHunt.conflict();
            if(!busy.isEmpty()){message("Stop "+busy+" first.");return;}
            if(!focus.isChecked()&&(oneEach.isChecked()||(mask&~(Hunt.ACTIVE|Hunt.LOADED|Hunt.ALERT))==0)){
                message("Choose target species or a matching rule first.");return;
            }
            if(mode!=SmartHunt.Travel.LOCAL){
                String block=SmartHunt.travelBlock();
                if(!block.isEmpty()){message(block);return;}
                if(mode==SmartHunt.Travel.WALK&&Control.engine.speedKmh<=0){message("Set a walking speed first.");return;}
            }
        }
        if(!targets.equals(Control.nearbyTargets))feeds.saveTargets(targets);
        if(focus.isChecked()&&feeds.targetCount()==0){message("Select valid target species first.");return;}
        feeds.focus(focus.isChecked());feeds.hunt(mask);
        SmartHunt.start(mask,automatic.isChecked(),mode,oneEach.isChecked()?feeds.targetCount():0);
        dialog.dismiss();
    }

    private void targetLabel(){focus.setText("Only saved targets · "+(targets.isEmpty()?0:targets.split(",").length));}
    private void rule(int flag,String label){
        CheckBox box=check(label,(Control.nearbyHunt&flag)!=0);rules.put(flag,box);
        box.setOnCheckedChangeListener((v,on)->{
            if(!on)return;
            if(flag==Hunt.ZERO||flag==Hunt.MISSING)rules.get(Hunt.UPGRADE).setChecked(false);
            if(flag==Hunt.UPGRADE){rules.get(Hunt.MISSING).setChecked(false);rules.get(Hunt.ZERO).setChecked(false);}
            if(flag==Hunt.ZERO)rules.get(Hunt.PERFECT).setChecked(false);
            if(flag==Hunt.PERFECT)rules.get(Hunt.ZERO).setChecked(false);
        });
    }
    private CheckBox check(String label,boolean on){
        CheckBox v=new CheckBox(ui);v.setText(label);v.setChecked(on);v.setTextSize(15);v.setMinHeight(dp(48));
        body.addView(v,-1,-2);return v;
    }
    private Button button(String label){
        Button v=new Button(ui);v.setText(label);v.setAllCaps(false);v.setTextSize(14);v.setMinHeight(dp(48));
        v.setPadding(dp(6),0,dp(6),0);return v;
    }
    private void section(String title){
        TextView label=SettingsUi.sectionLabel(ui,title);
        label.setPadding(0,dp(14),0,dp(4));body.addView(label);
    }
    private void note(String text){
        TextView note=SettingsUi.caption(ui,text);
        note.setPadding(0,dp(6),0,dp(6));body.addView(note);
    }
    private void message(String text){Toast.makeText(activity,text,Toast.LENGTH_SHORT).show();}
    private int dp(int value){return Theme.dp(ui,value);}
}
