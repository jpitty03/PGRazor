package dev.pgrazor;

import android.app.Activity;
import android.os.Build;
import android.view.KeyEvent;
import android.view.Window;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/**
 * Gives the Back key to an open PGRazor panel before the game sees it. The panels are views in the game's
 * own window, so without this Back goes to the game, which asks to exit.
 */
final class BackKey {
    interface Panels {
        /** True while a panel is open that Back must close. */
        boolean open();
        /** Closes the top panel, or goes one page back in it. */
        void back();
    }

    private final Window window;
    private final Window.Callback original, proxy;
    private final Object gesture;
    private boolean pressed, registered;

    BackKey(Activity activity, Panels panels) {
        window = activity.getWindow();
        original = window.getCallback();
        proxy = original == null ? null : (Window.Callback) Proxy.newProxyInstance(BackKey.class.getClassLoader(), new Class<?>[]{Window.Callback.class}, (self, method, args) -> {
            if (args != null && args.length == 1 && args[0] instanceof KeyEvent && method.getName().equals("dispatchKeyEvent")) {
                KeyEvent key = (KeyEvent) args[0];
                if (key.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    // Take the whole press: the game must not get the "up" of a press that closed a panel.
                    if (key.getAction() == KeyEvent.ACTION_DOWN && key.getRepeatCount() == 0) pressed = panels.open();
                    if (pressed) {
                        if (key.getAction() == KeyEvent.ACTION_UP) { pressed = false; if (!key.isCanceled() && panels.open()) panels.back(); }
                        return true;
                    }
                }
            }
            try { return method.invoke(original, args); }
            catch (InvocationTargetException error) { throw error.getCause(); }
        });
        if (proxy != null) window.setCallback(proxy);
        gesture = Build.VERSION.SDK_INT >= 33 ? Gesture.create(panels) : null;
    }

    /** Newer Android versions send the back gesture to a callback instead of a key. Call when panels open or close. */
    void sync(boolean open) {
        if (gesture == null || open == registered) return;
        registered = open; Gesture.set(window, gesture, open);
    }

    void close() {
        sync(false);
        if (proxy != null && window.getCallback() == proxy) window.setCallback(original);
    }

    /** Apart, so older Android versions never load these types. */
    private static final class Gesture {
        static Object create(Panels panels) { OnBackInvokedCallback back = () -> { if (panels.open()) panels.back(); }; return back; }
        static void set(Window window, Object callback, boolean on) {
            OnBackInvokedDispatcher to = window.getOnBackInvokedDispatcher();
            if (on) to.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, (OnBackInvokedCallback) callback);
            else to.unregisterOnBackInvokedCallback((OnBackInvokedCallback) callback);
        }
    }
}
