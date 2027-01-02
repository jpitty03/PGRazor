package dev.pgrazor;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.Locale;

/**
 * The full-screen PGRazor settings body: a home screen of icon rows, one per category, each opening
 * a page that holds that category's switches, checkboxes, status captions and groups, plus their
 * construction and per-frame refresh. Extracted from {@link Pad}, which keeps overlay
 * attachment/lifecycle, the launcher/quick menu and the joystick. This panel never touches those
 * overlays directly; the few cross-cutting actions it triggers go through {@link Host} so Pad's
 * internals stay private. Settings keys and the {@link Control} API are unchanged.
 */
final class SettingsPanel {
    /** Narrow callback surface back into Pad: everything the settings body needs that lives with the overlays/joystick. */
    interface Host {
        /** Full refresh (overlays + this panel); matches Pad's existing single refresh entry point. */
        void refresh();
        /** Re-theme overlays and this panel after a dark/light toggle. */
        void applyTheme();
        /** Release the location joystick, optionally preserving an in-progress walk. */
        void releaseJoystick(boolean preserveWalk);
        /** Persist the joystick-visible choice and reflect it on the overlay Pad owns. */
        void setJoystickVisible(boolean visible);
        /** Open the shared World map (also used by the quick menu). */
        void openMap();
        /** Show or dismiss the window that hosts this full-screen panel. */
        void onSettingsVisibilityChanged(boolean visible);
        /** Set system bar icons on whichever window currently hosts settings. */
        void applySettingsSystemBars(boolean darkIcons);
        void overlayPositions();
    }

    private final Activity activity;
    private final Context ui;
    final int scalePercent;
    private final Host host;
    private final PokemonSpeciesDialog.Session speciesEditors = new PokemonSpeciesDialog.Session();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final java.util.List<AlertDialog> itemDialogs = new java.util.ArrayList<>();
    private final LinearLayout panel, content, body, home, results;
    private final ScrollView bodyScroll;
    private TextView coords, speedReadout, homeStatus;
    private View closeIcon, themeIcon, backIcon;
    private TextView title, versionLabel, discord, discordInvite, discordStatus;
    private Button discordAction;
    private int accountsPage;
    private SettingsUi.Dot homeDot;
    private LinearLayout updateRow;
    private TextView updateTitle, updateDetail;
    private Switch darkSwitch, acrylicSwitch, iconsOnlySwitch;
    private SeekBar menuRowLimit;
    private boolean menuRowLimitDragging;
    private TextView activeTasks;
    private long nextActivityRefresh;
    // Settings search: the index is built once on first use, after every page has painted its labels.
    private SettingsSearch searchIndex;
    private final java.util.List<View> searchTargets=new java.util.ArrayList<>();
    private final java.util.HashSet<String> searchSeen=new java.util.HashSet<>();
    private LinearLayout searchBar;
    private EditText searchField;
    private View clearSearch;
    private String searchQuery="";
    private boolean suppressSearch, shortWindow;
    private int lastContentWidth=-1;
    // Category navigation: one home row and one page per category; current is -1 on the home screen.
    private final java.util.List<LinearLayout> pages=new java.util.ArrayList<>(), homeRows=new java.util.ArrayList<>();
    private final java.util.List<RowList> rowLists=new java.util.ArrayList<>();
    private final java.util.List<String> pageTitles=new java.util.ArrayList<>();
    private final java.util.List<TextView> pageSummaries=new java.util.ArrayList<>(), homeNames=new java.util.ArrayList<>();
    private final java.util.List<MenuIcon> homeIcons=new java.util.ArrayList<>();
    private HomeList homeTarget;
    private int current=-1, homeScroll;
    private Switch incubatorSwitch, eggPreviewSwitch;
    private Button incubatorPriority;
    private Button uiScale, autoPvp;
    private ModulePanel modulePanel;
    private int modulesPage = -1;
    private TextView incubatorStatus, eggPreviewStatus;
    // Primary action and cycle/dialog rows.
    private Button mapTap, throwGrade, throwVariety, storageIv, ivCatchMode, ivOwnedMode, itemSettings, cameraSample, interactionCapture, transferKeepList, concealUsernameValue;
    // Evolve-before-transfer rows: enable switch, stages cycle, selection-mode cycle, selected-species picker.
    private Switch evolveTransferSwitch;
    private Button evolveTransferStages, evolveTransferMaxCandy, evolveTransferMode, evolveTransferList;
    // Boolean settings use proper switches.
    private Switch skipTeleportSwitch;
    private Switch idleWalkSwitch, locationSwitch, vgpSwitch, joystickSwitch, cooldownSwitch, localTimeSwitch, encounterCounterSwitch, encounterOverlaySwitch, spawnSwitch, autoTransferSwitch,
        quickSpinSwitch, bulkTransferSwitch, radiusSpinSwitch, showRewardsSwitch, berrySwitch, quickSummarySwitch, catchPreviewSwitch, luckyEggSwitch, starPieceSwitch, curveSwitch, alwaysHitSwitch, arSwitch, blockNonShinySwitch, transferOverlaySwitch, catchChanceSwitch, autoBallSwitch, autoThrowSwitch, autoThrowMapSwitch, skipCutscenesSwitch, friendEggSwitch, concealUsernameSwitch, routeGiftSwitch,
        batteryResSwitch, batteryFpsSwitch, batteryQualitySwitch, batteryWorldSwitch, proximityPocketSwitch;
    private Button autoBallTarget, berryPriority, areaCatch;
    private KeepCutoff keepIv, keepLevel;
    private TextView evolveTransferHint;
    private LinearLayout transferShinyMinIvRow;
    private EditText transferShinyMinIvField;
    // Joystick radius slider.
    private LinearLayout joystickRadiusRow;
    private SeekBar joystickRadiusSlider;
    private TextView joystickRadiusValue;
    private CheckBox joystickScaleCheck;
    private boolean joystickRadiusDragging;
    private BerryPriorityPicker berryPicker;
    private TextView quickSummaryLabel, vgpStatus, cutsceneStatus, healStatus, smartBattleStatus;
    private Switch healSwitch, healReviveSwitch, smartBattleSwitch, gymRepeatSwitch, raidPremiumSwitch, pinapSwitch, scatterbugSwitch;
    private Button healWhen, healThreshold, healItems;
    private final CheckBox[] vgpChoices=new CheckBox[4];
    private CheckBox vgpStatusToggle, vgpCooldownStop;
    private TextView vgpTimer;
    private static String timerLabel(){int m=Control.vgpTimerMinutes();return "Auto-off timer: "+(m==0?"Off":m<60||m%60!=0?m+" min":m/60+" h");}
    // Status / caption lines (muted, readiness driven).
    private TextView state, steeringStatus, spawnStatus, quickSummaryStatus, transferStatus, quickSpinStatus,
        buddyStatus, giftStatus, itemStatus, rocketStatus, pvpStatus, battleStatus, quickBallStatus, ivStatus, cameraStatus, interactionStatus;
    // Multi-option groups keep checkboxes / radios.
    private final CheckBox[] transferProtection=new CheckBox[Control.TRANSFER_PROTECTION_COUNT];
    private final Switch[] pvpKeep=new Switch[3];
    private final Button[] pvpRank=new Button[3];
    private final CheckBox[] giftChoices=new CheckBox[3];
    private CheckBox pinPostcardsChoice;
    private final CheckBox[] quickMenuChoices=new CheckBox[QuickMenu.CUSTOMIZABLE.length];
    private final MenuIcon[] quickMenuIcons=new MenuIcon[QuickMenu.CUSTOMIZABLE.length];
    private final View[] quickMenuRows=new View[QuickMenu.CUSTOMIZABLE.length];
    private final java.util.List<View> quickMenuGrips=new java.util.ArrayList<>();
    private LinearLayout quickMenuList;
    private DragReorder quickMenuDrag;
    private final CheckBox[] rocketChoices=new CheckBox[3];
    private CheckBox pvpQuickChoice;
    private final CheckBox[] battleChoices=new CheckBox[10];
    private Runnable buddyRefresh=()->{},smartRefresh=()->{};
    // Groups gated by backend readiness (catch-summary support, ball-animation support), refreshed without
    // recreation, and the per-page notes shown while some of them are hidden.
    private final java.util.List<View> summaryGated=new java.util.ArrayList<>(), ballGated=new java.util.ArrayList<>(), spoofGated=new java.util.ArrayList<>();
    private final java.util.List<TextView> summaryNotes=new java.util.ArrayList<>(), ballNotes=new java.util.ArrayList<>();
    private LinearLayout cameraRoot, interactionRoot;
    private final java.util.List<TextView> groupHeads=new java.util.ArrayList<>();
    private final java.util.List<TextView> captions=new java.util.ArrayList<>();

    private int dp(float x){return SettingsUi.dp(ui,x);}
    private int ink(){return Theme.ink();}
    private int muted(){return Theme.muted();}
    private int accent(){return Theme.accent();}
    private GradientDrawable rounded(int color,int radius){return SettingsUi.rounded(ui,color,radius);}
    private void styleTree(View view){SettingsUi.styleTree(ui,view);}
    private Context dialogContext(){return Theme.wrap(activity);}
    private TextView text(String label,int size,int color){return SettingsUi.text(ui,label,size,color);}
    private Button button(String label){return SettingsUi.button(ui,label);}

    /** Compares before setting, so a 100 ms refresh tick does no text work and allocates nothing. */
    private static void set(TextView view,String value){
        if(view==null)return;
        String text=value==null?"":value;
        if(!text.contentEquals(NewFeatures.plain(view.getText().toString())))view.setText(text);
    }
    /** A status caption disappears when there is nothing to report instead of leaving a blank strip. */
    private static void status(TextView view,String value){
        if(view==null)return;
        String text=value==null?"":value;
        set(view,text);
        int visibility=text.isEmpty()?View.GONE:View.VISIBLE;
        if(view.getVisibility()!=visibility)view.setVisibility(visibility);
    }

    /** Rows share a card, hairline dividers and flat press feedback. */
    private final class RowList extends LinearLayout {
        RowList(){super(ui);rowLists.add(this);setOrientation(VERTICAL);setShowDividers(SHOW_DIVIDER_MIDDLE);setDividerDrawable(SettingsUi.hairline(ui));setDividerPadding(dp(12));}
        @Override public void addView(View child,int index,ViewGroup.LayoutParams params){
            if(child instanceof SettingsUi.RowButton)((SettingsUi.RowButton)child).setFlat(true);
            super.addView(child,index,params);
        }
    }

    /**
     * Category rows on the home screen: one column on phones and two once the content is wide
     * enough. Pairs are measured together so the two cards in a row stay the same height.
     */
    private final class HomeList extends ViewGroup {
        HomeList(){super(ui);}
        private boolean twoColumns(int width){return getChildCount()>1&&width>=dp(560);}
        private int columnWidth(int width,boolean two){return two?(width-dp(Theme.SPACE_3))/2:width;}
        private int measureChildAt(int index,int width){
            View child=getChildAt(index);
            child.measure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
            return child.getMeasuredHeight();
        }
        @Override protected void onMeasure(int widthSpec,int heightSpec){
            int width=MeasureSpec.getSize(widthSpec);
            if(MeasureSpec.getMode(widthSpec)==MeasureSpec.UNSPECIFIED)width=getResources().getDisplayMetrics().widthPixels;
            boolean two=twoColumns(width);int column=columnWidth(width,two);int height=0;
            if(two){
                for(int i=0;i<getChildCount();i+=2){
                    int pair=Math.max(measureChildAt(i,column),i+1<getChildCount()?measureChildAt(i+1,column):0);
                    height+=pair;if(i+2<getChildCount())height+=dp(Theme.SPACE_2);
                }
            }else{
                for(int i=0;i<getChildCount();i++){
                    height+=measureChildAt(i,column);if(i+1<getChildCount())height+=dp(Theme.SPACE_2);
                }
            }
            setMeasuredDimension(resolveSize(width,widthSpec),resolveSize(height,heightSpec));
        }
        @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
            int width=right-left;boolean two=twoColumns(width);int column=columnWidth(width,two);int y=0;
            if(two){
                for(int i=0;i<getChildCount();i+=2){
                    View first=getChildAt(i),second=i+1<getChildCount()?getChildAt(i+1):null;
                    int height=Math.max(first.getMeasuredHeight(),second==null?0:second.getMeasuredHeight());
                    first.layout(0,y,column,y+height);
                    if(second!=null)second.layout(column+dp(Theme.SPACE_3),y,column+dp(Theme.SPACE_3)+column,y+height);
                    y+=height;if(i+2<getChildCount())y+=dp(Theme.SPACE_2);
                }
            }else{
                for(int i=0;i<getChildCount();i++){
                    View child=getChildAt(i);int height=child.getMeasuredHeight();
                    child.layout(0,y,column,y+height);y+=height;if(i+1<getChildCount())y+=dp(Theme.SPACE_2);
                }
            }
        }
        @Override protected ViewGroup.LayoutParams generateDefaultLayoutParams(){
            return new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** One titled card of rows: a quiet label above a surface with a hairline border. */
    private LinearLayout group(LinearLayout owner,String label){
        LinearLayout root=new LinearLayout(ui);root.setOrientation(LinearLayout.VERTICAL);
        TextView head=text(label,(int)Theme.TYPE_SECTION,muted());head.setTypeface(Theme.medium());
        LinearLayout.LayoutParams headParams=new LinearLayout.LayoutParams(-1,-2);headParams.topMargin=dp(20);headParams.bottomMargin=dp(8);headParams.leftMargin=dp(2);
        root.addView(head,headParams);
        LinearLayout card=new LinearLayout(ui);card.setOrientation(LinearLayout.VERTICAL);card.setBackground(SettingsUi.cardBackground(ui));card.setPadding(dp(4),dp(2),dp(4),dp(2));card.setTag(SettingsUi.TAG_CARD,Boolean.TRUE);
        RowList rows=new RowList();rows.setTag(SettingsUi.TAG_GROUP,label);card.addView(rows);
        root.addView(card);owner.addView(root);groupHeads.add(head);
        return rows;
    }
    private LinearLayout plain(LinearLayout owner){LinearLayout v=new LinearLayout(ui);v.setOrientation(LinearLayout.VERTICAL);owner.addView(v);return v;}
    /** Stops what cannot run on the device location, before spoofing is switched off. */
    private void stopTravelAutomation(){
        AutoRaid.stop();AutoRocket.stop();AutoMax.stop();AutoGym.stop();StampRally.stop();
        if(OneShotAutomation.incenseRunning())OneShotAutomation.stopIncense();
        if(ShundoSniper.active())ShundoSniper.setEnabled(activity,false);
    }
    /** A launcher for something that walks or teleports: switched off while Location spoofing is off. */
    private Button travel(LinearLayout owner,String label,Runnable action){Button b=launch(owner,label,action);spoofGated.add(b);return b;}
    private Button launch(LinearLayout owner,String label,Runnable action){Button b=button(label);owner.addView(b);b.setOnClickListener(v->action.run());return b;}

    /** A collapsible card. Its header is the whole hit target, so opening it never needs a second tap target. */
    private LinearLayout section(LinearLayout owner,String label,boolean open){
        LinearLayout card=new LinearLayout(ui);card.setOrientation(LinearLayout.VERTICAL);card.setBackground(SettingsUi.cardBackground(ui));card.setTag(SettingsUi.TAG_CARD,Boolean.TRUE);
        LinearLayout head=new LinearLayout(ui);head.setOrientation(LinearLayout.HORIZONTAL);head.setGravity(Gravity.CENTER_VERTICAL);head.setMinimumHeight(dp(SettingsUi.rowMinHeight(ui)));head.setPadding(dp(14),dp(10),dp(10),dp(10));
        TextView title=text(label,(int)Theme.TYPE_SECTION,ink());title.setTypeface(Theme.medium());title.setLineSpacing(0,1.2f);title.setMaxLines(2);head.addView(title,new LinearLayout.LayoutParams(0,-2,1f));
        SettingsUi.Chevron chev=new SettingsUi.Chevron(ui);chev.open=open;head.addView(chev,new LinearLayout.LayoutParams(dp(24),dp(24)));
        RowList rows=new RowList();rows.setVisibility(open?View.VISIBLE:View.GONE);rows.setPadding(dp(4),0,dp(4),dp(4));
        rows.setTag(SettingsUi.TAG_SECTION_HEAD,head);
        head.setOnClickListener(v->{boolean o=rows.getVisibility()!=View.VISIBLE;rows.setVisibility(o?View.VISIBLE:View.GONE);chev.open=o;chev.invalidate();});
        card.addView(head);card.addView(rows);
        LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(-1,-2);cardParams.topMargin=dp(20);
        owner.addView(card,cardParams);
        return rows;
    }

    private Switch switchRow(LinearLayout owner,String label){
        LinearLayout r=new LinearLayout(ui);r.setOrientation(LinearLayout.HORIZONTAL);r.setGravity(Gravity.CENTER_VERTICAL);r.setMinimumHeight(dp(SettingsUi.rowMinHeight(ui)));r.setPadding(dp(10),dp(4),dp(6),dp(4));
        TextView t=text(label,(int)Theme.TYPE_BODY,ink());t.setLineSpacing(0,1.2f);t.setMaxLines(2);t.setPadding(0,0,dp(8),0);r.addView(t,new LinearLayout.LayoutParams(0,-2,1f));
        Switch sw=new Switch(ui);sw.setContentDescription(label);sw.setClickable(true);r.addView(sw,new LinearLayout.LayoutParams(-2,-2));
        owner.addView(r);return sw;
    }
    private TextView caption(LinearLayout owner,String s){
        TextView t=text(s,(int)Theme.TYPE_META,muted());t.setPadding(dp(8),dp(6),dp(8),dp(10));
        owner.addView(t);captions.add(t);return t;
    }

    /** Shows the destination theme: golden sun in dark mode, indigo moon in light mode. */
    private final class ThemeIcon extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        ThemeIcon(Context c){super(c);setFocusable(true);setClickable(true);setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Theme.rippleColor()),null,rounded(0xffffffff,24)));}
        protected void onDraw(Canvas c){super.onDraw(c);float x=getWidth()/2f,y=getHeight()/2f;
            // One neutral glyph: the action changes the theme, it is not a second status colour.
            paint.setColor(muted());paint.setStyle(Paint.Style.FILL);paint.setStrokeWidth(dp(2));paint.setStrokeCap(Paint.Cap.ROUND);
            if(Control.darkTheme()){
                c.drawCircle(x,y,dp(5),paint);
                for(int i=0;i<8;i++){double a=i*Math.PI/4;c.drawLine(x+(float)Math.cos(a)*dp(8),y+(float)Math.sin(a)*dp(8),x+(float)Math.cos(a)*dp(11),y+(float)Math.sin(a)*dp(11),paint);}
            }else{
                Path moon=new Path();moon.addCircle(x,y,dp(10),Path.Direction.CW);
                Path cut=new Path();cut.addCircle(x+dp(6),y-dp(4),dp(9),Path.Direction.CW);moon.op(cut,Path.Op.DIFFERENCE);c.drawPath(moon,paint);
            }
        }
    }
    /** A clean close affix: a small X drawn inside a 48dp hitbox. */
    private final class CloseIcon extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        CloseIcon(Context c){super(c);setContentDescription("Close PGRazor settings");setFocusable(true);setClickable(true);
            setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Theme.rippleColor()),null,rounded(0xffffffff,24)));}
        protected void onDraw(Canvas c){super.onDraw(c);float cx=getWidth()/2f,cy=getHeight()/2f,r=dp(8);paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeWidth(dp(2));paint.setColor(muted());c.drawLine(cx-r,cy-r,cx+r,cy+r,paint);c.drawLine(cx-r,cy+r,cx+r,cy-r,paint);}
    }

    /** A drawn back chevron inside a 48dp hitbox; shown only while a category page is open. */
    private final class BackIcon extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        BackIcon(Context c){super(c);setContentDescription("Back to all settings");setFocusable(true);setClickable(true);
            setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Theme.rippleColor()),null,rounded(0xffffffff,24)));}
        protected void onDraw(Canvas c){super.onDraw(c);float cx=getWidth()/2f,cy=getHeight()/2f,r=dp(7);paint.setStyle(Paint.Style.STROKE);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeWidth(dp(2));paint.setColor(accent());
            Path p=new Path();p.moveTo(cx+r/2,cy-r);p.lineTo(cx-r/2,cy);p.lineTo(cx+r/2,cy+r);c.drawPath(p,paint);}
    }

    /**
     * Adds a category: an icon tile row on the home screen and the page it opens. Content is built
     * directly into the returned page container.
     */
    private LinearLayout page(int icon,String label){
        final int index=pages.size();
        LinearLayout row=new LinearLayout(ui);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(72));
        row.setPadding(dp(14),dp(12),dp(10),dp(12));row.setClickable(true);row.setFocusable(true);
        row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(ui)));
        LinearLayout tile=new LinearLayout(ui);tile.setGravity(Gravity.CENTER);tile.setBackground(SettingsUi.rounded(ui,Theme.accentSoft(),10));
        MenuIcon glyph=new MenuIcon(ui,icon);glyph.accent=true;tile.addView(glyph,new LinearLayout.LayoutParams(dp(20),dp(20)));
        row.addView(tile,new LinearLayout.LayoutParams(dp(40),dp(40)));
        LinearLayout texts=new LinearLayout(ui);texts.setOrientation(LinearLayout.VERTICAL);texts.setPadding(dp(12),0,0,0);
        TextView name=text(label,(int)Theme.TYPE_BODY,ink());name.setTypeface(Theme.medium());name.setLineSpacing(0,1.2f);name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);texts.addView(name);
        TextView summary=text("",(int)Theme.TYPE_META,muted());summary.setLineSpacing(0,1.25f);summary.setMaxLines(2);summary.setEllipsize(android.text.TextUtils.TruncateAt.END);texts.addView(summary);
        row.addView(texts,new LinearLayout.LayoutParams(0,-2,1f));
        SettingsUi.Chevron chevron=new SettingsUi.Chevron(ui);row.addView(chevron,new LinearLayout.LayoutParams(dp(24),dp(24)));
        LinearLayout.LayoutParams rowParams=new LinearLayout.LayoutParams(-1,-2);(homeTarget==null?home:homeTarget).addView(row,rowParams);
        row.setOnClickListener(v->open(index));
        LinearLayout content=new LinearLayout(ui);content.setOrientation(LinearLayout.VERTICAL);content.setVisibility(View.GONE);content.setPadding(0,0,0,dp(24));body.addView(content);
        pages.add(content);pageTitles.add(label);homeRows.add(row);homeNames.add(name);homeIcons.add(glyph);pageSummaries.add(summary);
        captions.add(summary);
        return content;
    }
    /** Puts the "NEW" chip on each new row, the collapsible card holding it and its home category. */
    private void markNew(){
        for(int i=0;i<pages.size();i++)if(markNew(pages.get(i)))addOrb(homeNames.get(i));
    }
    private boolean markNew(View view){
        if(view==quickMenuList)return false; // Reordering shortcuts is separate from the features they open.
        if(view instanceof ViewGroup){
            boolean any=false;ViewGroup g=(ViewGroup)view;
            for(int i=0;i<g.getChildCount();i++)any|=markNew(g.getChildAt(i));
            Object head=view.getTag(SettingsUi.TAG_SECTION_HEAD);
            if(any&&head instanceof ViewGroup){ViewGroup h=(ViewGroup)head;for(int i=0;i<h.getChildCount();i++)if(h.getChildAt(i) instanceof TextView){addOrb((TextView)h.getChildAt(i));break;}}
            return any;
        }
        if(!(view instanceof TextView)||view instanceof EditText||view instanceof Switch||captions.contains(view))return false;
        if(!NewFeatures.matches(((TextView)view).getText()))return false;
        addOrb((TextView)view);return true;
    }
    private void addOrb(TextView t){
        if(t instanceof SettingsUi.RowButton){((SettingsUi.RowButton)t).markNew();return;}
        if(!NewFeatures.marked(t.getText()))t.setText(NewFeatures.withChip(t.getText()));
    }
    /** Shown at the top of a page while some of its groups are hidden because the game has not reported support. */
    private void unavailableNote(LinearLayout owner,boolean needsBall){
        TextView note=caption(owner,"Some settings here are not available yet.");
        (needsBall?ballNotes:summaryNotes).add(note);
    }
    /** Shows the home screen (index -1) or one category page, keeping the home scroll position for the way back. */
    private void open(int index){
        hideKeyboard();
        if(current<0&&index>=0)homeScroll=bodyScroll.getScrollY();
        clearQuery();
        current=index;refreshHome();
        refreshDiscord();
        if (modulePanel != null && current == modulesPage) modulePanel.enter();
        results.setVisibility(View.GONE);
        home.setVisibility(index<0?View.VISIBLE:View.GONE);
        for(int i=0;i<pages.size();i++)pages.get(i).setVisibility(i==index?View.VISIBLE:View.GONE);
        searchBar.setVisibility(index<0?View.VISIBLE:View.GONE);
        set(title,index<0?EncounterCounter.title():pageTitles.get(index));
        backIcon.setVisibility(index<0?View.GONE:View.VISIBLE);
        // The theme toggle and version make room for the longer page titles; theme is also under Display & Performance.
        themeIcon.setVisibility(index<0?View.VISIBLE:View.GONE);versionLabel.setVisibility(index<0&&!shortWindow?View.VISIBLE:View.GONE);
        final int y=index<0?homeScroll:0;bodyScroll.post(()->bodyScroll.scrollTo(0,y));
    }

    SettingsPanel(Activity activity, Host host) {
        this.activity = activity; this.host = host;
        scalePercent = Control.settingsScalePercent();
        ui = Theme.settingsContext(activity);
        android.content.res.Configuration config=activity.getResources().getConfiguration();
        // Short windows (a phone in landscape) keep only the controls that navigate; version and
        // the community footer move out of the way so the scrolling body keeps a usable viewport.
        shortWindow=config.screenHeightDp>0&&config.screenHeightDp<480;
        int gutter=dp(SettingsUi.gutter(ui));
        panel = new LinearLayout(ui); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(gutter, dp(8), gutter, dp(12));
        panel.setBackgroundColor(Theme.bg());
        content = new LinearLayout(ui); content.setOrientation(LinearLayout.VERTICAL);
        panel.addView(content,new LinearLayout.LayoutParams(-1,-1));
        // Full-screen settings header: back (on a category page), title, theme and close controls.
        LinearLayout header = new LinearLayout(ui); header.setOrientation(LinearLayout.HORIZONTAL); header.setGravity(Gravity.CENTER_VERTICAL); header.setMinimumHeight(dp(56));
        backIcon = new BackIcon(ui); backIcon.setVisibility(View.GONE); header.addView(backIcon, new LinearLayout.LayoutParams(dp(48), dp(48)));
        backIcon.setOnClickListener(v -> open(-1));
        // Title and version stack so the title keeps its width on small phones.
        LinearLayout titles = new LinearLayout(ui); titles.setOrientation(LinearLayout.VERTICAL); titles.setGravity(Gravity.CENTER_VERTICAL);
        title = text("PGRazor", (int)Theme.TYPE_TITLE, ink()); title.setTypeface(Theme.medium()); title.setPadding(dp(4), 0, 0, 0);
        title.setMaxLines(2); title.setEllipsize(android.text.TextUtils.TruncateAt.END); title.setGravity(Gravity.CENTER_VERTICAL);
        titles.addView(title, new LinearLayout.LayoutParams(-1, -2));
        versionLabel = text(BuildVersion.NAME, (int)Theme.TYPE_MICRO, Theme.faint());
        versionLabel.setTypeface(Theme.mono());
        versionLabel.setSingleLine(true); versionLabel.setGravity(Gravity.CENTER_VERTICAL);
        versionLabel.setPadding(dp(4), dp(1), dp(6), 0);
        versionLabel.setContentDescription("PGRazor version " + BuildVersion.NAME);
        captions.add(versionLabel);
        titles.addView(versionLabel, new LinearLayout.LayoutParams(-2, -2));
        if(shortWindow)versionLabel.setVisibility(View.GONE);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        themeIcon = new ThemeIcon(ui); header.addView(themeIcon,new LinearLayout.LayoutParams(dp(48),dp(48)));
        themeIcon.setOnClickListener(v -> {Control.setDarkTheme(!Control.darkTheme());host.applyTheme();});
        closeIcon = new CloseIcon(ui); header.addView(closeIcon, new LinearLayout.LayoutParams(dp(48), dp(48)));
        content.addView(header);

        // Search sits at the top of Settings, above the scrolling body, so it is always one tap away.
        searchBar = new LinearLayout(ui); searchBar.setOrientation(LinearLayout.HORIZONTAL); searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackground(SettingsUi.fieldBackground(ui)); searchBar.setMinimumHeight(dp(48)); searchBar.setPadding(dp(12),0,dp(2),0);
        SettingsUi.SearchGlyph glass = new SettingsUi.SearchGlyph(ui);
        LinearLayout.LayoutParams glassParams=new LinearLayout.LayoutParams(dp(18),dp(18));glassParams.rightMargin=dp(10);searchBar.addView(glass,glassParams);
        searchField = new EditText(ui);
        searchField.setTag(SettingsUi.TAG_PLAIN_FIELD,Boolean.TRUE);
        searchField.setBackground(null);
        searchField.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.TYPE_BODY); searchField.setTextColor(ink()); searchField.setHintTextColor(Theme.faint());
        searchField.setIncludeFontPadding(false); searchField.setGravity(Gravity.CENTER_VERTICAL);
        searchField.setHint("Search settings"); searchField.setSingleLine(true); searchField.setPadding(0,dp(8),0,dp(8)); searchField.setMinHeight(dp(48));
        searchField.setInputType(InputType.TYPE_CLASS_TEXT);
        searchField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchField.setContentDescription("Search settings by name, description or category");
        searchBar.addView(searchField,new LinearLayout.LayoutParams(0,-2,1f));
        clearSearch = new SettingsUi.ClearGlyph(ui); clearSearch.setVisibility(View.GONE);
        searchBar.addView(clearSearch,new LinearLayout.LayoutParams(dp(48),dp(48)));
        clearSearch.setOnClickListener(v -> searchField.setText(""));
        searchField.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(android.text.Editable s){if(!suppressSearch)applySearch(s.toString());}
        });
        LinearLayout.LayoutParams searchParams=new LinearLayout.LayoutParams(-1,-2);searchParams.bottomMargin=dp(12);content.addView(searchBar,searchParams);

        body = new LinearLayout(ui); body.setOrientation(LinearLayout.VERTICAL);
        bodyScroll = new ScrollView(ui); bodyScroll.setFillViewport(false); bodyScroll.setVerticalScrollBarEnabled(false);
        bodyScroll.addView(body, new ScrollView.LayoutParams(-1,-2));
        content.addView(bodyScroll, new LinearLayout.LayoutParams(-1,0,1));

        if (!shortWindow) {
            LinearLayout footer = new LinearLayout(ui);
            footer.setGravity(Gravity.CENTER);
            discord = footerLink(footer, "Sign in with Discord", () -> {
                // Leave progress or a retry message visible when the browser returns.
                open(accountsPage);
                if (!SniperAccess.signedIn(activity)) SniperAccess.signIn(activity);
            });
            discordInvite = footerLink(footer, "Join Discord", this::joinDiscord);
            discordInvite.setContentDescription("Join the PGRazor Discord community");
            content.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        }

        // Home screen: the live telemetry card, then grouped category cards.
        home = new LinearLayout(ui); home.setOrientation(LinearLayout.VERTICAL); body.addView(home);
        buildUpdateRow();
        buildTelemetryCard();
        homeTarget=homeGroup("Play");
        buildLocationPage();
        buildCatchingPage();
        buildPokemonPage();
        buildGoPlusPage();
        buildBattlesPage();
        buildSocialPage();
        homeTarget=homeGroup("Automation");
        buildAutomationPage();
        buildEventsPage();
        homeTarget=homeGroup("App");
        buildDisplayPage();
        buildAccountsPage();
        if (Modules.available()) buildModulesPage();
        homeTarget=null;
        markNew();
        results = new LinearLayout(ui); results.setOrientation(LinearLayout.VERTICAL); results.setVisibility(View.GONE); body.addView(results);

        // Closing the full-screen settings panel simply returns to the game (or the quick menu on the next tap).
        closeIcon.setOnClickListener(v -> { hideKeyboard(); hide(); });
        // The settings panel is a full-screen modal now; it consumes taps so the game behind it stays inert.
        panel.setClickable(true);
        // The column stops growing on tablets and stays centred instead of stretching rows across the screen.
        panel.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,orr,ob)->updateContentWidth());
        updateContentWidth();
    }

    private void updateContentWidth(){
        int width=panel.getWidth()-panel.getPaddingLeft()-panel.getPaddingRight();
        if(width<=0)return;
        int extra=Math.max(0,(width-SettingsUi.dp(activity,SettingsUi.contentMaxDp(activity)))/2);
        if(extra==lastContentWidth)return;
        lastContentWidth=extra;content.setPadding(extra,0,extra,0);
    }

    private void hideKeyboard(){
        try{
            android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if(keyboard!=null&&searchField!=null)keyboard.hideSoftInputFromWindow(searchField.getWindowToken(),0);
            if(searchField!=null)searchField.clearFocus();
        }catch(RuntimeException ignored){}
    }

    private HomeList homeGroup(String label){
        TextView head=text(label,(int)Theme.TYPE_MICRO,Theme.faint());head.setTypeface(Theme.medium());
        LinearLayout.LayoutParams headParams=new LinearLayout.LayoutParams(-1,-2);headParams.topMargin=dp(22);headParams.bottomMargin=dp(8);headParams.leftMargin=dp(2);
        home.addView(head,headParams);
        HomeList list=new HomeList();home.addView(list);
        return list;
    }

    private SessionStatsCard statsCard;
    private void buildTelemetryCard(){
        LinearLayout card=new LinearLayout(ui);card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(SettingsUi.cardBackground(ui));card.setTag(SettingsUi.TAG_CARD,Boolean.TRUE);card.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout top=new LinearLayout(ui);top.setOrientation(LinearLayout.HORIZONTAL);top.setGravity(Gravity.CENTER_VERTICAL);
        homeDot=new SettingsUi.Dot(ui,Theme.success());top.addView(homeDot,new LinearLayout.LayoutParams(dp(8),dp(8)));
        homeStatus=text("Starting",(int)Theme.TYPE_META,muted());homeStatus.setSingleLine(true);homeStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams statusParams=new LinearLayout.LayoutParams(0,-2,1f);statusParams.leftMargin=dp(8);top.addView(homeStatus,statusParams);
        speedReadout=text("0.0 km/h",(int)Theme.TYPE_META,accent());speedReadout.setTypeface(Theme.mono());top.addView(speedReadout);
        card.addView(top);
        coords=text(String.format(Locale.US,"%.6f, %.6f",Control.engine.latitude,Control.engine.longitude),(int)Theme.TYPE_META,ink());coords.setTypeface(Theme.mono());coords.setLineSpacing(0,1.15f);coords.setMaxLines(2);coords.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams coordsParams=new LinearLayout.LayoutParams(-1,-2);coordsParams.topMargin=dp(8);card.addView(coords,coordsParams);
        activeTasks=text("",13,accent());activeTasks.setTypeface(Theme.medium());
        activeTasks.setVisibility(View.GONE);activeTasks.setMinHeight(dp(48));
        activeTasks.setPadding(dp(12),dp(6),dp(12),dp(6));activeTasks.setGravity(Gravity.CENTER_VERTICAL);
        activeTasks.setBackground(SettingsUi.ripple(SettingsUi.accentPill(activity)));
        activeTasks.setFocusable(true);activeTasks.setOnClickListener(v->AutomationPanel.showActive(activity));
        LinearLayout.LayoutParams taskParams=new LinearLayout.LayoutParams(-1,-2);taskParams.topMargin=dp(10);
        card.addView(activeTasks,taskParams);
        home.addView(card);
        statsCard=new SessionStatsCard(activity, ui);
        LinearLayout.LayoutParams statsParams=new LinearLayout.LayoutParams(-1,-2);statsParams.topMargin=dp(10);
        home.addView(statsCard.view(),statsParams);
    }

    private void buildLocationPage() {
        LinearLayout loc = page(MenuIcon.TELEPORT, "Location & Map");
        LinearLayout core = group(loc, "Location & movement");
        locationSwitch=switchRow(core,"Location spoofing");locationSwitch.setChecked(Control.desiredEnabled());
        locationSwitch.setOnCheckedChangeListener((v,checked)->{if(checked==Control.desiredEnabled())return;host.releaseJoystick(true);if(!checked)stopTravelAutomation();Control.setLocationSpoofing(checked);host.refresh();});
        steeringStatus = caption(core, "Joystick follows the camera");
        travel(core, "Walking speed", () -> WalkingSpeedDialog.show(activity, host::refresh));
        launch(core, "World map", host::openMap);
        joystickSwitch = switchRow(core, "Show joystick"); joystickSwitch.setChecked(Control.joystickVisible());
        joystickSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.joystickVisible())return; host.setJoystickVisible(checked); });
        LinearLayout radiusRow=new LinearLayout(ui);radiusRow.setOrientation(LinearLayout.VERTICAL);radiusRow.setPadding(dp(10),dp(6),dp(6),dp(4));
        radiusRow.setTag(SettingsUi.TAG_SEARCH_ROW,"Joystick radius");
        LinearLayout radiusLine=new LinearLayout(ui);radiusLine.setOrientation(LinearLayout.HORIZONTAL);radiusLine.setGravity(Gravity.CENTER_VERTICAL);
        radiusLine.addView(text("Joystick radius",14,ink()),new LinearLayout.LayoutParams(0,-2,1f));
        joystickRadiusValue=text(joystickRadiusLabel(),13,muted());joystickRadiusValue.setTypeface(Theme.mono());
        radiusLine.addView(joystickRadiusValue,new LinearLayout.LayoutParams(-2,-2));
        radiusRow.addView(radiusLine);
        joystickRadiusSlider=new SeekBar(ui);joystickRadiusSlider.setMax(Control.JOYSTICK_RADIUS_MAX-Control.JOYSTICK_RADIUS_MIN);
        joystickRadiusSlider.setContentDescription("Joystick radius");
        joystickRadiusSlider.setProgress(displayedJoystickRadius()-Control.JOYSTICK_RADIUS_MIN);
        LinearLayout.LayoutParams radiusBarParams=new LinearLayout.LayoutParams(-1,dp(40));radiusBarParams.topMargin=dp(2);
        radiusRow.addView(joystickRadiusSlider,radiusBarParams);
        CheckBox scaleCheck=new CheckBox(ui);scaleCheck.setText("Scale with UI");scaleCheck.setChecked(Control.joystickScalesWithUi());
        joystickScaleCheck=scaleCheck;radiusRow.addView(scaleCheck);
        joystickRadiusSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){
                if(!fromUser)return;
                int value=Control.JOYSTICK_RADIUS_MIN+progress;
                if(joystickRadiusValue!=null)set(joystickRadiusValue,value+" dp");
                if(joystickScaleCheck!=null&&joystickScaleCheck.isChecked())joystickScaleCheck.setChecked(false);
                if(!joystickRadiusDragging){host.releaseJoystick(true);Control.setJoystickRadius(value);host.refresh();}
            }
            public void onStartTrackingTouch(SeekBar bar){joystickRadiusDragging=true;}
            public void onStopTrackingTouch(SeekBar bar){joystickRadiusDragging=false;host.releaseJoystick(true);Control.setJoystickRadius(Control.JOYSTICK_RADIUS_MIN+bar.getProgress());host.refresh();}
        });
        scaleCheck.setOnClickListener(v->{
            host.releaseJoystick(true);
            Control.setJoystickRadius(scaleCheck.isChecked()?Control.JOYSTICK_RADIUS_AUTO:(Control.JOYSTICK_RADIUS_MIN+joystickRadiusSlider.getProgress()));
            host.refresh();
        });
        joystickRadiusRow=radiusRow;core.addView(radiusRow);
        idleWalkSwitch = switchRow(core, "Idle walking");idleWalkSwitch.setChecked(Control.idleWalking());
        idleWalkSwitch.setOnCheckedChangeListener((v,checked)->{if(checked!=Control.idleWalking())Control.setIdleWalking(checked);});
        caption(core, "When idle, start walking in a circle. Speed 0 pauses it.");
        spoofGated.add(joystickSwitch); spoofGated.add(idleWalkSwitch);
        caption(core, "With Location spoofing off the game uses your real position: walking, teleporting, Routes and the travelling automations are switched off. Autopilot, catching, battle and gift features keep working.");

        LinearLayout map = group(loc, "Game map");
        mapTap = button("Game map tap: Do nothing"); map.addView(mapTap);
        mapTap.setOnClickListener(v -> { Control.setMapTapMode((Control.mapTapMode()+1)%4); host.refresh(); });
        spawnSwitch = switchRow(map, "Spawn booster (80 m)"); spawnSwitch.setChecked(Control.spawnBooster());
        spawnSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.spawnBooster())return; Control.setSpawnBooster(spawnSwitch.isChecked()); });
        spawnStatus = caption(map, "");
        caption(map, "Can cause lag in busy areas with many nearby Pokémon. Turn it off if the game stutters.");

        LinearLayout overlays = group(loc, "Cooldown & time");
        cooldownSwitch = switchRow(overlays, "Cooldown overlay"); cooldownSwitch.setChecked(Control.cooldownOverlay());
        cooldownSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.cooldownOverlay())return; Control.setCooldownOverlay(cooldownSwitch.isChecked()); host.refresh(); });
        launch(overlays, "Cooldown history", () -> Cooldown.show(activity));
        skipTeleportSwitch = switchRow(overlays, "Skip teleport confirmation"); skipTeleportSwitch.setChecked(Control.skipTeleportConfirm());
        skipTeleportSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.skipTeleportConfirm())return; Control.setSkipTeleportConfirm(checked); });
        localTimeSwitch = switchRow(overlays, "Show local time"); localTimeSwitch.setChecked(Control.localTimeOverlay());
        localTimeSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.localTimeOverlay())return; Control.setLocalTimeOverlay(localTimeSwitch.isChecked()); host.refresh(); });
        caption(overlays, "Time at your spoofed location.");
        LinearLayout encounters = group(loc, "Encounter counter");
        encounterCounterSwitch = switchRow(encounters, "Count encounters"); encounterCounterSwitch.setChecked(Control.encounterCounter());
        encounterCounterSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.encounterCounter())return; Control.setEncounterCounter(encounterCounterSwitch.isChecked()); host.refresh(); });
        encounterOverlaySwitch = switchRow(encounters, "Show the count on the map"); encounterOverlaySwitch.setChecked(Control.encounterOverlay());
        encounterOverlaySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.encounterOverlay())return; Control.setEncounterOverlay(encounterOverlaySwitch.isChecked()); host.refresh(); });
        caption(encounters, "Pokémon this account has encountered in the last 24 hours, shown next to the PGRazor title: the game's own count, the same as Seen in Session stats. Every encounter counts, including raids, research, lures, Rocket battles and play on other devices. Until PGRazor has run for 24 hours it counts from when it started.");
    }

    private void buildCatchingPage() {
        LinearLayout page = page(MenuIcon.CATCH, "Catch & Collect");
        unavailableNote(page, true);

        // ----- Quick catch (gated by catch-summary support) -----
        LinearLayout quick = group(page, "Quick catch"); summaryGated.add((View)quick.getParent());
        LinearLayout sumRow = new LinearLayout(ui); sumRow.setOrientation(LinearLayout.HORIZONTAL); sumRow.setGravity(Gravity.CENTER_VERTICAL); sumRow.setMinimumHeight(dp(SettingsUi.rowMinHeight(ui)));
        quickSummaryLabel = text("",(int)Theme.TYPE_BODY,ink()); sumRow.addView(quickSummaryLabel, new LinearLayout.LayoutParams(0,-2,1f));
        quickSummarySwitch = new Switch(ui); quickSummarySwitch.setContentDescription("Quick catch"); sumRow.addView(quickSummarySwitch, new LinearLayout.LayoutParams(-2,-2)); quick.addView(sumRow);
        quickSummarySwitch.setChecked(Control.quickSummaryEnabled());
        quickSummarySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.quickSummaryEnabled())return; Control.setQuickSummaryEnabled(quickSummarySwitch.isChecked()); host.refresh(); });
        quickSummaryStatus = caption(quick, "");
        // Same row layout as Quick catch: a sibling setting, not a child of it.
        LinearLayout previewRow = new LinearLayout(ui); previewRow.setOrientation(LinearLayout.HORIZONTAL); previewRow.setGravity(Gravity.CENTER_VERTICAL); previewRow.setMinimumHeight(dp(SettingsUi.rowMinHeight(ui)));
        TextView previewLabel = text("Catch preview",(int)Theme.TYPE_BODY,ink()); previewRow.addView(previewLabel, new LinearLayout.LayoutParams(0,-2,1f));
        catchPreviewSwitch = new Switch(ui); catchPreviewSwitch.setContentDescription("Catch preview"); previewRow.addView(catchPreviewSwitch, new LinearLayout.LayoutParams(-2,-2)); quick.addView(previewRow);
        catchPreviewSwitch.setChecked(Control.catchPreview());
        catchPreviewSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.catchPreview())return; Control.setCatchPreview(checked); host.refresh(); });

        // ----- Throws, ball choice and auto throw (gated by ball-animation support) -----
        LinearLayout throwC = group(page, "Throws"); ballGated.add((View)throwC.getParent());
        throwGrade = button("Throw rating: OFF"); throwC.addView(throwGrade);
        throwGrade.setOnClickListener(v -> { Control.setThrowGrade((Control.throwRating()+1)%4); host.refresh(); });
        throwVariety = button("Throw variety: Off"); throwC.addView(throwVariety);
        throwVariety.setOnClickListener(v -> { Control.setThrowVariety((Control.throwVariety()+1)%4); host.refresh(); });
        caption(throwC, "Throw variety picks a rating at random for each throw, with even odds. All includes a plain throw. It replaces the throw rating while on.");
        curveSwitch = switchRow(throwC, "Always curveball"); curveSwitch.setChecked(Control.throwCurve());
        curveSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.throwCurve())return; Control.setThrowCurve(curveSwitch.isChecked()); host.refresh(); });
        alwaysHitSwitch = switchRow(throwC, "Always hit"); alwaysHitSwitch.setChecked(Control.throwAlwaysHit());
        alwaysHitSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.throwAlwaysHit())return; Control.setThrowAlwaysHit(alwaysHitSwitch.isChecked()); host.refresh(); });
        arSwitch = switchRow(throwC, "AR+ throw bonus"); arSwitch.setChecked(Control.throwAr());
        arSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.throwAr())return; Control.setThrowAr(arSwitch.isChecked()); host.refresh(); });
        blockNonShinySwitch = switchRow(throwC, "Block non-shiny"); blockNonShinySwitch.setChecked(Control.blockNonShiny());
        blockNonShinySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.blockNonShiny())return; Control.setBlockNonShiny(checked); host.refresh(); });

        LinearLayout ballC = group(page, "Catch chance & ball choice"); ballGated.add((View)ballC.getParent());
        catchChanceSwitch = switchRow(ballC, "Show catch chance"); catchChanceSwitch.setChecked(Control.catchChanceShown());
        catchChanceSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.catchChanceShown())return; Control.setCatchChanceShown(checked); host.refresh(); });
        autoBallSwitch = switchRow(ballC, "Autoball"); autoBallSwitch.setChecked(Control.autoBall());
        autoBallSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoBall())return; Control.setAutoBall(checked); host.refresh(); });
        autoBallTarget = button("Autoball threshold: "+Control.autoBallTarget()+"%"); ballC.addView(autoBallTarget);
        autoBallTarget.setOnClickListener(v -> {
            int[] targets=Control.AUTO_BALL_TARGETS;int next=targets[0];
            for(int i=0;i<targets.length;i++)if(targets[i]==Control.autoBallTarget()){next=targets[(i+1)%targets.length];break;}
            Control.setAutoBallTarget(next); host.refresh(); });
        caption(ballC, "For manual encounters, Autoball picks the cheapest ball that meets your catch chance threshold. It never uses a Master Ball.");

        LinearLayout autoC = group(page, "Auto throw"); ballGated.add((View)autoC.getParent());
        autoThrowSwitch = switchRow(autoC, "Auto throw"); autoThrowSwitch.setChecked(Control.autoThrow());
        autoThrowSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoThrow())return; Control.setAutoThrow(autoThrowSwitch.isChecked()); host.refresh(); });
        autoThrowMapSwitch = switchRow(autoC, "Catch on map (tap Pokémon)");
        autoThrowMapSwitch.setChecked(Control.autoThrowOnMap());
        autoThrowMapSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoThrowOnMap())return; Control.setAutoThrowOnMap(checked); host.refresh(); });
        areaCatch = button(areaCatchLabel()); autoC.addView(areaCatch);
        areaCatch.setOnClickListener(v -> {
            int[] radii=Control.AREA_CATCH_RADII;int next=radii[0];
            for(int i=0;i<radii.length;i++)if(radii[i]==Control.areaCatch()){next=radii[(i+1)%radii.length];break;}
            Control.setAreaCatch(next); host.refresh(); });
        quickBallStatus = caption(autoC, "");

        LinearLayout berryC = group(page, "Berries"); summaryGated.add((View)berryC.getParent());
        berrySwitch = switchRow(berryC, "Catch berries & overlay"); berrySwitch.setChecked(Control.encounterBerryEnabled());
        berrySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.encounterBerryEnabled())return; Control.setEncounterBerryEnabled(berrySwitch.isChecked()); host.refresh(); });
        pinapSwitch = switchRow(berryC, "Pinap feeding for guaranteed catches"); pinapSwitch.setChecked(Control.pinapGuaranteedCatches());
        pinapSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.pinapGuaranteedCatches())return; Control.setPinapGuaranteedCatches(checked); host.refresh(); });
        caption(berryC, "Silver Pinap, then Pinap, for Legendary/Mythical/UB research rewards and shiny Legendary/Mythical/UB raid bosses.");
        scatterbugSwitch = switchRow(berryC, "Scatterbug Pinap feeding"); scatterbugSwitch.setChecked(Control.scatterbugPinap());
        scatterbugSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.scatterbugPinap())return; Control.setScatterbugPinap(checked); host.refresh(); });
        caption(berryC, "Silver Pinap, then Pinap, for every Scatterbug.");
        berryPicker = new BerryPriorityPicker(activity, host::refresh);
        berryPriority = button("Berry priority: "+BerryPriorityPicker.summary()); berryC.addView(berryPriority);
        berryPriority.setOnClickListener(v -> berryPicker.show());
        buildStopsAndItems(page);
    }

    private static String areaCatchLabel(){int m=Control.areaCatch();return "Area catch: "+(m==0?"Off":m+" m");}

    /** Commit on Done or blur so a half-typed value never affects a transfer. */
    private EditText transferNumber(String description, int digits, Runnable commit) {
        EditText field = new EditText(ui);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setSingleLine(true);
        field.setGravity(Gravity.CENTER);
        field.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.TYPE_BODY);
        field.setIncludeFontPadding(false);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(digits)});
        field.setContentDescription(description);
        field.setSelectAllOnFocus(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setOnFocusChangeListener((v, focused) -> { if (!focused) commit.run(); });
        field.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_DONE) return false;
            field.clearFocus();
            android.view.inputmethod.InputMethodManager ime = (android.view.inputmethod.InputMethodManager)
                activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (ime != null) ime.hideSoftInputFromWindow(field.getWindowToken(), 0);
            return true;
        });
        return field;
    }

    private TextView percentUnit() {
        TextView unit = text("%", (int) Theme.TYPE_BODY, muted());
        unit.setPadding(dp(6), 0, dp(4), 0);
        return unit;
    }

    /** Both cutoffs support typing and dragging. Only the level cutoff is disabled at zero. */
    private final class KeepCutoff extends LinearLayout implements SeekBar.OnSeekBarChangeListener {
        private final boolean level;
        private final String title;
        private final TextView label;
        private final EditText field;
        private final SeekBar slider;
        private boolean dragging;

        KeepCutoff(boolean level) {
            super(ui);
            this.level = level;
            title = level ? "Keep level at or above" : "Keep IV at or above";
            setTag(SettingsUi.TAG_SEARCH_ROW, title);
            setOrientation(VERTICAL);
            setPadding(dp(10), dp(6), dp(6), dp(4));

            LinearLayout line = new LinearLayout(ui);
            line.setGravity(Gravity.CENTER_VERTICAL);
            label = text(title, (int) Theme.TYPE_BODY, ink());
            line.addView(label, new LayoutParams(0, -2, 1f));
            String description = title + (level ? ", 0 is off" : ", percent");
            field = transferNumber(description, level ? 2 : 3, this::commit);
            line.addView(field, new LayoutParams(dp(80), dp(44)));
            TextView unit = percentUnit();
            if (level) unit.setVisibility(INVISIBLE);
            line.addView(unit, new LayoutParams(-2, -2));
            addView(line);

            slider = new SeekBar(ui);
            slider.setMax(level ? 50 : 100);
            slider.setContentDescription(description);
            slider.setOnSeekBarChangeListener(this);
            addView(slider, new LayoutParams(-1, dp(42)));
            refreshValue();
        }

        private void save(int value) {
            if (level) Control.setTransferKeepLevel(value);
            else Control.setTransferKeepIv(value);
            host.refresh();
        }

        private void commit() {
            if (dragging) return;
            try {
                int value = Integer.parseInt(field.getText().toString().trim());
                if (value >= 0 && value <= slider.getMax()) save(value);
            } catch (NumberFormatException ignored) {}
            refreshValue();
        }

        private void display(int value) {
            set(field, String.valueOf(value));
            if (level) set(label, value == 0 ? "Keep level at or above (off)" : title);
        }

        void refreshValue() {
            if (dragging) return;
            int value = level ? Control.transferKeepLevel() : Control.transferKeepIv();
            if (slider.getProgress() != value) slider.setProgress(value);
            if (!field.hasFocus()) display(value);
        }

        @Override public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
        @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
            if (!fromUser) return;
            display(value);
            if (!dragging) save(value); // Keyboard or accessibility change.
        }
        @Override public void onStopTrackingTouch(SeekBar bar) {
            dragging = false;
            save(bar.getProgress());
        }
    }

    private void shinyRow(LinearLayout owner, CheckBox box) {
        LinearLayout line = new LinearLayout(ui);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(SettingsUi.rowMinHeight(ui)));
        line.addView(box, new LinearLayout.LayoutParams(0, -2, 1f));

        // Only the minimum depends on the checkbox. Keep both search targets in this row.
        transferShinyMinIvRow = new LinearLayout(ui);
        transferShinyMinIvRow.setGravity(Gravity.CENTER_VERTICAL);
        transferShinyMinIvRow.setTag(SettingsUi.TAG_SEARCH_ROW, "Shiny minimum IV");
        transferShinyMinIvRow.setPadding(dp(4), dp(4), dp(6), dp(4));
        TextView label = text("Minimum IV", (int) Theme.TYPE_META, muted());
        label.setMaxWidth(dp(92));
        label.setPadding(0, 0, dp(8), 0);
        transferShinyMinIvRow.addView(label, new LinearLayout.LayoutParams(-2, -2));
        transferShinyMinIvField = transferNumber("Shiny minimum IV, percent, 0 keeps every shiny", 3, this::commitShinyMinIvField);
        transferShinyMinIvRow.addView(transferShinyMinIvField, new LinearLayout.LayoutParams(dp(72), dp(44)));
        transferShinyMinIvRow.addView(percentUnit(), new LinearLayout.LayoutParams(-2, -2));
        line.addView(transferShinyMinIvRow, new LinearLayout.LayoutParams(-2, -2));
        owner.addView(line);
        showShinyMinIv(true);
    }

    /** Saves a typed shiny minimum; an empty or out-of-range entry snaps back to the saved value. */
    private void commitShinyMinIvField(){
        if(transferShinyMinIvField==null)return;
        int value=-1;try{value=Integer.parseInt(transferShinyMinIvField.getText().toString().trim());}catch(NumberFormatException ignored){}
        if(Control.validTransferShinyMinIv(value))Control.setTransferShinyMinIv(value);
        showShinyMinIv(true);host.refresh();
    }
    private void showShinyMinIv(boolean force){
        if(transferShinyMinIvField==null)return;
        if(force||!transferShinyMinIvField.hasFocus())set(transferShinyMinIvField,String.valueOf(Control.transferShinyMinIv()));
    }
    private LinearLayout transferRules;
    private AlertDialog sniperChild;
    private ModulePanel childModules;

    enum SniperPage { TRANSFER, MODULES }

    /** Show the same rules editor or a live module list without changing the Settings back stack. */
    AlertDialog showSniperChild(SniperPage page, Runnable onReturn) {
        if (sniperChild != null) return sniperChild;
        boolean modules = page == SniperPage.MODULES;
        ScrollView scroll = new ScrollView(ui);
        scroll.setPadding(dp(12), 0, dp(12), dp(8));
        scroll.setFocusableInTouchMode(true);
        scroll.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        AlertDialog child = Theme.builder(ui).setTitle(modules ? "Manage modules" : "Transfer rules")
            .setView(scroll).setPositiveButton("Done", null).create();
        // Transfer callbacks, numeric edits and the species picker stay bound to the original controls.
        ViewGroup owner = (ViewGroup) transferRules.getParent();
        int index = owner.indexOfChild(transferRules);
        ViewGroup.LayoutParams params = transferRules.getLayoutParams();
        sniperChild = child;
        if (modules) {
            childModules = Modules.panel(activity, ui);
            scroll.addView(childModules);
            childModules.enter();
        } else {
            owner.removeView(transferRules);
            scroll.addView(transferRules);
        }
        DialogLifecycle.bind(activity, child, () -> {
            if (!modules) {
                transferRules.clearFocus();
                scroll.removeView(transferRules);
                owner.addView(transferRules, index, params);
            }
            childModules = null;
            sniperChild = null;
            onReturn.run();
        });
        child.setOnShowListener(d -> Theme.chrome(child));
        refreshSniperChild();
        child.show();
        return child;
    }

    void refreshSniperChild() {
        if (sniperChild == null) return;
        if (childModules != null) childModules.refresh();
        else if (!isVisible()) {
            refreshSummaryVisibility();
            refreshTransfer();
            refreshTransferDependencies();
        }
    }

    private void buildPokemonPage() {
        LinearLayout page = page(MenuIcon.BOX, "Pokémon & Transfer");
        transferRules = plain(page);
        unavailableNote(transferRules, false);

        // ----- Transfer on catch (gated by catch-summary support) -----
        LinearLayout transfer = plain(transferRules); summaryGated.add(transfer);
        LinearLayout txC = group(transfer, "Transfer on catch");
        autoTransferSwitch = switchRow(txC, "Transfer new catches"); autoTransferSwitch.setChecked(Control.autoTransferEnabled());
        autoTransferSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoTransferEnabled())return; Control.setAutoTransferEnabled(autoTransferSwitch.isChecked()); host.refresh(); });
        keepIv = new KeepCutoff(false);
        keepLevel = new KeepCutoff(true);
        txC.addView(keepIv);
        txC.addView(keepLevel);
        caption(txC, "Keep catches that meet either cutoff. Favorites and Pokémon with unknown data are always kept. Transfers are permanent.");
        transferStatus = caption(txC, "");

        LinearLayout keepC = group(transfer, "Always keep");
        // Indexed by protection bit; costume (7), shadow (8), Dynamax (9), Gigantamax (10), raid (11), research (12), Max Battle (13), hatch (14) and GBL rewards (15) are listed next to event.
        String[] protections={"Keep legendary / mythical / Ultra Beasts (except Meltan)","Keep shiny Pokémon","Keep event Pokemon","Keep background Pokemon","Keep XXS","Keep XXL","Keep 0% IV (0/0/0)","Keep costume Pokemon","Keep shadow Pokemon","Keep Dynamax Pokemon","Keep Gigantamax Pokemon","Keep raid Pokemon","Keep research Pokemon","Keep Max Battle Pokemon","Keep hatched Pokémon","Keep GBL rewards","Keep Meltan"};
        for (int i : new int[]{0,16,1,2,7,8,9,10,11,13,12,15,14,3,4,5,6}) {
            final int bit = 1 << i;
            CheckBox box = new CheckBox(ui);
            box.setText(protections[i]);
            box.setChecked((Control.transferProtect() & bit) != 0);
            transferProtection[i] = box;
            if (i == 1) shinyRow(keepC, box);
            else keepC.addView(box);
            box.setOnClickListener(v -> {
                Control.setTransferProtect(box.isChecked() ? Control.transferProtect() | bit : Control.transferProtect() & ~bit);
                host.refresh();
            });
        }
        transferKeepList = button("Custom keep list"); keepC.addView(transferKeepList);
        TransferKeepDialog.bindKeep(speciesEditors, transferKeepList, activity, host::refresh);
        transferOverlaySwitch = switchRow(keepC, "Keep-all overlay button"); transferOverlaySwitch.setChecked(Control.transferOverlayEnabled());
        transferOverlaySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.transferOverlayEnabled())return; Control.setTransferOverlayEnabled(transferOverlaySwitch.isChecked()); host.refresh(); });
        caption(keepC, "Kept species are never auto-transferred, across all forms. The floating button holds every catch (Keep All) or follows the rules above.");

        LinearLayout pvpC = group(transfer, "Keep for PvP");
        // One row per league: its switch, then the rank it keeps (tap to cycle).
        for(int i=0;i<3;i++){final int league=i;
            LinearLayout row=new LinearLayout(ui);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(SettingsUi.rowMinHeight(ui)));
            TextView label=text("Keep "+Control.PVP_LEAGUES[i]+" PvP IVs",(int)Theme.TYPE_BODY,ink());label.setMaxLines(2);row.addView(label,new LinearLayout.LayoutParams(0,-2,1f));
            Button rank=button("Top "+Control.pvpRank(i));pvpRank[i]=rank;row.addView(rank,new LinearLayout.LayoutParams(-2,-2));
            Switch sw=new Switch(ui);sw.setContentDescription("Keep "+Control.PVP_LEAGUES[i]+" PvP IVs");sw.setChecked(Control.pvpKeep(i));pvpKeep[i]=sw;
            LinearLayout.LayoutParams swParams=new LinearLayout.LayoutParams(-2,-2);swParams.leftMargin=dp(8);row.addView(sw,swParams);
            sw.setOnCheckedChangeListener((v,checked)->{if(checked==Control.pvpKeep(league))return;Control.setPvpKeep(league,checked);host.refresh();});
            rank.setOnClickListener(v->{
                int[] ranks=Control.PVP_RANKS;int next=ranks[0];
                for(int j=0;j<ranks.length;j++)if(ranks[j]==Control.pvpRank(league)){next=ranks[(j+1)%ranks.length];break;}
                Control.setPvpRank(league,next);host.refresh();});
            pvpC.addView(row);}
        caption(pvpC, "PvP keeps a catch whose IVs rank within the chosen top in a league that is on, for it or anything it evolves into. That species must be in PvPoke's top "+Control.PVP_META+" for the league, and it must still fit under the league's CP cap. Ranks allow levels up to 50.");

        LinearLayout evolveC = group(transfer, "Evolve before transferring");
        evolveTransferSwitch = switchRow(evolveC, "Evolve before transferring");
        evolveTransferSwitch.setChecked(Control.evolveTransferEnabled());
        evolveTransferSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.evolveTransferEnabled())return; Control.setEvolveTransferEnabled(evolveTransferSwitch.isChecked()); host.refresh(); });
        evolveTransferStages = button("Evolve: once"); evolveC.addView(evolveTransferStages);
        evolveTransferStages.setOnClickListener(v -> { Control.setEvolveTransferStages(Control.evolveTransferStages()==2?1:2); host.refresh(); });
        // Tap to cycle: No limit, 12, 25, 50, 100, 200 candy per evolution.
        evolveTransferMaxCandy = button("Max candy per evolution: no limit"); evolveC.addView(evolveTransferMaxCandy);
        evolveTransferMaxCandy.setOnClickListener(v -> { int[] c=Control.EVOLVE_TRANSFER_MAX_CANDY;int i=0;while(i<c.length&&c[i]!=Control.evolveTransferMaxCandy())i++;Control.setEvolveTransferMaxCandy(c[(i+1)%c.length]); host.refresh(); });
        evolveTransferMode = button("Applies to: current transfer rules"); evolveC.addView(evolveTransferMode);
        evolveTransferMode.setOnClickListener(v -> { Control.setEvolveTransferMode((Control.evolveTransferMode()+1)%3); host.refresh(); });
        evolveTransferList = button("Selected species"); evolveC.addView(evolveTransferList);
        TransferKeepDialog.bindEvolve(speciesEditors, evolveTransferList, activity, host::refresh);
        evolveTransferHint = caption(evolveC, "");

        // ----- IV display: the encounter, Pokemon details and storage list IV overlays -----
        LinearLayout iv = group(page, "IV display");
        // One button per screen; each tap moves to the next format, with Off between the last and first.
        ivCatchMode = button(""); iv.addView(ivCatchMode);
        ivCatchMode.setOnClickListener(v -> { Control.setIvCatchMode(Control.nextIvMode(Control.ivCatchMode())); host.refresh(); });
        ivOwnedMode = button(""); iv.addView(ivOwnedMode);
        ivOwnedMode.setOnClickListener(v -> { Control.setIvOwnedMode(Control.nextIvMode(Control.ivOwnedMode())); host.refresh(); });
        storageIv = button(storageIvLabel()); iv.addView(storageIv);
        storageIv.setOnClickListener(v -> { Control.setStorageIvMode(Control.nextIvMode(Control.storageIvMode())); host.refresh(); });
        ivStatus = caption(iv, "");

        LinearLayout tools = group(page, "Tools");
        launch(tools, "Mass Evolve", () -> BatchEvolutionSettings.show(activity));
        launch(tools, "Export owned Pokemon", () -> PokemonDumpSettings.request(activity));
        bulkTransferSwitch = switchRow(tools, "Bulk transfer any Pokémon"); bulkTransferSwitch.setChecked(Control.bulkTransferSpecials());
        bulkTransferSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.bulkTransferSpecials())return; Control.setBulkTransferSpecials(checked); host.refresh(); });
    }

    private void buildGoPlusPage() {
        LinearLayout page = page(MenuIcon.BAG, "Autopilot");
        unavailableNote(page, false);

        LinearLayout vgpC=group(page,"Autopilot");
        vgpSwitch=switchRow(vgpC,"Autopilot button");vgpSwitch.setChecked(Control.vgpOverlay());
        vgpSwitch.setOnCheckedChangeListener((b,checked)->{if(checked!=Control.vgpOverlay())Control.setVgpOverlay(checked);host.refresh();});
        vgpStatusToggle=new CheckBox(ui);vgpStatusToggle.setText("Autopilot status");vgpStatusToggle.setContentDescription("Show the status pill under the Autopilot button. When off, it still shows while Autopilot is paused or refused.");vgpStatusToggle.setChecked(Control.vgpStatusOverlay());vgpC.addView(vgpStatusToggle);
        vgpStatusToggle.setOnClickListener(v->{Control.setVgpStatusOverlay(vgpStatusToggle.isChecked());host.refresh();});
        String[] vgpLabels={"Nearby Pokémon","Nearby PokéStops","Push notifications","Nearby Power Spots (Max Particles)"};
        for(int i=0;i<vgpChoices.length;i++){final int bit=1<<i;CheckBox box=new CheckBox(ui);box.setText(vgpLabels[i]);box.setChecked((Control.vgpOptionsSetting()&bit)!=0);vgpChoices[i]=box;vgpC.addView(box);
            box.setOnClickListener(v->{Control.setVgpOptions(box.isChecked()?Control.vgpOptionsSetting()|bit:Control.vgpOptionsSetting()&~bit);
                if(bit==4&&box.isChecked()&&Build.VERSION.SDK_INT>=33&&activity.checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED)activity.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},7301);
            });
        }
        vgpCooldownStop=new CheckBox(ui);vgpCooldownStop.setText("Stop on cooldown (estimated)");vgpCooldownStop.setContentDescription("Stop Autopilot during the estimated action cooldown");vgpCooldownStop.setChecked(Control.vgpStopOnCooldown());vgpC.addView(vgpCooldownStop);
        vgpCooldownStop.setOnClickListener(v->{if(vgpCooldownStop.isChecked()!=Control.vgpStopOnCooldown())Control.setVgpStopOnCooldown(vgpCooldownStop.isChecked());host.refresh();});
        vgpTimer=new android.widget.Button(ui);vgpTimer.setText(timerLabel());((android.widget.Button)vgpTimer).setAllCaps(false);vgpC.addView(vgpTimer);
        vgpTimer.setOnClickListener(v->{int[] all=Control.VGP_TIMER_MINUTES;int next=all[0];
            for(int i=0;i<all.length;i++)if(all[i]==Control.vgpTimerMinutes()){next=all[(i+1)%all.length];break;}
            Control.setVgpTimerMinutes(next);NewFeatures.setLabel(vgpTimer,timerLabel());host.refresh();});
        vgpStatus=caption(vgpC,Control.vgpStatus());
        smartRefresh=SmartCatchSettings.populate(activity,vgpC,speciesEditors);
    }

    /** PokéStops, Routes, Items and Boosts: the end of the Catch & Collect page. */
    private void buildStopsAndItems(LinearLayout page) {
        LinearLayout stops = group(page, "PokéStops"); summaryGated.add((View)stops.getParent());
        quickSpinSwitch = switchRow(stops, "Quick spin"); quickSpinSwitch.setChecked(Control.quickSpinEnabled());
        quickSpinSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.quickSpinEnabled())return; Control.setQuickSpinEnabled(quickSpinSwitch.isChecked()); });
        quickSpinStatus = caption(stops, "");
        radiusSpinSwitch = switchRow(stops, "Area spin"); radiusSpinSwitch.setChecked(Control.radiusSpin());
        radiusSpinSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.radiusSpin())return; Control.setRadiusSpin(checked); });
        showRewardsSwitch = switchRow(stops, "Show rewards"); showRewardsSwitch.setChecked(Control.showRewards());
        showRewardsSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.showRewards())return; Control.setShowRewards(checked); });
        caption(stops, "After Area spin and catches on the map.");

        LinearLayout routesC = group(page, "Routes"); summaryGated.add((View)routesC.getParent());
        routeGiftSwitch = switchRow(routesC, "Exchange gifts with Mateo"); routeGiftSwitch.setChecked(Control.routeGiftExchange());
        routeGiftSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.routeGiftExchange())return; Control.setRouteGiftExchange(checked); });

        // ----- Inventory (opens its modal directly) -----
        LinearLayout itemsC = group(page, "Items"); summaryGated.add((View)itemsC.getParent());
        itemSettings = button("Auto-transfer items"); itemsC.addView(itemSettings); itemSettings.setOnClickListener(v -> showItemSettings());
        itemStatus = caption(itemsC, "");

        // ----- Boosts: use one whenever it is not running -----
        LinearLayout boostC = group(page, "Boosts"); summaryGated.add((View)boostC.getParent());
        luckyEggSwitch = switchRow(boostC, "Auto Lucky Egg"); luckyEggSwitch.setChecked(Control.autoLuckyEgg());
        luckyEggSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoLuckyEgg())return; Control.setAutoLuckyEgg(checked); host.refresh(); });
        starPieceSwitch = switchRow(boostC, "Auto Star Piece"); starPieceSwitch.setChecked(Control.autoStarPiece());
        starPieceSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoStarPiece())return; Control.setAutoStarPiece(checked); host.refresh(); });
    }

    private void buildBattlesPage() {
        LinearLayout page = page(MenuIcon.BATTLE, "Battles");
        unavailableNote(page, false);
        LinearLayout battleC = plain(page); summaryGated.add(battleC);
        LinearLayout all = group(battleC, "All battles");
        buildSmartBattle(all);
        buildHealing(all);

        // ----- Team Rocket -----
        LinearLayout rocketC = group(battleC, "Team Rocket");
        String[] rocketLabels={"Auto quick attack","Auto charged attack","Auto shield"};
        for(int i=0;i<3;i++){final int bit=1<<i;CheckBox box=new CheckBox(ui);box.setText(rocketLabels[i]);box.setChecked((Control.rocketOptionsSetting()&bit)!=0);rocketChoices[i]=box;rocketC.addView(box);
            box.setOnClickListener(v->Control.setRocketOptions(box.isChecked()?Control.rocketOptionsSetting()|bit:Control.rocketOptionsSetting()&~bit));}
        caption(rocketC, "While any of these is on, the next Pokémon is picked automatically when one faints.");
        rocketStatus = caption(rocketC, "");
        travel(rocketC, "Auto Rocket", () -> AutoRocketDialog.show(activity));

        // ----- PvP / GBL -----
        LinearLayout pvpAutoC = group(battleC, "PvP / GBL");
        pvpQuickChoice = new CheckBox(ui);
        pvpQuickChoice.setText("Auto quick attack");
        pvpQuickChoice.setChecked(Control.pvpOptionsSetting() != 0);
        pvpAutoC.addView(pvpQuickChoice);
        pvpQuickChoice.setOnClickListener(v -> Control.setPvpOptions(pvpQuickChoice.isChecked() ? 1 : 0));
        caption(pvpAutoC, "Works in GO Battle League and manual Team Leader training.");
        pvpStatus = caption(pvpAutoC, "");

        LinearLayout gymC = group(battleC, "Gyms");
        launch(gymC, "Gym Slotter & Berry Feeder", () -> GymAutomationSettings.show(activity));
        battleChoice(gymC,2,"Auto quick attack");
        battleChoice(gymC,3,"Auto charged attack");
        battleChoice(gymC,8,"Auto dodge");
        gymRepeatSwitch = switchRow(gymC, "Battle until defeated"); gymRepeatSwitch.setChecked(Control.gymRepeatSetting());
        gymRepeatSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.gymRepeatSetting())return; Control.setGymRepeatEnabled(checked); });
        caption(gymC, "After you start a gym battle, automatically starts the next full round from the same gym screen until defeated. Uses your attack settings and waits for Smart healing when set to After battle or Both. Turn off or leave manually to stop.");
        launch(gymC, "Remote Gym Feeding", () -> AutomationPanel.showRemoteFeed(activity));

        LinearLayout raidC = group(battleC, "Raids");
        battleChoice(raidC,0,"Auto quick attack");
        battleChoice(raidC,1,"Auto charged attack");
        battleChoice(raidC,7,"Auto dodge");
        raidPremiumSwitch = switchRow(raidC, "Raid premium catch"); raidPremiumSwitch.setChecked(Control.raidPremiumCatch());
        raidPremiumSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.raidPremiumCatch())return; Control.setRaidPremiumCatch(checked); });
        caption(raidC, "Get Excellent throws against legendary, mythical and Ultra Beast bosses in manually opened raids. With Catch berries & overlay on, it uses Golden Razz first, then regular Razz, regardless of your berry priority. If both run out, it throws without a berry. Auto-Raid keeps its own settings.");
        travel(raidC, "Auto-Raid", () -> AutoRaidDialog.show(activity));

        LinearLayout maxC = group(battleC, "Dynamax");
        battleChoice(maxC,4,"Auto quick attack");
        battleChoice(maxC,5,"Auto charged attack");
        battleChoice(maxC,6,"Auto Max attack");
        battleChoice(maxC,9,"Auto dodge");
        caption(maxC,"Automatically moves toward nearby Max energy orbs during battle while PGRazor is active.");
        travel(maxC, "Auto Max", () -> AutoMaxDialog.show(activity));
        battleStatus = caption(battleC, "");
    }

    private void buildSmartBattle(LinearLayout owner) {
        smartBattleSwitch = switchRow(owner, "Smart battling"); smartBattleSwitch.setChecked(Control.smartBattle());
        smartBattleSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.smartBattle())return; Control.setSmartBattle(checked); refreshSmartBattle(); });
        caption(owner, "Fills your team with counters and swaps to your best one. In battle, picks the better charged attack and shields or dodges only when it helps.");
        smartBattleStatus = caption(owner, "");
        refreshSmartBattle();
    }

    private void refreshSmartBattle() {
        if(smartBattleSwitch==null)return;
        smartBattleSwitch.setChecked(Control.smartBattle());
        status(smartBattleStatus,Control.smartBattleStatus());
    }

    private void buildHealing(LinearLayout owner) {
        healSwitch = switchRow(owner, "Smart healing"); healSwitch.setChecked(Control.healEnabled());
        healSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.healEnabled())return; Control.setHealEnabled(checked); refreshHealing(); });
        healWhen = button(""); owner.addView(healWhen);
        healWhen.setOnClickListener(v -> { Control.setHealWhen((Control.healWhen()+1)%3); refreshHealing(); });
        healThreshold = button(""); owner.addView(healThreshold);
        healThreshold.setOnClickListener(v -> { Control.cycleHealThreshold(); refreshHealing(); });
        healItems = button(""); owner.addView(healItems);
        healItems.setOnClickListener(v -> { Control.setHealFull(!Control.healFull()); refreshHealing(); });
        healReviveSwitch = switchRow(owner, "Revive fainted Pokémon"); healReviveSwitch.setChecked(Control.healRevive());
        healReviveSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.healRevive())return; Control.setHealRevive(checked); });
        healStatus = caption(owner, "");
        refreshHealing();
    }

    private void refreshHealing() {
        if(healSwitch==null)return;
        healSwitch.setChecked(Control.healEnabled()); healReviveSwitch.setChecked(Control.healRevive());
        set(healWhen,"Heal: "+Control.HEAL_WHEN_LABELS[Control.healWhen()]);
        set(healThreshold,Control.healThreshold()>=100?"Heal when: Any HP missing":"Heal when: Below "+Control.healThreshold()+"% HP");
        set(healItems,Control.healFull()?"Items: Always heal fully":"Items: Smart (saves big potions)");
        boolean on=Control.healEnabled();
        SettingsUi.enabled(healWhen,on); SettingsUi.enabled(healThreshold,on); SettingsUi.enabled(healItems,on); SettingsUi.enabled(healReviveSwitch,on);
        status(healStatus,Control.healStatus());
    }

    private void battleChoice(LinearLayout owner,int index,String label) {
        // Keep the persisted/native option bits unchanged when moving controls between groups.
        final int bit=1<<index;
        CheckBox box=new CheckBox(ui);box.setText(label);
        box.setChecked((Control.battleOptionsSetting()&bit)!=0);battleChoices[index]=box;owner.addView(box);
        box.setOnClickListener(v->Control.setBattleOptions(box.isChecked()?Control.battleOptionsSetting()|bit:Control.battleOptionsSetting()&~bit));
    }

    private void buildSocialPage() {
        LinearLayout page = page(MenuIcon.HEART, "Buddy, Eggs & Friends");
        unavailableNote(page, false);

        LinearLayout buddyC=group(page,"Buddy Emotion Engine"); summaryGated.add((View)buddyC.getParent());
        buddyRefresh=BuddyEmotionSettings.populate(activity,buddyC);
        buddyStatus=caption(buddyC,"");

        LinearLayout eggsC = group(page, "Eggs");
        incubatorSwitch = switchRow(eggsC, "Auto incubate");
        incubatorSwitch.setChecked(Control.autoIncubate());
        incubatorSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (checked != Control.autoIncubate()) Control.setAutoIncubate(checked);
        });
        incubatorPriority = button("Priority: shortest distance"); eggsC.addView(incubatorPriority);
        incubatorPriority.setOnClickListener(v -> { Control.setIncubateLongest(!Control.incubateLongest()); host.refresh(); });
        caption(eggsC, "Unlimited incubator only");
        incubatorStatus = caption(eggsC, Control.incubatorStatus());
        eggPreviewSwitch = switchRow(eggsC, "Egg Preview");
        eggPreviewSwitch.setChecked(Control.eggPreview());
        eggPreviewSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (checked != Control.eggPreview()) Control.setEggPreview(checked);
        });
        caption(eggsC, "Experimental. Shows what each egg will hatch into, with IVs from level 30.");
        eggPreviewStatus = caption(eggsC, "");
        friendEggSwitch = switchRow(eggsC, "Lucky Egg on Ultra and Best Friends"); friendEggSwitch.setChecked(Control.friendLevelUpLuckyEgg());
        friendEggSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.friendLevelUpLuckyEgg())return; Control.setFriendLevelUpLuckyEgg(checked); });

        LinearLayout giftC = group(page, "Friend gifts"); summaryGated.add((View)giftC.getParent());
        String[] giftLabels={"Auto open gifts","Auto send gifts","Add an owned sticker"};
        for(int i=0;i<3;i++){final int bit=1<<i;CheckBox box=new CheckBox(ui);box.setText(giftLabels[i]);box.setChecked((Control.giftOptions()&bit)!=0);giftChoices[i]=box;giftC.addView(box);box.setOnClickListener(v->Control.setGiftOptions(box.isChecked()?Control.giftOptions()|bit:Control.giftOptions()&~bit));}
        caption(giftC, "The sticker setting also applies to Send & Open Gifts and EZ Dailies. If you run out, gifts go out without stickers.");
        pinPostcardsChoice = new CheckBox(ui);
        pinPostcardsChoice.setText("Pin postcards for Vivillon medal");
        pinPostcardsChoice.setChecked(GiftBatchSettings.pinPostcardsDefault());
        giftC.addView(pinPostcardsChoice);
        pinPostcardsChoice.setOnClickListener(v -> GiftBatchSettings.setChoices(GiftBatchSettings.fullBagDefault(), pinPostcardsChoice.isChecked()));
        caption(giftC, "Pins each gift's postcard, then deletes it so your book stays free. Applies to Send & Open Gifts and Mateo.");
        giftStatus = caption(giftC, "");
        launch(giftC, "Send & Open Gifts", () -> GiftBatchDialog.show(activity));
        launch(giftC, "Friends", () -> FriendsDialog.show(activity));
    }

    private void buildAutomationPage() {
        // One-shot manual tasks; mirrors the quick-menu Automation hub, plus Research.
        LinearLayout page = page(MenuIcon.AUTOMATION, "Automation");
        LinearLayout tasks = group(page, "One-shot tasks");
        caption(tasks, "Each task runs when you start it.");
        launch(tasks, "EZ Button Dailies", () -> EzDailiesDialog.show(activity));
        travel(tasks, "Daily Incense Session", () -> AutomationPanel.showIncense(activity));
        travel(tasks, "Shiny Sniper", () -> ShundoSniper.show(activity));
        launch(tasks, "Shiny Scanner (Experimental)", () -> ShinyScanner.show(activity));
        travel(tasks, "Auto-Raid", () -> AutoRaidDialog.show(activity));
        travel(tasks, "Auto Rocket", () -> AutoRocketDialog.show(activity));
        travel(tasks, "Auto Max", () -> AutoMaxDialog.show(activity));
        travel(tasks, "Auto Gym", () -> AutoGymDialog.show(activity));
        if (Modules.available()) {
            autoPvp = launch(tasks, "Auto PvP (Preview)", () -> Modules.openPvp(activity));
            autoPvp.setVisibility(Modules.hasPvp() ? View.VISIBLE : View.GONE);
        }
        travel(tasks, "PokéStop Tour", () -> StampRallyDialog.show(activity));
        launch(tasks, "Remote Gym Feeding", () -> AutomationPanel.showRemoteFeed(activity));
        launch(tasks, "Send & Open Gifts", () -> GiftBatchDialog.show(activity));
        launch(tasks, "Friends", () -> FriendsDialog.show(activity));
        launch(tasks, "Trade", () -> TradeDialog.show(activity));
        launch(tasks, "Mass Evolve", () -> BatchEvolutionSettings.show(activity));
        LinearLayout research = group(page, "Field research");
        launch(research, "Research", () -> ResearchSettings.show(activity));
    }

    private void buildEventsPage() {
        LinearLayout page = page(MenuIcon.EVENTS, "Events");
        LinearLayout events = group(page, "Event settings");
        caption(events, "Settings for limited-time events.");
        launch(events, "Halloween 2026", () -> dev.pgrazor.events.EventPanel.showHalloween(activity, Control.darkTheme()));
        launch(events, "Go Wild November 2026", () -> dev.pgrazor.events.EventPanel.showGoWild(activity, Control.darkTheme()));
    }

    private void chooseScale(String title, int currentValue, int[] values, java.util.function.IntConsumer change) {
        String[] labels = new String[values.length];
        int selected = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i] + "%";
            if (values[i] == currentValue) selected = i;
        }
        Theme.show(Theme.builder(dialogContext()).setTitle(title).setSingleChoiceItems(labels,selected,(dialog,which)->{
            dialog.dismiss();
            if (values[which] != currentValue) change.accept(values[which]);
        }).setNegativeButton("Cancel",null));
    }

    private void buildDisplayPage() {
        LinearLayout page = page(MenuIcon.SETTINGS, "Display & Performance");
        LinearLayout look = group(page, "Interface");
        darkSwitch = switchRow(look, "Dark theme"); darkSwitch.setChecked(Control.darkTheme());
        darkSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.darkTheme())return; Control.setDarkTheme(checked); host.applyTheme(); });
        acrylicSwitch = switchRow(look, "Acrylic UI"); acrylicSwitch.setChecked(Control.acrylicUi());
        acrylicSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.acrylicUi())return; Control.setAcrylicUi(checked); host.applyTheme(); });
        uiScale=button("Overlay scale: "+Control.uiScalePercent()+"%");look.addView(uiScale);
        uiScale.setOnClickListener(v -> chooseScale("Overlay scale", Control.uiScalePercent(), new int[]{100,75,50,25}, value -> {
            host.releaseJoystick(true);
            Control.setUiScalePercent(value);
            host.refresh();
        }));
        Button settingsScale=button("Settings scale: "+scalePercent+"%");look.addView(settingsScale);
        settingsScale.setOnClickListener(v -> chooseScale("Settings scale", scalePercent, new int[]{70,80,90,100,110,120}, value -> {
            Control.setSettingsScalePercent(value);
            host.refresh();
        }));
        Button positions=button("Overlay positions");look.addView(positions);
        positions.setOnClickListener(v->host.overlayPositions());
        skipCutscenesSwitch = switchRow(look, "Skip cutscenes"); skipCutscenesSwitch.setChecked(Control.skipCutscenes());
        skipCutscenesSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.skipCutscenes())return; Control.setSkipCutscenes(checked); });
        cutsceneStatus = caption(look, "");  // shown only when the native module reports an error
        concealUsernameSwitch = switchRow(look, "Conceal username"); concealUsernameSwitch.setChecked(Control.concealUsername());
        concealUsernameSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.concealUsername())return; Control.setConcealUsername(checked); host.refresh(); });
        concealUsernameValue = button("Replacement name: " + Control.concealUsernameText()); look.addView(concealUsernameValue);
        concealUsernameValue.setOnClickListener(v -> editConcealUsernameText());
        concealUsernameValue.setEnabled(Control.concealUsername());  // dependent row: grayed out while the switch is off

        LinearLayout battery = group(page, "Battery usage");
        caption(battery, "Lower graphics to save battery and keep the phone cooler. Each turns back to the game's own setting when switched off.");
        batteryResSwitch = switchRow(battery, "Lower resolution"); batteryResSwitch.setChecked(Control.batteryLowRes());
        batteryResSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.batteryLowRes())Control.setBatteryLowRes(checked); });
        caption(battery, "Draws the map and Pokémon at half resolution. Menus and text stay sharp.");
        batteryFpsSwitch = switchRow(battery, "Limit to 20 FPS"); batteryFpsSwitch.setChecked(Control.batteryFps20());
        batteryFpsSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.batteryFps20())Control.setBatteryFps20(checked); });
        batteryQualitySwitch = switchRow(battery, "Minimal graphics"); batteryQualitySwitch.setChecked(Control.batteryLowQuality());
        batteryQualitySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.batteryLowQuality())Control.setBatteryLowQuality(checked); });
        caption(battery, "Hides shadows, fog, buildings, roads, water, sky and most effects. Keeps lure effects and normal view distance.");
        batteryWorldSwitch = switchRow(battery, "Hide the 3D world"); batteryWorldSwitch.setChecked(Control.batteryNoWorld());
        batteryWorldSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.batteryNoWorld())Control.setBatteryNoWorld(checked); });
        caption(battery, "Menus only. For unattended runs.");
        proximityPocketSwitch = switchRow(battery, "Proximity pocket mode"); proximityPocketSwitch.setChecked(Control.proximityPocketMode());
        proximityPocketSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.proximityPocketMode()){ Control.setProximityPocketMode(checked); host.refresh(); } });
        caption(battery, "Turns the screen off after 5 s in your pocket. The game and automation keep running.");

        LinearLayout menu = group(page,"Quick menu entries");
        caption(menu,"Check a shortcut to show it. Drag the handle to reorder it. A red slash means the feature is off.");
        iconsOnlySwitch = switchRow(menu, "Icons only"); iconsOnlySwitch.setChecked(Control.quickMenuIconsOnly());
        iconsOnlySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.quickMenuIconsOnly())return; Control.setQuickMenuIconsOnly(checked); host.refresh(); });
        addMenuRowLimit(menu);
        quickMenuList=new RowList();menu.addView(quickMenuList);
        quickMenuDrag=new DragReorder(quickMenuList,this::saveQuickMenuOrder);
        for(int i=0;i<QuickMenu.CUSTOMIZABLE.length;i++){
            final int bit=1<<i;
            QuickMenu.Entry entry=QuickMenu.CUSTOMIZABLE[i];
            LinearLayout row=new LinearLayout(ui);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);
            DragReorder.Grip grip=new DragReorder.Grip(ui,entry.label);row.addView(grip,new LinearLayout.LayoutParams(dp(40),dp(48)));
            CheckBox box=new CheckBox(ui);box.setText(entry.label);box.setMinHeight(dp(48));row.addView(box,new LinearLayout.LayoutParams(0,-2,1f));
            // Show the glyph even for hidden shortcuts. Only the checkbox indicates visibility.
            MenuIcon icon=new MenuIcon(ui,entry.icon);
            LinearLayout.LayoutParams slot=new LinearLayout.LayoutParams(dp(24),dp(24));
            slot.setMarginStart(dp(8));slot.setMarginEnd(dp(12));
            row.addView(icon,slot);quickMenuIcons[i]=icon;
            icon.setOnClickListener(v->box.performClick());icon.setFocusable(false);
            box.setChecked(Control.quickMenuVisible(bit));quickMenuChoices[i]=box;quickMenuRows[i]=row;quickMenuGrips.add(grip);
            box.setOnClickListener(v->{Control.setQuickMenuVisible(bit,box.isChecked());host.refresh();});
        }
        arrangeQuickMenuList();
        for(int i=0;i<quickMenuRows.length;i++)quickMenuDrag.grip(quickMenuRows[i],quickMenuGrips.get(i));
        launch(menu,"Reset order",()->{Control.setQuickMenuOrder(null);arrangeQuickMenuList();host.refresh();});
    }

    /** Lists the quick menu entries in their saved order, unless that is already shown. */
    private void addMenuRowLimit(LinearLayout menu){
        LinearLayout row=new LinearLayout(ui);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setTag(SettingsUi.TAG_SEARCH_ROW,"Quick menu visible rows");
        TextView label=text(menuRowLimitLabel(Control.quickMenuRows()),15,ink());
        label.setPadding(dp(10),dp(10),dp(10),0);
        row.addView(label);
        menuRowLimit=new SeekBar(ui);
        menuRowLimit.setMin(2);
        menuRowLimit.setMax(Control.QUICK_MENU_MAX_ROWS);
        menuRowLimit.setProgress(Control.quickMenuRows());
        menuRowLimit.setContentDescription("Maximum visible quick menu rows");
        row.addView(menuRowLimit,new LinearLayout.LayoutParams(-1,dp(48)));
        caption(row,"Settings stays pinned at the bottom and counts as one row.");
        menu.addView(row);
        menuRowLimit.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser){
                set(label,menuRowLimitLabel(value));
                if(fromUser&&!menuRowLimitDragging)Control.setQuickMenuRows(value);
            }
            public void onStartTrackingTouch(SeekBar bar){menuRowLimitDragging=true;}
            public void onStopTrackingTouch(SeekBar bar){
                menuRowLimitDragging=false;
                Control.setQuickMenuRows(bar.getProgress());
            }
        });
    }

    private static String menuRowLimitLabel(int value){
        if(value==Control.QUICK_MENU_MAX_ROWS)return "Maximum visible rows: Auto (fit screen)";
        return "Maximum visible rows: "+Math.max(2,value)+(value==Control.QUICK_MENU_DEFAULT_ROWS?" (default)":"");
    }

    private void arrangeQuickMenuList(){
        int[] order=Control.quickMenuOrder();
        boolean same=quickMenuList.getChildCount()==order.length;
        for(int i=0;same&&i<order.length;i++)same=quickMenuList.getChildAt(i)==quickMenuRows[order[i]];
        if(same)return;
        quickMenuList.removeAllViews();
        for(int id:order)if(id>=0&&id<quickMenuRows.length)quickMenuList.addView(quickMenuRows[id]);
    }
    private void saveQuickMenuOrder(){
        int[] order=new int[quickMenuList.getChildCount()];
        for(int i=0;i<order.length;i++)order[i]=java.util.Arrays.asList(quickMenuRows).indexOf(quickMenuList.getChildAt(i));
        Control.setQuickMenuOrder(order);host.refresh();
    }

    private void buildModulesPage() {
        modulesPage = pages.size();
        LinearLayout page = page(MenuIcon.LAYERS, "Modules");
        modulePanel = Modules.panel(activity, ui);
        modulePanel.setTag(SettingsUi.TAG_SEARCH_ROW, "Manage modules");
        page.addView(modulePanel);
    }

    void openModules() {
        if (modulePanel != null) open(modulesPage);
    }

    private TextView footerLink(LinearLayout footer, String label, Runnable action) {
        TextView link = text(label, (int) Theme.TYPE_META, accent());
        link.setGravity(Gravity.CENTER);
        link.setMinimumHeight(dp(48));
        link.setPadding(dp(6), dp(6), dp(6), dp(6));
        link.setFocusable(true);
        link.setBackground(SettingsUi.pressable(ui));
        link.setOnClickListener(v -> action.run());
        footer.addView(link, new LinearLayout.LayoutParams(0, -2, 1));
        return link;
    }

    private void joinDiscord() {
        try { activity.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(SniperAccess.INVITE))); }
        catch (ActivityNotFoundException unavailable) {
            Toast.makeText(activity, "No app available to open Discord links", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshDiscord() {
        DiscordState state = SniperAccess.discordState(activity);
        if (discord != null) {
            boolean show = state.showShortcut(current == accountsPage, current >= 0 && current == modulesPage);
            discord.setVisibility(show ? View.VISIBLE : View.GONE);
            set(discord, state.shortcut);
            discord.setEnabled(state != DiscordState.WAITING);
        }
        set(discordStatus, SniperAccess.discordHint(state));
        set(discordAction, state.action);
        discordAction.setEnabled(state != DiscordState.WAITING);
    }

    private void buildAccountsPage() {
        accountsPage = pages.size();
        LinearLayout page = page(MenuIcon.ACCOUNTS, "Accounts & Backup");
        LinearLayout access = group(page, "Discord");
        access.setTag(SettingsUi.TAG_SEARCH_ROW, "Discord account");
        discordStatus = caption(access, "");
        discordStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        discordAction = launch(access, "Sign in with Discord", () -> {
            if (SniperAccess.signedIn(activity)) SniperAccess.confirmSignOut(activity);
            else SniperAccess.signIn(activity);
        });
        if (shortWindow) launch(access, "Join Discord", this::joinDiscord);

        LinearLayout data = group(page, "Account & data");
        launch(data, "Accounts", () -> AccountsDialog.show(activity));
        launch(data, "Export / import settings", () -> {
            if(PgAssets.rooted())new SettingsBackup(activity).show();
            else activity.startActivity(new Intent(activity,LogActivity.class).putExtra("settingsBackup",true));
        });
        launch(data, "Run log / export", () -> LogActivity.open(activity));
        LinearLayout live = group(page, "Live map");
        caption(live, "Share wild encounters with the community. Full map sharing is optional.");
        launch(live, "Live map sharing", () -> LiveShare.show(activity));

        // ----- Diagnostics (status plumbing kept out of everyday settings) -----
        LinearLayout diag = section(page, "Diagnostics", false);
        state = caption(diag, Control.connection);
        for(TextView status:new TextView[]{steeringStatus,spawnStatus,quickSummaryStatus,transferStatus,quickSpinStatus,buddyStatus,giftStatus,itemStatus,rocketStatus,pvpStatus,battleStatus,quickBallStatus}){
            ((ViewGroup)status.getParent()).removeView(status);diag.addView(status);
        }
        cameraRoot = new LinearLayout(ui); cameraRoot.setOrientation(LinearLayout.VERTICAL); diag.addView(cameraRoot);
        cameraStatus = caption(cameraRoot, ""); cameraStatus.setMaxLines(3); cameraStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cameraSample = button("Sample camera (10s)"); cameraRoot.addView(cameraSample);
        cameraSample.setOnClickListener(v -> { if (Control.requestCameraSample()) { host.releaseJoystick(false); host.refresh(); } });
        interactionRoot = new LinearLayout(ui); interactionRoot.setOrientation(LinearLayout.VERTICAL); diag.addView(interactionRoot);
        interactionStatus = caption(interactionRoot, ""); interactionStatus.setMaxLines(3); interactionStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        interactionCapture = button("Capture catch/spin (60s)"); interactionRoot.addView(interactionCapture);
        interactionCapture.setOnClickListener(v -> {
            if (Control.interactionDiagnosticRunning()) Control.requestInteractionStop();
            else if (Control.requestInteractionTrace()) host.releaseJoystick(false);
            host.refresh();
        });
    }

    /** Home-row summary: the features that are on, or a plain "All off". Arguments alternate name, state. */
    private static String active(Object... pairs){
        StringBuilder out=new StringBuilder();
        for(int i=0;i+1<pairs.length;i+=2)if(Boolean.TRUE.equals(pairs[i+1])){if(out.length()>0)out.append(" · ");out.append(pairs[i]);}
        return out.length()==0?"All off":out.toString();
    }
    private void summary(int index,String value){TextView view=pageSummaries.get(index);if(!value.contentEquals(view.getText()))view.setText(value);}
    /** First on the home screen and hidden until a newer release is found: one tap downloads and installs it. */
    private void buildUpdateRow(){
        updateRow=new LinearLayout(ui);updateRow.setOrientation(LinearLayout.VERTICAL);updateRow.setMinimumHeight(dp(64));
        updateRow.setPadding(dp(14),dp(10),dp(14),dp(10));updateRow.setGravity(Gravity.CENTER_VERTICAL);
        updateRow.setClickable(true);updateRow.setFocusable(true);updateRow.setVisibility(View.GONE);
        updateRow.setBackground(SettingsUi.ripple(SettingsUi.rounded(ui,Theme.accentSoft(),12)));
        updateTitle=text("",(int)Theme.TYPE_BODY,accent());updateTitle.setTypeface(Theme.medium());updateRow.addView(updateTitle);
        updateDetail=text("",(int)Theme.TYPE_META,muted());updateDetail.setMaxLines(2);updateRow.addView(updateDetail);captions.add(updateDetail);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.bottomMargin=dp(12);home.addView(updateRow,params);
        updateRow.setOnClickListener(v->Updater.tap(activity));
        Updater.listen(this::refreshUpdate);
    }
    private void refreshUpdate(){
        if(updateRow==null)return;
        boolean shown=Updater.visible();
        updateRow.setVisibility(shown?View.VISIBLE:View.GONE);
        if(!shown)return;
        updateTitle.setTextColor(accent());updateTitle.setText(Updater.title());updateDetail.setText(Updater.detail());
        updateRow.setContentDescription(Updater.title()+". "+Updater.detail());
    }
    private void refreshHome(){
        refreshUpdate();
        if(current>=0)return;
        summary(0,active("Spoofing",Control.desiredEnabled(),"Joystick",Control.joystickVisible(),"Idle walk",Control.idleWalking(),"Cooldown",Control.cooldownOverlay(),"Local time",Control.localTimeOverlay()));
        summary(1,active("Quick catch",Control.quickSummaryEnabled(),"Auto throw",Control.autoThrow(),"Autoball",Control.autoBall(),"Curveball",Control.throwCurve(),"Always hit",Control.throwAlwaysHit(),"Berries",Control.encounterBerryEnabled(),"Pinap",Control.pinapGuaranteedCatches(),"Scatterbug",Control.scatterbugPinap(),"Quick spin",Control.quickSpinEnabled(),"Area spin",Control.radiusSpin(),"Item cleanup",Control.itemTransferEnabled(),"Lucky Egg",Control.autoLuckyEgg(),"Star Piece",Control.autoStarPiece()));
        summary(2,active("Auto-transfer",Control.autoTransferEnabled(),"Evolve first",Control.autoTransferEnabled()&&Control.evolveTransferEnabled(),"IVs shown",Control.ivCatchMode()!=0||Control.ivOwnedMode()!=0||Control.storageIvMode()!=0));
        summary(3,active("Autopilot button",Control.vgpOverlay(),"Status",Control.vgpStatusOverlay(),"Stop on cooldown",Control.vgpStopOnCooldown()));
        summary(4,active("Smart battling",Control.smartBattle(),"Smart healing",Control.healEnabled(),"Auto attacks",Control.battleOptionsSetting()!=0||Control.rocketOptions()!=0||Control.pvpOptionsSetting()!=0,"Gym repeat",Control.gymRepeatSetting(),"Raid premium",Control.raidPremiumCatch()));
        summary(5,active("Buddy engine",BuddyEmotionSettings.enabled(),"Auto incubate",Control.autoIncubate(),"Egg Preview",Control.eggPreview(),"Open gifts",(Control.giftOptions()&1)!=0,"Send gifts",(Control.giftOptions()&2)!=0,"Vivillon postcards",GiftBatchSettings.pinPostcardsDefault()));
        long now=android.os.SystemClock.uptimeMillis();
        if(activeTasks!=null&&now>=nextActivityRefresh){
            nextActivityRefresh=now+1000;
            String names=AutomationPanel.runningNames();
            activeTasks.setVisibility(names.isEmpty()?View.GONE:View.VISIBLE);
            if(!names.isEmpty())set(activeTasks,"Running now · "+names+"  ›");
            summary(6,names.isEmpty()?"Daily tasks, catching, battles, tours, friends and more":"Running · "+names);
        }
        summary(7,"Halloween · Go Wild");
        summary(8,"Overlays "+Control.uiScalePercent()+"% / Settings "+scalePercent+"% · "+(Control.darkTheme()?"Dark":"Light")+" theme"+(Control.skipCutscenes()?" · Skip cutscenes":"")+(Control.concealUsername()?" · Conceal username":""));
        summary(accountsPage,"Discord, game accounts, settings backup, diagnostics");
        if (modulesPage >= 0) summary(modulesPage, Modules.summary());
    }

    /** The root panel view; Pad owns attachment to the window and insets wiring. */
    View view(){return panel;}
    boolean isVisible(){return panel.getVisibility()==View.VISIBLE;}
    void show(){show(null);}
    /** The page and the home list have independent scroll positions. */
    static final class Page {
        final int index,homeY,y;
        final SearchDraft query;
        final SpeciesPickerDraft species;
        Page(SettingsPanel settings){
            index=settings.current;
            species=settings.speciesEditors.snapshot();
            homeY=settings.homeScroll;
            y=settings.bodyScroll.getScrollY();
            query=index<0 ? new SearchDraft(settings.searchField) : null;
        }
    }
    Page savePage(){return isVisible()?new Page(this):null;}
    void show(Page page){
        homeScroll=0;
        open(page==null || page.index>=pages.size() ? -1 : page.index);
        panel.setVisibility(View.VISIBLE);host.onSettingsVisibilityChanged(true);panel.bringToFront();panel.requestApplyInsets();syncSystemBars();
        if(page!=null){
            homeScroll=page.homeY;
            if(page.query!=null)page.query.restore(searchField);
            if(current==page.index)speciesEditors.restore(page.species);
            // open() posts its default scroll first. Restore after the selected page is laid out.
            bodyScroll.post(()->{if(isVisible() && current==page.index)bodyScroll.scrollTo(0,page.y);});
        }
    }
    /**
     * Applies the bar glyphs now and once more after layout. Unity re-applies its own window
     * appearance while it is starting up, so a single call during show() can be undone before the
     * frame is drawn; the posted repeat lands after that.
     */
    private void syncSystemBars(){
        host.applySettingsSystemBars(!Theme.dark());
        panel.postDelayed(()->{if(panel.getVisibility()==View.VISIBLE)host.applySettingsSystemBars(!Theme.dark());},250);
    }
    /** Hidden state matches the original startup and the close affix: returns to the game underneath. */
    void hide(){panel.setVisibility(View.GONE);host.onSettingsVisibilityChanged(false);SettingsUi.systemBars(activity,false);}
    /** Release this panel's dialog polling when its owning activity panel is detached. */
    void close(){
        if (sniperChild != null) sniperChild.dismiss();
        speciesEditors.close();
        if(berryPicker!=null)berryPicker.close();
        for(AlertDialog dialog:new java.util.ArrayList<>(itemDialogs))dialog.dismiss();
        itemDialogs.clear();handler.removeCallbacksAndMessages(null);
    }

    // ------------------------------------------------------------------ settings search
    /** Applies a query immediately: the catalogue is small, so each keystroke filters the same list. */
    private void applySearch(String raw){
        String query=raw==null?"":raw.trim();
        if(query.contentEquals(searchQuery))return;
        searchQuery=query;
        clearSearch.setVisibility(query.isEmpty()?View.GONE:View.VISIBLE);
        if(query.isEmpty()){
            results.setVisibility(View.GONE);
            if(current<0)home.setVisibility(View.VISIBLE);
            else pages.get(current).setVisibility(View.VISIBLE);
            return;
        }
        ensureSearchIndex();
        java.util.List<SettingsSearch.Entry> hits=searchIndex.find(query);
        renderResults(hits);
        home.setVisibility(View.GONE);
        for(int i=0;i<pages.size();i++)pages.get(i).setVisibility(View.GONE);
        results.setVisibility(View.VISIBLE);
        bodyScroll.scrollTo(0,0);
    }

    /** Empties the field without letting the watcher fight the page transition that is about to happen. */
    private void clearQuery(){
        if(searchField==null)return;
        if(searchField.length()>0){suppressSearch=true;searchField.setText("");suppressSearch=false;}
        searchQuery="";
        if(clearSearch!=null)clearSearch.setVisibility(View.GONE);
        if(results!=null)results.setVisibility(View.GONE);
    }

    private void ensureSearchIndex(){
        if(searchIndex!=null)return;
        searchIndex=new SettingsSearch();searchTargets.clear();searchSeen.clear();
        for(int i=0;i<pages.size();i++)collectSearch(pages.get(i),pageTitles.get(i),"",i);
    }

    /**
     * Scans one page once. Rows are recognised by their control, not by a second registry: a switch
     * row contributes its label, a checkbox or button contributes its own text. Group cards carry
     * their display label in {@link SettingsUi#TAG_GROUP}, so every hit can name its category.
     */
    private void collectSearch(View view,String category,String group,int pageIndex){
        if (view == autoPvp && view.getVisibility() != View.VISIBLE) return;
        Object tag=view.getTag(SettingsUi.TAG_GROUP);
        if(tag instanceof String)group=(String)tag;
        Object row=view.getTag(SettingsUi.TAG_SEARCH_ROW);
        if(row instanceof String){registerSearch((String)row,group,category,pageIndex,view);return;}
        if(view instanceof ViewGroup){
            ViewGroup list=(ViewGroup)view;
            if(hasSwitch(list)){
                String label=firstText(list);
                if(label!=null)registerSearch(label,group,category,pageIndex,view);
                return;
            }
            for(int i=0;i<list.getChildCount();i++)collectSearch(list.getChildAt(i),category,group,pageIndex);
        }else if(view instanceof CheckBox){
            registerSearch(((CheckBox)view).getText().toString(),group,category,pageIndex,view);
        }else if(view instanceof Button){
            registerSearch(((Button)view).getText().toString(),group,category,pageIndex,view);
        }
    }

    private static boolean hasSwitch(ViewGroup group){
        for(int i=0;i<group.getChildCount();i++)if(group.getChildAt(i) instanceof Switch)return true;
        return false;
    }

    private static String firstText(ViewGroup group){
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(child instanceof TextView){
                CharSequence text=((TextView)child).getText();
                if(text!=null&&text.length()>0)return text.toString();
            }
        }
        return null;
    }

    private void registerSearch(String raw,String group,String category,int pageIndex,View target){
        String name=SettingsSearch.cleanName(NewFeatures.plain(raw).trim());
        if(name.isEmpty())return;
        String key=pageIndex+"|"+name.toLowerCase(Locale.ROOT);
        if(!searchSeen.add(key))return;
        int id=searchIndex.add(name,group==null?"":group,category,pageIndex);
        while(searchTargets.size()<=id)searchTargets.add(null);
        searchTargets.set(id,target);
    }

    private void renderResults(java.util.List<SettingsSearch.Entry> hits){
        results.removeAllViews();
        if(hits.isEmpty()){
            LinearLayout card=new LinearLayout(ui);card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(SettingsUi.cardBackground(ui));card.setTag(SettingsUi.TAG_CARD,Boolean.TRUE);card.setPadding(dp(16),dp(16),dp(16),dp(12));
            TextView empty=text("No settings found",(int)Theme.TYPE_BODY,ink());empty.setTypeface(Theme.medium());card.addView(empty);
            TextView hint=text("Try a feature or keyword, for example Autoball, cooldown or IV.",(int)Theme.TYPE_META,muted());
            hint.setPadding(0,dp(4),0,dp(10));card.addView(hint);
            Button clear=button("Clear search");clear.setOnClickListener(v->searchField.setText(""));card.addView(clear);
            results.addView(card);
            return;
        }
        TextView count=text(hits.size()==1?"1 setting":hits.size()<=60?hits.size()+" settings":hits.size()+" settings · first 60",(int)Theme.TYPE_MICRO,Theme.faint());
        count.setTypeface(Theme.mono());
        results.addView(count);
        int limit=Math.min(hits.size(),60);
        for(int i=0;i<limit;i++){
            final SettingsSearch.Entry entry=hits.get(i);
            final View target=searchTargets.get(entry.id);
            LinearLayout row=new LinearLayout(ui);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(ui)));
            row.setTag(SettingsUi.TAG_CARD_ROW,Boolean.TRUE);
            row.setClickable(true);row.setFocusable(true);row.setMinimumHeight(dp(SettingsUi.rowMinHeight(ui)));row.setPadding(dp(14),dp(10),dp(10),dp(10));
            LinearLayout texts=new LinearLayout(ui);texts.setOrientation(LinearLayout.VERTICAL);
            TextView name=text(entry.name,(int)Theme.TYPE_BODY,ink());name.setTypeface(Theme.medium());name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);texts.addView(name);
            String meta=entry.group==null||entry.group.isEmpty()?entry.category:entry.group+" · "+entry.category;
            TextView where=text(meta,(int)Theme.TYPE_MICRO,muted());where.setMaxLines(2);where.setLineSpacing(0,1.15f);texts.addView(where);
            row.addView(texts,new LinearLayout.LayoutParams(0,-2,1f));
            SettingsUi.Chevron chevron=new SettingsUi.Chevron(ui);row.addView(chevron,new LinearLayout.LayoutParams(dp(20),dp(20)));
            row.setOnClickListener(v->jumpTo(entry.page,target));
            LinearLayout.LayoutParams rowParams=new LinearLayout.LayoutParams(-1,-2);rowParams.topMargin=i==0?dp(8):dp(6);results.addView(row,rowParams);
        }
    }

    /** Opens the owning page, scrolls the target row to the top of the body and flashes an accent wash. */
    private void jumpTo(int pageIndex,View target){
        open(pageIndex);
        if(target==null)return;
        bodyScroll.post(()->{
            // A match can live in a collapsed group: open it, then measure once layout has settled.
            for(View parent=target;parent!=null&&parent!=body;){
                Object header=parent.getTag(SettingsUi.TAG_SECTION_HEAD);
                if(header instanceof View&&parent.getVisibility()!=View.VISIBLE)((View)header).performClick();
                ViewParent next=parent.getParent();
                parent=next instanceof View?(View)next:null;
            }
            bodyScroll.post(()->reveal(pageIndex,target));
        });
    }

    private void reveal(int pageIndex,View target){
        if(current!=pageIndex||target.getParent()==null)return;
        int y=0;View view=target;
        while(view!=null&&view!=body){
            y+=view.getTop();
            ViewParent parent=view.getParent();
            view=parent instanceof View?(View)parent:null;
        }
        if(view!=body)return;
        bodyScroll.scrollTo(0,Math.max(0,y-dp(16)));
        target.setForeground(SettingsUi.rounded(ui,Theme.accentSoft(),Theme.RADIUS_CONTROL));
        handler.postDelayed(()->target.setForeground(null),900);
    }

    /** Pads the full-screen settings panel inside the status bar, navigation bar, and IME. */
    void applyInsets(WindowInsets insets) {
        if(insets==null)return;
        int top,bottom,left,right;
        if(Build.VERSION.SDK_INT>=30){
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.ime());
            android.graphics.Insets safe=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            top=Math.max(bars.top,safe.top);bottom=Math.max(bars.bottom,safe.bottom);left=Math.max(bars.left,safe.left);right=Math.max(bars.right,safe.right);
        }else{
            top=insets.getSystemWindowInsetTop();bottom=insets.getSystemWindowInsetBottom();
            left=insets.getSystemWindowInsetLeft();right=insets.getSystemWindowInsetRight();
        }
        if(top==0){int id=activity.getResources().getIdentifier("status_bar_height","dimen","android");top=id!=0?activity.getResources().getDimensionPixelSize(id):dp(28);}
        int gutter=dp(SettingsUi.gutter(ui));
        panel.setPadding(gutter+left,dp(8)+top,gutter+right,dp(12)+bottom);
        updateContentWidth();
    }

    void applyTheme(){
        panel.setBackgroundColor(Theme.bg());styleTree(panel);
        if(panel.getVisibility()==View.VISIBLE)syncSystemBars();
        for(TextView head:groupHeads){head.setTextColor(muted());head.setTypeface(Theme.medium());}
        for(TextView c:captions)c.setTextColor(muted());
        if(coords!=null)coords.setTextColor(ink());
        if(speedReadout!=null)speedReadout.setTextColor(accent());
        if(activeTasks!=null){activeTasks.setTextColor(accent());activeTasks.setBackground(SettingsUi.ripple(SettingsUi.accentPill(activity)));}
        if(statsCard!=null)statsCard.applyTheme();
        if (modulePanel != null) modulePanel.resetStyle();
        if(homeStatus!=null)homeStatus.setTextColor(muted());
        if(title!=null)title.setTextColor(ink());
        if(versionLabel!=null)versionLabel.setTextColor(Theme.faint());
        if (discord != null) {
            discord.setTextColor(accent());
            discordInvite.setTextColor(accent());
        }
        for(LinearLayout row:homeRows)row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(ui)));
        if(updateRow!=null){updateRow.setBackground(SettingsUi.ripple(SettingsUi.rounded(ui,Theme.accentSoft(),12)));refreshUpdate();}
        for(RowList rows:rowLists)rows.setDividerDrawable(SettingsUi.hairline(ui));
        for(View grip:quickMenuGrips)grip.invalidate();
        for(MenuIcon icon:quickMenuIcons)icon.invalidate();
        for(TextView name:homeNames){name.setTextColor(ink());name.setTypeface(Theme.medium());}
        for(TextView summary:pageSummaries)summary.setTextColor(muted());
        if(searchBar!=null)searchBar.setBackground(SettingsUi.fieldBackground(ui));
        if(searchField!=null){searchField.setTextColor(ink());searchField.setHintTextColor(Theme.faint());}
        if(homeDot!=null)homeDot.setColor(telemetryColor());
        for(MenuIcon icon:homeIcons)icon.invalidate();
        if(backIcon!=null)backIcon.invalidate();
        if(closeIcon!=null)closeIcon.invalidate();
        if(themeIcon!=null){themeIcon.setContentDescription(Control.darkTheme()?"Switch to light theme":"Switch to dark theme");themeIcon.invalidate();}
    }

    private static int telemetryColor(){
        if(!Control.desiredEnabled())return Theme.faint();
        return Control.engine.enabled?Theme.success():Theme.warn();
    }

    private void showItemSettings(){
        Control.requestItemCatalog();
        LinearLayout form=new LinearLayout(ui);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(16),dp(8),dp(16),dp(8));
        CheckBox enabled=new CheckBox(ui);enabled.setText("Enable automatic item transfer");enabled.setChecked(Control.itemTransferEnabled());form.addView(enabled);
        TextView explanation=new TextView(ui);explanation.setText("Check items to trim and set the maximum to keep. Saving applies to your current bag and future items. A limit of 0 removes all of that item. Unchecked items are kept.");form.addView(explanation);
        java.util.Map<Integer,Integer> limits=new java.util.HashMap<>();java.util.Set<Integer> selected=new java.util.HashSet<>();
        for(String row:Control.itemLimits().split(";"))try{String[] b=row.split(":");limits.put(Integer.parseInt(b[0]),Integer.parseInt(b[1]));}catch(RuntimeException ignored){}
        for(String row:Control.itemRules().split(";"))try{String[] b=row.split(":");int id=Integer.parseInt(b[0]);selected.add(id);limits.put(id,Integer.parseInt(b[1]));}catch(RuntimeException ignored){}
        LinearLayout rows=new LinearLayout(ui);rows.setOrientation(LinearLayout.VERTICAL);form.addView(rows);
        java.util.Map<Integer,CheckBox> boxes=new java.util.LinkedHashMap<>();java.util.Map<Integer,EditText> inputs=new java.util.LinkedHashMap<>();
        Runnable populate=()->{for(String row:Control.itemCatalog().split("\n")){String[] b=row.split("\\|",-1);if(b.length!=3)continue;int id;try{id=Integer.parseInt(b[0]);}catch(NumberFormatException invalid){continue;}if(boxes.containsKey(id)){boxes.get(id).setText(b[1]+" ("+b[2]+" in bag)");continue;}
            LinearLayout line=new LinearLayout(ui);line.setOrientation(LinearLayout.HORIZONTAL);line.setGravity(Gravity.CENTER_VERTICAL);
            CheckBox box=new CheckBox(ui);box.setText(b[1]+" ("+b[2]+" in bag)");box.setChecked(selected.contains(id));line.addView(box,new LinearLayout.LayoutParams(0,-2,1));
            EditText cap=new EditText(dialogContext());cap.setInputType(InputType.TYPE_CLASS_NUMBER);cap.setSingleLine(true);cap.setHint("Max");cap.setText(String.valueOf(limits.containsKey(id)?limits.get(id):100));cap.setContentDescription("Maximum "+b[1]+" to keep");SettingsUi.enabled(cap,enabled.isChecked()&&box.isChecked());box.setOnCheckedChangeListener((button,checked)->SettingsUi.enabled(cap,enabled.isChecked()&&checked));line.addView(cap,new LinearLayout.LayoutParams(dp(80),-2));rows.addView(line);styleTree(line);boxes.put(id,box);inputs.put(id,cap);
        }};populate.run();
        Runnable dependencies=()->{for(java.util.Map.Entry<Integer,CheckBox> entry:boxes.entrySet()){SettingsUi.enabled(entry.getValue(),enabled.isChecked());SettingsUi.enabled(inputs.get(entry.getKey()),enabled.isChecked()&&entry.getValue().isChecked());}};
        enabled.setOnCheckedChangeListener((v,on)->dependencies.run());dependencies.run();
        TextView status=new TextView(ui);status.setText(Control.itemStatus());form.addView(status);
        AlertDialog dialog=Theme.builder(dialogContext()).setTitle("Auto-transfer inventory items").setView(Theme.scrollable(form)).setNegativeButton("Cancel",null).setPositiveButton("Save & apply",null).create();
        final Runnable[] poll=new Runnable[1];poll[0]=()->{if(!dialog.isShowing())return;Control.requestItemCatalog();populate.run();dependencies.run();status.setText(Control.itemStatus());handler.postDelayed(poll[0],1000);};
        itemDialogs.add(dialog);
        dialog.setOnDismissListener(d->{handler.removeCallbacks(poll[0]);itemDialogs.remove(dialog);});dialog.show();Theme.chrome(dialog);styleTree(form);handler.post(poll[0]);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{StringBuilder rules=new StringBuilder(),all=new StringBuilder();for(java.util.Map.Entry<Integer,EditText> e:inputs.entrySet()){int cap;try{cap=Integer.parseInt(e.getValue().getText().toString().trim());if(cap<0||cap>100000)throw new NumberFormatException();}catch(NumberFormatException invalid){e.getValue().setError("Enter 0 to 100000");return;}String rule=e.getKey()+":"+cap+";";all.append(rule);if(boxes.get(e.getKey()).isChecked())rules.append(rule);}
            Control.saveItemRules(enabled.isChecked(),rules.toString(),all.toString());dialog.dismiss();host.refresh();});
    }

    private void editConcealUsernameText(){
        LinearLayout form=new LinearLayout(ui);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(24),dp(8),dp(24),dp(8));
        EditText field=new EditText(dialogContext());field.setSingleLine(true);field.setHint(Control.CONCEAL_USERNAME_DEFAULT);
        field.setText(Control.concealUsernameText());field.setSelectAllOnFocus(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(Control.CONCEAL_USERNAME_MAX_LEN)});
        form.addView(field);
        AlertDialog dialog=Theme.builder(dialogContext()).setTitle("Conceal username as").setView(form)
            .setNeutralButton("Default",(d,w)->{Control.setConcealUsernameText(Control.CONCEAL_USERNAME_DEFAULT);host.refresh();})
            .setNegativeButton("Cancel",null).setPositiveButton("Apply",null).create();
        DialogLifecycle.bind(activity,dialog,null);
        dialog.setOnShowListener(d->{Theme.chrome(dialog);dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String entered=field.getText().toString().trim();
            if(!Control.validConcealUsernameText(entered)){field.setError("Use 1-"+Control.CONCEAL_USERNAME_MAX_LEN+" letters or digits (A-Z, 0-9).");return;}
            Control.setConcealUsernameText(entered);host.refresh();dialog.dismiss();
        });});
        dialog.show();styleTree(form);
    }
    void refresh() {
        Updater.check(activity);
        refreshDiscord();
        if (modulePanel != null && current == modulesPage) modulePanel.refresh();
        if (autoPvp != null && (autoPvp.getVisibility() == View.VISIBLE) != Modules.hasPvp()) {
            autoPvp.setVisibility(Modules.hasPvp() ? View.VISIBLE : View.GONE);
            searchIndex = null;
            if (!searchQuery.isEmpty()) {
                ensureSearchIndex();
                renderResults(searchIndex.find(searchQuery));
            }
        }
        refreshHome();
        darkSwitch.setChecked(Control.darkTheme());
        acrylicSwitch.setChecked(Control.acrylicUi());
        iconsOnlySwitch.setChecked(Control.quickMenuIconsOnly());
        if(!menuRowLimitDragging)menuRowLimit.setProgress(Control.quickMenuRows());
        refreshLocationStatus();
        refreshDiagnostics();
        refreshSummaryVisibility();
        refreshTransfer();
        refreshVgpStatus();
        refreshIncubation();
        refreshVgpOptions();
        refreshBuddy();
        refreshGifts();
        refreshBattles();
        refreshRocket();
        refreshPvp();
        refreshItems();
        refreshQuickCatch();
        refreshLocationOptions();
        refreshThrows();
        skipCutscenesSwitch.setChecked(Control.skipCutscenes());friendEggSwitch.setChecked(Control.friendLevelUpLuckyEgg());concealUsernameSwitch.setChecked(Control.concealUsername());if(bulkTransferSwitch!=null)bulkTransferSwitch.setChecked(Control.bulkTransferSpecials());
        if(concealUsernameValue!=null)set(concealUsernameValue,"Replacement name: "+Control.concealUsernameText());if(concealUsernameValue!=null)concealUsernameValue.setEnabled(Control.concealUsername());
        routeGiftSwitch.setChecked(Control.routeGiftExchange());
        batteryWorldSwitch.setChecked(Control.batteryNoWorld());
        batteryResSwitch.setChecked(Control.batteryLowRes());batteryFpsSwitch.setChecked(Control.batteryFps20());batteryQualitySwitch.setChecked(Control.batteryLowQuality());proximityPocketSwitch.setChecked(Control.proximityPocketMode());
        status(cutsceneStatus,Control.cutsceneSkipStatus());
        refreshHealing();
        refreshSmartBattle();
        refreshDependencies();
    }

    private void refreshDependencies(){
        for(CheckBox box:vgpChoices)SettingsUi.enabled(box,Control.vgpOverlay());
        SettingsUi.enabled(vgpStatusToggle,Control.vgpOverlay());
        SettingsUi.enabled(vgpCooldownStop,Control.vgpOverlay());SettingsUi.enabled(vgpTimer,Control.vgpOverlay());smartRefresh.run();
        refreshTransferDependencies();
        SettingsUi.enabled(incubatorPriority,Control.autoIncubate()&&Control.incubatorAvailable());
        SettingsUi.enabled(giftChoices[2],!GiftBatchSettings.running());
        if (pinPostcardsChoice != null) SettingsUi.enabled(pinPostcardsChoice, !GiftBatchSettings.running());
        SettingsUi.enabled((View)joystickSwitch.getParent(),Control.desiredEnabled());
        if(joystickRadiusRow!=null)SettingsUi.enabled(joystickRadiusRow,Control.desiredEnabled()&&Control.joystickVisible());
        SettingsUi.enabled(mapTap,Control.desiredEnabled()&&Control.quickBallConfigured());
        for(View v:spoofGated)SettingsUi.enabled(v,Control.desiredEnabled());
    }

    private void refreshLocationStatus() {
        if(uiScale!=null)set(uiScale,"Overlay scale: "+Control.uiScalePercent()+"%");
        set(coords,String.format(Locale.US,"%.6f, %.6f",Control.engine.latitude,Control.engine.longitude));
        set(speedReadout,WalkingSpeed.label(Control.engine.speedKmh));
        if(statsCard!=null)statsCard.refresh(false);
        MotionEngine.RouteProgress route=Control.engine.routeProgress();
        locationSwitch.setChecked(Control.desiredEnabled());
        String movement=!Control.desiredEnabled()?"DEVICE LOCATION":Control.engine.enabled ? (Control.engine.walking ? "WALKING" : "ON") : "WAITING FOR ADAPTER";
        if (route.total>1 && route.active) movement=String.format(Locale.US,"ROUTE %d/%d  ·  %.0f m left",route.visited+1,route.total,route.remainingMeters);
        else if (route.total>1 && route.visited==route.total) movement="ON  ·  route complete";
        set(homeStatus,!Control.desiredEnabled()?"Device location":movement);
        if(homeDot!=null)homeDot.setColor(telemetryColor());
        set(state,Control.connection + "\n" + movement + "  ·  coordinate reads " + Control.latitudeReads + "/" + Control.longitudeReads);
        set(steeringStatus,Control.cameraSteeringConfigured() ? Control.cameraSteeringStatus() : "Joystick follows the camera");
    }

    private void refreshDiagnostics() {
        cameraRoot.setVisibility(Control.cameraDiagnosticsConfigured() ? View.VISIBLE : View.GONE);
        status(cameraStatus,Control.cameraDiagnosticStatus());
        set(cameraSample,Control.cameraDiagnosticRunning() ? "Sampling camera..." : "Sample camera (10s)");
        cameraSample.setEnabled(Control.cameraDiagnosticsReady() && !Control.cameraSamplePending());
        interactionRoot.setVisibility(Control.interactionDiagnosticsConfigured() ? View.VISIBLE : View.GONE);
        status(interactionStatus,Control.interactionDiagnosticStatus());
        set(interactionCapture,Control.interactionDiagnosticRunning() ? "Stop capture" : "Capture catch/spin (60s)");
        interactionCapture.setEnabled(Control.interactionDiagnosticRunning() || (Control.interactionDiagnosticsReady() && !Control.interactionTracePending()));
    }

    private void refreshSummaryVisibility() {
        boolean summary = Control.quickSummaryConfigured(), ball = Control.quickBallConfigured();
        for(View root:summaryGated)root.setVisibility(summary ? View.VISIBLE : View.GONE);
        for(View root:ballGated)root.setVisibility(ball ? View.VISIBLE : View.GONE);
        for(TextView note:summaryNotes)note.setVisibility(summary ? View.GONE : View.VISIBLE);
        for(TextView note:ballNotes)note.setVisibility(summary && ball ? View.GONE : View.VISIBLE);
    }

    private void refreshTransferDependencies() {
        for(CheckBox box:transferProtection)SettingsUi.enabled(box,Control.autoTransferEnabled());
        SettingsUi.enabled(transferKeepList,Control.autoTransferEnabled());
        SettingsUi.enabled(keepIv, Control.autoTransferEnabled());
        SettingsUi.enabled(keepLevel, Control.autoTransferEnabled());
        if(transferShinyMinIvRow!=null)SettingsUi.enabled(transferShinyMinIvRow,Control.autoTransferEnabled()&&(Control.transferProtect()&2)!=0);
        SettingsUi.enabled((View)transferOverlaySwitch.getParent(),Control.autoTransferEnabled());
        // Evolve before transferring needs the auto-transfer master; its options need the feature on, and
        // the selected-species list only matters in "Selected species only" mode.
        SettingsUi.enabled((View)evolveTransferSwitch.getParent(),Control.autoTransferEnabled());
        boolean evolveOn=Control.autoTransferEnabled()&&Control.evolveTransferEnabled();
        SettingsUi.enabled(evolveTransferStages,evolveOn);
        SettingsUi.enabled(evolveTransferMaxCandy,evolveOn);
        SettingsUi.enabled(evolveTransferMode,evolveOn);
        SettingsUi.enabled(evolveTransferList,evolveOn&&Control.evolveTransferMode()==1);
    }

    private void refreshTransfer() {
        status(quickSummaryStatus,Control.quickSummaryStatus());
        autoTransferSwitch.setChecked(Control.autoTransferEnabled());
        keepIv.refreshValue();
        keepLevel.refreshValue();
        showShinyMinIv(false);
        for(int i=0;i<transferProtection.length;i++)transferProtection[i].setChecked((Control.transferProtect()&(1<<i))!=0);
        for(int i=0;i<3;i++){pvpKeep[i].setChecked(Control.pvpKeep(i));set(pvpRank[i],"Top "+Control.pvpRank(i));pvpRank[i].setEnabled(Control.pvpKeep(i));}
        if(transferKeepList!=null){String kept=Control.transferKeepSpecies();int n=kept.isEmpty()?0:kept.split(",").length;set(transferKeepList,n>0?"Custom keep list ("+n+")":"Custom keep list");}
        if(transferOverlaySwitch!=null){transferOverlaySwitch.setChecked(Control.transferOverlayEnabled());transferOverlaySwitch.setEnabled(Control.autoTransferEnabled());transferOverlaySwitch.setAlpha(1f);}
        if(evolveTransferSwitch!=null)evolveTransferSwitch.setChecked(Control.evolveTransferEnabled());
        set(evolveTransferStages,"Evolve: "+(Control.evolveTransferStages()==2?"all available stages":"once"));
        set(evolveTransferMaxCandy,"Max candy per evolution: "+(Control.evolveTransferMaxCandy()==0?"no limit":String.valueOf(Control.evolveTransferMaxCandy())));
        int mode = Control.evolveTransferMode();
        set(evolveTransferMode, "Applies to: " + (mode == 1 ? "selected species only" : mode == 2 ? "new Pokédex entries only" : "current transfer rules"));
        set(evolveTransferHint, mode == 1 ? "Unlisted species are kept. Keep rules still apply."
            : mode == 2 ? "Registered species follow your transfer rules. If the Pokédex is unavailable, the catch is kept."
            : "Uses candy for new catches only. Keep rules still apply.");
        if(evolveTransferList!=null){String sel=Control.evolveTransferSpecies();int n=sel.isEmpty()?0:sel.split(",").length;set(evolveTransferList,n>0?"Selected species ("+n+")":"Selected species");}
        status(transferStatus,Control.transferStatus());
    }

    private void refreshVgpStatus() {
        vgpSwitch.setChecked(Control.vgpOverlay());status(vgpStatus,Control.vgpStatus());
    }

    private void refreshIncubation() {
        incubatorSwitch.setChecked(Control.autoIncubate());
        incubatorSwitch.setEnabled(Control.incubatorAvailable());
        set(incubatorPriority,"Priority: " + (Control.incubateLongest() ? "longest" : "shortest") + " distance");
        status(incubatorStatus,Control.autoIncubate() ? Control.incubatorStatus() : "Off");
        if (eggPreviewSwitch != null) eggPreviewSwitch.setChecked(Control.eggPreview());
        status(eggPreviewStatus, Control.eggPreviewStatus());
    }

    private void refreshVgpOptions() {
        for(int i=0;i<vgpChoices.length;i++)vgpChoices[i].setChecked((Control.vgpOptionsSetting()&(1<<i))!=0);
        vgpStatusToggle.setChecked(Control.vgpStatusOverlay());
        vgpCooldownStop.setChecked(Control.vgpStopOnCooldown());
        if(vgpTimer!=null)NewFeatures.setLabel(vgpTimer,timerLabel());
    }

    private void refreshBuddy() {buddyRefresh.run();status(buddyStatus,BuddyEmotionSettings.status());}

    private void refreshGifts() {
        for(int i=0;i<3;i++)giftChoices[i].setChecked((Control.giftOptions()&(1<<i))!=0);
        if (pinPostcardsChoice != null) pinPostcardsChoice.setChecked(GiftBatchSettings.pinPostcardsDefault());
        status(giftStatus,Control.giftStatus());
    }

    private void refreshBattles() {
        for(int i=0;i<10;i++)battleChoices[i].setChecked((Control.battleOptionsSetting()&(1<<i))!=0);status(battleStatus,Control.battleStatus());
        gymRepeatSwitch.setChecked(Control.gymRepeatSetting());
        raidPremiumSwitch.setChecked(Control.raidPremiumCatch());
    }

    private void refreshRocket() {
        for(int i=0;i<3;i++)rocketChoices[i].setChecked((Control.rocketOptionsSetting()&(1<<i))!=0);status(rocketStatus,Control.rocketStatus());
    }

    private void refreshPvp() {
        pvpQuickChoice.setChecked(Control.pvpOptionsSetting()!=0);status(pvpStatus,Control.pvpStatus());
    }

    private void refreshItems() {
        set(itemSettings,"Auto-transfer items: "+(Control.itemTransferEnabled()?"ON":"OFF"));status(itemStatus,Control.itemStatus());
    }

    private void refreshQuickCatch() {
        berrySwitch.setChecked(Control.encounterBerryEnabled());
        pinapSwitch.setChecked(Control.pinapGuaranteedCatches());
        scatterbugSwitch.setChecked(Control.scatterbugPinap());
        set(berryPriority,"Berry priority: "+BerryPriorityPicker.summary());
        berryPicker.refresh();
        quickSpinSwitch.setChecked(Control.quickSpinEnabled());radiusSpinSwitch.setChecked(Control.radiusSpin());showRewardsSwitch.setChecked(Control.showRewards());status(quickSpinStatus,Control.quickSpinStatus());
        luckyEggSwitch.setChecked(Control.autoLuckyEgg());starPieceSwitch.setChecked(Control.autoStarPiece());
        set(quickSummaryLabel,Control.quickSummaryAutoDismiss() ? "Quick catch" : "Faster catch summary");
        quickSummarySwitch.setChecked(Control.quickSummaryEnabled());
        quickSummarySwitch.setEnabled(Control.quickSummaryConfigured());
        catchPreviewSwitch.setChecked(Control.catchPreview());
        catchPreviewSwitch.setEnabled(Control.quickBallConfigured());
        status(quickBallStatus,Control.quickBallStatus());
    }

    private static int scaledDefaultJoystickRadius(){
        return Math.round(Control.JOYSTICK_RADIUS_DEFAULT*Control.uiScalePercent()/100f);
    }
    private static int displayedJoystickRadius(){
        if(!Control.joystickScalesWithUi())return Control.joystickRadius();
        return Math.max(Control.JOYSTICK_RADIUS_MIN,Math.min(Control.JOYSTICK_RADIUS_MAX,scaledDefaultJoystickRadius()));
    }
    private static String joystickRadiusLabel(){
        return Control.joystickScalesWithUi()?"Overlay scale ("+scaledDefaultJoystickRadius()+" dp)":Control.joystickRadius()+" dp";
    }
    private void refreshLocationOptions() {
        for(int i=0;i<quickMenuChoices.length;i++){
            int bit=1<<i;
            quickMenuChoices[i].setChecked(Control.quickMenuVisible(bit));
            QuickMenu.updateIconState(bit,quickMenuIcons[i]);
        }
        if(!quickMenuDrag.dragging())arrangeQuickMenuList();
        if(joystickRadiusSlider!=null&&!joystickRadiusDragging){
            int progress=displayedJoystickRadius()-Control.JOYSTICK_RADIUS_MIN;
            if(joystickRadiusSlider.getProgress()!=progress)joystickRadiusSlider.setProgress(progress);
            set(joystickRadiusValue,joystickRadiusLabel());
            if(joystickScaleCheck!=null)joystickScaleCheck.setChecked(Control.joystickScalesWithUi());
        }
        idleWalkSwitch.setChecked(Control.idleWalking());idleWalkSwitch.setEnabled(Control.desiredEnabled());idleWalkSwitch.setAlpha(Control.desiredEnabled()?1f:.45f);
        set(mapTap,"Game map tap: "+new String[]{"Do nothing","Walk","Teleport","Walk / double tap teleport"}[Control.mapTapMode()]);
        mapTap.setEnabled(Control.quickBallConfigured());
        spawnSwitch.setChecked(Control.spawnBooster());spawnSwitch.setEnabled(Control.spawnAllowed());status(spawnStatus,Control.spawnStatus());
        localTimeSwitch.setChecked(Control.localTimeOverlay());
        skipTeleportSwitch.setChecked(Control.skipTeleportConfirm());
        encounterCounterSwitch.setChecked(Control.encounterCounter());encounterOverlaySwitch.setChecked(Control.encounterOverlay());
        SettingsUi.enabled(encounterOverlaySwitch,Control.encounterCounter());
        if(current<0)set(title,EncounterCounter.title());
    }

    // Indexed by IV mode: 0 off, 1 level and attack/defense/stamina, 2 level and percent, 3 all three.
    private static String storageIvLabel(){return "Pokémon storage list: "+IV_MODES[Control.storageIvMode()];}
    private static final String[] IV_MODES={"Off","Lv · 15/14/12","Lv · IV","Lv · IV · 15/14/12","Lv · IV · 15/14/12 · PvP"};

    private void refreshThrows() {
        set(throwGrade,"Throw rating: "+new String[]{"OFF","Nice","Great","Excellent"}[Control.throwRating()]);
        throwGrade.setEnabled(Control.quickBallConfigured()&&Control.throwVariety()==0);
        set(throwVariety,"Throw variety: "+Control.THROW_VARIETY_LABELS[Control.throwVariety()]);
        throwVariety.setEnabled(Control.quickBallConfigured());
        curveSwitch.setChecked(Control.throwCurve());curveSwitch.setEnabled(Control.quickBallConfigured());
        alwaysHitSwitch.setChecked(Control.throwAlwaysHit());alwaysHitSwitch.setEnabled(Control.throwAlwaysHitReady() || Control.throwAlwaysHit());
        arSwitch.setChecked(Control.throwAr());arSwitch.setEnabled(Control.throwArReady());
        blockNonShinySwitch.setChecked(Control.blockNonShiny());
        catchChanceSwitch.setChecked(Control.catchChanceShown());autoBallSwitch.setChecked(Control.autoBall());
        set(autoBallTarget,"Autoball threshold: "+Control.autoBallTarget()+"%");autoBallTarget.setEnabled(Control.autoBall());
        autoThrowSwitch.setChecked(Control.autoThrow());
        autoThrowMapSwitch.setChecked(Control.autoThrowOnMap());
        autoThrowMapSwitch.setEnabled(Control.autoThrow());
        set(areaCatch,areaCatchLabel());areaCatch.setEnabled(Control.autoThrow()&&Control.autoThrowOnMap());
        set(ivCatchMode,"Encounter: "+IV_MODES[Control.ivCatchMode()]);ivCatchMode.setEnabled(Control.quickBallConfigured());
        set(ivOwnedMode,"Pokémon stats screen: "+IV_MODES[Control.ivOwnedMode()]);ivOwnedMode.setEnabled(Control.quickBallConfigured());
        set(storageIv,storageIvLabel());
        String ivText=Control.ivDisplayStatus(), storageText=Control.storageIvStatus();
        status(ivStatus,ivText.isEmpty()?storageText:storageText.isEmpty()?ivText:ivText+"\n"+storageText);
    }
}
