package dev.pgrazor;

/** "Hide overlay" with production Control and the state each Pad draws its layer from. */
public final class ControlHiddenOverlayTest {
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        Control.setStorageIvMode(3);
        android.app.Activity game=new android.app.Activity();
        Control.attach(game);
        OverlayLayerState first=new OverlayLayerState();
        check(first.shown(),"Overlays start shown");
        Control.setOverlaysHidden(true);
        check(!first.shown(),"Hide applies at once");
        check(Control.storageIvConfig().startsWith("S2|0|"),"Storage IVs off while hidden");

        // Lock the screen or open another app, twice: the Pad is closed and a new one is built on return.
        for(int i=0;i<2;i++){
            Control.suspendForBackground();
            Control.attach(new android.app.Activity());
            OverlayLayerState next=new OverlayLayerState();
            check(next.hidden()&&!next.shown(),"Still hidden after returning to the game");
            next.setPip(true);next.setPip(false);
            check(!next.shown(),"Leaving the mini window does not show hidden overlays");
        }
        check(Control.storageIvConfig().startsWith("S2|0|"),"Storage IVs still off");
        check(Control.storageIvMode()==3,"The saved storage choice is unchanged");

        OverlayLayerState last=new OverlayLayerState();
        Control.setOverlaysHidden(false);
        check(last.shown()&&Control.storageIvConfig().startsWith("S2|3|"),"Showing brings back overlays and storage IVs");
        last.setPip(true);check(!last.shown(),"The mini window hides the layer");
        last.setPip(false);check(last.shown(),"Full screen shows it again");
        System.out.println("PASS hidden overlay: background, mini window, storage IVs");
    }
}
