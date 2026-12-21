package dev.pgrazor;

import static dev.pgrazor.Theme.dark;
import static dev.pgrazor.Theme.bg;
import static dev.pgrazor.Theme.surface;
import static dev.pgrazor.Theme.raised;
import static dev.pgrazor.Theme.border;
import static dev.pgrazor.Theme.ink;
import static dev.pgrazor.Theme.muted;
import static dev.pgrazor.Theme.faint;
import static dev.pgrazor.Theme.accent;
import static dev.pgrazor.Theme.accentFill;
import static dev.pgrazor.Theme.accentInk;
import static dev.pgrazor.Theme.accentSoft;
import static dev.pgrazor.Theme.success;
import static dev.pgrazor.Theme.warn;
import static dev.pgrazor.Theme.danger;
import static dev.pgrazor.Theme.rippleColor;
import static dev.pgrazor.Theme.textColors;
import static dev.pgrazor.Theme.choiceTint;
import static dev.pgrazor.Theme.medium;
import static dev.pgrazor.Theme.mono;
import static dev.pgrazor.Theme.RADIUS_CONTROL;
import static dev.pgrazor.Theme.RADIUS_FIELD;
import static dev.pgrazor.Theme.RADIUS_CARD;
import static dev.pgrazor.Theme.RADIUS_SHEET;
import static dev.pgrazor.Theme.TYPE_TITLE;
import static dev.pgrazor.Theme.TYPE_SECTION;
import static dev.pgrazor.Theme.TYPE_BODY;
import static dev.pgrazor.Theme.TYPE_META;
import static dev.pgrazor.Theme.TYPE_MICRO;
import static dev.pgrazor.Theme.TYPE_READOUT;
import static dev.pgrazor.Theme.SPACE_1;
import static dev.pgrazor.Theme.SPACE_2;
import static dev.pgrazor.Theme.SPACE_3;
import static dev.pgrazor.Theme.SPACE_4;
import static dev.pgrazor.Theme.SPACE_5;
import static dev.pgrazor.Theme.SPACE_6;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.TypefaceSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Settings-page building blocks (rows, cards, captions, responsive sizes). Colours, type, shape and
 * spacing tokens come from {@link Theme}; this class holds none of its own. Also the
 * recursive {@code styleTree} so {@link Pad} (overlays/launcher/joystick), {@link SettingsPanel} (the
 * settings body), {@link QuickMenu} and the dialogs that opt in all draw from the same system.
 *
 * <p>Tokens are deliberately plain ints and small drawables: no resource images, no custom fonts,
 * no animation. Every surface is a single {@link GradientDrawable} (or a ripple around one), so a
 * theme switch allocates a handful of shapes once instead of per frame.
 */
final class SettingsUi {
    private SettingsUi() {}

    // ---------------------------------------------------------------- spacing and shape scale
    /** The widest phone settings column; larger windows move to {@link #contentMaxDp}. */
    static final int CONTENT_MAX_DP = 620;

    // ---------------------------------------------------------------- responsive size classes
    /** Window width buckets, read from the activity configuration so split-screen gets its own class. */
    enum Width { COMPACT, REGULAR, MEDIUM, EXPANDED }

    static Width width(Context context) {
        return widthFor(context.getResources().getConfiguration().screenWidthDp);
    }
    static Width widthFor(int widthDp) {
        if (widthDp < 360) return Width.COMPACT;
        if (widthDp < 600) return Width.REGULAR;
        if (widthDp < 840) return Width.MEDIUM;
        return Width.EXPANDED;
    }
    /** Outer screen gutters: small phones need the width, tablets need breathing room. */
    static int gutter(Context context) {
        switch (width(context)) {
            case COMPACT: return 12;
            case MEDIUM: return 20;
            case EXPANDED: return 24;
            default: return 16;
        }
    }
    /** Widest readable settings column. Category pages stay single-column for reading order. */
    static int contentMaxDp(Context context) {
        switch (width(context)) {
            case MEDIUM: return 720;
            case EXPANDED: return 960;
            default: return CONTENT_MAX_DP;
        }
    }
    /** Minimum row height; text can still grow the row when the user enlarges fonts. */
    static int rowMinHeight(Context context) {
        switch (width(context)) {
            case COMPACT: return 52;
            case MEDIUM:
            case EXPANDED: return 56;
            default: return 54;
        }
    }

    static int dp(Context context, float x) { return Math.round(x * context.getResources().getDisplayMetrics().density); }

    /**
     * Flips the status/navigation bar glyphs with the palette. The panel draws inside the game's
     * window, so its bars keep white glyphs unless we ask for dark ones; without this the clock and
     * battery wash out on the light backdrop.
     */
    static void systemBars(android.app.Activity activity, boolean darkIcons) {
        android.view.Window window = activity.getWindow();
        if (window == null) return;
        android.view.View decor = window.getDecorView();
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            // SystemUI reads WindowInsetsController appearance; the legacy flags alone are not
            // reflected in it on this platform, which leaves the clock white on a light bar.
            android.view.WindowInsetsController controller = window.getInsetsController();
            if (controller != null && decor.isAttachedToWindow()) {
                int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(darkIcons ? mask : 0, mask);
            }
        }
        int flags = decor.getSystemUiVisibility();
        int mask = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int next = darkIcons ? flags | mask : flags & ~mask;
        if (next != flags) decor.setSystemUiVisibility(next);
    }

    // ---------------------------------------------------------------- type

    static TextView text(Context context, String label, int size, int color) {
        TextView v = new TextView(context);
        v.setText(label);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        v.setLineSpacing(0, 1.35f);
        return v;
    }
    static TextView title(Context context, String label) {
        TextView v = text(context, label, (int) TYPE_TITLE, ink()); v.setTypeface(medium()); return v;
    }
    static TextView sectionLabel(Context context, String label) {
        TextView v = text(context, label, (int) TYPE_SECTION, muted()); v.setTypeface(medium()); return v;
    }
    static TextView caption(Context context, String label) {
        TextView v = text(context, label, (int) TYPE_META, muted()); return v;
    }

    // ---------------------------------------------------------------- shape
    static GradientDrawable rounded(Context context, int color, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(context, radius)); return d;
    }
    static GradientDrawable shape(Context context, int color, int radius, int stroke) {
        GradientDrawable d = rounded(context, color, radius); d.setStroke(Math.max(1, dp(context, 1)), stroke); return d;
    }
    static Drawable cardBackground(Context context) { return shape(context, surface(), RADIUS_CARD, border()); }
    static Drawable fieldBackground(Context context) { return shape(context, raised(), RADIUS_FIELD, border()); }
    static Drawable rowBackground(Context context) { return ripple(shape(context, raised(), RADIUS_CONTROL, border())); }
    static Drawable pillBackground(Context context) { return shape(context, surface(), RADIUS_FIELD, border()); }
    static Drawable pressable(Context context) { return new RippleDrawable(ColorStateList.valueOf(rippleColor()), null, null); }
    static Drawable accentPill(Context context) { return rounded(context, accentSoft(), 8); }
    static Drawable ripple(Drawable content) { return new RippleDrawable(ColorStateList.valueOf(rippleColor()), content, null); }

    /** A 1 dp hairline for {@code LinearLayout.setDividerDrawable}, with no extra view per row. */
    static Drawable hairline(Context context) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(border());
        d.setSize(1, Math.max(1, dp(context, 1)));
        return d;
    }

    /** A transparent 1 x dp spacer usable as a LinearLayout middle divider. */
    static Drawable gap(Context context, int heightDp) {
        GradientDrawable d = new GradientDrawable(); d.setColor(Color.TRANSPARENT); d.setSize(1, dp(context, heightDp)); return d;
    }

    static View divider(Context context) {
        View v = new View(context); v.setBackgroundColor(border()); return v;
    }

    // ---------------------------------------------------------------- text colours / controls

    static void enabled(View view, boolean enabled) {
        float alpha = enabled ? 1f : 0.6f;
        if (view.getAlpha() != alpha) view.setAlpha(alpha);
        enableChildren(view, enabled);
    }
    private static void enableChildren(View view, boolean enabled) {
        if (view.isEnabled() != enabled) view.setEnabled(enabled);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) enableChildren(group.getChildAt(i), enabled);
        }
    }

    static Button button(Context context, String label) { return new RowButton(context, label); }

    /**
     * A flat settings action row. Text of the form {@code "Label: value"} renders the value in the
     * accent colour so scanning a page reads as labels with their current state, without a second
     * view per row. Re-setting the same text is a no-op at the caller, so refresh ticks stay cheap.
     */
    static final class RowButton extends Button {
        /** Inside a group card the row is flat: the card paints the surface and the divider separates rows. */
        private boolean flat;
        /** Shows {@link NewFeatures}' chip after the text, kept when the text changes. */
        private boolean fresh;
        void markNew() { if (fresh) return; fresh = true; setText(getText()); }
        RowButton(Context context, String label) {
            super(context);
            int min = dp(context, rowMinHeight(context));
            setAllCaps(false);
            setTextSize(TypedValue.COMPLEX_UNIT_SP, TYPE_BODY);
            setIncludeFontPadding(false);
            setLineSpacing(0, 1.2f);
            setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            setMinHeight(min); setMinimumHeight(min);
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8));
            setTextColor(textColors());
            setBackground(rowBackground(context));
            setMaxLines(4);
            setEllipsize(TextUtils.TruncateAt.END);
            if (label != null && !label.isEmpty()) setText(label);
            applyTheme();
        }
        void setFlat(boolean value) {
            if (flat == value) return;
            flat = value; applyTheme();
        }
        @Override public void setText(CharSequence text, BufferType type) { super.setText(format(text), BufferType.NORMAL); }
        void applyTheme() {
            setBackground(flat ? pressable(getContext()) : rowBackground(getContext()));
            setTextColor(textColors());
            CharSequence text = getText();
            if (text != null && text.length() > 0) super.setText(format(text.toString()), BufferType.NORMAL);
        }
        /** A plain explanation on its own line, kept when the text changes. */
        private String hint;
        void setHint(String value) { hint = value; setText(getText()); }
        private CharSequence format(CharSequence source) {
            return Hint.append(getContext(), formatLabel(source), hint);
        }
        private SpannableStringBuilder formatLabel(CharSequence source) {
            String text = NewFeatures.plain(source == null ? "" : source.toString());
            SpannableStringBuilder out = new SpannableStringBuilder(text);
            int split = text.indexOf(": ");
            if (split <= 0 || split + 2 >= text.length()) return fresh ? NewFeatures.withChip(out) : out;
            int valueStart = split + 2;
            out.setSpan(new ForegroundColorSpan(accent()), valueStart, out.length(), SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new TypefaceSpan(medium()), valueStart, out.length(), SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
            return fresh ? NewFeatures.withChip(out) : out;
        }
    }

    /**
     * Sets a row's label. Keeps the "NEW" chip when the row has it and the explanation saved in
     * {@link #TAG_HINT}; a {@link RowButton} does both itself.
     */
    static void setLabel(TextView view, String label) {
        Object hint = view.getTag(TAG_HINT);
        if (view instanceof RowButton || !(hint instanceof String)) { view.setText(label); return; }
        CharSequence head = NewFeatures.marked(view.getText()) ? NewFeatures.withChip(label) : label;
        view.setText(Hint.append(view.getContext(), head, (String) hint));
    }
    /** Adds (or replaces) the explanation under a row's label. */
    static void setHint(TextView view, String hint) {
        if (view instanceof RowButton) { ((RowButton) view).setHint(hint); return; }
        String label = NewFeatures.plain(view.getText().toString());
        view.setTag(TAG_HINT, hint); view.setMaxLines(5);
        setLabel(view, label);
    }

    /** A quiet note between rows. A long one shows its first sentence and opens on a tap. */
    static TextView note(Context context, String text) {
        TextView v = text(context, "", (int) TYPE_META, muted());
        v.setTag(TAG_TINT, Boolean.TRUE);
        v.setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 10));
        fold(v, text); return v;
    }
    private static void fold(TextView v, String text) {
        int end = text.indexOf(". ");
        if (text.length() <= 120 || end < 0) { v.setText(text); return; }
        SpannableStringBuilder brief = new SpannableStringBuilder(text.substring(0, end + 1)).append("  More");
        brief.setSpan(new TypefaceSpan(medium()), brief.length() - 4, brief.length(), SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
        brief.setSpan(new android.text.style.UnderlineSpan(), brief.length() - 4, brief.length(), SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
        v.setText(brief);
        v.setBackground(pressable(v.getContext()));
        v.setOnClickListener(w -> v.setText(v.getText().length() == text.length() ? brief : text));
    }
    /** Turns a dialog's plain help text into a {@link #note}. A text the dialog changes later is safe. */
    static void asNote(TextView v) {
        v.setTag(TAG_TINT, Boolean.TRUE); v.setTextColor(muted()); v.setTextSize(TYPE_META);
        // An indented line belongs to the row above it.
        if (v.getPaddingLeft() < dp(v.getContext(), 24)) v.setPadding(dp(v.getContext(), 12), dp(v.getContext(), 6), dp(v.getContext(), 12), dp(v.getContext(), 10));
        if (!v.hasOnClickListeners()) fold(v, v.getText().toString());
    }
    /** Turns a dialog's bold heading into a {@link #subhead}. */
    static void asSubhead(TextView v, Hue hue) {
        v.setTag(TAG_TINT, hue); v.setTextColor(Theme.hue(hue)); v.setTextSize(TYPE_META); v.setTypeface(medium());
        v.setPadding(dp(v.getContext(), 12), dp(v.getContext(), 18), dp(v.getContext(), 12), dp(v.getContext(), 6));
    }
    /** A small heading inside a card, in its feature colour. */
    static TextView subhead(Context context, String label, Hue hue) {
        TextView v = text(context, label, (int) TYPE_META, Theme.hue(hue)); v.setTypeface(medium()); v.setTag(TAG_TINT, hue);
        v.setPadding(dp(context, 12), dp(context, 18), dp(context, 12), dp(context, 6)); return v;
    }
    /** Repaints a text that has a colour of its own ({@link #TAG_TINT}); false when it has none. */
    static boolean tint(TextView view) {
        Object tint = view.getTag(TAG_TINT);
        if (tint == null) return false;
        view.setTextColor(tint instanceof Hue ? Theme.hue((Hue) tint) : muted()); return true;
    }

    /**
     * A part of a card that is closed until its heading is tapped. Add the heading (in {@link #TAG_SECTION_HEAD})
     * and then this part to the card. Search opens it by itself.
     */
    static LinearLayout fold(Context context, String icon, Hue hue, String label) {
        LinearLayout head = new LinearLayout(context); head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(dp(context, rowMinHeight(context))); head.setPadding(dp(context, 10), dp(context, 8), dp(context, 8), dp(context, 8));
        head.setBackground(pressable(context));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(context, 34), dp(context, 34)); tp.rightMargin = dp(context, 12);
        head.addView(IconTile.view(context, new IconTile(context, icon, hue, 34)), tp);
        TextView title = text(context, label, (int) TYPE_BODY, ink()); title.setTypeface(medium()); head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        Chevron chevron = new Chevron(context); head.addView(chevron, new LinearLayout.LayoutParams(dp(context, 24), dp(context, 24)));
        LinearLayout part = new LinearLayout(context); part.setOrientation(LinearLayout.VERTICAL); part.setVisibility(View.GONE);
        part.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE); part.setDividerDrawable(hairline(context));
        part.setTag(TAG_SECTION_HEAD, head);
        head.setOnClickListener(v -> {
            boolean open = part.getVisibility() != View.VISIBLE;
            part.setVisibility(open ? View.VISIBLE : View.GONE); chevron.open = open; chevron.invalidate();
        });
        return part;
    }

    // ---------------------------------------------------------------- recursive theming
    /**
     * Applies the palette to an already-built tree. Called on a dark/light switch and when a dialog
     * opens; never per frame. Sizes and paddings are chosen at construction so this stays cheap.
     */
    static void styleTree(Context context, View view) {
        if (view.getTag(TAG_CARD) != null) {
            view.setBackground(cardBackground(context));
        } else if (view.getTag(TAG_CARD_ROW) != null) {
            view.setBackground(ripple(cardBackground(context)));
        }
        if (view instanceof EditText && view.getTag(TAG_PLAIN_FIELD) == null) {
            EditText field = (EditText) view;
            field.setTextColor(ink()); field.setHintTextColor(faint());
            field.setBackground(fieldBackground(context));
            int pad = dp(context, 12);
            field.setPadding(pad, dp(context, 8), pad, dp(context, 8));
        } else if (view instanceof RowButton) {
            ((RowButton) view).applyTheme();
        } else if (view instanceof TextView && !tint((TextView) view)) {
            ((TextView) view).setTextColor(textColors());
        }
        if (view instanceof Button && !(view instanceof CompoundButton) && !(view instanceof RowButton)) {
            Button button = (Button) view;
            button.setAllCaps(false); button.setTextSize(TypedValue.COMPLEX_UNIT_SP, TYPE_BODY);
            button.setIncludeFontPadding(false);
            button.setLineSpacing(0, 1.2f);
            button.setMinHeight(dp(context, Math.max(48, rowMinHeight(context))));
            button.setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
            button.setBackground(rowBackground(context));
        }
        if (view instanceof CompoundButton) {
            CompoundButton choice = (CompoundButton) view;
            choice.setButtonTintList(choiceTint());
            choice.setTextColor(textColors());
            choice.setTextSize(TypedValue.COMPLEX_UNIT_SP, TYPE_BODY);
            choice.setIncludeFontPadding(false);
            choice.setLineSpacing(0, 1.25f);
        }
        if (view instanceof SeekBar) {
            SeekBar bar = (SeekBar) view;
            bar.setProgressTintList(ColorStateList.valueOf(accent()));
            bar.setThumbTintList(ColorStateList.valueOf(accent()));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(border()));
        }
        if (view instanceof Switch) {
            Switch s = (Switch) view;
            s.setText(""); s.setMinHeight(0);
            s.setPadding(dp(context, 8), 0, 0, 0);
            Theme.styleSwitch(s);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) styleTree(context, group.getChildAt(i));
        }
    }

    /** Marks a field whose parent already paints its own surface (the search field), so theming leaves it alone. */
    static final int TAG_PLAIN_FIELD = 0x0f0f0001;
    /** Marks the content column of a settings group with its display label for search indexing. */
    static final int TAG_GROUP = 0x0f0f0002;
    /** Marks a collapsible section's content with its header view, so search can open it before scrolling. */
    static final int TAG_SECTION_HEAD = 0x0f0f0003;
    /** Marks a card surface so a theme switch repaints it instead of leaving a dark card in light mode. */
    static final int TAG_CARD = 0x0f0f0004;
    /** Marks a tappable card row: same surface as a card, with the standard ripple. */
    static final int TAG_CARD_ROW = 0x0f0f0005;
    /** Marks a row that is not a switch, checkbox or button (a slider row) with its search name. */
    static final int TAG_SEARCH_ROW = 0x0f0f0006;

    /** The explanation shown under a row's label, so a changed label can be shown with it again. */
    static final int TAG_HINT = 0x0f0f0007;
    /** Marks a text that keeps its own colour: a {@link Hue}, or any other value for a muted note. */
    static final int TAG_TINT = 0x0f0f0008;
    /** A row with an icon of its own: Object[]{icon name, Hue}. It gets no explanation. */
    static final int TAG_ICON = 0x0f0f0009;

    // ---------------------------------------------------------------- small drawn glyphs
    /** A quiet row chevron: points right, or down when {@link #open} is set. */
    static final class Chevron extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean open;
        Chevron(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = dp(getContext(), 4);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(getContext(), 1.7f));
            paint.setStrokeCap(Paint.Cap.ROUND); paint.setStrokeJoin(Paint.Join.ROUND); paint.setColor(faint());
            android.graphics.Path path = new android.graphics.Path();
            if (open) {
                path.moveTo(cx - r, cy - r / 2f); path.lineTo(cx, cy + r / 2f); path.lineTo(cx + r, cy - r / 2f);
            } else {
                path.moveTo(cx - r / 2f, cy - r); path.lineTo(cx + r / 2f, cy); path.lineTo(cx - r / 2f, cy + r);
            }
            canvas.drawPath(path, paint);
        }
    }

    /** A magnifier drawn at 18dp with the same stroke as the other chrome glyphs. */
    static final class SearchGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        SearchGlyph(Context context) { super(context); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() * 0.44f, cy = getHeight() * 0.42f, r = Math.min(getWidth(), getHeight()) * 0.26f;
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(getContext(), 1.7f));
            paint.setStrokeCap(Paint.Cap.ROUND); paint.setColor(faint());
            canvas.drawCircle(cx, cy, r, paint);
            canvas.drawLine(cx + r * 0.72f, cy + r * 0.72f, cx + r * 1.55f, cy + r * 1.55f, paint);
        }
    }

    /** An X drawn inside a 40dp hitbox, used to clear the settings search. */
    static final class ClearGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ClearGlyph(Context context) {
            super(context);
            setFocusable(true); setClickable(true);
            setContentDescription("Clear search");
            setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor()), null, rounded(getContext(), 0xffffffff, 20)));
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = dp(getContext(), 4.5f);
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(getContext(), 1.7f));
            paint.setStrokeCap(Paint.Cap.ROUND); paint.setColor(muted());
            canvas.drawLine(cx - r, cy - r, cx + r, cy + r, paint);
            canvas.drawLine(cx - r, cy + r, cx + r, cy - r, paint);
        }
    }

    /** A filled status dot used by the home telemetry strip; its colour can change without reallocating the view. */
    static final class Dot extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color;
        Dot(Context context, int color) { super(context); this.color = color; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        void setColor(int value) {
            if (color == value) return;
            color = value; invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            paint.setStyle(Paint.Style.FILL); paint.setColor(color);
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) / 2f, paint);
        }
    }
}
