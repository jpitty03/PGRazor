package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.TextView;

/**
 * Shared dark/light palette and full-screen helpers so the world map and cooldown history match the
 * PGRazor settings panel ({@link Pad}). Every colour delegates to {@link SettingsUi}, the single token
 * source. Map tiles keep their original raster colours; only the surrounding chrome — text, buttons,
 * checkboxes and nested dialogs — is themed.
 */
final class MapTheme {
    private MapTheme() {}

    static boolean dark() { return Control.darkTheme(); }
    static int ink()     { return SettingsUi.ink(); }
    static int muted()   { return SettingsUi.muted(); }
    static int surface() { return SettingsUi.surface(); }
    static int accent()  { return SettingsUi.accent(); }

    /** A dialog-themed context so nested AlertDialogs follow the chosen dark/light appearance. */
    static Context wrap(Activity activity) {
        return SettingsUi.dialogContext(activity);
    }

    /**
     * Removes the platform scale-in from a dialog that is shown outside the shared context. The fade
     * itself comes from {@link DialogWindow}; this only makes sure such a window does not fall back
     * to the stock animation. Idempotent. The window background is left alone: floating dialogs keep
     * their rounded card, and full-screen dialogs paint their own page.
     */
    static void prepare(android.app.Dialog dialog) {
        if (dialog == null) return;
        Window w = dialog.getWindow();
        if (w == null) return;
        w.setWindowAnimations(0);
    }

    static int dp(Context c, float value) { return SettingsUi.dp(c, value); }

    /**
     * The app's button look: a raised fill with a hairline outline and the shared accent ripple, inset
     * slightly so buttons placed side by side keep a visible gap instead of merging into one block.
     */
    static android.graphics.drawable.Drawable buttonBackground(Context c) {
        android.graphics.drawable.Drawable fill = SettingsUi.shape(c, SettingsUi.raised(), 9, SettingsUi.border());
        return SettingsUi.ripple(new android.graphics.drawable.InsetDrawable(fill, dp(c, 2)));
    }

    /** Applies {@link #buttonBackground}; an inset background would otherwise replace the label's padding. */
    static void setButtonBackground(View view) {
        int l = view.getPaddingLeft(), t = view.getPaddingTop(), r = view.getPaddingRight(), b = view.getPaddingBottom();
        view.setBackground(buttonBackground(view.getContext()));
        view.setPadding(l, t, r, b);
    }

    /**
     * Recolours a panel: surface background, inked text, and the panel's buttons, fields and choices.
     * Only colours change; each dialog keeps the sizes and spacing it was laid out with.
     */
    static void style(View root) {
        if (root == null) return;
        root.setBackgroundColor(surface());
        recolor(root);
    }
    private static void recolor(View view) {
        if (view instanceof SettingsUi.RowButton) ((SettingsUi.RowButton) view).applyTheme();
        else if (view instanceof TextView) {
            TextView t = (TextView) view;
            t.setTextColor(SettingsUi.textColors());
            t.setLinkTextColor(accent()); // keep the OpenStreetMap attribution link legible and tappable
            if (view instanceof android.widget.EditText) t.setHintTextColor(SettingsUi.faint());
        }
        if (view instanceof Button && !(view instanceof CompoundButton) && !(view instanceof SettingsUi.RowButton)) {
            setButtonBackground(view);
            ((Button) view).setAllCaps(false);  // every dialog's buttons read in sentence case
        }
        if (view instanceof CompoundButton) ((CompoundButton) view).setButtonTintList(SettingsUi.choiceTint());
        if (view instanceof android.widget.Switch) {
            android.widget.Switch s = (android.widget.Switch) view;
            s.setThumbTintList(SettingsUi.switchThumb()); s.setTrackTintList(SettingsUi.switchTrack());
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) recolor(group.getChildAt(i));
        }
    }

    /**
     * Dialog chrome, the same for every PGRazor dialog: the quick menu's panel look (centred title with
     * a short rule, rounded card, pill action buttons; see {@link FeedTheme#styleButtons}).
     */
    static void styleButtons(AlertDialog dialog) {
        FeedTheme.styleButtons(dialog);
    }

    /**
     * The dialog's window background: the rounded card for floating dialogs, a solid surface for
     * full-screen ones (which paint their own page).
     */
    static void card(android.app.Dialog dialog) {
        Window w = dialog == null ? null : dialog.getWindow();
        if (w == null) return;
        boolean full = w.getAttributes().width == ViewGroup.LayoutParams.MATCH_PARENT;
        w.setBackgroundDrawable(full ? new ColorDrawable(surface()) : FeedTheme.dialogBackground(dialog.getContext()));
    }

    /**
     * Makes an AlertDialog fill the screen on a solid surface, while padding its title, content and
     * action buttons clear of the status/navigation bars, display cutout and IME so nothing is clipped.
     */
    static void fullScreen(AlertDialog dialog) {
        Window w = dialog.getWindow();
        if (w == null) return;
        w.setBackgroundDrawable(new ColorDrawable(surface()));
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(surface()); w.setNavigationBarColor(surface());
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        // AlertDialog normally wraps its internal panel even when the window fills the display.
        // Stretch that panel and its custom-content frame so weighted history/map content fills it.
        for (String name : new String[]{"parentPanel", "customPanel", "custom"}) {
            int id = dialog.getContext().getResources().getIdentifier(name, "id", "android");
            View panel = id == 0 ? null : w.findViewById(id);
            if (panel != null && panel.getLayoutParams() != null) {
                ViewGroup.LayoutParams lp = panel.getLayoutParams();
                // The content panel takes the space left over, so the action buttons stay on screen.
                if (name.equals("customPanel") && lp instanceof android.widget.LinearLayout.LayoutParams) {
                    android.widget.LinearLayout.LayoutParams l = (android.widget.LinearLayout.LayoutParams) lp; l.height = 0; l.weight = 1; panel.setLayoutParams(l);
                } else { lp.height = ViewGroup.LayoutParams.MATCH_PARENT; panel.setLayoutParams(lp); }
            }
        }
        // Keep the bottom pill buttons clear of the screen edge.
        int barId = dialog.getContext().getResources().getIdentifier("buttonPanel", "id", "android");
        View bar = barId == 0 ? null : w.findViewById(barId);
        if (bar != null && bar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams) bar.getLayoutParams();
            m.bottomMargin = dp(dialog.getContext(), 16); bar.setLayoutParams(m);
        }
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        final View decor = w.getDecorView();
        decor.setOnApplyWindowInsetsListener((v, insets) -> { applyInsets(v, insets); return insets; });
        decor.requestApplyInsets();
    }
    private static void applyInsets(View v, WindowInsets insets) {
        if (insets == null) return;
        int top, bottom, left, right;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            android.graphics.Insets safe = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            top = Math.max(bars.top, safe.top); bottom = Math.max(bars.bottom, safe.bottom);
            left = Math.max(bars.left, safe.left); right = Math.max(bars.right, safe.right);
        } else {
            top = insets.getSystemWindowInsetTop(); bottom = insets.getSystemWindowInsetBottom();
            left = insets.getSystemWindowInsetLeft(); right = insets.getSystemWindowInsetRight();
        }
        v.setPadding(left, top, right, bottom);
    }
}
