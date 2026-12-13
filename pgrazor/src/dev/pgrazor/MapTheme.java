package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.TextView;

/**
 * Shared dark/light palette and full-screen helpers so the world map and cooldown history match the
 * PGRazor settings panel ({@link Pad}). Every colour delegates to {@link SettingsUi}, the single token
 * source. Map tiles keep their original raster colours; only the surrounding chrome — text, buttons,
 * checkboxes and nested dialogs — is themed.
 */
public final class MapTheme {
    private MapTheme() {}

    static boolean dark() { return Control.darkTheme(); }
    static int ink()     { return SettingsUi.ink(); }
    static int muted()   { return SettingsUi.muted(); }
    static int surface() { return SettingsUi.overlaySurface(); }
    static int accent()  { return SettingsUi.accent(); }

    /** A dialog-themed context so nested AlertDialogs follow the chosen dark/light appearance. */
    static Context wrap(Activity activity) {
        return SettingsUi.dialogContext(activity);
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

    /** Recolours dialog content while allowing its translucent window surface to show through. */
    public static void style(View root) {
        if (root == null) return;
        root.setBackgroundColor(Color.TRANSPARENT);
        recolor(root);
    }

    /** Applies the shared surface and typography to an ordinary modal and its custom content. */
    static void styleDialog(AlertDialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        Window window = dialog.getWindow();
        View content = window.findViewById(android.R.id.content);
        if (content == null) {
            int customId = dialog.getContext().getResources().getIdentifier("custom", "id", "android");
            content = customId == 0 ? null : window.findViewById(customId);
        }
        style(content);
        styleButtons(dialog);
    }

    private static void recolor(View view) {
        if (view instanceof SettingsUi.RowButton) ((SettingsUi.RowButton) view).applyTheme();
        else if (view instanceof TextView) {
            TextView t = (TextView) view;
            t.setTextColor(SettingsUi.textColors());
            t.setTypeface(Typeface.create(view instanceof Button || view instanceof CompoundButton
                ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            t.setLinkTextColor(accent()); // keep the OpenStreetMap attribution link legible and tappable
            if (view instanceof android.widget.EditText) t.setHintTextColor(SettingsUi.faint());
        }
        if (view instanceof Button && !(view instanceof CompoundButton) && !(view instanceof SettingsUi.RowButton)) setButtonBackground(view);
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

    /** Accent the dialog's action buttons so Teleport / Walk here / Done stay obvious. */
    public static void styleButtons(AlertDialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            WindowManager.LayoutParams attributes = window.getAttributes();
            boolean fullScreen = attributes.width == ViewGroup.LayoutParams.MATCH_PARENT
                && attributes.height == ViewGroup.LayoutParams.MATCH_PARENT;
            int panelId = dialog.getContext().getResources().getIdentifier("parentPanel", "id", "android");
            View panel = panelId == 0 ? null : window.findViewById(panelId);
            if (fullScreen) {
                window.setBackgroundDrawable(new ColorDrawable(surface()));
                if (panel != null) panel.setBackgroundColor(surface());
            } else {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                GradientDrawable background = SettingsUi.shape(dialog.getContext(), surface(),
                    SettingsUi.RADIUS_SHEET, SettingsUi.border());
                if (panel != null) {
                    panel.setBackground(background);
                    recolor(panel);
                } else {
                    window.getDecorView().setBackground(background);
                }
                attributes.dimAmount = 0.14f;
                window.setAttributes(attributes);
            }
            int titleId = dialog.getContext().getResources().getIdentifier("alertTitle", "id", "android");
            View title = titleId == 0 ? null : window.findViewById(titleId);
            if (title instanceof TextView) {
                TextView text = (TextView) title;
                text.setTextColor(ink());
                text.setTypeface(SettingsUi.medium());
                text.setAllCaps(false);
            }
            View message = window.findViewById(android.R.id.message);
            if (message instanceof TextView) ((TextView) message).setTextColor(ink());
        }
        for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            Button b = dialog.getButton(which);
            if (b != null) { b.setTextColor(accent()); b.setAllCaps(false); }
        }
    }

    /**
     * Makes an AlertDialog fill the screen on a translucent surface, while padding its title, content and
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
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT; panel.setLayoutParams(lp);
            }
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
