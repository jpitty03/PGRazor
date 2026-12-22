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
        /** Open the coordinates & speed editor (tied to engine/joystick state Pad owns). */
        void editLocation();
        void overlayPositions();
    }

    private final Activity activity;
    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final java.util.List<AlertDialog> itemDialogs = new java.util.ArrayList<>();
    private final LinearLayout panel, content, body, home, results;
    private final ScrollView bodyScroll;
    private TextView coords, speedReadout, homeStatus;
    private View closeIcon, themeIcon, backIcon;
    private TextView title, versionLabel;
    private SettingsUi.Dot homeDot;
    private LinearLayout updateRow;
    private TextView updateTitle, updateDetail;
    private Switch darkSwitch;
    // Settings search: the index is built once on first use, after every page has painted its labels.
    private SettingsSearch searchIndex;
    private final java.util.List<View> searchTargets=new java.util.ArrayList<>();
    private final java.util.HashSet<String> searchSeen=new java.util.HashSet<>();
    private final java.util.Set<Integer> searchOpens=new java.util.HashSet<>();
    /** Search results that are not a settings row: a tap runs this. */
    private final java.util.Map<Integer,Runnable> searchActions=new java.util.HashMap<>();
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
    /** Icon views that only need a redraw on a theme switch, each page's colour and icon, and its card at the top. */
    private final java.util.List<View> tiles=new java.util.ArrayList<>();
    private final java.util.List<Hue> pageHues=new java.util.ArrayList<>();
    private final java.util.List<String> pageIcons=new java.util.ArrayList<>();
    private final java.util.List<View> heroes=new java.util.ArrayList<>();
    private final java.util.List<TextView> heroCounts=new java.util.ArrayList<>();
    private int[] pageCounts={};
    /** The colour of the page that is being built. */
    private Hue hue=Hue.APP;
    private HomeList homeTarget;
    private int current=-1, homeScroll;
    private Switch incubatorSwitch, eggPreviewSwitch;
    private Button incubatorPriority;
    private Button uiScale;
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
    // Transfer keep-IV cutoff: a slider and a number field that mirror each other.
    private LinearLayout transferKeepIvRow;
    private SeekBar transferKeepIvSlider;
    private EditText transferKeepIvField;
    private boolean transferKeepIvDragging;
    private LinearLayout transferKeepLevelRow;
    private EditText transferKeepLevelField;
    // Joystick radius slider.
    private LinearLayout joystickRadiusRow;
    private SeekBar joystickRadiusSlider;
    private TextView joystickRadiusValue;
    private CheckBox joystickScaleCheck;
    private boolean joystickRadiusDragging;
    private BerryPriorityPicker berryPicker;
    private TextView quickSummaryLabel, vgpStatus, cutsceneStatus, healStatus, smartBattleStatus;
    private Switch healSwitch, healReviveSwitch, smartBattleSwitch, gymRepeatSwitch;
    private Button healWhen, healThreshold, healItems;
    private final CheckBox[] vgpChoices=new CheckBox[4];
    private CheckBox vgpStatusToggle, vgpCooldownStop;
    private TextView vgpTimer;
    private static String timerLabel(){int m=Control.vgpTimerMinutes();return "Auto-off timer: "+(m==0?"Off":m<60||m%60!=0?m+" min":m/60+" h");}
    // Status / caption lines (muted, readiness driven).
    private TextView state, steeringStatus, placeStatus, spawnStatus, quickSummaryStatus, transferStatus, quickSpinStatus,
        buddyStatus, giftStatus, itemStatus, rocketStatus, battleStatus, quickBallStatus, ivStatus, cameraStatus, interactionStatus;
    // Multi-option groups keep checkboxes / radios.
    private final CheckBox[] transferProtection=new CheckBox[13];
    private final Switch[] pvpKeep=new Switch[3];
    private final Button[] pvpRank=new Button[3];
    private final CheckBox[] giftChoices=new CheckBox[3];
    private CheckBox pinPostcardsChoice;
    private final CheckBox[] quickMenuChoices=new CheckBox[QuickMenu.CUSTOMIZABLE.length];
    private final View[] quickMenuRows=new View[QuickMenu.CUSTOMIZABLE.length];
    private final java.util.List<View> quickMenuGrips=new java.util.ArrayList<>();
    private LinearLayout quickMenuList;
    private DragReorder quickMenuDrag;
    private final CheckBox[] rocketChoices=new CheckBox[3];
    private final CheckBox[] battleChoices=new CheckBox[10];
    private Runnable buddyRefresh=()->{},smartRefresh=()->{};
    // Groups gated by backend readiness (catch-summary support, ball-animation support), refreshed without
    // recreation, and the per-page notes shown while some of them are hidden.
    private final java.util.List<View> summaryGated=new java.util.ArrayList<>(), ballGated=new java.util.ArrayList<>(), spoofGated=new java.util.ArrayList<>();
    private final java.util.List<TextView> summaryNotes=new java.util.ArrayList<>(), ballNotes=new java.util.ArrayList<>();
    private LinearLayout cameraRoot, interactionRoot;
    private final java.util.List<TextView> captions=new java.util.ArrayList<>();

    private int dp(float x){return SettingsUi.dp(activity,x);}
    private int ink(){return Theme.ink();}
    private int muted(){return Theme.muted();}
    private int accent(){return Theme.accent();}
    private GradientDrawable rounded(int color,int radius){return SettingsUi.rounded(activity,color,radius);}
    private void styleTree(View view){SettingsUi.styleTree(activity,view);}
    private Context dialogContext(){return Theme.wrap(activity);}
    private TextView text(String label,int size,int color){return SettingsUi.text(activity,label,size,color);}
    private Button button(String label){return SettingsUi.button(activity,label);}

    /** Compares before setting, so a 100 ms refresh tick does no text work and allocates nothing. */
    private static void set(TextView view,String value){
        if(view==null)return;
        String text=value==null?"":value;
        if(!text.contentEquals(NewFeatures.plain(view.getText().toString())))SettingsUi.setLabel(view,text);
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
        RowList(){super(activity);rowLists.add(this);setOrientation(VERTICAL);setShowDividers(SHOW_DIVIDER_MIDDLE);setDividerDrawable(SettingsUi.hairline(activity));setDividerPadding(dp(12));}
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
        HomeList(){super(activity);}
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
        LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);
        TextView head=text(label,(int)Theme.TYPE_SECTION,Theme.hue(hue));head.setTypeface(Theme.medium());head.setTag(SettingsUi.TAG_TINT,hue);
        LinearLayout.LayoutParams headParams=new LinearLayout.LayoutParams(-1,-2);headParams.topMargin=dp(20);headParams.bottomMargin=dp(8);headParams.leftMargin=dp(2);
        root.addView(head,headParams);
        LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);card.setBackground(SettingsUi.cardBackground(activity));card.setPadding(dp(4),dp(2),dp(4),dp(2));card.setTag(SettingsUi.TAG_CARD,Boolean.TRUE);
        RowList rows=new RowList();rows.setTag(SettingsUi.TAG_GROUP,label);card.addView(rows);
        root.addView(card);owner.addView(root);
        return rows;
    }
    private LinearLayout plain(LinearLayout owner){LinearLayout v=new LinearLayout(activity);v.setOrientation(LinearLayout.VERTICAL);owner.addView(v);return v;}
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
    private LinearLayout section(LinearLayout owner,String icon,String label,boolean open){
        LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);card.setBackground(SettingsUi.cardBackground(activity));card.setTag(SettingsUi.TAG_CARD,Boolean.TRUE);
        LinearLayout head=new LinearLayout(activity);head.setOrientation(LinearLayout.HORIZONTAL);head.setGravity(Gravity.CENTER_VERTICAL);head.setMinimumHeight(dp(SettingsUi.rowMinHeight(activity)));head.setPadding(dp(14),dp(10),dp(10),dp(10));
        LinearLayout.LayoutParams tileParams=new LinearLayout.LayoutParams(dp(34),dp(34));tileParams.rightMargin=dp(12);head.addView(tile(new IconTile(activity,icon,hue,34)),tileParams);
        TextView title=text(label,(int)Theme.TYPE_SECTION,ink());title.setTypeface(Theme.medium());title.setLineSpacing(0,1.2f);title.setMaxLines(2);head.addView(title,new LinearLayout.LayoutParams(0,-2,1f));
        SettingsUi.Chevron chev=new SettingsUi.Chevron(activity);chev.open=open;head.addView(chev,new LinearLayout.LayoutParams(dp(24),dp(24)));
        RowList rows=new RowList();rows.setVisibility(open?View.VISIBLE:View.GONE);rows.setPadding(dp(4),0,dp(4),dp(4));
        rows.setTag(SettingsUi.TAG_SECTION_HEAD,head);rows.setTag(SettingsUi.TAG_GROUP,label);
        head.setOnClickListener(v->{boolean o=rows.getVisibility()!=View.VISIBLE;rows.setVisibility(o?View.VISIBLE:View.GONE);chev.open=o;chev.invalidate();});
        card.addView(head);card.addView(rows);
        LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(-1,-2);cardParams.topMargin=dp(20);
        if(owner!=null)owner.addView(card,cardParams);
        return rows;
    }

    private Switch switchRow(LinearLayout owner,String label){
        LinearLayout r=new LinearLayout(activity);r.setOrientation(LinearLayout.HORIZONTAL);r.setGravity(Gravity.CENTER_VERTICAL);r.setMinimumHeight(dp(SettingsUi.rowMinHeight(activity)));r.setPadding(dp(10),dp(4),dp(6),dp(4));
        TextView t=text(label,(int)Theme.TYPE_BODY,ink());t.setLineSpacing(0,1.2f);t.setMaxLines(2);t.setPadding(0,0,dp(8),0);r.addView(t,new LinearLayout.LayoutParams(0,-2,1f));
        Switch sw=new Switch(activity);sw.setContentDescription(label);sw.setClickable(true);r.addView(sw,new LinearLayout.LayoutParams(-2,-2));
        owner.addView(r);return sw;
    }
    private TextView caption(LinearLayout owner,String s){
        TextView t=SettingsUi.note(activity,s);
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

    private View tile(IconTile tile){View v=IconTile.view(activity,tile);tiles.add(v);return v;}
    private android.graphics.drawable.Drawable heroBackground(Hue of){return SettingsUi.rounded(activity,Theme.hueSoft(of),Theme.RADIUS_CARD);}

    /**
     * Adds a category: a home row with its badge, what it is for and what is on, and the page it
     * opens. Content is built directly into the returned page container.
     */
    private LinearLayout page(String icon,Hue pageHue,String label,String about){
        final int index=pages.size();hue=pageHue;
        LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(68));
        row.setPadding(dp(14),dp(10),dp(10),dp(10));row.setClickable(true);row.setFocusable(true);
        row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(activity)));
        row.addView(tile(new IconTile(activity,icon,pageHue,40).round()),new LinearLayout.LayoutParams(dp(40),dp(40)));
        LinearLayout texts=new LinearLayout(activity);texts.setOrientation(LinearLayout.VERTICAL);texts.setPadding(dp(14),0,0,0);
        TextView name=text(label,(int)Theme.TYPE_SECTION,ink());name.setTypeface(Theme.medium());name.setLineSpacing(0,1.2f);name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);texts.addView(name);
        TextView what=text(about,(int)Theme.TYPE_META,muted());what.setLineSpacing(0,1.25f);what.setMaxLines(2);texts.addView(what);captions.add(what);
        TextView summary=text("",(int)Theme.TYPE_MICRO,Theme.hue(pageHue));summary.setTypeface(Theme.medium());summary.setSingleLine(true);summary.setEllipsize(android.text.TextUtils.TruncateAt.END);summary.setTag(SettingsUi.TAG_TINT,pageHue);
        LinearLayout.LayoutParams summaryParams=new LinearLayout.LayoutParams(-1,-2);summaryParams.topMargin=dp(4);texts.addView(summary,summaryParams);
        row.addView(texts,new LinearLayout.LayoutParams(0,-2,1f));
        SettingsUi.Chevron chevron=new SettingsUi.Chevron(activity);row.addView(chevron,new LinearLayout.LayoutParams(dp(24),dp(24)));
        LinearLayout.LayoutParams rowParams=new LinearLayout.LayoutParams(-1,-2);(homeTarget==null?home:homeTarget).addView(row,rowParams);
        row.setOnClickListener(v->open(index));
        LinearLayout content=new LinearLayout(activity);content.setOrientation(LinearLayout.VERTICAL);content.setVisibility(View.GONE);content.setPadding(0,0,0,dp(24));body.addView(content);
        LinearLayout hero=new LinearLayout(activity);hero.setGravity(Gravity.CENTER_VERTICAL);hero.setPadding(dp(16),dp(14),dp(16),dp(14));hero.setBackground(heroBackground(pageHue));
        hero.addView(tile(new IconTile(activity,icon,pageHue,42).round().solid()),new LinearLayout.LayoutParams(dp(42),dp(42)));
        LinearLayout heroTexts=new LinearLayout(activity);heroTexts.setOrientation(LinearLayout.VERTICAL);heroTexts.setPadding(dp(14),0,0,0);
        TextView heroAbout=text(about,(int)Theme.TYPE_BODY,ink());heroAbout.setLineSpacing(0,1.25f);heroTexts.addView(heroAbout);
        TextView heroCount=text("",(int)Theme.TYPE_META,Theme.hue(pageHue));heroCount.setTypeface(Theme.medium());heroCount.setTag(SettingsUi.TAG_TINT,pageHue);heroTexts.addView(heroCount);
        hero.addView(heroTexts,new LinearLayout.LayoutParams(0,-2,1f));content.addView(hero);
        pages.add(content);pageTitles.add(label);homeRows.add(row);homeNames.add(name);pageSummaries.add(summary);
        pageHues.add(pageHue);pageIcons.add(icon);heroes.add(hero);heroCounts.add(heroCount);
        return content;
    }
    /** Icons, explanations and pills for the rows of every page, and how many each page has. */
    private void decorateRows(){
        pageCounts=new int[pages.size()];
        for(int i=0;i<pages.size();i++){
            int n=i==AUTOMATIONS?SettingRows.decorateTasks(activity,pages.get(i),pageIcons.get(i),pageHues.get(i)):SettingRows.decorate(activity,pages.get(i),pageIcons.get(i),pageHues.get(i));
            if(i==APP)n-=quickMenuChoices.length+RailSettings.COUNT; // Menu entries are a list to arrange, not settings.
            pageCounts[i]=n;heroCounts.get(i).setText(n+(i==AUTOMATIONS?" tasks":" settings"));
        }
    }
    static final int MOVE=0,CATCH=1,KEEP=2,EXPLORE=3,BATTLE=4,SOCIAL=5,AUTOPILOT=6,AUTOMATIONS=7,APP=8;
    /** Puts the "NEW" chip on each new row and on the collapsible card holding it. Home stays quiet: most pages have one. */
    private void markNew(){
        for(View page:pages)markNew(page);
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
        results.setVisibility(View.GONE);
        home.setVisibility(index<0?View.VISIBLE:View.GONE);
        for(int i=0;i<pages.size();i++)pages.get(i).setVisibility(i==index?View.VISIBLE:View.GONE);
        searchBar.setVisibility(index<0?View.VISIBLE:View.GONE);
        set(title,index<0?"PGRazor":pageTitles.get(index));
        backIcon.setVisibility(index<0?View.GONE:View.VISIBLE);
        // The theme toggle and version make room for the longer page titles; theme is also under App.
        themeIcon.setVisibility(index<0?View.VISIBLE:View.GONE);versionLabel.setVisibility(index<0&&!shortWindow?View.VISIBLE:View.GONE);
        final int y=index<0?homeScroll:0;bodyScroll.post(()->bodyScroll.scrollTo(0,y));
    }

    SettingsPanel(Activity activity, Host host) {
        this.activity = activity; this.host = host;
        android.content.res.Configuration config=activity.getResources().getConfiguration();
        // Short windows (a phone in landscape) keep only the controls that navigate; version and
        // the community footer move out of the way so the scrolling body keeps a usable viewport.
        shortWindow=config.screenHeightDp>0&&config.screenHeightDp<480;
        int gutter=dp(SettingsUi.gutter(activity));
        panel = new LinearLayout(activity); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(gutter, dp(8), gutter, dp(12));
        panel.setBackgroundColor(Theme.bg());
        content = new LinearLayout(activity); content.setOrientation(LinearLayout.VERTICAL);
        panel.addView(content,new LinearLayout.LayoutParams(-1,-1));
        // Full-screen settings header: back (on a category page), title, theme and close controls.
        LinearLayout header = new LinearLayout(activity); header.setOrientation(LinearLayout.HORIZONTAL); header.setGravity(Gravity.CENTER_VERTICAL); header.setMinimumHeight(dp(56));
        backIcon = new BackIcon(activity); backIcon.setVisibility(View.GONE); header.addView(backIcon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        backIcon.setOnClickListener(v -> open(-1));
        // Title and version stack so the title keeps its width on small phones.
        LinearLayout titles = new LinearLayout(activity); titles.setOrientation(LinearLayout.VERTICAL); titles.setGravity(Gravity.CENTER_VERTICAL);
        title = text("PGRazor", (int)Theme.TYPE_TITLE, ink()); title.setTypeface(Theme.medium()); title.setPadding(dp(4), 0, 0, 0);
        title.setMaxLines(2); title.setEllipsize(android.text.TextUtils.TruncateAt.END); title.setGravity(Gravity.CENTER_VERTICAL);
        titles.addView(title, new LinearLayout.LayoutParams(-1, -2));
        versionLabel = text(versionText(), (int)Theme.TYPE_MICRO, Theme.faint());
        versionLabel.setTypeface(Theme.mono());
        versionLabel.setSingleLine(true); versionLabel.setGravity(Gravity.CENTER_VERTICAL);
        versionLabel.setPadding(dp(4), dp(1), dp(6), 0);
        versionLabel.setContentDescription("PGRazor version " + BuildVersion.NAME);
        captions.add(versionLabel);
        titles.addView(versionLabel, new LinearLayout.LayoutParams(-2, -2));
        if(shortWindow)versionLabel.setVisibility(View.GONE);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        themeIcon = new ThemeIcon(activity); header.addView(themeIcon,new LinearLayout.LayoutParams(dp(42),dp(42)));
        themeIcon.setOnClickListener(v -> {Control.setDarkTheme(!Control.darkTheme());host.applyTheme();});
        closeIcon = new CloseIcon(activity); header.addView(closeIcon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        content.addView(header);

        // Search sits at the top of Settings, above the scrolling body, so it is always one tap away.
        searchBar = new LinearLayout(activity); searchBar.setOrientation(LinearLayout.HORIZONTAL); searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackground(SettingsUi.fieldBackground(activity)); searchBar.setMinimumHeight(dp(42)); searchBar.setPadding(dp(12),0,dp(2),0);
        SettingsUi.SearchGlyph glass = new SettingsUi.SearchGlyph(activity);
        LinearLayout.LayoutParams glassParams=new LinearLayout.LayoutParams(dp(18),dp(18));glassParams.rightMargin=dp(10);searchBar.addView(glass,glassParams);
        searchField = new EditText(activity);
        searchField.setTag(SettingsUi.TAG_PLAIN_FIELD,Boolean.TRUE);
        searchField.setBackground(null);
        searchField.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Theme.TYPE_BODY); searchField.setTextColor(ink()); searchField.setHintTextColor(Theme.faint());
        searchField.setIncludeFontPadding(false); searchField.setGravity(Gravity.CENTER_VERTICAL);
        searchField.setHint("Search settings"); searchField.setSingleLine(true); searchField.setPadding(0,dp(8),0,dp(8)); searchField.setMinHeight(dp(42));
        searchField.setInputType(InputType.TYPE_CLASS_TEXT);
        searchField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchField.setContentDescription("Search settings by name, description or category");
        searchBar.addView(searchField,new LinearLayout.LayoutParams(0,-2,1f));
        clearSearch = new SettingsUi.ClearGlyph(activity); clearSearch.setVisibility(View.GONE);
        searchBar.addView(clearSearch,new LinearLayout.LayoutParams(dp(42),dp(42)));
        clearSearch.setOnClickListener(v -> searchField.setText(""));
        searchField.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(android.text.Editable s){if(!suppressSearch)applySearch(s.toString());}
        });
        LinearLayout.LayoutParams searchParams=new LinearLayout.LayoutParams(-1,-2);searchParams.bottomMargin=dp(12);content.addView(searchBar,searchParams);

        body = new LinearLayout(activity); body.setOrientation(LinearLayout.VERTICAL);
        bodyScroll = new ScrollView(activity); bodyScroll.setFillViewport(false); bodyScroll.setVerticalScrollBarEnabled(false);
        bodyScroll.addView(body, new ScrollView.LayoutParams(-1,-2));
        content.addView(bodyScroll, new LinearLayout.LayoutParams(-1,0,1));

        // Home screen: the live telemetry card, then grouped category cards.
        home = new LinearLayout(activity); home.setOrientation(LinearLayout.VERTICAL); body.addView(home);
        buildUpdateRow();
        buildTelemetryCard();
        homeTarget=homeGroup("While you play");
        buildLocationPage();
        buildCatchingPage();
        buildPokemonPage();
        buildExplorePage();
        buildBattlesPage();
        buildSocialPage();
        homeTarget=homeGroup("Plays for you");
        buildGoPlusPage();
        buildAutomationPage();
        homeTarget=homeGroup("PGRazor");
        buildAppPage();   // last: its Diagnostics group collects status lines created by the pages above
        homeTarget=null;
        markNew();
        decorateRows();
        results = new LinearLayout(activity); results.setOrientation(LinearLayout.VERTICAL); results.setVisibility(View.GONE); body.addView(results);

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
        int extra=Math.max(0,(width-dp(SettingsUi.contentMaxDp(activity)))/2);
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
        LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(SettingsUi.cardBackground(activity));card.setTag(SettingsUi.TAG_CARD,Boolean.TRUE);card.setPadding(dp(14),dp(12),dp(14),dp(12));
        LinearLayout top=new LinearLayout(activity);top.setOrientation(LinearLayout.HORIZONTAL);top.setGravity(Gravity.CENTER_VERTICAL);
        homeDot=new SettingsUi.Dot(activity,Theme.success());top.addView(homeDot,new LinearLayout.LayoutParams(dp(8),dp(8)));
        homeStatus=text("Starting",(int)Theme.TYPE_META,muted());homeStatus.setSingleLine(true);homeStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams statusParams=new LinearLayout.LayoutParams(0,-2,1f);statusParams.leftMargin=dp(8);top.addView(homeStatus,statusParams);
        speedReadout=text("0.0 km/h",(int)Theme.TYPE_META,accent());speedReadout.setTypeface(Theme.mono());top.addView(speedReadout);
        card.addView(top);
        coords=text(String.format(Locale.US,"%.6f, %.6f",Control.engine.latitude,Control.engine.longitude),(int)Theme.TYPE_META,ink());coords.setTypeface(Theme.mono());coords.setLineSpacing(0,1.15f);coords.setMaxLines(2);coords.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams coordsParams=new LinearLayout.LayoutParams(-1,-2);coordsParams.topMargin=dp(8);card.addView(coords,coordsParams);
        home.addView(card);
        statsCard=new SessionStatsCard(activity);
        LinearLayout.LayoutParams statsParams=new LinearLayout.LayoutParams(-1,-2);statsParams.topMargin=dp(10);
        home.addView(statsCard.view(),statsParams);
    }

    private void buildLocationPage() {
        LinearLayout loc = page("pin", Hue.MOVE, "Move & map", "Where you are and how you get around.");
        LinearLayout core = group(loc, "Location & movement");
        locationSwitch=switchRow(core,"Location spoofing");locationSwitch.setChecked(Control.desiredEnabled());
        locationSwitch.setOnCheckedChangeListener((v,checked)->{if(checked==Control.desiredEnabled())return;host.releaseJoystick(true);if(!checked)stopTravelAutomation();Control.setLocationSpoofing(checked);host.refresh();});
        placeStatus = caption(core, "");placeStatus.setVisibility(View.GONE);
        steeringStatus = caption(core, "Joystick follows the camera");
        travel(core, "Coordinates & speed", host::editLocation);
        launch(core, "World map", host::openMap);
        joystickSwitch = switchRow(core, "Show joystick"); joystickSwitch.setChecked(Control.joystickVisible());
        joystickSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.joystickVisible())return; host.setJoystickVisible(checked); });
        LinearLayout radiusRow=new LinearLayout(activity);radiusRow.setOrientation(LinearLayout.VERTICAL);radiusRow.setPadding(dp(10),dp(6),dp(6),dp(4));
        radiusRow.setTag(SettingsUi.TAG_SEARCH_ROW,"Joystick radius");
        LinearLayout radiusLine=new LinearLayout(activity);radiusLine.setOrientation(LinearLayout.HORIZONTAL);radiusLine.setGravity(Gravity.CENTER_VERTICAL);
        radiusLine.addView(text("Joystick radius",14,ink()),new LinearLayout.LayoutParams(0,-2,1f));
        joystickRadiusValue=text(joystickRadiusLabel(),13,muted());joystickRadiusValue.setTypeface(Theme.mono());
        radiusLine.addView(joystickRadiusValue,new LinearLayout.LayoutParams(-2,-2));
        radiusRow.addView(radiusLine);
        joystickRadiusSlider=new SeekBar(activity);joystickRadiusSlider.setMax(Control.JOYSTICK_RADIUS_MAX-Control.JOYSTICK_RADIUS_MIN);
        joystickRadiusSlider.setContentDescription("Joystick radius");
        joystickRadiusSlider.setProgress(displayedJoystickRadius()-Control.JOYSTICK_RADIUS_MIN);
        LinearLayout.LayoutParams radiusBarParams=new LinearLayout.LayoutParams(-1,dp(40));radiusBarParams.topMargin=dp(2);
        radiusRow.addView(joystickRadiusSlider,radiusBarParams);
        CheckBox scaleCheck=new CheckBox(activity);scaleCheck.setText("Follow the UI scale");scaleCheck.setChecked(Control.joystickScalesWithUi());
        SettingRows.option(activity,scaleCheck,"size",hue,true);joystickScaleCheck=scaleCheck;radiusRow.addView(scaleCheck);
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
        spoofGated.add(joystickSwitch); spoofGated.add(idleWalkSwitch);
        caption(core, "With Location spoofing off the game uses your real position: walking, teleporting, Routes and the travelling automations are switched off. Autopilot, catching, battle and gift features keep working.");

        LinearLayout map = group(loc, "Game map");
        mapTap = button("Game map tap: Do nothing"); map.addView(mapTap);
        mapTap.setOnClickListener(v -> { Control.setMapTapMode((Control.mapTapMode()+1)%4); host.refresh(); });
        spawnSwitch = switchRow(map, "Spawn booster (80 m)"); spawnSwitch.setChecked(Control.spawnBooster());
        spawnSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.spawnBooster())return; Control.setSpawnBooster(spawnSwitch.isChecked()); });
        spawnStatus = caption(map, "");

        LinearLayout overlays = group(loc, "Cooldown & time");
        cooldownSwitch = switchRow(overlays, "Cooldown overlay"); cooldownSwitch.setChecked(Control.cooldownOverlay());
        cooldownSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.cooldownOverlay())return; Control.setCooldownOverlay(cooldownSwitch.isChecked()); host.refresh(); });
        launch(overlays, "Cooldown history", () -> Cooldown.show(activity));
        skipTeleportSwitch = switchRow(overlays, "Skip teleport confirmation"); skipTeleportSwitch.setChecked(Control.skipTeleportConfirm());
        skipTeleportSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.skipTeleportConfirm())return; Control.setSkipTeleportConfirm(checked); });
        localTimeSwitch = switchRow(overlays, "Show local time"); localTimeSwitch.setChecked(Control.localTimeOverlay());
        localTimeSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.localTimeOverlay())return; Control.setLocalTimeOverlay(localTimeSwitch.isChecked()); host.refresh(); });
        LinearLayout encounters = group(loc, "Encounter counter");
        encounterCounterSwitch = switchRow(encounters, "Count encounters"); encounterCounterSwitch.setChecked(Control.encounterCounter());
        encounterCounterSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.encounterCounter())return; Control.setEncounterCounter(encounterCounterSwitch.isChecked()); host.refresh(); });
        encounterOverlaySwitch = switchRow(encounters, "Show the count on the map"); encounterOverlaySwitch.setChecked(Control.encounterOverlay());
        encounterOverlaySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.encounterOverlay())return; Control.setEncounterOverlay(encounterOverlaySwitch.isChecked()); host.refresh(); });
        caption(encounters, "Pokémon this account has encountered in the last 24 hours, shown next to the PGRazor title: the game's own count, the same as Seen in Session stats. Every encounter counts, including raids, research, lures, Rocket battles and play on other devices. Until PGRazor has run for 24 hours it counts from when it started.");
    }

    private void buildCatchingPage() {
        LinearLayout page = page("ball", Hue.CATCH, "Catch", "Throw, pick the ball and choose who to catch.");
        unavailableNote(page, true);

        // ----- Quick catch (gated by catch-summary support) -----
        LinearLayout quick = group(page, "Quick catch"); summaryGated.add((View)quick.getParent().getParent());
        quickSummarySwitch = switchRow(quick, "Quick catch"); quickSummaryLabel = (TextView)((ViewGroup)quickSummarySwitch.getParent()).getChildAt(0);
        quickSummarySwitch.setChecked(Control.quickSummaryEnabled());
        quickSummarySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.quickSummaryEnabled())return; Control.setQuickSummaryEnabled(quickSummarySwitch.isChecked()); host.refresh(); });
        quickSummaryStatus = caption(quick, "");
        catchPreviewSwitch = switchRow(quick, "Catch preview");
        catchPreviewSwitch.setChecked(Control.catchPreview());
        catchPreviewSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.catchPreview())return; Control.setCatchPreview(checked); host.refresh(); });

        // ----- Throws, ball choice and auto throw (gated by ball-animation support) -----
        LinearLayout throwC = group(page, "Throws"); ballGated.add((View)throwC.getParent().getParent());
        throwGrade = button("Throw rating: Off"); throwC.addView(throwGrade);
        throwGrade.setOnClickListener(v -> { Control.setThrowGrade((Control.throwRating()+1)%4); host.refresh(); });
        throwVariety = button("Throw variety: Off"); throwC.addView(throwVariety);
        throwVariety.setOnClickListener(v -> { Control.setThrowVariety((Control.throwVariety()+1)%4); host.refresh(); });
        curveSwitch = switchRow(throwC, "Always curveball"); curveSwitch.setChecked(Control.throwCurve());
        curveSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.throwCurve())return; Control.setThrowCurve(curveSwitch.isChecked()); host.refresh(); });
        alwaysHitSwitch = switchRow(throwC, "Always hit"); alwaysHitSwitch.setChecked(Control.throwAlwaysHit());
        alwaysHitSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.throwAlwaysHit())return; Control.setThrowAlwaysHit(alwaysHitSwitch.isChecked()); host.refresh(); });
        arSwitch = switchRow(throwC, "AR+ throw bonus"); arSwitch.setChecked(Control.throwAr());
        arSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.throwAr())return; Control.setThrowAr(arSwitch.isChecked()); host.refresh(); });
        blockNonShinySwitch = switchRow(throwC, "Block non-shiny"); blockNonShinySwitch.setChecked(Control.blockNonShiny());
        blockNonShinySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.blockNonShiny())return; Control.setBlockNonShiny(checked); host.refresh(); });

        LinearLayout ballC = group(page, "Catch chance & ball choice"); ballGated.add((View)ballC.getParent().getParent());
        catchChanceSwitch = switchRow(ballC, "Show catch chance"); catchChanceSwitch.setChecked(Control.catchChanceShown());
        catchChanceSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.catchChanceShown())return; Control.setCatchChanceShown(checked); host.refresh(); });
        autoBallSwitch = switchRow(ballC, "Auto ball"); autoBallSwitch.setChecked(Control.autoBall());
        autoBallSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoBall())return; Control.setAutoBall(checked); host.refresh(); });
        autoBallTarget = button("Auto ball target: "+Control.autoBallTarget()+"%"); ballC.addView(autoBallTarget);
        autoBallTarget.setOnClickListener(v -> {
            int[] targets=Control.AUTO_BALL_TARGETS;int next=targets[0];
            for(int i=0;i<targets.length;i++)if(targets[i]==Control.autoBallTarget()){next=targets[(i+1)%targets.length];break;}
            Control.setAutoBallTarget(next); host.refresh(); });
        caption(ballC, "This is for Pokémon you catch by hand. The chance uses the server's catch rate for each ball with your berry, throw rating and curveball; the server's rate already includes your type medal bonus. Auto ball picks the cheapest Poké, Great or Ultra Ball that reaches the target, when the encounter opens and after each escape; a ball you pick by hand is kept until the next escape. It never uses a Master Ball.");

        LinearLayout autoC = group(page, "Auto throw"); ballGated.add((View)autoC.getParent().getParent());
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

        LinearLayout berryC = group(page, "Berries"); summaryGated.add((View)berryC.getParent().getParent());
        berrySwitch = switchRow(berryC, "Catch berries & overlay"); berrySwitch.setChecked(Control.encounterBerryEnabled());
        berrySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.encounterBerryEnabled())return; Control.setEncounterBerryEnabled(berrySwitch.isChecked()); host.refresh(); });
        berryPicker = new BerryPriorityPicker(activity, host::refresh);
        berryPriority = button("Berry priority: "+BerryPriorityPicker.summary()); berryC.addView(berryPriority);
        berryPriority.setOnClickListener(v -> berryPicker.show());
    }

    private static String areaCatchLabel(){int m=Control.areaCatch();return "Area catch: "+(m==0?"Off":m+" m");}

    /**
     * "Keep IV at or above" row: the label and a number field on one line, the 0..100 slider under
     * them. The slider saves when it is released (or moved by keys); the field saves on Done or when
     * it loses focus, so a half-typed "9" never becomes the cutoff while a catch is being transferred.
     */
    private void keepIvRow(LinearLayout owner){
        LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.VERTICAL);row.setPadding(dp(10),dp(6),dp(6),dp(4));
        row.setTag(SettingsUi.TAG_SEARCH_ROW,"Keep IV at or above");
        LinearLayout line=new LinearLayout(activity);line.setOrientation(LinearLayout.HORIZONTAL);line.setGravity(Gravity.CENTER_VERTICAL);
        TextView label=text("Keep IV at or above",(int)Theme.TYPE_BODY,ink());line.addView(label,new LinearLayout.LayoutParams(0,-2,1f));
        EditText field=new EditText(activity);field.setInputType(InputType.TYPE_CLASS_NUMBER);field.setSingleLine(true);field.setGravity(Gravity.CENTER);
        field.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP,Theme.TYPE_BODY);field.setIncludeFontPadding(false);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(3)});field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setContentDescription("Keep IV at or above, percent");field.setSelectAllOnFocus(true);
        line.addView(field,new LinearLayout.LayoutParams(dp(80),dp(38)));
        TextView unit=text("%",(int)Theme.TYPE_BODY,muted());unit.setPadding(dp(6),0,dp(4),0);line.addView(unit,new LinearLayout.LayoutParams(-2,-2));
        row.addView(line);
        SeekBar slider=new SeekBar(activity);slider.setMax(100);slider.setContentDescription("Keep IV at or above");
        LinearLayout.LayoutParams sliderParams=new LinearLayout.LayoutParams(-1,dp(40));sliderParams.topMargin=dp(2);row.addView(slider,sliderParams);
        transferKeepIvRow=row;transferKeepIvSlider=slider;transferKeepIvField=field;
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int value,boolean fromUser){
                if(!fromUser)return;
                set(field,String.valueOf(value));
                if(!transferKeepIvDragging){Control.setTransferKeepIv(value);host.refresh();}
            }
            public void onStartTrackingTouch(SeekBar bar){transferKeepIvDragging=true;}
            public void onStopTrackingTouch(SeekBar bar){transferKeepIvDragging=false;Control.setTransferKeepIv(bar.getProgress());host.refresh();}
        });
        field.setOnEditorActionListener((v,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE)return false;
            commitKeepIvField();field.clearFocus();
            android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if(ime!=null)ime.hideSoftInputFromWindow(field.getWindowToken(),0);
            return true;
        });
        field.setOnFocusChangeListener((v,focused)->{if(!focused)commitKeepIvField();});
        owner.addView(row);
        showKeepIv(true);
    }
    /** "Keep level at or above" row: the label and a 0..50 number field (0 is off), saved on Done or when it loses focus. */
    private void keepLevelRow(LinearLayout owner){
        LinearLayout line=new LinearLayout(activity);line.setOrientation(LinearLayout.HORIZONTAL);line.setGravity(Gravity.CENTER_VERTICAL);line.setPadding(dp(10),dp(6),dp(6),dp(4));
        line.setTag(SettingsUi.TAG_SEARCH_ROW,"Keep level at or above");
        TextView label=text("Keep level at or above",14,ink());line.addView(label,new LinearLayout.LayoutParams(0,-2,1f));
        EditText field=new EditText(activity);field.setInputType(InputType.TYPE_CLASS_NUMBER);field.setSingleLine(true);field.setGravity(Gravity.CENTER);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2)});field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setContentDescription("Keep level at or above, 0 is off");field.setSelectAllOnFocus(true);
        line.addView(field,new LinearLayout.LayoutParams(dp(72),dp(38)));
        TextView spacer=text("%",14,muted());spacer.setPadding(dp(6),0,dp(4),0);spacer.setVisibility(View.INVISIBLE);line.addView(spacer,new LinearLayout.LayoutParams(-2,-2));
        transferKeepLevelRow=line;transferKeepLevelField=field;
        field.setOnEditorActionListener((v,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE)return false;
            commitKeepLevelField();field.clearFocus();
            android.view.inputmethod.InputMethodManager ime=(android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            if(ime!=null)ime.hideSoftInputFromWindow(field.getWindowToken(),0);
            return true;
        });
        field.setOnFocusChangeListener((v,focused)->{if(!focused)commitKeepLevelField();});
        owner.addView(line);
        showKeepLevel(true);
    }
    private void commitKeepLevelField(){
        if(transferKeepLevelField==null)return;
        int value=-1;try{value=Integer.parseInt(transferKeepLevelField.getText().toString().trim());}catch(NumberFormatException ignored){}
        if(Control.validTransferKeepLevel(value))Control.setTransferKeepLevel(value);
        showKeepLevel(true);host.refresh();
    }
    private void showKeepLevel(boolean force){
        if(transferKeepLevelField==null)return;
        if(force||!transferKeepLevelField.hasFocus())set(transferKeepLevelField,String.valueOf(Control.transferKeepLevel()));
    }
    /** Saves a typed cutoff; an empty or out-of-range entry snaps back to the saved value. */
    private void commitKeepIvField(){
        if(transferKeepIvField==null)return;
        String typed=transferKeepIvField.getText().toString().trim();int value=-1;
        try{value=Integer.parseInt(typed);}catch(NumberFormatException ignored){}
        if(Control.validTransferKeepIv(value))Control.setTransferKeepIv(value);
        showKeepIv(true);host.refresh();
    }
    /** Mirrors the saved cutoff into the row; leaves a field being typed in or a slider being dragged alone. */
    private void showKeepIv(boolean force){
        if(transferKeepIvSlider==null)return;
        int value=Control.transferKeepIv();
        if((force||!transferKeepIvDragging)&&transferKeepIvSlider.getProgress()!=value)transferKeepIvSlider.setProgress(value);
        // While the slider is held, the field shows the slider's unsaved value, not the saved one.
        if(force||(!transferKeepIvDragging&&!transferKeepIvField.hasFocus()))set(transferKeepIvField,String.valueOf(value));
    }

    private void buildPokemonPage() {
        LinearLayout page = page("shield", Hue.KEEP, "Keep & transfer", "What stays in your box and what goes.");
        unavailableNote(page, false);

        // ----- Transfer on catch (gated by catch-summary support) -----
        LinearLayout transfer = plain(page); summaryGated.add(transfer);
        LinearLayout txC = group(transfer, "Transfer on catch");
        autoTransferSwitch = switchRow(txC, "Transfer new catches"); autoTransferSwitch.setChecked(Control.autoTransferEnabled());
        autoTransferSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoTransferEnabled())return; Control.setAutoTransferEnabled(autoTransferSwitch.isChecked()); host.refresh(); });
        keepIvRow(txC);
        keepLevelRow(txC);
        caption(txC, "Catches at or above the IV cutoff are kept; the rest are transferred. Drag the slider or type a value from 0 to 100. A level from 1 to 50 also keeps every catch at or above that level; 0 turns it off. Transfers are permanent. Favorites and unknown data are always kept.");
        transferStatus = caption(txC, "");

        LinearLayout keepC = group(transfer, "Always keep");
        // Indexed by protection bit; costume (7), shadow (8), Dynamax (9), Gigantamax (10), raid (11) and research (12) are listed next to event.
        String[] protections={"Keep legendary / mythical / Ultra Beasts","Keep shiny Pokémon","Keep event Pokémon","Keep background Pokémon","Keep XXS","Keep XXL","Keep 0% IV (0/0/0)","Keep costume Pokémon","Keep shadow Pokémon","Keep Dynamax Pokémon","Keep Gigantamax Pokémon","Keep raid Pokémon","Keep research Pokémon"};
        LinearLayout moreC = section(transfer, "sliders", "More to keep", false);
        for(int i:new int[]{0,1,2,7,8,9,10,11,12,3,4,5,6}){final int bit=1<<i;CheckBox box=new CheckBox(activity);box.setText(protections[i]);box.setChecked((Control.transferProtect()&bit)!=0);transferProtection[i]=box;(i<=2||i==7||i==8?keepC:moreC).addView(box);
            box.setOnClickListener(v->Control.setTransferProtect(box.isChecked()?Control.transferProtect()|bit:Control.transferProtect()&~bit));}
        transferKeepList = button("Custom keep list"); keepC.addView(transferKeepList);
        transferKeepList.setOnClickListener(v -> TransferKeepDialog.show(activity, host::refresh));
        transferOverlaySwitch = switchRow(moreC, "Keep-all overlay button"); transferOverlaySwitch.setChecked(Control.transferOverlayEnabled());
        transferOverlaySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.transferOverlayEnabled())return; Control.setTransferOverlayEnabled(transferOverlaySwitch.isChecked()); host.refresh(); });
        caption(keepC, "These rules win over the IV and level cutoffs.");

        LinearLayout pvpC = section(transfer, "shield", "Keep for PvP", false);
        // One row per league: its switch, then the rank it keeps (tap to cycle).
        for(int i=0;i<3;i++){final int league=i;
            LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(SettingsUi.rowMinHeight(activity)));
            TextView label=text("Keep "+Control.PVP_LEAGUES[i]+" PvP IVs",(int)Theme.TYPE_BODY,ink());label.setMaxLines(2);row.addView(label,new LinearLayout.LayoutParams(0,-2,1f));
            Button rank=button("Top "+Control.pvpRank(i));pvpRank[i]=rank;row.addView(rank,new LinearLayout.LayoutParams(-2,-2));
            Switch sw=new Switch(activity);sw.setContentDescription("Keep "+Control.PVP_LEAGUES[i]+" PvP IVs");sw.setChecked(Control.pvpKeep(i));pvpKeep[i]=sw;
            LinearLayout.LayoutParams swParams=new LinearLayout.LayoutParams(-2,-2);swParams.leftMargin=dp(8);row.addView(sw,swParams);
            sw.setOnCheckedChangeListener((v,checked)->{if(checked==Control.pvpKeep(league))return;Control.setPvpKeep(league,checked);host.refresh();});
            rank.setOnClickListener(v->{
                int[] ranks=Control.PVP_RANKS;int next=ranks[0];
                for(int j=0;j<ranks.length;j++)if(ranks[j]==Control.pvpRank(league)){next=ranks[(j+1)%ranks.length];break;}
                Control.setPvpRank(league,next);host.refresh();});
            pvpC.addView(row);}
        caption(pvpC, "PvP keeps a catch whose IVs rank within the chosen top in a league that is on, for it or anything it evolves into. That species must be in PvPoke's top "+Control.PVP_META+" for the league, and it must still fit under the league's CP cap. Ranks allow levels up to 50.");

        LinearLayout evolveC = section(transfer, "evolve", "Evolve, then transfer", false);
        evolveTransferSwitch = switchRow(evolveC, "Evolve before transferring");
        evolveTransferSwitch.setChecked(Control.evolveTransferEnabled());
        evolveTransferSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.evolveTransferEnabled())return; Control.setEvolveTransferEnabled(evolveTransferSwitch.isChecked()); host.refresh(); });
        evolveTransferStages = button("Evolve: once"); evolveC.addView(evolveTransferStages);
        evolveTransferStages.setOnClickListener(v -> { Control.setEvolveTransferStages(Control.evolveTransferStages()==2?1:2); host.refresh(); });
        // Tap to cycle: No limit, 12, 25, 50, 100, 200 candy per evolution.
        evolveTransferMaxCandy = button("Max candy per evolution: no limit"); evolveC.addView(evolveTransferMaxCandy);
        evolveTransferMaxCandy.setOnClickListener(v -> { int[] c=Control.EVOLVE_TRANSFER_MAX_CANDY;int i=0;while(i<c.length&&c[i]!=Control.evolveTransferMaxCandy())i++;Control.setEvolveTransferMaxCandy(c[(i+1)%c.length]); host.refresh(); });
        evolveTransferMode = button("Applies to: current transfer rules"); evolveC.addView(evolveTransferMode);
        evolveTransferMode.setOnClickListener(v -> { Control.setEvolveTransferMode(Control.evolveTransferMode()==1?0:1); host.refresh(); });
        evolveTransferList = button("Selected species"); evolveC.addView(evolveTransferList);
        evolveTransferList.setOnClickListener(v -> TransferKeepDialog.show(activity, "Selected species", "species selected", Control::evolveTransferSpecies, Control::setEvolveTransferSpecies, host::refresh));
        caption(evolveC, "New catches only; requires Transfer above. Uses candy for ordinary evolutions, without items or special conditions. Keep rules always apply. If evolution is unavailable or costs more than the candy limit, transfer normally. Selected species mode keeps every species outside its list.");

        // ----- IV display: the encounter, Pokemon details and storage list IV overlays -----
        LinearLayout iv = group(page, "IV display");
        // One button per screen; each tap moves to the next format, with Off between the last and first.
        ivCatchMode = button("Encounter: Off"); iv.addView(ivCatchMode);
        ivCatchMode.setOnClickListener(v -> { Control.setIvCatchMode(Control.nextIvMode(Control.ivCatchMode())); host.refresh(); });
        ivOwnedMode = button("Pokémon stats screen: Off"); iv.addView(ivOwnedMode);
        ivOwnedMode.setOnClickListener(v -> { Control.setIvOwnedMode(Control.nextIvMode(Control.ivOwnedMode())); host.refresh(); });
        storageIv = button(storageIvLabel()); iv.addView(storageIv);
        storageIv.setOnClickListener(v -> { Control.setStorageIvMode(Control.nextIvMode(Control.storageIvMode())); host.refresh(); });
        ivStatus = caption(iv, "");

        LinearLayout tools = group(page, "Tools");
        launch(tools, "Mass Evolve", () -> BatchEvolutionSettings.show(activity));
        launch(tools, "Rename Pokémon", () -> RenameDialog.show(activity));
        launch(tools, "Storage clean-up", () -> CleanupDialog.show(activity));
        launch(tools, "Export owned Pokémon", () -> PokemonDumpSettings.request(activity));
        bulkTransferSwitch = switchRow(tools, "Bulk transfer any Pokémon"); bulkTransferSwitch.setChecked(Control.bulkTransferSpecials());
        bulkTransferSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.bulkTransferSpecials())return; Control.setBulkTransferSpecials(checked); host.refresh(); });
    }

    private void buildGoPlusPage() {
        LinearLayout page = page("spin", Hue.EXPLORE, "Autopilot", "Catches and spins around you while you move.");
        unavailableNote(page, false);

        LinearLayout vgpC=group(page,"Button & targets");
        vgpSwitch=switchRow(vgpC,"Autopilot button");vgpSwitch.setChecked(Control.vgpOverlay());
        vgpSwitch.setOnCheckedChangeListener((b,checked)->{if(checked!=Control.vgpOverlay())Control.setVgpOverlay(checked);host.refresh();});
        // The two everyday targets stay in view; the rest is one tap away, below the catch rules.
        LinearLayout vgpMore=section(null,"sliders","Timer, alerts & more targets",false);
        vgpStatusToggle=new CheckBox(activity);vgpStatusToggle.setText("Autopilot status");vgpStatusToggle.setContentDescription("Show Autopilot in the live card on the map. When off, a small line still shows while Autopilot is paused or refused.");vgpStatusToggle.setChecked(Control.vgpStatusOverlay());vgpMore.addView(vgpStatusToggle);
        vgpStatusToggle.setOnClickListener(v->{Control.setVgpStatusOverlay(vgpStatusToggle.isChecked());host.refresh();});
        String[] vgpLabels={"Nearby Pokémon","Nearby PokéStops","Push notifications","Nearby Power Spots (Max Particles)"};
        for(int i=0;i<vgpChoices.length;i++){final int bit=1<<i;CheckBox box=new CheckBox(activity);box.setText(vgpLabels[i]);box.setChecked((Control.vgpOptionsSetting()&bit)!=0);vgpChoices[i]=box;(i<2?vgpC:vgpMore).addView(box);
            box.setOnClickListener(v->{Control.setVgpOptions(box.isChecked()?Control.vgpOptionsSetting()|bit:Control.vgpOptionsSetting()&~bit);
                if(bit==4&&box.isChecked()&&Build.VERSION.SDK_INT>=33&&activity.checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=android.content.pm.PackageManager.PERMISSION_GRANTED)activity.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},7301);
            });
        }
        vgpCooldownStop=new CheckBox(activity);vgpCooldownStop.setText("Stop on cooldown (estimated)");vgpCooldownStop.setContentDescription("Stop Autopilot during the estimated action cooldown");vgpCooldownStop.setChecked(Control.vgpStopOnCooldown());vgpMore.addView(vgpCooldownStop);
        vgpCooldownStop.setOnClickListener(v->{if(vgpCooldownStop.isChecked()!=Control.vgpStopOnCooldown())Control.setVgpStopOnCooldown(vgpCooldownStop.isChecked());host.refresh();});
        vgpTimer=button(timerLabel());vgpMore.addView(vgpTimer);
        vgpTimer.setOnClickListener(v->{int[] all=Control.VGP_TIMER_MINUTES;int next=all[0];
            for(int i=0;i<all.length;i++)if(all[i]==Control.vgpTimerMinutes()){next=all[(i+1)%all.length];break;}
            Control.setVgpTimerMinutes(next);NewFeatures.setLabel(vgpTimer,timerLabel());host.refresh();});
        vgpStatus=caption(vgpC,FriendlyStatus.of(Control.vgpStatus()));
        smartRefresh=SmartCatchSettings.populate(activity,group(page,"How it plays"));
        LinearLayout.LayoutParams moreParams=new LinearLayout.LayoutParams(-1,-2);moreParams.topMargin=dp(20);
        page.addView((View)vgpMore.getParent(),moreParams);
    }

    /** PokéStops, Routes, Items, Boosts and Events. */
    private void buildExplorePage() {
        LinearLayout page = page("route", Hue.EXPLORE, "Explore & items", "Stops, items and boosts while you move.");
        unavailableNote(page, false);
        LinearLayout stops = group(page, "PokéStops"); summaryGated.add((View)stops.getParent().getParent());
        quickSpinSwitch = switchRow(stops, "Quick spin"); quickSpinSwitch.setChecked(Control.quickSpinEnabled());
        quickSpinSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.quickSpinEnabled())return; Control.setQuickSpinEnabled(quickSpinSwitch.isChecked()); });
        quickSpinStatus = caption(stops, "");
        radiusSpinSwitch = switchRow(stops, "Area spin"); radiusSpinSwitch.setChecked(Control.radiusSpin());
        radiusSpinSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.radiusSpin())return; Control.setRadiusSpin(checked); });
        showRewardsSwitch = switchRow(stops, "Show rewards"); showRewardsSwitch.setChecked(Control.showRewards());
        showRewardsSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.showRewards())return; Control.setShowRewards(checked); });

        LinearLayout routesC = group(page, "Routes"); summaryGated.add((View)routesC.getParent().getParent());
        routeGiftSwitch = switchRow(routesC, "Exchange gifts with Mateo"); routeGiftSwitch.setChecked(Control.routeGiftExchange());
        routeGiftSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.routeGiftExchange())return; Control.setRouteGiftExchange(checked); });
        caption(routesC, "When Mateo offers a gift exchange on a Route, goes through it for you: taps him once you are in range, accepts, sends the suggested gift without a sticker and opens his gift. Pokémon trades are left to you.");

        // ----- Inventory (opens its modal directly) -----
        LinearLayout itemsC = group(page, "Items"); summaryGated.add((View)itemsC.getParent().getParent());
        itemSettings = button("Auto-transfer items"); itemsC.addView(itemSettings); itemSettings.setOnClickListener(v -> showItemSettings());
        itemStatus = caption(itemsC, "");

        // ----- Boosts: use one whenever it is not running -----
        LinearLayout boostC = group(page, "Boosts"); summaryGated.add((View)boostC.getParent().getParent());
        luckyEggSwitch = switchRow(boostC, "Auto Lucky Egg"); luckyEggSwitch.setChecked(Control.autoLuckyEgg());
        luckyEggSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoLuckyEgg())return; Control.setAutoLuckyEgg(checked); host.refresh(); });
        starPieceSwitch = switchRow(boostC, "Auto Star Piece"); starPieceSwitch.setChecked(Control.autoStarPiece());
        starPieceSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.autoStarPiece())return; Control.setAutoStarPiece(checked); host.refresh(); });
        buildEvents(page);
    }

    private void buildBattlesPage() {
        LinearLayout page = page("sword", Hue.BATTLE, "Battle", "Gyms, raids, Rocket and Max Battles.");
        unavailableNote(page, false);
        LinearLayout battleC = plain(page); summaryGated.add(battleC);
        LinearLayout all = group(battleC, "All battles");
        buildSmartBattle(all);
        buildHealing(all);

        buildBattleTable(group(battleC, "Auto attack"));

        // ----- Team Rocket -----
        LinearLayout rocketC = group(battleC, "Team Rocket");
        rocketStatus = caption(rocketC, "");
        travel(rocketC, "Auto Rocket", () -> AutoRocketDialog.show(activity));

        LinearLayout gymC = group(battleC, "Gyms");
        launch(gymC, "Gym Slotter & Berry Feeder", () -> GymAutomationSettings.show(activity));
        gymRepeatSwitch = switchRow(gymC, "Battle until defeated"); gymRepeatSwitch.setChecked(Control.gymRepeatSetting());
        gymRepeatSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.gymRepeatSetting())return; Control.setGymRepeatEnabled(checked); });
        caption(gymC, "After you start a gym battle, automatically starts the next full round from the same gym screen until defeated. Uses your attack settings and waits for Smart healing when set to After battle or Both. Turn off or leave manually to stop.");
        launch(gymC, "Remote Gym Feeding", () -> AutomationPanel.showRemoteFeed(activity));

        LinearLayout raidC = group(battleC, "Raids");
        travel(raidC, "Auto-Raid", () -> AutoRaidDialog.show(activity));

        LinearLayout maxC = group(battleC, "Dynamax");
        caption(maxC,"Automatically moves toward nearby Max energy orbs during battle while PGRazor is active.");
        travel(maxC, "Auto Max", () -> AutoMaxDialog.show(activity));
        battleStatus = caption(battleC, "");
    }

    private void buildSmartBattle(LinearLayout owner) {
        smartBattleSwitch = switchRow(owner, "Smart battling"); smartBattleSwitch.setChecked(Control.smartBattle());
        smartBattleSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.smartBattle())return; Control.setSmartBattle(checked); refreshSmartBattle(); });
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

    private static final String[] BATTLE_KINDS={"Rocket","Gyms","Raids","Max"};
    /** The action, its search name, then per kind of battle its option bit; Rocket has bits of its own, -1 is not possible. */
    private static final Object[][] BATTLE_ACTIONS={
        {"Quick attack","Auto quick attack",new int[]{0,2,0,4}},
        {"Charged attack","Auto charged attack",new int[]{1,3,1,5}},
        {"Dodge","Auto dodge",new int[]{-1,8,7,9}},
        {"Shield","Auto shield",new int[]{2,-1,-1,-1}},
        {"Max attack","Auto Max attack",new int[]{-1,-1,-1,6}}};

    /** One row per action and one column per kind of battle, in place of the same switches in four cards. */
    private void buildBattleTable(LinearLayout owner) {
        LinearLayout head=new LinearLayout(activity);head.setGravity(Gravity.CENTER_VERTICAL);head.setPadding(dp(10),dp(10),dp(6),dp(6));
        head.addView(new View(activity),new LinearLayout.LayoutParams(0,1,1f));
        for(String kind:BATTLE_KINDS){TextView t=text(kind,(int)Theme.TYPE_META,Theme.hue(hue));t.setTypeface(Theme.medium());t.setTag(SettingsUi.TAG_TINT,hue);t.setGravity(Gravity.CENTER);t.setSingleLine();head.addView(t,new LinearLayout.LayoutParams(dp(BATTLE_CELL_DP),-2));}
        owner.addView(head);
        for(Object[] action:BATTLE_ACTIONS){
            LinearLayout row=new LinearLayout(activity);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(SettingsUi.rowMinHeight(activity)));row.setTag(SettingsUi.TAG_SEARCH_ROW,action[1]);
            TextView name=text((String)action[0],(int)Theme.TYPE_BODY,ink());name.setMaxLines(2);row.addView(name,new LinearLayout.LayoutParams(0,-2,1f));
            int[] bits=(int[])action[2];
            for(int k=0;k<bits.length;k++){
                View cell;
                if(bits[k]<0){TextView none=text("–",(int)Theme.TYPE_BODY,Theme.faint());none.setTag(SettingsUi.TAG_TINT,Boolean.TRUE);none.setGravity(Gravity.CENTER);none.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);cell=none;}
                else cell=battleCell(k==0,bits[k],action[1]+", "+BATTLE_KINDS[k]);
                row.addView(cell,new LinearLayout.LayoutParams(dp(BATTLE_CELL_DP),dp(42)));
            }
            owner.addView(row);
        }
        caption(owner,"In a Rocket battle, the next Pokémon is picked for you when one faints, while a Rocket box is on.");
    }
    private static final int BATTLE_CELL_DP=48;

    private View battleCell(boolean rocket,int index,String label) {
        // Keep the persisted/native option bits unchanged: only the place of the control moved.
        final int bit=1<<index;
        CheckBox box=new CheckBox(activity);box.setContentDescription(label);
        box.setChecked(((rocket?Control.rocketOptionsSetting():Control.battleOptionsSetting())&bit)!=0);
        (rocket?rocketChoices:battleChoices)[index]=box;
        box.setOnClickListener(v->{
            if(rocket)Control.setRocketOptions(box.isChecked()?Control.rocketOptionsSetting()|bit:Control.rocketOptionsSetting()&~bit);
            else Control.setBattleOptions(box.isChecked()?Control.battleOptionsSetting()|bit:Control.battleOptionsSetting()&~bit);});
        // The box is drawn at the start of its view, so a frame puts it in the middle of the cell.
        FrameLayout cell=new FrameLayout(activity);cell.addView(box,new FrameLayout.LayoutParams(-2,-1,Gravity.CENTER));
        return cell;
    }

    private void buildSocialPage() {
        LinearLayout page = page("heart", Hue.SOCIAL, "Buddy, eggs & friends", "Things that grow while you walk.");
        unavailableNote(page, false);

        LinearLayout buddyC=group(page,"Buddy Emotion Engine"); summaryGated.add((View)buddyC.getParent().getParent());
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
        incubatorStatus = caption(eggsC, Control.incubatorStatus());
        eggPreviewSwitch = switchRow(eggsC, "Egg Preview");
        eggPreviewSwitch.setChecked(Control.eggPreview());
        eggPreviewSwitch.setOnCheckedChangeListener((v, checked) -> {
            if (checked != Control.eggPreview()) Control.setEggPreview(checked);
        });
        eggPreviewStatus = caption(eggsC, "");
        friendEggSwitch = switchRow(eggsC, "Lucky Egg on Ultra and Best Friends"); friendEggSwitch.setChecked(Control.friendLevelUpLuckyEgg());
        friendEggSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.friendLevelUpLuckyEgg())return; Control.setFriendLevelUpLuckyEgg(checked); });

        LinearLayout giftC = group(page, "Friend gifts"); summaryGated.add((View)giftC.getParent().getParent());
        String[] giftLabels={"Auto open gifts","Auto send gifts","Add an owned sticker"};
        for(int i=0;i<3;i++){final int bit=1<<i;CheckBox box=new CheckBox(activity);box.setText(giftLabels[i]);box.setChecked((Control.giftOptions()&bit)!=0);giftChoices[i]=box;giftC.addView(box);box.setOnClickListener(v->Control.setGiftOptions(box.isChecked()?Control.giftOptions()|bit:Control.giftOptions()&~bit));}
        pinPostcardsChoice = new CheckBox(activity);
        pinPostcardsChoice.setText("Pin postcards for Vivillon medal");
        pinPostcardsChoice.setChecked(GiftBatchSettings.pinPostcardsDefault());
        giftC.addView(pinPostcardsChoice);
        pinPostcardsChoice.setOnClickListener(v -> GiftBatchSettings.setChoices(GiftBatchSettings.fullBagDefault(), pinPostcardsChoice.isChecked()));
        giftStatus = caption(giftC, "");
        launch(giftC, "Send & Open Gifts", () -> GiftBatchDialog.show(activity));
        launch(giftC, "Friends", () -> FriendsDialog.show(activity));
    }

    private void buildAutomationPage() {
        // One-shot manual tasks; mirrors the quick-menu Automation hub, plus Research.
        LinearLayout page = page("play", Hue.AUTO, "Automations", "Tasks that play for you, one tap away.");
        LinearLayout tasks = group(page, "Tasks");
        launch(tasks, "EZ Button Dailies", () -> EzDailiesDialog.show(activity));
        travel(tasks, "Shiny Sniper", () -> ShundoSniper.show(activity));
        launch(tasks, "Shiny Scanner (Experimental)", () -> ShinyScanner.show(activity));
        launch(tasks, "Daily plan", () -> DayPlanDialog.show(activity));
        launch(tasks, "Medal planner", () -> MedalsDialog.show(activity));
        launch(tasks, "Pokédex Hunter", () -> HunterDialog.show(activity));
        travel(tasks, "Auto-Raid", () -> AutoRaidDialog.show(activity));
        travel(tasks, "Auto Rocket", () -> AutoRocketDialog.show(activity));
        travel(tasks, "Auto Max", () -> AutoMaxDialog.show(activity));
        launch(tasks, "Training battles", () -> TrainingDialog.show(activity));
        travel(tasks, "Auto Gym", () -> AutoGymDialog.show(activity));
        travel(tasks, "PokéStop Tour", () -> StampRallyDialog.show(activity));
        launch(tasks, "Remote Gym Feeding", () -> AutomationPanel.showRemoteFeed(activity));
        launch(tasks, "Send & Open Gifts", () -> GiftBatchDialog.show(activity));
        launch(tasks, "Friends", () -> FriendsDialog.show(activity));
        launch(tasks, "Trade", () -> TradeDialog.show(activity));
        launch(tasks, "Mass Evolve", () -> BatchEvolutionSettings.show(activity));
        launch(tasks, "Rename Pokémon", () -> RenameDialog.show(activity));
        launch(tasks, "Storage clean-up", () -> CleanupDialog.show(activity));
        LinearLayout reports = group(page, "Reports");
        launch(reports, "Task history", () -> TaskHistoryDialog.show(activity));
        taskAlerts = switchRow(reports, "Alert when a task ends"); taskAlerts.setChecked(TaskAlerts.on());
        taskAlerts.setOnCheckedChangeListener((v,checked) -> { if(checked==TaskAlerts.on())return; TaskAlerts.set(checked); if(checked)ShinyScanner.askToNotify(activity,true); });
        LinearLayout research = group(page, "Field research");
        launch(research, "Research", () -> ResearchSettings.show(activity));
    }

    private void buildEvents(LinearLayout page) {
        LinearLayout events = group(page, "Events");
        launch(events, "Halloween 2026", () -> dev.pgrazor.events.EventPanel.showHalloween(activity, Control.darkTheme()));
        launch(events, "Go Wild November 2026", () -> dev.pgrazor.events.EventPanel.showGoWild(activity, Control.darkTheme()));
    }

    private void buildAppPage() {
        LinearLayout page = page("sliders", Hue.APP, "App", "Look, battery, privacy and accounts.");
        buildAccounts(page);
        buildDisplay(page);
        buildDiagnostics(page);
        launch(group(page, "Community"), "Join our Discord", this::openDiscord);
    }
    /** The version, and the encounter count while it is on. */
    private static String versionText(){
        String count=EncounterCounter.total()<0?"":EncounterCounter.label();
        return BuildVersion.NAME+(BuildVersion.RELEASE?"":" · own build")+(count.isEmpty()?"":" · "+count);
    }
    private void openDiscord(){
        try{activity.startActivity(new Intent(Intent.ACTION_VIEW,android.net.Uri.parse(SniperAccess.INVITE)));}
        catch(android.content.ActivityNotFoundException unavailable){android.widget.Toast.makeText(activity,"No app available to open Discord links",android.widget.Toast.LENGTH_SHORT).show();}
    }

    private void buildDisplay(LinearLayout page) {
        LinearLayout look = group(page, "Look");
        darkSwitch = switchRow(look, "Dark theme"); darkSwitch.setChecked(Control.darkTheme());
        darkSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.darkTheme())return; Control.setDarkTheme(checked); host.applyTheme(); });
        gameDim=Stepper.add(look,"Dim game menus",0,GameDim.MAX).step(GameDim.STEP).format(GameDim::label);gameDim.set(GameDim.percent());
        gameDim.onChange(v->{GameDim.setPercent(v);gameDim.set(GameDim.percent());host.refresh();});
        gameDarkSwitch=switchRow(look,"Dark game menus");gameDarkSwitch.setChecked(GameDim.dark());
        gameDarkSwitch.setOnCheckedChangeListener((v,checked)->{if(checked==GameDim.dark())return;GameDim.setDark(checked);host.refresh();});
        uiScale=button("UI scale: "+Control.uiScalePercent()+"%");look.addView(uiScale);
        uiScale.setOnClickListener(v->{final int[] values={100,75,50,25};String[] labels={"100%","75%","50%","25%"};int selected=0;for(int i=0;i<values.length;i++)if(values[i]==Control.uiScalePercent())selected=i;
            new AlertDialog.Builder(dialogContext()).setTitle("Overlay scale").setSingleChoiceItems(labels,selected,(dialog,which)->{host.releaseJoystick(true);Control.setUiScalePercent(values[which]);host.refresh();dialog.dismiss();}).setNegativeButton("Cancel",null).show();});
        Button positions=button("Overlay positions");look.addView(positions);
        positions.setOnClickListener(v->host.overlayPositions());
        skipCutscenesSwitch = switchRow(look, "Skip cutscenes"); skipCutscenesSwitch.setChecked(Control.skipCutscenes());
        skipCutscenesSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.skipCutscenes())return; Control.setSkipCutscenes(checked); });
        cutsceneStatus = caption(look, "");  // shown only when the native module reports an error

        LinearLayout battery = group(page, "Battery");
        caption(battery, "Lower graphics to save battery and keep the phone cooler. Each turns back to the game's own setting when switched off.");
        batteryResSwitch = switchRow(battery, "Lower resolution"); batteryResSwitch.setChecked(Control.batteryLowRes());
        batteryResSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.batteryLowRes())Control.setBatteryLowRes(checked); });
        batteryFpsSwitch = switchRow(battery, "Limit to 20 FPS"); batteryFpsSwitch.setChecked(Control.batteryFps20());
        batteryFpsSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.batteryFps20())Control.setBatteryFps20(checked); });
        batteryQualitySwitch = switchRow(battery, "Minimal graphics"); batteryQualitySwitch.setChecked(Control.batteryLowQuality());
        batteryQualitySwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.batteryLowQuality())Control.setBatteryLowQuality(checked); });
        batteryWorldSwitch = switchRow(battery, "Hide the 3D world"); batteryWorldSwitch.setChecked(Control.batteryNoWorld());
        batteryWorldSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.batteryNoWorld())Control.setBatteryNoWorld(checked); });
        proximityPocketSwitch = switchRow(battery, "Proximity pocket mode"); proximityPocketSwitch.setChecked(Control.proximityPocketMode());
        proximityPocketSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked!=Control.proximityPocketMode()){ Control.setProximityPocketMode(checked); host.refresh(); } });

        LinearLayout privacy = group(page, "Privacy & sharing");
        concealUsernameSwitch = switchRow(privacy, "Conceal username"); concealUsernameSwitch.setChecked(Control.concealUsername());
        concealUsernameSwitch.setOnCheckedChangeListener((v,checked) -> { if(checked==Control.concealUsername())return; Control.setConcealUsername(checked); host.refresh(); });
        concealUsernameValue = button("Replacement name: " + Control.concealUsernameText()); privacy.addView(concealUsernameValue);
        concealUsernameValue.setOnClickListener(v -> editConcealUsernameText());
        concealUsernameValue.setEnabled(Control.concealUsername());  // dependent row: grayed out while the switch is off
        launch(privacy, "Live map sharing", () -> LiveShare.show(activity));

        buildMapButtons(section(page,"grid","Map buttons",false));
        LinearLayout menu = section(page,"grid","Quick menu entries",false);
        caption(menu,"Choose which entries appear, and drag the handle to change their order. This does not turn features on or off. Settings stays visible at the bottom.");
        quickMenuList=new RowList();menu.addView(quickMenuList);
        quickMenuDrag=new DragReorder(quickMenuList,this::saveQuickMenuOrder);
        for(int i=0;i<QuickMenu.CUSTOMIZABLE.length;i++){
            final int bit=1<<i;
            LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);
            DragReorder.Grip grip=new DragReorder.Grip(activity,QuickMenu.CUSTOMIZABLE[i]);row.addView(grip,new LinearLayout.LayoutParams(dp(40),dp(42)));
            CheckBox box=new CheckBox(activity);box.setText(QuickMenu.CUSTOMIZABLE[i]);row.addView(box,new LinearLayout.LayoutParams(0,-2,1f));
            box.setChecked(Control.quickMenuVisible(bit));quickMenuChoices[i]=box;quickMenuRows[i]=row;quickMenuGrips.add(grip);
            box.setOnClickListener(v->{Control.setQuickMenuVisible(bit,box.isChecked());host.refresh();});
        }
        arrangeQuickMenuList();
        for(int i=0;i<quickMenuRows.length;i++)quickMenuDrag.grip(quickMenuRows[i],quickMenuGrips.get(i));
        launch(menu,"Reset order",()->{Control.setQuickMenuOrder(null);arrangeQuickMenuList();host.refresh();});
    }

    private final CheckBox[] railChoices=new CheckBox[RailSettings.COUNT];
    private final LinearLayout[] railRows=new LinearLayout[RailSettings.COUNT];
    private RowList railDown,railSide;
    private DragReorder railDownDrag,railSideDrag;
    private Stepper gameDim;
    private Switch gameDarkSwitch;
    private Switch taskAlerts;
    private Switch railNamesSwitch,railMenuSwitch,statusPillSwitch;
    private void buildMapButtons(LinearLayout owner){
        caption(owner,"The round buttons next to R. Choose which ones show, and drag the handle to change their order.");
        railNamesSwitch=switchRow(owner,"Show button names");railNamesSwitch.setChecked(RailSettings.labels());
        railNamesSwitch.setOnCheckedChangeListener((v,on)->{RailSettings.setLabels(on);host.refresh();});
        railMenuSwitch=switchRow(owner,"Hide buttons in game menus");railMenuSwitch.setChecked(RailSettings.menuHide());
        railMenuSwitch.setOnCheckedChangeListener((v,on)->{RailSettings.setMenuHide(on);host.refresh();});
        statusPillSwitch=switchRow(owner,"Show walking status");statusPillSwitch.setChecked(RailSettings.statusPill());
        statusPillSwitch.setOnCheckedChangeListener((v,on)->{RailSettings.setStatusPill(on);host.refresh();});
        owner.addView(SettingsUi.subhead(activity,"Below R",Hue.APP));railDown=new RowList();owner.addView(railDown);
        owner.addView(SettingsUi.subhead(activity,"Beside R",Hue.APP));railSide=new RowList();owner.addView(railSide);
        railDownDrag=new DragReorder(railDown,this::saveRailOrder);railSideDrag=new DragReorder(railSide,this::saveRailOrder);
        for(int i=0;i<RailSettings.COUNT;i++){
            final int id=i;
            LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);
            DragReorder.Grip grip=new DragReorder.Grip(activity,RailSettings.NAMES[i]);row.addView(grip,new LinearLayout.LayoutParams(dp(40),dp(42)));
            CheckBox box=new CheckBox(activity);box.setText(RailSettings.NAMES[i]);box.setTag(SettingsUi.TAG_ICON,new Object[]{RailSettings.ICONS[i],RailSettings.HUES[i]});row.addView(box,new LinearLayout.LayoutParams(0,-2,1f));
            box.setChecked(RailSettings.visible(id));railChoices[i]=box;railRows[i]=row;
            box.setOnClickListener(v->{RailSettings.setVisible(id,box.isChecked());host.refresh();});
            (id<RailSettings.DOWN?railDownDrag:railSideDrag).grip(row,grip);
        }
        arrangeRailLists();
        launch(owner,"Reset map buttons",()->{RailSettings.reset();refreshMapButtons();host.refresh();});
        launch(owner,"Show the start guide",()->WelcomeDialog.show(activity,()->{host.applyTheme();host.refresh();}));
    }
    private void refreshMapButtons(){
        for(int i=0;i<railChoices.length;i++)railChoices[i].setChecked(RailSettings.visible(i));
        railNamesSwitch.setChecked(RailSettings.labels());railMenuSwitch.setChecked(RailSettings.menuHide());statusPillSwitch.setChecked(RailSettings.statusPill());
        if(!railDownDrag.dragging()&&!railSideDrag.dragging())arrangeRailLists();
    }
    private void arrangeRailLists(){
        int down=0,side=0;boolean same=true;int[] order=RailSettings.order();
        for(int id:order)same&=(id<RailSettings.DOWN?railDown.getChildAt(down++):railSide.getChildAt(side++))==railRows[id];
        if(same)return;
        railDown.removeAllViews();railSide.removeAllViews();
        for(int id:order)(id<RailSettings.DOWN?railDown:railSide).addView(railRows[id]);
    }
    private void saveRailOrder(){
        int[] order=new int[RailSettings.COUNT];int n=0;java.util.List<LinearLayout> rows=java.util.Arrays.asList(railRows);
        for(RowList list:new RowList[]{railDown,railSide})for(int i=0;i<list.getChildCount();i++)order[n++]=rows.indexOf(list.getChildAt(i));
        RailSettings.setOrder(order);host.refresh();
    }

    /** Lists the quick menu entries in their saved order, unless that is already shown. */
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

    private void buildAccounts(LinearLayout page) {
        LinearLayout data = group(page, "Account & data");
        launch(data, "Accounts", () -> AccountsDialog.show(activity));
        launch(data, "Profiles", () -> ProfilesDialog.show(activity));
        launch(data, "Export / import settings", () -> {
            if(PgAssets.rooted())new SettingsBackup(activity).show();
            else activity.startActivity(new Intent(activity,LogActivity.class).putExtra("settingsBackup",true));
        });
        launch(data, "Run log / export", () -> LogActivity.open(activity));
    }

    private void buildDiagnostics(LinearLayout page) {
        // ----- Diagnostics (status plumbing kept out of everyday settings) -----
        LinearLayout diag = section(page, "bug", "Diagnostics", false);
        state = caption(diag, Control.connection);
        for(TextView status:new TextView[]{steeringStatus,spawnStatus,quickSummaryStatus,transferStatus,quickSpinStatus,buddyStatus,giftStatus,itemStatus,rocketStatus,battleStatus,quickBallStatus}){
            ((ViewGroup)status.getParent()).removeView(status);diag.addView(status);
        }
        cameraRoot = new LinearLayout(activity); cameraRoot.setOrientation(LinearLayout.VERTICAL); diag.addView(cameraRoot);
        cameraStatus = caption(cameraRoot, ""); cameraStatus.setMaxLines(3); cameraStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cameraSample = button("Sample camera (10s)"); cameraRoot.addView(cameraSample);
        cameraSample.setOnClickListener(v -> { if (Control.requestCameraSample()) { host.releaseJoystick(false); host.refresh(); } });
        interactionRoot = new LinearLayout(activity); interactionRoot.setOrientation(LinearLayout.VERTICAL); diag.addView(interactionRoot);
        interactionStatus = caption(interactionRoot, ""); interactionStatus.setMaxLines(3); interactionStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        interactionCapture = button("Capture catch/spin (60s)"); interactionRoot.addView(interactionCapture);
        interactionCapture.setOnClickListener(v -> {
            if (Control.interactionDiagnosticRunning()) Control.requestInteractionStop();
            else if (Control.requestInteractionTrace()) host.releaseJoystick(false);
            host.refresh();
        });
    }

    /** Home-row summary: the first features that are on, or nothing. Arguments alternate name, state. */
    private static String active(Object... pairs){
        StringBuilder out=new StringBuilder();int on=0;
        for(int i=0;i+1<pairs.length;i+=2)if(Boolean.TRUE.equals(pairs[i+1])&&++on<=3){if(out.length()>0)out.append(", ");out.append(pairs[i]);}
        return on==0?"":"On: "+out+(on>3?" +"+(on-3):"");
    }
    /** Puts the cursor in the search field and shows the keyboard. */
    void focusSearch(){
        searchField.requestFocus();
        searchField.postDelayed(()->{
            android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if(keyboard!=null&&isVisible())keyboard.showSoftInput(searchField,0);
        },120);
    }
    private void summary(int index,String value){TextView view=pageSummaries.get(index);if(value.isEmpty())value=pageCounts[index]+" settings, all off";if(!value.contentEquals(view.getText()))view.setText(value);}
    /** First on the home screen and hidden until a newer release is found: one tap downloads and installs it. */
    private void buildUpdateRow(){
        updateRow=new LinearLayout(activity);updateRow.setOrientation(LinearLayout.VERTICAL);updateRow.setMinimumHeight(dp(64));
        updateRow.setPadding(dp(14),dp(10),dp(14),dp(10));updateRow.setGravity(Gravity.CENTER_VERTICAL);
        updateRow.setClickable(true);updateRow.setFocusable(true);updateRow.setVisibility(View.GONE);
        updateRow.setBackground(SettingsUi.ripple(SettingsUi.rounded(activity,Theme.accentSoft(),12)));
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
        summary(MOVE,active("Spoofing",Control.desiredEnabled(),"Joystick",Control.joystickVisible(),"Idle walk",Control.idleWalking(),"Cooldown",Control.cooldownOverlay(),"Local time",Control.localTimeOverlay(),"Spawn booster",Control.spawnBooster()));
        summary(CATCH,active("Quick catch",Control.quickSummaryEnabled(),"Auto throw",Control.autoThrow(),"Auto ball",Control.autoBall(),"Curveball",Control.throwCurve(),"Always hit",Control.throwAlwaysHit(),"Berries",Control.encounterBerryEnabled()));
        summary(KEEP,active("Auto-transfer",Control.autoTransferEnabled(),"Evolve first",Control.autoTransferEnabled()&&Control.evolveTransferEnabled(),"IVs shown",Control.ivCatchMode()!=0||Control.ivOwnedMode()!=0||Control.storageIvMode()!=0));
        summary(EXPLORE,active("Quick spin",Control.quickSpinEnabled(),"Area spin",Control.radiusSpin(),"Rewards",Control.showRewards(),"Item cleanup",Control.itemTransferEnabled(),"Lucky Egg",Control.autoLuckyEgg(),"Star Piece",Control.autoStarPiece()));
        summary(BATTLE,active("Smart battling",Control.smartBattle(),"Smart healing",Control.healEnabled(),"Auto attacks",Control.battleOptionsSetting()!=0||Control.rocketOptions()!=0,"Gym repeat",Control.gymRepeatSetting()));
        summary(SOCIAL,active("Buddy engine",BuddyEmotionSettings.enabled(),"Auto incubate",Control.autoIncubate(),"Egg Preview",Control.eggPreview(),"Open gifts",(Control.giftOptions()&1)!=0,"Send gifts",(Control.giftOptions()&2)!=0,"Vivillon postcards",GiftBatchSettings.pinPostcardsDefault()));
        summary(AUTOPILOT,Control.vgpEnabled()?"Running now":Control.vgpOverlay()?"Ready: tap its button on the map":"");
        summary(AUTOMATIONS,EzDailies.running()?"EZ Button Dailies running":Trade.running()?"Trade running":AutoRaid.running()?"Auto-Raid running":AutoRocket.running()?"Auto Rocket running":AutoMax.running()?"Auto Max running":AutoGym.running()?"Auto Gym running":StampRally.running()?"PokéStop Tour running":ShundoSniper.active()?"Shiny Sniper running":ShinyScanner.enabled()?"Shiny Scanner on":pageCounts[AUTOMATIONS]+" tasks ready");
        summary(APP,(Control.darkTheme()?"Dark":"Light")+" theme · Buttons at "+Control.uiScalePercent()+"%"+(Control.concealUsername()?" · Name hidden":""));
    }

    /** The root panel view; Pad owns attachment to the window and insets wiring. */
    View view(){return panel;}
    boolean isVisible(){return panel.getVisibility()==View.VISIBLE;}
    /** Bring the full-screen panel up; Pad applies current insets immediately after. */
    void show(){show(-1);}
    /** Brings the panel up on one page, or on the home for -1. */
    void show(int page){homeScroll=0;open(page);panel.setVisibility(View.VISIBLE);panel.bringToFront();panel.requestApplyInsets();syncSystemBars();}
    /**
     * Applies the bar glyphs now and once more after layout. Unity re-applies its own window
     * appearance while it is starting up, so a single call during show() can be undone before the
     * frame is drawn; the posted repeat lands after that.
     */
    private void syncSystemBars(){
        SettingsUi.systemBars(activity,!Theme.dark());
        panel.postDelayed(()->{if(panel.getVisibility()==View.VISIBLE)SettingsUi.systemBars(activity,!Theme.dark());},250);
    }
    /** Hidden state matches the original startup and the close affix: returns to the game underneath. */
    void hide(){panel.setVisibility(View.GONE);SettingsUi.systemBars(activity,false);}
    /** The Back key: clears a search, then leaves a page, then closes the panel. */
    void back(){if(searchField.length()>0)searchField.setText("");else if(current>=0)open(-1);else closeIcon.performClick();}
    /** Release this panel's dialog polling when its owning activity panel is detached. */
    void close(){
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
        searchOpens.clear();searchActions.clear();
        for(int i=0;i<pages.size();i++)collectSearch(pages.get(i),pageTitles.get(i),"",i);
        // Options inside a task's own dialog: a tap opens that dialog.
        java.util.Map<String,View> tasks=new java.util.HashMap<>();
        for(SettingsSearch.Entry e:searchIndex.find(pageTitles.get(AUTOMATIONS)))if(e.page==AUTOMATIONS)tasks.put(e.name,searchTargets.get(e.id));
        for(java.util.Map.Entry<String,String[]> task:TaskOptions.ALL.entrySet()){
            View row=tasks.get(SettingsSearch.cleanName(task.getKey()));
            if(row!=null)for(String option:task.getValue()){registerSearch(option,task.getKey(),pageTitles.get(AUTOMATIONS),AUTOMATIONS,row);searchOpens.add(searchTargets.size()-1);}
        }
        // The feeds are in the quick menu only, but people look for them here.
        for(int i=0;i<FeedChooser.NAMES.length;i++){
            final int which=i,before=searchIndex.size();
            registerSearch(FeedChooser.NAMES[i],"Feeds","Quick menu",MOVE,null);
            if(searchIndex.size()>before)searchActions.put(before,()->FeedChooser.open(activity,which));
        }
    }

    /**
     * Scans one page once. Rows are recognised by their control, not by a second registry: a switch
     * row contributes its label, a checkbox or button contributes its own text. Group cards carry
     * their display label in {@link SettingsUi#TAG_GROUP}, so every hit can name its category.
     */
    private void collectSearch(View view,String category,String group,int pageIndex){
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
        String key=pageIndex+"|"+name.toLowerCase(Locale.ROOT)+(TaskOptions.ALL.containsKey(group)?"|"+group:"");
        if(!searchSeen.add(key))return;
        int id=searchIndex.add(name,group==null?"":group,category,pageIndex);
        while(searchTargets.size()<=id)searchTargets.add(null);
        searchTargets.set(id,target);
    }

    private void renderResults(java.util.List<SettingsSearch.Entry> hits){
        results.removeAllViews();
        if(hits.isEmpty()){
            LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(SettingsUi.cardBackground(activity));card.setTag(SettingsUi.TAG_CARD,Boolean.TRUE);card.setPadding(dp(16),dp(16),dp(16),dp(12));
            TextView empty=text("No settings found",(int)Theme.TYPE_BODY,ink());empty.setTypeface(Theme.medium());card.addView(empty);
            TextView hint=text("Try a feature or keyword, for example auto ball, cooldown or IV.",(int)Theme.TYPE_META,muted());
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
            LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(activity)));
            row.setTag(SettingsUi.TAG_CARD_ROW,Boolean.TRUE);
            row.setClickable(true);row.setFocusable(true);row.setMinimumHeight(dp(SettingsUi.rowMinHeight(activity)));row.setPadding(dp(14),dp(10),dp(10),dp(10));
            FeatureIcons.Mark mark=entry.page==AUTOMATIONS?FeatureIcons.dialog(entry.name):null;Hue rowHue=mark!=null?mark.hue:pageHues.get(entry.page);
            LinearLayout.LayoutParams tileParams=new LinearLayout.LayoutParams(dp(34),dp(34));tileParams.rightMargin=dp(12);
            row.addView(IconTile.view(activity,new IconTile(activity,mark!=null?mark.icon:FeatureIcons.row(entry.name,pageIcons.get(entry.page)),rowHue,34)),tileParams);
            LinearLayout texts=new LinearLayout(activity);texts.setOrientation(LinearLayout.VERTICAL);
            TextView name=text(entry.name,(int)Theme.TYPE_BODY,ink());name.setTypeface(Theme.medium());name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);texts.addView(name);
            String meta=entry.group==null||entry.group.isEmpty()?entry.category:entry.group+" · "+entry.category;
            String hint=SettingsSearch.hint(entry.name);
            if(hint!=null){TextView what=text(hint,(int)Theme.TYPE_MICRO,muted());what.setLineSpacing(0,1.2f);what.setTag(SettingsUi.TAG_TINT,Boolean.TRUE);texts.addView(what);}
            TextView where=text(meta,(int)Theme.TYPE_MICRO,Theme.hue(rowHue));where.setTag(SettingsUi.TAG_TINT,rowHue);where.setMaxLines(2);where.setLineSpacing(0,1.15f);texts.addView(where);
            row.addView(texts,new LinearLayout.LayoutParams(0,-2,1f));
            SettingsUi.Chevron chevron=new SettingsUi.Chevron(activity);row.addView(chevron,new LinearLayout.LayoutParams(dp(20),dp(20)));
            final Runnable action=searchActions.get(entry.id);
            row.setOnClickListener(v->{if(action!=null){action.run();return;}jumpTo(entry.page,target);if(target!=null&&searchOpens.contains(entry.id))handler.postDelayed(()->{if(isVisible())target.performClick();},250);});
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
        target.setForeground(SettingsUi.rounded(activity,Theme.accentSoft(),Theme.RADIUS_CONTROL));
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
        int gutter=dp(SettingsUi.gutter(activity));
        panel.setPadding(gutter+left,dp(8)+top,gutter+right,dp(12)+bottom);
        updateContentWidth();
    }

    void applyTheme(){
        panel.setBackgroundColor(Theme.bg());styleTree(panel);
        if(panel.getVisibility()==View.VISIBLE)syncSystemBars();
        for(TextView c:captions)c.setTextColor(muted());
        if(coords!=null)coords.setTextColor(ink());
        if(speedReadout!=null)speedReadout.setTextColor(accent());
        if(statsCard!=null)statsCard.applyTheme();
        if(homeStatus!=null)homeStatus.setTextColor(muted());
        if(title!=null)title.setTextColor(ink());
        if(versionLabel!=null)versionLabel.setTextColor(Theme.faint());
        for(LinearLayout row:homeRows)row.setBackground(SettingsUi.ripple(SettingsUi.cardBackground(activity)));
        if(updateRow!=null){updateRow.setBackground(SettingsUi.ripple(SettingsUi.rounded(activity,Theme.accentSoft(),12)));refreshUpdate();}
        for(RowList rows:rowLists)rows.setDividerDrawable(SettingsUi.hairline(activity));
        for(View grip:quickMenuGrips)grip.invalidate();
        for(TextView name:homeNames){name.setTextColor(ink());name.setTypeface(Theme.medium());}
        if(searchBar!=null)searchBar.setBackground(SettingsUi.fieldBackground(activity));
        if(searchField!=null){searchField.setTextColor(ink());searchField.setHintTextColor(Theme.faint());}
        if(homeDot!=null)homeDot.setColor(telemetryColor());
        for(View tile:tiles)tile.invalidate();
        for(int i=0;i<heroes.size();i++)heroes.get(i).setBackground(heroBackground(pageHues.get(i)));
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
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(16),dp(8),dp(16),dp(8));
        CheckBox enabled=new CheckBox(activity);enabled.setText("Enable automatic item transfer");enabled.setChecked(Control.itemTransferEnabled());form.addView(enabled);
        TextView explanation=new TextView(activity);explanation.setText("Check items to trim and set the maximum to keep. Saving applies to your current bag and future items. A limit of 0 removes all of that item. Unchecked items are kept.");form.addView(explanation);
        java.util.Map<Integer,Integer> limits=new java.util.HashMap<>();java.util.Set<Integer> selected=new java.util.HashSet<>();
        for(String row:Control.itemLimits().split(";"))try{String[] b=row.split(":");limits.put(Integer.parseInt(b[0]),Integer.parseInt(b[1]));}catch(RuntimeException ignored){}
        for(String row:Control.itemRules().split(";"))try{String[] b=row.split(":");int id=Integer.parseInt(b[0]);selected.add(id);limits.put(id,Integer.parseInt(b[1]));}catch(RuntimeException ignored){}
        LinearLayout rows=new LinearLayout(activity);rows.setOrientation(LinearLayout.VERTICAL);ScrollView scroll=new ScrollView(activity);scroll.addView(rows);form.addView(scroll,new LinearLayout.LayoutParams(-1,dp(380)));
        java.util.Map<Integer,CheckBox> boxes=new java.util.LinkedHashMap<>();java.util.Map<Integer,EditText> inputs=new java.util.LinkedHashMap<>();
        Runnable populate=()->{for(String row:Control.itemCatalog().split("\n")){String[] b=row.split("\\|",-1);if(b.length!=3)continue;int id;try{id=Integer.parseInt(b[0]);}catch(NumberFormatException invalid){continue;}if(boxes.containsKey(id)){boxes.get(id).setText(b[1]+" ("+b[2]+" in bag)");continue;}
            LinearLayout line=new LinearLayout(activity);line.setOrientation(LinearLayout.HORIZONTAL);line.setGravity(Gravity.CENTER_VERTICAL);
            CheckBox box=new CheckBox(activity);box.setText(b[1]+" ("+b[2]+" in bag)");box.setChecked(selected.contains(id));line.addView(box,new LinearLayout.LayoutParams(0,-2,1));
            EditText cap=new EditText(dialogContext());cap.setInputType(InputType.TYPE_CLASS_NUMBER);cap.setSingleLine(true);cap.setHint("Max");cap.setText(String.valueOf(limits.containsKey(id)?limits.get(id):100));cap.setContentDescription("Maximum "+b[1]+" to keep");SettingsUi.enabled(cap,enabled.isChecked()&&box.isChecked());box.setOnCheckedChangeListener((button,checked)->SettingsUi.enabled(cap,enabled.isChecked()&&checked));line.addView(cap,new LinearLayout.LayoutParams(dp(80),-2));rows.addView(line);styleTree(line);boxes.put(id,box);inputs.put(id,cap);
        }};populate.run();
        Runnable dependencies=()->{for(java.util.Map.Entry<Integer,CheckBox> entry:boxes.entrySet()){SettingsUi.enabled(entry.getValue(),enabled.isChecked());SettingsUi.enabled(inputs.get(entry.getKey()),enabled.isChecked()&&entry.getValue().isChecked());}};
        enabled.setOnCheckedChangeListener((v,on)->dependencies.run());dependencies.run();
        TextView status=new TextView(activity);status.setText(Control.itemStatus());form.addView(status);
        AlertDialog dialog=new AlertDialog.Builder(dialogContext()).setTitle("Auto-transfer inventory items").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Save & apply",null).create();
        final Runnable[] poll=new Runnable[1];poll[0]=()->{if(!dialog.isShowing())return;Control.requestItemCatalog();populate.run();dependencies.run();status.setText(Control.itemStatus());handler.postDelayed(poll[0],1000);};
        itemDialogs.add(dialog);
        dialog.setOnDismissListener(d->{handler.removeCallbacks(poll[0]);itemDialogs.remove(dialog);});dialog.show();styleTree(form);handler.post(poll[0]);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{StringBuilder rules=new StringBuilder(),all=new StringBuilder();for(java.util.Map.Entry<Integer,EditText> e:inputs.entrySet()){int cap;try{cap=Integer.parseInt(e.getValue().getText().toString().trim());if(cap<0||cap>100000)throw new NumberFormatException();}catch(NumberFormatException invalid){e.getValue().setError("Enter 0 to 100000");return;}String rule=e.getKey()+":"+cap+";";all.append(rule);if(boxes.get(e.getKey()).isChecked())rules.append(rule);}
            Control.saveItemRules(enabled.isChecked(),rules.toString(),all.toString());dialog.dismiss();host.refresh();});
    }

    private void editConcealUsernameText(){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(24),dp(8),dp(24),dp(8));
        EditText field=new EditText(dialogContext());field.setSingleLine(true);field.setHint(Control.CONCEAL_USERNAME_DEFAULT);
        field.setText(Control.concealUsernameText());field.setSelectAllOnFocus(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(Control.CONCEAL_USERNAME_MAX_LEN)});
        form.addView(field);
        AlertDialog dialog=new AlertDialog.Builder(dialogContext()).setTitle("Conceal username as").setView(form)
            .setNeutralButton("Default",(d,w)->{Control.setConcealUsernameText(Control.CONCEAL_USERNAME_DEFAULT);host.refresh();})
            .setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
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
        refreshHome();
        darkSwitch.setChecked(Control.darkTheme());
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
        for(CheckBox box:transferProtection)SettingsUi.enabled(box,Control.autoTransferEnabled());
        SettingsUi.enabled(transferKeepList,Control.autoTransferEnabled());
        if(transferKeepIvRow!=null)SettingsUi.enabled(transferKeepIvRow,Control.autoTransferEnabled());
        if(transferKeepLevelRow!=null)SettingsUi.enabled(transferKeepLevelRow,Control.autoTransferEnabled());
        SettingsUi.enabled((View)transferOverlaySwitch.getParent(),Control.autoTransferEnabled());
        // Evolve before transferring needs the auto-transfer master; its options need the feature on, and
        // the selected-species list only matters in "Selected species only" mode.
        SettingsUi.enabled((View)evolveTransferSwitch.getParent(),Control.autoTransferEnabled());
        boolean evolveOn=Control.autoTransferEnabled()&&Control.evolveTransferEnabled();
        SettingsUi.enabled(evolveTransferStages,evolveOn);
        SettingsUi.enabled(evolveTransferMaxCandy,evolveOn);
        SettingsUi.enabled(evolveTransferMode,evolveOn);
        SettingsUi.enabled(evolveTransferList,evolveOn&&Control.evolveTransferMode()==1);
        SettingsUi.enabled(incubatorPriority,Control.autoIncubate()&&Control.incubatorAvailable());
        SettingsUi.enabled(giftChoices[2],(Control.giftOptions()&2)!=0);
        if (pinPostcardsChoice != null) SettingsUi.enabled(pinPostcardsChoice, !GiftBatchSettings.running());
        SettingsUi.enabled((View)joystickSwitch.getParent(),Control.desiredEnabled());
        if(joystickRadiusRow!=null)SettingsUi.enabled(joystickRadiusRow,Control.desiredEnabled()&&Control.joystickVisible());
        SettingsUi.enabled(mapTap,Control.desiredEnabled()&&Control.quickBallConfigured());
        for(View v:spoofGated)SettingsUi.enabled(v,Control.desiredEnabled());
    }

    private void refreshLocationStatus() {
        if(gameDim!=null)gameDim.set(GameDim.percent());
        if(gameDarkSwitch!=null&&gameDarkSwitch.isChecked()!=GameDim.dark())gameDarkSwitch.setChecked(GameDim.dark());
        if(taskAlerts!=null&&taskAlerts.isChecked()!=TaskAlerts.on())taskAlerts.setChecked(TaskAlerts.on());
        if(uiScale!=null)set(uiScale,"UI scale: "+Control.uiScalePercent()+"%");
        set(coords,String.format(Locale.US,"%.6f, %.6f",Control.engine.latitude,Control.engine.longitude));
        set(speedReadout,String.format(Locale.US,"%.1f km/h",Control.engine.speedKmh));
        if(statsCard!=null)statsCard.refresh(false);
        MotionEngine.RouteProgress route=Control.engine.routeProgress();
        locationSwitch.setChecked(Control.desiredEnabled());
        String movement=!Control.desiredEnabled()?"Your real location":Control.engine.enabled ? (Control.engine.walking ? "Walking" : "Location is set") : "Waiting for the game";
        if (route.total>1 && route.active) movement=String.format(Locale.US,"Route %d/%d  ·  %.0f m left",route.visited+1,route.total,route.remainingMeters);
        else if (route.total>1 && route.visited==route.total) movement="Route complete";
        set(homeStatus,movement);
        if(homeDot!=null)homeDot.setColor(telemetryColor());
        set(state,Control.connection + "\n" + movement + "  ·  coordinate reads " + Control.latitudeReads + "/" + Control.longitudeReads);
        // Only a page on screen asks for the name of the place. No line for the open sea or without a network.
        if(((View)placeStatus.getParent()).isShown()){
            String place=Control.desiredEnabled()?Places.label(activity,Control.engine.latitude,Control.engine.longitude):"";
            if(!place.isEmpty())set(placeStatus,"You are in "+place);
            placeStatus.setVisibility(place.isEmpty()?View.GONE:View.VISIBLE);
        }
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

    private void refreshTransfer() {
        status(quickSummaryStatus,Control.quickSummaryStatus());
        autoTransferSwitch.setChecked(Control.autoTransferEnabled());
        showKeepIv(false);showKeepLevel(false);
        for(int i=0;i<transferProtection.length;i++)transferProtection[i].setChecked((Control.transferProtect()&(1<<i))!=0);
        for(int i=0;i<3;i++){pvpKeep[i].setChecked(Control.pvpKeep(i));set(pvpRank[i],"Top "+Control.pvpRank(i));pvpRank[i].setEnabled(Control.pvpKeep(i));}
        if(transferKeepList!=null){String kept=Control.transferKeepSpecies();int n=kept.isEmpty()?0:kept.split(",").length;set(transferKeepList,n>0?"Custom keep list ("+n+")":"Custom keep list");}
        if(transferOverlaySwitch!=null){transferOverlaySwitch.setChecked(Control.transferOverlayEnabled());transferOverlaySwitch.setEnabled(Control.autoTransferEnabled());transferOverlaySwitch.setAlpha(1f);}
        if(evolveTransferSwitch!=null)evolveTransferSwitch.setChecked(Control.evolveTransferEnabled());
        set(evolveTransferStages,"Evolve: "+(Control.evolveTransferStages()==2?"all available stages":"once"));
        set(evolveTransferMaxCandy,"Max candy per evolution: "+(Control.evolveTransferMaxCandy()==0?"no limit":String.valueOf(Control.evolveTransferMaxCandy())));
        set(evolveTransferMode,"Applies to: "+(Control.evolveTransferMode()==1?"selected species only":"current transfer rules"));
        if(evolveTransferList!=null){String sel=Control.evolveTransferSpecies();int n=sel.isEmpty()?0:sel.split(",").length;set(evolveTransferList,n>0?"Selected species ("+n+")":"Selected species");}
        status(transferStatus,Control.transferStatus());
    }

    private void refreshVgpStatus() {
        vgpSwitch.setChecked(Control.vgpOverlay());status(vgpStatus,FriendlyStatus.of(Control.vgpStatus()));
    }

    private void refreshIncubation() {
        incubatorSwitch.setChecked(Control.autoIncubate());
        incubatorSwitch.setEnabled(Control.incubatorAvailable());
        set(incubatorPriority,"Priority: " + (Control.incubateLongest() ? "longest" : "shortest") + " distance");
        status(incubatorStatus,Control.autoIncubate() ? Control.incubatorStatus() : "");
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
    }

    private void refreshRocket() {
        for(int i=0;i<3;i++)rocketChoices[i].setChecked((Control.rocketOptionsSetting()&(1<<i))!=0);status(rocketStatus,Control.rocketStatus());
    }

    private void refreshItems() {
        set(itemSettings,"Auto-transfer items: "+(Control.itemTransferEnabled()?"On":"Off"));status(itemStatus,Control.itemStatus());
    }

    private void refreshQuickCatch() {
        berrySwitch.setChecked(Control.encounterBerryEnabled());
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
        return Control.joystickScalesWithUi()?"UI scale ("+scaledDefaultJoystickRadius()+" dp)":Control.joystickRadius()+" dp";
    }
    private void refreshLocationOptions() {
        for(int i=0;i<quickMenuChoices.length;i++)quickMenuChoices[i].setChecked(Control.quickMenuVisible(1<<i));
        if(!quickMenuDrag.dragging())arrangeQuickMenuList();
        refreshMapButtons();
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
        set(versionLabel,versionText());
    }

    // Indexed by IV mode: 0 off, 1 level and attack/defense/stamina, 2 level and percent, 3 all three.
    private static String storageIvLabel(){return "Pokémon storage list: "+IV_MODES[Control.storageIvMode()];}
    private static final String[] IV_MODES={"Off","Lv · 15/14/12","Lv · IV","Lv · IV · 15/14/12","Lv · IV · 15/14/12 · PvP"};

    private void refreshThrows() {
        set(throwGrade,"Throw rating: "+new String[]{"Off","Nice","Great","Excellent"}[Control.throwRating()]);
        throwGrade.setEnabled(Control.quickBallConfigured()&&Control.throwVariety()==0);
        set(throwVariety,"Throw variety: "+Control.THROW_VARIETY_LABELS[Control.throwVariety()]);
        throwVariety.setEnabled(Control.quickBallConfigured());
        curveSwitch.setChecked(Control.throwCurve());curveSwitch.setEnabled(Control.quickBallConfigured());
        alwaysHitSwitch.setChecked(Control.throwAlwaysHit());alwaysHitSwitch.setEnabled(Control.throwAlwaysHitReady() || Control.throwAlwaysHit());
        arSwitch.setChecked(Control.throwAr());arSwitch.setEnabled(Control.throwArReady());
        blockNonShinySwitch.setChecked(Control.blockNonShiny());
        catchChanceSwitch.setChecked(Control.catchChanceShown());autoBallSwitch.setChecked(Control.autoBall());
        set(autoBallTarget,"Auto ball target: "+Control.autoBallTarget()+"%");autoBallTarget.setEnabled(Control.autoBall());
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
