package dev.pgrazor;

import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.JSONObject;

final class AutomationManager implements Runnable {
    private final Activity a;
    private final Context ui;
    private final LinearLayout root;
    private final SharedPreferences saved;
    private final Set<String> expanded=new HashSet<>();
    private static final class Section {
        final View header; final LinearLayout body; final String title;
        Section(View h,LinearLayout b,String t){header=h;body=b;title=t;}
    }
    private final ArrayList<Section> sections=new ArrayList<>();
    private String search="";
    private TextView live,headline;
    private ProgressBar shareBar;
    private Button start,pause,skip,rest;
    private SpinCooldownPreferences p;
    private String drawn="";
    private static final String[] MODES=SpinCooldownPreferences.MODES;
    AutomationManager(Activity activity,LinearLayout parent){
        a=activity;ui=parent.getContext();root=column(ui);parent.addView(root);
        saved=a.getSharedPreferences("manager-"+AccountProfiles.currentId(),0);
        expanded.add("Activity sequence & triggers");
        run();
    }
    static LinearLayout column(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
    static TextView label(LinearLayout l,String s){
        TextView t=new TextView(l.getContext());t.setText(s);t.setPadding(0,8,0,8);l.addView(t);return t;
    }
    static Button button(LinearLayout l,String s,Runnable action){
        Button b=new Button(l.getContext());b.setAllCaps(false);b.setText(s);b.setOnClickListener(v->action.run());
        l.addView(b,l.getOrientation()==LinearLayout.HORIZONTAL?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));return b;
    }
    LinearLayout row(){LinearLayout l=new LinearLayout(ui);root.addView(l);return l;}
    LinearLayout section(String title){
        LinearLayout l=column(ui);
        LinearLayout header=row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button h=button(header,"",()->{});
        ActionHelp.attach(a,header,title);
        root.addView(l);
        int pad=Theme.dp(ui,12);
        l.setPadding(pad,pad/2,pad,pad);
        l.setBackground(Theme.mintBlock(ui));
        Runnable toggle=()->{boolean on=expanded.contains(title);h.setText((on?"▾  ":"▸  ")+title);l.setVisibility(on?0:8);};
        h.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        h.setOnClickListener(v->{if(!expanded.remove(title))expanded.add(title);toggle.run();});
        toggle.run();
        sections.add(new Section(header,l,title));
        return l;
    }
    void filter(String q){search=q==null?"":q.trim().toLowerCase(Locale.US);applyFilter();}
    private static boolean hasMatch(View v,String q){
        if(v instanceof TextView){
            CharSequence t=((TextView)v).getText();
            if(t!=null&&t.toString().toLowerCase(Locale.US).contains(q))return true;
        }
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)if(hasMatch(g.getChildAt(i),q))return true;
        }
        return false;
    }
    private void applyFilter(){
        boolean filtering=!search.isEmpty();
        for(Section s:sections){
            if(!filtering){
                s.header.setVisibility(View.VISIBLE);
                s.body.setVisibility(expanded.contains(s.title)?View.VISIBLE:View.GONE);
                for(int i=0;i<s.body.getChildCount();i++)s.body.getChildAt(i).setVisibility(View.VISIBLE);
                continue;
            }
            boolean titleMatch=s.title.toLowerCase(Locale.US).contains(search);
            boolean childMatch=false;
            for(int i=0;i<s.body.getChildCount();i++){
                View c=s.body.getChildAt(i);
                boolean hit=titleMatch||hasMatch(c,search);
                c.setVisibility(hit?View.VISIBLE:View.GONE);
                childMatch|=hit;
            }
            s.header.setVisibility(childMatch?View.VISIBLE:View.GONE);
            s.body.setVisibility(childMatch?View.VISIBLE:View.GONE);
        }
    }
    static CheckBox check(LinearLayout l,String s,boolean on){
        CheckBox b=new CheckBox(l.getContext());b.setText(s);b.setChecked(on);l.addView(b);return b;
    }
    interface Flag{void set(boolean v);}
    void flag(LinearLayout l,String s,boolean on,Flag setter){
        check(l,s,on).setOnCheckedChangeListener((v,value)->{setter.set(value);save();});
    }
    static EditText number(LinearLayout l,String title,int n){
        label(l,title);EditText e=new EditText(l.getContext());e.setInputType(2);e.setSingleLine();e.setText(""+n);e.setSelectAllOnFocus(true);l.addView(e);return e;
    }
    interface Value{void set(int v);}
    void value(LinearLayout l,String s,int n,Value setter){
        button(l,s+" · "+n,()->{
            LinearLayout body=column(ui);EditText e=number(body,s,n);
            AlertDialog d=new AlertDialog.Builder(ui).setView(body).setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
            d.getButton(-1).setOnClickListener(v->{try{
                int x=Integer.parseInt(e.getText().toString());if(x<0||x>100000)throw new IllegalArgumentException();
                setter.set(x);save();d.dismiss();
            }catch(IllegalArgumentException ex){e.setError("Check the value");p=SpinCooldownController.draft();}});
        });
    }
    private static String title(SpinCooldownPreferences plan){return !plan.preset.isEmpty()?plan.preset:plan.mode<0?"Choose automation mode":MODES[plan.mode];}
    String title(){return title(p);}
    private static String encode(SpinCooldownPreferences plan){
        Properties props=new Properties();plan.write(props);return new JSONObject(props).toString();
    }
    String encode(){return encode(p);}
    // The Settings panel can edit the active Action without opening this panel.
    static void saveNamedPreset(Context context,SpinCooldownPreferences plan){
        if(context!=null&&plan.mode>=0)
            context.getSharedPreferences("manager-"+AccountProfiles.currentId(),0)
                    .edit().putString(title(plan),encode(plan)).apply();
    }
    SpinCooldownPreferences decode(String json)throws Exception{
        JSONObject obj=new JSONObject(json);Properties props=new Properties();
        for(Iterator<String> it=obj.keys();it.hasNext();){String k=it.next();props.setProperty(k,obj.getString(k));}
        SpinCooldownPreferences.parsePlan(props.getProperty("spinCooldownPlan",""));
        SpinCooldownPreferences q=new SpinCooldownPreferences();q.read(props);q.validate();
        if(q.mode<0)throw new IllegalArgumentException();q.blockManualSpin=true;return q;
    }
    void message(String text){Toast.makeText(a,text,Toast.LENGTH_LONG).show();}
    void save(){
        p.validate();
        SpinCooldownController.saveDraft(p);
        if(p.mode>=0){
            saved.edit().putString(title(),encode()).apply();
        }
        drawn="";run();
    }
    void choose(){
        if(SpinCooldownController.managing()){message("Stop the active session before switching presets.");return;}
        ArrayList<String> names=new ArrayList<>(Arrays.asList(MODES));
        for(String n:saved.getAll().keySet())if(!names.contains(n))names.add(n);
        new AlertDialog.Builder(ui).setTitle("Automation mode").setSingleChoiceItems(names.toArray(new String[0]),names.indexOf(title()),(d,i)->{
            String name=names.get(i);
            try{
                String raw=saved.getString(name,null);
                p=raw==null?SpinCooldownPreferences.defaults(i):decode(raw);
                save();d.dismiss();
            }catch(Exception e){message("Cannot read preset");}
        }).show();
    }
    void presets(){
        if(SpinCooldownController.managing()){message("Stop before changing presets.");return;}
        String[] actions={"Save a copy","Rename","Restore defaults","Delete saved copy","Copy preset JSON","Import JSON"};
        new AlertDialog.Builder(ui).setTitle("Presets").setItems(actions,(d,i)->{
            String old=title();
            if(i==4){
                try{
                    JSONObject copy=new JSONObject(encode());
                    copy.put(PresetBackup.LAYOUT,SettingsBackup.dashboard(a).getInt(PresetBackup.LAYOUT,0));
                    ((android.content.ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE))
                        .setPrimaryClip(ClipData.newPlainText("Automation Manager",copy.toString()));
                }catch(org.json.JSONException invalid){message("Cannot copy preset");return;}
                message("Preset copied");return;
            }
            if((i==1||i==3)&&p.preset.isEmpty()){message("Save a named copy first");return;}
            if(i==2||i==3){
                new AlertDialog.Builder(ui).setTitle(actions[i]+"?").setNegativeButton("Cancel",null).setPositiveButton("Confirm",(x,w)->{
                    int mode=Math.max(0,p.mode);String n=p.preset;
                    if(i==3)saved.edit().remove(old).apply();
                    p=SpinCooldownPreferences.defaults(mode);
                    if(i==2)p.preset=n;
                    else try{if(saved.contains(MODES[mode]))p=decode(saved.getString(MODES[mode],""));}catch(Exception ignored){}
                    save();
                }).show();return;
            }
            LinearLayout l=column(ui);EditText name=new EditText(ui);name.setHint("New preset name");l.addView(name);
            EditText json=new EditText(ui);if(i==5){json.setHint("Paste JSON");json.setMaxLines(6);l.addView(json);}
            new AlertDialog.Builder(ui).setTitle(actions[i]).setView(l).setNegativeButton("Cancel",null).setPositiveButton("Save",(x,w)->{
                String n=name.getText().toString().trim();
                if(n.isEmpty()||n.length()>48||saved.contains(n)||Arrays.asList(MODES).contains(n)){message("Choose a unique name");return;}
                try{
                    int layout=-1;
                    if(i==5){
                        String raw=json.getText().toString();
                        layout=PresetBackup.layout(new JSONObject(raw));
                        p=decode(raw);
                    }
                    if(p.mode<0)p.mode=1;
                    p.preset=n;save();if(i==1)saved.edit().remove(old).apply();
                    if(layout>=0)SettingsBackup.dashboard(a).edit().putInt(PresetBackup.LAYOUT,layout).apply();
                }catch(Exception e){message("Check the preset JSON");}
            }).show();
        }).show();
    }
    private void response(LinearLayout parent,int bit,String condition,String action){
        String[] choices={action,"Do nothing"};
        Button row=button(parent,condition+"  ·  "+choices[p.responds(bit)?0:1],()->{
            new AlertDialog.Builder(ui).setTitle(condition).setSingleChoiceItems(choices,p.responds(bit)?0:1,(dialog,index)->{
                p.responses=index==0?p.responses|bit:p.responses&~bit;
                dialog.dismiss();save();
            }).show();
        });
        row.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
    }
    private void walkTarget(){
        int[] options={0,25,40,50,60,75};
        String[] names={"Off","25%","40%","50% · Balanced","60%","75%"};
        new AlertDialog.Builder(ui).setTitle("Dedicated walk & catch time").setItems(names,(d,i)->{
            p.walkShare=options[i];
            if(i!=0){p.continuousWalk=true;p.lanes|=1;p.catchPokemon=true;}
            save();
        }).show();
    }
    public void run(){
        p=SpinCooldownController.draft();
        if(!drawn.equals(p.key())){drawn=p.key();draw();}
        for(int i=0;i<4;i++){
            TextView daily=root.findViewWithTag("daily-limit-"+i);
            if(daily!=null)ActionUi.dailyLabel(daily,i);
        }
        boolean armed=SpinCooldownController.managing();
        headline.setText(armed?SpinCooldownCoordinator.currentAction():p.walkPriority()?"Walk & catch  ·  "+p.walkShare+"% of active time":"Session overview");
        headline.setTextColor(Theme.accent());
        start.setBackground(armed?Theme.buttonBackground(ui):Theme.selectedBackground(ui));
        start.setTextColor(armed?Theme.danger():android.graphics.Color.WHITE);
        start.setText(armed?"Stop":"Start");pause.setEnabled(armed);pause.setText(SpinCooldownCoordinator.paused?"Resume":"Pause");
        skip.setEnabled(armed&&SpinCooldownCoordinator.busy());rest.setVisibility(SpinCooldownCoordinator.resting()?0:8);
        live.setText((armed&&(p.autoGym&&(p.defenderGoal>0||p.skipGymAtCoinCap))?AutoGym.goalStatus(p.defenderGoal)+"\n":"")+(armed?SpinCooldownCoordinator.details():"Ready · "+estimate())+
            "\n"+SpinCounter.details()+"\n"+SpinCooldownController.diagnostics());
    }
    String estimate(){
        int[] mins={6,2,5,6,4,1,2};long m=0;boolean uncertain=false;
        for(int i=0;i<7;i++)if((p.travelActivityMask()&(1<<i))!=0){
            m+=i==5?Math.max(1,(p.limits[i]+2)/3):(long)mins[i]*p.limits[i];
            for(int j=0;j<9;j++)uncertain|=p.rules[i][j]!=0;
        }
        if(m==0)return "No scheduled activities";
        if(p.walkPriority())m+=Math.max(5,(m*p.walkShare+99-p.walkShare)/(100-p.walkShare));
        long breaks=p.breakEvery>0?(long)Math.max(0,p.cycles-1)/p.breakEvery*p.breakMinutes:0;
        return "~"+m+" min / cycle · "+(p.cycles==0?"∞ cycles":p.cycles+" cycles · ~"+(m*p.cycles+breaks)+" min total")+
            (uncertain||!p.immediate?"\nTrigger waits excluded":"");
    }
    static boolean tryStart(Activity activity){
        SpinCooldownPreferences draft=SpinCooldownController.draft();
        String problem=conflict(draft);
        if(!problem.isEmpty()){
            Toast.makeText(activity,problem,Toast.LENGTH_SHORT).show();
            return false;
        }
        if(SpinCooldownController.managing())return true;
        if(SpinCooldownCoordinator.held||SpinCooldownCoordinator.paused){
            Toast.makeText(activity,"Finish the current cooldown routine first",Toast.LENGTH_SHORT).show();
            return false;
        }
        SpinCooldownController.beginManager();
        return SpinCooldownController.managing();
    }
    static String conflict(SpinCooldownPreferences p){
        if(p.mode<0)return "Choose an automation mode first";
        if(p.mode==3&&p.travelActivityMask()==0&&p.lanes==0&&!p.continuousWalk)
            return "Choose an activity or background action";
        int mask=p.travelActivityMask();
        for(int i=0;i<7;i++)if((mask&(1<<i))!=0){
            int[] r=p.rules[i];
            if(r[5]!=0&&(mask&r[5])==0)return "Enable the prerequisite for "+SpinCooldownCoordinator.kindLabel(1<<i);
            if(r[9]==1&&r[7]>0&&r[8]>0)return "Full bag and refill are separate phases. Choose ANY.";
            if((r[7]+r[8]>0)&&!p.bag)return "Bag triggers require bag priority.";
            if(r[6]!=0&&!p.enabled)return "Enable the rolling limit for the limit trigger.";
            int k=1<<i,seen=0;
            while(k>0&&k<=64){if((seen&k)!=0)return "Circular activity dependency";seen|=k;k=p.rules[Integer.numberOfTrailingZeros(k)][5];}
        }
        return "";
    }
    void draw(){
        sections.clear();
        root.removeAllViews();
        LinearLayout heading=row();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView modeLabel=label(heading,"Automation mode");
        modeLabel.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        ActionHelp.attach(a,heading,"Automation mode");
        Button mode=button(root,title()+"     ▾",this::choose);mode.setTextSize(18);
        button(root,"Manage presets",this::presets);
        button(root,"Export / import presets",()->{
            if(SpinCooldownController.managing()){message("Stop automation before transferring presets.");return;}
            if(PgAssets.rooted())new SettingsBackup(a,true).show();
            else a.startActivity(new android.content.Intent(a,LogActivity.class)
                .putExtra("settingsBackup",true).putExtra("presetBackup",true));
        });
        LinearLayout card=column(ui);
        int inset=Theme.dp(ui,14);
        card.setPadding(inset,inset,inset,inset);
        card.setBackground(Theme.shape(ui,Theme.accentSoft(),Theme.border(),16));
        root.addView(card,new LinearLayout.LayoutParams(-1,-2));
        headline=label(card,"");headline.setTypeface(Theme.medium());headline.setTextSize(16);
        if(p.walkPriority()){
            shareBar=new ProgressBar(ui,null,android.R.attr.progressBarStyleHorizontal);
            shareBar.setMax(100);shareBar.setProgress(p.walkShare);
            shareBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Theme.accent()));
            shareBar.setContentDescription("Walk and catch target "+p.walkShare+" percent");
            card.addView(shareBar,new LinearLayout.LayoutParams(-1,Theme.dp(ui,10)));
        }
        live=label(card,"");live.setTextSize(13);live.setLineSpacing(Theme.dp(ui,2),1);
        LinearLayout commands=row();
        start=button(commands,"Start",()->{
            if(SpinCooldownController.managing()){Control.stopAction();}
            else tryStart(a);
            run();
        });
        pause=button(commands,"Pause",()->{if(SpinCooldownCoordinator.paused)SpinCooldownCoordinator.resume();else SpinCooldownCoordinator.pause();run();});
        skip=button(commands,"Skip",SpinCooldownCoordinator::skipCurrent);
        rest=button(root,"End break",SpinCooldownCoordinator::endBreak);
        check(root,"Show Action button on the map",Control.spinOverlay())
            .setOnCheckedChangeListener((b,v)->Control.setSpinOverlay(v));
        LinearLayout walkRow=row();walkRow.setGravity(Gravity.CENTER_VERTICAL);
        button(walkRow,"Walk & catch time  ·  "+(p.walkPriority()?p.walkShare+"%":"Off"),this::walkTarget);
        ActionHelp.attach(a,walkRow,"Walk & catch time");
        if(p.walkPriority())label(root,p.areaSpin?"Start with a five-minute walk. Catch and spin nearby PokéStops between activities.":"Start with a five-minute walk. Enable Area Spin to spin PokéStops during Walk & catch.");
        button(root,"Preview sequence",()->{
            StringBuilder s=new StringBuilder(estimate()).append("\nPlanning estimate only. Travel and battle duration vary.\n");
            for(int k:p.order)if((p.travelActivityMask()&k)!=0){
                int i=Integer.numberOfTrailingZeros(k);
                s.append("\n").append(SpinCooldownCoordinator.kindLabel(k)).append(" × ").append(p.limits[i]).append("\n").append(conditionLabel(p.rules[i])).append("\n");
            }
            new AlertDialog.Builder(ui).setTitle(title()).setMessage(s+"\n"+conflict(p)).setPositiveButton("Done",null).show();
        });
        LinearLayout bg=section("Background catching & spinning");
        if(p.mode>=0){
            flag(bg,"Catch Pokémon",(p.lanes&1)!=0,v->{p.lanes=v?p.lanes|1:p.lanes&~1;p.catchPokemon=v;if(!v)p.areaRadius=0;});
            flag(bg,"Spin PokéStops",(p.lanes&2)!=0,v->{p.lanes=v?p.lanes|2:p.lanes&~2;if(!v)p.areaSpin=false;});
            value(bg,"Catches per travel cycle · 0 unlimited",p.catches,v->p.catches=v);
            value(bg,"Throws per travel cycle · 0 unlimited",p.throwsMax,v->p.throwsMax=v);
        }else button(bg,"Configure Autopilot",()->SmartCatchSettings.show(a));
        int configuredRadius=p.areaRadius;
        button(bg,"Area Catch · "+(configuredRadius==0?"Off":configuredRadius+" m"),()->{
            int[] radii=SpinCooldownPreferences.AREA_CATCH_RADII;
            String[] names=new String[radii.length];
            int selected=0;
            for(int i=0;i<radii.length;i++){
                names[i]=radii[i]==0?"Off":radii[i]+" m";
                if(radii[i]==p.areaRadius)selected=i;
            }
            new AlertDialog.Builder(ui).setTitle("Area Catch").setSingleChoiceItems(names,selected,(d,i)->{
                p=SpinCooldownController.draft();
                p.setAreaRadius(radii[i]);d.dismiss();save();
            }).setNegativeButton("Cancel",null).show();
        });
        label(bg,"Automatically taps one nearby Pokémon and catches others within the selected radius.");
        check(bg,"Area Spin",p.areaSpin).setOnCheckedChangeListener((b,v)->{p.areaSpin=v;if(v)p.lanes|=2;save();});
        LinearLayout shiny=section("Shiny Scanner");
        if(p.mode>=0){
            flag(shiny,"Shiny Scanner",p.shinyScanner,v->{
                p.shinyScanner=v;
                if(v){p.areaRadius=0;ShinyScanner.requestNotifications(a);}
            });
            label(shiny,"Area Catch is disabled while Shiny Scanner is on.");
            if(p.shinyScanner){
                button(shiny,"Configure Shiny Scanner",()->ShinyScanner.show(a));
            }
        }else label(shiny,"Choose an automation mode first.");
        LinearLayout walk=section("Walking & inventory");
        flag(walk,"Continuous AutoWalk between activities",p.continuousWalk,v->p.continuousWalk=v);
        button(walk,"Nearby POIs · "+(p.walkAll?"All":p.nearbyCount),()->ActionUi.showNearbyWalkCount(a,this::changed,false));
        if(p.mode<0)label(walk,"Select a mode to configure reserves");
        else{
            flag(walk,"Prioritise catching when the bag is full",p.bag,v->p.bag=v);
            String[] balls={"Poké Balls","Great Balls","Ultra Balls"};
            for(int i=0;i<3;i++){int j=i;value(walk,"Reserve "+balls[i],p.reserve[i],v->p.reserve[j]=v);}
        }
        LinearLayout rules=section("Inventory responses");
        label(rules,"Choose what automation does when storage fills up, balls run low or spins reach the limit. Tap a row to change it. “Do nothing” keeps the current task running. Reserves and spin limits still apply.");
        if(p.bag){
            response(rules,1,"Bag full","Prioritise catching");
            response(rules,2,"At ball reserves","Walk to refill");
            response(rules,4,"No balls","Walk to refill");
            response(rules,64,"Usable balls restored","End refill walk");
        }else label(rules,"Enable bag priority in Walking & inventory for catch and refill responses.");
        response(rules,16,"Pokémon cleanup","Use existing transfer rules");
        response(rules,8,"Item cleanup","Use existing transfer rules");
        response(rules,32,"Spin limit reached","Use configured cooldown routine");
        label(rules,"Cleanup uses only enabled settings. No new transfer rules are created.");
        LinearLayout spin=section("Rolling 24-hour spin limit");
        flag(spin,"Apply spin limit",p.enabled,v->{p.enabled=v;if(!v)p.immediate=true;});
        value(spin,"Spin limit",p.limit,v->{if(v<1)throw new IllegalArgumentException();p.limit=v;});
        value(spin,"Correct recorded count",Math.max(0,SpinCounter.total()),v->{if(SpinCounter.total()>=0)SessionStats.correctSpins(v);});
        button(spin,"Restore recorded count",()->SessionStats.correctSpins(-1));
        LinearLayout plan=section("Activity sequence & triggers");
        ActionUi.drawPlan(a,plan,p,this::changed);
        LinearLayout end=section("Session limits & completion");
        value(end,"Stop after minutes · 0 unlimited",p.stopMinutes,v->p.stopMinutes=v);
        if(p.immediate)flag(end,"Stop Action after final cycle",p.finish==1,v->p.finish=v?1:0);
        LinearLayout boost=section("Scheduled boosts");
        label(boost,"0 minutes disables scheduled use. Active boosts are left running. Applies during managed sessions.");
        flag(boost,"Only while walking",p.movingOnly,v->p.movingOnly=v);
        for(int i=0;i<3;i++){int j=i*2;String item=i==0?"Lucky Egg":i==1?"Star Piece":"Regular Incense";
            value(boost,item+" · interval in minutes",p.boost[j],v->p.boost[j]=v);
            value(boost,item+" · reserve",p.boost[j+1],v->p.boost[j+1]=v);
        }
        button(root,"Session history & gym diagnostics",()->new AlertDialog.Builder(ui).setTitle("Session history")
            .setMessage(SpinCooldownCoordinator.history()+"\n"+AutoGym.lastScan+"\n"+AutoGym.defenderScan).setPositiveButton("Done",null).show());
        Theme.style(root);
        applyFilter();
    }
    void changed(){p=SpinCooldownController.draft();save();}
    static String conditionLabel(int[] r){
        String[] names={" min"," spins"," catches"," m"};StringBuilder b=new StringBuilder();
        for(int i=0;i<4;i++)if(r[i]>0)b.append(r[i]).append(names[i]).append(" · ");
        if(r[4]>0)b.append(String.format(Locale.US,"%02d:%02d · ",(r[4]-1)/60,(r[4]-1)%60));
        if(r[5]>0)b.append("After ").append(SpinCooldownCoordinator.kindLabel(r[5])).append(" · ");
        if(r[6]>0)b.append("Spin limit · ");if(r[7]>0)b.append("Full bag · ");if(r[8]>0)b.append("Refill · ");
        return b.length()==0?"Triggers · At cycle start":(r[9]==1?"All · ":"Any · ")+b.substring(0,b.length()-3);
    }
    static void conditions(Activity a,int index,Runnable redraw){
        Context c=Theme.wrap(a);LinearLayout l=column(c);int pad=Theme.dp(c,16);l.setPadding(pad,pad,pad,pad);
        ScrollView scroll=new ScrollView(c);scroll.addView(l);
        SpinCooldownPreferences q=SpinCooldownController.draft();int[] r=q.rules[index];
        CheckBox maintain=index==3?check(l,"Maintain defenders while walking",q.defenderGoal>0):null;
        EditText target=index==3?number(l,"Defender target (1–20)",q.defenderTarget):null;
        CheckBox coinCap=index==3?check(l,"Skip Auto Gym at 50 projected PokéCoins today",q.skipGymAtCoinCap):null;
        if(index==3)label(l,"Today’s earned coins + estimated coins from current defenders. At 50, skip scheduled gyms and defender maintenance. The defender target only affects placements while walking.");
        label(l,"Per cycle · leave all conditions off to start immediately. Zero disables a numeric condition.");
        String[] names={"Elapsed minutes","Successful spins","Pokémon caught","Metres walked"};
        EditText[] fields=new EditText[4];for(int j=0;j<4;j++)fields[j]=number(l,names[j],r[j]);
        label(l,"Device time · HH:mm or blank");EditText clock=new EditText(c);clock.setSingleLine();
        if(r[4]>0)clock.setText(String.format(Locale.US,"%02d:%02d",(r[4]-1)/60,(r[4]-1)%60));l.addView(clock);
        ArrayList<String> titles=new ArrayList<>();ArrayList<Integer> ids=new ArrayList<>();
        titles.add("No prerequisite");ids.add(0);
        for(int i=0;i<7;i++)if(i!=index){titles.add("After "+SpinCooldownCoordinator.kindLabel(1<<i));ids.add(1<<i);}
        Spinner after=new Spinner(c);after.setAdapter(new ArrayAdapter<String>(c,android.R.layout.simple_spinner_dropdown_item,titles));after.setSelection(Math.max(0,ids.indexOf(r[5])));l.addView(after);
        CheckBox cap=check(l,"Spin limit reached",r[6]>0),full=check(l,"Full bag · catch priority",r[7]>0),low=check(l,"Refill phase",r[8]>0),all=check(l,"Require ALL selected conditions",r[9]==1);
        EditText timeout=number(l,index==0?"Raid search timeout (seconds)":"Idle battle search timeout (seconds)",r[10]),tries=number(l,"Retries before skipping",r[11]),delay=number(l,"Retry delay (seconds)",r[12]);
        if(index==0)label(l,"The timer starts with each raid attempt. If time runs out during travel or a raid, Action waits for scanning to resume. Set retries to 0 to skip after one failed attempt this cycle.");
        CheckBox catchBox=check(l,"Catch while travelling",(r[13]&1)!=0),spinBox=check(l,"Spin while travelling",(r[13]&2)!=0);
        if(index==6){catchBox.setVisibility(8);spinBox.setVisibility(8);}
        AlertDialog d=new AlertDialog.Builder(c).setTitle(SpinCooldownCoordinator.kindLabel(1<<index)).setView(scroll).setPositiveButton("Save",null).setNegativeButton("Cancel",null).show();
        d.getButton(-1).setOnClickListener(v->{try{
            if(index==3){
                int n=Integer.parseInt(target.getText().toString());
                if(n<1||n>20){target.setError("Choose 1–20 defenders");return;}
                q.defenderTarget=n;q.defenderGoal=maintain.isChecked()?n:0;q.skipGymAtCoinCap=coinCap.isChecked();
                if(q.defenderGoal>0)q.continuousWalk=true;
            }
            for(int j=0;j<4;j++)r[j]=Integer.parseInt(fields[j].getText().toString());
            String t=clock.getText().toString().trim();r[4]=0;
            if(!t.isEmpty()){if(!t.matches("([01][0-9]|2[0-3]):[0-5][0-9]")){clock.setError("Use HH:mm");return;}r[4]=1+Integer.parseInt(t.substring(0,2))*60+Integer.parseInt(t.substring(3));}
            r[5]=ids.get(after.getSelectedItemPosition());r[6]=cap.isChecked()?1:0;r[7]=full.isChecked()?1:0;r[8]=low.isChecked()?1:0;r[9]=all.isChecked()?1:0;
            r[10]=Integer.parseInt(timeout.getText().toString());r[11]=Integer.parseInt(tries.getText().toString());r[12]=Integer.parseInt(delay.getText().toString());
            r[13]=(catchBox.isChecked()?1:0)|(spinBox.isChecked()?2:0);
            for(int n:r)if(n<0||n>100000)throw new IllegalArgumentException();
            if(r[10]<1||r[12]<1)throw new IllegalArgumentException();
            SpinCooldownController.saveDraft(q);d.dismiss();redraw.run();
        }catch(IllegalArgumentException invalid){Toast.makeText(a,"Check numeric limits. Timeout and retry delay must be positive.",Toast.LENGTH_LONG).show();}});
    }
}
