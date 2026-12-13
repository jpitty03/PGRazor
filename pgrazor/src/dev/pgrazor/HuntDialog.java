package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.text.InputType;
import android.widget.LinearLayout;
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
    private final Runnable changed;
    private final String profile=AccountProfiles.currentId();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Map<Integer,CheckBox> rules=new LinkedHashMap<>();
    private final LinearLayout body;
    private CheckBox focus;
    private EditText goalInput;
    private EditText dustInput;
    private TextView status;
    private Button browse;
    private AlertDialog dialog;
    private String targets=Control.nearbyTargets;

    HuntDialog(Activity activity,Context ui,NearbyFeeds feeds,List<AlertDialog> children,Runnable changed){
        this.activity=activity;this.ui=ui;this.feeds=feeds;this.children=children;this.changed=changed;
        body=new LinearLayout(ui);body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18),dp(6),dp(18),dp(14));
    }

    void show(){
        boolean active=Control.nearbyHunt!=0;
        focus=check("Only saved targets",feeds.focused());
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
        Button history=button("Encounter history");
        body.addView(history,-1,-2);
        history.setOnClickListener(v->{if(sameProfile())EncounterHistoryDialog.show(ui,feeds,children);});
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
        note("Unknown traits don’t match. IV rules need all three stats. Feed reports can be wrong. Nearby’s minimum IV is "+feeds.minIv()+"%.");
        section("Alerts");
        rule(Hunt.ALERT,"Notify me about new matches");
        note("Hunting runs while Nearby or its overlay is open. Search and sorting only change the list.");
        section("Catch goal");
        goalInput=new EditText(ui);
        goalInput.setText(String.valueOf(feeds.huntGoal()));
        goalInput.setHint("Catches to aim for (0 = no goal)");
        goalInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        goalInput.setSingleLine(true);
        goalInput.setTextSize(15);
        body.addView(goalInput,-1,-2);
        note("Counts only confirmed catches since this hunt began. Encounters are shown separately and never count toward the goal. Your hunt rules and goal are saved for this account profile.");
        section("Stardust goal");
        dustInput=new EditText(ui);
        dustInput.setText(String.valueOf(feeds.dustGoal()));
        dustInput.setHint("Stardust to earn (0 = no goal)");
        dustInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        dustInput.setSingleLine(true);
        dustInput.setTextSize(15);
        body.addView(dustInput,-1,-2);
        note("Counts measured Stardust earned since this hunt began; spending and net are shown separately. Per-species bonus estimates are not counted toward the goal.");
        ScrollView scroll=new ScrollView(ui);scroll.addView(body);
        AlertDialog.Builder builder=new AlertDialog.Builder(ui).setTitle("Smart hunt").setView(scroll)
            .setPositiveButton(active?"Apply":"Start hunt",null).setNegativeButton("Cancel",null);
        if(active)builder.setNeutralButton("End hunt",(d,w)->{if(sameProfile()){feeds.hunt(0);changed.run();}});
        dialog=builder.create();
        dialog.setOnDismissListener(d->handler.removeCallbacksAndMessages(null));
        dialog.setOnShowListener(d->{
            dialog.getWindow().setBackgroundDrawable(SettingsUi.shape(ui,MapTheme.surface(),12,SettingsUi.border()));
            MapTheme.style(body);MapTheme.styleButtons(dialog);
            status.setTextColor(MapTheme.muted());
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->start());
            refresh();
        });
        NearbyDetails.track(children,dialog);dialog.show();
    }

    private boolean sameProfile(){return Objects.equals(profile,AccountProfiles.currentId());}
    private void refresh(){
        handler.removeCallbacksAndMessages(null);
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
        long started=feeds.huntStartedAt();
        if(started>0){
            long now=System.currentTimeMillis();
            SessionStatsHistory.Change change=SessionStats.change(now-started);
            String goal=change==null?"Catch and Stardust not measured yet (no session readings).":
                Hunt.goalLine(change.get(SessionStatsHistory.CAUGHT),change.get(SessionStatsHistory.SEEN),
                    feeds.huntGoal(),change.coveredMs,now-started)
                +"\n"+Hunt.dustLine(change.get(SessionStatsHistory.DUST),change.get(SessionStatsHistory.DUST_SPENT),
                    feeds.dustGoal(),change.coveredMs,now-started);
            message=(message.isEmpty()?"":message+"\n")+goal;
        }
        status.setText(message.isEmpty()?"Storage hasn’t been read this session.":message);
        handler.postDelayed(this::refresh,1000);
    }

    private void start(){
        if(!sameProfile()){dialog.dismiss();return;}
        int mask=Hunt.ACTIVE;
        for(Map.Entry<Integer,CheckBox> entry:rules.entrySet())if(entry.getValue().isChecked())mask|=entry.getKey();
        if(focus.isChecked()&&targets.isEmpty()){message("Choose target species first.");return;}
        if((mask&Hunt.STORAGE)!=0&&PokemonDumpSettings.inventory()==null){message("Read storage first.");return;}
        if((mask&Hunt.ZERO)!=0&&feeds.minIv()>0){message("Set Minimum IV to Any in Filters first.");return;}
        if((feeds.show()&NearbyItem.SHOW_POKEMON)==0){message("Enable Pokémon in Nearby filters first.");return;}
        if(!targets.equals(Control.nearbyTargets))feeds.saveTargets(targets);
        int goal=0;
        try{String text=goalInput==null?"":goalInput.getText().toString().trim();goal=text.isEmpty()?0:Integer.parseInt(text);}
        catch(NumberFormatException invalid){message("Catch goal must be a whole number.");return;}
        feeds.setHuntGoal(goal);
        int dustGoal=0;
        try{String text=dustInput==null?"":dustInput.getText().toString().trim();dustGoal=text.isEmpty()?0:Integer.parseInt(text);}
        catch(NumberFormatException invalid){message("Stardust goal must be a whole number.");return;}
        feeds.setDustGoal(dustGoal);
        feeds.focus(focus.isChecked());feeds.hunt(mask);changed.run();dialog.dismiss();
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
    private int dp(int value){return MapTheme.dp(ui,value);}
}
