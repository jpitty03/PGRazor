package dev.pgrazor;

import android.app.Activity;
import android.app.Application;
import java.io.File;

/** Run Control's actual activity callbacks against the test Pad. */
public final class ControlScreenResumeTest {
    static void check(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
    }
    public static void main(String[] args){
        class App extends Application {
            ActivityLifecycleCallbacks callbacks;
            public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){callbacks=c;}
            public File getFilesDir(){return new File(args[0],"screen-resume");}
        }
        App app=new App();
        Control.begin(app);
        Application.ActivityLifecycleCallbacks lifecycle=app.callbacks;
        Activity game=new Activity(),other=new Activity();
        lifecycle.onActivityResumed(game);
        Pad initial=Pad.latest;
        Control.openSniper(other);
        check(initial.sniperOpens==0,"A different activity cannot open the game's Sniper window");
        Control.openSniper(game);
        check(initial.sniperOpens==1,"Sniper belongs to the foreground panel");
        Pad.Screen screen=new Pad.Screen();
        initial.screen=screen;
        lifecycle.onActivityPaused(game);
        lifecycle.onActivityStopped(game);
        lifecycle.onActivityResumed(other);
        check(Pad.latest.screen==null,"A second activity must not receive the game's screen");
        lifecycle.onActivityPaused(other);
        lifecycle.onActivityResumed(game);
        check(Pad.latest!=initial && Pad.latest.screen==screen,"Return to the same activity");
        Control.openSniper(game);
        check(Pad.latest.sniperOpens==1 && initial.sniperOpens==1,"Use the replacement panel after resume");
        Pad.latest.screen=null;
        lifecycle.onActivityPaused(game);
        lifecycle.onActivityResumed(game);
        check(Pad.latest.screen==null,"An explicitly closed screen stays closed");
        Pad.latest.screen=screen;
        lifecycle.onActivityPaused(game);
        lifecycle.onActivityDestroyed(game);
        lifecycle.onActivityResumed(game);
        check(Pad.latest.screen==null,"Destroy clears pending navigation");
        System.out.println("PASS screen resume");
    }
}
