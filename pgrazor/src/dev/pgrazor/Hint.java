package dev.pgrazor;

import android.content.Context;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;

/** The plain explanation under a row's label, in the same TextView: smaller and muted. */
final class Hint extends MetricAffectingSpan {
    /** Separates the label from its explanation; the second character is invisible and never typed. */
    static final String MARK = "\n\u2063";
    private final float size;
    private Hint(Context c) { size = Theme.TYPE_MICRO * c.getResources().getDisplayMetrics().scaledDensity; }

    static CharSequence append(Context c, CharSequence label, String hint) {
        if (hint == null || hint.isEmpty() || label == null || label.length() == 0) return label;
        SpannableStringBuilder b = label instanceof SpannableStringBuilder ? (SpannableStringBuilder) label : new SpannableStringBuilder(label);
        int at = b.length();
        b.append(MARK).append(hint);
        b.setSpan(new Hint(c), at + 1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return b;
    }

    @Override public void updateMeasureState(TextPaint p) { p.setTextSize(size); p.setTypeface(android.graphics.Typeface.DEFAULT); }
    @Override public void updateDrawState(TextPaint p) { updateMeasureState(p); p.setColor(Theme.muted()); }
}
