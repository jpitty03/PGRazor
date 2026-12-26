package dev.pgrazor;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Compact vertical icon+text quick menu toggled by the R launcher (PGSharp-style).
 * Icons are the shared {@link MenuIcon} glyphs, also used by the settings home screen. Theme and the
 * walking-speed caption follow {@link Control}; map/autowalk/location actions are delegated
 * to the host through {@link Listener} so map handling is never duplicated here.
 */
public final class QuickMenu {
    public interface Listener {
        void onMap();
        /** Cycles the walk speed and returns the new value (km/h); the caption refreshes from it. */
        double onCycleWalkSpeed();
        void onAutoWalk();
        void onGameRoutes();
        void onFeeds();
        void onFavorites();
        void onHotspots();
        void onTeleport();
        void onAccounts();
        void onSettings();
        /** Asks to hide every PGRazor overlay (three fingers on screen show them again). */
        void onHideOverlays();
    }

    static final class Entry {
        final String label;
        final int icon;
        Entry(String label, int icon) { this.label = label; this.icon = icon; }
    }

    // Both the popup and the customizer use this append-only order. The saved bit is
    // 1 << index, independent of the icon ID and the user's drag order.
    static final Entry[] CUSTOMIZABLE = {
        new Entry("Map", MenuIcon.MAP),
        new Entry("Walking speed", MenuIcon.WALK),
        new Entry("Autowalk", MenuIcon.AUTOWALK),
        new Entry("In-game Routes", MenuIcon.ROUTES),
        new Entry("Feeds", MenuIcon.FEEDS),
        new Entry("Favorites", MenuIcon.FAVORITES),
        new Entry("Hotspots", MenuIcon.HOTSPOTS),
        new Entry("Teleport", MenuIcon.TELEPORT),
        new Entry("Switch account", MenuIcon.ACCOUNTS),
        new Entry("Events", MenuIcon.EVENTS),
        new Entry("Automation", MenuIcon.AUTOMATION),
        new Entry("Research", MenuIcon.RESEARCH),
        new Entry("Hide overlay", MenuIcon.HIDE),
        new Entry("Auto throw", MenuIcon.CATCH),
        new Entry("Game map tap", MenuIcon.MAP_TAP),
        new Entry("Send & Open Gifts", MenuIcon.BOX),
        new Entry("Autopilot: shinies only", MenuIcon.SHINY),
        new Entry("Transfer catches", MenuIcon.BAG),
        new Entry("Mini window", MenuIcon.PIP)
    };
    private static final Entry SETTINGS = new Entry("Settings", MenuIcon.SETTINGS);
    private static final int AUTO_THROW_BIT = 8192, MAP_TAP_BIT = 16384, GIFTS_BIT = 32768, SHINY_ONLY_BIT = 65536, AUTO_TRANSFER_BIT = 131072, PIP_BIT = 262144;
    private static final String[] MAP_TAP_LABELS = {"Off", "Walk", "Teleport", "Walk / double tap teleport"};
    private final List<View> rows = new ArrayList<>();
    private final List<Integer> visibilityBits = new ArrayList<>();
    private int appliedHidden = -1;
    private int[] appliedOrder;
    private int appliedIconMode = -1;
    private int shownX=-1,shownY=-1,shownWidth=-1,shownHeight=-1;
    private final Activity activity;
    private final Listener listener;
    private final ViewGroup parent;
    private final View anchor;
    private final FrameLayout root;
    private final ImageView backdrop;
    private final View tint;
    private final LinearLayout card;
    private final ScrollView viewport;
    private final Dialog popup;
    private final Handler backdropHandler=new Handler(Looper.getMainLooper());
    private final Runnable nextBackdrop=this::captureBackdrop;
    private boolean copyingBackdrop;
    private TextView walkLabel, autoThrowLabel, mapTapLabel, shinyOnlyLabel, autoTransferLabel;
    private final List<TextView> rowLabels = new ArrayList<>();
    private final List<MenuIcon> rowIcons = new ArrayList<>();
    private static final int CARD_WIDTH = 208;
    private static final int ICON_CARD_WIDTH = 72;
    private int appliedRowLimit = -1;
    private final View.OnLayoutChangeListener parentLayoutListener=(v,l,t,r,b,ol,ot,or,ob)->{
        if(isShowing()&&(r-l!=or-ol||b-t!=ob-ot))position();
    };

    public QuickMenu(Activity activity, ViewGroup parent, View anchor, Listener listener) {
        this.activity = activity; this.parent=parent; this.anchor = anchor; this.listener = listener;
        root = new FrameLayout(activity);
        root.setOutlineProvider(new ViewOutlineProvider(){
            @Override public void getOutline(View view,android.graphics.Outline outline){
                outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),dp(Theme.RADIUS_CARD));
            }
        });
        root.setClipToOutline(true);
        backdrop=new ImageView(activity);
        backdrop.setScaleType(ImageView.ScaleType.FIT_XY);
        if(Build.VERSION.SDK_INT>=31)backdrop.setRenderEffect(RenderEffect.createBlurEffect(dp(18),dp(18),Shader.TileMode.CLAMP));
        root.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));
        tint=new View(activity);
        root.addView(tint,new FrameLayout.LayoutParams(-1,-1));

        card = new LinearLayout(activity); card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, dp(6), 0, dp(6));
        card.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        card.setDividerDrawable(SettingsUi.hairline(activity));
        card.setDividerPadding(dp(12));
        // Rows are made in entry-ID order (CUSTOMIZABLE), then placed by the saved order in arrange().
        row(1, listener::onMap);
        LinearLayout walkRow = row(2, this::onWalk); walkLabel = (TextView) walkRow.getChildAt(2);
        row(4, listener::onAutoWalk);
        row(8, listener::onGameRoutes);
        row(16, listener::onFeeds);
        row(32, listener::onFavorites);
        row(64, listener::onHotspots);
        row(128, listener::onTeleport);
        row(256, listener::onAccounts);
        row(512, () -> dev.pgrazor.events.EventPanel.showSelector(activity, Control.darkTheme()));
        row(1024, () -> AutomationPanel.show(activity));
        row(2048, () -> ResearchSettings.show(activity));
        row(4096, listener::onHideOverlays);
        LinearLayout throwRow = row(AUTO_THROW_BIT, () -> {
            Control.setAutoThrow(!Control.autoThrow()); updateControls();
        });
        autoThrowLabel = (TextView) throwRow.getChildAt(1);
        LinearLayout tapRow = row(MAP_TAP_BIT, () -> {
            Control.setMapTapMode((Control.mapTapMode()+1)%MAP_TAP_LABELS.length); updateControls();
        });
        mapTapLabel = (TextView) tapRow.getChildAt(1);
        row(GIFTS_BIT, () -> GiftBatchDialog.show(activity));
        // Autopilot's "Catch only shinies" option (no other catching reads it); it stays open like the other toggles.
        LinearLayout shinyRow = row(SHINY_ONLY_BIT, () -> {
            SmartCatchSettings.setShinyOnly(!SmartCatchSettings.shinyOnly()); updateControls();
        });
        shinyOnlyLabel = (TextView) shinyRow.getChildAt(1);
        // The Pokémon & Transfer "Transfer new catches" switch (not item cleanup); it stays open like the other toggles.
        LinearLayout transferRow = row(AUTO_TRANSFER_BIT, () -> {
            Control.setAutoTransferEnabled(!Control.autoTransferEnabled()); updateControls();
        });
        autoTransferLabel = (TextView) transferRow.getChildAt(1);
        // The game in Android's picture-in-picture window; its expand button brings it back.
        row(PIP_BIT, () -> { hide(); PipMode.enter(activity); });
        row(0, listener::onSettings);
        arrange(1);
        viewport=new ScrollView(activity);viewport.setFillViewport(false);
        viewport.addView(card,new ScrollView.LayoutParams(-1,-2));
        root.addView(viewport,new FrameLayout.LayoutParams(-1,-1));
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(isShowing()&&(r-l!=or-ol||b-t!=ob-ot))position();});
        root.setOnApplyWindowInsetsListener((v,insets)->{if(isShowing())viewport.post(this::position);return insets;});
        parent.addOnLayoutChangeListener(parentLayoutListener);

        popup=new Dialog(activity,android.R.style.Theme_Material_Panel);
        popup.setContentView(root,new ViewGroup.LayoutParams(-1,-1));
        popup.setCancelable(true);popup.setCanceledOnTouchOutside(true);
        popup.setOnDismissListener(d->{
            shownX=shownY=shownWidth=shownHeight=-1;
            backdropHandler.removeCallbacks(nextBackdrop);
            backdrop.setImageDrawable(null);
        });
        Window popupWindow=popup.getWindow();
        if(popupWindow!=null){
            popupWindow.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
            popupWindow.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            popupWindow.setDimAmount(0);popupWindow.setGravity(Gravity.TOP|Gravity.LEFT);popupWindow.setWindowAnimations(0);
            configureWindow(popupWindow);
        }
        applyTheme();
    }

    private LinearLayout row(int visibilityBit, Runnable action) {
        Entry entry = visibilityBit == 0 ? SETTINGS : CUSTOMIZABLE[Integer.numberOfTrailingZeros(visibilityBit)];
        boolean walk = entry.icon == MenuIcon.WALK;
        LinearLayout r = new LinearLayout(activity); r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL); r.setMinimumHeight(dp(48)); r.setPadding(dp(12), dp(4), dp(14), dp(4));
        MenuIcon icon = new MenuIcon(activity, entry.icon);
        r.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = new TextView(activity); t.setText(walk ? "Walk" : entry.label); t.setTextSize(14); t.setPadding(dp(12), 0, dp(8), 0);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (walk) {
            TextView speed = new TextView(activity); speed.setTextSize(12); speed.setTypeface(Theme.mono()); speed.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(speed, new LinearLayout.LayoutParams(-2, -2));
        }
        r.setClickable(true); r.setFocusable(true);
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(Theme.rippleColor()), null, SettingsUi.rounded(activity, 0xffffffff, 8)));
        r.setOnClickListener(v -> {
            if(requiresSpoofing(visibilityBit)&&!Control.desiredEnabled()){
                Toast.makeText(activity,"Turn on Location spoofing to use this.",Toast.LENGTH_SHORT).show();
                return;
            }
            boolean closesMenu=!walk&&visibilityBit!=AUTO_THROW_BIT&&visibilityBit!=MAP_TAP_BIT&&visibilityBit!=SHINY_ONLY_BIT&&visibilityBit!=AUTO_TRANSFER_BIT;
            // Dismiss synchronously, then invoke the action in this click. Deferring through
            // the popup's OnDismiss callback can race activity/dialog lifecycle transitions.
            if(closesMenu&&popup.isShowing())hide();
            action.run();
        });
        rows.add(r); visibilityBits.add(visibilityBit);
        rowIcons.add(icon); rowLabels.add(t);
        return r;
    }

    // Match the live shortcut even when its row is hidden, especially Map vs. Game map tap.
    static void updateIconState(int bit, MenuIcon icon) {
        if (bit == AUTO_THROW_BIT) icon.setOff(!Control.autoThrow());
        else if (bit == MAP_TAP_BIT) {
            int mode = Control.mapTapMode();
            icon.setMode(mode);
            icon.setOff(mode == 0);
        } else if (bit == SHINY_ONLY_BIT) icon.setOff(!SmartCatchSettings.shinyOnly());
        else if (bit == AUTO_TRANSFER_BIT) icon.setOff(!Control.autoTransferEnabled());
    }

    private static boolean requiresSpoofing(int bit) {
        return bit==1||bit==2||bit==4||bit==8||bit==16||bit==32||bit==64||bit==128||bit==MAP_TAP_BIT;
    }

    private void onWalk() {
        listener.onCycleWalkSpeed();
        updateWalk();
        // Keep the menu open so the user can keep cycling the speed quickly.
    }
    private void updateWalk() {
        if (walkLabel == null) return;
        String text = String.format(Locale.US, "%.1f km/h", Control.engine.speedKmh);
        if (!text.contentEquals(walkLabel.getText())) walkLabel.setText(text);
    }

    private void updateControls() {
        String throwing = "Auto throw: " + (Control.autoThrow() ? "On" : "Off");
        String tapping = "Map tap: " + MAP_TAP_LABELS[Control.mapTapMode()];
        String shinies = "Autopilot shinies only: " + (SmartCatchSettings.shinyOnly() ? "On" : "Off");
        String transfer = "Transfer catches: " + (Control.autoTransferEnabled() ? "On" : "Off");
        boolean changed = !throwing.contentEquals(autoThrowLabel.getText()) || !tapping.contentEquals(mapTapLabel.getText()) || !shinies.contentEquals(shinyOnlyLabel.getText())
            || !transfer.contentEquals(autoTransferLabel.getText());
        if(!transfer.contentEquals(autoTransferLabel.getText()))autoTransferLabel.setText(transfer);
        if(!shinies.contentEquals(shinyOnlyLabel.getText()))shinyOnlyLabel.setText(shinies);
        if(!throwing.contentEquals(autoThrowLabel.getText()))autoThrowLabel.setText(throwing);
        if(!tapping.contentEquals(mapTapLabel.getText()))mapTapLabel.setText(tapping);
        boolean spoofing=Control.desiredEnabled(),compact=Control.quickMenuIconsOnly();
        for(int i=0;i<rowIcons.size();i++){
            int bit=visibilityBits.get(i);
            boolean blocked=requiresSpoofing(bit)&&!spoofing;
            View row=rows.get(i);
            float alpha=blocked?.45f:1f;
            if(row.getAlpha()!=alpha)row.setAlpha(alpha);
            MenuIcon icon=rowIcons.get(i);
            if(icon.disabled!=blocked){icon.disabled=blocked;icon.invalidate();}
            int labelColor=blocked?Theme.muted():Theme.ink();
            if(rowLabels.get(i).getCurrentTextColor()!=labelColor)rowLabels.get(i).setTextColor(labelColor);
            updateIconState(bit,icon);
            if(compact){
                String description=bit==MAP_TAP_BIT?"Map tap, "+MAP_TAP_LABELS[Control.mapTapMode()]
                    :bit==AUTO_THROW_BIT?"Auto throw, "+(Control.autoThrow()?"On":"Off")
                    :bit==SHINY_ONLY_BIT?"Autopilot shinies only, "+(SmartCatchSettings.shinyOnly()?"On":"Off")
                    :bit==AUTO_TRANSFER_BIT?"Transfer catches, "+(Control.autoTransferEnabled()?"On":"Off")
                    :rowLabels.get(i).getText().toString();
                String spoken=blocked?description+". Turn on Location spoofing to use this.":description;
                if(!spoken.contentEquals(row.getContentDescription()))row.setContentDescription(spoken);
            }
        }
        if(changed && isShowing())card.post(this::position);
    }

    private int appliedColumns;
    private boolean grid(){return Control.quickMenuIconsOnly() && Control.quickMenuGrid();}
    private int menuWidth(){return dp(grid()?CARD_WIDTH:Control.quickMenuIconsOnly()?ICON_CARD_WIDTH:CARD_WIDTH);}
    private void arrange(int columns){
        int[] order=Control.quickMenuOrder();
        int hidden=Control.quickMenuHidden();
        if(columns==appliedColumns && hidden==appliedHidden && java.util.Arrays.equals(order,appliedOrder))return;
        appliedColumns=columns;appliedOrder=order;appliedHidden=hidden;
        for(View row:rows)if(row.getParent()!=null)((ViewGroup)row.getParent()).removeView(row);
        card.removeAllViews();
        LinearLayout line=null;
        int visible=0;
        for(int i=0;i<=order.length;i++){
            int id=i==order.length?CUSTOMIZABLE.length:order[i];
            if(id<0 || id>=rows.size() || (hidden&visibilityBits.get(id))!=0)continue;
            View row=rows.get(id);
            if(columns==1){
                card.addView(row,new LinearLayout.LayoutParams(-1,-2));
                continue;
            }
            if(visible++%columns==0){
                line=new LinearLayout(activity);
                line.setWeightSum(columns);
                card.addView(line,new LinearLayout.LayoutParams(-1,-2));
            }
            line.addView(row,new LinearLayout.LayoutParams(0,-1,1f));
        }
    }

    private void updateVisibility() {
        if(isShowing())card.post(this::position);
    }
    public void onRefresh() { updateIconMode(); if (isShowing()) {updateVisibility();updateWalk();updateControls();} }
    public void applyScale(float scale){viewport.setPivotX(0);viewport.setPivotY(0);viewport.setScaleX(scale);viewport.setScaleY(scale);if(isShowing())card.post(this::position);}
    public boolean isShowing() { return popup.isShowing(); }
    public void toggle() { if (isShowing()) hide(); else show(); }
    public void hide() { if(popup.isShowing())popup.dismiss(); }
    public void show() {
        updateIconMode();
        updateVisibility();
        updateWalk();
        updateControls();
        viewport.scrollTo(0,0);
        position();
        if(!popup.isShowing())popup.show();
        position();
        configureWindow(popup.getWindow());
        backdropHandler.removeCallbacks(nextBackdrop);
        backdropHandler.post(nextBackdrop);
    }
    private void updateIconMode() {
        boolean compact=Control.quickMenuIconsOnly();
        int mode=grid()?2:compact?1:0;
        int limit=Control.quickMenuRows();
        if(appliedIconMode==mode&&appliedRowLimit==limit)return;
        appliedIconMode=mode;
        appliedRowLimit=limit;
        int width=menuWidth();
        ViewGroup.LayoutParams params=viewport.getLayoutParams();
        if(params.width!=width){params.width=width;viewport.setLayoutParams(params);}
        for(int i=0;i<rows.size();i++){
            LinearLayout row=(LinearLayout)rows.get(i); boolean speed=i==1;
            row.setOrientation(compact&&speed?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
            row.setGravity(compact?Gravity.CENTER:Gravity.CENTER_VERTICAL);
            row.setMinimumWidth(dp(compact&&!grid()?ICON_CARD_WIDTH:0));
            row.setMinimumHeight(dp(limit>Control.QUICK_MENU_DEFAULT_ROWS?48:56));
            row.setPadding(compact?0:dp(12),dp(4),compact?0:dp(14),dp(4));
            View icon=rowIcons.get(i);ViewGroup.LayoutParams ip=icon.getLayoutParams();ip.width=ip.height=dp(compact?24:20);icon.setLayoutParams(ip);
            for(int child=1;child<((ViewGroup)row).getChildCount();child++){
                boolean keepSpeed=compact&&speed&&child==2;
                ((ViewGroup)row).getChildAt(child).setVisibility(compact&&!keepSpeed?View.GONE:View.VISIBLE);
            }
            if(speed&&((ViewGroup)row).getChildCount()>2){TextView speedLabel=(TextView)((ViewGroup)row).getChildAt(2);speedLabel.setTextSize(compact?9:12);speedLabel.setIncludeFontPadding(false);speedLabel.setGravity(Gravity.CENTER);}
            row.setContentDescription(compact?rowLabels.get(i).getText():null);
            row.setClickable(true);row.setFocusable(true);
        }
        if(isShowing())card.post(this::position);
    }
    private void position() {
        android.graphics.Rect safe=UiViewport.bounds(parent);
        if(safe.width()<=0||safe.height()<=0)return;
        int margin=dp(8);safe.inset(Math.min(margin,safe.width()/4),Math.min(margin,safe.height()/4));
        float scale=Math.max(.01f,viewport.getScaleX());
        int[] anchorPos=new int[2],parentPos=new int[2];anchor.getLocationOnScreen(anchorPos);parent.getLocationOnScreen(parentPos);
        int ax=anchorPos[0]-parentPos[0],ay=anchorPos[1]-parentPos[1];
        android.graphics.Rect anchorRect=new android.graphics.Rect(ax,ay,ax+OverlayDrag.visualWidth(anchor),ay+OverlayDrag.visualHeight(anchor));
        int gap=dp(8),desiredWidth=menuWidth();
        // Measure the enabled shortcuts in their saved order. Wrapped labels can take
        // more than one line, so a fixed pixel cap cannot reliably fit the requested rows.
        measureCard(desiredWidth);
        int desiredHeight=fullRowHeight(card.getMeasuredHeight());
        android.graphics.Rect[] spaces={
            new android.graphics.Rect(safe.left,Math.min(safe.bottom,anchorRect.bottom+gap),safe.right,safe.bottom),
            new android.graphics.Rect(safe.left,safe.top,safe.right,Math.max(safe.top,anchorRect.top-gap)),
            new android.graphics.Rect(Math.min(safe.right,anchorRect.right+gap),safe.top,safe.right,safe.bottom),
            new android.graphics.Rect(safe.left,safe.top,Math.max(safe.left,anchorRect.left-gap),safe.bottom)
        };
        int chosen=-1;long bestArea=-1;
        for(int i=0;i<spaces.length;i++){
            android.graphics.Rect space=spaces[i];int availW=Math.max(0,space.width()),availH=Math.max(0,space.height());long area=(long)availW*availH;
            if(availW>=Math.round(desiredWidth*scale)&&availH>=Math.round(desiredHeight*scale)){chosen=i;break;}
            if(availW>=Math.round(dp(ICON_CARD_WIDTH)*scale)&&availH>=Math.round(dp(120)*scale)&&area>bestArea){chosen=i;bestArea=area;}
        }
        if(chosen<0)for(int i=0;i<spaces.length;i++){long area=(long)Math.max(0,spaces[i].width())*Math.max(0,spaces[i].height());if(area>bestArea){chosen=i;bestArea=area;}}
        if(chosen<0)return;
        android.graphics.Rect space=spaces[chosen];
        int width=Math.max(1,Math.min(desiredWidth,UiViewportPolicy.menuExtent(desiredWidth,space.width(),scale)));
        if(width!=desiredWidth)measureCard(width);
        int wantedHeight=card.getMeasuredHeight();
        int maxHeight=UiViewportPolicy.menuExtent(wantedHeight,space.height(),scale);
        int height=fullRowHeight(maxHeight);
        if(chosen==0||chosen==1){
            int expandedMax=UiViewportPolicy.menuExtent(wantedHeight,safe.height(),scale);
            int expandedHeight=fullRowHeight(expandedMax);
            // When the launcher takes just enough space to hide another whole row,
            // use the full safe height and let the open menu cover the launcher.
            if(expandedHeight-height>=dp(48)){
                space=new android.graphics.Rect(space.left,safe.top,space.right,safe.bottom);
                height=expandedHeight;
            }
        }
        int viewportHeight=height;
        ViewGroup.LayoutParams vlp=viewport.getLayoutParams();
        if(vlp.width!=width||vlp.height!=viewportHeight){vlp.width=width;vlp.height=viewportHeight;viewport.setLayoutParams(vlp);}
        int cardWidth=Math.round(width*scale),cardHeight=Math.round(height*scale);float centerX=(anchorRect.left+anchorRect.right)/2f,centerY=(anchorRect.top+anchorRect.bottom)/2f;
        float rawX,rawY;
        if(chosen==0){rawX=centerX-cardWidth/2f;rawY=space.top;}
        else if(chosen==1){rawX=centerX-cardWidth/2f;rawY=space.bottom-cardHeight;}
        else if(chosen==2){rawX=space.left;rawY=centerY-cardHeight/2f;}
        else {rawX=space.right-cardWidth;rawY=centerY-cardHeight/2f;}
        int x=Math.round(Math.max(space.left,Math.min(Math.max(space.left,space.right-cardWidth),rawX)));
        int y=Math.round(Math.max(space.top,Math.min(Math.max(space.top,space.bottom-cardHeight),rawY)));
        Window w=popup.getWindow();
        int screenX=parentPos[0]+x,screenY=parentPos[1]+y;
        if(w!=null&&(screenX!=shownX||screenY!=shownY||cardWidth!=shownWidth||cardHeight!=shownHeight)){
            w.setLayout(cardWidth,cardHeight);android.view.WindowManager.LayoutParams a=w.getAttributes();
            a.gravity=Gravity.TOP|Gravity.LEFT;a.x=screenX;a.y=screenY;w.setAttributes(a);
        }
        shownX=screenX;shownY=screenY;shownWidth=cardWidth;shownHeight=cardHeight;
    }
    private void measureCard(int width){
        arrange(grid()?UiViewportPolicy.gridColumns(width,dp(48)):1);
        card.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
    }
    private int fullRowHeight(int maxHeight){
        int used=card.getPaddingTop(),visible=0,total=0;
        int divider=card.getDividerDrawable()==null?0:Math.max(0,card.getDividerDrawable().getIntrinsicHeight());
        for(int i=0;i<card.getChildCount();i++){
            View row=card.getChildAt(i);
            if(row.getVisibility()==View.GONE)continue;
            total++;
            if(visible==appliedRowLimit)break;
            int next=used+row.getMeasuredHeight()+(visible>0?divider:0);
            if(next>maxHeight)break;
            used=next;visible++;
        }
        // End at the last complete row. Bottom padding would reveal the divider
        // belonging to the next row through the scroll viewport.
        return visible>0?Math.max(1,Math.min(maxHeight,used+(visible==total?card.getPaddingBottom():0))):maxHeight;
    }
    public void destroy() {
        hide();
        parent.removeOnLayoutChangeListener(parentLayoutListener);
    }

    public void applyTheme() {
        Window window=popup.getWindow();
        if(window!=null)window.setBackgroundDrawable(SettingsUi.rounded(activity,android.graphics.Color.TRANSPARENT,Theme.RADIUS_CARD));
        tint.setBackground(SettingsUi.rounded(activity,Theme.surface(),Theme.RADIUS_CARD));
        backdrop.setVisibility(Theme.translucent()&&Build.VERSION.SDK_INT>=31?View.VISIBLE:View.GONE);
        root.setForeground(SettingsUi.shape(activity,android.graphics.Color.TRANSPARENT,Theme.RADIUS_CARD,Theme.border()));
        configureWindow(window);
        card.setDividerDrawable(SettingsUi.hairline(activity));
        for (int i = 0; i < rowLabels.size(); i++) {
            rowLabels.get(i).setTextColor(Theme.ink());
            rowIcons.get(i).invalidate();
        }
        if (walkLabel != null) walkLabel.setTextColor(Theme.accent());
        if(isShowing()){
            updateControls();
            backdropHandler.removeCallbacks(nextBackdrop);
            backdropHandler.post(nextBackdrop);
        }
    }

    private void configureWindow(Window window){
        if(window!=null)window.setClipToOutline(true);
        Theme.configureAcrylicWindow(window,activity);
        if(window!=null&&Build.VERSION.SDK_INT>=31)window.setBackgroundBlurRadius(0);
    }

    private SurfaceView gameSurface(View view){
        if(view instanceof SurfaceView&&view.isShown()&&view.getWidth()>0&&view.getHeight()>0)return (SurfaceView)view;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++){
                SurfaceView found=gameSurface(group.getChildAt(i));
                if(found!=null)return found;
            }
        }
        return null;
    }

    private void captureBackdrop(){
        if(!popup.isShowing()||backdrop.getVisibility()!=View.VISIBLE||copyingBackdrop)return;
        SurfaceView surface=gameSurface(parent);
        if(surface==null||shownWidth<1||shownHeight<1){
            backdropHandler.postDelayed(nextBackdrop,500);
            return;
        }
        int[] origin=new int[2];surface.getLocationOnScreen(origin);
        Rect area=new Rect(shownX-origin[0],shownY-origin[1],shownX-origin[0]+shownWidth,shownY-origin[1]+shownHeight);
        if(!area.intersect(0,0,surface.getWidth(),surface.getHeight())){
            backdropHandler.postDelayed(nextBackdrop,500);
            return;
        }
        Bitmap frame=Bitmap.createBitmap(Math.max(1,shownWidth/4),Math.max(1,shownHeight/4),Bitmap.Config.ARGB_8888);
        copyingBackdrop=true;
        try{
            PixelCopy.request(surface,area,frame,result->{
                copyingBackdrop=false;
                if(result==PixelCopy.SUCCESS&&popup.isShowing()&&backdrop.getVisibility()==View.VISIBLE)backdrop.setImageBitmap(frame);
                else frame.recycle();
                if(popup.isShowing())backdropHandler.postDelayed(nextBackdrop,250);
            },backdropHandler);
        }catch(RuntimeException unavailable){
            copyingBackdrop=false;frame.recycle();
            if(popup.isShowing())backdropHandler.postDelayed(nextBackdrop,1000);
        }
    }

    private int dp(float x) { return Math.round(x * activity.getResources().getDisplayMetrics().density); }
}
