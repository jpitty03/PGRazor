package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A number row with − and + buttons. Hold a button to go faster, tap the number to type it. The dialog keeps the
 * value: it calls {@link #set} on every refresh and gets each change through {@link #onChange}.
 */
final class Stepper extends LinearLayout {
    interface Changed { void to(int value); }
    interface Format { String of(int value); }

    private final String name;
    private final int min, max;
    private final TextView label, number;
    private final Key less, more;
    private int value, step = 1;
    private Format format = String::valueOf;
    private Changed changed = v -> {};

    Stepper(Context c, String name, int min, int max) {
        super(c);
        this.name = name; this.min = min; this.max = max; value = min;
        setOrientation(HORIZONTAL); setGravity(Gravity.CENTER_VERTICAL); setMinimumHeight(dp(SettingsUi.rowMinHeight(c)));
        setPadding(dp(10), dp(8), dp(6), dp(8)); setTag(SettingsUi.TAG_SEARCH_ROW, name);
        label = SettingsUi.text(c, name, (int) Theme.TYPE_BODY, Theme.ink()); label.setTypeface(Theme.medium());
        label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        addView(label, new LayoutParams(0, -2, 1f));
        LinearLayout box = new LinearLayout(c); box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(SettingsUi.shape(c, Theme.raised(), Theme.RADIUS_CONTROL, Theme.border()));
        less = new Key(c, false); more = new Key(c, true);
        number = SettingsUi.text(c, "", (int) Theme.TYPE_BODY, Theme.accent()); number.setTypeface(Theme.medium());
        number.setGravity(Gravity.CENTER); number.setTag(SettingsUi.TAG_TINT, Hue.AUTO); number.setMinWidth(dp(40)); number.setSingleLine();
        number.setOnClickListener(v -> type());
        box.addView(less, new LayoutParams(dp(36), dp(34))); box.addView(number, new LayoutParams(-2, dp(34))); box.addView(more, new LayoutParams(dp(36), dp(34)));
        LayoutParams bp = new LayoutParams(-2, -2); bp.leftMargin = dp(8); addView(box, bp);
        show();
    }

    /** Adds a row to a dialog or a settings card. */
    static Stepper add(LinearLayout owner, String name, int min, int max) {
        Stepper s = new Stepper(owner.getContext(), name, min, max); owner.addView(s, new LayoutParams(-1, -2)); return s;
    }
    Stepper step(int by) { step = Math.max(1, by); return this; }
    Stepper format(Format f) { format = f; show(); return this; }
    void onChange(Changed c) { changed = c; }
    int value() { return value; }
    void set(int now) { now = Steps.clamp(now, min, max); if (now == value) return; value = now; show(); }
    void icon(String icon, Hue hue) { IconTile.before(label, new IconTile(getContext(), icon, hue, 34), 12); }
    void hint(String text) { if (text != null) SettingsUi.setHint(label, text); }

    private void change(int to) {
        to = Steps.clamp(to, min, max); if (to == value) return;
        value = to; show(); changed.to(value);
    }
    private void show() {
        String text = format.of(value);
        number.setText(text); number.setContentDescription(name + ", " + text + ". Tap to type a number.");
        less.invalidate(); more.invalidate();
    }

    private void type() {
        Context c = getContext();
        EditText edit = new EditText(c); edit.setSingleLine(true); edit.setText(String.valueOf(value)); edit.setInputType(InputType.TYPE_CLASS_NUMBER); edit.setSelectAllOnFocus(true);
        AlertDialog d = new AlertDialog.Builder(c).setTitle(name).setMessage("From " + min + " to " + max + ".").setView(edit)
            .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        Activity host = activity(c); if (host != null) DialogLifecycle.bind(host, d, null);
        d.setOnShowListener(x -> { Theme.style(edit); Theme.chrome(d); Theme.card(d);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(w -> {
                int n; try { n = Integer.parseInt(edit.getText().toString().trim()); } catch (NumberFormatException bad) { n = min - 1; }
                if (n < min || n > max) { edit.setError("Enter a whole number from " + min + " to " + max + "."); return; }
                change(n); d.dismiss();
            });
        });
        d.show();
    }
    private static Activity activity(Context c) {
        while (c instanceof android.content.ContextWrapper) { if (c instanceof Activity) return (Activity) c; c = ((android.content.ContextWrapper) c).getBaseContext(); }
        return null;
    }

    /** One − or + button; it repeats while it is held. */
    private final class Key extends View {
        private final boolean up; private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int repeats;
        private final Runnable repeat = new Runnable() {
            public void run() { if (!isEnabled()) return; repeats++; change(Steps.next(value, Steps.held(step, repeats), up, min, max)); postDelayed(this, 90); }
        };
        Key(Context c, boolean up) {
            super(c); this.up = up; setClickable(true); setFocusable(true); setBackground(Theme.rowRipple(c));
            setContentDescription((up ? "More: " : "Less: ") + name);
            setOnClickListener(v -> change(Steps.next(value, step, up, min, max)));
            setOnLongClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); repeats = 0; post(repeat); return true; });
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked(); if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) removeCallbacks(repeat);
            return super.onTouchEvent(e);
        }
        @Override protected void onDetachedFromWindow() { removeCallbacks(repeat); super.onDetachedFromWindow(); }
        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = dp(6);
            paint.setColor(value == (up ? max : min) ? Theme.faint() : Theme.ink()); paint.setStrokeWidth(dp(2)); paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawLine(x - r, y, x + r, y, paint); if (up) canvas.drawLine(x, y - r, x, y + r, paint);
        }
    }
    private int dp(float x) { return Theme.dp(getContext(), x); }
}
