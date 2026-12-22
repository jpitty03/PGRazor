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
    /** Page backdrop behind cards (settings page, full-screen dialogs, feeds). */
    static int bg()      { return dark() ? 0xff0a0c0f : 0xfff4f5f1; }
    /** Cards, floating dialogs, menus, floating pills. */
    static int surface() { return dark() ? 0xff12161b : 0xffffffff; }
    /** Fields, buttons and the second surface step. */
    static int raised()  { return dark() ? 0xff1a1f26 : 0xfff8f9f5; }
    /** Hairline borders on cards, fields and pills, dividers and the title rule. */
    static int border()  { return dark() ? 0xff262c35 : 0xffdfe2da; }
    /** Primary text. */
    static int ink()     { return dark() ? 0xfff2f4f1 : 0xff15191e; }
    /** Secondary text and captions. */
    static int muted()   { return dark() ? 0xffa3acb8 : 0xff5a636e; }
    /** Disabled text, hints and chevrons. */
    static int faint()   { return dark() ? 0xff7d8794 : 0xff606a76; }
    /** Toggles, checked choices, links, values and secondary button text. */
    static int accent()  { return dark() ? 0xffc6f24e : 0xff4b6b00; }
    /** A solid accent fill (primary buttons, selected options). Pair with {@link #accentInk} text. */
    static int accentFill() { return dark() ? 0xffc6f24e : 0xff4b6b00; }
    /** Text drawn on an accent fill. */
    static int accentInk() { return dark() ? 0xff0a0c0f : 0xffffffff; }
    /** Accent at low alpha: selected tints. */
    static int accentSoft() { return (accent() & 0x00ffffff) | 0x1f000000; }
    static int success() { return dark() ? 0xff6fe3c1 : 0xff0f7b53; }
    static int warn()    { return dark() ? 0xffffb547 : 0xff9a5b00; }
    static int danger()  { return dark() ? 0xffff8a7e : 0xffb3261e; }
    /** Ripple on an accent fill. */
    static int inkRipple() { return (accentInk() & 0x00ffffff) | 0x33000000; }
    /** Touch ripple. */
    static int rippleColor() { return (accent() & 0x00ffffff) | 0x33000000; }

    /**
     * Feature family colours. A hue says what a feature is about (icons, badges, group heads); the
     * accent says that something is on. Never use a hue for on/off state.
     */
    static int hue(Hue h) {
        boolean d = dark();
        switch (h) {
            case MOVE:    return d ? 0xff6fb4ff : 0xff1f5fbf;
            case CATCH:   return d ? 0xffff92c8 : 0xffa8246b;
            case KEEP:    return d ? 0xffb79cff : 0xff6440c4;
            case EXPLORE: return d ? 0xff6fe3c1 : 0xff0b6e58;
            case BATTLE:  return d ? 0xffff8a7e : 0xffb3392b;
            case SOCIAL:  return d ? 0xffffb547 : 0xff8a5200;
            case APP:     return d ? 0xffa3acb8 : 0xff55606d;
            default:      return accent();
        }
    }
    /** A hue at low alpha: the fill behind an icon in that hue. */
    static int hueSoft(Hue h) { return (hue(h) & 0x00ffffff) | (dark() ? 0x26000000 : 0x1c000000); }
    /** Icons and text on a solid hue fill. */
    static int hueInk() { return dark() ? 0xff0a0c0f : 0xffffffff; }

    /** Map marker colours, one hue per kind (Live map, Nearby, Hot raids), the same in both themes. */
    /** Lure module colours by item: 501 normal, 502 glacial, 503 mossy, 504 magnetic, 505 rainy, 506 golden. */
    static final int[] LURE = {0xffff5fa8, 0xff5cc8f2, 0xff6cc24a, 0xff8f9bb0, 0xff3f7fe0, 0xfff2b830};
    static final String[] LURE_NAMES = {"Lure", "Glacial Lure", "Mossy Lure", "Magnetic Lure", "Rainy Lure", "Golden Lure"};
    static int lureIndex(int item) { return item >= 501 && item <= 506 ? item - 501 : item > 506 && item <= 599 ? 0 : -1; }
    static final int MARK_POKEMON = 0xff2ea064, MARK_STOP = 0xff1d78e6, MARK_GYM = 0xffdf7c23, MARK_RAID = 0xff9741cd,
        MARK_STATION = 0xff0096a0, MARK_ROCKET = 0xff202020, MARK_ROCKET_FEED = 0xffc8323c, MARK_WEATHER = 0xff5aa0dc, MARK_MAX = 0xffc2185b, MARK_OTHER = 0xff787878;

    static ColorStateList textColors() { return states(faint(), ink()); }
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
        static final int ROW_HEIGHT_DP = 46;
        /** Corner radius of the cards. */
        static final int CARD_RADIUS_DP = RADIUS_CARD;
        /** Inner left/right padding of cards (text and divider inset). */
        static final int CARD_PADDING_DP = 16;
        /** Height of the dialog action pills. */
        static final int PILL_HEIGHT_DP = 40;
        /** Minimum height of a plain button inside a dialog. */
        static final int BUTTON_HEIGHT_DP = 40;
        /** Corner radius of floating dialogs. */
        static final int DIALOG_RADIUS_DP = RADIUS_CARD;
        /** Length of the rule under dialog titles. */
        static final int TITLE_RULE_DP = 110;
    }

    /** The map HUD rails: one-tap shortcuts on the left, auto modes on the right (dp unless noted). */
    static final class Rail {
        private Rail() {}
        /** Diameter of a rail button. */
        static final int BUTTON_DP = 40;
        /** Space between rail buttons. */
        static final int GAP_DP = 8;
        /** Fold animation: time of one button, delay between buttons, and the size of a folded button. */
        static final int OPEN_MS = 300, OPEN_STEP_MS = 32, FOLD_MS = 210, FOLD_STEP_MS = 20, MENU_FADE_MS = 120;
        static final float FOLD_SCALE = .35f;
        /** Size of the icon inside a rail button and inside a menu row. */
        static final int ICON_DP = 20, ROW_ICON_DP = 16, ROW_ICON_BOX_DP = 30;
        /** Icon stroke in 24-unit icon space. */
        static final float ICON_STROKE = 1.9f;
        /** Hold menu width, row height and gap to the rail. */
        static final int MENU_WIDTH_DP = 264, MENU_ROW_DP = 44, MENU_GAP_DP = 10;
        /** The R button, and the height of the status pill at the top. */
        static final int LAUNCHER_DP = 44, STATUS_DP = 32;
        /** Ring around a running auto mode, and the glow ring around a button linked to Auto walk. */
        static final int RUN_RING_DP = 3, LINK_RING_DP = 2;
        /** Speed tag under the Speed button. */
        static final float TAG_SP = 9f;
        /** Names beside the buttons. */
        static final float NAME_SP = 11f;
        /** Menu header title and description, row label and hint. */
        static final float MENU_TITLE_SP = 15f, MENU_DESC_SP = 11f, ROW_LABEL_SP = 13f, ROW_HINT_SP = 11f;
        /** Rail button fill when off: the surface colour at this alpha, so the map shows through a little. */
        static final int OFF_ALPHA = 0xf0;
        static int offFill() { return (surface() & 0x00ffffff) | (OFF_ALPHA << 24); }
        /** Fill of a running auto mode: the surface with a little accent. */
        static int runFill() { return dark() ? 0xff1c2410 : 0xffeaf2d6; }
        /** Linked-to-walk outline glow. */
        static int linkGlow() { return (accent() & 0x00ffffff) | 0x55000000; }
    }

    static int dp(Context c, float value) { return Math.round(value * c.getResources().getDisplayMetrics().density); }

    // ---------------------------------------------------------------------------------------
    // Drawables.
    // ---------------------------------------------------------------------------------------
    /** Rounded fill with an optional 1dp outline (pass 0 for none). */
    static GradientDrawable shape(Context c, int fill, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(fill); d.setCornerRadius(dp(c, radius));
        if (stroke != 0) d.setStroke(Math.max(1, dp(c, 1)), stroke);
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
    /** Primary action: solid accent fill with accent-ink text. */
    static Drawable primaryPill(Context c) {
        return new RippleDrawable(ColorStateList.valueOf(inkRipple()), shape(c, accentFill(), 0, RADIUS_CONTROL), null);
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
    static Drawable selectedBackground(Context c) { return insetButton(c, accentFill(), 0, inkRipple()); }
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
        // The platform default is 48 dp; a height that the dialog set itself stays.
        Context c = b.getContext();
        if (b.getMinHeight() == dp(c, 48)) { b.setMinHeight(dp(c, Size.BUTTON_HEIGHT_DP)); b.setMinimumHeight(dp(c, Size.BUTTON_HEIGHT_DP)); }
    }
    /** Restyles only the buttons under {@code v}, leaving backgrounds and text elsewhere alone. */
    static void buttons(View v) {
        if (v instanceof Button && !(v instanceof CompoundButton) && !(v instanceof SettingsUi.RowButton)) styleButton((Button) v);
        if (v instanceof ViewGroup) { ViewGroup g = (ViewGroup) v; for (int i = 0; i < g.getChildCount(); i++) buttons(g.getChildAt(i)); }
    }
    /** An option button: solid accent pill when selected, otherwise the ordinary content button. */
    static void selected(Button b, boolean on) {
        if (on) {
            int l = b.getPaddingLeft(), t = b.getPaddingTop(), r = b.getPaddingRight(), bo = b.getPaddingBottom();
            b.setBackground(selectedBackground(b.getContext())); b.setPadding(l, t, r, bo);
            b.setTextColor(accentInk()); b.setAllCaps(false); b.setTypeface(medium()); b.setStateListAnimator(null); b.setElevation(0);
        } else styleButton(b);
    }
    /** The settings toggle: the same pill and knob as {@link Toggle} draws in list rows. */
    static void styleSwitch(Switch s) {
        if (s.getTrackDrawable() instanceof Toggle) { s.invalidate(); return; }
        s.setThumbTintList(null); s.setTrackTintList(null);
        s.setTrackDrawable(new Toggle(s.getContext(), true, false));
        s.setThumbDrawable(new Toggle(s.getContext(), false, true));
        s.setSwitchMinWidth(dp(s.getContext(), Toggle.WIDTH_DP));
    }
    /** Checkboxes and radios: accent when checked. */
    static void styleCompound(CompoundButton b) {
        b.setButtonTintList(choiceTint());
        ViewGroup.LayoutParams lp = b.getLayoutParams();
        // A checkbox with a row of its own shows the same pill as a switch; one inside a denser list stays a box.
        boolean wide = lp != null && (lp.width == ViewGroup.LayoutParams.MATCH_PARENT || lp instanceof android.widget.LinearLayout.LayoutParams && ((android.widget.LinearLayout.LayoutParams) lp).weight > 0);
        if (b instanceof android.widget.CheckBox && wide && b.getText().length() > 0) SettingRows.pill((android.widget.CheckBox) b);
    }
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
    public static Context wrap(Context context) {
        return new DialogWindow(context, dark() ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
    }

    /** Content and chrome in one call, for code outside this package. */
    public static void apply(AlertDialog dialog, View content) {
        if (content != null) style(content);
        chrome(dialog);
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
            if (!SettingsUi.tint(t)) t.setTextColor(textColors());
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
        if (w != null) w.setWindowAnimations(0);
    }

    /** The window background: the rounded card for floating dialogs, the page for full-screen ones. */
    static void card(android.app.Dialog dialog) {
        Window w = dialog == null ? null : dialog.getWindow();
        if (w == null) return;
        boolean full = w.getAttributes().width == ViewGroup.LayoutParams.MATCH_PARENT;
        w.setBackgroundDrawable(full ? pageBackground(dialog.getContext()) : dialogBackground(dialog.getContext()));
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
     * Dialog chrome, the same for every dialog: rounded card (unless full screen), title with its
     * feature icon, content directly on the card, rounded input boxes, and pill action buttons (solid
     * primary, outlined secondary), stacked when they do not fit side by side.
     */
    static void chrome(AlertDialog dialog) {
        Window w = dialog.getWindow();
        if (w == null) return;
        styleChrome(w.getDecorView(), w, dialog.getContext());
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
        if (!full) { if (w != null) w.setBackgroundDrawable(dialogBackground(c)); else decor.setBackground(dialogBackground(c)); }
        int titleId = c.getResources().getIdentifier("alertTitle", "id", "android");
        View title = titleId == 0 ? null : decor.findViewById(titleId);
        if (title instanceof TextView) {
            TextView t = (TextView)title;
            t.setAllCaps(false); t.setLetterSpacing(0.01f); t.setTypeface(medium()); t.setTextSize(Size.DIALOG_TITLE_SP);
            t.setTextColor(ink()); t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); t.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            t.setSingleLine(false); t.setMaxLines(2); t.setEllipsize(null);
            ViewGroup.LayoutParams lp = t.getLayoutParams(); if (lp != null) {
                // A weight means that TaskForm put a button beside the title.
                boolean shared = lp instanceof LinearLayout.LayoutParams && ((LinearLayout.LayoutParams) lp).weight > 0;
                lp.width = shared ? 0 : ViewGroup.LayoutParams.MATCH_PARENT; t.setLayoutParams(lp);
            }
            // The feature's own icon and colour, so a dialog looks like the button that opened it.
            FeatureIcons.Mark mark = FeatureIcons.dialog(t.getText());
            if (mark != null) IconTile.before(t, new IconTile(c, mark.icon, mark.hue, 36).round(), 12);
            t.setPadding(0, dp(c, 4), 0, dp(c, 12));
        }
        View message = decor.findViewById(android.R.id.message);
        if (message instanceof TextView) { TextView m = (TextView)message; m.setTextColor(ink()); m.setGravity(Gravity.START); m.setLineSpacing(dp(c, 2), 1f); }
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
        // Action pills sit side by side (Cancel left, primary right); stacking squeezes them in short windows.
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
            if (primary) { b.setBackground(primaryPill(c)); b.setTextColor(accentInk()); elevate(b, 2); }
            else { b.setBackground(secondaryPill(c)); b.setTextColor(states(faint(), accent())); b.setElevation(0); }
            int min = shown.size() == 1 ? single : 0;
            b.setMinWidth(min); b.setMinimumWidth(min);
            ViewGroup.LayoutParams lp = b.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams m = (LinearLayout.LayoutParams) lp;
                m.gravity = Gravity.CENTER_VERTICAL; m.topMargin = m.bottomMargin = dp(c, 4); m.leftMargin = m.rightMargin = dp(c, 4);
                if (shown.size() > 1) { m.width = 0; m.weight = 1; }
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
                // The platform dialog layout gives the button area only its minimum height when the
                // content is tall; make that minimum the full pill row so it is never clipped.
                int need = dp(c, Size.PILL_HEIGHT_DP + 8) + dp(c, 6) + dp(c, 12) + bar.getPaddingTop() + bar.getPaddingBottom();
                host.setMinimumHeight(need); bar.setMinimumHeight(dp(c, Size.PILL_HEIGHT_DP + 8));
            }
        }
        if (!full && w != null) capHeight(decor, w, c);
    }
    private static boolean isDismissLabel(CharSequence text) {
        String t = text == null ? "" : text.toString().trim();
        return t.equalsIgnoreCase("Close") || t.equalsIgnoreCase("Cancel");
    }
    /**
     * A floating dialog never grows past the screen: it keeps a margin above and below, and its content
     * scrolls inside while the title and action pills stay fully visible.
     */
    private static void capHeight(View decor, Window w, Context c) {
        if (decor.getTag(TAG_CAPPED) != null) return;
        decor.setTag(TAG_CAPPED, Boolean.TRUE);
        decor.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int top = 0, bottom = 0;
            WindowInsets insets = v.getRootWindowInsets();
            if (insets != null) { top = insets.getSystemWindowInsetTop(); bottom = insets.getSystemWindowInsetBottom(); }
            int max = c.getResources().getDisplayMetrics().heightPixels - top - bottom - 2 * dp(c, 24);
            if (b - t > max && w.getAttributes().height != max) w.setLayout(w.getAttributes().width, max);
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
    static void fullScreen(AlertDialog dialog) { fullScreen(dialog, 12); }
    /** {@code gapDp} keeps the bottom pills off the screen edge; 0 for content that reaches it. */
    static void fullScreen(AlertDialog dialog, int gapDp) {
        Window w = dialog.getWindow();
        if (w == null) return;
        w.setBackgroundDrawable(pageBackground(dialog.getContext()));
        systemBars(w);
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        stretchContent(dialog, w);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        final View decor = w.getDecorView();
        final int gap = dp(dialog.getContext(), gapDp);
        decor.setOnApplyWindowInsetsListener((v, insets) -> {
            applyInsets(v, insets);
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), v.getPaddingBottom() + gap);
            return insets;
        });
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
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(title).setView(layout).setNegativeButton("Close", null).create();
        list.setBackground(mintBlock(context));
        list.setPadding(dp(context, 12), dp(context, 2), dp(context, 12), dp(context, 2));
        java.util.List<TextView> rows = new java.util.ArrayList<>();
        for (int i = 0; i < items.length; i++) {
            final int index = i;
            if (i > 0) { View line = new View(context); line.setBackgroundColor(border()); list.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, dp(context, 1)))); }
            TextView row = new TextView(context);
            row.setText(items[i]); row.setTextSize(TYPE_BODY); row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.setMinHeight(dp(context, 44)); row.setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 8));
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
