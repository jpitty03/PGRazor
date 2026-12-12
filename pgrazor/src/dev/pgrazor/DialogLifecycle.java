package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.app.Dialog;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;

/** Keeps quick-menu dialogs and their polling scoped to the foreground activity. */
final class DialogLifecycle {
    private DialogLifecycle() {}
    static void bind(Activity owner, Dialog dialog, Runnable cleanup) {
        bind(owner,dialog,cleanup,()->false,()->{},()->{});
    }
    /** A login form may survive a password-manager activity; its work still pauses. */
    static void bind(Activity owner, Dialog dialog, Runnable cleanup,
                     java.util.function.BooleanSupplier retainOnPause, Runnable pause, Runnable resume) {
        Application app=owner.getApplication();
        Application.ActivityLifecycleCallbacks callbacks=new Application.ActivityLifecycleCallbacks(){
            public void onActivityPaused(Activity a){if(a==owner){if(retainOnPause.getAsBoolean())pause.run();else dialog.dismiss();}}
            public void onActivityDestroyed(Activity a){if(a==owner)dialog.dismiss();}
            public void onActivityCreated(Activity a,Bundle b){}
            public void onActivityStarted(Activity a){}
            public void onActivityResumed(Activity a){if(a==owner&&dialog.isShowing())resume.run();}
            public void onActivityStopped(Activity a){}
            public void onActivitySaveInstanceState(Activity a,Bundle b){}
        };
        app.registerActivityLifecycleCallbacks(callbacks);
        final View decor;
        final View.OnAttachStateChangeListener styleWhenAttached;
        if (dialog instanceof AlertDialog && dialog.getWindow() != null) {
            AlertDialog alert = (AlertDialog) dialog;
            decor = alert.getWindow().getDecorView();
            styleWhenAttached = new View.OnAttachStateChangeListener() {
                public void onViewAttachedToWindow(View view) {
                    view.removeOnAttachStateChangeListener(this);
                    view.post(() -> styleIfModal(alert));
                }
                public void onViewDetachedFromWindow(View view) {}
            };
            decor.addOnAttachStateChangeListener(styleWhenAttached);
            if (alert.isShowing()) decor.post(() -> styleIfModal(alert));
        } else {
            decor = null;
            styleWhenAttached = null;
        }
        dialog.setOnDismissListener(d->{
            if (decor != null && styleWhenAttached != null) decor.removeOnAttachStateChangeListener(styleWhenAttached);
            app.unregisterActivityLifecycleCallbacks(callbacks);
            if(cleanup!=null)cleanup.run();
        });
    }

    private static void styleIfModal(AlertDialog alert) {
        if (!alert.isShowing() || alert.getWindow() == null) return;
        ViewGroup.LayoutParams params = alert.getWindow().getAttributes();
        if (params.width == ViewGroup.LayoutParams.MATCH_PARENT
            && params.height == ViewGroup.LayoutParams.MATCH_PARENT) return;
        MapTheme.styleDialog(alert);
    }
}
