package dev.pgrazor;

import android.content.SharedPreferences;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.FrameLayout;
import android.view.View;
import android.view.ViewGroup;

/**
 * Makes an in-activity overlay draggable without losing its tap action.
 *
 * <p>The handle view is also the dragged target. A short movement threshold keeps a
 * tap from registering as a drag, so the handle's existing click listener still fires.
 * The resting place is stored as a fraction of the free track (parent size minus view
 * size) in an app-private {@code SharedPreferences}; fractions survive restarts and
 * keep the overlay on-screen after a rotation or any other relayout. An optional
 * follower (the VGP status pill) rides directly below the handle, clamped to the parent
 * and flipped above when there is no room, so the button and its pill stay coherent.
 */
public final class OverlayDrag implements View.OnTouchListener {
    private static final String PREFS = "pgrazor-overlays";
    private final ViewGroup parent;
    private final View view;
    private final View follower;
    private final SharedPreferences prefs;
    private final String key;
    private final int threshold, gap, defaultTop;
    private final SharedPreferences.OnSharedPreferenceChangeListener restored;
    private final View.OnLayoutChangeListener parentLayout, viewLayout, followerLayout;
    private float downX, downY, originX, originY;
    private boolean moved, dragging, longPressed, held, detached;
    private int longPressTimeout, pointer;
    private static final int LONG_PRESS_REPEAT_MS=1000;
    private Runnable onLongPress;
    private float requestedScale=1;
    Runnable placeDefault;

    static OverlayDrag attach(ViewGroup parent, View view, String key) { return new OverlayDrag(parent, view, null, key); }
    static OverlayDrag attach(ViewGroup parent, View view, View follower, String key) { return new OverlayDrag(parent, view, follower, key); }
    OverlayDrag enableLongPress() {
        if (onLongPress != null) return this;
        longPressTimeout = Math.max(1000, android.view.ViewConfiguration.getLongPressTimeout());
        onLongPress = () -> {
            if (!dragging || moved || !view.isShown() || !view.isEnabled()) return;
            if (view.performLongClick()) {
                longPressed = true;
                view.setPressed(false);
                if (dragging && !moved) view.postDelayed(onLongPress, LONG_PRESS_REPEAT_MS);
            }
        };
        return this;
    }
    private void cancelLongPress() { if (onLongPress != null) view.removeCallbacks(onLongPress); }

    private OverlayDrag(ViewGroup parent, View view, View follower, String key) {
        this.parent = parent; this.view = view; this.follower = follower; this.key = key;
        prefs = AccountProfiles.preferences(view.getContext().getApplicationContext(),PREFS);
        float density = view.getResources().getDisplayMetrics().density;
        threshold = android.view.ViewConfiguration.get(view.getContext()).getScaledTouchSlop(); gap = Math.round(6 * density);
        // A large top margin can consume the entire height while measuring a wrap-content child.
        FrameLayout.LayoutParams layout=view.getLayoutParams() instanceof FrameLayout.LayoutParams?
            (FrameLayout.LayoutParams)view.getLayoutParams():null;
        defaultTop=layout!=null&&(layout.gravity&Gravity.VERTICAL_GRAVITY_MASK)==Gravity.TOP?layout.topMargin:0;
        if(defaultTop!=0){layout.topMargin=0;view.setLayoutParams(layout);}
        restored=(source,name)->{
            if(name==null||name.equals(key+".fx")||name.equals(key+".fy"))refreshBounds();
        };
        prefs.registerOnSharedPreferenceChangeListener(restored);
        view.setOnTouchListener(this);
        view.setElevation(8 * density);
        viewLayout = (v,l,t,r,b,ol,ot,or,ob) -> refreshBounds();
        view.addOnLayoutChangeListener(viewLayout);
        parentLayout = (v,l,t,r,b,ol,ot,or,ob) -> {
            if(r-l!=or-ol||b-t!=ob-ot)refreshBounds();
        };
        parent.addOnLayoutChangeListener(parentLayout);
        if(follower!=null){
            followerLayout=(v,l,t,r,b,ol,ot,or,ob)->positionFollower(UiViewport.bounds(parent));
            follower.addOnLayoutChangeListener(followerLayout);
        }else followerLayout=null;
    }

    public boolean onTouch(View v,MotionEvent e){
        if(detached||held)return false;
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            cancelLongPress();
            downX=e.getRawX();downY=e.getRawY();pointer=e.getPointerId(0);
            originX=view.getX();originY=view.getY();
            moved=false;longPressed=false;dragging=true;view.setPressed(true);
            parent.requestDisallowInterceptTouchEvent(true);
            if(onLongPress!=null&&view.isLongClickable())view.postDelayed(onLongPress,longPressTimeout);
            return true;
        }
        if(!dragging)return true;
        if(action==MotionEvent.ACTION_CANCEL||e.getPointerCount()!=1||e.getPointerId(0)!=pointer){
            endGesture();
            refreshBounds();
            return true;
        }
        if(action!=MotionEvent.ACTION_MOVE&&action!=MotionEvent.ACTION_UP)return true;
        float dx=e.getRawX()-downX,dy=e.getRawY()-downY;
        if(!moved&&Math.hypot(dx,dy)>threshold){moved=true;cancelLongPress();}
        if(moved){
            view.setPressed(false);
            Rect safe=UiViewport.bounds(parent);
            place(originX+dx,originY+dy,safe);
            positionFollower(safe);
        }
        if(action==MotionEvent.ACTION_UP){
            boolean wasLongPressed=longPressed;
            endGesture();
            if(moved)save();else if(!wasLongPressed)v.performClick();
        }
        return true;
    }

    private void endGesture(){
        dragging=false;longPressed=false;cancelLongPress();view.setPressed(false);
        parent.requestDisallowInterceptTouchEvent(false);
    }

    private void place(float x,float y,Rect safe){
        view.setX(UiViewportPolicy.clamp(x,safe.left,safe.right,visualWidth(view)));
        view.setY(UiViewportPolicy.clamp(y,safe.top,safe.bottom,visualHeight(view)));
    }

    private float fraction(String suffix){
        try{return UiViewportPolicy.fraction(prefs.getFloat(key+suffix,0f));}
        catch(ClassCastException invalid){return 0f;}
    }

    private void save(){
        Rect safe=UiViewport.bounds(parent);
        if(safe.isEmpty())return;
        float x=UiViewportPolicy.positionFraction(view.getX(),safe.left,safe.right,visualWidth(view),fraction(".fx"));
        float y=UiViewportPolicy.positionFraction(view.getY(),safe.top,safe.bottom,visualHeight(view),fraction(".fy"));
        prefs.edit().putFloat(key+".fx",x).putFloat(key+".fy",y).apply();
    }

    private static void scale(View target,float requested,int width,int height){
        float fitted=UiViewportPolicy.fit(requested,target.getWidth(),target.getHeight(),width,height);
        target.setPivotX(0);target.setPivotY(0);target.setScaleX(fitted);target.setScaleY(fitted);
    }

    private void positionFollower(Rect safe){
        if(follower==null||follower.getWidth()==0||follower.getHeight()==0||safe.isEmpty())return;
        int above=Math.round(view.getY())-safe.top,below=safe.height()-above-visualHeight(view);
        int spacing=Math.round(gap*requestedScale);
        int height=Math.max(1,Math.max(above,below)-spacing);
        scale(follower,requestedScale,safe.width(),height);
        int fw=visualWidth(follower),fh=visualHeight(follower);
        float y=below>=fh+spacing?view.getY()+visualHeight(view)+spacing:view.getY()-spacing-fh;
        follower.setX(UiViewportPolicy.clamp(view.getX(),safe.left,safe.right,fw));
        follower.setY(UiViewportPolicy.clamp(y,safe.top,safe.bottom,fh));
    }

    String key(){return key;}
    boolean hasSaved(){return prefs.contains(key+".fx")||prefs.contains(key+".fy");}
    Runnable reset(){
        if(detached||!hasSaved())return null;
        float x=fraction(".fx"),y=fraction(".fy");
        prefs.edit().remove(key+".fx").remove(key+".fy").apply();
        refreshBounds();
        return ()->{
            if(detached||hasSaved())return;
            prefs.edit().putFloat(key+".fx",x).putFloat(key+".fy",y).apply();
            refreshBounds();
        };
    }
    void hold(){held=true;if(dragging)endGesture();}
    void cancelResize(){held=false;refreshBounds();}
    void release(){
        if(detached||!held)return;
        held=false;
        Rect safe=UiViewport.bounds(parent);
        if(safe.isEmpty())return;
        scale(view,requestedScale,safe.width(),safe.height());
        place(view.getX(),view.getY(),safe);save();positionFollower(safe);
    }
    void fitToBounds(float requested){requestedScale=requested;refreshBounds();}
    static int visualWidth(View view){return Math.round(view.getWidth()*view.getScaleX());}
    static int visualHeight(View view){return Math.round(view.getHeight()*view.getScaleY());}

    private void refreshBounds(){
        if(detached||held||view.getWidth()==0||view.getHeight()==0)return;
        Rect safe=UiViewport.bounds(parent);
        if(safe.isEmpty())return;
        scale(view,requestedScale,safe.width(),safe.height());
        int width=visualWidth(view),height=visualHeight(view);
        if(dragging)place(view.getX(),view.getY(),safe);
        else if(hasSaved()){
            place(UiViewportPolicy.restore(fraction(".fx"),safe.left,safe.right,width),
                UiViewportPolicy.restore(fraction(".fy"),safe.top,safe.bottom,height),safe);
        }else if(placeDefault!=null)placeDefault.run();
        else{
            float x=view.getLeft(),y=view.getTop()+defaultTop;
            if(view.getLayoutParams() instanceof FrameLayout.LayoutParams){
                int gravity=((FrameLayout.LayoutParams)view.getLayoutParams()).gravity;
                if(gravity>=0){
                    int horizontal=Gravity.getAbsoluteGravity(gravity,view.getLayoutDirection())&Gravity.HORIZONTAL_GRAVITY_MASK;
                    if(horizontal==Gravity.RIGHT)x+=view.getWidth()-width;
                    if(horizontal==Gravity.CENTER_HORIZONTAL)x+=(view.getWidth()-width)/2f;
                    if((gravity&Gravity.VERTICAL_GRAVITY_MASK)==Gravity.BOTTOM)y+=view.getHeight()-height;
                }
            }
            place(x,y,safe);
        }
        positionFollower(safe);
    }

    /** Drop the hierarchy listeners when the pad is torn down so the decor view keeps no stale references. */
    void detach() {
        detached=true;if(dragging)endGesture();
        prefs.unregisterOnSharedPreferenceChangeListener(restored);
        parent.removeOnLayoutChangeListener(parentLayout);
        view.removeOnLayoutChangeListener(viewLayout);
        view.setOnTouchListener(null);
        if (follower != null) follower.removeOnLayoutChangeListener(followerLayout);
    }
}
