package dev.pgrazor;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Full-bleed pure-black AMOLED blackout overlay with an Always-On-Display-style clock, date, live
 * current-session stats measured since activating the matte black screen, and an explicit
 * "Return to game" button. Keeps the underlying game resumed at system brightness while lowering
 * native render scale ({@link Control#batteryConfig()}) to reduce heat while charging.
 */
final class ScreenBlankOverlay {
    private static final int[][] SHIFT_DP = {
        {0, 0}, {-8, -6}, {8, -6}, {10, 4}, {-10, 6}, {0, 10}, {-6, -10}, {6, 8}
    };
    private static final long REFRESH_MS = 1_000L;

    private final Activity activity;
    private final Runnable onReturn;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerMapView map;
    private BattlePanel battlePanel;
    private TextView catchNotice,clocks,secondClock,managerInfo;
    private LinearLayout activeBoosts;
    private final TextView[] boostTimer=new TextView[4];
    private final TextView[] boostName=new TextView[4],boostState=new TextView[4];
    private final Button[] useBoost=new Button[4];
    private TextView recent;
    private View shinyCard;
    private final TextView[] shinyStats=new TextView[8];
    private TextView defenderCount,defenderCoins;
    private LinearLayout defenderRows;
    private TextView modeValue,catchValue,spinValue,skippedValue,reasonValue,bagValue;
    private TextView freeSpace,breakValue,estimateValue;
    private final TextView[] ballValues=new TextView[3];
    private LinearLayout actionControls;
    private final Runnable openSettings;
    private boolean inSettings,deviceFirst;
    private TextView sessionTitle,travel;
    private Button pauseAction,skipAction,stopAction;
    void returnFromSettings(){
        if(!inSettings)return;
        inSettings=false;
        for(Runnable update:layoutUpdates)update.run();
        if(!Control.screenBlankActive()||closed||dialog==null||activity.isDestroyed()||activity.isFinishing())return;
        dialog.show();
        ProximityPocketMode.hideSystemBars(dialog.getWindow());
        updateDisplayAndSchedule();
    }
    private Button resumeWalk;
    private Dialog dialog;
    private LinearLayout content;
    private TextView sessionVal, xpVal, dustVal, caughtVal, stopsVal, kmVal;
    private TextView spinCount, slotLabel, countdown, slotTime, cycle, action, planned, completed, pilot, restart;
    private TextView levelTitle, levelNumbers, xpGain;
    private XpBar levelBar;
    private long previousXp=-1, gain, gainUntil;
    private String xpAccount="";
    private static final int MINT = 0xFF4FAE94, SOFT = 0xFF81878C, WHITE = 0xFFB4B9BE;
    private boolean closed;
    private boolean showing;
    private int shiftStep;
    private long lastShiftMinute = -1L;

    private long sessionActivatedAtMs;
    private long baselineAtMs;
    private double[] baselineValues;
    private boolean pendingBaseline;

    private final Runnable refreshTick = this::updateDisplayAndSchedule;

    ScreenBlankOverlay(Activity activity, Runnable onReturn, Runnable openSettings) {
        this.openSettings=openSettings;
        this.activity = activity;
        this.onReturn = onReturn;
    }

    void sync(boolean active) {
        if (closed || !active) {
            dismiss();
            return;
        }
        if (!showing) {
            show();
        }
    }

    void close() {
        if (closed) return;
        closed = true;
        dismiss();
    }

    static org.json.JSONObject restored;
    void saveBaseline(org.json.JSONObject state) throws org.json.JSONException {
        if(baselineValues!=null&&Control.screenBlankActive()){
            state.put("baseline",SessionStatsHistory.encodeSample(baselineAtMs,baselineValues));
            state.put("started",sessionActivatedAtMs);
            state.put("catches",Control.aodCatches.checkpoint());
        }
    }
    private void captureBaseline(long nowMs) {
        org.json.JSONObject state=restored;restored=null;
        if(state!=null){
            long[] at=new long[1];
            double[] values=SessionStatsHistory.decodeSample(state.optString("baseline"),at);
            if(values!=null&&SessionStats.since(at[0],values)!=null){
                Control.aodCatches.restore(state.optJSONArray("catches"));
                baselineAtMs=at[0];baselineValues=values;
                sessionActivatedAtMs=state.optLong("started",nowMs);pendingBaseline=false;return;
            }
        }
        SessionStats.beginAodDust();
        sessionActivatedAtMs = nowMs;
        baselineAtMs = SessionStats.latestTime();
        baselineValues = SessionStats.snapshotLatest();
        pendingBaseline = (baselineValues == null || baselineAtMs <= 0L);
    }

    private void show() {
        if (closed || activity.isFinishing() || activity.isDestroyed()) return;
        dismiss();

        long nowMs = System.currentTimeMillis();
        sessionCatchTotal=0;
        captureBaseline(nowMs);

        Dialog d = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCancelable(false);
        d.setCanceledOnTouchOutside(false);

        FrameLayout host = new FrameLayout(activity);
        host.setBackgroundColor(Color.BLACK);
        d.setContentView(host, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Window window = d.getWindow();
        if (window != null) {
            ProximityPocketMode.configureBlackoutWindow(d, window, android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
            followSystemBrightness();
        }

        this.dialog = d;
        this.showing = true;
        this.shiftStep = 0;
        renderMode(host);
        d.show();
        if (window != null) {
            ProximityPocketMode.hideSystemBars(window);
        }
    }

    // The opaque host stays attached for the entire AOD session.
    // Use the actual window as a lower bound for text scale on low-density displays.
    // Standard phone density and the user's larger font settings are preserved.
    private float dashboardDensity;
    private boolean compact;
    private void size(TextView label,float sp){
        android.util.DisplayMetrics dm=activity.getResources().getDisplayMetrics();
        label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,sp*dashboardDensity*dm.scaledDensity/dm.density);
    }
    private final java.util.List<Runnable> layoutUpdates=new java.util.ArrayList<>();
    private void renderMode(FrameLayout host) {
        layoutUpdates.clear();
        android.util.DisplayMetrics metrics=activity.getResources().getDisplayMetrics();
        int width=host.getWidth()>0?host.getWidth():metrics.widthPixels;
        int height=host.getHeight()>0?host.getHeight():metrics.heightPixels;
        dashboardDensity=Math.max(metrics.density,Math.min(width/392f,height/710f));
        compact=width<dp(365)||height<dp(720);
        battlePanel = null;
        map = null;
        resumeWalk = null;
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(Color.BLACK);
        root.setClickable(true);
        root.setFocusable(true);
        root.setContentDescription("Matte black screen active; tap Return to game to exit.");

        LinearLayout center = new LinearLayout(activity);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        boolean split=Control.powerMode()==2;
        int pad=dp(compact?10:14);
        center.setPadding(pad,pad,pad,pad);
        LinearLayout stack=new LinearLayout(activity);
        stack.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams stackParams=new FrameLayout.LayoutParams(-1,-1);
        stackParams.topMargin=dp(60);
        root.addView(stack,stackParams);
        LinearLayout tools=new LinearLayout(activity);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams toolsParams=new FrameLayout.LayoutParams(-2,dp(60),Gravity.TOP|Gravity.END);
        toolsParams.rightMargin=dp(8);
        root.addView(tools,toolsParams);
        catchNotice=new TextView(activity);
        catchNotice.setGravity(Gravity.CENTER_VERTICAL);
        catchNotice.setTextColor(MINT);
        catchNotice.setTypeface(Theme.medium());
        size(catchNotice,12);
        catchNotice.setSingleLine(true);
        catchNotice.setEllipsize(android.text.TextUtils.TruncateAt.END);
        catchNotice.setText("Last catch · —");
        LinearLayout clockRow=new LinearLayout(activity);
        clockRow.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout.LayoutParams clockParams=new FrameLayout.LayoutParams(-1,dp(60),Gravity.TOP|Gravity.START);
        clockParams.setMarginStart(dp(16));clockParams.setMarginEnd(dp(108));
        root.addView(clockRow,clockParams);
        clocks=clockCell(clockRow,0xffd4d8dc);
        clocks.setTypeface(Typeface.create("sans-serif-light",0));
        clocks.setAutoSizeTextTypeUniformWithConfiguration(dp(12),dp(31),1,0);
        secondClock=clockCell(clockRow,SOFT);
        clockRow.setFocusable(true);
        clockRow.setOnClickListener(v->{deviceFirst=!deviceFirst;updateDisplayAndSchedule();});
        View gear=new AodIcon(activity,AodIcon.Symbol.SETTINGS,"Open PGRazor settings");
        gear.setOnClickListener(v->{
            if(dialog==null||inSettings)return;
            inSettings=true;
            handler.removeCallbacks(refreshTick);
            dialog.hide();
            openSettings.run();
        });
        View switchView=new AodIcon(activity,split?AodIcon.Symbol.DASHBOARD:AodIcon.Symbol.MAP,
                split?"Show matte black dashboard":"Show detailed map");
        switchView.setOnClickListener(v->switchMode(host,split?3:2));
        tools.addView(switchView,new LinearLayout.LayoutParams(dp(48),dp(48)));
        tools.addView(gear,new LinearLayout.LayoutParams(dp(48),dp(48)));
        activeBoosts=new LinearLayout(activity);
        activeBoosts.setGravity(Gravity.CENTER);
        activeBoosts.setPadding(dp(8),0,dp(8),0);
        stack.addView(activeBoosts,new LinearLayout.LayoutParams(-1,dp(34)));
        for(int i=0;i<4;i++){
            LinearLayout badge=new LinearLayout(activity);
            badge.setGravity(Gravity.CENTER);
            activeBoosts.addView(badge,new LinearLayout.LayoutParams(0,-1,1));
            badge.addView(new AodBoostIcon(activity,i),new LinearLayout.LayoutParams(dp(22),dp(22)));
            TextView timer=boostTimer[i]=line(badge,13,WHITE,0);
            timer.setPadding(dp(5),0,0,0);
            timer.setSingleLine(true);
            timer.setAutoSizeTextTypeUniformWithConfiguration(dp(9),dp(13),1,android.util.TypedValue.COMPLEX_UNIT_PX);
        }
        catchNotice.setPadding(dp(16),0,dp(16),dp(6));
        stack.addView(catchNotice,new LinearLayout.LayoutParams(-1,Math.max(dp(25),catchNotice.getLineHeight()+dp(6))));
        if(split){
            map=new PowerMapView(activity);
            FrameLayout stage=new FrameLayout(activity);
            stage.addView(map,new FrameLayout.LayoutParams(-1,-1));
            battlePanel=new BattlePanel(activity,map);
            battlePanel.setVisibility(View.GONE);
            stage.addView(battlePanel,new FrameLayout.LayoutParams(-1,-1));
            stack.addView(stage,new LinearLayout.LayoutParams(-1,0,compact?.38f:.31f));
        }
        int gap=dp(3);
        LinearLayout statsBox=section(center,"Session gains",0,1);
        LinearLayout first=metricRow(statsBox),second=metricRow(statsBox);
        TextView xVal=metric(first,"XP gained",MINT);
        TextView dVal=metric(first,"Stardust",MINT);
        TextView sVal=metric(first,"Elapsed",WHITE);
        TextView cVal=metric(second,"Caught  ›",MINT);
        View caughtTile=(View)cVal.getParent();
        caughtTile.setFocusable(true);
        caughtTile.setMinimumHeight(dp(48));
        caughtTile.setOnClickListener(v->showCatchHistory(root));
        dpadBackForHistory();
        TextView pVal=metric(second,"Stops spun",WHITE);
        TextView kVal=metric(second,"Walked",WHITE);
        LinearLayout levelBox=card(center,-1,split?5:10);
        LinearLayout levelRow=new LinearLayout(activity);
        levelRow.setGravity(Gravity.CENTER_VERTICAL);
        levelBox.addView(levelRow,new LinearLayout.LayoutParams(-1,-2));
        levelTitle=new TextView(activity);
        levelTitle.setTextColor(SOFT);
        size(levelTitle,14);
        levelRow.addView(levelTitle,new LinearLayout.LayoutParams(0,-2,1));
        levelTitle.setSingleLine(true);
        levelTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        xpGain=new TextView(activity);
        xpGain.setSingleLine(true);
        xpGain.setTextColor(MINT);
        size(xpGain,14);
        xpGain.setFontFeatureSettings("tnum");
        levelRow.addView(xpGain,new LinearLayout.LayoutParams(-2,-2));
        levelBox=foldable(levelBox,levelRow,"Trainer level",2);
        levelBar=new XpBar();
        LinearLayout.LayoutParams barParams=new LinearLayout.LayoutParams(-1,Math.max(1,dp(4)));
        barParams.topMargin=dp(6);
        levelBox.addView(levelBar,barParams);
        levelNumbers=line(levelBox,12,SOFT,4);
        LinearLayout live=card(center,-1,10);
        sessionTitle=line(live,11,MINT,0);
        sessionTitle.setMaxLines(1);
        sessionTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sessionTitle.setLetterSpacing(.055f);
        sessionTitle.setTypeface(Typeface.DEFAULT_BOLD);
        live=foldable(live,sessionTitle,"Automation",4);
        modeValue=statRow(live,"Mode",WHITE,false,0);
        cycle=statRow(live,"Cycle",WHITE,false,gap);
        action=statRow(live,"Current",MINT,false,gap);
        planned=statRow(live,"Next",WHITE,false,gap);
        travel=statRow(live,"Movement",WHITE,false,gap);
        pilot=statRow(live,"Autopilot",SOFT,false,gap);
        for(TextView detail:new TextView[]{action,planned,travel}){
            detail.setLines(2);
            detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        actionControls=new LinearLayout(activity);
        LinearLayout.LayoutParams controlsParams=new LinearLayout.LayoutParams(-1,-2);
        controlsParams.topMargin=dp(12);
        live.addView(actionControls,controlsParams);
        pauseAction=controlButton("Pause",MINT);
        skipAction=controlButton("Skip",WHITE);
        stopAction=controlButton("Stop",0xffffa49b);
        pauseAction.setOnClickListener(v->{
            if(!SpinCooldownController.managing())return;
            if(SpinCooldownCoordinator.paused)SpinCooldownCoordinator.resume();else SpinCooldownCoordinator.pause();
            updateDisplayAndSchedule();
        });
        skipAction.setOnClickListener(v->{if(SpinCooldownController.managing())SpinCooldownCoordinator.skipCurrent();});
        stopAction.setOnClickListener(v->{Control.stopAction();updateDisplayAndSchedule();});

        LinearLayout collection=section(center,"Collection",10,8);
        spinCount=statRow(collection,"PokéStops · 24h",WHITE,false,gap);
        LinearLayout timing=new LinearLayout(activity);
        timing.setGravity(Gravity.CENTER_VERTICAL);
        collection.addView(timing,new LinearLayout.LayoutParams(-1,-2));
        slotLabel=line(timing,11,SOFT,4);
        countdown=line(timing,11,MINT,4);
        countdown.setGravity(Gravity.END);
        countdown.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1f));
        slotTime=line(collection,10,SOFT,0);
        slotTime.setGravity(Gravity.END);
        catchValue=statRow(collection,"Catching",WHITE,false,gap);
        spinValue=statRow(collection,"Spinning",WHITE,false,gap);
        LinearLayout history=section(center,"Activity",10,16);
        estimateValue=statRow(history,"Cycle estimate",WHITE,false,gap);
        breakValue=statRow(history,"Next break",WHITE,false,gap);
        completed=statRow(history,"Completed",WHITE,false,gap);
        skippedValue=statRow(history,"Skipped",WHITE,false,gap);
        reasonValue=statRow(history,"Last skipped",SOFT,false,gap);
        // Reserve one row per timestamp so catches never shift the sections below.
        recent=line(history,12,SOFT,10);
        recent.setLines(2);
        recent.setEllipsize(android.text.TextUtils.TruncateAt.END);
        managerInfo=line(history,13,SOFT,10);
        managerInfo.setVisibility(View.GONE);
        managerInfo.setLineSpacing(dp(3),1);
        restart=line(history,13,SOFT,4);
        LinearLayout bag=section(center,"Item bag",10,32);
        bagValue=statRow(bag,"Items held",WHITE,false,0);
        freeSpace=statRow(bag,"Free space",SOFT,false,gap);
        String[] names={"Poké Balls","Great Balls","Ultra Balls"};
        for(int i=0;i<3;i++)ballValues[i]=statRow(bag,names[i],WHITE,false,gap);
        divide(bag);
        for(int i=0;i<4;i++)addBoost(bag,i);
        LinearLayout shiny=section(center,"Shiny hunting",10,128);
        shinyCard=(View)shiny.getParent();
        shinyCard.setVisibility(View.GONE);
        LinearLayout shinyHeader=(LinearLayout)((LinearLayout)shiny.getParent()).getChildAt(0);
        TextView shinyCatchesBtn=new TextView(activity);
        shinyCatchesBtn.setText("Catches ›");
        shinyCatchesBtn.setTextColor(MINT);
        size(shinyCatchesBtn,12);
        shinyCatchesBtn.setGravity(Gravity.CENTER);
        shinyCatchesBtn.setPadding(dp(10),dp(4),dp(10),dp(4));
        shinyCatchesBtn.setBackground(Theme.shape(activity,0xff101514,0xff202927,10));
        shinyCatchesBtn.setContentDescription("Open shiny catches");
        shinyCatchesBtn.setOnClickListener(v->showCatchHistory(root,true));
        LinearLayout.LayoutParams btnLp=new LinearLayout.LayoutParams(-2,dp(28));
        btnLp.rightMargin=dp(10);
        shinyHeader.addView(shinyCatchesBtn,shinyHeader.getChildCount()-1,btnLp);
        String[] stats={"Scanner","Pokémon checked","Shinies found","Shinies caught","Shinies fled",
                        "Encounters · 24h","Last shiny","Last shiny IV"};
        for(int i=0;i<stats.length;i++)shinyStats[i]=statRow(shiny,stats[i],i==0||i==2?MINT:WHITE,false,i==0?0:gap);
        shinyStats[0].setLines(2);
        shinyStats[0].setEllipsize(android.text.TextUtils.TruncateAt.END);
        ((View)shinyStats[3].getParent()).setOnClickListener(v->showCatchHistory(root,true));
        TextView shinyNote=line(shiny,11,SOFT,6);
        shinyNote.setText("Area Catch is disabled while Shiny Scanner is on.");
        LinearLayout gyms=section(center,"Gym defence",10,64);
        defenderCount=statRow(gyms,"Defending",MINT,false,gap);
        defenderCoins=statRow(gyms,"Coins earned today",WHITE,false,gap);
        defenderRows=new LinearLayout(activity);
        defenderRows.setOrientation(LinearLayout.VERTICAL);
        gyms.addView(defenderRows,new LinearLayout.LayoutParams(-1,-2));
        Button returnBtn = new Button(activity);
        returnBtn.setText("Return to game");
        returnBtn.setAllCaps(false);
        size(returnBtn,14);
        returnBtn.setTypeface(Typeface.DEFAULT_BOLD);
        returnBtn.setTextColor(0xFFE6E6E6);
        returnBtn.setMinHeight(dp(46));
        returnBtn.setPadding(dp(30), dp(10), dp(30), dp(10));
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(0x0EFFFFFF);
        btnBg.setStroke(Math.max(1, dp(1)), 0x2EFFFFFF);
        btnBg.setCornerRadius(dp(23));
        returnBtn.setBackground(btnBg);
        returnBtn.setOnClickListener(v -> {
            Control.setScreenBlankActive(false);
            dismiss();
            if (onReturn != null) onReturn.run();
        });
        LinearLayout.LayoutParams btnParams = new LinearLayout.LayoutParams(-2, -2);
        size(returnBtn,14);
        btnParams.topMargin=dp(4);btnParams.bottomMargin=dp(6);
        android.widget.ScrollView scroll=new android.widget.ScrollView(activity);
        scroll.setFillViewport(false);scroll.setClipToPadding(false);
        scroll.addView(center,new FrameLayout.LayoutParams(-1,-2));
        if(split){
            LinearLayout lower=new LinearLayout(activity);
            lower.setGravity(Gravity.CENTER_HORIZONTAL);
            lower.setOrientation(LinearLayout.VERTICAL);
            stack.addView(lower,new LinearLayout.LayoutParams(-1,0,compact?.62f:.69f));
            lower.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            resumeWalk=new Button(activity);resumeWalk.setAllCaps(false);resumeWalk.setText("Resume AutoWalk");
            resumeWalk.setVisibility(MapWalkDetour.canResume()?View.VISIBLE:View.GONE);
            resumeWalk.setOnClickListener(v->{try{MapWalkDetour.resume();}
                catch(IllegalArgumentException e){android.widget.Toast.makeText(activity,e.getMessage(),0).show();}
                resumeWalk.setVisibility(MapWalkDetour.canResume()?View.VISIBLE:View.GONE);
            });
            lower.addView(resumeWalk,new LinearLayout.LayoutParams(-2,-2));
            lower.addView(returnBtn,btnParams);
        }else{
            center.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
            stack.setGravity(Gravity.CENTER_HORIZONTAL);
            stack.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            stack.addView(returnBtn,btnParams);
        }
        this.content = center;
        this.sessionVal = sVal;
        this.xpVal = xVal;
        this.dustVal = dVal;
        this.caughtVal = cVal;
        this.stopsVal = pVal;
        this.kmVal = kVal;
        this.lastShiftMinute = -1L;

        updateDisplayAndSchedule();
        host.addView(root, new FrameLayout.LayoutParams(-1, -1));
        if (host.getChildCount() > 1) host.removeViewAt(0);
    }

    private LinearLayout catchPage;
    private android.widget.ListView catchList;
    private TextView catchHeading;
    private CatchAdapter catchAdapter;
    private int catchRevision;
    private boolean shinyHistoryOnly;
    private long sessionCatchTotal;

    private void dpadBackForHistory(){
        dialog.setOnKeyListener((d,key,event)->{
            if(key!=android.view.KeyEvent.KEYCODE_BACK||catchPage==null)return false;
            if(event.getAction()==android.view.KeyEvent.ACTION_UP)closeCatchHistory();
            return true;
        });
    }

    private void closeCatchHistory(){
        if(catchPage==null)return;
        ViewGroup parent=(ViewGroup)catchPage.getParent();
        if(parent!=null)parent.removeView(catchPage);
        catchPage=null;catchAdapter=null;catchList=null;catchHeading=null;
    }

    private void showCatchHistory(FrameLayout root){showCatchHistory(root,false);}
    private void showCatchHistory(FrameLayout root,boolean shinyOnly){
        if(catchPage!=null)return;
        shinyHistoryOnly=shinyOnly;
        catchPage=new LinearLayout(activity);
        catchPage.setOrientation(LinearLayout.VERTICAL);
        catchPage.setBackgroundColor(Color.BLACK);
        catchPage.setClickable(true);
        catchPage.setPadding(dp(16),dp(8),dp(16),dp(12));
        LinearLayout header=new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        catchPage.addView(header,new LinearLayout.LayoutParams(-1,-2));
        Button back=new Button(activity);
        back.setText("‹ Back");back.setAllCaps(false);back.setTextColor(MINT);
        back.setBackground(Theme.shape(activity,0xff101514,0xff202927,12));
        back.setOnClickListener(v->closeCatchHistory());
        header.addView(back,new LinearLayout.LayoutParams(dp(84),dp(44)));
        catchHeading=line(header,16,MINT,0);
        catchHeading.setPadding(dp(14),0,0,0);
        catchHeading.setTypeface(Theme.medium());
        catchHeading.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        line(catchPage,12,SOFT,12).setText("Newest first  ·  IVs in Attack / Defense / HP order");
        divide(catchPage);
        catchList=new android.widget.ListView(activity);
        catchList.setBackgroundColor(Color.BLACK);
        catchList.setCacheColorHint(Color.BLACK);
        catchList.setDivider(new android.graphics.drawable.ColorDrawable(0xff1a2624));
        catchList.setDividerHeight(Math.max(1,dp(1)));
        catchPage.addView(catchList,new LinearLayout.LayoutParams(-1,0,1));
        TextView empty=line(catchPage,14,SOFT,18);
        empty.setText(shinyOnly?"No shiny catches recorded yet.":"No catch details yet. New catches will appear here.");
        catchList.setEmptyView(empty);
        catchAdapter=new CatchAdapter();
        catchList.setAdapter(catchAdapter);
        catchRevision=-1;
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,-1);
        lp.topMargin=dp(60);
        root.addView(catchPage,lp);
        refreshCatchHistory();
    }

    private void refreshCatchHistory(){
        if(catchPage==null)return;
        AodCatches data=Control.aodCatches;
        int revision=data.revision();
        int recorded=data.size();
        String totals=sessionCatchTotal>recorded?recorded+" of "+sessionCatchTotal:Integer.toString(recorded);
        textIfChanged(catchHeading,shinyHistoryOnly?"Shiny catches · "+catchAdapter.count:"Session catches · "+totals);
        if(revision==catchRevision)return;
        catchRevision=revision;
        int first=catchList.getFirstVisiblePosition();
        View top=catchList.getChildAt(0);
        int offset=top==null?0:top.getTop();
        int previous=catchAdapter.count;
        catchAdapter.rebuild(data);
        int added=catchAdapter.count-previous;
        if(shinyHistoryOnly)textIfChanged(catchHeading,"Shiny catches · "+catchAdapter.count);
        catchAdapter.notifyDataSetChanged();
        if(first>0&&added>0)catchList.setSelectionFromTop(first+added,offset);
    }

    private final class CatchAdapter extends android.widget.BaseAdapter {
        final org.json.JSONObject names=PokemonSpeciesDialog.readNames(activity);
        final java.util.ArrayList<Integer> indices=new java.util.ArrayList<>();
        int count;
        void rebuild(AodCatches data){
            indices.clear();
            for(int i=data.size()-1;i>=0;i--)if(!shinyHistoryOnly||data.entry(i).shiny)indices.add(i);
            count=indices.size();
        }
        public int getCount(){return count;}
        public long getItemId(int position){return count-1-position;}
        public AodCatches.Notice getItem(int position){
            return Control.aodCatches.entry(indices.get(position));
        }
        public boolean areAllItemsEnabled(){return false;}
        public boolean isEnabled(int position){return false;}
        public View getView(int position,View recycled,ViewGroup parent){
            LinearLayout row=(LinearLayout)recycled;
            if(row==null){
                row=new LinearLayout(activity);row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(0,dp(12),0,dp(12));
                LinearLayout title=new LinearLayout(activity);
                title.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(title,new LinearLayout.LayoutParams(-1,-2));
                TextView name=line(title,15,WHITE,0);name.setTypeface(Theme.medium());
                name.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
                line(title,12,MINT,0);
                line(row,13,SOFT,5);
            }
            AodCatches.Notice item=getItem(position);
            LinearLayout title=(LinearLayout)row.getChildAt(0);
            ((TextView)title.getChildAt(0)).setText(item.name(names));
            TextView status=(TextView)title.getChildAt(1);
            status.setText(item.status());
            status.setTextColor("transferred".equals(item.state)?SOFT:MINT);
            ((TextView)row.getChildAt(1)).setText((item.cp>0?"CP "+item.cp+"   ·   ":"")
                +item.percent()+" IV   ·   "+item.atk+" / "+item.def+" / "+item.hp);
            return row;
        }
    }

    private void switchMode(FrameLayout host, int mode) {
        if (closed || !showing || dialog == null || !dialog.isShowing()
                || activity.isFinishing() || activity.isDestroyed()) return;
        closeCatchHistory();
        Control.setPowerMode(mode);
        renderMode(host);
    }

    private TextView clockCell(LinearLayout row,int color){
        TextView cell=new TextView(activity);
        cell.setTextColor(color);
        cell.setTypeface(Theme.medium());
        cell.setFontFeatureSettings("tnum");
        size(cell,16);
        cell.setMaxLines(2);
        cell.setAutoSizeTextTypeUniformWithConfiguration(dp(10),dp(18),1,android.util.TypedValue.COMPLEX_UNIT_PX);
        row.addView(cell,new LinearLayout.LayoutParams(0,dp(54),1));
        cell.setGravity(Gravity.CENTER_VERTICAL);
        return cell;
    }
    private Button controlButton(String name,int tint){
        Button button=new Button(activity);
        button.setAllCaps(false);button.setText(name);size(button,13);
        button.setTextColor(tint);button.setMinWidth(0);button.setPadding(0,0,0,0);
        button.setBackground(Theme.shape(activity,0xff101514,0xff202927,12));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),1);
        lp.setMarginEnd(dp(4));actionControls.addView(button,lp);
        return button;
    }
    private LinearLayout section(LinearLayout parent,String title,int gap,int bit){
        LinearLayout box=card(parent,-1,gap);
        TextView header=line(box,13,MINT,0);
        header.setTypeface(Theme.medium());
        header.setText(title);
        header.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        return foldable(box,header,title,bit);
    }

    private LinearLayout foldable(LinearLayout box,View title,String name,int bit){
        box.removeView(title);
        LinearLayout header=new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(44));
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView arrow=line(header,16,MINT,0);
        arrow.setText("▾");
        box.addView(header,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout body=card(box,-1,0);
        header.setFocusable(true);
        android.content.SharedPreferences layout=SettingsBackup.dashboard(activity);
        Runnable sync=()->{
            boolean expand=(layout.getInt(PresetBackup.LAYOUT,0)&bit)==0;
            body.setVisibility(expand?View.VISIBLE:View.GONE);
            arrow.setText(expand?"▾":"▸");
            arrow.setContentDescription((expand?"Collapse ":"Expand ")+name);
        };
        sync.run();
        layoutUpdates.add(sync);
        header.setOnClickListener(v->{
            int mask=layout.getInt(PresetBackup.LAYOUT,0);
            layout.edit().putInt(PresetBackup.LAYOUT,mask^bit).apply();
            sync.run();
        });
        return body;
    }

    private void addBoost(LinearLayout bag,int i){
        LinearLayout row=new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0,dp(5),0,dp(5));
        bag.addView(row,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams icon=new LinearLayout.LayoutParams(dp(24),dp(24));
        icon.setMarginEnd(dp(10));
        row.addView(new AodBoostIcon(activity,i),icon);
        LinearLayout info=card(row,-1,0);
        info.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        boostName[i]=line(info,13,WHITE,0);
        boostState[i]=line(info,12,SOFT,3);
        Button use=useBoost[i]=new Button(activity);
        use.setAllCaps(false);use.setText("Use now");size(use,12);
        use.setContentDescription("Use "+AodBoosts.NAMES[i]+" now");
        use.setTextColor(MINT);use.setBackground(Theme.shape(activity,0xff101514,0xff202927,12));
        row.addView(use,new LinearLayout.LayoutParams(dp(96),dp(44)));
        use.setOnClickListener(v->{
            Control.aodBoosts.request(i,android.os.SystemClock.elapsedRealtime());
            updateBoosts();
        });
    }

    private void updateBoosts(){
        long now=android.os.SystemClock.elapsedRealtime();
        AodBoosts boosts=Control.aodBoosts;
        boolean any=false;
        for(int i=0;i<4;i++){
            String timer=boosts.timer(i,now);
            boolean active=!timer.isEmpty();
            any|=active;
            View badge=activeBoosts.getChildAt(i);
            badge.setVisibility(active?View.VISIBLE:View.GONE);
            if(active){
                textIfChanged(boostTimer[i],timer);
                badge.setContentDescription(AodBoosts.NAMES[i]+("—".equals(timer)?", time unknown":", "+timer+" remaining"));
            }
            boostState[i].setTextColor(active?MINT:SOFT);
            textIfChanged(boostName[i],boosts.name(i,now));
            textIfChanged(boostState[i],boosts.status(i,now));
            boolean enabled=boosts.available(i,now);
            useBoost[i].setEnabled(enabled);
            useBoost[i].setAlpha(enabled?1f:.4f);
        }
        activeBoosts.setVisibility(any?View.VISIBLE:View.GONE);
    }
    private LinearLayout metricRow(LinearLayout parent){
        LinearLayout row=new LinearLayout(activity);
        row.setBaselineAligned(false);
        parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
        return row;
    }
    private TextView metric(LinearLayout row,String label,int tint){
        LinearLayout cell=new LinearLayout(activity);
        cell.setOrientation(LinearLayout.VERTICAL);
        row.addView(cell,new LinearLayout.LayoutParams(0,-2,1));
        cell.setPadding(0,dp(5),0,0);
        TextView value=line(cell,16,tint,2);
        line(cell,10,SOFT,0).setText(label);
        value.setTypeface(Typeface.create("sans-serif-light",0));value.setMaxLines(1);
        value.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(21)));
        value.setAutoSizeTextTypeUniformWithConfiguration(dp(10),dp(17),1,android.util.TypedValue.COMPLEX_UNIT_PX);
        return value;
    }
    private LinearLayout card(LinearLayout parent, int width, int gap) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2);
        params.topMargin = dp(gap);
        parent.addView(box, params);
        return box;
    }

    private void divide(LinearLayout box) {
        View rule = new View(activity);
        rule.setBackgroundColor(0x16FFFFFF);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        params.topMargin = params.bottomMargin = dp(8);
        box.addView(rule, params);
    }

    private TextView line(LinearLayout parent, int size, int color, int gap) {
        TextView text = new TextView(activity);
        text.setTextColor(color);
        size(text,size);
        text.setFontFeatureSettings("tnum");
        text.setIncludeFontPadding(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.topMargin = dp(gap);
        parent.addView(text, params);
        return text;
    }

    private void updateActivity(long now, BattleFeed.Frame frame) {
        int limit = SpinCounter.limit();
        SessionStatsHistory.SpinRefreshEstimate estimate = SessionStats.stopsRefreshEstimate(limit - 1);
        long count = estimate == null ? -1 : estimate.currentStops24h;
        spinCount.setText(count < 0 ? "—" : String.format(Locale.US, "%,d / %,d", count, limit));
        slotTime.setText("");
        if (count >= 0 && count < limit) {
            long free = limit - count;
            slotLabel.setText("Available now");
            countdown.setText(String.format(Locale.US, "%,d %s", free, free == 1 ? "spin" : "spins"));
        } else if (estimate != null && estimate.refreshAt > now) {
            long sec = (estimate.refreshAt - now + 999) / 1000;
            slotLabel.setText("Next slot in");
            long minutes=(sec+59)/60;
            textIfChanged(countdown,(minutes>=60?minutes/60+"h ":"")+minutes%60+"m");
            slotTime.setText("≈ " + DateFormat.getTimeFormat(activity).format(new Date(estimate.refreshAt)));
        } else {
            slotLabel.setText("Next slot");
            countdown.setText("Checking…");
        }
        SpinCooldownPreferences plan=SpinCooldownController.preferences();
        boolean managed=SpinCooldownController.managing();
        boolean auto=Control.autopilotOn();
        boolean paused=SpinCooldownCoordinator.paused;
        boolean resting=SpinCooldownCoordinator.resting();
        String status=managed?(paused?"AUTOMATION PAUSED":resting?"SCHEDULED BREAK":"AUTOMATION RUNNING"):
                auto?"AUTOPILOT RUNNING":"SESSION OVERVIEW";
        if(map!=null&&managed&&!paused&&!resting)status+="  ·  "+SpinCooldownCoordinator.dashboardActivity(plan);
        textIfChanged(sessionTitle,status);
        sessionTitle.setTextColor(paused||resting?0xffffca81:MINT);
        String mode=managed?(!plan.preset.isEmpty()?plan.preset:SpinCooldownPreferences.MODES[plan.mode]):
                auto?"Autopilot":"Manual";
        textIfChanged(modeValue,mode);
        textIfChanged(cycle,managed?SpinCooldownCoordinator.cycleProgress(plan):"—");
        textIfChanged(action,managed?SpinCooldownCoordinator.dashboardActivity(plan):
                frame!=null?frame.activityLabel():auto?Control.vgpStatus():"—");
        textIfChanged(planned,managed?SpinCooldownCoordinator.dashboardNext(plan):"—");
        textIfChanged(pilot,auto?"On":"Off");
        MotionEngine.RouteProgress route=Control.engine.routeProgress();
        String movement=Control.engine.walking?"Walking to "+SpinCooldownCoordinator.destination():"Stationary";
        if(route.active){
            double speed=Control.engine.speedKmh;
            movement+=String.format(Locale.US," · %,.0f m",route.remainingMeters);
            if(speed>0)movement+=" · ~"+SpinCooldownState.formatShortDuration((long)(3600*route.remainingMeters/speed));
        }
        textIfChanged(travel,movement);
        actionControls.setVisibility(managed?View.VISIBLE:View.GONE);
        textIfChanged(pauseAction,paused?"Resume":"Pause");
        skipAction.setEnabled(managed&&SpinCooldownCoordinator.busy()&&!paused);
        skipAction.setAlpha(skipAction.isEnabled()?1f:.45f);
        int lanes=Control.vgpRunningLanes();
        textIfChanged(catchValue,(lanes&1)!=0?"Active":"Idle");
        textIfChanged(spinValue,(lanes&2)!=0?"Active":"Idle");
        catchValue.setTextColor((lanes&1)!=0?MINT:SOFT);
        spinValue.setTextColor((lanes&2)!=0?MINT:SOFT);
        updateBoosts();
        updateStock(managed?plan.reserve:SmartCatchSettings.bagReserves());
        textIfChanged(estimateValue,managed?SpinCooldownCoordinator.cycleEstimate(plan):"—");
        textIfChanged(breakValue,managed?SpinCooldownCoordinator.nextBreak(plan):"—");
        textIfChanged(completed,managed?activities(SpinCooldownCoordinator.completedCount()):"—");
        textIfChanged(skippedValue,managed?activities(SpinCooldownCoordinator.skippedCount()):"—");
        textIfChanged(reasonValue,managed?SpinCooldownCoordinator.skipReason():"—");
        textIfChanged(recent,SpinCooldownController.recentActions(now));
        String summary=managed?SpinCooldownCoordinator.details():"";
        boolean showScanner=SpinCooldownController.scannerConfigured();
        shinyCard.setVisibility(showScanner?View.VISIBLE:View.GONE);
        if(showScanner){
            String[] scan=ShinyScanner.dashboard();
            for(int i=0;i<scan.length;i++)textIfChanged(shinyStats[i],scan[i]);
        }
        updateDefenders(managed&&plan.autoGym?plan.defenderGoal:0);
        if(map!=null){
            if(frame!=null)summary+="\n"+frame.activityLabel();
            if(AutoGym.running())summary+="\n"+AutoGym.status();
            if(AutoRaid.running())summary+="\n"+AutoRaid.status();
            if(!AutoGym.lastScan.isEmpty())summary+="\n"+AutoGym.lastScan;
            if(!AutoGym.defenderScan.isEmpty())summary+="\n"+AutoGym.defenderScan;
            summary+="\nArea Catch · "+(Control.areaCatch()==0?(ShinyScanner.enabled()||SpinCooldownController.scanMode()>0?"Off (Shiny Scanner on)":"Off"):Control.areaCatch()+" m")+
                     "    Area Spin · "+(Control.radiusSpin()?"On":"Off");
        }
        managerInfo.setVisibility(summary.isEmpty()?View.GONE:View.VISIBLE);
        textIfChanged(managerInfo,summary);
        String timer = OverlayOptions.restartText(activity).trim();
        restart.setVisibility(timer.isEmpty() ? View.GONE : View.VISIBLE);
        restart.setText(timer);
    }

    private void updateDefenders(int target){
        DefenderGoal.Display d=AutoGym.defenderDisplay();
        textIfChanged(defenderCount,d.count<0?"Roster unavailable":d.count==0?"No Pokémon defending":d.count+(target>0?" / "+target:"")+" Pokémon");
        textIfChanged(defenderCoins,d.earned<0?"Waiting for PokéCoin status":
            d.earned==DefenderGoal.CAP?"50 / 50 · Daily cap reached":
            !d.coinsFresh?d.earned+" earned · refreshing":
            d.total<0?d.earned+" earned today":d.earned+" earned · "+d.total+"/50 projected");
        defenderRows.setVisibility(d.count>0?View.VISIBLE:View.GONE);
        if(d.count<=0)return;
        org.json.JSONObject table=PokemonSpeciesDialog.readNames(activity);
        while(defenderRows.getChildCount()>d.count)defenderRows.removeViewAt(d.count);
        for(int i=0;i<d.count;i++){
            if(i==defenderRows.getChildCount()){
                LinearLayout row=new LinearLayout(activity);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
                params.topMargin=dp(6);
                defenderRows.addView(row,params);
                TextView label=line(row,13,SOFT,0);
                label.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
                label.setSingleLine(true);
                label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                label.setPadding(0,0,dp(8),0);
                line(row,13,WHITE,0);
            }
            LinearLayout row=(LinearLayout)defenderRows.getChildAt(i);
            int dex=d.species[i];
            String name=dex<=0?"Defender "+(i+1):table==null?"#"+dex:table.optString(""+dex,"#"+dex);
            textIfChanged((TextView)row.getChildAt(0),name);
            textIfChanged((TextView)row.getChildAt(1),d.durations[i]);
        }
    }

    private static String activities(int count){return count+(count==1?" activity":" activities");}
    private static CharSequence clockText(String value){
        int boundary=value.indexOf("  ");
        if(boundary<0)return value;
        String time=value.substring(boundary+2);
        int date=time.indexOf(" · ");
        String label=value.substring(0,boundary)+(date<0?"":time.substring(date));
        android.text.SpannableString text=new android.text.SpannableString(label+"\n"+(date<0?time:time.substring(0,date)));
        text.setSpan(new android.text.style.RelativeSizeSpan(.66f),0,label.length(),33);
        text.setSpan(new android.text.style.ForegroundColorSpan(SOFT),0,label.length(),33);
        return text;
    }
    private void updateStock(int[] reserve){
        String[] stock=Control.managerStock().split("\\|",-1);
        boolean valid=stock.length==5;
        String free="—";
        if(valid){
            try{free=String.valueOf(Math.max(0,Integer.parseInt(stock[1])-Integer.parseInt(stock[0])));}
            catch(NumberFormatException invalid){valid=false;}
        }
        textIfChanged(freeSpace,free);
        long age=Control.stockAgeSeconds();
        String stale=age<12?"":"\nLast known · "+age+"s ago";
        textIfChanged(bagValue,valid?stock[0]+" / "+stock[1]+stale:"Refreshing…");
        for(int i=0;i<3;i++){
            String count=valid?stock[i+2]:"—";
            int lines=reserve[i]>0?2:1;
            if(ballValues[i].getMaxLines()!=lines)ballValues[i].setLines(lines);
            if(reserve[i]>0)count+="\nReserve "+reserve[i];
            textIfChanged(ballValues[i],count);
        }
    }

    private TextView statRow(LinearLayout parent, String label, int valueColor, boolean boldLabel, int topMarginDp) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.topMargin = topMarginDp;
        TextView name = new TextView(activity);
        name.setText(label);
        size(name,compact?11:12);
        name.setTextColor(boldLabel ? 0xFFA8A8A8 : SOFT);
        if (boldLabel) name.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView value = new TextView(activity);
        size(value,compact?11:12);
        value.setTextColor(valueColor);
        value.setTypeface(Typeface.DEFAULT);
        value.setFontFeatureSettings("tnum");
        value.setGravity(Gravity.END);
        value.setIncludeFontPadding(false);
        name.setIncludeFontPadding(false);
        row.setBaselineAligned(false);
        row.setGravity(Gravity.TOP);
        row.addView(value,new LinearLayout.LayoutParams(0,-2,1.25f));
        parent.addView(row, rowParams);
        return value;
    }

    private void updateDisplayAndSchedule() {
        handler.removeCallbacks(refreshTick);
        if (!showing || closed) return;
        try {
            refreshDashboard();
        } catch (RuntimeException error) {
            android.util.Log.w("PGRazor","AOD refresh failed",error);
        } finally {
            if(showing&&!closed&&!inSettings)handler.postDelayed(refreshTick, REFRESH_MS);
        }
    }

    private void refreshDashboard(){
        followSystemBrightness();
        long nowMs = System.currentTimeMillis();
        String pair=LocalTimeClock.pair(Control.locationKnown(),Control.engine.latitude,
            Control.engine.longitude,nowMs,DateFormat.is24HourFormat(activity),Locale.getDefault());
        int splitAt=pair.indexOf('\n');
        String game=pair.substring(0,splitAt).trim(),device=pair.substring(splitAt+1).trim();
        textIfChanged(clocks,clockText(deviceFirst?device:game));
        textIfChanged(secondClock,clockText(deviceFirst?game:device));
        BattleFeed.Frame frame=Control.battleFeed.frame(android.os.SystemClock.elapsedRealtime());
        if(map!=null){
            if(frame==null){
                battlePanel.setVisibility(View.GONE);
                map.setVisibility(View.VISIBLE);
                map.refresh();
            }else{
                if(battlePanel.getVisibility()!=View.VISIBLE)battlePanel.scrollTo(0,0);
                battlePanel.render(frame);
                battlePanel.setVisibility(View.VISIBLE);
                map.setVisibility(View.GONE);
            }
        }
        if(resumeWalk!=null)resumeWalk.setVisibility(map.getVisibility()==View.VISIBLE&&MapWalkDetour.canResume()?View.VISIBLE:View.GONE);
        AodCatches.Notice caught=Control.aodCatches.current(android.os.SystemClock.elapsedRealtime());
        if(caught!=null)textIfChanged(catchNotice,caught.label(PokemonSpeciesDialog.readNames(activity)));
        updateSessionStatsRows(nowMs);
        refreshCatchHistory();
        updateLevel();
        updateActivity(nowMs,frame);
        long currentMinute = nowMs / 60_000L;
        if (map==null && content != null && currentMinute != lastShiftMinute) {
            lastShiftMinute = currentMinute;
            int[] offset = SHIFT_DP[shiftStep % SHIFT_DP.length];
            content.setTranslationX(dp(offset[0]));
            content.setTranslationY(dp(offset[1]));
            shiftStep = (shiftStep + 1) % SHIFT_DP.length;
        }
    }

    // No animation or continuous drawing. Only the changed fill is invalidated.
    private final class XpBar extends View {
        private final Paint paint=new Paint();
        private float fraction=-1;
        XpBar(){super(activity);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        void fraction(float value){
            if(Float.compare(fraction,value)==0)return;
            fraction=value;invalidate();
        }
        @Override protected void onDraw(Canvas canvas){
            float radius=getHeight()/2f;
            paint.setColor(0xFF242424);
            canvas.drawRoundRect(0,0,getWidth(),getHeight(),radius,radius,paint);
            if(fraction>0){
                paint.setColor(0xFF4A9B80);
                canvas.drawRoundRect(0,0,getWidth()*fraction,getHeight(),radius,radius,paint);
            }
        }
    }
    private static void textIfChanged(TextView view,CharSequence text){
        if(!android.text.TextUtils.equals(text,view.getText()))view.setText(text);
    }
    private void updateLevel(){
        if(levelBar==null)return;
        TrainerXpProgress p=SessionStats.trainerProgress();
        String account=AccountProfiles.currentId();
        long now=android.os.SystemClock.elapsedRealtime();
        if(p==null||!xpAccount.equals(account)){
            xpAccount=account;previousXp=-1;gain=0;gainUntil=0;
        }
        if(p==null){
            textIfChanged(levelTitle,"Trainer level · —");
            textIfChanged(levelNumbers,"Waiting for game data");
            textIfChanged(xpGain,"");
            levelBar.fraction(0);
            return;
        }
        if(previousXp>=0&&p.totalXp>previousXp){
            long delta=p.totalXp-previousXp;
            gain=now<gainUntil?gain+delta:delta;
            gainUntil=now+5000;
        }else if(previousXp>=0&&p.totalXp<previousXp){gain=0;gainUntil=0;}
        previousXp=p.totalXp;
        textIfChanged(levelTitle,"Trainer level "+p.level);
        textIfChanged(xpGain,now<gainUntil?String.format(Locale.US,"+%,d XP",gain):"");
        textIfChanged(levelNumbers,p.max?String.format(Locale.US,"Max level · %,d XP",p.totalXp):
            String.format(Locale.US,"%,d / %,d XP",p.current,p.required));
        levelBar.fraction(p.fraction());
    }

    private void updateSessionStatsRows(long nowMs) {
        if (sessionVal == null) return;
        String elapsed = formatElapsed(Math.max(0L, nowMs - sessionActivatedAtMs));
        sessionVal.setText(elapsed);
        if (pendingBaseline) {
            long latestAt = SessionStats.latestTime();
            double[] snap = SessionStats.snapshotLatest();
            if (snap != null && latestAt > 0L) {
                baselineAtMs = latestAt;
                baselineValues = snap;
                pendingBaseline = false;
            }
        }
        if (pendingBaseline || baselineValues == null) {
            setStatValues("—", "+0", "—", "—", "—");
            return;
        }
        SessionStatsHistory.Change change = SessionStats.since(baselineAtMs, baselineValues);
        if (change == null) {
            double[] snap = SessionStats.snapshotLatest();
            long latestAt = SessionStats.latestTime();
            if (snap != null && latestAt > 0L) {
                baselineAtMs = latestAt;
                baselineValues = snap;
                change = SessionStats.since(baselineAtMs, baselineValues);
            }
        }
        if (change == null) {
            setStatValues("+0", "+0", "0", "0", "0.0 km");
            return;
        }
        long xp = Math.max(0L, Math.round(change.get(SessionStatsHistory.XP)));
        // The wallet can still be settling catches from the previous session.
        long dust = SessionStats.aodDust();
        long caught = Math.max(0L, Math.round(change.get(SessionStatsHistory.CAUGHT)));
        sessionCatchTotal=caught;
        long stops = Math.max(0L, Math.round(change.get(SessionStatsHistory.STOPS)));
        double km = Math.max(0.0, change.get(SessionStatsHistory.KM));
        setStatValues(
                String.format(Locale.US, "+%,d", xp),
                String.format(Locale.US, "+%,d", dust),
                String.format(Locale.US, "%,d", caught),
                String.format(Locale.US, "%,d", stops),
                String.format(Locale.US, "%.1f km", km));
    }

    private void setStatValues(String xp, String dust, String caught, String stops, String km) {
        if (xpVal != null) xpVal.setText(xp);
        if (dustVal != null) dustVal.setText(dust);
        if (caughtVal != null) {
            String shown=Control.aodCatches.size()>sessionCatchTotal?
                String.format(Locale.US,"%,d",Control.aodCatches.size()):caught;
            textIfChanged(caughtVal,shown);
            ((View)caughtVal.getParent()).setContentDescription("Caught "+shown+". Open session catches");
        }
        if (stopsVal != null) stopsVal.setText(stops);
        if (kmVal != null) kmVal.setText(km);
    }

    private static String formatElapsed(long elapsedMs) {
        long totalSec = elapsedMs / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m " + s + "s";
        return s + "s";
    }

    private float gameBrightness=-1f;
    // Unity may set a window override again after focus changes. Leave system settings untouched.
    private void followSystemBrightness(){
        Window game=activity.getWindow();
        if(game==null)return;
        android.view.WindowManager.LayoutParams attrs=game.getAttributes();
        if(attrs.screenBrightness>=0){
            gameBrightness=attrs.screenBrightness;
            attrs.screenBrightness=android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            game.setAttributes(attrs);
        }
    }
    private void dismiss() {
        closeCatchHistory();
        if(gameBrightness>=0){
            Window game=activity.getWindow();
            if(game!=null&&game.getAttributes().screenBrightness<0){
                android.view.WindowManager.LayoutParams attrs=game.getAttributes();
                attrs.screenBrightness=gameBrightness;
                game.setAttributes(attrs);
            }
            gameBrightness=-1f;
        }
        handler.removeCallbacks(refreshTick);
        if(showing){Control.aodCatches.reset();Control.aodBoosts.reset();}
        inSettings=false;clocks=secondClock=null;catchNotice=null;
        layoutUpdates.clear();
        showing = false;
        Dialog d = dialog;
        dialog = null;
        content = null;
        sessionVal = null;
        xpVal = null;
        dustVal = null;
        caughtVal = null;
        stopsVal = null;
        kmVal = null;
        baselineValues = null;
        battlePanel=null;
        map=null;
        resumeWalk=null;
        levelTitle=levelNumbers=xpGain=null;levelBar=null;
        previousXp=-1;gain=gainUntil=0;xpAccount="";
        spinCount = slotLabel = countdown = slotTime = cycle = action = completed = pilot = restart = null;
        if (d != null) {
            try { d.dismiss(); }
            catch (RuntimeException ignored) {}
        }
    }

    private int dp(float x) {
        return Math.round(x * (dashboardDensity>0?dashboardDensity:activity.getResources().getDisplayMetrics().density));
    }
}
