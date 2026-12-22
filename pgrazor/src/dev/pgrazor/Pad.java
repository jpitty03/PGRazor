package dev.pgrazor;

import android.animation.ValueAnimator;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.Locale;

/** An in-activity panel: no root or system-overlay permission needed. */
public final class Pad {
    final Activity activity;
    private final FrameLayout parent;
    // Every on-screen overlay lives in this full-screen layer so "Hide overlay" can hide them all at once;
    // the three-finger watcher brings them back.
    private final FrameLayout overlays;
    private View unhideWatcher;
    private boolean overlaysHidden;
    /** The game is in the picture-in-picture window: every overlay is hidden until it is full screen again. */
    private boolean pip;
    private AlertDialog hideOverlaysDialog;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Stick stick;
    // The full-screen settings body (switches, captions, sections) owns its own construction/refresh.
    private final SettingsPanel settings;
    private View launcher;
    private OverlayDrag launcherDrag;
    private VgpToggle vgpToggle;
    private HudRail downRail,sideRail;
    // True for the refresh after a tap on R: only that one animates the rails.
    private boolean railsTapped;
    // R was tapped while a game menu hides the rails: show them until the map is back.
    private boolean railsPeek;
    private long coveredSince;
    private View gameDim;private float gameDimShown;
    private int railsVersion=-1;
    private boolean welcomeOpened;
    private int appliedUiScale,appliedJoystickRadius;
    private int appliedWindowWidth,appliedWindowHeight;
    private final Rect appliedWindowBounds=new Rect();
    private LinearLayout joystickOverlay;
    private BerryOverlay encounterBerry;
    private Button cooldownTimer;
    // Small draggable overlay showing the local wall-clock time at the spoofed coordinates (not device time).
    private LocalTimeOverlay localTime;
    private TextView vgpActivity, buddyEmotionStatus, catchChance;
    private OverlayDrag catchChanceDrag;
    private OverlayDrag buddyEmotionDrag;
    private GymFeedOverlay gymFeedOverlay;
    private ShundoOverlay shundoOverlay;
    private NearbyOverlay nearbyOverlay;
    // Shiny Scanner: the latest shiny found, shown on the map until it expires or is tapped away; drag to move it.
    private TextView shinyBadge,shinyMark;private ShinyGate.Layer nonShinyMarks;private AreaRing.Layer areaRing;private TextView rewardsPill;private OverlayDrag shinyDrag;private AlertDialog shinyPopup;
    // Encounter counter badge (optional): this account's encounters in the last 24 hours; drag to move it.
    private TextView encounterBadge;private OverlayDrag encounterDrag;
    // Shiny Sniper's black screen: above the game, below PGRazor's overlays. Its hint fades after a few s.
    private FrameLayout blackScreen;private TextView blackHint;private boolean blackShown;
    private final ProximityPocketMode proximityPocketMode;
    private TextView gymAutomationStatus;
    private LiveCard liveCard;
    private OverlayDrag automationDrag;
    private OverlayDrag[] handles;
    private OverlayDrag gymFeedDrag, shundoDrag, nearbyDrag;
    private VgpMarker vgpMarker;
    private MapCatchBadge mapCatchBadge;
    // Draggable, position-persisting handles for the cooldown and VGP overlays.
    private OverlayDrag cooldownDrag, vgpDrag;
    private OverlayDrag localTimeDrag;
    private QuickMenu quickMenu;
    // Draggable, position-persisting Keep All / transfer-rules overlay button.
    private TransferToggle transferToggle;
    private OverlayDrag transferDrag;
    private GameRoutesOverlay gameRoutesOverlay;
    private OverlayDrag gameRoutesDrag;
    private TextView stickBanner,tapHint;
    private final Runnable hideTapHint=()->{if(tapHint!=null)tapHint.setVisibility(View.GONE);};
    private StatusPill statusPill;private OverlayDrag statusDrag;
    private final Runnable hideStickBanner = () -> { if (stickBanner != null) stickBanner.setVisibility(View.GONE); };

    private void showStickBanner(String message) {
        if (stickBanner == null || closed) return;
        handler.removeCallbacks(hideStickBanner);
        stickBanner.setText(message);
        stickBanner.setVisibility(View.VISIBLE);
        handler.postDelayed(hideStickBanner, 1800);
    }

    /** A short line at the top after a tap on a map button. */
    private void showTapHint(String message){
        if(tapHint==null||closed)return;
        handler.removeCallbacks(hideTapHint);
        tapHint.setText(message);tapHint.setTextColor(ink());tapHint.setBackground(SettingsUi.pillBackground(activity));tapHint.setVisibility(View.VISIBLE);tapHint.bringToFront();
        handler.postDelayed(hideTapHint,1600);
    }

    private int dp(float x){return SettingsUi.dp(activity,x);}
    private int ink(){return Theme.ink();}
    private int muted(){return Theme.muted();}
    private int surface(){return Theme.surface();}
    private int accent(){return Theme.accent();}
    private GradientDrawable rounded(int color,int radius){return SettingsUi.rounded(activity,color,radius);}
    private void styleTree(View view){SettingsUi.styleTree(activity,view);}
    private Context dialogContext(){return Theme.wrap(activity);}
    private TextView text(String label,int size,int color){return SettingsUi.text(activity,label,size,color);}
    private Button button(String label){return SettingsUi.button(activity,label);}

    /** Re-theme the overlays Pad owns, then the settings body. Invoked on dark/light toggle. */
    private void applyTheme(){
        settings.applyTheme();
        if(launcher!=null)launcher.invalidate();
        if(joystickOverlay!=null){joystickOverlay.setBackground(null);stick.setAlpha(0.78f);styleTree(joystickOverlay);stick.invalidate();}
        if(encounterBerry!=null)encounterBerry.invalidate();
        if(cooldownTimer!=null)cooldownTimer.setBackground(SettingsUi.pillBackground(activity));
        if(localTime!=null)localTime.applyTheme();
        // Status pill colours depend only on the theme; refresh() must not reallocate them every tick.
        for(TextView pill:new TextView[]{gymAutomationStatus,buddyEmotionStatus,catchChance,vgpActivity,encounterBadge,shinyBadge,rewardsPill}){
            if(pill!=null){pill.setBackground(SettingsUi.pillBackground(activity));pill.setTextColor(ink());}
        }
        if(liveCard!=null)liveCard.applyTheme();
        if(transferToggle!=null)transferToggle.invalidate();
        if(gameRoutesOverlay!=null)gameRoutesOverlay.invalidate();
        if(quickMenu!=null)quickMenu.applyTheme();
    }
    private void draggable(View handle,View target,boolean clickable){
        handle.setOnTouchListener(new View.OnTouchListener(){float downX,downY,originX,originY;boolean moved,held;
            // Taking the touch here turns off the system long press, so time it here.
            final Runnable hold=()->{held=true;handle.performLongClick();};
            public boolean onTouch(View v,MotionEvent e){int a=e.getActionMasked();if(a!=MotionEvent.ACTION_MOVE)v.removeCallbacks(hold);if(a==MotionEvent.ACTION_DOWN){held=false;if(clickable)v.postDelayed(hold,ViewConfiguration.getLongPressTimeout());downX=e.getRawX();downY=e.getRawY();originX=target.getX();originY=target.getY();moved=false;return true;}
                if(a==MotionEvent.ACTION_MOVE){if(held)return true;float dx=e.getRawX()-downX,dy=e.getRawY()-downY;if(Math.hypot(dx,dy)>dp(6))moved=true;if(moved){v.removeCallbacks(hold);Rect safe=UiViewport.bounds(parent);target.setX(UiViewportPolicy.clamp(originX+dx,safe.left,safe.right,OverlayDrag.visualWidth(target)));target.setY(UiViewportPolicy.clamp(originY+dy,safe.top,safe.bottom,OverlayDrag.visualHeight(target)));if(target==launcher)placeRails();}return true;}
                if(a==MotionEvent.ACTION_UP){if(!moved&&!held&&clickable)v.performClick();return true;}return true;}
        });
    }
    private final class RazorIcon extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        RazorIcon(Context c){super(c);setContentDescription("Open PGRazor settings. Drag to reposition.");setFocusable(true);setClickable(true);}
        private float squeeze=1;
        /** A short squeeze, as if the rails push out of R. The view scale belongs to the UI size setting. */
        void press(){ValueAnimator a=ValueAnimator.ofFloat(1f,.86f,1.04f,1f);a.setDuration(260);a.addUpdateListener(v->{squeeze=(Float)v.getAnimatedValue();invalidate();});a.start();}
        protected void onDraw(Canvas c){super.onDraw(c);float scale=Math.min(getWidth(),getHeight())/48f;c.save();c.scale(scale,scale);c.scale(squeeze,squeeze,24,24);
            paint.setStyle(Paint.Style.FILL);paint.setColor(surface());c.drawCircle(24,24,22.5f,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.3f);paint.setColor(Theme.border());c.drawCircle(24,24,22.1f,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(ink());
            Path r=new Path();r.moveTo(13,11);r.lineTo(29,11);r.lineTo(36,18);r.lineTo(29,26);r.lineTo(36,37);r.lineTo(26,37);r.lineTo(19,26);r.lineTo(19,37);r.lineTo(12,37);r.lineTo(17,19);r.lineTo(24,19);r.lineTo(23,22);r.lineTo(27,22);r.lineTo(30,18);r.lineTo(27,16);r.lineTo(12,16);r.close();c.drawPath(r,paint);
            // Status dot: the launcher doubles as a quiet "spoofing on" indicator.
            paint.setColor(Control.desiredEnabled()?accent():Theme.faint());c.drawCircle(38,38,3.6f,paint);
            c.restore();}
    }

    /** The short bar on top of the joystick; drag it to move the joystick. */
    private final class JoystickHandle extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        JoystickHandle(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() - dp(7), half = dp(14), thick = dp(2);
            paint.setColor(0x73000000); c.drawRoundRect(x - half - dp(1), y - thick - dp(1), x + half + dp(1), y + thick + dp(1), dp(3), dp(3), paint);
            paint.setColor(0xd9ffffff); c.drawRoundRect(x - half, y - thick, x + half, y + thick, dp(2), dp(2), paint);
        }
    }

    private long lastTick = SystemClock.elapsedRealtime(), lastLog, lastPositionCheck;
    private String lastPosition = "";
    private boolean closed, lastEnabled, launcherSpoofing;
    private AlertDialog stopRouteDialog;
    public Pad(Activity host) {
        activity = host;
        parent = (FrameLayout)host.getWindow().getDecorView();
        // Build the settings body first (not yet attached); it calls back through the narrow host
        // interface for the few overlay/joystick/engine actions Pad still owns.
        settings = new SettingsPanel(host, new SettingsPanel.Host(){
            public void refresh(){ Pad.this.refresh(); }
            public void applyTheme(){ Pad.this.applyTheme(); }
            public void releaseJoystick(boolean preserveWalk){ stick.release(preserveWalk); }
            public void setJoystickVisible(boolean visible){ stick.release(true); Control.setJoystickVisible(visible); refreshJoystickVisibility(); }
            public void openMap(){ openWorldMap(); }
            public void editLocation(){ edit(); }
            public void overlayPositions(){if(!closed)OverlayPositions.show(activity,handles);}
        });

        stick = new Stick(host);
        appliedJoystickRadius = Control.joystickRadius();
        int stickSize = stickSize();
        joystickOverlay = new LinearLayout(host); joystickOverlay.setOrientation(LinearLayout.VERTICAL);
        joystickOverlay.setClipChildren(false); joystickOverlay.setClipToPadding(false);
        View grip = new JoystickHandle(host); grip.setContentDescription("Drag to move the joystick"); joystickOverlay.addView(grip, new LinearLayout.LayoutParams(-1, dp(28)));
        joystickOverlay.addView(stick, new LinearLayout.LayoutParams(stickSize, stickSize)); draggable(grip, joystickOverlay, false);
        joystickOverlay.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(closed||joystickOverlay.getVisibility()!=View.VISIBLE||parent.getWidth()==0)return;
            if((r-l)!=(or-ol)||(b-t)!=(ob-ot)){
                // Keep dragged visual position when Gravity.BOTTOM moves layout top on height change.
                if(ol!=or&&ob!=ot&&joystickOverlay.getTranslationY()!=0f)joystickOverlay.setY(ot+joystickOverlay.getTranslationY());
                fitAndClampJoystick(UiViewport.bounds(parent));
            }
        });

        // The settings panel is a full-screen modal; it consumes taps so the game behind it stays inert.
        // Under everything of PGRazor, and never touchable: only the game gets darker.
        gameDim=new View(host);gameDim.setBackgroundColor(Color.BLACK);gameDim.setAlpha(0);gameDim.setVisibility(View.GONE);gameDim.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(gameDim,new FrameLayout.LayoutParams(-1,-1));
        parent.addView(settings.view(), new FrameLayout.LayoutParams(-1, -1));
        overlays=new FrameLayout(host);overlays.setClipChildren(false);parent.addView(overlays,new FrameLayout.LayoutParams(-1,-1));
        blackScreen=new FrameLayout(host);blackScreen.setBackgroundColor(Color.BLACK);blackScreen.setVisibility(View.GONE);
        blackHint=text("Black screen saves battery while Shiny Sniper runs.\nTap anywhere to show the game.",13,Color.rgb(140,140,140));blackHint.setGravity(Gravity.CENTER);
        blackScreen.addView(blackHint,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER));
        blackScreen.setOnClickListener(v->{ShundoSniper.setDark(false);refresh();});
        parent.addView(blackScreen,parent.indexOfChild(overlays),new FrameLayout.LayoutParams(-1,-1));

        FrameLayout.LayoutParams joyLayout=new FrameLayout.LayoutParams(stickSize,-2,Gravity.LEFT|Gravity.BOTTOM);joyLayout.leftMargin=dp(60);joyLayout.bottomMargin=dp(200);overlays.addView(joystickOverlay,joyLayout);

        // Compact catching-berry overlay; the popup chooses owned berries and Off.
        encounterBerry=new BerryOverlay(activity,this::refresh);
        FrameLayout.LayoutParams berryLayout=new FrameLayout.LayoutParams(dp(90),dp(50),Gravity.RIGHT|Gravity.CENTER_VERTICAL);berryLayout.rightMargin=dp(10);overlays.addView(encounterBerry,berryLayout);encounterBerry.setVisibility(View.GONE);

        cooldownTimer=button("--:--");IconTile.before(cooldownTimer,new IconTile(host,"clock",Hue.MOVE,15).bare(),6);cooldownTimer.setTextSize(12);cooldownTimer.setMinHeight(0);cooldownTimer.setMinimumHeight(0);cooldownTimer.setPadding(dp(10),0,dp(10),0);cooldownTimer.setTypeface(Theme.mono());cooldownTimer.setTextColor(accent());FrameLayout.LayoutParams timerLayout=new FrameLayout.LayoutParams(dp(142),dp(32),Gravity.TOP|Gravity.LEFT);timerLayout.topMargin=dp(152);timerLayout.leftMargin=dp(64);overlays.addView(cooldownTimer,timerLayout);cooldownTimer.setOnClickListener(v->Cooldown.show(activity));cooldownDrag=OverlayDrag.attach(overlays,cooldownTimer,"cooldown");

        // Small local-time overlay: the wall-clock time at the spoofed coordinates, formatted offline by the view.
        localTime=new LocalTimeOverlay(host);FrameLayout.LayoutParams localTimeLayout=new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,dp(32),Gravity.TOP|Gravity.LEFT);localTimeLayout.leftMargin=dp(214);localTimeLayout.topMargin=dp(152);overlays.addView(localTime,localTimeLayout);localTime.setVisibility(View.GONE);localTimeDrag=OverlayDrag.attach(overlays,localTime,"local-time");

        // Window attachment: the panel pads itself inside the system bars/IME as insets arrive.
        View panelView=settings.view();
        panelView.setOnApplyWindowInsetsListener((view,insets) -> {settings.applyInsets(insets);return insets;});
        panelView.requestApplyInsets();

        vgpToggle=new VgpToggle(host);FrameLayout.LayoutParams vgpButtonLayout=new FrameLayout.LayoutParams(dp(46),dp(46),Gravity.TOP|Gravity.LEFT);vgpButtonLayout.leftMargin=dp(12);vgpButtonLayout.topMargin=dp(156);overlays.addView(vgpToggle,vgpButtonLayout);vgpToggle.setOnClickListener(v->{Control.setVgpEnabled(!Control.vgpEnabled());refresh();});
        vgpActivity=text("Autopilot",12,ink());IconTile.before(vgpActivity,new IconTile(host,"spin",Hue.EXPLORE,15).bare(),6);vgpActivity.setPadding(dp(10),dp(6),dp(10),dp(6));vgpActivity.setMaxLines(2);vgpActivity.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams vgpLayout=new FrameLayout.LayoutParams(dp(220),-2,Gravity.TOP|Gravity.LEFT);vgpLayout.leftMargin=dp(64);vgpLayout.topMargin=dp(234);overlays.addView(vgpActivity,vgpLayout);vgpActivity.setVisibility(View.GONE);
        buddyEmotionStatus=text("EP: waiting",12,ink());IconTile.before(buddyEmotionStatus,new IconTile(host,"heart",Hue.SOCIAL,15).bare(),6);buddyEmotionStatus.setPadding(dp(10),dp(6),dp(10),dp(6));buddyEmotionStatus.setMaxLines(2);
        FrameLayout.LayoutParams buddyEpLayout=new FrameLayout.LayoutParams(dp(180),-2,Gravity.TOP|Gravity.LEFT);buddyEpLayout.leftMargin=dp(198);buddyEpLayout.topMargin=dp(192);overlays.addView(buddyEmotionStatus,buddyEpLayout);buddyEmotionStatus.setVisibility(View.GONE);
        buddyEmotionStatus.setOnClickListener(v->BuddyEmotionSettings.show(activity));buddyEmotionDrag=OverlayDrag.attach(overlays,buddyEmotionStatus,"buddy-emotion");
        gymFeedOverlay=new GymFeedOverlay(activity);FrameLayout.LayoutParams gymFeedLayout=new FrameLayout.LayoutParams(dp(46),dp(46),Gravity.TOP|Gravity.LEFT);gymFeedLayout.leftMargin=dp(12);gymFeedLayout.topMargin=dp(375);overlays.addView(gymFeedOverlay,gymFeedLayout);
        gymAutomationStatus=text("Off",11,ink());IconTile.before(gymAutomationStatus,new IconTile(host,"shield",Hue.BATTLE,15).bare(),6);gymAutomationStatus.setPadding(dp(6),dp(3),dp(6),dp(3));gymAutomationStatus.setMaxLines(1);gymAutomationStatus.setMaxWidth(dp(165));gymAutomationStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        overlays.addView(gymAutomationStatus,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.LEFT));
        gymFeedDrag=OverlayDrag.attach(overlays,gymFeedOverlay,gymAutomationStatus,"gym-feed").startAt(.97f,.666f);
        // The live card: what runs now, under the side rail. Tap for the task list, drag to move, Stop to end it.
        liveCard=new LiveCard(activity);
        FrameLayout.LayoutParams automationLayout=new FrameLayout.LayoutParams(dp(256),-2,Gravity.TOP|Gravity.LEFT);automationLayout.leftMargin=dp(64);automationLayout.topMargin=dp(234);
        overlays.addView(liveCard,automationLayout);liveCard.setVisibility(View.GONE);
        liveCard.setOnClickListener(v->AutomationPanel.showRunning(activity));automationDrag=OverlayDrag.attach(overlays,liveCard,"automation");
        // Catch chance for the open encounter, above the game's nameplate (the native IV card with the candy
        // row hangs under the nameplate, where this pill used to sit); drag to move it.
        catchChance=text("",12,ink());IconTile.before(catchChance,new IconTile(host,"ball",Hue.CATCH,15).bare(),6);catchChance.setPadding(dp(10),dp(6),dp(10),dp(6));catchChance.setMaxLines(2);catchChance.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams catchLayout=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);catchLayout.topMargin=Math.round(activity.getResources().getDisplayMetrics().heightPixels*0.17f);
        overlays.addView(catchChance,catchLayout);catchChance.setVisibility(View.GONE);catchChanceDrag=OverlayDrag.attach(overlays,catchChance,"catch-chance");
        // The toggle is the drag handle; the status pill follows it as one coherent unit. Tap still flips VGP.
        vgpDrag=OverlayDrag.attach(overlays,vgpToggle,"vgp");
        mapCatchBadge=new MapCatchBadge(host);FrameLayout.LayoutParams mapCatchLayout=new FrameLayout.LayoutParams(dp(46),dp(46),Gravity.TOP|Gravity.LEFT);mapCatchLayout.gravity=Gravity.TOP|Gravity.RIGHT;mapCatchLayout.rightMargin=dp(66);mapCatchLayout.topMargin=dp(440);overlays.addView(mapCatchBadge,mapCatchLayout);mapCatchBadge.setVisibility(View.GONE);
        vgpMarker=new VgpMarker(host);overlays.addView(vgpMarker,new FrameLayout.LayoutParams(dp(38),dp(46)));vgpMarker.setVisibility(View.GONE);
        // Compact Keep All / transfer-rules overlay; tap toggles Keep All, drag repositions (persists transfer.fx/fy).
        // Shiny Sniper card: status, counts and Start/Stop; drag to move it.
        shundoOverlay=new ShundoOverlay(activity);FrameLayout.LayoutParams shundoLayout=new FrameLayout.LayoutParams(dp(290),-2,Gravity.TOP|Gravity.LEFT);shundoLayout.leftMargin=dp(64);shundoLayout.topMargin=dp(312);
        overlays.addView(shundoOverlay,shundoLayout);shundoOverlay.setVisibility(View.GONE);shundoDrag=OverlayDrag.attach(overlays,shundoOverlay,"shundo");
        // Nearby overlay (Feeds > Nearby > Overlay): the nearest few filtered items; drag to move, its corner button opens Nearby.
        nearbyOverlay=new NearbyOverlay(activity);FrameLayout.LayoutParams nearbyLayout=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);
        overlays.addView(nearbyOverlay,nearbyLayout);nearbyOverlay.setVisibility(View.GONE);nearbyDrag=OverlayDrag.attach(overlays,nearbyOverlay,"nearby");
        nearbyDrag.placeDefault=nearbyOverlay::placeDefault;
        EncounterCounter.prepare(activity);SessionStats.prepare(activity);encounterBadge=text("",12,ink());IconTile.before(encounterBadge,new IconTile(host,"gauge",Hue.APP,15).bare(),6);encounterBadge.setPadding(dp(10),dp(6),dp(10),dp(6));encounterBadge.setSingleLine(true);encounterBadge.setBackground(rounded(surface(),10));
        FrameLayout.LayoutParams encounterLayout=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.LEFT);encounterLayout.leftMargin=dp(64);encounterLayout.topMargin=dp(192);
        overlays.addView(encounterBadge,encounterLayout);encounterBadge.setVisibility(View.GONE);encounterDrag=OverlayDrag.attach(overlays,encounterBadge,"encounters");
        nonShinyMarks=new ShinyGate.Layer(activity);overlays.addView(nonShinyMarks,new FrameLayout.LayoutParams(-1,-1));
        areaRing=new AreaRing.Layer(activity);overlays.addView(areaRing,new FrameLayout.LayoutParams(-1,-1));
        // Show rewards: what a Area spin or catches on the map gave, styled like the other map pills; untouchable.
        rewardsPill=text("",12,ink());rewardsPill.setPadding(dp(12),dp(7),dp(12),dp(7));rewardsPill.setMaxLines(3);rewardsPill.setGravity(Gravity.CENTER);rewardsPill.setBackground(SettingsUi.pillBackground(activity));
        rewardsPill.setClickable(false);rewardsPill.setFocusable(false);rewardsPill.setMaxWidth(dp(330));rewardsPill.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams rewardsLayout=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);rewardsLayout.topMargin=dp(476);
        overlays.addView(rewardsPill,rewardsLayout);rewardsPill.setVisibility(View.GONE);RewardToast.bind(rewardsPill);
        shinyMark=text("✨",19,Color.WHITE);shinyMark.setGravity(Gravity.CENTER);shinyMark.setShadowLayer(dp(4),0,0,Color.BLACK);shinyMark.setClickable(false);shinyMark.setFocusable(false);
        shinyMark.setContentDescription("Shiny Pokémon here");overlays.addView(shinyMark,new FrameLayout.LayoutParams(dp(32),dp(32)));shinyMark.setVisibility(View.GONE);
        ShinyScanner.prepare(activity);shinyBadge=text("",13,ink());shinyBadge.setPadding(dp(12),dp(8),dp(12),dp(8));shinyBadge.setMaxLines(2);shinyBadge.setBackground(rounded(surface(),10));
        FrameLayout.LayoutParams shinyLayout=new FrameLayout.LayoutParams(dp(250),-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);shinyLayout.topMargin=dp(424);
        overlays.addView(shinyBadge,shinyLayout);shinyBadge.setVisibility(View.GONE);shinyBadge.setOnClickListener(v->{ShinyScanner.showFound();refresh();});shinyDrag=OverlayDrag.attach(overlays,shinyBadge,"shiny");
        transferToggle=new TransferToggle(host);FrameLayout.LayoutParams transferLayout=new FrameLayout.LayoutParams(dp(46),dp(46),Gravity.TOP|Gravity.LEFT);transferLayout.leftMargin=dp(12);transferLayout.topMargin=dp(300);overlays.addView(transferToggle,transferLayout);transferToggle.setOnClickListener(v->{Control.setTransferKeepAll(!Control.transferKeepAll());refresh();});
        transferDrag=OverlayDrag.attach(overlays,transferToggle,"transfer").startAt(.97f,.57f);transferToggle.setVisibility(View.GONE);
        gameRoutesOverlay=new GameRoutesOverlay(activity);
        FrameLayout.LayoutParams routesLayout=new FrameLayout.LayoutParams(dp(42),dp(42),Gravity.TOP|Gravity.RIGHT);
        routesLayout.rightMargin=dp(14);routesLayout.topMargin=dp(392);overlays.addView(gameRoutesOverlay,routesLayout);
        gameRoutesOverlay.setVisibility(View.GONE);gameRoutesDrag=OverlayDrag.attach(overlays,gameRoutesOverlay,"game-routes");
        launcher=new RazorIcon(host);FrameLayout.LayoutParams iconLayout=new FrameLayout.LayoutParams(dp(Theme.Rail.LAUNCHER_DP),dp(Theme.Rail.LAUNCHER_DP),Gravity.TOP|Gravity.LEFT);iconLayout.leftMargin=dp(12);iconLayout.topMargin=dp(102);overlays.addView(launcher,iconLayout);
        launcher.setElevation(dp(8));
        stickBanner=text("",24,Color.WHITE);stickBanner.setTypeface(Typeface.DEFAULT_BOLD);stickBanner.setGravity(Gravity.CENTER);stickBanner.setShadowLayer(dp(6),0,dp(2),0xe6000000);stickBanner.setClickable(false);stickBanner.setFocusable(false);stickBanner.setPadding(dp(12),dp(4),dp(12),dp(4));
        FrameLayout.LayoutParams stickBannerLayout=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);stickBannerLayout.topMargin=dp(64);overlays.addView(stickBanner,stickBannerLayout);stickBanner.setVisibility(View.GONE);
        statusPill=new StatusPill(activity);FrameLayout.LayoutParams statusLayout=new FrameLayout.LayoutParams(-2,dp(Theme.Rail.STATUS_DP),Gravity.TOP|Gravity.CENTER_HORIZONTAL);statusLayout.topMargin=dp(30);
        overlays.addView(statusPill,statusLayout);statusPill.setVisibility(View.GONE);statusPill.setOnClickListener(v->AutomationPanel.showRunning(activity));statusDrag=OverlayDrag.attach(overlays,statusPill,"status");
        tapHint=text("",12,ink());tapHint.setPadding(dp(12),dp(6),dp(12),dp(6));tapHint.setClickable(false);tapHint.setFocusable(false);tapHint.setElevation(dp(9));tapHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hintLayout=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL);hintLayout.topMargin=dp(68);overlays.addView(tapHint,hintLayout);
        // Tap R to show or hide the rails; hold it for the quick menu. Settings there opens this panel full screen.
        quickMenu=new QuickMenu(host,parent,launcher,new QuickMenu.Listener(){
            public void onMap(){openWorldMap();}
            public double onCycleWalkSpeed(){double s=Control.cycleWalkSpeed();refresh();return s;}
            public void onAutoWalk(){stick.release(true);AutoWalkDialog.show(activity);}
            public void onGameRoutes(){stick.release(true);GameRoutesDialog.show(activity);}
            public void onFeeds(){stick.release(true);FeedChooser.show(activity);}
            public void onFavorites(){stick.release(true);QuickLocationDialogs.showFavorites(activity,Pad.this::quickTeleport,Pad.this::quickWalk);}
            public void onTeleport(){stick.release(true);QuickLocationDialogs.showTeleport(activity,Pad.this::quickTeleport,Pad.this::quickWalk);}
            public void onHotspots(){stick.release(true);HotspotsDialog.showQuick(activity,Pad.this::quickTeleport,Pad.this::quickWalk);}
            public void onAccounts(){stick.release(true);AccountsDialog.show(activity);}
            public void onSettings(){openSettings();}
            public void onSearch(){openSettings();settings.focusSearch();}
            public void onStopWalk(){confirmStopRoute();}
            public void onHideOverlays(){confirmHideOverlays();}
        });
        launcher.setOnClickListener(v->{if(railsCovered())railsPeek=!railsPeek;else Control.setRailsCollapsed(railsOpen());railsTapped=true;((RazorIcon)launcher).press();refresh();});
        launcher.setOnLongClickListener(v->{v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);quickMenu.toggle();refreshJoystickVisibility();return true;});
        launcherDrag=OverlayDrag.attach(overlays,launcher,"launcher");launcherDrag.placeDefault=()->placeLauncher(UiViewport.bounds(parent));launcherDrag.onMove=this::placeRails;
        handles=new OverlayDrag[]{launcherDrag,statusDrag,automationDrag,buddyEmotionDrag,catchChanceDrag,cooldownDrag,encounterDrag,
            gameRoutesDrag,gymFeedDrag,localTimeDrag,nearbyDrag,shinyDrag,shundoDrag,transferDrag,vgpDrag};
        buildRails();

        // Overlay status reads as telemetry: one monospace size, no per-tick font work.
        for(TextView pill:new TextView[]{vgpActivity,buddyEmotionStatus,gymAutomationStatus,catchChance,encounterBadge}){
            if(pill==null)continue;
            pill.setTextSize(11);pill.setTypeface(Theme.mono());
        }
        settings.hide();refreshJoystickVisibility();applyTheme();
        unhideWatcher=new ThreeFingerWatcher(host);parent.addView(unhideWatcher,new FrameLayout.LayoutParams(-1,-1));
        proximityPocketMode=new ProximityPocketMode(host,parent);
        backKey=new BackKey(host,new BackKey.Panels(){
            public boolean open(){return panelOpen();}
            public void back(){
                if(downRail!=null&&downRail.menuShowing())downRail.closeMenu();
                else if(sideRail!=null&&sideRail.menuShowing())sideRail.closeMenu();
                else if(quickMenu!=null&&quickMenu.isShowing())quickMenu.hide();
                else if(settings.isVisible())settings.back();
                refresh();refreshJoystickVisibility();
            }
        });
        refresh();parent.post(this::applyMapScale); handler.post(tick);
    }
    // ---------------------------------------------------------------------------------------
    // Map HUD rails, mounted to R. Down: one-tap shortcuts. Side: auto modes. Touch and hold any button for its menu.
    // ---------------------------------------------------------------------------------------
    private boolean walking(){return Control.engine.activeRouteToken()!=0;}
    /** Walk and teleport actions need Location spoofing, like the quick menu entries. */
    private Runnable spoofed(Runnable action){return ()->{if(!Control.desiredEnabled()){Toast.makeText(activity,Control.NEEDS_SPOOFING,Toast.LENGTH_SHORT).show();return;}stick.release(true);action.run();};}
    private void showTeleport(){QuickLocationDialogs.showTeleport(activity,Pad.this::quickTeleport,Pad.this::quickWalk);}
    private void showFavorites(){QuickLocationDialogs.showFavorites(activity,Pad.this::quickTeleport,Pad.this::quickWalk);}
    private void showHotspots(){HotspotsDialog.showQuick(activity,Pad.this::quickTeleport,Pad.this::quickWalk);}
    private static final String[] MAP_TAP_MODES={"Off","Walk","Teleport","Walk, double tap to teleport"};
    private static String speedTag(){double s=Control.engine.speedKmh;return s==Math.rint(s)?String.valueOf((int)s):String.format(java.util.Locale.US,"%.1f",s);}

    /** A game menu covered the map long enough to fold the rails; a short map gap does not count. */
    private boolean railsCovered(){return coveredSince!=0&&SystemClock.elapsedRealtime()-coveredSince>=250;}
    /** In a game menu a tap on R only changes that menu; the choice for the map stays as it was. */
    private boolean railsOpen(){return railsCovered()?railsPeek:!Control.railsCollapsed();}

    private void buildRails(){
        railsVersion=RailSettings.version();
        java.util.List<HudRail.Item> left=new java.util.ArrayList<>();
        left.add(new HudRail.Item("Catch","ball",Hue.CATCH,()->Control.setAutoThrow(!Control.autoThrow()),()->new HudRail.Menu("Catch","Tap the button to turn auto throw on or off.","ball")
            .toggle("ball","Auto throw","Throws for you when an encounter opens.",Control::autoThrow,()->Control.setAutoThrow(!Control.autoThrow()))
            .toggle("map","Catch on map","Catch from the map without the encounter screen.",Control::autoThrowOnMap,()->Control.setAutoThrowOnMap(!Control.autoThrowOnMap()))
            .toggle("sparkle","Shinies only","Autopilot runs from Pokémon that are not shiny.",SmartCatchSettings::shinyOnly,()->SmartCatchSettings.setShinyOnly(!SmartCatchSettings.shinyOnly()))
            .toggle("trash","Transfer new catches","Sends away catches below your IV cutoff.",Control::autoTransferEnabled,()->Control.setAutoTransferEnabled(!Control.autoTransferEnabled()))
            .action("sliders","Catch settings","Throws, balls, berries and filters.",()->openSettings(SettingsPanel.CATCH)))
            .on(Control::autoThrow).linked(this::walking));
        left.add(new HudRail.Item("Teleport","pin",Hue.MOVE,spoofed(this::showTeleport),()->new HudRail.Menu("Teleport","Tap the button to type or paste coordinates.","pin")
            .action("paste","Teleport to coordinates","Type or paste a latitude and longitude.",spoofed(this::showTeleport))
            .action("star","Favorites","Your saved places.",spoofed(this::showFavorites))
            .action("fire","Hotspots","Busy areas with many spawns.",spoofed(this::showHotspots))
            .action("map","World map","Find a place on the map.",this::openWorldMap)
            .action("map","Map tap: "+MAP_TAP_MODES[Math.max(0,Math.min(MAP_TAP_MODES.length-1,Control.mapTapMode()))],"Tap to change what a game map tap does.",()->Control.setMapTapMode((Control.mapTapMode()+1)%MAP_TAP_MODES.length))));
        left.add(new HudRail.Item("Speed","gauge",Hue.MOVE,()->Control.cycleWalkSpeed(),()->new HudRail.Menu("Speed","Tap the button to step through walk speeds. Above 10 km/h, eggs stop counting.","gauge")
            .toggle("clock","Idle steps","Small random steps when you stand still.",Control::idleWalking,()->Control.setIdleWalking(!Control.idleWalking()))
            .action("walk","Autowalk","Plan a walk between places.",spoofed(()->AutoWalkDialog.show(activity)))
            .action("route","In-game Routes","Follow a route made in the game.",spoofed(()->GameRoutesDialog.show(activity))))
            .tag(Pad::speedTag).state(()->speedTag()+" km/h"));
        left.add(new HudRail.Item("Favorites","star",Hue.MOVE,spoofed(this::showFavorites),()->new HudRail.Menu("Favorites","Tap the button to open your saved places.","star")
            .action("star","Favorites","Teleport or walk to a saved place.",spoofed(this::showFavorites))
            .action("fire","Hotspots","Busy areas with many spawns.",spoofed(this::showHotspots))
            .action("radar","Feeds","Rare Pokémon and raids from live feeds.",()->{stick.release(true);FeedChooser.show(activity);})));
        left.add(new HudRail.Item("Auto walk","walk",Hue.MOVE,()->{if(walking())confirmStopRoute();else spoofed(()->AutoWalkDialog.show(activity)).run();},()->{
            HudRail.Menu m=new HudRail.Menu("Auto walk","Tap the button to start or stop. Outlined buttons run while you walk.","walk");
            if(walking())m.action("stop","Stop walking","Ends the route or Autowalk.",this::confirmStopRoute);
            else m.action("walk","Plan a walk","Pick stops and walk them at your speed.",spoofed(()->AutoWalkDialog.show(activity)));
            return m.toggle("ball","Catch on the way","Same switch as the Catch button.",Control::autoThrow,()->Control.setAutoThrow(!Control.autoThrow()))
                .toggle("spin","Autopilot on the way","Same switch as the Autopilot button.",Control::vgpEnabled,Control::toggleAutopilot)
                .toggle("sword","Battle on the way","Same switch as the Auto battle button.",Control::smartBattle,()->Control.setSmartBattle(!Control.smartBattle()))
                .action("route","In-game Routes","Follow a route made in the game.",spoofed(()->GameRoutesDialog.show(activity)));
        }).on(this::walking));
        left.add(new HudRail.Item("Autopilot","spin",Hue.EXPLORE,Control::toggleAutopilot,()->new HudRail.Menu("Autopilot","Tap the button to spin stops and catch on the map as you move.","spin")
            .toggle("spin","Autopilot",Control.vgpEnabled()?FriendlyStatus.of(Control.vgpStatus()):"Spins stops and catches on the map.",Control::vgpEnabled,Control::toggleAutopilot)
            .action("sliders","Autopilot settings","What it spins and catches, and when it stops.",()->openSettings(SettingsPanel.AUTOPILOT)))
            .on(Control::vgpEnabled).linked(this::walking).state(()->Control.vgpEnabled()?FriendlyStatus.of(Control.vgpStatus()):""));
        left.add(new HudRail.Item("Auto battle","sword",Hue.BATTLE,()->Control.setSmartBattle(!Control.smartBattle()),()->new HudRail.Menu("Auto battle","Tap the button to pick counters and dodge in battles.","sword")
            .toggle("sword","Smart battle","Picks counters and dodges for you.",Control::smartBattle,()->Control.setSmartBattle(!Control.smartBattle()))
            .action("sliders","Battle settings","Gyms, raids, Rocket, healing.",()->openSettings(SettingsPanel.BATTLE)))
            .on(Control::smartBattle).linked(this::walking).state(Control::smartBattleStatus));
        left.add(new HudRail.Item("Hide","eyeoff",Hue.APP,this::confirmHideOverlays,()->new HudRail.Menu("View","Tap the button to hide every overlay.","eyeoff")
            .action("eyeoff","Hide all overlays","Touch the screen with three fingers to show them again.",this::confirmHideOverlays)
            .action("grid","Mini window","Shrinks the game into a small window.",()->PipMode.enter(activity))
            .action("sliders","Settings","Every PGRazor setting.",this::openSettings)));

        java.util.List<HudRail.Item> right=new java.util.ArrayList<>();
        right.add(autoMode("Auto-Raid","raid",Hue.BATTLE,"Joins and battles raids one after another.",AutoRaid::running,AutoRaid::status,AutoRaid::stop,()->AutoRaidDialog.show(activity)));
        right.add(autoMode("Auto Rocket","flag",Hue.BATTLE,"Finds Team Rocket stops and battles them.",AutoRocket::running,AutoRocket::status,AutoRocket::stop,()->AutoRocketDialog.show(activity)));
        right.add(autoMode("Auto Max","max",Hue.BATTLE,"Clears Power Spots and Max Battles.",AutoMax::running,AutoMax::status,AutoMax::stop,()->AutoMaxDialog.show(activity)));
        right.add(autoMode("Auto Gym","shield",Hue.BATTLE,"Battles gyms until they fall, then places a defender.",AutoGym::running,AutoGym::status,AutoGym::stop,()->AutoGymDialog.show(activity)));
        right.add(new HudRail.Item("Shiny Sniper","sparkle",Hue.CATCH,()->ShundoSniper.toggle(activity),()->new HudRail.Menu("Shiny Sniper",SniperAccess.signedIn(activity)?"Jumps to shinies and hundos from live feeds. Tap the button to start or stop.":"Locked. Sign in with Discord first; it is for members of the PGRazor Discord.","sparkle")
            .action("sliders","Shiny Sniper settings",ShundoSniper.active()?ShundoSniper.statusText():"Feeds, filters and pacing.",()->ShundoSniper.show(activity)))
            .locked(()->!SniperAccess.signedIn(activity)).running(ShundoSniper::active).state(()->!SniperAccess.signedIn(activity)?"locked, needs a Discord sign-in":ShundoSniper.active()?ShundoSniper.statusText():""));
        right.add(autoMode("EZ dailies","check",Hue.AUTO,"Runs your dailies one after another.",EzDailies::running,EzDailies::status,EzDailies::stop,()->EzDailiesDialog.show(activity)));

        // The user chooses which buttons show and their order.
        java.util.List<HudRail.Item> all=new java.util.ArrayList<>(left);all.addAll(right);
        if(RailSettings.labels())for(int i=0;i<all.size();i++)all.get(i).name=RailSettings.SHORT[i];
        if(downRail!=null)downRail.destroy();if(sideRail!=null)sideRail.destroy();
        downRail=new HudRail(activity,overlays,parent,true,pick(all,true),this::refresh);
        sideRail=new HudRail(activity,overlays,parent,false,pick(all,false),this::refresh);
        for(HudRail rail:new HudRail[]{downRail,sideRail}){rail.applyScale(Control.uiScalePercent()/100f);rail.hint=this::showTapHint;}
    }
    private static java.util.List<HudRail.Item> pick(java.util.List<HudRail.Item> all,boolean down){
        java.util.List<HudRail.Item> out=new java.util.ArrayList<>();for(int id:RailSettings.shown(down))out.add(all.get(id));return out;
    }
    /** Keeps both rails mounted to R: one goes down (or up), the other to the right (or left). */
    private void placeRails(){
        if(downRail==null||sideRail==null||launcher==null||launcher.getWidth()==0)return;
        Rect safe=UiViewport.bounds(parent);int edge=dp(4);safe.inset(edge,edge);
        float x=launcher.getX(),y=launcher.getY(),extent=OverlayDrag.visualWidth(launcher),ui=launcher.getScaleX();
        // One scale for both, so all buttons have the same size.
        float fit=Math.min(RailLayout.fit(y,y+extent,safe.top,safe.bottom,downRail.length()*ui),RailLayout.fit(x,x+extent,safe.left,safe.right,sideRail.length()*ui));
        downRail.place(safe,x,y,extent,ui*fit);sideRail.place(safe,x,y,extent,ui*fit);
    }

    /** An auto mode: tap stops it when it runs, or opens its setup (which starts it) when it does not. */
    private HudRail.Item autoMode(String label,String icon,Hue hue,String desc,HudRail.Flag running,HudRail.Text status,Runnable stop,Runnable setup){
        return new HudRail.Item(label,icon,hue,()->{if(running.get())stop.run();else setup.run();},()->{
            HudRail.Menu m=new HudRail.Menu(label,desc,icon);
            if(running.get())m.action("stop","Stop",status.get(),stop);
            if(label.equals("EZ dailies"))m.action("calendar","Daily plan",DayPlanner.running()?DayPlanner.status():"Dailies, gifts, raids and more, one after another.",()->DayPlanDialog.show(activity));
            return m.action("sliders",running.get()?"Settings":"Set up and start","Choose what it does.",setup);
        }).running(running).progress(status).state(()->running.get()?status.get():"");
    }

    /** Decode a bundled map-icon once; returns null (never throws, never hits the network) if unavailable. */
    private Bitmap decodeMapIcon(String name){
        try(java.io.InputStream in=PgAssets.open(activity, "pgrazor/map-icons/"+name)){return BitmapFactory.decodeStream(in);}
        catch(java.io.IOException|RuntimeException ignored){return null;}
    }
    /** The VGP button's spoken note on the Power Spots lane: empty while that option is off. */
    private static String powerSpotsDescription(){
        if((Control.vgpOptionsSetting()&Control.VGP_POWER_SPOTS)==0)return "";
        boolean running=Control.vgpEnabled()&&(Control.vgpRunningLanes()&Control.VGP_POWER_SPOTS)!=0;
        return running?" Collecting Max Particles at nearby Power Spots.":" Nearby Power Spots on, paused.";
    }
    private final class VgpToggle extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint art=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final RectF dst=new RectF();
        // Exact supplied PokeMiners Plus icons, decoded once with alpha intact; a null falls back to the vector glyph.
        private final Bitmap connected=decodeMapIcon("vgp-connected.png"),disconnected=decodeMapIcon("vgp-disconnected.png"),stop=decodeMapIcon("stop.png");
        // While on: the Poké Ball (catching) and the PokéStop (spinning) the user has on, each grayed out while
        // that lane is not running (an auto off limit, or VGP+ paused). Power Spots adds a Max Particle badge
        // in the top right corner, grayed out the same way.
        private final Paint gray=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        int wanted=3,running=3;
        VgpToggle(Context context){super(context);setFocusable(true);setClickable(true);
            android.graphics.ColorMatrix m=new android.graphics.ColorMatrix();m.setSaturation(0);gray.setColorFilter(new android.graphics.ColorMatrixColorFilter(m));gray.setAlpha(110);}
        private void icon(Canvas canvas,Bitmap b,float cx,float cy,float box,boolean live){
            if(b==null||b.getWidth()<=0||b.getHeight()<=0)return;
            float ratio=Math.min(box/b.getWidth(),box/b.getHeight()),w=b.getWidth()*ratio,h=b.getHeight()*ratio;
            dst.set(cx-w/2f,cy-h/2f,cx+w/2f,cy+h/2f);canvas.drawBitmap(b,null,dst,live?art:gray);}
        protected void onDraw(Canvas canvas){super.onDraw(canvas);boolean on=Control.vgpEnabled();canvas.save();canvas.scale(getWidth()/54f,getHeight()/54f);
            paint.setStyle(Paint.Style.FILL);paint.setColor(surface());canvas.drawRoundRect(1,1,53,53,13,13,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.2f);paint.setColor(on?accent():Theme.border());canvas.drawRoundRect(1,1,53,53,13,13,paint);
            Bitmap icon=on?connected:disconnected;
            boolean ball=(wanted&1)!=0,pin=(wanted&2)!=0&&stop!=null;
            if(on&&connected!=null&&pin){
                if(ball){icon(canvas,connected,18,20,22,(running&1)!=0);icon(canvas,stop,39,20,26,(running&2)!=0);}
                else icon(canvas,stop,27,20,30,(running&2)!=0);
            }
            else if(on&&connected!=null&&ball)icon(canvas,connected,27,20,30,(running&1)!=0);
            else if(icon!=null&&icon.getWidth()>0&&icon.getHeight()>0){float box=30f,ratio=Math.min(box/icon.getWidth(),box/icon.getHeight()),w=icon.getWidth()*ratio,h=icon.getHeight()*ratio;dst.set(27-w/2f,20-h/2f,27+w/2f,20+h/2f);canvas.drawBitmap(icon,null,dst,art);}
            else{paint.setColor(on?Theme.success():Theme.faint());canvas.drawCircle(27,19,12,paint);paint.setColor(surface());paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2.5f);canvas.drawArc(19,11,35,27,-55,290,false,paint);canvas.drawLine(27,7,27,19,paint);}
            if(on&&(wanted&Control.VGP_POWER_SPOTS)!=0)maxParticle(canvas,45,9,(running&Control.VGP_POWER_SPOTS)!=0);
            paint.setStyle(Paint.Style.FILL);paint.setColor(on?accent():Theme.faint());paint.setTextSize(9.5f);paint.setTypeface(Theme.mono());paint.setTextAlign(Paint.Align.CENTER);canvas.drawText(on?"ON":"OFF",27,49,paint);
            canvas.restore();}
        // A four-pointed Max Particle sparkle on a surface disc.
        private void maxParticle(Canvas canvas,float cx,float cy,boolean live){
            paint.setStyle(Paint.Style.FILL);paint.setColor(surface());canvas.drawCircle(cx,cy,6.5f,paint);
            paint.setColor(live?0xFFE0389A:Theme.faint());
            Path star=new Path();star.moveTo(cx,cy-5.5f);star.lineTo(cx+1.6f,cy-1.6f);star.lineTo(cx+5.5f,cy);star.lineTo(cx+1.6f,cy+1.6f);
            star.lineTo(cx,cy+5.5f);star.lineTo(cx-1.6f,cy+1.6f);star.lineTo(cx-5.5f,cy);star.lineTo(cx-1.6f,cy-1.6f);star.close();canvas.drawPath(star,paint);}
    }
    private final class VgpMarker extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        VgpMarker(Context context){super(context);setClickable(false);setFocusable(false);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        protected void onDraw(Canvas canvas){super.onDraw(canvas);canvas.save();canvas.scale(getWidth()/38f,getHeight()/46f);
            paint.setStyle(Paint.Style.FILL);paint.setColor(surface());canvas.drawCircle(19,18,17,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.2f);paint.setColor(Theme.border());canvas.drawCircle(19,18,16.4f,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(Control.vgpTargetSpin()?accent():Theme.danger());canvas.drawCircle(19,18,14,paint);
            paint.setColor(Color.WHITE);
            if(Control.vgpTargetSpin()){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(3);canvas.drawCircle(19,18,8,paint);canvas.drawLine(19,5,19,10,paint);canvas.drawLine(19,26,19,31,paint);canvas.drawLine(6,18,11,18,paint);canvas.drawLine(27,18,32,18,paint);}
            else{paint.setStrokeWidth(3);canvas.drawLine(5,18,33,18,paint);canvas.drawCircle(19,18,5,paint);paint.setColor(Theme.ink());canvas.drawCircle(19,18,2.5f,paint);}
            paint.setStyle(Paint.Style.FILL);paint.setColor(Color.WHITE);Path arrow=new Path();arrow.moveTo(13,36);arrow.lineTo(25,36);arrow.lineTo(19,44);arrow.close();canvas.drawPath(arrow,paint);canvas.restore();
        }
    }
    /**
     * Compact overlay for the transfer policy with three clearly distinct states: KEEP (Keep All on,
     * manual catches are kept), XFER (Keep All off and the auto-transfer master on, so the rules run),
     * and OFF (auto-transfer master off, so nothing transfers regardless). Tap toggles Keep All only;
     * it never re-enables the master.
     */
    private final class TransferToggle extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        TransferToggle(Context c){super(c);setFocusable(true);setClickable(true);}
        protected void onDraw(Canvas canvas){super.onDraw(canvas);
            boolean keep=Control.transferKeepAll(),master=Control.autoTransferEnabled();
            int tint=keep?Theme.success():(master?Theme.warn():Theme.faint());
            canvas.save();canvas.scale(getWidth()/54f,getHeight()/54f);
            paint.setStyle(Paint.Style.FILL);paint.setColor(surface());canvas.drawRoundRect(1,1,53,53,13,13,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.2f);paint.setColor(Theme.border());canvas.drawRoundRect(1,1,53,53,13,13,paint);
            // Shield outline frames the state glyph.
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2.4f);paint.setColor(tint);paint.setStrokeCap(Paint.Cap.ROUND);
            Path shield=new Path();shield.moveTo(27,7);shield.lineTo(40,12);shield.lineTo(40,25);shield.cubicTo(40,34,34,39,27,42);shield.cubicTo(20,39,14,34,14,25);shield.lineTo(14,12);shield.close();canvas.drawPath(shield,paint);
            if(keep){canvas.drawLine(21,24,25,29,paint);canvas.drawLine(25,29,34,18,paint);} // check
            else if(master){canvas.drawLine(19,24,33,24,paint);Path a=new Path();a.moveTo(29,19);a.lineTo(35,24);a.lineTo(29,29);canvas.drawPath(a,paint);} // transfer-out arrow
            else{canvas.drawLine(21,24,33,24,paint);} // dash: master off
            paint.setStyle(Paint.Style.FILL);paint.setColor(tint);paint.setTextSize(9);paint.setTypeface(Theme.mono());paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(keep?"KEEP":(master?"XFER":"OFF"),27,51,paint);
            canvas.restore();}
    }
    private String transferToggleDescription(){
        boolean keep=Control.transferKeepAll(),master=Control.autoTransferEnabled();
        String state=keep?"Keep All on; manual catches are kept":(master?"Normal transfer rules apply":"Auto transfer is off");
        return "Manual encounter transfer: "+state+". Tap to "+(keep?"use normal transfer rules":"keep manual catches")+". Drag to reposition.";
    }

    private int stickSize(){
        return Math.max(1,Math.round(dp(184)*(Control.effectiveJoystickRadius()/(float)Control.JOYSTICK_RADIUS_DEFAULT)));
    }
    private static float joystickRequestedScale(float uiScale){
        return Control.joystickScalesWithUi()?uiScale:1f;
    }
    private void placeLauncher(Rect safe){
        if(launcher==null||launcherDrag==null||launcherDrag.busy()||launcherDrag.hasSaved()||launcher.getWidth()==0||safe.isEmpty())return;
        int w=OverlayDrag.visualWidth(launcher),h=OverlayDrag.visualHeight(launcher),gap=dp(8);
        float x=UiViewportPolicy.clamp(launcher.getLeft(),safe.left,safe.right,w);
        float y=UiViewportPolicy.clamp(launcher.getTop()+dp(100),safe.top,safe.bottom,h);
        if(joystickOverlay.getVisibility()==View.VISIBLE){
            float left=joystickOverlay.getX(),top=joystickOverlay.getY();
            float right=left+OverlayDrag.visualWidth(joystickOverlay),bottom=top+OverlayDrag.visualHeight(joystickOverlay);
            if(x+w>left&&x<right&&y+h>top&&y<bottom){
                if(top-gap-h>=safe.top)y=top-gap-h;
                else if(right+gap+w<=safe.right)x=right+gap;
                else if(bottom+gap+h<=safe.bottom)y=bottom+gap;
            }
        }
        launcher.setX(x);launcher.setY(y);
    }
    private void fitAndClampJoystick(Rect safe){
        if(joystickOverlay.getWidth()==0||joystickOverlay.getHeight()==0||safe.width()<=0||safe.height()<=0)return;
        float fitted=UiViewportPolicy.fit(joystickRequestedScale(Control.uiScalePercent()/100f),joystickOverlay.getWidth(),joystickOverlay.getHeight(),safe.width(),safe.height());
        joystickOverlay.setPivotX(0);joystickOverlay.setPivotY(0);
        joystickOverlay.setScaleX(fitted);joystickOverlay.setScaleY(fitted);
        joystickOverlay.setX(UiViewportPolicy.clamp(joystickOverlay.getX(),safe.left,safe.right,OverlayDrag.visualWidth(joystickOverlay)));
        joystickOverlay.setY(UiViewportPolicy.clamp(joystickOverlay.getY(),safe.top,safe.bottom,OverlayDrag.visualHeight(joystickOverlay)));
        placeLauncher(safe);
    }
    private void scheduleJoystickClamp(){
        if(joystickOverlay.getVisibility()==View.VISIBLE)joystickOverlay.post(()->{
            if(!closed&&joystickOverlay.getVisibility()==View.VISIBLE&&parent.getWidth()>0)fitAndClampJoystick(UiViewport.bounds(parent));
        });
    }
    private void applyJoystickSize(){
        int size=stickSize();
        ViewGroup.LayoutParams sp=stick.getLayoutParams();
        if(sp!=null&&(sp.width!=size||sp.height!=size)){sp.width=size;sp.height=size;stick.setLayoutParams(sp);}
        ViewGroup.LayoutParams jp=joystickOverlay.getLayoutParams();
        if(jp!=null&&jp.width!=size){jp.width=size;joystickOverlay.setLayoutParams(jp);}
        stick.invalidate();
    }
    private void applyMapScale(){
        if(launcher==null||launcher.getWidth()==0||parent.getWidth()==0)return;
        Rect safe=UiViewport.bounds(parent);
        int percent=Control.uiScalePercent(),radius=Control.joystickRadius();
        if(appliedUiScale==percent&&appliedJoystickRadius==radius&&appliedWindowWidth==parent.getWidth()&&appliedWindowHeight==parent.getHeight()&&appliedWindowBounds.equals(safe))return;
        boolean radiusChanged=appliedJoystickRadius!=radius;
        if(radiusChanged){appliedJoystickRadius=radius;applyJoystickSize();}
        Rect previousSafe=appliedWindowBounds.isEmpty()?safe:new Rect(appliedWindowBounds);
        appliedWindowBounds.set(safe);appliedWindowWidth=parent.getWidth();appliedWindowHeight=parent.getHeight();
        appliedUiScale=percent;float scale=percent/100f;
        for(View view:new View[]{joystickOverlay,vgpMarker,mapCatchBadge,shinyMark}){
            if(view==null)continue;
            float x=view.getX(),y=view.getY();
            int oldWidth=OverlayDrag.visualWidth(view),oldHeight=OverlayDrag.visualHeight(view);
            float requested=view==joystickOverlay?joystickRequestedScale(scale):scale;
            float fitted=UiViewportPolicy.fit(requested,view.getWidth(),view.getHeight(),safe.width(),safe.height());
            view.setPivotX(0);view.setPivotY(0);view.setScaleX(fitted);view.setScaleY(fitted);
            view.setX(UiViewportPolicy.resizePosition(x,previousSafe.left,previousSafe.right,oldWidth,safe.left,safe.right,OverlayDrag.visualWidth(view)));
            view.setY(UiViewportPolicy.resizePosition(y,previousSafe.top,previousSafe.bottom,oldHeight,safe.top,safe.bottom,OverlayDrag.visualHeight(view)));
        }
        placeLauncher(safe);
        if(handles!=null)for(OverlayDrag drag:handles)drag.fitToBounds(scale);
        if(radiusChanged)scheduleJoystickClamp();
        if(encounterBerry!=null)encounterBerry.applyUiScale(scale);
        if(quickMenu!=null)quickMenu.applyScale(scale);
        if(downRail!=null)downRail.applyScale(scale);if(sideRail!=null)sideRail.applyScale(scale);
    }
    private boolean joystickAllowed(){
        return !closed&&!overlaysHidden&&!settings.isVisible()
            &&!(quickMenu!=null&&quickMenu.isShowing())&&Control.joystickOnMap();
    }
    private void refreshJoystickVisibility(){
        boolean show=joystickAllowed();
        // Release before hiding so a held drag cannot resume when the map returns.
        // Do not stop an independent route or rewrite the saved joystick preference.
        if(!show&&stick.isHeld())stick.release(true);
        int visibility=show?View.VISIBLE:View.GONE;
        if(joystickOverlay.getVisibility()!=visibility){
            joystickOverlay.setVisibility(visibility);
            if(show)scheduleJoystickClamp();
        }
    }
    private BackKey backKey;
    /** A PGRazor panel that is part of the game's window, so Back must close it instead of reaching the game. */
    private boolean panelOpen(){
        return !closed&&(settings.isVisible()||quickMenu!=null&&quickMenu.isShowing()||downRail!=null&&downRail.menuShowing()||sideRail!=null&&sideRail.menuShowing());
    }
    /** The last touch anywhere on the screen, for {@link TaskHistory}. */
    private long touchedAt;
    private void refresh() {
        if(!closed)GymItineraryDialog.checkReminder(activity);
        DayPlanner.tick(activity);
        TaskHistory.tick(activity,touchedAt);
        refreshJoystickVisibility();
        if(!RailSettings.menuHide()||!Control.mapCovered()){coveredSince=0;railsPeek=false;}
        else if(coveredSince==0)coveredSince=SystemClock.elapsedRealtime();
        GameDim.see(Control.mapCovered(),Control.catchScreenVisible());
        float dim=GameDim.alpha(Control.mapCovered(),Control.catchScreenVisible(),SystemClock.elapsedRealtime());
        if(gameDim!=null&&dim!=gameDimShown){
            gameDimShown=dim;gameDim.setVisibility(View.VISIBLE);
            gameDim.animate().alpha(dim).setDuration(150).withEndAction(()->{if(gameDim!=null&&gameDimShown==0)gameDim.setVisibility(View.GONE);}).start();
        }
        // In a game menu the map overlays go away and R waits small in the corner. An encounter keeps R in its place:
        // the game has its own button in that corner there.
        boolean covered=railsCovered();
        applyMapScale();
        if(launcherDrag!=null)launcherDrag.dock(covered&&!railsPeek&&!Control.catchScreenVisible()&&!(quickMenu!=null&&quickMenu.isShowing()));
        if(gymFeedOverlay!=null)gymFeedOverlay.refresh(!covered&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing()));
        boolean black=ShundoSniper.dark()&&!settings.isVisible();
        if(blackScreen!=null&&black!=blackShown){
            blackShown=black;blackScreen.setVisibility(black?View.VISIBLE:View.GONE);
            if(black){blackHint.setVisibility(View.VISIBLE);handler.postDelayed(()->{if(blackHint!=null)blackHint.setVisibility(View.GONE);},4000);}
        }
        if(proximityPocketMode!=null)proximityPocketMode.sync(Control.proximityPocketMode());
        if(encounterBadge!=null){String count=covered||!Control.encounterOverlay()||settings.isVisible()||(quickMenu!=null&&quickMenu.isShowing())?"":EncounterCounter.label();
            encounterBadge.setVisibility(count.isEmpty()?View.GONE:View.VISIBLE);
            if(!count.isEmpty()){setTextIfChanged(encounterBadge,count);}}
        if(nonShinyMarks!=null)nonShinyMarks.sync(settings.isVisible());if(areaRing!=null)areaRing.sync(settings.isVisible());
        if(shinyMark!=null){boolean mark=ShinyScanner.targetVisible()&&!settings.isVisible();shinyMark.setVisibility(mark?View.VISIBLE:View.GONE);
            if(mark){// The point is the top of the Pokémon; the symbol sits just above it.
            shinyMark.setX(ShinyScanner.targetX()*parent.getWidth()-dp(16));shinyMark.setY(ShinyScanner.targetY()*parent.getHeight()-dp(34));}}
        {String[] found=ShinyScanner.takePopup();if(found!=null&&!closed&&!activity.isFinishing()&&!activity.isDestroyed()){
            if(shinyPopup!=null&&shinyPopup.isShowing())shinyPopup.dismiss();
            AlertDialog.Builder popup=new AlertDialog.Builder(Theme.wrap(activity)).setTitle(found[0]).setMessage(found[1]);
            // A found shiny: Catch it throws for you, Dismiss lets it go, Close keeps it (the badge reopens this).
            if("found".equals(found[2]))popup.setPositiveButton("Catch it",(d,w)->{ShinyScanner.requestCatch();refresh();}).setNeutralButton("Dismiss",(d,w)->{ShinyScanner.dismissFound();refresh();}).setNegativeButton("Close",null);
            else popup.setPositiveButton("OK",null);
            shinyPopup=popup.create();
            final AlertDialog shown=shinyPopup;shown.setCanceledOnTouchOutside(false);DialogLifecycle.bind(activity,shown,null);shown.setOnShowListener(d->Theme.chrome(shown));shown.show();}}
        if(shinyBadge!=null){String found=covered||settings.isVisible()||(quickMenu!=null&&quickMenu.isShowing())?"":ShinyScanner.foundLabel();
            shinyBadge.setVisibility(found.isEmpty()?View.GONE:View.VISIBLE);
            if(!found.isEmpty()){setTextIfChanged(shinyBadge,found);shinyBadge.setContentDescription(found+". Tap for options.");}}
        if(shundoOverlay!=null){shundoOverlay.refresh(!covered&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing()));}
        if(nearbyOverlay!=null){nearbyOverlay.refresh(!covered&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing()));}
        if(gymAutomationStatus!=null){gymAutomationStatus.setVisibility(gymFeedOverlay.getVisibility());setTextIfChanged(gymAutomationStatus,FriendlyStatus.of(GymAutomationSettings.overlayStatus()));}
        if(vgpToggle!=null){vgpToggle.setVisibility(downRail==null&&Control.vgpOverlayVisible()&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing())?View.VISIBLE:View.GONE);setDescriptionIfChanged(vgpToggle,"Autopilot "+(Control.vgpEnabled()?"on; tap to turn off":"off; tap to turn on")+". "+FriendlyStatus.of(Control.vgpStatus())+powerSpotsDescription());
            int wanted=Control.vgpOptionsSetting()&Control.VGP_LANES,running=Control.vgpEnabled()?Control.vgpRunningLanes():0;
            int look=(Control.vgpEnabled()?1:0)|(Theme.dark()?2:0)|(wanted<<2)|(running<<6);if(look!=vgpToggleLook){vgpToggleLook=look;vgpToggle.wanted=wanted;vgpToggle.running=running;vgpToggle.invalidate();}}

        // Pair the status line with the toggle so the cooldown shutoff reason is visible even when VGP is off.
        if(buddyEmotionStatus!=null){buddyEmotionStatus.setVisibility(!covered&&BuddyEmotionSettings.overlayEnabled()&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing())?View.VISIBLE:View.GONE);setTextIfChanged(buddyEmotionStatus,FriendlyStatus.of(BuddyEmotionSettings.status()));}
        if(catchChance!=null){catchChance.setVisibility(CatchChance.visible()&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing())?View.VISIBLE:View.GONE);setTextIfChanged(catchChance,CatchChance.text());}
        if(liveCard!=null){
            java.util.List<RunningTasks.Task> tasks=settings.isVisible()||(quickMenu!=null&&quickMenu.isShowing())?java.util.Collections.emptyList():RunningTasks.current(activity);
            // Autopilot runs beside what you do; a task that drives the game itself keeps its Stop button.
            if(covered&&!tasks.isEmpty()&&"Autopilot".equals(tasks.get(0).name))tasks=java.util.Collections.emptyList();
            if(!tasks.isEmpty())liveCard.show(tasks.get(0),tasks.size()-1);
            int seen=tasks.isEmpty()?View.GONE:View.VISIBLE;if(liveCard.getVisibility()!=seen)liveCard.setVisibility(seen);
        }
        if(vgpActivity!=null){boolean showStatus=!covered&&Control.vgpOverlayVisible()&&!(Control.vgpEnabled()&&Control.vgpStatusOverlay())&&Control.vgpStatusNeedsAttention()&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing());if(vgpActivity.getVisibility()!=(showStatus?View.VISIBLE:View.GONE))vgpActivity.setVisibility(showStatus?View.VISIBLE:View.GONE);if(showStatus)setTextIfChanged(vgpActivity,"Autopilot  |  "+FriendlyStatus.of(Control.vgpStatus()));}
        if(mapCatchBadge!=null)mapCatchBadge.refresh(!covered&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing())&&!Control.catchScreenVisible());
        if(vgpMarker!=null){boolean show=!covered&&Control.vgpTargetVisible()&&!settings.isVisible();vgpMarker.setVisibility(show?View.VISIBLE:View.GONE);if(show){vgpMarker.setX(Control.vgpTargetX()*parent.getWidth()-dp(19)*vgpMarker.getScaleX());vgpMarker.setY(Control.vgpTargetY()*parent.getHeight()-dp(36)-dp(46)*vgpMarker.getScaleY());vgpMarker.invalidate();}}
        if(transferToggle!=null){transferToggle.setVisibility(!covered&&Control.transferOverlayVisible()&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing())?View.VISIBLE:View.GONE);setDescriptionIfChanged(transferToggle,transferToggleDescription());
            int look=(Control.transferKeepAll()?1:0)|(Control.autoTransferEnabled()?2:0)|(Theme.dark()?4:0);if(look!=transferToggleLook){transferToggleLook=look;transferToggle.invalidate();}}

        String routeReward=Control.takeGameRoutesRewardNotice();
        if(!routeReward.isEmpty()&&!overlaysHidden)Toast.makeText(activity,routeReward,Toast.LENGTH_LONG).show();
        if(gameRoutesOverlay!=null)gameRoutesOverlay.refresh(!covered&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing()));
        if(cooldownTimer!=null){cooldownTimer.setVisibility(Control.cooldownOverlay()&&!covered?View.VISIBLE:View.GONE);setTextIfChanged(cooldownTimer,Cooldown.label());int cooldownColor=Cooldown.remaining()>0?Theme.warn():accent();if(cooldownTimer.getCurrentTextColor()!=cooldownColor)cooldownTimer.setTextColor(cooldownColor);}
        // The view combines this Pad-side gate with Control.localTimeOverlay()/desiredEnabled() and its own throttle;
        // a false gate (settings open, quick menu up, or overlays hidden) stops its clock work entirely.
        if(statusPill!=null){
            statusPill.refresh(RailSettings.statusPill()&&!covered&&!overlaysHidden&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing()));}
        if(localTime!=null){localTime.refresh(!covered&&!overlaysHidden&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing()));}
        if (lastEnabled != Control.engine.enabled) { lastEnabled = Control.engine.enabled; stick.invalidate(); }
        // The launcher's status dot shows whether spoofing is on; redraw it only when that changes.
        if (launcher != null && launcherSpoofing != Control.desiredEnabled()) { launcherSpoofing = Control.desiredEnabled(); launcher.invalidate(); }
        if(encounterBerry!=null)encounterBerry.refresh();
        if(quickMenu!=null)quickMenu.onRefresh();
        if(railsVersion!=RailSettings.version()&&downRail!=null)buildRails();
        if(!welcomeOpened&&!RailSettings.welcomed()&&Control.mapClear()&&!PtcImport.running()&&!overlaysHidden&&!panelOpen()){welcomeOpened=true;WelcomeDialog.show(activity,()->{applyTheme();refresh();});}
        if(launcher!=null)setDescriptionIfChanged(launcher,(railsOpen()?"Hide":"Show")+" PGRazor buttons. Touch and hold for the quick menu. Drag to reposition.");
        boolean railsShown=launcher!=null&&launcher.getWidth()>0&&!overlaysHidden&&railsOpen()&&!settings.isVisible()&&!(quickMenu!=null&&quickMenu.isShowing());
        if(railsShown)placeRails();
        if(downRail!=null)downRail.refresh(railsShown,railsTapped);if(sideRail!=null)sideRail.refresh(railsShown,railsTapped);
        railsTapped=false;
        // The hidden panel is GONE; openSettings() refreshes it immediately after show().
        if(settings.isVisible())settings.refresh();
        if(backKey!=null)backKey.sync(panelOpen());
    }
    // The toggles' drawn state; they are redrawn only when it changes, not on every 100 ms tick.
    private int vgpToggleLook=-1,transferToggleLook=-1;
    private static void setDescriptionIfChanged(View view,CharSequence value){
        if(!android.text.TextUtils.equals(view.getContentDescription(),value))view.setContentDescription(value);
    }
    /** TextView.setText requests a layout pass even for identical text; this tick runs every 100 ms. */
    private static void setTextIfChanged(TextView view,CharSequence value){
        if(!android.text.TextUtils.equals(view.getText(),value))view.setText(value);
    }
    private final Runnable tick = new Runnable() {
        public void run() {
            if (closed) return;
            Control.checkLease();
            boolean small = PipMode.active(activity);
            if (small != pip) {
                pip = small;
                if (small) { stick.release(true); if (quickMenu != null && quickMenu.isShowing()) quickMenu.hide(); }
                overlays.setVisibility(small || overlaysHidden ? View.GONE : View.VISIBLE);
                Control.event("pip", small ? "small" : "full");
                if (small) PipMode.watch(activity, true);
            } else if (small) PipMode.watch(activity, false);
            long now = SystemClock.elapsedRealtime();
            refreshJoystickVisibility();
            stick.applyMotion(now);
            boolean wasWalking = Control.engine.walking;
            MotionEngine.RouteProgress before=Control.engine.routeProgress();
            Control.stepMotion((now-lastTick)/1000.0,stick.isHeld()); lastTick = now;
            Control.tickGameRoutes();
            MotionEngine.RouteProgress after=Control.engine.routeProgress();
            if (before.total>1 && after.total==before.total && after.visited>before.visited)
                Control.event("route-progress", "visited=" + after.visited + "/" + after.total);
            if (wasWalking && !Control.engine.walking && Control.engine.enabled) {
                Control.event(before.total>1 ? "route-completed" : "walk-arrived", String.format(Locale.US,"lat=%.7f lon=%.7f; holding destination",Control.engine.latitude,Control.engine.longitude));
                Control.saveState();
            }
            Control.checkpoint(now);
            refresh();
            if (now-lastPositionCheck >= 5000 && Control.engine.enabled) {
                lastPositionCheck = now;
                // Sample movement every five seconds, stationary once a minute; preserve room for failure evidence.
                String where = String.format(Locale.US, "lat=%.7f lon=%.7f speed=%.3f walking=%s idleWalking=%s", Control.engine.latitude, Control.engine.longitude, Control.engine.metersPerSecond(), Control.engine.walking, Control.engine.idleWalkingActive());
                if (!where.equals(lastPosition) || now-lastLog >= 60000) {
                    lastLog = now; lastPosition = where;
                    Control.event("position", where + String.format(Locale.US, " reads=%d/%d", Control.latitudeReads, Control.longitudeReads));
                }
            }
            handler.postDelayed(this, 100);
        }
    };
    private EditText input(String value, String hint) {
        EditText e = new EditText(dialogContext()); e.setSingleLine(true); e.setHint(hint); e.setText(value);
        e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL|InputType.TYPE_NUMBER_FLAG_SIGNED); return e;
    }
    private void edit() {
        if (Control.engine.walking) Control.event("walk-cancelled", "Coordinates editor opened");
        stick.release(); refresh();
        LinearLayout form = new LinearLayout(activity); form.setOrientation(LinearLayout.VERTICAL); form.setPadding(dp(24),dp(8),dp(24),dp(8));
        EditText lat = input(Double.toString(Control.engine.latitude), "Latitude (-90 to 90)");
        EditText lon = input(Double.toString(Control.engine.longitude), "Longitude (-180 to 180)");
        EditText speed = input(Double.toString(Control.engine.speedKmh), "Speed (0 or 0.5–" + MotionEngine.MAX_SPEED_KMH + " km/h)");
        for (EditText field : new EditText[]{lat, lon, speed}) form.addView(field);
        AlertDialog dialog = new AlertDialog.Builder(dialogContext()).setTitle("Coordinates & speed").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        final AlertDialog[] confirmation = {null};
        DialogLifecycle.bind(activity,dialog,()->{if(confirmation[0]!=null)confirmation[0].dismiss();});
        dialog.setOnShowListener(d -> dialog.getButton(-1).setOnClickListener(v -> {
            try {
                // Validate all fields before committing any state.
                MotionEngine check = new MotionEngine(); check.position(Double.parseDouble(lat.getText().toString().trim()), Double.parseDouble(lon.getText().toString().trim())); check.speed(Double.parseDouble(speed.getText().toString().trim()));
                confirmation[0]=TeleportDialog.confirm(activity,check.latitude,check.longitude,(latitude,longitude)->{
                    if(!quickTeleport(latitude,longitude))return false;
                    Control.engine.speed(check.speedKmh); Control.saveState();
                    Control.event("coordinates-set", latitude + "," + longitude + " speed=" + check.speedKmh);
                    refresh(); dialog.dismiss(); return true;
                });
            } catch (IllegalArgumentException error) { speed.setError("Enter valid coordinates and a speed of 0 or 0.5–" + MotionEngine.MAX_SPEED_KMH + " km/h."); }
        })); dialog.show();styleTree(form);
    }
    /** "Hide overlay": confirm first, naming the three-finger tap that shows the overlays again. */
    void confirmHideOverlays() {
        if(closed||overlaysHidden||activity.isFinishing()||activity.isDestroyed()||hideOverlaysDialog!=null)return;
        AlertDialog dialog=new AlertDialog.Builder(dialogContext())
            .setTitle("Hide overlay?")
            .setMessage("All PGRazor buttons, status bars, messages and in-game IV text will be hidden so the game looks stock. To show them again, tap the screen with three fingers at once.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Hide",(d,w)->setOverlaysHidden(true)).create();
        hideOverlaysDialog=dialog;
        DialogLifecycle.bind(activity,dialog,()->{if(hideOverlaysDialog==dialog)hideOverlaysDialog=null;});
        dialog.setOnShowListener(d->Theme.chrome(dialog));
        dialog.show();
    }
    private void setOverlaysHidden(boolean hidden){
        if(closed||overlaysHidden==hidden)return;
        overlaysHidden=hidden;Control.setOverlaysHidden(hidden);
        if(hidden){stick.release(true);if(quickMenu!=null&&quickMenu.isShowing())quickMenu.hide();}
        overlays.setVisibility(hidden||pip?View.GONE:View.VISIBLE);
        Control.event("overlays",hidden?"hidden":"shown");
        if(!hidden){Toast.makeText(activity,"PGRazor overlay shown",Toast.LENGTH_SHORT).show();refresh();}
    }
    /**
     * Sees every finger that touches down anywhere on screen and never takes the touch, so the game
     * and the overlays behave as before. The decor view splits multi-finger touches, so each finger
     * arrives here as its own down event. While the overlay is hidden, three fingers landing within
     * 250 ms at least 24dp apart show it again; one finger tapping the same spot quickly does not.
     */
    private final class ThreeFingerWatcher extends View {
        private final long[] times=new long[3];
        private final float[] xs=new float[3],ys=new float[3];
        private int next;
        ThreeFingerWatcher(Context context){super(context);setClickable(false);setFocusable(false);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override public boolean dispatchTouchEvent(MotionEvent e){
            int action=e.getActionMasked();
            // Map catch's tap and hold measures from here: this view sees each touch before the game does.
            if(action==MotionEvent.ACTION_DOWN){touchedAt=SystemClock.elapsedRealtime();NativeCore.noteTouchDown(e.getEventTime());}
            if(!overlaysHidden||(action!=MotionEvent.ACTION_DOWN&&action!=MotionEvent.ACTION_POINTER_DOWN))return false;
            if(e.getPointerCount()>=3){unhide();return false;}
            int index=e.getActionIndex();
            times[next]=e.getEventTime();xs[next]=e.getX(index);ys[next]=e.getY(index);next=(next+1)%3;
            long newest=e.getEventTime();float apart=dp(24);
            boolean together=true;
            for(int i=0;i<3&&together;i++){
                together=times[i]!=0&&newest-times[i]<=250;
                for(int j=i+1;j<3&&together;j++)together=Math.hypot(xs[i]-xs[j],ys[i]-ys[j])>=apart;
            }
            if(together)unhide();
            return false;
        }
        private void unhide(){java.util.Arrays.fill(times,0);post(()->setOverlaysHidden(false));}
    }
    /** Catch on map's tap and hold: a held Pokémon now opens on release. Follows the system touch-feedback setting. */
    void holdReady(){
        final View view=unhideWatcher;
        if(view!=null)view.post(()->{if(!closed)view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);});
    }
    /** A ground tap must never silently replace a planned route. */
    void confirmStopRoute() {
        if(closed||activity.isFinishing()||activity.isDestroyed()||stopRouteDialog!=null)return;
        final long token=Control.engine.activeRouteToken();if(token==0)return;
        AlertDialog dialog=new AlertDialog.Builder(dialogContext())
            .setTitle("Stop route?")
            .setMessage("A route or Autowalk is running. Do you want to stop it?")
            .setNegativeButton("Keep walking",null)
            .setPositiveButton("Stop route",(d,w)->{
                if(!closed&&Control.engine.stopRoute(token)){
                    Control.saveState();Control.event("route-stopped","Confirmed after map tap");refresh();
                }
            }).create();
        stopRouteDialog=dialog;
        DialogLifecycle.bind(activity,dialog,()->{if(stopRouteDialog==dialog)stopRouteDialog=null;});
        dialog.setOnShowListener(d->Theme.chrome(dialog));
        dialog.show();
    }

    /** Shared World map handler for both the settings list and the quick menu Map row. */
    private void openWorldMap() {
        if(quickMenu!=null)quickMenu.hide();
        stick.release(true);
        Control.event("map-open", "Browsing does not apply a destination; current walk=" + Control.engine.walking);
        WorldMapDialog.show(activity, Control.engine.latitude, Control.engine.longitude, (lat, lon) -> {
            if (!Control.canEnable()) { Toast.makeText(activity,"Location adapter is not ready",Toast.LENGTH_SHORT).show(); return false; }
            try {
                stick.release(); Control.teleport(lat, lon);
                Control.event("map-teleport", String.format(Locale.US,"lat=%.7f lon=%.7f",lat,lon));
                refresh(); return true;
            } catch (IllegalArgumentException error) { Toast.makeText(activity,"Select valid coordinates",Toast.LENGTH_SHORT).show(); return false; }
        }, (lat, lon) -> {
            if (!Control.canEnable()) { Toast.makeText(activity,"Location adapter is not ready",Toast.LENGTH_SHORT).show(); return false; }
            try {
                stick.release(); Control.walkTo(lat, lon);
                Control.event("walk-started", String.format(Locale.US,"targetLat=%.7f targetLon=%.7f speedKmh=%.2f",lat,lon,Control.engine.speedKmh));
                if (!Control.engine.walking) Control.event("walk-arrived", "Already at selected destination");
                refresh(); return true;
            } catch (IllegalArgumentException error) { Toast.makeText(activity,"Select valid coordinates",Toast.LENGTH_SHORT).show(); return false; }
        }, (waypoints, loop) -> {
            if (!Control.canEnable()) { Toast.makeText(activity,"Location adapter is not ready",Toast.LENGTH_SHORT).show(); return false; }
            try {
                stick.release(true); Control.walkRoute(waypoints, loop);
                MotionEngine.RouteProgress progress=Control.engine.routeProgress();
                Control.event("route-started", String.format(Locale.US,"stops=%d visited=%d remainingMeters=%.2f speedKmh=%.2f loop=%s",progress.total,progress.visited,progress.remainingMeters,Control.engine.speedKmh,loop));
                refresh(); return true;
            } catch (IllegalArgumentException error) { Toast.makeText(activity,error.getMessage(),Toast.LENGTH_SHORT).show(); return false; }
        });
    }
    /** Opens the existing settings panel full screen; the game runtime is left untouched. */
    void openSettings() { openSettings(-1); }
    /** Opens one settings page ({@link SettingsPanel#CATCH} and so on), or the home for -1. */
    void openSettings(int page) {
        if(quickMenu!=null)quickMenu.hide();
        stick.release(true);
        settings.show(page); settings.applyInsets(parent.getRootWindowInsets());
        Control.event("settings-open", "Full-screen panel; runtime unaffected");
        refresh();
    }
    /** Shared quick teleport for the Favorites and Teleport modals; validates readiness. */
    private boolean quickTeleport(double latitude, double longitude) {
        if (!Control.canEnable()) { Toast.makeText(activity,"Location adapter is not ready",Toast.LENGTH_SHORT).show(); return false; }
        try {
            stick.release(); Control.teleport(latitude, longitude);
            Control.event("quick-teleport", String.format(Locale.US,"lat=%.7f lon=%.7f",latitude,longitude));
            refresh(); return true;
        } catch (IllegalArgumentException error) { Toast.makeText(activity,"Enter valid coordinates",Toast.LENGTH_SHORT).show(); return false; }
    }
    void confirmMapTeleport(double latitude,double longitude,int mode,int epoch) {
        TeleportDialog.confirm(activity,latitude,longitude,(lat,lon)->{
            if(closed||!Control.mapTapAllowed()||mode!=Control.mapTapMode()||epoch!=Control.mapTapEpoch()||Control.engine.activeRouteToken()!=0) {
                Toast.makeText(activity,"Map-tap settings changed; tap the map again.",Toast.LENGTH_SHORT).show();return true;
            }
            if(!quickTeleport(lat,lon))return false;
            Control.event("map-tap-applied",String.format(Locale.US,"mode=%d lat=%.7f lon=%.7f",mode,lat,lon));return true;
        });
    }
    private boolean quickWalk(double latitude,double longitude) {
        if(!Control.canEnable()){Toast.makeText(activity,"Location adapter is not ready",Toast.LENGTH_SHORT).show();return false;}
        try {
            stick.release();Control.walkTo(latitude,longitude);
            Control.event("quick-walk",String.format(Locale.US,"lat=%.7f lon=%.7f",latitude,longitude));
            refresh();return true;
        } catch(IllegalArgumentException error){Toast.makeText(activity,"Select valid coordinates",Toast.LENGTH_SHORT).show();return false;}
    }
    public void close() {
        if (closed) return;
        closed = true;if(stopRouteDialog!=null)stopRouteDialog.dismiss(); stick.release(false); Control.suspendForBackground();  // leaving the game ends any walk, as before
        handler.removeCallbacks(tick);
        if(backKey!=null){backKey.close();backKey=null;}
        if(quickMenu!=null){quickMenu.destroy();quickMenu=null;}
        if(downRail!=null){downRail.destroy();downRail=null;}if(sideRail!=null){sideRail.destroy();sideRail=null;}
        if(statusDrag!=null){statusDrag.detach();statusDrag=null;}if(cooldownDrag!=null){cooldownDrag.detach();cooldownDrag=null;}if(vgpDrag!=null){vgpDrag.detach();vgpDrag=null;}if(transferDrag!=null){transferDrag.detach();transferDrag=null;}if(gameRoutesDrag!=null){gameRoutesDrag.detach();gameRoutesDrag=null;}
        if(localTimeDrag!=null){localTimeDrag.detach();localTimeDrag=null;}if(localTime!=null){localTime.close();overlays.removeView(localTime);localTime=null;}
        if(buddyEmotionDrag!=null){buddyEmotionDrag.detach();buddyEmotionDrag=null;}
        if(buddyEmotionStatus!=null)overlays.removeView(buddyEmotionStatus);
        if(automationDrag!=null){automationDrag.detach();automationDrag=null;}
        if(liveCard!=null){handles=null;overlays.removeView(liveCard);liveCard=null;}
        if(catchChanceDrag!=null){catchChanceDrag.detach();catchChanceDrag=null;}if(catchChance!=null){overlays.removeView(catchChance);catchChance=null;}
        if(gymFeedDrag!=null){gymFeedDrag.detach();gymFeedDrag=null;}
        SessionStats.flush();if(encounterDrag!=null){encounterDrag.detach();encounterDrag=null;}if(encounterBadge!=null){overlays.removeView(encounterBadge);encounterBadge=null;}
        if(shinyPopup!=null){shinyPopup.dismiss();shinyPopup=null;}if(shinyMark!=null){overlays.removeView(shinyMark);shinyMark=null;}if(nonShinyMarks!=null){overlays.removeView(nonShinyMarks);nonShinyMarks=null;}if(areaRing!=null){overlays.removeView(areaRing);areaRing=null;}
        if(shinyDrag!=null){shinyDrag.detach();shinyDrag=null;}if(shinyBadge!=null){overlays.removeView(shinyBadge);shinyBadge=null;}
        if(shundoDrag!=null){shundoDrag.detach();shundoDrag=null;}if(launcherDrag!=null){launcherDrag.detach();launcherDrag=null;}if(shundoOverlay!=null){shundoOverlay.close();overlays.removeView(shundoOverlay);shundoOverlay=null;}
        if(nearbyDrag!=null){nearbyDrag.detach();nearbyDrag=null;}if(nearbyOverlay!=null){nearbyOverlay.close();overlays.removeView(nearbyOverlay);nearbyOverlay=null;}
        if(gymAutomationStatus!=null){overlays.removeView(gymAutomationStatus);gymAutomationStatus=null;}
        if(gymFeedOverlay!=null){gymFeedOverlay.close();overlays.removeView(gymFeedOverlay);gymFeedOverlay=null;}
        settings.close();if(hideOverlaysDialog!=null)hideOverlaysDialog.dismiss();
        handler.removeCallbacks(hideStickBanner);if(stickBanner!=null){overlays.removeView(stickBanner);stickBanner=null;}
        if(gameDim!=null){gameDim.animate().cancel();parent.removeView(gameDim);gameDim=null;}
        parent.removeView(settings.view());handler.removeCallbacks(hideTapHint);overlays.removeView(statusPill);overlays.removeView(tapHint);overlays.removeView(launcher);overlays.removeView(joystickOverlay);if(encounterBerry!=null){encounterBerry.close();overlays.removeView(encounterBerry);}if(cooldownTimer!=null)overlays.removeView(cooldownTimer);if(vgpToggle!=null)overlays.removeView(vgpToggle);if(vgpActivity!=null)overlays.removeView(vgpActivity);if(vgpMarker!=null)overlays.removeView(vgpMarker);if(mapCatchBadge!=null){overlays.removeView(mapCatchBadge);mapCatchBadge=null;}if(transferToggle!=null)overlays.removeView(transferToggle);if(gameRoutesOverlay!=null){gameRoutesOverlay.close();overlays.removeView(gameRoutesOverlay);}
        parent.removeView(overlays);if(unhideWatcher!=null)parent.removeView(unhideWatcher);
        if(blackScreen!=null){blackScreen.setOnClickListener(null);parent.removeView(blackScreen);blackScreen=null;blackHint=null;}
        if(proximityPocketMode!=null)proximityPocketMode.close();
        ShundoSniper.setDark(false);  // leaving the game ends the black screen; it is not brought back on return
        settings.view().setOnApplyWindowInsetsListener(null);
        stick.release();
        Control.event("panel-closed", "Runtime suspended on activity change; desiredEnabled=" + Control.desiredEnabled() + "; movement stopped");
    }
    private final class Stick extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final JoystickLock.State lockState = new JoystickLock.State();
        float x, y;
        long cameraGesture=-1;
        boolean gestureCamera;
        final Runnable centerLockRunnable = () -> {
            if (lockState.onCenterTimerFired()) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                showStickBanner("Drag to lock direction");
                invalidate();
            }
        };
        final Runnable unlockRunnable = () -> {
            if (lockState.onUnlockTimerFired()) {
                release(false);
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                Control.event("joystick-unlocked", "Padlock long press");
                showStickBanner("Joystick unlocked");
            }
        };

        Stick(Context c) {
            super(c);
            setHapticFeedbackEnabled(true);
            updateDescription();
        }

        boolean isHeld() { return lockState.isHeld(); }

        private void updateDescription() {
            setContentDescription(lockState.isLocked ? "Location joystick: locked, long-press lock icon to unlock" : "Location joystick: drag to move, release to stop");
        }

        void release() { release(false); }
        void release(boolean preserveWalk) {
            removeCallbacks(centerLockRunnable);
            removeCallbacks(unlockRunnable);
            final boolean driving = lockState.isHeld();
            lockState.release();
            x = y = 0;
            cameraGesture = -1;
            updateDescription();
            // A destination walk (a map-tap or Favorites walk-to, Autowalk, an in-game Route) and idle walking are
            // kept when walking is preserved, e.g. while Settings opens: input(0, 0) would clear the route and
            // restart idle walking. Joystick movement is neither (walking stays false), so it still stops.
            // An untouched joystick leaves the engine alone too: stopping it would end an automation that is
            // standing still (Auto Rocket waiting at a stop) as if the player had moved.
            if (!(preserveWalk && (!driving || Control.engine.walking || Control.engine.idleWalkingActive()))) {
                Control.engine.input(0, 0);
                Control.engine.stop();
            }
            Control.saveState();
            invalidate();
        }

        private void finishLock() {
            removeCallbacks(centerLockRunnable);
            removeCallbacks(unlockRunnable);
            double angle = lockState.lockAngle;
            x = (float) Math.cos(angle);
            y = (float) Math.sin(angle);
            updateDescription();
            getParent().requestDisallowInterceptTouchEvent(false);
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            applyMotion(SystemClock.elapsedRealtime());
            Control.event("joystick-locked", String.format(Locale.US, "Locked at %.1f deg", Math.toDegrees(angle)));
            showStickBanner("Joystick locked");
            invalidate();
        }

        private float discRadius(float cx, float cy) {
            // Keep 36/92 of the view half-width clear around the disc for the locked knob and unlock ring at any radius.
            return Math.min(cx, cy) * (56f / 92f);
        }

        void applyMotion(long now) {
            if (!lockState.isHeld()) return;
            if (!joystickAllowed() || !Control.engine.enabled || !Control.canEnable() || gestureCamera != Control.cameraRelative()) {
                release(true);
                return;
            }
            boolean wasWalking = Control.engine.walking;
            if (gestureCamera) {
                if (!Control.applyCameraInput(cameraGesture, x, -y, now)) {
                    if (lockState.isLocked) {
                        cameraGesture = Control.beginCameraGesture();
                        if (cameraGesture < 0 || !Control.applyCameraInput(cameraGesture, x, -y, now)) return;
                    } else {
                        release(true);
                        Control.event("joystick-released", "Camera unavailable or changed; a new drag is required");
                        return;
                    }
                }
            } else Control.engine.input(x, -y);
            if (wasWalking) Control.event("walk-cancelled", "Manual joystick input");
        }
        private void drawLockIcon(Canvas canvas, float lx, float ly, float size, int color, int holeColor, boolean locked) {
            paint.setColor(color);
            float prevWidth = paint.getStrokeWidth();
            Paint.Style prevStyle = paint.getStyle();
            Paint.Cap prevCap = paint.getStrokeCap();

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(1f, size * 0.12f));
            float shackleW = size * 0.44f;
            float shackleH = size * 0.44f;
            float shackleTop = ly - size * 0.50f;
            float bodyTop = ly - size * 0.08f;
            RectF shackleRect = new RectF(lx - shackleW / 2f, shackleTop, lx + shackleW / 2f, shackleTop + shackleH);
            canvas.drawArc(shackleRect, 180, 180, false, paint);
            canvas.drawLine(shackleRect.left, shackleTop + shackleH / 2f, shackleRect.left, bodyTop, paint);
            canvas.drawLine(shackleRect.right, shackleTop + shackleH / 2f, shackleRect.right, bodyTop - (locked ? 0 : size * 0.14f), paint);

            paint.setStyle(Paint.Style.FILL);
            float bodyW = size * 0.62f;
            float bodyH = size * 0.44f;
            RectF body = new RectF(lx - bodyW / 2f, bodyTop, lx + bodyW / 2f, bodyTop + bodyH);
            float corner = size * (2.5f / 15f);
            canvas.drawRoundRect(body, corner, corner, paint);

            if (size >= dp(7f)) {
                paint.setColor(holeColor);
                canvas.drawCircle(lx, ly + size * 0.08f, size * (1.6f / 15f), paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, size * (1.3f / 15f)));
                canvas.drawLine(lx, ly + size * 0.08f, lx, ly + size * 0.20f, paint);
            }

            paint.setStyle(prevStyle);
            paint.setStrokeWidth(prevWidth);
            paint.setStrokeCap(prevCap);
        }
        protected void onDraw(Canvas canvas) {
            float cx=getWidth()/2f, cy=getHeight()/2f, radius=discRadius(cx, cy), unit=radius/56f;
            float inner=radius*.60f;
            // Transparent instrument disc: the game stays visible through it; a hairline rim, a faint
            // travel ring and four short ticks define the control without a heavy chrome plate.
            // Sizes are in disc units (1 unit = 1 dp at the default 56 dp radius) so they follow the joystick size.
            paint.setStyle(Paint.Style.FILL);paint.setColor((surface()&0x00ffffff)|0x66000000);canvas.drawCircle(cx,cy,radius,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1f,unit));paint.setColor((muted()&0x00ffffff)|0x88000000);canvas.drawCircle(cx,cy,radius,paint);
            paint.setColor((muted()&0x00ffffff)|0x55000000);canvas.drawCircle(cx,cy,inner,paint);
            paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeWidth(Math.max(1f,1.5f*unit));paint.setColor((muted()&0x00ffffff)|0x99000000);
            float outer=radius-5f*unit, innerTick=radius-15f*unit;
            canvas.drawLine(cx,cy-outer,cx,cy-innerTick,paint); canvas.drawLine(cx,cy+innerTick,cx,cy+outer,paint);
            canvas.drawLine(cx-outer,cy,cx-innerTick,cy,paint); canvas.drawLine(cx+innerTick,cy,cx+outer,cy,paint);
            // The knob: translucent accent fill, a crisp rim and one highlight so it reads as a stick.
            float kx=cx+x*inner*.90f, ky=cy+y*inner*.90f, kr=17f*unit;
            int knobColor = Control.engine.enabled ? accent() : Theme.faint();
            paint.setStyle(Paint.Style.FILL);paint.setColor((knobColor&0x00ffffff)|0xaa000000);
            canvas.drawCircle(kx,ky,kr,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1f,1.2f*unit));paint.setColor(knobColor);
            canvas.drawCircle(kx,ky,kr,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(0x40ffffff);canvas.drawCircle(kx-5f*unit,ky-5f*unit,4f*unit,paint);
            int contrast = Theme.surface();
            if (lockState.isLocked) {
                drawLockIcon(canvas, kx, ky, 15f*unit, contrast, knobColor, true);
                if (lockState.unlockHolding) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(1f, 2.5f*unit));
                    paint.setColor(ink());
                    canvas.drawCircle(kx, ky, 24f*unit, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
            } else if (lockState.centerArmed) {
                drawLockIcon(canvas, kx, ky, 15f*unit, contrast, knobColor, false);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, 2f*unit));
                paint.setColor(contrast);
                canvas.drawCircle(kx, ky, 23f*unit, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }

        public boolean onTouchEvent(MotionEvent e) {
            if (!joystickAllowed()) {
                if (lockState.isHeld()) release(true);
                getParent().requestDisallowInterceptTouchEvent(false);
                return false;
            }
            int action = e.getActionMasked();
            float cx = getWidth() / 2f, cy = getHeight() / 2f, radius = discRadius(cx, cy);
            if (action == MotionEvent.ACTION_DOWN) {
                float rawDownX = (e.getX() - cx) / radius;
                float rawDownY = (e.getY() - cy) / radius;
                float distDown = (float) Math.hypot(rawDownX, rawDownY);
                if (lockState.isLocked) {
                    if (!lockState.onDown(e.getPointerId(0), rawDownX, rawDownY)) return false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    removeCallbacks(unlockRunnable);
                    postDelayed(unlockRunnable, JoystickLock.UNLOCK_HOLD_MS);
                    invalidate();
                    return true;
                }
                if (distDown > 1.12f) return false;
                getParent().requestDisallowInterceptTouchEvent(true);
                if (Control.engine.walking) {
                    Control.engine.stop();
                    Control.saveState();
                    Control.event("walk-cancelled", "Manual joystick touch");
                }
                removeCallbacks(centerLockRunnable);
                removeCallbacks(unlockRunnable);
                lockState.onDown(e.getPointerId(0), rawDownX, rawDownY);
                if (lockState.holdingCenter) {
                    postDelayed(centerLockRunnable, JoystickLock.CENTER_HOLD_MS);
                }
                gestureCamera = Control.cameraRelative();
                cameraGesture = gestureCamera ? Control.beginCameraGesture() : -1;
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                getParent().requestDisallowInterceptTouchEvent(false);
                release(true);
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
                int upId = e.getPointerId(e.getActionIndex());
                if (action == MotionEvent.ACTION_UP) getParent().requestDisallowInterceptTouchEvent(false);
                if (upId != lockState.pointer) return true;
                getParent().requestDisallowInterceptTouchEvent(false);
                removeCallbacks(centerLockRunnable);
                removeCallbacks(unlockRunnable);
                if (lockState.isLocked) {
                    lockState.onPointerUp(upId);
                    invalidate();
                    return true;
                }
                if (lockState.onPointerUp(upId)) {
                    finishLock();
                } else {
                    release(false);
                    Control.event("joystick", "released");
                }
                return true;
            }
            if (lockState.pointer < 0) return true;
            int index = e.findPointerIndex(lockState.pointer);
            if (index < 0) return true;
            float rawX = (e.getX(index) - cx) / radius;
            float rawY = (e.getY(index) - cy) / radius;
            if (lockState.isLocked) {
                if (!lockState.onLockedMove(rawX, rawY)) {
                    removeCallbacks(unlockRunnable);
                    invalidate();
                }
                return true;
            }
            float dist = (float) Math.hypot(rawX, rawY);
            float length = Math.max(1f, dist);
            x = rawX / length;
            y = rawY / length;
            if (dist < 0.08f) x = y = 0;

            boolean wasHoldingCenter = lockState.holdingCenter;
            lockState.onMove(dist, Math.atan2(y, x));
            if (wasHoldingCenter && !lockState.holdingCenter) {
                removeCallbacks(centerLockRunnable);
            }

            applyMotion(SystemClock.elapsedRealtime());
            invalidate();
            return true;
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            removeCallbacks(centerLockRunnable);
            removeCallbacks(unlockRunnable);
        }
    }
}
