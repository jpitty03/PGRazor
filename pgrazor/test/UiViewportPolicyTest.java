package dev.pgrazor;

public final class UiViewportPolicyTest {
    public static void main(String[] args){
        testLauncherAndJoystick();
        testSavedPositions();
        testDialogHeight();
        testPinnedSettings();
        int cases=0;
        for(int widthDp:new int[]{240,280,320,360,412,600,840})
        for(int heightDp:new int[]{240,320,480,640,960})
        for(float density:new float[]{.75f,1f,1.5f,2f,3f,4f})
        for(float font:new float[]{1f,1.3f,2f,3f})
        for(float requested:new float[]{.5f,1f,1.5f,2f}){
            int left=Math.round(24*density),top=Math.round(32*density);
            int right=Math.round(widthDp*density)-left,bottom=Math.round(heightDp*density)-Math.round(48*density);
            int aw=right-left,ah=bottom-top;
            int vw=Math.round(210*density),vh=Math.round(112*density*font);
            float scale=UiViewportPolicy.fit(requested,vw,vh,aw,ah);
            int fw=Math.round(vw*scale),fh=Math.round(vh*scale);
            if(fw>aw||fh>ah||scale>requested||scale<=0||!Float.isFinite(scale))throw new AssertionError("overlay cannot fit");
            for(float position:new float[]{-1000,0,left,(left+right)/2f,right,100000}){
                float x=UiViewportPolicy.clamp(position,left,right,fw),y=UiViewportPolicy.clamp(position,top,bottom,fh);
                if(x<left||x+fw>right||y<top||y+fh>bottom)throw new AssertionError("cutout/bars clamp");
            }
            int mw=UiViewportPolicy.menuExtent(Math.round(190*density),aw,requested);
            int mh=UiViewportPolicy.menuExtent(Math.round(12*48*density*font),ah,requested);
            if(Math.round(mw*requested)>aw||Math.round(mh*requested)>ah)throw new AssertionError("menu viewport overflow");
            // Restoring a normalized drag position after rotation keeps the control reachable.
            for(float fraction:new float[]{0,.25f,.5f,1}){
                int rotatedWidth=ah,rotatedHeight=aw;
                float rs=UiViewportPolicy.fit(requested,vw,vh,rotatedWidth,rotatedHeight);
                int rw=Math.round(vw*rs),rh=Math.round(vh*rs);
                float x=UiViewportPolicy.restore(fraction,0,rotatedWidth,rw);
                float y=UiViewportPolicy.restore(fraction,0,rotatedHeight,rh);
                if(x<0||x+rw>rotatedWidth||y<0||y+rh>rotatedHeight)throw new AssertionError("rotation restore");
            }
            cases++;
        }
        System.out.println("PASS UiViewportPolicy: "+cases+" combinations; 240-840dp, portrait/landscape, density .75-4, font scale 1-3, UI scale .5-2, cutout/system bars, scrolling viewport and rotation");
    }
    private static void testPinnedSettings(){
        int[] rows={48,60,48,48};
        // 48 for Settings, two 6px edges and one divider per shortcut.
        expectMenu(rows,0,20,640,60,false);
        expectMenu(rows,1,20,640,109,false);
        expectMenu(rows,4,20,268,268,false);
        // A wrapped second label must fit completely or wait for scrolling.
        expectMenu(rows,4,20,267,241,true);
        expectMenu(rows,4,20,192,192,true);
        expectMenu(rows,4,20,191,131,true);
        expectMenu(rows,4,3,640,192,true);
        expectMenu(rows,4,1,640,131,true);
        expectMenu(rows,4,2,640,131,true);
        expectMenu(rows,4,20,80,131,true);
        int[] all=new int[19];
        java.util.Arrays.fill(all,48);
        expectMenu(all,19,20,991,991,false);
        expectMenu(all,19,10,991,523,true);
    }
    private static void expectMenu(int[] rows,int count,int limit,int available,int height,boolean scroll){
        UiViewportPolicy.QuickMenuSize size=new UiViewportPolicy.QuickMenuSize(rows,count,limit,48,1,6,14,available);
        if(size.height!=height||size.scroll!=scroll)throw new AssertionError("menu height="+size.height+" scroll="+size.scroll);
        float scale=UiViewportPolicy.fit(1,208,size.height,320,available);
        if(Math.round(size.height*scale)>available)throw new AssertionError("footer clipped");
    }
    private static void testSavedPositions(){
        for(float bad:new float[]{Float.NaN,Float.NEGATIVE_INFINITY,Float.POSITIVE_INFINITY,-1f}){
            near(UiViewportPolicy.restore(bad,17,217,40),17);
            near(UiViewportPolicy.clamp(bad,17,217,40),17);
        }
        near(UiViewportPolicy.restore(2f,17,217,40),177);
        near(UiViewportPolicy.positionFraction(300,17,217,40,0),1);
        for(float original:new float[]{0,.25f,.5f,.875f,1}){
            float x=UiViewportPolicy.restore(original,17,217,40);
            float saved=UiViewportPolicy.positionFraction(x,17,217,40,0);
            near(saved,original);
            for(int width:new int[]{160,220}){
                float locked=UiViewportPolicy.restore(saved,32,192,width);
                near(locked,32);
                saved=UiViewportPolicy.positionFraction(locked,32,192,width,saved);
                near(UiViewportPolicy.restore(saved,51,451,80),51+original*320);
            }
        }
    }
    private static void testDialogHeight(){
        UiViewportPolicy.DialogHeight sizing=new UiViewportPolicy.DialogHeight();
        if(sizing.resolve(-2,410,850)!=-2)throw new AssertionError("small dialogs should wrap");
        if(sizing.resolve(-2,1300,1184)!=1184)throw new AssertionError("limit tall content");
        if(sizing.resolve(1184,850,1184)!=1184)throw new AssertionError("temporary IME resize");
        if(sizing.resolve(1184,850,850)!=850)throw new AssertionError("smaller viewport");
        if(sizing.resolve(850,850,850)!=850)throw new AssertionError("stable height");
        if(sizing.resolve(850,850,1184)!=-2)throw new AssertionError("release stale height after resize");
        if(sizing.resolve(-2,910,1184)!=-2)throw new AssertionError("keep natural height");
        if(sizing.resolve(-2,1410,1184)!=1184)throw new AssertionError("recap long content");
        if(sizing.resolve(-1,1280,1184)!=-1)throw new AssertionError("full screen override");
        if(sizing.resolve(650,650,600)!=650)throw new AssertionError("explicit height override");
    }

    private static void testLauncherAndJoystick(){
        // Nonzero left/top insets, asymmetric bars, and both independent Pad controls.
        for(int[] size:new int[][]{{48,48},{136,164}}){
            int left=31,top=47,right=389,bottom=731;
            int w=size[0],h=size[1];
            for(float fraction:new float[]{0f,.25f,.5f,1f}){
                float x=left+fraction*(right-left-w),y=top+fraction*(bottom-top-h);
                int nw=w*2,nh=h*2;
                // UI scale changes must retain an offset from the safe origin.
                float sx=UiViewportPolicy.resizePosition(x,left,right,w,left,right,nw);
                float sy=UiViewportPolicy.resizePosition(y,top,bottom,h,top,bottom,nh);
                near(sx,left+fraction*(right-left-nw));near(sy,top+fraction*(bottom-top-nh));
                // Rotation/inset changes preserve the old safe-track fraction.
                sx=UiViewportPolicy.resizePosition(x,left,right,w,59,743,nw);
                sy=UiViewportPolicy.resizePosition(y,top,bottom,h,23,381,nh);
                near(sx,59+fraction*(743-59-nw));near(sy,23+fraction*(381-23-nh));
            }
            // Drag beyond each edge cannot enter a system bar or cutout.
            near(UiViewportPolicy.clamp(-1000,left,right,w),left);
            near(UiViewportPolicy.clamp(10000,left,right,w),right-w);
            near(UiViewportPolicy.clamp(-1000,top,bottom,h),top);
            near(UiViewportPolicy.clamp(10000,top,bottom,h),bottom-h);
            // An old control larger than its viewport has no usable track.
            near(UiViewportPolicy.resizePosition(99,31,51,136,59,743,w),59);
            // Growing a control near the right/bottom edge (e.g. joystick 32 -> 96 dp) must clamp back inside safe bounds.
            near(UiViewportPolicy.clamp(right-105,left,right,315),right-315);
            near(UiViewportPolicy.clamp(bottom-133,top,bottom,343),bottom-343);
        }
    }
    private static void near(float actual,float expected){
        if(!Float.isFinite(actual)||Math.abs(actual-expected)>.001f)throw new AssertionError("safe control position: "+actual+" != "+expected);
    }
}
