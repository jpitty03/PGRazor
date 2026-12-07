package dev.pgrazor;

import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

/**
 * The themed context every PGRazor dialog is built on.
 *
 * <p>Two platform behaviours used to make dialogs flash or jump: the stock window is drawn once
 * before the {@code OnShowListener} restyles it, and the platform plays a scale-in animation.
 * This context holds that first frame back until the listener has run and gives each dialog window
 * a short fade instead, so features open calmly everywhere instead of at every call site.
 */
final class DialogWindow extends ContextThemeWrapper {
    private LayoutInflater inflater;

    DialogWindow(Context base, int theme) {
        super(base, theme);
    }

    @Override public Object getSystemService(String name) {
        if (Context.LAYOUT_INFLATER_SERVICE.equals(name)) return inflater();
        return super.getSystemService(name);
    }

    private LayoutInflater inflater() {
        if (inflater != null) return inflater;
        LayoutInflater candidate = LayoutInflater.from(getBaseContext()).cloneInContext(this);
        try {
            candidate.setFactory2(new LayoutInflater.Factory2() {
                public View onCreateView(View parent, String tag, Context context, android.util.AttributeSet attrs) {
                    if (parent != null) watch(parent);
                    return null;
                }
                public View onCreateView(String tag, Context context, android.util.AttributeSet attrs) {
                    return null;
                }
            });
            inflater = candidate;
        } catch (RuntimeException alreadySet) {
            // Another factory owns this inflater: show the dialog without the gate.
            inflater = (LayoutInflater) super.getSystemService(Context.LAYOUT_INFLATER_SERVICE);
        }
        return inflater;
    }

    private static final java.util.Map<View, Boolean> WATCHED = new java.util.WeakHashMap<>();
    private static final java.util.Map<View, Boolean> HELD = new java.util.WeakHashMap<>();

    private static void watch(View parent) {
        if (WATCHED.put(parent, Boolean.TRUE) != null) return;
        parent.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) {
                v.removeOnAttachStateChangeListener(this);
                View root = v.getRootView();
                calm(root);
                hold(root);
            }
            public void onViewDetachedFromWindow(View v) {}
        });
    }

    /**
     * Swaps the platform scale-in for the short fade. This runs while the window is being attached,
     * before its first relayout, so the window manager applies the calm animation straight away.
     */
    private static void calm(View root) {
        ViewGroup.LayoutParams layout = root.getLayoutParams();
        if (!(layout instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams params = (WindowManager.LayoutParams) layout;
        if (params.windowAnimations == android.R.style.Animation_Toast) return;
        params.windowAnimations = android.R.style.Animation_Toast;
        try {
            WindowManager windows = (WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE);
            if (windows != null) windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) {
            // Not attached through a window manager yet; the gate still hides the first frame.
        }
    }

    /** Skips the first frame, so the dialog is first seen after its show listener has styled it. */
    private static void hold(View root) {
        if (HELD.put(root, Boolean.TRUE) != null) return;
        final boolean[] ready = {false};
        final int[] held = {0};
        root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            public boolean onPreDraw() {
                if (!ready[0] && held[0]++ == 0) root.post(() -> { ready[0] = true; root.invalidate(); });
                if (ready[0] || held[0] > 6) {
                    root.getViewTreeObserver().removeOnPreDrawListener(this);
                    return true;
                }
                return false;
            }
        });
    }
}
