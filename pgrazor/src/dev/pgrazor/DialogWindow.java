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
 * This context holds that first frame back until the listener has run and fades the decor view in
 * over {@value #FADE_MS} ms instead, so features open calmly everywhere instead of at every call
 * site. A stock dialog takes about 220 ms to appear and 150 ms to close; the fade is shorter still,
 * because it starts once the first styled frame is ready and never delays the close.
 */
final class DialogWindow extends ContextThemeWrapper {
    /** Fade in applied when the held frame is released; short enough to feel instant. */
    static final int FADE_MS = 150;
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
     * Removes the platform scale-in. This runs while the window is being attached, before its first
     * relayout, so nothing is played while the held frame is still blank.
     */
    private static void calm(View root) {
        ViewGroup.LayoutParams layout = root.getLayoutParams();
        if (!(layout instanceof WindowManager.LayoutParams)) return;
        WindowManager.LayoutParams params = (WindowManager.LayoutParams) layout;
        if (params.windowAnimations == 0) return;
        params.windowAnimations = 0;
        try {
            WindowManager windows = (WindowManager) root.getContext().getSystemService(Context.WINDOW_SERVICE);
            if (windows != null) windows.updateViewLayout(root, params);
        } catch (RuntimeException ignored) {
            // Not attached through a window manager yet; the gate still hides the first frame.
        }
    }

    /** Fades the styled frame in; cheap enough to run for every dialog and never delays a close. */
    private static void fadeIn(final View root) {
        root.setAlpha(0f);
        root.animate().alpha(1f).setDuration(FADE_MS)
            .setInterpolator(new android.view.animation.DecelerateInterpolator())
            // A cancelled fade must not leave the dialog invisible.
            .withEndAction(() -> root.setAlpha(1f))
            .start();
    }

    /** Skips the first frame, so the dialog is first seen after its show listener has styled it. */
    private static void hold(View root) {
        if (HELD.put(root, Boolean.TRUE) != null) return;
        final boolean[] ready = {false};
        final int[] held = {0};
        root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            public boolean onPreDraw() {
                // Posted behind the dialog's show listener: a dialog its code never styled still gets
                // the shared chrome before its first visible frame.
                if (!ready[0] && held[0]++ == 0) root.post(() -> { ready[0] = true; FeedTheme.styleUnstyled(root); root.invalidate(); });
                if (ready[0] || held[0] > 6) {
                    root.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (!ready[0]) FeedTheme.styleUnstyled(root);
                    // If the first frame could not be held, the dialog is already visible: fade nothing.
                    if (held[0] <= 6) fadeIn(root);
                    return true;
                }
                return false;
            }
        });
    }
}
