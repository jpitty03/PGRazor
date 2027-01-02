package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * The one place PGRazor's look is defined: colours, type, shape and size tokens, and the code that
 * applies them to dialogs and their content. Every surface (settings panel, quick menu, overlays,
 * feeds and every dialog) reads from here; nothing else holds a palette value or a dialog style.
 *
 * <p>Dialogs: build on {@link #wrap}, style the content with {@link #style} and the chrome with
 * {@link #chrome} in the show listener. Anything left unstyled is caught by {@link DialogWindow},
 * which calls {@link #styleUnstyled}, so a new dialog cannot drift from the rest.
 *
 * <p>Public only so the {@code events} package can reach {@link #wrap} and {@link #apply}.
 */
public final class Theme {
    private Theme() {}

    // ---------------------------------------------------------------------------------------
    // Palette.
    // ---------------------------------------------------------------------------------------
    static boolean dark() { return Control.darkTheme(); }
    static boolean acrylic() { return Control.acrylicUi(); }
    static boolean lightAcrylic() { return acrylic() && !dark(); }
    // Android can disable cross-window blur at runtime, for example in battery saver.
    // Keep the user's theme selection, but use solid light surfaces until blur returns.
    private static boolean blurEnabled;
    static boolean setBlurEnabled(boolean enabled) {
        if (blurEnabled == enabled) return false;
        blurEnabled = enabled;
        return true;
    }
    static boolean translucent() { return acrylic() && (dark() || blurEnabled); }
    /** Page backdrop behind cards (settings page, full-screen dialogs, feeds). */
    static int bg()      { return translucent() ? (dark() ? 0x66191919 : 0xb3ffffff) : dark() ? 0xff0d131a : 0xfff3f6f9; }
    /** Cards, floating dialogs, menus, floating pills. */
    static int surface() { return translucent() ? (dark() ? 0xb5222222 : 0xccffffff) : dark() ? 0xff121a23 : 0xffffffff; }
    /** Fields, buttons and the second surface step. */
    static int raised()  { return translucent() ? (dark() ? 0x88383838 : 0xd9ffffff) : dark() ? 0xff19222d : 0xfff7fafc; }
    /** Hairline borders on cards, fields and pills, dividers and the title rule. */
    static int border()  { return lightAcrylic() ? 0x52334155 : acrylic() && dark() ? 0x55ffffff : dark() ? 0xff25303c : 0xffdce4ec; }
    /** Primary text. */
    static int ink()     { return dark() ? (acrylic() ? 0xfff7f7f7 : 0xffe9eff5) : 0xff16212c; }
    /** Secondary text and captions. */
    static int muted()   { return acrylic() ? (dark() ? 0xffd2d2d2 : 0xff334155) : dark() ? 0xff9aabbc : 0xff5c6d7c; }
    /** Disabled text, hints and chevrons. */
    static int faint()   { return acrylic() ? (dark() ? 0xffb8b8b8 : 0xff415164) : dark() ? 0xff8b9cab : 0xff5f7080; }
    /** Toggles, checked choices, links, values and secondary button text. */
    static int accent()  { return dark() ? 0xff45e1ba : acrylic() ? 0xff005543 : 0xff00745c; }
    /** A solid accent fill dark enough for white text in both themes (primary buttons, close discs). */
    static int accentFill() { return dark() ? 0xff0b6e58 : accent(); }
    /** Text drawn on an accent fill. */
    static int accentInk() { return dark() ? 0xff06231d : 0xffffffff; }
    /** Accent at low alpha: selected tints. */
    static int accentSoft() { return (accent() & 0x00ffffff) | 0x1f000000; }
    static int success() { return dark() ? 0xff4ed8a0 : 0xff0f7b53; }
    static int warn()    { return dark() ? 0xfff2b75e : 0xff9a5b00; }
    static int danger()  { return dark() ? 0xfff07a72 : 0xffb3261e; }
    /** Touch ripple. */
    static int rippleColor() { return (accent() & 0x00ffffff) | 0x33000000; }

    /** Map marker colours, one hue per kind (Live map, Nearby, Hot raids), the same in both themes. */
    /** Lure module colours by item: 501 normal, 502 glacial, 503 mossy, 504 magnetic, 505 rainy, 506 golden. */
    static final int[] LURE = {0xffff5fa8, 0xff5cc8f2, 0xff6cc24a, 0xff8f9bb0, 0xff3f7fe0, 0xfff2b830};
    static final String[] LURE_NAMES = {"Lure", "Glacial Lure", "Mossy Lure", "Magnetic Lure", "Rainy Lure", "Golden Lure"};
    static int lureIndex(int item) { return item >= 501 && item <= 506 ? item - 501 : item > 506 && item <= 599 ? 0 : -1; }
    static final int MARK_POKEMON = 0xff2ea064, MARK_STOP = 0xff1d78e6, MARK_GYM = 0xffdf7c23, MARK_RAID = 0xff9741cd,
        MARK_STATION = 0xff0096a0, MARK_ROCKET = 0xff202020, MARK_ROCKET_FEED = 0xffc8323c, MARK_WEATHER = 0xff5aa0dc, MARK_MAX = 0xffc2185b, MARK_OTHER = 0xff787878;

    static ColorStateList textColors() { return states(faint(), ink()); }
    static ColorStateList switchThumb() {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{android.R.attr.state_checked}, new int[]{}},
            new int[]{dark() ? 0xff3a4652 : 0xffc7d2dc, accent(), dark() ? 0xff4a5a6a : acrylic() ? 0xfff7fafc : 0xffb4c2ce});
    }
    static ColorStateList switchTrack() {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{android.R.attr.state_checked}, new int[]{}},
            new int[]{dark() ? 0xff232c35 : 0xffeef2f5, (accent() & 0x00ffffff) | 0x66000000, dark() ? 0xff2c3742 : acrylic() ? 0xff65788a : 0xffd7e0e7});
    }
    static ColorStateList choiceTint() {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{android.R.attr.state_checked}, new int[]{}},
            new int[]{faint(), accent(), muted()});
    }
    /** Disabled / enabled text colours. */
    private static ColorStateList states(int disabled, int enabled) {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}}, new int[]{disabled, enabled});
    }

    // ---------------------------------------------------------------------------------------
    // Type, spacing and shape.
    // ---------------------------------------------------------------------------------------
    static final float TYPE_TITLE = 22, TYPE_SECTION = 16, TYPE_BODY = 15, TYPE_META = 13, TYPE_MICRO = 12;
    /** Large monospaced values (telemetry readouts), not running text. */
    static final float TYPE_READOUT = 20;
    static final int SPACE_1 = 4, SPACE_2 = 8, SPACE_3 = 12, SPACE_4 = 16, SPACE_5 = 20, SPACE_6 = 24;
    static final int RADIUS_CONTROL = 10, RADIUS_FIELD = 12, RADIUS_CARD = 14, RADIUS_SHEET = 20;
    static Typeface medium() { return Typeface.create("sans-serif-medium", Typeface.NORMAL); }
    static Typeface mono()   { return Typeface.MONOSPACE; }

    /** Sizes of individual pieces (dp / sp). Tune these to resize the whole UI. */
    static final class Size {
        private Size() {}
        /** Dialog titles above the rule. */
        static final float DIALOG_TITLE_SP = 18f;
        /** Row labels in cards, the quick menu and switches. */
        static final float ROW_TEXT_SP = 14f;
        /** Minimum height of a list row inside a card. */
        static final int ROW_HEIGHT_DP = 52;
        /** Corner radius of the cards. */
        static final int CARD_RADIUS_DP = RADIUS_CARD;
        /** Inner left/right padding of cards (text and divider inset). */
        static final int CARD_PADDING_DP = 16;
        /** Height of the dialog action pills. */
        static final int PILL_HEIGHT_DP = 46;
        /** Corner radius of floating dialogs. */
        static final int DIALOG_RADIUS_DP = RADIUS_CARD;
        /** Length of the rule under dialog titles. */
        static final int TITLE_RULE_DP = 110;
    }

    static int dp(Context c, float value) { return Math.round(value * c.getResources().getDisplayMetrics().density); }

    /** Applies Acrylic compositor blur to this floating window, leaving the Activity behind it alone. */
    static boolean configureAcrylicWindow(Window window, Context context) {
        return configureAcrylicWindow(window,context,false);
    }

    /** Full-screen Acrylic surfaces blur the scene below; floating cards blur only their own bounds. */
    static boolean configureAcrylicWindow(Window window, Context context, boolean blurBehind) {
        if (window == null || Build.VERSION.SDK_INT < 31) return false;
        try {
            android.view.WindowManager manager = context.getSystemService(android.view.WindowManager.class);
            boolean available = acrylic() && manager != null && manager.isCrossWindowBlurEnabled();
            window.setFormat(android.graphics.PixelFormat.TRANSLUCENT);
            android.view.WindowManager.LayoutParams attributes = window.getAttributes();
            if(blurBehind){
                window.setBackgroundBlurRadius(0);
                if(available){
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND|android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    window.setDimAmount(0.08f);
                    attributes.setBlurBehindRadius(dp(context,36));
                }else{
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND|android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    window.setDimAmount(0f);
                    attributes.setBlurBehindRadius(0);
                }
            }else{
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(0f);
                attributes.setBlurBehindRadius(0);
                window.setBackgroundBlurRadius(available ? dp(context, 36) : 0);
            }
            window.setAttributes(attributes);
            return available;
        } catch (RuntimeException unsupportedWindowBlur) {
            // Some Android builds reject blur attributes on particular window types. Keep the
            // dialog usable and translucent instead of letting a visual effect crash its caller.
            try {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                    | android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(0f);
                window.setBackgroundBlurRadius(0);
                android.view.WindowManager.LayoutParams attributes = window.getAttributes();
                attributes.setBlurBehindRadius(0);
                window.setAttributes(attributes);
            } catch (RuntimeException ignored) { }
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Drawables.
    // ---------------------------------------------------------------------------------------
    /** Rounded fill with an optional outline (2dp in light Acrylic, 1dp otherwise). */
    static GradientDrawable shape(Context c, int fill, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(fill); d.setCornerRadius(dp(c, radius));
        if (stroke != 0) d.setStroke(Math.max(1, dp(c, lightAcrylic() ? 2 : 1)), stroke);
        return d;
    }
    /** The page backdrop. */
    static Drawable pageBackground(Context c) { return new ColorDrawable(bg()); }
    /** Floating dialogs: a rounded surface card with a hairline. */
    static GradientDrawable dialogBackground(Context c) { return shape(c, surface(), border(), Size.DIALOG_RADIUS_DP); }
    /** A card on the page. Pair with {@link #elevate} for a soft shadow. */
    static GradientDrawable cardBackground(Context c) { return shape(c, surface(), 0, Size.CARD_RADIUS_DP); }
    /** Quiet inset block that groups lists inside a dialog. */
    static GradientDrawable mintBlock(Context c) { return shape(c, raised(), 0, RADIUS_CARD); }
    /** Primary action: solid accent fill with white text. */
    static Drawable primaryPill(Context c) {
        return new RippleDrawable(ColorStateList.valueOf(0x33ffffff), shape(c, accentFill(), 0, RADIUS_CONTROL), null);
    }
    /** Secondary action and every other button: raised fill with a hairline outline. */
    static Drawable secondaryPill(Context c) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor()), shape(c, raised(), border(), RADIUS_CONTROL), null);
    }
    /**
     * A button inside dialog content: the secondary pill, inset slightly so buttons placed side by side
     * keep a visible gap instead of merging into one block.
     */
    static Drawable buttonBackground(Context c) { return insetButton(c, raised(), border(), rippleColor()); }
    /** The selected option: the same inset shape as {@link #buttonBackground}, filled with the accent. */
    static Drawable selectedBackground(Context c) { return insetButton(c, accentFill(), 0, 0x33ffffff); }
    /** Button gap: 3dp a side, so neighbours sit 6dp apart whichever state they are in. */
    private static Drawable insetButton(Context c, int fill, int stroke, int ripple) {
        return new RippleDrawable(ColorStateList.valueOf(ripple),
            new android.graphics.drawable.InsetDrawable(shape(c, fill, stroke, RADIUS_CONTROL), dp(c, 3), dp(c, 2), dp(c, 3), dp(c, 2)), null);
    }
    /** Transparent rippling row, used for list rows inside cards. */
    static Drawable rowRipple(Context c) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor()), null, shape(c, 0xffffffff, 0, RADIUS_CONTROL));
    }
    /** Soft drop shadow, as on the game's cards and round buttons. */
    static void elevate(View v, float dpValue) {
        v.setElevation(dp(v.getContext(), dpValue));
        v.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
    }

    // ---------------------------------------------------------------------------------------
    // Controls. One look for each kind of widget, wherever it appears.
    // ---------------------------------------------------------------------------------------
    /** A content button: the inset secondary pill, ink label in sentence case. Keeps the label's padding. */
    static void setButtonBackground(View view) {
        int l = view.getPaddingLeft(), t = view.getPaddingTop(), r = view.getPaddingRight(), b = view.getPaddingBottom();
        view.setBackground(buttonBackground(view.getContext()));
        view.setPadding(l, t, r, b);
    }
    private static void styleButton(Button b) {
        setButtonBackground(b);
        b.setAllCaps(false); b.setTypeface(medium()); b.setTextColor(textColors());
        b.setStateListAnimator(null); b.setElevation(0);
    }
    /** Restyles only the buttons under {@code v}, leaving backgrounds and text elsewhere alone. */
    static void buttons(View v) {
        if (v instanceof Button && !(v instanceof CompoundButton) && !(v instanceof SettingsUi.RowButton)) styleButton((Button) v);
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) buttons(g.getChildAt(i)); }
    }
    /** Let Android measure the scroll range inside the title and action bar. */
    static ScrollView scrollable(View body) {
        ScrollView scroll = new ScrollView(body.getContext());
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    /** Equal-width actions when their labels fit, full-width rows otherwise. */
    static LinearLayout actionRow(Context context, Button... buttons) {
        LinearLayout row = new LinearLayout(context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int visible = 0, widest = 0;
                for (Button button : buttons) {
                    if (button.getVisibility() == GONE) continue;
                    visible++;
                    int label = (int) Math.ceil(button.getPaint().measureText(button.getText().toString()));
                    widest = Math.max(widest, label + button.getCompoundPaddingLeft() + button.getCompoundPaddingRight());
                }
                int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && visible * widest > width;
                setOrientation(stack ? VERTICAL : HORIZONTAL);
                for (Button button : buttons) {
                    LayoutParams p = (LayoutParams) button.getLayoutParams();
                    p.width = stack ? LayoutParams.MATCH_PARENT : 0;
                    p.weight = stack ? 0 : 1;
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        for (Button button : buttons) {
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setMinHeight(dp(context, 48));
            button.setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4));
            row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        }
        return row;
    }
    /** An option button: solid accent pill when selected, otherwise the ordinary content button. */
    static void selected(Button b, boolean on) {
        if (on) {
            int l = b.getPaddingLeft(), t = b.getPaddingTop(), r = b.getPaddingRight(), bo = b.getPaddingBottom();
            b.setBackground(selectedBackground(b.getContext())); b.setPadding(l, t, r, bo);
            b.setTextColor(Color.WHITE); b.setAllCaps(false); b.setTypeface(medium()); b.setStateListAnimator(null); b.setElevation(0);
        } else styleButton(b);
    }
    /** The settings toggle: stock switch, accent thumb and track when on. */
    static void styleSwitch(Switch s) {
        s.setThumbTintList(switchThumb()); s.setTrackTintList(switchTrack());
    }
    /** Checkboxes and radios: accent when checked. */
    static void styleCompound(CompoundButton b) { b.setButtonTintList(choiceTint()); }
    /**
     * Rounded input box with a hairline outline; numbers are centred. Disabled boxes turn grey, the
     * focused one gets an accent outline.
     */
    static void styleField(android.widget.EditText e) {
        Context c = e.getContext();
        GradientDrawable on = shape(c, surface(), 0, RADIUS_FIELD); on.setStroke(Math.max(1, dp(c, 1.5f)), border());
        GradientDrawable focus = shape(c, surface(), 0, RADIUS_FIELD); focus.setStroke(dp(c, 2), accent());
        GradientDrawable off = shape(c, raised(), 0, RADIUS_FIELD); off.setStroke(Math.max(1, dp(c, 1.5f)), border());
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, off);
        states.addState(new int[]{android.R.attr.state_focused}, focus);
        states.addState(new int[]{}, on);
        e.setBackgroundTintList(null); e.setBackground(states);
        e.setTextColor(states(faint(), ink()));
        e.setHintTextColor(muted()); e.setTypeface(medium());
        e.setMinHeight(dp(c, 40)); e.setMinimumHeight(dp(c, 40));
        e.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6));
        int type = e.getInputType(), cls = type & android.text.InputType.TYPE_MASK_CLASS;
        boolean multi = (type & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
        String sample = e.getText().length() > 0 ? e.getText().toString() : (e.getHint() == null ? "" : e.getHint().toString());
        boolean numeric = cls == android.text.InputType.TYPE_CLASS_NUMBER || cls == android.text.InputType.TYPE_CLASS_PHONE
            || (!sample.isEmpty() && sample.matches("[-+0-9.,\\s]+"));
        e.setGravity(!multi && numeric ? Gravity.CENTER : (Gravity.CENTER_VERTICAL | Gravity.START));
        ViewGroup.LayoutParams lp = e.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) { ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams)lp; m.topMargin = Math.max(m.topMargin, dp(c, 4)); m.bottomMargin = Math.max(m.bottomMargin, dp(c, 4)); e.setLayoutParams(m); }
    }
    /** Section header on the page (outside the cards). */
    static void sectionHeader(TextView t) {
        t.setAllCaps(false); t.setTypeface(medium()); t.setTextSize(TYPE_META); t.setLetterSpacing(0.01f); t.setTextColor(muted());
    }

    // ---------------------------------------------------------------------------------------
    // Applying the theme.
    // ---------------------------------------------------------------------------------------
    /** The context every dialog is built on; {@link DialogWindow} fades it in and catches unstyled dialogs. */
    /** Use local resources for dp and sp. Never change the game's display metrics or font scale. */
    private static final class SettingsContext extends android.view.ContextThemeWrapper {
        SettingsContext(Context base, int percent) {
            super(base, 0);
            android.content.res.Configuration config = new android.content.res.Configuration();
            config.densityDpi = Math.round(base.getResources().getDisplayMetrics().densityDpi * percent / 100f);
            applyOverrideConfiguration(config);
        }
    }

    private static SettingsContext settingsAncestor(Context context) {
        while (context instanceof android.content.ContextWrapper) {
            if (context instanceof SettingsContext) return (SettingsContext) context;
            context = ((android.content.ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    static Context settingsContext(Context context) {
        int percent = Control.settingsScalePercent();
        // Child dialogs often receive their parent's already themed context.
        return percent == 100 || settingsAncestor(context) != null ? context : new SettingsContext(context, percent);
    }

    public static Context wrap(Context context) {
        return new DialogWindow(settingsContext(context), dark() ? android.R.style.Theme_Material_Panel : android.R.style.Theme_Material_Light_Panel);
    }

    /**
     * AlertDialog.Builder otherwise replaces the supplied context theme with alertDialogTheme,
     * whose standard window is opaque. Explicitly use Android's translucent floating panel theme
     * so setBackgroundBlurRadius can actually show the frosted surface.
     */
    public static AlertDialog.Builder builder(Context context) {
        int panelTheme = dark() ? android.R.style.Theme_Material_Panel : android.R.style.Theme_Material_Light_Panel;
        return new AlertDialog.Builder(context, panelTheme);
    }

    /** Applies the shared width used by every floating PGRazor dialog. */
    public static void applyPanelMinimumWidth(AlertDialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        applyDialogWidth(dialog.getWindow(), dialog.getContext());
    }

    /** A uniform, screen-aware width for floating dialogs, independent of their content. */
    private static void applyDialogWidth(Window window, Context context) {
        if (window == null || context == null) return;
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        int available = metrics.widthPixels;
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsets insets = window.getDecorView().getRootWindowInsets();
            if (insets != null) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                available -= safe.left + safe.right;
            }
        }
        SettingsContext scaled = settingsAncestor(context);
        int margin = dp(scaled == null ? context : scaled.getBaseContext(), 24);
        int width = Math.max(dp(context, 1), available - 2 * margin);
        window.setLayout(width, window.getAttributes().height);
    }

    /** Content and chrome in one call, for code outside this package. */
    public static void apply(AlertDialog dialog, View content) {
        if (content != null) style(content);
        chrome(dialog);
    }

    /** Shows a one-off AlertDialog with the shared chrome and component-local Acrylic blur. */
    static AlertDialog show(AlertDialog.Builder builder) {
        AlertDialog dialog=builder.create();
        dialog.setOnShowListener(d->chrome(dialog));
        dialog.show();
        return dialog;
    }

    /**
     * Recolours a content tree: transparent root over the dialog card or page, inked text, and the
     * themed button, switch, choice and field. Only colours and backgrounds change; each dialog keeps
     * the sizes and spacing it was laid out with.
     */
    static void style(View root) {
        if (root == null) return;
        root.setBackgroundColor(Color.TRANSPARENT);
        styleTree(root);
    }
    private static void styleTree(View view) {
        if (view instanceof SettingsUi.RowButton) ((SettingsUi.RowButton) view).applyTheme();
        else if (view instanceof TextView) {
            TextView t = (TextView) view;
            t.setTextColor(textColors());
            t.setLinkTextColor(accent()); // keep the OpenStreetMap attribution link legible and tappable
        }
        if (view instanceof android.widget.EditText) styleField((android.widget.EditText) view);
        else if (view instanceof Switch) styleSwitch((Switch) view);
        else if (view instanceof CompoundButton) styleCompound((CompoundButton) view);
        else if (view instanceof Button && !(view instanceof SettingsUi.RowButton)) styleButton((Button) view);
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) styleTree(g.getChildAt(i));
        }
    }

    /** Removes the platform scale-in from a dialog shown outside {@link #wrap}. Idempotent. */
    static void prepare(android.app.Dialog dialog) {
        Window w = dialog == null ? null : dialog.getWindow();
        if (w == null) return;
        w.setWindowAnimations(0);
        View decor=w.getDecorView();
        decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View view){
                view.removeOnAttachStateChangeListener(this);
                view.post(()->{
                    if(!dialog.isShowing())return;
                    if(dialog instanceof AlertDialog)chrome((AlertDialog)dialog);
                    else card(dialog);
                });
            }
            public void onViewDetachedFromWindow(View view){}
        });
    }

    /** The window background: the rounded card for floating dialogs, the page for full-screen ones. */
    static void card(android.app.Dialog dialog) {
        Window w = dialog == null ? null : dialog.getWindow();
        if (w == null) return;
        boolean full = w.getAttributes().width == ViewGroup.LayoutParams.MATCH_PARENT;
        w.setBackgroundDrawable(full ? pageBackground(dialog.getContext()) : dialogBackground(dialog.getContext()));
        if (!full) configureAcrylicWindow(w, dialog.getContext());
    }

    /** Gives a whole Activity the page backdrop and matching system bars. */
    static void page(Activity activity) {
        Window w = activity.getWindow();
        w.setBackgroundDrawable(pageBackground(activity));
        systemBars(w);
    }
    private static void systemBars(Window w) {
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(bg()); w.setNavigationBarColor(bg());
        if (Build.VERSION.SDK_INT >= 23) {
            View decor = w.getDecorView(); int flags = decor.getSystemUiVisibility();
            int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | (Build.VERSION.SDK_INT >= 26 ? View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
            decor.setSystemUiVisibility(dark() ? flags & ~light : flags | light);
        }
    }

    /**
     * Dialog chrome, the same for every dialog: rounded card (unless full screen), centred title with a
     * short rule, content directly on the card, rounded input boxes, and pill action buttons (solid
     * primary, outlined secondary), stacked when they do not fit side by side.
     */
    static void chrome(AlertDialog dialog) {
        Window w = dialog.getWindow();
        if (w == null) return;
        styleChrome(w.getDecorView(), w, dialog.getContext());
    }

    // prepare() reapplies chrome after attachment. Keep the action's role across both passes.
    private static final int TAG_DESTRUCTIVE = 0x0f0f0102;
    static void destructiveChrome(AlertDialog dialog) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTag(TAG_DESTRUCTIVE, Boolean.TRUE);
        chrome(dialog);
    }

    /** Decor views whose chrome has been applied, so the {@link DialogWindow} safety net skips them. */
    private static final java.util.Map<View, Boolean> STYLED = new java.util.WeakHashMap<>();

    /**
     * Safety net for dialogs whose code never styled them: called by {@link DialogWindow} once the
     * dialog's own show listener has run. Only platform AlertDialog layouts are touched.
     */
    static void styleUnstyled(View decor) {
        if (decor == null || STYLED.containsKey(decor)) return;
        Context c = decor.getContext();
        int parent = c.getResources().getIdentifier("parentPanel", "id", "android");
        if (parent == 0 || decor.findViewById(parent) == null) return;
        styleChrome(decor, null, c);
    }

    /** {@link #chrome} on a decor view; {@code w} may be null when only the view is known. */
    private static void styleChrome(View decor, Window w, Context c) {
        STYLED.put(decor, Boolean.TRUE);
        ViewGroup.LayoutParams params = decor.getLayoutParams();
        int width = w != null ? w.getAttributes().width : params != null ? params.width : ViewGroup.LayoutParams.WRAP_CONTENT;
        boolean full = width == ViewGroup.LayoutParams.MATCH_PARENT;
        if (w != null && !full) {
            applyDialogWidth(w, c);
            width = w.getAttributes().width;
        }
        if (!full) { if (w != null) w.setBackgroundDrawable(dialogBackground(c)); else decor.setBackground(dialogBackground(c)); }
        if(w!=null&&!full)configureAcrylicWindow(w,c);
        int titleId = c.getResources().getIdentifier("alertTitle", "id", "android");
        View title = titleId == 0 ? null : decor.findViewById(titleId);
        if (title instanceof TextView) {
            TextView t = (TextView)title;
            t.setAllCaps(false); t.setLetterSpacing(0.01f); t.setTypeface(medium()); t.setTextSize(Size.DIALOG_TITLE_SP);
            t.setTextColor(ink()); t.setGravity(Gravity.CENTER); t.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            t.setSingleLine(false); t.setMaxLines(2); t.setEllipsize(null);
            ViewGroup.LayoutParams lp = t.getLayoutParams(); if (lp != null) { lp.width = ViewGroup.LayoutParams.MATCH_PARENT; t.setLayoutParams(lp); }
            // Short centred rule under the title.
            android.graphics.drawable.LayerDrawable rule = new android.graphics.drawable.LayerDrawable(new Drawable[]{shape(c, border(), 0, 1)});
            rule.setLayerGravity(0, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL); rule.setLayerSize(0, dp(c, Size.TITLE_RULE_DP), dp(c, 2));
            t.setBackground(rule); t.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 14));
        }
        View message = decor.findViewById(android.R.id.message);
        if (message instanceof TextView) { TextView m = (TextView)message; m.setTextColor(ink()); m.setGravity(Gravity.CENTER_HORIZONTAL); m.setLineSpacing(dp(c, 2), 1f); }
        // Content sits directly on the card, inset from its rounded edges.
        if (!full) for (String name : new String[]{"contentPanel", "customPanel"}) {
            int id = c.getResources().getIdentifier(name, "id", "android");
            View panel = id == 0 ? null : decor.findViewById(id);
            if (panel == null || panel.getVisibility() != View.VISIBLE) continue;
            panel.setBackground(null); panel.setElevation(0); panel.setClipToOutline(false);
            int side = dp(c, 16);
            panel.setPadding(side, dp(c, 2), side, dp(c, 4));
            ViewGroup.LayoutParams lp = panel.getLayoutParams();
            if (lp instanceof ViewGroup.MarginLayoutParams) { ViewGroup.MarginLayoutParams m = (ViewGroup.MarginLayoutParams)lp; m.leftMargin = m.rightMargin = 0; panel.setLayoutParams(m); }
        }
        styleDialogTree(decor);
        // Android can stack actions during measurement, even after the dialog is shown.
        java.util.List<Button> shown = new java.util.ArrayList<>();
        for (int id : new int[]{android.R.id.button3, android.R.id.button2, android.R.id.button1}) {
            View found = decor.findViewById(id);
            if (found instanceof Button && found.getVisibility() == View.VISIBLE) shown.add((Button) found);
        }
        int single = Math.round(c.getResources().getDisplayMetrics().widthPixels * 0.62f);
        for (Button b : shown) {
            b.setAllCaps(false); b.setLetterSpacing(0.01f); b.setTypeface(medium()); b.setTextSize(14); b.setStateListAnimator(null);
            b.setMinHeight(dp(c, Size.PILL_HEIGHT_DP)); b.setMinimumHeight(dp(c, Size.PILL_HEIGHT_DP)); b.setPadding(dp(c, 12), 0, dp(c, 12), 0);
            b.setSingleLine(true); b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            // Close and Cancel always read as the secondary action, whichever slot the dialog put them in.
            boolean primary = b.getId() == android.R.id.button1 && !isDismissLabel(b.getText());
            if (primary && Boolean.TRUE.equals(b.getTag(TAG_DESTRUCTIVE))) {
                b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                        shape(c, danger(), 0, RADIUS_CONTROL), null));
                b.setTextColor(dark() ? Color.BLACK : Color.WHITE);
                elevate(b, 2);
            } else if (primary) { b.setBackground(primaryPill(c)); b.setTextColor(Color.WHITE); elevate(b, 2); }
            else { b.setBackground(secondaryPill(c)); b.setTextColor(states(faint(), accent())); b.setElevation(0); }
            int min = shown.size() == 1 ? single : 0;
            b.setMinWidth(min); b.setMinimumWidth(min);
            ViewGroup.LayoutParams lp = b.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams m = (LinearLayout.LayoutParams) lp;
                m.gravity = Gravity.CENTER; m.topMargin = m.bottomMargin = dp(c, 4); m.leftMargin = m.rightMargin = dp(c, 4);
                // Weight shares spare width in a row but applies to height in a column.
                if (shown.size() > 1) { m.width = ViewGroup.LayoutParams.WRAP_CONTENT; m.weight = 1; }
                b.setLayoutParams(m);
            }
        }
        if (!shown.isEmpty() && shown.get(0).getParent() instanceof LinearLayout) {
            LinearLayout bar = (LinearLayout) shown.get(0).getParent();
            bar.setOrientation(LinearLayout.HORIZONTAL); bar.setGravity(Gravity.CENTER);
            int spacerId = c.getResources().getIdentifier("spacer", "id", "android");
            View spacer = spacerId == 0 ? null : bar.findViewById(spacerId);
            if (spacer != null) spacer.setVisibility(View.GONE);
            bar.setPadding(dp(c, 12), bar.getPaddingTop(), dp(c, 12), bar.getPaddingBottom());
            if (bar.getParent() instanceof View) {
                View host = (View) bar.getParent();
                host.setPadding(host.getPaddingLeft(), dp(c, 6), host.getPaddingRight(), dp(c, 12));
                int row = dp(c, Size.PILL_HEIGHT_DP + 8);
                bar.setMinimumHeight(row);
                host.setMinimumHeight(row + host.getPaddingTop() + host.getPaddingBottom()
                        + bar.getPaddingTop() + bar.getPaddingBottom());
                if (shown.size() > 1) bar.addOnLayoutChangeListener(ACTION_LAYOUT);
            }
        }
        if (!full && w != null) capHeight(decor, w, c);
    }

    private static final View.OnLayoutChangeListener ACTION_LAYOUT = (view, l, t, r, b, ol, ot, or, ob) -> {
        LinearLayout bar = (LinearLayout) view;
        boolean stacked = bar.getOrientation() == LinearLayout.VERTICAL;
        int width = stacked ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
        int weight = stacked ? 0 : 1;
        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            if (!(child instanceof Button) || child.getVisibility() != View.VISIBLE) continue;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
            if (lp.width == width && lp.weight == weight) continue;
            lp.width = width;
            lp.weight = weight;
            child.setLayoutParams(lp);
        }
        // The platform can shrink the button panel to its minimum height for tall content.
        if (bar.getParent() instanceof ScrollView && b > t) {
            ScrollView host = (ScrollView) bar.getParent();
            int height = b - t + host.getPaddingTop() + host.getPaddingBottom();
            if (host.getMinimumHeight() != height) host.setMinimumHeight(height);
        }
    };

    private static boolean isDismissLabel(CharSequence text) {
        String t = text == null ? "" : text.toString().trim();
        return t.equalsIgnoreCase("Close") || t.equalsIgnoreCase("Cancel");
    }

    private static View activityDecor(Context context) {
        while (context instanceof android.content.ContextWrapper) {
            if (context instanceof Activity) return ((Activity) context).getWindow().getDecorView();
            context = ((android.content.ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /**
     * A floating dialog never grows past the screen: it keeps a margin above and below, and its content
     * scrolls inside while the title and action pills stay fully visible.
     */
    private static void capHeight(View decor, Window w, Context c) {
        if (decor.getTag(TAG_CAPPED) != null) return;
        UiViewportPolicy.DialogHeight limit = new UiViewportPolicy.DialogHeight();
        decor.setTag(TAG_CAPPED, limit);
        // Insets on a floating dialog describe only the bars it overlaps. Capping its height
        // can remove that overlap, release the cap and repeat every frame. Measure the host.
        View host = activityDecor(c);
        // A fixed-height window can keep the same bounds when the available space grows.
        // Global layout also observes that case. Let Android resize for the IME temporarily
        // instead of baking its height into the dialog's permanent layout parameters.
        decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (!decor.isAttachedToWindow() || decor.getHeight() <= 0) return;
            int top = 0, bottom = 0;
            WindowInsets insets = host == null ? null : host.getRootWindowInsets();
            if (insets != null && Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = safe.top;
                bottom = safe.bottom;
            } else if (insets != null) {
                top = insets.getStableInsetTop();
                bottom = insets.getStableInsetBottom();
            }
            int max = c.getResources().getDisplayMetrics().heightPixels - top - bottom - 2 * dp(c, 24);
            int height = w.getAttributes().height;
            int next = limit.resolve(height, decor.getHeight(), max);
            if (height != next) w.setLayout(w.getAttributes().width, next);
        });
    }
    private static final int TAG_CAPPED = 0x0f0f0101;
    /** Fields, switches and choices anywhere in a dialog, whichever code built the content. */
    private static void styleDialogTree(View v) {
        if (v instanceof android.widget.EditText) styleField((android.widget.EditText) v);
        else if (v instanceof Switch) styleSwitch((Switch) v);
        else if (v instanceof CompoundButton) styleCompound((CompoundButton) v);
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup)v; for (int i = 0; i < g.getChildCount(); i++) styleDialogTree(g.getChildAt(i)); }
    }

    /**
     * Makes an AlertDialog fill the screen on the page backdrop, while padding its title, content and
     * action buttons clear of the status/navigation bars, display cutout and IME so nothing is clipped.
     */
    static void fullScreen(AlertDialog dialog) { fullScreen(dialog, false); }
    /** A page opened from the world map. The map is much lighter than the game, so Acrylic needs the denser card tint. */
    static void fullScreenOverMap(AlertDialog dialog) { fullScreen(dialog, true); }
    private static void fullScreen(AlertDialog dialog, boolean overMap) {
        Window w = dialog.getWindow();
        if (w == null) return;
        boolean blurred = configureAcrylicWindow(w,dialog.getContext(),true);
        int fill = !overMap || !translucent() ? bg() : blurred ? surface() : surface() | 0xf2000000;
        w.setBackgroundDrawable(new ColorDrawable(fill));
        if (overMap && Build.VERSION.SDK_INT >= 30) { // otherwise the bright map shows behind the navigation bar
            android.view.WindowManager.LayoutParams attributes = w.getAttributes();
            attributes.setFitInsetsTypes(0); w.setAttributes(attributes);
        }
        systemBars(w);
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        stretchContent(dialog, w);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        final View decor = w.getDecorView();
        final int gap = dp(dialog.getContext(), 12);  // keeps the bottom pills off the screen edge
        decor.setOnApplyWindowInsetsListener((v, insets) -> {
            applyInsets(v, insets);
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), v.getPaddingBottom() + gap);
            return insets;
        });
        decor.requestApplyInsets();
    }
    /**
     * Makes an AlertDialog fill the whole display, running under the system bars and the cutout. Only
     * {@code controls} is padded clear of them. For content with its own light picture, such as the map.
     */
    static void edgeToEdge(AlertDialog dialog, View controls) {
        Window w = dialog.getWindow();
        if (w == null) return;
        w.setBackgroundDrawable(new ColorDrawable(bg() | 0xff000000));
        w.setDimAmount(0f);
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        w.setStatusBarColor(Color.TRANSPARENT); w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) { w.setStatusBarContrastEnforced(false); w.setNavigationBarContrastEnforced(false); }
        android.view.WindowManager.LayoutParams attributes = w.getAttributes();
        attributes.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (Build.VERSION.SDK_INT >= 30) attributes.setFitInsetsTypes(0); // a panel window stops above the navigation bar otherwise
        w.setAttributes(attributes);
        View decor = w.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        else decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        SettingsUi.systemBars(w, true);
        stretchContent(dialog, w);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        decor.setPadding(0, 0, 0, 0);
        decor.setOnApplyWindowInsetsListener((v, insets) -> { applyInsets(controls, insets); return insets; });
        decor.requestApplyInsets();
    }
    /**
     * AlertDialog wraps its internal panel even when the window fills the display. The content panel
     * takes the space left over, so the title and action buttons keep their own and stay on screen.
     */
    private static void stretchContent(AlertDialog dialog, Window w) {
        for (String name : new String[]{"parentPanel", "customPanel", "custom"}) {
            int id = dialog.getContext().getResources().getIdentifier(name, "id", "android");
            View panel = id == 0 ? null : w.findViewById(id);
            if (panel == null || panel.getLayoutParams() == null) continue;
            ViewGroup.LayoutParams lp = panel.getLayoutParams();
            if (name.equals("customPanel") && lp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams l = (LinearLayout.LayoutParams)lp; l.height = 0; l.weight = 1; panel.setLayoutParams(l);
            } else { lp.height = ViewGroup.LayoutParams.MATCH_PARENT; panel.setLayoutParams(lp); }
        }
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

    /** A simple pick-one list in the shared look. */
    static AlertDialog showListDialog(Context context, String title, String[] items, final android.content.DialogInterface.OnClickListener listener) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(context, 12);
        layout.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(context);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ScrollView.LayoutParams(-1, -2));
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog = builder(context).setTitle(title).setView(layout).setNegativeButton("Close", null).create();
        list.setBackground(mintBlock(context));
        list.setPadding(dp(context, 12), dp(context, 2), dp(context, 12), dp(context, 2));
        java.util.List<TextView> rows = new java.util.ArrayList<>();
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            if (i > 0) { View line = new View(context); line.setBackgroundColor(border()); list.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, dp(context, 1)))); }
            TextView row = new TextView(context);
            row.setText(items[i]); row.setTextSize(TYPE_BODY); row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.setMinHeight(dp(context, 48)); row.setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 8));
            row.setClickable(true); row.setFocusable(true); row.setBackground(rowRipple(context));
            row.setOnClickListener(v -> { listener.onClick(dialog, index); dialog.dismiss(); });
            list.addView(row, new LinearLayout.LayoutParams(-1, -2)); rows.add(row);
        }
        style(layout);
        for (TextView row : rows) row.setTextColor(ink());
        card(dialog);
        dialog.setOnShowListener(d -> chrome(dialog));
        return dialog;
    }
}
